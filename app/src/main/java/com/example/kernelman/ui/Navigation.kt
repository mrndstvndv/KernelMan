package com.example.kernelman.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.kernelman.thermal.ThermalOverlayService
import com.example.kernelman.ui.component.FloatingNavBar
import com.example.kernelman.ui.component.TopLevelTab
import com.example.kernelman.ui.screen.BypassScreen
import com.example.kernelman.ui.screen.BypassViewModel
import com.example.kernelman.ui.screen.CpuScreen
import com.example.kernelman.ui.screen.CpuViewModel
import com.example.kernelman.ui.screen.ProfilesListScreen
import com.example.kernelman.ui.screen.SettingsScreen
import com.example.kernelman.ui.screen.ThermalScreen
import com.example.kernelman.ui.screen.ThermalViewModel

@Composable
fun MainNavigation(
  initialDestination: NavKey? = null,
  pendingDestination: NavKey? = null,
  navigationEventId: Int = 0,
) {
  val backStack = rememberNavBackStack(Main)
  var selectedTab by rememberSaveable { mutableStateOf(initialDestination.toTopLevelTab()) }

  // Share top-level ViewModels at Activity scope so tab switches stay instant and preserve state.
  val cpuViewModel: CpuViewModel = viewModel()
  val thermalViewModel: ThermalViewModel = viewModel()
  val bypassViewModel: BypassViewModel = viewModel()

  val isOverlayRunning by ThermalOverlayService.isRunning.collectAsStateWithLifecycle()
  val cpuState by cpuViewModel.uiState.collectAsStateWithLifecycle()
  val bypassState by bypassViewModel.uiState.collectAsStateWithLifecycle()
  val isBypassActive =
    bypassState.status?.let { it.isBypassNow || it.isBypassActive } == true

  LaunchedEffect(navigationEventId) {
    if (navigationEventId > 0 && pendingDestination != null) {
      val targetTab = pendingDestination.toTopLevelTab()
      selectedTab = targetTab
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
            Crossfade(
              targetState = selectedTab,
              animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f),
              label = "topLevelTabTransition",
              modifier = Modifier.fillMaxSize(),
            ) { tab ->
              when (tab) {
                TopLevelTab.HOME -> {
                  ProfilesListScreen(
                    onOpenSettings = { backStack.add(Settings) },
                    onAddProfile = { backStack.add(ConfigureProfile(profileId = null)) },
                    onEditProfile = { profileId -> backStack.add(ConfigureProfile(profileId = profileId)) },
                    viewModel = cpuViewModel,
                    modifier = Modifier.fillMaxSize(),
                  )
                }

                TopLevelTab.MONITOR -> {
                  ThermalScreen(
                    isActiveTab = isAtRoot && selectedTab == TopLevelTab.MONITOR,
                    viewModel = thermalViewModel,
                    modifier = Modifier.fillMaxSize(),
                  )
                }

                TopLevelTab.BYPASS -> {
                  BypassScreen(
                    isActiveTab = isAtRoot && selectedTab == TopLevelTab.BYPASS,
                    viewModel = bypassViewModel,
                    modifier = Modifier.fillMaxSize(),
                  )
                }
              }
            }

            FloatingNavBar(
              selectedTab = selectedTab,
              onSelectTab = { selectedTab = it },
              monitorActiveDot = isOverlayRunning,
              bypassActiveDot = isBypassActive,
              showAddFab = selectedTab == TopLevelTab.HOME,
              addFabEnabled = cpuState.profileActionInFlight == null,
              onAddClick = { backStack.add(ConfigureProfile(profileId = null)) },
              modifier = Modifier.align(Alignment.BottomCenter),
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
            modifier = Modifier.fillMaxSize(),
          )
        }
      },
  )
}

private fun NavKey?.toTopLevelTab(): TopLevelTab =
  when (this) {
    Thermal -> TopLevelTab.MONITOR
    BypassCharging -> TopLevelTab.BYPASS
    else -> TopLevelTab.HOME
  }
