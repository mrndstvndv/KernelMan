package com.example.kernelman.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.kernelman.ui.screen.BypassScreen
import com.example.kernelman.ui.screen.CpuScreen
import com.example.kernelman.ui.screen.ProfilesListScreen
import com.example.kernelman.ui.screen.SettingsScreen
import com.example.kernelman.ui.screen.ThermalScreen

@Composable
fun MainNavigation(
  initialDestination: NavKey? = null,
  pendingDestination: NavKey? = null,
  navigationEventId: Int = 0,
) {
  val backStack =
    if (initialDestination != null && initialDestination != Main) {
      rememberNavBackStack(Main, initialDestination)
    } else {
      rememberNavBackStack(Main)
    }

  LaunchedEffect(navigationEventId) {
    if (navigationEventId > 0 && pendingDestination != null && backStack.lastOrNull() != pendingDestination) {
      backStack.add(pendingDestination)
    }
  }

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          ProfilesListScreen(
            onOpenLiveStats = { backStack.add(Thermal) },
            onOpenBypassCharging = { backStack.add(BypassCharging) },
            onOpenSettings = { backStack.add(Settings) },
            onAddProfile = { backStack.add(ConfigureProfile(profileId = null)) },
            onEditProfile = { profileId -> backStack.add(ConfigureProfile(profileId = profileId)) },
            modifier = Modifier.fillMaxSize(),
          )
        }
        entry<ConfigureProfile> { key ->
          CpuScreen(
            profileId = key.profileId,
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.fillMaxSize(),
          )
        }
        entry<Settings> {
          SettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.fillMaxSize(),
          )
        }
        entry<Thermal> {
          ThermalScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.fillMaxSize(),
          )
        }
        entry<BypassCharging> {
          BypassScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.fillMaxSize(),
          )
        }
      },
  )
}
