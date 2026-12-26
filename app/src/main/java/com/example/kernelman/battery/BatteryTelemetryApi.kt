package com.example.kernelman.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import com.example.kernelman.bypass.BypassMode
import com.example.kernelman.bypass.BypassModuleManager
import com.example.kernelman.cpu.CpuException
import com.example.kernelman.cpu.RootShell
import com.example.kernelman.thermal.CoolingState
import com.example.kernelman.thermal.ThermalApi
import com.example.kernelman.thermal.ThermalCategory
import com.example.kernelman.thermal.ThermalClassifier
import com.example.kernelman.thermal.ThermalSnapshot
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Raw values of one fast-tier read, before being merged with Android's own battery information. */
data class FastReading(
  val capacityPct: Int? = null,
  val status: String? = null,
  val chargeUah: Long? = null,
  val chargeFullUah: Long? = null,
  val chargeFullDesignUah: Long? = null,
  val hardwareCycleCount: Int? = null,
  val voltageMv: Int? = null,
  val currentRaw: Long? = null,
  val batteryTempC: Double? = null,
  val fccUa: Long? = null,
  val usbOnline: Boolean? = null,
  val otherSupplyOnline: Boolean = false,
  val chargerType: String? = null,
  val foregroundPackage: String? = null,
  /** KernelMan's own charge limit, only while the bypass module is active and in limit mode. */
  val chargeLimitPct: Int? = null,
  val cpuMinFreqsKhz: Map<String, Long> = emptyMap(),
  val cpuMaxFreqsKhz: Map<String, Long> = emptyMap(),
  val powerHalMinBoost: String? = null,
  val thermal: ThermalSnapshot = ThermalSnapshot(),
)

data class ProcStat(val pid: Int, val comm: String, val cpuTicks: Long, val startTicks: Long, val uid: Int? = null)

/** Thermal nodes worth reading every time, resolved once through [ThermalClassifier]. */
data class ThermalPaths(val zones: Map<String, String>, val coolingDevices: Map<String, String>)

data class DeepReading(
  val stats: StatsSnapshot,
  val topProcesses: List<TopProcess> = emptyList(),
  /** `/proc` CPU ticks per process name since the previous deep reading. */
  val procTicks: Map<String, Long> = emptyMap(),
)

object BatteryTelemetryApi {
  private const val tag = "BatteryTelemetryApi"
  // `bypassctl json` reports the same limit but can take seconds, during which every other root command waits.
  private const val BYPASS_DIR = BypassModuleManager.ACTIVE_MODULE_DIR
  private const val CPUFREQ_DIR = "/sys/devices/system/cpu/cpufreq"
  private const val CLOCK_TICK_MS = 10L
  private const val MAX_TOP_PROCESSES = 6
  private const val MIN_PLAUSIBLE_MICROAMP_READING = 20_000L
  private const val WARM_BATTERY_C = 40.0
  private const val WARM_SKIN_C = 40.0
  private const val WARM_CPU_C = 60.0

  private val whitespace = Regex("\\s+")
  private val componentRegex = Regex("([A-Za-z][\\w.]*)/[\\w.$]+")
  private val throttlingDeviceTokens = listOf("cpu", "gpu", "thermal-cluster", "thermal-pause", "kgsl", "mali")

  @Volatile private var thermalPaths: ThermalPaths? = null

  /** Set once a reading proves this device reports microamps; tiny readings are ambiguous until then. */
  @Volatile private var reportsMicroamps = false

  private var previousProcStats: Map<Int, ProcStat> = emptyMap()
  private var previousProcElapsedMs = 0L

  // region Fast tier

  suspend fun readFast(context: Context, trigger: SampleTrigger): CheckpointInput =
    withContext(Dispatchers.IO) {
      val screenOn = isScreenOn(context)
      val root =
        try {
          readRootFast(screenOn)
        } catch (exception: CpuException) {
          Log.w(tag, "Root telemetry unavailable: ${exception.error.summary}")
          null
        }
      merge(context, trigger, screenOn, root)
    }

