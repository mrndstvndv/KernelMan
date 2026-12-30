package com.example.kernelman.ui.screen

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelman.battery.BatteryCycle
import com.example.kernelman.battery.BatteryDatabase
import com.example.kernelman.battery.BatteryInsights
import com.example.kernelman.battery.BatteryInsightsCalculator
import com.example.kernelman.battery.BatteryMonitorPreferences
import com.example.kernelman.battery.BatteryMonitorService
import com.example.kernelman.battery.BatteryRecorder
import com.example.kernelman.battery.BatteryReportExporter
import com.example.kernelman.battery.CycleDetail
import com.example.kernelman.battery.CycleStatus
import com.example.kernelman.battery.DatabaseStats
import com.example.kernelman.battery.ExportFormat
import com.example.kernelman.battery.ExportScope
import com.example.kernelman.battery.LiveSummary
import com.example.kernelman.battery.MonitorPreferences
import com.example.kernelman.battery.PlugSession
import com.example.kernelman.battery.SampleTrigger
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BatteryUiState(
  val isLoading: Boolean = true,
  val isRefreshing: Boolean = false,
  val preferences: MonitorPreferences = MonitorPreferences(),
  val cycles: List<BatteryCycle> = emptyList(),
  /** Null follows the current cycle. */
  val selectedCycleId: Long? = null,
  val detail: CycleDetail? = null,
  /** Raw plug sessions, including the latest ones when the shown cycle has none of its own yet. */
  val plugSessions: List<PlugSession> = emptyList(),
  /** Computed from every recorded cycle, whichever one is shown. */
  val insights: BatteryInsights = BatteryInsights(),
  val live: LiveSummary? = null,
  val databaseStats: DatabaseStats = DatabaseStats(),
  val icons: Map<String, ImageBitmap> = emptyMap(),
  val isExporting: Boolean = false,
  val message: String? = null,
) {
  val currentCycle: BatteryCycle?
    get() = cycles.firstOrNull { it.status == CycleStatus.ACTIVE }

  val isShowingCurrent: Boolean
    get() = detail == null || detail.cycle.status == CycleStatus.ACTIVE
}

class BatteryViewModel(application: Application) : AndroidViewModel(application) {
  private val context = application.applicationContext
  private val preferences = BatteryMonitorPreferences(context)
  private val mutableUiState = MutableStateFlow(BatteryUiState())
  val uiState: StateFlow<BatteryUiState> = mutableUiState.asStateFlow()

  private var screenActive = false
  private var observeJob: Job? = null
  private var loadedRevision = -1L

  init {
    viewModelScope.launch {
      preferences.preferences.collect { prefs -> mutableUiState.update { it.copy(preferences = prefs) } }
    }
    viewModelScope.launch { resumeMonitoringIfKilled() }
  }

  /** Loads and refreshes only while the tab is visible, so an unopened Battery tab costs nothing. */
  fun setScreenActive(active: Boolean) {
    if (screenActive == active) return
    screenActive = active
    observeJob?.cancel()
    if (!active) return

    val recorder = BatteryRecorder.get(context)
    observeJob =
      viewModelScope.launch {
        launch { recorder.live.collect { live -> mutableUiState.update { it.copy(live = live) } } }
        launch { recorder.revision.collect { revision -> if (revision != loadedRevision) load(revision) } }
      }
    if (BatteryMonitorService.isRunning.value && isStale(recorder)) refresh(userInitiated = false)
  }

  fun refresh() = refresh(userInitiated = true)

  fun selectCycle(cycleId: Long?) {
    if (mutableUiState.value.selectedCycleId == cycleId) return
    mutableUiState.update { it.copy(selectedCycleId = cycleId) }
    viewModelScope.launch { load(loadedRevision) }
  }

  fun startMonitoring() {
    viewModelScope.launch {
      preferences.setMonitoringEnabled(true)
      startService()
    }
  }

