package com.example.kernelman.doctor

import com.example.kernelman.cpu.ShellResult
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoctorTelemetryParseTest {
  @Test
  fun `parseServiceState and parseServiceStatesOutput handle all init svc states`() {
    assertEquals(VendorServiceState.RUNNING, DoctorTelemetryApi.parseServiceState("running\n"))
    assertEquals(VendorServiceState.STOPPED, DoctorTelemetryApi.parseServiceState("stopped"))
    assertEquals(VendorServiceState.RESTARTING, DoctorTelemetryApi.parseServiceState("restarting"))
    assertEquals(VendorServiceState.ABSENT, DoctorTelemetryApi.parseServiceState(""))
    assertEquals(VendorServiceState.ABSENT, DoctorTelemetryApi.parseServiceState(null))
    assertEquals(VendorServiceState.UNKNOWN, DoctorTelemetryApi.parseServiceState("stopping"))

    val output =
      """
      SVC|citsensorservice|running
      SVC|absent_service|
      SVC|stopped_service|stopped
      bad line
      """.trimIndent()
    val parsed = DoctorTelemetryApi.parseServiceStatesOutput(output)
    assertEquals(
      mapOf(
        "citsensorservice" to VendorServiceState.RUNNING,
        "absent_service" to VendorServiceState.ABSENT,
        "stopped_service" to VendorServiceState.STOPPED,
      ),
      parsed,
    )
    assertTrue(parsed.getValue("citsensorservice").isRunning)
    assertTrue(parsed.getValue("stopped_service").isPresent)
    assertFalse(parsed.getValue("absent_service").isPresent)
  }

  @Test
  fun `parseLogcatStats parses UIDs with human units, raw bytes, pruned counts, and PID fallback`() {
    val stats =
      """
      main: ring buffer is 1 MiB (980 KiB consumed, 1024 B readable), max entry is 5120 B, max payload is 4068 B

      Chattiest UIDs in main log buffer:                           Size   Pruned
      UID   PACKAGE                                               BYTES   COUNT
      1000  vendor.qti.hardware.display.composer-service          3.4 MiB  +123
      1036  logd                                                  512000
      1001  com.android.phone                                     128 KiB  4
      10123 com.example.app                                       12%

      Chattiest PIDs in main log buffer:                           Size
      1234  some_pid                                              999 KiB
      """.trimIndent()

    val entries = DoctorTelemetryApi.parseLogcatStats(stats)
    assertEquals(3, entries.size)
    assertEquals("1000", entries[0].uid)
    assertEquals("vendor.qti.hardware.display.composer-service", entries[0].processName)
    assertEquals((3.4 * 1024.0 * 1024.0).toLong(), entries[0].sizeBytes)
    assertEquals(123L, entries[0].prunedCount)
    assertEquals("1036", entries[1].uid)
    assertEquals(512_000L, entries[1].sizeBytes)
    assertEquals(0L, entries[1].prunedCount)
    assertEquals("1001", entries[2].uid)
    assertEquals(128L * 1024L, entries[2].sizeBytes)
    assertEquals(4L, entries[2].prunedCount)

    val pidFallback =
      """
      Chattiest PIDs in main log buffer:                           Size   Pruned
      1234  citsensorservice                                      1.5 MB  +42
      """.trimIndent()
    val pidEntries = DoctorTelemetryApi.parseLogcatStats(pidFallback)
    assertEquals(1, pidEntries.size)
    assertEquals("1234", pidEntries[0].uid)
    assertEquals("citsensorservice", pidEntries[0].processName)
    assertEquals(1_500_000L, pidEntries[0].sizeBytes)
    assertEquals(42L, pidEntries[0].prunedCount)
  }

  @Test
  fun `parseLogcatReport computes tag counts, midnight rollover rate, spam patterns, and severity`() {
    val stats =
      """
      Chattiest UIDs in main log buffer:                           Size   Pruned
      1000  vendor.qti.hardware.display.composer-service          3.0 MiB  +50
      """.trimIndent()
    val recent =
      buildString {
        appendLine("12-27 23:59:59.500  1234  1234 I libsensor-parseRGB: sample=1")
        repeat(4) { i ->
          appendLine("12-27 23:59:59.${600 + i * 50}  1234  1234 I libsensor-parseRGB: sample=${i + 2}")
        }
        repeat(3) { i ->
          appendLine("12-28 00:00:00.${100 + i * 100}  1111  1111 D SDM: ConcurrentWriteback CWB capture $i")
        }
        repeat(2) { i ->
          appendLine("12-28 00:00:00.${400 + i * 100}  1234  1234 I displayfeature: als light tick $i")
        }
        appendLine("12-28 00:00:00.500  1234  1234 I displayfeature: als light tick 2")
      }

    val report = DoctorTelemetryApi.parseLogcatReport(stats, recent)
    assertEquals(11, report.recentLineCount)
    assertEquals(1.0, report.recentSpanSeconds!!, 0.01)
    assertEquals(11.0, report.recentLinesPerSecond!!, 0.01)
    assertEquals("libsensor-parseRGB", report.topRecentTags.first().tag)
    assertEquals(5, report.topRecentTags.first().count)
    assertTrue(report.detectedSpamPatterns.any { it.contains("libsensor-parseRGB") })
    assertTrue(report.detectedSpamPatterns.any { it.contains("SDM Concurrent Writeback") })
    assertTrue(report.detectedSpamPatterns.any { it.contains("displayfeature ALS") })
    assertEquals(DoctorSeverity.HIGH, report.severity)

    val quiet = DoctorTelemetryApi.parseLogcatReport("", "12-28 01:00:00.000  100  100 I TagA: hello\n12-28 01:00:10.000  100  100 I TagB: world")
    assertEquals(DoctorSeverity.OK, quiet.severity)
    assertTrue(quiet.detectedSpamPatterns.isEmpty())
  }

  @Test
  fun `parseDisplayCpuSample and parseSurfaceFlingerHighRateLayers compute deltas and layers`() {
    // 2.0s elapsed: sf delta ticks = 107 (53.5%), composer delta ticks = 67 (33.5%)
    val cpuRaw =
      """
      CPU_T0|1000.00
      CPU_S0|sf|100 (surfaceflinger) S 1 1 1 0 -1 0 0 0 0 0 1000 500 0 0 20 0 1 0 10 0 0
      CPU_S0|comp|vendor.qti.hardware.display.composer-service|200 (composer@service) S 1 1 1 0 -1 0 0 0 0 0 400 200 0 0 20 0 1 0 10 0 0
      CPU_T1|1002.00
      CPU_S1|sf|100 (surfaceflinger) S 1 1 1 0 -1 0 0 0 0 0 1070 537 0 0 20 0 1 0 10 0 0
      CPU_S1|comp|vendor.qti.hardware.display.composer-service|200 (composer@service) S 1 1 1 0 -1 0 0 0 0 0 440 227 0 0 20 0 1 0 10 0 0
      """.trimIndent()
    val sfRaw =
      """
      Window #6: com.example.kernelman
       37 | 2038 | DEVICE | 0 | 16 123 499 186 | 0.0 0.0 483.0 63.0 | Cat::High Default [ ]
      --
      StatusBar
       12 | 2000 | DEVICE | 0 | 0 0 1080 120 | 0.0 0.0 1080.0 120.0 | FrameRateCategory::High Default [ ]
      """.trimIndent()

    val report = DoctorTelemetryApi.parseDisplayHealth(cpuRaw, sfRaw)
    assertEquals(53.5, report.surfaceFlingerCpuPct!!, 0.01)
    assertEquals(33.5, report.composerCpuPct!!, 0.01)
    assertEquals("vendor.qti.hardware.display.composer-service", report.composerProcessName)
    assertEquals(2, report.highRateLayers.size)
    assertEquals("Window #6: com.example.kernelman", report.highRateLayers[0].name)
    assertEquals("Cat::High", report.highRateLayers[0].vote)
    assertEquals("483×63", report.highRateLayers[0].frameRect)
    assertEquals("StatusBar", report.highRateLayers[1].name)
    assertEquals("1080×120", report.highRateLayers[1].frameRect)
    assertEquals(DoctorSeverity.HIGH, report.severity)

    val healthy = DoctorTelemetryApi.parseDisplayHealth("CPU_T0|10\nCPU_T1|12", "")
    assertEquals(DoctorSeverity.OK, healthy.severity)
    assertTrue(healthy.highRateLayers.isEmpty())
  }

  @Test
  fun `parseActiveSensors detects vendor ALS holder and supports Active sensors fallback`() {
    val dumpsys =
      """
      Active sensors:
      tsl2522_fb Ambient Light Sensor (handle=0x00000005, connections=1) sampling_period(ms)=200ms
      Connection Number: 0
        Operating Mode: NORMAL
        package=vendor.xiaomi.hardware.displayfeature_aidl-service uid=1000 pid=1455
        0x00000005) tsl2522_fb Ambient Light Sensor | status: active | sampling_period=200ms
      Connection Number: 1
        package=com.example.inactive uid=10123 pid=5555
        0x00000009) accelerometer | status: disabled
      """.trimIndent()

    val report = DoctorTelemetryApi.parseActiveSensors(dumpsys)
    assertEquals(1, report.connections.size)
    val conn = report.connections.single()
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", conn.packageName)
    assertEquals(1000, conn.uid)
    assertEquals(1455, conn.pid)
    assertEquals("0x00000005", conn.sensorHandle)
    assertEquals(5.0, conn.requestedRateHz!!, 0.01)
    assertTrue(conn.isAmbientLight)
    assertEquals(DoctorSeverity.HIGH, report.severity)

    val fallbackOnly =
      """
      Active sensors:
      tsl2522_fb Ambient Light Sensor (handle=0x00000005, connections=2)
      """.trimIndent()
    val fallbackReport = DoctorTelemetryApi.parseActiveSensors(fallbackOnly)
    assertEquals(1, fallbackReport.connections.size)
    assertTrue(fallbackReport.connections.single().isAmbientLight)
    assertEquals(DoctorSeverity.WATCH, fallbackReport.severity)
  }

  @Test
  fun `parseDiagnosticScan, matchesScan, service name validation, and prefs encoding work cleanly`() {
    val combined =
      """
      ${DoctorTelemetryApi.SECTION_CPU}
      CPU_T0|100.0
      CPU_S0|sf|10 (surfaceflinger) S 1 1 1 0 -1 0 0 0 0 0 100 0 0 0 20 0 1 0 10 0 0
      CPU_S0|comp|vendor.qti.hardware.display.composer-service|20 (composer) S 1 1 1 0 -1 0 0 0 0 0 100 0 0 0 20 0 1 0 10 0 0
      CPU_T1|102.0
      CPU_S1|sf|10 (surfaceflinger) S 1 1 1 0 -1 0 0 0 0 0 140 0 0 0 20 0 1 0 10 0 0
      CPU_S1|comp|vendor.qti.hardware.display.composer-service|20 (composer) S 1 1 1 0 -1 0 0 0 0 0 160 0 0 0 20 0 1 0 10 0 0
      ${DoctorTelemetryApi.SECTION_SF}
      OverlayLayer
       1 | 2038 | DEVICE | 0 | 0 0 100 50 | 0 0 100 50 | Cat::High Default [ ]
      ${DoctorTelemetryApi.SECTION_LOGCAT_S}
      Chattiest UIDs in main log buffer:                           Size   Pruned
      1000  vendor.qti.hardware.display.composer-service          2.5 MiB  +10
      ${DoctorTelemetryApi.SECTION_LOGCAT_RECENT}
      12-28 00:00:01.000  100  100 I libsensor-parseRGB: 1
      12-28 00:00:01.100  100  100 I libsensor-parseRGB: 2
      12-28 00:00:01.200  100  100 I libsensor-parseRGB: 3
      12-28 00:00:01.300  100  100 I libsensor-parseRGB: 4
      12-28 00:00:01.400  100  100 I libsensor-parseRGB: 5
      ${DoctorTelemetryApi.SECTION_SENSORS}
      Connection Number: 0
        package=vendor.xiaomi.hardware.displayfeature_aidl-service uid=1000 pid=99
        0x00000005) tsl2522_fb Ambient Light Sensor | status: active | sampling_period=200ms
      ${DoctorTelemetryApi.SECTION_SVC}
      SVC|citsensorservice|running
      """.trimIndent()

    val (scan, states) = DoctorTelemetryApi.parseDiagnosticScan(combined, scannedAtMs = 42L)
    assertEquals(42L, scan.scannedAtMs)
    assertEquals(DoctorSeverity.HIGH, scan.overallSeverity)
    assertEquals(VendorServiceState.RUNNING, states["citsensorservice"])
    val cit = DoctorMitigations.findById(DoctorMitigations.ID_XIAOMI_CITSENSOR)
    assertNotNull(cit)
    assertTrue(DoctorMitigations.matchesScan(cit!!, scan))

    assertTrue(DoctorMitigations.isValidServiceName("citsensorservice"))
    assertTrue(DoctorMitigations.isValidServiceName("vendor.foo_bar-1"))
    assertFalse(DoctorMitigations.isValidServiceName(""))
    assertFalse(DoctorMitigations.isValidServiceName("bad;rm -rf /"))
    assertFalse(DoctorMitigations.isValidServiceName("../evil"))

    assertEquals(emptySet<String>(), decodeMitigationIds(null))
    assertEquals(emptySet<String>(), decodeMitigationIds("unknown_id"))
    val encoded = encodeMitigationIds(listOf(DoctorMitigations.ID_XIAOMI_CITSENSOR, "bogus", DoctorMitigations.ID_XIAOMI_CITSENSOR))
    assertEquals(DoctorMitigations.ID_XIAOMI_CITSENSOR, encoded)
    assertEquals(setOf(DoctorMitigations.ID_XIAOMI_CITSENSOR), decodeMitigationIds(encoded))
  }

  @Test
  fun `DoctorTelemetryApi coroutine orchestration, cancellation, and POSIX shell syntax`() =
    runTest {
      val commands = mutableListOf<String>()
      val states =
        DoctorTelemetryApi.readServiceStates(DoctorMitigations.all) { cmd ->
          commands += cmd
          ShellResult(cmd, 0, "SVC|citsensorservice|running", "")
        }
      assertEquals(VendorServiceState.RUNNING, states["citsensorservice"])

      val stopped =
        DoctorTelemetryApi.setVendorServiceRunning("citsensorservice", start = false) { cmd ->
          commands += cmd
          ShellResult(cmd, 0, "SVC|citsensorservice|stopped", "")
        }
      assertEquals(VendorServiceState.STOPPED, stopped)
      assertTrue(commands.last().contains("stop 'citsensorservice'"))

      val (scan, scanStates) =
        DoctorTelemetryApi.runDiagnosticScan(DoctorMitigations.all) { cmd ->
          commands += cmd
          ShellResult(cmd, 0, "${DoctorTelemetryApi.SECTION_SVC}\nSVC|citsensorservice|stopped", "")
        }
      assertEquals(DoctorSeverity.OK, scan.overallSeverity)
      assertEquals(VendorServiceState.STOPPED, scanStates["citsensorservice"])

      val sh = File("/bin/sh")
      if (sh.exists()) {
        val scripts =
          listOf(
            DoctorTelemetryApi.buildServiceStatesCommand(DoctorMitigations.all),
            DoctorTelemetryApi.buildSetServiceCommand("citsensorservice", start = false),
            DoctorTelemetryApi.buildSetServiceCommand("citsensorservice", start = true),
            DoctorTelemetryApi.buildDisplayCpuCommand(),
            DoctorTelemetryApi.buildDiagnosticScanCommand(DoctorMitigations.all),
          )
        scripts.forEach { script ->
          val process = ProcessBuilder("/bin/sh", "-n").redirectErrorStream(true).start()
          process.outputStream.bufferedWriter().use { it.write(script) }
          val output = process.inputStream.bufferedReader().readText()
          val exitCode = process.waitFor()
          assertEquals("sh -n failed: $output\nScript:\n$script", 0, exitCode)
        }
      }
    }

  @Test(expected = CancellationException::class)
  fun `runDiagnosticScan rethrows CancellationException directly`() =
    runTest {
      DoctorTelemetryApi.runDiagnosticScan(DoctorMitigations.all) {
        throw CancellationException("cancelled")
      }
    }
}
