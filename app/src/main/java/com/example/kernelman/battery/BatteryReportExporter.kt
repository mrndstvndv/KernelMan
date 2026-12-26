package com.example.kernelman.battery

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.example.kernelman.cpu.CpuClusters
import com.example.kernelman.profile.CpuProfileRepository
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

enum class ExportFormat(val key: String, val extension: String, val mimeType: String) {
  JSON("json", "json", "application/json"),
  MARKDOWN("markdown", "md", "text/markdown"),
  DATABASE("db", "db", "application/vnd.sqlite3"),
  ;

  companion object {
    fun parse(raw: String?): ExportFormat? {
      val value = raw?.trim()?.lowercase().orEmpty()
      if (value.isEmpty()) return JSON
      return entries.firstOrNull { it.key == value || it.extension == value }
    }
  }
}

/** Builds the versioned JSON bundle and the Markdown AI brief. Pure apart from [collect] and the file helpers. */
object BatteryReportExporter {
  private const val EXPORT_DIR = "battery_exports"
  private const val MAX_BRIEF_APPS = 12
  private const val MAX_BRIEF_PROCESSES = 8
  private const val MAX_BRIEF_KERNEL_ROWS = 6
  private const val MAX_BRIEF_DETAILED_CYCLES = 7
  private const val MAX_BRIEF_SESSIONS = 40
  private const val MAX_BRIEF_SPIKES = 20
  private const val MAX_BRIEF_TOP_FREQUENCIES = 3
  private const val MAX_BRIEF_OFFENDERS = 8

