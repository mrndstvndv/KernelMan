package com.example.kernelman.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.ui.screen.CpuPolicyDraft
import com.example.kernelman.ui.theme.tabular

@Composable
fun CpuPolicyCard(
  policy: CpuPolicy,
  draft: CpuPolicyDraft,
  currentFreqKhz: Long?,
  isSaving: Boolean,
  onMinSelected: (Long) -> Unit,
  onMaxSelected: (Long) -> Unit,
  onGovernorSelected: (String) -> Unit,
  onSave: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val hasSelectableFrequencies = policy.availableFreqsKhz.isNotEmpty()
  val hasSelectableGovernors = policy.availableGovernors.isNotEmpty()
  val hasChanges =
    draft.minFreqKhz != policy.scalingMinFreqKhz || draft.maxFreqKhz != policy.scalingMaxFreqKhz || draft.governor != policy.governor
  val isValid = draft.minFreqKhz <= draft.maxFreqKhz

  KernelCard(modifier = modifier, verticalSpacing = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = policy.name,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Range ${formatRange(policy.cpuInfoMinFreqKhz, policy.cpuInfoMaxFreqKhz)} · ${policy.governor}",
          style = MaterialTheme.typography.bodySmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      StatusPill(
        text = formatKhz(currentFreqKhz),
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
      )
    }

    if (hasSelectableGovernors) {
      GovernorSelector(
        selectedGovernor = draft.governor,
        options = policy.availableGovernors,
        onSelected = onGovernorSelected,
      )
    } else {
      Text(
        text = "Governor control unavailable on this kernel.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (hasSelectableFrequencies) {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        FrequencySelector(
          label = "Min freq",
          selectedKhz = draft.minFreqKhz,
          options = policy.availableFreqsKhz,
          onSelected = onMinSelected,
          modifier = Modifier.weight(1f),
        )
        FrequencySelector(
          label = "Max freq",
          selectedKhz = draft.maxFreqKhz,
          options = policy.availableFreqsKhz,
          onSelected = onMaxSelected,
          modifier = Modifier.weight(1f),
        )
      }
    } else {
      Text(
        text = "Read-only: kernel did not expose selectable frequencies.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    if (!isValid) {
      Text(
        text = "Min frequency must be less than or equal to max.",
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
