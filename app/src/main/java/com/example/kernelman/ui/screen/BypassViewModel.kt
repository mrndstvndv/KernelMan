package com.example.kernelman.ui.screen

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelman.bypass.BypassApi
import com.example.kernelman.bypass.BypassError
import com.example.kernelman.bypass.BypassException
import com.example.kernelman.bypass.BypassMode
import com.example.kernelman.bypass.BypassModuleManager
import com.example.kernelman.bypass.BypassStatus
import com.example.kernelman.bypass.BypassTileService
import com.example.kernelman.bypass.BypassUiState
import com.example.kernelman.bypass.InstalledAppInfo
import com.example.kernelman.bypass.ModuleInstallState
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BypassChooserMode(val label: String) {
  OFF("Off"),
  AUTO("Auto"),
  ON("On"),
}

internal fun resolveBypassChooserMode(status: BypassStatus): BypassChooserMode =
  when {
    status.bypassMode == BypassMode.ON -> BypassChooserMode.ON
    status.isAutoGameBypassEnabled -> BypassChooserMode.AUTO
    else -> BypassChooserMode.OFF
  }

class BypassViewModel(application: Application) : AndroidViewModel(application) {
  private companion object {
    const val tag = "BypassViewModel"
    const val POLL_INTERVAL_MS = 2_000L
    const val FULL_REFRESH_EVERY_TICKS = 10
  }

  private val mutableUiState = MutableStateFlow(BypassUiState())
  val uiState: StateFlow<BypassUiState> = mutableUiState.asStateFlow()

  private val mutableSnackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
  val snackbarMessages: SharedFlow<String> = mutableSnackbarMessages.asSharedFlow()

  private var screenActive = false
  private var pollingJob: Job? = null
  private var appsLoaded = false

  fun setScreenActive(active: Boolean) {
    if (screenActive == active) return
    screenActive = active
    if (active) {
      startPolling()
    } else {
      stopPolling()
    }
  }

  fun refreshAll() {
    viewModelScope.launch {
      pollFullState()
    }
  }

  fun recheckConflict() {
    viewModelScope.launch {
      try {
        val conflict = BypassModuleManager.checkCrDroidChargingControlEnabled()
        mutableUiState.update { it.copy(crDroidConflictDetected = conflict) }
        mutableSnackbarMessages.tryEmit(
          if (conflict) "crDroid Charging Control is still enabled." else "No crDroid conflict detected.",
        )
      } catch (e: BypassException) {
        mutableSnackbarMessages.tryEmit(e.error.summary)
      }
    }
  }

  fun installOrUpdateModule() {
    runAction {
      val newState = BypassModuleManager.installModule(getApplication<Application>().applicationContext)
      val status = runCatching { BypassApi.fetchStatus(useModuleCli = newState.isActive()) }.getOrNull()
      mutableUiState.update { state ->
        state.copy(
          moduleState = newState,
          status = status ?: state.status,
          showRebootPrompt = newState is ModuleInstallState.PendingReboot,
          errorMessage = null,
        )
      }
      mutableSnackbarMessages.tryEmit(
        if (newState is ModuleInstallState.PendingReboot) {
          "Module ${newState.stagedVersion} staged. Reboot to activate."
        } else {
          "Module installed."
        },
      )
    }
  }

  fun uninstallModule() {
    runAction {
      val newState = BypassModuleManager.uninstallModule()
      val status = runCatching { BypassApi.fetchStatus(useModuleCli = false) }.getOrNull()
      mutableUiState.update { state ->
        state.copy(
          moduleState = newState,
          status = status ?: state.status,
          errorMessage = null,
        )
      }
      mutableSnackbarMessages.tryEmit("Module marked for removal and normal charging restored.")
    }
  }

  fun rebootDevice() {
    runAction {
      mutableUiState.update { it.copy(showRebootPrompt = false) }
      BypassModuleManager.rebootDevice()
    }
  }

  fun dismissRebootPrompt() {
    mutableUiState.update { it.copy(showRebootPrompt = false) }
  }

