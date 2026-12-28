package com.example.kernelman.thermal

import com.example.kernelman.cpu.ShellResult
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalOverlayPollingTest {
  private val peridotDiscoveryOutput =
    """
    GPUPATH|kgsl|1|1
    GPU|kgsl|580||42%
    BAT||Charging|4081000|-2925000|||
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
    """.trimIndent()

  private val peridotTargetedOutput =
    """
    PS|battery|349
    BAT||Charging|4081000|-2925000|349||
    TZ|thermal_zone10|cpuss-0|49300
    TZ|thermal_zone14|cpu-1-1-0|51700
    TZ|thermal_zone31|gpuss-0|44800
    TZ|thermal_zone49|quiet_therm|38918
    """.trimIndent()

  @Test
  fun `resolveOverlayPaths caches only active overlay-relevant sensors on peridot fixture`() {
    val snapshot = ThermalApi.parseSnapshot(peridotDiscoveryOutput, timestampMs = 1_000L)
    val paths = ThermalApi.resolveOverlayPaths(snapshot, peridotDiscoveryOutput)

    assertEquals(listOf("thermal_zone10", "thermal_zone14"), paths.cpuSensors.map { it.id })
    assertEquals(listOf("/sys/class/thermal/thermal_zone10/temp", "/sys/class/thermal/thermal_zone14/temp"), paths.cpuSensors.map { it.tempPath })
    assertEquals(listOf("thermal_zone31"), paths.gpuSensors.map { it.id })
    assertEquals(listOf("power_supply/battery"), paths.batterySensors.map { it.id })
    assertEquals(listOf("/sys/class/power_supply/battery/temp"), paths.batterySensors.map { it.tempPath })
    assertEquals(listOf("thermal_zone49"), paths.skinBoardSensors.map { it.id })
    assertEquals(listOf("/sys/class/thermal/thermal_zone49/temp"), paths.skinBoardSensors.map { it.tempPath })
    assertEquals(OverlayGpuPath.Kgsl(hasClockMhz = true, hasBusyPercent = true), paths.gpuPath)

    val allIds =
      (paths.cpuSensors + paths.gpuSensors + paths.batterySensors + paths.skinBoardSensors)
        .map { it.id }
        .toSet()
    assertFalse("cpu_therm should not be polled when quiet_therm exists", "thermal_zone48" in allIds)
    assertFalse("thermal_zone battery should not be polled when power_supply/battery exists", "thermal_zone60" in allIds)
    assertFalse("thermal_zone0" in allIds)
    assertFalse("thermal_zone36" in allIds)
    assertFalse("thermal_zone53" in allIds)
    assertFalse("thermal_zone59" in allIds)
    assertFalse("thermal_zone61" in allIds)
    assertFalse("power_supply/usb" in allIds)
  }

  @Test
  fun `resolveOverlayPaths handles fallback skin and battery sensors plus devfreq and none gpu paths`() {
    val devfreqRaw =
      """
      GPUPATH|devfreq|/sys/class/devfreq/13000000.mali|1
      TZ|thermal_zone1|custom_battery_a|33000
      TZ|thermal_zone2|custom_battery_b|34000
      TZ|thermal_zone3|flash_therm|36000
      TZ|thermal_zone4|pa_therm|37000
      HWMON|hwmon0|cpu_hwmon|55000
      """.trimIndent()
    val devfreqSnapshot = ThermalApi.parseSnapshot(devfreqRaw)
    val devfreqPaths = ThermalApi.resolveOverlayPaths(devfreqSnapshot, devfreqRaw)

    assertEquals(listOf("thermal_zone1", "thermal_zone2"), devfreqPaths.batterySensors.map { it.id })
    assertEquals(listOf("thermal_zone3", "thermal_zone4"), devfreqPaths.skinBoardSensors.map { it.id })
    assertTrue("hwmon sensors cannot be polled by thermal_zone/power_supply path", devfreqPaths.cpuSensors.isEmpty())
    assertEquals(OverlayGpuPath.Devfreq("/sys/class/devfreq/13000000.mali", hasCurFreq = true), devfreqPaths.gpuPath)

    val noneRaw = "GPUPATH|none\nTZ|thermal_zone1|cpu-0|45000"
    val nonePaths = ThermalApi.resolveOverlayPaths(ThermalApi.parseSnapshot(noneRaw), noneRaw)
    assertEquals(OverlayGpuPath.None, nonePaths.gpuPath)

    val traversalRaw = "GPUPATH|devfreq|/sys/class/devfreq/../evil|1"
    val traversalPaths = ThermalApi.resolveOverlayPaths(ThermalApi.parseSnapshot(traversalRaw), traversalRaw)
    assertEquals(OverlayGpuPath.None, traversalPaths.gpuPath)
  }

  @Test
  fun `buildOverlayTargetedCommand for default items reads only required nodes and deduplicates battery temp`() {
    val snapshot = ThermalApi.parseSnapshot(peridotDiscoveryOutput)
    val paths = ThermalApi.resolveOverlayPaths(snapshot, peridotDiscoveryOutput)
    val command = ThermalApi.buildOverlayTargetedCommand(DefaultOverlayItems, paths)

    assertTrue(command.contains("/sys/class/thermal/thermal_zone10/temp"))
    assertTrue(command.contains("/sys/class/thermal/thermal_zone14/temp"))
    assertTrue(command.contains("/sys/class/thermal/thermal_zone31/temp"))
    assertTrue(command.contains("/sys/class/thermal/thermal_zone49/temp"))
    assertTrue(command.contains("/sys/class/power_supply/battery/status"))
    assertTrue(command.contains("/sys/class/power_supply/battery/voltage_now"))
    assertTrue(command.contains("/sys/class/power_supply/battery/current_now"))
    assertEquals(1, Regex("/sys/class/power_supply/battery/temp").findAll(command).count())
    assertTrue(command.trimEnd().endsWith("true"))

    assertFalse(command.contains("thermal_zone*"))
    assertFalse(command.contains("cooling_device"))
    assertFalse(command.contains("cpufreq"))
    assertFalse(command.contains("zram0"))
    assertFalse(command.contains("/proc/stat"))
    assertFalse(command.contains("/proc/meminfo"))
    assertFalse(command.contains("kgsl"))
    assertFalse(command.contains("devfreq"))
    assertFalse(command.contains("battery/capacity"))
    assertFalse(command.contains("constant_charge_current"))
    assertFalse(command.contains("usb/online"))
    assertFalse(command.contains("thermal_zone48"))
    assertFalse(command.contains("thermal_zone60"))
    assertFalse("`r` is a history alias in Android mksh", Regex("(^|[;\\s])r([ (=])").containsMatchIn(command))
  }

  @Test
  fun `buildOverlayTargetedCommand includes only optional metric nodes and quotes special sensor names`() {
    val cpuLoadCmd = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.CPU_LOAD), cachedPaths = null)
    assertTrue(cpuLoadCmd.contains("read -r line < /proc/stat"))
    assertFalse(cpuLoadCmd.contains("while"))
    assertFalse(cpuLoadCmd.contains("/proc/meminfo"))
    assertFalse(cpuLoadCmd.contains("power_supply/battery"))

    val ramCmd = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.RAM_USAGE), cachedPaths = null)
    assertTrue(ramCmd.contains("/proc/meminfo"))
    assertTrue(ramCmd.contains("MemTotal:"))
    assertTrue(ramCmd.contains("MemAvailable:"))
    assertTrue(ramCmd.contains("break"))
    assertFalse(ramCmd.contains("SwapTotal"))
    assertFalse(ramCmd.contains("SwapFree"))

    val kgslPaths = OverlaySysfsPaths(gpuPath = OverlayGpuPath.Kgsl(hasClockMhz = true, hasBusyPercent = true))
    val gpuLoadOnly = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.GPU_LOAD), kgslPaths)
    assertTrue(gpuLoadOnly.contains("gpu_busy_percentage"))
    assertFalse(gpuLoadOnly.contains("clock_mhz"))

    val gpuClockOnly = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.GPU_CLOCK), kgslPaths)
    assertTrue(gpuClockOnly.contains("clock_mhz"))
    assertFalse(gpuClockOnly.contains("gpu_busy_percentage"))

    val kgslNoBusy = OverlaySysfsPaths(gpuPath = OverlayGpuPath.Kgsl(hasClockMhz = true, hasBusyPercent = false))
    assertFalse(ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.GPU_LOAD), kgslNoBusy).contains("kgsl"))

    val devfreqPaths = OverlaySysfsPaths(gpuPath = OverlayGpuPath.Devfreq("/sys/class/devfreq/13000000.mali", hasCurFreq = true))
    val devfreqClock = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.GPU_CLOCK), devfreqPaths)
    assertTrue(devfreqClock.contains("'/sys/class/devfreq/13000000.mali/cur_freq'"))
    val devfreqLoad = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.GPU_LOAD), devfreqPaths)
    assertFalse(devfreqLoad.contains("devfreq"))

    val batPercentOnly = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.BATTERY_PERCENT), cachedPaths = null)
    assertTrue(batPercentOnly.contains("battery/capacity"))
    assertFalse(batPercentOnly.contains("battery/status"))
    assertFalse(batPercentOnly.contains("voltage_now"))
    assertFalse(batPercentOnly.contains("current_now"))
    assertFalse(batPercentOnly.contains("constant_charge_current"))
    assertFalse(batPercentOnly.contains("usb/online"))

    val bypassOnly = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.BYPASS_STATUS), cachedPaths = null)
    assertTrue(bypassOnly.contains("battery/current_now"))
    assertTrue(bypassOnly.contains("battery/constant_charge_current"))
    assertTrue(bypassOnly.contains("usb/online"))
    assertFalse(bypassOnly.contains("battery/capacity"))
    assertFalse(bypassOnly.contains("battery/status"))
    assertFalse(bypassOnly.contains("voltage_now"))

    val trickyPaths =
      OverlaySysfsPaths(
        cpuSensors = listOf(OverlaySensorPath("thermal_zone9", "cpu's \$core", ThermalSource.THERMAL_ZONE, "/sys/class/thermal/thermal_zone9/temp")),
      )
    val trickyCmd = ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.CPU_TEMP), trickyPaths)
    assertTrue(trickyCmd.contains("'TZ|thermal_zone9|cpu'\\''s \$core|'\"\$v\""))
  }

  @Test
  fun `readOverlaySnapshot discovers once, polls targeted nodes, and recovers once on MISS`() =
    runTest {
      val commands = mutableListOf<String>()
      var callIndex = 0
      val runner: suspend (String) -> ShellResult = { command ->
        commands += command
        val stdout =
          when (callIndex++) {
            0 -> peridotDiscoveryOutput
            1 -> peridotTargetedOutput
            2 -> "MISS|thermal_zone49\n$peridotTargetedOutput"
            else -> peridotDiscoveryOutput
          }
        ShellResult(command = command, exitCode = 0, stdout = stdout, stderr = "")
      }

      // First call runs discovery and populates cached paths.
      val first = ThermalApi.readOverlaySnapshot(DefaultOverlayItems, cachedPaths = null, runner = runner)
      assertEquals(1, commands.size)
      assertTrue(commands[0].contains("thermal_zone*"))
      assertFalse(commands[0].contains("cooling_device"))
      assertFalse(commands[0].contains("cpufreq"))
      assertFalse(commands[0].contains("zram0"))
      assertNotNull(first.paths)

      // Second call uses cached paths with no full scan and matches full readSnapshot() summary & watts sign.
      val second = ThermalApi.readOverlaySnapshot(DefaultOverlayItems, cachedPaths = first.paths, runner = runner)
      assertEquals(2, commands.size)
      assertFalse(commands[1].contains("thermal_zone*"))
      assertEquals(first.paths, second.paths)

      val expected = ThermalApi.parseSnapshot(peridotDiscoveryOutput)
      assertEquals(expected.summary.cpu!!.celsius, second.snapshot.summary.cpu!!.celsius, 0.001)
      assertEquals(expected.summary.gpu!!.celsius, second.snapshot.summary.gpu!!.celsius, 0.001)
      assertEquals(expected.summary.battery!!.celsius, second.snapshot.summary.battery!!.celsius, 0.001)
      assertEquals(expected.summary.skinBoard!!.celsius, second.snapshot.summary.skinBoard!!.celsius, 0.001)
      // Charging with Qualcomm negative current_now (-2925000 uA) at 4.081 V => +11.9369 W.
      assertEquals(expected.battery!!.powerWatts!!, second.snapshot.battery!!.powerWatts!!, 0.001)
      assertTrue(second.snapshot.battery.powerWatts > 0.0)

      // Third call encounters MISS| and re-runs discovery exactly once.
      val third = ThermalApi.readOverlaySnapshot(DefaultOverlayItems, cachedPaths = second.paths, runner = runner)
      assertEquals(4, commands.size)
      assertFalse(commands[2].contains("thermal_zone*"))
      assertTrue(commands[3].contains("thermal_zone*"))
      assertNotNull(third.paths)
      assertEquals(38.918, third.snapshot.summary.skinBoard!!.celsius, 0.001)
    }

  @Test
  fun `readOverlaySnapshot skips discovery for cpu load and ram usage only`() =
    runTest {
      val commands = mutableListOf<String>()
      val items = listOf(OverlayMetricItem.CPU_LOAD, OverlayMetricItem.RAM_USAGE)
      val result =
        ThermalApi.readOverlaySnapshot(
          selectedItems = items,
          cachedPaths = null,
          runner = { command ->
            commands += command
            ShellResult(
              command = command,
              exitCode = 0,
              stdout = "STAT|cpu  100 0 50 850 0 0 0 0\nMEM|MemTotal|1000\nMEM|MemAvailable|400",
              stderr = "",
            )
          },
        )

      assertEquals(1, commands.size)
      assertFalse(commands[0].contains("thermal_zone*"))
      assertNull(result.paths)
      assertEquals(1_000L, result.snapshot.cpuTotalCounters!!.total)
      assertEquals(60.0f, result.snapshot.memory!!.usedPercent!!, 0.01f)
    }

  @Test(expected = CancellationException::class)
  fun `readOverlaySnapshot rethrows CancellationException directly`() =
    runTest {
      ThermalApi.readOverlaySnapshot(
        selectedItems = DefaultOverlayItems,
        cachedPaths = null,
        runner = { throw CancellationException("cancelled") },
      )
    }

  @Test
  fun `generated shell commands pass POSIX sh syntax validation`() {
    val sh = File("/bin/sh")
    if (!sh.exists()) return

    val paths = ThermalApi.resolveOverlayPaths(ThermalApi.parseSnapshot(peridotDiscoveryOutput), peridotDiscoveryOutput)
    val devfreqPaths =
      paths.copy(
        gpuPath = OverlayGpuPath.Devfreq("/sys/class/devfreq/13000000.mali", hasCurFreq = true),
        cpuSensors = listOf(OverlaySensorPath("thermal_zone9", "cpu's \$core", ThermalSource.THERMAL_ZONE, "/sys/class/thermal/thermal_zone9/temp")),
      )
    val scripts =
      listOf(
        ThermalApi.buildOverlayDiscoveryCommand(DefaultOverlayItems),
        ThermalApi.buildOverlayDiscoveryCommand(OverlayMetricItem.entries),
        ThermalApi.buildOverlayTargetedCommand(DefaultOverlayItems, paths),
        ThermalApi.buildOverlayTargetedCommand(OverlayMetricItem.entries, paths),
        ThermalApi.buildOverlayTargetedCommand(OverlayMetricItem.entries, devfreqPaths),
        ThermalApi.buildOverlayTargetedCommand(listOf(OverlayMetricItem.CPU_LOAD, OverlayMetricItem.RAM_USAGE), cachedPaths = null),
      )

    scripts.forEach { script ->
      val process = ProcessBuilder("/bin/sh", "-n").redirectErrorStream(true).start()
      process.outputStream.bufferedWriter().use { it.write(script) }
      val output = process.inputStream.bufferedReader().readText()
      val exitCode = process.waitFor()
      assertEquals("sh -n failed with output: $output\nScript:\n$script", 0, exitCode)
    }
  }
}
