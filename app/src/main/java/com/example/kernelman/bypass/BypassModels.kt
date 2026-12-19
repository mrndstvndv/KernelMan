package com.example.kernelman.bypass

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class BypassMode(val cliValue: String, val label: String) {
  OFF("off", "Normal"),
  ON("on", "Manual"),
  LIMIT("limit", "Charge Limit");

  companion object {
    fun fromCliValue(raw: String): BypassMode =
      entries.firstOrNull { it.cliValue.equals(raw.trim(), ignoreCase = true) } ?: OFF
  }
}

enum class RootInstallMethod(val displayName: String) {
  KSU_NEXT("KernelSU / KernelSU-Next"),
  APATCH("APatch"),
  MAGISK("Magisk"),
}

data class ModulePropInfo(
  val id: String?,
  val version: String,
  val versionCode: Int,
)

sealed interface ModuleInstallState {
  data class NotInstalled(
    val rootMethod: RootInstallMethod?,
  ) : ModuleInstallState

  data class PendingReboot(
    val stagedVersion: String,
    val stagedVersionCode: Int,
    val activeVersion: String? = null,
  ) : ModuleInstallState

  data class Installed(
    val version: String,
    val versionCode: Int,
    val updateAvailable: Boolean,
    val isDisabled: Boolean = false,
    val isPendingRemove: Boolean = false,
  ) : ModuleInstallState
}

@Serializable
data class BypassStatus(
  @SerialName("usb_online") val usbOnline: Int = 0,
  @SerialName("status") val status: String = "Unknown",
  @SerialName("capacity") val capacity: Int = 0,
  @SerialName("temp_tenth") val tempTenth: Int = 0,
  @SerialName("temp_c") val tempC: String = "0.0",
  @SerialName("current_ua") val currentUa: Long = 0L,
  @SerialName("current_ma") val currentMa: Int = 0,
  @SerialName("flow_label") val flowLabel: String = "Idle",
  @SerialName("voltage_uv") val voltageUv: Long = 0L,
  @SerialName("voltage_v") val voltageV: String = "0.000",
  @SerialName("power_mw") val powerMw: Int = 0,
  @SerialName("power_w") val powerW: String = "0.00",
  @SerialName("fcc_ua") val fccUa: Long = 0L,
  @SerialName("real_type") val realType: String = "Unknown",
  @SerialName("daemon_running") val daemonRunning: Int = 0,
  @SerialName("daemon_pid") val daemonPid: Int = 0,
  @SerialName("bypass_active") val bypassActive: Int = 0,
  @SerialName("bypass_now") val bypassNow: Int = 0,
  @SerialName("reason") val reason: String = "none",
  @SerialName("thermal_paused") val thermalPaused: Int = 0,
  @SerialName("fallback_lock") val fallbackLock: Int = 0,
  @SerialName("mode") val mode: String = "off",
  @SerialName("charge_limit") val chargeLimit: Int = 80,
  @SerialName("resume_limit") val resumeLimit: Int = 77,
  @SerialName("max_temp_c") val maxTempC: Int = 42,
  @SerialName("resume_temp_c") val resumeTempC: Int = 38,
  @SerialName("poll_interval") val pollInterval: Int = 5,
  @SerialName("bypass_fcc") val bypassFcc: Int = 0,
  @SerialName("module_version_code") val moduleVersionCode: Int = 0,
  @SerialName("auto_game_bypass") val autoGameBypass: Int = 0,
  @SerialName("game_packages") val gamePackages: String = "",
  @SerialName("moddir") val moddir: String = "",
) {
  val isUsbOnline: Boolean
    get() = usbOnline == 1

  val isDaemonRunning: Boolean
    get() = daemonRunning == 1

  val isBypassActive: Boolean
    get() = bypassActive == 1

  val isBypassNow: Boolean
    get() = bypassNow == 1

  val isThermalPaused: Boolean
    get() = thermalPaused == 1

  val isFallbackLocked: Boolean
    get() = fallbackLock == 1

  val isAutoGameBypassEnabled: Boolean
    get() = autoGameBypass == 1

  val isReadOnlyFallback: Boolean
    get() = moddir.isBlank()

  val bypassMode: BypassMode
    get() = BypassMode.fromCliValue(mode)

  val gamePackageList: List<String>
    get() =
      gamePackages
        .split(' ', ',', '\t', '\n')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
}

data class InstalledAppInfo(
  val packageName: String,
  val label: String,
  val isGame: Boolean,
)

data class BypassUiState(
  val isLoading: Boolean = true,
  val isActionInFlight: Boolean = false,
  val moduleState: ModuleInstallState = ModuleInstallState.NotInstalled(rootMethod = null),
  val status: BypassStatus? = null,
  val crDroidConflictDetected: Boolean = false,
  val installedApps: List<InstalledAppInfo> = emptyList(),
  val isLoadingApps: Boolean = false,
  val daemonLogTail: String = "",
  val isLoadingLog: Boolean = false,
  val showRebootPrompt: Boolean = false,
  val errorMessage: String? = null,
) {
  val isModuleActive: Boolean
    get() =
      when (val state = moduleState) {
        is ModuleInstallState.Installed -> !state.isDisabled && !state.isPendingRemove
        is ModuleInstallState.PendingReboot -> state.activeVersion != null
        is ModuleInstallState.NotInstalled -> false
      }

  val supportsConfigCli: Boolean
    get() {
      val installedVersion = (moduleState as? ModuleInstallState.Installed)?.versionCode ?: 0
      val reportedVersion = status?.moduleVersionCode ?: 0
      return maxOf(installedVersion, reportedVersion) >= 110
    }
}

sealed interface BypassError {
  val summary: String

  data object RootUnavailable : BypassError {
    override val summary = "Bypass charging requires root access."
  }

  data class CommandFailed(
    val command: String,
    val exitCode: Int,
    val stderr: String,
  ) : BypassError {
    override val summary =
      stderr.ifBlank { "Command failed (exit=$exitCode)." }
  }

  data class InvalidInput(override val summary: String) : BypassError

  data class Unknown(val throwable: Throwable) : BypassError {
    override val summary = throwable.message ?: "Unknown bypass charging error."
  }
}

class BypassException(
  val error: BypassError,
  cause: Throwable? = null,
) : Exception(error.summary, cause)
