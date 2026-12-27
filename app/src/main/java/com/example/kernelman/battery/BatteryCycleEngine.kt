package com.example.kernelman.battery

import kotlin.math.abs

data class EngineConfig(
  val meaningfulChargeDeltaPct: Int = DEFAULT_MEANINGFUL_CHARGE_DELTA_PCT,
  val meaningfulChargeLevelPct: Int = DEFAULT_MEANINGFUL_CHARGE_LEVEL_PCT,
)

/** One telemetry reading plus the context the engine needs to interpret it. */
data class CheckpointInput(
  val sample: TelemetrySample,
  val chargerType: String? = null,
  val chargeFullUah: Long? = null,
  val chargeFullDesignUah: Long? = null,
  val hardwareCycleCount: Int? = null,
  val activeProfileId: String? = null,
  val activeProfileName: String? = null,
  /** KernelMan's own charge limit while it is active, e.g. 60 when charging is configured to stop there. */
  val activeChargeLimitPct: Int? = null,
  /** Exact screen-on time since the previous checkpoint, when known. */
  val screenOnDeltaMs: Long? = null,
)

/** Everything the engine needs to continue after a process restart; rebuilt from the database. */
data class EngineState(
  val activeCycle: BatteryCycle? = null,
  val openPlug: PlugSession? = null,
  /** Closed sessions of the current physical plug-in, oldest first (charging and Bypass are separate sessions). */
  val plugChain: List<PlugSession> = emptyList(),
  val openHeatSpike: HeatSpike? = null,
  val lastSample: TelemetrySample? = null,
  /** When the phone last became idle (unplugged with the screen off), or null while in use or plugged in. */
  val idleSinceElapsedMs: Long? = null,
  val nextCycleId: Long = 1L,
  val nextPlugId: Long = 1L,
  val nextSpikeId: Long = 1L,
)

data class CheckpointResult(
  val state: EngineState,
  /** The recorded sample, assigned to its cycle. */
  val sample: TelemetrySample,
  /** The cycle this checkpoint ended, if any. */
  val completedCycle: BatteryCycle? = null,
  val startedNewCycle: Boolean = false,
  /** Every session and spike created or updated by this checkpoint. */
  val plugSessions: List<PlugSession> = emptyList(),
  val heatSpikes: List<HeatSpike> = emptyList(),
)

/**
 * Pure state machine for logical discharge cycles, raw plug sessions and heat spikes.
 *
 * The interval between two checkpoints is described by the state at its start, because every state change
 * (plug, unplug, Bypass, screen off) records a checkpoint of its own.
 */
class BatteryCycleEngine(private val config: EngineConfig = EngineConfig()) {
  fun process(previous: EngineState, input: CheckpointInput): CheckpointResult {
    val recorder = Recorder(previous)
    recorder.closeAbandonedCycle(input)
    recorder.accrueInterval(input)
    recorder.trackPlug(input)
    recorder.startCycleIfNeeded(input)
    recorder.observe(input)
    recorder.trackHeat(input)
    return recorder.finish(input)
  }

