package com.example.kernelman.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.example.kernelman.gpu.GpuPolicy
import com.example.kernelman.ui.screen.GpuPolicyDraft
import com.example.kernelman.ui.theme.tabular

@Composable
fun GpuPolicyCard(
  policy: GpuPolicy,
  draft: GpuPolicyDraft,
  currentFreqHz: Long?,
  isSaving: Boolean,
  onMinSelected: (Long) -> Unit,
  onMaxSelected: (Long) -> Unit,
  onGovernorSelected: (String) -> Unit,
  onDefaultPowerLevelSelected: (Int) -> Unit,
  onSave: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val hasSelectableFrequencies = policy.availableFreqsHz.isNotEmpty()
  val hasSelectableGovernors = !policy.governor.isNullOrBlank() && policy.availableGovernors.isNotEmpty()
  val powerLevelOptions = selectableDefaultPowerLevels(policy)
  val hasSelectableDefaultPowerLevel = policy.defaultPowerLevel != null && powerLevelOptions.isNotEmpty()
  val hasChanges =
    draft.minFreqHz != policy.minFreqHz ||
      draft.maxFreqHz != policy.maxFreqHz ||
      draft.governor != policy.governor ||
      draft.defaultPowerLevel != policy.defaultPowerLevel
  val isFrequencyValid = draft.minFreqHz <= draft.maxFreqHz
  val isDefaultPowerLevelValid = isDefaultPowerLevelSelectionValid(policy, draft, powerLevelOptions)
  val isValid = isFrequencyValid && isDefaultPowerLevelValid

  KernelCard(modifier = modifier, verticalSpacing = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = policy.name,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "Applied ${formatRangeHz(policy.minFreqHz, policy.maxFreqHz)} · ${policy.governor ?: "n/a"}",
          style = MaterialTheme.typography.bodySmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      StatusPill(
        text = formatHz(currentFreqHz),
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
      )
    }

    if (hasSelectableGovernors) {
      GovernorSelector(
        selectedGovernor = draft.governor.orEmpty(),
        options = policy.availableGovernors,
        onSelected = onGovernorSelected,
      )
    } else if (!policy.governor.isNullOrBlank()) {
      Text(
        text = "GPU governor control unavailable on this kernel.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (hasSelectableFrequencies) {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        GpuFrequencySelector(
          label = "Min freq",
          selectedHz = draft.minFreqHz,
          options = policy.availableFreqsHz,
          onSelected = onMinSelected,
          modifier = Modifier.weight(1f),
        )
        GpuFrequencySelector(
          label = "Max freq",
          selectedHz = draft.maxFreqHz,
          options = policy.availableFreqsHz,
          onSelected = onMaxSelected,
          modifier = Modifier.weight(1f),
        )
      }
    } else {
      Text(
        text = "Read-only: kernel did not expose selectable GPU frequencies.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (hasSelectableDefaultPowerLevel) {
      PowerLevelSelector(
        label = "Default power level",
        selectedLevel = draft.defaultPowerLevel ?: policy.defaultPowerLevel,
        options = powerLevelOptions,
        onSelected = onDefaultPowerLevelSelected,
        modifier = Modifier.fillMaxWidth(),
      )
      Text(
        text = "Lower level numbers are faster on KGSL (${formatPowerLevelWindow(policy.maxPowerLevel, policy.minPowerLevel)}).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (!isFrequencyValid) {
      Text(
        text = "GPU min frequency must be less than or equal to max.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
      )
    }
    if (!isDefaultPowerLevelValid) {
      Text(
        text = "GPU default power level must stay within the kernel window.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
      )
    }

    if (onSave != null) {
      Button(
        onClick = onSave,
        enabled = hasChanges && isValid && !isSaving,
        modifier = Modifier.align(Alignment.End),
      ) {
        Text(if (isSaving) "Saving…" else "Save")
      }
    }
  }
}

private fun selectableDefaultPowerLevels(policy: GpuPolicy): List<Int> {
  val lowerBound = policy.maxPowerLevel ?: 0
  val upperBound =
    when {
      policy.minPowerLevel != null -> policy.minPowerLevel
      policy.numPowerLevels != null -> policy.numPowerLevels - 1
      else -> return emptyList()
    }

  if (lowerBound < 0 || upperBound < lowerBound) return emptyList()
  if (policy.numPowerLevels != null && upperBound >= policy.numPowerLevels) return emptyList()
  return (lowerBound..upperBound).toList()
}

private fun isDefaultPowerLevelSelectionValid(policy: GpuPolicy, draft: GpuPolicyDraft, powerLevelOptions: List<Int>): Boolean {
  val defaultPowerLevel = draft.defaultPowerLevel ?: return true
  if (defaultPowerLevel == policy.defaultPowerLevel) return true
  if (powerLevelOptions.isNotEmpty()) return defaultPowerLevel in powerLevelOptions
  if (policy.numPowerLevels != null && defaultPowerLevel !in 0 until policy.numPowerLevels) return false
  if (policy.maxPowerLevel != null && defaultPowerLevel < policy.maxPowerLevel) return false
  if (policy.minPowerLevel != null && defaultPowerLevel > policy.minPowerLevel) return false
  return true
}

@Composable
private fun GpuFrequencySelector(
  label: String,
  selectedHz: Long,
  options: List<Long>,
  onSelected: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = modifier) {
    TonalDropdownField(
      label = label,
      value = formatHz(selectedHz),
      onClick = { expanded = true },
    )

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { freqHz ->
        DropdownMenuItem(
          text = { Text(text = formatHz(freqHz), style = MaterialTheme.typography.bodyMedium.tabular()) },
          onClick = {
            expanded = false
            onSelected(freqHz)
          },
        )
      }
    }
  }
}
