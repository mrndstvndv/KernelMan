package com.example.kernelman.bypass

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.kernelman.MainActivity
import com.example.kernelman.R
import com.example.kernelman.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BypassQuickMode {
  AUTO,
  MANUAL,
  OFF,
}

internal enum class BypassTileSubtitleKind {
  OFF,
  AUTO,
  AUTO_ACTIVE,
  MANUAL,
  MANUAL_ACTIVE,
  LIMIT,
  UNAVAILABLE,
}

internal data class BypassTilePresentation(
  val tileState: Int,
  val quickMode: BypassQuickMode?,
  val subtitleKind: BypassTileSubtitleKind,
  val chargeLimit: Int = 80,
)

internal fun resolveBypassQuickMode(status: BypassStatus): BypassQuickMode? =
  when {
    status.bypassMode == BypassMode.ON -> BypassQuickMode.MANUAL
    status.bypassMode == BypassMode.LIMIT -> null
    status.isAutoGameBypassEnabled -> BypassQuickMode.AUTO
    else -> BypassQuickMode.OFF
  }

internal fun resolveBypassTilePresentation(
  status: BypassStatus?,
  isModuleActive: Boolean,
): BypassTilePresentation {
  if (!isModuleActive) {
    return BypassTilePresentation(
      tileState = Tile.STATE_INACTIVE,
      quickMode = null,
      subtitleKind = BypassTileSubtitleKind.UNAVAILABLE,
    )
  }
  if (status == null) {
    return BypassTilePresentation(
      tileState = Tile.STATE_INACTIVE,
      quickMode = BypassQuickMode.OFF,
      subtitleKind = BypassTileSubtitleKind.OFF,
    )
  }
  val activelyBypassing = status.isBypassNow || status.isBypassActive
  return when {
    status.bypassMode == BypassMode.ON ->
      BypassTilePresentation(
        tileState = Tile.STATE_ACTIVE,
        quickMode = BypassQuickMode.MANUAL,
        subtitleKind =
          if (activelyBypassing) {
            BypassTileSubtitleKind.MANUAL_ACTIVE
          } else {
            BypassTileSubtitleKind.MANUAL
          },
      )
    status.bypassMode == BypassMode.LIMIT ->
      BypassTilePresentation(
        tileState = Tile.STATE_ACTIVE,
        quickMode = null,
        subtitleKind = BypassTileSubtitleKind.LIMIT,
        chargeLimit = status.chargeLimit,
      )
    status.isAutoGameBypassEnabled ->
      BypassTilePresentation(
        tileState = Tile.STATE_ACTIVE,
        quickMode = BypassQuickMode.AUTO,
        subtitleKind =
          if (activelyBypassing) {
            BypassTileSubtitleKind.AUTO_ACTIVE
          } else {
            BypassTileSubtitleKind.AUTO
          },
      )
    else ->
      BypassTilePresentation(
        tileState = Tile.STATE_INACTIVE,
        quickMode = BypassQuickMode.OFF,
        subtitleKind = BypassTileSubtitleKind.OFF,
      )
  }
}

internal data class BypassQuickModeOps(
  val setManualBypass: suspend (Boolean) -> Unit,
  val setAutoGameBypass: suspend (Boolean) -> Unit,
)

internal suspend fun applyBypassQuickMode(
  target: BypassQuickMode,
  currentStatus: BypassStatus?,
  ops: BypassQuickModeOps,
) {
  when (target) {
    BypassQuickMode.OFF -> {
      ops.setManualBypass(false)
      if (currentStatus == null || currentStatus.isAutoGameBypassEnabled) {
        ops.setAutoGameBypass(false)
      }
    }
    BypassQuickMode.AUTO -> {
      if (currentStatus == null || currentStatus.bypassMode != BypassMode.OFF) {
        ops.setManualBypass(false)
      }
      ops.setAutoGameBypass(true)
    }
    BypassQuickMode.MANUAL -> {
      // Enable manual first so an unplugged/over-temp refusal doesn't alter auto-game state.
      ops.setManualBypass(true)
      if (currentStatus?.isAutoGameBypassEnabled == true) {
        ops.setAutoGameBypass(false)
      }
    }
  }
}

