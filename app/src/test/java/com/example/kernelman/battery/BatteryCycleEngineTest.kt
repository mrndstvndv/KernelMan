package com.example.kernelman.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryCycleEngineTest {
  private val phone = Phone()

  // region Cycle boundaries

  @Test
  fun `first cycle starts at unplug and not while plugged in`() {
    val plugged = phone.record(pct = 60, usb = true, charging = true)
    assertNull(plugged.state.activeCycle)
    assertNull(plugged.sample.cycleId)
    assertNotNull(plugged.state.openPlug)

    phone.advance(minutes = 30)
    val unplugged = phone.record(pct = 70)
    assertTrue(unplugged.startedNewCycle)
    assertNull(unplugged.completedCycle)
    assertEquals(70, unplugged.state.activeCycle?.startPct)
    assertEquals(1, phone.sessions.size)
    assertEquals(PlugKind.CHARGE, phone.sessions.values.single().kind)
  }

  @Test
  fun `gaining fifteen percent ends the cycle at the moment of plug in`() {
    phone.record(pct = 50)
    phone.advance(minutes = 120)
    val pluggedAtMs = phone.nowMs
    phone.record(pct = 40, usb = true, charging = true)
    phone.advance(minutes = 20)
    val result = phone.record(pct = 55)

    val completed = result.completedCycle!!
    assertEquals(CycleStatus.COMPLETED, completed.status)
    assertEquals(pluggedAtMs, completed.endedAtMs)
    assertEquals(50, completed.startPct)
    assertEquals(40, completed.endPct)
    assertEquals(2L, result.state.activeCycle?.id)
    assertEquals(phone.nowMs, result.state.activeCycle?.startedAtMs)
    assertEquals(2L, result.sample.cycleId)

    val session = phone.sessions.values.single()
    assertTrue(session.endedCycle)
    assertEquals(PlugKind.CHARGE, session.kind)
    assertEquals(15, session.deltaPct)
    assertEquals(1L, session.cycleId)
  }

  @Test
  fun `reaching eighty percent ends the cycle even with a small gain`() {
    phone.record(pct = 78)
    phone.advance(minutes = 60)
    phone.record(pct = 72, usb = true, charging = true)
    phone.advance(minutes = 10)
    assertNotNull(phone.record(pct = 80).completedCycle)
  }

  @Test
  fun `reaching the active charge limit ends the cycle`() {
    phone.record(pct = 60)
    phone.advance(minutes = 60)
    phone.record(pct = 52, usb = true, charging = true)
    phone.advance(minutes = 10)
    assertNotNull(phone.record(pct = 60, chargeLimit = 60).completedCycle)
  }

  @Test
  fun `brief top ups stay in the cycle but every raw session is kept`() {
    phone.record(pct = 60)
    repeat(2) { round ->
      phone.advance(minutes = 60)
      phone.record(pct = 50 - round, usb = true, charging = true, charger = "USB_PD")
      phone.advance(minutes = 5)
      val result = phone.record(pct = 55 - round)
      assertNull(result.completedCycle)
      assertEquals(1L, result.state.activeCycle?.id)
    }

    assertEquals(2, phone.cycle.topUpCount)
    assertEquals(2, phone.sessions.size)
    phone.sessions.values.forEach { session ->
      assertEquals(PlugKind.TOP_UP, session.kind)
      assertFalse(session.endedCycle)
      assertEquals(5, session.deltaPct)
      assertEquals("USB_PD", session.chargerType)
      assertEquals(1L, session.cycleId)
      assertNotNull(session.endedAtMs)
    }
  }

  @Test
  fun `top ups do not distort drain rates`() {
    phone.record(pct = 60, screenOn = true)
    phone.advance(minutes = 60)
    phone.record(pct = 50, usb = true, charging = true)
    phone.advance(minutes = 30)
    phone.record(pct = 60, screenOn = true)
    phone.advance(minutes = 60)
    phone.record(pct = 50, screenOn = true)

    assertEquals(20.0, phone.cycle.dischargePctTotal, 0.001)
    assertEquals(120 * MINUTE, phone.cycle.onBatteryMs)
    assertEquals(30 * MINUTE, phone.cycle.chargingMs)
    assertEquals(10.0, phone.cycle.screenOnDrainPctPerHour!!, 0.001)
  }

  @Test
  fun `configured charge delta is honoured`() {
    val strict = Phone(BatteryCycleEngine(EngineConfig(meaningfulChargeDeltaPct = 30)))
    strict.record(pct = 50)
    strict.advance(minutes = 60)
    strict.record(pct = 30, usb = true, charging = true)
    strict.advance(minutes = 30)
    assertNull(strict.record(pct = 50).completedCycle)
  }

  // endregion

  // region Bypass

  @Test
  fun `bypass time is excluded from discharge and does not end the cycle`() {
    phone.record(pct = 85, screenOn = true)
    phone.advance(minutes = 60)
    phone.record(pct = 75, usb = true, bypass = true, screenOn = true)
    phone.advance(minutes = 180)
    val result = phone.record(pct = 75, screenOn = true)

    assertNull(result.completedCycle)
    assertEquals(180 * MINUTE, phone.cycle.bypassMs)
    assertEquals(60 * MINUTE, phone.cycle.onBatteryMs)
    assertEquals(10.0, phone.cycle.screenOnDrainPctPerHour!!, 0.001)
    assertEquals(0, phone.cycle.topUpCount)
    assertEquals(PlugKind.BYPASS, phone.sessions.values.single().kind)
  }

  @Test
  fun `toggling bypass mid charge splits the raw session`() {
    phone.record(pct = 50)
    phone.advance(minutes = 60)
    phone.record(pct = 45, usb = true, charging = true)
    phone.advance(minutes = 5)
    phone.record(pct = 50, usb = true, bypass = true)
    phone.advance(minutes = 45)
    phone.record(pct = 50)

    assertEquals(listOf(PlugKind.TOP_UP, PlugKind.BYPASS), phone.sessions.values.map(PlugSession::kind))
    assertEquals(phone.sessions[1L]?.endedAtMs, phone.sessions[2L]?.startedAtMs)
    assertEquals(1, phone.cycle.topUpCount)
  }

  @Test
  fun `a charge held at its limit by bypass still ends the cycle`() {
    phone.record(pct = 40)
    phone.advance(minutes = 60)
    val pluggedAtMs = phone.nowMs
    phone.record(pct = 20, usb = true, charging = true)
    phone.advance(minutes = 60)
    phone.record(pct = 80, usb = true, bypass = true)
    phone.advance(minutes = 240)
    val result = phone.record(pct = 80)

    assertEquals(pluggedAtMs, result.completedCycle?.endedAtMs)
    assertEquals(20, result.completedCycle?.endPct)
    assertEquals(listOf(true, false), phone.sessions.values.map(PlugSession::endedCycle))
  }

  @Test
  fun `small refills during a long bypass do not add up to a meaningful charge`() {
    phone.record(pct = 70)
    phone.advance(minutes = 60)
    phone.record(pct = 60, usb = true, bypass = true)
    repeat(8) {
      phone.advance(minutes = 30)
      phone.record(pct = 57, usb = true, charging = true)
      phone.advance(minutes = 5)
      phone.record(pct = 60, usb = true, bypass = true)
    }
    phone.advance(minutes = 30)
    assertNull(phone.record(pct = 60).completedCycle)
    assertEquals(17, phone.sessions.size)
  }

  // endregion

  // region Time accounting

  @Test
  fun `splits screen on screen off awake and deep sleep`() {
    phone.record(pct = 80, screenOn = true)
    phone.advance(minutes = 60)
    phone.record(pct = 70, screenOn = false)
    phone.advance(minutes = 600, asleepMinutes = 540)
    phone.record(pct = 65, screenOn = true)

    assertEquals(60 * MINUTE, phone.cycle.screenOnMs)
    assertEquals(600 * MINUTE, phone.cycle.screenOffMs)
    assertEquals(540 * MINUTE, phone.cycle.deepSleepMs)
    assertEquals(60 * MINUTE, phone.cycle.awakeScreenOffMs)
    assertEquals(90.0, phone.cycle.deepSleepPct!!, 0.001)
    assertEquals(10.0, phone.cycle.screenOnDrainPctPerHour!!, 0.001)
    assertEquals(0.5, phone.cycle.screenOffDrainPctPerHour!!, 0.001)
  }

  @Test
  fun `exact screen time wins over the state at the last checkpoint`() {
    phone.record(pct = 80, screenOn = false)
    phone.advance(minutes = 30)
    phone.record(pct = 78, screenOn = true, screenOnDeltaMs = 29 * MINUTE)
    assertEquals(29 * MINUTE, phone.cycle.screenOnMs)
    assertEquals(1 * MINUTE, phone.cycle.screenOffMs)
    assertEquals(2.0, phone.cycle.screenOnDropPct, 0.001)
  }

  @Test
  fun `charge counter gives sub percent drain and average power`() {
    phone.record(pct = 50, chargeUah = 2_500_000L)
    phone.advance(minutes = 60)
    phone.record(pct = 50, chargeUah = 2_480_000L)
    assertEquals(0.4, phone.cycle.dischargePctTotal, 0.001)
    assertEquals("20 mAh at 4 V over an hour", 80.0, phone.cycle.avgStandbyMw!!, 0.5)
  }

  @Test
  fun `reboot keeps progress and never goes negative`() {
    phone.record(pct = 80, screenOn = true)
    phone.advance(minutes = 60)
    phone.record(pct = 70, screenOn = true)
    phone.reboot(offMinutes = 30, upMinutes = 2)
    phone.record(pct = 69, screenOn = true)
    phone.advance(minutes = 10)
    phone.record(pct = 68, screenOn = true)

    assertEquals(1L, phone.cycle.id)
    assertEquals("time spent powered off is not counted", 72 * MINUTE, phone.cycle.onBatteryMs)
    assertEquals(12.0, phone.cycle.dischargePctTotal, 0.001)
    assertTrue(phone.cycle.deepSleepMs >= 0L)
  }

  @Test
  fun `a charge that happened while powered off is still recorded`() {
    phone.record(pct = 20)
    phone.reboot(offMinutes = 90, upMinutes = 1)
    val result = phone.record(pct = 95)

    assertEquals(20, result.completedCycle?.endPct)
    assertEquals(95, result.state.activeCycle?.startPct)
    val session = phone.sessions.values.single()
    assertEquals(BatteryCycleEngine.UNOBSERVED_CHARGER, session.chargerType)
    assertEquals(75, session.deltaPct)
    assertEquals(0.0, result.completedCycle!!.dischargePctTotal, 0.001)
  }

  @Test
  fun `a long pause in monitoring closes the cycle instead of guessing`() {
    phone.record(pct = 80, screenOn = true)
    phone.advance(minutes = 60)
    val stoppedAtMs = phone.nowMs
    phone.record(pct = 70, trigger = SampleTrigger.SERVICE_STOP)
    phone.advance(minutes = 3_000)
    val result = phone.record(pct = 40, trigger = SampleTrigger.SERVICE_START)

    assertEquals(stoppedAtMs, result.completedCycle?.endedAtMs)
    assertEquals(60 * MINUTE, result.completedCycle?.onBatteryMs)
    assertEquals(2L, result.state.activeCycle?.id)
    assertEquals(40, result.state.activeCycle?.startPct)
  }

  @Test
  fun `estimates remaining time only with enough data`() {
    phone.record(pct = 80, screenOn = true)
    phone.advance(minutes = 5)
    phone.record(pct = 79, screenOn = true)
    assertNull(BatteryCycleEngine.estimateRemainingMs(phone.cycle, 79))
    phone.advance(minutes = 115)
    phone.record(pct = 60, screenOn = true)
    assertEquals(360 * MINUTE, BatteryCycleEngine.estimateRemainingMs(phone.cycle, 60))
  }

  // endregion

  // region Heat

  @Test
  fun `rolls up average peak and warm time`() {
    phone.record(pct = 80, screenOn = true, batteryC = 30.0, cpuC = 40.0)
    phone.advance(minutes = 30)
    phone.record(pct = 75, screenOn = true, batteryC = 32.0, cpuC = 50.0)
    phone.advance(minutes = 30)
    phone.record(pct = 70, screenOn = true, batteryC = 46.0, cpuC = 80.0, throttling = true)
    phone.advance(minutes = 60)
    phone.record(pct = 60, screenOn = true, batteryC = 42.0, cpuC = 60.0)

    val cycle = phone.cycle
    assertEquals(46.0, cycle.batteryTempPeakC!!, 0.0)
    assertEquals(80.0, cycle.cpuTempPeakC!!, 0.0)
    assertEquals((31.0 * 30 + 39.0 * 30 + 44.0 * 60) / 120, cycle.batteryTempAvgC!!, 0.001)
    assertEquals(90 * MINUTE, cycle.batteryWarm38Ms)
    assertEquals(60 * MINUTE, cycle.batteryWarm42Ms)
    assertEquals(1, cycle.throttleEventCount)
  }

  @Test
  fun `detects and closes a heat spike in use`() {
    phone.record(pct = 80, screenOn = true, batteryC = 35.0, cpuC = 50.0)
    phone.advance(minutes = 10)
    phone.record(pct = 78, screenOn = true, batteryC = 40.0, cpuC = 82.0, throttling = true, app = "com.example.game")
    phone.advance(minutes = 10)
    phone.record(pct = 75, screenOn = true, batteryC = 43.5, cpuC = 79.0)
    phone.advance(minutes = 10)
    phone.record(pct = 74, screenOn = true, batteryC = 37.0, cpuC = 50.0)

    val spike = phone.spikes.values.single()
    assertEquals(43.5, spike.peakBatteryTempC!!, 0.0)
    assertEquals(82.0, spike.peakCpuTempC!!, 0.0)
    assertTrue(spike.throttling)
    assertTrue(spike.screenOn)
    assertEquals("com.example.game", spike.foregroundPackage)
    assertEquals(20 * MINUTE, spike.endedAtMs!! - spike.startedAtMs)
  }

  @Test
  fun `leftover warmth right after use is not idle heat`() {
    phone.record(pct = 80, screenOn = true, batteryC = 40.0, cpuC = 70.0)
    phone.advance(minutes = 5)
    phone.record(pct = 79, screenOn = false, batteryC = 40.0, cpuC = 65.0)
    phone.advance(minutes = 3)
    phone.record(pct = 79, screenOn = false, batteryC = 39.0, cpuC = 45.0)
    assertTrue(phone.spikes.isEmpty())
  }

  @Test
  fun `heat after a long idle stretch is an idle spike`() {
    phone.record(pct = 80, screenOn = false, batteryC = 30.0)
    phone.advance(minutes = 30)
    phone.record(pct = 76, screenOn = true, batteryC = 39.8, cpuC = 70.0, app = "com.example.launcher")
    val spike = phone.spikes.values.single()
    assertFalse(spike.screenOn)
    assertFalse(spike.isCharging)
    assertNull("the app opened on wake-up isn't to blame", spike.foregroundPackage)
    assertNotNull(spike.endedAtMs)
  }

  @Test
  fun `use after a glance too short to record is not idle heat`() {
    phone.record(pct = 80, screenOn = false, batteryC = 34.0)
    phone.advance(minutes = 15)
    phone.record(pct = 78, screenOn = true, batteryC = 40.0, cpuC = 70.0, screenOnDeltaMs = 14 * MINUTE)
    assertTrue(phone.spikes.isEmpty())
  }

  @Test
  fun `idle heat only blames processes measured while idle`() {
    fun suspects(measuredOverMinutes: Long): List<String> {
      val device = Phone()
      device.record(pct = 80, screenOn = false, batteryC = 30.0)
      device.advance(minutes = 30)
      val process = TopProcess("busy", 1, cpuMs = measuredOverMinutes * MINUTE, cpuPct = 100.0)
      device.record(pct = 76, screenOn = true, batteryC = 39.8, topProcesses = listOf(process))
      return device.spikes.values.single().topProcesses.map(TopProcess::name)
    }
    assertEquals(listOf("busy"), suspects(measuredOverMinutes = 30))
    assertEquals(emptyList<String>(), suspects(measuredOverMinutes = 90))
  }

  @Test
  fun `plug session tracks watts and temperatures`() {
    phone.record(pct = 50)
    phone.advance(minutes = 10)
    phone.record(pct = 49, usb = true, charging = true, powerMw = 20_000, batteryC = 32.0)
    phone.advance(minutes = 10)
    phone.record(pct = 58, usb = true, charging = true, powerMw = 40_000, batteryC = 40.0, cpuC = 61.0)
    phone.advance(minutes = 5)
    phone.record(pct = 60, batteryC = 39.0)

    val session = phone.sessions.values.single()
    assertEquals(40.0, session.peakWatts!!, 0.001)
    assertEquals((30.0 * 10 + 40.0 * 5) / 15, session.avgWatts!!, 0.001)
    assertEquals(40.0, session.peakBatteryTempC!!, 0.0)
    assertEquals(61.0, session.peakCpuTempC!!, 0.0)
  }

  // endregion

  // region Checkpoint policy

  @Test
  fun `battery broadcasts only record meaningful changes`() {
    val last = sample(pct = 50)
    fun decide(pct: Int, minutes: Int, plugged: Boolean = false, from: TelemetrySample = last) =
      CheckpointPolicy.onBatteryChanged(from, PassiveState(pct, plugged, from.elapsedRealtimeMs + minutes * MINUTE))

    assertNull(decide(pct = 49, minutes = 14))
    assertEquals(SampleTrigger.BATTERY_LEVEL, decide(pct = 48, minutes = 1))
    assertEquals(SampleTrigger.INTERVAL, decide(pct = 50, minutes = 15))
    assertEquals(SampleTrigger.PLUGGED, decide(pct = 50, minutes = 0, plugged = true))

    val charging = sample(pct = 50, usb = true)
    assertNull(decide(pct = 54, minutes = 9, plugged = true, from = charging))
    assertEquals(SampleTrigger.BATTERY_LEVEL, decide(pct = 55, minutes = 1, plugged = true, from = charging))
    assertEquals(SampleTrigger.INTERVAL, decide(pct = 51, minutes = 10, plugged = true, from = charging))
    assertEquals(SampleTrigger.UNPLUGGED, decide(pct = 51, minutes = 1, plugged = false, from = charging))
  }

  @Test
  fun `per app snapshots are limited to moments that need them`() {
    val deep = sample(pct = 50)
    val soon = deep.copy(elapsedRealtimeMs = deep.elapsedRealtimeMs + 6 * MINUTE)
    assertFalse(CheckpointPolicy.needsDeep(SampleTrigger.BATTERY_LEVEL, soon.copy(capacityPct = 48), deep, deep))
    assertTrue(CheckpointPolicy.needsDeep(SampleTrigger.BATTERY_LEVEL, soon.copy(capacityPct = 45), deep, deep))
    assertTrue(CheckpointPolicy.needsDeep(SampleTrigger.UNPLUGGED, soon, deep, deep))
    assertTrue(CheckpointPolicy.needsDeep(SampleTrigger.ON_DEMAND, soon, deep, deep))
    assertFalse(CheckpointPolicy.needsDeep(SampleTrigger.SHUTDOWN, soon.copy(capacityPct = 1), deep, deep))
    assertTrue("heat", CheckpointPolicy.needsDeep(SampleTrigger.INTERVAL, soon.copy(batteryTempC = 39.0), deep, deep))
    assertFalse(CheckpointPolicy.needsDeep(SampleTrigger.SCREEN_ON, soon.copy(screenOn = true), deep, deep))
    val later = deep.copy(elapsedRealtimeMs = deep.elapsedRealtimeMs + 11 * MINUTE, screenOn = true)
    assertTrue(CheckpointPolicy.needsDeep(SampleTrigger.SCREEN_ON, later, deep, deep))
  }

  @Test
  fun `screen clock counts short glances exactly`() {
    val clock = ScreenClock()
    clock.onScreenChanged(on = true, elapsedMs = 0L)
    clock.onScreenChanged(on = false, elapsedMs = 1_000L)
    clock.onScreenChanged(on = true, elapsedMs = 5_000L)
    clock.onScreenChanged(on = false, elapsedMs = 5_500L)
    assertEquals(1_500L, clock.drain(9_000L))
    assertEquals(0L, clock.drain(10_000L))
    clock.onScreenChanged(on = true, elapsedMs = 10_000L)
    assertEquals(2_000L, clock.drain(12_000L))
    assertEquals(500L, clock.drain(12_500L))
  }

  @Test
  fun `switching profiles late in a cycle does not overwrite the cycle profile`() {
    val phone = Phone()
    phone.record(pct = 80, screenOn = true, profileId = "builds", profileName = "builds")
    phone.advance(minutes = 3)
    phone.record(pct = 79, screenOn = true, profileId = "daily", profileName = "daily")
    assertEquals("daily", phone.cycle.activeProfileName)

    phone.advance(minutes = 30)
    phone.record(pct = 70, screenOn = true, profileId = "daily", profileName = "daily")
    phone.advance(minutes = 180)
    phone.record(pct = 12, screenOn = true, profileId = "gaming", profileName = "gaming")
    assertEquals("daily", phone.cycle.activeProfileName)
  }

  // endregion

  private fun sample(pct: Int, usb: Boolean = false) =
    TelemetrySample(tsMs = START, trigger = "TEST", capacityPct = pct, usbOnline = usb, batteryTempC = 30.0, elapsedRealtimeMs = HOUR, uptimeMs = HOUR)

  /** Drives the engine like a real phone: a wall clock, monotonic clocks and stored rows. */
  private class Phone(private val engine: BatteryCycleEngine = BatteryCycleEngine()) {
    var nowMs = START
    private var elapsedMs = HOUR
    private var uptimeMs = HOUR
    private var bootCount = 1
    private var state = EngineState()
    val sessions = sortedMapOf<Long, PlugSession>()
    val spikes = sortedMapOf<Long, HeatSpike>()

    val cycle: BatteryCycle
      get() = state.activeCycle!!

    fun advance(minutes: Int, asleepMinutes: Int = 0) {
      nowMs += minutes * MINUTE
      elapsedMs += minutes * MINUTE
      uptimeMs += (minutes - asleepMinutes) * MINUTE
    }

    fun reboot(offMinutes: Int, upMinutes: Int) {
      nowMs += (offMinutes + upMinutes) * MINUTE
      elapsedMs = upMinutes * MINUTE
      uptimeMs = upMinutes * MINUTE
      bootCount += 1
    }

    fun record(
      pct: Int,
      usb: Boolean = false,
      charging: Boolean = false,
      bypass: Boolean = false,
      screenOn: Boolean = false,
      batteryC: Double? = null,
      cpuC: Double? = null,
      throttling: Boolean = false,
      powerMw: Int? = null,
      chargeUah: Long? = null,
      app: String? = null,
      charger: String? = null,
      chargeLimit: Int? = null,
      screenOnDeltaMs: Long? = null,
      profileId: String? = null,
      profileName: String? = null,
      topProcesses: List<TopProcess> = emptyList(),
      trigger: SampleTrigger = SampleTrigger.ON_DEMAND,
    ): CheckpointResult {
      val result =
        engine.process(
          state,
          CheckpointInput(
            sample =
              TelemetrySample(
                tsMs = nowMs,
                trigger = trigger.name,
                capacityPct = pct,
                chargeUah = chargeUah,
                voltageMv = 4_000,
                powerMw = powerMw,
                batteryTempC = batteryC,
                cpuTempC = cpuC,
                isThrottling = throttling,
                screenOn = screenOn,
                usbOnline = usb,
                isCharging = charging,
                isBypass = bypass,
                elapsedRealtimeMs = elapsedMs,
                uptimeMs = uptimeMs,
                bootCount = bootCount,
                foregroundPackage = app,
                topProcesses = topProcesses,
              ),
            chargerType = charger,
            chargeFullUah = 5_000_000L,
            activeProfileId = profileId,
            activeProfileName = profileName,
            activeChargeLimitPct = chargeLimit,
            screenOnDeltaMs = screenOnDeltaMs,
          ),
        )
      state = result.state
      result.plugSessions.forEach { sessions[it.id] = it }
      result.heatSpikes.forEach { spikes[it.id] = it }
      return result
    }
  }

  private companion object {
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
    const val START = 1_700_000_000_000L
  }
}
