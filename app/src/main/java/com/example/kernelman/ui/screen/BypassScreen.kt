package com.example.kernelman.ui.screen

import android.app.StatusBarManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.bypass.BypassMode
import com.example.kernelman.bypass.BypassModuleManager
import com.example.kernelman.bypass.BypassStatus
import com.example.kernelman.bypass.BypassTileService
import com.example.kernelman.bypass.BypassUiState
import com.example.kernelman.bypass.InstalledAppInfo
import com.example.kernelman.bypass.ModuleInstallState
import com.example.kernelman.ui.component.ErrorCard
import com.example.kernelman.ui.component.KernelCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.StatusPill
import com.example.kernelman.ui.theme.OnStatusGreenContainerDark
import com.example.kernelman.ui.theme.OnStatusGreenContainerLight
import com.example.kernelman.ui.theme.StatusGreenContainerDark
import com.example.kernelman.ui.theme.StatusGreenContainerLight
import com.example.kernelman.ui.theme.tabular
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val BypassFccPresets =
  listOf(
    0 to "0 mA (True)",
    200_000 to "200 mA",
    300_000 to "300 mA",
    500_000 to "500 mA",
  )

@Composable
fun BypassScreen(
  isActiveTab: Boolean = true,
  modifier: Modifier = Modifier,
  viewModel: BypassViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  var isLifecycleResumed by remember {
    mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
  }

  LaunchedEffect(viewModel) {
    viewModel.snackbarMessages.collect { message ->
      snackbarHostState.showSnackbar(message)
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
          Lifecycle.Event.ON_PAUSE -> isLifecycleResumed = false
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    isLifecycleResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.setScreenActive(false)
    }
  }

  LaunchedEffect(isLifecycleResumed, isActiveTab, viewModel) {
    viewModel.setScreenActive(isLifecycleResumed && isActiveTab)
  }

  BypassScreen(
    state = state,
    snackbarHostState = snackbarHostState,
    onRefreshAll = viewModel::refreshAll,
    onInstallOrUpdate = viewModel::installOrUpdateModule,
    onUninstall = viewModel::uninstallModule,
    onReboot = viewModel::rebootDevice,
    onDismissRebootPrompt = viewModel::dismissRebootPrompt,
    onOpenBatterySettings = { openBatterySettings(context) },
    onRecheckConflict = viewModel::recheckConflict,
    onSelectChooserMode = viewModel::selectChooserMode,
    onToggleChargeLimit = viewModel::setChargeLimitEnabled,
    onApplyChargeLimit = viewModel::applyChargeLimit,
    onUpdateThermalLimits = viewModel::updateThermalLimits,
    onSelectBypassFcc = viewModel::setBypassFccFloor,
    onEmergencyRestore = viewModel::emergencyRestore,
    onToggleDaemon = viewModel::toggleDaemon,
    onRemoveGamePackage = viewModel::removeGamePackage,
    onOpenAppPicker = viewModel::ensureInstalledAppsLoaded,
    onApplySelectedGames = viewModel::applySelectedGamePackages,
    onRefreshLog = viewModel::refreshDaemonLog,
    onAddQuickSettingsTile =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        {
          BypassTileService.requestAddTile(context) { resultCode ->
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
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BypassScreen(
  state: BypassUiState,
  snackbarHostState: SnackbarHostState,
  onRefreshAll: () -> Unit,
  onInstallOrUpdate: () -> Unit,
  onUninstall: () -> Unit,
  onReboot: () -> Unit,
  onDismissRebootPrompt: () -> Unit,
  onOpenBatterySettings: () -> Unit,
  onRecheckConflict: () -> Unit,
  onSelectChooserMode: (BypassChooserMode) -> Unit,
  onToggleChargeLimit: (Boolean, Int) -> Unit,
  onApplyChargeLimit: (Int) -> Unit,
  onUpdateThermalLimits: (Int, Int) -> Unit,
  onSelectBypassFcc: (Int) -> Unit,
  onEmergencyRestore: () -> Unit,
  onToggleDaemon: () -> Unit,
  onRemoveGamePackage: (String) -> Unit,
  onOpenAppPicker: () -> Unit,
  onApplySelectedGames: (Set<String>) -> Unit,
  onRefreshLog: () -> Unit,
  onAddQuickSettingsTile: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  var showRebootConfirm by remember { mutableStateOf(false) }
  var showUninstallConfirm by remember { mutableStateOf(false) }
  var showAppPickerSheet by remember { mutableStateOf(false) }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  val moduleNeedsAttention =
    when (val ms = state.moduleState) {
      is ModuleInstallState.NotInstalled -> true
      is ModuleInstallState.PendingReboot -> true
      is ModuleInstallState.Installed -> ms.isPendingRemove || ms.isDisabled || ms.updateAvailable
    }

  if (state.showRebootPrompt || showRebootConfirm) {
    AlertDialog(
      onDismissRequest = {
        showRebootConfirm = false
        onDismissRebootPrompt()
      },
      title = { Text(text = "Reboot Device Now?") },
      text = {
        Text(
          text = "A reboot is required for KernelSU / Magisk to mount the staged poco_f6_bypass module and start the watchdog daemon.",
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showRebootConfirm = false
            onReboot()
          },
        ) {
          Text(text = "Reboot Now")
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showRebootConfirm = false
            onDismissRebootPrompt()
          },
        ) {
          Text(text = "Later")
        }
      },
    )
  }

  if (showUninstallConfirm) {
    AlertDialog(
      onDismissRequest = { showUninstallConfirm = false },
      title = { Text(text = "Uninstall Bypass Module?") },
      text = {
        Text(
          text = "This marks poco_f6_bypass for removal on the next reboot and immediately restores normal battery charging.",
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showUninstallConfirm = false
            onUninstall()
          },
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
          Text(text = "Uninstall")
        }
      },
      dismissButton = {
        TextButton(onClick = { showUninstallConfirm = false }) {
          Text(text = "Cancel")
        }
      },
    )
  }

  if (showAppPickerSheet) {
    AppPickerBottomSheet(
      installedApps = state.installedApps,
      isLoading = state.isLoadingApps,
      initialSelected = state.status?.gamePackageList?.toSet().orEmpty(),
      onDismiss = { showAppPickerSheet = false },
      onConfirm = { selected ->
        showAppPickerSheet = false
        onApplySelectedGames(selected)
      },
    )
  }

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    contentWindowInsets = WindowInsets.statusBars,
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "Bypass",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
          )
        },
        actions = {
          if (onAddQuickSettingsTile != null) {
            IconButton(
              onClick = onAddQuickSettingsTile,
              enabled = !state.isActionInFlight,
            ) {
              Icon(
                imageVector = KernelIcons.QuickTile,
                contentDescription = "Add Quick Settings tile",
              )
            }
          }
          IconButton(
            onClick = onRefreshAll,
            enabled = !state.isActionInFlight,
          ) {
            Icon(
              imageVector = KernelIcons.Refresh,
              contentDescription = "Refresh bypass telemetry",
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
    snackbarHost = {
      SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.navigationBarsPadding().padding(bottom = 92.dp),
      )
    },
    containerColor = MaterialTheme.colorScheme.surface,
  ) { innerPadding ->
    if (state.isLoading && state.status == null) {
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
        if (state.isActionInFlight) {
          item(key = "bypass_progress") {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(CircleShape))
          }
        }

        state.errorMessage?.let { errorMessage ->
          item(key = "bypass_error") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              ErrorCard(message = errorMessage)
              Button(onClick = onRefreshAll, modifier = Modifier.fillMaxWidth()) {
                Text(text = "Retry")
              }
            }
          }
        }

        if (state.crDroidConflictDetected) {
          item(key = "crdroid_conflict") {
            CrDroidConflictBanner(
              onOpenBatterySettings = onOpenBatterySettings,
              onRecheck = onRecheckConflict,
            )
          }
        }

        if (moduleNeedsAttention) {
          item(key = "module_setup") {
            ModuleSetupCard(
              moduleState = state.moduleState,
              isBusy = state.isActionInFlight,
              onInstallOrUpdate = onInstallOrUpdate,
              onRequestReboot = { showRebootConfirm = true },
            )
          }
        }

        state.status?.let { status ->
          val chooserMode = resolveBypassChooserMode(status)
          val isAlwaysOn = chooserMode == BypassChooserMode.ON

          item(key = "bypass_hero") {
            BypassHeroCard(
              status = status,
              chooserMode = chooserMode,
              isModuleActive = state.isModuleActive,
              isBusy = state.isActionInFlight,
              onSelectChooserMode = onSelectChooserMode,
            )
          }

          item(key = "charge_limit") {
            ChargeLimitCard(
              status = status,
              isOverriddenByAlwaysOn = isAlwaysOn,
              isModuleActive = state.isModuleActive,
              isBusy = state.isActionInFlight,
              onToggleChargeLimit = onToggleChargeLimit,
              onApplyChargeLimit = onApplyChargeLimit,
            )
          }

          item(key = "auto_game_bypass") {
            AutoGameBypassCard(
              status = status,
              chooserMode = chooserMode,
              installedApps = state.installedApps,
              isModuleActive = state.isModuleActive,
              isBusy = state.isActionInFlight,
              onRemovePackage = onRemoveGamePackage,
              onOpenAppPicker = {
                onOpenAppPicker()
                showAppPickerSheet = true
              },
            )
          }

          item(key = "safety_advanced") {
            SafetyAndAdvancedCard(
              status = status,
              moduleState = state.moduleState,
              isModuleActive = state.isModuleActive,
              supportsConfigCli = state.supportsConfigCli,
              isBusy = state.isActionInFlight,
              daemonLogTail = state.daemonLogTail,
              isLoadingLog = state.isLoadingLog,
              onUpdateThermalLimits = onUpdateThermalLimits,
              onSelectBypassFcc = onSelectBypassFcc,
              onToggleDaemon = onToggleDaemon,
              onRefreshLog = onRefreshLog,
              onRequestUninstall = { showUninstallConfirm = true },
              onEmergencyRestore = onEmergencyRestore,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CrDroidConflictBanner(
  onOpenBatterySettings: () -> Unit,
  onRecheck: () -> Unit,
) {
  KernelCard(
    containerColor = MaterialTheme.colorScheme.errorContainer,
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
    border = null,
    verticalSpacing = 10.dp,
  ) {
    Text(
      text = "Charging Control Conflict",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
    )
    Text(
      text = "Built-in crDroid Charging Control conflicts with bypass charging. Disable it in Settings → Battery → Charging control.",
      style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(
        onClick = onOpenBatterySettings,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
          ),
      ) {
        Text(text = "Battery Settings")
      }
      OutlinedButton(
        onClick = onRecheck,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
      ) {
        Text(text = "Re-check")
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModuleSetupCard(
  moduleState: ModuleInstallState,
  isBusy: Boolean,
  onInstallOrUpdate: () -> Unit,
  onRequestReboot: () -> Unit,
) {
  val (badgeText, badgeBg, badgeFg) =
    when (moduleState) {
      is ModuleInstallState.NotInstalled ->
        Triple("Not Installed", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
      is ModuleInstallState.PendingReboot ->
        Triple("Reboot Needed", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
      is ModuleInstallState.Installed ->
        when {
          moduleState.isPendingRemove ->
            Triple("Removing", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
          moduleState.isDisabled ->
            Triple("Disabled", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
          else ->
            Triple("Update Ready", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }

  val description =
    when (moduleState) {
      is ModuleInstallState.NotInstalled ->
        if (moduleState.rootMethod != null) {
          "Install bundled module ${BypassModuleManager.BUNDLED_VERSION_NAME} via ${moduleState.rootMethod.displayName} to enable bypass charging & thermal safety."
        } else {
          "No KernelSU, APatch, or Magisk installer detected. Telemetry below is read-only."
        }
      is ModuleInstallState.PendingReboot ->
        "Module ${moduleState.stagedVersion} is staged. Reboot to activate the watchdog daemon."
      is ModuleInstallState.Installed ->
        when {
          moduleState.isPendingRemove ->
            "poco_f6_bypass (${moduleState.version}) is scheduled for removal on next reboot."
          moduleState.isDisabled ->
            "poco_f6_bypass (${moduleState.version}) is disabled in your root manager."
          else ->
            "Installed ${moduleState.version}. Update to ${BypassModuleManager.BUNDLED_VERSION_NAME} for adaptive 1s bypass polling, thermal cutoff tuning, and FCC keep-alive."
        }
    }

  KernelCard(
    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    border = null,
    verticalSpacing = 10.dp,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Bypass Module",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      StatusPill(text = badgeText, containerColor = badgeBg, contentColor = badgeFg)
    }

    Text(
      text = description,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
    )

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      when (moduleState) {
        is ModuleInstallState.NotInstalled -> {
          Button(
            onClick = onInstallOrUpdate,
            enabled = !isBusy && moduleState.rootMethod != null,
          ) {
            Text(text = "Install ${BypassModuleManager.BUNDLED_VERSION_NAME}")
          }
        }
        is ModuleInstallState.PendingReboot -> {
          Button(onClick = onRequestReboot, enabled = !isBusy) {
            Text(text = "Reboot Now")
          }
        }
        is ModuleInstallState.Installed -> {
          if (moduleState.isPendingRemove) {
            Button(onClick = onRequestReboot, enabled = !isBusy) {
              Text(text = "Reboot to Finish Removal")
            }
          } else if (moduleState.updateAvailable) {
            Button(onClick = onInstallOrUpdate, enabled = !isBusy) {
              Text(text = "Update to ${BypassModuleManager.BUNDLED_VERSION_NAME}")
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BypassHeroCard(
  status: BypassStatus,
  chooserMode: BypassChooserMode,
  isModuleActive: Boolean,
  isBusy: Boolean,
  onSelectChooserMode: (BypassChooserMode) -> Unit,
) {
  val isDark = isSystemInDarkTheme()
  val isBypassEngaged = status.isBypassNow || status.isBypassActive
  val controlsEnabled = isModuleActive && !isBusy
  val isChargeLimitOn = status.bypassMode == BypassMode.LIMIT

  val modeDescription =
    when (chooserMode) {
      BypassChooserMode.OFF ->
        if (isChargeLimitOn) {
          "Normal charging up to ${status.chargeLimit}%, then holds with bypass"
        } else {
          "Normal charging — bypass disabled"
        }
      BypassChooserMode.AUTO ->
        if (isChargeLimitOn) {
          "Bypasses in selected games · Charge limit ${status.chargeLimit}% active"
        } else {
          "Bypasses automatically while a selected game is open"
        }
      BypassChooserMode.ON -> "Always bypasses charging while plugged in"
    }

  val (pillLabel, pillBg, pillFg) =
    when {
      status.isThermalPaused ->
        Triple(
          "THERMAL PAUSED",
          MaterialTheme.colorScheme.errorContainer,
          MaterialTheme.colorScheme.onErrorContainer,
        )
      status.isFallbackLocked ->
        Triple(
          "FALLBACK LOCKED",
          MaterialTheme.colorScheme.errorContainer,
          MaterialTheme.colorScheme.onErrorContainer,
        )
      isBypassEngaged ->
        Triple(
          "BYPASS ACTIVE",
          if (isDark) StatusGreenContainerDark else StatusGreenContainerLight,
          if (isDark) OnStatusGreenContainerDark else OnStatusGreenContainerLight,
        )
      status.isUsbOnline ->
        Triple(
          "CHARGING",
          MaterialTheme.colorScheme.primaryContainer,
          MaterialTheme.colorScheme.onPrimaryContainer,
        )
      else ->
        Triple(
          "UNPLUGGED",
          MaterialTheme.colorScheme.surfaceContainerHighest,
          MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

  KernelCard(
    shape = RoundedCornerShape(KernelTokens.HeroCornerRadius),
    contentPadding = PaddingValues(18.dp),
    verticalSpacing = 14.dp,
  ) {
    // Status headline row
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "${status.capacity}%",
          style = MaterialTheme.typography.displaySmall.tabular(),
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "${status.currentMa} mA · ${status.powerW} W · ${status.flowLabel}",
          style = MaterialTheme.typography.bodyMedium.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      StatusPill(text = pillLabel, containerColor = pillBg, contentColor = pillFg)
    }

    // Compact 3-stat vitals strip
    Surface(
      shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        CompactVitalStat(
          label = "Temp",
          value = "${status.tempC}°C",
          sub = "Max ${status.maxTempC}°C",
          modifier = Modifier.weight(1f),
        )
        CompactVitalStat(
          label = "USB",
          value = if (status.isUsbOnline) status.realType else "None",
          sub = "${status.voltageV} V",
          modifier = Modifier.weight(1f),
        )
        CompactVitalStat(
          label = "FCC",
          value = formatFccShort(status.fccUa),
          sub = if (status.isBypassNow) "Held" else "Limit",
          modifier = Modifier.weight(1f),
        )
      }
    }

    // 3-way Off / Auto / On chooser
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        BypassChooserMode.entries.forEachIndexed { index, mode ->
          SegmentedButton(
            selected = chooserMode == mode,
            onClick = { onSelectChooserMode(mode) },
            shape = SegmentedButtonDefaults.itemShape(index = index, count = BypassChooserMode.entries.size),
            enabled = controlsEnabled,
          ) {
            Text(
              text = mode.label,
              maxLines = 1,
            )
          }
        }
      }

      Text(
        text = modeDescription,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 2.dp),
      )
    }
  }
}

@Composable
private fun ChargeLimitCard(
  status: BypassStatus,
  isOverriddenByAlwaysOn: Boolean,
  isModuleActive: Boolean,
  isBusy: Boolean,
  onToggleChargeLimit: (Boolean, Int) -> Unit,
  onApplyChargeLimit: (Int) -> Unit,
) {
  val isLimitEnabled = status.bypassMode == BypassMode.LIMIT && !isOverriddenByAlwaysOn
  val cardControlsEnabled = isModuleActive && !isBusy && !isOverriddenByAlwaysOn
  var sliderLimit by remember(status.chargeLimit) { mutableFloatStateOf(status.chargeLimit.coerceIn(50, 95).toFloat()) }
  val targetLimit = sliderLimit.roundToInt().coerceIn(50, 95)
  val resumeLimit = (targetLimit - 3).coerceAtLeast(47)
  val isDirty = targetLimit != status.chargeLimit

  KernelCard(
    modifier = Modifier.alpha(if (isOverriddenByAlwaysOn) 0.55f else 1f),
    verticalSpacing = 0.dp,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = CircleShape,
          color =
            if (isLimitEnabled) {
              MaterialTheme.colorScheme.secondaryContainer
            } else {
              MaterialTheme.colorScheme.surfaceContainerHigh
            },
          contentColor =
            if (isLimitEnabled) {
              MaterialTheme.colorScheme.onSecondaryContainer
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = KernelIcons.Bolt,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Charge Limit",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text =
              when {
                isOverriddenByAlwaysOn -> "Overridden while Bypass is On"
                isLimitEnabled -> "Hold at ${status.chargeLimit}% · Resume at ${status.resumeLimit}%"
                else -> "Stop charging at a target percentage"
              },
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Switch(
        checked = isLimitEnabled,
        onCheckedChange = { enabled -> onToggleChargeLimit(enabled, targetLimit) },
        enabled = cardControlsEnabled,
      )
    }

    AnimatedVisibility(
      visible = isLimitEnabled,
      enter =
        expandVertically(animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f)) +
          fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
      exit =
        shrinkVertically(animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)) +
          fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
    ) {
      Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Hold at $targetLimit% · Resume at $resumeLimit%",
            style = MaterialTheme.typography.bodyMedium.tabular(),
            fontWeight = FontWeight.Medium,
          )
          FilledTonalButton(
            onClick = { onApplyChargeLimit(targetLimit) },
            enabled = cardControlsEnabled && isDirty,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
          ) {
            Text(text = "Apply")
          }
        }
        Slider(
          value = sliderLimit,
          onValueChange = { sliderLimit = it },
          valueRange = 50f..95f,
          steps = 44,
          enabled = cardControlsEnabled,
        )
      }
    }
  }
}

@Composable
private fun CompactVitalStat(
  label: String,
  value: String,
  sub: String,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.padding(horizontal = 4.dp),
    verticalArrangement = Arrangement.spacedBy(1.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.titleSmall.tabular(),
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = sub,
      style = MaterialTheme.typography.labelSmall.tabular(),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun AutoGameBypassCard(
  status: BypassStatus,
  chooserMode: BypassChooserMode,
  installedApps: List<InstalledAppInfo>,
  isModuleActive: Boolean,
  isBusy: Boolean,
  onRemovePackage: (String) -> Unit,
  onOpenAppPicker: () -> Unit,
) {
  val isAutoActive = chooserMode == BypassChooserMode.AUTO
  val cardControlsEnabled = isModuleActive && !isBusy && isAutoActive
  val appLabels = remember(installedApps) { installedApps.associateBy { it.packageName } }
  val configuredPackages = status.gamePackageList

  KernelCard(
    modifier = Modifier.alpha(if (isAutoActive) 1f else 0.55f),
    verticalSpacing = 12.dp,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = CircleShape,
          color =
            if (isAutoActive) {
              MaterialTheme.colorScheme.secondaryContainer
            } else {
              MaterialTheme.colorScheme.surfaceContainerHigh
            },
          contentColor =
            if (isAutoActive) {
              MaterialTheme.colorScheme.onSecondaryContainer
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = KernelIcons.Gamepad,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Auto Bypass Apps",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text =
              when {
                chooserMode == BypassChooserMode.ON -> "Overridden while Bypass is On"
                chooserMode == BypassChooserMode.OFF -> "Select Auto above to use game bypass"
                configuredPackages.isEmpty() -> "Add games or emulators for Auto bypass"
                else -> "${configuredPackages.size} ${if (configuredPackages.size == 1) "app" else "apps"} configured"
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      StatusPill(
        text =
          when (chooserMode) {
            BypassChooserMode.AUTO -> "Active"
            BypassChooserMode.ON -> "Overridden"
            BypassChooserMode.OFF -> "Off"
          },
        containerColor =
          if (isAutoActive) {
            MaterialTheme.colorScheme.primaryContainer
          } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
          },
        contentColor =
          if (isAutoActive) {
            MaterialTheme.colorScheme.onPrimaryContainer
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
      )
    }

    if (configuredPackages.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        configuredPackages.forEach { pkg ->
          val info = appLabels[pkg]
          ConfiguredGameRow(
            packageName = pkg,
            label = info?.label,
            enabled = cardControlsEnabled,
            onRemove = { onRemovePackage(pkg) },
          )
        }
      }
    }

    FilledTonalButton(
      onClick = onOpenAppPicker,
      enabled = cardControlsEnabled,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = if (configuredPackages.isEmpty()) "Select games & apps" else "Manage games & apps",
      )
    }
  }
}

@Composable
private fun SafetyAndAdvancedCard(
  status: BypassStatus,
  moduleState: ModuleInstallState,
  isModuleActive: Boolean,
  supportsConfigCli: Boolean,
  isBusy: Boolean,
  daemonLogTail: String,
  isLoadingLog: Boolean,
  onUpdateThermalLimits: (Int, Int) -> Unit,
  onSelectBypassFcc: (Int) -> Unit,
  onToggleDaemon: () -> Unit,
  onRefreshLog: () -> Unit,
  onRequestUninstall: () -> Unit,
  onEmergencyRestore: () -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  var logExpanded by remember { mutableStateOf(false) }

  var draftMaxTemp by remember(status.maxTempC) { mutableFloatStateOf(status.maxTempC.coerceIn(38, 45).toFloat()) }
  var draftResumeTemp by remember(status.resumeTempC) {
    mutableFloatStateOf(status.resumeTempC.coerceIn(34, 41).toFloat())
  }

  val controlsEnabled = isModuleActive && !isBusy
  val configEnabled = controlsEnabled && supportsConfigCli

  val summaryLine =
    buildString {
      append("Cutoff ${status.maxTempC}°C")
      append(" · FCC ${formatFccShort(status.bypassFcc.toLong())}")
      if (isModuleActive) {
        append(if (status.isDaemonRunning) " · Daemon on" else " · Daemon off")
      }
    }

  KernelCard(verticalSpacing = 0.dp) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable { expanded = !expanded },
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = KernelIcons.Shield,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Safety & Advanced",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = summaryLine,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Icon(
        imageVector = if (expanded) KernelIcons.ExpandLess else KernelIcons.ExpandMore,
        contentDescription = if (expanded) "Collapse" else "Expand",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    AnimatedVisibility(
      visible = expanded,
      enter =
        expandVertically(animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f)) +
          fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
      exit =
        shrinkVertically(animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)) +
          fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
    ) {
      Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        // Thermal Guard
        val maxTempInt = draftMaxTemp.roundToInt().coerceIn(38, 45)
        val resumeTempInt = draftResumeTemp.roundToInt().coerceIn(34, (maxTempInt - 1).coerceAtLeast(34))
        val thermalDirty = maxTempInt != status.maxTempC || resumeTempInt != status.resumeTempC

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = "Thermal Guard",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          if (isModuleActive && !supportsConfigCli) {
            Text(
              text = "Update to ${BypassModuleManager.BUNDLED_VERSION_NAME} to edit thermal cutoffs & FCC floor.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
              text = "Max temp cutoff",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "$maxTempInt °C",
              style = MaterialTheme.typography.bodyMedium.tabular(),
              fontWeight = FontWeight.SemiBold,
            )
          }
          Slider(
            value = draftMaxTemp,
            onValueChange = { newVal ->
              draftMaxTemp = newVal
              val newMax = newVal.roundToInt()
              if (draftResumeTemp.roundToInt() >= newMax) {
                draftResumeTemp = (newMax - 1).coerceAtLeast(34).toFloat()
              }
            },
            valueRange = 38f..45f,
            steps = 6,
            enabled = configEnabled,
          )

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
              text = "Resume temp",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "$resumeTempInt °C",
              style = MaterialTheme.typography.bodyMedium.tabular(),
              fontWeight = FontWeight.SemiBold,
            )
          }
          Slider(
            value = draftResumeTemp.coerceAtMost((maxTempInt - 1).coerceAtLeast(34).toFloat()),
            onValueChange = { draftResumeTemp = it },
            valueRange = 34f..41f,
            steps = 6,
            enabled = configEnabled,
          )

          if (thermalDirty && configEnabled) {
            FilledTonalButton(
              onClick = { onUpdateThermalLimits(maxTempInt, resumeTempInt) },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(text = "Save thermal limits ($maxTempInt°C / $resumeTempInt°C)")
            }
          }
        }

        // Bypass FCC floor
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "Bypass FCC Floor",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            BypassFccPresets.forEach { (fccUa, label) ->
              FilterChip(
                selected = status.bypassFcc == fccUa,
                onClick = { onSelectBypassFcc(fccUa) },
                label = { Text(text = label) },
                enabled = configEnabled,
              )
            }
          }
          Text(
            text = "0 mA gives true zero-current bypass. Use 200–500 mA only if a PD hub cooler disconnects at idle.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        if (isModuleActive) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

          // Watchdog Daemon
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = "Watchdog Daemon",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text =
                  if (status.isDaemonRunning) {
                    "Running · PID ${status.daemonPid}"
                  } else {
                    "Stopped"
                  },
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            FilledTonalButton(onClick = onToggleDaemon, enabled = !isBusy) {
              Text(text = if (status.isDaemonRunning) "Stop" else "Start")
            }
          }

          // Installed Module Info + Uninstall
          if (moduleState is ModuleInstallState.Installed && !moduleState.isPendingRemove) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = "Module",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                )
                Text(
                  text = "poco_f6_bypass ${moduleState.version}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              TextButton(
                onClick = onRequestUninstall,
                enabled = !isBusy,
              ) {
                Text(text = "Uninstall", color = MaterialTheme.colorScheme.error)
              }
            }
          }

          // Daemon Log viewer
          Column {
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .heightIn(min = 36.dp)
                  .clickable {
                    val next = !logExpanded
                    logExpanded = next
                    if (next && daemonLogTail.isBlank()) onRefreshLog()
                  },
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Daemon Log",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
              )
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                AnimatedVisibility(
                  visible = logExpanded,
                  enter = fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
                  exit = fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
                ) {
                  Surface(
                    onClick = onRefreshLog,
                    enabled = !isLoadingLog,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                  ) {
                    Text(
                      text = if (isLoadingLog) "Loading…" else "Refresh",
                      style = MaterialTheme.typography.labelMedium,
                      fontWeight = FontWeight.SemiBold,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                  }
                }
                Icon(
                  imageVector = if (logExpanded) KernelIcons.ExpandLess else KernelIcons.ExpandMore,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            AnimatedVisibility(
              visible = logExpanded,
              enter =
                expandVertically(animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f)) +
                  fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
              exit =
                shrinkVertically(animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)) +
                  fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
            ) {
              Surface(
                shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
              ) {
                Text(
                  text = daemonLogTail.ifBlank { if (isLoadingLog) "Loading bypassd.log…" else "(Log is empty)" },
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(12.dp),
                )
              }
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        OutlinedButton(
          onClick = onEmergencyRestore,
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth(),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
        ) {
          Text(text = "Emergency Restore Normal Charging")
        }
      }
    }
  }
}

