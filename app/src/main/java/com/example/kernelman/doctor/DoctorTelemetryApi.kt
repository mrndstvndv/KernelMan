package com.example.kernelman.doctor

import android.util.Log
import com.example.kernelman.cpu.CpuError
import com.example.kernelman.cpu.CpuException
import com.example.kernelman.cpu.RootShell
import com.example.kernelman.cpu.ShellResult
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DoctorTelemetryApi {
  private const val tag = "DoctorTelemetryApi"
  private const val USER_HZ = 100.0

  internal const val SECTION_CPU = "===DOCTOR_CPU==="
  internal const val SECTION_SF = "===DOCTOR_SF==="
  internal const val SECTION_LOGCAT_S = "===DOCTOR_LOGCAT_S==="
  internal const val SECTION_LOGCAT_RECENT = "===DOCTOR_LOGCAT_RECENT==="
  internal const val SECTION_SENSORS = "===DOCTOR_SENSORS==="
  internal const val SECTION_PIDS = "===DOCTOR_PIDS==="
  internal const val SECTION_SVC = "===DOCTOR_SVC==="

  private val whitespaceRegex = Regex("\\s+")
  private val logcatSectionHeaderRegex = Regex("^Chattiest\\s+(UIDs|PIDs)\\b", RegexOption.IGNORE_CASE)
  private val logcatStopSectionRegex =
    Regex("^(Chattiest|Logging|main|radio|events|system|crash|stats|security|kernel|Total)\\b", RegexOption.IGNORE_CASE)
  private val logcatChangeTokenRegex = Regex("^[+-]?[0-9]+(?:\\.[0-9]+)?[%X]$", RegexOption.IGNORE_CASE)
  private val sizeWithUnitRegex = Regex("^([0-9]+(?:\\.[0-9]+)?)\\s*(B|KiB|KB|K|MiB|MB|M|GiB|GB|G)?$", RegexOption.IGNORE_CASE)
  private val threadtimeRegex =
    Regex("^\\d{2}-\\d{2}\\s+(\\d{2}):(\\d{2}):(\\d{2})\\.(\\d{3})\\s+\\d+\\s+\\d+\\s+[VDIWEFA]\\s+([^:]+?)\\s*:\\s*(.*)$")
  private val highRateVoteRegex = Regex("(Cat::High|FrameRateCategory::High)")
  private val rectFourIntsRegex = Regex("\\|\\s*(\\d+)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)\\s*\\|")
  private val connectionHeaderRegex = Regex("^Connection Number:\\s*(\\d+)")
  private val directConnectionsHeaderRegex = Regex("^\\d+\\s+direct\\s+connection", RegexOption.IGNORE_CASE)
  private val uidRegex = Regex("\\buid(?:\\s*[=:]\\s*|\\s+)(\\d+)", RegexOption.IGNORE_CASE)
  private val pidRegex = Regex("\\bpid(?:\\s*[=:]\\s*|\\s+)(\\d+)", RegexOption.IGNORE_CASE)
  private val packageEqRegex = Regex("(?:package|mPackageName)\\s*[=:]\\s*([^\\s,)]+)", RegexOption.IGNORE_CASE)
  private val clientPidPackageRegex = Regex("^(?:[A-Za-z0-9_]+_)?client_pid_(\\d+)$", RegexOption.IGNORE_CASE)
  private val handleRegex = Regex("handle\\s*=\\s*(0x[0-9a-fA-F]+|\\d+)", RegexOption.IGNORE_CASE)
  private val leadingHandleRegex = Regex("^(0x[0-9a-fA-F]+)\\)")
  private val trailingHandleBeforePipeRegex = Regex("\\b(0x[0-9a-fA-F]+)\\s*\\|")
  private val trailingHexHandleRegex = Regex("\\s+0x[0-9a-fA-F]+$", RegexOption.IGNORE_CASE)
  private val deviceSelectedSamplingMsRegex =
    Regex("sampling_period\\(ms\\)\\s*=\\s*\\{[^}]*\\},?\\s*selected\\s*=\\s*([0-9]+(?:\\.[0-9]+)?)\\s*ms", RegexOption.IGNORE_CASE)
  private val samplingMsRegex = Regex("sampling_period(?:\\(ms\\))?\\s*[=:]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*ms", RegexOption.IGNORE_CASE)
  private val samplingUsRegex = Regex("sampling_period(?:\\(us\\))?\\s*[=:]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*us", RegexOption.IGNORE_CASE)
  private val periodRateHzRegex = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*Hz", RegexOption.IGNORE_CASE)
  private val activeSensorSummaryRegex =
    Regex("^(.+?)\\s*\\(handle=(0x[0-9a-fA-F]+|\\d+),\\s*connections=(\\d+)\\)")
  private val psRowRegex = Regex("^\\s*(\\d+)\\s+(.+)$")

  private val alsTokens = listOf("ambient light", "tsl2522", "light sensor", "stk3", "_als", " als", "als_")
  private val vendorAlsClients = listOf("displayfeature", "citsensorservice", "xiaomi.sensor", "cit")

  suspend fun readServiceStates(
    mitigations: List<VendorServiceMitigation> = DoctorMitigations.all,
  ): Map<String, VendorServiceState> = readServiceStates(mitigations, ::runRoot)

  internal suspend fun readServiceStates(
    mitigations: List<VendorServiceMitigation>,
    runner: suspend (String) -> ShellResult,
  ): Map<String, VendorServiceState> {
    val validMitigations = mitigations.filter { DoctorMitigations.isValidServiceName(it.serviceName) }
    if (validMitigations.isEmpty()) return emptyMap()
    return try {
      val command = buildServiceStatesCommand(validMitigations)
      val result = withContext(Dispatchers.IO) { runner(command) }
      ensureSuccess(result)
      parseServiceStatesOutput(result.stdout)
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      logError("readServiceStates() failed", throwable)
      throw asCpuOrOriginal(throwable)
    }
  }

  suspend fun setVendorServiceRunning(
    serviceName: String,
    start: Boolean,
  ): VendorServiceState = setVendorServiceRunning(serviceName, start, ::runRoot)

  internal suspend fun setVendorServiceRunning(
    serviceName: String,
    start: Boolean,
    runner: suspend (String) -> ShellResult,
  ): VendorServiceState {
    require(DoctorMitigations.isValidServiceName(serviceName)) {
      "Invalid vendor service name: $serviceName"
    }
    return try {
      val command = buildSetServiceCommand(serviceName, start)
      val result = withContext(Dispatchers.IO) { runner(command) }
      ensureSuccess(result)
      parseServiceStatesOutput(result.stdout)[serviceName] ?: VendorServiceState.UNKNOWN
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      logError("setVendorServiceRunning($serviceName, start=$start) failed", throwable)
      throw asCpuOrOriginal(throwable)
    }
  }

  suspend fun sampleDisplayCpu(): DisplayCpuSample = sampleDisplayCpu(::runRoot)

  internal suspend fun sampleDisplayCpu(runner: suspend (String) -> ShellResult): DisplayCpuSample =
    try {
      val command = buildDisplayCpuCommand()
      val result = withContext(Dispatchers.IO) { runner(command) }
      ensureSuccess(result)
      parseDisplayCpuSample(result.stdout)
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      logError("sampleDisplayCpu() failed", throwable)
      throw asCpuOrOriginal(throwable)
    }

  suspend fun runDiagnosticScan(
    mitigations: List<VendorServiceMitigation> = DoctorMitigations.all,
  ): Pair<DoctorScanSnapshot, Map<String, VendorServiceState>> = runDiagnosticScan(mitigations, ::runRoot)

  internal suspend fun runDiagnosticScan(
    mitigations: List<VendorServiceMitigation>,
    runner: suspend (String) -> ShellResult,
  ): Pair<DoctorScanSnapshot, Map<String, VendorServiceState>> =
    try {
      val command = buildDiagnosticScanCommand(mitigations)
      val result = withContext(Dispatchers.IO) { runner(command) }
      ensureSuccess(result)
      withContext(Dispatchers.Default) { parseDiagnosticScan(result.stdout) }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      logError("runDiagnosticScan() failed", throwable)
      throw asCpuOrOriginal(throwable)
    }

  internal fun buildServiceStatesCommand(mitigations: List<VendorServiceMitigation>): String =
    buildString {
      mitigations.filter { DoctorMitigations.isValidServiceName(it.serviceName) }.forEach { mitigation ->
        val svc = mitigation.serviceName
        appendLine("val=\"\$(getprop ${quote("init.svc.$svc")} 2>/dev/null)\"")
        appendLine("echo ${quote("SVC|$svc|")}\"\$val\"")
      }
      append("true")
    }

  internal fun buildSetServiceCommand(
    serviceName: String,
    start: Boolean,
  ): String {
    require(DoctorMitigations.isValidServiceName(serviceName)) {
      "Invalid vendor service name: $serviceName"
    }
    val action = if (start) "start" else "stop"
    val target = if (start) "running" else "stopped"
    val quotedSvc = quote(serviceName)
    val quotedProp = quote("init.svc.$serviceName")
    val quotedPrefix = quote("SVC|$serviceName|")
    return """
      $action $quotedSvc 2>/dev/null
      cur=""
      for i in 1 2 3 4 5; do
        cur="${'$'}(getprop $quotedProp 2>/dev/null)"
        [ "${'$'}cur" = "$target" ] && break
        sleep 0.2 2>/dev/null || sleep 1
      done
      cur="${'$'}(getprop $quotedProp 2>/dev/null)"
      echo $quotedPrefix"${'$'}cur"
      true
    """.trimIndent()
  }

  internal fun buildDisplayCpuCommand(): String =
    """
    sf_pid=""; comp_pid=""; comp_name=""
    for proc_dir in /proc/[0-9]*; do
      [ -r "${'$'}proc_dir/cmdline" ] || continue
      cmd="${'$'}(tr '\0' ' ' < "${'$'}proc_dir/cmdline" 2>/dev/null)"
      [ -n "${'$'}cmd" ] || continue
      first_tok="${'$'}{cmd%% *}"
      bin_name="${'$'}{first_tok##*/}"
      case "${'$'}bin_name" in
        surfaceflinger)
          [ -z "${'$'}sf_pid" ] && sf_pid="${'$'}{proc_dir#/proc/}"
          ;;
        *display.composer*|*graphics.composer*|*hwcomposer*)
          if [ -z "${'$'}comp_pid" ]; then
            comp_pid="${'$'}{proc_dir#/proc/}"
            comp_name="${'$'}bin_name"
          fi
          ;;
      esac
    done
    u0=""; read -r u0 _ < /proc/uptime 2>/dev/null
    echo "CPU_T0|${'$'}u0"
    if [ -n "${'$'}sf_pid" ]; then
      pstat=""; read -r pstat < "/proc/${'$'}sf_pid/stat" 2>/dev/null
      [ -n "${'$'}pstat" ] && echo "CPU_S0|sf|${'$'}pstat"
    fi
    if [ -n "${'$'}comp_pid" ]; then
      pstat=""; read -r pstat < "/proc/${'$'}comp_pid/stat" 2>/dev/null
      [ -n "${'$'}pstat" ] && echo "CPU_S0|comp|${'$'}comp_name|${'$'}pstat"
    fi
    sleep 2
    u1=""; read -r u1 _ < /proc/uptime 2>/dev/null
    echo "CPU_T1|${'$'}u1"
    if [ -n "${'$'}sf_pid" ]; then
      pstat=""; read -r pstat < "/proc/${'$'}sf_pid/stat" 2>/dev/null
      [ -n "${'$'}pstat" ] && echo "CPU_S1|sf|${'$'}pstat"
    fi
    if [ -n "${'$'}comp_pid" ]; then
      pstat=""; read -r pstat < "/proc/${'$'}comp_pid/stat" 2>/dev/null
      [ -n "${'$'}pstat" ] && echo "CPU_S1|comp|${'$'}comp_name|${'$'}pstat"
    fi
    true
    """.trimIndent()

  internal fun buildProcessMapCommand(): String =
    "ps -A -ww -o PID,ARGS 2>/dev/null || ps -A -w -o PID,ARGS 2>/dev/null || ps -A -o PID,ARGS 2>/dev/null || true"

  /**
   * Builds one on-demand root command. The 2-second compositor CPU% sample runs FIRST before
   * dumpsys/logcat so our own diagnostic probes never inflate SurfaceFlinger or composer CPU%.
   */
  internal fun buildDiagnosticScanCommand(mitigations: List<VendorServiceMitigation>): String =
    buildString {
      appendLine("echo ${quote(SECTION_CPU)}")
      appendLine(buildDisplayCpuCommand())
      appendLine("echo ${quote(SECTION_SF)}")
      appendLine("dumpsys SurfaceFlinger 2>/dev/null | grep -B 1 -E 'Cat::High|FrameRateCategory::High' | head -n 40 || true")
      appendLine("echo ${quote(SECTION_LOGCAT_S)}")
      appendLine("logcat -S 2>/dev/null || true")
      appendLine("echo ${quote(SECTION_LOGCAT_RECENT)}")
      appendLine("logcat -d -t 500 -v threadtime 2>/dev/null || true")
      appendLine("echo ${quote(SECTION_SENSORS)}")
      appendLine("sensor_dump=\"\$(dumpsys sensorservice 2>/dev/null)\"")
      appendLine("printf '%s\\n' \"\$sensor_dump\"")
      appendLine("echo ${quote(SECTION_PIDS)}")
      appendLine(buildProcessMapCommand())
      appendLine("for cid in \$(printf '%s\\n' \"\$sensor_dump\" | grep -oE 'client_pid_[0-9]+' 2>/dev/null | sed 's/client_pid_//' | sort -u); do")
      appendLine("  cmd=\"\$(tr '\\0' ' ' < \"/proc/\$cid/cmdline\" 2>/dev/null)\"")
      appendLine("  if [ -z \"\$cmd\" ] && [ -r \"/proc/\$cid/comm\" ]; then")
      appendLine("    read -r cmd < \"/proc/\$cid/comm\" 2>/dev/null || true")
      appendLine("  fi")
      appendLine("  [ -n \"\$cmd\" ] && echo \"SPID|\$cid|\$cmd\"")
      appendLine("done")
      appendLine("echo ${quote(SECTION_SVC)}")
      append(buildServiceStatesCommand(mitigations))
    }

  internal fun parseProcessMap(raw: String): Map<Int, String> {
    val result = HashMap<Int, String>()
    raw.lineSequence().forEach { rawLine ->
      val trimmed = rawLine.trim()
      if (trimmed.isEmpty()) return@forEach
      if (trimmed.startsWith("SPID|")) {
        val parts = trimmed.split('|', limit = 3)
        if (parts.size < 3) return@forEach
        val pid = parts[1].trim().toIntOrNull() ?: return@forEach
        val firstTok = parts[2].trim().substringBefore(' ').trim()
        val name = cleanProcessName(firstTok)
        if (name.isNotEmpty()) result[pid] = name
        return@forEach
      }
      if (trimmed.startsWith("PID", ignoreCase = true)) return@forEach
      val match = psRowRegex.matchEntire(trimmed) ?: return@forEach
      val pid = match.groupValues[1].toIntOrNull() ?: return@forEach
      val args = match.groupValues[2].trim()
      if (args.isEmpty() || args.startsWith("[")) return@forEach
      val firstTok = args.substringBefore(' ').trim()
      val name = cleanProcessName(firstTok)
      if (name.isNotEmpty()) result[pid] = name
    }
    return result
  }

  internal fun parseServiceState(raw: String?): VendorServiceState {
    val normalized = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return when {
      normalized.isEmpty() -> VendorServiceState.ABSENT
      normalized == "running" -> VendorServiceState.RUNNING
      normalized == "stopped" -> VendorServiceState.STOPPED
      normalized == "restarting" -> VendorServiceState.RESTARTING
      else -> VendorServiceState.UNKNOWN
    }
  }

  internal fun parseServiceStatesOutput(raw: String): Map<String, VendorServiceState> {
    val states = LinkedHashMap<String, VendorServiceState>()
    raw.lineSequence().forEach { rawLine ->
      val line = rawLine.trim()
      if (!line.startsWith("SVC|")) return@forEach
      val parts = line.split('|', limit = 3)
      if (parts.size < 3) return@forEach
      val name = parts[1].trim()
      if (name.isEmpty()) return@forEach
      states[name] = parseServiceState(parts[2])
    }
    return states
  }

  internal fun parseLogcatStats(
    raw: String,
    pidToName: Map<Int, String> = emptyMap(),
  ): List<LogcatChatterEntry> {
    val uidEntries = parseChattiestSection(raw, preferredKind = "UIDs", pidToName = pidToName)
    return uidEntries.ifEmpty { parseChattiestSection(raw, preferredKind = "PIDs", pidToName = pidToName) }
  }

  private fun parseChattiestSection(
    raw: String,
    preferredKind: String,
    pidToName: Map<Int, String>,
  ): List<LogcatChatterEntry> {
    val isPidSection = preferredKind.equals("PIDs", ignoreCase = true)
    val lines = raw.lines()
    var inSection = false
    val entries = mutableListOf<LogcatChatterEntry>()

    for (rawLine in lines) {
      val trimmed = rawLine.trim()
      val headerMatch = logcatSectionHeaderRegex.find(trimmed)
      if (headerMatch != null) {
        if (inSection) break
        val kind = headerMatch.groupValues[1]
        val isMainOrGeneric = !trimmed.contains("buffer:", ignoreCase = true) || trimmed.contains("in main", ignoreCase = true)
        if (kind.equals(preferredKind, ignoreCase = true) && isMainOrGeneric) {
          inSection = true
        }
        continue
      }

      if (!inSection) continue
      if (trimmed.isEmpty()) {
        if (entries.isNotEmpty()) break
        continue
      }
      if (trimmed.startsWith("UID", ignoreCase = true) ||
        trimmed.startsWith("PID", ignoreCase = true) ||
        trimmed.startsWith("---")
      ) {
        continue
      }
      if (logcatStopSectionRegex.containsMatchIn(trimmed) && !trimmed.first().isDigit()) {
        break
      }

      parseLogcatChatterRow(trimmed, isPidSection = isPidSection, pidToName = pidToName)?.let { entries += it }
    }

    return entries.sortedByDescending { it.sizeBytes }
  }

  private fun parseLogcatChatterRow(
    line: String,
    isPidSection: Boolean,
    pidToName: Map<Int, String>,
  ): LogcatChatterEntry? {
    val tokens = line.split(whitespaceRegex).toMutableList()
    if (tokens.size < 3) return null
    val idToken = tokens.first()
    if (idToken.none(Char::isDigit)) return null

    // Drop trailing optional percentage/fold-change or N/A columns.
    while (
      tokens.size >= 3 &&
      (tokens.last().equals("N/A", ignoreCase = true) || logcatChangeTokenRegex.matches(tokens.last()))
    ) {
      tokens.removeAt(tokens.lastIndex)
    }

    // Try trailing pruned count (`+123` or plain integer after a change token or size token).
    var pruned = 0L
    var endIdx = tokens.lastIndex
    if (endIdx >= 3) {
      val lastToken = tokens[endIdx]
      val prevIsChange = logcatChangeTokenRegex.matches(tokens[endIdx - 1])
      val prevIsSize = parseSizeToBytes(tokens[endIdx - 1]) != null
      val prevTwoIsSize = endIdx >= 4 && parseSizeToBytes("${tokens[endIdx - 2]} ${tokens[endIdx - 1]}") != null
      if (lastToken.startsWith("+") || prevIsChange || prevIsSize || prevTwoIsSize) {
        val candidatePruned = lastToken.removePrefix("+").replace(",", "").toLongOrNull()
        if (candidatePruned != null) {
          pruned = candidatePruned.coerceAtLeast(0L)
          endIdx--
        }
      }
    }

    // Skip any N/A, %/X change column, or optional `+/-` delta column now at endIdx.
    while (
      endIdx >= 2 &&
      (tokens[endIdx].equals("N/A", ignoreCase = true) ||
        logcatChangeTokenRegex.matches(tokens[endIdx]) ||
        tokens[endIdx].startsWith("+"))
    ) {
      if (tokens[endIdx].startsWith("+")) {
        if (endIdx < 3) break
        val maybeDelta = tokens[endIdx].removePrefix("+").toLongOrNull()
        if (maybeDelta != null && pruned == 0L) {
          pruned = maybeDelta
        }
      }
      endIdx--
    }

    var sizeBytes: Long? = null
    var processEndIdx = endIdx
    if (endIdx >= 2) {
      val twoTokenSize = parseSizeToBytes("${tokens[endIdx - 1]} ${tokens[endIdx]}")
      if (twoTokenSize != null) {
        sizeBytes = twoTokenSize
        processEndIdx = endIdx - 2
      } else {
        val oneTokenSize = parseSizeToBytes(tokens[endIdx])
        if (oneTokenSize != null) {
          sizeBytes = oneTokenSize
          processEndIdx = endIdx - 1
        }
      }
    }

    if (sizeBytes == null || processEndIdx < 1) return null
    val rawProcessName = tokens.subList(1, processEndIdx + 1).joinToString(" ").trim()
    val pidFromId =
      when {
        '/' in idToken -> idToken.substringBefore('/').toIntOrNull()
        isPidSection -> idToken.toIntOrNull()
        else -> null
      }
    val expandedName =
      if (rawProcessName.startsWith("...") && pidFromId != null) {
        pidToName[pidFromId]?.takeIf { it.isNotBlank() }
      } else {
        null
      }
    val processName = expandedName ?: cleanProcessName(rawProcessName)
    if (processName.isEmpty()) return null

    return LogcatChatterEntry(
      uid = idToken,
      processName = processName,
      sizeBytes = sizeBytes,
      prunedCount = pruned,
    )
  }

  private fun cleanProcessName(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.contains('/')) return trimmed
    return trimmed.substringAfterLast('/').trim().ifEmpty { trimmed }
  }

  private fun parseSizeToBytes(raw: String): Long? {
    val cleaned = raw.trim().replace(",", "")
    val match = sizeWithUnitRegex.matchEntire(cleaned) ?: return null
    val value = match.groupValues[1].toDoubleOrNull() ?: return null
    val multiplier =
      when (match.groupValues[2].uppercase(Locale.ROOT)) {
        "", "B" -> 1.0
        "K", "KIB" -> 1024.0
        "KB" -> 1000.0
        "M", "MIB" -> 1024.0 * 1024.0
        "MB" -> 1000.0 * 1000.0
        "G", "GIB" -> 1024.0 * 1024.0 * 1024.0
        "GB" -> 1000.0 * 1000.0 * 1000.0
        else -> return null
      }
    return (value * multiplier).toLong()
  }

  internal fun parseLogcatReport(
    statsRaw: String,
    recentRaw: String,
    serviceStates: Map<String, VendorServiceState> = emptyMap(),
    pidToName: Map<Int, String> = emptyMap(),
  ): LogcatChatterReport {
    val chattiestEntries = parseLogcatStats(statsRaw, pidToName)
    val tagCounts = LinkedHashMap<String, Int>()
    var recentLineCount = 0
    var firstSec: Double? = null
    var lastSec: Double? = null
    var parseRgbCount = 0
    var sdmCwbCount = 0
    var citSensorCount = 0
    var displayFeatureAlsCount = 0

    recentRaw.lineSequence().forEach { rawLine ->
      val match = threadtimeRegex.find(rawLine.trim()) ?: return@forEach
      recentLineCount++
      val hours = match.groupValues[1].toInt()
      val minutes = match.groupValues[2].toInt()
      val seconds = match.groupValues[3].toInt()
      val millis = match.groupValues[4].toInt()
      val tsSec = (hours * 3600) + (minutes * 60) + seconds + (millis / 1000.0)
      if (firstSec == null) firstSec = tsSec
      lastSec = tsSec

      val tag = match.groupValues[5].trim()
      val message = match.groupValues[6]
      if (tag.isNotEmpty()) {
        tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
      }

      val lowerTag = tag.lowercase(Locale.ROOT)
      val lowerMsg = message.lowercase(Locale.ROOT)
      if (lowerTag.contains("libsensor-parsergb") || lowerMsg.contains("libsensor-parsergb")) {
        parseRgbCount++
      }
      if (lowerTag.contains("notifycwbdone") ||
        lowerMsg.contains("notifycwbdone") ||
        ((lowerTag.contains("sdm") || lowerMsg.contains("sdm")) &&
          (lowerMsg.contains("cwb") || lowerMsg.contains("concurrentwriteback") || lowerMsg.contains("writeback")))
      ) {
        sdmCwbCount++
      }
      val isServiceLookupNoise =
        lowerTag == "servicemanager" ||
          lowerTag == "hwservicemanager" ||
          lowerMsg.contains("could not find") ||
          lowerMsg.contains("not found") ||
          lowerMsg.contains("waiting for service") ||
          lowerMsg.contains("failed to get service") ||
          lowerMsg.contains("cannot find service")
      if (!isServiceLookupNoise && (lowerTag.contains("citsensorservice") || lowerMsg.contains("citsensorservice"))) {
        citSensorCount++
      }
      if ((lowerTag.contains("displayfeature") || lowerMsg.contains("displayfeature")) &&
        (lowerMsg.contains("als") || lowerMsg.contains("tsl2522") || lowerMsg.contains("light"))
      ) {
        displayFeatureAlsCount++
      }
    }

    val topTags =
      tagCounts.entries
        .sortedByDescending { it.value }
        .take(8)
        .map { LogcatTagCount(tag = it.key, count = it.value) }

    val spanSeconds =
      if (firstSec != null && lastSec != null && recentLineCount >= 2) {
        val rawSpan = lastSec - firstSec
        val adjusted = if (rawSpan < 0.0) rawSpan + 86_400.0 else rawSpan
        adjusted.takeIf { it >= 0.001 }?.let(::roundOneDecimal)
      } else {
        null
      }

    val linesPerSecond =
      if (spanSeconds != null && spanSeconds >= 0.001) {
        roundOneDecimal(recentLineCount / spanSeconds)
      } else {
        null
      }

    val citRunningOrUnknown = serviceStates["citsensorservice"]?.isRunning ?: true
    val spamPatterns =
      buildList {
        if (parseRgbCount >= 5) add("libsensor-parseRGB loop (Xiaomi under-display ALS)")
        if (sdmCwbCount >= 3) add("SDM Concurrent Writeback (CWB) loop")
        if (citRunningOrUnknown && citSensorCount >= 5) add("citsensorservice repeated logging")
        if (displayFeatureAlsCount >= 3) add("displayfeature ALS chatter")
        val dominant = topTags.firstOrNull()
        if (dominant != null && recentLineCount >= 50 && dominant.count * 100.0 / recentLineCount >= 35.0) {
          val pct = ((dominant.count * 100.0) / recentLineCount).roundToInt()
          add("Dominant tag: ${dominant.tag} ($pct% of recent lines)")
        }
      }

    val topEntry = chattiestEntries.firstOrNull()
    val lps = linesPerSecond ?: 0.0
    val severity =
      when {
        (spamPatterns.isNotEmpty() && lps >= 15.0) ||
          lps >= 30.0 ||
          (topEntry != null && topEntry.sizeBytes >= 2_000_000L && topEntry.prunedCount > 0L) -> DoctorSeverity.HIGH
        spamPatterns.isNotEmpty() ||
          lps >= 10.0 ||
          (topEntry != null && (topEntry.sizeBytes >= 1_000_000L || topEntry.prunedCount > 0L)) -> DoctorSeverity.WATCH
        else -> DoctorSeverity.OK
      }

    return LogcatChatterReport(
      chattiestEntries = chattiestEntries.take(8),
      topRecentTags = topTags,
      recentLineCount = recentLineCount,
      recentSpanSeconds = spanSeconds,
      recentLinesPerSecond = linesPerSecond,
      detectedSpamPatterns = spamPatterns,
      severity = severity,
    )
  }

  internal fun parseDisplayCpuSample(raw: String): DisplayCpuSample {
    var t0: Double? = null
    var t1: Double? = null
    var sf0: Long? = null
    var sf1: Long? = null
    var comp0: Long? = null
    var comp1: Long? = null
    var compName: String? = null

    raw.lineSequence().forEach { rawLine ->
      val line = rawLine.trim()
      when {
        line.startsWith("CPU_T0|") -> t0 = line.substringAfter("CPU_T0|").trim().toDoubleOrNull()
        line.startsWith("CPU_T1|") -> t1 = line.substringAfter("CPU_T1|").trim().toDoubleOrNull()
        line.startsWith("CPU_S0|sf|") -> sf0 = parseProcStatTicks(line.substringAfter("CPU_S0|sf|"))
        line.startsWith("CPU_S1|sf|") -> sf1 = parseProcStatTicks(line.substringAfter("CPU_S1|sf|"))
        line.startsWith("CPU_S0|comp|") -> {
          val parts = line.split('|', limit = 4)
          if (parts.size == 4) {
            compName = parts[2].trim().ifBlank { compName }
            comp0 = parseProcStatTicks(parts[3])
          }
        }
        line.startsWith("CPU_S1|comp|") -> {
          val parts = line.split('|', limit = 4)
          if (parts.size == 4) {
            compName = parts[2].trim().ifBlank { compName }
            comp1 = parseProcStatTicks(parts[3])
          }
        }
      }
    }

    val elapsed = if (t0 != null && t1 != null) (t1 - t0) else null
    if (elapsed == null || elapsed <= 0.0) {
      return DisplayCpuSample(composerProcessName = compName)
    }

    fun computeCpuPct(startTicks: Long?, endTicks: Long?): Double? {
      if (startTicks == null || endTicks == null || endTicks < startTicks) return null
      val cpuSeconds = (endTicks - startTicks) / USER_HZ
      return roundOneDecimal((cpuSeconds / elapsed) * 100.0)
    }

    return DisplayCpuSample(
      surfaceFlingerCpuPct = computeCpuPct(sf0, sf1),
      composerCpuPct = computeCpuPct(comp0, comp1),
      composerProcessName = compName,
    )
  }

  private fun parseProcStatTicks(statLine: String): Long? {
    val closeParen = statLine.lastIndexOf(')')
    if (closeParen < 0) return null
    val fields = statLine.substring(closeParen + 1).trim().split(whitespaceRegex)
    val utime = fields.getOrNull(11)?.toLongOrNull() ?: return null
    val stime = fields.getOrNull(12)?.toLongOrNull() ?: return null
    return utime + stime
  }

  internal fun parseSurfaceFlingerHighRateLayers(raw: String): List<HighRefreshRateLayer> {
    val layers = mutableListOf<HighRefreshRateLayer>()
    var previousLine: String? = null

    raw.lineSequence().forEach { rawLine ->
      val trimmed = rawLine.trim()
      if (trimmed.isEmpty() || trimmed == "--") {
        previousLine = null
        return@forEach
      }
      val voteMatch = highRateVoteRegex.find(trimmed)
      if (voteMatch != null) {
        val vote = voteMatch.groupValues[1]
        val rectMatch = rectFourIntsRegex.find(trimmed)
        val frameRect =
          rectMatch?.let { match ->
            val left = match.groupValues[1].toIntOrNull()
            val top = match.groupValues[2].toIntOrNull()
            val right = match.groupValues[3].toIntOrNull()
            val bottom = match.groupValues[4].toIntOrNull()
            if (left != null && top != null && right != null && bottom != null && right > left && bottom > top) {
              "${right - left}×${bottom - top}"
            } else {
              null
            }
          }
        val firstPipeToken = trimmed.substringBefore('|').trim()
        val name = previousLine?.takeIf { it.isNotBlank() && !highRateVoteRegex.containsMatchIn(it) } ?: "Layer $firstPipeToken"
        layers += HighRefreshRateLayer(name = name, vote = vote, frameRect = frameRect)
      }
      previousLine = trimmed
    }

    return layers.distinctBy { "${it.name}|${it.vote}|${it.frameRect}" }
  }

  internal fun parseDisplayHealth(
    cpuRaw: String,
    sfRaw: String,
  ): DisplayHealthReport {
    val sample = parseDisplayCpuSample(cpuRaw)
    val layers = parseSurfaceFlingerHighRateLayers(sfRaw)
    val sfCpu = sample.surfaceFlingerCpuPct ?: 0.0
    val compCpu = sample.composerCpuPct ?: 0.0
    val severity =
      when {
        compCpu >= 25.0 || sfCpu >= 40.0 -> DoctorSeverity.HIGH
        compCpu >= 12.0 || sfCpu >= 25.0 || layers.isNotEmpty() -> DoctorSeverity.WATCH
        else -> DoctorSeverity.OK
      }
    return DisplayHealthReport(
      surfaceFlingerCpuPct = sample.surfaceFlingerCpuPct,
      composerCpuPct = sample.composerCpuPct,
      composerProcessName = sample.composerProcessName,
      highRateLayers = layers,
      severity = severity,
    )
  }

  internal fun parseActiveSensors(
    raw: String,
    pidToName: Map<Int, String> = emptyMap(),
  ): ActiveSensorsReport {
    val connections = mutableListOf<ActiveSensorConnection>()
    val sensorRatesByHandle = HashMap<String, Double>()
    val lines = raw.lines()

    // Collect handle -> rate hints from Active sensors and SensorDevice sections when available.
    lines.forEach { rawLine ->
      val line = rawLine.trim()
      val rawHandle =
        handleRegex.find(line)?.groupValues?.get(1)
          ?: leadingHandleRegex.find(line)?.groupValues?.get(1)
          ?: return@forEach
      val rateHz = extractRateHz(line) ?: return@forEach
      sensorRatesByHandle[normalizeSensorHandle(rawHandle)] = rateHz
    }

    var inConnectionBlock = false
    var blockPackage: String? = null
    var blockUid: Int? = null
    var blockPid: Int? = null
    val blockSensors = mutableListOf<Triple<String, String?, Double?>>()

    fun flushConnectionBlock() {
      if (inConnectionBlock && blockSensors.isNotEmpty()) {
        val rawPkg = blockPackage?.ifBlank { null }
        val clientPid = rawPkg?.let { clientPidPackageRegex.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        val resolvedPid = blockPid ?: clientPid
        val resolvedPkg =
          when {
            clientPid != null -> pidToName[clientPid] ?: rawPkg
            rawPkg != null -> rawPkg
            resolvedPid != null -> pidToName[resolvedPid] ?: "PID $resolvedPid"
            else -> "Unknown client"
          }
        blockSensors.forEach { (sensorName, handle, rateHz) ->
          val resolvedRate = rateHz ?: handle?.let { sensorRatesByHandle[normalizeSensorHandle(it)] }
          connections +=
            ActiveSensorConnection(
              packageName = resolvedPkg,
              pid = resolvedPid,
              uid = blockUid,
              sensorName = sensorName,
              sensorHandle = handle?.let(::normalizeSensorHandle),
              requestedRateHz = resolvedRate?.let(::roundOneDecimal),
              isAmbientLight = isAmbientLightSensor(sensorName),
            )
        }
      }
      inConnectionBlock = false
      blockPackage = null
      blockUid = null
      blockPid = null
      blockSensors.clear()
    }

    for (rawLine in lines) {
      val trimmed = rawLine.trim()
      if (connectionHeaderRegex.containsMatchIn(trimmed)) {
        flushConnectionBlock()
        inConnectionBlock = true
        continue
      }
      if (!inConnectionBlock) continue
      if (trimmed.startsWith("Total ", ignoreCase = true) ||
        trimmed.startsWith("Previous Registrations", ignoreCase = true) ||
        trimmed.startsWith("Direct connections", ignoreCase = true) ||
        trimmed.startsWith("Recent Sensor events", ignoreCase = true) ||
        directConnectionsHeaderRegex.containsMatchIn(trimmed)
      ) {
        flushConnectionBlock()
        continue
      }

      if (trimmed.startsWith("Operating Mode:", ignoreCase = true)) continue
      val lineInactive =
        trimmed.contains("status: inactive", ignoreCase = true) ||
          trimmed.contains("status: disabled", ignoreCase = true) ||
          trimmed.contains("status: paused", ignoreCase = true)
      if (lineInactive) continue

      val looksLikeFlushInfo =
        trimmed.contains("first flush pending", ignoreCase = true) ||
          trimmed.contains("pending flush events", ignoreCase = true) ||
          trimmed.contains("handle=", ignoreCase = true)
      val isConnectionMetaLine =
        !looksLikeFlushInfo &&
          (trimmed.contains("WakeLockRefCount", ignoreCase = true) ||
            trimmed.contains("cache size", ignoreCase = true) ||
            trimmed.contains("has sensor access", ignoreCase = true) ||
            trimmed.contains("package=", ignoreCase = true) ||
            trimmed.contains("mPackageName=", ignoreCase = true) ||
            uidRegex.containsMatchIn(trimmed))

      if (isConnectionMetaLine) {
        val pkgMatch = packageEqRegex.find(trimmed)
        if (pkgMatch != null && blockPackage == null) {
          blockPackage = pkgMatch.groupValues[1].trim()
        }
        if (blockUid == null) {
          blockUid = uidRegex.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
        }
        if (blockPid == null) {
          blockPid = pidRegex.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
        }
        if (blockPackage == null) {
          val rawBeforeMeta = trimmed.substringBefore('|').substringBefore('(').trim()
          val beforeUid =
            uidRegex.find(rawBeforeMeta)?.let { rawBeforeMeta.substring(0, it.range.first).trim() } ?: rawBeforeMeta
          val candidate =
            pidRegex.find(beforeUid)?.let { beforeUid.substring(0, it.range.first).trim() } ?: beforeUid
          if (candidate.isNotEmpty() &&
            !candidate.contains('=') &&
            !candidate.startsWith("WakeLockRefCount", ignoreCase = true) &&
            !candidate.startsWith("cache size", ignoreCase = true) &&
            !candidate.startsWith("has sensor access", ignoreCase = true)
          ) {
            blockPackage = candidate
          }
        }
        continue
      }

      // Detect sensor lines inside a Connection Number block.
      val handle =
        handleRegex.find(trimmed)?.groupValues?.get(1)
          ?: leadingHandleRegex.find(trimmed)?.groupValues?.get(1)
          ?: trailingHandleBeforePipeRegex.find(trimmed)?.groupValues?.get(1)
      val looksLikeSensorLine =
        handle != null ||
          trimmed.contains("first flush pending", ignoreCase = true) ||
          trimmed.contains("pending flush events", ignoreCase = true) ||
          (trimmed.contains("status:", ignoreCase = true) && trimmed.contains("sensor", ignoreCase = true))
      if (looksLikeSensorLine && !trimmed.startsWith("Operating Mode", ignoreCase = true)) {
        val sensorName = extractSensorName(trimmed)
        if (sensorName.isNotEmpty()) {
          val rateHz = extractRateHz(trimmed)
          blockSensors += Triple(sensorName, handle, rateHz)
        }
      } else if (trimmed.contains("sampling_period", ignoreCase = true) && blockSensors.isNotEmpty()) {
        val rateHz = extractRateHz(trimmed)
        if (rateHz != null) {
          val last = blockSensors.removeAt(blockSensors.lastIndex)
          blockSensors += last.copy(third = rateHz)
        }
      }
    }
    flushConnectionBlock()

    // Fallback: parse `Active sensors:` summary section if no Connection Number blocks matched.
    if (connections.isEmpty()) {
      var inActiveSummary = false
      for (rawLine in lines) {
        val trimmed = rawLine.trim()
        if (trimmed.equals("Active sensors:", ignoreCase = true)) {
          inActiveSummary = true
          continue
        }
        if (!inActiveSummary) continue
        if (trimmed.isEmpty() || trimmed.startsWith("Socket ", ignoreCase = true) || trimmed.startsWith("Connection ", ignoreCase = true)) {
          break
        }
        val match = activeSensorSummaryRegex.find(trimmed) ?: continue
        val sensorName = match.groupValues[1].trim().replace(whitespaceRegex, " ")
        val handle = normalizeSensorHandle(match.groupValues[2])
        connections +=
          ActiveSensorConnection(
            packageName = "Active listener (${match.groupValues[3]})",
            sensorName = sensorName,
            sensorHandle = handle,
            requestedRateHz = sensorRatesByHandle[handle]?.let(::roundOneDecimal),
            isAmbientLight = isAmbientLightSensor(sensorName),
          )
      }
    }

    val deduped =
      connections.distinctBy { conn ->
        "${conn.packageName}|${conn.pid}|${conn.sensorName}|${conn.sensorHandle?.let(::normalizeSensorHandle)}"
      }
    val sorted =
      deduped.sortedWith(
        compareByDescending<ActiveSensorConnection> { conn ->
          conn.isAmbientLight && vendorAlsClients.any { token -> conn.packageName.contains(token, ignoreCase = true) }
        }
          .thenByDescending { it.isAmbientLight }
          .thenByDescending { it.requestedRateHz ?: -1.0 },
      )

    val severity =
      when {
        sorted.any { conn ->
          conn.isAmbientLight && vendorAlsClients.any { token -> conn.packageName.contains(token, ignoreCase = true) }
        } -> DoctorSeverity.HIGH
        sorted.any { it.isAmbientLight } -> DoctorSeverity.WATCH
        else -> DoctorSeverity.OK
      }

    return ActiveSensorsReport(
      connections = sorted,
      severity = severity,
    )
  }

  private fun normalizeSensorHandle(raw: String): String {
    val cleaned = raw.trim().lowercase(Locale.ROOT)
    val parsed =
      if (cleaned.startsWith("0x")) {
        cleaned.removePrefix("0x").toLongOrNull(16)
      } else {
        cleaned.toLongOrNull(10)
      }
    return if (parsed != null) String.format(Locale.ROOT, "0x%08x", parsed) else cleaned
  }

  private fun extractSensorName(line: String): String {
    val cleaned =
      line
        .substringAfter(")", line)
        .takeIf { it.isNotBlank() && line.startsWith("0x", ignoreCase = true) }
        ?: line
    return cleaned
      .substringBefore("(handle=")
      .substringBefore('|')
      .trim()
      .replace(trailingHexHandleRegex, "")
      .trim()
      .removeSuffix(":")
      .trim()
      .replace(whitespaceRegex, " ")
  }

  private fun extractRateHz(line: String): Double? {
    deviceSelectedSamplingMsRegex.find(line)?.groupValues?.get(1)?.toDoubleOrNull()
      ?.takeIf { it > 0.0 && it <= 60_000.0 }
      ?.let { ms -> return 1000.0 / ms }
    samplingMsRegex.find(line)?.groupValues?.get(1)?.toDoubleOrNull()
      ?.takeIf { it > 0.0 && it <= 60_000.0 }
      ?.let { ms -> return 1000.0 / ms }
    samplingUsRegex.find(line)?.groupValues?.get(1)?.toDoubleOrNull()
      ?.takeIf { it > 0.0 && it <= 60_000_000.0 }
      ?.let { us -> return 1_000_000.0 / us }
    return periodRateHzRegex.find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it >= 0.05 }
  }

  private fun isAmbientLightSensor(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return alsTokens.any { lower.contains(it) }
  }

  internal fun parseDiagnosticScan(
    raw: String,
    scannedAtMs: Long = System.currentTimeMillis(),
  ): Pair<DoctorScanSnapshot, Map<String, VendorServiceState>> {
    val sections = splitSections(raw)
    val cpuRaw = sections[SECTION_CPU].orEmpty()
    val sfRaw = sections[SECTION_SF].orEmpty()
    val logcatStatsRaw = sections[SECTION_LOGCAT_S].orEmpty()
    val logcatRecentRaw = sections[SECTION_LOGCAT_RECENT].orEmpty()
    val sensorsRaw = sections[SECTION_SENSORS].orEmpty()
    val pidsRaw = sections[SECTION_PIDS].orEmpty()
    val svcRaw = sections[SECTION_SVC].orEmpty()

    val serviceStates = parseServiceStatesOutput(svcRaw)
    val pidToName = parseProcessMap(pidsRaw)
    val snapshot =
      DoctorScanSnapshot(
        scannedAtMs = scannedAtMs,
        logcat = parseLogcatReport(logcatStatsRaw, logcatRecentRaw, serviceStates, pidToName),
        display = parseDisplayHealth(cpuRaw, sfRaw),
        sensors = parseActiveSensors(sensorsRaw, pidToName),
      )
    return snapshot to serviceStates
  }

  private fun splitSections(raw: String): Map<String, String> {
    val result = HashMap<String, StringBuilder>()
    var currentSection: String? = null
    val knownHeaders =
      setOf(
        SECTION_CPU,
        SECTION_SF,
        SECTION_LOGCAT_S,
        SECTION_LOGCAT_RECENT,
        SECTION_SENSORS,
        SECTION_PIDS,
        SECTION_SVC,
      )

    raw.lineSequence().forEach { line ->
      val trimmed = line.trim()
      if (trimmed in knownHeaders) {
        currentSection = trimmed
        result.getOrPut(trimmed) { StringBuilder() }
      } else if (currentSection != null) {
        result[currentSection]?.appendLine(line)
      }
    }
    return result.mapValues { it.value.toString() }
  }

  private fun roundOneDecimal(value: Double): Double = (value * 10.0).roundToInt() / 10.0

  private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

  private suspend fun runRoot(command: String): ShellResult = RootShell.run(command, logOutput = false)

  private fun ensureSuccess(result: ShellResult) {
    if (result.exitCode != 0) {
      throw CpuException(
        CpuError.RootCommandFailed(
          command = result.command,
          exitCode = result.exitCode,
          stderr = result.stderr,
        ),
      )
    }
  }

  private fun asCpuOrOriginal(throwable: Throwable): Throwable = throwable

  private fun logError(
    message: String,
    throwable: Throwable,
  ) {
    runCatching { Log.e(tag, message, throwable) }
  }
}
