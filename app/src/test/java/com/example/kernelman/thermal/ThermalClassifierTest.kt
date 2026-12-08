package com.example.kernelman.thermal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalClassifierTest {
  @Test
  fun `qualcomm xiaomi peridot fixture filters pseudo and inactive sensors and computes summaries`() {
    val fixture =
      """
      TZ|thermal_zone0|pmxr2230-bcl-lvl0|0
      TZ|thermal_zone3|vbat|3737
      TZ|thermal_zone4|pm7550ba-ibat-lvl0|750
      TZ|thermal_zone10|cpuss-0|49300
      TZ|thermal_zone14|cpu-1-1-0|51700
      TZ|thermal_zone31|gpuss-0|44800
      TZ|thermal_zone36|ddr|48300
      TZ|thermal_zone44|socd|67
      TZ|thermal_zone48|cpu_therm|40617
      TZ|thermal_zone49|quiet_therm|38918
      TZ|thermal_zone53|wifi_therm|41312
      TZ|thermal_zone59|pmxr2230_tz|42971
      TZ|thermal_zone60|battery|34700
      TZ|thermal_zone61|usb|37000
      TZ|thermal_zone62|wireless|0
      TZ|thermal_zone63|sub1_modem_cfg|-273000
      PS|battery|349
      PS|usb|370
      PS|wireless|0
      CD|cooling_device33|cpu-cluster2|1|17
      CD|cooling_device37|panel0-backlight|255|255
      CD|cooling_device38|gpu|3|10
      CD|cooling_device41|battery|14|16
      """.trimIndent()

    val snapshot = ThermalApi.parseSnapshot(fixture, timestampMs = 1_000L)

    val byId = snapshot.sensors.associateBy { it.id }

    val bcl = byId.getValue("thermal_zone0")
    assertTrue(bcl.isPseudoSensor)
    assertTrue(bcl.isInactive)
    assertNull(bcl.celsius)

    val vbat = byId.getValue("thermal_zone3")
    assertTrue(vbat.isPseudoSensor)
    assertTrue(vbat.isInactive)
    assertNull(vbat.celsius)

    val ibat = byId.getValue("thermal_zone4")
    assertTrue(ibat.isPseudoSensor)
    assertTrue(ibat.isInactive)

    val socd = byId.getValue("thermal_zone44")
    assertTrue(socd.isPseudoSensor)
    assertTrue(socd.isInactive)

    val wirelessTz = byId.getValue("thermal_zone62")
    assertFalse(wirelessTz.isPseudoSensor)
    assertTrue(wirelessTz.isInactive)

    val wirelessPs = byId.getValue("power_supply/wireless")
    assertFalse(wirelessPs.isPseudoSensor)
    assertTrue(wirelessPs.isInactive)

    val modem = byId.getValue("thermal_zone63")
    assertFalse(modem.isPseudoSensor)
    assertTrue(modem.isInactive)
    assertEquals(-273.0, modem.celsius!!, 0.01)

    val visibleSensors = snapshot.sensors.filter { !it.isPseudoSensor && !it.isInactive }
    val visibleNames = visibleSensors.map { it.name }.toSet()
    assertFalse("pmxr2230-bcl-lvl0" in visibleNames)
    assertFalse("vbat" in visibleNames)
    assertFalse("pm7550ba-ibat-lvl0" in visibleNames)
    assertFalse("socd" in visibleNames)
    assertFalse("wireless" in visibleNames)
    assertFalse("sub1_modem_cfg" in visibleNames)

    assertEquals(51.7, snapshot.summary.cpu!!.celsius, 0.01)
    assertEquals("cpu-1-1-0", snapshot.summary.cpu.sensorName)
    assertEquals(50.5, snapshot.summary.cpu.averageCelsius!!, 0.01)

    assertEquals(44.8, snapshot.summary.gpu!!.celsius, 0.01)
    assertEquals("gpuss-0", snapshot.summary.gpu.sensorName)

    assertEquals(34.9, snapshot.summary.battery!!.celsius, 0.01)
    assertEquals("power_supply/battery", snapshot.summary.battery.sensorId)

    assertEquals(38.918, snapshot.summary.skinBoard!!.celsius, 0.001)
    assertEquals("quiet_therm", snapshot.summary.skinBoard.sensorName)

    val activeThrottling = ThermalClassifier.activeThrottlingDevices(snapshot.coolingDevices)
    assertEquals(listOf("cpu-cluster2", "gpu", "battery"), activeThrottling.map { it.type })
    assertEquals(listOf(1, 3, 14), activeThrottling.map { it.curState })
    assertEquals(listOf(17, 10, 16), activeThrottling.map { it.maxState })
  }

  @Test
  fun `tensor and exynos fixture classifies BIG MID LITTLE G3D TPU and thermals`() {
    val fixture =
      """
      TZ|thermal_zone0|BIG|64200
      TZ|thermal_zone1|MID|58100
      TZ|thermal_zone2|LITTLE|51400
      TZ|thermal_zone3|G3D|49500
      TZ|thermal_zone4|TPU|43000
      TZ|thermal_zone5|disp_therm|36500
      TZ|thermal_zone6|neutral_therm|35200
      TZ|thermal_zone7|battery|33100
      """.trimIndent()

    val snapshot = ThermalApi.parseSnapshot(fixture, timestampMs = 2_000L)
    val byName = snapshot.sensors.associateBy { it.name }

    assertEquals(ThermalCategory.CPU, byName.getValue("BIG").category)
    assertEquals(ThermalCategory.CPU, byName.getValue("MID").category)
    assertEquals(ThermalCategory.CPU, byName.getValue("LITTLE").category)
    assertEquals(ThermalCategory.GPU, byName.getValue("G3D").category)
    assertEquals(ThermalCategory.MEMORY_MODEM, byName.getValue("TPU").category)
    assertEquals(ThermalCategory.SKIN_BOARD, byName.getValue("disp_therm").category)
    assertEquals(ThermalCategory.SKIN_BOARD, byName.getValue("neutral_therm").category)
    assertEquals(ThermalCategory.BATTERY, byName.getValue("battery").category)

    assertEquals(64.2, snapshot.summary.cpu!!.celsius, 0.01)
    assertEquals(49.5, snapshot.summary.gpu!!.celsius, 0.01)
    assertEquals(33.1, snapshot.summary.battery!!.celsius, 0.01)
    assertEquals(35.2, snapshot.summary.skinBoard!!.celsius, 0.01)
  }

  @Test
  fun `mediatek fixture classifies mtktscpu soc_max gpu and battery`() {
    val fixture =
      """
      TZ|thermal_zone0|mtktscpu|61500
      TZ|thermal_zone1|soc_max|63000
      TZ|thermal_zone2|cpu_big|62800
      TZ|thermal_zone3|cpu_little|52000
      TZ|thermal_zone4|gpu|47600
      TZ|thermal_zone5|mtktsbattery|34200
      TZ|thermal_zone6|ap_ntc|38500
      """.trimIndent()

    val snapshot = ThermalApi.parseSnapshot(fixture, timestampMs = 3_000L)
    val byName = snapshot.sensors.associateBy { it.name }

    assertEquals(ThermalCategory.CPU, byName.getValue("mtktscpu").category)
    assertEquals(ThermalCategory.CPU, byName.getValue("soc_max").category)
    assertEquals(ThermalCategory.CPU, byName.getValue("cpu_big").category)
    assertEquals(ThermalCategory.CPU, byName.getValue("cpu_little").category)
    assertEquals(ThermalCategory.GPU, byName.getValue("gpu").category)
    assertEquals(ThermalCategory.BATTERY, byName.getValue("mtktsbattery").category)
    assertEquals(ThermalCategory.CPU, byName.getValue("ap_ntc").category)

    assertEquals(63.0, snapshot.summary.cpu!!.celsius, 0.01)
    assertEquals(47.6, snapshot.summary.gpu!!.celsius, 0.01)
    assertEquals(34.2, snapshot.summary.battery!!.celsius, 0.01)
  }

  @Test
  fun `live telemetry parses cpu delta, kgsl and devfreq gpu, ram, zram, and battery watts`() {
    val tick1 =
      """
      STAT|cpu  1000 0 500 8000 500 0 0 0 0 0
      STAT|cpu0 250 0 100 2000 100 0 0 0 0 0
      CPU|policy0|1804800|300000|2016000|schedutil|0 1 2 3
      CPU|policy7|2803200|806400|3014400|walt|7
      GPU|kgsl|580|950|42%
      MEM|MemTotal|12000000
      MEM|MemAvailable|4500000
      MEM|SwapTotal|4000000
      MEM|SwapFree|1000000
      ZRAM|3145728000 1048576000 1100000000 0 4096000000 100 0 0
      BAT|82|Discharging|3950000|-860000|345
      """.trimIndent()

    val tick2 =
      """
      STAT|cpu  1300 0 700 8400 600 0 0 0 0 0
      GPU|devfreq|650000000|900000000|
      BAT|83|Charging|4350000|6550|360
      """.trimIndent()

    val snap1 = ThermalApi.parseSnapshot(tick1, timestampMs = 1_000L)
    val snap2 = ThermalApi.parseSnapshot(tick2, timestampMs = 2_000L)

    assertNull(ThermalClassifier.computeCpuUsagePercent(null, snap1.cpuTotalCounters))
    val cpuUsage = ThermalClassifier.computeCpuUsagePercent(snap1.cpuTotalCounters, snap2.cpuTotalCounters)
    assertNotNull(cpuUsage)
    // delta total = (1300+700+8400+600) - (1000+500+8000+500) = 11000 - 10000 = 1000
    // delta idle = (8400+600) - (8000+500) = 9000 - 8500 = 500 -> busy = 500 -> 50%
    assertEquals(50.0f, cpuUsage!!, 0.01f)

    assertEquals(2, snap1.cpuClusters.size)
    assertEquals("policy0", snap1.cpuClusters[0].policyName)
    assertEquals(1_804_800L, snap1.cpuClusters[0].curFreqKhz)
    assertEquals("schedutil", snap1.cpuClusters[0].governor)

    assertEquals(580.0, snap1.gpu!!.curFreqMhz!!, 0.01)
    assertEquals(950.0, snap1.gpu.maxFreqMhz!!, 0.01)
    assertEquals(42.0f, snap1.gpu.busyPercent!!, 0.01f)

    assertEquals(650.0, snap2.gpu!!.curFreqMhz!!, 0.01)
    assertEquals(900.0, snap2.gpu.maxFreqMhz!!, 0.01)

    assertEquals(7_500_000L, snap1.memory!!.usedKb)
    assertEquals(62.5f, snap1.memory.usedPercent!!, 0.01f)
    assertEquals(3.0, snap1.zram!!.compressionRatio!!, 0.01)

    // 3.95 V * 0.86 A discharging => -3.397 W
    assertEquals(82, snap1.battery!!.capacityPercent)
    assertEquals(-3.397, snap1.battery.powerWatts!!, 0.01)
    assertEquals(34.5, snap1.battery.tempCelsius!!, 0.01)

    // 4.35 V * 6.55 A (mA quirky kernel branch < 20_000) charging => +28.4925 W
    assertEquals(28.4925, snap2.battery!!.powerWatts!!, 0.01)
  }

  @Test
  fun `unit normalization handles fallback scales and plausibility bounds`() {
    assertEquals(49.3, ThermalClassifier.normalizeTemperature(49_300L, ThermalSource.THERMAL_ZONE, false)!!, 0.01)
    assertEquals(35.6, ThermalClassifier.normalizeTemperature(356L, ThermalSource.THERMAL_ZONE, false)!!, 0.01)
    assertEquals(42.0, ThermalClassifier.normalizeTemperature(42L, ThermalSource.THERMAL_ZONE, false)!!, 0.01)
    assertEquals(34.9, ThermalClassifier.normalizeTemperature(349L, ThermalSource.POWER_SUPPLY, false)!!, 0.01)
    assertNull(ThermalClassifier.normalizeTemperature(3737L, ThermalSource.THERMAL_ZONE, true))

    assertTrue(ThermalClassifier.isInactiveReading(0.0, 0L, false))
    assertTrue(ThermalClassifier.isInactiveReading(-273.0, -273_000L, false))
    assertTrue(ThermalClassifier.isInactiveReading(150.0, 150_000L, false))
    assertFalse(ThermalClassifier.isInactiveReading(38.5, 38_500L, false))
  }

  @Test
  fun `overlay preferences encode and decode handles defaults, unknowns, and round trip`() {
    assertEquals(DefaultOverlayItems, decodeOverlayItems(null))
    assertEquals(DefaultOverlayItems, decodeOverlayItems("   "))
    assertEquals(DefaultOverlayItems, decodeOverlayItems("UNKNOWN_1,UNKNOWN_2"))

    val custom =
      listOf(
        OverlayMetricItem.CPU_LOAD,
        OverlayMetricItem.GPU_CLOCK,
        OverlayMetricItem.RAM_USAGE,
        OverlayMetricItem.BATTERY_PERCENT,
      )
    val encoded = encodeOverlayItems(custom + OverlayMetricItem.CPU_LOAD)
    assertEquals("CPU_LOAD,GPU_CLOCK,RAM_USAGE,BATTERY_PERCENT", encoded)
    assertEquals(custom, decodeOverlayItems(encoded))
    assertEquals(
      listOf(OverlayMetricItem.CPU_TEMP, OverlayMetricItem.RAM_USAGE),
      decodeOverlayItems("CPU_TEMP, BOGUS, RAM_USAGE"),
    )

    val defaults = OverlayPreferences()
    assertEquals(DefaultOverlayItems, defaults.selectedItems)
    assertEquals(DefaultOverlayTextSizeSp, defaults.textSizeSp, 0.01f)
    assertEquals(MinOverlayTextSizeSp, clampOverlayTextSizeSp(2f), 0.01f)
    assertEquals(MaxOverlayTextSizeSp, clampOverlayTextSizeSp(40f), 0.01f)
    assertEquals(14f, clampOverlayTextSizeSp(14f), 0.01f)
  }
}
