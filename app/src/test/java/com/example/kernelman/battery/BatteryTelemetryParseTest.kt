package com.example.kernelman.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTelemetryParseTest {
  private val fixture =
    """
    BATT|capacity|54
    BATT|status|Charging
    BATT|charge_counter|2302000
    BATT|charge_full|4433000
    BATT|charge_full_design|5000000
    BATT|cycle_count|719
    BATT|voltage_now|4081000
    BATT|current_now|-2925000
    BATT|temp|335
    BATT|constant_charge_current|6000000
    BATT|usb_online|1
    BATT|real_type|PD_PPS
    BATT|usb_type|USB_PD
    TZ|thermal_zone0|pmxr2230-bcl-lvl0|0
    TZ|thermal_zone3|vbat|4135
    TZ|thermal_zone10|cpuss-0|45700
    TZ|thermal_zone14|cpu-1-1-1|52900
    TZ|thermal_zone31|gpuss-0|39200
    TZ|thermal_zone49|quiet_therm|34823
    TZ|thermal_zone60|battery|33700
    TZ|thermal_zone62|wireless|0
    CD|cooling_device32|cpu-cluster2|1|17
    CD|cooling_device37|panel0-backlight|255|255
    CD|cooling_device38|gpu|3|10
    CD|cooling_device41|battery|14|16
    FG|  ResumedActivity: ActivityRecord{9830688 u0 com.example.reader/.ui.MainActivity t75315}
    """.trimIndent()

  @Test
  fun `parses battery sysfs values`() {
    val reading = BatteryTelemetryApi.parseFast(fixture)
    assertEquals(54, reading.capacityPct)
    assertEquals("Charging", reading.status)
    assertEquals(2_302_000L, reading.chargeUah)
    assertEquals(4_433_000L, reading.chargeFullUah)
    assertEquals(5_000_000L, reading.chargeFullDesignUah)
    assertEquals(719, reading.hardwareCycleCount)
    assertEquals(4_081, reading.voltageMv)
    assertEquals(-2_925_000L, reading.currentRaw)
    assertEquals(33.5, reading.batteryTempC!!, 0.0)
    assertEquals(6_000_000L, reading.fccUa)
    assertEquals(true, reading.usbOnline)
    assertEquals("PD_PPS", reading.chargerType)
    assertEquals("com.example.reader", reading.foregroundPackage)
  }

  @Test
  fun `summarises temperatures through the shared classifier`() {
    val thermal = BatteryTelemetryApi.parseFast(fixture).thermal
    assertEquals(52.9, thermal.summary.cpu!!.celsius, 0.001)
    assertEquals(49.3, thermal.summary.cpu.averageCelsius!!, 0.001)
    assertEquals(34.823, thermal.summary.skinBoard!!.celsius, 0.001)
  }

  @Test
  fun `missing nodes are tolerated`() {
    val reading = BatteryTelemetryApi.parseFast("BATT|capacity|80\nBATT|usb_online|0\nBATT|wireless_online|1\nBATT|usb_type|Unknown\nFG|")
    assertEquals(80, reading.capacityPct)
    assertNull(reading.voltageMv)
    assertNull(reading.fccUa)
    assertNull(reading.chargerType)
    assertNull(reading.foregroundPackage)
    assertEquals(false, reading.usbOnline)
    assertTrue(reading.otherSupplyOnline)
    assertNull(reading.thermal.summary.cpu)
  }

  @Test
  fun `caches only useful thermal nodes and rereads them in the same format`() {
    val paths = BatteryTelemetryApi.resolveThermalPaths(BatteryTelemetryApi.parseFast(fixture).thermal)!!
    assertEquals(setOf("thermal_zone10", "thermal_zone14", "thermal_zone49", "thermal_zone60"), paths.zones.keys)
    assertEquals(setOf("cooling_device32", "cooling_device38"), paths.coolingDevices.keys)

    val command = BatteryTelemetryApi.fastCommand(paths, includeForeground = false)
    assertTrue(command.contains("/sys/class/thermal/thermal_zone14/temp"))
    assertTrue(command.contains("'TZ|thermal_zone14|cpu-1-1-1|'"))
    assertFalse("no scan of every zone once resolved", command.contains("thermal_zone*"))
    assertFalse("`r` is a history alias in Android's shell", Regex("(^|[;\\s])r[ (]").containsMatchIn(command))
    assertFalse("no activity dump with the screen off", command.contains("dumpsys"))
    assertNull(BatteryTelemetryApi.resolveThermalPaths(BatteryTelemetryApi.parseFast("").thermal))
  }

  @Test
  fun `mild caps on a cool phone are not thermal throttling`() {
    val cool = BatteryTelemetryApi.parseFast(fixture)
    assertFalse(BatteryTelemetryApi.isThermallyThrottling(cool.thermal, cool.batteryTempC))
    assertTrue(BatteryTelemetryApi.isThermallyThrottling(cool.thermal, batteryTempC = 42.0))
    val unthrottled = BatteryTelemetryApi.parseFast("TZ|thermal_zone1|cpu-0|85000\nCD|cooling_device1|cpu-cluster0|0|5\nCD|cooling_device2|battery|5|16")
    assertFalse(BatteryTelemetryApi.isThermallyThrottling(unthrottled.thermal, batteryTempC = 42.0))
  }

  @Test
  fun `reads the charge limit only while limit mode is on`() {
    fun limit(mode: String) = BatteryTelemetryApi.parseFast("BATT|bypass_MODE|$mode\nBATT|bypass_CHARGE_LIMIT|60").chargeLimitPct
    assertEquals(60, limit("limit"))
    assertNull(limit("off"))
    assertNull(limit("on"))
    assertNull(BatteryTelemetryApi.parseFast("BATT|capacity|50").chargeLimitPct)
  }

  @Test
  fun `detects bypass from the charge current cap`() {
    assertTrue(BatteryTelemetryApi.isBypassing(usbOnline = true, fccUa = 0L))
    assertTrue(BatteryTelemetryApi.isBypassing(usbOnline = true, fccUa = 500_000L))
    assertFalse(BatteryTelemetryApi.isBypassing(usbOnline = true, fccUa = 500_001L))
    assertFalse(BatteryTelemetryApi.isBypassing(usbOnline = false, fccUa = 0L))
    assertFalse(BatteryTelemetryApi.isBypassing(usbOnline = true, fccUa = null))
  }

  @Test
  fun `normalises current units without inventing amps`() {
    fun ma(raw: Long, known: Boolean, flowing: Boolean) = BatteryTelemetryApi.normalizeCurrentMa(raw, knownMicroamps = known, currentMustFlow = flowing)
    assertEquals(2_925, ma(-2_925_000L, known = false, flowing = true))
    assertEquals("a milliamp driver", 850, ma(-850L, known = false, flowing = true))
    assertEquals("a tiny bypass current is not 10 A", 10, ma(10_000L, known = false, flowing = false))
    assertEquals(12, ma(12_000L, known = true, flowing = true))
  }

  @Test
  fun `parses proc stat with awkward process names`() {
    val stat = BatteryTelemetryApi.parseProcStat("812 (Web (Content) 1) S 1 0 0 0 -1 4194560 54031 69809137 2665 325000 2018 3304 334846 296564 20 0 3 0 9000 11337617408 1560")!!
    assertEquals(812, stat.pid)
    assertEquals("Web (Content) 1", stat.comm)
    assertEquals(5_322L, stat.cpuTicks)
    assertEquals(9_000L, stat.startTicks)
    assertNull(BatteryTelemetryApi.parseProcStat("cat: /proc/999/stat: No such file"))
  }

  @Test
  fun `computes top processes between two snapshots`() {
    fun snapshot(vararg rows: Triple<Int, Long, Long>) =
      BatteryTelemetryApi.parseProcStats(
        rows.joinToString("\n") { (pid, ticks, start) ->
          "PU|10${pid}|/proc/$pid\nPS|$pid (proc$pid) S 1 0 0 0 -1 0 0 0 0 0 $ticks 0 0 0 20 0 3 0 $start 0 0"
        },
      )
    val before = snapshot(Triple(1, 1_000L, 5L), Triple(2, 9_000L, 5L), Triple(3, 100L, 5L))
    val after = snapshot(Triple(1, 1_600L, 5L), Triple(2, 50L, 777L), Triple(3, 100L, 5L))

    val top = BatteryTelemetryApi.topProcessesBetween(before, after, elapsedMs = 60_000L).sortedByDescending(TopProcess::cpuMs)

    assertEquals(listOf(1, 2), top.map(TopProcess::pid))
    assertEquals(6_000L, top[0].cpuMs)
    assertEquals(10.0, top[0].cpuPct!!, 0.001)
    assertEquals(101, top[0].uid)
    assertEquals("a reused pid starts from zero", 500L, top[1].cpuMs)
    assertTrue("the first snapshot has nothing to compare with", BatteryTelemetryApi.topProcessesBetween(emptyMap(), after, 60_000L).isEmpty())
  }

  @Test
  fun `parses clock limits and the powerhal floor`() {
    val boosted =
      BatteryTelemetryApi.parseFast(
        """
        BATT|capacity|54
        BATT|msm_min_freq|0:1843200 1:1843200 2:1843200 3:1286400 4:1286400 5:1286400 6:1286400 7:1651200
        FREQ|policy0|1843200|2016000
        FREQ|policy3|1286400|
        FREQ|policy7|bad|2918400
        FREQ|
        """.trimIndent(),
      )
    assertEquals(mapOf("policy0" to 1_843_200L, "policy3" to 1_286_400L), boosted.cpuMinFreqsKhz)
    assertEquals(mapOf("policy0" to 2_016_000L, "policy7" to 2_918_400L), boosted.cpuMaxFreqsKhz)
    assertEquals(1_843_200L, BatteryTelemetryApi.boostFloorKhz(boosted.powerHalMinBoost!!))

    val idle = BatteryTelemetryApi.parseFast("BATT|msm_min_freq|0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0")
    assertNull("a floor of zero is no boost", idle.powerHalMinBoost)
    assertTrue(idle.cpuMinFreqsKhz.isEmpty())
    assertNull(BatteryTelemetryApi.parseFast(fixture).powerHalMinBoost)
  }

  @Test
  fun `parses time in state into milliseconds per clock`() {
    val times =
      BatteryTelemetryApi.parseTimeInState("WS|1|1|x\nTIS|policy0|364800|17376040\nTIS|policy0|441600|0\nTIS|policy7|480000|5\nTIS|policy7|freq|x\nTIS|\nPS|1 (init) S")
    assertEquals(mapOf("policy0" to mapOf(364_800L to 173_760_400L, 441_600L to 0L), "policy7" to mapOf(480_000L to 50L)), times)
  }

  @Test
  fun `merges wakeup sources that share a name`() {
    val sources = BatteryTelemetryApi.parseWakeupSources("WS|12945825|1486|qcom_rx_wakelock\nWS|100|2|epoll|odd\nWS|175|1|qcom_rx_wakelock\nWS|x|1|bad\nPS|1 (init) S")
    assertEquals(mapOf("qcom_rx_wakelock" to CountedDuration(12_946_000L, 1_487), "epoll|odd" to CountedDuration(100L, 2)), sources)
  }
}