@Composable
private fun ConfiguredGameRow(
  packageName: String,
  label: String?,
  enabled: Boolean,
  onRemove: () -> Unit,
) {
  val context = LocalContext.current
  val resolvedLabel by
    produceState(initialValue = label, key1 = packageName, key2 = label) {
      if (label != null) {
        value = label
      } else {
        value =
          withContext(Dispatchers.IO) {
            runCatching {
              val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
              context.packageManager.getApplicationLabel(appInfo).toString()
            }.getOrNull()
          }
      }
    }

  Surface(
    shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AppIconAvatar(packageName = packageName, label = resolvedLabel ?: packageName)
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = resolvedLabel ?: packageName,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = packageName,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(
        onClick = onRemove,
        enabled = enabled,
        modifier = Modifier.size(36.dp),
      ) {
        Icon(
          imageVector = KernelIcons.Close,
          contentDescription = "Remove app",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerBottomSheet(
  installedApps: List<InstalledAppInfo>,
  isLoading: Boolean,
  initialSelected: Set<String>,
  onDismiss: () -> Unit,
  onConfirm: (Set<String>) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var searchQuery by remember { mutableStateOf("") }
  var gamesOnly by remember { mutableStateOf(false) }
  var selectedPackages by remember(initialSelected) { mutableStateOf(initialSelected) }

  val gameCount = remember(installedApps) { installedApps.count { it.isGame } }
  val filteredApps =
    remember(installedApps, searchQuery, gamesOnly) {
      val q = searchQuery.trim().lowercase(Locale.ROOT)
      installedApps.filter { app ->
        val matchesType = !gamesOnly || app.isGame
        val matchesQuery =
          q.isEmpty() ||
            app.label.lowercase(Locale.ROOT).contains(q) ||
            app.packageName.lowercase(Locale.ROOT).contains(q)
        matchesType && matchesQuery
      }
    }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Select Games & Apps",
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.SemiBold,
        )
        StatusPill(
          text = "${selectedPackages.size} selected",
          containerColor = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }

      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        placeholder = { Text(text = "Search app or package") },
        leadingIcon = {
          Icon(
            imageVector = KernelIcons.Search,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
        },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }) {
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

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = !gamesOnly,
          onClick = { gamesOnly = false },
          label = { Text(text = "All (${installedApps.size})") },
        )
        FilterChip(
          selected = gamesOnly,
          onClick = { gamesOnly = true },
          label = { Text(text = "Games ($gameCount)") },
        )
      }

      if (isLoading && installedApps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxWidth().height(200.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator()
        }
      } else if (filteredApps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxWidth().height(160.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "No matching apps found.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          items(items = filteredApps, key = { it.packageName }) { app ->
            val checked = app.packageName in selectedPackages
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .clickable {
                    selectedPackages =
                      if (checked) selectedPackages - app.packageName else selectedPackages + app.packageName
                  }
                  .padding(horizontal = 6.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              AppIconAvatar(packageName = app.packageName, label = app.label)
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                  if (app.isGame) {
                    Surface(
                      shape = CircleShape,
                      color = MaterialTheme.colorScheme.secondaryContainer,
                      contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                      Text(
                        text = "Game",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                      )
                    }
                  }
                }
                Text(
                  text = app.packageName,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Checkbox(
                checked = checked,
                onCheckedChange = { isChecked ->
                  selectedPackages =
                    if (isChecked) selectedPackages + app.packageName else selectedPackages - app.packageName
                },
              )
            }
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedButton(
          onClick = onDismiss,
          modifier = Modifier.weight(1f),
        ) {
          Text(text = "Cancel")
        }
        Button(
          onClick = { onConfirm(selectedPackages) },
          modifier = Modifier.weight(1f),
        ) {
          Text(text = "Apply (${selectedPackages.size})")
        }
      }
    }
  }
}

