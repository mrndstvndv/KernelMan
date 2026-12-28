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
            DoctorTelemetryApi.buildProcessMapCommand(),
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

  @Test
  fun `parseActiveSensors parses AOSP 14-16 dumpsys sensorservice, resolves hidl_client_pid, normalizes names, and sorts ALS first`() {
    val psOutput =
      """
      PID ARGS
      1496 /vendor/bin/hw/vendor.qti.hardware.display.composer-service
      1523 /vendor/bin/hw/vendor.xiaomi.hardware.displayfeature_aidl-service
      2048 [kworker/0:1-events]
      """.trimIndent()
    val pidMap = DoctorTelemetryApi.parseProcessMap(psOutput)
    assertEquals("vendor.qti.hardware.display.composer-service", pidMap[1496])
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", pidMap[1523])
    assertFalse(pidMap.containsKey(2048))

    val dumpsys =
      """
      Total 45 h/w sensors, 5 running 0 disabled clients:
      0x0000001c) active-count = 1; sampling_period(ms) = {200.0}, selected = 200.00 ms; batching_period(ms) = {0.0}, selected = 0.00 ms
      0x0000000b) active-count = 1; sampling_period(ms) = {0.0}, selected = 0.00 ms; batching_period(ms) = {0.0}, selected = 0.00 ms
      0x00000001) active-count = 1; sampling_period(ms) = {10.0}, selected = 10.00 ms; batching_period(ms) = {0.0}, selected = 0.00 ms
      Active sensors:
      lsm6dsv Accelerometer Non-wakeup (handle=0x00000001, connections=1)
      sns_smd  Wakeup (handle=0x0000000b, connections=1)
      tsl2522_fb ambient Ambient Light Sensor Non-wakeup (handle=0x0000001c, connections=1)
      Connection Number: 0
          Operating Mode: NORMAL
           com.android.systemui | WakeLockRefCount 0 | uid 10200 | cache size 0 | max cache size 0 | has sensor access: true
           lsm6dsv Accelerometer Non-wakeup 0x00000001 | first flush pending: false | pending flush events 0
      Connection Number: 1
          Operating Mode: NORMAL
           android.os.cts.idle | WakeLockRefCount 0 | uid 10300 | cache size 0 | max cache size 0 | has sensor access: true
      Connection Number: 2
          Operating Mode: NORMAL
           com.google.android.gms | WakeLockRefCount 0 | uid 10150 | cache size 0 | max cache size 0 | has sensor access: true
           sns_smd  Wakeup 0x0000000b | first flush pending: false | pending flush events 0
      Connection Number: 3
          Operating Mode: NORMAL
           hidl_client_pid_1523 | WakeLockRefCount 0 | uid 1000 | cache size 0 | max cache size 0 | has sensor access: true
           tsl2522_fb ambient Ambient Light Sensor Non-wakeup 0x0000001c | first flush pending: false | pending flush events 0
      1 direct connections
      Previous Registrations:
      01:02:03 + 0x00000099 pid=999 uid=1000 package=should.not.parse
      """.trimIndent()

    val report = DoctorTelemetryApi.parseActiveSensors(dumpsys, pidMap)
    assertEquals(3, report.connections.size)
    assertEquals(DoctorSeverity.HIGH, report.severity)

    // ALS vendor holder is sorted first regardless of dumpsys order.
    val als = report.connections[0]
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", als.packageName)
    assertEquals(1523, als.pid)
    assertEquals(1000, als.uid)
    assertEquals("0x0000001c", als.sensorHandle)
    assertEquals(5.0, als.requestedRateHz!!, 0.01)
    assertTrue(als.isAmbientLight)

    // High-rate accelerometer sorted ahead of 0.00 ms sensor.
    val accel = report.connections[1]
    assertEquals("com.android.systemui", accel.packageName)
    assertEquals(100.0, accel.requestedRateHz!!, 0.01)

    // Double spaces normalized and 0.00 ms yields null rate (no Infinity/0.0 Hz).
    val smd = report.connections[2]
    assertEquals("com.google.android.gms", smd.packageName)
    assertEquals("sns_smd Wakeup", smd.sensorName)
    assertEquals(null, smd.requestedRateHz)

    // End-to-end parseDiagnosticScan passes SECTION_PIDS into sensor resolution.
    val combined =
      """
      ${DoctorTelemetryApi.SECTION_SENSORS}
      $dumpsys
      ${DoctorTelemetryApi.SECTION_PIDS}
      $psOutput
      ${DoctorTelemetryApi.SECTION_SVC}
      SVC|citsensorservice|stopped
      """.trimIndent()
    val (scan, states) = DoctorTelemetryApi.parseDiagnosticScan(combined)
    assertEquals(VendorServiceState.STOPPED, states["citsensorservice"])
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", scan.sensors.connections.first().packageName)
  }

  @Test
  fun `parseLogcatReport suppresses servicemanager false positives, gates stopped citsensorservice, and detects NotifyCwbDone`() {
    val servicemanagerSpam =
      buildString {
        repeat(10) { i ->
          appendLine("12-28 05:00:0$i.000  100  100 W servicemanager: Could not find vendor.xiaomi.sensor.citsensorservice.ICitSensorService/default in the VINTF manifest.")
        }
      }

    // Suppressed both when service state is STOPPED and when unknown/empty.
    val withStopped =
      DoctorTelemetryApi.parseLogcatReport(
        statsRaw = "",
        recentRaw = servicemanagerSpam,
        serviceStates = mapOf("citsensorservice" to VendorServiceState.STOPPED),
      )
    assertFalse(withStopped.detectedSpamPatterns.any { it.contains("citsensorservice") })

    val withUnknown =
      DoctorTelemetryApi.parseLogcatReport(
        statsRaw = "",
        recentRaw = servicemanagerSpam,
        serviceStates = emptyMap(),
      )
    assertFalse(withUnknown.detectedSpamPatterns.any { it.contains("citsensorservice") })

    // Non-servicemanager citsensorservice lines trigger only when running/unknown, not when STOPPED.
    val realCitSpam =
      buildString {
        repeat(6) { i ->
          appendLine("12-28 05:01:0$i.000  200  200 I citsensorservice: lux update $i")
        }
      }
    assertFalse(
      DoctorTelemetryApi
        .parseLogcatReport("", realCitSpam, mapOf("citsensorservice" to VendorServiceState.STOPPED))
        .detectedSpamPatterns
        .any { it.contains("citsensorservice") },
    )
    assertTrue(
      DoctorTelemetryApi
        .parseLogcatReport("", realCitSpam, mapOf("citsensorservice" to VendorServiceState.RUNNING))
        .detectedSpamPatterns
        .any { it.contains("citsensorservice") },
    )

    // NotifyCwbDone triggers SDM CWB loop detection.
    val cwbSpam =
      buildString {
        repeat(3) { i ->
          appendLine("12-28 05:02:0$i.000  300  300 D SDM: NotifyCwbDone buffer ready $i")
        }
      }
    assertTrue(
      DoctorTelemetryApi
        .parseLogcatReport("", cwbSpam)
        .detectedSpamPatterns
        .any { it.contains("SDM Concurrent Writeback") },
    )
  }

  @Test
  fun `parseLogcatStats handles AOSP PID-UID sub-rows, path prefix stripping, and percent or X delta columns`() {
    val stats =
      """
      Chattiest UIDs in main log buffer:                           Size  +/-  Pruned
      UID   PACKAGE                                               BYTES        NUM
      1041  audioserver                                          279142
      1000  system                                               213100  -12.3%   450
       PID/UID COMMAND LINE                                      "        "
       1986/1000 system_server                                    71577
       1496/1000 .../vendor.qti.hardware.display.composer-service 58368   2.5X     120
       1500/1000 /vendor/bin/hw/displayfeature_aidl-service       42000  +8.4%
      """.trimIndent()

    val entries = DoctorTelemetryApi.parseLogcatStats(stats)
    assertEquals(5, entries.size)
    assertEquals("audioserver", entries[0].processName)
    assertEquals("1041", entries[0].uid)
    assertEquals(279_142L, entries[0].sizeBytes)
    assertEquals(0L, entries[0].prunedCount)

    assertEquals("system", entries[1].processName)
    assertEquals("1000", entries[1].uid)
    assertEquals(213_100L, entries[1].sizeBytes)
    assertEquals(450L, entries[1].prunedCount)

    assertEquals("system_server", entries[2].processName)
    assertEquals("1986/1000", entries[2].uid)
    assertEquals(71_577L, entries[2].sizeBytes)

    assertEquals("vendor.qti.hardware.display.composer-service", entries[3].processName)
    assertEquals("1496/1000", entries[3].uid)
    assertEquals(58_368L, entries[3].sizeBytes)
    assertEquals(120L, entries[3].prunedCount)

    assertEquals("displayfeature_aidl-service", entries[4].processName)
    assertEquals("1500/1000", entries[4].uid)
    assertEquals(42_000L, entries[4].sizeBytes)
    assertEquals(0L, entries[4].prunedCount)
  }

  @Test
  fun `parseLogcatStats expands ellipsis-truncated PID names without confusing UIDs and parseProcessMap strips SPID args`() {
    val pidRaw =
      """
      PID ARGS
      1000 /system/bin/wrong_pid_collision
      1580 /vendor/bin/hw/vendor.xiaomi.hardware.displayfeature_aidl-service
      SPID|2561|/vendor/bin/hw/vendor.xiaomi.sensor.collision --config /etc/foo.conf
      SPID|2562|collision_worker
      """.trimIndent()
    val pidMap = DoctorTelemetryApi.parseProcessMap(pidRaw)
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", pidMap[1580])
    assertEquals("vendor.xiaomi.sensor.collision", pidMap[2561])
    assertEquals("collision_worker", pidMap[2562])

    val stats =
      """
      Chattiest UIDs in main log buffer:                           Size
      UID   PACKAGE                                               BYTES
      1000  ...something.truncated                                99000
       PID/UID COMMAND LINE                                      "
       1580/1000 ...r.xiaomi.hardware.displayfeature_aidl-service 47616
      """.trimIndent()
    val parsed = DoctorTelemetryApi.parseLogcatStats(stats, pidMap)
    assertEquals(2, parsed.size)
    // Plain UID 1000 in UIDs section must NOT be resolved against pidMap[1000].
    assertEquals("...something.truncated", parsed[0].processName)
    assertEquals("1000", parsed[0].uid)
    // PID/UID row expands via pidMap[1580].
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", parsed[1].processName)
    assertEquals("1580/1000", parsed[1].uid)

    // Chattiest PIDs fallback DOES resolve plain PID entries.
    val pidSection =
      """
      Chattiest PIDs in main log buffer:                           Size
      1580  ...r.xiaomi.hardware.displayfeature_aidl-service      47616
      """.trimIndent()
    val pidEntries = DoctorTelemetryApi.parseLogcatStats(pidSection, pidMap)
    assertEquals("vendor.xiaomi.hardware.displayfeature_aidl-service", pidEntries.single().processName)

    // End-to-end parseDiagnosticScan expands logcat names AND resolves hidl_client_pid_2561 via SPID.
    val dumpsys =
      """
      Connection Number: 0
          Operating Mode: NORMAL
           hidl_client_pid_2561 | WakeLockRefCount 0 | uid 1000 | cache size 0 | max cache size 0 | has sensor access: true
           Collision Detection Collision Detector Sensor Wakeup 0x00000021 | first flush pending: false | pending flush events 0
      """.trimIndent()
    val combined =
      """
      ${DoctorTelemetryApi.SECTION_LOGCAT_S}
      $stats
      ${DoctorTelemetryApi.SECTION_SENSORS}
      $dumpsys
      ${DoctorTelemetryApi.SECTION_PIDS}
      $pidRaw
      ${DoctorTelemetryApi.SECTION_SVC}
      SVC|citsensorservice|stopped
      """.trimIndent()
    val (scan, _) = DoctorTelemetryApi.parseDiagnosticScan(combined)
    assertEquals(
      "vendor.xiaomi.hardware.displayfeature_aidl-service",
      scan.logcat.chattiestEntries.first { it.uid == "1580/1000" }.processName,
    )
    assertEquals("...something.truncated", scan.logcat.chattiestEntries.first { it.uid == "1000" }.processName)
    assertEquals("vendor.xiaomi.sensor.collision", scan.sensors.connections.single().packageName)
  }

  @Test(expected = CancellationException::class)
  fun `runDiagnosticScan rethrows CancellationException directly`() =
    runTest {
      DoctorTelemetryApi.runDiagnosticScan(DoctorMitigations.all) {
        throw CancellationException("cancelled")
      }
    }
}
