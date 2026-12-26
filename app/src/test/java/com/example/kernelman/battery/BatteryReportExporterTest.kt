package com.example.kernelman.battery

import java.util.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryReportExporterTest {
  private val now = 1_700_000_000_000L
  private val device =
    DeviceInfo(
      manufacturer = "Xiaomi",
      model = "Test Phone",
      androidRelease = "16",
      sdkInt = 36,
      kernelVersion = "6.1.0-test",
      batteryDesignMah = 5_000,
      batteryFullMah = 4_500,
      hardwareCycleCount = 719,
      activeProfileName = "Balanced",
    )

  private val residency =
    listOf(
      ClusterFreqResidency("policy0", 1_000L, 364_800L, avgFreqMhz = 912.4, highBandPct = 41.3, minPinnedPct = 75.0, topFrequencies = listOf(FreqShare(1_843_200L, 41.0), FreqShare(364_800L, 35.0))),
      ClusterFreqResidency("policy7", 1_000L, 480_000L, avgFreqMhz = 1_100.0, highBandPct = 2.0),
    )

  // Newest first: 5 is active, 4 ended a day ago, and so on back to 1.
  private val cycles =
    (1L..5L).map { id ->
      val startedAtMs = now - (6 - id) * DAY
      BatteryCycle(
        id = id,
        startedAtMs = startedAtMs,
        endedAtMs = if (id == 5L) null else startedAtMs + DAY / 2,
        status = if (id == 5L) CycleStatus.ACTIVE else CycleStatus.COMPLETED,
        startPct = 80,
        endPct = 30,
        screenOnMs = 4 * HOUR,
        screenOffMs = 8 * HOUR,
        deepSleepMs = 7 * HOUR,
        dischargePctTotal = 50.0,
        screenOnDropPct = 40.0,
        screenOffDropPct = 10.0,
        batteryTempAvgC = 31.4,
        batteryTempPeakC = 41.2,
        activeProfileName = if (id == 2L) "Saver" else "Balanced",
        chargeFullUah = 4_500_000L,
        chargeFullDesignUah = 5_000_000L,
        hardwareCycleCount = 719,
        cpuFreqResidency = if (id < 4L) emptyList() else residency,
      )
    }

  private val sessions =
    listOf(
      plug(id = 1L, cycleId = 5L, startedAtMs = now - 2 * HOUR, kind = PlugKind.TOP_UP),
      plug(id = 2L, cycleId = 5L, startedAtMs = now - HOUR, kind = PlugKind.BYPASS),
      plug(id = 3L, cycleId = 4L, startedAtMs = now - DAY - DAY / 2, kind = PlugKind.CHARGE).copy(endedCycle = true),
      plug(id = 4L, cycleId = null, startedAtMs = now - 20 * DAY, kind = PlugKind.CHARGE),
    )

  private val samples =
    listOf(
      sample(cycleId = 5L, tsMs = now - HOUR).copy(
        screenOn = true,
        screenBrightness = 128,
        refreshRateHz = 120.0,
        cpuMinFreqsKhz = mapOf("policy0" to 1_843_200L),
        cpuMaxFreqsKhz = mapOf("policy0" to 2_016_000L),
        powerHalMinBoost = "0:1843200",
        foregroundPackage = "com.example.game", topProcesses = listOf(TopProcess("com.example.game", 77, 10_001, 5_000L, 42.5))),
      sample(cycleId = 4L, tsMs = now - 2 * DAY + 1),
      sample(cycleId = 1L, tsMs = now - 5 * DAY),
    )

  private val anomaly =
    BatteryAnomaly(
      cycleId = 5L,
      detectedAtMs = now,
      ruleId = AnomalyRule.BG_DRAIN,
      severity = AnomalySeverity.HIGH,
      uid = 10_001,
      packageName = "com.example.chat",
      displayName = "Chat",
      title = "Chat is busy in the background",
      plainSummary = "Chat used 16% of your battery in the background.",
      actionHint = "Restrict it.",
      evidence = JsonObject(mapOf("backgroundSharePct" to JsonPrimitive(16.2))),
    )

  @Test
  fun `json round trips with schema version two`() {
    val bundle = bundle(ExportScope.All)
    val raw = BatteryReportExporter.toJson(bundle)

    assertEquals(bundle, BatteryReportExporter.fromJson(raw))
    val root = Json.parseToJsonElement(raw).jsonObject
    assertEquals("2", root.getValue("schemaVersion").jsonPrimitive.content)
    assertEquals("all", root.getValue("exportScope").jsonObject.getValue("key").jsonPrimitive.content)
    assertEquals(
      setOf("schemaVersion", "exportedAtMs", "exportScope", "device", "cycles", "plugSessions", "timelineSamples", "appUsage", "kernelWakelocks", "heatSpikes", "anomalies", "healthSummary", "profileComparisons", "repeatOffenders", "cycleTrends"),
      root.keys,
    )
  }

  @Test
  fun `json uses the documented field names`() {
    val root = Json.parseToJsonElement(BatteryReportExporter.toJson(bundle(ExportScope.CurrentCycle))).jsonObject
    val sample = root.getValue("timelineSamples").jsonArray.single().jsonObject
    listOf("tsMs", "trigger", "pct", "mV", "mA", "mW", "batteryTempC", "cpuTempC", "skinTempC", "throttling", "screenOn", "usbOnline", "charging", "bypass", "fgPackage", "topProcesses", "screenBrightness", "refreshRateHz", "cpuMinFreqsKhz", "cpuMaxFreqsKhz", "powerHalMinBoost")
      .forEach { assertTrue("missing $it", it in sample) }
    val cycle = root.getValue("cycles").jsonArray.single().jsonObject
    assertEquals(10.0, cycle.getValue("screenOnDrainPctPerHour").jsonPrimitive.content.toDouble(), 0.001)
    assertEquals("policy0", cycle.getValue("cpuFreqResidency").jsonArray.first().jsonObject.getValue("policyName").jsonPrimitive.content)
    assertEquals("true", bundleSession(ExportScope.SelectedCycles(setOf(4L))).getValue("endedCycle").jsonPrimitive.content)
  }

  @Test
  fun `cycle scopes include exactly their cycles`() {
    fun ids(scope: ExportScope) = bundle(scope).cycles.map(CycleExport::id)
    assertEquals(listOf(5L), ids(ExportScope.CurrentCycle))
    assertEquals(listOf(4L, 2L), ids(ExportScope.SelectedCycles(setOf(2L, 4L))))
    assertEquals(listOf(5L, 4L, 3L), ids(ExportScope.LastCycles(3)))
    assertEquals(listOf(5L, 4L, 3L, 2L, 1L), ids(ExportScope.All))

    val current = bundle(ExportScope.CurrentCycle)
    assertEquals("every raw session of the cycle", listOf(1L, 2L), current.plugSessions.map(PlugSession::id))
    assertEquals(1, current.timelineSamples.size)
    assertEquals(1, current.anomalies.size)
  }

  @Test
  fun `current scope falls back to the latest finished cycle`() {
    val finished = cycles.filter { it.status == CycleStatus.COMPLETED }
    assertEquals(listOf(4L), BatteryReportExporter.selectCycles(finished, ExportScope.CurrentCycle, now).map(BatteryCycle::id))
  }

  @Test
  fun `day scopes clip readings and keep overlapping cycles`() {
    val day = bundle(ExportScope.LastDays(1))
    assertEquals(listOf(5L), day.cycles.map(CycleExport::id))
    assertEquals(1, day.timelineSamples.size)
    assertEquals(now - DAY, day.exportScope.fromMs)

    val range = bundle(ExportScope.CustomRange(now - 2 * DAY, now - 2 * DAY + HOUR))
    assertEquals(listOf(4L), range.cycles.map(CycleExport::id))
    assertEquals(listOf(4L), range.timelineSamples.map(TelemetrySample::cycleId))
    assertTrue(range.anomalies.isEmpty())
  }

  @Test
  fun `sessions recorded outside any cycle are exported with everything`() {
    assertTrue(bundle(ExportScope.All).plugSessions.any { it.cycleId == null })
    assertTrue(bundle(ExportScope.LastDays(30)).plugSessions.any { it.cycleId == null })
    assertFalse(bundle(ExportScope.LastDays(7)).plugSessions.any { it.cycleId == null })
  }

  @Test
  fun `parses command line scopes and formats`() {
    assertEquals(ExportScope.CurrentCycle, ExportScope.parse(null))
    assertEquals(ExportScope.LastCycles(3), ExportScope.parse("last_3_cycles"))
    assertEquals(ExportScope.LastDays(1), ExportScope.parse("last_1_days"))
    assertEquals(ExportScope.LastDays(30), ExportScope.parse(" LAST_30_DAYS "))
    assertEquals(ExportScope.SelectedCycles(setOf(4L, 5L)), ExportScope.parse("cycles:4,5"))
    assertEquals(ExportScope.All, ExportScope.parse("all"))
    assertEquals(ExportScope.CustomRange(1L, 2L), ExportScope.parse("custom", 1L, 2L))
    assertNull(ExportScope.parse("custom", 2L, 1L))
    assertNull(ExportScope.parse("last_0_days"))
    assertNull(ExportScope.parse("yesterday"))
    listOf(ExportScope.LastCycles(7), ExportScope.LastDays(7), ExportScope.All).forEach { assertEquals(it, ExportScope.parse(it.key)) }

    assertEquals(ExportFormat.JSON, ExportFormat.parse(null))
    assertEquals(ExportFormat.MARKDOWN, ExportFormat.parse("markdown"))
    assertEquals(ExportFormat.MARKDOWN, ExportFormat.parse("md"))
    assertNull(ExportFormat.parse("xml"))
  }

  @Test
  fun `export paths are validated and quoted for the shell`() {
    assertTrue(BatteryExportReceiver.isValidOutPath("/sdcard/Download/report.json"))
    listOf("report.json", "/sdcard/", "/sdcard/../data/x", "/sdcard/a\nb").forEach { assertFalse(it, BatteryExportReceiver.isValidOutPath(it)) }
    assertEquals("'/sdcard/it'\\''s; rm -rf x'", BatteryExportReceiver.shellQuote("/sdcard/it's; rm -rf x"))
  }

  @Test
  fun `markdown brief covers every section`() {
    val brief = BatteryReportExporter.toMarkdown(bundle(ExportScope.CurrentCycle), TimeZone.getTimeZone("UTC"))

    listOf("# KernelMan Battery Brief", "## Cycles", "## Needs attention", "## Health & projection", "## Heat", "## CPU scaling & residency", "## Top consumers", "## Plug-ins and charges").forEach {
      assertTrue("missing $it", brief.contains(it))
    }
    assertTrue(brief.contains("4500 mAh full · 5000 mAh design (90% health) · 719 hardware cycles"))
    assertTrue(brief.contains("| #5 (active) | 2023-11-13 22:13 | 80 → 30 | 12h 0m | 4h 0m | 8h 0m | 10.0 | 1.3 | 88% | 31.4 / 41.2 |"))
    assertTrue(brief.contains("**HIGH BG_DRAIN**"))
    assertTrue(brief.contains("""{"backgroundSharePct":16.2}"""))
    assertTrue(brief.contains("| Chat (com.example.chat) | 10001 |"))
    assertTrue(brief.contains("| Top-up |"))
    assertTrue(brief.contains("| Bypass |"))
    assertTrue(brief.contains("`qcom_rx_wakelock` 10m ×3"))
    assertFalse("no unresolved values leak into the text", brief.contains("null"))
  }

  @Test
  fun `markdown reports health and clocks`() {
    val brief = BatteryReportExporter.toMarkdown(bundle(ExportScope.CurrentCycle), TimeZone.getTimeZone("UTC"))
    assertTrue(brief.contains("- Fuel gauge: 4500 mAh of 5000 mAh · 90.0% · 719 hardware cycles"))
    // 10% lost in 719 cycles leaves as many again until 80%.
    assertTrue(brief.contains("- To 80% health: ~719 full cycles"))
    assertTrue(brief.contains("(EARLY_ESTIMATE, 5.0 days observed)"))
    assertTrue(brief.contains("| Recent | 2 | 12h 0m | 4h 0m | 10.0 | 1.3 | 88% | 31.4 |"))
    assertTrue(brief.contains("| #5 | LITTLE (policy0) | 912 | 41.3% | 75% | 1843 MHz 41%, 365 MHz 35% |"))
    assertTrue(brief.contains("| #5 | BIG (policy7) | 1100 | 2.0% | – |"))
    assertTrue(brief.contains("brightness avg 128 (max 128) · refresh 120 Hz ×1 · PowerHAL floor held in 1 of 1 readings, last `0:1843200`"))
  }

  @Test
  fun `profiles and offenders stay within the exported cycles`() {
    val flags = listOf(4L, 5L).map { anomaly.copy(cycleId = it) }
    fun export(scope: ExportScope) = BatteryReportExporter.buildBundle(scope, now, device, cycles = cycles, anomalies = flags)

    val all = export(ExportScope.All)
    assertEquals(listOf("Balanced", "Saver"), all.profileComparisons.map(ProfileComparisonRow::profileName))
    assertEquals(listOf("Chat"), all.repeatOffenders.map(RepeatOffender::name))
    val brief = BatteryReportExporter.toMarkdown(all)
    assertTrue(brief.contains("## Profile comparison"))
    assertTrue(brief.contains("Repeat offenders: Chat (2 cycles, mostly BG_DRAIN)"))

    val current = export(ExportScope.CurrentCycle)
    assertEquals(1, current.profileComparisons.size)
    assertTrue("apps from cycles the user left out aren't named", current.repeatOffenders.isEmpty())
    assertEquals("ageing needs the whole history", all.healthSummary, current.healthSummary)
    assertFalse(BatteryReportExporter.toMarkdown(current).contains("## Profile comparison"))
  }

  @Test
  fun `reports written before schema two can still be read`() {
    val raw = BatteryReportExporter.toJson(bundle(ExportScope.CurrentCycle))
    val added = setOf("healthSummary", "cycleTrends", "profileComparisons", "repeatOffenders")
    val old = JsonObject(Json.parseToJsonElement(raw).jsonObject.filterKeys { it !in added } + ("schemaVersion" to JsonPrimitive(1)))
    val bundle = BatteryReportExporter.fromJson(old.toString())
    assertEquals(1, bundle.schemaVersion)
    assertNull(bundle.healthSummary)
  }

  @Test
  fun `markdown tables have consistent columns`() {
    val brief = BatteryReportExporter.toMarkdown(bundle(ExportScope.All), TimeZone.getTimeZone("UTC"))
    brief.split("\n\n").filter { it.startsWith("|") }.forEach { table ->
      val widths = table.trim().lines().map { line -> line.replace("\\|", "").count { it == '|' } }.toSet()
      assertEquals(table, 1, widths.size)
    }
  }

  @Test
  fun `markdown marks low-sample standby when screen off is under 15 minutes`() {
    val shortOff = cycles.last().copy(screenOffMs = 7 * 60_000L, deepSleepMs = 4 * 60_000L, screenOffDropPct = 0.25)
    val b = BatteryReportExporter.buildBundle(ExportScope.CurrentCycle, now, device, cycles = listOf(shortOff))
    val brief = BatteryReportExporter.toMarkdown(b, TimeZone.getTimeZone("UTC"))
    assertTrue(brief.contains("| 7m | 10.0 | 2.1* | 57%* |"))
  }

  @Test
  fun `markdown for an empty history says so`() {
    val empty = BatteryReportExporter.buildBundle(ExportScope.CurrentCycle, now, device, cycles = emptyList())
    assertTrue(BatteryReportExporter.toMarkdown(empty).contains("No battery cycles were recorded"))
  }

  @Test
  fun `markdown keeps raw sessions recorded before the first cycle`() {
    val charging = BatteryReportExporter.buildBundle(ExportScope.All, now, device, cycles = emptyList(), plugSessions = sessions.filter { it.cycleId == null })
    val brief = BatteryReportExporter.toMarkdown(charging)
    assertTrue(brief.contains("No battery cycles were recorded"))
    assertTrue(brief.contains("| Charge | 40 → 49 | USB_PD |"))
  }

  private fun bundle(scope: ExportScope) =
    BatteryReportExporter.buildBundle(
      scope = scope,
      nowMs = now,
      device = device,
      cycles = cycles,
      plugSessions = sessions,
      samples = samples,
      appUsage = listOf(AppPowerUsage(cycleId = 5L, uid = 10_001, packageName = "com.example.chat", displayLabel = "Chat", estimatedMah = 120.0, drainSharePct = 16.0, topWakelocks = listOf(NamedDuration("a|b", 5L)))),
      kernelWakelocks = listOf(KernelWakelockDelta(5L, WakelockKind.KWL, "qcom_rx_wakelock", 600_000L, 3)),
      heatSpikes = listOf(HeatSpike(1L, 5L, now - HOUR, now, 42.5, 80.0, screenOn = true, isCharging = false, isBypass = false, throttling = true, foregroundPackage = "com.example.game")),
      anomalies = listOf(anomaly),
    )

  private fun bundleSession(scope: ExportScope): JsonObject =
    Json.parseToJsonElement(BatteryReportExporter.toJson(bundle(scope))).jsonObject.getValue("plugSessions").jsonArray.single().jsonObject

  private fun plug(id: Long, cycleId: Long?, startedAtMs: Long, kind: PlugKind) =
    PlugSession(id = id, cycleId = cycleId, startedAtMs = startedAtMs, endedAtMs = startedAtMs + HOUR / 2, kind = kind, startPct = 40, endPct = 49, deltaPct = 9, chargerType = "USB_PD", peakWatts = 30.0)

  private fun sample(cycleId: Long, tsMs: Long) =
    TelemetrySample(
      cycleId = cycleId,
      tsMs = tsMs,
      trigger = SampleTrigger.INTERVAL.name,
      capacityPct = 50,
      voltageMv = 4_000,
      currentMa = -300,
      powerMw = -1_200,
      batteryTempC = 31.0,
      cpuTempC = 45.0,
      skinTempC = 34.0,
      elapsedRealtimeMs = 1L,
      uptimeMs = 1L,
    )

  private companion object {
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
  }
}
