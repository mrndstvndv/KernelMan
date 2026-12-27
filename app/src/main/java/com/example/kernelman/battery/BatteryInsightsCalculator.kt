package com.example.kernelman.battery

import kotlinx.serialization.Serializable

/** How much evidence stands behind a [HealthProjection], weakest first. */
enum class ProjectionConfidence(val label: String) {
  /** Lifetime wear from the hardware cycle counter only; too little history to say anything about time. */
  LIFETIME_BASELINE("Lifetime average"),
  EARLY_ESTIMATE("Early estimate"),
  OBSERVED_PACE("Observed pace"),
  MEASURED_TREND("Measured trend"),
}

@Serializable
data class HealthProjection(
  val targetHealthPct: Double,
  /** Null when only a calendar trend is known. */
  val remainingCycles: Double? = null,
  /** Null until at least a day of history shows how quickly this phone goes through cycles. */
  val estimatedMonths: Double? = null,
  val wearPctPer100Cycles: Double? = null,
  val fullCyclesPerDay: Double? = null,
  val observedDays: Double = 0.0,
  val confidence: ProjectionConfidence,
)

enum class WearStress { NONE, HOT_CHARGING, HEAT, FULL_CHARGES }

@Serializable
data class BatteryCareSummary(
  val avgWarm38MsPerCycle: Long = 0L,
  val avgWarm42MsPerCycle: Long = 0L,
  val avgPeakChargingTempC: Double? = null,
  val avgPeakChargePct: Double? = null,
  val totalBypassMs: Long = 0L,
  val mainStress: WearStress = WearStress.NONE,
  val verdict: String = "",
)

@Serializable
data class BatteryHealthSummary(
  val reportedFullMah: Int? = null,
  val designMah: Int? = null,
  val reportedHealthPct: Double? = null,
  val hardwareCycleCount: Int? = null,
  /** Median capacity derived from how much charge real charges and discharges moved. */
  val measuredFullMah: Int? = null,
  val measuredHealthPct: Double? = null,
  val measurementCount: Int = 0,
  val projection: HealthProjection? = null,
  val care: BatteryCareSummary = BatteryCareSummary(),
) {
  /** The fuel gauge's own figure when it has one, otherwise the measured one. */
  val healthPct: Double?
    get() = reportedHealthPct ?: measuredHealthPct
}

@Serializable
data class CycleAverages(
  val cycleCount: Int,
  val avgOnBatteryMs: Long,
  val avgScreenOnMs: Long,
  val activePctPerHour: Double? = null,
  /** Only counts cycles with at least 15 minutes of standby. */
  val standbyPctPerHour: Double? = null,
  val deepSleepPct: Double? = null,
  val batteryTempC: Double? = null,
)

@Serializable
data class CycleTrends(val recent: CycleAverages, val earlier: CycleAverages? = null)

@Serializable
data class ProfileComparisonRow(
  val profileName: String,
  val cycleCount: Int,
  val activePctPerHour: Double? = null,
  val standbyPctPerHour: Double? = null,
  val batteryTempC: Double? = null,
  val cpuTempC: Double? = null,
  val avgThrottleCount: Double = 0.0,
)

@Serializable
data class RepeatOffender(
  val name: String,
  val packageName: String? = null,
  val processName: String? = null,
  val cycleCount: Int,
  val topRule: AnomalyRule,
)

data class BatteryInsights(
  val health: BatteryHealthSummary = BatteryHealthSummary(),
  val trends: CycleTrends? = null,
  val profiles: List<ProfileComparisonRow> = emptyList(),
  val repeatOffenders: List<RepeatOffender> = emptyList(),
)

/** Turns the recorded history into battery health, habits and comparisons. Pure, and never guesses without data. */
object BatteryInsightsCalculator {
  const val TARGET_HEALTH_PCT = 80.0
  const val LOW_STANDBY_SAMPLE_MS = 15 * 60_000L

  private const val HOUR_MS = 3_600_000.0
  private const val DAY_MS = 24 * HOUR_MS
  private const val DAYS_PER_YEAR = 365.0
  private const val DAYS_PER_MONTH = DAYS_PER_YEAR / 12.0

  private const val MIN_DISCHARGE_PCT = 25
  private const val MIN_CHARGE_PCT = 20
  private val plausibleShareOfDesign = 0.50..1.15

