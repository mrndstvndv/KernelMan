package com.example.kernelman.ui.screen

import android.app.StatusBarManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val BypassFccPresets =
  listOf(
    0 to "0 mA (True)",
    200_000 to "200 mA",
    300_000 to "300 mA",
    500_000 to "500 mA",
  )

@Composable
fun BypassScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: BypassViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  LaunchedEffect(viewModel) {
    viewModel.snackbarMessages.collect { message ->
      snackbarHostState.showSnackbar(message)
    }
  }

  DisposableEffect(lifecycleOwner, viewModel) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_RESUME -> viewModel.setScreenActive(true)
          Lifecycle.Event.ON_PAUSE -> viewModel.setScreenActive(false)
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
      viewModel.setScreenActive(true)
    }
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.setScreenActive(false)
    }
  }

  BypassScreen(
    state = state,
    snackbarHostState = snackbarHostState,
    onBack = onBack,
    onRefreshAll = viewModel::refreshAll,
    onInstallOrUpdate = viewModel::installOrUpdateModule,
    onUninstall = viewModel::uninstallModule,
    onReboot = viewModel::rebootDevice,
    onDismissRebootPrompt = viewModel::dismissRebootPrompt,
    onOpenBatterySettings = { openBatterySettings(context) },
    onRecheckConflict = viewModel::recheckConflict,
    onSelectMode = viewModel::selectMode,
    onApplyChargeLimit = viewModel::applyChargeLimit,
    onUpdateThermalLimits = viewModel::updateThermalLimits,
    onSelectBypassFcc = viewModel::setBypassFccFloor,
    onEmergencyRestore = viewModel::emergencyRestore,
    onToggleDaemon = viewModel::toggleDaemon,
    onToggleAutoGameBypass = viewModel::setAutoGameBypass,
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
  onBack: () -> Unit,
  onRefreshAll: () -> Unit,
  onInstallOrUpdate: () -> Unit,
  onUninstall: () -> Unit,
  onReboot: () -> Unit,
  onDismissRebootPrompt: () -> Unit,
  onOpenBatterySettings: () -> Unit,
  onRecheckConflict: () -> Unit,
  onSelectMode: (BypassMode) -> Unit,
  onApplyChargeLimit: (Int) -> Unit,
  onUpdateThermalLimits: (Int, Int) -> Unit,
  onSelectBypassFcc: (Int) -> Unit,
  onEmergencyRestore: () -> Unit,
  onToggleDaemon: () -> Unit,
  onToggleAutoGameBypass: (Boolean) -> Unit,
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
    modifier = modifier,
    topBar = {
      TopAppBar(
        title = { Text(text = "Bypass Charging") },
        navigationIcon = { TextButton(onClick = onBack) { Text(text = "Back") } },
        actions = {
          TextButton(onClick = onRefreshAll, enabled = !state.isActionInFlight) {
            Text(text = "Refresh")
          }
        },
      )
    },
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    containerColor = MaterialTheme.colorScheme.background,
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
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        if (state.isActionInFlight) {
          item {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
        }

        state.errorMessage?.let { errorMessage ->
          item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              ErrorCard(message = errorMessage)
              Button(onClick = onRefreshAll, modifier = Modifier.fillMaxWidth()) {
                Text(text = "Retry")
              }
            }
          }
        }

        if (state.crDroidConflictDetected) {
          item {
            CrDroidConflictBanner(
              onOpenBatterySettings = onOpenBatterySettings,
              onRecheck = onRecheckConflict,
            )
          }
        }

        item {
          ModuleStatusCard(
            moduleState = state.moduleState,
            isBusy = state.isActionInFlight,
            onInstallOrUpdate = onInstallOrUpdate,
            onRequestReboot = { showRebootConfirm = true },
            onRequestUninstall = { showUninstallConfirm = true },
          )
        }

        state.status?.let { status ->
          item {
            LiveTelemetryCard(
              status = status,
              isModuleActive = state.isModuleActive,
              isBusy = state.isActionInFlight,
              onToggleDaemon = onToggleDaemon,
            )
          }

          item {
            BypassModeAndSafetyCard(
              status = status,
              isModuleActive = state.isModuleActive,
              supportsConfigCli = state.supportsConfigCli,
              isBusy = state.isActionInFlight,
              onSelectMode = onSelectMode,
              onApplyChargeLimit = onApplyChargeLimit,
              onUpdateThermalLimits = onUpdateThermalLimits,
              onSelectBypassFcc = onSelectBypassFcc,
              onEmergencyRestore = onEmergencyRestore,
              onAddQuickSettingsTile = onAddQuickSettingsTile,
            )
          }

          item {
            AutoGameBypassCard(
              status = status,
              installedApps = state.installedApps,
              isModuleActive = state.isModuleActive,
              isBusy = state.isActionInFlight,
              onToggleAutoGameBypass = onToggleAutoGameBypass,
              onRemovePackage = onRemoveGamePackage,
              onOpenAppPicker = {
                onOpenAppPicker()
                showAppPickerSheet = true
              },
            )
          }
        }

        if (state.isModuleActive) {
          item {
            DaemonLogCard(
              logTail = state.daemonLogTail,
              isLoading = state.isLoadingLog,
              onRefresh = onRefreshLog,
            )
          }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
      }
    }
  }
}

