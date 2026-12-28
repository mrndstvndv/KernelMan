package com.example.kernelman.thermal

import java.util.Locale
import kotlin.math.abs

object ThermalClassifier {
  private val pseudoTokens =
    listOf(
      "bcl",
      "ibat",
      "vbat",
      "socd",
      "ocv",
      "chg-cur",
      "chg_cur",
      "ibus",
      "vbus",
      "curr",
      "volt",
      "limit",
    )

  private val skinBoardTokens =
    listOf(
      "skin",
      "quiet_therm",
      "xo-therm",
      "xo_therm",
      "board",
      "shell_",
      "neutral_therm",
      "disp_therm",
      "cpu_therm",
      "pa_therm",
      "flash_therm",
    )

  private val gpuTokens = listOf("gpu", "g3d", "mali", "adreno")

  private val cpuTokens =
    listOf(
      "cpu",
      "tsens",
      "big",
      "little",
      "core",
      "cluster",
      "soc_max",
      "mtktscpu",
      "ap_ntc",
    )

  private val batteryTokens = listOf("battery", "batt")

  private val chargingTokens = listOf("usb", "chg", "charger", "wireless", "conn_therm", "qi_therm")

  private val memoryModemTokens =
    listOf(
      "ddr",
      "mdm",
      "modem",
      "nsph",
      "tpu",
      "npu",
      "camera",
      "video",
      "wifi",
      "aoss",
    )

  private val skinPreferenceOrder =
    listOf(
      "skin",
      "quiet_therm",
      "xo-therm",
      "xo_therm",
      "neutral_therm",
      "cpu_therm",
      "board",
    )

  fun isPseudoSensor(type: String): Boolean {
    val lower = type.lowercase(Locale.ROOT)
    return pseudoTokens.any { lower.contains(it) }
  }

  fun normalizeTemperature(
    raw: Long,
    source: ThermalSource,
    isPseudoSensor: Boolean,
  ): Double? {
    if (isPseudoSensor) return null
    if (source == ThermalSource.POWER_SUPPLY) {
      return raw / 10.0
    }
    val magnitude = abs(raw)
    return when {
      magnitude >= 1500L -> raw / 1000.0
      magnitude in 150L..1499L -> raw / 10.0
      magnitude in 1L..149L -> raw.toDouble()
      else -> 0.0
    }
  }

  fun isInactiveReading(
    celsius: Double?,
    raw: Long,
    isPseudoSensor: Boolean,
  ): Boolean {
    if (isPseudoSensor || celsius == null) return true
    if (raw == 0L) return true
    return celsius < -20.0 || celsius > 130.0
  }

  fun classifyCategory(name: String, source: ThermalSource): ThermalCategory {
    val lower = name.lowercase(Locale.ROOT)
    if (source == ThermalSource.POWER_SUPPLY) {
      return when {
        lower.contains("batt") -> ThermalCategory.BATTERY
        lower.contains("usb") ||
          lower.contains("chg") ||
          lower.contains("charger") ||
          lower.contains("wireless") ||
          lower == "dc" ||
          lower == "ac" -> ThermalCategory.CHARGING
        else -> ThermalCategory.OTHER
      }
    }

    if (skinBoardTokens.any { lower.contains(it) }) {
      return ThermalCategory.SKIN_BOARD
    }
    if (gpuTokens.any { lower.contains(it) }) {
      return ThermalCategory.GPU
    }
    if (cpuTokens.any { lower.contains(it) } ||
      lower == "mid" ||
      lower.startsWith("mid_") ||
      lower.startsWith("mid-") ||
      lower.endsWith("_mid") ||
      lower.endsWith("-mid")
    ) {
      return ThermalCategory.CPU
    }
    if (batteryTokens.any { lower.contains(it) }) {
      return ThermalCategory.BATTERY
    }
    if (chargingTokens.any { lower.contains(it) }) {
      return ThermalCategory.CHARGING
    }
    if (memoryModemTokens.any { lower.contains(it) }) {
      return ThermalCategory.MEMORY_MODEM
    }
    if (lower.contains("pmic") ||
      ((lower.startsWith("pm8") || lower.startsWith("pm7") || lower.startsWith("pmr") || lower.startsWith("pmx")) &&
        (lower.contains("_tz") || lower.contains("-tz") || lower.contains("therm")))
    ) {
      return ThermalCategory.PMIC
    }
    return ThermalCategory.OTHER
  }

