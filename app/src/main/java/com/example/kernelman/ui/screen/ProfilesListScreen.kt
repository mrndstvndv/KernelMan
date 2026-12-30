package com.example.kernelman.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.profile.findProfileCompatibilityIssue
import com.example.kernelman.profile.profileLiveStatus
import com.example.kernelman.ui.component.ErrorCard
import com.example.kernelman.ui.component.KernelCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.ProfileCard
import com.example.kernelman.ui.component.ProfileDialogHost

@Composable
fun ProfilesListScreen(
  onOpenSettings: () -> Unit,
  onAddProfile: () -> Unit,
  onEditProfile: (String) -> Unit,
  modifier: Modifier = Modifier,
  viewModel: CpuViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(viewModel) {
    viewModel.snackbarMessages.collect { message ->
      snackbarHostState.showSnackbar(message)
    }
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(viewModel, lifecycleOwner) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      viewModel.watchLiveCaps()
    }
  }

  ProfilesListScreen(
    state = state,
    snackbarHostState = snackbarHostState,
    onOpenSettings = onOpenSettings,
    onAddProfile = onAddProfile,
    onEditProfile = onEditProfile,
    onApplyProfile = viewModel::promptApplyProfile,
    onRenameProfile = viewModel::showRenameProfileDialog,
    onDeleteProfile = viewModel::showDeleteProfileDialog,
    onDismissProfileDialog = viewModel::dismissProfileDialog,
    onProfileNameChanged = viewModel::updateProfileDialogName,
    onConfirmRenameProfile = viewModel::renameProfile,
    onConfirmDeleteProfile = viewModel::deleteProfile,
    onConfirmApplyProfile = viewModel::confirmApplyProfile,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfilesListScreen(
  state: CpuScreenState,
  snackbarHostState: SnackbarHostState,
  onOpenSettings: () -> Unit,
  onAddProfile: () -> Unit,
  onEditProfile: (String) -> Unit,
  onApplyProfile: (String) -> Unit,
  onRenameProfile: (String) -> Unit,
  onDeleteProfile: (String) -> Unit,
  onDismissProfileDialog: () -> Unit,
  onProfileNameChanged: (String) -> Unit,
  onConfirmRenameProfile: () -> Unit,
  onConfirmDeleteProfile: () -> Unit,
  onConfirmApplyProfile: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val hasDrafts = state.hasDrafts
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    contentWindowInsets = WindowInsets.statusBars,
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "KernelMan",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
          )
        },
        actions = {
          IconButton(
            onClick = onOpenSettings,
            enabled = state.profileActionInFlight == null,
          ) {
            Icon(
              imageVector = KernelIcons.Settings,
              contentDescription = "Settings",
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
    if (state.isLoading && state.profiles.isEmpty()) {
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
        state.errorMessage?.let { errorMessage ->
          item(key = "home_error") { ErrorCard(errorMessage) }
        }

        if (state.profiles.isEmpty()) {
          item(key = "empty_profiles") {
            EmptyProfilesCard(
              enabled = state.profileActionInFlight == null,
              onAddProfile = onAddProfile,
            )
          }
        } else {
          items(items = state.profiles, key = { it.id }) { profile ->
            val compatibilityIssue =
              remember(profile, state.cpuPolicies, state.gpuPolicies) {
                if (state.cpuPolicies.isEmpty() && state.gpuPolicies.isEmpty()) {
                  null
                } else {
                  findProfileCompatibilityIssue(profile, state.cpuPolicies, state.gpuPolicies)
                }
              }
            ProfileCard(
              profile = profile,
              isLastApplied = profile.id == state.lastAppliedProfileId,
              liveStatus = if (profile.id == state.lastAppliedProfileId) profileLiveStatus(profile, state.liveMaxFreqsKhz) else null,
              compatibilityIssue = compatibilityIssue,
              isApplying =
                state.profileActionInFlight is ProfileAction.Applying &&
                  state.profileActionInFlight.profileId == profile.id,
              isBusy = state.profileActionInFlight != null,
              onApply = { onApplyProfile(profile.id) },
              onUpdate = { onEditProfile(profile.id) },
              onRename = { onRenameProfile(profile.id) },
              onDelete = { onDeleteProfile(profile.id) },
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
    onConfirmCreate = {},
    onConfirmRename = onConfirmRenameProfile,
    onConfirmUpdate = {},
    onConfirmDelete = onConfirmDeleteProfile,
    onConfirmApply = onConfirmApplyProfile,
  )
}

@Composable
private fun EmptyProfilesCard(
  enabled: Boolean,
  onAddProfile: () -> Unit,
) {
  KernelCard(
    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 32.dp),
    verticalSpacing = 12.dp,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(56.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = KernelIcons.Tune,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
          )
        }
      }
      Text(
        text = "No profiles yet",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = "Save CPU & GPU frequency profiles to switch between performance and battery life in one tap.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Button(
        onClick = onAddProfile,
        enabled = enabled,
      ) {
        Icon(
          imageVector = KernelIcons.Add,
          contentDescription = null,
          modifier = Modifier.size(18.dp).padding(end = 4.dp),
        )
        Text(text = "Create first profile")
      }
    }
  }
}