  private inner class Recorder(previous: EngineState) {
    private var state = previous
    private var completed: BatteryCycle? = null
    private var startedNewCycle = false
    private val touchedPlugs = LinkedHashMap<Long, PlugSession>()
    private val touchedSpikes = LinkedHashMap<Long, HeatSpike>()

    /** After the user switched monitoring off for a while, nothing is known about the gap, so it isn't guessed. */
    fun closeAbandonedCycle(input: CheckpointInput) {
      val last = state.lastSample ?: return
      if (last.trigger != SampleTrigger.SERVICE_STOP.name) return
      val gapMs = input.sample.tsMs - last.tsMs
      if (gapMs in 0..MAX_STOPPED_GAP_MS) return

      state.openPlug?.let { closePlug(it, last) }
      state.openHeatSpike?.let { spike -> updateSpike(spike.copy(endedAtMs = last.tsMs), open = false) }
      state.activeCycle?.let { cycle ->
        completed = cycle.copy(status = CycleStatus.COMPLETED, endedAtMs = last.tsMs)
      }
      state = state.copy(activeCycle = null, openPlug = null, plugChain = emptyList(), lastSample = null, idleSinceElapsedMs = null)
    }

    fun accrueInterval(input: CheckpointInput) {
      val last = state.lastSample ?: return
      val sample = input.sample
      val rebooted = isReboot(last, sample)
      val wallMs = (sample.tsMs - last.tsMs).coerceAtLeast(0L)
      // After a reboot only the time since boot was observed; the rest was spent powered off or shutting down.
      val dtMs = if (rebooted) minOf(sample.elapsedRealtimeMs, wallMs) else (sample.elapsedRealtimeMs - last.elapsedRealtimeMs).coerceAtLeast(0L)
      val awakeMs = if (rebooted) minOf(sample.uptimeMs, dtMs) else (sample.uptimeMs - last.uptimeMs).coerceIn(0L, dtMs)
      val missedChargePct = missedChargePct(last, sample)

      state.openPlug?.let { plug -> updatePlug(accruePlug(plug, last, sample, dtMs)) }
      val cycle = state.activeCycle ?: return

      var next = cycle.accrueHeat(last, sample, dtMs)
      if (last.usbOnline) {
        next = if (last.isBypass) next.copy(bypassMs = next.bypassMs + dtMs) else next.copy(chargingMs = next.chargingMs + dtMs)
      } else {
        val screenOnBefore = if (rebooted) sample.screenOn else last.screenOn
        val onMs = (input.screenOnDeltaMs ?: if (screenOnBefore) dtMs else 0L).coerceIn(0L, dtMs)
        val offMs = dtMs - onMs
        val sleepMs = (dtMs - awakeMs).coerceIn(0L, offMs)
        val mostlyOn = onMs >= offMs && onMs > 0L
        val dropPct = if (missedChargePct > 0) 0.0 else dropPct(last, sample, input.chargeFullUah ?: cycle.chargeFullUah)
        val powerMw = if (missedChargePct > 0) null else averagePowerMw(last, sample, dtMs)
        next =
          next.copy(
            screenOnMs = next.screenOnMs + onMs,
            screenOffMs = next.screenOffMs + offMs,
            deepSleepMs = next.deepSleepMs + sleepMs,
            awakeScreenOffMs = next.awakeScreenOffMs + (offMs - sleepMs),
            dischargePctTotal = (next.dischargePctTotal + dropPct).coerceAtLeast(0.0),
            screenOnDropPct = if (mostlyOn) (next.screenOnDropPct + dropPct).coerceAtLeast(0.0) else next.screenOnDropPct,
            screenOffDropPct = if (mostlyOn) next.screenOffDropPct else (next.screenOffDropPct + dropPct).coerceAtLeast(0.0),
            avgActiveMw = if (mostlyOn) weighted(next.avgActiveMw, next.screenOnMs + onMs, powerMw, onMs) else next.avgActiveMw,
            avgStandbyMw = if (mostlyOn) next.avgStandbyMw else weighted(next.avgStandbyMw, next.screenOffMs + offMs, powerMw, offMs),
          )
      }
      state = state.copy(activeCycle = next)
    }

    fun trackPlug(input: CheckpointInput) {
      val sample = input.sample
      val last = state.lastSample
      val open = state.openPlug
      when {
        open == null && sample.usbOnline -> openPlug(input)
        open == null && last != null && missedChargePct(last, sample) > 0 -> {
          // Charged while powered off or while the service was dead: keep it as a raw session of its own.
          openPlug(input.copy(sample = last, chargerType = UNOBSERVED_CHARGER), kind = PlugKind.CHARGE)
          unplug(input)
        }
        open != null && sample.usbOnline && (open.kind == PlugKind.BYPASS) != sample.isBypass -> {
          val closed = closePlug(open, sample)
          state = state.copy(plugChain = state.plugChain + closed)
          openPlug(input)
        }
        open != null && !sample.usbOnline -> unplug(input)
      }
    }

    fun startCycleIfNeeded(input: CheckpointInput) {
      if (state.activeCycle != null || input.sample.usbOnline) return
      val sample = input.sample
      state =
        state.copy(
          activeCycle =
            BatteryCycle(
              id = state.nextCycleId,
              startedAtMs = sample.tsMs,
              startPct = sample.capacityPct,
              startChargeUah = sample.chargeUah,
            ),
          nextCycleId = state.nextCycleId + 1,
        )
      startedNewCycle = true
    }

    /** Folds the reading itself (as opposed to the interval before it) into the active cycle. */
    fun observe(input: CheckpointInput) {
      val sample = input.sample
      val cycle = state.activeCycle ?: return
      val profileLocked =
        cycle.activeProfileId != null &&
          (cycle.onBatteryMs >= PROFILE_LOCK_MS || cycle.dischargePctTotal >= PROFILE_LOCK_DROP_PCT)
      val updateProfile = input.activeProfileId != null && !profileLocked
      state =
        state.copy(
          activeCycle =
            cycle.copy(
              endPct = sample.capacityPct ?: cycle.endPct,
              endChargeUah = sample.chargeUah ?: cycle.endChargeUah,
              chargeFullUah = input.chargeFullUah ?: cycle.chargeFullUah,
              chargeFullDesignUah = input.chargeFullDesignUah ?: cycle.chargeFullDesignUah,
              hardwareCycleCount = input.hardwareCycleCount ?: cycle.hardwareCycleCount,
              activeProfileId = if (updateProfile) input.activeProfileId else cycle.activeProfileId,
              activeProfileName = if (updateProfile) input.activeProfileName else cycle.activeProfileName,
              batteryTempPeakC = maxOfNullable(cycle.batteryTempPeakC, sample.batteryTempC),
              cpuTempPeakC = maxOfNullable(cycle.cpuTempPeakC, sample.cpuTempC),
              skinTempPeakC = maxOfNullable(cycle.skinTempPeakC, sample.skinTempC),
              throttleEventCount = cycle.throttleEventCount + if (sample.isThrottling) 1 else 0,
            ),
        )
    }

    fun trackHeat(input: CheckpointInput) {
      val sample = input.sample
      val last = state.lastSample
      val rebooted = last != null && isReboot(last, sample)
      val idleNow = !sample.usbOnline && !sample.screenOn
      // A glance too short for its own checkpoint can turn into real use, which ends the idle stretch.
      val usedMeanwhile = (input.screenOnDeltaMs ?: 0L) >= MAX_GLANCE_MS
      val idleSince = if (rebooted || usedMeanwhile) null else state.idleSinceElapsedMs
      // The reading taken as the screen turns on still describes the idle stretch before it.
      val idleForMs = idleSince?.let { sample.elapsedRealtimeMs - it } ?: 0L
      val afterIdle = !sample.usbOnline && idleForMs >= MIN_IDLE_BEFORE_HEAT_MS
      state = state.copy(idleSinceElapsedMs = if (idleNow) idleSince ?: sample.elapsedRealtimeMs else null)

      val cycleId = state.activeCycle?.id ?: return
      val batteryC = sample.batteryTempC ?: 0.0
      val cpuC = sample.cpuTempC ?: 0.0
      val open = state.openHeatSpike
      if (open != null) {
        val coolBattery = if (open.isIdleSpike) IDLE_BATTERY_HEAT_C else ACTIVE_BATTERY_HEAT_C
        val coolCpu = if (open.isIdleSpike) IDLE_CPU_HEAT_C else ACTIVE_CPU_HEAT_C
        val sameContext = open.cycleId == cycleId && !rebooted && (open.isIdleSpike == idleNow)
        val stillHot = batteryC >= coolBattery - BATTERY_HYSTERESIS_C || cpuC >= coolCpu - CPU_HYSTERESIS_C
        if (sameContext && stillHot) {
          updateSpike(
            open.copy(
              peakBatteryTempC = maxOfNullable(open.peakBatteryTempC, sample.batteryTempC),
              peakCpuTempC = maxOfNullable(open.peakCpuTempC, sample.cpuTempC),
              throttling = open.throttling || sample.isThrottling,
              foregroundPackage = open.foregroundPackage ?: sample.foregroundPackage,
              topProcesses = if (open.isIdleSpike) open.topProcesses else open.topProcesses.ifEmpty { sample.topProcesses },
            ),
            open = true,
          )
          return
        }
        updateSpike(open.copy(endedAtMs = sample.tsMs), open = false)
      }

      // Waking the phone makes the CPU jump at once, but the battery's temperature is still the idle one.
      val hotWhileIdle = afterIdle && (batteryC >= IDLE_BATTERY_HEAT_C || (idleNow && cpuC >= IDLE_CPU_HEAT_C))
      val hotInUse = !idleNow && (batteryC >= ACTIVE_BATTERY_HEAT_C || cpuC >= ACTIVE_CPU_HEAT_C)
      if (!hotWhileIdle && !hotInUse) return
      // Processes measured from before the phone went idle would blame whatever was used last.
      val suspects =
        if (hotWhileIdle) {
          sample.topProcesses.filter { process -> process.measuredOverMs?.let { it <= idleForMs + MAX_GLANCE_MS } == true }
        } else {
          sample.topProcesses
        }
      val spike =
        HeatSpike(
          id = state.nextSpikeId,
          cycleId = cycleId,
          startedAtMs = sample.tsMs,
          peakBatteryTempC = sample.batteryTempC,
          peakCpuTempC = sample.cpuTempC,
          screenOn = sample.screenOn && !hotWhileIdle,
          isCharging = sample.isCharging,
          isBypass = sample.isBypass,
          throttling = sample.isThrottling,
          foregroundPackage = sample.foregroundPackage.takeIf { !hotWhileIdle },
          topProcesses = suspects,
        )
      state = state.copy(nextSpikeId = state.nextSpikeId + 1)
      // An idle spike noticed on wake-up is already over.
      if (hotWhileIdle && sample.screenOn) {
        updateSpike(spike.copy(endedAtMs = sample.tsMs), open = false)
      } else {
        updateSpike(spike, open = true)
      }
    }

    fun finish(input: CheckpointInput): CheckpointResult {
      val sample = input.sample.copy(cycleId = state.activeCycle?.id)
      state = state.copy(lastSample = sample)
      return CheckpointResult(
        state = state,
        sample = sample,
        completedCycle = completed,
        startedNewCycle = startedNewCycle,
        plugSessions = touchedPlugs.values.toList(),
        heatSpikes = touchedSpikes.values.toList(),
      )
    }

    private fun openPlug(input: CheckpointInput, kind: PlugKind = if (input.sample.isBypass) PlugKind.BYPASS else PlugKind.CHARGE) {
      val sample = input.sample
      val session =
        PlugSession(
          id = state.nextPlugId,
          cycleId = state.activeCycle?.id,
          startedAtMs = sample.tsMs,
          kind = kind,
          startPct = sample.capacityPct,
          endPct = sample.capacityPct,
          deltaPct = 0,
          startChargeUah = sample.chargeUah,
          endChargeUah = sample.chargeUah,
          chargerType = input.chargerType,
          peakWatts = chargeWatts(sample),
          peakBatteryTempC = sample.batteryTempC,
          peakCpuTempC = sample.cpuTempC,
        )
      state = state.copy(nextPlugId = state.nextPlugId + 1)
      updatePlug(session)
    }

    private fun updatePlug(session: PlugSession) {
      touchedPlugs[session.id] = session
      state = state.copy(openPlug = session)
    }

    private fun closePlug(session: PlugSession, sample: TelemetrySample): PlugSession {
      val endPct = sample.capacityPct ?: session.endPct
      val closed =
        session.copy(
          endedAtMs = sample.tsMs,
          endPct = endPct,
          deltaPct = if (endPct != null && session.startPct != null) endPct - session.startPct else session.deltaPct,
          endChargeUah = sample.chargeUah ?: session.endChargeUah,
        )
      touchedPlugs[closed.id] = closed
      return closed
    }

    private fun unplug(input: CheckpointInput) {
      val open = state.openPlug ?: return
      val chain = state.plugChain + closePlug(open, input.sample)
      state = state.copy(openPlug = null, plugChain = emptyList())
      val charges = chain.filter { it.kind != PlugKind.BYPASS }
      val cycle = state.activeCycle ?: return

      if (isMeaningfulCharge(chain, input.activeChargeLimitPct)) {
        charges.last().let { touchedPlugs[it.id] = it.copy(endedCycle = true) }
        val pluggedIn = chain.first()
        completed =
          cycle.copy(
            status = CycleStatus.COMPLETED,
            endedAtMs = pluggedIn.startedAtMs,
            endPct = pluggedIn.startPct ?: cycle.endPct,
            endChargeUah = pluggedIn.startChargeUah ?: cycle.endChargeUah,
          )
        state.openHeatSpike?.let { spike -> updateSpike(spike.copy(endedAtMs = input.sample.tsMs), open = false) }
        state = state.copy(activeCycle = null)
      } else if (charges.isNotEmpty()) {
        charges.forEach { touchedPlugs[it.id] = it.copy(kind = PlugKind.TOP_UP) }
        state = state.copy(activeCycle = cycle.copy(topUpCount = cycle.topUpCount + 1))
      }
    }

    private fun updateSpike(spike: HeatSpike, open: Boolean) {
      touchedSpikes[spike.id] = spike
      state = state.copy(openHeatSpike = spike.takeIf { open })
    }

    private fun accruePlug(plug: PlugSession, last: TelemetrySample, sample: TelemetrySample, dtMs: Long): PlugSession {
      val before = (last.tsMs - plug.startedAtMs).coerceAtLeast(0L)
      val watts = meanOfNullable(chargeWatts(last), chargeWatts(sample).takeIf { sample.usbOnline })
      return plug.copy(
        endPct = sample.capacityPct ?: plug.endPct,
        deltaPct = if (sample.capacityPct != null && plug.startPct != null) sample.capacityPct - plug.startPct else plug.deltaPct,
        endChargeUah = sample.chargeUah ?: plug.endChargeUah,
        avgWatts = weighted(plug.avgWatts, before + dtMs, watts, dtMs),
        peakWatts = maxOfNullable(plug.peakWatts, chargeWatts(sample)),
        avgBatteryTempC = weighted(plug.avgBatteryTempC, before + dtMs, meanOfNullable(last.batteryTempC, sample.batteryTempC), dtMs),
        peakBatteryTempC = maxOfNullable(plug.peakBatteryTempC, sample.batteryTempC),
        peakCpuTempC = maxOfNullable(plug.peakCpuTempC, sample.cpuTempC),
      )
    }

    private fun BatteryCycle.accrueHeat(last: TelemetrySample, sample: TelemetrySample, dtMs: Long): BatteryCycle {
      val batteryC = meanOfNullable(last.batteryTempC, sample.batteryTempC)
      val cpuC = meanOfNullable(last.cpuTempAvgC ?: last.cpuTempC, sample.cpuTempAvgC ?: sample.cpuTempC)
      return copy(
        batteryTempAvgC = weighted(batteryTempAvgC, observedMs + dtMs, batteryC, dtMs),
        cpuTempAvgC = weighted(cpuTempAvgC, observedMs + dtMs, cpuC, dtMs),
        batteryWarm38Ms = batteryWarm38Ms + if (batteryC != null && batteryC >= WARM_C) dtMs else 0L,
        batteryWarm42Ms = batteryWarm42Ms + if (batteryC != null && batteryC >= HOT_C) dtMs else 0L,
      )
    }
  }