  fun isScreenOn(context: Context): Boolean = context.getSystemService(PowerManager::class.java).isInteractive

  private suspend fun readRootFast(screenOn: Boolean): FastReading? {
    val paths = thermalPaths
    val result = RootShell.run(fastCommand(paths, includeForeground = screenOn), logOutput = false)
    val reading = parseFast(result.stdout)
    if (paths == null) thermalPaths = resolveThermalPaths(reading.thermal)
    return reading.takeIf { it.capacityPct != null || it.thermal.sensors.isNotEmpty() }
  }

  // The helper is deliberately not called `r`: Android's shell predefines that as an alias for command history.
  internal fun fastCommand(paths: ThermalPaths?, includeForeground: Boolean): String =
    buildString {
      appendLine(
        """
        kmbatt() { v=""; read -r v < "${'$'}2" 2>/dev/null; [ -n "${'$'}v" ] && echo "BATT|${'$'}1|${'$'}v"; }
        B=/sys/class/power_supply
        for k in capacity status charge_counter charge_full charge_full_design cycle_count voltage_now current_now temp constant_charge_current; do
          kmbatt "${'$'}k" "${'$'}B/battery/${'$'}k"
        done
        kmbatt usb_online "${'$'}B/usb/online"
        for s in wireless ac dc; do kmbatt "${'$'}{s}_online" "${'$'}B/${'$'}s/online"; done
        kmbatt real_type /sys/class/qcom-battery/real_type
        kmbatt usb_type "${'$'}B/usb/type"
        if [ ! -f "$BYPASS_DIR/disable" ]; then
          while IFS='=' read -r k v; do
            case "${'$'}k" in MODE|CHARGE_LIMIT) echo "BATT|bypass_${'$'}k|${'$'}v" ;; esac
          done 2>/dev/null < "$BYPASS_DIR/config.conf"
        fi
        kmbatt msm_min_freq /sys/kernel/msm_performance/parameters/cpu_min_freq
        for p in $CPUFREQ_DIR/policy*; do
          lo=""; hi=""
          read -r lo < "${'$'}p/scaling_min_freq" 2>/dev/null; read -r hi < "${'$'}p/scaling_max_freq" 2>/dev/null
          [ -n "${'$'}lo" ] && echo "FREQ|${'$'}{p##*/}|${'$'}lo|${'$'}hi"
        done
        """.trimIndent(),
      )
      if (paths == null) {
        appendLine(
          """
          for tz in /sys/class/thermal/thermal_zone*; do
            t=""; v=""
            read -r t < "${'$'}tz/type" 2>/dev/null; read -r v < "${'$'}tz/temp" 2>/dev/null
            [ -n "${'$'}t" ] && [ -n "${'$'}v" ] && echo "TZ|${'$'}{tz##*/}|${'$'}t|${'$'}v"
          done
          for cd in /sys/class/thermal/cooling_device*; do
            t=""; cur=""; max=""
            read -r t < "${'$'}cd/type" 2>/dev/null; read -r cur < "${'$'}cd/cur_state" 2>/dev/null; read -r max < "${'$'}cd/max_state" 2>/dev/null
            [ -n "${'$'}t" ] && [ -n "${'$'}cur" ] && echo "CD|${'$'}{cd##*/}|${'$'}t|${'$'}cur|${'$'}{max:-0}"
          done
          """.trimIndent(),
        )
      } else {
        paths.zones.forEach { (id, type) ->
          appendLine("v=\"\"; read -r v < /sys/class/thermal/$id/temp 2>/dev/null; [ -n \"\$v\" ] && echo ${quote("TZ|$id|$type|")}\"\$v\"")
        }
        paths.coolingDevices.forEach { (id, type) ->
          appendLine("v=\"\"; read -r v < /sys/class/thermal/$id/cur_state 2>/dev/null; [ -n \"\$v\" ] && echo ${quote("CD|$id|$type|")}\"\$v|0\"")
        }
      }
      if (includeForeground) {
        appendLine("echo \"FG|\$(dumpsys activity activities 2>/dev/null | grep -m1 ResumedActivity)\"")
      }
      append("true")
    }

