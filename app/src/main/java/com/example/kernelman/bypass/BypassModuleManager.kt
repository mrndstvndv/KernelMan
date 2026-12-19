package com.example.kernelman.bypass

import android.content.Context
import android.util.Log
import com.example.kernelman.cpu.CpuError
import com.example.kernelman.cpu.CpuException
import com.example.kernelman.cpu.RootShell
import com.example.kernelman.cpu.ShellResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object BypassModuleManager {
  private const val tag = "BypassModuleManager"

  const val MODULE_ID = "poco_f6_bypass"
  const val BUNDLED_VERSION_NAME = "v1.1.0"
  const val BUNDLED_VERSION_CODE = 110
  const val ASSET_NAME = "poco-f6-bypass-module.zip"

  const val ACTIVE_MODULE_DIR = "/data/adb/modules/$MODULE_ID"
  const val STAGED_MODULE_DIR = "/data/adb/modules_update/$MODULE_ID"
  const val FCC_NODE = "/sys/class/power_supply/battery/constant_charge_current"
  const val DEFAULT_FCC = 6_000_000

  private const val KSU_BIN = "/data/adb/ksu/bin/ksud"
  private const val APATCH_BIN = "/data/adb/ap/bin/apd"

  private val inspectCommand =
    """
    echo "===ROOT==="
    if [ -x "$KSU_BIN" ]; then
      echo "KSU_NEXT"
    elif [ -x "$APATCH_BIN" ]; then
      echo "APATCH"
    elif command -v magisk >/dev/null 2>&1; then
      echo "MAGISK"
    else
      echo "NONE"
    fi
    echo "===STAGED_PROP==="
    [ -f "$STAGED_MODULE_DIR/module.prop" ] && cat "$STAGED_MODULE_DIR/module.prop" 2>/dev/null
    echo "===ACTIVE_PROP==="
    [ -f "$ACTIVE_MODULE_DIR/module.prop" ] && cat "$ACTIVE_MODULE_DIR/module.prop" 2>/dev/null
    echo "===FLAGS==="
    [ -f "$ACTIVE_MODULE_DIR/disable" ] && echo "DISABLED"
    [ -f "$ACTIVE_MODULE_DIR/remove" ] && echo "REMOVE"
    true
    """.trimIndent()

  suspend fun detectInstaller(): RootInstallMethod? {
    val result =
      runRoot(
        """
        if [ -x "$KSU_BIN" ]; then
          echo "KSU_NEXT"
        elif [ -x "$APATCH_BIN" ]; then
          echo "APATCH"
        elif command -v magisk >/dev/null 2>&1; then
          echo "MAGISK"
        fi
        """.trimIndent(),
      )
    return parseRootMethod(result.stdout)
  }

  suspend fun getModuleState(): ModuleInstallState {
    val result = runRoot(inspectCommand)
    val sections = splitSections(result.stdout)
    val rootMethod = parseRootMethod(sections["ROOT"].orEmpty())
    val stagedProp = parseModuleProp(sections["STAGED_PROP"].orEmpty())
    val activeProp = parseModuleProp(sections["ACTIVE_PROP"].orEmpty())
    val flags = sections["FLAGS"].orEmpty().lineSequence().map(String::trim).toSet()
    return resolveModuleInstallState(
      stagedProp = stagedProp,
      activeProp = activeProp,
      rootMethod = rootMethod,
      isDisabled = "DISABLED" in flags,
      isPendingRemove = "REMOVE" in flags,
    )
  }

  suspend fun installModule(context: Context): ModuleInstallState {
    val installer =
      detectInstaller()
        ?: throw BypassException(
          BypassError.InvalidInput("No supported root module installer (KernelSU, APatch, or Magisk) detected."),
        )

    val cacheZip = File(context.cacheDir, ASSET_NAME)
    try {
      withContext(Dispatchers.IO) {
        context.assets.open(ASSET_NAME).use { input ->
          cacheZip.outputStream().use { output ->
            input.copyTo(output)
          }
        }
        cacheZip.setReadable(true, false)
      }

      val quotedPath = shellSingleQuote(cacheZip.absolutePath)
      val installCmd =
        when (installer) {
          RootInstallMethod.KSU_NEXT -> "$KSU_BIN module install $quotedPath"
          RootInstallMethod.APATCH -> "$APATCH_BIN module install $quotedPath"
          RootInstallMethod.MAGISK -> "magisk --install-module $quotedPath"
        }

      val result = runRoot(installCmd, logOutput = true)
      if (result.exitCode != 0) {
        val detail =
          listOf(result.stderr, result.stdout)
            .filter(String::isNotBlank)
            .joinToString("\n")
            .ifBlank { "Module installation failed (exit=${result.exitCode})." }
        throw BypassException(BypassError.CommandFailed(installCmd, result.exitCode, detail))
      }

      return getModuleState()
    } finally {
      withContext(Dispatchers.IO) {
        runCatching { if (cacheZip.exists()) cacheZip.delete() }
      }
    }
  }

  suspend fun uninstallModule(): ModuleInstallState {
    val installer = detectInstaller()
    val uninstallCmd =
      when (installer) {
        RootInstallMethod.KSU_NEXT -> "$KSU_BIN module uninstall $MODULE_ID || touch $ACTIVE_MODULE_DIR/remove"
        RootInstallMethod.APATCH -> "$APATCH_BIN module uninstall $MODULE_ID || touch $ACTIVE_MODULE_DIR/remove"
        RootInstallMethod.MAGISK, null -> "touch $ACTIVE_MODULE_DIR/remove"
      }

    // Safety guard: always restore normal charging immediately when uninstalling
    val fullCmd =
      """
      $uninstallCmd
      if [ -w "$FCC_NODE" ]; then
        printf '%s\n' "$DEFAULT_FCC" > "$FCC_NODE" 2>/dev/null || true
      fi
      """.trimIndent()

    val result = runRoot(fullCmd, logOutput = true)
    if (result.exitCode != 0) {
      throw BypassException(BypassError.CommandFailed(fullCmd, result.exitCode, result.stderr))
    }
    return getModuleState()
  }

  suspend fun rebootDevice() {
    val result = runRoot("svc power reboot || reboot", logOutput = true)
    if (result.exitCode != 0) {
      throw BypassException(BypassError.CommandFailed("svc power reboot", result.exitCode, result.stderr))
    }
  }

  suspend fun checkCrDroidChargingControlEnabled(): Boolean =
    try {
      val result = runRoot("dumpsys lineagehealth 2>/dev/null || true")
      parseCrDroidChargingControlEnabled(result.stdout)
    } catch (e: BypassException) {
      if (e.error is BypassError.RootUnavailable) throw e
      Log.w(tag, "checkCrDroidChargingControlEnabled() failed: ${e.message}")
      false
    }

  internal fun parseModuleProp(raw: String): ModulePropInfo? {
    if (raw.isBlank()) return null
    val map = mutableMapOf<String, String>()
    raw.lineSequence().forEach { line ->
      val trimmed = line.trim()
      if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
      val idx = trimmed.indexOf('=')
      if (idx <= 0) return@forEach
      val key = trimmed.substring(0, idx).trim()
      val value = trimmed.substring(idx + 1).trim()
      map[key] = value
    }
    val version = map["version"]?.takeIf(String::isNotBlank) ?: return null
    val versionCode = map["versionCode"]?.toIntOrNull() ?: return null
    return ModulePropInfo(
      id = map["id"],
      version = version,
      versionCode = versionCode,
    )
  }

  internal fun resolveModuleInstallState(
    stagedProp: ModulePropInfo?,
    activeProp: ModulePropInfo?,
    rootMethod: RootInstallMethod?,
    isDisabled: Boolean = false,
    isPendingRemove: Boolean = false,
    bundledVersionCode: Int = BUNDLED_VERSION_CODE,
  ): ModuleInstallState {
    if (stagedProp != null) {
      return ModuleInstallState.PendingReboot(
        stagedVersion = stagedProp.version,
        stagedVersionCode = stagedProp.versionCode,
        activeVersion = activeProp?.version,
      )
    }
    if (activeProp != null) {
      return ModuleInstallState.Installed(
        version = activeProp.version,
        versionCode = activeProp.versionCode,
        updateAvailable = activeProp.versionCode < bundledVersionCode,
        isDisabled = isDisabled,
        isPendingRemove = isPendingRemove,
      )
    }
    return ModuleInstallState.NotInstalled(rootMethod = rootMethod)
  }

  internal fun parseCrDroidChargingControlEnabled(dumpsysOutput: String): Boolean {
    if (dumpsysOutput.isBlank()) return false
    var inConfigSection = false
    for (rawLine in dumpsysOutput.lineSequence()) {
      val trimmed = rawLine.trim()
      if (trimmed.isEmpty()) {
        if (inConfigSection) inConfigSection = false
        continue
      }
      if (trimmed.startsWith("ChargingControlController Configuration", ignoreCase = true)) {
        inConfigSection = true
        continue
      }
      if (inConfigSection) {
        if (trimmed.endsWith(":") && !trimmed.startsWith("Enabled", ignoreCase = true)) {
          inConfigSection = false
          continue
        }
        val match = Regex("^Enabled\\s*:\\s*(true|false)$", RegexOption.IGNORE_CASE).matchEntire(trimmed)
        if (match != null) {
          return match.groupValues[1].equals("true", ignoreCase = true)
        }
      }
    }
    return false
  }

  internal fun parseRootMethod(raw: String): RootInstallMethod? =
    when (raw.trim()) {
      "KSU_NEXT" -> RootInstallMethod.KSU_NEXT
      "APATCH" -> RootInstallMethod.APATCH
      "MAGISK" -> RootInstallMethod.MAGISK
      else -> null
    }

  private fun splitSections(raw: String): Map<String, String> {
    val result = mutableMapOf<String, StringBuilder>()
    var currentKey: String? = null
    raw.lineSequence().forEach { line ->
      val trimmed = line.trim()
      if (trimmed.startsWith("===") && trimmed.endsWith("===") && trimmed.length > 6) {
        val key = trimmed.removePrefix("===").removeSuffix("===")
        currentKey = key
        result.putIfAbsent(key, StringBuilder())
      } else {
        currentKey?.let { key -> result[key]?.appendLine(line) }
      }
    }
    return result.mapValues { it.value.toString().trim() }
  }

  private fun shellSingleQuote(value: String): String =
    "'${value.replace("'", "'\"'\"'")}'"

  private suspend fun runRoot(command: String, logOutput: Boolean = false): ShellResult =
    try {
      RootShell.run(command, logOutput = logOutput)
    } catch (exception: CpuException) {
      when (exception.error) {
        CpuError.RootUnavailable -> throw BypassException(BypassError.RootUnavailable, exception)
        else -> throw BypassException(BypassError.Unknown(exception), exception)
      }
    }
}
