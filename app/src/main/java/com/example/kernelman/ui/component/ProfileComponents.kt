package com.example.kernelman.ui.component

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kernelman.cpu.CpuClusters
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.gpu.GpuPolicy
import com.example.kernelman.powerhint.TouchBoostConfig
import com.example.kernelman.powerhint.TouchBoostPreset
import com.example.kernelman.profile.CpuProfile
import com.example.kernelman.profile.GpuProfilePolicy
import com.example.kernelman.profile.ProfileLiveStatus
import com.example.kernelman.profile.findProfileCompatibilityIssue
import com.example.kernelman.ui.screen.ProfileAction
import com.example.kernelman.ui.screen.ProfileDialogState
import com.example.kernelman.ui.theme.tabular

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesSheet(
  profiles: List<CpuProfile>,
  cpuPolicies: List<CpuPolicy>,
  gpuPolicies: List<GpuPolicy>,
  lastAppliedProfileId: String?,
  profileActionInFlight: ProfileAction?,
  onCreateProfile: () -> Unit,
  onApplyProfile: (String) -> Unit,
  onUpdateProfile: (String) -> Unit,
  onRenameProfile: (String) -> Unit,
  onDeleteProfile: (String) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isCreating = profileActionInFlight is ProfileAction.Creating
  val canCreate = (cpuPolicies.isNotEmpty() || gpuPolicies.isNotEmpty()) && profileActionInFlight == null

  ModalBottomSheet(
    onDismissRequest = {
      if (profileActionInFlight == null) onDismiss()
    },
    dragHandle = { BottomSheetDefaults.DragHandle() },
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(text = "Profiles", style = MaterialTheme.typography.headlineSmall)
      Text(
        text = "Save CPU and GPU settings and reapply them later.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Button(onClick = onCreateProfile, enabled = canCreate) {
        Text(if (isCreating) "Creating..." else "Create from current")
      }

      if (profiles.isEmpty()) {
        KernelCard {
          Text(text = "No profiles yet", style = MaterialTheme.typography.titleMedium)
          Text(
            text = "Save your current CPU and GPU settings as reusable profiles.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        androidx.compose.foundation.lazy.LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          items(items = profiles, key = { it.id }) { profile ->
            val compatibilityIssue = findProfileCompatibilityIssue(profile, cpuPolicies, gpuPolicies)
            ProfileCard(
              profile = profile,
              isLastApplied = profile.id == lastAppliedProfileId,
              compatibilityIssue = compatibilityIssue,
              isApplying = profileActionInFlight is ProfileAction.Applying && profileActionInFlight.profileId == profile.id,
              isBusy = profileActionInFlight != null,
              onApply = { onApplyProfile(profile.id) },
              onUpdate = { onUpdateProfile(profile.id) },
              onRename = { onRenameProfile(profile.id) },
              onDelete = { onDeleteProfile(profile.id) },
            )
          }
        }
      }
    }
  }
}

