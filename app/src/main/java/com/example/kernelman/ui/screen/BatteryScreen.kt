package com.example.kernelman.ui.screen

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.battery.AppPowerUsage
import com.example.kernelman.battery.BatteryAnomaly
import com.example.kernelman.battery.BatteryAnomalyDetector
import com.example.kernelman.battery.BatteryFormat
import com.example.kernelman.battery.BatteryMonitorService
import com.example.kernelman.battery.BatteryReportExporter
import com.example.kernelman.battery.CycleDetail
import com.example.kernelman.battery.CycleStatus
import com.example.kernelman.battery.ExportFormat
import com.example.kernelman.battery.ExportScope
import com.example.kernelman.battery.HeatSpike
import com.example.kernelman.battery.TEMP_ALERT_RANGE_C
import com.example.kernelman.ui.component.BatteryHealthStripCard
import com.example.kernelman.ui.component.BatteryHeroCard
import com.example.kernelman.ui.component.BatteryInsightsContent
import com.example.kernelman.ui.component.BatteryMetricGrid
import com.example.kernelman.ui.component.CycleSelectorStrip
import com.example.kernelman.ui.component.DetailLine
import com.example.kernelman.ui.component.ExpandArrow
import com.example.kernelman.ui.component.ExpandableContent
import com.example.kernelman.ui.component.KernelCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.NeedsAttentionCard
import com.example.kernelman.ui.component.PlugSessionsCard
import com.example.kernelman.ui.component.SectionLabel
import com.example.kernelman.ui.component.StatusPill
import com.example.kernelman.ui.component.StatusTones
import com.example.kernelman.ui.component.TopConsumersCard
import com.example.kernelman.ui.component.UsageIcon
import com.example.kernelman.ui.component.anomalyIcon
import com.example.kernelman.ui.component.cycleLabel
import com.example.kernelman.ui.component.severityLabel
import com.example.kernelman.ui.component.tone
import com.example.kernelman.ui.theme.tabular
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonPrimitive

/** What the App / Process Inspector sheet is showing. */
data class InspectorTarget(val usage: AppPowerUsage?, val anomaly: BatteryAnomaly?)

private sealed interface BatterySheet {
  data class Inspector(val target: InspectorTarget) : BatterySheet

  data object Heat : BatterySheet

  data object Insights : BatterySheet

  data object Export : BatterySheet

  data object MonitorSettings : BatterySheet
}

@Composable
fun BatteryScreen(
  modifier: Modifier = Modifier,
  isActiveTab: Boolean = true,
  onOpenSystemDoctor: () -> Unit = {},
  viewModel: BatteryViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val isRunning by BatteryMonitorService.isRunning.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current
  var isStarted by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
  LifecycleEventEffect(Lifecycle.Event.ON_START) { isStarted = true }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isStarted = false }
  LaunchedEffect(isStarted, isActiveTab, viewModel) { viewModel.setScreenActive(isStarted && isActiveTab) }
  DisposableEffect(viewModel) { onDispose { viewModel.setScreenActive(false) } }

  // Monitoring works without the permission (Android just hides the notification), so a refusal isn't an error.
  val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.startMonitoring() }

  BatteryScreen(
    state = state,
    isRunning = isRunning,
    actions =
      BatteryActions(
        onStart = {
          if (needsNotificationPermission(context)) {
            @SuppressLint("InlinedApi")
            val permission = Manifest.permission.POST_NOTIFICATIONS
            notificationPermission.launch(permission)
          } else {
            viewModel.startMonitoring()
          }
        },
        onStop = viewModel::stopMonitoring,
        onRefresh = viewModel::refresh,
        onSelectCycle = viewModel::selectCycle,
        onStartOnBootChange = viewModel::setStartOnBoot,
        onAlertsChange = viewModel::setAlertsEnabled,
        onTempAlertChange = viewModel::setTempAlertEnabled,
        onTempAlertCChange = viewModel::setTempAlertC,
        onMeaningfulChargeChange = viewModel::setMeaningfulChargeDelta,
        onRetentionChange = viewModel::setRetentionDays,
        onClearHistory = viewModel::clearHistory,
        onCopyBrief = { scope ->
          viewModel.createBrief(scope) { brief ->
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("KernelMan battery brief", brief))
            viewModel.showMessage("AI brief copied")
          }
        },
        onShare = { scope, format -> viewModel.createShareIntent(scope, format) { startActivitySafely(context, it, viewModel::showMessage) } },
        onSave = viewModel::saveTo,
        onMessageShown = viewModel::consumeMessage,
        onOpenSystemDoctor = onOpenSystemDoctor,
      ),
    modifier = modifier,
  )
}