  private const val MIN_LIFETIME_CYCLES = 20
  private const val AS_NEW_PCT = 99.5
  private const val MIN_TREND_POINTS = 10
  private const val MIN_TREND_DAYS = 14.0
  private val plausibleYearlyLossPct = 0.1..30.0
  private const val MIN_PACE_DAYS = 1.0
  private const val STEADY_PACE_DAYS = 7.0

  private const val HOT_CHARGING_C = 42.0
  private const val NOTABLE_HOT_MS = 10 * 60_000L
  private const val NOTABLE_WARM_MS = 60 * 60_000L
  private const val GENTLE_CHARGE_PCT = 85.0
  private const val FULL_CHARGE_PCT = 95.0
  private const val NOTABLE_BYPASS_MS = 60 * 60_000L

  private const val MAX_RECENT_CYCLES = 7
  private const val MIN_CYCLES_TO_COMPARE = 4
  private const val MIN_OFFENDING_CYCLES = 2
  private const val MIN_SUBSTANTIAL_CYCLE_MS = 5 * 60_000L
  private const val MIN_SUBSTANTIAL_DROP_PCT = 2.0
  private const val CONTIGUOUS_CHARGE_GAP_MS = 5 * 60_000L

  fun compute(
    cycles: List<BatteryCycle>,
    plugSessions: List<PlugSession>,
    anomalies: List<BatteryAnomaly>,
    nowMs: Long,
  ): BatteryInsights =
    BatteryInsights(
      health = health(cycles, plugSessions, nowMs),
      trends = trends(cycles),
      profiles = profiles(cycles),
      repeatOffenders = repeatOffenders(anomalies),
    )

  // region Health

  fun health(cycles: List<BatteryCycle>, plugSessions: List<PlugSession>, nowMs: Long): BatteryHealthSummary {
    val newestFirst = cycles.sortedByDescending(BatteryCycle::startedAtMs)
    val fullUah = newestFirst.firstNotNullOfOrNull(BatteryCycle::chargeFullUah)
    val designUah = newestFirst.firstNotNullOfOrNull(BatteryCycle::chargeFullDesignUah)
    val referenceMah = (designUah ?: fullUah)?.let { it / 1_000.0 }

    val measurements =
      (cycles.mapNotNull(::dischargeCapacityMah) + plugSessions.mapNotNull(::chargeCapacityMah))
        .filter { referenceMah == null || it / referenceMah in plausibleShareOfDesign }
    val measuredMah = median(measurements)
    fun healthOf(mah: Double?) = if (mah == null || designUah == null) null else (mah * 1_000.0 / designUah * 100.0).coerceAtMost(100.0)

    val summary =
      BatteryHealthSummary(
        reportedFullMah = fullUah?.let { (it / 1_000L).toInt() },
        designMah = designUah?.let { (it / 1_000L).toInt() },
        reportedHealthPct = healthOf(fullUah?.let { it / 1_000.0 }),
        hardwareCycleCount = newestFirst.firstNotNullOfOrNull(BatteryCycle::hardwareCycleCount),
        measuredFullMah = measuredMah?.toInt(),
        measuredHealthPct = healthOf(measuredMah),
        measurementCount = measurements.size,
        care = care(cycles, plugSessions, nowMs),
      )
    return summary.copy(projection = projection(summary.healthPct, summary.hardwareCycleCount, cycles, nowMs))
  }

  /**
   * Level and charge counter are both states rather than sums, so comparing the two ends of a cycle stays correct
   * even with top-ups in between.
   */
  internal fun dischargeCapacityMah(cycle: BatteryCycle): Double? {
    val dropPct = (cycle.startPct ?: return null) - (cycle.endPct ?: return null)
    val longEnough = dropPct >= MIN_DISCHARGE_PCT || (dropPct > 0 && cycle.topUpCount == 0 && cycle.dischargePctTotal >= MIN_DISCHARGE_PCT)
    if (!longEnough) return null
    return capacityMah(low = cycle.endChargeUah, high = cycle.startChargeUah, pct = dropPct)
  }

  internal fun chargeCapacityMah(session: PlugSession): Double? {
    val gainPct = session.deltaPct ?: return null
    if (session.kind == PlugKind.BYPASS || gainPct < MIN_CHARGE_PCT) return null
    return capacityMah(low = session.startChargeUah, high = session.endChargeUah, pct = gainPct)
  }

  private fun capacityMah(low: Long?, high: Long?, pct: Int): Double? =
    if (low == null || high == null || low <= 0L || high <= low) null else (high - low) / (pct / 100.0) / 1_000.0

