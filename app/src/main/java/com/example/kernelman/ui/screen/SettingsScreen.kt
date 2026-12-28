package com.example.kernelman.ui.screen

import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.profile.CpuProfile
import com.example.kernelman.profile.DefaultProfileBootDelaySeconds
import com.example.kernelman.profile.MaxProfileBootDelaySeconds
import com.example.kernelman.profile.ProfileBootApplyResult
import com.example.kernelman.profile.ProfileBootApplyStatus
import com.example.kernelman.profile.ProfileBootMode
import com.example.kernelman.profile.ProfileBootSettings
import com.example.kernelman.swap.SwapApplyResult
import com.example.kernelman.swap.SwapApplyStatus
import com.example.kernelman.ui.component.KernelCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.SectionLabel
import com.example.kernelman.ui.component.StatusPill
import com.example.kernelman.ui.component.TonalDropdownField
import com.example.kernelman.ui.theme.MyApplicationTheme
import com.example.kernelman.ui.theme.tabular

@Composable
fun SettingsScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenSystemDoctor: () -> Unit = {},
  viewModel: SettingsViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  SettingsScreen(
    state = state,
    onBack = onBack,
    onBootApplyEnabledChanged = viewModel::setBootApplyEnabled,
    onBootDelayChanged = viewModel::setBootDelaySeconds,
    onBootModeChanged = viewModel::setBootProfileMode,
    onBootSpecificProfileChanged = viewModel::setBootSpecificProfile,
    onSwapDisableAtBootChanged = viewModel::setSwapDisableAtBoot,
    onDisableSwapNow = viewModel::disableSwapNow,
    onEnableZramNow = viewModel::enableZramNow,
    onRefreshSwap = viewModel::refreshSwap,
    onOpenSystemDoctor = onOpenSystemDoctor,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
  state: SettingsScreenState,
  onBack: () -> Unit,
  onBootApplyEnabledChanged: (Boolean) -> Unit,
  onBootDelayChanged: (Int) -> Unit,
  onBootModeChanged: (ProfileBootMode) -> Unit,
  onBootSpecificProfileChanged: (String) -> Unit,
  onSwapDisableAtBootChanged: (Boolean) -> Unit,
  onDisableSwapNow: () -> Unit,
  onEnableZramNow: () -> Unit,
  onRefreshSwap: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenSystemDoctor: () -> Unit = {},
) {
  val context = LocalContext.current
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  var isNotificationPermissionGranted by remember {
    mutableStateOf(
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      },
    )
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
      isNotificationPermissionGranted = isGranted
    }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          isNotificationPermissionGranted =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            } else {
              true
            }
          onRefreshSwap()
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  val bootSettings = state.bootSettings
  val selectedSpecificProfile = state.profiles.firstOrNull { it.id == bootSettings.specificProfileId }
  val lastAppliedProfile = state.profiles.firstOrNull { it.id == state.lastAppliedProfileId }
  val canEnableBootApply = state.profiles.isNotEmpty()
  val hasBootChangesEnabled = bootSettings.enabled || state.swapSettings.disableAtBoot

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
          )
        },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(
              imageVector = KernelIcons.ArrowBack,
              contentDescription = "Back",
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
    containerColor = MaterialTheme.colorScheme.surface,
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentPadding =
        PaddingValues(
          start = KernelTokens.ScreenHorizontalPadding,
          end = KernelTokens.ScreenHorizontalPadding,
          top = 8.dp,
          bottom = 28.dp,
        ),
      verticalArrangement = Arrangement.spacedBy(KernelTokens.CardGap),
    ) {
      item(key = "boot_section") { SectionLabel(title = "Boot Automation") }

      item(key = "boot_profile_card") {
        BootProfileUnifiedCard(
          enabled = bootSettings.enabled,
          canEnable = canEnableBootApply,
          delaySeconds = bootSettings.delaySeconds,
          hasBootChangesEnabled = hasBootChangesEnabled,
          profiles = state.profiles,
          mode = bootSettings.mode,
          lastAppliedProfile = lastAppliedProfile,
          selectedSpecificProfile = selectedSpecificProfile,
          bootApplyStatus = state.bootApplyStatus,
          isNotificationPermissionGranted = isNotificationPermissionGranted,
          onEnabledChanged = { enabled ->
            onBootApplyEnabledChanged(enabled)
            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isNotificationPermissionGranted) {
              permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
          },
          onRequestNotificationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
          },
          onModeChanged = onBootModeChanged,
          onSpecificProfileChanged = onBootSpecificProfileChanged,
          onDelayChanged = onBootDelayChanged,
        )
      }

      item(key = "zram_section") {
        SectionLabel(
          title = "Memory & Swap",
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      item(key = "zram_card") {
        VirtualRamCard(
          control = state.swapControl,
          disableAtBoot = state.swapSettings.disableAtBoot,
          applyStatus = state.swapApplyStatus,
          onDisableAtBootChanged = onSwapDisableAtBootChanged,
          onDisableNow = onDisableSwapNow,
          onEnableNow = onEnableZramNow,
        )
      }

      item(key = "diagnostics_section") {
        SectionLabel(
          title = "Diagnostics",
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      item(key = "system_doctor_card") {
        KernelCard(
          modifier = Modifier.clip(RoundedCornerShape(KernelTokens.CardCornerRadius)).clickable(onClick = onOpenSystemDoctor),
          verticalSpacing = 4.dp,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              imageVector = KernelIcons.Shield,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = "System Doctor",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = "Scan logcat chatter, compositor CPU, stuck sensors, and vendor daemon mitigations.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun BootProfileUnifiedCard(
  enabled: Boolean,
  canEnable: Boolean,
  delaySeconds: Int,
  hasBootChangesEnabled: Boolean,
  profiles: List<CpuProfile>,
  mode: ProfileBootMode,
  lastAppliedProfile: CpuProfile?,
  selectedSpecificProfile: CpuProfile?,
  bootApplyStatus: ProfileBootApplyStatus,
  isNotificationPermissionGranted: Boolean,
  onEnabledChanged: (Boolean) -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onModeChanged: (ProfileBootMode) -> Unit,
  onSpecificProfileChanged: (String) -> Unit,
  onDelayChanged: (Int) -> Unit,
) {
  val lastAppliedSummary =
    lastAppliedProfile?.let { "Uses ${it.name}" } ?: "Skips until a profile is applied"
  val specificSummary =
    when {
      profiles.isEmpty() -> "No saved profiles available"
      selectedSpecificProfile == null -> "Choose a saved profile"
      else -> "Uses ${selectedSpecificProfile.name}"
    }

  KernelCard(verticalSpacing = 0.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Apply profile on boot",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Reapply CPU & GPU clocks automatically after reboot.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(
        checked = enabled,
        onCheckedChange = onEnabledChanged.takeIf { canEnable },
        enabled = canEnable,
      )
    }

    if (!canEnable) {
      Text(
        text = "Create at least one profile first to enable boot apply.",
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 10.dp),
      )
    }

    if (enabled && !isNotificationPermissionGranted) {
      Surface(
        shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.padding(top = 12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "Notifications disabled",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "Allow notifications to alert you if boot apply fails.",
              style = MaterialTheme.typography.bodySmall,
            )
          }
          Button(
            onClick = onRequestNotificationPermission,
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
              ),
          ) {
            Text(text = "Allow")
          }
        }
      }
    }

    AnimatedVisibility(
      visible = enabled,
      enter =
        expandVertically(animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f)) +
          fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
      exit =
        shrinkVertically(animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)) +
          fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
    ) {
      Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        Text(
          text = "Target profile",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TargetOption(
          title = "Last applied profile",
          subtitle = lastAppliedSummary,
          selected = mode == ProfileBootMode.LAST_APPLIED,
          enabled = enabled,
          onClick = { onModeChanged(ProfileBootMode.LAST_APPLIED) },
        )
        TargetOption(
          title = "Specific profile",
          subtitle = specificSummary,
          selected = mode == ProfileBootMode.SPECIFIC_PROFILE,
          enabled = enabled && profiles.isNotEmpty(),
          onClick = { onModeChanged(ProfileBootMode.SPECIFIC_PROFILE) },
        )

        if (mode == ProfileBootMode.SPECIFIC_PROFILE) {
          ProfileSelector(
            profiles = profiles,
            selectedProfile = selectedSpecificProfile,
            enabled = enabled && profiles.isNotEmpty(),
            onSelected = onSpecificProfileChanged,
          )
        }
      }
    }

    AnimatedVisibility(
      visible = hasBootChangesEnabled,
      enter =
        expandVertically(animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f)) +
          fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
      exit =
        shrinkVertically(animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)) +
          fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
    ) {
      Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        DelaySecondsField(
          delaySeconds = delaySeconds,
          enabled = hasBootChangesEnabled,
          onDelayChanged = onDelayChanged,
        )
      }
    }

    bootApplyStatus.lastResult?.let { result ->
      HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        modifier = Modifier.padding(top = 12.dp, bottom = 10.dp),
      )
      val (bg, fg) =
        when (result) {
          ProfileBootApplyResult.SUCCESS ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
          ProfileBootApplyResult.FAILED ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
          ProfileBootApplyResult.SKIPPED ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Last boot apply",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          bootApplyStatus.lastMessage?.let { msg ->
            Text(text = msg, style = MaterialTheme.typography.bodySmall)
          }
          bootApplyStatus.lastAttemptAtEpochMs?.let { attemptTime ->
            Text(
              text = formatRelativeTime(attemptTime),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        StatusPill(text = result.toLabel(), containerColor = bg, contentColor = fg)
      }
    }
  }
}