data class BatteryActions(
  val onStart: () -> Unit = {},
  val onStop: () -> Unit = {},
  val onRefresh: () -> Unit = {},
  val onSelectCycle: (Long?) -> Unit = {},
  val onStartOnBootChange: (Boolean) -> Unit = {},
  val onAlertsChange: (Boolean) -> Unit = {},
  val onTempAlertChange: (Boolean) -> Unit = {},
  val onTempAlertCChange: (Int) -> Unit = {},
  val onMeaningfulChargeChange: (Int) -> Unit = {},
  val onRetentionChange: (Int) -> Unit = {},
  val onClearHistory: () -> Unit = {},
  val onCopyBrief: (ExportScope) -> Unit = {},
  val onShare: (ExportScope, ExportFormat) -> Unit = { _, _ -> },
  val onSave: (Uri, ExportScope, ExportFormat) -> Unit = { _, _, _ -> },
  val onMessageShown: () -> Unit = {},
  val onOpenSystemDoctor: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatteryScreen(
  state: BatteryUiState,
  isRunning: Boolean,
  actions: BatteryActions,
  modifier: Modifier = Modifier,
) {
  var sheet by remember { mutableStateOf<BatterySheet?>(null) }
  val snackbar = remember { SnackbarHostState() }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  LaunchedEffect(state.message) {
    state.message?.let { message ->
      snackbar.showSnackbar(message)
      actions.onMessageShown()
    }
  }

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    contentWindowInsets = WindowInsets.statusBars,
    snackbarHost = { SnackbarHost(snackbar, modifier = Modifier.padding(bottom = KernelTokens.FloatingNavClearance)) },
    topBar = {
      TopAppBar(
        title = { Text(text = "Battery", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold) },
        actions = {
          IconButton(onClick = actions.onOpenSystemDoctor) {
            Icon(imageVector = KernelIcons.Shield, contentDescription = "System Doctor", modifier = Modifier.size(22.dp))
          }
          FilledTonalIconButton(onClick = { sheet = BatterySheet.Export }) {
            Icon(imageVector = KernelIcons.Export, contentDescription = "Export for AI", modifier = Modifier.size(20.dp))
          }
          IconButton(onClick = { sheet = BatterySheet.MonitorSettings }) {
            Icon(imageVector = KernelIcons.Tune, contentDescription = "Monitor settings", modifier = Modifier.size(22.dp))
          }
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
          ),
        scrollBehavior = scrollBehavior,
      )
    },
    containerColor = MaterialTheme.colorScheme.surface,
  ) { innerPadding ->
    if (state.isLoading) {
      Box(modifier = Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      return@Scaffold
    }
    PullToRefreshBox(
      isRefreshing = state.isRefreshing,
      onRefresh = actions.onRefresh,
      modifier = Modifier.fillMaxSize().padding(innerPadding),
    ) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding =
          PaddingValues(
            start = KernelTokens.ScreenHorizontalPadding,
            end = KernelTokens.ScreenHorizontalPadding,
            top = 8.dp,
            bottom = KernelTokens.FloatingNavClearance,
          ),
        verticalArrangement = Arrangement.spacedBy(KernelTokens.CardGap),
      ) {
        if (!isRunning && !state.preferences.monitoringEnabled) {
          item(key = "setup") { SetupCard(hasHistory = state.cycles.isNotEmpty(), onStart = actions.onStart) }
        }
        val detail = state.detail
        if (detail == null) {
          if (isRunning) item(key = "waiting") { WaitingCard(state) }
        } else {
          if (state.cycles.size > 1) {
            item(key = "cycles") {
              CycleSelectorStrip(
                cycles = state.cycles.take(MAX_CYCLE_PILLS),
                shownCycleId = detail.cycle.id,
                onSelect = { cycle -> actions.onSelectCycle(cycle.id.takeIf { cycle.status != CycleStatus.ACTIVE }) },
              )
            }
          }
          item(key = "hero") { BatteryHeroCard(detail = detail, live = state.live) }
          item(key = "metrics") { BatteryMetricGrid(cycle = detail.cycle, onOpenHeat = { sheet = BatterySheet.Heat }) }
          item(key = "health") { BatteryHealthStripCard(health = state.insights.health, onOpen = { sheet = BatterySheet.Insights }) }
          if (detail.anomalies.isNotEmpty()) {
            item(key = "attention") {
              NeedsAttentionCard(
                anomalies = detail.anomalies,
                icons = state.icons,
                onOpen = { anomaly -> sheet = BatterySheet.Inspector(InspectorTarget(usageFor(detail, anomaly), anomaly)) },
                onOpenSystemDoctor = actions.onOpenSystemDoctor,
              )
            }
          }
          item(key = "consumers") {
            TopConsumersCard(
              detail = detail,
              icons = state.icons,
              onOpen = { usage -> sheet = BatterySheet.Inspector(InspectorTarget(usage, anomalyFor(detail, usage))) },
            )
          }
        }
        if (state.plugSessions.isNotEmpty()) {
          item(key = "plugs") { PlugSessionsCard(sessions = state.plugSessions) }
        }
      }
    }
  }

  val close = { sheet = null }
  when (val open = sheet) {
    null -> Unit
    is BatterySheet.Inspector -> InspectorSheet(open.target, state, close, onOpenSystemDoctor = actions.onOpenSystemDoctor)
    BatterySheet.Heat -> state.detail?.let { HeatSheet(it, close) }
    BatterySheet.Insights -> BatteryInsightsSheet(state, close)
    BatterySheet.Export -> ExportSheet(state, actions, close)
    BatterySheet.MonitorSettings -> MonitorSettingsSheet(state, isRunning, actions, close)
  }
}