  /**
   * Judges a whole physical plug-in. With KernelMan's charge limit, one plug-in is typically a charge followed by
   * hours of Bypass with small refills, so the net gain is used rather than the sum of the refills.
   */
  internal fun isMeaningfulCharge(chain: List<PlugSession>, activeChargeLimitPct: Int?): Boolean {
    val charges = chain.filter { it.kind != PlugKind.BYPASS }
    val startPct = chain.firstOrNull()?.startPct ?: return false
    val reachedPct = charges.mapNotNull(PlugSession::endPct).maxOrNull() ?: return false
    val gainPct = reachedPct - startPct
    if (gainPct <= 0) return false
    return gainPct >= config.meaningfulChargeDeltaPct ||
      reachedPct >= config.meaningfulChargeLevelPct ||
      (activeChargeLimitPct != null && reachedPct >= activeChargeLimitPct)
  }

  companion object {
    const val WARM_C = 38.0
    const val HOT_C = 42.0
    const val IDLE_BATTERY_HEAT_C = 38.0
    const val IDLE_CPU_HEAT_C = 55.0
    const val ACTIVE_BATTERY_HEAT_C = 42.0
    const val ACTIVE_CPU_HEAT_C = 75.0
    const val UNOBSERVED_CHARGER = "Not observed"

    private const val BATTERY_HYSTERESIS_C = 1.0
    private const val CPU_HYSTERESIS_C = 5.0
    private const val MIN_IDLE_BEFORE_HEAT_MS = 10 * 60_000L
    private const val MAX_GLANCE_MS = 60_000L
    private const val MAX_STOPPED_GAP_MS = 30 * 60_000L
    private const val MIN_MISSED_CHARGE_PCT = 3
    private const val MAX_CHARGE_COUNTER_DISAGREEMENT_PCT = 3.0
    private const val MIN_ESTIMATE_DROP_PCT = 2.0
    private const val MIN_ESTIMATE_WINDOW_MS = 20 * 60_000L
    private const val PROFILE_LOCK_MS = 10 * 60_000L
    private const val PROFILE_LOCK_DROP_PCT = 3.0

    fun isReboot(last: TelemetrySample, current: TelemetrySample): Boolean =
      if (last.bootCount != null && current.bootCount != null) {
        last.bootCount != current.bootCount
      } else {
        current.elapsedRealtimeMs < last.elapsedRealtimeMs
      }

    /** Time left at the cycle's average drain so far, or null until there is enough data to say. */
    fun estimateRemainingMs(cycle: BatteryCycle, currentPct: Int?): Long? {
      if (currentPct == null || cycle.dischargePctTotal < MIN_ESTIMATE_DROP_PCT) return null
      if (cycle.onBatteryMs < MIN_ESTIMATE_WINDOW_MS) return null
      return (currentPct / cycle.dischargePctTotal * cycle.onBatteryMs).toLong()
    }

    /** Percent gained between two unplugged checkpoints, which is only possible if a charge went unseen. */
    private fun missedChargePct(last: TelemetrySample, current: TelemetrySample): Int {
      if (last.usbOnline || current.usbOnline) return 0
      val gain = (current.capacityPct ?: return 0) - (last.capacityPct ?: return 0)
      return if (gain >= MIN_MISSED_CHARGE_PCT) gain else 0
    }

    /** Uses the fuel gauge's charge counter for sub-percent precision when it agrees with the reported level. */
    private fun dropPct(last: TelemetrySample, current: TelemetrySample, fullUah: Long?): Double {
      val levelDrop =
        if (last.capacityPct != null && current.capacityPct != null) (last.capacityPct - current.capacityPct).toDouble() else null
      val counterDrop =
        if (last.chargeUah != null && current.chargeUah != null && fullUah != null && fullUah > 0L) {
          (last.chargeUah - current.chargeUah) * 100.0 / fullUah
        } else {
          null
        }
      return when {
        counterDrop == null -> levelDrop ?: 0.0
        levelDrop == null || abs(counterDrop - levelDrop) <= MAX_CHARGE_COUNTER_DISAGREEMENT_PCT -> counterDrop
        else -> levelDrop
      }
    }

    /** Average draw over the interval from charge actually used; a single reading would mostly show wake-up spikes. */
    private fun averagePowerMw(last: TelemetrySample, current: TelemetrySample, dtMs: Long): Double? {
      if (dtMs <= 0L) return null
      val usedUah = if (last.chargeUah != null && current.chargeUah != null) last.chargeUah - current.chargeUah else null
      val voltageMv = meanOfNullable(last.voltageMv?.toDouble(), current.voltageMv?.toDouble())
      if (usedUah != null && usedUah >= 0L && voltageMv != null) {
        return usedUah / 1000.0 * voltageMv / 1000.0 * BatteryCycle.MS_PER_HOUR / dtMs
      }
      return current.powerMw?.let { abs(it).toDouble() }
    }

    private fun chargeWatts(sample: TelemetrySample): Double? = sample.powerMw?.let { (it / 1000.0).coerceAtLeast(0.0) }

    private val HeatSpike.isIdleSpike: Boolean
      get() = !screenOn && !isCharging && !isBypass

    /** Extends a time-weighted average by [value] over the last [dtMs] of a [totalMs] window. */
    private fun weighted(average: Double?, totalMs: Long, value: Double?, dtMs: Long): Double? {
      if (value == null || dtMs <= 0L) return average ?: value
      if (average == null || totalMs <= dtMs) return value
      return average + (value - average) * dtMs / totalMs
    }

    private fun maxOfNullable(a: Double?, b: Double?): Double? = if (a == null) b else if (b == null) a else maxOf(a, b)

    private fun meanOfNullable(a: Double?, b: Double?): Double? = if (a == null) b else if (b == null) a else (a + b) / 2.0
  }
}

