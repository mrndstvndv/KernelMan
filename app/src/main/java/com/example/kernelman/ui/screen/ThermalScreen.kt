package com.example.kernelman.ui.screen

import android.Manifest
import android.app.StatusBarManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.thermal.OverlayMetricItem
import com.example.kernelman.thermal.OverlayTileService
import com.example.kernelman.thermal.ThermalCategory
import com.example.kernelman.thermal.ThermalClassifier
import com.example.kernelman.thermal.ThermalOverlayService
import com.example.kernelman.ui.component.ActiveThrottlingCard
import com.example.kernelman.ui.component.BatteryBoardLiveCard
import com.example.kernelman.ui.component.CpuLiveCard
import com.example.kernelman.ui.component.ErrorCard
import com.example.kernelman.ui.component.GpuLiveCard
import com.example.kernelman.ui.component.KernelCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.MemoryZramLiveCard
import com.example.kernelman.ui.component.OverlayControlCard
import com.example.kernelman.ui.component.SectionLabel
import com.example.kernelman.ui.component.ThermalSensorRow
import com.example.kernelman.ui.theme.tabular

private enum class MonitorSubTab(val label: String) {
  OVERVIEW("Overlay & Live"),
  SENSORS("Sensors"),
}

@Composable
fun ThermalScreen(
  isActiveTab: Boolean = true,
  modifier: Modifier = Modifier,
  viewModel: ThermalViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val isOverlayRunning by ThermalOverlayService.isRunning.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  var pendingOverlayStart by remember { mutableStateOf(false) }
  var showOverlayPermissionDialog by remember { mutableStateOf(false) }
  var isLifecycleStarted by remember {
    mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
  }

  fun hasNotificationPermission(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
      PackageManager.PERMISSION_GRANTED

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
      if (isGranted && pendingOverlayStart && Settings.canDrawOverlays(context)) {
        ThermalOverlayService.start(
          context = context,
          useFahrenheit = state.useFahrenheit,
          intervalMs = state.refreshInterval.millis,
        )
      } else if (!isGranted && pendingOverlayStart) {
        Toast.makeText(context, "Notification permission denied", Toast.LENGTH_SHORT).show()
      }
      pendingOverlayStart = false
    }

  val overlayPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.StartActivityForResult(),
    ) {
      if (Settings.canDrawOverlays(context)) {
        if (pendingOverlayStart) {
          if (!hasNotificationPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          } else {
            ThermalOverlayService.start(
              context = context,
              useFahrenheit = state.useFahrenheit,
              intervalMs = state.refreshInterval.millis,
            )
            pendingOverlayStart = false
          }
        }
      } else {
        Toast.makeText(context, "Overlay permission not granted", Toast.LENGTH_SHORT).show()
        pendingOverlayStart = false
      }
    }

  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_START -> isLifecycleStarted = true
          Lifecycle.Event.ON_STOP -> isLifecycleStarted = false
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    isLifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.setScreenActive(false)
    }
  }

  LaunchedEffect(isLifecycleStarted, isActiveTab, viewModel) {
    viewModel.setScreenActive(isLifecycleStarted && isActiveTab)
  }

  if (showOverlayPermissionDialog) {
    AlertDialog(
      onDismissRequest = {
        showOverlayPermissionDialog = false
        pendingOverlayStart = false
      },
      title = { Text(text = "Screen Overlay Permission Needed") },
      text = {
        Text(
          text = "Enable 'Display over other apps' from System Settings to float live temperatures over other apps.",
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showOverlayPermissionDialog = false
            val intent =
              Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "package:${context.packageName}".toUri(),
              )
            overlayPermissionLauncher.launch(intent)
          },
        ) {
          Text(text = "Open Settings")
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showOverlayPermissionDialog = false
            pendingOverlayStart = false
          },
        ) {
          Text(text = "Cancel")
        }
      },
    )
  }

  ThermalScreen(
    state = state,
    isOverlayRunning = isOverlayRunning,
    onTogglePause = viewModel::togglePause,
    onSelectInterval = { interval ->
      viewModel.setRefreshInterval(interval)
      ThermalOverlayService.updateConfig(
        context = context,
        useFahrenheit = state.useFahrenheit,
        intervalMs = interval.millis,
      )
    },
    onToggleUnit = {
      val nextUseFahrenheit = !state.useFahrenheit
      viewModel.toggleUnit()
      ThermalOverlayService.updateConfig(
        context = context,
        useFahrenheit = nextUseFahrenheit,
        intervalMs = state.refreshInterval.millis,
      )
    },
    onToggleOverlay = { enable ->
      if (enable) {
        pendingOverlayStart = true
        if (!Settings.canDrawOverlays(context)) {
          showOverlayPermissionDialog = true
        } else if (!hasNotificationPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
          ThermalOverlayService.start(
            context = context,
            useFahrenheit = state.useFahrenheit,
            intervalMs = state.refreshInterval.millis,
          )
          pendingOverlayStart = false
        }
      } else {
        pendingOverlayStart = false
        ThermalOverlayService.stop(context)
      }
    },
    onShowInactiveAndRawChanged = viewModel::setShowInactiveAndRaw,
    onSelectCategory = viewModel::selectCategory,
    onSearchQueryChanged = viewModel::setSearchQuery,
    onToggleOverlayItem = viewModel::toggleOverlayItem,
    onOverlayTextSizeChanged = viewModel::setOverlayTextSizeSp,
    onResetOverlayItems = viewModel::resetOverlayItems,
    onAddQuickSettingsTile =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        {
          OverlayTileService.requestAddTile(context) { resultCode ->
            val message =
              when (resultCode) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Quick Settings tile added"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Quick Settings tile already added"
                else -> null
              }
            if (message != null) {
              Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
          }
        }
      } else {
        null
      },
    onRetry = viewModel::retry,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThermalScreen(
  state: ThermalUiState,
  isOverlayRunning: Boolean,
  onTogglePause: () -> Unit,
  onSelectInterval: (RefreshInterval) -> Unit,
  onToggleUnit: () -> Unit,
  onToggleOverlay: (Boolean) -> Unit,
  onShowInactiveAndRawChanged: (Boolean) -> Unit,
  onSelectCategory: (ThermalCategory?) -> Unit,
  onSearchQueryChanged: (String) -> Unit,
  onToggleOverlayItem: (OverlayMetricItem) -> Unit,
  onOverlayTextSizeChanged: (Float) -> Unit,
  onResetOverlayItems: () -> Unit,
  onAddQuickSettingsTile: (() -> Unit)?,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var intervalMenuExpanded by remember { mutableStateOf(false) }
  var activeSubTab by rememberSaveable { mutableStateOf(MonitorSubTab.OVERVIEW) }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  val throttlingDevices =
    remember(state.snapshot.coolingDevices) {
      ThermalClassifier.activeThrottlingDevices(state.snapshot.coolingDevices)
    }
  val filteredSensors =
    remember(
      state.snapshot.sensors,
      state.showInactiveAndRaw,
      state.selectedCategory,
      state.searchQuery,
    ) {
      state.filteredSensors
    }

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    contentWindowInsets = WindowInsets.statusBars,
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "Monitor",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
          )
        },
        actions = {
          // Interval pill
          Box {
            Surface(
              onClick = { intervalMenuExpanded = true },
              shape = CircleShape,
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              contentColor = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(end = 6.dp),
            ) {
              Text(
                text = state.refreshInterval.label,
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
              )
            }
            DropdownMenu(
              expanded = intervalMenuExpanded,
              onDismissRequest = { intervalMenuExpanded = false },
            ) {
              RefreshInterval.entries.forEach { interval ->
                DropdownMenuItem(
                  text = { Text(text = interval.label) },
                  onClick = {
                    intervalMenuExpanded = false
                    onSelectInterval(interval)
                  },
                )
              }
            }
          }

          // Temperature unit pill
          Surface(
            onClick = onToggleUnit,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = 6.dp),
          ) {
            Text(
              text = if (state.useFahrenheit) "°F" else "°C",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            )
          }

          // Pause / Resume icon button
          FilledTonalIconButton(
            onClick = onTogglePause,
            modifier = Modifier.padding(end = 8.dp).size(36.dp),
          ) {
            Icon(
              imageVector = if (state.isPaused) KernelIcons.Play else KernelIcons.Pause,
              contentDescription = if (state.isPaused) "Resume live polling" else "Pause live polling",
              modifier = Modifier.size(18.dp),
            )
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
    if (state.isLoading && state.snapshot.timestampMs == 0L) {
      Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding =
          PaddingValues(
            start = KernelTokens.ScreenHorizontalPadding,
            end = KernelTokens.ScreenHorizontalPadding,
            top = 8.dp,
            bottom = KernelTokens.FloatingNavClearance,
          ),
        verticalArrangement = Arrangement.spacedBy(KernelTokens.CardGap),
      ) {
        item(key = "monitor_subtab_switcher") {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            MonitorSubTab.entries.forEachIndexed { index, subTab ->
              val label =
                if (subTab == MonitorSubTab.SENSORS && state.snapshot.timestampMs > 0L) {
                  "Sensors (${filteredSensors.size})"
                } else {
                  subTab.label
                }
              SegmentedButton(
                selected = activeSubTab == subTab,
                onClick = { activeSubTab = subTab },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = MonitorSubTab.entries.size),
                label = { Text(text = label, maxLines = 1) },
              )
            }
          }
        }

        state.errorMessage?.let { errorMessage ->
          item(key = "monitor_error") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              ErrorCard(message = errorMessage)
              Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text(text = "Retry")
              }
            }
          }
        }

        if (activeSubTab == MonitorSubTab.OVERVIEW) {
          item(key = "overlay_control") {
            OverlayControlCard(
              isRunning = isOverlayRunning,
              selectedItems = state.overlayItems,
              textSizeSp = state.overlayTextSizeSp,
              onToggle = onToggleOverlay,
              onToggleItem = onToggleOverlayItem,
              onTextSizeChanged = onOverlayTextSizeChanged,
              onResetItems = onResetOverlayItems,
              onAddQuickSettingsTile = onAddQuickSettingsTile,
            )
          }

          if (state.snapshot.timestampMs > 0L) {
            item(key = "live_section_label") {
              SectionLabel(
                title = if (state.isPaused) "Live Telemetry (Paused)" else "Live Telemetry",
                modifier = Modifier.padding(top = 4.dp),
              )
            }

            item(key = "cpu_live") {
              CpuLiveCard(
                cpuUsagePercent = state.cpuUsagePercent,
                clusters = state.snapshot.cpuClusters,
                cpuSummary = state.snapshot.summary.cpu,
                usageSparkline = state.sparklines.cpuUsage,
                useFahrenheit = state.useFahrenheit,
              )
            }

            item(key = "gpu_live") {
              GpuLiveCard(
                gpu = state.snapshot.gpu,
                gpuSummary = state.snapshot.summary.gpu,
                loadSparkline = state.sparklines.gpuLoad,
                tempSparkline = state.sparklines.gpuTemp,
                useFahrenheit = state.useFahrenheit,
              )
            }

            item(key = "mem_live") {
              MemoryZramLiveCard(
                memory = state.snapshot.memory,
                zram = state.snapshot.zram,
                ramSparkline = state.sparklines.ramUsedPercent,
              )
            }

            item(key = "batt_live") {
              BatteryBoardLiveCard(
                battery = state.snapshot.battery,
                batterySummary = state.snapshot.summary.battery,
                skinBoardSummary = state.snapshot.summary.skinBoard,
                batteryTempSparkline = state.sparklines.batteryTemp,
                useFahrenheit = state.useFahrenheit,
              )
            }

            if (throttlingDevices.isNotEmpty()) {
              item(key = "active_throttling") {
                ActiveThrottlingCard(devices = throttlingDevices)
              }
            }
          }
        } else {
          // Sensors tab
          item(key = "sensor_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchQueryChanged,
                placeholder = { Text(text = "Search sensors or zones") },
                leadingIcon = {
                  Icon(
                    imageVector = KernelIcons.Search,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                  )
                },
                trailingIcon = {
                  if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChanged("") }) {
                      Icon(
                        imageVector = KernelIcons.Close,
                        contentDescription = "Clear search",
                        modifier = Modifier.size(18.dp),
                      )
                    }
                  }
                },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
              )

              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                FilterChip(
                  selected = state.selectedCategory == null,
                  onClick = { onSelectCategory(null) },
                  label = { Text(text = "All") },
                )
                ThermalCategory.entries.forEach { category ->
                  FilterChip(
                    selected = state.selectedCategory == category,
                    onClick = {
                      onSelectCategory(if (state.selectedCategory == category) null else category)
                    },
                    label = { Text(text = category.label) },
                  )
                }
              }

              KernelCard(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalSpacing = 0.dp,
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                      text = "Include inactive & raw",
                      style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                      text = "${filteredSensors.size} sensors matching filter",
                      style = MaterialTheme.typography.bodySmall.tabular(),
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  Switch(
                    checked = state.showInactiveAndRaw,
                    onCheckedChange = onShowInactiveAndRawChanged,
                  )
                }
              }
            }
          }

          if (filteredSensors.isEmpty()) {
            item(key = "no_sensors") {
              KernelCard(contentPadding = PaddingValues(24.dp)) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                  Text(
                    text = "No matching thermal sensors.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          } else {
            itemsIndexed(
              items = filteredSensors,
              key = { _, sensor -> "${sensor.source}:${sensor.id}" },
            ) { index, sensor ->
              val isFirst = index == 0
              val isLast = index == filteredSensors.lastIndex
              val shape =
                when {
                  isFirst && isLast -> RoundedCornerShape(KernelTokens.CardCornerRadius)
                  isFirst ->
                    RoundedCornerShape(
                      topStart = KernelTokens.CardCornerRadius,
                      topEnd = KernelTokens.CardCornerRadius,
                      bottomStart = 4.dp,
                      bottomEnd = 4.dp,
                    )
                  isLast ->
                    RoundedCornerShape(
                      topStart = 4.dp,
                      topEnd = 4.dp,
                      bottomStart = KernelTokens.CardCornerRadius,
                      bottomEnd = KernelTokens.CardCornerRadius,
                    )
                  else -> RoundedCornerShape(4.dp)
                }
              Column {
                ThermalSensorRow(
                  sensor = sensor,
                  useFahrenheit = state.useFahrenheit,
                  shape = shape,
                )
                if (!isLast) {
                  HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
