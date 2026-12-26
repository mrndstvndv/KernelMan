package com.example.kernelman.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.kernelman.cpu.CpuClusters
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.powerhint.TouchBoostConfig
import com.example.kernelman.powerhint.TouchBoostPreset
import com.example.kernelman.powerhint.TouchBoostSupportState
import com.example.kernelman.ui.theme.tabular

/** Chooses how far the CPU may slow down while the screen is touched. Only shown on ROMs that support it. */
@Composable
fun TouchBoostCard(
  support: TouchBoostSupportState.Supported,
  config: TouchBoostConfig,
  isApplying: Boolean,
  onPresetSelected: (TouchBoostPreset) -> Unit,
  onFloorSelected: (String, Long) -> Unit,
  onSchedBoostChanged: (Boolean) -> Unit,
  onApply: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isCustom = config.preset == TouchBoostPreset.CUSTOM
  val labels = remember(support.policies) { CpuClusters.labels(support.policies.map(CpuPolicy::name)) }

  KernelCard(modifier = modifier, verticalSpacing = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = KernelIcons.Touch,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = "Touch Boost",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.weight(1f),
      )
      val active = support.activeConfig.preset
      StatusPill(
        text = active.label,
        containerColor = if (support.isOverridden) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (support.isOverridden) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Text(
      text = support.stockSummary,
      style = MaterialTheme.typography.bodySmall.tabular(),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      TouchBoostPreset.entries.forEach { preset ->
        FilterChip(
          selected = config.preset == preset,
          onClick = { onPresetSelected(preset) },
          enabled = !isApplying,
          label = { Text(text = preset.label) },
        )
      }
    }

    // Exactly one of these is visible, so the card never shows the same floors twice.
    Column {
      ExpandableContent(!isCustom) {
        Text(
          text = "On touch: ${touchBoostFloors(config, labels)}" + if (support.stock.schedBoostEnabled && !config.schedBoostEnabled) " · no scheduler boost" else "",
          style = MaterialTheme.typography.bodyMedium.tabular(),
        )
      }
      ExpandableContent(isCustom) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          support.policies.forEach { policy ->
            FloorSelector(
              label = "${labels[policy.name]} floor on touch",
              selectedKhz = config.clusterMinFreqKhz[policy.name] ?: 0L,
              options = policy.availableFreqsKhz,
              enabled = !isApplying,
              onSelected = { onFloorSelected(policy.name, it) },
            )
          }
          if (support.stock.schedBoostEnabled) {
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .toggleable(value = config.schedBoostEnabled, enabled = !isApplying, role = Role.Switch, onValueChange = onSchedBoostChanged)
                  .padding(vertical = 4.dp),
              horizontalArrangement = Arrangement.spacedBy(16.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(text = "Scheduler boost on touch", style = MaterialTheme.typography.titleSmall)
                Text(
                  text = "WALT sched_boost moves work to faster cores",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(checked = config.schedBoostEnabled, onCheckedChange = null, enabled = !isApplying)
            }
          }
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Saved with this profile",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      FilledTonalButton(onClick = onApply, enabled = !isApplying && config != support.activeConfig) {
        Text(
          text =
            when {
              isApplying -> "Applying…"
              config.preset == TouchBoostPreset.STOCK -> "Restore stock"
              else -> "Apply now"
            },
        )
      }
    }
  }
}

/** For example `LITTLE 1.11 GHz · BIG 941 MHz · Prime off`. */
internal fun touchBoostFloors(config: TouchBoostConfig, labels: Map<String, String>): String =
  CpuClusters.sort(labels.keys).joinToString(" · ") { name ->
    val floorKhz = config.clusterMinFreqKhz[name] ?: 0L
    "${labels[name]} ${if (floorKhz > 0L) formatKhz(floorKhz) else "off"}"
  }

private fun formatFloor(khz: Long): String = if (khz > 0L) formatKhz(khz) else "Off"

@Composable
private fun FloorSelector(
  label: String,
  selectedKhz: Long,
  options: List<Long>,
  enabled: Boolean,
  onSelected: (Long) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  Box(modifier = Modifier.fillMaxWidth()) {
    TonalDropdownField(label = label, value = formatFloor(selectedKhz), onClick = { expanded = true }, enabled = enabled)
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      (listOf(0L) + options).forEach { khz ->
        DropdownMenuItem(
          text = { Text(text = formatFloor(khz), style = MaterialTheme.typography.bodyMedium.tabular()) },
          onClick = {
            expanded = false
            onSelected(khz)
          },
        )
      }
    }
  }
}