/** Splits elapsed time into screen-on and screen-off exactly, even for short glances that record no checkpoint. */
class ScreenClock {
  private var screenOnSinceMs: Long? = null
  private var accumulatedMs = 0L

  @Synchronized
  fun onScreenChanged(on: Boolean, elapsedMs: Long) {
    val since = screenOnSinceMs
    if (on) {
      if (since == null) screenOnSinceMs = elapsedMs
    } else if (since != null) {
      accumulatedMs += (elapsedMs - since).coerceAtLeast(0L)
      screenOnSinceMs = null
    }
  }

  /** Returns screen-on time since the last call and starts counting afresh. */
  @Synchronized
  fun drain(elapsedMs: Long): Long {
    val total = accumulatedMs + (screenOnSinceMs?.let { (elapsedMs - it).coerceAtLeast(0L) } ?: 0L)
    accumulatedMs = 0L
    if (screenOnSinceMs != null) screenOnSinceMs = elapsedMs
    return total
  }
}

/** What is known for free (from broadcasts) when deciding whether a checkpoint is worth its cost. */
data class PassiveState(
  val capacityPct: Int?,
  val plugged: Boolean,
  val elapsedRealtimeMs: Long,
)

object CheckpointPolicy {
  private const val DISCHARGE_STEP_PCT = 2
  private const val CHARGE_STEP_PCT = 5
  private const val DISCHARGE_INTERVAL_MS = 15 * 60_000L
  private const val CHARGE_INTERVAL_MS = 10 * 60_000L
  private const val MIN_SCREEN_OFF_MS = 2 * 60_000L
  private const val DEEP_STEP_PCT = 5
  private const val DEEP_AFTER_STANDBY_MS = 10 * 60_000L
  private const val MIN_DEEP_GAP_ON_HEAT_MS = 5 * 60_000L