private data class BypassDialogUiState(
  val isLoading: Boolean = true,
  val applyingMode: BypassQuickMode? = null,
  val isModuleActive: Boolean = true,
  val status: BypassStatus? = null,
  val errorMessage: String? = null,
)

class BypassTileService : TileService() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var refreshJob: Job? = null
  private var actionJob: Job? = null
  private var activeDialog: ComponentDialog? = null

  private val dialogState = MutableStateFlow(BypassDialogUiState())

  override fun onTileAdded() {
    super.onTileAdded()
    refreshTileState()
  }

  override fun onStartListening() {
    super.onStartListening()
    applyTilePresentation(
      resolveBypassTilePresentation(
        status = lastKnownStatus,
        isModuleActive = lastKnownModuleActive,
      ),
    )
    refreshTileState()
  }

  override fun onStopListening() {
    if (activeDialog == null) {
      refreshJob?.cancel()
      refreshJob = null
    }
    super.onStopListening()
  }

  override fun onDestroy() {
    refreshJob?.cancel()
    actionJob?.cancel()
    runCatching { activeDialog?.dismiss() }
    activeDialog = null
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onClick() {
    super.onClick()
    if (isLocked) {
      unlockAndRun { openModeDialog() }
    } else {
      openModeDialog()
    }
  }

  private fun openModeDialog() {
    runCatching { activeDialog?.dismiss() }

    dialogState.value =
      BypassDialogUiState(
        isLoading = lastKnownStatus == null,
        isModuleActive = lastKnownModuleActive,
        status = lastKnownStatus,
        errorMessage = null,
      )

    val themedContext = ContextThemeWrapper(this, R.style.Theme_MyApplication)
    val dialog = ComponentDialog(themedContext)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCanceledOnTouchOutside(true)

    val composeView =
      ComposeView(themedContext).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
          MyApplicationTheme {
            val state by dialogState.collectAsStateWithLifecycle()
            BypassQsDialogContent(
              state = state,
              onSelectMode = { mode -> onDialogSelectMode(mode) },
              onOpenApp = {
                dialog.dismiss()
                openBypassScreenInApp()
              },
              onDone = { dialog.dismiss() },
            )
          }
        }
      }

    dialog.setContentView(composeView)
    dialog.window?.apply {
      setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
      setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
      addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
      setDimAmount(0.55f)
    }
    dialog.setOnDismissListener {
      if (activeDialog === dialog) {
        activeDialog = null
      }
      refreshJob?.cancel()
      refreshJob = null
      actionJob?.cancel()
      actionJob = null
    }

    activeDialog = dialog
    showDialog(dialog)
    refreshTileState()
  }

  private fun onDialogSelectMode(target: BypassQuickMode) {
    if (dialogState.value.applyingMode != null) return
    val currentStatus = dialogState.value.status

    actionJob?.cancel()
    actionJob =
      serviceScope.launch {
        dialogState.update { it.copy(applyingMode = target, errorMessage = null) }
        try {
          applyBypassQuickMode(
            target = target,
            currentStatus = currentStatus,
            ops =
              BypassQuickModeOps(
                setManualBypass = { enabled -> BypassApi.setManualBypass(enabled) },
                setAutoGameBypass = { enabled -> BypassApi.setAutoGameBypass(enabled) },
              ),
          )
          val updated = BypassApi.fetchStatus(useModuleCli = true)
          lastKnownModuleActive = true
          lastKnownStatus = updated
          dialogState.update {
            it.copy(
              isLoading = false,
              applyingMode = null,
              isModuleActive = true,
              status = updated,
              errorMessage = null,
            )
          }
          applyTilePresentation(resolveBypassTilePresentation(updated, isModuleActive = true))
          requestListeningState(applicationContext)
        } catch (c: CancellationException) {
          throw c
        } catch (e: BypassException) {
          Log.w(TAG, "Failed to switch bypass mode to $target: ${e.error.summary}")
          dialogState.update {
            it.copy(
              applyingMode = null,
              errorMessage = e.error.summary,
            )
          }
          refreshTileState(keepError = true)
        } catch (t: Throwable) {
          Log.w(TAG, "Failed to switch bypass mode to $target", t)
          dialogState.update {
            it.copy(
              applyingMode = null,
              errorMessage = t.message ?: "Failed to update bypass mode.",
            )
          }
        }
      }
  }

  private fun refreshTileState(keepError: Boolean = false) {
    refreshJob?.cancel()
    refreshJob =
      serviceScope.launch {
        try {
          val moduleState = BypassModuleManager.getModuleState()
          val isActive =
            when (moduleState) {
              is ModuleInstallState.Installed -> !moduleState.isDisabled && !moduleState.isPendingRemove
              is ModuleInstallState.PendingReboot -> moduleState.activeVersion != null
              is ModuleInstallState.NotInstalled -> false
            }
          val status = BypassApi.fetchStatus(useModuleCli = isActive)
          lastKnownModuleActive = isActive
          lastKnownStatus = status
          dialogState.update { state ->
            state.copy(
              isLoading = false,
              isModuleActive = isActive,
              status = status,
              errorMessage = if (keepError) state.errorMessage else null,
            )
          }
          applyTilePresentation(resolveBypassTilePresentation(status, isModuleActive = isActive))
        } catch (c: CancellationException) {
          throw c
        } catch (e: BypassException) {
          Log.w(TAG, "Bypass tile refresh failed: ${e.error.summary}")
          dialogState.update { state ->
            state.copy(
              isLoading = false,
              errorMessage = if (keepError) state.errorMessage else e.error.summary,
            )
          }
          applyTilePresentation(
            resolveBypassTilePresentation(lastKnownStatus, isModuleActive = lastKnownModuleActive),
          )
        } catch (t: Throwable) {
          Log.w(TAG, "Bypass tile refresh failed", t)
          dialogState.update { state ->
            state.copy(
              isLoading = false,
              errorMessage = if (keepError) state.errorMessage else (t.message ?: "Failed to read bypass status."),
            )
          }
        }
      }
  }

  private fun applyTilePresentation(presentation: BypassTilePresentation) {
    val tile = qsTile ?: return
    tile.label = getString(R.string.qs_bypass_tile_label)
    tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_bypass)
    tile.state = presentation.tileState

    val subtitleText =
      when (presentation.subtitleKind) {
        BypassTileSubtitleKind.OFF -> getString(R.string.qs_bypass_tile_subtitle_off)
        BypassTileSubtitleKind.AUTO -> getString(R.string.qs_bypass_tile_subtitle_auto)
        BypassTileSubtitleKind.AUTO_ACTIVE -> getString(R.string.qs_bypass_tile_subtitle_auto_active)
        BypassTileSubtitleKind.MANUAL -> getString(R.string.qs_bypass_tile_subtitle_manual)
        BypassTileSubtitleKind.MANUAL_ACTIVE -> getString(R.string.qs_bypass_tile_subtitle_manual_active)
        BypassTileSubtitleKind.LIMIT -> "Limit ${presentation.chargeLimit}%"
        BypassTileSubtitleKind.UNAVAILABLE -> getString(R.string.qs_bypass_tile_subtitle_unavailable)
      }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle = subtitleText
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      tile.stateDescription = subtitleText
    }
    tile.updateTile()
  }

  private fun openBypassScreenInApp() {
    val intent =
      Intent(this, MainActivity::class.java).apply {
        action = ACTION_QS_TILE_PREFERENCES
        putExtra(Intent.EXTRA_COMPONENT_NAME, componentName(this@BypassTileService))
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val pendingIntent =
        PendingIntent.getActivity(
          this,
          1,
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
    private const val TAG = "BypassTileService"

    @Volatile private var lastKnownStatus: BypassStatus? = null
    @Volatile private var lastKnownModuleActive: Boolean = true

    fun componentName(context: Context): ComponentName =
      ComponentName(context.applicationContext, BypassTileService::class.java)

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
        context.getString(R.string.qs_bypass_tile_label),
        Icon.createWithResource(context, R.drawable.ic_qs_bypass),
        ContextCompat.getMainExecutor(context),
      ) { resultCode ->
        onResult(resultCode)
      }
    }
  }
}

