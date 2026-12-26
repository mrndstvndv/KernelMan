package com.example.kernelman.battery

import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
data class CountedDuration(val ms: Long = 0L, val count: Int = 0)

@Serializable
data class UidStats(
  val powerMah: Double = 0.0,
  val screenPowerMah: Double = 0.0,
  val cpuMs: Long = 0L,
  val screenOffCpuMs: Long = 0L,
  /** CPU time in background process states; null when this Android build does not report it. */
  val bgStateCpuMs: Long? = null,
  val wakelockMs: Long = 0L,
  val wakelocks: Map<String, CountedDuration> = emptyMap(),
  val alarmWakeups: Int = 0,
  val jobMs: Long = 0L,
  val mobileBytes: Long = 0L,
  val wifiBytes: Long = 0L,
  val backgroundBytes: Long = 0L,
  val topMs: Long = 0L,
  val bgTimeMs: Long = 0L,
)

@Serializable
data class ProcessStats(val uid: Int, val name: String, val cpuMs: Long)

/** Cumulative counters at one moment: `dumpsys batterystats --checkin` plus `/sys/class/wakeup`. */
@Serializable
data class StatsSnapshot(
  /** Wall clock at which Android last reset its counters; identifies the counting period. */
  val startClockMs: Long = 0L,
  val batteryRealtimeMs: Long = 0L,
  val bootCount: Int? = null,
  val packages: Map<Int, String> = emptyMap(),
  val uids: Map<Int, UidStats> = emptyMap(),
  val processes: List<ProcessStats> = emptyList(),
  val kernelWakelocks: Map<String, CountedDuration> = emptyMap(),
  val wakeupReasons: Map<String, CountedDuration> = emptyMap(),
  val wakeupSources: Map<String, CountedDuration> = emptyMap(),
  /** Milliseconds each CPU policy spent at each clock (kHz) since boot, from cpufreq's `time_in_state`. */
  val cpuTimeInState: Map<String, Map<Long, Long>> = emptyMap(),
  /** Only filled in accumulated totals: `/proc` CPU ticks per process, measured between process snapshots. */
  val procTicks: Map<String, Long> = emptyMap(),
) {
  val hasBatteryStats: Boolean
    get() = batteryRealtimeMs > 0L || uids.isNotEmpty()

  fun withoutBatteryStats(): StatsSnapshot =
    StatsSnapshot(bootCount = bootCount, wakeupSources = wakeupSources, cpuTimeInState = cpuTimeInState)
}

/**
 * Turns `dumpsys batterystats --checkin` into cumulative counters, and pairs of counters into deltas.
 *
 * Every duration in the checkin format is in milliseconds; only time spent on battery is counted.
 */
object BatteryStatsParser {
  const val PER_USER_RANGE = 100_000
  const val FIRST_APPLICATION_UID = 10_000

  /** Checkin sections used here; everything else is dropped in the shell to keep the transfer small. */
  val usedSections =
    listOf("uid", "bt", "pwi", "cpu", "ctf", "wl", "awl", "wua", "kwl", "wr", "nt", "st", "fg", "jb", "sy", "pr")

  private const val MIN_WAKELOCK_MS = 1_000L
  private const val MIN_PROCESS_CPU_MS = 100L
  private const val RESET_CLOCK_TOLERANCE_MS = 60_000L
  private val backgroundProcessStates = setOf("FS", "F", "B", "TS", "HW", "C")
  private val instanceSuffix = Regex("[-/:].*$")

