package com.example.kernelman.ui.screen

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelman.doctor.DoctorBootApplyStatus
import com.example.kernelman.doctor.DoctorMitigations
import com.example.kernelman.doctor.DoctorPreferencesRepository
import com.example.kernelman.doctor.DoctorScanSnapshot
import com.example.kernelman.doctor.DoctorTelemetryApi
import com.example.kernelman.doctor.MitigationLiveStatus
import com.example.kernelman.doctor.MitigationVerification
import com.example.kernelman.doctor.VendorServiceState
import com.example.kernelman.profile.toKernelProfileErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DoctorUiState(
  val isLoadingMitigations: Boolean = true,
  val isScanning: Boolean = false,
  val scan: DoctorScanSnapshot? = null,
  val mitigations: List<MitigationLiveStatus> = emptyList(),
  val togglingMitigationId: String? = null,
  val verifyingMitigationId: String? = null,
  val bootApplyStatus: DoctorBootApplyStatus = DoctorBootApplyStatus(),
  val errorMessage: String? = null,
  val snackbarMessage: String? = null,
)

class DoctorViewModel(application: Application) : AndroidViewModel(application) {
  private companion object {
    const val RECENT_SCAN_MAX_AGE_MS = 30_000L
    const val UI_SETTLE_DELAY_MS = 400L
    const val POST_TOGGLE_SETTLE_DELAY_MS = 500L
  }

  private val preferencesRepository = DoctorPreferencesRepository(application.applicationContext)
  private val mutableUiState = MutableStateFlow(DoctorUiState())
  val uiState: StateFlow<DoctorUiState> = mutableUiState.asStateFlow()

  private var stopOnBootIds: Set<String> = emptySet()
  private var latestServiceStates: Map<String, VendorServiceState> = emptyMap()
  private val verifications = mutableMapOf<String, MitigationVerification>()