@Composable
fun ProfileCard(
  profile: CpuProfile,
  isLastApplied: Boolean,
  liveStatus: ProfileLiveStatus? = null,
  compatibilityIssue: String?,
  isApplying: Boolean,
  isBusy: Boolean,
  onApply: () -> Unit,
  onUpdate: () -> Unit,
  onRename: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var moreExpanded by remember { mutableStateOf(false) }

  val cardBorder =
    if (isLastApplied) {
      BorderStroke(1.25.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
    } else {
      BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }

  KernelCard(
    modifier = modifier,
    border = cardBorder,
    contentPadding = PaddingValues(16.dp),
    verticalSpacing = 12.dp,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = profile.name,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (isLastApplied) {
          when (liveStatus) {
            ProfileLiveStatus.THROTTLED ->
              StatusPill(
                text = "Throttled",
                containerColor = StatusTones.amber.container,
                contentColor = StatusTones.amber.content,
              )
            ProfileLiveStatus.OVERRIDDEN ->
              StatusPill(
                text = "Overridden",
                containerColor = StatusTones.error.container,
                contentColor = StatusTones.error.content,
              )
            ProfileLiveStatus.IN_EFFECT, null ->
              StatusPill(
                text = "Active",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              )
          }
        }
      }

      Box {
        IconButton(
          onClick = { moreExpanded = true },
          enabled = !isBusy,
          modifier = Modifier.size(36.dp),
        ) {
          Icon(
            imageVector = KernelIcons.MoreVert,
            contentDescription = "Profile options",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
          DropdownMenuItem(
            text = { Text(text = "Edit clocks") },
            onClick = {
              moreExpanded = false
              onUpdate()
            },
          )
          DropdownMenuItem(
            text = { Text(text = "Rename") },
            onClick = {
              moreExpanded = false
              onRename()
            },
          )
          DropdownMenuItem(
            text = { Text(text = "Delete", color = MaterialTheme.colorScheme.error) },
            onClick = {
              moreExpanded = false
              onDelete()
            },
          )
        }
      }
    }

    val liveNote =
      when (liveStatus) {
        ProfileLiveStatus.THROTTLED -> "The phone is running below these caps right now, usually because it's warm."
        ProfileLiveStatus.OVERRIDDEN -> "Something raised the CPU caps above this profile. Reapply to restore them."
        ProfileLiveStatus.IN_EFFECT, null -> null
      }
    if (liveNote != null) {
      Text(
        text = liveNote,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (compatibilityIssue != null) {
      Surface(
        shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = "Needs review",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = compatibilityIssue,
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
    }

    if (profile.policies.isNotEmpty() || profile.gpuPolicies.isNotEmpty()) {
      Surface(
        shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          profile.policies.forEach { policy ->
            PolicySpecRow(
              tag = formatPolicyShortLabel(policy.policyName),
              range = formatRange(policy.minFreqKhz, policy.maxFreqKhz),
              detail = policy.governor,
            )
          }
          profile.gpuPolicies.forEach { policy ->
            PolicySpecRow(
              tag = "GPU",
              range = formatRangeHz(policy.minFreqHz, policy.maxFreqHz),
              detail = formatGpuSpecDetail(policy),
            )
          }
          profile.touchBoost?.let { touchBoost ->
            PolicySpecRow(tag = "Touch", range = "${touchBoost.preset.label} boost", detail = formatTouchBoostDetail(touchBoost))
          }
        }
      }
    }

    val updatedLabel = remember(profile.updatedAtEpochMs) { formatRelativeTime(profile.updatedAtEpochMs) }
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "Updated $updatedLabel",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (isLastApplied) {
        FilledTonalButton(
          onClick = onApply,
          enabled = compatibilityIssue == null && !isBusy,
          contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        ) {
          Text(if (isApplying) "Applying…" else "Reapply")
        }
      } else {
        Button(
          onClick = onApply,
          enabled = compatibilityIssue == null && !isBusy,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        ) {
          Text(if (isApplying) "Applying…" else "Apply")
        }
      }
    }
  }
}

@Composable
private fun PolicySpecRow(
  tag: String,
  range: String,
  detail: String?,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.weight(1f),
    ) {
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
      ) {
        Text(
          text = tag,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }
      Text(
        text = range,
        style = MaterialTheme.typography.bodySmall.tabular(),
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (!detail.isNullOrBlank()) {
      Text(
        text = detail,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 8.dp),
      )
    }
  }
}

private fun formatPolicyShortLabel(policyName: String): String =
  if (policyName.startsWith("policy")) {
    "CPU ${policyName.removePrefix("policy")}"
  } else {
    policyName
  }

private fun formatTouchBoostDetail(touchBoost: TouchBoostConfig): String? {
  if (touchBoost.preset == TouchBoostPreset.STOCK || touchBoost.preset == TouchBoostPreset.OFF) return null
  return CpuClusters.sort(touchBoost.clusterMinFreqKhz.keys).joinToString(" / ") { name ->
    touchBoost.clusterMinFreqKhz[name]?.takeIf { it > 0L }?.let(::formatKhz) ?: "off"
  }
}

private fun formatGpuSpecDetail(policy: GpuProfilePolicy): String {
  val parts = buildList {
    policy.governor?.takeIf(String::isNotBlank)?.let(::add)
    policy.defaultPowerLevel?.let { add("pwr $it") }
  }
  return parts.joinToString(" · ")
}