  fun parse(raw: String, bootCount: Int? = null): StatsSnapshot {
    var startClockMs = 0L
    var batteryRealtimeMs = 0L
    val packagesByUid = LinkedHashMap<Int, MutableList<String>>()
    val builders = LinkedHashMap<Int, UidBuilder>()
    val processes = LinkedHashMap<Pair<Int, String>, Long>()
    val kernelWakelocks = LinkedHashMap<String, CountedDuration>()
    val wakeupReasons = LinkedHashMap<String, CountedDuration>()

    raw.lineSequence().forEach { line ->
      val f = splitCheckinLine(line.trim())
      if (f.size < 5) return@forEach
      val uid = f[1].toIntOrNull() ?: return@forEach
      val aggregation = f[2]
      val v = f.subList(4, f.size)

      if (aggregation == "i") {
        if (f[3] == "uid" && v.size >= 2) {
          v[0].toIntOrNull()?.let { packagesByUid.getOrPut(it) { mutableListOf() } += v[1] }
        }
        return@forEach
      }
      // "l" is since the last reset; "u" (since unplugged) would double count.
      if (aggregation != "l") return@forEach

      fun uidBuilder() = builders.getOrPut(uid) { UidBuilder() }
      when (f[3]) {
        "bt" -> {
          batteryRealtimeMs = v.long(1)
          startClockMs = v.long(5)
        }
        "pwi" ->
          if (v[0] == "uid") {
            uidBuilder().powerMah += v.double(1)
            uidBuilder().screenPowerMah += v.double(3)
          }
        "cpu" -> uidBuilder().cpuMs += v.long(0) + v.long(1)
        "ctf" -> parseCpuFreqTimes(v, uidBuilder())
        "wl" -> parseWakelock(v)?.let { (name, duration) -> uidBuilder().addWakelock(name, duration) }
        "awl" -> uidBuilder().wakelockMs = v.long(0)
        "wua" -> uidBuilder().alarmWakeups += v.long(1).toInt()
        "jb", "sy" -> uidBuilder().jobMs += v.long(1)
        "nt" ->
          uidBuilder().apply {
            mobileBytes += v.long(0) + v.long(1)
            wifiBytes += v.long(2) + v.long(3)
            backgroundBytes += v.long(14) + v.long(15) + v.long(16) + v.long(17)
          }
        "st" ->
          uidBuilder().apply {
            topMs += v.long(0)
            // Foreground service, other foreground, and background states; cached apps are not running work.
            bgTimeMs += v.long(1) + v.long(2) + v.long(3)
          }
        "fg" -> uidBuilder().foregroundActivityMs += v.long(0)
        "pr" -> {
          val cpuMs = v.long(1) + v.long(2)
          if (cpuMs > 0L) {
            processes.merge(uid to normalizeProcessName(v[0]), cpuMs, Long::plus)
          }
        }
        "kwl" -> kernelWakelocks.addCounted(v)
        "wr" -> wakeupReasons.addCounted(v)
      }
    }

    val uids =
      builders
        .mapValues { (_, builder) -> builder.build() }
        .filterValues { it != UidStats() }

    return StatsSnapshot(
      startClockMs = startClockMs,
      batteryRealtimeMs = batteryRealtimeMs,
      bootCount = bootCount,
      packages = packagesByUid.filterKeys { it in uids }.mapValues { (_, names) -> primaryPackage(names) },
      uids = uids,
      processes =
        processes.mapNotNull { (key, cpuMs) ->
          ProcessStats(uid = key.first, name = key.second, cpuMs = cpuMs).takeIf { cpuMs >= MIN_PROCESS_CPU_MS }
        },
      kernelWakelocks = kernelWakelocks.filterValues { it.ms >= MIN_WAKELOCK_MS },
      wakeupReasons = wakeupReasons.filterValues { it.ms > 0L || it.count > 0 },
    )
  }

  /** True when Android restarted its counters between [previous] and [current]. */
  fun isBatteryStatsReset(previous: StatsSnapshot, current: StatsSnapshot): Boolean {
    if (!previous.hasBatteryStats || !current.hasBatteryStats) return false
    if (current.batteryRealtimeMs < previous.batteryRealtimeMs) return true
    return previous.startClockMs > 0L &&
      current.startClockMs > 0L &&
      abs(current.startClockMs - previous.startClockMs) > RESET_CLOCK_TOLERANCE_MS
  }

