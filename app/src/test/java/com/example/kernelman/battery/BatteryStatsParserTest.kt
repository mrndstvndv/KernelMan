package com.example.kernelman.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryStatsParserTest {
  // Line shapes taken from a real Android 16 dump; packages and numbers are made up.
  private val checkin =
    """
    9,0,i,vers,36,216,BP4A.000000.001,BP4A.000000.001
    9,0,i,uid,1000,com.android.settings
    9,0,i,uid,1000,android
    9,0,i,uid,10215,com.google.android.gms
    9,0,i,uid,10260,com.example.video
    9,0,l,bt,1,68241607,44569396,78919230,54611869,1798188452513,34946700,11274492,4433,4433000,4433000,0
    9,0,l,kwl,"888000.qcom,qup_uart",285868,219,-1,-1
    9,0,l,kwl,"idle_lock",0,0,-1,-1
    9,0,l,wr,"Abort: Pending Wakeup Sources: qcom_rx_wakelock",2559002,258
    9,0,l,wr,"Abort: Pending Wakeup Sources: a b",0,0
    9,0,l,cpu,609507,7634371,0
    9,0,l,pr,"kworker/u16:28-ufs_clkscaling_0",0,490,0,0,0,0
    9,0,l,pr,"kworker/6:2H-kblockd",0,6090,0,0,0,0
    9,0,l,pwi,scrn,120.5,1,0,0
    9,0,l,pwi,???,0,0,0,0
    9,10260,l,pwi,uid,212.5,0,150.0,3.0
    9,10260,l,cpu,3000000,597926,0
    9,10260,l,ctf,A,3,1000,2000,3000,100,200,300
    9,10260,l,st,3600000,60000,1000,120000,0,0,68000000
    9,10260,l,fg,3500000,12
    9,10260,l,nt,824,176,264610,4564,9,0,3466,40,38285504,7,0,0,0,0,24,76,1000,500,0,0,0,0
    9,10215,l,awl,72953,1323
    9,10215,l,wl,*job*r/com.google.android.gms/.Sync,0,f,0,0,0,0,65000,p,12,0,696,814,814,bp,12,0,696,814,0,w,0,0,0,0
    9,10215,l,wl,GmsNoise,22575,f,1,-1,-1,-1,15,p,2,0,0,0,0,bp,0,0,0,0,0,w,0,0,0,0
    9,10215,l,wua,*walarm*:com.google.android.gms.nearby,40
    9,10215,l,wua,*walarm*:HEARTBEAT,2
    9,10215,l,jb,"com.google.android.gms/.jobs,Primary",1072,52,1072,52
    9,10215,l,sy,"com.google.android.gms.fitness/com.google",61,2,10,1
    9,10215,l,cpu,5000,1000,0
    9,10215,u,cpu,999999,999999,0
    garbage line
    9,abc,l,cpu,1,1,0
    """.trimIndent()

  @Test
  fun `parses per uid counters from checkin output`() {
    val stats = BatteryStatsParser.parse(checkin, bootCount = 7)

    assertEquals(68_241_607L, stats.batteryRealtimeMs)
    assertEquals(1_798_188_452_513L, stats.startClockMs)
    assertEquals(7, stats.bootCount)

    val video = stats.uids.getValue(10260)
    assertEquals(212.5, video.powerMah, 0.001)
    assertEquals(150.0, video.screenPowerMah, 0.001)
    assertEquals(3_597_926L, video.cpuMs)
    assertEquals("second half of the frequency list is screen-off time", 600L, video.screenOffCpuMs)
    assertNull(video.bgStateCpuMs)
    assertEquals(3_600_000L, video.topMs)
    assertEquals(181_000L, video.bgTimeMs)
    assertEquals(1_000L, video.mobileBytes)
    assertEquals(269_174L, video.wifiBytes)
    assertEquals(1_600L, video.backgroundBytes)

    val gms = stats.uids.getValue(10215)
    assertEquals("only the since-reset section counts", 6_000L, gms.cpuMs)
    assertEquals(72_953L, gms.wakelockMs)
    assertEquals(CountedDuration(65_000L, 12), gms.wakelocks.getValue("*job*r/com.google.android.gms/.Sync"))
    assertFalse("sub-second wakelocks are noise", "GmsNoise" in gms.wakelocks)
    assertEquals(42, gms.alarmWakeups)
    assertEquals(1_133L, gms.jobMs)
  }

  @Test
  fun `parses kernel wakelocks wakeup reasons and quoted names containing commas`() {
    val stats = BatteryStatsParser.parse(checkin)

    assertEquals(mapOf("888000.qcom,qup_uart" to CountedDuration(285_868L, 219)), stats.kernelWakelocks)
    assertEquals(CountedDuration(2_559_002L, 258), stats.wakeupReasons.getValue("Abort: Pending Wakeup Sources: qcom_rx_wakelock"))
    assertEquals(1, stats.wakeupReasons.size)
    assertEquals("kworker instances are grouped", listOf(ProcessStats(0, "kworker", 6_580L)), stats.processes)
    assertEquals("the shortest package names a shared uid, for uids with activity", mapOf(10215 to "com.google.android.gms", 10260 to "com.example.video"), stats.packages)
  }

  @Test
  fun `uses per state cpu times when the platform reports them`() {
    val stats =
      BatteryStatsParser.parse(
        """
        9,10001,l,cpu,900,100,0
        9,10001,l,ctf,A,2,400,600,0,0
        9,10001,l,ctf,T,2,300,300,0,0
        9,10001,l,ctf,B,2,100,200,0,0
        9,10001,l,ctf,FS,2,50,50,0,0
        """.trimIndent(),
      )
    assertEquals(400L, stats.uids.getValue(10001).bgStateCpuMs)
  }

  @Test
  fun `empty and malformed output is harmless`() {
    assertEquals(StatsSnapshot(), BatteryStatsParser.parse(""))
    assertFalse(BatteryStatsParser.parse("Permission Denial: can't dump BatteryStats").hasBatteryStats)
  }

  @Test
  fun `delta counts growth since the baseline only`() {
    val before = snapshot(realtimeMs = 1_000L, cpuMs = 500L, wakeups = 5, kwlMs = 2_000L)
    val after = snapshot(realtimeMs = 9_000L, cpuMs = 1_700L, wakeups = 9, kwlMs = 2_500L)

    val delta = BatteryStatsParser.delta(before, after)

    assertEquals(8_000L, delta.batteryRealtimeMs)
    assertEquals(1_200L, delta.uids.getValue(APP).cpuMs)
    assertEquals(4, delta.uids.getValue(APP).alarmWakeups)
    assertEquals(500L, delta.kernelWakelocks.getValue("kwl").ms)
  }

  @Test
  fun `delta is never negative even across an unnoticed reset`() {
    val delta = BatteryStatsParser.delta(snapshot(9_000L, 5_000L, 50, 9_000L), snapshot(10L, 20L, 1, 5L))
    assertEquals(0L, delta.batteryRealtimeMs)
    assertTrue(delta.uids.isEmpty())
    assertTrue(delta.kernelWakelocks.isEmpty())
  }

  @Test
  fun `counter reset folds progress into the running total`() {
    var anchor = StatsAnchor(snapshot(1_000L, 500L, 5, 2_000L))
    anchor = anchor.advance(snapshot(5_000L, 1_500L, 15, 3_000L))
    assertEquals(1_000L, anchor.total().uids.getValue(APP).cpuMs)

    // Android resets its counters, then keeps counting from zero.
    anchor = anchor.advance(snapshot(100L, 40L, 1, 10L, startClockMs = CLOCK + 5_000_000L))
    assertEquals(1_040L, anchor.total().uids.getValue(APP).cpuMs)
    assertEquals(11, anchor.total().uids.getValue(APP).alarmWakeups)
    assertEquals(1_010L, anchor.total().kernelWakelocks.getValue("kwl").ms)

    anchor = anchor.advance(snapshot(900L, 140L, 3, 60L, startClockMs = CLOCK + 5_000_000L))
    assertEquals(1_140L, anchor.total().uids.getValue(APP).cpuMs)
  }

  @Test
  fun `reset is noticed even when the new counters already passed the old ones`() {
    val before = snapshot(realtimeMs = 1_000L, cpuMs = 100L)
    val after = snapshot(realtimeMs = 50_000L, cpuMs = 900L, startClockMs = CLOCK + 600_000L)
    assertTrue(BatteryStatsParser.isBatteryStatsReset(before, after))
    assertFalse(BatteryStatsParser.isBatteryStatsReset(before, after.copy(startClockMs = CLOCK + 1_000L)))
  }

  @Test
  fun `reboot restarts wakeup sources while batterystats carries on`() {
    fun at(boot: Int, sourceMs: Long, cpuMs: Long, realtimeMs: Long) =
      snapshot(realtimeMs, cpuMs).copy(bootCount = boot, wakeupSources = mapOf("rx" to CountedDuration(sourceMs, 1)))

    var anchor = StatsAnchor(at(boot = 1, sourceMs = 10_000L, cpuMs = 100L, realtimeMs = 1_000L))
    anchor = anchor.advance(at(boot = 1, sourceMs = 16_000L, cpuMs = 300L, realtimeMs = 2_000L))
    anchor = anchor.advance(at(boot = 2, sourceMs = 500L, cpuMs = 450L, realtimeMs = 3_000L))

    assertEquals(6_500L, anchor.total().wakeupSources.getValue("rx").ms)
    assertEquals(350L, anchor.total().uids.getValue(APP).cpuMs)
  }

  @Test
  fun `clock times survive reboots and android's own resets`() {
    var anchor = StatsAnchor(clocks(slowMs = 1_000L, fastMs = 100L))
    anchor = anchor.advance(clocks(slowMs = 5_000L, fastMs = 300L))
    assertEquals(mapOf(300L to 4_000L, 900L to 200L), anchor.total().cpuTimeInState.getValue("policy0"))

    // Batterystats restarts, cpufreq doesn't.
    anchor = anchor.advance(clocks(slowMs = 6_000L, fastMs = 300L).copy(batteryRealtimeMs = 1L))
    assertEquals(mapOf(300L to 5_000L, 900L to 200L), anchor.total().cpuTimeInState.getValue("policy0"))

    // A reboot restarts cpufreq.
    anchor = anchor.advance(clocks(slowMs = 50L, fastMs = 20L, boot = 2))
    assertEquals(mapOf(300L to 5_050L, 900L to 220L), anchor.total().cpuTimeInState.getValue("policy0"))
    anchor = anchor.advance(clocks(slowMs = 150L, fastMs = 20L, boot = 2))
    assertEquals(mapOf(300L to 5_150L, 900L to 220L), anchor.total().cpuTimeInState.getValue("policy0"))

    // Someone writes to cpufreq's reset node.
    anchor = anchor.advance(clocks(slowMs = 10L, fastMs = 0L, boot = 2))
    assertEquals(mapOf(300L to 5_160L, 900L to 220L), anchor.total().cpuTimeInState.getValue("policy0"))

    // A failed read changes nothing.
    anchor = anchor.advance(snapshot(9_000L, 100L).copy(bootCount = 2))
    assertEquals(mapOf(300L to 5_160L, 900L to 220L), anchor.total().cpuTimeInState.getValue("policy0"))
  }

  @Test
  fun `a cycle begun before clocks were recorded does not inherit the time since boot`() {
    var anchor = StatsAnchor(snapshot(1_000L, 100L))
    anchor = anchor.advance(clocks(slowMs = 90_000_000L, fastMs = 5_000L))
    assertEquals(0L, anchor.total().cpuTimeInState.getValue("policy0").values.sum())
    anchor = anchor.advance(clocks(slowMs = 90_000_700L, fastMs = 5_300L))
    assertEquals(mapOf(300L to 700L, 900L to 300L), anchor.total().cpuTimeInState.getValue("policy0"))
    assertEquals("other counters still cover the whole cycle", 0L, anchor.baseline.cpuTimeInState.getValue("policy0").getValue(300L) - 90_000_000L)
  }

  @Test
  fun `clock times are condensed per cluster`() {
    val clocks = (1L..8L).associate { it * 300_000L to if (it == 1L) 600L else if (it == 8L) 300L else if (it == 7L) 100L else 0L }
    fun sample(minKhz: Long, screenOn: Boolean = true) =
      TelemetrySample(tsMs = 0L, trigger = "TEST", screenOn = screenOn, elapsedRealtimeMs = 0L, uptimeMs = 0L, cpuMinFreqsKhz = mapOf("policy7" to minKhz))
    val samples = listOf(sample(600_000L), sample(300_000L), sample(300_000L), sample(300_000L), sample(1_800_000L, screenOn = false))

    val rows = CpuResidencyCalculator.build(mapOf("policy7" to clocks, "policy0" to mapOf(300_000L to 5L), "policy3" to mapOf(300_000L to 0L)), samples)

    assertEquals("unused clusters are left out", listOf("policy0", "policy7"), rows.map(ClusterFreqResidency::policyName))
    val prime = rows.last()
    assertEquals(1_000L, prime.totalMs)
    assertEquals(300_000L, prime.lowestFreqKhz)
    assertEquals(40.0, prime.highBandPct, 0.001)
    assertEquals(1_110.0, prime.avgFreqMhz, 0.001)
    assertEquals(25.0, prime.minPinnedPct!!, 0.001)
    assertEquals(listOf(FreqShare(300_000L, 60.0), FreqShare(2_400_000L, 30.0), FreqShare(2_100_000L, 10.0)), prime.topFrequencies)
    assertNull("no readings, no claim", rows.first().minPinnedPct)
  }

  @Test
  fun `a failed dump keeps the previous totals`() {
    var anchor = StatsAnchor(snapshot(1_000L, 100L))
    anchor = anchor.advance(snapshot(2_000L, 400L))
    anchor = anchor.advance(StatsSnapshot(bootCount = 1))
    assertEquals(300L, anchor.total().uids.getValue(APP).cpuMs)
    anchor = anchor.advance(snapshot(3_000L, 500L))
    assertEquals(400L, anchor.total().uids.getValue(APP).cpuMs)
  }

  @Test
  fun `falls back to cpu time when the rom reports no per app power`() {
    val total =
      StatsSnapshot(
        batteryRealtimeMs = 1L,
        packages = mapOf(10001 to "com.example.busy", 10002 to "com.example.calm"),
        uids =
          mapOf(
            10001 to UidStats(powerMah = 0.001, cpuMs = 3_600_000L, screenOffCpuMs = 900_000L, topMs = 5_000_000L),
            10002 to UidStats(cpuMs = 360_000L),
          ),
      )
    val cycle = BatteryCycle(id = 1L, startedAtMs = 0L, chargeFullUah = 5_000_000L, dischargePctTotal = 50.0)

    val usage = AppUsageCalculator.build(cycle, total, labels = mapOf("com.example.busy" to "Busy"))

    assertEquals(listOf(10001, 10002), usage.map(AppPowerUsage::uid))
    val busy = usage.first()
    assertEquals("Busy", busy.name)
    assertEquals(200.0, busy.estimatedMah, 0.01)
    assertEquals(8.0, busy.drainSharePct, 0.01)
    assertEquals(900_000L, busy.bgCpuMs)
    assertEquals("an app never opened only ran in the background", 1.0, usage.last().backgroundFraction, 0.0)
  }

  @Test
  fun `cpu based estimates never claim more than the battery lost`() {
    val total = StatsSnapshot(batteryRealtimeMs = 1L, uids = (10001..10010).associateWith { UidStats(cpuMs = 36_000_000L) })
    val estimates = AppUsageCalculator.estimateMah(total, dischargedMah = 1_000.0)
    assertEquals(600.0, estimates.values.sum(), 0.01)
  }

  @Test
  fun `android power estimates are used when credible`() {
    val total = StatsSnapshot(uids = mapOf(10001 to UidStats(powerMah = 300.0, cpuMs = 1L), 10002 to UidStats(powerMah = 50.0, cpuMs = 90_000_000L)))
    assertEquals(mapOf(10001 to 300.0, 10002 to 50.0), AppUsageCalculator.estimateMah(total, dischargedMah = 1_000.0))
  }

  @Test
  fun `kernelRows ignores zero-wakeup screen-on wakeup sources`() {
    val total =
      StatsSnapshot(
        wakeupSources =
          mapOf(
            "a600000.ssusb" to CountedDuration(ms = 7_000_000L, count = 0),
            "qcom_rx_wakelock" to CountedDuration(ms = 60_000L, count = 26),
          ),
      )
    val rows = AppUsageCalculator.kernelRows(cycleId = 1L, total = total)
    assertEquals(listOf("qcom_rx_wakelock"), rows.map(KernelWakelockDelta::name))
  }

  private fun clocks(slowMs: Long, fastMs: Long, boot: Int = 1) =
    snapshot(realtimeMs = 5_000L, cpuMs = 100L).copy(bootCount = boot, cpuTimeInState = mapOf("policy0" to mapOf(300L to slowMs, 900L to fastMs)))

  private fun snapshot(
    realtimeMs: Long,
    cpuMs: Long,
    wakeups: Int = 0,
    kwlMs: Long = 0L,
    startClockMs: Long = CLOCK,
  ) = StatsSnapshot(
    startClockMs = startClockMs,
    batteryRealtimeMs = realtimeMs,
    bootCount = 1,
    uids = mapOf(APP to UidStats(cpuMs = cpuMs, alarmWakeups = wakeups)),
    kernelWakelocks = mapOf("kwl" to CountedDuration(kwlMs, 1)),
  )

  private companion object {
    const val APP = 10_123
    const val CLOCK = 1_700_000_000_000L
  }
}
