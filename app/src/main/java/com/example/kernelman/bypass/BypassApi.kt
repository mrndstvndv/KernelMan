package com.example.kernelman.bypass

import android.util.Log
import com.example.kernelman.cpu.CpuError
import com.example.kernelman.cpu.CpuException
import com.example.kernelman.cpu.RootShell
import com.example.kernelman.cpu.ShellResult
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

object BypassApi {
  private const val tag = "BypassApi"

  const val BYPASSCTL_PATH = "${BypassModuleManager.ACTIVE_MODULE_DIR}/system/bin/bypassctl"
  const val DAEMON_LOG_PATH = "${BypassModuleManager.ACTIVE_MODULE_DIR}/run/bypassd.log"

  private val packageRegex = Regex("^[A-Za-z0-9._-]+$")
  private val json =
    Json {
      ignoreUnknownKeys = true
      isLenient = true
      coerceInputValues = true
    }

  // Strictly read-only, whitelisted sysfs nodes (never touch unknown /sys/class/qcom-battery nodes)
  private val fallbackTelemetryCommand =
    """
    online=""; status=""; cap=""; temp=""; curr=""; volt=""; fcc=""; rtype=""
    read -r online < /sys/class/power_supply/usb/online 2>/dev/null
    read -r status < /sys/class/power_supply/battery/status 2>/dev/null
    read -r cap < /sys/class/power_supply/battery/capacity 2>/dev/null
    read -r temp < /sys/class/power_supply/battery/temp 2>/dev/null
    read -r curr < /sys/class/power_supply/battery/current_now 2>/dev/null
    read -r volt < /sys/class/power_supply/battery/voltage_now 2>/dev/null
    read -r fcc < /sys/class/power_supply/battery/constant_charge_current 2>/dev/null
    read -r rtype < /sys/class/qcom-battery/real_type 2>/dev/null
    echo "ONLINE|${'$'}online"
    echo "STATUS|${'$'}status"
    echo "CAP|${'$'}cap"
    echo "TEMP|${'$'}temp"
    echo "CURR|${'$'}curr"
    echo "VOLT|${'$'}volt"
    echo "FCC|${'$'}fcc"
    echo "RTYPE|${'$'}rtype"
    true
    """.trimIndent()

  fun isValidPackageName(pkg: String): Boolean {
    val trimmed = pkg.trim()
    if (trimmed.isEmpty() || trimmed.length > 256) return false
    if (!packageRegex.matches(trimmed)) return false
    if (!trimmed.contains('.')) return false
    if (trimmed.startsWith('.') || trimmed.endsWith('.') || trimmed.startsWith('-') || trimmed.contains("..")) {
      return false
    }
    return true
  }

  suspend fun fetchStatus(useModuleCli: Boolean): BypassStatus =
    withContext(Dispatchers.Default) {
      if (useModuleCli) {
        val result = runRoot("/system/bin/sh $BYPASSCTL_PATH json")
        if (result.exitCode == 0 && result.stdout.trim().startsWith("{")) {
          return@withContext parseStatusJson(result.stdout)
        }
        Log.w(tag, "bypassctl json unavailable (exit=${result.exitCode}, stderr=${result.stderr}); falling back to sysfs")
      }
      fetchFallbackStatus()
    }

  suspend fun fetchFallbackStatus(): BypassStatus =
    withContext(Dispatchers.Default) {
      val result = runRoot(fallbackTelemetryCommand)
      ensureSuccess(result)
      parseFallbackSysfs(result.stdout)
    }

  suspend fun setManualBypass(enabled: Boolean): String {
    val arg = if (enabled) "on" else "off"
    val result = runCtl(arg)
    return result.stdout.ifBlank { if (enabled) "Manual bypass enabled" else "Manual bypass disabled" }
  }

  suspend fun setChargeLimit(limitPct: Int): String {
    if (limitPct !in 50..95) {
      throw BypassException(BypassError.InvalidInput("Charge limit must be between 50% and 95%."))
    }
    val result = runCtl("limit $limitPct")
    return result.stdout.ifBlank { "Charge limit set to $limitPct%" }
  }

  suspend fun setAutoGameBypass(enabled: Boolean): String {
    val arg = if (enabled) "on" else "off"
    val result = runCtl("game $arg")
    return result.stdout.ifBlank { if (enabled) "Auto game bypass enabled" else "Auto game bypass disabled" }
  }

  suspend fun addGamePackage(pkg: String): String {
    val clean = pkg.trim()
    if (!isValidPackageName(clean)) {
      throw BypassException(BypassError.InvalidInput("Invalid package name: $clean"))
    }
    val result = runCtl("game add '$clean'")
    return result.stdout.ifBlank { "Added $clean" }
  }

  suspend fun removeGamePackage(pkg: String): String {
    val clean = pkg.trim()
    if (!isValidPackageName(clean)) {
      throw BypassException(BypassError.InvalidInput("Invalid package name: $clean"))
    }
    val result = runCtl("game rm '$clean'")
    return result.stdout.ifBlank { "Removed $clean" }
  }

  suspend fun setConfigValue(key: String, value: Int): String {
    when (key) {
      "MAX_TEMP_C" ->
        if (value !in 36..45) {
          throw BypassException(BypassError.InvalidInput("Max temperature cutoff must be 36–45 °C."))
        }
      "RESUME_TEMP_C" ->
        if (value !in 30..42) {
          throw BypassException(BypassError.InvalidInput("Resume temperature must be 30–42 °C."))
        }
      "POLL_INTERVAL" ->
        if (value !in 2..15) {
          throw BypassException(BypassError.InvalidInput("Poll interval must be 2–15 seconds."))
        }
      "BYPASS_FCC" ->
        if (value !in 0..500_000) {
          throw BypassException(BypassError.InvalidInput("Bypass FCC floor must be 0–500,000 µA."))
        }
      else -> throw BypassException(BypassError.InvalidInput("Unsupported config key: $key"))
    }
    val result = runCtl("config set $key $value")
    return result.stdout.ifBlank { "Updated $key=$value" }
  }

