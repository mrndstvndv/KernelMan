package com.example.kernelman.battery

/** Turns a cycle's counter totals into ranked per-app and per-process usage rows. */
object AppUsageCalculator {
  /** Charge one fully busy CPU core costs in an hour, for ROMs whose power profile reports ~0 mAh per app. */
  private const val CPU_MAH_PER_CORE_HOUR = 200.0

  /** The display, radios and idle floor always take a share, so CPU estimates never claim more than this. */
  private const val MAX_CPU_ATTRIBUTABLE_FRACTION = 0.6

  /** Below this fraction of the measured discharge, Android's own per-app estimates are treated as missing. */
  private const val MIN_CREDIBLE_POWER_FRACTION = 0.1

  private const val MAX_WAKELOCKS_PER_APP = 8
  private const val MAX_PROCESSES = 30
  private const val MAX_KERNEL_ROWS_PER_KIND = 25

  private val systemUidLabels =
    mapOf(
      0 to "Android kernel",
      1000 to "Android System",
      1001 to "Phone services",
      1002 to "Bluetooth",
      1010 to "Wi-Fi",
      1013 to "Media",
      1021 to "Location (GNSS)",
      1027 to "NFC",
      1036 to "System log",
      1041 to "Audio",
      1046 to "Media codec",
      1047 to "Camera",
      1052 to "DNS",
      1068 to "Secure element",
      2000 to "ADB shell",
    )

  private val systemAppPackages =
    setOf(
      "android",
      "com.android.systemui",
      "com.android.shell",
      "com.android.phone",
      "com.android.bluetooth",
      "com.android.nfc",
      "com.android.se",
      "com.android.settings",
      "com.android.keychain",
      "com.android.networkstack",
      "com.android.networkstack.inprocess",
      "com.android.permissioncontroller",
      "com.google.android.permissioncontroller",
      "com.android.providers.media.module",
      "com.google.android.providers.media.module",
    )

  fun isSystemUid(uid: Int): Boolean = uid % BatteryStatsParser.PER_USER_RANGE < BatteryStatsParser.FIRST_APPLICATION_UID

  fun isSystemApp(uid: Int, packageName: String?): Boolean =
    isSystemUid(uid) || (packageName != null && packageName in systemAppPackages)

  fun systemUidLabel(uid: Int): String? = systemUidLabels[uid % BatteryStatsParser.PER_USER_RANGE]

  fun build(
    cycle: BatteryCycle,
    total: StatsSnapshot,
    labels: Map<String, String> = emptyMap(),
    peakTempsByPackage: Map<String, Pair<Double?, Double?>> = emptyMap(),
  ): List<AppPowerUsage> {
    val discharged = cycle.dischargedMah?.takeIf { it > 0.0 }
    val estimates = estimateMah(total, discharged)
    val denominator = discharged ?: estimates.values.sum().takeIf { it > 0.0 }

    val apps =
      total.uids.map { (uid, stats) ->
        val packageName = total.packages[uid]
        val mah = estimates[uid] ?: 0.0
        val bgCpuMs = backgroundCpuMs(stats)
        val temps = packageName?.let(peakTempsByPackage::get)
        AppPowerUsage(
          cycleId = cycle.id,
          uid = uid,
          packageName = packageName,
          displayLabel = systemUidLabel(uid) ?: packageName?.let(labels::get) ?: packageName,
          isSystem = isSystemApp(uid, packageName),
          estimatedMah = mah,
          drainSharePct = sharePct(mah, denominator),
          fgCpuMs = stats.cpuMs - bgCpuMs,
          bgCpuMs = bgCpuMs,
          wakelockMs = stats.wakelockMs,
          topWakelocks = topDurations(stats.wakelocks, MAX_WAKELOCKS_PER_APP),
          alarmWakeups = stats.alarmWakeups,
          jobMs = stats.jobMs,
          mobileBytes = stats.mobileBytes,
          wifiBytes = stats.wifiBytes,
          backgroundBytes = stats.backgroundBytes,
          fgTimeMs = stats.topMs,
          bgTimeMs = stats.bgTimeMs,
          peakBatteryTempC = temps?.first,
          peakCpuTempC = temps?.second,
        )
      }

    val processes =
      total.processes
        .filter { isSystemUid(it.uid) }
        .sortedByDescending(ProcessStats::cpuMs)
        .take(MAX_PROCESSES)
        .map { process ->
          // A process takes its CPU share of what its UID was charged for.
          val uidCpuMs = total.uids[process.uid]?.cpuMs ?: 0L
          val fraction = if (uidCpuMs > 0L) (process.cpuMs.toDouble() / uidCpuMs).coerceAtMost(1.0) else 0.0
          val mah = (estimates[process.uid] ?: 0.0) * fraction
          val bgFraction = total.uids[process.uid]?.let { if (it.cpuMs > 0L) backgroundCpuMs(it).toDouble() / it.cpuMs else 0.0 } ?: 0.0
          val bgCpuMs = (process.cpuMs * bgFraction).toLong()
          AppPowerUsage(
            cycleId = cycle.id,
            uid = process.uid,
            packageName = null,
            processName = process.name,
            displayLabel = if (process.name == "system") "system_server" else process.name,
            isSystem = true,
            estimatedMah = mah,
            drainSharePct = sharePct(mah, denominator),
            fgCpuMs = process.cpuMs - bgCpuMs,
            bgCpuMs = bgCpuMs,
            procCpuTicks = total.procTicks[process.name] ?: 0L,
          )
        }

    return (apps + processes)
      .filter { it.cpuMs > 0L || it.estimatedMah > 0.0 || it.wakelockMs > 0L || it.backgroundBytes > 0L || it.alarmWakeups > 0 }
      .sortedWith(compareByDescending(AppPowerUsage::estimatedMah).thenByDescending(AppPowerUsage::cpuMs))
  }

