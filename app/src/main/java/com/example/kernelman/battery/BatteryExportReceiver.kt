package com.example.kernelman.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.kernelman.cpu.CpuException
import com.example.kernelman.cpu.RootShell
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Lets a local agent pull fresh telemetry with one command. Not exported, so only root can reach it:
 *
 * ```
 * adb shell su -c "am broadcast -a com.example.kernelman.battery.ACTION_EXPORT_REPORT \
 *   -n com.example.kernelman/.battery.BatteryExportReceiver \
 *   --es scope last_7_days --es format json --es out_path /sdcard/Download/kernelman-battery-report.json"
 * ```
 *
 * `scope`: `current`, `last_N_cycles`, `last_N_days`, `cycles:4,5`, `custom` (with `--el from_ms`/`--el to_ms`), `all`.
 * `format`: `json`, `markdown`, `db`. The output path is returned as the broadcast's result data and logged.
 */
class BatteryExportReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION_EXPORT_REPORT) return
    val scope =
      ExportScope.parse(
        raw = intent.getStringExtra(EXTRA_SCOPE),
        fromMs = intent.getLongExtra(EXTRA_FROM_MS, -1L).takeIf { it >= 0L },
        toMs = intent.getLongExtra(EXTRA_TO_MS, -1L).takeIf { it >= 0L },
      )
    val format = ExportFormat.parse(intent.getStringExtra(EXTRA_FORMAT))
    val outPath = intent.getStringExtra(EXTRA_OUT_PATH)?.trim()?.ifEmpty { null }
    val problem =
      when {
        scope == null -> "Unknown scope '${intent.getStringExtra(EXTRA_SCOPE)}'"
        format == null -> "Unknown format '${intent.getStringExtra(EXTRA_FORMAT)}'"
        outPath != null && !isValidOutPath(outPath) -> "out_path must be an absolute file path"
        else -> null
      }

    val pending = goAsync()
    // Results only reach the caller of an ordered broadcast, which is how `am broadcast` sends.
    val ordered = isOrderedBroadcast
    val appContext = context.applicationContext
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        if (problem != null || scope == null || format == null) throw IllegalArgumentException(problem)
        val path = export(appContext, scope, format, outPath)
        Log.i(tag, "Battery report written to $path")
        if (ordered) pending.setResult(RESULT_OK, path, null)
      } catch (throwable: Throwable) {
        Log.e(tag, "Battery export failed", throwable)
        if (ordered) pending.setResult(RESULT_FAILED, "error: ${throwable.message}", null)
      } finally {
        pending.finish()
      }
    }
  }

  private suspend fun export(context: Context, scope: ExportScope, format: ExportFormat, outPath: String?): String {
    if (BatteryMonitorService.isRunning.value) {
      // A failed refresh shouldn't cost the caller the history that is already stored.
      runCatching { BatteryRecorder.get(context).checkpoint(SampleTrigger.EXPORT) }
        .onFailure { Log.w(tag, "Exporting stored data without a fresh snapshot", it) }
    } else {
      Log.w(tag, "Battery monitor is off; exporting stored data without a fresh snapshot")
    }

    if (outPath == null) {
      val directory = context.getExternalFilesDir("exports") ?: throw IOException("External storage is unavailable")
      val target = File(directory, "latest.${format.extension}")
      BatteryReportExporter.write(context, scope, format, target)
      return target.absolutePath
    }

    val staged = BatteryReportExporter.writeToCache(context, scope, format)
    copyOut(staged, outPath)
    return outPath
  }

  /** Scoped storage keeps apps out of most shared folders, so the copy is made as root. */
  private suspend fun copyOut(source: File, outPath: String) {
    val from = shellQuote(source.absolutePath)
    val to = shellQuote(outPath)
    try {
      val result = RootShell.run("mkdir -p \"\$(dirname $to)\" && cp $from $to && chmod 0644 $to", logOutput = false)
      if (result.exitCode != 0) throw IOException(result.stderr.ifBlank { "Could not write $outPath" })
    } catch (_: CpuException) {
      source.copyTo(File(outPath), overwrite = true)
    }
  }

  companion object {
    private const val tag = "BatteryExport"
    const val ACTION_EXPORT_REPORT = "com.example.kernelman.battery.ACTION_EXPORT_REPORT"
    const val EXTRA_SCOPE = "scope"
    const val EXTRA_FORMAT = "format"
    const val EXTRA_OUT_PATH = "out_path"
    const val EXTRA_FROM_MS = "from_ms"
    const val EXTRA_TO_MS = "to_ms"
    private const val RESULT_OK = 0
    private const val RESULT_FAILED = 1

    internal fun isValidOutPath(path: String): Boolean =
      path.startsWith("/") &&
        !path.endsWith("/") &&
        path.none { it.isISOControl() } &&
        path.split('/').none { it == ".." }

    internal fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
  }
}
