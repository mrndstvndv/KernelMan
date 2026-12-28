package com.example.kernelman.thermal

import com.example.kernelman.ui.screen.RefreshInterval
import com.example.kernelman.ui.screen.ThermalUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalOverlayPresentationTest {
  private fun sampleSnapshot(
    cpuCelsius: Double = 51.7,
    gpuCelsius: Double = 44.8,
    batteryCelsius: Double = 34.9,
    boardCelsius: Double = 38.9,
    gpuBusyPercent: Float = 42f,
    gpuClockMhz: Double = 580.0,
    ramUsedKb: Long = 7_500_000L,
    ramTotalKb: Long = 12_000_000L,
    batteryCapacity: Int = 82,
    batteryWatts: Double = -3.4,
    usbOnline: Boolean = false,
    constantChargeCurrentUa: Long? = 6_000_000L,
    rawCurrentUa: Long? = -860_000L,
    timestampMs: Long = 1_000L,
  ): ThermalSnapshot =
    ThermalSnapshot(
      summary =
        ThermalSummary(
          cpu = ThermalSummaryItem(cpuCelsius, "cpu-1-1-0", "thermal_zone14"),
          gpu = ThermalSummaryItem(gpuCelsius, "gpuss-0", "thermal_zone31"),
          battery = ThermalSummaryItem(batteryCelsius, "battery", "power_supply/battery"),
          skinBoard = ThermalSummaryItem(boardCelsius, "quiet_therm", "thermal_zone49"),
        ),
      gpu = GpuLiveStat("kgsl", curFreqMhz = gpuClockMhz, maxFreqMhz = 950.0, busyPercent = gpuBusyPercent),
      memory =
        MemoryLiveStat(
          totalKb = ramTotalKb,
          availableKb = ramTotalKb - ramUsedKb,
          swapTotalKb = 0L,
          swapFreeKb = 0L,
        ),
      battery =
        BatteryLiveStat(
          capacityPercent = batteryCapacity,
          status = if (usbOnline) "Charging" else "Discharging",
          voltageVolts = 4.0,
          currentAmps = rawCurrentUa?.let { it / 1_000_000.0 },
          powerWatts = batteryWatts,
          tempCelsius = batteryCelsius,
          usbOnline = usbOnline,
          constantChargeCurrentUa = constantChargeCurrentUa,
          rawCurrentUa = rawCurrentUa,
        ),
      timestampMs = timestampMs,
    )

  @Test
  fun `buildOverlayRenderModel formats status states and all metric items`() {
    assertEquals(
      OverlayRenderModel.Status("Reading temps…"),
      buildOverlayRenderModel(OverlayUiState(snapshot = null, errorSummary = null)),
    )
    assertEquals(
      OverlayRenderModel.Status("Root unavailable"),
      buildOverlayRenderModel(OverlayUiState(snapshot = null, errorSummary = "Root unavailable")),
    )
    assertEquals(
      OverlayRenderModel.Status("No active sensors"),
      buildOverlayRenderModel(OverlayUiState(snapshot = ThermalSnapshot(), selectedItems = listOf(OverlayMetricItem.CPU_TEMP))),
    )

    val allModel =
      buildOverlayRenderModel(
        OverlayUiState(
          snapshot = sampleSnapshot(cpuCelsius = 68.0, gpuCelsius = 85.0, batteryCelsius = 43.0, boardCelsius = 46.0),
          cpuUsagePercent = null,
          selectedItems = OverlayMetricItem.entries,
          useFahrenheit = false,
        ),
      ) as OverlayRenderModel.Metrics

    val byItem = allModel.entries.associateBy { it.item }
    assertEquals("68.0°C", byItem.getValue(OverlayMetricItem.CPU_TEMP).value)
    assertEquals(OVERLAY_COLOR_WARM, byItem.getValue(OverlayMetricItem.CPU_TEMP).colorArgb)
    assertEquals("—", byItem.getValue(OverlayMetricItem.CPU_LOAD).value)
    assertEquals(OVERLAY_COLOR_MUTED, byItem.getValue(OverlayMetricItem.CPU_LOAD).colorArgb)
    assertEquals("85.0°C", byItem.getValue(OverlayMetricItem.GPU_TEMP).value)
    assertEquals(OVERLAY_COLOR_HOT, byItem.getValue(OverlayMetricItem.GPU_TEMP).colorArgb)
    assertEquals("42%", byItem.getValue(OverlayMetricItem.GPU_LOAD).value)
    assertEquals("580MHz", byItem.getValue(OverlayMetricItem.GPU_CLOCK).value)
    assertEquals("63%", byItem.getValue(OverlayMetricItem.RAM_USAGE).value)
    assertEquals("43.0°C", byItem.getValue(OverlayMetricItem.BATTERY_TEMP).value)
    assertEquals(OVERLAY_COLOR_WARM, byItem.getValue(OverlayMetricItem.BATTERY_TEMP).colorArgb)
    assertEquals("46.0°C", byItem.getValue(OverlayMetricItem.BOARD_TEMP).value)
    assertEquals(OVERLAY_COLOR_HOT, byItem.getValue(OverlayMetricItem.BOARD_TEMP).colorArgb)
    assertEquals("-3.4W", byItem.getValue(OverlayMetricItem.BATTERY_WATTS).value)
    assertEquals("82%", byItem.getValue(OverlayMetricItem.BATTERY_PERCENT).value)
    assertEquals("-860mA", byItem.getValue(OverlayMetricItem.BYPASS_STATUS).value)
    assertEquals(OVERLAY_COLOR_MUTED, byItem.getValue(OverlayMetricItem.BYPASS_STATUS).colorArgb)

    val fahrenheitBypass =
      buildOverlayRenderModel(
        OverlayUiState(
          snapshot = sampleSnapshot(cpuCelsius = 50.0, batteryWatts = 0.0, usbOnline = true, constantChargeCurrentUa = 0L, rawCurrentUa = 12_000L),
          cpuUsagePercent = 37.4f,
          selectedItems = listOf(OverlayMetricItem.CPU_TEMP, OverlayMetricItem.CPU_LOAD, OverlayMetricItem.BATTERY_WATTS, OverlayMetricItem.BYPASS_STATUS),
          useFahrenheit = true,
        ),
      ) as OverlayRenderModel.Metrics
    assertEquals("122.0°F", fahrenheitBypass.entries[0].value)
    assertEquals("37%", fahrenheitBypass.entries[1].value)
    assertEquals("0.0W", fahrenheitBypass.entries[2].value)
    assertEquals("BYP 12mA", fahrenheitBypass.entries[3].value)
    assertEquals(OVERLAY_COLOR_BYPASS, fahrenheitBypass.entries[3].colorArgb)

    val usbCharging =
      buildOverlayRenderModel(
        OverlayUiState(
          snapshot = sampleSnapshot(usbOnline = true, constantChargeCurrentUa = 6_000_000L, rawCurrentUa = 2_450_000L),
          selectedItems = listOf(OverlayMetricItem.BYPASS_STATUS),
        ),
      ) as OverlayRenderModel.Metrics
    assertEquals("+2.5A", usbCharging.entries.single().value)
    assertEquals(OVERLAY_COLOR_USB, usbCharging.entries.single().colorArgb)
  }

  @Test
  fun `computeOverlayDiff suppresses identical frames and patches only changed slots`() {
    val state1 = OverlayUiState(snapshot = sampleSnapshot(cpuCelsius = 51.72, timestampMs = 1_000L))
    val model1 = buildOverlayRenderModel(state1)
    assertTrue(computeOverlayDiff(null, null, null, model1, 11f, false) is OverlayDiffAction.RebuildMetrics)

    // Sub-0.1°C jitter and newer timestamp produce identical formatted strings -> NoOp.
    val state2 = OverlayUiState(snapshot = sampleSnapshot(cpuCelsius = 51.74, timestampMs = 3_000L))
    val model2 = buildOverlayRenderModel(state2)
    assertEquals(OverlayDiffAction.NoOp, computeOverlayDiff(model1, 11f, false, model2, 11f, false))

    // Crossing CPU severity threshold without changing anything else patches only index 0.
    val state3 = OverlayUiState(snapshot = sampleSnapshot(cpuCelsius = 66.0))
    val model3 = buildOverlayRenderModel(state3)
    assertEquals(
      OverlayDiffAction.PatchMetrics(listOf(OverlaySlotMutation(index = 0, textChanged = true, colorChanged = true))),
      computeOverlayDiff(model1, 11f, false, model3, 11f, false),
    )

    // Changing text size, unit, or selected items forces RebuildMetrics.
    assertTrue(computeOverlayDiff(model1, 11f, false, model1, 12f, false) is OverlayDiffAction.RebuildMetrics)
    assertTrue(computeOverlayDiff(model1, 11f, false, model1, 11f, true) is OverlayDiffAction.RebuildMetrics)
    val fewerItems = buildOverlayRenderModel(state1.copy(selectedItems = listOf(OverlayMetricItem.CPU_TEMP)))
    assertTrue(computeOverlayDiff(model1, 11f, false, fewerItems, 11f, false) is OverlayDiffAction.RebuildMetrics)

    // Status transitions rebuild when entering status or changing text size, and NoOp when repeated.
    val loading = OverlayRenderModel.Status("Reading temps…")
    val error = OverlayRenderModel.Status("Error")
    assertEquals(OverlayDiffAction.RenderStatus("Reading temps…", rebuildLayout = true), computeOverlayDiff(null, null, null, loading, 11f, false))
    assertEquals(OverlayDiffAction.NoOp, computeOverlayDiff(loading, 11f, false, loading, 11f, false))
    assertEquals(OverlayDiffAction.RenderStatus("Error", rebuildLayout = false), computeOverlayDiff(loading, 11f, false, error, 11f, false))
    assertEquals(OverlayDiffAction.RenderStatus("Error", rebuildLayout = true), computeOverlayDiff(error, 11f, false, error, 14f, false))
    assertEquals(OverlayDiffAction.RenderStatus("Error", rebuildLayout = true), computeOverlayDiff(model1, 11f, false, error, 11f, false))
    assertTrue(computeOverlayDiff(error, 11f, false, model1, 11f, false) is OverlayDiffAction.RebuildMetrics)
  }

  @Test
  fun `stableMetricWidthSample covers expected widest strings`() {
    assertEquals("88.8°C", stableMetricWidthSample(OverlayMetricItem.CPU_TEMP, "51.7°C", useFahrenheit = false))
    assertEquals("188.8°F", stableMetricWidthSample(OverlayMetricItem.CPU_TEMP, "125.1°F", useFahrenheit = true))
    assertEquals("100%", stableMetricWidthSample(OverlayMetricItem.CPU_LOAD, "42%", useFahrenheit = false))
    assertEquals("100%", stableMetricWidthSample(OverlayMetricItem.GPU_LOAD, "42%", useFahrenheit = false))
    assertEquals("100%", stableMetricWidthSample(OverlayMetricItem.RAM_USAGE, "63%", useFahrenheit = false))
    assertEquals("100%", stableMetricWidthSample(OverlayMetricItem.BATTERY_PERCENT, "82%", useFahrenheit = false))
    assertEquals("1000MHz", stableMetricWidthSample(OverlayMetricItem.GPU_CLOCK, "580MHz", useFahrenheit = false))
    assertEquals("+18.8W", stableMetricWidthSample(OverlayMetricItem.BATTERY_WATTS, "-3.4W", useFahrenheit = false))
    assertEquals("-888mA", stableMetricWidthSample(OverlayMetricItem.BYPASS_STATUS, "793mA", useFahrenheit = false))
    assertEquals("-888mA", stableMetricWidthSample(OverlayMetricItem.BYPASS_STATUS, "+2.5A", useFahrenheit = false))
    assertEquals("BYP 888mA", stableMetricWidthSample(OverlayMetricItem.BYPASS_STATUS, "BYP 12mA", useFahrenheit = false))
  }

  @Test
  fun `default poll interval is 2 seconds while fast options remain available`() {
    assertEquals(2_000L, DefaultOverlayIntervalMs)
    assertEquals(2_000L, OverlayPreferences().intervalMs)
    assertEquals(250L, MinOverlayIntervalMs)
    assertEquals(RefreshInterval.SEC_2, ThermalUiState().refreshInterval)
    assertTrue(RefreshInterval.SEC_1 in RefreshInterval.entries)
    assertTrue(RefreshInterval.MS_500 in RefreshInterval.entries)
    assertFalse(OverlayUiState().useFahrenheit)
  }
}
