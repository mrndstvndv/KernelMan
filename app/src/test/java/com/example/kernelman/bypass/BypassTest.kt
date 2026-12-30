package com.example.kernelman.bypass

import com.example.kernelman.thermal.OverlayMetricItem
import com.example.kernelman.thermal.ThermalApi
import com.example.kernelman.thermal.decodeOverlayItems
import com.example.kernelman.thermal.encodeOverlayItems
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BypassTest {
  @Test
  fun `parseStatusJson decodes normal charging v1_0 payload`() {
    val payload =
      """
      {
        "usb_online": 1,
        "status": "Charging",
        "capacity": 44,
        "temp_tenth": 349,
        "temp_c": "34.9",
        "current_ua": -2289000,
        "current_ma": -2289,
        "flow_label": "Charging",
        "voltage_uv": 3952000,
        "voltage_v": "3.952",
        "power_mw": 9046,
        "power_w": "9.04",
        "fcc_ua": 3000000,
        "real_type": "PD_PPS",
        "daemon_running": 0,
        "daemon_pid": 0,
        "bypass_active": 0,
        "bypass_now": 0,
        "reason": "none",
        "thermal_paused": 0,
        "fallback_lock": 0,
        "mode": "off",
        "charge_limit": 80,
        "resume_limit": 77,
        "max_temp_c": 42,
        "resume_temp_c": 38,
        "auto_game_bypass": 0,
        "game_packages": "",
        "moddir": "/data/adb/modules/poco_f6_bypass"
      }
      """.trimIndent()

    val status = BypassApi.parseStatusJson(payload)

    assertTrue(status.isUsbOnline)
    assertEquals(44, status.capacity)
    assertEquals("34.9", status.tempC)
    assertEquals(-2289, status.currentMa)
    assertEquals("PD_PPS", status.realType)
    assertFalse(status.isDaemonRunning)
    assertFalse(status.isBypassActive)
    assertFalse(status.isBypassNow)
    assertEquals(BypassMode.OFF, status.bypassMode)
    assertEquals(0, status.bypassFcc)
    assertEquals(0, status.moduleVersionCode)
    assertTrue(status.gamePackageList.isEmpty())
  }

  @Test
  fun `parseStatusJson decodes active game bypass v1_1 payload`() {
    val payload =
      """
      {
        "usb_online": 1,
        "status": "Charging",
        "capacity": 82,
        "temp_tenth": 397,
        "temp_c": "39.7",
        "current_ua": 1700,
        "current_ma": 1,
        "flow_label": "Bypass",
        "voltage_uv": 4210000,
        "voltage_v": "4.210",
        "power_mw": 4,
        "power_w": "0.00",
        "fcc_ua": 0,
        "real_type": "PD",
        "daemon_running": 1,
        "daemon_pid": 4321,
        "bypass_active": 1,
        "bypass_now": 1,
        "reason": "game:dev.nxnative.android.peanuts",
        "thermal_paused": 0,
        "fallback_lock": 0,
        "mode": "off",
        "charge_limit": 80,
        "resume_limit": 77,
        "max_temp_c": 44,
        "resume_temp_c": 39,
        "poll_interval": 5,
        "bypass_fcc": 200000,
        "module_version_code": 110,
        "auto_game_bypass": 1,
        "game_packages": "dev.nxnative.android.peanuts com.miHoYo.GenshinImpact",
        "moddir": "/data/adb/modules/poco_f6_bypass"
      }
      """.trimIndent()

    val status = BypassApi.parseStatusJson(payload)

    assertTrue(status.isBypassActive)
    assertTrue(status.isBypassNow)
    assertTrue(status.isDaemonRunning)
    assertEquals(4321, status.daemonPid)
    assertEquals("game:dev.nxnative.android.peanuts", status.reason)
    assertEquals(44, status.maxTempC)
    assertEquals(39, status.resumeTempC)
    assertEquals(200_000, status.bypassFcc)
    assertEquals(110, status.moduleVersionCode)
    assertTrue(status.isAutoGameBypassEnabled)
    assertEquals(
      listOf("dev.nxnative.android.peanuts", "com.miHoYo.GenshinImpact"),
      status.gamePackageList,
    )
  }

  @Test
  fun `parseStatusJson decodes thermal pause and fallback lock states`() {
    val thermalPayload =
      """
      {"usb_online":1,"thermal_paused":1,"fallback_lock":0,"bypass_active":0,"bypass_now":0,"reason":"thermal_pause","mode":"on"}
      """.trimIndent()
    val thermal = BypassApi.parseStatusJson(thermalPayload)
    assertTrue(thermal.isThermalPaused)
    assertFalse(thermal.isFallbackLocked)
    assertEquals(BypassMode.ON, thermal.bypassMode)

    val fallbackPayload =
      """
      {"usb_online":1,"thermal_paused":0,"fallback_lock":1,"bypass_active":0,"bypass_now":0,"reason":"fallback_locked","mode":"limit"}
      """.trimIndent()
    val fallback = BypassApi.parseStatusJson(fallbackPayload)
    assertFalse(fallback.isThermalPaused)
    assertTrue(fallback.isFallbackLocked)
    assertEquals(BypassMode.LIMIT, fallback.bypassMode)
  }

  @Test
  fun `parseFallbackSysfs detects true bypass vs charging`() {
    val bypassRaw =
      """
      ONLINE|1
      STATUS|Charging
      CAP|80
      TEMP|365
      CURR|2000
      VOLT|4150000
      FCC|0
      RTYPE|PD_PPS
      """.trimIndent()
    val bypass = BypassApi.parseFallbackSysfs(bypassRaw)
    assertTrue(bypass.isUsbOnline)
    assertTrue(bypass.isBypassNow)
    assertTrue(bypass.isReadOnlyFallback)
    assertEquals("Bypass", bypass.flowLabel)
    assertEquals("36.5", bypass.tempC)
    assertEquals(2, bypass.currentMa)

    val chargingRaw =
      """
      ONLINE|1
      STATUS|Charging
      CAP|55
      TEMP|340
      CURR|-2500000
      VOLT|4000000
      FCC|4600000
      RTYPE|PD
      """.trimIndent()
    val charging = BypassApi.parseFallbackSysfs(chargingRaw)
    assertFalse(charging.isBypassNow)
    assertEquals("Charging", charging.flowLabel)
    assertEquals(-2500, charging.currentMa)
    assertEquals("10.00", charging.powerW)
  }

  @Test
  fun `parseModuleProp and resolveModuleInstallState handle all lifecycle states`() {
    val v100 =
      BypassModuleManager.parseModuleProp(
        """
        id=poco_f6_bypass
        name=Poco F6 Bypass Charging
        version=v1.0.0
        versionCode=100
        """.trimIndent(),
      )
    val v110 =
      BypassModuleManager.parseModuleProp(
        """
        id=poco_f6_bypass
        version=v1.1.0
        versionCode=110
        """.trimIndent(),
      )

    assertNotNull(v100)
    assertEquals("v1.0.0", v100?.version)
    assertEquals(100, v100?.versionCode)
    assertNull(BypassModuleManager.parseModuleProp(""))

    val notInstalled =
      BypassModuleManager.resolveModuleInstallState(
        stagedProp = null,
        activeProp = null,
        rootMethod = RootInstallMethod.KSU_NEXT,
      )
    assertEquals(ModuleInstallState.NotInstalled(RootInstallMethod.KSU_NEXT), notInstalled)

    val pendingReboot =
      BypassModuleManager.resolveModuleInstallState(
        stagedProp = v110,
        activeProp = v100,
        rootMethod = RootInstallMethod.KSU_NEXT,
      )
    assertEquals(
      ModuleInstallState.PendingReboot(stagedVersion = "v1.1.0", stagedVersionCode = 110, activeVersion = "v1.0.0"),
      pendingReboot,
    )

    val updateAvailable =
      BypassModuleManager.resolveModuleInstallState(
        stagedProp = null,
        activeProp = v100,
        rootMethod = RootInstallMethod.KSU_NEXT,
        bundledVersionCode = 110,
      )
    assertEquals(
      ModuleInstallState.Installed(version = "v1.0.0", versionCode = 100, updateAvailable = true),
      updateAvailable,
    )

    val upToDate =
      BypassModuleManager.resolveModuleInstallState(
        stagedProp = null,
        activeProp = v110,
        rootMethod = RootInstallMethod.KSU_NEXT,
        bundledVersionCode = 110,
      )
    assertEquals(
      ModuleInstallState.Installed(version = "v1.1.0", versionCode = 110, updateAvailable = false),
      upToDate,
    )

    val v111 =
      BypassModuleManager.parseModuleProp(
        """
        id=poco_f6_bypass
        version=v1.1.1
        versionCode=111
        """.trimIndent(),
      )
    val v112 =
      BypassModuleManager.parseModuleProp(
        """
        id=poco_f6_bypass
        version=v1.1.2
        versionCode=112
        """.trimIndent(),
      )
    assertEquals(
      ModuleInstallState.Installed(version = "v1.1.1", versionCode = 111, updateAvailable = true),
      BypassModuleManager.resolveModuleInstallState(
        stagedProp = null,
        activeProp = v111,
        rootMethod = RootInstallMethod.KSU_NEXT,
      ),
    )
    assertEquals(
      ModuleInstallState.Installed(version = "v1.1.2", versionCode = 112, updateAvailable = false),
      BypassModuleManager.resolveModuleInstallState(
        stagedProp = null,
        activeProp = v112,
        rootMethod = RootInstallMethod.KSU_NEXT,
      ),
    )
  }

  @Test
  fun `bundled bypass module zip matches version constants and scripts pass syntax check`() {
    val zipFile =
      listOf(
        File("src/main/assets/${BypassModuleManager.ASSET_NAME}"),
        File("app/src/main/assets/${BypassModuleManager.ASSET_NAME}"),
      ).firstOrNull(File::exists)
    assertNotNull("Bundled zip asset not found", zipFile)

    ZipFile(zipFile!!).use { zip ->
      val prop = zip.getEntry("module.prop")?.let { entry ->
        zip.getInputStream(entry).bufferedReader().use { it.readText() }
      }.orEmpty()
      val parsedProp = BypassModuleManager.parseModuleProp(prop)
      assertNotNull(parsedProp)
      assertEquals(BypassModuleManager.MODULE_ID, parsedProp?.id)
      assertEquals(BypassModuleManager.BUNDLED_VERSION_NAME, parsedProp?.version)
      assertEquals(BypassModuleManager.BUNDLED_VERSION_CODE, parsedProp?.versionCode)

      val config = zip.getEntry("config.conf")?.let { entry ->
        zip.getInputStream(entry).bufferedReader().use { it.readText() }
      }.orEmpty()
      assertTrue(config.contains("POLL_INTERVAL=5"))
      assertTrue(config.contains("ACTIVE_BYPASS_POLL_INTERVAL=1"))

      fun readEntry(name: String): String =
        zip.getEntry(name)?.let { entry ->
          zip.getInputStream(entry).bufferedReader().use { it.readText() }
        }.orEmpty()

      val bypassd = readEntry("bypassd.sh")
      val service = readEntry("service.sh")
      val bypassctl = readEntry("system/bin/bypassctl")
      val uninstall = readEntry("uninstall.sh")

      assertTrue(bypassd.contains("ACTIVE_BYPASS_POLL_INTERVAL"))
      assertTrue(bypassd.contains("RETRY_FAST"))
      assertTrue(bypassctl.contains("ACTIVE_BYPASS_POLL_INTERVAL"))

      listOf(
        "bypassd.sh" to bypassd,
        "service.sh" to service,
        "system/bin/bypassctl" to bypassctl,
        "uninstall.sh" to uninstall,
      ).forEach { (name, script) ->
        assertTrue("$name must validate /proc cmdline via is_bypassd_pid", script.contains("is_bypassd_pid"))
      }

      if (File("/bin/sh").exists()) {
        listOf(
          "bypassd.sh" to bypassd,
          "service.sh" to service,
          "system/bin/bypassctl" to bypassctl,
          "uninstall.sh" to uninstall,
        ).forEach { (name, script) ->
          val process = ProcessBuilder("/bin/sh", "-n").redirectErrorStream(true).start()
          process.outputStream.bufferedWriter().use { it.write(script) }
          val output = process.inputStream.bufferedReader().readText()
          val exitCode = process.waitFor()
          assertEquals("sh -n failed for $name: $output", 0, exitCode)
        }
      }
    }
  }

  @Test
  fun `stale PID validation ignores unrelated live processes and matches real bypassd_sh`() {
    if (!File("/bin/sh").exists() || !File("/proc/self/cmdline").exists()) return
    val zipFile =
      listOf(
        File("src/main/assets/${BypassModuleManager.ASSET_NAME}"),
        File("app/src/main/assets/${BypassModuleManager.ASSET_NAME}"),
      ).firstOrNull(File::exists)
    assertNotNull("Bundled zip asset not found", zipFile)

    val bypassd: String
    val uninstall: String
    ZipFile(zipFile!!).use { zip ->
      bypassd = zip.getInputStream(zip.getEntry("bypassd.sh")).bufferedReader().use { it.readText() }
      uninstall = zip.getInputStream(zip.getEntry("uninstall.sh")).bufferedReader().use { it.readText() }
    }

    val helpersStart = bypassd.indexOf("is_uint() {")
    val helpersEnd = bypassd.indexOf("\nload_config() {")
    assertTrue("Could not extract is_uint/is_bypassd_pid helpers", helpersStart >= 0 && helpersEnd > helpersStart)
    val helpers = bypassd.substring(helpersStart, helpersEnd)

    val tempDir = File(System.getProperty("java.io.tmpdir"), "kernelman-pid-test-${System.nanoTime()}")
    val runDir = File(tempDir, "run").apply { mkdirs() }
    val uninstallScript = File(tempDir, "uninstall.sh").apply { writeText(uninstall) }
    val fakeBypassdScript = File(tempDir, "bypassd.sh").apply { writeText("echo $$\nsleep 30\n") }

    val unrelatedProc = ProcessBuilder("/bin/sh", "-c", "echo $$; exec sleep 30").start()
    val realBypassdProc = ProcessBuilder("/bin/sh", fakeBypassdScript.absolutePath).start()
    try {
      val unrelatedPid = unrelatedProc.inputStream.bufferedReader().readLine()?.trim()?.toLongOrNull()
      val realBypassdPid = realBypassdProc.inputStream.bufferedReader().readLine()?.trim()?.toLongOrNull()
      assertNotNull("Failed to read unrelated PID", unrelatedPid)
      assertNotNull("Failed to read bypassd.sh PID", realBypassdPid)
      File(runDir, "bypassd.pid").writeText("$unrelatedPid\n")

      // uninstall.sh must NOT kill an unrelated process whose PID is in run/bypassd.pid.
      val uninstallExit =
        ProcessBuilder("/bin/sh", uninstallScript.absolutePath)
          .redirectErrorStream(true)
          .start()
          .waitFor()
      assertEquals(0, uninstallExit)
      assertTrue("uninstall.sh killed unrelated live process!", unrelatedProc.isAlive)

      // is_bypassd_pid must reject unrelated live PID and accept a live bypassd.sh PID.
      val rejectCode =
        ProcessBuilder("/bin/sh", "-c", "$helpers\nis_bypassd_pid $unrelatedPid")
          .redirectErrorStream(true)
          .start()
          .waitFor()
      assertTrue("Expected is_bypassd_pid to reject unrelated PID $unrelatedPid", rejectCode != 0)

      val acceptCode =
        ProcessBuilder("/bin/sh", "-c", "$helpers\nis_bypassd_pid $realBypassdPid")
          .redirectErrorStream(true)
          .start()
          .waitFor()
      assertEquals("Expected is_bypassd_pid to accept bypassd.sh PID $realBypassdPid", 0, acceptCode)
    } finally {
      unrelatedProc.destroyForcibly()
      realBypassdProc.destroyForcibly()
      unrelatedProc.waitFor()
      realBypassdProc.waitFor()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `parseCrDroidChargingControlEnabled detects enabled disabled and absent dumpsys`() {
    val enabledDump =
      """
      LineageHealthService:
      ChargingControlController Configuration:
        Enabled: true
        Mode: 3
        Limit: 80
      """.trimIndent()
    assertTrue(BypassModuleManager.parseCrDroidChargingControlEnabled(enabledDump))

    val disabledDump =
      """
      LineageHealthService:
      ChargingControlController Configuration:
        Enabled: false
        Mode: 3
      """.trimIndent()
    assertFalse(BypassModuleManager.parseCrDroidChargingControlEnabled(disabledDump))

    val otherSectionEnabled =
      """
      LineageHealthService:
      FastChargeController Configuration:
        Enabled: true

      ChargingControlController Configuration:
        Enabled: false
      """.trimIndent()
    assertFalse(BypassModuleManager.parseCrDroidChargingControlEnabled(otherSectionEnabled))

    assertFalse(BypassModuleManager.parseCrDroidChargingControlEnabled(""))
  }

  @Test
  fun `isValidPackageName accepts valid Android packages and rejects shell injection`() {
    assertTrue(BypassApi.isValidPackageName("dev.nxnative.android.peanuts"))
    assertTrue(BypassApi.isValidPackageName("com.miHoYo.GenshinImpact"))
    assertTrue(BypassApi.isValidPackageName("org.ppsspp.ppsspp_gold"))
    assertTrue(BypassApi.isValidPackageName("com.example.app-1"))

    assertFalse(BypassApi.isValidPackageName(""))
    assertFalse(BypassApi.isValidPackageName("nodotpackage"))
    assertFalse(BypassApi.isValidPackageName(".leading.dot"))
    assertFalse(BypassApi.isValidPackageName("trailing.dot."))
    assertFalse(BypassApi.isValidPackageName("com..double"))
    assertFalse(BypassApi.isValidPackageName("com.foo; rm -rf /"))
    assertFalse(BypassApi.isValidPackageName("com.foo'bar"))
    assertFalse(BypassApi.isValidPackageName("com.foo$(id)"))
    assertFalse(BypassApi.isValidPackageName("com.foo bar"))
  }

  @Test
  fun `thermal snapshot and overlay preferences support bypass status`() {
    val snapshot =
      ThermalApi.parseSnapshot(
        raw = "BAT|82|Charging|4200000|1700|395|0|1",
        timestampMs = 1234L,
      )
    val bat = snapshot.battery
    assertNotNull(bat)
    assertEquals(true, bat?.usbOnline)
    assertEquals(0L, bat?.constantChargeCurrentUa)
    assertEquals(1700L, bat?.rawCurrentUa)

    val encoded = encodeOverlayItems(listOf(OverlayMetricItem.CPU_TEMP, OverlayMetricItem.BYPASS_STATUS))
    val decoded = decodeOverlayItems(encoded)
    assertEquals(listOf(OverlayMetricItem.CPU_TEMP, OverlayMetricItem.BYPASS_STATUS), decoded)
  }
}