private const val MAX_CYCLE_PILLS = 60

private fun usageFor(detail: CycleDetail, anomaly: BatteryAnomaly): AppPowerUsage? =
  if (anomaly.uid == null && anomaly.packageName == null) {
    anomaly.processName?.let { name -> detail.appUsage.firstOrNull { it.processName == name } }
  } else {
    detail.appUsage.firstOrNull { usage ->
      usage.processName.isEmpty() && (usage.uid == anomaly.uid || (anomaly.packageName != null && usage.packageName == anomaly.packageName))
    }
  }

private fun anomalyFor(detail: CycleDetail, usage: AppPowerUsage): BatteryAnomaly? =
  detail.anomalies.firstOrNull { anomaly ->
    if (usage.processName.isEmpty()) anomaly.uid == usage.uid && anomaly.processName == null else anomaly.processName == usage.processName
  }

@Composable
private fun SetupCard(hasHistory: Boolean, onStart: () -> Unit) {
  KernelCard(contentPadding = PaddingValues(20.dp), verticalSpacing = 16.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
      UsageIcon(bitmap = null, fallback = KernelIcons.BatteryFilled)
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = if (hasHistory) "Monitoring is off" else "See where your battery goes", style = MaterialTheme.typography.titleMedium)
        Text(
          text = "Runs quietly in the background to track charge cycles, battery & CPU heat, and spot draining apps.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text(text = "Start battery monitor") }
  }
}

@Composable
private fun WaitingCard(state: BatteryUiState) {
  val sample = state.live?.sample
  KernelCard(contentPadding = PaddingValues(20.dp), verticalSpacing = 8.dp) {
    Text(text = sample?.capacityPct?.let { "$it%" } ?: "Getting ready", style = MaterialTheme.typography.displaySmall.tabular())
    Text(
      text =
        when {
          sample == null -> "Taking the first reading."
          sample.isBypass -> "Bypass active. Your first cycle starts when you unplug."
          else -> "Plugged in. Your first cycle starts when you unplug."
        },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

// region Sheets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatteryBottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      content = content,
    )
  }
}

