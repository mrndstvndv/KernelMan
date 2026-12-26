package com.example.kernelman

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import com.example.kernelman.bypass.BypassTileService
import com.example.kernelman.ui.Battery
import com.example.kernelman.ui.BypassCharging
import com.example.kernelman.ui.MainNavigation
import com.example.kernelman.ui.Thermal
import com.example.kernelman.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
  private var pendingDestination by mutableStateOf<NavKey?>(null)
  private var navigationEventId by mutableIntStateOf(0)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val initialDestination = resolveTileDestination(intent)

    enableEdgeToEdge()
    setContent {
      MyApplicationTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
          MainNavigation(
            initialDestination = initialDestination,
            pendingDestination = pendingDestination,
            navigationEventId = navigationEventId,
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    resolveTileDestination(intent)?.let { destination ->
      pendingDestination = destination
      navigationEventId += 1
    }
  }

  private fun resolveTileDestination(intent: Intent?): NavKey? {
    if (intent?.getStringExtra(EXTRA_DESTINATION) == DESTINATION_BATTERY) return Battery
    if (intent?.action != TileService.ACTION_QS_TILE_PREFERENCES) return null
    val component =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
      } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
      }
    return when (component?.className) {
      BypassTileService::class.java.name -> BypassCharging
      else -> Thermal
    }
  }

  companion object {
    const val EXTRA_DESTINATION = "com.example.kernelman.extra.DESTINATION"
    const val DESTINATION_BATTERY = "battery"
  }
}
