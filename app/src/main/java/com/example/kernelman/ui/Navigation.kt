package com.example.kernelman.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.kernelman.battery.BatteryMonitorService
import com.example.kernelman.thermal.ThermalOverlayService
import com.example.kernelman.ui.component.FloatingNavBar
import com.example.kernelman.ui.component.TopLevelTab
import com.example.kernelman.ui.screen.BatteryScreen
import com.example.kernelman.ui.screen.BatteryViewModel
import com.example.kernelman.ui.screen.BypassScreen
import com.example.kernelman.ui.screen.BypassViewModel
import com.example.kernelman.ui.screen.CpuScreen
import com.example.kernelman.ui.screen.CpuViewModel
import com.example.kernelman.ui.screen.DoctorScreen
import com.example.kernelman.ui.screen.ProfilesListScreen
import com.example.kernelman.ui.screen.SettingsScreen
import com.example.kernelman.ui.screen.ThermalScreen
import com.example.kernelman.ui.screen.ThermalViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun MainNavigation(
  initialDestination: NavKey? = null,
  pendingDestination: NavKey? = null,
  navigationEventId: Int = 0,
) {
  val backStack = rememberNavBackStack(Main)
  var selectedTab by rememberSaveable { mutableStateOf(initialDestination.toTopLevelTab()) }
  var visitedTabs by remember { mutableStateOf(setOf(selectedTab)) }

  // Share top-level ViewModels at Activity scope so tab switches stay instant and preserve state.
  val cpuViewModel: CpuViewModel = viewModel()
  val batteryViewModel: BatteryViewModel = viewModel()
  val thermalViewModel: ThermalViewModel = viewModel()
  val bypassViewModel: BypassViewModel = viewModel()

  LaunchedEffect(selectedTab) {
    if (selectedTab !in visitedTabs) {
      visitedTabs = visitedTabs + selectedTab
    }
  }

  LaunchedEffect(navigationEventId) {
    if (navigationEventId > 0 && pendingDestination != null) {
      val targetTab = pendingDestination.toTopLevelTab()
      selectedTab = targetTab
      visitedTabs = visitedTabs + targetTab
      while (backStack.size > 1) {
        backStack.removeLastOrNull()
      }
    }
  }

  val isAtRoot = backStack.lastOrNull() == Main

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          BackHandler(enabled = selectedTab != TopLevelTab.HOME) {
            selectedTab = TopLevelTab.HOME
          }

          Box(modifier = Modifier.fillMaxSize()) {
            // Keep visited tabs alive so switching tabs is a pure GPU layer swap with
            // zero recomposition, zero layout recreation, and preserved scroll positions.
            if (TopLevelTab.HOME in visitedTabs) {
              KeepAliveTabSlot(selected = selectedTab == TopLevelTab.HOME) {
                ProfilesListScreen(
                  onOpenSettings = { backStack.add(Settings) },
                  onAddProfile = { backStack.add(ConfigureProfile(profileId = null)) },
                  onEditProfile = { profileId -> backStack.add(ConfigureProfile(profileId = profileId)) },
                  viewModel = cpuViewModel,
                  modifier = Modifier.fillMaxSize(),
                )
              }
            }

            if (TopLevelTab.BATTERY in visitedTabs) {
              KeepAliveTabSlot(selected = selectedTab == TopLevelTab.BATTERY) {
                BatteryScreen(
                  isActiveTab = isAtRoot && selectedTab == TopLevelTab.BATTERY,
                  onOpenSystemDoctor = { backStack.add(SystemDoctor) },
                  viewModel = batteryViewModel,
                  modifier = Modifier.fillMaxSize(),
                )
              }
            }

            if (TopLevelTab.MONITOR in visitedTabs) {
              KeepAliveTabSlot(selected = selectedTab == TopLevelTab.MONITOR) {
                ThermalScreen(
                  isActiveTab = isAtRoot && selectedTab == TopLevelTab.MONITOR,
                  viewModel = thermalViewModel,
                  modifier = Modifier.fillMaxSize(),
                )
              }
            }

            if (TopLevelTab.BYPASS in visitedTabs) {
              KeepAliveTabSlot(selected = selectedTab == TopLevelTab.BYPASS) {
                BypassScreen(
                  isActiveTab = isAtRoot && selectedTab == TopLevelTab.BYPASS,
                  viewModel = bypassViewModel,
                  modifier = Modifier.fillMaxSize(),
                )
              }
            }

            FloatingNavDock(
              selectedTab = selectedTab,
              onSelectTab = { tab ->
                visitedTabs = visitedTabs + tab
                selectedTab = tab
              },
              onAddProfile = { backStack.add(ConfigureProfile(profileId = null)) },
              cpuViewModel = cpuViewModel,
              bypassViewModel = bypassViewModel,
              modifier = Modifier.align(Alignment.BottomCenter).zIndex(10f),
            )
          }
        }

        entry<ConfigureProfile> { key ->
          CpuScreen(
            profileId = key.profileId,
            onBack = { backStack.removeLastOrNull() },
            viewModel = cpuViewModel,
            modifier = Modifier.fillMaxSize(),
          )
        }

        entry<Settings> {
          SettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            onOpenSystemDoctor = { backStack.add(SystemDoctor) },
            modifier = Modifier.fillMaxSize(),
          )
        }

        entry<SystemDoctor> {
          DoctorScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.fillMaxSize(),
          )
        }
      },
  )
}