@Composable
private fun BypassQsDialogContent(
  state: BypassDialogUiState,
  onSelectMode: (BypassQuickMode) -> Unit,
  onOpenApp: () -> Unit,
  onDone: () -> Unit,
) {
  val status = state.status
  val currentMode = status?.let(::resolveBypassQuickMode)
  val controlsEnabled =
    state.isModuleActive && state.applyingMode == null && (!state.isLoading || status != null)

  Box(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 6.dp,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "Bypass Charging",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
          )
          val subtitle =
            when {
              state.isLoading && status == null -> "Reading charging status…"
              !state.isModuleActive -> "poco_f6_bypass module is not active"
              status != null -> {
                val flow =
                  when {
                    status.isThermalPaused -> "Thermal paused"
                    status.isBypassNow || status.isBypassActive -> "Bypass active"
                    status.isUsbOnline -> "Charging (${status.currentMa} mA)"
                    else -> "Unplugged"
                  }
                "${status.capacity}% · ${status.tempC} °C · $flow"
              }
              else -> "Choose charging bypass mode"
            }
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }

        if (state.isLoading || state.applyingMode != null) {
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
          )
        }

        if (status?.bypassMode == BypassMode.LIMIT) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
          ) {
            Text(
              text = "Currently using Charge Limit (${status.chargeLimit}%). Select a mode below to switch.",
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
          }
        }

        state.errorMessage?.let { error ->
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
          ) {
            Text(
              text = error,
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
          }
        }

        val gameCount = status?.gamePackageList?.size ?: 0
        val autoSubtitle =
          when {
            gameCount == 0 -> "Bypass for selected games (none added yet)"
            gameCount == 1 -> "1 app configured · Bypass while in foreground"
            else -> "$gameCount apps configured · Bypass while in foreground"
          }
        val manualSubtitle =
          when {
            status != null && !status.isUsbOnline -> "Connect charger to enable manual bypass"
            else -> "Hold bypass immediately while plugged in"
          }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          BypassModeOptionRow(
            title = "Auto",
            subtitle = autoSubtitle,
            selected = currentMode == BypassQuickMode.AUTO,
            isApplying = state.applyingMode == BypassQuickMode.AUTO,
            enabled = controlsEnabled,
            onClick = { onSelectMode(BypassQuickMode.AUTO) },
          )
          BypassModeOptionRow(
            title = "Manual",
            subtitle = manualSubtitle,
            selected = currentMode == BypassQuickMode.MANUAL,
            isApplying = state.applyingMode == BypassQuickMode.MANUAL,
            enabled = controlsEnabled,
            onClick = { onSelectMode(BypassQuickMode.MANUAL) },
          )
          BypassModeOptionRow(
            title = "Off",
            subtitle = "Normal battery charging",
            selected = currentMode == BypassQuickMode.OFF,
            isApplying = state.applyingMode == BypassQuickMode.OFF,
            enabled = controlsEnabled,
            onClick = { onSelectMode(BypassQuickMode.OFF) },
          )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onOpenApp) {
            Text(text = "Open app")
          }
          Button(onClick = onDone) {
            Text(text = "Done")
          }
        }
      }
    }
  }
}

@Composable
private fun BypassModeOptionRow(
  title: String,
  subtitle: String,
  selected: Boolean,
  isApplying: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val containerColor =
    if (selected) {
      MaterialTheme.colorScheme.primaryContainer
    } else {
      MaterialTheme.colorScheme.surfaceContainerHighest
    }
  val contentColor =
    if (selected) {
      MaterialTheme.colorScheme.onPrimaryContainer
    } else {
      MaterialTheme.colorScheme.onSurface
    }
  val secondaryColor =
    if (selected) {
      MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
    } else {
      MaterialTheme.colorScheme.onSurfaceVariant
    }

  Surface(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .clickable(enabled = enabled, onClick = onClick),
    shape = RoundedCornerShape(20.dp),
    color = containerColor,
    contentColor = contentColor,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier.weight(1f).padding(end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = secondaryColor,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isApplying) {
        CircularProgressIndicator(
          modifier = Modifier.size(22.dp),
          strokeWidth = 2.5.dp,
          color = contentColor,
        )
      } else {
        RadioButton(
          selected = selected,
          onClick = null,
          colors =
            RadioButtonDefaults.colors(
              selectedColor = MaterialTheme.colorScheme.onPrimaryContainer,
              unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
      }
    }
  }
}