  private fun projection(healthPct: Double?, hardwareCycles: Int?, cycles: List<BatteryCycle>, nowMs: Long): HealthProjection? {
    if (healthPct == null) return null
    val leftPct = (healthPct - TARGET_HEALTH_PCT).coerceAtLeast(0.0)
    val spanDays =
      if (cycles.isEmpty()) 0.0 else (cycles.maxOf { it.endedAtMs ?: nowMs } - cycles.minOf(BatteryCycle::startedAtMs)).coerceAtLeast(0L) / DAY_MS
    val cyclesPerDay =
      if (spanDays < MIN_PACE_DAYS) null else (cycles.sumOf(BatteryCycle::dischargePctTotal) / 100.0 / spanDays).takeIf { it > 0.0 }

    val dailyLossPct = dailyHealthLossPct(cycles)
    if (dailyLossPct != null) {
      val days = leftPct / dailyLossPct
      return HealthProjection(
        targetHealthPct = TARGET_HEALTH_PCT,
        remainingCycles = cyclesPerDay?.let { days * it },
        estimatedMonths = days / DAYS_PER_MONTH,
        wearPctPer100Cycles = cyclesPerDay?.let { dailyLossPct / it * 100.0 },
        fullCyclesPerDay = cyclesPerDay,
        observedDays = spanDays,
        confidence = ProjectionConfidence.MEASURED_TREND,
      )
    }

    if (hardwareCycles == null || hardwareCycles < MIN_LIFETIME_CYCLES || healthPct >= AS_NEW_PCT) return null
    val wearPer100 = (100.0 - healthPct) / (hardwareCycles / 100.0)
    val remaining = leftPct / wearPer100 * 100.0
    return HealthProjection(
      targetHealthPct = TARGET_HEALTH_PCT,
      remainingCycles = remaining,
      estimatedMonths = cyclesPerDay?.let { remaining / it / DAYS_PER_MONTH },
      wearPctPer100Cycles = wearPer100,
      fullCyclesPerDay = cyclesPerDay,
      observedDays = spanDays,
      confidence =
        when {
          cyclesPerDay == null -> ProjectionConfidence.LIFETIME_BASELINE
          spanDays < STEADY_PACE_DAYS -> ProjectionConfidence.EARLY_ESTIMATE
          else -> ProjectionConfidence.OBSERVED_PACE
        },
    )
  }

  /** Slope of recorded health over time, or null while it is too short, flat or implausible to extrapolate. */
  private fun dailyHealthLossPct(cycles: List<BatteryCycle>): Double? {
    val points =
      cycles.mapNotNull { cycle ->
        val designMah = cycle.chargeFullDesignUah?.let { it / 1_000.0 } ?: return@mapNotNull null
        val fullMah =
          cycle.chargeFullUah?.let { it / 1_000.0 }
            ?: dischargeCapacityMah(cycle)?.takeIf { it / designMah in plausibleShareOfDesign }
            ?: return@mapNotNull null
        cycle.startedAtMs / DAY_MS to fullMah / designMah * 100.0
      }
    if (points.size < MIN_TREND_POINTS || points.maxOf { it.first } - points.minOf { it.first } < MIN_TREND_DAYS) return null
    val meanDay = points.map { it.first }.average()
    val meanHealth = points.map { it.second }.average()
    val slope = points.sumOf { (day, health) -> (day - meanDay) * (health - meanHealth) } / points.sumOf { (day, _) -> (day - meanDay) * (day - meanDay) }
    return (-slope).takeIf { it * DAYS_PER_YEAR in plausibleYearlyLossPct }
  }

