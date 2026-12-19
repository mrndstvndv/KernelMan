package com.example.kernelman.ui.screen

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelman.thermal.CpuStatCounters
import com.example.kernelman.thermal.DefaultOverlayItems
import com.example.kernelman.thermal.DefaultOverlayTextSizeSp
import com.example.kernelman.thermal.OverlayMetricItem
import com.example.kernelman.thermal.OverlayPreferencesRepository
import com.example.kernelman.thermal.ThermalApi
import com.example.kernelman.thermal.ThermalCategory
import com.example.kernelman.thermal.ThermalClassifier
import com.example.kernelman.thermal.ThermalError
import com.example.kernelman.thermal.ThermalException
import com.example.kernelman.thermal.ThermalSensor
import com.example.kernelman.thermal.ThermalSnapshot
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class RefreshInterval(val label: String, val millis: Long) {
  MS_500("500 ms", 500L),
  SEC_1("1 s", 1_000L),
  SEC_2("2 s", 2_000L),
  SEC_5("5 s", 5_000L),
}

data class LiveSparklines(
  val cpuUsage: List<Float> = emptyList(),
  val cpuTemp: List<Float> = emptyList(),
  val gpuLoad: List<Float> = emptyList(),
  val gpuTemp: List<Float> = emptyList(),
  val ramUsedPercent: List<Float> = emptyList(),
  val batteryTemp: List<Float> = emptyList(),
  val batteryWatts: List<Float> = emptyList(),
) {
  fun append(
    cpuUsagePercent: Float?,
    snapshot: ThermalSnapshot,
    maxSamples: Int = MAX_SPARKLINE_SAMPLES,
  ): LiveSparklines =
    copy(
      cpuUsage = appendSample(cpuUsage, cpuUsagePercent, maxSamples),
      cpuTemp = appendSample(cpuTemp, snapshot.summary.cpu?.celsius?.toFloat(), maxSamples),
      gpuLoad = appendSample(gpuLoad, snapshot.gpu?.busyPercent, maxSamples),
      gpuTemp = appendSample(gpuTemp, snapshot.summary.gpu?.celsius?.toFloat(), maxSamples),
      ramUsedPercent = appendSample(ramUsedPercent, snapshot.memory?.usedPercent, maxSamples),
      batteryTemp = appendSample(batteryTemp, snapshot.summary.battery?.celsius?.toFloat(), maxSamples),
      batteryWatts = appendSample(batteryWatts, snapshot.battery?.powerWatts?.toFloat(), maxSamples),
    )

  companion object {
    const val MAX_SPARKLINE_SAMPLES = 60

    private fun appendSample(
      existing: List<Float>,
      sample: Float?,
      maxSamples: Int,
    ): List<Float> {
      if (sample == null || sample.isNaN() || sample.isInfinite()) return existing
      val updated = existing + sample
      return if (updated.size > maxSamples) updated.takeLast(maxSamples) else updated
    }
  }
}

data class ThermalUiState(
  val isLoading: Boolean = true,
  val snapshot: ThermalSnapshot = ThermalSnapshot(),
  val cpuUsagePercent: Float? = null,
  val sparklines: LiveSparklines = LiveSparklines(),
  val isPaused: Boolean = false,
  val refreshInterval: RefreshInterval = RefreshInterval.SEC_1,
  val useFahrenheit: Boolean = false,
  val showInactiveAndRaw: Boolean = false,
  val selectedCategory: ThermalCategory? = null,
  val searchQuery: String = "",
  val overlayItems: List<OverlayMetricItem> = DefaultOverlayItems,
  val overlayTextSizeSp: Float = DefaultOverlayTextSizeSp,
  val errorMessage: String? = null,
) {
  val filteredSensors: List<ThermalSensor>
    get() {
      val query = searchQuery.trim().lowercase(Locale.ROOT)
      return snapshot.sensors.filter { sensor ->
        val visibleByStatus = showInactiveAndRaw || (!sensor.isPseudoSensor && !sensor.isInactive)
        val matchesCategory = selectedCategory == null || sensor.category == selectedCategory
        val matchesQuery =
          query.isEmpty() ||
            sensor.name.lowercase(Locale.ROOT).contains(query) ||
            sensor.id.lowercase(Locale.ROOT).contains(query) ||
            sensor.category.label.lowercase(Locale.ROOT).contains(query)
        visibleByStatus && matchesCategory && matchesQuery
      }
    }
}

class ThermalViewModel(application: Application) : AndroidViewModel(application) {
  private val overlayPrefsRepository = OverlayPreferencesRepository(application.applicationContext)
  private val mutableUiState = MutableStateFlow(ThermalUiState())
  val uiState: StateFlow<ThermalUiState> = mutableUiState.asStateFlow()