  fun isReboot(previous: StatsSnapshot, current: StatsSnapshot): Boolean =
    previous.bootCount != null && current.bootCount != null && previous.bootCount != current.bootCount

  /** True when cpufreq restarted its own counters (its `reset` node, or a reloaded driver) without a reboot. */
  fun isCpuTimeReset(previous: StatsSnapshot, current: StatsSnapshot): Boolean =
    current.cpuTimeInState.any { (policy, times) -> times.values.sum() < previous.cpuTimeInState[policy]?.values?.sum() ?: 0L }

  /** Counter growth from [baseline] to [current]. Never negative, whatever the counters did in between. */
  fun delta(baseline: StatsSnapshot, current: StatsSnapshot): StatsSnapshot {
    val baselineProcesses = baseline.processes.associate { (it.uid to it.name) to it.cpuMs }
    return StatsSnapshot(
      startClockMs = current.startClockMs,
      batteryRealtimeMs = grow(baseline.batteryRealtimeMs, current.batteryRealtimeMs),
      bootCount = current.bootCount,
      packages = current.packages,
      uids =
        current.uids
          .mapValues { (uid, stats) -> baseline.uids[uid]?.let { deltaUid(it, stats) } ?: stats }
          .filterValues { it.copy(bgStateCpuMs = null) != UidStats() },
      processes =
        current.processes.mapNotNull { process ->
          val cpuMs = grow(baselineProcesses[process.uid to process.name] ?: 0L, process.cpuMs)
          process.copy(cpuMs = cpuMs).takeIf { cpuMs > 0L }
        },
      kernelWakelocks = deltaCounted(baseline.kernelWakelocks, current.kernelWakelocks),
      wakeupReasons = deltaCounted(baseline.wakeupReasons, current.wakeupReasons),
      wakeupSources = deltaCounted(baseline.wakeupSources, current.wakeupSources),
      // Unused clocks are kept at zero: the full list is what tells a cluster's slowest and fastest clocks.
      cpuTimeInState =
        current.cpuTimeInState.mapValues { (policy, times) ->
          val before = baseline.cpuTimeInState[policy].orEmpty()
          times.mapValues { (freqKhz, ms) -> grow(before[freqKhz] ?: 0L, ms) }
        },
    )
  }

  fun plus(a: StatsSnapshot, b: StatsSnapshot): StatsSnapshot =
    StatsSnapshot(
      startClockMs = b.startClockMs,
      batteryRealtimeMs = a.batteryRealtimeMs + b.batteryRealtimeMs,
      bootCount = b.bootCount ?: a.bootCount,
      packages = a.packages + b.packages,
      uids = mergeMaps(a.uids, b.uids, ::plusUid),
      processes =
        (a.processes + b.processes)
          .groupBy { it.uid to it.name }
          .map { (key, entries) -> ProcessStats(key.first, key.second, entries.sumOf(ProcessStats::cpuMs)) },
      kernelWakelocks = mergeMaps(a.kernelWakelocks, b.kernelWakelocks, ::plusCounted),
      wakeupReasons = mergeMaps(a.wakeupReasons, b.wakeupReasons, ::plusCounted),
      wakeupSources = mergeMaps(a.wakeupSources, b.wakeupSources, ::plusCounted),
      cpuTimeInState = mergeMaps(a.cpuTimeInState, b.cpuTimeInState) { first, second -> mergeMaps(first, second, Long::plus) },
      procTicks = mergeMaps(a.procTicks, b.procTicks, Long::plus),
    )

