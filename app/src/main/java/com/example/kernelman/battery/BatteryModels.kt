package com.example.kernelman.battery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

const val BATTERY_EXPORT_SCHEMA_VERSION = 2
const val DEFAULT_MEANINGFUL_CHARGE_DELTA_PCT = 15
const val DEFAULT_MEANINGFUL_CHARGE_LEVEL_PCT = 80
const val DEFAULT_TEMP_ALERT_C = 38
val TEMP_ALERT_RANGE_C = 30..50
const val BYPASS_FCC_THRESHOLD_UA = 500_000L

enum class CycleStatus { ACTIVE, COMPLETED }

enum class PlugKind(val label: String) {
  CHARGE("Charge"),
  BYPASS("Bypass"),
  TOP_UP("Top-up"),
}

enum class WakelockKind { KWL, WAKEUP_REASON, WAKEUP_SOURCE }

enum class AnomalySeverity { WATCH, WARNING, HIGH }

enum class AnomalyRule {
  BG_DRAIN,
  SLEEP_BLOCKER,
  WAKEUP_STORM,
  POCKET_HEAT,
  HOT_CHARGING,
  SUSTAINED_HEAT_THROTTLE,
  RUNAWAY_DRAIN_SPIKE,
  BG_NETWORK_CHATTER,
  BOOST_FLOOR_PINNED,
  SYSTEM_HAL_CHATTER,
}

enum class SampleTrigger {
  SERVICE_START,
  SERVICE_STOP,
  PLUGGED,
  UNPLUGGED,
  BYPASS_CHANGED,
  SCREEN_ON,
  SCREEN_OFF,
  BATTERY_LEVEL,
  INTERVAL,
  SHUTDOWN,
  ON_DEMAND,
  EXPORT,
}

@Serializable
data class TopProcess(
  val name: String,
  val pid: Int,
  val uid: Int? = null,
  /** CPU time used since the previous process snapshot. */
  val cpuMs: Long,
  /** Average use of a single core since the previous process snapshot (100 = one core fully busy). */
  val cpuPct: Double? = null,
) {
  /** Length of the period [cpuMs] was measured over, which may reach back before the screen turned off. */
  val measuredOverMs: Long?
    get() = cpuPct?.takeIf { it > 0.0 }?.let { (cpuMs * 100.0 / it).toLong() }
}

/** One persisted telemetry checkpoint. Current and power are positive while charging, negative while discharging. */
@Serializable
data class TelemetrySample(
  val id: Long = 0L,
  val cycleId: Long? = null,
  val tsMs: Long,
  val trigger: String,
  @SerialName("pct") val capacityPct: Int? = null,
  val chargeUah: Long? = null,
  @SerialName("mV") val voltageMv: Int? = null,
  @SerialName("mA") val currentMa: Int? = null,
  @SerialName("mW") val powerMw: Int? = null,
  val batteryTempC: Double? = null,
  val cpuTempC: Double? = null,
  val cpuTempAvgC: Double? = null,
  val skinTempC: Double? = null,
  @SerialName("throttling") val isThrottling: Boolean = false,
  val screenOn: Boolean = false,
  val usbOnline: Boolean = false,
  @SerialName("charging") val isCharging: Boolean = false,
  @SerialName("bypass") val isBypass: Boolean = false,
  val elapsedRealtimeMs: Long,
  val uptimeMs: Long,
  val bootCount: Int? = null,
  @SerialName("fgPackage") val foregroundPackage: String? = null,
  val topProcesses: List<TopProcess> = emptyList(),
  /** Android's brightness setting (normally 0–255); only recorded with the screen on, like the refresh rate. */
  val screenBrightness: Int? = null,
  val refreshRateHz: Double? = null,
  /** `scaling_min_freq` / `scaling_max_freq` per CPU policy at this moment. */
  val cpuMinFreqsKhz: Map<String, Long> = emptyMap(),
  val cpuMaxFreqsKhz: Map<String, Long> = emptyMap(),
  /** Raw `msm_performance` floor (`cpu:kHz …`) while PowerHAL is requesting one, otherwise null. */
  val powerHalMinBoost: String? = null,
)

@Serializable
data class FreqShare(val freqKhz: Long, val pct: Double)

/** How one CPU cluster spent a cycle. Includes idle time, during which the kernel keeps counting the last clock. */
@Serializable
data class ClusterFreqResidency(
  val policyName: String,
  val totalMs: Long,
  /** Slowest clock the kernel offers for this cluster. */
  val lowestFreqKhz: Long,
  val avgFreqMhz: Double,
  /** Share of time spent in the fastest quarter of the cluster's clocks. */
  val highBandPct: Double,
  /** Share of screen-on readings whose minimum clock was at least twice [lowestFreqKhz]; null without readings. */
  val minPinnedPct: Double? = null,
  val topFrequencies: List<FreqShare> = emptyList(),
)