@Composable
private fun CrDroidConflictBanner(
  onOpenBatterySettings: () -> Unit,
  onRecheck: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
      ),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "crDroid Charging Control Conflict",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text =
          "Built-in Charging Control is enabled and writes qcom-battery/input_suspend on Poco F6, which causes fake bypass (battery drain) and conflicts with poco_f6_bypass. Turn OFF: Settings → Battery → Charging control.",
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModuleStatusCard(
  moduleState: ModuleInstallState,
  isBusy: Boolean,
  onInstallOrUpdate: () -> Unit,
  onRequestReboot: () -> Unit,
  onRequestUninstall: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "KernelSU Module",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        val (badgeText, badgeContainer, badgeContent) =
          when (moduleState) {
            is ModuleInstallState.NotInstalled ->
              Triple("Not Installed", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
            is ModuleInstallState.PendingReboot ->
              Triple("Reboot Required", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            is ModuleInstallState.Installed ->
              when {
                moduleState.isPendingRemove ->
                  Triple("Removing", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                moduleState.isDisabled ->
                  Triple("Disabled", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                moduleState.updateAvailable ->
                  Triple("Update Ready", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                else ->
                  Triple("Installed ${moduleState.version}", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
              }
          }
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = badgeContainer,
          contentColor = badgeContent,
        ) {
          Text(
            text = badgeText,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }

      val description =
        when (moduleState) {
          is ModuleInstallState.NotInstalled ->
            if (moduleState.rootMethod != null) {
              "Bundled module ${BypassModuleManager.BUNDLED_VERSION_NAME} ready to install via ${moduleState.rootMethod.displayName}. The root watchdog daemon prevents mi_thermald overrides and enforces thermal & unplug safety."
            } else {
              "No supported root module installer (KernelSU, APatch, or Magisk) detected. Live telemetry below is read-only."
            }
          is ModuleInstallState.PendingReboot ->
            buildString {
              append("Module ${moduleState.stagedVersion} is staged in modules_update. Reboot to activate.")
              moduleState.activeVersion?.let { append(" Currently running $it.") }
            }
          is ModuleInstallState.Installed ->
            when {
              moduleState.isPendingRemove ->
                "poco_f6_bypass (${moduleState.version}) is scheduled for removal on next reboot."
              moduleState.isDisabled ->
                "poco_f6_bypass (${moduleState.version}) is installed but disabled in your root manager."
              moduleState.updateAvailable ->
                "Installed ${moduleState.version} (code ${moduleState.versionCode}). Bundled ${BypassModuleManager.BUNDLED_VERSION_NAME} adds thermal limit tuning, FCC keep-alive floor, and write-race debouncing."
              else ->
                "Active module poco_f6_bypass (${moduleState.version}, code ${moduleState.versionCode}). Syncs directly with bypassctl and KernelSU WebUI."
            }
        }

      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
              Text(text = "Install Module (${BypassModuleManager.BUNDLED_VERSION_NAME})")
            }
          }
          is ModuleInstallState.PendingReboot -> {
            Button(
              onClick = onRequestReboot,
              enabled = !isBusy,
            ) {
              Text(text = "Reboot Now")
            }
          }
          is ModuleInstallState.Installed -> {
            if (moduleState.updateAvailable && !moduleState.isPendingRemove) {
              Button(
                onClick = onInstallOrUpdate,
                enabled = !isBusy,
              ) {
                Text(text = "Update to ${BypassModuleManager.BUNDLED_VERSION_NAME}")
              }
            }
            if (moduleState.isPendingRemove) {
              Button(
                onClick = onRequestReboot,
                enabled = !isBusy,
              ) {
                Text(text = "Reboot to Finish Removal")
              }
            } else {
              OutlinedButton(
                onClick = onRequestUninstall,
                enabled = !isBusy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
              ) {
                Text(text = "Uninstall")
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LiveTelemetryCard(
  status: BypassStatus,
  isModuleActive: Boolean,
  isBusy: Boolean,
  onToggleDaemon: () -> Unit,
) {
  val isDark = isSystemInDarkTheme()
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
      status.isBypassNow || status.isBypassActive ->
        Triple(
          "BYPASS ACTIVE",
          if (isDark) Color(0xFF14532D) else Color(0xFFDCFCE7),
          if (isDark) Color(0xFF86EFAC) else Color(0xFF166534),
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
          MaterialTheme.colorScheme.surfaceVariant,
          MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Live Telemetry",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          val reasonText =
            when {
              status.isReadOnlyFallback -> "Read-only sysfs fallback"
              status.reason.isNotBlank() && status.reason != "none" -> "Reason: ${status.reason}"
              else -> "Mode: ${status.bypassMode.label}"
            }
          Text(
            text = reasonText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = pillBg,
          contentColor = pillFg,
        ) {
          Text(
            text = pillLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
          )
        }
      }

      // 2-column telemetry grid
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          TelemetryTile(
            label = "Battery",
            value = "${status.capacity}%",
            sub = if (status.isBypassNow) "Bypass held" else status.status,
            modifier = Modifier.weight(1f),
          )
          TelemetryTile(
            label = "Current",
            value = "${status.currentMa} mA",
            sub = status.flowLabel,
            modifier = Modifier.weight(1f),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          TelemetryTile(
            label = "Power / Voltage",
            value = "${status.powerW} W",
            sub = "${status.voltageV} V",
            modifier = Modifier.weight(1f),
          )
          TelemetryTile(
            label = "Battery Temp",
            value = "${status.tempC} °C",
            sub = "Cutoff ${status.maxTempC} °C",
            modifier = Modifier.weight(1f),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          TelemetryTile(
            label = "USB Input",
            value = if (status.isUsbOnline) status.realType else "Unplugged",
            sub = if (status.isUsbOnline) "Online" else "No charger",
            modifier = Modifier.weight(1f),
          )
          TelemetryTile(
            label = "FCC Limit",
            value = formatFcc(status.fccUa),
            sub = "${status.fccUa} µA",
            modifier = Modifier.weight(1f),
          )
        }
      }

      if (isModuleActive) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "Watchdog Daemon",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text =
                if (status.isDaemonRunning) {
                  "Running (PID ${status.daemonPid})"
                } else {
                  "Stopped"
                },
              style = MaterialTheme.typography.bodyMedium.tabular(),
              fontWeight = FontWeight.Medium,
            )
          }
          FilledTonalButton(
            onClick = onToggleDaemon,
            enabled = !isBusy,
          ) {
            Text(text = if (status.isDaemonRunning) "Stop" else "Start")
          }
        }
      }
    }
  }
}

@Composable
private fun TelemetryTile(
  label: String,
  value: String,
  sub: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = value,
        style = MaterialTheme.typography.titleMedium.tabular(),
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BypassModeAndSafetyCard(
  status: BypassStatus,
  isModuleActive: Boolean,
  supportsConfigCli: Boolean,
  isBusy: Boolean,
  onSelectMode: (BypassMode) -> Unit,
  onApplyChargeLimit: (Int) -> Unit,
  onUpdateThermalLimits: (Int, Int) -> Unit,
  onSelectBypassFcc: (Int) -> Unit,
  onEmergencyRestore: () -> Unit,
  onAddQuickSettingsTile: (() -> Unit)? = null,
) {
  var sliderLimit by remember(status.chargeLimit) { mutableFloatStateOf(status.chargeLimit.coerceIn(50, 95).toFloat()) }
  var showLimitEditor by remember(status.bypassMode) { mutableStateOf(status.bypassMode == BypassMode.LIMIT) }

  var draftMaxTemp by remember(status.maxTempC) { mutableFloatStateOf(status.maxTempC.coerceIn(38, 45).toFloat()) }
  var draftResumeTemp by remember(status.resumeTempC) {
    mutableFloatStateOf(status.resumeTempC.coerceIn(34, 41).toFloat())
  }

  val controlsEnabled = isModuleActive && !isBusy

  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Bypass Mode & Safety",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        if (onAddQuickSettingsTile != null) {
          TextButton(onClick = onAddQuickSettingsTile) {
            Text(text = "Add QS Tile")
          }
        }
      }

      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        BypassMode.entries.forEachIndexed { index, mode ->
          SegmentedButton(
            selected = status.bypassMode == mode,
            onClick = {
              if (mode == BypassMode.LIMIT) {
                showLimitEditor = true
                if (status.bypassMode != BypassMode.LIMIT) {
                  onApplyChargeLimit(sliderLimit.roundToInt())
                }
              } else {
                showLimitEditor = false
                onSelectMode(mode)
              }
            },
            shape = SegmentedButtonDefaults.itemShape(index = index, count = BypassMode.entries.size),
            enabled = controlsEnabled,
          ) {
            Text(
              text =
                when (mode) {
                  BypassMode.OFF -> "Normal"
                  BypassMode.ON -> "Manual"
                  BypassMode.LIMIT -> "Limit"
                },
              maxLines = 1,
            )
          }
        }
      }

      AnimatedVisibility(visible = showLimitEditor || status.bypassMode == BypassMode.LIMIT) {
        val targetLimit = sliderLimit.roundToInt().coerceIn(50, 95)
        val resumeLimit = (targetLimit - 3).coerceAtLeast(47)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
              enabled = controlsEnabled,
            ) {
              Text(text = "Apply")
            }
          }
          Slider(
            value = sliderLimit,
            onValueChange = { sliderLimit = it },
            valueRange = 50f..95f,
            steps = 44,
            enabled = controlsEnabled,
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      // Thermal Safety & Keep-Alive Settings
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Thermal Guard & Keep-Alive",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
        )

        if (isModuleActive && !supportsConfigCli) {
          Text(
            text = "Update the installed module to ${BypassModuleManager.BUNDLED_VERSION_NAME} to customize thermal cutoff temperatures and FCC keep-alive floor.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        val configEnabled = controlsEnabled && supportsConfigCli
        val maxTempInt = draftMaxTemp.roundToInt().coerceIn(38, 45)
        val resumeTempInt = draftResumeTemp.roundToInt().coerceIn(34, (maxTempInt - 1).coerceAtLeast(34))
        val thermalDirty = maxTempInt != status.maxTempC || resumeTempInt != status.resumeTempC

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Max Temp Cutoff",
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

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Resume Temp",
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
            Text(text = "Save Thermal Limits ($maxTempInt°C / $resumeTempInt°C)")
          }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
          text = "Bypass FCC Floor",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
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
          text =
            "Keep at 0 mA for true zero-current bypass. A 200–500 mA floor can keep PD hub coolers (like GameSir X3 Pro) awake during low-draw menus if idle PD resets occur.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      OutlinedButton(
        onClick = onEmergencyRestore,
        enabled = !isBusy,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
      ) {
        Text(text = "Emergency Restore Normal Charging")
      }
    }
  }
}

