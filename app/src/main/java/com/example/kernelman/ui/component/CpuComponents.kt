package com.example.kernelman.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kernelman.ui.theme.tabular
import java.util.Locale

@Composable
fun ErrorCard(message: String, modifier: Modifier = Modifier) {
  KernelCard(
    modifier = modifier,
    containerColor = MaterialTheme.colorScheme.errorContainer,
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
    border = null,
    verticalSpacing = 4.dp,
  ) {
    Text(
      text = "Something went wrong",
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
    )
    Text(
      text = message,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Composable
fun SupportStatusCard(title: String, message: String, modifier: Modifier = Modifier) {
  KernelCard(modifier = modifier, verticalSpacing = 6.dp) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
    )
    Text(
      text = message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier) {
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodyMedium.tabular(),
      fontWeight = FontWeight.Medium,
    )
  }
}

@Composable
internal fun TonalDropdownField(
  label: String,
  value: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius)
  Surface(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(shape)
        .clickable(enabled = enabled, onClick = onClick),
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier.weight(1f).padding(end = 6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = value,
          style = MaterialTheme.typography.bodyMedium.tabular(),
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(
        imageVector = KernelIcons.ExpandMore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

@Composable
fun GovernorSelector(selectedGovernor: String, options: List<String>, onSelected: (String) -> Unit, modifier: Modifier = Modifier) {
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = modifier.fillMaxWidth()) {
    TonalDropdownField(
      label = "Governor",
      value = selectedGovernor,
      onClick = { expanded = true },
    )

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { governor ->
        DropdownMenuItem(
          text = { Text(text = governor) },
          onClick = {
            expanded = false
            onSelected(governor)
          },
        )
      }
    }
  }
}

@Composable
fun FrequencySelector(
  label: String,
  selectedKhz: Long,
  options: List<Long>,
  onSelected: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = modifier) {
    TonalDropdownField(
      label = label,
      value = formatKhz(selectedKhz),
      onClick = { expanded = true },
    )

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { freqKhz ->
        DropdownMenuItem(
          text = { Text(text = formatKhz(freqKhz), style = MaterialTheme.typography.bodyMedium.tabular()) },
          onClick = {
            expanded = false
            onSelected(freqKhz)
          },
        )
      }
    }
  }
}

@Composable
fun PowerLevelSelector(
  label: String,
  selectedLevel: Int,
  options: List<Int>,
  onSelected: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = modifier) {
    TonalDropdownField(
      label = label,
      value = formatPowerLevel(selectedLevel),
      onClick = { expanded = true },
    )

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { level ->
        DropdownMenuItem(
          text = { Text(text = formatPowerLevel(level)) },
          onClick = {
            expanded = false
            onSelected(level)
          },
        )
      }
    }
  }
}

fun formatRange(minFreqKhz: Long, maxFreqKhz: Long) = "${formatKhz(minFreqKhz)} – ${formatKhz(maxFreqKhz)}"

fun formatKhz(freqKhz: Long?): String {
  if (freqKhz == null) return "Unavailable"
  if (freqKhz >= 1_000_000L) return String.format(Locale.US, "%.2f GHz", freqKhz / 1_000_000f)
  return String.format(Locale.US, "%.0f MHz", freqKhz / 1_000f)
}

fun formatRangeHz(minFreqHz: Long, maxFreqHz: Long) = "${formatHz(minFreqHz)} – ${formatHz(maxFreqHz)}"

fun formatHz(freqHz: Long?): String {
  if (freqHz == null) return "Unavailable"
  if (freqHz >= 1_000_000_000L) return String.format(Locale.US, "%.2f GHz", freqHz / 1_000_000_000f)
  return String.format(Locale.US, "%.0f MHz", freqHz / 1_000_000f)
}

fun formatPowerLevel(level: Int?) = level?.let { "Level $it" } ?: "Unavailable"

fun formatPowerLevelWindow(maxPowerLevel: Int?, minPowerLevel: Int?) =
  when {
    maxPowerLevel == null && minPowerLevel == null -> "Unavailable"
    else -> "max ${formatPowerLevel(maxPowerLevel)} · min ${formatPowerLevel(minPowerLevel)}"
  }