data class BatteryCycle(
  val id: Long,
  val startedAtMs: Long,
  val endedAtMs: Long? = null,
  val status: CycleStatus = CycleStatus.ACTIVE,
  val startPct: Int? = null,
  val endPct: Int? = null,
  val startChargeUah: Long? = null,
  val endChargeUah: Long? = null,
  val chargeFullUah: Long? = null,
  val chargeFullDesignUah: Long? = null,
  val hardwareCycleCount: Int? = null,
  val activeProfileId: String? = null,
  val activeProfileName: String? = null,
  val screenOnMs: Long = 0L,
  val screenOffMs: Long = 0L,
  val deepSleepMs: Long = 0L,
  val awakeScreenOffMs: Long = 0L,
  val bypassMs: Long = 0L,
  val chargingMs: Long = 0L,
  val topUpCount: Int = 0,
  val dischargePctTotal: Double = 0.0,
  val screenOnDropPct: Double = 0.0,
  val screenOffDropPct: Double = 0.0,
  val avgActiveMw: Double? = null,
  val avgStandbyMw: Double? = null,
  val batteryTempAvgC: Double? = null,
  val batteryTempPeakC: Double? = null,
  val cpuTempAvgC: Double? = null,
  val cpuTempPeakC: Double? = null,
  val skinTempPeakC: Double? = null,
  val batteryWarm38Ms: Long = 0L,
  val batteryWarm42Ms: Long = 0L,
  val throttleEventCount: Int = 0,
  val cpuFreqResidency: List<ClusterFreqResidency> = emptyList(),
) {
  /** Observed time spent running from the battery. Charging, Bypass and powered-off time are excluded. */
  val onBatteryMs: Long
    get() = screenOnMs + screenOffMs

  val observedMs: Long
    get() = onBatteryMs + bypassMs + chargingMs

  val screenOnDrainPctPerHour: Double?
    get() = ratePerHour(screenOnDropPct, screenOnMs)

  val screenOffDrainPctPerHour: Double?
    get() = ratePerHour(screenOffDropPct, screenOffMs)

  val overallDrainPctPerHour: Double?
    get() = ratePerHour(dischargePctTotal, onBatteryMs)

  val deepSleepPct: Double?
    get() = if (screenOffMs >= MIN_RATE_WINDOW_MS) (deepSleepMs * 100.0 / screenOffMs).coerceIn(0.0, 100.0) else null

  /** Estimated discharge in mAh; null when the battery's full capacity is unknown. */
  val dischargedMah: Double?
    get() = (chargeFullUah ?: chargeFullDesignUah)?.let { full -> dischargePctTotal / 100.0 * full / 1000.0 }

  private fun ratePerHour(dropPct: Double, durationMs: Long): Double? =
    if (durationMs >= MIN_RATE_WINDOW_MS) dropPct * MS_PER_HOUR / durationMs else null

  companion object {
    const val MS_PER_HOUR = 3_600_000.0
    const val MIN_RATE_WINDOW_MS = 5 * 60_000L
  }
}

@Serializable
data class PlugSession(
  val id: Long,
  val cycleId: Long? = null,
  val startedAtMs: Long,
  val endedAtMs: Long? = null,
  val kind: PlugKind,
  val endedCycle: Boolean = false,
  val startPct: Int? = null,
  val endPct: Int? = null,
  val deltaPct: Int? = null,
  val startChargeUah: Long? = null,
  val endChargeUah: Long? = null,
  val chargerType: String? = null,
  val avgWatts: Double? = null,
  val peakWatts: Double? = null,
  val avgBatteryTempC: Double? = null,
  val peakBatteryTempC: Double? = null,
  val peakCpuTempC: Double? = null,
)

@Serializable
data class HeatSpike(
  val id: Long,
  val cycleId: Long,
  val startedAtMs: Long,
  val endedAtMs: Long? = null,
  val peakBatteryTempC: Double? = null,
  val peakCpuTempC: Double? = null,
  val screenOn: Boolean,
  @SerialName("charging") val isCharging: Boolean,
  @SerialName("bypass") val isBypass: Boolean,
  val throttling: Boolean,
  @SerialName("fgPackage") val foregroundPackage: String? = null,
  val topProcesses: List<TopProcess> = emptyList(),
)

@Serializable
data class NamedDuration(
  val name: String,
  val durationMs: Long,
  val count: Int = 0,
)