  fun selectChooserMode(mode: BypassChooserMode) {
    val current = mutableUiState.value.status
    runAction {
      val msg =
        when (mode) {
          BypassChooserMode.OFF -> {
            if (current?.bypassMode == BypassMode.ON) {
              BypassApi.setManualBypass(false)
            }
            if (current?.isAutoGameBypassEnabled == true) {
              BypassApi.setAutoGameBypass(false)
            }
            if (current?.bypassMode == BypassMode.LIMIT) {
              "Auto game bypass off · Charge limit active"
            } else {
              "Bypass off — normal charging"
            }
          }

          BypassChooserMode.AUTO -> {
            if (current?.bypassMode == BypassMode.ON) {
              BypassApi.setManualBypass(false)
            }
            if (current?.isAutoGameBypassEnabled != true) {
              BypassApi.setAutoGameBypass(true)
            }
            "Auto game bypass enabled"
          }

          BypassChooserMode.ON -> {
            BypassApi.setManualBypass(true)
            "Bypass always on"
          }
        }
      refreshStatusOnly()
      BypassTileService.requestListeningState(getApplication())
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun setChargeLimitEnabled(enabled: Boolean, limitPct: Int) {
    val clamped = limitPct.coerceIn(50, 95)
    runAction {
      val msg =
        if (enabled) {
          BypassApi.setChargeLimit(clamped)
        } else {
          BypassApi.setManualBypass(false)
          "Charge limit disabled"
        }
      refreshStatusOnly()
      BypassTileService.requestListeningState(getApplication())
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun applyChargeLimit(limitPct: Int) {
    runAction {
      val msg = BypassApi.setChargeLimit(limitPct.coerceIn(50, 95))
      refreshStatusOnly()
      BypassTileService.requestListeningState(getApplication())
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun updateThermalLimits(maxTempC: Int, resumeTempC: Int) {
    val clampedMax = maxTempC.coerceIn(38, 45)
    val clampedResume = resumeTempC.coerceIn(34, (clampedMax - 1).coerceAtLeast(34))
    runAction {
      val current = mutableUiState.value.status
      val currentMax = current?.maxTempC ?: 42
      val currentResume = current?.resumeTempC ?: 38

      // Order updates so RESUME_TEMP_C < MAX_TEMP_C always holds at every intermediate step
      if (clampedMax <= currentResume) {
        if (clampedResume != currentResume) {
          BypassApi.setConfigValue("RESUME_TEMP_C", clampedResume)
        }
        if (clampedMax != currentMax) {
          BypassApi.setConfigValue("MAX_TEMP_C", clampedMax)
        }
      } else {
        if (clampedMax != currentMax) {
          BypassApi.setConfigValue("MAX_TEMP_C", clampedMax)
        }
        if (clampedResume != currentResume) {
          BypassApi.setConfigValue("RESUME_TEMP_C", clampedResume)
        }
      }
      refreshStatusOnly()
      mutableSnackbarMessages.tryEmit("Thermal limits updated (${clampedMax}°C cutoff / ${clampedResume}°C resume)")
    }
  }

  fun setBypassFccFloor(fccUa: Int) {
    runAction {
      val msg = BypassApi.setConfigValue("BYPASS_FCC", fccUa)
      refreshStatusOnly()
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun emergencyRestore() {
    runAction {
      val msg = BypassApi.emergencyRestore()
      refreshStatusOnly()
      BypassTileService.requestListeningState(getApplication())
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun toggleDaemon() {
    val running = mutableUiState.value.status?.isDaemonRunning == true
    runAction {
      val msg = if (running) BypassApi.stopDaemon() else BypassApi.startDaemon()
      refreshStatusOnly()
      BypassTileService.requestListeningState(getApplication())
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun removeGamePackage(pkg: String) {
    runAction {
      val msg = BypassApi.removeGamePackage(pkg)
      refreshStatusOnly()
      mutableSnackbarMessages.tryEmit(msg)
    }
  }

  fun applySelectedGamePackages(selectedPackages: Set<String>) {
    val current = mutableUiState.value.status?.gamePackageList?.toSet().orEmpty()
    val toAdd = (selectedPackages - current).sorted()
    val toRemove = (current - selectedPackages).sorted()
    if (toAdd.isEmpty() && toRemove.isEmpty()) return

    runAction {
      toAdd.forEach { pkg -> BypassApi.addGamePackage(pkg) }
      toRemove.forEach { pkg -> BypassApi.removeGamePackage(pkg) }
      refreshStatusOnly()
      val summary =
        buildList {
          if (toAdd.isNotEmpty()) add("added ${toAdd.size}")
          if (toRemove.isNotEmpty()) add("removed ${toRemove.size}")
        }.joinToString(", ")
      mutableSnackbarMessages.tryEmit("Updated game list ($summary)")
    }
  }

  fun ensureInstalledAppsLoaded() {
    if (appsLoaded || mutableUiState.value.isLoadingApps) return
    viewModelScope.launch {
      mutableUiState.update { it.copy(isLoadingApps = true) }
      val apps =
        withContext(Dispatchers.IO) {
          queryLaunchableApps(getApplication<Application>().packageManager)
        }
      appsLoaded = true
      mutableUiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
    }
  }

  fun refreshDaemonLog() {
    if (mutableUiState.value.isLoadingLog) return
    viewModelScope.launch {
      mutableUiState.update { it.copy(isLoadingLog = true) }
      try {
        val log = BypassApi.fetchDaemonLogTail(lines = 40)
        mutableUiState.update { it.copy(daemonLogTail = log, isLoadingLog = false) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: BypassException) {
        mutableUiState.update { it.copy(isLoadingLog = false) }
        mutableSnackbarMessages.tryEmit(e.error.summary)
      } catch (t: Throwable) {
        mutableUiState.update { it.copy(isLoadingLog = false) }
        mutableSnackbarMessages.tryEmit(t.message ?: "Failed to read daemon log.")
      }
    }
  }

  private fun startPolling() {
    pollingJob?.cancel()
    pollingJob =
      viewModelScope.launch {
        var tick = 0
        while (isActive && screenActive) {
          if (tick % FULL_REFRESH_EVERY_TICKS == 0) {
            pollFullState()
          } else {
            pollTelemetryTick()
          }
          tick++
          delay(POLL_INTERVAL_MS)
        }
      }
  }

  private fun stopPolling() {
    pollingJob?.cancel()
    pollingJob = null
  }

  private suspend fun pollFullState() {
    try {
      val moduleState = BypassModuleManager.getModuleState()
      val conflict = BypassModuleManager.checkCrDroidChargingControlEnabled()
      val status = BypassApi.fetchStatus(useModuleCli = moduleState.isActive())
      mutableUiState.update { state ->
        state.copy(
          isLoading = false,
          moduleState = moduleState,
          crDroidConflictDetected = conflict,
          status = status,
          errorMessage = null,
        )
      }
    } catch (c: CancellationException) {
      throw c
    } catch (e: BypassException) {
      val stopLoop = e.error is BypassError.RootUnavailable
      mutableUiState.update { state ->
        state.copy(
          isLoading = false,
          errorMessage = e.error.summary,
        )
      }
      if (stopLoop) stopPolling()
    } catch (t: Throwable) {
      Log.w(tag, "pollFullState failed", t)
      mutableUiState.update { state ->
        state.copy(
          isLoading = false,
          errorMessage = t.message ?: "Failed to load bypass status.",
        )
      }
    }
  }

  private suspend fun pollTelemetryTick() {
    if (mutableUiState.value.isActionInFlight) return
    try {
      refreshStatusOnly()
    } catch (c: CancellationException) {
      throw c
    } catch (e: BypassException) {
      mutableUiState.update { it.copy(errorMessage = e.error.summary) }
      if (e.error is BypassError.RootUnavailable) stopPolling()
    } catch (t: Throwable) {
      Log.w(tag, "pollTelemetryTick failed", t)
    }
  }

  private suspend fun refreshStatusOnly() {
    val active = mutableUiState.value.moduleState.isActive()
    val status = BypassApi.fetchStatus(useModuleCli = active)
    mutableUiState.update { state ->
      state.copy(
        isLoading = false,
        status = status,
        errorMessage = null,
      )
    }
  }

  private fun runAction(block: suspend () -> Unit) {
    if (mutableUiState.value.isActionInFlight) return
    viewModelScope.launch {
      mutableUiState.update { it.copy(isActionInFlight = true, errorMessage = null) }
      try {
        block()
      } catch (c: CancellationException) {
        throw c
      } catch (e: BypassException) {
        mutableSnackbarMessages.tryEmit(e.error.summary)
        if (e.error is BypassError.RootUnavailable) {
          mutableUiState.update { it.copy(errorMessage = e.error.summary) }
        }
      } catch (t: Throwable) {
        Log.e(tag, "Action failed", t)
        mutableSnackbarMessages.tryEmit(t.message ?: "Action failed.")
      } finally {
        mutableUiState.update { it.copy(isActionInFlight = false) }
      }
    }
  }

  private fun ModuleInstallState.isActive(): Boolean =
    when (this) {
      is ModuleInstallState.Installed -> !isDisabled && !isPendingRemove
      is ModuleInstallState.PendingReboot -> activeVersion != null
      is ModuleInstallState.NotInstalled -> false
    }

  private fun queryLaunchableApps(pm: PackageManager): List<InstalledAppInfo> {
    val launcherIntent =
      Intent(Intent.ACTION_MAIN, null).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
      }
    val resolved =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcherIntent, 0)
      }

    val seen = LinkedHashMap<String, InstalledAppInfo>()
    for (info in resolved) {
      val appInfo = info.activityInfo?.applicationInfo ?: continue
      val pkg = appInfo.packageName ?: continue
      if (pkg in seen) continue
      val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()?.ifBlank { pkg } ?: pkg
      val isGame = isApplicationGame(appInfo)
      seen[pkg] = InstalledAppInfo(packageName = pkg, label = label, isGame = isGame)
    }

    return seen.values.sortedWith(
      compareByDescending<InstalledAppInfo> { it.isGame }
        .thenBy { it.label.lowercase(Locale.ROOT) }
        .thenBy { it.packageName },
    )
  }

  private fun isApplicationGame(appInfo: ApplicationInfo): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && appInfo.category == ApplicationInfo.CATEGORY_GAME) {
      return true
    }
    @Suppress("DEPRECATION")
    return (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
  }

  override fun onCleared() {
    stopPolling()
    super.onCleared()
  }
}
