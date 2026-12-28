package com.example.kernelman.thermal

enum class ThermalCategory(val label: String) {
  CPU("CPU"),
  GPU("GPU"),
  BATTERY("Battery"),
  SKIN_BOARD("Board / Skin"),
  CHARGING("Charging / USB"),
  MEMORY_MODEM("Memory / Modem"),
  PMIC("PMIC"),
  OTHER("Other"),
}

enum class ThermalSource {
  THERMAL_ZONE,
  POWER_SUPPLY,
  HWMON,
}

enum class ThermalSeverity {
  NORMAL,
  WARM,
  HOT,
}

data class ThermalSensor(
  val id: String,
  val name: String,
  val source: ThermalSource,
  val category: ThermalCategory,
  val rawValue: Long,
  val celsius: Double?,
  val isPseudoSensor: Boolean,
  val isInactive: Boolean,
)

data class CoolingState(
  val id: String,
  val type: String,
  val curState: Int,
  val maxState: Int,
) {
  val isBacklight: Boolean
    get() = type.contains("backlight", ignoreCase = true)

  val isActivelyThrottling: Boolean
    get() = curState > 0 && !isBacklight
}

data class ThermalSummaryItem(
  val celsius: Double,
  val sensorName: String,
  val sensorId: String,
  val averageCelsius: Double? = null,
)

data class ThermalSummary(
  val cpu: ThermalSummaryItem? = null,
  val gpu: ThermalSummaryItem? = null,
  val battery: ThermalSummaryItem? = null,
  val skinBoard: ThermalSummaryItem? = null,
)

data class CpuStatCounters(
  val busy: Long,
  val total: Long,
)

data class CpuClusterStat(
  val policyName: String,
  val curFreqKhz: Long?,
  val minFreqKhz: Long?,
  val maxFreqKhz: Long?,
  val governor: String?,
  val relatedCpus: String?,
)

data class GpuLiveStat(
  val source: String,
  val curFreqMhz: Double?,
  val maxFreqMhz: Double?,
  val busyPercent: Float?,
)

data class MemoryLiveStat(
  val totalKb: Long,
  val availableKb: Long,
  val swapTotalKb: Long,
  val swapFreeKb: Long,
) {
  val usedKb: Long
    get() = (totalKb - availableKb).coerceAtLeast(0L)

  val swapUsedKb: Long
    get() = (swapTotalKb - swapFreeKb).coerceAtLeast(0L)

  val usedPercent: Float?
    get() = if (totalKb > 0L) ((usedKb.toDouble() / totalKb.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f) else null
}

data class ZramLiveStat(
  val origDataSizeBytes: Long,
  val comprDataSizeBytes: Long,
  val memUsedTotalBytes: Long,
) {
  val compressionRatio: Double?
    get() = if (comprDataSizeBytes > 0L) origDataSizeBytes.toDouble() / comprDataSizeBytes.toDouble() else null
}

data class BatteryLiveStat(
  val capacityPercent: Int?,
  val status: String?,
  val voltageVolts: Double?,
  val currentAmps: Double?,
  val powerWatts: Double?,
  val tempCelsius: Double?,
  val usbOnline: Boolean? = null,
  val constantChargeCurrentUa: Long? = null,
  val rawCurrentUa: Long? = null,
)

data class ThermalSnapshot(
  val sensors: List<ThermalSensor> = emptyList(),
  val coolingDevices: List<CoolingState> = emptyList(),
  val summary: ThermalSummary = ThermalSummary(),
  val cpuTotalCounters: CpuStatCounters? = null,
  val cpuClusters: List<CpuClusterStat> = emptyList(),
  val gpu: GpuLiveStat? = null,
  val memory: MemoryLiveStat? = null,
  val zram: ZramLiveStat? = null,
  val battery: BatteryLiveStat? = null,
  val timestampMs: Long = 0L,
)

data class OverlaySensorPath(
  val id: String,
  val name: String,
  val source: ThermalSource,
  val tempPath: String,
)

sealed interface OverlayGpuPath {
  data class Kgsl(
    val hasClockMhz: Boolean = true,
    val hasBusyPercent: Boolean = true,
  ) : OverlayGpuPath

  data class Devfreq(
    val dirPath: String,
    val hasCurFreq: Boolean = true,
  ) : OverlayGpuPath

  data object None : OverlayGpuPath
}

data class OverlaySysfsPaths(
  val cpuSensors: List<OverlaySensorPath> = emptyList(),
  val gpuSensors: List<OverlaySensorPath> = emptyList(),
  val batterySensors: List<OverlaySensorPath> = emptyList(),
  val skinBoardSensors: List<OverlaySensorPath> = emptyList(),
  val gpuPath: OverlayGpuPath = OverlayGpuPath.None,
)

data class OverlaySnapshotResult(
  val snapshot: ThermalSnapshot,
  val paths: OverlaySysfsPaths?,
)

sealed interface ThermalError {
  val summary: String

  data object RootUnavailable : ThermalError {
    override val summary = "Live stats & temperature monitoring require root."
  }

  data class RootCommandFailed(val command: String, val exitCode: Int, val stderr: String) : ThermalError {
    override val summary = buildString {
      append("Failed to read system telemetry")
      if (stderr.isNotBlank()) append(": $stderr")
      append(" (exit=$exitCode)")
    }
  }

  data class Unknown(val throwable: Throwable) : ThermalError {
    override val summary = throwable.message ?: "Unknown telemetry error."
  }
}

class ThermalException(val error: ThermalError, cause: Throwable? = null) : Exception(error.summary, cause)