  fun stopMonitoring() {
    viewModelScope.launch {
      preferences.setMonitoringEnabled(false)
      BatteryMonitorService.stop(context)
    }
  }

  fun setStartOnBoot(enabled: Boolean) {
    viewModelScope.launch { preferences.setStartOnBoot(enabled) }
  }

  fun setAlertsEnabled(enabled: Boolean) {
    viewModelScope.launch { preferences.setAlertsEnabled(enabled) }
  }

  fun setTempAlertEnabled(enabled: Boolean) {
    viewModelScope.launch { preferences.setTempAlertEnabled(enabled) }
  }

  fun setTempAlertC(celsius: Int) {
    viewModelScope.launch { preferences.setTempAlertC(celsius) }
  }

  fun setMeaningfulChargeDelta(deltaPct: Int) {
    viewModelScope.launch { preferences.setMeaningfulChargeDeltaPct(deltaPct) }
  }

  fun setRetentionDays(days: Int) {
    viewModelScope.launch {
      preferences.setRetentionDays(days)
      BatteryRecorder.get(context).pruneIfConfigured()
    }
  }

  fun clearHistory() {
    viewModelScope.launch {
      mutableUiState.update { it.copy(selectedCycleId = null) }
      runReporting("Couldn't clear the history") {
        BatteryRecorder.get(context).clearHistory()
        if (BatteryMonitorService.isRunning.value) BatteryRecorder.get(context).checkpoint(SampleTrigger.ON_DEMAND)
        showMessage("Battery history cleared")
      }
    }
  }

  fun createBrief(scope: ExportScope, onReady: (String) -> Unit) =
    export("Couldn't create the brief") {
      onReady(withContext(Dispatchers.Default) { BatteryReportExporter.toMarkdown(BatteryReportExporter.collect(context, scope)) })
    }

  fun createShareIntent(scope: ExportScope, format: ExportFormat, onReady: (Intent) -> Unit) =
    export("Couldn't create the export") {
      val file = BatteryReportExporter.writeToCache(context, scope, format)
      val uri = BatteryReportExporter.shareUri(context, file)
      val send =
        Intent(Intent.ACTION_SEND)
          .setType(format.mimeType)
          .putExtra(Intent.EXTRA_STREAM, uri)
          .putExtra(Intent.EXTRA_SUBJECT, file.name)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      send.clipData = ClipData.newRawUri(file.name, uri)
      onReady(Intent.createChooser(send, file.name))
    }

  fun saveTo(target: Uri, scope: ExportScope, format: ExportFormat) =
    export("Couldn't save the export") {
      val file = BatteryReportExporter.writeToCache(context, scope, format)
      withContext(Dispatchers.IO) {
        val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("The chosen location can't be written to")
        output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
      }
      showMessage("Saved")
    }

  fun showMessage(message: String) = mutableUiState.update { it.copy(message = message) }

  fun consumeMessage() = mutableUiState.update { it.copy(message = null) }

  private fun refresh(userInitiated: Boolean) {
    if (!BatteryMonitorService.isRunning.value || mutableUiState.value.isRefreshing) return
    viewModelScope.launch {
      mutableUiState.update { it.copy(isRefreshing = userInitiated) }
      try {
        runReporting("Couldn't refresh") { BatteryRecorder.get(context).checkpoint(SampleTrigger.ON_DEMAND) }
      } finally {
        mutableUiState.update { it.copy(isRefreshing = false) }
      }
    }
  }

  private fun export(failure: String, block: suspend () -> Unit) {
    if (mutableUiState.value.isExporting) return
    viewModelScope.launch {
      mutableUiState.update { it.copy(isExporting = true) }
      try {
        runReporting(failure) {
          if (BatteryMonitorService.isRunning.value) BatteryRecorder.get(context).checkpoint(SampleTrigger.EXPORT)
          block()
        }
      } finally {
        mutableUiState.update { it.copy(isExporting = false) }
      }
    }
  }