@Composable
private fun SheetTitle(title: String, subtitle: String? = null) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(text = title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    if (subtitle != null) Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun InspectorSheet(
  target: InspectorTarget,
  state: BatteryUiState,
  onDismiss: () -> Unit,
  onOpenSystemDoctor: () -> Unit = {},
) {
  val context = LocalContext.current
  val usage = target.usage
  val anomaly = target.anomaly
  val name = anomaly?.displayName ?: usage?.name ?: anomaly?.title.orEmpty()
  val packageName = usage?.packageName ?: anomaly?.packageName
  // System UIDs share many packages, so there is no single app page worth opening for them.
  val canOpenAppInfo = packageName != null && usage?.isSystem != true
  val canOpenSystemDoctor =
    (anomaly != null && BatteryAnomalyDetector.isSystemDoctorRelevant(anomaly)) || usage?.isSystem == true
  var showDetails by remember { mutableStateOf(false) }

  BatteryBottomSheet(onDismiss) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
      UsageIcon(bitmap = packageName?.let(state.icons::get), fallback = anomaly?.let(::anomalyIcon) ?: KernelIcons.Chip)
      Column(modifier = Modifier.weight(1f)) {
        Text(text = name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        if (usage != null) {
          Text(
            text = "${BatteryFormat.share(usage.drainSharePct)} of this cycle · about ${BatteryFormat.mah(usage.estimatedMah)}",
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (anomaly != null) {
        val tone = anomaly.severity.tone()
        StatusPill(text = severityLabel(anomaly.severity), containerColor = tone.container, contentColor = tone.content)
      }
    }

    Text(text = anomaly?.plainSummary ?: verdict(usage), style = MaterialTheme.typography.bodyLarge)
    if (anomaly != null) {
      KernelCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, border = null, verticalSpacing = 4.dp) {
        Text(text = "What you can do", style = MaterialTheme.typography.titleSmall)
        Text(text = anomaly.actionHint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    if (canOpenSystemDoctor) {
      Button(
        onClick = {
          onDismiss()
          onOpenSystemDoctor()
        },
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(text = "Open System Doctor")
      }
    } else if (canOpenAppInfo) {
      Button(onClick = { openAppInfo(context, packageName) }, modifier = Modifier.fillMaxWidth()) { Text(text = "Open App Info") }
    }

    Column {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { showDetails = !showDetails }
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = "Technical details", style = MaterialTheme.typography.titleSmall)
        ExpandArrow(expanded = showDetails, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      ExpandableContent(showDetails) { TechnicalDetails(usage, anomaly) }
    }
  }
}

private fun verdict(usage: AppPowerUsage?): String =
  when {
    usage == null -> "Nothing unusual was recorded."
    usage.isSystem -> "Part of Android. Nothing unusual was recorded for it in this cycle."
    usage.backgroundFraction >= 0.6 -> "Most of its work happened in the background, but not enough to be a problem."
    else -> "It mostly used power while you were using it. Nothing unusual."
  }

@Composable
private fun TechnicalDetails(usage: AppPowerUsage?, anomaly: BatteryAnomaly?) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (usage != null) {
      DetailLine("UID", usage.uid.toString())
      usage.packageName?.let { DetailLine("Package", it) }
      usage.processName.ifEmpty { null }?.let { DetailLine("Process", it) }
      DetailLine("Estimated use", "${BatteryFormat.mah(usage.estimatedMah)} (${BatteryFormat.decimal(usage.drainSharePct)}%)")
      DetailLine("CPU active / background", "${BatteryFormat.duration(usage.fgCpuMs)} / ${BatteryFormat.duration(usage.bgCpuMs)}")
      if (usage.fgTimeMs + usage.bgTimeMs > 0L) {
        DetailLine("On screen / background time", "${BatteryFormat.duration(usage.fgTimeMs)} / ${BatteryFormat.duration(usage.bgTimeMs)}")
      }
      if (usage.wakelockMs > 0L) DetailLine("Partial wakelocks", BatteryFormat.duration(usage.wakelockMs))
      usage.topWakelocks.take(5).forEach { DetailLine("   ${it.name}", "${BatteryFormat.duration(it.durationMs)} · ${it.count}×") }
      if (usage.alarmWakeups > 0) DetailLine("Alarm wakeups", usage.alarmWakeups.toString())
      if (usage.jobMs > 0L) DetailLine("Jobs and sync", BatteryFormat.duration(usage.jobMs))
      if (usage.mobileBytes + usage.wifiBytes > 0L) {
        DetailLine("Mobile / Wi-Fi data", "${BatteryFormat.bytes(usage.mobileBytes)} / ${BatteryFormat.bytes(usage.wifiBytes)}")
        DetailLine("Background data", BatteryFormat.bytes(usage.backgroundBytes))
      }
      if (usage.procCpuTicks > 0L) DetailLine("/proc CPU ticks", usage.procCpuTicks.toString())
      usage.peakBatteryTempC?.let { DetailLine("Battery peak while open", BatteryFormat.temp(it)) }
      usage.peakCpuTempC?.let { DetailLine("CPU peak while open", BatteryFormat.temp(it)) }
    }
    if (anomaly != null) {
      if (usage != null) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      DetailLine("Rule", anomaly.ruleId.name)
      DetailLine("First seen", dateTime(anomaly.detectedAtMs))
      anomaly.evidence.forEach { (key, value) -> DetailLine(key, (value as? JsonPrimitive)?.content ?: value.toString()) }
    }
  }
}

@Composable
private fun HeatSheet(detail: CycleDetail, onDismiss: () -> Unit) {
  val cycle = detail.cycle
  fun range(average: Double?, peak: Double?) = "${average?.let(BatteryFormat::temp) ?: "–"} / ${peak?.let(BatteryFormat::temp) ?: "–"}"
  BatteryBottomSheet(onDismiss) {
    SheetTitle(
      title = "Heat",
      subtitle =
        when {
          cycle.batteryTempPeakC == null -> "No temperature readings yet."
          cycle.batteryWarm42Ms > 0L -> "The battery got hot for ${BatteryFormat.duration(cycle.batteryWarm42Ms)}. Frequent heat ages it faster."
          cycle.batteryWarm38Ms > 0L -> "The battery was warm for ${BatteryFormat.duration(cycle.batteryWarm38Ms)}, which is normal in heavy use."
          else -> "Your battery stayed cool this cycle."
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      DetailLine("Battery average / peak", range(cycle.batteryTempAvgC, cycle.batteryTempPeakC))
      DetailLine("CPU average / peak", range(cycle.cpuTempAvgC, cycle.cpuTempPeakC))
      DetailLine("Board or skin peak", cycle.skinTempPeakC?.let(BatteryFormat::temp) ?: "–")
      DetailLine("Battery at 38°C or more", BatteryFormat.duration(cycle.batteryWarm38Ms))
      DetailLine("Battery at 42°C or more", BatteryFormat.duration(cycle.batteryWarm42Ms))
      DetailLine("Slowed down by heat", "${cycle.throttleEventCount} ${if (cycle.throttleEventCount == 1) "reading" else "readings"}")
    }
    if (detail.heatSpikes.isNotEmpty()) {
      Text(text = "Heat spikes", style = MaterialTheme.typography.titleMedium)
      detail.heatSpikes.asReversed().take(MAX_SPIKES).forEach { HeatSpikeRow(it, detail) }
    }
  }
}

@Composable
private fun BatteryInsightsSheet(state: BatteryUiState, onDismiss: () -> Unit) {
  val shown = state.detail?.cycle
  BatteryBottomSheet(onDismiss) {
    SheetTitle(title = "Battery health & insights")
    BatteryInsightsContent(
      insights = state.insights,
      residency = shown?.cpuFreqResidency.orEmpty(),
      cycleName = shown?.let { if (it.status == CycleStatus.ACTIVE) "this cycle" else cycleLabel(it) }.orEmpty(),
    )
  }
}

private const val MAX_SPIKES = 12

@Composable
private fun HeatSpikeRow(spike: HeatSpike, detail: CycleDetail) {
  val app = spike.foregroundPackage?.let { pkg -> detail.appUsage.firstOrNull { it.packageName == pkg }?.name ?: pkg }
  val context =
    when {
      spike.isBypass -> "On Bypass"
      spike.isCharging -> "While charging"
      spike.screenOn -> app?.let { "Using $it" } ?: "In use"
      else -> "While idle"
    }
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(text = context, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
      val tone = StatusTones.amber
      spike.peakBatteryTempC?.let { StatusPill(text = BatteryFormat.temp(it), containerColor = tone.container, contentColor = tone.content) }
    }
    val parts =
      listOfNotNull(
        dateTime(spike.startedAtMs),
        spike.endedAtMs?.let { BatteryFormat.duration(it - spike.startedAtMs) } ?: "ongoing",
        spike.peakCpuTempC?.let { "CPU ${BatteryFormat.temp(it)}" },
        "slowed down".takeIf { spike.throttling },
        spike.topProcesses.firstOrNull()?.let { "busiest: ${it.name}" },
      )
    Text(
      text = parts.joinToString(" · "),
      style = MaterialTheme.typography.bodySmall.tabular(),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(state: BatteryUiState, actions: BatteryActions, onDismiss: () -> Unit) {
  val viewingPast = !state.isShowingCurrent
  val scopes =
    remember(viewingPast, state.detail?.cycle?.id) {
      buildList {
        if (viewingPast) state.detail?.let { add(ExportScope.SelectedCycles(setOf(it.cycle.id))) }
        add(ExportScope.CurrentCycle)
        listOf(3, 7, 30).forEach { add(ExportScope.LastCycles(it)) }
        listOf(1, 7, 30).forEach { add(ExportScope.LastDays(it)) }
        add(ExportScope.All)
      }
    }
  var scope by remember(scopes) { mutableStateOf(scopes.first()) }
  var pickingRange by remember { mutableStateOf(false) }
  val hasData = state.databaseStats.sampleCount > 0
  val enabled = hasData && !state.isExporting

  val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.JSON.mimeType)) { uri -> uri?.let { actions.onSave(it, scope, ExportFormat.JSON) } }
  val saveDatabase = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.DATABASE.mimeType)) { uri -> uri?.let { actions.onSave(it, scope, ExportFormat.DATABASE) } }

  BatteryBottomSheet(onDismiss) {
    SheetTitle(
      title = "Export for AI",
      subtitle = if (hasData) "Hand your battery history to an AI assistant or keep a copy." else "Nothing has been recorded yet.",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      scopes.forEach { option -> FilterChip(selected = scope == option, onClick = { scope = option }, label = { Text(text = option.label) }) }
      val custom = scope as? ExportScope.CustomRange
      FilterChip(
        selected = custom != null,
        onClick = { pickingRange = true },
        label = { Text(text = custom?.let { "${date(it.fromMs)} – ${date(it.toMs)}" } ?: "Custom range") },
      )
    }

    Button(onClick = { actions.onCopyBrief(scope) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
      ButtonContent(KernelIcons.Copy, "Copy AI brief")
    }
    ExportRow(
      title = "Full JSON",
      description = "Every reading, app and charge in this range",
      enabled = enabled,
      onShare = { actions.onShare(scope, ExportFormat.JSON) },
      onSave = { launchSafely { saveJson.launch(BatteryReportExporter.fileName(ExportFormat.JSON)) } },
    )
    ExportRow(
      title = "Raw database",
      description = "The complete SQLite history, whatever range is selected",
      enabled = enabled,
      onShare = { actions.onShare(scope, ExportFormat.DATABASE) },
      onSave = { launchSafely { saveDatabase.launch(BatteryReportExporter.fileName(ExportFormat.DATABASE)) } },
    )
    Text(
      text = "Exports include the names of apps you use. Share them only with people and services you trust.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  if (pickingRange) {
    val picker = rememberDateRangePickerState()
    val from = picker.selectedStartDateMillis
    val to = picker.selectedEndDateMillis ?: from
    DatePickerDialog(
      onDismissRequest = { pickingRange = false },
      confirmButton = {
        TextButton(
          enabled = from != null && to != null,
          onClick = {
            if (from != null && to != null) scope = ExportScope.CustomRange(localMidnight(from), localMidnight(to, plusDays = 1) - 1L)
            pickingRange = false
          },
        ) { Text(text = "Use range") }
      },
      dismissButton = { TextButton(onClick = { pickingRange = false }) { Text(text = "Cancel") } },
    ) { DateRangePicker(state = picker, modifier = Modifier.weight(1f)) }
  }
}

@Composable
private fun ExportRow(
  title: String,
  description: String,
  enabled: Boolean,
  onShare: () -> Unit,
  onSave: () -> Unit,
) {
  KernelCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, border = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = title, style = MaterialTheme.typography.titleSmall)
      Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FilledTonalButton(onClick = onShare, enabled = enabled, modifier = Modifier.weight(1f)) { ButtonContent(KernelIcons.Share, "Share") }
      OutlinedButton(onClick = onSave, enabled = enabled, modifier = Modifier.weight(1f)) { Text(text = "Save") }
    }
  }
}

@Composable
private fun ButtonContent(icon: ImageVector, text: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Text(text = text)
  }
}