  private var screenActive = false
  private var pollingJob: Job? = null
  private var previousCpuCounters: CpuStatCounters? = null

  init {
    viewModelScope.launch {
      overlayPrefsRepository.preferences.collect { prefs ->
        val matchedInterval =
          RefreshInterval.entries.firstOrNull { it.millis == prefs.intervalMs }
            ?: mutableUiState.value.refreshInterval
        val intervalChanged = matchedInterval != mutableUiState.value.refreshInterval
        mutableUiState.update {
          it.copy(
            overlayItems = prefs.selectedItems,
            overlayTextSizeSp = prefs.textSizeSp,
            useFahrenheit = prefs.useFahrenheit,
            refreshInterval = matchedInterval,
          )
        }
        if (intervalChanged && screenActive && !mutableUiState.value.isPaused) {
          startPolling()
        }
      }
    }
  }

  fun toggleOverlayItem(item: OverlayMetricItem) {
    viewModelScope.launch {
      overlayPrefsRepository.toggleItem(item)
    }
  }

  fun setOverlayTextSizeSp(sizeSp: Float) {
    viewModelScope.launch {
      overlayPrefsRepository.setTextSizeSp(sizeSp)
    }
  }

  fun resetOverlayItems() {
    viewModelScope.launch {
      overlayPrefsRepository.resetDefaults()
    }
  }

  fun setScreenActive(active: Boolean) {
    if (screenActive == active) return
    screenActive = active
    if (active && !mutableUiState.value.isPaused) {
      startPolling()
    } else {
      stopPolling()
    }
  }

  fun togglePause() {
    val nextPaused = !mutableUiState.value.isPaused
    mutableUiState.update { it.copy(isPaused = nextPaused) }
    if (!nextPaused && screenActive) {
      startPolling()
    } else {
      stopPolling()
    }
  }

  fun setRefreshInterval(interval: RefreshInterval) {
    if (mutableUiState.value.refreshInterval == interval) return
    mutableUiState.update { it.copy(refreshInterval = interval) }
    viewModelScope.launch {
      overlayPrefsRepository.setIntervalMs(interval.millis)
    }
    if (screenActive && !mutableUiState.value.isPaused) {
      startPolling()
    }
  }

  fun toggleUnit() {
    val nextUseFahrenheit = !mutableUiState.value.useFahrenheit
    mutableUiState.update { it.copy(useFahrenheit = nextUseFahrenheit) }
    viewModelScope.launch {
      overlayPrefsRepository.setUseFahrenheit(nextUseFahrenheit)
    }
  }

  fun setShowInactiveAndRaw(show: Boolean) {
    mutableUiState.update { it.copy(showInactiveAndRaw = show) }
  }

  fun selectCategory(category: ThermalCategory?) {
    mutableUiState.update { it.copy(selectedCategory = category) }
  }

  fun setSearchQuery(query: String) {
    mutableUiState.update { it.copy(searchQuery = query) }
  }

  fun retry() {
    mutableUiState.update { it.copy(isLoading = true, isPaused = false, errorMessage = null) }
    if (screenActive) {
      startPolling()
    } else {
      viewModelScope.launch { pollOnce() }
    }
  }

  private fun startPolling() {
    pollingJob?.cancel()
    pollingJob =
      viewModelScope.launch {
        while (isActive && screenActive && !mutableUiState.value.isPaused) {
          pollOnce()
          delay(mutableUiState.value.refreshInterval.millis)
        }
      }
  }

  private fun stopPolling() {
    pollingJob?.cancel()
    pollingJob = null
  }

  private suspend fun pollOnce() {
    try {
      val snapshot = ThermalApi.readSnapshot()
      val cpuUsage = ThermalClassifier.computeCpuUsagePercent(previousCpuCounters, snapshot.cpuTotalCounters)
      previousCpuCounters = snapshot.cpuTotalCounters
      mutableUiState.update { state ->
        state.copy(
          isLoading = false,
          snapshot = snapshot,
          cpuUsagePercent = cpuUsage,
          sparklines = state.sparklines.append(cpuUsage, snapshot),
          errorMessage = null,
        )
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (exception: ThermalException) {
      val message = exception.error.summary
      val shouldPause = exception.error is ThermalError.RootUnavailable
      mutableUiState.update { state ->
        state.copy(
          isLoading = false,
          isPaused = if (shouldPause) true else state.isPaused,
          errorMessage = message,
        )
      }
      if (shouldPause) {
        stopPolling()
      }
    } catch (throwable: Throwable) {
      mutableUiState.update { state ->
        state.copy(
          isLoading = false,
          errorMessage = throwable.message ?: "Failed to read system telemetry.",
        )
      }
    }
  }

  override fun onCleared() {
    stopPolling()
    super.onCleared()
  }
}
