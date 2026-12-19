package com.example.kernelman.thermal

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.kernelman.MainActivity
import com.example.kernelman.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal enum class OverlayTileSubtitle {
  ACTIVE,
  OFF,
  NEEDS_PERMISSION,
}

internal data class OverlayTilePresentation(
  val tileState: Int,
  val subtitle: OverlayTileSubtitle,
)

internal fun resolveOverlayTilePresentation(
  isRunning: Boolean,
  canDrawOverlays: Boolean,
): OverlayTilePresentation =
  when {
    isRunning ->
      OverlayTilePresentation(
        tileState = Tile.STATE_ACTIVE,
        subtitle = OverlayTileSubtitle.ACTIVE,
      )
    !canDrawOverlays ->
      OverlayTilePresentation(
        tileState = Tile.STATE_INACTIVE,
        subtitle = OverlayTileSubtitle.NEEDS_PERMISSION,
      )
    else ->
      OverlayTilePresentation(
        tileState = Tile.STATE_INACTIVE,
        subtitle = OverlayTileSubtitle.OFF,
      )
  }

class OverlayTileService : TileService() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var observeJob: Job? = null

  override fun onTileAdded() {
    super.onTileAdded()
    syncTile()
  }

  override fun onStartListening() {
    super.onStartListening()
    syncTile()
    observeJob?.cancel()
    observeJob =
      serviceScope.launch {
        ThermalOverlayService.isRunning.collect { running ->
          syncTile(isRunning = running)
        }
      }
  }

  override fun onStopListening() {
    observeJob?.cancel()
    observeJob = null
    super.onStopListening()
  }

  override fun onDestroy() {
    observeJob?.cancel()
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onClick() {
    super.onClick()
    if (ThermalOverlayService.isRunning.value) {
      ThermalOverlayService.stop(this)
      syncTile(isRunning = false)
      return
    }

    if (!Settings.canDrawOverlays(this)) {
      val openPermissionSettings = {
        val intent =
          Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:$packageName".toUri(),
          ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapseCompat(intent)
      }
      if (isLocked) {
        unlockAndRun(openPermissionSettings)
      } else {
        openPermissionSettings()
      }
      return
    }

    try {
      ThermalOverlayService.start(this)
      syncTile(isRunning = true)
    } catch (exception: Exception) {
      Log.w(TAG, "Failed to start overlay from Quick Settings tile", exception)
      syncTile(isRunning = false)
      val openApp = {
        val intent =
          Intent(this, MainActivity::class.java).apply {
            action = ACTION_QS_TILE_PREFERENCES
            putExtra(Intent.EXTRA_COMPONENT_NAME, componentName(this@OverlayTileService))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
          }
        startActivityAndCollapseCompat(intent)
      }
      if (isLocked) {
        unlockAndRun(openApp)
      } else {
        openApp()
      }
    }
  }

  private fun syncTile(isRunning: Boolean = ThermalOverlayService.isRunning.value) {
    val tile = qsTile ?: return
    val presentation =
      resolveOverlayTilePresentation(
        isRunning = isRunning,
        canDrawOverlays = Settings.canDrawOverlays(this),
      )

    tile.label = getString(R.string.qs_overlay_tile_label)
    tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_overlay)
    tile.state = presentation.tileState

    val subtitleText =
      when (presentation.subtitle) {
        OverlayTileSubtitle.ACTIVE -> getString(R.string.qs_overlay_tile_subtitle_on)
        OverlayTileSubtitle.OFF -> getString(R.string.qs_overlay_tile_subtitle_off)
        OverlayTileSubtitle.NEEDS_PERMISSION -> getString(R.string.qs_overlay_tile_subtitle_permission)
      }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle = subtitleText
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      tile.stateDescription = subtitleText
    }

    tile.updateTile()
  }

  private fun startActivityAndCollapseCompat(intent: Intent) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val pendingIntent =
        PendingIntent.getActivity(
          this,
          0,
          intent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      startActivityAndCollapse(pendingIntent)
    } else {
      @Suppress("DEPRECATION")
      startActivityAndCollapse(intent)
    }
  }

  companion object {
    private const val TAG = "OverlayTileService"

    fun componentName(context: Context): ComponentName =
      ComponentName(context.applicationContext, OverlayTileService::class.java)

    fun requestListeningState(context: Context) {
      runCatching {
        requestListeningState(context.applicationContext, componentName(context))
      }
    }

    fun requestAddTile(
      context: Context,
      onResult: (Int) -> Unit = {},
    ) {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
      val statusBarManager = context.getSystemService(StatusBarManager::class.java) ?: return
      statusBarManager.requestAddTileService(
        componentName(context),
        context.getString(R.string.qs_overlay_tile_label),
        Icon.createWithResource(context, R.drawable.ic_qs_overlay),
        ContextCompat.getMainExecutor(context),
      ) { resultCode ->
        onResult(resultCode)
      }
    }
  }
}