@Composable
private fun MonitorSettingsSheet(
  state: BatteryUiState,
  isRunning: Boolean,
  actions: BatteryActions,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val preferences = state.preferences
  var confirmClear by remember { mutableStateOf(false) }
  var pendingRetention by remember { mutableStateOf<Int?>(null) }
  var unrestricted by remember { mutableStateOf(isUnrestricted(context)) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { unrestricted = isUnrestricted(context) }

  BatteryBottomSheet(onDismiss) {
    SheetTitle(title = "Monitor settings")
    Column {
      SettingSwitch(
        title = "Battery monitor",
        description = if (isRunning) "Running quietly in the background" else "Off",
        checked = isRunning || preferences.monitoringEnabled,
        onChange = { if (it) actions.onStart() else actions.onStop() },
      )
      SettingSwitch(
        title = "Start on boot",
        description = "Resume monitoring after a restart",
        checked = preferences.startOnBoot,
        onChange = actions.onStartOnBootChange,
      )
      SettingSwitch(
        title = "Overheat and drain alerts",
        description = "Notify only about serious problems, at most once an hour each",
        checked = preferences.alertsEnabled,
        onChange = actions.onAlertsChange,
      )
      SettingSwitch(
        title = "Battery temperature alert",
        description = "Notify when the battery reaches ${preferences.tempAlertC}°C",
        checked = preferences.tempAlertEnabled,
        onChange = actions.onTempAlertChange,
      )
      if (preferences.tempAlertEnabled) TempAlertSlider(celsius = preferences.tempAlertC, onChange = actions.onTempAlertCChange)
    }

    if (!unrestricted) {
      KernelCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, border = null) {
        Text(text = "Android may stop the monitor to save power", style = MaterialTheme.typography.titleSmall)
        Text(
          text = "Set KernelMan to “Unrestricted” so your history has no gaps.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(onClick = { startActivitySafely(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) {} }) {
          Text(text = "Open battery settings")
        }
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      SectionLabel(title = "Start a new cycle after charging by")
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(10, 15, 20, 30).forEach { delta ->
          FilterChip(
            selected = preferences.meaningfulChargeDeltaPct == delta,
            onClick = { actions.onMeaningfulChargeChange(delta) },
            label = { Text(text = "$delta%") },
          )
        }
      }
      Text(
        text = "Reaching 80% or your charge limit also counts. Smaller top-ups stay in the same cycle.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      SectionLabel(title = "Keep history")
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0 to "Forever", 365 to "1 year", 90 to "90 days", 30 to "30 days").forEach { (days, label) ->
          FilterChip(
            selected = preferences.retentionDays == days,
            // Shortening the window deletes data straight away, so it is confirmed first.
            onClick = { if (days == 0) actions.onRetentionChange(0) else if (days != preferences.retentionDays) pendingRetention = days },
            label = { Text(text = label) },
          )
        }
      }
      val stats = state.databaseStats
      Text(
        text = "${BatteryFormat.bytes(stats.sizeBytes)} · ${stats.cycleCount} cycles · ${stats.sampleCount} readings · ${stats.plugSessionCount} plug-ins",
        style = MaterialTheme.typography.bodySmall.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(
        onClick = { actions.onShare(ExportScope.All, ExportFormat.DATABASE) },
        enabled = state.databaseStats.sampleCount > 0 && !state.isExporting,
        modifier = Modifier.weight(1f),
      ) { ButtonContent(KernelIcons.Database, "Export .db") }
      OutlinedButton(
        onClick = { confirmClear = true },
        enabled = state.databaseStats.sampleCount > 0,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.weight(1f),
      ) { Text(text = "Clear history") }
    }
  }

  if (confirmClear) {
    ConfirmDialog(
      title = "Clear battery history?",
      text = "This permanently deletes every recorded cycle, reading and plug-in. Export it first if you want a copy.",
      confirm = "Clear history",
      onConfirm = actions.onClearHistory,
      onDismiss = { confirmClear = false },
    )
  }
  pendingRetention?.let { days ->
    ConfirmDialog(
      title = "Keep only the last $days days?",
      text = "Older cycles are permanently deleted now, and from then on as they age.",
      confirm = "Delete older",
      onConfirm = { actions.onRetentionChange(days) },
      onDismiss = { pendingRetention = null },
    )
  }
}