@Composable
private fun KeepAliveTabSlot(
  selected: Boolean,
  content: @Composable () -> Unit,
) {
  val alpha by
    animateFloatAsState(
      targetValue = if (selected) 1f else 0f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 2400f),
      label = "tabLayerAlpha",
    )
  val semanticsModifier = if (selected) Modifier else Modifier.clearAndSetSemantics {}

  Box(
    modifier =
      Modifier
        .fillMaxSize()
        .zIndex(if (selected) 1f else 0f)
        .graphicsLayer { this.alpha = alpha }
        .then(semanticsModifier),
  ) {
    content()
  }
}

@Composable
private fun FloatingNavDock(
  selectedTab: TopLevelTab,
  onSelectTab: (TopLevelTab) -> Unit,
  onAddProfile: () -> Unit,
  cpuViewModel: CpuViewModel,
  bypassViewModel: BypassViewModel,
  modifier: Modifier = Modifier,
) {
  val isBatteryMonitorRunning by BatteryMonitorService.isRunning.collectAsStateWithLifecycle()
  val isOverlayRunning by ThermalOverlayService.isRunning.collectAsStateWithLifecycle()
  val isBypassActiveFlow =
    remember(bypassViewModel) {
      bypassViewModel.uiState
        .map { state -> state.status?.let { it.isBypassNow || it.isBypassActive } == true }
        .distinctUntilChanged()
    }
  val isBypassActive by isBypassActiveFlow.collectAsStateWithLifecycle(initialValue = false)

  val isAddEnabledFlow =
    remember(cpuViewModel) {
      cpuViewModel.uiState
        .map { it.profileActionInFlight == null }
        .distinctUntilChanged()
    }
  val isAddEnabled by isAddEnabledFlow.collectAsStateWithLifecycle(initialValue = true)

  FloatingNavBar(
    selectedTab = selectedTab,
    onSelectTab = onSelectTab,
    batteryActiveDot = isBatteryMonitorRunning,
    monitorActiveDot = isOverlayRunning,
    bypassActiveDot = isBypassActive,
    showAddFab = selectedTab == TopLevelTab.HOME,
    addFabEnabled = isAddEnabled,
    onAddClick = onAddProfile,
    modifier = modifier,
  )
}

private fun NavKey?.toTopLevelTab(): TopLevelTab =
  when (this) {
    Battery -> TopLevelTab.BATTERY
    Thermal -> TopLevelTab.MONITOR
    BypassCharging -> TopLevelTab.BYPASS
    else -> TopLevelTab.HOME
  }
