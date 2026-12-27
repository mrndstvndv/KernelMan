package com.example.kernelman.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryInsightsCalculatorTest {
  private val now = 1_700_000_000_000L

  // region Capacity

  @Test
  fun `measured capacity is the median of plausible charges and discharges`() {
    val cycles =
      listOf(
        cycle(1L, daysAgo = 3.0).copy(startPct = 80, endPct = 30, startChargeUah = 3_600_000L, endChargeUah = 1_350_000L), // 4500
        cycle(2L, daysAgo = 2.0).copy(startPct = 80, endPct = 60, startChargeUah = 3_600_000L, endChargeUah = 1_000_000L), // too short
        cycle(3L, daysAgo = 1.0).copy(startPct = 90, endPct = 60, startChargeUah = 4_000_000L, endChargeUah = 1_000_000L), // 10000, implausible
      )
    val sessions =
      listOf(
        plug(1L, from = 20, to = 80, startUah = 900_000L, endUah = 3_540_000L), // 4400
        plug(2L, from = 40, to = 80, startUah = 1_800_000L, endUah = 3_640_000L), // 4600
        plug(3L, from = 40, to = 50, startUah = 1_800_000L, endUah = 2_400_000L), // too short
        plug(4L, from = 40, to = 80, startUah = 1_800_000L, endUah = 3_000_000L, kind = PlugKind.BYPASS), // not a charge
      )
    val health = BatteryInsightsCalculator.health(cycles, sessions, now)

    assertEquals(3, health.measurementCount)
    assertEquals(4_500, health.measuredFullMah)
    assertEquals(90.0, health.measuredHealthPct!!, 0.01)
    assertEquals(4_433, health.reportedFullMah)
    assertEquals(5_000, health.designMah)
    assertEquals(88.66, health.reportedHealthPct!!, 0.01)
    assertEquals("the fuel gauge's own figure comes first", health.reportedHealthPct, health.healthPct)
  }

  @Test
  fun `top ups do not distort a measurement`() {
    // 100% was used in total, but level and counter both only moved by half of the battery.
    val cycle = cycle(1L).copy(startPct = 80, endPct = 30, startChargeUah = 3_600_000L, endChargeUah = 1_350_000L, topUpCount = 2, dischargePctTotal = 100.0)
    assertEquals(4_500.0, BatteryInsightsCalculator.dischargeCapacityMah(cycle)!!, 0.01)
  }

  @Test
  fun `falls back to measurements without a reported capacity`() {
    val unreported = cycle(1L).copy(chargeFullUah = null, startPct = 80, endPct = 30, startChargeUah = 3_600_000L, endChargeUah = 1_350_000L)
    val health = BatteryInsightsCalculator.health(listOf(unreported), emptyList(), now)
    assertNull(health.reportedHealthPct)
    assertEquals(90.0, health.healthPct!!, 0.01)
    assertNotNull(health.projection)
  }

  @Test
  fun `median of an even count is the midpoint`() {
    assertEquals(2.5, BatteryInsightsCalculator.median(listOf(4.0, 1.0, 3.0, 2.0))!!, 0.0)
    assertNull(BatteryInsightsCalculator.median(emptyList()))
  }

  // endregion

  // region Projection

  @Test
  fun `lifetime wear predicts cycles but no date on the first day`() {
    val projection = project(cycle(1L, daysAgo = 0.5, status = CycleStatus.ACTIVE))
    assertEquals(ProjectionConfidence.LIFETIME_BASELINE, projection.confidence)
    // 11.34% lost over 719 cycles leaves 8.66%, or about 549 cycles.
    assertEquals(549.0, projection.remainingCycles!!, 1.0)
    assertEquals(1.577, projection.wearPctPer100Cycles!!, 0.01)
    assertNull(projection.estimatedMonths)
  }

  @Test
  fun `daily pace turns cycles into months with growing confidence`() {
    fun daily(days: Int) = (1..days).map { cycle(it.toLong(), daysAgo = it.toDouble(), hours = 24.0, drop = 50.0) }.toTypedArray()
    val early = project(*daily(3))
    assertEquals(ProjectionConfidence.EARLY_ESTIMATE, early.confidence)
    assertEquals(0.5, early.fullCyclesPerDay!!, 0.01)
    assertEquals(549.0 / 0.5 / (365.0 / 12.0), early.estimatedMonths!!, 0.2)
    assertEquals(ProjectionConfidence.OBSERVED_PACE, project(*daily(8)).confidence)
    assertEquals("flat health is not a trend", ProjectionConfidence.OBSERVED_PACE, project(*daily(30)).confidence)
  }

  @Test
  fun `a real decline beats the lifetime average`() {
    // Loses 0.02% a day: 7.3% a year.
    val declining = (0..20).map { day -> cycle(day + 1L, daysAgo = 21.0 - day, hours = 24.0, drop = 50.0).copy(chargeFullUah = 4_500_000L - day * 1_000L) }
    val projection = project(*declining.toTypedArray())
    assertEquals(ProjectionConfidence.MEASURED_TREND, projection.confidence)
    val days = (89.6 - 80.0) / 0.02
    assertEquals(days / (365.0 / 12.0), projection.estimatedMonths!!, 0.1)
    assertEquals(days * 0.5, projection.remainingCycles!!, 2.0)
    assertEquals(4.0, projection.wearPctPer100Cycles!!, 0.05)
  }

  @Test
  fun `implausible or short trends are ignored`() {
    fun confidence(cycles: List<BatteryCycle>) = project(*cycles.toTypedArray()).confidence
    val collapsing = (0..20).map { cycle(it + 1L, daysAgo = 21.0 - it, hours = 24.0).copy(chargeFullUah = 4_900_000L - it * 20_000L) }
    val recovering = (0..20).map { cycle(it + 1L, daysAgo = 21.0 - it, hours = 24.0).copy(chargeFullUah = 4_400_000L + it * 1_000L) }
    val tooShort = (0..10).map { cycle(it + 1L, daysAgo = 11.0 - it, hours = 24.0).copy(chargeFullUah = 4_500_000L - it * 1_000L) }
    listOf(collapsing, recovering, tooShort).forEach { assertEquals(ProjectionConfidence.OBSERVED_PACE, confidence(it)) }
  }

  @Test
  fun `nothing is predicted for a new or unknown battery`() {
    fun projection(cycle: BatteryCycle) = BatteryInsightsCalculator.health(listOf(cycle), emptyList(), now).projection
    assertNull(projection(cycle(1L).copy(hardwareCycleCount = 19)))
    assertNull(projection(cycle(1L).copy(chargeFullUah = 4_990_000L)))
    assertNull(projection(cycle(1L).copy(chargeFullUah = null)))
    assertNull(projection(cycle(1L).copy(hardwareCycleCount = null)))
    assertNull(BatteryInsightsCalculator.health(emptyList(), emptyList(), now).projection)
  }

  @Test
  fun `a battery already below the target has nothing left`() {
    val projection = project(cycle(1L).copy(chargeFullUah = 3_900_000L))
    assertEquals(0.0, projection.remainingCycles!!, 0.0)
  }

  // endregion

  // region Care

  @Test
  fun `care credits good habits and names the main stress`() {
    val warm = cycle(1L).copy(batteryWarm38Ms = 2 * HOUR, batteryWarm42Ms = 5 * MINUTE)
    val gentle =
      listOf(
        plug(1L, 40, 80).copy(peakBatteryTempC = 38.0),
        plug(2L, 80, 80, kind = PlugKind.BYPASS).copy(startedAtMs = now - 3 * HOUR, endedAtMs = null, peakBatteryTempC = 45.0),
      )
    val care = BatteryInsightsCalculator.health(listOf(warm), gentle, now).care
    assertEquals(WearStress.HEAT, care.mainStress)
    assertEquals(3 * HOUR, care.totalBypassMs)
    assertEquals("Bypass doesn't charge, so its heat isn't charging heat", 38.0, care.avgPeakChargingTempC!!, 0.0)
    assertEquals(
      "Stopping charges around 80% and using Bypass helps your battery last. Heat is the main thing ageing it: about 2h 0m per cycle at 38°C or more.",
      care.verdict,
    )

    fun stress(vararg sessions: PlugSession) = BatteryInsightsCalculator.health(listOf(cycle(1L)), sessions.toList(), now).care
    assertEquals(WearStress.HOT_CHARGING, stress(plug(1L, 20, 100).copy(peakBatteryTempC = 43.5)).mainStress)
    assertEquals(WearStress.FULL_CHARGES, stress(plug(1L, 20, 100).copy(peakBatteryTempC = 36.0)).mainStress)
    assertEquals("Nothing is putting unusual stress on your battery.", stress(plug(1L, 20, 90).copy(peakBatteryTempC = 36.0)).verdict)
  }

  // endregion

  // region Comparisons

  @Test
  fun `averages ignore standby from short screen off stretches`() {
    val rested = cycle(1L, daysAgo = 2.0).copy(screenOffMs = 10 * HOUR, screenOffDropPct = 10.0, deepSleepMs = 9 * HOUR)
    val busy = cycle(2L, daysAgo = 1.0).copy(screenOffMs = 14 * MINUTE, screenOffDropPct = 5.0, deepSleepMs = 0L)
    val trends = BatteryInsightsCalculator.trends(listOf(rested, busy))!!
    assertNull(trends.earlier)
    assertEquals(2, trends.recent.cycleCount)
    assertEquals(1.0, trends.recent.standbyPctPerHour!!, 0.001)
    assertEquals(90.0, trends.recent.deepSleepPct!!, 0.001)
    assertNull(BatteryInsightsCalculator.trends(listOf(busy, busy.copy(id = 3L)))!!.recent.standbyPctPerHour)
  }

  @Test
  fun `recent cycles are compared with earlier ones`() {
    fun history(count: Int) = (1..count).map { cycle(it.toLong(), daysAgo = it.toDouble()).copy(screenOnMs = 4 * HOUR, screenOnDropPct = if (it <= count / 2) 40.0 else 20.0) }
    val trends = BatteryInsightsCalculator.trends(history(6))!!
    assertEquals(3, trends.recent.cycleCount)
    assertEquals(10.0, trends.recent.activePctPerHour!!, 0.001)
    assertEquals(5.0, trends.earlier!!.activePctPerHour!!, 0.001)
    val long = BatteryInsightsCalculator.trends(history(20))!!
    assertEquals(listOf(7, 13), listOf(long.recent.cycleCount, long.earlier!!.cycleCount))
    assertNull(BatteryInsightsCalculator.trends(history(3))!!.earlier)
    assertNull("one finished cycle is not a trend", BatteryInsightsCalculator.trends(history(1) + cycle(9L, daysAgo = 0.1, status = CycleStatus.ACTIVE)))
  }

  @Test
  fun `profiles are compared by total drain over total time`() {
    val cycles =
      listOf(
        cycle(1L).copy(activeProfileName = "Balanced", screenOnMs = 9 * HOUR, screenOnDropPct = 90.0, throttleEventCount = 1),
        cycle(2L).copy(activeProfileName = "Balanced", screenOnMs = 1 * HOUR, screenOnDropPct = 20.0, throttleEventCount = 2),
        cycle(3L).copy(activeProfileName = "Saver", screenOnMs = 2 * HOUR, screenOnDropPct = 14.0, batteryTempAvgC = 30.0, cpuTempAvgC = 41.0),
        cycle(4L).copy(activeProfileName = null),
      )
    val rows = BatteryInsightsCalculator.profiles(cycles)
    assertEquals(listOf("Balanced", "Saver"), rows.map(ProfileComparisonRow::profileName))
    assertEquals(2, rows[0].cycleCount)
    assertEquals(11.0, rows[0].activePctPerHour!!, 0.001)
    assertEquals(1.5, rows[0].avgThrottleCount, 0.001)
    assertEquals(7.0, rows[1].activePctPerHour!!, 0.001)
    assertEquals(30.0, rows[1].batteryTempC!!, 0.001)
    assertEquals(41.0, rows[1].cpuTempC!!, 0.001)
  }

  @Test
  fun `repeat offenders need two different cycles`() {
    val offenders =
      BatteryInsightsCalculator.repeatOffenders(
        listOf(
          flag(1L, AnomalyRule.BG_DRAIN, "com.example.chat"),
          flag(1L, AnomalyRule.WAKEUP_STORM, "com.example.chat"),
          flag(2L, AnomalyRule.BG_DRAIN, "com.example.chat"),
          flag(3L, AnomalyRule.BG_DRAIN, "com.example.chat"),
          flag(1L, AnomalyRule.BG_DRAIN, "com.example.once"),
          flag(1L, AnomalyRule.WAKEUP_STORM, "com.example.once"),
          flag(1L, AnomalyRule.SLEEP_BLOCKER, null, process = "hal_bluetooth_lock"),
          flag(2L, AnomalyRule.SLEEP_BLOCKER, null, process = "hal_bluetooth_lock"),
          flag(1L, AnomalyRule.HOT_CHARGING, null),
          flag(2L, AnomalyRule.HOT_CHARGING, null),
        ),
      )
    assertEquals(listOf("com.example.chat" to 3, "hal_bluetooth_lock" to 2), offenders.map { it.name to it.cycleCount })
    assertEquals(AnomalyRule.BG_DRAIN, offenders.first().topRule)
  }

  @Test
  fun `micro-cycles and brief replug gaps do not skew averages or charge peak care`() {
    val realCycle = cycle(1L, daysAgo = 2.0, hours = 5.0, drop = 65.0).copy(screenOnMs = 4 * HOUR, screenOffMs = HOUR, activeProfileName = "daily")
    val microCycle =
      BatteryCycle(
        id = 2L,
        startedAtMs = now - 8 * HOUR,
        endedAtMs = now - 8 * HOUR + 8_000L,
        status = CycleStatus.COMPLETED,
        screenOnMs = 8_000L,
        dischargePctTotal = 0.0,
        batteryWarm38Ms = 20_000L,
        activeProfileName = "daily",
      )
    val charges =
      listOf(
        // 01:03–01:33: 11->36%, unplugged 8s, 01:34–02:16: 36->80%, plus an ongoing charge at 41%
        plug(1L, 11, 36).copy(startedAtMs = now - 9 * HOUR, endedAtMs = now - 8 * HOUR - 30 * MINUTE),
        plug(2L, 36, 80).copy(startedAtMs = now - 8 * HOUR - 30 * MINUTE + 8_000L, endedAtMs = now - 7 * HOUR - 45 * MINUTE),
        plug(3L, 23, 41).copy(startedAtMs = now - 15 * MINUTE, endedAtMs = null),
      )

    assertNull("one real finished cycle plus an 8s micro-cycle is not a 2-cycle trend", BatteryInsightsCalculator.trends(listOf(realCycle, microCycle)))
    assertEquals(1, BatteryInsightsCalculator.profiles(listOf(realCycle, microCycle)).single().cycleCount)

    val care = BatteryInsightsCalculator.health(listOf(realCycle, microCycle), charges, now).care
    assertEquals(80.0, care.avgPeakChargePct!!, 0.01)
    assertTrue(care.verdict.contains("80%"))
  }

  @Test
  fun `an empty history yields empty insights`() {
    val insights = BatteryInsightsCalculator.compute(emptyList(), emptyList(), emptyList(), now)
    assertNull(insights.trends)
    assertTrue(insights.profiles.isEmpty() && insights.repeatOffenders.isEmpty())
    assertEquals("Not enough history yet.", insights.health.care.verdict)
  }

  // endregion

  private fun project(vararg cycles: BatteryCycle) = BatteryInsightsCalculator.health(cycles.toList(), emptyList(), now).projection!!

  private fun cycle(
    id: Long,
    daysAgo: Double = 1.0,
    hours: Double = 12.0,
    drop: Double = 50.0,
    status: CycleStatus = CycleStatus.COMPLETED,
  ): BatteryCycle {
    val startedAtMs = now - (daysAgo * 24 * HOUR).toLong()
    return BatteryCycle(
      id = id,
      startedAtMs = startedAtMs,
      endedAtMs = if (status == CycleStatus.ACTIVE) null else startedAtMs + (hours * HOUR).toLong(),
      status = status,
      chargeFullUah = 4_433_000L,
      chargeFullDesignUah = 5_000_000L,
      hardwareCycleCount = 719,
      dischargePctTotal = drop,
    )
  }

  private fun plug(id: Long, from: Int, to: Int, startUah: Long? = null, endUah: Long? = null, kind: PlugKind = PlugKind.CHARGE) =
    PlugSession(
      id = id,
      startedAtMs = now - HOUR,
      endedAtMs = now,
      kind = kind,
      startPct = from,
      endPct = to,
      deltaPct = to - from,
      startChargeUah = startUah,
      endChargeUah = endUah,
    )

  private fun flag(cycleId: Long, rule: AnomalyRule, packageName: String?, process: String? = null) =
    BatteryAnomaly(
      cycleId = cycleId,
      detectedAtMs = now,
      ruleId = rule,
      severity = AnomalySeverity.WARNING,
      packageName = packageName,
      processName = process,
      title = "",
      plainSummary = "",
      actionHint = "",
    )

  private companion object {
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
  }
}