@Composable
private fun VirtualRamCard(
  control: SwapControlState,
  disableAtBoot: Boolean,
  applyStatus: SwapApplyStatus,
  onDisableAtBootChanged: (Boolean) -> Unit,
  onDisableNow: () -> Unit,
  onEnableNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val snapshot = control.snapshot
  val hasActiveSwap = snapshot.hasActiveSwap
  val badgeText =
    when {
      control.isLoading -> "Reading…"
      hasActiveSwap -> "${formatSwapSize(snapshot.totalUsedKb)} / ${formatSwapSize(snapshot.totalSizeKb)}"
      else -> "Off"
    }

  KernelCard(modifier = modifier, verticalSpacing = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Virtual RAM (zRAM)",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Compressed memory swap. Disabling may increase background app kills.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      StatusPill(
        text = badgeText,
        containerColor =
          if (hasActiveSwap) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
          },
        contentColor =
          if (hasActiveSwap) {
            MaterialTheme.colorScheme.onSecondaryContainer
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
      )
    }

    if (!control.isLoading && hasActiveSwap) {
      Surface(
        shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          snapshot.devices.forEach { device ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = device.path,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = formatSwapSize(device.sizeKb),
                style = MaterialTheme.typography.bodySmall.tabular(),
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = "Disable after reboot", style = MaterialTheme.typography.titleSmall)
        Text(
          text = "Run swapoff automatically after boot.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(checked = disableAtBoot, onCheckedChange = onDisableAtBootChanged)
    }

    FilledTonalButton(
      onClick = if (hasActiveSwap) onDisableNow else onEnableNow,
      enabled = !control.isLoading && !control.isActionInFlight,
      modifier = Modifier.fillMaxWidth(),
    ) {
      if (control.isActionInFlight) {
        CircularProgressIndicator(
          modifier = Modifier.padding(end = 8.dp).width(16.dp).height(16.dp),
          strokeWidth = 2.dp,
        )
      }
      Text(
        text =
          when {
            control.isActionInFlight && hasActiveSwap -> "Disabling…"
            control.isActionInFlight -> "Enabling…"
            hasActiveSwap -> "Disable swap now"
            else -> "Enable configured zRAM now"
          },
      )
    }

    control.errorMessage?.let { message ->
      Text(text = message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    applyStatus.lastResult?.let { result ->
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Last boot swap action",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          applyStatus.lastMessage?.let { msg -> Text(text = msg, style = MaterialTheme.typography.bodySmall) }
          applyStatus.lastAttemptAtEpochMs?.let { attemptTime ->
            Text(
              text = formatRelativeTime(attemptTime),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        StatusPill(
          text = result.toSwapLabel(),
          containerColor =
            if (result == SwapApplyResult.SUCCESS) {
              MaterialTheme.colorScheme.primaryContainer
            } else {
              MaterialTheme.colorScheme.errorContainer
            },
          contentColor =
            if (result == SwapApplyResult.SUCCESS) {
              MaterialTheme.colorScheme.onPrimaryContainer
            } else {
              MaterialTheme.colorScheme.onErrorContainer
            },
        )
      }
    }
  }
}

private fun formatSwapSize(sizeKb: Long): String {
  val sizeMb = sizeKb / 1024
  if (sizeMb < 1024) return "$sizeMb MB"

  val wholeGb = sizeMb / 1024
  val decimalGb = (sizeMb % 1024) * 10 / 1024
  return "$wholeGb.$decimalGb GB"
}

private fun SwapApplyResult.toSwapLabel() =
  when (this) {
    SwapApplyResult.SUCCESS -> "Success"
    SwapApplyResult.FAILED -> "Failed"
  }

@Composable
private fun DelaySecondsField(delaySeconds: Int, enabled: Boolean, onDelayChanged: (Int) -> Unit, modifier: Modifier = Modifier) {
  var delayInput by rememberSaveable(delaySeconds) { mutableStateOf(delaySeconds.toString()) }
  val delayError = validateDelayInput(delayInput)

  OutlinedTextField(
    value = delayInput,
    onValueChange = { newValue ->
      val digitsOnly = newValue.filter(Char::isDigit)
      delayInput = digitsOnly

      val parsedDelaySeconds = digitsOnly.toIntOrNull() ?: return@OutlinedTextField
      val clampedDelaySeconds = parsedDelaySeconds.coerceIn(0, MaxProfileBootDelaySeconds)
      delayInput = clampedDelaySeconds.toString()
      onDelayChanged(clampedDelaySeconds)
    },
    enabled = enabled,
    singleLine = true,
    shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
    label = { Text(text = "Boot delay (seconds)") },
    supportingText = { Text(text = delayError ?: "Wait 0 to $MaxProfileBootDelaySeconds seconds before applying after boot.") },
    isError = delayError != null,
    modifier = modifier.fillMaxWidth(),
  )
}

@Composable
private fun TargetOption(
  title: String,
  subtitle: String,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(KernelTokens.InnerTileCornerRadius))
        .clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    RadioButton(selected = selected, onClick = null, enabled = enabled)
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(text = title, style = MaterialTheme.typography.titleSmall)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ProfileSelector(
  profiles: List<CpuProfile>,
  selectedProfile: CpuProfile?,
  enabled: Boolean,
  onSelected: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  val selectionText = selectedProfile?.name ?: "Select profile"

  Box(modifier = modifier.fillMaxWidth()) {
    TonalDropdownField(
      label = "Specific profile",
      value = selectionText,
      enabled = enabled,
      onClick = { expanded = true },
    )

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      profiles.forEach { profile ->
        DropdownMenuItem(
          text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(text = profile.name, fontWeight = FontWeight.Medium)
              Text(
                text = "${profile.policies.size} CPU · ${profile.gpuPolicies.size} GPU",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          },
          onClick = {
            expanded = false
            onSelected(profile.id)
          },
        )
      }
    }
  }
}

private fun validateDelayInput(delayInput: String): String? {
  if (delayInput.isBlank()) return "Enter a delay in seconds."
  val delaySeconds = delayInput.toIntOrNull() ?: return "Use digits only."
  if (delaySeconds > MaxProfileBootDelaySeconds) return "Use 0 to $MaxProfileBootDelaySeconds seconds."
  return null
}

private fun ProfileBootApplyResult.toLabel() =
  when (this) {
    ProfileBootApplyResult.SUCCESS -> "Success"
    ProfileBootApplyResult.FAILED -> "Failed"
    ProfileBootApplyResult.SKIPPED -> "Skipped"
  }

private fun formatRelativeTime(updatedAtEpochMs: Long): String =
  DateUtils.getRelativeTimeSpanString(updatedAtEpochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private val previewProfiles =
  listOf(
    CpuProfile(
      id = "gaming",
      name = "Gaming",
      createdAtEpochMs = 0,
      updatedAtEpochMs = 0,
    ),
    CpuProfile(
      id = "battery",
      name = "Battery",
      createdAtEpochMs = 0,
      updatedAtEpochMs = 0,
    ),
  )

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
  MyApplicationTheme {
    SettingsScreen(
      state =
        SettingsScreenState(
          profiles = previewProfiles,
          lastAppliedProfileId = "gaming",
          bootSettings =
            ProfileBootSettings(
              enabled = true,
              delaySeconds = DefaultProfileBootDelaySeconds,
              mode = ProfileBootMode.SPECIFIC_PROFILE,
              specificProfileId = "battery",
            ),
          bootApplyStatus =
            ProfileBootApplyStatus(
              lastAttemptAtEpochMs = System.currentTimeMillis(),
              lastResult = ProfileBootApplyResult.SUCCESS,
              lastMessage = "Battery applied after boot.",
            ),
        ),
      onBack = {},
      onBootApplyEnabledChanged = {},
      onBootDelayChanged = {},
      onBootModeChanged = {},
      onBootSpecificProfileChanged = {},
      onSwapDisableAtBootChanged = {},
      onDisableSwapNow = {},
      onEnableZramNow = {},
      onRefreshSwap = {},
    )
  }
}