  private val json =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
      explicitNulls = false
    }

  fun toJson(bundle: BatteryExportBundle): String = json.encodeToString(BatteryExportBundle.serializer(), bundle)

  fun fromJson(raw: String): BatteryExportBundle = json.decodeFromString(BatteryExportBundle.serializer(), raw)

  // region Scope

  /** Cycles covered by [scope], newest first. */
  fun selectCycles(cycles: List<BatteryCycle>, scope: ExportScope, nowMs: Long): List<BatteryCycle> {
    val sorted = cycles.sortedByDescending(BatteryCycle::startedAtMs)
    return when (scope) {
      ExportScope.CurrentCycle -> listOfNotNull(sorted.firstOrNull { it.status == CycleStatus.ACTIVE } ?: sorted.firstOrNull())
      is ExportScope.SelectedCycles -> sorted.filter { it.id in scope.cycleIds }
      is ExportScope.LastCycles -> sorted.take(scope.count)
      is ExportScope.LastDays,
      is ExportScope.CustomRange,
      -> {
        val range = timeRange(scope, nowMs) ?: return emptyList()
        sorted.filter { it.startedAtMs <= range.last && (it.endedAtMs ?: nowMs) >= range.first }
      }
      ExportScope.All -> sorted
    }
  }

  /** The time window of a day-based scope, or null for cycle-based scopes. */
  fun timeRange(scope: ExportScope, nowMs: Long): LongRange? =
    when (scope) {
      is ExportScope.LastDays -> (nowMs - scope.days * 86_400_000L)..nowMs
      is ExportScope.CustomRange -> scope.fromMs..scope.toMs
      else -> null
    }

  /**
   * Assembles a bundle from already loaded records, keeping only what [scope] covers. Battery health and trends are
   * the exception: they use every cycle in [cycles] and session in [healthSessions]. Anything that names an app stays
   * within the scope the user picked.
   */
  fun buildBundle(
    scope: ExportScope,
    nowMs: Long,
    device: DeviceInfo,
    cycles: List<BatteryCycle>,
    plugSessions: List<PlugSession> = emptyList(),
    samples: List<TelemetrySample> = emptyList(),
    appUsage: List<AppPowerUsage> = emptyList(),
    kernelWakelocks: List<KernelWakelockDelta> = emptyList(),
    heatSpikes: List<HeatSpike> = emptyList(),
    anomalies: List<BatteryAnomaly> = emptyList(),
    healthSessions: List<PlugSession> = plugSessions,
  ): BatteryExportBundle {
    val selected = selectCycles(cycles, scope, nowMs)
    val ids = selected.mapTo(HashSet(), BatteryCycle::id)
    val range = timeRange(scope, nowMs)

    fun covers(cycleId: Long?, fromMs: Long, toMs: Long): Boolean =
      when {
        scope is ExportScope.All -> true
        range != null -> fromMs <= range.last && toMs >= range.first
        else -> cycleId != null && cycleId in ids
      }

    return BatteryExportBundle(
      exportedAtMs = nowMs,
      exportScope =
        ExportScopeInfo(
          key = scope.key,
          label = scope.label,
          fromMs = range?.first ?: selected.minOfOrNull(BatteryCycle::startedAtMs),
          toMs = range?.last ?: selected.maxOfOrNull { it.endedAtMs ?: nowMs },
        ),
      device = device,
      cycles = selected.map(::toExport),
      plugSessions = plugSessions.filter { covers(it.cycleId, it.startedAtMs, it.endedAtMs ?: nowMs) },
      timelineSamples = samples.filter { covers(it.cycleId, it.tsMs, it.tsMs) },
      appUsage = appUsage.filter { it.cycleId in ids },
      kernelWakelocks = kernelWakelocks.filter { it.cycleId in ids },
      heatSpikes = heatSpikes.filter { it.cycleId in ids && covers(it.cycleId, it.startedAtMs, it.endedAtMs ?: nowMs) },
      anomalies = anomalies.filter { it.cycleId in ids },
      healthSummary = if (cycles.isEmpty()) null else BatteryInsightsCalculator.health(cycles, healthSessions, nowMs),
      cycleTrends = BatteryInsightsCalculator.trends(cycles),
      profileComparisons = BatteryInsightsCalculator.profiles(selected),
      repeatOffenders = BatteryInsightsCalculator.repeatOffenders(anomalies.filter { it.cycleId in ids }),
    )
  }

  private fun toExport(cycle: BatteryCycle) =
    CycleExport(
      id = cycle.id,
      status = cycle.status,
      startedAtMs = cycle.startedAtMs,
      endedAtMs = cycle.endedAtMs,
      startPct = cycle.startPct,
      endPct = cycle.endPct,
      startChargeUah = cycle.startChargeUah,
      endChargeUah = cycle.endChargeUah,
      chargeFullUah = cycle.chargeFullUah,
      chargeFullDesignUah = cycle.chargeFullDesignUah,
      hardwareCycleCount = cycle.hardwareCycleCount,
      activeProfileId = cycle.activeProfileId,
      activeProfileName = cycle.activeProfileName,
      onBatteryMs = cycle.onBatteryMs,
      screenOnMs = cycle.screenOnMs,
      screenOffMs = cycle.screenOffMs,
      deepSleepMs = cycle.deepSleepMs,
      awakeScreenOffMs = cycle.awakeScreenOffMs,
      deepSleepPct = cycle.deepSleepPct,
      bypassMs = cycle.bypassMs,
      chargingMs = cycle.chargingMs,
      topUpCount = cycle.topUpCount,
      dischargePctTotal = cycle.dischargePctTotal,
      screenOnDropPct = cycle.screenOnDropPct,
      screenOffDropPct = cycle.screenOffDropPct,
      overallDrainPctPerHour = cycle.overallDrainPctPerHour,
      screenOnDrainPctPerHour = cycle.screenOnDrainPctPerHour,
      screenOffDrainPctPerHour = cycle.screenOffDrainPctPerHour,
      avgActiveMw = cycle.avgActiveMw,
      avgStandbyMw = cycle.avgStandbyMw,
      batteryTempAvgC = cycle.batteryTempAvgC,
      batteryTempPeakC = cycle.batteryTempPeakC,
      cpuTempAvgC = cycle.cpuTempAvgC,
      cpuTempPeakC = cycle.cpuTempPeakC,
      skinTempPeakC = cycle.skinTempPeakC,
      batteryWarm38Ms = cycle.batteryWarm38Ms,
      batteryWarm42Ms = cycle.batteryWarm42Ms,
      throttleEventCount = cycle.throttleEventCount,
      cpuFreqResidency = cycle.cpuFreqResidency,
    )

  // endregion

  // region Markdown

  fun toMarkdown(bundle: BatteryExportBundle, timeZone: TimeZone = TimeZone.getDefault()): String {
    val clock = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { this.timeZone = timeZone }
    fun time(ms: Long) = clock.format(Date(ms))

    return buildString {
      appendLine("# KernelMan Battery Brief")
      appendLine()
      val device = bundle.device
      appendLine("- Device: ${device.manufacturer} ${device.model} · Android ${device.androidRelease} (SDK ${device.sdkInt})")
      if (device.kernelVersion.isNotBlank()) appendLine("- Kernel: ${device.kernelVersion}")
      batteryHealth(device)?.let { appendLine("- Battery: $it") }
      device.activeProfileName?.let { appendLine("- KernelMan profile: $it") }
      appendLine("- Scope: ${bundle.exportScope.label} · exported ${time(bundle.exportedAtMs)} ${timeZone.id}")
      appendLine("- Rates exclude charging and Bypass time; * marks standby with <15m screen-off. Per-app mAh are estimates. schemaVersion ${bundle.schemaVersion}")
      appendLine()

      if (bundle.cycles.isEmpty()) {
        appendLine("No battery cycles were recorded in this scope.")
        appendLine()
        // The first cycle starts at an unplug, so there may already be charging worth reporting.
        appendPlugSessions(bundle, ::time)
        return@buildString
      }

      appendLine("## Cycles")
      appendLine()
      appendLine("| ID | Started | Battery % | On battery | Screen on | Screen off | %/hr on | %/hr standby | Deep sleep | Battery °C avg/peak | CPU °C avg/peak | Throttled | Profile |")
      appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
      bundle.cycles.forEach { cycle ->
        val lowStandbySample = cycle.screenOffMs in 1L until BatteryInsightsCalculator.LOW_STANDBY_SAMPLE_MS
        val standbySuffix = if (lowStandbySample) "*" else ""
        val row =
          listOf(
            "#${cycle.id}" + if (cycle.status == CycleStatus.ACTIVE) " (active)" else "",
            time(cycle.startedAtMs),
            "${cycle.startPct.orDash()} → ${cycle.endPct.orDash()}",
            BatteryFormat.duration(cycle.onBatteryMs),
            BatteryFormat.duration(cycle.screenOnMs),
            BatteryFormat.duration(cycle.screenOffMs),
            number(cycle.screenOnDrainPctPerHour),
            cycle.screenOffDrainPctPerHour?.let { "${number(it)}$standbySuffix" } ?: "–",
            cycle.deepSleepPct?.let { "${number(it, 0)}%$standbySuffix" } ?: "–",
            "${number(cycle.batteryTempAvgC)} / ${number(cycle.batteryTempPeakC)}",
            "${number(cycle.cpuTempAvgC)} / ${number(cycle.cpuTempPeakC)}",
            "${cycle.throttleEventCount}×",
            cycle.activeProfileName?.let(::cell) ?: "–",
          )
        appendLine(row.joinToString(" | ", "| ", " |"))
      }
      appendLine()

      bundle.healthSummary?.let { appendHealth(it, bundle.cycleTrends) }
      if (bundle.profileComparisons.size >= 2) appendProfileComparison(bundle.profileComparisons)

      appendLine("## Needs attention")
      appendLine()
      if (bundle.anomalies.isEmpty()) {
        appendLine("Nothing flagged.")
      } else {
        bundle.anomalies.sortedByDescending(BatteryAnomaly::severity).forEach { anomaly ->
          appendLine("- **${anomaly.severity} ${anomaly.ruleId}** (cycle #${anomaly.cycleId}, ${time(anomaly.detectedAtMs)}): ${anomaly.plainSummary}")
          val target = listOfNotNull(anomaly.packageName, anomaly.processName?.let { "process `$it`" }, anomaly.uid?.let { "uid $it" })
          if (target.isNotEmpty()) appendLine("  - Target: ${target.joinToString(" · ")}")
          if (anomaly.evidence.isNotEmpty()) appendLine("  - Evidence: `${anomaly.evidence}`")
        }
      }
      if (bundle.repeatOffenders.isNotEmpty()) {
        appendLine("- Repeat offenders: ${bundle.repeatOffenders.take(MAX_BRIEF_OFFENDERS).joinToString { "${it.name} (${it.cycleCount} cycles, mostly ${it.topRule})" }}")
      }
      appendLine()

      appendLine("## Heat")
      appendLine()
      bundle.cycles.take(MAX_BRIEF_DETAILED_CYCLES).forEach { cycle ->
        appendLine(
          "- #${cycle.id}: battery ≥38°C for ${BatteryFormat.duration(cycle.batteryWarm38Ms)}, ≥42°C for ${BatteryFormat.duration(cycle.batteryWarm42Ms)}, " +
            "skin peak ${number(cycle.skinTempPeakC)}°C, avg draw ${number(cycle.avgActiveMw, 0)} mW active / ${number(cycle.avgStandbyMw, 0)} mW standby",
        )
      }
      bundle.heatSpikes.takeLast(MAX_BRIEF_SPIKES).forEach { spike ->
        val state = listOfNotNull(
          if (spike.screenOn) "screen on" else "screen off",
          "charging".takeIf { spike.isCharging },
          "bypass".takeIf { spike.isBypass },
          "throttling".takeIf { spike.throttling },
        )
        appendLine(
          "- Spike ${time(spike.startedAtMs)} (${spike.endedAtMs?.let { BatteryFormat.duration(it - spike.startedAtMs) } ?: "ongoing"}): " +
            "battery ${number(spike.peakBatteryTempC)}°C, CPU ${number(spike.peakCpuTempC)}°C, ${state.joinToString()}" +
            (spike.foregroundPackage?.let { ", app $it" } ?: "") +
            if (spike.topProcesses.isEmpty()) "" else ", top: ${spike.topProcesses.take(3).joinToString { it.name }}",
        )
      }
      appendLine()

      appendCpuScaling(bundle)

      appendLine("## Top consumers")
      bundle.cycles.take(MAX_BRIEF_DETAILED_CYCLES).forEach { cycle ->
        val usage = bundle.appUsage.filter { it.cycleId == cycle.id }
        val kernel = bundle.kernelWakelocks.filter { it.cycleId == cycle.id }
        if (usage.isEmpty() && kernel.isEmpty()) return@forEach
        appendLine()
        appendLine("### Cycle #${cycle.id}")
        appendLine()
        val apps = usage.filter { it.processName.isEmpty() }.take(MAX_BRIEF_APPS)
        if (apps.isNotEmpty()) {
          appendLine("| App | uid | mAh | Share | CPU fg | CPU bg | Wakelock (top) | Wakeups | Background data |")
          appendLine("|---|---|---|---|---|---|---|---|---|")
          apps.forEach { app ->
            val topWakelock = app.topWakelocks.firstOrNull()?.let { " (${cell(it.name)})" }.orEmpty()
            val row =
              listOf(
                cell(formatAppName(app)),
                app.uid.toString(),
                number(app.estimatedMah),
                "${number(app.drainSharePct)}%",
                BatteryFormat.duration(app.fgCpuMs),
                BatteryFormat.duration(app.bgCpuMs),
                BatteryFormat.duration(app.wakelockMs) + topWakelock,
                app.alarmWakeups.toString(),
                BatteryFormat.bytes(app.backgroundBytes),
              )
            appendLine(row.joinToString(" | ", "| ", " |"))
          }
          appendLine()
        }
        val processes = usage.filter { it.processName.isNotEmpty() }.take(MAX_BRIEF_PROCESSES)
        if (processes.isNotEmpty()) {
          appendLine("- System processes by CPU: ${processes.joinToString { "${it.name} ${BatteryFormat.duration(it.cpuMs)}" }}")
        }
        WakelockKind.entries.forEach { kind ->
          val rows = kernel.filter { it.kind == kind }.take(MAX_BRIEF_KERNEL_ROWS)
          if (rows.isNotEmpty()) {
            val label =
              when (kind) {
                WakelockKind.KWL -> "Kernel wakelocks"
                WakelockKind.WAKEUP_REASON -> "Wakeup reasons"
                WakelockKind.WAKEUP_SOURCE -> "Wakeup sources"
              }
            appendLine("- $label: ${rows.joinToString { "`${it.name}` ${BatteryFormat.duration(it.durationMs)} ×${it.count}" }}")
          }
        }
      }
      appendLine()

      appendPlugSessions(bundle, ::time)
      appendLine()
      append("_${bundle.timelineSamples.size} timeline samples are available in the JSON export._")
    }
  }

  private fun StringBuilder.appendHealth(health: BatteryHealthSummary, trends: CycleTrends?) {
    appendLine("## Health & projection")
    appendLine()
    val reported =
      listOfNotNull(
        health.reportedFullMah?.let { "$it mAh" + (health.designMah?.let { design -> " of $design mAh" } ?: "") },
        health.reportedHealthPct?.let { "${number(it)}%" },
        health.hardwareCycleCount?.let { "$it hardware cycles" },
      )
    if (reported.isNotEmpty()) appendLine("- Fuel gauge: ${reported.joinToString(" · ")}")
    if (health.measuredFullMah != null) {
      val pct = health.measuredHealthPct?.let { " · ${number(it)}%" }.orEmpty()
      appendLine("- Measured from charge moved: ${health.measuredFullMah} mAh$pct (median of ${health.measurementCount})")
    }
    health.projection?.let { projection ->
      val parts =
        listOfNotNull(
          projection.remainingCycles?.let { "~${number(it, 0)} full cycles" },
          projection.estimatedMonths?.let { "~${number(it, 0)} months" },
          projection.wearPctPer100Cycles?.let { "wear ${number(it, 2)}% per 100 cycles" },
          projection.fullCyclesPerDay?.let { "${number(it, 2)} full cycles/day" },
        )
      appendLine("- To ${number(projection.targetHealthPct, 0)}% health: ${parts.joinToString(" · ")} (${projection.confidence}, ${number(projection.observedDays)} days observed)")
    }
    val care = health.care
    appendLine("- Care: ${care.verdict}")
    appendLine(
      "- Per cycle ≥38°C ${BatteryFormat.duration(care.avgWarm38MsPerCycle)}, ≥42°C ${BatteryFormat.duration(care.avgWarm42MsPerCycle)}; " +
        "charges peak at ${number(care.avgPeakChargingTempC)}°C and ${number(care.avgPeakChargePct, 0)}%; Bypass ${BatteryFormat.duration(care.totalBypassMs)} in total",
    )
    if (trends != null) {
      appendLine()
      appendLine("| Cycle averages | Cycles | On battery | Screen on | %/hr on | %/hr standby | Deep sleep | Battery °C |")
      appendLine("|---|---|---|---|---|---|---|---|")
      listOfNotNull("Recent" to trends.recent, trends.earlier?.let { "Earlier" to it }).forEach { (label, average) ->
        val row =
          listOf(
            label,
            average.cycleCount.toString(),
            BatteryFormat.duration(average.avgOnBatteryMs),
            BatteryFormat.duration(average.avgScreenOnMs),
            number(average.activePctPerHour),
            number(average.standbyPctPerHour),
            average.deepSleepPct?.let { "${number(it, 0)}%" } ?: "–",
            number(average.batteryTempC),
          )
        appendLine(row.joinToString(" | ", "| ", " |"))
      }
    }
    appendLine()
  }

  private fun StringBuilder.appendProfileComparison(profiles: List<ProfileComparisonRow>) {
    appendLine("## Profile comparison")
    appendLine()
    appendLine("| Profile | Cycles | %/hr on | %/hr standby | Battery °C | CPU °C | Throttled/cycle |")
    appendLine("|---|---|---|---|---|---|---|")
    profiles.forEach { profile ->
      val row =
        listOf(
          cell(profile.profileName),
          profile.cycleCount.toString(),
          number(profile.activePctPerHour),
          number(profile.standbyPctPerHour),
          number(profile.batteryTempC),
          number(profile.cpuTempC),
          number(profile.avgThrottleCount),
        )
      appendLine(row.joinToString(" | ", "| ", " |"))
    }
    appendLine()
  }

  private fun StringBuilder.appendCpuScaling(bundle: BatteryExportBundle) {
    val detailed = bundle.cycles.take(MAX_BRIEF_DETAILED_CYCLES)
    val withResidency = detailed.filter { it.cpuFreqResidency.isNotEmpty() }
    val screenOn = bundle.timelineSamples.filter(TelemetrySample::screenOn).groupBy(TelemetrySample::cycleId)
    val displays = detailed.mapNotNull { cycle -> displaySummary(screenOn[cycle.id].orEmpty())?.let { "- #${cycle.id} with the screen on: $it" } }
    if (withResidency.isEmpty() && displays.isEmpty()) return

    appendLine("## CPU scaling & residency")
    appendLine()
    if (withResidency.isNotEmpty()) {
      appendLine("Time per clock includes idle time. High band is the fastest quarter of a cluster's clocks; pinned is the share of screen-on readings with a minimum clock at least twice the lowest.")
      appendLine()
      appendLine("| Cycle | Cluster | Avg MHz | High band | Min pinned | Top clocks |")
      appendLine("|---|---|---|---|---|---|")
      withResidency.forEach { cycle ->
        val labels = CpuClusters.labels(cycle.cpuFreqResidency.map(ClusterFreqResidency::policyName))
        cycle.cpuFreqResidency.forEach { cluster ->
          val row =
            listOf(
              "#${cycle.id}",
              "${labels[cluster.policyName]} (${cell(cluster.policyName)})",
              number(cluster.avgFreqMhz, 0),
              "${number(cluster.highBandPct)}%",
              cluster.minPinnedPct?.let { "${number(it, 0)}%" } ?: "–",
              cluster.topFrequencies.take(MAX_BRIEF_TOP_FREQUENCIES).joinToString { "${number(it.freqKhz / 1_000.0, 0)} MHz ${number(it.pct, 0)}%" },
            )
          appendLine(row.joinToString(" | ", "| ", " |"))
        }
      }
      appendLine()
    }
    displays.forEach(::appendLine)
    if (displays.isNotEmpty()) appendLine()
  }

  private fun displaySummary(screenOn: List<TelemetrySample>): String? {
    val brightness = screenOn.mapNotNull(TelemetrySample::screenBrightness)
    val rates = screenOn.mapNotNull(TelemetrySample::refreshRateHz).groupingBy { it }.eachCount()
    val boosts = screenOn.mapNotNull(TelemetrySample::powerHalMinBoost)
    return listOfNotNull(
      if (brightness.isEmpty()) null else "brightness avg ${number(brightness.average(), 0)} (max ${brightness.max()})",
      if (rates.isEmpty()) null else "refresh ${rates.entries.sortedByDescending { it.value }.joinToString { "${number(it.key, 0)} Hz ×${it.value}" }}",
      if (boosts.isEmpty()) null else "PowerHAL floor held in ${boosts.size} of ${screenOn.size} readings, last `${boosts.last()}`",
    ).joinToString(" · ").ifEmpty { null }
  }

  private fun StringBuilder.appendPlugSessions(bundle: BatteryExportBundle, time: (Long) -> String) {
    appendLine("## Plug-ins and charges")
    appendLine()
    if (bundle.plugSessions.isEmpty()) {
      appendLine("None recorded.")
    } else {
      appendLine("| Plugged in | Duration | Kind | Battery % | Charger | W avg/peak | Battery °C peak | CPU °C peak | Ended cycle |")
      appendLine("|---|---|---|---|---|---|---|---|---|")
      bundle.plugSessions.takeLast(MAX_BRIEF_SESSIONS).forEach { session ->
        val row =
          listOf(
            time(session.startedAtMs),
            session.endedAtMs?.let { BatteryFormat.duration(it - session.startedAtMs) } ?: "ongoing",
            session.kind.label,
            "${session.startPct.orDash()} → ${session.endPct.orDash()}",
            session.chargerType?.let(::cell) ?: "–",
            "${number(session.avgWatts)} / ${number(session.peakWatts)}",
            number(session.peakBatteryTempC),
            number(session.peakCpuTempC),
            if (session.endedCycle) "yes" else "no",
          )
        appendLine(row.joinToString(" | ", "| ", " |"))
      }
    }
  }

  private fun batteryHealth(device: DeviceInfo): String? {
    val parts = mutableListOf<String>()
    if (device.batteryFullMah != null) {
      parts += "${device.batteryFullMah} mAh full"
      if (device.batteryDesignMah != null && device.batteryDesignMah > 0) {
        parts += "${device.batteryDesignMah} mAh design (${device.batteryFullMah * 100 / device.batteryDesignMah}% health)"
      }
    }
    device.hardwareCycleCount?.let { parts += "$it hardware cycles" }
    return parts.joinToString(" · ").ifEmpty { null }
  }

  private fun number(value: Double?, digits: Int = 1): String = value?.let { BatteryFormat.decimal(it, digits) } ?: "–"

  private fun Int?.orDash(): String = this?.toString() ?: "–"

  private fun formatAppName(app: AppPowerUsage): String {
    val label = app.displayLabel?.trim()?.takeIf(String::isNotEmpty)
    val pkg = app.packageName?.trim()?.takeIf(String::isNotEmpty)
    return when {
      label != null && pkg != null && !label.equals(pkg, ignoreCase = true) -> "$label ($pkg)"
      pkg != null -> pkg
      else -> app.name
    }
  }

  private fun cell(value: String): String = value.replace("|", "\\|").replace('\n', ' ')

  // endregion

  // region Reading and writing files

  suspend fun collect(context: Context, scope: ExportScope): BatteryExportBundle =
    withContext(Dispatchers.IO) {
      val database = BatteryDatabase.get(context)
      val nowMs = System.currentTimeMillis()
      val cycles = database.cycles()
      val selected = selectCycles(cycles, scope, nowMs).map(BatteryCycle::id)
      val range = if (scope is ExportScope.All) 0L..Long.MAX_VALUE else timeRange(scope, nowMs)
      buildBundle(
        scope = scope,
        nowMs = nowMs,
        device = deviceInfo(context, cycles.firstOrNull()),
        cycles = cycles,
        plugSessions = if (range != null) database.plugSessionsBetween(range.first, range.last) else database.plugSessions(selected),
        samples = if (range != null) database.samplesBetween(range.first, range.last) else database.samples(selected),
        appUsage = database.appUsage(selected),
        kernelWakelocks = database.kernelWakelocks(selected),
        heatSpikes = database.heatSpikes(selected),
        anomalies = database.anomalies(selected),
        healthSessions = database.allPlugSessions(),
      )
    }

  /** Writes an export into the app's cache, replacing older ones, and returns the file. */
  suspend fun writeToCache(context: Context, scope: ExportScope, format: ExportFormat): File =
    withContext(Dispatchers.IO) {
      val directory = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
      val cutoffMs = System.currentTimeMillis() - 3_600_000L
      directory.listFiles()?.filter { it.lastModified() < cutoffMs }?.forEach(File::delete)
      File(directory, fileName(format)).also { write(context, scope, format, it) }
    }

  suspend fun write(context: Context, scope: ExportScope, format: ExportFormat, target: File) {
    withContext(Dispatchers.IO) {
      target.parentFile?.mkdirs()
      when (format) {
        ExportFormat.JSON -> target.writeText(toJson(collect(context, scope)))
        ExportFormat.MARKDOWN -> target.writeText(toMarkdown(collect(context, scope)))
        ExportFormat.DATABASE -> BatteryDatabase.get(context).copyTo(target)
      }
    }
  }

  fun shareUri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

  fun fileName(format: ExportFormat, nowMs: Long = System.currentTimeMillis()): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMs))
    return if (format == ExportFormat.DATABASE) "kernelman_battery_$stamp.db" else "battery-report-$stamp.${format.extension}"
  }

  private suspend fun deviceInfo(context: Context, latest: BatteryCycle?): DeviceInfo {
    val profiles = runCatching { CpuProfileRepository(context).state.first() }.getOrNull()
    return DeviceInfo(
      manufacturer = Build.MANUFACTURER.orEmpty(),
      model = Build.MODEL.orEmpty(),
      androidRelease = Build.VERSION.RELEASE.orEmpty(),
      sdkInt = Build.VERSION.SDK_INT,
      kernelVersion = System.getProperty("os.version").orEmpty(),
      batteryDesignMah = latest?.chargeFullDesignUah?.let { (it / 1_000L).toInt() },
      batteryFullMah = latest?.chargeFullUah?.let { (it / 1_000L).toInt() },
      hardwareCycleCount = latest?.hardwareCycleCount,
      activeProfileName = profiles?.let { state -> state.profiles.firstOrNull { it.id == state.lastAppliedProfileId }?.name },
    )
  }

  // endregion
}