  init {
    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
        stopOnBootIds = prefs.stopOnBootMitigationIds
        mutableUiState.update { state ->
          state.copy(
            bootApplyStatus = prefs.bootApplyStatus,
            mitigations = buildMitigationStatuses(state.scan),
          )
        }
      }
    }
    refreshMitigations()
  }

  fun refreshMitigations() {
    viewModelScope.launch {
      mutableUiState.update { it.copy(isLoadingMitigations = true, errorMessage = null) }
      try {
        latestServiceStates = DoctorTelemetryApi.readServiceStates()
        mutableUiState.update { state ->
          state.copy(
            isLoadingMitigations = false,
            mitigations = buildMitigationStatuses(state.scan),
            errorMessage = null,
          )
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (throwable: Throwable) {
        mutableUiState.update { state ->
          state.copy(
            isLoadingMitigations = false,
            errorMessage = throwable.toKernelProfileErrorMessage(),
          )
        }
      }
    }
  }

  fun runDiagnosticScan() {
    if (mutableUiState.value.isScanning) return
    viewModelScope.launch {
      mutableUiState.update { it.copy(isScanning = true, errorMessage = null) }
      try {
        delay(UI_SETTLE_DELAY_MS)
        val (snapshot, serviceStates) = DoctorTelemetryApi.runDiagnosticScan()
        latestServiceStates = serviceStates
        mutableUiState.update { state ->
          state.copy(
            isLoadingMitigations = false,
            isScanning = false,
            scan = snapshot,
            mitigations = buildMitigationStatuses(snapshot),
            errorMessage = null,
          )
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (throwable: Throwable) {
        mutableUiState.update { state ->
          state.copy(
            isScanning = false,
            errorMessage = throwable.toKernelProfileErrorMessage(),
          )
        }
      }
    }
  }

  fun toggleMitigation(mitigationId: String) {
    val currentState = mutableUiState.value
    if (currentState.togglingMitigationId != null || currentState.verifyingMitigationId != null) return
    val status = currentState.mitigations.firstOrNull { it.mitigation.id == mitigationId } ?: return
    val shouldStart = !status.state.isRunning
    val targetState = if (shouldStart) VendorServiceState.RUNNING else VendorServiceState.STOPPED

    viewModelScope.launch {
      mutableUiState.update { it.copy(togglingMitigationId = mitigationId, errorMessage = null) }
      try {
        val nowMs = System.currentTimeMillis()
        val recentScan = currentState.scan?.takeIf { nowMs - it.scannedAtMs <= RECENT_SCAN_MAX_AGE_MS }
        val beforeSample =
          if (recentScan != null) {
            Triple(
              recentScan.display.composerCpuPct,
              recentScan.display.surfaceFlingerCpuPct,
              recentScan.display.composerProcessName,
            )
          } else {
            delay(UI_SETTLE_DELAY_MS)
            val sampled = runCatching { DoctorTelemetryApi.sampleDisplayCpu() }.getOrNull()
            Triple(sampled?.composerCpuPct, sampled?.surfaceFlingerCpuPct, sampled?.composerProcessName)
          }

        val confirmed =
          DoctorTelemetryApi.setVendorServiceRunning(
            serviceName = status.mitigation.serviceName,
            start = shouldStart,
          )
        latestServiceStates = latestServiceStates + (status.mitigation.serviceName to confirmed)

        mutableUiState.update { state ->
          state.copy(
            togglingMitigationId = null,
            verifyingMitigationId = mitigationId,
            mitigations = buildMitigationStatuses(state.scan),
          )
        }

        delay(POST_TOGGLE_SETTLE_DELAY_MS)
        val afterSample = runCatching { DoctorTelemetryApi.sampleDisplayCpu() }.getOrNull()
        verifications[mitigationId] =
          MitigationVerification(
            targetState = targetState,
            confirmedState = confirmed,
            beforeCompositorCpuPct = beforeSample.first,
            afterCompositorCpuPct = afterSample?.composerCpuPct,
            beforeSurfaceFlingerCpuPct = beforeSample.second,
            afterSurfaceFlingerCpuPct = afterSample?.surfaceFlingerCpuPct,
            measuredAtMs = System.currentTimeMillis(),
          )

        val message =
          if (confirmed == targetState) {
            "${status.mitigation.serviceName} is now ${confirmed.label.lowercase()}."
          } else {
            "${status.mitigation.serviceName} reported ${confirmed.label.lowercase()}."
          }
        mutableUiState.update { state ->
          state.copy(
            verifyingMitigationId = null,
            mitigations = buildMitigationStatuses(state.scan),
            snackbarMessage = message,
          )
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (throwable: Throwable) {
        mutableUiState.update { state ->
          state.copy(
            togglingMitigationId = null,
            verifyingMitigationId = null,
            errorMessage = throwable.toKernelProfileErrorMessage(),
          )
        }
      }
    }
  }

  fun setApplyOnBoot(
    mitigationId: String,
    enabled: Boolean,
  ) {
    viewModelScope.launch {
      preferencesRepository.setStopOnBoot(mitigationId, enabled)
    }
  }

  fun consumeSnackbar() {
    mutableUiState.update { it.copy(snackbarMessage = null) }
  }

  private fun buildMitigationStatuses(scan: DoctorScanSnapshot?): List<MitigationLiveStatus> =
    DoctorMitigations.all.mapNotNull { mitigation ->
      val serviceState = latestServiceStates[mitigation.serviceName] ?: return@mapNotNull null
      if (!serviceState.isPresent) return@mapNotNull null
      MitigationLiveStatus(
        mitigation = mitigation,
        state = serviceState,
        applyOnBoot = mitigation.id in stopOnBootIds,
        triggeredByScan = serviceState.isRunning && DoctorMitigations.matchesScan(mitigation, scan),
        lastVerification = verifications[mitigation.id],
      )
    }
}
