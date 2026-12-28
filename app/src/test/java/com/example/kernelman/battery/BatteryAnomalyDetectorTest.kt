package com.example.kernelman.battery

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryAnomalyDetectorTest {
  private val healthyCycle =
    BatteryCycle(
      id = 1L,
      startedAtMs = 0L,
      startPct = 80,
      endPct = 40,
      chargeFullUah = 5_000_000L,
      screenOnMs = 4 * HOUR,
      screenOffMs = 10 * HOUR,
      deepSleepMs = 9 * HOUR,
      awakeScreenOffMs = 1 * HOUR,
      dischargePctTotal = 40.0,
      screenOnDropPct = 32.0,
      screenOffDropPct = 8.0,
    )

  @Test
  fun `a healthy cycle raises nothing`() {
    val detail =
      CycleDetail(
        cycle = healthyCycle,
        samples = (0..20).map { sample(minute = it * 30, pct = 80 - it, screenOn = it % 3 == 0, batteryC = 31.0, cpuC = 45.0) },
        plugSessions = listOf(plug(peakC = 38.0)),
        appUsage =
          listOf(
            app("Browser", share = 14.0, fgCpuMs = 50 * MINUTE, bgCpuMs = 4 * MINUTE, wakeups = 12, wakelockMs = 3 * MINUTE, bgBytes = 20_000_000L),
            app("Mail", uid = 10_002, share = 2.0, bgCpuMs = 8 * MINUTE, wakeups = 60),
            system("system_server", cpuMs = 90 * MINUTE),
          ),
        kernelWakelocks = listOf(kwl("qcom_rx_wakelock", 10 * MINUTE)),
      )
    assertEquals(emptyList<BatteryAnomaly>(), detect(detail))
  }

  @Test
  fun `a nearly empty cycle raises nothing`() {
    assertTrue(detect(CycleDetail(cycle = BatteryCycle(id = 1L, startedAtMs = 0L))).isEmpty())
  }

  @Test
  fun `flags background drain in plain english`() {
    val warning = detect(usage(app("Photos", share = 16.0, fgCpuMs = 10 * MINUTE, bgCpuMs = 70 * MINUTE))).only(AnomalyRule.BG_DRAIN)
    assertEquals(AnomalySeverity.WARNING, warning.severity)
    assertEquals("Photos used 14% of your battery in the background.", warning.plainSummary)
    assertEquals("com.example.photos", warning.packageName)
    assertEquals("14.0", warning.evidence.getValue("backgroundSharePct").jsonPrimitive.content)

    val high = detect(usage(app("Photos", share = 20.0, bgCpuMs = 70 * MINUTE))).only(AnomalyRule.BG_DRAIN)
    assertEquals(AnomalySeverity.HIGH, high.severity)
  }

  @Test
  fun `heavy use on screen is not background drain`() {
    assertTrue(detect(usage(app("Game", share = 45.0, fgCpuMs = 200 * MINUTE, bgCpuMs = 2 * MINUTE))).isEmpty())
  }

  @Test
  fun `flags background cpu when power estimates are small`() {
    val anomaly = detect(usage(app("Photos", share = 3.0, bgCpuMs = 45 * MINUTE))).only(AnomalyRule.BG_DRAIN)
    assertTrue(anomaly.plainSummary.contains("45m of processor time"))
  }

  @Test
  fun `flags apps that block sleep`() {
    val restless = healthyCycle.copy(deepSleepMs = 4 * HOUR, awakeScreenOffMs = 6 * HOUR)
    val anomaly = detect(CycleDetail(restless, appUsage = listOf(app("Chat", wakelockMs = 100 * MINUTE)))).only(AnomalyRule.SLEEP_BLOCKER)
    assertEquals(AnomalySeverity.HIGH, anomaly.severity)
    assertEquals("Chat kept your phone awake for about 1h 40m with the screen off.", anomaly.plainSummary)
  }

  @Test
  fun `wakelock blame never exceeds time actually awake`() {
    val detail = CycleDetail(healthyCycle.copy(awakeScreenOffMs = 10 * MINUTE, deepSleepMs = 9 * HOUR + 50 * MINUTE), appUsage = listOf(app("Player", wakelockMs = 5 * HOUR)))
    assertTrue(detect(detail).isEmpty())
  }

  @Test
  fun `flags kernel wakelocks and poor sleep without an app to blame`() {
    val restless = healthyCycle.copy(deepSleepMs = 6 * HOUR, awakeScreenOffMs = 4 * HOUR)
    val kernel = detect(CycleDetail(restless, kernelWakelocks = listOf(kwl("PowerManagerService.WakeLocks", 9 * HOUR), kwl("hal_bluetooth_lock", 2 * HOUR)))).only(AnomalyRule.SLEEP_BLOCKER)
    assertEquals(AnomalySeverity.WARNING, kernel.severity)
    assertEquals("hal_bluetooth_lock", kernel.processName)

    val unknown = detect(CycleDetail(restless)).only(AnomalyRule.SLEEP_BLOCKER)
    assertTrue(unknown.plainSummary.contains("60%"))
    assertNull(unknown.processName)
  }

  @Test
  fun `flags wakeup storms by rate`() {
    assertEquals(AnomalySeverity.WATCH, detect(usage(app("Weather", wakeups = 250))).only(AnomalyRule.WAKEUP_STORM).severity)
    val storm = detect(usage(app("Weather", wakeups = 600))).only(AnomalyRule.WAKEUP_STORM)
    assertEquals(AnomalySeverity.WARNING, storm.severity)
    assertEquals("Weather woke your phone 600 times while idle.", storm.plainSummary)
  }

  @Test
  fun `flags pocket heat and names the busy process`() {
    val spike = HeatSpike(1L, 1L, 0L, HOUR, 39.8, 52.0, screenOn = false, isCharging = false, isBypass = false, throttling = false, topProcesses = listOf(TopProcess("media.extractor", 5, cpuMs = 1L)))
    val anomaly = detect(CycleDetail(healthyCycle, heatSpikes = listOf(spike))).only(AnomalyRule.POCKET_HEAT)
    assertEquals(AnomalySeverity.WARNING, anomaly.severity)
    assertEquals("Your phone got warm (39.8°C) while idle — media.extractor kept the processor busy.", anomaly.plainSummary)

    val hot = detect(CycleDetail(healthyCycle, heatSpikes = listOf(spike.copy(peakBatteryTempC = 41.0)))).only(AnomalyRule.POCKET_HEAT)
    assertEquals(AnomalySeverity.HIGH, hot.severity)
    assertTrue(detect(CycleDetail(healthyCycle, heatSpikes = listOf(spike.copy(screenOn = true)))).isEmpty())
    assertTrue(detect(CycleDetail(healthyCycle, heatSpikes = listOf(spike.copy(isCharging = true)))).isEmpty())
  }

  @Test
  fun `flags hot charging but not bypass`() {
    val anomaly = detect(CycleDetail(healthyCycle, plugSessions = listOf(plug(43.2), plug(39.0)))).only(AnomalyRule.HOT_CHARGING)
    assertEquals(AnomalySeverity.WARNING, anomaly.severity)
    assertEquals("Charging ran hot — the battery peaked at 43.2°C.", anomaly.plainSummary)
    assertEquals(AnomalySeverity.HIGH, detect(CycleDetail(healthyCycle, plugSessions = listOf(plug(44.0)))).only(AnomalyRule.HOT_CHARGING).severity)
    assertTrue(detect(CycleDetail(healthyCycle, plugSessions = listOf(plug(45.0).copy(kind = PlugKind.BYPASS)))).isEmpty())
  }

  @Test
  fun `flags sustained throttling after three checkpoints`() {
    fun hot(count: Int, throttling: Boolean = true) =
      CycleDetail(
        healthyCycle,
        samples = (0 until count).map { sample(it * 10, 80 - it, screenOn = true, batteryC = 40.0, cpuC = 78.0, throttling = throttling, foreground = "com.example.game") },
        appUsage = listOf(app("Game", share = 30.0, fgCpuMs = HOUR)),
      )
    val anomaly = detect(hot(3)).only(AnomalyRule.SUSTAINED_HEAT_THROTTLE)
    assertEquals(AnomalySeverity.WATCH, anomaly.severity)
    assertEquals("The processor ran hot (78.0°C) and slowed down during Game.", anomaly.plainSummary)
    assertTrue(detect(hot(2)).isEmpty())
    assertTrue(detect(hot(10, throttling = false)).isEmpty())
    assertEquals(AnomalySeverity.WARNING, detect(hot(8)).only(AnomalyRule.SUSTAINED_HEAT_THROTTLE).severity)
  }

  @Test
  fun `flags sustained warm throttling like Poco F6 at 40C battery and 69C cpu`() {
    val samples =
      (0 until 10).map {
        sample(it * 5, 80 - it, screenOn = true, batteryC = 40.5, cpuC = 69.5, throttling = true, foreground = "com.example.messenger")
      }
    val detail =
      CycleDetail(
        healthyCycle.copy(batteryWarm38Ms = 2 * HOUR),
        samples = samples,
        appUsage = listOf(app("Messenger", share = 25.0, fgCpuMs = HOUR)),
      )
    val anomaly = detect(detail).only(AnomalyRule.SUSTAINED_HEAT_THROTTLE)
    assertEquals(AnomalySeverity.WARNING, anomaly.severity)
    assertEquals("The battery ran warm (40.5°C) and slowed down during Messenger.", anomaly.plainSummary)
  }

  @Test
  fun `flags runaway standby drain within an otherwise calm cycle`() {
    fun standby(dropPct: Int) =
      CycleDetail(
        healthyCycle,
        samples = listOf(sample(0, 80, screenOn = true), sample(10, 78), sample(40, 78 - dropPct / 2), sample(70, 78 - dropPct, screenOn = true), sample(80, 60, screenOn = true)),
      )
    val warning = detect(standby(dropPct = 4)).only(AnomalyRule.RUNAWAY_DRAIN_SPIKE)
    assertEquals(AnomalySeverity.WARNING, warning.severity)
    assertTrue(warning.plainSummary.startsWith("Standby drain jumped to 4.0%/hr"))
    assertEquals(AnomalySeverity.HIGH, detect(standby(dropPct = 6)).only(AnomalyRule.RUNAWAY_DRAIN_SPIKE).severity)
    assertTrue(detect(standby(dropPct = 2)).isEmpty())
  }

  @Test
  fun `power used across a reboot is not standby drain`() {
    val samples = listOf(sample(0, 80), sample(60, 70).copy(bootCount = 2, elapsedRealtimeMs = MINUTE))
    assertTrue(detect(CycleDetail(healthyCycle, samples = samples)).isEmpty())
  }

  @Test
  fun `flags a process stuck at full speed with the screen off`() {
    val stuck = sample(60, 79).copy(topProcesses = listOf(TopProcess("logd", 9, uid = 1036, cpuMs = 55 * MINUTE, cpuPct = 97.0)))
    val anomaly = detect(CycleDetail(healthyCycle, samples = listOf(sample(0, 80), stuck))).only(AnomalyRule.RUNAWAY_DRAIN_SPIKE)
    assertEquals("logd kept a processor core busy for 55m while the screen was off.", anomaly.plainSummary)
  }

  @Test
  fun `cpu used by a game before the screen went off is not a stuck process`() {
    val process = TopProcess("com.example.game", 9, uid = 10_001, cpuMs = 75 * MINUTE, cpuPct = 250.0)
    val samples = listOf(sample(0, 80, screenOn = true), sample(20, 74, screenOn = true), sample(30, 72).copy(topProcesses = listOf(process)))
    assertTrue(detect(CycleDetail(healthyCycle, samples = samples)).isEmpty())
  }

  @Test
  fun `flags heavy background data`() {
    val anomaly = detect(usage(app("Podcasts", bgBytes = 165_000_000L))).only(AnomalyRule.BG_NETWORK_CHATTER)
    assertEquals(AnomalySeverity.WATCH, anomaly.severity)
    assertEquals("Podcasts used 165 MB in the background.", anomaly.plainSummary)
    assertFalse(detect(usage(app("Podcasts", bgBytes = 99_000_000L))).any())
  }

  @Test
  fun `flags a touch boost that keeps the clocks up`() {
    fun boosted(minute: Int, batteryC: Double = 33.0) =
      sample(minute, 80, screenOn = true, batteryC = batteryC)
        .copy(cpuMinFreqsKhz = mapOf("policy0" to 1_843_200L, "policy3" to 1_286_400L, "policy7" to 1_651_200L), powerHalMinBoost = "0:1843200 3:1286400 7:1651200")
    fun idle(minute: Int) = sample(minute, 80, screenOn = true).copy(cpuMinFreqsKhz = mapOf("policy0" to 364_800L, "policy3" to 480_000L, "policy7" to 480_000L))
    fun pinned(samples: List<TelemetrySample>) = detect(CycleDetail(healthyCycle.copy(cpuFreqResidency = residency), samples = samples))

    val watch = pinned((0..1).map { boosted(it) } + (2..3).map(::idle)).only(AnomalyRule.BOOST_FLOOR_PINNED)
    assertEquals(AnomalySeverity.WATCH, watch.severity)
    assertEquals("Touch boost kept your processor speed floor high on most of this cycle, adding extra heat and drain.", watch.plainSummary)
    assertEquals("50.0", watch.evidence.getValue("pinnedPct").jsonPrimitive.content)
    assertEquals("policy0 50%, policy3 50%, policy7 50%", watch.evidence.getValue("pinnedPctByCluster").jsonPrimitive.content)
    assertEquals("0:1843200 3:1286400 7:1651200", watch.evidence.getValue("powerHalMinBoost").jsonPrimitive.content)
    assertEquals("policy0 31%", watch.evidence.getValue("highBandPctByCluster").jsonPrimitive.content)

    assertEquals(AnomalySeverity.WARNING, pinned((0..3).map { boosted(it) }).only(AnomalyRule.BOOST_FLOOR_PINNED).severity)
    val warm = (0..1).map { boosted(it, batteryC = 37.5) } + (2..3).map(::idle)
    assertEquals("heat makes it worth acting on", AnomalySeverity.WARNING, pinned(warm).only(AnomalyRule.BOOST_FLOOR_PINNED).severity)

    assertTrue("idle floors are fine", pinned((0..9).map(::idle)).isEmpty())
    assertTrue("too few readings", pinned((0..2).map { boosted(it) }).isEmpty())
    assertTrue("plugged in", pinned((0..5).map { boosted(it).copy(usbOnline = true) }).isEmpty())
    assertTrue("screen off", pinned((0..5).map { boosted(it).copy(screenOn = false) }).isEmpty())
    assertTrue("a rare touch", pinned((0..2).map { boosted(it) } + (3..9).map(::idle)).isEmpty())
  }

  @Test
  fun `a high floor without a powerhal request is not blamed on touch boost`() {
    val samples = (0..5).map { sample(it, 80, screenOn = true).copy(cpuMinFreqsKhz = mapOf("policy0" to 1_344_000L)) }
    val anomaly = detect(CycleDetail(healthyCycle, samples = samples)).only(AnomalyRule.BOOST_FLOOR_PINNED)
    assertFalse(anomaly.plainSummary.contains("Touch boost"))
    // A cluster that can't go below 900 MHz isn't pinned at 1.3 GHz.
    val slowest = residency.map { it.copy(lowestFreqKhz = 900_000L) }
    assertTrue(detect(CycleDetail(healthyCycle.copy(cpuFreqResidency = slowest), samples = samples)).isEmpty())
  }

  private val residency = listOf(ClusterFreqResidency("policy0", totalMs = HOUR, lowestFreqKhz = 364_800L, avgFreqMhz = 900.0, highBandPct = 31.0))

  @Test
  fun `systemui with an app uid is never flagged for background drain`() {
    val systemUi =
      AppPowerUsage(
        cycleId = 1L,
        uid = 10_260,
        packageName = "com.android.systemui",
        displayLabel = "System UI",
        isSystem = false, // even if an older DB row lacked isSystem=true
        drainSharePct = 5.3,
        fgCpuMs = 0L,
        bgCpuMs = 43 * MINUTE,
      )
    assertTrue(detect(usage(systemUi)).isEmpty())
  }

  @Test
  fun `systemHalChatter flags runaway logd and display composer and links to System Doctor`() {
    val logdUsage =
      AppPowerUsage(
        cycleId = 1L,
        uid = 1036,
        processName = "logd",
        displayLabel = "logd",
        isSystem = true,
        drainSharePct = 6.0,
        fgCpuMs = 0L,
        bgCpuMs = 9 * MINUTE,
      )
    val composerUsage =
      AppPowerUsage(
        cycleId = 1L,
        uid = 1000,
        processName = "vendor.qti.hardware.display.composer-service",
        displayLabel = "composer",
        isSystem = true,
        drainSharePct = 7.5,
        fgCpuMs = 0L,
        bgCpuMs = 12 * MINUTE,
      )

    val anomalies = detect(usage(logdUsage, composerUsage))
    assertEquals(2, anomalies.size)
    assertTrue(anomalies.all { it.ruleId == AnomalyRule.SYSTEM_HAL_CHATTER })
    assertTrue(anomalies.all { it.severity == AnomalySeverity.HIGH })
    assertTrue(anomalies.all(BatteryAnomalyDetector::isSystemDoctorRelevant))

    val quietLogd = logdUsage.copy(bgCpuMs = MINUTE, drainSharePct = 0.5)
    val quietComposer = composerUsage.copy(bgCpuMs = 2 * MINUTE, drainSharePct = 1.0)
    assertTrue(detect(usage(quietLogd, quietComposer)).isEmpty())
  }

  @Test
  fun `most serious flags come first`() {
    val anomalies =
      detect(
        CycleDetail(healthyCycle, plugSessions = listOf(plug(45.0)), appUsage = listOf(app("Podcasts", bgBytes = 165_000_000L), app("Weather", uid = 10_002, wakeups = 600))),
      )
    assertEquals(listOf(AnomalySeverity.HIGH, AnomalySeverity.WARNING, AnomalySeverity.WATCH), anomalies.map(BatteryAnomaly::severity))
  }

  private fun detect(detail: CycleDetail) = BatteryAnomalyDetector.detect(detail, nowMs = 123L)

  private fun usage(vararg apps: AppPowerUsage) = CycleDetail(cycle = healthyCycle, appUsage = apps.toList())

  private fun List<BatteryAnomaly>.only(rule: AnomalyRule): BatteryAnomaly {
    assertEquals(listOf(rule), map(BatteryAnomaly::ruleId))
    return single()
  }

  private fun app(
    name: String,
    uid: Int = 10_001,
    share: Double = 1.0,
    fgCpuMs: Long = 0L,
    bgCpuMs: Long = 0L,
    wakelockMs: Long = 0L,
    wakeups: Int = 0,
    bgBytes: Long = 0L,
  ) = AppPowerUsage(
    cycleId = 1L,
    uid = uid,
    packageName = "com.example.${name.lowercase()}",
    displayLabel = name,
    drainSharePct = share,
    fgCpuMs = fgCpuMs,
    bgCpuMs = bgCpuMs,
    wakelockMs = wakelockMs,
    alarmWakeups = wakeups,
    backgroundBytes = bgBytes,
  )

  private fun system(name: String, cpuMs: Long) =
    AppPowerUsage(cycleId = 1L, uid = 1000, processName = name, isSystem = true, drainSharePct = 18.0, bgCpuMs = cpuMs)

  private fun kwl(name: String, durationMs: Long) = KernelWakelockDelta(1L, WakelockKind.KWL, name, durationMs, 10)

  private fun plug(peakC: Double) =
    PlugSession(id = 1L, cycleId = 1L, startedAtMs = 0L, endedAtMs = HOUR, kind = PlugKind.CHARGE, peakBatteryTempC = peakC)

  private fun sample(
    minute: Int,
    pct: Int,
    screenOn: Boolean = false,
    batteryC: Double = 30.0,
    cpuC: Double = 40.0,
    throttling: Boolean = false,
    foreground: String? = null,
  ) = TelemetrySample(
    tsMs = minute * MINUTE,
    trigger = "TEST",
    capacityPct = pct,
    batteryTempC = batteryC,
    cpuTempC = cpuC,
    isThrottling = throttling,
    screenOn = screenOn,
    elapsedRealtimeMs = HOUR + minute * MINUTE,
    uptimeMs = HOUR + minute * MINUTE,
    bootCount = 1,
    foregroundPackage = foreground,
  )

  private companion object {
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
  }
}