  private fun care(cycles: List<BatteryCycle>, plugSessions: List<PlugSession>, nowMs: Long): BatteryCareSummary {
    val meaningfulCycles = cycles.filter(::isSubstantialCycle).ifEmpty { cycles }
    val charging = plugSessions.filter { it.kind != PlugKind.BYPASS }
    val warmMs = averageOf(meaningfulCycles) { it.batteryWarm38Ms.toDouble() }?.toLong() ?: 0L
    val hotMs = averageOf(meaningfulCycles) { it.batteryWarm42Ms.toDouble() }?.toLong() ?: 0L
    val chargingPeakC = averageOf(charging) { it.peakBatteryTempC }
    val chargePct = completedChargePeaks(charging).takeIf { it.isNotEmpty() }?.average()
    val bypassMs = plugSessions.filter { it.kind == PlugKind.BYPASS }.sumOf { ((it.endedAtMs ?: nowMs) - it.startedAtMs).coerceAtLeast(0L) }

    val stress =
      when {
        chargingPeakC != null && chargingPeakC >= HOT_CHARGING_C -> WearStress.HOT_CHARGING
        hotMs >= NOTABLE_HOT_MS || warmMs >= NOTABLE_WARM_MS -> WearStress.HEAT
        chargePct != null && chargePct >= FULL_CHARGE_PCT -> WearStress.FULL_CHARGES
        else -> WearStress.NONE
      }
    val helping =
      listOfNotNull(
        chargePct?.takeIf { it <= GENTLE_CHARGE_PCT }?.let { "stopping charges around ${BatteryFormat.decimal(it, 0)}%" },
        "using Bypass".takeIf { bypassMs >= NOTABLE_BYPASS_MS },
      )
    return BatteryCareSummary(
      avgWarm38MsPerCycle = warmMs,
      avgWarm42MsPerCycle = hotMs,
      avgPeakChargingTempC = chargingPeakC,
      avgPeakChargePct = chargePct,
      totalBypassMs = bypassMs,
      mainStress = stress,
      verdict = careVerdict(stress, helping, warmMs, chargingPeakC, hasData = cycles.isNotEmpty()),
    )
  }

  private fun careVerdict(stress: WearStress, helping: List<String>, warmMs: Long, chargingPeakC: Double?, hasData: Boolean): String {
    if (!hasData) return "Not enough history yet."
    val good = helping.joinToString(" and ").replaceFirstChar(Char::uppercase).ifEmpty { null }?.let { "$it helps your battery last." }
    val issue =
      when (stress) {
        WearStress.HOT_CHARGING -> "Hot charging is the main thing ageing it: charges peak around ${BatteryFormat.temp(chargingPeakC ?: 0.0)}."
        WearStress.HEAT -> "Heat is the main thing ageing it: about ${BatteryFormat.duration(warmMs)} per cycle at 38°C or more."
        WearStress.FULL_CHARGES -> "Charging close to 100% is the main thing ageing it. A charge limit would slow that down."
        WearStress.NONE -> if (good == null) "Nothing is putting unusual stress on your battery." else null
      }
    return listOfNotNull(good, issue).joinToString(" ")
  }

  // endregion

  // region Comparisons

  /** Finished cycles only: a cycle still in progress (or an 8-second unplug blip) would drag every duration down. */
  fun trends(cycles: List<BatteryCycle>): CycleTrends? {
    val finished =
      cycles
        .filter { it.status == CycleStatus.COMPLETED && isSubstantialCycle(it) }
        .sortedByDescending(BatteryCycle::startedAtMs)
    if (finished.size < 2) return null
    if (finished.size < MIN_CYCLES_TO_COMPARE) return CycleTrends(recent = averages(finished))
    val recentCount = minOf(MAX_RECENT_CYCLES, finished.size / 2)
    return CycleTrends(recent = averages(finished.take(recentCount)), earlier = averages(finished.drop(recentCount)))
  }

  private fun averages(cycles: List<BatteryCycle>): CycleAverages {
    val rested = cycles.filter { it.screenOffMs >= LOW_STANDBY_SAMPLE_MS }
    return CycleAverages(
      cycleCount = cycles.size,
      avgOnBatteryMs = cycles.map(BatteryCycle::onBatteryMs).average().toLong(),
      avgScreenOnMs = cycles.map(BatteryCycle::screenOnMs).average().toLong(),
      activePctPerHour = activeRate(cycles),
      standbyPctPerHour = standbyRate(cycles),
      deepSleepPct = if (rested.isEmpty()) null else (rested.sumOf(BatteryCycle::deepSleepMs) * 100.0 / rested.sumOf(BatteryCycle::screenOffMs)).coerceIn(0.0, 100.0),
      batteryTempC = averageOf(cycles, BatteryCycle::batteryTempAvgC),
    )
  }