  private suspend fun runReporting(failure: String, block: suspend () -> Unit) {
    try {
      block()
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      Log.e(tag, failure, throwable)
      showMessage(listOfNotNull(failure, throwable.message).joinToString(": "))
    }
  }

  private fun isStale(recorder: BatteryRecorder): Boolean {
    val last = recorder.lastSample ?: return false
    return System.currentTimeMillis() - last.tsMs !in 0L..STALE_AFTER_MS
  }

  private suspend fun load(revision: Long) {
    loadedRevision = revision
    try {
      val selectedId = mutableUiState.value.selectedCycleId
      val loaded =
        withContext(Dispatchers.IO) {
          val database = BatteryDatabase.get(context)
          val cycles = database.cycles()
          val shown = cycles.firstOrNull { it.id == selectedId } ?: cycles.firstOrNull { it.status == CycleStatus.ACTIVE } ?: cycles.firstOrNull()
          val detail = shown?.let(database::detail)
          Loaded(
            cycles = cycles,
            detail = detail,
            plugSessions = detail?.plugSessions.orEmpty().ifEmpty { if (selectedId == null) database.recentPlugSessions(RECENT_PLUG_SESSIONS).asReversed() else emptyList() },
            insights =
              BatteryInsightsCalculator.compute(
                cycles = cycles,
                plugSessions = database.allPlugSessions(),
                anomalies = database.anomalies(cycles.map(BatteryCycle::id)),
                nowMs = System.currentTimeMillis(),
              ),
            stats = database.stats(),
          )
        }
      // A newer selection made meanwhile has its own load on the way.
      if (mutableUiState.value.selectedCycleId != selectedId) return
      mutableUiState.update {
        it.copy(
          isLoading = false,
          cycles = loaded.cycles,
          detail = loaded.detail,
          plugSessions = loaded.plugSessions,
          insights = loaded.insights,
          databaseStats = loaded.stats,
        )
      }
      loaded.detail?.let { loadIcons(it) }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      Log.e(tag, "Failed to load battery history", throwable)
      mutableUiState.update { it.copy(isLoading = false, message = "Couldn't load battery history") }
    }
  }

  private suspend fun loadIcons(detail: CycleDetail) {
    val known = mutableUiState.value.icons
    val wanted =
      (detail.appUsage.take(MAX_ICONS).mapNotNull { it.packageName } + detail.anomalies.mapNotNull { it.packageName })
        .distinct()
        .filter { it !in known }
    if (wanted.isEmpty()) return
    val loaded =
      withContext(Dispatchers.IO) {
        wanted.mapNotNull { packageName ->
          runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(ICON_SIZE_PX, ICON_SIZE_PX).asImageBitmap() }
            .getOrNull()
            ?.let { packageName to it }
        }
      }
    mutableUiState.update { it.copy(icons = it.icons + loaded) }
  }

  private suspend fun resumeMonitoringIfKilled() {
    val enabled = preferences.preferences.first().monitoringEnabled
    if (enabled && !BatteryMonitorService.isRunning.value) startService()
  }

  private fun startService() {
    try {
      BatteryMonitorService.start(context)
    } catch (exception: IllegalStateException) {
      // Android refuses foreground services from the background; the next visit to the app retries.
      Log.w(tag, "Battery monitor could not start", exception)
    }
  }

  private data class Loaded(
    val cycles: List<BatteryCycle>,
    val detail: CycleDetail?,
    val plugSessions: List<PlugSession>,
    val insights: BatteryInsights,
    val stats: DatabaseStats,
  )

  private companion object {
    const val tag = "BatteryViewModel"
    const val STALE_AFTER_MS = 2 * 60_000L
    const val RECENT_PLUG_SESSIONS = 5
    const val MAX_ICONS = 60
    const val ICON_SIZE_PX = 108
  }
}