@Composable
private fun AutoGameBypassCard(
  status: BypassStatus,
  installedApps: List<InstalledAppInfo>,
  isModuleActive: Boolean,
  isBusy: Boolean,
  onToggleAutoGameBypass: (Boolean) -> Unit,
  onRemovePackage: (String) -> Unit,
  onOpenAppPicker: () -> Unit,
) {
  val controlsEnabled = isModuleActive && !isBusy
  val appLabels = remember(installedApps) { installedApps.associateBy { it.packageName } }
  val configuredPackages = status.gamePackageList

  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = "Auto Game Bypass",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "Activates bypass only while a selected game or emulator is in the foreground.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = status.isAutoGameBypassEnabled,
          onCheckedChange = onToggleAutoGameBypass,
          enabled = controlsEnabled,
        )
      }

      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
      ) {
        Text(
          text =
            "Recommended for GameSir X3 Pro & PD coolers: leaving Mode on Normal and enabling Auto Game Bypass keeps normal charging at idle (preventing low-current PD resets) and locks 0 mA only while gaming.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(12.dp),
        )
      }

      if (configuredPackages.isEmpty()) {
        Text(
          text = "No games or apps selected yet.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          configuredPackages.forEach { pkg ->
            val info = appLabels[pkg]
            ConfiguredGameRow(
              packageName = pkg,
              label = info?.label,
              enabled = controlsEnabled,
              onRemove = { onRemovePackage(pkg) },
            )
          }
        }
      }

      FilledTonalButton(
        onClick = onOpenAppPicker,
        enabled = controlsEnabled,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(text = "Select Games / Apps")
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
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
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
      TextButton(
        onClick = onRemove,
        enabled = enabled,
      ) {
        Text(text = "Remove", color = MaterialTheme.colorScheme.error)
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
        Text(
          text = "${selectedPackages.size} selected",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }

      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        label = { Text(text = "Search app or package name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = !gamesOnly,
          onClick = { gamesOnly = false },
          label = { Text(text = "All apps (${installedApps.size})") },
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
                  .clip(RoundedCornerShape(10.dp))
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
                      shape = RoundedCornerShape(999.dp),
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

@Composable
private fun AppIconAvatar(
  packageName: String,
  label: String,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val iconBitmap by
    produceState<ImageBitmap?>(initialValue = null, key1 = packageName) {
      value =
        withContext(Dispatchers.IO) {
          runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawable.toBitmap(width = 72, height = 72).asImageBitmap()
          }.getOrNull()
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

@Composable
private fun DaemonLogCard(
  logTail: String,
  isLoading: Boolean,
  onRefresh: () -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }

  Card(modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clickable {
              val next = !expanded
              expanded = next
              if (next && logTail.isBlank()) onRefresh()
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Daemon Log",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          if (expanded) {
            TextButton(onClick = onRefresh, enabled = !isLoading) {
              Text(text = if (isLoading) "Loading…" else "Refresh")
            }
          }
          TextButton(
            onClick = {
              val next = !expanded
              expanded = next
              if (next && logTail.isBlank()) onRefresh()
            },
          ) {
            Text(text = if (expanded) "Hide" else "Show")
          }
        }
      }

      AnimatedVisibility(visible = expanded) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = logTail.ifBlank { if (isLoading) "Loading bypassd.log…" else "(Log is empty)" },
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
          )
        }
      }
    }
  }
}

private fun formatFcc(fccUa: Long): String {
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