  internal fun parseFast(raw: String): FastReading {
    val values = HashMap<String, String>()
    val minFreqs = LinkedHashMap<String, Long>()
    val maxFreqs = LinkedHashMap<String, Long>()
    var foreground: String? = null
    raw.lineSequence().forEach { line ->
      when {
        line.startsWith("BATT|") -> {
          val parts = line.split('|', limit = 3)
          if (parts.size == 3) values[parts[1]] = parts[2].trim()
        }
        line.startsWith("FREQ|") -> {
          val parts = line.split('|')
          parts.getOrNull(2)?.trim()?.toLongOrNull()?.let { minFreqs[parts[1]] = it }
          parts.getOrNull(3)?.trim()?.toLongOrNull()?.let { maxFreqs[parts[1]] = it }
        }
        line.startsWith("FG|") -> foreground = parseForegroundPackage(line)
      }
    }
    return FastReading(
      capacityPct = values["capacity"]?.toIntOrNull(),
      status = values["status"],
      chargeUah = values["charge_counter"]?.toLongOrNull()?.takeIf { it > 0L },
      chargeFullUah = values["charge_full"]?.toLongOrNull()?.takeIf { it > 0L },
      chargeFullDesignUah = values["charge_full_design"]?.toLongOrNull()?.takeIf { it > 0L },
      hardwareCycleCount = values["cycle_count"]?.toIntOrNull()?.takeIf { it > 0 },
      voltageMv = values["voltage_now"]?.toLongOrNull()?.let(::normalizeVoltageMv),
      currentRaw = values["current_now"]?.toLongOrNull(),
      batteryTempC = values["temp"]?.toLongOrNull()?.let { it / 10.0 },
      fccUa = values["constant_charge_current"]?.toLongOrNull(),
      usbOnline = values["usb_online"]?.toIntOrNull()?.let { it >= 1 },
      otherSupplyOnline = listOf("wireless_online", "ac_online", "dc_online").any { (values[it]?.toIntOrNull() ?: 0) >= 1 },
      chargerType = listOfNotNull(values["real_type"], values["usb_type"]).firstOrNull(::isKnownChargerType),
      foregroundPackage = foreground,
      chargeLimitPct =
        values["bypass_CHARGE_LIMIT"]?.toIntOrNull()?.takeIf { BypassMode.fromCliValue(values["bypass_MODE"].orEmpty()) == BypassMode.LIMIT },
      cpuMinFreqsKhz = minFreqs,
      cpuMaxFreqsKhz = maxFreqs,
      powerHalMinBoost = values["msm_min_freq"]?.takeIf { boostFloorKhz(it) > 0L },
      // Same line format as the Monitor tab, so its classification is shared rather than repeated.
      thermal = ThermalApi.parseSnapshot(raw),
    )
  }

  /** Highest clock in a `cpu:kHz cpu:kHz …` floor, or 0 when nothing is being held. */
  fun boostFloorKhz(raw: String): Long = raw.split(whitespace).mapNotNull { it.substringAfter(':', "").toLongOrNull() }.maxOrNull() ?: 0L

  internal fun parseForegroundPackage(line: String): String? = componentRegex.find(line)?.groupValues?.get(1)

  internal fun resolveThermalPaths(snapshot: ThermalSnapshot): ThermalPaths? {
    val wanted = setOf(ThermalCategory.CPU, ThermalCategory.BATTERY, ThermalCategory.SKIN_BOARD)
    val zones =
      snapshot.sensors
        .filter { it.category in wanted && !it.isPseudoSensor && !it.isInactive && it.id.startsWith("thermal_zone") }
        .associate { it.id to it.name }
    if (zones.isEmpty()) return null
    return ThermalPaths(
      zones = zones,
      coolingDevices = snapshot.coolingDevices.filter(::limitsProcessor).associate { it.id to it.type },
    )
  }