  /** `kworker/u16:3-memlat_wq` and `irq/220-…` are one-off instance names, so they are grouped by family. */
  fun normalizeProcessName(name: String): String {
    val trimmed = name.trim()
    return when {
      trimmed.startsWith("kworker") -> "kworker"
      trimmed.startsWith("irq/") -> "irq"
      trimmed.startsWith("ksoftirqd/") -> "ksoftirqd"
      trimmed.startsWith("rcuop/") || trimmed.startsWith("rcuog/") || trimmed.startsWith("rcu") -> "rcu"
      trimmed.startsWith("crtc_") -> trimmed.replace(instanceSuffix, "")
      else -> trimmed
    }
  }

  /** Splits on commas, honouring the quoted names used by `kwl`, `wr`, `jb`, `sy` and `pr`. */
  internal fun splitCheckinLine(line: String): List<String> {
    if ('"' !in line) return line.split(',')
    val fields = ArrayList<String>()
    val field = StringBuilder()
    var quoted = false
    line.forEachIndexed { index, char ->
      when {
        char == '"' && !quoted && field.isEmpty() -> quoted = true
        // Names may themselves contain quotes, so only a quote before a separator closes the field.
        char == '"' && quoted && (index == line.lastIndex || line[index + 1] == ',') -> quoted = false
        char == ',' && !quoted -> {
          fields += field.toString()
          field.clear()
        }
        else -> field.append(char)
      }
    }
    fields += field.toString()
    return fields
  }

  private fun parseCpuFreqTimes(v: List<String>, builder: UidBuilder) {
    val count = v.getOrNull(1)?.toIntOrNull() ?: return
    if (count <= 0) return
    if (v[0] == "A") {
      // All frequencies first, then the same frequencies again counting screen-off time only.
      builder.screenOffCpuMs += (2 + count until 2 + 2 * count).sumOf { v.long(it) }
    } else if (v[0] in backgroundProcessStates) {
      builder.bgStateCpuMs = (builder.bgStateCpuMs ?: 0L) + (2 until 2 + count).sumOf { v.long(it) }
    } else {
      builder.bgStateCpuMs = builder.bgStateCpuMs ?: 0L
    }
  }

  /** `name, fullMs,f,count,…, partialMs,p,count,…, bgPartialMs,bp,count,…, windowMs,w,…` */
  private fun parseWakelock(v: List<String>): Pair<String, CountedDuration>? {
    val marker = (2 until v.size).firstOrNull { v[it] == "p" } ?: return null
    val ms = v.long(marker - 1)
    if (ms < MIN_WAKELOCK_MS) return null
    return v[0] to CountedDuration(ms = ms, count = v.long(marker + 1).toInt())
  }

  private fun MutableMap<String, CountedDuration>.addCounted(v: List<String>) {
    val name = v[0].ifBlank { return }
    val added = CountedDuration(ms = v.long(1), count = v.long(2).toInt())
    this[name] = this[name]?.let { plusCounted(it, added) } ?: added
  }

  /** A shared UID lists many packages; the shortest is almost always its main one. */
  private fun primaryPackage(names: List<String>): String = names.minWith(compareBy(String::length, { it }))

  private fun deltaUid(a: UidStats, b: UidStats): UidStats =
    UidStats(
      powerMah = (b.powerMah - a.powerMah).coerceAtLeast(0.0),
      screenPowerMah = (b.screenPowerMah - a.screenPowerMah).coerceAtLeast(0.0),
      cpuMs = grow(a.cpuMs, b.cpuMs),
      screenOffCpuMs = grow(a.screenOffCpuMs, b.screenOffCpuMs),
      bgStateCpuMs = b.bgStateCpuMs?.let { grow(a.bgStateCpuMs ?: 0L, it) },
      wakelockMs = grow(a.wakelockMs, b.wakelockMs),
      wakelocks = deltaCounted(a.wakelocks, b.wakelocks),
      alarmWakeups = (b.alarmWakeups - a.alarmWakeups).coerceAtLeast(0),
      jobMs = grow(a.jobMs, b.jobMs),
      mobileBytes = grow(a.mobileBytes, b.mobileBytes),
      wifiBytes = grow(a.wifiBytes, b.wifiBytes),
      backgroundBytes = grow(a.backgroundBytes, b.backgroundBytes),
      topMs = grow(a.topMs, b.topMs),
      bgTimeMs = grow(a.bgTimeMs, b.bgTimeMs),
    )