  fun profiles(cycles: List<BatteryCycle>): List<ProfileComparisonRow> =
    cycles
      .filter { !it.activeProfileName.isNullOrBlank() && isSubstantialCycle(it) }
      .groupBy { it.activeProfileName.orEmpty() }
      .map { (name, used) ->
        ProfileComparisonRow(
          profileName = name,
          cycleCount = used.size,
          activePctPerHour = activeRate(used),
          standbyPctPerHour = standbyRate(used),
          batteryTempC = averageOf(used, BatteryCycle::batteryTempAvgC),
          cpuTempC = averageOf(used, BatteryCycle::cpuTempAvgC),
          avgThrottleCount = used.map(BatteryCycle::throttleEventCount).average(),
        )
      }.sortedWith(compareByDescending(ProfileComparisonRow::cycleCount).thenBy(ProfileComparisonRow::profileName))

  fun repeatOffenders(anomalies: List<BatteryAnomaly>): List<RepeatOffender> =
    anomalies
      .filter { it.packageName != null || it.processName != null }
      .groupBy { it.packageName ?: it.processName }
      .mapNotNull { (_, flags) ->
        val cycleCount = flags.distinctBy(BatteryAnomaly::cycleId).size
        if (cycleCount < MIN_OFFENDING_CYCLES) return@mapNotNull null
        val latest = flags.maxBy(BatteryAnomaly::cycleId)
        RepeatOffender(
          name = latest.displayName ?: latest.packageName ?: latest.processName.orEmpty(),
          packageName = latest.packageName,
          processName = latest.processName,
          cycleCount = cycleCount,
          topRule = flags.groupingBy(BatteryAnomaly::ruleId).eachCount().maxBy { it.value }.key,
        )
      }.sortedWith(compareByDescending(RepeatOffender::cycleCount).thenBy(RepeatOffender::name))

  // endregion

  /** Total drop over total time, so a five-minute cycle can't outweigh a full day. */
  private fun activeRate(cycles: List<BatteryCycle>): Double? =
    rate(cycles.filter { it.screenOnMs >= BatteryCycle.MIN_RATE_WINDOW_MS }, BatteryCycle::screenOnDropPct, BatteryCycle::screenOnMs)

  private fun standbyRate(cycles: List<BatteryCycle>): Double? =
    rate(cycles.filter { it.screenOffMs >= LOW_STANDBY_SAMPLE_MS }, BatteryCycle::screenOffDropPct, BatteryCycle::screenOffMs)

  private fun rate(cycles: List<BatteryCycle>, dropPct: (BatteryCycle) -> Double, durationMs: (BatteryCycle) -> Long): Double? =
    if (cycles.isEmpty()) null else cycles.sumOf(dropPct) * HOUR_MS / cycles.sumOf(durationMs)

  private fun isSubstantialCycle(cycle: BatteryCycle): Boolean {
    val durationMs =
      if (cycle.onBatteryMs > 0L) {
        cycle.onBatteryMs
      } else {
        ((cycle.endedAtMs ?: return true) - cycle.startedAtMs).coerceAtLeast(0L)
      }
    return durationMs >= MIN_SUBSTANTIAL_CYCLE_MS && cycle.dischargePctTotal >= MIN_SUBSTANTIAL_DROP_PCT
  }

  /**
   * Peak percentages of finished charges, coalescing sessions separated by a brief unplug (e.g. an 8s cable replug)
   * so an intermediate level doesn't pull the user's actual stopping habit down, and ignoring still-ongoing charges.
   */
  private fun completedChargePeaks(charging: List<PlugSession>): List<Double> {
    val finished =
      charging
        .filter { it.kind == PlugKind.CHARGE && it.endedAtMs != null && it.endPct != null }
        .sortedBy(PlugSession::startedAtMs)
    if (finished.isEmpty()) return emptyList()
    val peaks = mutableListOf<Double>()
    var groupEndMs = finished.first().endedAtMs!!
    var groupPeak = finished.first().endPct!!.toDouble()
    for (session in finished.drop(1)) {
      if (session.startedAtMs - groupEndMs <= CONTIGUOUS_CHARGE_GAP_MS) {
        groupEndMs = maxOf(groupEndMs, session.endedAtMs!!)
        groupPeak = maxOf(groupPeak, session.endPct!!.toDouble())
      } else {
        peaks += groupPeak
        groupEndMs = session.endedAtMs!!
        groupPeak = session.endPct!!.toDouble()
      }
    }
    peaks += groupPeak
    return peaks
  }

  private fun <T> averageOf(items: List<T>, value: (T) -> Double?): Double? = items.mapNotNull(value).takeIf { it.isNotEmpty() }?.average()

  internal fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2.0
  }
}
