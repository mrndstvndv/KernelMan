package com.example.kernelman.ui.screen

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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.thermal.ThermalCategory
import com.example.kernelman.thermal.ThermalClassifier
import com.example.kernelman.ui.component.ActiveThrottlingCard
import com.example.kernelman.ui.component.BatteryBoardLiveCard
import com.example.kernelman.ui.component.CpuLiveCard
import com.example.kernelman.ui.component.ErrorCard
import com.example.kernelman.ui.component.GpuLiveCard
import com.example.kernelman.ui.component.MemoryZramLiveCard
import com.example.kernelman.ui.component.ThermalSensorRow

@Composable
fun ThermalScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: ThermalViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val lifecycleOwner = LocalLifecycleOwner.current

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

  ThermalScreen(
    state = state,
    onBack = onBack,
    onTogglePause = viewModel::togglePause,
    onSelectInterval = viewModel::setRefreshInterval,
    onToggleUnit = viewModel::toggleUnit,
    onShowInactiveAndRawChanged = viewModel::setShowInactiveAndRaw,
    onSelectCategory = viewModel::selectCategory,
    onSearchQueryChanged = viewModel::setSearchQuery,
    onRetry = viewModel::retry,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThermalScreen(
  state: ThermalUiState,
  onBack: () -> Unit,
  onTogglePause: () -> Unit,
  onSelectInterval: (RefreshInterval) -> Unit,
  onToggleUnit: () -> Unit,
  onShowInactiveAndRawChanged: (Boolean) -> Unit,
  onSelectCategory: (ThermalCategory?) -> Unit,
  onSearchQueryChanged: (String) -> Unit,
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