  fun computeSummary(sensors: List<ThermalSensor>): ThermalSummary {
    val activeSensors = sensors.filter { !it.isPseudoSensor && !it.isInactive && it.celsius != null }

    val cpuSensors = activeSensors.filter { it.category == ThermalCategory.CPU }
    val cpuItem =
      cpuSensors.maxByOrNull { it.celsius!! }?.let { maxSensor ->
        ThermalSummaryItem(
          celsius = maxSensor.celsius!!,
          sensorName = maxSensor.name,
          sensorId = maxSensor.id,
          averageCelsius = cpuSensors.map { it.celsius!! }.average(),
        )
      }

    val gpuItem =
      activeSensors
        .filter { it.category == ThermalCategory.GPU }
        .maxByOrNull { it.celsius!! }
        ?.let { maxSensor ->
          ThermalSummaryItem(
            celsius = maxSensor.celsius!!,
            sensorName = maxSensor.name,
            sensorId = maxSensor.id,
          )
        }

    val batterySensors = activeSensors.filter { it.category == ThermalCategory.BATTERY }
    val batterySelected =
      selectPreferredBatterySensor(batterySensors)
        ?: batterySensors.maxByOrNull { it.celsius!! }
    val batteryItem =
      batterySelected?.let { sensor ->
        ThermalSummaryItem(
          celsius = sensor.celsius!!,
          sensorName = sensor.name,
          sensorId = sensor.id,
        )
      }

    val skinSensors = activeSensors.filter { it.category == ThermalCategory.SKIN_BOARD }
    val skinSelected =
      selectPreferredSkinSensor(skinSensors)
        ?: skinSensors.maxByOrNull { it.celsius!! }
    val skinItem =
      skinSelected?.let { sensor ->
        ThermalSummaryItem(
          celsius = sensor.celsius!!,
          sensorName = sensor.name,
          sensorId = sensor.id,
        )
      }

    return ThermalSummary(
      cpu = cpuItem,
      gpu = gpuItem,
      battery = batteryItem,
      skinBoard = skinItem,
    )
  }

  internal fun selectPreferredBatterySensor(batterySensors: List<ThermalSensor>): ThermalSensor? =
    batterySensors.firstOrNull {
      it.source == ThermalSource.POWER_SUPPLY && it.name.equals("battery", ignoreCase = true)
    }
      ?: batterySensors.firstOrNull {
        it.source == ThermalSource.THERMAL_ZONE &&
          (it.name.equals("battery", ignoreCase = true) || it.name.equals("batt_therm", ignoreCase = true))
      }

  internal fun selectPreferredSkinSensor(skinSensors: List<ThermalSensor>): ThermalSensor? =
    skinPreferenceOrder
      .asSequence()
      .mapNotNull { preferredToken ->
        skinSensors.firstOrNull { it.name.equals(preferredToken, ignoreCase = true) }
          ?: skinSensors.firstOrNull { it.name.contains(preferredToken, ignoreCase = true) }
      }
      .firstOrNull()

  fun activeThrottlingDevices(coolingDevices: List<CoolingState>): List<CoolingState> =
    coolingDevices.filter(CoolingState::isActivelyThrottling)

  fun computeCpuUsagePercent(
    previous: CpuStatCounters?,
    current: CpuStatCounters?,
  ): Float? {
    if (previous == null || current == null) return null
    val deltaTotal = current.total - previous.total
    if (deltaTotal <= 0L) return null
    val deltaBusy = (current.busy - previous.busy).coerceAtLeast(0L)
    return ((deltaBusy.toDouble() / deltaTotal.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
  }

  fun severityFor(
    celsius: Double,
    category: ThermalCategory,
  ): ThermalSeverity =
    when (category) {
      ThermalCategory.BATTERY ->
        when {
          celsius >= 45.0 -> ThermalSeverity.HOT
          celsius >= 42.0 -> ThermalSeverity.WARM
          else -> ThermalSeverity.NORMAL
        }
      ThermalCategory.SKIN_BOARD,
      ThermalCategory.CHARGING ->
        when {
          celsius >= 45.0 -> ThermalSeverity.HOT
          celsius >= 40.0 -> ThermalSeverity.WARM
          else -> ThermalSeverity.NORMAL
        }
      else ->
        when {
          celsius >= 80.0 -> ThermalSeverity.HOT
          celsius >= 65.0 -> ThermalSeverity.WARM
          else -> ThermalSeverity.NORMAL
        }
    }

  fun formatTemperature(
    celsius: Double,
    useFahrenheit: Boolean,
  ): String {
    val value = if (useFahrenheit) (celsius * 9.0 / 5.0) + 32.0 else celsius
    val unit = if (useFahrenheit) "°F" else "°C"
    return String.format(Locale.US, "%.1f %s", value, unit)
  }
}