  fun kernelRows(cycleId: Long, total: StatsSnapshot): List<KernelWakelockDelta> =
    listOf(
      WakelockKind.KWL to total.kernelWakelocks,
      WakelockKind.WAKEUP_REASON to total.wakeupReasons,
      // `/sys/class/wakeup/*/total_time_ms` ticks while the screen is on even if a driver never woke the device,
      // so ignore wakeup sources with zero wakeup events during the cycle.
      WakelockKind.WAKEUP_SOURCE to total.wakeupSources.filterValues { it.count > 0 },
    ).flatMap { (kind, entries) ->
      topDurations(entries, MAX_KERNEL_ROWS_PER_KIND).map {
        KernelWakelockDelta(cycleId = cycleId, kind = kind, name = it.name, durationMs = it.durationMs, count = it.count)
      }
    }

  /**
   * Uses Android's per-UID power estimate when it is credible. Many custom ROMs ship an empty power profile and
   * report ~0 mAh for every app; CPU time, which the kernel measures exactly, is used there instead.
   */
  internal fun estimateMah(total: StatsSnapshot, dischargedMah: Double?): Map<Int, Double> {
    val reported = total.uids.mapValues { it.value.powerMah }
    val reportedSum = reported.values.sum()
    val credible = reportedSum > 1.0 && (dischargedMah == null || reportedSum >= dischargedMah * MIN_CREDIBLE_POWER_FRACTION)
    if (credible) return reported

    val byCpu = total.uids.mapValues { it.value.cpuMs / BatteryCycle.MS_PER_HOUR * CPU_MAH_PER_CORE_HOUR }
    val sum = byCpu.values.sum()
    val cap = dischargedMah?.times(MAX_CPU_ATTRIBUTABLE_FRACTION) ?: return byCpu
    return if (sum > cap && sum > 0.0) byCpu.mapValues { it.value * cap / sum } else byCpu
  }

  private fun backgroundCpuMs(stats: UidStats): Long =
    when {
      stats.bgStateCpuMs != null -> stats.bgStateCpuMs
      stats.topMs == 0L -> stats.cpuMs
      // Without per-state CPU times, work done with the screen off is certainly background work.
      else -> stats.screenOffCpuMs
    }.coerceIn(0L, stats.cpuMs)

  private fun sharePct(mah: Double, denominator: Double?): Double =
    if (denominator == null) 0.0 else (mah / denominator * 100.0).coerceIn(0.0, 100.0)

  private fun topDurations(entries: Map<String, CountedDuration>, limit: Int): List<NamedDuration> =
    entries.entries
      .sortedWith(compareByDescending<Map.Entry<String, CountedDuration>> { it.value.ms }.thenByDescending { it.value.count })
      .take(limit)
      .map { NamedDuration(name = it.key, durationMs = it.value.ms, count = it.value.count) }
}
