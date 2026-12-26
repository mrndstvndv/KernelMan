package com.example.kernelman.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.gpu.GpuPolicy
import com.example.kernelman.powerhint.ParsedPowerHintInfo
import com.example.kernelman.powerhint.TouchBoostConfig
import com.example.kernelman.powerhint.TouchBoostPreset
import com.example.kernelman.powerhint.TouchBoostSupportState
import com.example.kernelman.profile.CpuProfile
import com.example.kernelman.profile.CpuProfilePolicy
import com.example.kernelman.profile.GpuProfilePolicy
import com.example.kernelman.ui.component.CpuPolicyCard
import com.example.kernelman.ui.component.ErrorCard
import com.example.kernelman.ui.component.GpuPolicyCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.ProfileDialogHost
import com.example.kernelman.ui.component.SectionLabel
import com.example.kernelman.ui.component.SupportStatusCard
import com.example.kernelman.ui.component.TouchBoostCard
import com.example.kernelman.ui.theme.MyApplicationTheme

@Composable
fun CpuScreen(
  profileId: String?,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: CpuViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(viewModel, profileId) {
    viewModel.startEditingProfile(profileId)
  }

  DisposableEffect(viewModel) {
    viewModel.setFrequencyPollingActive(true)
    onDispose {
      viewModel.setFrequencyPollingActive(false)
    }
  }

  LaunchedEffect(viewModel) {
    viewModel.snackbarMessages.collect { message -> snackbarHostState.showSnackbar(message) }
  }

  LaunchedEffect(viewModel) {
    viewModel.profileSavedEvents.collect {
      onBack()
    }
  }

  CpuScreen(
    profileId = profileId,
    state = state,
    snackbarHostState = snackbarHostState,
    onBack = onBack,
    onMinSelected = viewModel::updateMin,
    onMaxSelected = viewModel::updateMax,
    onGovernorSelected = viewModel::updateGovernor,
    onGpuMinSelected = viewModel::updateGpuMin,
    onGpuMaxSelected = viewModel::updateGpuMax,
    onGpuGovernorSelected = viewModel::updateGpuGovernor,
    onGpuDefaultPowerLevelSelected = viewModel::updateGpuDefaultPowerLevel,
    onTouchBoostPresetSelected = viewModel::selectTouchBoostPreset,
    onTouchBoostFloorSelected = viewModel::updateTouchBoostFloor,
    onTouchBoostSchedBoostChanged = viewModel::updateTouchBoostSchedBoost,
    onApplyTouchBoost = viewModel::applyTouchBoost,
    onSaveProfile = {
      if (profileId != null) {
        viewModel.showUpdateProfileDialog(profileId)
      } else {
        viewModel.showCreateProfileDialog()
      }
    },
    onDismissProfileDialog = viewModel::dismissProfileDialog,
    onProfileNameChanged = viewModel::updateProfileDialogName,
    onConfirmCreateProfile = viewModel::createProfile,
    onConfirmUpdateProfile = viewModel::updateProfileFromCurrent,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CpuScreen(
  profileId: String?,
  state: CpuScreenState,
  snackbarHostState: SnackbarHostState,
  onBack: () -> Unit,
  onMinSelected: (String, Long) -> Unit,
  onMaxSelected: (String, Long) -> Unit,
  onGovernorSelected: (String, String) -> Unit,
  onGpuMinSelected: (String, Long) -> Unit,
  onGpuMaxSelected: (String, Long) -> Unit,
  onGpuGovernorSelected: (String, String) -> Unit,
  onGpuDefaultPowerLevelSelected: (String, Int) -> Unit,
  onTouchBoostPresetSelected: (TouchBoostPreset) -> Unit,
  onTouchBoostFloorSelected: (String, Long) -> Unit,
  onTouchBoostSchedBoostChanged: (Boolean) -> Unit,
  onApplyTouchBoost: () -> Unit,
  onSaveProfile: () -> Unit,
  onDismissProfileDialog: () -> Unit,
  onProfileNameChanged: (String) -> Unit,
  onConfirmCreateProfile: () -> Unit,
  onConfirmUpdateProfile: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val hasDrafts = state.hasDrafts
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = if (profileId != null) "Edit Profile" else "New Profile",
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
        actions = {
          Button(
            onClick = onSaveProfile,
            enabled = state.profileActionInFlight == null && !state.isApplyingTouchBoost,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            modifier = Modifier.padding(end = 12.dp),
          ) {
            Text(text = "Save")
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
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    containerColor = MaterialTheme.colorScheme.surface,
  ) { innerPadding ->
    if (state.isLoading && state.cpuPolicies.isEmpty() && state.gpuPolicies.isEmpty()) {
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
            bottom = 28.dp,
          ),
        verticalArrangement = Arrangement.spacedBy(KernelTokens.CardGap),
      ) {
        state.errorMessage?.let { errorMessage ->
          item(key = "cpu_error") { ErrorCard(errorMessage) }
        }

        item(key = "cpu_section") { SectionLabel(title = "CPU Policies") }
        if (state.cpuPolicies.isNotEmpty()) {
          items(items = state.cpuPolicies, key = { it.name }) { policy ->
            val draft =
              state.cpuDrafts[policy.name]
                ?: CpuPolicyDraft(policy.scalingMinFreqKhz, policy.scalingMaxFreqKhz, policy.governor)
            CpuPolicyCard(
              policy = policy,
              draft = draft,
              currentFreqKhz = state.currentCpuFreqsKhz[policy.name] ?: policy.scalingCurFreqKhz,
              isSaving = false,
              onMinSelected = { onMinSelected(policy.name, it) },
              onMaxSelected = { onMaxSelected(policy.name, it) },
              onGovernorSelected = { onGovernorSelected(policy.name, it) },
              onSave = null,
            )
          }
        } else {
          item(key = "cpu_unsupported") {
            SupportStatusCard(
              title = "CPU controls unavailable",
              message = state.cpuSupportMessage ?: "KernelMan could not find a supported CPU policy interface.",
            )
          }
        }

        item(key = "gpu_section") {
          SectionLabel(
            title = "GPU Controls",
            modifier = Modifier.padding(top = 4.dp),
          )
        }
        if (state.gpuPolicies.isNotEmpty()) {
          items(items = state.gpuPolicies, key = { it.name }) { policy ->
            val draft =
              state.gpuDrafts[policy.name]
                ?: GpuPolicyDraft(
                  minFreqHz = policy.minFreqHz,
                  maxFreqHz = policy.maxFreqHz,
                  governor = policy.governor,
                  defaultPowerLevel = policy.defaultPowerLevel,
                )
            GpuPolicyCard(
              policy = policy,
              draft = draft,
              currentFreqHz = state.currentGpuFreqsHz[policy.name] ?: policy.curFreqHz,
              isSaving = false,
              onMinSelected = { onGpuMinSelected(policy.name, it) },
              onMaxSelected = { onGpuMaxSelected(policy.name, it) },
              onGovernorSelected = { onGpuGovernorSelected(policy.name, it) },
              onDefaultPowerLevelSelected = { onGpuDefaultPowerLevelSelected(policy.name, it) },
              onSave = null,
            )
          }
        } else {
          item(key = "gpu_unsupported") {
            SupportStatusCard(
              title = "GPU controls unavailable",
              message = state.gpuSupportMessage ?: "KernelMan could not find a supported KGSL/devfreq GPU interface.",
            )
          }
        }

        val touchBoost = state.touchBoostSupport
        if (touchBoost is TouchBoostSupportState.Supported) {
          item(key = "touch_boost_section") { SectionLabel(title = "Touch Response", modifier = Modifier.padding(top = 4.dp)) }
          item(key = "touch_boost") {
            TouchBoostCard(
              support = touchBoost,
              config = state.touchBoostDraft ?: touchBoost.activeConfig,
              isApplying = state.isApplyingTouchBoost,
              onPresetSelected = onTouchBoostPresetSelected,
              onFloorSelected = onTouchBoostFloorSelected,
              onSchedBoostChanged = onTouchBoostSchedBoostChanged,
              onApply = onApplyTouchBoost,
            )
          }
        }
      }
    }
  }

  ProfileDialogHost(
    dialogState = state.profileDialogState,
    profiles = state.profiles,
    hasDrafts = hasDrafts,
    profileActionInFlight = state.profileActionInFlight,
    onNameChanged = onProfileNameChanged,
    onDismiss = onDismissProfileDialog,
    onConfirmCreate = onConfirmCreateProfile,
    onConfirmRename = {},
    onConfirmUpdate = onConfirmUpdateProfile,
    onConfirmDelete = {},
    onConfirmApply = {},
  )
}

private val previewCpuPolicies =
  listOf(
    CpuPolicy(
      name = "policy0",
      cpuInfoMinFreqKhz = 300_000,
      cpuInfoMaxFreqKhz = 1_800_000,
      scalingMinFreqKhz = 652_800,
      scalingMaxFreqKhz = 1_267_200,
      scalingCurFreqKhz = 940_800,
      governor = "schedutil",
      availableFreqsKhz = listOf(300_000, 652_800, 940_800, 1_267_200, 1_555_200, 1_800_000),
      availableGovernors = listOf("performance", "powersave", "schedutil"),
    ),
  )

private val previewTouchBoost =
  TouchBoostSupportState.Supported(
    stockSummary = "Stock pins CPU 1.56 GHz on every touch",
    activeConfig = TouchBoostConfig(TouchBoostPreset.STOCK, mapOf("policy0" to 1_555_200L), schedBoostEnabled = true),
    isOverridden = false,
    stock = ParsedPowerHintInfo(cpuMinFreqNode = "CpuMinFreq", clusterFloorsKhz = mapOf("policy0" to 1_555_200L), schedBoostValue = "1"),
    policies = previewCpuPolicies,
  )

private val previewGpuPolicies =
  listOf(
    GpuPolicy(
      name = "3d00000.qcom,kgsl-3d0",
      minFreqHz = 315_000_000,
      maxFreqHz = 905_000_000,
      curFreqHz = 585_000_000,
      governor = "msm-adreno-tz",
      availableFreqsHz = listOf(315_000_000, 420_000_000, 585_000_000, 738_000_000, 905_000_000),
      availableGovernors = listOf("msm-adreno-tz", "performance", "powersave", "userspace"),
      minPowerLevel = 4,
      maxPowerLevel = 0,
      defaultPowerLevel = 3,
      numPowerLevels = 5,
    ),
  )

private val previewProfiles =
  listOf(
    CpuProfile(
      id = "gaming",
      name = "Gaming",
      createdAtEpochMs = 0,
      updatedAtEpochMs = 0,
      policies =
        listOf(
          CpuProfilePolicy(policyName = "policy0", minFreqKhz = 652_800, maxFreqKhz = 1_555_200, governor = "schedutil"),
        ),
      gpuPolicies =
        listOf(
          GpuProfilePolicy(
            policyName = "3d00000.qcom,kgsl-3d0",
            minFreqHz = 585_000_000,
            maxFreqHz = 905_000_000,
            governor = "performance",
            defaultPowerLevel = 1,
          ),
        ),
    ),
  )

@Preview(showBackground = true)
@Composable
private fun CpuScreenPreview() {
  MyApplicationTheme {
    val snackbarHostState = remember { SnackbarHostState() }
    CpuScreen(
      profileId = null,
      state =
        CpuScreenState(
          cpuPolicies = previewCpuPolicies,
          cpuDrafts = mapOf("policy0" to CpuPolicyDraft(652_800, 1_555_200, "powersave")),
          gpuPolicies = previewGpuPolicies,
          gpuDrafts =
            mapOf(
              "3d00000.qcom,kgsl-3d0" to
                GpuPolicyDraft(
                  minFreqHz = 585_000_000,
                  maxFreqHz = 905_000_000,
                  governor = "performance",
                  defaultPowerLevel = 1,
                ),
            ),
          touchBoostSupport = previewTouchBoost,
          touchBoostDraft = TouchBoostConfig(TouchBoostPreset.CUSTOM, mapOf("policy0" to 652_800L)),
          profiles = previewProfiles,
          lastAppliedProfileId = "gaming",
        ),
      snackbarHostState = snackbarHostState,
      onBack = {},
      onMinSelected = { _, _ -> },
      onMaxSelected = { _, _ -> },
      onGovernorSelected = { _, _ -> },
      onGpuMinSelected = { _, _ -> },
      onGpuMaxSelected = { _, _ -> },
      onGpuGovernorSelected = { _, _ -> },
      onGpuDefaultPowerLevelSelected = { _, _ -> },
      onTouchBoostPresetSelected = {},
      onTouchBoostFloorSelected = { _, _ -> },
      onTouchBoostSchedBoostChanged = {},
      onApplyTouchBoost = {},
      onSaveProfile = {},
      onDismissProfileDialog = {},
      onProfileNameChanged = {},
      onConfirmCreateProfile = {},
      onConfirmUpdateProfile = {},
    )
  }
}