  private fun plusUid(a: UidStats, b: UidStats): UidStats =
    UidStats(
      powerMah = a.powerMah + b.powerMah,
      screenPowerMah = a.screenPowerMah + b.screenPowerMah,
      cpuMs = a.cpuMs + b.cpuMs,
      screenOffCpuMs = a.screenOffCpuMs + b.screenOffCpuMs,
      bgStateCpuMs = if (a.bgStateCpuMs == null && b.bgStateCpuMs == null) null else (a.bgStateCpuMs ?: 0L) + (b.bgStateCpuMs ?: 0L),
      wakelockMs = a.wakelockMs + b.wakelockMs,
      wakelocks = mergeMaps(a.wakelocks, b.wakelocks, ::plusCounted),
      alarmWakeups = a.alarmWakeups + b.alarmWakeups,
      jobMs = a.jobMs + b.jobMs,
      mobileBytes = a.mobileBytes + b.mobileBytes,
      wifiBytes = a.wifiBytes + b.wifiBytes,
      backgroundBytes = a.backgroundBytes + b.backgroundBytes,
      topMs = a.topMs + b.topMs,
      bgTimeMs = a.bgTimeMs + b.bgTimeMs,
    )

  private fun deltaCounted(
    a: Map<String, CountedDuration>,
    b: Map<String, CountedDuration>,
  ): Map<String, CountedDuration> =
    b
      .mapValues { (name, value) ->
        val before = a[name] ?: CountedDuration()
        CountedDuration(ms = grow(before.ms, value.ms), count = (value.count - before.count).coerceAtLeast(0))
      }.filterValues { it.ms > 0L || it.count > 0 }

  private fun plusCounted(a: CountedDuration, b: CountedDuration) = CountedDuration(a.ms + b.ms, a.count + b.count)

  private fun <K, V> mergeMaps(a: Map<K, V>, b: Map<K, V>, plus: (V, V) -> V): Map<K, V> {
    val merged = LinkedHashMap(a)
    b.forEach { (key, value) -> merged[key] = merged[key]?.let { plus(it, value) } ?: value }
    return merged
  }

  private fun grow(from: Long, to: Long): Long = (to - from).coerceAtLeast(0L)

  private fun List<String>.long(index: Int): Long = getOrNull(index)?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

  private fun List<String>.double(index: Int): Double = getOrNull(index)?.trim()?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0

  private class UidBuilder {
    var powerMah = 0.0
    var screenPowerMah = 0.0
    var cpuMs = 0L
    var screenOffCpuMs = 0L
    var bgStateCpuMs: Long? = null
    var wakelockMs = 0L
    val wakelocks = LinkedHashMap<String, CountedDuration>()
    var alarmWakeups = 0
    var jobMs = 0L
    var mobileBytes = 0L
    var wifiBytes = 0L
    var backgroundBytes = 0L
    var topMs = 0L
    var foregroundActivityMs = 0L
    var bgTimeMs = 0L

    fun addWakelock(name: String, duration: CountedDuration) {
      wakelocks[name] = wakelocks[name]?.let { plusCounted(it, duration) } ?: duration
    }

    fun build() =
      UidStats(
        powerMah = powerMah,
        screenPowerMah = screenPowerMah,
        cpuMs = cpuMs,
        screenOffCpuMs = screenOffCpuMs,
        bgStateCpuMs = bgStateCpuMs,
        // Older releases have no aggregated line; the longest single wakelock is then a safe lower bound.
        wakelockMs = maxOf(wakelockMs, wakelocks.values.maxOfOrNull(CountedDuration::ms) ?: 0L),
        wakelocks = wakelocks,
        alarmWakeups = alarmWakeups,
        jobMs = jobMs,
        mobileBytes = mobileBytes,
        wifiBytes = wifiBytes,
        backgroundBytes = backgroundBytes,
        topMs = if (topMs > 0L) topMs else foregroundActivityMs,
        bgTimeMs = bgTimeMs,
      )
  }
}