  /** The checkpoint a battery broadcast calls for, or null when nothing worth recording happened. */
  fun onBatteryChanged(last: TelemetrySample?, now: PassiveState): SampleTrigger? {
    if (last == null) return SampleTrigger.SERVICE_START
    if (now.plugged != last.usbOnline) return if (now.plugged) SampleTrigger.PLUGGED else SampleTrigger.UNPLUGGED
    val elapsedMs = now.elapsedRealtimeMs - last.elapsedRealtimeMs
    val changedPct =
      if (now.capacityPct != null && last.capacityPct != null) abs(now.capacityPct - last.capacityPct) else 0
    val step = if (now.plugged) CHARGE_STEP_PCT else DISCHARGE_STEP_PCT
    val interval = if (now.plugged) CHARGE_INTERVAL_MS else DISCHARGE_INTERVAL_MS
    return when {
      changedPct >= step -> SampleTrigger.BATTERY_LEVEL
      elapsedMs >= interval || elapsedMs < 0L -> SampleTrigger.INTERVAL
      else -> null
    }
  }

  fun shouldRecordScreenOn(screenOffMs: Long): Boolean = screenOffMs >= MIN_SCREEN_OFF_MS

  /** Whether this checkpoint should also take the more expensive per-app snapshot. */
  fun needsDeep(
    trigger: SampleTrigger,
    sample: TelemetrySample,
    last: TelemetrySample?,
    lastDeep: TelemetrySample?,
  ): Boolean {
    if (trigger == SampleTrigger.SHUTDOWN) return false
    if (lastDeep == null) return true
    when (trigger) {
      SampleTrigger.SERVICE_START,
      SampleTrigger.SERVICE_STOP,
      SampleTrigger.PLUGGED,
      SampleTrigger.UNPLUGGED,
      SampleTrigger.ON_DEMAND,
      SampleTrigger.EXPORT,
      -> return true
      else -> Unit
    }
    if (last != null && last.usbOnline != sample.usbOnline) return true
    val sinceDeepMs = sample.elapsedRealtimeMs - lastDeep.elapsedRealtimeMs
    if (trigger == SampleTrigger.SCREEN_ON && last != null && !last.screenOn &&
      sample.elapsedRealtimeMs - last.elapsedRealtimeMs >= DEEP_AFTER_STANDBY_MS
    ) {
      return true
    }
    val changedPct =
      if (sample.capacityPct != null && lastDeep.capacityPct != null) abs(sample.capacityPct - lastDeep.capacityPct) else 0
    if (changedPct >= DEEP_STEP_PCT || sinceDeepMs < 0L) return true
    return isHot(sample) && sinceDeepMs >= MIN_DEEP_GAP_ON_HEAT_MS
  }

  private fun isHot(sample: TelemetrySample): Boolean {
    val idle = !sample.screenOn && !sample.usbOnline
    val batteryLimit = if (idle) BatteryCycleEngine.IDLE_BATTERY_HEAT_C else BatteryCycleEngine.ACTIVE_BATTERY_HEAT_C
    val cpuLimit = if (idle) BatteryCycleEngine.IDLE_CPU_HEAT_C else BatteryCycleEngine.ACTIVE_CPU_HEAT_C
    return (sample.batteryTempC ?: 0.0) >= batteryLimit || (sample.cpuTempC ?: 0.0) >= cpuLimit
  }
}