private val AppIconCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
private fun AppIconAvatar(
  packageName: String,
  label: String,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val cached = AppIconCache[packageName]
  val iconBitmap by
    produceState<ImageBitmap?>(initialValue = cached, key1 = packageName) {
      if (cached != null) {
        value = cached
      } else {
        val decoded =
          withContext(Dispatchers.IO) {
            runCatching {
              val drawable = context.packageManager.getApplicationIcon(packageName)
              drawable.toBitmap(width = 72, height = 72).asImageBitmap()
            }.getOrNull()
          }
        if (decoded != null) {
          AppIconCache[packageName] = decoded
        }
        value = decoded
      }
    }

  val bmp = iconBitmap
  if (bmp != null) {
    Image(
      bitmap = bmp,
      contentDescription = label,
      modifier = modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
    )
  } else {
    Box(
      modifier =
        modifier
          .size(36.dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.secondaryContainer),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = label.trim().firstOrNull()?.uppercase() ?: "?",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        fontWeight = FontWeight.Bold,
      )
    }
  }
}

private fun formatFccShort(fccUa: Long): String {
  val ma = fccUa / 1000L
  return String.format(Locale.US, "%,d mA", ma)
}

private fun openBatterySettings(context: Context) {
  val batteryIntent =
    Intent(Intent.ACTION_POWER_USAGE_SUMMARY).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  val fallbackIntent =
    Intent(Settings.ACTION_SETTINGS).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  runCatching { context.startActivity(batteryIntent) }
    .onFailure { runCatching { context.startActivity(fallbackIntent) } }
}