@Composable
fun ProfileDialogHost(
  dialogState: ProfileDialogState?,
  profiles: List<CpuProfile>,
  hasDrafts: Boolean,
  profileActionInFlight: ProfileAction?,
  onNameChanged: (String) -> Unit,
  onDismiss: () -> Unit,
  onConfirmCreate: () -> Unit,
  onConfirmRename: () -> Unit,
  onConfirmUpdate: () -> Unit,
  onConfirmDelete: () -> Unit,
  onConfirmApply: () -> Unit,
) {
  when (dialogState) {
    is ProfileDialogState.Create -> {
      val nameError = profileNameError(profiles = profiles, name = dialogState.name)
      AlertDialog(
        onDismissRequest = { if (profileActionInFlight == null) onDismiss() },
        title = { Text(text = "Create profile") },
        text = {
          OutlinedTextField(
            value = dialogState.name,
            onValueChange = onNameChanged,
            label = { Text(text = "Profile name") },
            isError = nameError != null,
            supportingText = {
              Text(
                text =
                  nameError
                    ?: if (hasDrafts) {
                      "Saves the current screen selections, including unsaved edits."
                    } else {
                      "Saves the currently applied values."
                    },
              )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        },
        confirmButton = {
          Button(onClick = onConfirmCreate, enabled = nameError == null && profileActionInFlight == null) {
            Text(if (profileActionInFlight is ProfileAction.Creating) "Creating…" else "Create")
          }
        },
        dismissButton = {
          TextButton(onClick = onDismiss, enabled = profileActionInFlight == null) { Text(text = "Cancel") }
        },
      )
    }

    is ProfileDialogState.Rename -> {
      val nameError = profileNameError(profiles = profiles, name = dialogState.name, excludedProfileId = dialogState.profileId)
      AlertDialog(
        onDismissRequest = { if (profileActionInFlight == null) onDismiss() },
        title = { Text(text = "Rename profile") },
        text = {
          OutlinedTextField(
            value = dialogState.name,
            onValueChange = onNameChanged,
            label = { Text(text = "Profile name") },
            isError = nameError != null,
            supportingText = { Text(text = nameError ?: "Choose a unique profile name.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        },
        confirmButton = {
          Button(onClick = onConfirmRename, enabled = nameError == null && profileActionInFlight == null) {
            Text(if (profileActionInFlight is ProfileAction.Renaming) "Renaming…" else "Rename")
          }
        },
        dismissButton = {
          TextButton(onClick = onDismiss, enabled = profileActionInFlight == null) { Text(text = "Cancel") }
        },
      )
    }

    is ProfileDialogState.Update -> {
      val profileName = profiles.firstOrNull { it.id == dialogState.profileId }?.name.orEmpty()
      AlertDialog(
        onDismissRequest = { if (profileActionInFlight == null) onDismiss() },
        title = { Text(text = "Update profile?") },
        text = { Text(text = "Replace \"$profileName\" with the current selections?") },
        confirmButton = {
          Button(onClick = onConfirmUpdate, enabled = profileActionInFlight == null) {
            Text(if (profileActionInFlight is ProfileAction.Updating) "Updating…" else "Update")
          }
        },
        dismissButton = {
          TextButton(onClick = onDismiss, enabled = profileActionInFlight == null) { Text(text = "Cancel") }
        },
      )
    }

    is ProfileDialogState.Delete -> {
      val profileName = profiles.firstOrNull { it.id == dialogState.profileId }?.name.orEmpty()
      AlertDialog(
        onDismissRequest = { if (profileActionInFlight == null) onDismiss() },
        title = { Text(text = "Delete profile?") },
        text = { Text(text = "Delete \"$profileName\"? This does not change the current CPU or GPU values.") },
        confirmButton = {
          Button(
            onClick = onConfirmDelete,
            enabled = profileActionInFlight == null,
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
              ),
          ) {
            Text(if (profileActionInFlight is ProfileAction.Deleting) "Deleting…" else "Delete")
          }
        },
        dismissButton = {
          TextButton(onClick = onDismiss, enabled = profileActionInFlight == null) { Text(text = "Cancel") }
        },
      )
    }

    is ProfileDialogState.Apply -> {
      AlertDialog(
        onDismissRequest = { if (profileActionInFlight == null) onDismiss() },
        title = { Text(text = "Apply profile?") },
        text = { Text(text = "This will discard your unsaved edits and apply the saved values.") },
        confirmButton = {
          Button(onClick = onConfirmApply, enabled = profileActionInFlight == null) {
            Text(if (profileActionInFlight is ProfileAction.Applying) "Applying…" else "Apply")
          }
        },
        dismissButton = {
          TextButton(onClick = onDismiss, enabled = profileActionInFlight == null) { Text(text = "Cancel") }
        },
      )
    }

    null -> Unit
  }
}

private fun profileNameError(profiles: List<CpuProfile>, name: String, excludedProfileId: String? = null): String? {
  val trimmedName = name.trim()
  if (trimmedName.isBlank()) return "Profile name is required"
  if (trimmedName.length > 40) return "Profile name must be 40 characters or less"

  val duplicateProfile = profiles.firstOrNull { profile -> profile.id != excludedProfileId && profile.name.equals(trimmedName, ignoreCase = true) }
  if (duplicateProfile != null) return "Profile name already exists"

  return null
}

private fun formatRelativeTime(updatedAtEpochMs: Long): String =
  DateUtils.getRelativeTimeSpanString(updatedAtEpochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