/** Per-cycle usage of one UID (`processName` empty) or one native/kernel process (`processName` set). */
@Serializable
data class AppPowerUsage(
  val cycleId: Long,
  val uid: Int,
  val packageName: String? = null,
  val processName: String = "",
  val displayLabel: String? = null,
  val isSystem: Boolean = false,
  val estimatedMah: Double = 0.0,
  val drainSharePct: Double = 0.0,
  val fgCpuMs: Long = 0L,
  val bgCpuMs: Long = 0L,
  val wakelockMs: Long = 0L,
  val topWakelocks: List<NamedDuration> = emptyList(),
  val alarmWakeups: Int = 0,
  val jobMs: Long = 0L,
  val mobileBytes: Long = 0L,
  val wifiBytes: Long = 0L,
  val backgroundBytes: Long = 0L,
  val fgTimeMs: Long = 0L,
  val bgTimeMs: Long = 0L,
  val procCpuTicks: Long = 0L,
  val peakBatteryTempC: Double? = null,
  val peakCpuTempC: Double? = null,
) {
  val cpuMs: Long
    get() = fgCpuMs + bgCpuMs

  /** Fraction of this app's work done in the background, by CPU time (or by run time if CPU is unknown). */
  val backgroundFraction: Double
    get() =
      when {
        cpuMs > 0L -> bgCpuMs.toDouble() / cpuMs
        fgTimeMs + bgTimeMs > 0L -> bgTimeMs.toDouble() / (fgTimeMs + bgTimeMs)
        else -> 0.0
      }

  val backgroundSharePct: Double
    get() = drainSharePct * backgroundFraction

  val name: String
    get() = displayLabel ?: processName.ifBlank { null } ?: packageName ?: "UID $uid"
}

@Serializable
data class KernelWakelockDelta(
  val cycleId: Long,
  val kind: WakelockKind,
  val name: String,
  val durationMs: Long,
  val count: Int,
)

@Serializable
data class BatteryAnomaly(
  val id: Long = 0L,
  val cycleId: Long,
  val detectedAtMs: Long,
  val ruleId: AnomalyRule,
  val severity: AnomalySeverity,
  val uid: Int? = null,
  val packageName: String? = null,
  val processName: String? = null,
  val displayName: String? = null,
  val title: String,
  val plainSummary: String,
  val actionHint: String,
  val evidence: JsonObject = JsonObject(emptyMap()),
) {
  /** Stable identity used to keep the first detection time (and avoid re-alerting) across re-evaluations. */
  val key: String
    get() = listOf(ruleId.name, uid?.toString().orEmpty(), processName.orEmpty()).joinToString("|")
}

data class MonitorPreferences(
  val monitoringEnabled: Boolean = false,
  val startOnBoot: Boolean = true,
  val alertsEnabled: Boolean = false,
  val tempAlertEnabled: Boolean = true,
  val tempAlertC: Int = DEFAULT_TEMP_ALERT_C,
  val meaningfulChargeDeltaPct: Int = DEFAULT_MEANINGFUL_CHARGE_DELTA_PCT,
  /** 0 keeps everything forever. */
  val retentionDays: Int = 0,
)

/** Which part of the recorded history an export covers. */
sealed interface ExportScope {
  val key: String
  val label: String

  data object CurrentCycle : ExportScope {
    override val key = "current"
    override val label = "Current cycle"
  }

  data class SelectedCycles(val cycleIds: Set<Long>) : ExportScope {
    override val key = "selected_cycles"
    override val label = if (cycleIds.size == 1) "Selected cycle" else "${cycleIds.size} selected cycles"
  }

  data class LastCycles(val count: Int) : ExportScope {
    override val key = "last_${count}_cycles"
    override val label = "Last $count cycles"
  }

  data class LastDays(val days: Int) : ExportScope {
    override val key = "last_${days}_days"
    override val label = if (days == 1) "Last 24 hours" else "Last $days days"
  }

  data class CustomRange(val fromMs: Long, val toMs: Long) : ExportScope {
    override val key = "custom"
    override val label = "Custom range"
  }

  data object All : ExportScope {
    override val key = "all"
    override val label = "All recorded data"
  }

  companion object {
    private val cyclesRegex = Regex("^last_(\\d{1,4})_cycles?$")
    private val daysRegex = Regex("^last_(\\d{1,4})_days?$")
    private val idsRegex = Regex("^cycles?:(\\d+(?:,\\d+)*)$")

    /** Parses the scope names accepted by the ADB/CLI export, e.g. `last_7_days` or `cycles:4,5`. */
    fun parse(raw: String?, fromMs: Long? = null, toMs: Long? = null): ExportScope? {
      val value = raw?.trim()?.lowercase().orEmpty()
      if (value == "custom") {
        if (fromMs == null || toMs == null || toMs <= fromMs) return null
        return CustomRange(fromMs, toMs)
      }
      cyclesRegex.find(value)?.let { match ->
        return match.groupValues[1].toInt().takeIf { it > 0 }?.let(::LastCycles)
      }
      daysRegex.find(value)?.let { match ->
        return match.groupValues[1].toInt().takeIf { it > 0 }?.let(::LastDays)
      }
      idsRegex.find(value)?.let { match ->
        val ids = match.groupValues[1].split(',').mapNotNull { it.toLongOrNull() }.toSet()
        return ids.takeIf { it.isNotEmpty() }?.let(::SelectedCycles)
      }
      return when (value) {
        "", "current" -> CurrentCycle
        "all" -> All
        else -> null
      }
    }
  }
}