  /**
   * Some vendors keep mild CPU/GPU caps in place even when cool, so an active cooling device only counts as
   * thermal throttling when something is actually warm.
   */
  internal fun isThermallyThrottling(snapshot: ThermalSnapshot, batteryTempC: Double?): Boolean {
    val warm =
      (batteryTempC ?: 0.0) >= WARM_BATTERY_C ||
        (snapshot.summary.skinBoard?.celsius ?: 0.0) >= WARM_SKIN_C ||
        (snapshot.summary.cpu?.celsius ?: 0.0) >= WARM_CPU_C
    return warm && ThermalClassifier.activeThrottlingDevices(snapshot.coolingDevices).any(::limitsProcessor)
  }

  private fun limitsProcessor(device: CoolingState): Boolean =
    throttlingDeviceTokens.any { device.type.contains(it, ignoreCase = true) }

  /** Bypass Charging: plugged in, but the charge current is capped so low that the battery is left alone. */
  fun isBypassing(usbOnline: Boolean, fccUa: Long?): Boolean = usbOnline && fccUa != null && fccUa <= BYPASS_FCC_THRESHOLD_UA

  /**
   * Converts a raw `current_now` magnitude to mA. The kernel standard is µA but some vendors report mA; a small
   * number is only taken as mA while real current must be flowing and µA has never been observed.
   */
  internal fun normalizeCurrentMa(raw: Long, knownMicroamps: Boolean, currentMustFlow: Boolean): Int {
    val magnitude = abs(raw)
    val isMilliamps = !knownMicroamps && currentMustFlow && magnitude < MIN_PLAUSIBLE_MICROAMP_READING
    return (if (isMilliamps) magnitude else magnitude / 1_000L).toInt()
  }

  private fun normalizeVoltageMv(raw: Long): Int? =
    when {
      raw >= 1_000_000L -> (raw / 1_000L).toInt()
      raw >= 1_000L -> raw.toInt()
      else -> null
    }

  private fun isKnownChargerType(value: String): Boolean = value.isNotBlank() && !value.equals("Unknown", true) && !value.equals("USB", true)