  suspend fun emergencyRestore(): String {
    // Prefer bypassctl restore; if module isn't active, restore FCC directly as a safety guard
    val result =
      runRoot(
        """
        if [ -f "$BYPASSCTL_PATH" ]; then
          /system/bin/sh "$BYPASSCTL_PATH" restore
        elif [ -w "${BypassModuleManager.FCC_NODE}" ]; then
          printf '%s\n' "${BypassModuleManager.DEFAULT_FCC}" > "${BypassModuleManager.FCC_NODE}"
          echo "Emergency restore complete: constant_charge_current=${BypassModuleManager.DEFAULT_FCC}"
        else
          echo "Unable to restore: sysfs node not writable" >&2
          exit 1
        fi
        """.trimIndent(),
        logOutput = true,
      )
    ensureSuccess(result)
    return result.stdout.ifBlank { "Emergency restore complete" }
  }

  suspend fun startDaemon(): String {
    val result = runCtl("daemon start")
    return result.stdout.ifBlank { "Daemon started" }
  }

  suspend fun stopDaemon(): String {
    val result = runCtl("daemon stop")
    return result.stdout.ifBlank { "Daemon stopped" }
  }

  suspend fun fetchDaemonLogTail(lines: Int = 30): String {
    val safeLines = lines.coerceIn(5, 200)
    val result = runRoot("tail -n $safeLines '$DAEMON_LOG_PATH' 2>/dev/null || true")
    return result.stdout
  }

  internal fun parseStatusJson(rawJson: String): BypassStatus {
    val trimmed = rawJson.trim()
    if (trimmed.isEmpty()) {
      throw BypassException(BypassError.InvalidInput("Empty JSON response from bypassctl."))
    }
    return try {
      json.decodeFromString(BypassStatus.serializer(), trimmed)
    } catch (throwable: Throwable) {
      throw BypassException(BypassError.Unknown(throwable), throwable)
    }
  }

  internal fun parseFallbackSysfs(raw: String): BypassStatus {
    val fields = mutableMapOf<String, String>()
    raw.lineSequence().forEach { line ->
      val idx = line.indexOf('|')
      if (idx > 0) {
        fields[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
      }
    }

    val online = fields["ONLINE"]?.toIntOrNull() ?: 0
    val status = fields["STATUS"]?.ifBlank { "Unknown" } ?: "Unknown"
    val capacity = fields["CAP"]?.toIntOrNull() ?: 0
    val tempTenth = fields["TEMP"]?.toIntOrNull() ?: 0
    val currentUa = fields["CURR"]?.toLongOrNull() ?: 0L
    val voltageUv = fields["VOLT"]?.toLongOrNull() ?: 0L
    val fccUa = fields["FCC"]?.toLongOrNull() ?: 0L
    val realType = fields["RTYPE"]?.ifBlank { "Unknown" } ?: "Unknown"

    val currentMa = (currentUa / 1000L).toInt()
    val absMa = abs(currentMa)
    val voltageMv = voltageUv / 1000L
    val powerMw = ((voltageMv * absMa) / 1000L).toInt()
    val powerW = String.format(Locale.US, "%.2f", (voltageMv * absMa) / 1_000_000.0)
    val voltageV = String.format(Locale.US, "%.3f", voltageUv / 1_000_000.0)
    val tempC = String.format(Locale.US, "%.1f", tempTenth / 10.0)

    val bypassNow = if (online == 1 && fccUa == 0L) 1 else 0
    val flowLabel =
      when {
        online == 1 && fccUa == 0L && absMa <= 50 -> "Bypass"
        currentUa < 0L -> "Charging"
        currentUa > 0L -> "Discharging"
        else -> "Idle"
      }

    return BypassStatus(
      usbOnline = online,
      status = status,
      capacity = capacity,
      tempTenth = tempTenth,
      tempC = tempC,
      currentUa = currentUa,
      currentMa = currentMa,
      flowLabel = flowLabel,
      voltageUv = voltageUv,
      voltageV = voltageV,
      powerMw = powerMw,
      powerW = powerW,
      fccUa = fccUa,
      realType = realType,
      daemonRunning = 0,
      daemonPid = 0,
      bypassActive = 0,
      bypassNow = bypassNow,
      reason = if (online == 1) "readonly" else "unplugged",
      moddir = "",
    )
  }

  private suspend fun runCtl(args: String): ShellResult {
    val cmd = "/system/bin/sh $BYPASSCTL_PATH $args"
    val result = runRoot(cmd, logOutput = true)
    ensureSuccess(result)
    return result
  }

  private suspend fun runRoot(command: String, logOutput: Boolean = false): ShellResult =
    try {
      RootShell.run(command, logOutput = logOutput)
    } catch (exception: CpuException) {
      when (exception.error) {
        CpuError.RootUnavailable -> throw BypassException(BypassError.RootUnavailable, exception)
        else -> throw BypassException(BypassError.Unknown(exception), exception)
      }
    }

  private fun ensureSuccess(result: ShellResult) {
    if (result.exitCode != 0) {
      val detail = result.stderr.ifBlank { result.stdout }
      throw BypassException(
        BypassError.CommandFailed(
          command = result.command,
          exitCode = result.exitCode,
          stderr = detail,
        ),
      )
    }
  }
}