@Composable
private fun ConfirmDialog(
  title: String,
  text: String,
  confirm: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = title) },
    text = { Text(text = text) },
    confirmButton = {
      TextButton(
        onClick = {
          onDismiss()
          onConfirm()
        },
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
      ) { Text(text = confirm) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(text = "Cancel") } },
  )
}

@Composable
private fun SettingSwitch(
  title: String,
  description: String,
  checked: Boolean,
  onChange: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.titleSmall)
      Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = null)
  }
}

/** Changes the alert only when the drag ends, so dragging doesn't write preferences on every step. */
@Composable
private fun TempAlertSlider(celsius: Int, onChange: (Int) -> Unit) {
  var dragged by remember(celsius) { mutableStateOf(celsius.toFloat()) }
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text(text = "Alert at", style = MaterialTheme.typography.labelMedium)
      Text(text = "${dragged.roundToInt()}°C", style = MaterialTheme.typography.labelMedium.tabular(), fontWeight = FontWeight.SemiBold)
    }
    Slider(
      value = dragged,
      onValueChange = { dragged = it },
      onValueChangeFinished = { onChange(dragged.roundToInt()) },
      valueRange = TEMP_ALERT_RANGE_C.first.toFloat()..TEMP_ALERT_RANGE_C.last.toFloat(),
      steps = TEMP_ALERT_RANGE_C.last - TEMP_ALERT_RANGE_C.first - 1,
      modifier = Modifier.semantics { contentDescription = "Battery temperature alert" },
    )
  }
}

// endregion

private fun dateTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

private fun date(ms: Long): String = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(ms))

/** The date picker reports days as UTC midnights; exports need the same calendar day in local time. */
private fun localMidnight(utcMidnightMs: Long, plusDays: Int = 0): Long {
  val picked = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMidnightMs }
  return Calendar
    .getInstance()
    .apply {
      clear()
      set(picked.get(Calendar.YEAR), picked.get(Calendar.MONTH), picked.get(Calendar.DAY_OF_MONTH) + plusDays)
    }.timeInMillis
}

private fun needsNotificationPermission(context: Context): Boolean =
  Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

private fun isUnrestricted(context: Context): Boolean =
  context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

private fun openAppInfo(context: Context, packageName: String) =
  startActivitySafely(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) {}

private fun startActivitySafely(context: Context, intent: Intent, onFailure: (String) -> Unit) {
  try {
    context.startActivity(intent)
  } catch (_: ActivityNotFoundException) {
    onFailure("No app can handle this")
  }
}

/** Some stripped-down ROMs ship without a document picker. */
private fun launchSafely(launch: () -> Unit) {
  try {
    launch()
  } catch (_: ActivityNotFoundException) {
    // Sharing remains available.
  }
}