  private fun merge(context: Context, trigger: SampleTrigger, screenOn: Boolean, root: FastReading?): CheckpointInput {
    val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val manager = context.getSystemService(BatteryManager::class.java)
    val pluggedType = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val statusCode = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

    val usbOnline = root?.usbOnline?.let { it || root.otherSupplyOnline } ?: (pluggedType != 0)
    val bypass = root != null && isBypassing(root.usbOnline == true, root.fccUa)
    val charging =
      usbOnline && !bypass &&
        (root?.status?.equals("Charging", ignoreCase = true) ?: (statusCode == BatteryManager.BATTERY_STATUS_CHARGING))

    val capacity =
      root?.capacityPct ?: sticky?.let {
        val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) level * 100 / scale else null
      }
    val voltageMv = root?.voltageMv ?: sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)?.takeIf { it > 1_000 }
    val rawCurrent =
      root?.currentRaw ?: manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf { it != Long.MIN_VALUE && it != 0L }
    if (rawCurrent != null && abs(rawCurrent) >= MIN_PLAUSIBLE_MICROAMP_READING) reportsMicroamps = true
    val magnitudeMa =
      rawCurrent?.let { normalizeCurrentMa(it, reportsMicroamps, currentMustFlow = !usbOnline || (charging && (capacity ?: 0) < 95)) }
    // Vendors disagree on the sign, so direction comes from the charging state. A weak charger can still drain.
    val draining = !usbOnline || root?.status.equals("Discharging", ignoreCase = true)
    val currentMa = magnitudeMa?.let { if (charging) it else if (draining) -it else 0 }
    val batteryTempC =
      root?.batteryTempC
        ?: root?.thermal?.summary?.battery?.celsius
        ?: sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.let { it / 10.0 }
    val thermal = root?.thermal ?: ThermalSnapshot()

    return CheckpointInput(
      sample =
        TelemetrySample(
          tsMs = System.currentTimeMillis(),
          trigger = trigger.name,
          capacityPct = capacity,
          chargeUah = root?.chargeUah ?: manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0L },
          voltageMv = voltageMv,
          currentMa = currentMa,
          powerMw = if (currentMa != null && voltageMv != null) (currentMa.toLong() * voltageMv / 1_000L).toInt() else null,
          batteryTempC = batteryTempC,
          cpuTempC = thermal.summary.cpu?.celsius,
          cpuTempAvgC = thermal.summary.cpu?.averageCelsius,
          skinTempC = thermal.summary.skinBoard?.celsius,
          isThrottling = if (root != null) isThermallyThrottling(thermal, batteryTempC) else isAndroidThrottling(context),
          screenOn = screenOn,
          usbOnline = usbOnline,
          isCharging = charging,
          isBypass = bypass,
          elapsedRealtimeMs = SystemClock.elapsedRealtime(),
          uptimeMs = SystemClock.uptimeMillis(),
          bootCount = bootCount(context),
          foregroundPackage = root?.foregroundPackage,
          screenBrightness = if (screenOn) screenBrightness(context) else null,
          refreshRateHz = if (screenOn) refreshRateHz(context) else null,
          cpuMinFreqsKhz = root?.cpuMinFreqsKhz.orEmpty(),
          cpuMaxFreqsKhz = root?.cpuMaxFreqsKhz.orEmpty(),
          powerHalMinBoost = root?.powerHalMinBoost,
        ),
      chargerType = if (usbOnline) root?.chargerType ?: pluggedTypeLabel(pluggedType) else null,
      activeChargeLimitPct = root?.chargeLimitPct,
      chargeFullUah = root?.chargeFullUah,
      chargeFullDesignUah = root?.chargeFullDesignUah,
      hardwareCycleCount =
        root?.hardwareCycleCount
          ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            sticky?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, 0)?.takeIf { it > 0 }
          } else {
            null
          },
    )
  }

  private fun isAndroidThrottling(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
      context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE

  private fun screenBrightness(context: Context): Int? =
    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1).takeIf { it >= 0 }

  /** The panel's real mode; `Display.refreshRate` may be capped for this app alone. */
  private fun refreshRateHz(context: Context): Double? =
    context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.mode?.refreshRate
      ?.let { Math.round(it * 10.0) / 10.0 }

  fun bootCount(context: Context): Int? =
    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }

  private fun pluggedTypeLabel(type: Int): String? =
    when (type) {
      BatteryManager.BATTERY_PLUGGED_AC -> "AC"
      BatteryManager.BATTERY_PLUGGED_USB -> "USB"
      BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
      else -> null
    }

  // endregion

  // region Deep tier

  private val wakeupSourcesCommand =
    """
    for w in /sys/class/wakeup/wakeup*; do
      n=""; t=""; c=""
      read -r n < "${'$'}w/name" 2>/dev/null; read -r t < "${'$'}w/total_time_ms" 2>/dev/null; read -r c < "${'$'}w/wakeup_count" 2>/dev/null
      [ -n "${'$'}n" ] && [ "${'$'}{t:-0}" != 0 ] && echo "WS|${'$'}t|${'$'}{c:-0}|${'$'}n"
    done
    """.trimIndent()

  private val timeInStateCommand =
    """
    for p in $CPUFREQ_DIR/policy*; do
      [ -r "${'$'}p/stats/time_in_state" ] || continue
      while read -r f t; do echo "TIS|${'$'}{p##*/}|${'$'}f|${'$'}t"; done < "${'$'}p/stats/time_in_state"
    done
    """.trimIndent()

  private val batteryStatsCommand =
    "dumpsys batterystats --checkin 2>/dev/null | grep -E '^[0-9]+,[0-9]+,[il],(${BatteryStatsParser.usedSections.joinToString("|")}),'"

  /**
   * Per-app and per-process counters, or null without root.
   *
   * After Android resets its counters, the first `--checkin` dump returns the finished period one last time. That
   * is exactly what a running cycle needs, but a new cycle must not start from it: [asBaseline] reads past it.
   */
  suspend fun readDeep(context: Context, asBaseline: Boolean): DeepReading? =
    withContext(Dispatchers.IO) {
      try {
        if (asBaseline) RootShell.run("dumpsys batterystats --checkin > /dev/null 2>&1; true", logOutput = false)
        val statsResult = RootShell.run(batteryStatsCommand, logOutput = false)
        val rest =
          RootShell.run(
            "$wakeupSourcesCommand\n$timeInStateCommand\nstat -c 'PU|%u|%n' /proc/[0-9]* 2>/dev/null\ncat /proc/[0-9]*/stat 2>/dev/null | sed 's/^/PS|/'\ntrue",
            logOutput = false,
          )
        val stats =
          BatteryStatsParser
            .parse(statsResult.stdout, bootCount = bootCount(context))
            .copy(wakeupSources = parseWakeupSources(rest.stdout), cpuTimeInState = parseTimeInState(rest.stdout))
        val processes = diffProcesses(parseProcStats(rest.stdout), SystemClock.elapsedRealtime())
        val top = processes.sortedByDescending(TopProcess::cpuMs).take(MAX_TOP_PROCESSES)
        DeepReading(
          stats = stats,
          topProcesses = resolveProcessNames(top),
          procTicks =
            processes.groupBy { BatteryStatsParser.normalizeProcessName(it.name) }.mapValues { (_, entries) -> entries.sumOf { it.cpuMs } / CLOCK_TICK_MS },
        )
      } catch (exception: CpuException) {
        Log.w(tag, "Per-app statistics unavailable: ${exception.error.summary}")
        null
      }
    }

  internal fun parseWakeupSources(raw: String): Map<String, CountedDuration> {
    val sources = LinkedHashMap<String, CountedDuration>()
    raw.lineSequence().filter { it.startsWith("WS|") }.forEach { line ->
      val parts = line.split('|', limit = 4)
      if (parts.size < 4) return@forEach
      val ms = parts[1].trim().toLongOrNull() ?: return@forEach
      val count = parts[2].trim().toIntOrNull() ?: 0
      val name = parts[3].trim().ifEmpty { return@forEach }
      val previous = sources[name] ?: CountedDuration()
      sources[name] = CountedDuration(previous.ms + ms, previous.count + count)
    }
    return sources
  }

  /** Parses `TIS|policy|kHz|ticks` lines into milliseconds per clock. */
  internal fun parseTimeInState(raw: String): Map<String, Map<Long, Long>> {
    val policies = LinkedHashMap<String, LinkedHashMap<Long, Long>>()
    raw.lineSequence().filter { it.startsWith("TIS|") }.forEach { line ->
      val parts = line.split('|')
      val policy = parts.getOrNull(1)?.trim()?.ifEmpty { null } ?: return@forEach
      val freqKhz = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: return@forEach
      val ticks = parts.getOrNull(3)?.trim()?.toLongOrNull() ?: return@forEach
      policies.getOrPut(policy) { LinkedHashMap() }[freqKhz] = ticks * CLOCK_TICK_MS
    }
    return policies
  }

  /** Parses `PS|<contents of /proc/pid/stat>` and `PU|uid|/proc/pid` lines. */
  internal fun parseProcStats(raw: String): Map<Int, ProcStat> {
    val uids = HashMap<Int, Int>()
    val stats = LinkedHashMap<Int, ProcStat>()
    raw.lineSequence().forEach { line ->
      when {
        line.startsWith("PU|") -> {
          val parts = line.split('|')
          val pid = parts.getOrNull(2)?.substringAfterLast('/')?.toIntOrNull()
          val uid = parts.getOrNull(1)?.toIntOrNull()
          if (pid != null && uid != null) uids[pid] = uid
        }
        line.startsWith("PS|") -> parseProcStat(line.removePrefix("PS|"))?.let { stats[it.pid] = it }
      }
    }
    return stats.mapValues { (pid, stat) -> stat.copy(uid = uids[pid]) }
  }

  /** The command name sits in parentheses and may itself contain spaces or parentheses. */
  internal fun parseProcStat(line: String): ProcStat? {
    val open = line.indexOf('(')
    val close = line.lastIndexOf(')')
    if (open <= 0 || close <= open) return null
    val pid = line.substring(0, open).trim().toIntOrNull() ?: return null
    val fields = line.substring(close + 1).trim().split(whitespace)
    // After the name: state is field 0, so utime/stime (14th/15th overall) are 11/12 and starttime (22nd) is 19.
    val userTicks = fields.getOrNull(11)?.toLongOrNull() ?: return null
    val systemTicks = fields.getOrNull(12)?.toLongOrNull() ?: return null
    return ProcStat(
      pid = pid,
      comm = line.substring(open + 1, close),
      cpuTicks = userTicks + systemTicks,
      startTicks = fields.getOrNull(19)?.toLongOrNull() ?: 0L,
    )
  }

  internal fun topProcessesBetween(before: Map<Int, ProcStat>, after: Map<Int, ProcStat>, elapsedMs: Long): List<TopProcess> {
    if (before.isEmpty() || elapsedMs <= 0L) return emptyList()
    return after.values.mapNotNull { stat ->
      // A reused pid has a different start time and starts counting from zero.
      val previousTicks = before[stat.pid]?.takeIf { it.startTicks == stat.startTicks }?.cpuTicks ?: 0L
      val cpuMs = (stat.cpuTicks - previousTicks) * CLOCK_TICK_MS
      if (cpuMs <= 0L) return@mapNotNull null
      TopProcess(
        name = stat.comm,
        pid = stat.pid,
        uid = stat.uid,
        cpuMs = cpuMs,
        cpuPct = Math.round(cpuMs * 1_000.0 / elapsedMs) / 10.0,
      )
    }
  }

  @Synchronized
  private fun diffProcesses(current: Map<Int, ProcStat>, elapsedMs: Long): List<TopProcess> {
    if (current.isEmpty()) return emptyList()
    val changes = topProcessesBetween(previousProcStats, current, elapsedMs - previousProcElapsedMs)
    previousProcStats = current
    previousProcElapsedMs = elapsedMs
    return changes
  }

  /** `/proc/pid/stat` truncates names to 15 characters, so the few that are shown get their full names. */
  private suspend fun resolveProcessNames(processes: List<TopProcess>): List<TopProcess> {
    if (processes.isEmpty()) return processes
    val pids = processes.joinToString(" ") { it.pid.toString() }
    val result = RootShell.run("for p in $pids; do echo \"\$p|\$(tr '\\0' '\\n' < /proc/\$p/cmdline 2>/dev/null | head -n1)\"; done", logOutput = false)
    val names =
      result.stdout.lineSequence().mapNotNull { line ->
        val pid = line.substringBefore('|').toIntOrNull() ?: return@mapNotNull null
        line.substringAfter('|', "").trim().substringAfterLast('/').ifEmpty { null }?.let { pid to it }
      }.toMap()
    return processes.map { process ->
      process.copy(name = names[process.pid] ?: BatteryStatsParser.normalizeProcessName(process.name))
    }
  }

  // endregion

  private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
