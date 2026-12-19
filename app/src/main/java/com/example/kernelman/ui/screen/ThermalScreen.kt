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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import com.example.kernelman.ui.component.MemoryZramLiveCard
import com.example.kernelman.ui.component.OverlayControlCard
import com.example.kernelman.ui.component.ThermalSensorRow

@Composable
fun ThermalScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: ThermalViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val isOverlayRunning by ThermalOverlayService.isRunning.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  var pendingOverlayStart by remember { mutableStateOf(false) }
  var showOverlayPermissionDialog by remember { mutableStateOf(false) }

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

  DisposableEffect(lifecycleOwner, viewModel) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_START -> viewModel.setScreenActive(true)
          Lifecycle.Event.ON_STOP -> viewModel.setScreenActive(false)
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
      viewModel.setScreenActive(true)
    }
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.setScreenActive(false)
    }
  }

  if (showOverlayPermissionDialog) {
    AlertDialog(
      onDismissRequest = {
        showOverlayPermissionDialog = false
        pendingOverlayStart = false
      },
      title = { Text(text = "Screen Overlay Permission Needed") },
      text = { Text(text = "Enable 'Display over other apps' from System Settings to float live temperatures over other apps.") },
      confirmButton = {
        TextButton(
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
    onBack = onBack,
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
  onBack: () -> Unit,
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

  Scaffold(
    modifier = modifier,
    topBar = {
      TopAppBar(
        title = { Text(text = "Live Stats") },
        navigationIcon = { TextButton(onClick = onBack) { Text(text = "Back") } },
        actions = {
          TextButton(onClick = onTogglePause) {
            Text(text = if (state.isPaused) "Resume" else "Pause")
          }
          Box {
            TextButton(onClick = { intervalMenuExpanded = true }) {
              Text(text = state.refreshInterval.label)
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
          OutlinedButton(
            onClick = onToggleUnit,
            modifier = Modifier.padding(end = 8.dp),
          ) {
            Text(text = if (state.useFahrenheit) "°F" else "°C")
          }
        },
      )
    },
    containerColor = MaterialTheme.colorScheme.background,
  ) { innerPadding ->
    if (state.isLoading && state.snapshot.timestampMs == 0L) {
      Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    } else {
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

      LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        item {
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

        state.errorMessage?.let { errorMessage ->
          item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              ErrorCard(message = errorMessage)
              Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text(text = "Retry")
              }
            }
          }
        }

        if (state.snapshot.timestampMs > 0L) {
          item {
            CpuLiveCard(
              cpuUsagePercent = state.cpuUsagePercent,
              clusters = state.snapshot.cpuClusters,
              cpuSummary = state.snapshot.summary.cpu,
              usageSparkline = state.sparklines.cpuUsage,
              useFahrenheit = state.useFahrenheit,
            )
          }

          item {
            GpuLiveCard(
              gpu = state.snapshot.gpu,
              gpuSummary = state.snapshot.summary.gpu,
              loadSparkline = state.sparklines.gpuLoad,
              tempSparkline = state.sparklines.gpuTemp,
              useFahrenheit = state.useFahrenheit,
            )
          }

          item {
            MemoryZramLiveCard(
              memory = state.snapshot.memory,
              zram = state.snapshot.zram,
              ramSparkline = state.sparklines.ramUsedPercent,
            )
          }

          item {
            BatteryBoardLiveCard(
              battery = state.snapshot.battery,
              batterySummary = state.snapshot.summary.battery,
              skinBoardSummary = state.snapshot.summary.skinBoard,
              batteryTempSparkline = state.sparklines.batteryTemp,
              useFahrenheit = state.useFahrenheit,
            )
          }

          if (throttlingDevices.isNotEmpty()) {
            item {
              ActiveThrottlingCard(devices = throttlingDevices)
            }
          }

          item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "All Sensors (${filteredSensors.size})",
                  style = MaterialTheme.typography.titleMedium,
                )
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    text = "Show inactive & raw",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Switch(
                    checked = state.showInactiveAndRaw,
                    onCheckedChange = onShowInactiveAndRawChanged,
                  )
                }
              }

              OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchQueryChanged,
                label = { Text(text = "Search sensors") },
                singleLine = true,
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
            }
          }

          if (filteredSensors.isEmpty()) {
            item {
              Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "No matching thermal sensors.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else {
            items(items = filteredSensors, key = { "${it.source}:${it.id}" }) { sensor ->
              ThermalSensorRow(
                sensor = sensor,
                useFahrenheit = state.useFahrenheit,
              )
            }
          }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
      }
    }
  }
}