@Serializable
data class ExportScopeInfo(
  val key: String,
  val label: String,
  val fromMs: Long? = null,
  val toMs: Long? = null,
)

@Serializable
data class DeviceInfo(
  val manufacturer: String = "",
  val model: String = "",
  val androidRelease: String = "",
  val sdkInt: Int = 0,
  val kernelVersion: String = "",
  val batteryDesignMah: Int? = null,
  val batteryFullMah: Int? = null,
  val hardwareCycleCount: Int? = null,
  val activeProfileName: String? = null,
)

@Serializable
data class CycleExport(
  val id: Long,
  val status: CycleStatus,
  val startedAtMs: Long,
  val endedAtMs: Long? = null,
  val startPct: Int? = null,
  val endPct: Int? = null,
  val startChargeUah: Long? = null,
  val endChargeUah: Long? = null,
  val chargeFullUah: Long? = null,
  val chargeFullDesignUah: Long? = null,
  val hardwareCycleCount: Int? = null,
  val activeProfileId: String? = null,
  val activeProfileName: String? = null,
  val onBatteryMs: Long,
  val screenOnMs: Long,
  val screenOffMs: Long,
  val deepSleepMs: Long,
  val awakeScreenOffMs: Long,
  val deepSleepPct: Double? = null,
  val bypassMs: Long,
  val chargingMs: Long,
  val topUpCount: Int,
  val dischargePctTotal: Double,
  val screenOnDropPct: Double,
  val screenOffDropPct: Double,
  val overallDrainPctPerHour: Double? = null,
  val screenOnDrainPctPerHour: Double? = null,
  val screenOffDrainPctPerHour: Double? = null,
  val avgActiveMw: Double? = null,
  val avgStandbyMw: Double? = null,
  val batteryTempAvgC: Double? = null,
  val batteryTempPeakC: Double? = null,
  val cpuTempAvgC: Double? = null,
  val cpuTempPeakC: Double? = null,
  val skinTempPeakC: Double? = null,
  val batteryWarm38Ms: Long,
  val batteryWarm42Ms: Long,
  val throttleEventCount: Int,
  val cpuFreqResidency: List<ClusterFreqResidency> = emptyList(),
)

@Serializable
data class BatteryExportBundle(
  val schemaVersion: Int = BATTERY_EXPORT_SCHEMA_VERSION,
  val exportedAtMs: Long,
  val exportScope: ExportScopeInfo,
  val device: DeviceInfo,
  val cycles: List<CycleExport> = emptyList(),
  val plugSessions: List<PlugSession> = emptyList(),
  val timelineSamples: List<TelemetrySample> = emptyList(),
  val appUsage: List<AppPowerUsage> = emptyList(),
  val kernelWakelocks: List<KernelWakelockDelta> = emptyList(),
  val heatSpikes: List<HeatSpike> = emptyList(),
  val anomalies: List<BatteryAnomaly> = emptyList(),
  /** Based on the whole recorded history, because one cycle says little about ageing. */
  val healthSummary: BatteryHealthSummary? = null,
  /** Based on the whole recorded history. */
  val cycleTrends: CycleTrends? = null,
  /** Covers only the exported cycles, like [repeatOffenders]. */
  val profileComparisons: List<ProfileComparisonRow> = emptyList(),
  val repeatOffenders: List<RepeatOffender> = emptyList(),
)

/** Everything recorded for one cycle, as shown on the Battery screen. */
data class CycleDetail(
  val cycle: BatteryCycle,
  val samples: List<TelemetrySample> = emptyList(),
  val plugSessions: List<PlugSession> = emptyList(),
  val heatSpikes: List<HeatSpike> = emptyList(),
  val anomalies: List<BatteryAnomaly> = emptyList(),
  val appUsage: List<AppPowerUsage> = emptyList(),
  val kernelWakelocks: List<KernelWakelockDelta> = emptyList(),
)

data class DatabaseStats(
  val sizeBytes: Long = 0L,
  val cycleCount: Int = 0,
  val sampleCount: Int = 0,
  val plugSessionCount: Int = 0,
  val oldestMs: Long? = null,
)