/**
 * Running totals for one cycle. Survives reboots and Android's own counter resets by folding the last known
 * delta into [accumulated] and re-anchoring, so progress is never lost and never negative.
 */
data class StatsAnchor(
  val baseline: StatsSnapshot,
  val accumulated: StatsSnapshot = StatsSnapshot(),
  val latest: StatsSnapshot = baseline,
) {
  fun advance(current: StatsSnapshot): StatsAnchor {
    val rebooted = BatteryStatsParser.isReboot(latest, current)
    val cpuTimes = if (rebooted) current.cpuTimeInState else current.cpuTimeInState.ifEmpty { latest.cpuTimeInState }
    // If the dump failed this time, keep the previous counters rather than treating them as reset.
    val next =
      if (current.hasBatteryStats || !latest.hasBatteryStats) {
        current.copy(cpuTimeInState = cpuTimes)
      } else {
        latest.copy(
          bootCount = current.bootCount ?: latest.bootCount,
          wakeupSources = if (rebooted) current.wakeupSources else current.wakeupSources.ifEmpty { latest.wakeupSources },
          cpuTimeInState = cpuTimes,
        )
      }
    if (!rebooted && latest.cpuTimeInState.isEmpty() && next.cpuTimeInState.isNotEmpty()) {
      // First reading of these counters in a cycle that began without them (recorded by an older version, say):
      // they count from boot, so without a starting point hours before the cycle would be attributed to it.
      val seeded = next.cpuTimeInState
      return copy(baseline = baseline.copy(cpuTimeInState = seeded), latest = latest.copy(cpuTimeInState = seeded)).advance(current)
    }
    val statsReset = BatteryStatsParser.isBatteryStatsReset(latest, next)
    val cpuTimeReset = rebooted || BatteryStatsParser.isCpuTimeReset(latest, next)
    if (!statsReset && !cpuTimeReset) return copy(latest = next)

    // /sys/class/wakeup and cpufreq count from boot while batterystats survives reboots, so each part folds on its own.
    val lastDelta = BatteryStatsParser.delta(baseline, latest)
    var newAccumulated = accumulated
    var newBaseline = baseline
    if (statsReset) {
      newAccumulated = BatteryStatsParser.plus(newAccumulated, lastDelta.copy(wakeupSources = emptyMap(), cpuTimeInState = emptyMap()))
      newBaseline = newBaseline.withoutBatteryStats()
    }
    if (rebooted) {
      newAccumulated = BatteryStatsParser.plus(newAccumulated, StatsSnapshot(wakeupSources = lastDelta.wakeupSources))
      newBaseline = newBaseline.copy(bootCount = next.bootCount, wakeupSources = emptyMap())
    }
    if (cpuTimeReset) {
      newAccumulated = BatteryStatsParser.plus(newAccumulated, StatsSnapshot(cpuTimeInState = lastDelta.cpuTimeInState))
      newBaseline = newBaseline.copy(cpuTimeInState = emptyMap())
    }
    return StatsAnchor(baseline = newBaseline, accumulated = newAccumulated, latest = next)
  }

  fun plusProcTicks(ticks: Map<String, Long>): StatsAnchor =
    if (ticks.isEmpty()) this else copy(accumulated = BatteryStatsParser.plus(accumulated, StatsSnapshot(procTicks = ticks)))

  fun total(): StatsSnapshot = BatteryStatsParser.plus(accumulated, BatteryStatsParser.delta(baseline, latest))
}
