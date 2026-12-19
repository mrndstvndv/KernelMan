package com.example.kernelman.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kernelman.thermal.BatteryLiveStat
import com.example.kernelman.thermal.CoolingState
import com.example.kernelman.thermal.CpuClusterStat
import com.example.kernelman.thermal.DefaultOverlayItems
import com.example.kernelman.thermal.DefaultOverlayTextSizeSp
import com.example.kernelman.thermal.GpuLiveStat
import com.example.kernelman.thermal.MaxOverlayTextSizeSp
import com.example.kernelman.thermal.MemoryLiveStat
import com.example.kernelman.thermal.MinOverlayTextSizeSp
import com.example.kernelman.thermal.OverlayMetricItem
import com.example.kernelman.thermal.ThermalCategory
import com.example.kernelman.thermal.ThermalClassifier
import com.example.kernelman.thermal.ThermalSensor
import com.example.kernelman.thermal.ThermalSeverity
import com.example.kernelman.thermal.ThermalSummaryItem
import com.example.kernelman.thermal.ZramLiveStat
import com.example.kernelman.ui.theme.tabular
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SparklineChart(
  values: List<Float>,
  lineColor: Color,
  modifier: Modifier = Modifier,
  minRange: Float? = null,
  maxRange: Float? = null,
) {
  val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
  val strokePath = remember { Path() }
  val fillPath = remember { Path() }
  val fillColors = remember(lineColor) { listOf(lineColor.copy(alpha = 0.24f), lineColor.copy(alpha = 0.01f)) }

  Canvas(
    modifier =
      modifier
        .fillMaxWidth()
        .height(38.dp),
  ) {
    drawLine(
      color = trackColor,
      start = Offset(0f, size.height - 1f),
      end = Offset(size.width, size.height - 1f),
      strokeWidth = 1.dp.toPx(),
    )

    if (values.isEmpty()) return@Canvas

    val rawMin = values.minOrNull() ?: 0f
    val rawMax = values.maxOrNull() ?: 0f
    val low = minRange ?: rawMin
    val high = maxRange ?: rawMax
    val span = (high - low).takeIf { it > 0.5f } ?: 1f
    val padLow = if (minRange != null) low else low - span * 0.1f
    val padHigh = if (maxRange != null) high else high + span * 0.1f
    val effectiveSpan = (padHigh - padLow).coerceAtLeast(1f)

    if (values.size == 1) {
      val normY = ((values.first() - padLow) / effectiveSpan).coerceIn(0f, 1f)
      val y = size.height - (normY * (size.height - 4.dp.toPx())) - 2.dp.toPx()
      drawCircle(color = lineColor, radius = 3.dp.toPx(), center = Offset(size.width / 2f, y))
      return@Canvas
    }

    val stepX = size.width / (values.size - 1).toFloat()
    strokePath.reset()
    fillPath.reset()

    values.forEachIndexed { index, value ->
      val x = index * stepX
      val normY = ((value - padLow) / effectiveSpan).coerceIn(0f, 1f)
      val y = size.height - (normY * (size.height - 4.dp.toPx())) - 2.dp.toPx()
      if (index == 0) {
        strokePath.moveTo(x, y)
        fillPath.moveTo(x, size.height)
        fillPath.lineTo(x, y)
      } else {
        strokePath.lineTo(x, y)
        fillPath.lineTo(x, y)
      }
    }

    fillPath.lineTo((values.size - 1) * stepX, size.height)
    fillPath.close()

    drawPath(
      path = fillPath,
      brush =
        Brush.verticalGradient(
          colors = fillColors,
          startY = 0f,
          endY = size.height,
        ),
    )

    drawPath(
      path = strokePath,
      color = lineColor,
      style =
        Stroke(
          width = 2.dp.toPx(),
          cap = StrokeCap.Round,
          join = StrokeJoin.Round,
        ),
    )
  }
}

@Composable
fun TemperaturePill(
  celsius: Double,
  severity: ThermalSeverity,
  useFahrenheit: Boolean,
  modifier: Modifier = Modifier,
) {
  val (containerColor, contentColor) =
    when (severity) {
      ThermalSeverity.NORMAL ->
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
      ThermalSeverity.WARM ->
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
      ThermalSeverity.HOT ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }

  StatusPill(
    text = ThermalClassifier.formatTemperature(celsius, useFahrenheit),
    containerColor = containerColor,
    contentColor = contentColor,
    modifier = modifier,
  )
}

@Composable
fun CpuLiveCard(
  cpuUsagePercent: Float?,
  clusters: List<CpuClusterStat>,
  cpuSummary: ThermalSummaryItem?,
  usageSparkline: List<Float>,
  useFahrenheit: Boolean,
  modifier: Modifier = Modifier,
) {
  KernelCard(modifier = modifier, verticalSpacing = 10.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "CPU",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = cpuUsagePercent?.let { String.format(Locale.US, "%.1f%% load", it) } ?: "Sampling…",
          style = MaterialTheme.typography.headlineSmall.tabular(),
          fontWeight = FontWeight.SemiBold,
        )
      }
      cpuSummary?.let { summary ->
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
          TemperaturePill(
            celsius = summary.celsius,
            severity = ThermalClassifier.severityFor(summary.celsius, ThermalCategory.CPU),
            useFahrenheit = useFahrenheit,
          )
          Text(
            text =
              buildString {
                append(summary.sensorName)
                summary.averageCelsius?.let { avg ->
                  append(" · avg ")
                  append(ThermalClassifier.formatTemperature(avg, useFahrenheit))
                }
              },
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    SparklineChart(
      values = usageSparkline,
      lineColor = MaterialTheme.colorScheme.primary,
      minRange = 0f,
      maxRange = 100f,
    )

    if (clusters.isNotEmpty()) {
      Surface(
        shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          clusters.forEach { cluster ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text =
                  buildString {
                    append(cluster.policyName)
                    cluster.governor?.let { append(" · $it") }
                  },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = formatKhz(cluster.curFreqKhz),
                style = MaterialTheme.typography.bodyMedium.tabular(),
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun GpuLiveCard(
  gpu: GpuLiveStat?,
  gpuSummary: ThermalSummaryItem?,
  loadSparkline: List<Float>,
  tempSparkline: List<Float>,
  useFahrenheit: Boolean,
  modifier: Modifier = Modifier,
) {
  KernelCard(modifier = modifier, verticalSpacing = 10.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "GPU",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val freqText =
          when {
            gpu?.curFreqMhz != null && gpu.maxFreqMhz != null ->
              String.format(Locale.US, "%.0f / %.0f MHz", gpu.curFreqMhz, gpu.maxFreqMhz)
            gpu?.curFreqMhz != null -> String.format(Locale.US, "%.0f MHz", gpu.curFreqMhz)
            else -> "Unavailable"
          }
        Text(
          text =
            buildString {
              append(freqText)
              gpu?.busyPercent?.let { busy ->
                append(String.format(Locale.US, " · %.0f%%", busy))
              }
            },
          style = MaterialTheme.typography.titleLarge.tabular(),
          fontWeight = FontWeight.SemiBold,
        )
      }
      gpuSummary?.let { summary ->
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
          TemperaturePill(
            celsius = summary.celsius,
            severity = ThermalClassifier.severityFor(summary.celsius, ThermalCategory.GPU),
            useFahrenheit = useFahrenheit,
          )
          Text(
            text = summary.sensorName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    val hasLoadSeries = loadSparkline.isNotEmpty()
    SparklineChart(
      values = if (hasLoadSeries) loadSparkline else tempSparkline,
      lineColor = MaterialTheme.colorScheme.secondary,
      minRange = if (hasLoadSeries) 0f else null,
      maxRange = if (hasLoadSeries) 100f else null,
    )
  }
}

@Composable
fun MemoryZramLiveCard(
  memory: MemoryLiveStat?,
  zram: ZramLiveStat?,
  ramSparkline: List<Float>,
  modifier: Modifier = Modifier,
) {
  KernelCard(modifier = modifier, verticalSpacing = 10.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Memory & ZRAM",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text =
            if (memory != null) {
              "${formatKbAsGb(memory.usedKb)} / ${formatKbAsGb(memory.totalKb)}"
            } else {
              "Unavailable"
            },
          style = MaterialTheme.typography.titleLarge.tabular(),
          fontWeight = FontWeight.SemiBold,
        )
      }
      memory?.usedPercent?.let { percent ->
        StatusPill(
          text = String.format(Locale.US, "%.0f%%", percent),
          containerColor = MaterialTheme.colorScheme.secondaryContainer,
          contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
    }

    SparklineChart(
      values = ramSparkline,
      lineColor = MaterialTheme.colorScheme.tertiary,
      minRange = 0f,
      maxRange = 100f,
    )

    val zramRatio = zram?.compressionRatio
    val hasSwapOrZram = (memory != null && memory.swapTotalKb > 0L) || zram != null
    if (hasSwapOrZram) {
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val swapText =
          if (zram != null) {
            "ZRAM ${formatBytesAsMb(zram.origDataSizeBytes)} → ${formatBytesAsMb(zram.comprDataSizeBytes)}"
          } else if (memory != null) {
            "Swap ${formatKbAsGb(memory.swapUsedKb)} / ${formatKbAsGb(memory.swapTotalKb)}"
          } else {
            "ZRAM inactive"
          }
        Text(
          text = swapText,
          style = MaterialTheme.typography.bodySmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        zramRatio?.let { ratio ->
          Text(
            text = String.format(Locale.US, "%.1f×", ratio),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
fun BatteryBoardLiveCard(
  battery: BatteryLiveStat?,
  batterySummary: ThermalSummaryItem?,
  skinBoardSummary: ThermalSummaryItem?,
  batteryTempSparkline: List<Float>,
  useFahrenheit: Boolean,
  modifier: Modifier = Modifier,
) {
  KernelCard(modifier = modifier, verticalSpacing = 10.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Battery & Board",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val headline =
          buildString {
            battery?.capacityPercent?.let { append("$it%") } ?: append("—")
            battery?.status?.let { append(" · $it") }
          }
        Text(
          text = headline,
          style = MaterialTheme.typography.titleLarge.tabular(),
          fontWeight = FontWeight.SemiBold,
        )
        battery?.powerWatts?.let { watts ->
          val sign = if (watts > 0.05) "+" else if (watts < -0.05) "-" else ""
          val voltPart = battery.voltageVolts?.let { String.format(Locale.US, " (%.2f V)", it) } ?: ""
          Text(
            text = String.format(Locale.US, "%s%.1f W%s", sign, abs(watts), voltPart),
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val effectiveBatteryTemp = batterySummary?.celsius ?: battery?.tempCelsius
        effectiveBatteryTemp?.let { temp ->
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = "Batt",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TemperaturePill(
              celsius = temp,
              severity = ThermalClassifier.severityFor(temp, ThermalCategory.BATTERY),
              useFahrenheit = useFahrenheit,
            )
          }
        }
        skinBoardSummary?.let { board ->
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = board.sensorName,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TemperaturePill(
              celsius = board.celsius,
              severity = ThermalClassifier.severityFor(board.celsius, ThermalCategory.SKIN_BOARD),
              useFahrenheit = useFahrenheit,
            )
          }
        }
      }
    }

    SparklineChart(
      values = batteryTempSparkline,
      lineColor = MaterialTheme.colorScheme.primary,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActiveThrottlingCard(
  devices: List<CoolingState>,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(true) }

  KernelCard(
    modifier = modifier,
    verticalSpacing = 0.dp,
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable { expanded = !expanded },
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = "Thermal Throttling",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        StatusPill(
          text = "${devices.size}",
          containerColor = MaterialTheme.colorScheme.secondaryContainer,
          contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
      Icon(
        imageVector = if (expanded) KernelIcons.ExpandLess else KernelIcons.ExpandMore,
        contentDescription = if (expanded) "Collapse" else "Expand",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
    }

    AnimatedVisibility(
      visible = expanded,
      enter =
        expandVertically(
          animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f),
        ) + fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
      exit =
        shrinkVertically(
          animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f),
        ) + fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
    ) {
      FlowRow(
        modifier = Modifier.padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        devices.forEach { device ->
          Surface(
            shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = device.type,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = "${device.curState}/${device.maxState}",
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun ThermalSensorRow(
  sensor: ThermalSensor,
  useFahrenheit: Boolean,
  modifier: Modifier = Modifier,
  shape: Shape = RoundedCornerShape(KernelTokens.CardCornerRadius),
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier.weight(1f).padding(end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = sensor.name,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text =
            buildString {
              append(sensor.id)
              append(" · ")
              append(sensor.category.label)
              if (sensor.isPseudoSensor) append(" · raw")
              else if (sensor.isInactive) append(" · inactive")
            },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      val celsius = sensor.celsius
      if (sensor.isPseudoSensor || celsius == null) {
        StatusPill(
          text = "raw ${sensor.rawValue}",
          containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else if (sensor.isInactive) {
        StatusPill(
          text = ThermalClassifier.formatTemperature(celsius, useFahrenheit),
          containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        TemperaturePill(
          celsius = celsius,
          severity = ThermalClassifier.severityFor(celsius, sensor.category),
          useFahrenheit = useFahrenheit,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OverlayControlCard(
  isRunning: Boolean,
  selectedItems: List<OverlayMetricItem>,
  textSizeSp: Float,
  onToggle: (Boolean) -> Unit,
  onToggleItem: (OverlayMetricItem) -> Unit,
  onTextSizeChanged: (Float) -> Unit,
  onResetItems: () -> Unit,
  onAddQuickSettingsTile: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  var customizeExpanded by remember { mutableStateOf(false) }

  val containerColor =
    if (isRunning) {
      MaterialTheme.colorScheme.secondaryContainer
    } else {
      MaterialTheme.colorScheme.surfaceContainerLow
    }
  val contentColor =
    if (isRunning) {
      MaterialTheme.colorScheme.onSecondaryContainer
    } else {
      MaterialTheme.colorScheme.onSurface
    }
  val border =
    if (isRunning) {
      null
    } else {
      BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }

  KernelCard(
    modifier = modifier,
    containerColor = containerColor,
    contentColor = contentColor,
    shape = RoundedCornerShape(KernelTokens.HeroCornerRadius),
    border = border,
    contentPadding = PaddingValues(16.dp),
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
            if (isRunning) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.surfaceContainerHigh
            },
          contentColor =
            if (isRunning) {
              MaterialTheme.colorScheme.onPrimary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = KernelIcons.Overlay,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Floating Overlay",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text =
              if (isRunning) {
                "Running · Drag pill to reposition"
              } else {
                "Pin live stats over games & apps"
              },
            style = MaterialTheme.typography.bodySmall,
            color = contentColor.copy(alpha = 0.78f),
          )
        }
      }

      Switch(
        checked = isRunning,
        onCheckedChange = onToggle,
      )
    }

    Spacer(modifier = Modifier.height(10.dp))
    HorizontalDivider(color = contentColor.copy(alpha = 0.12f))
    Spacer(modifier = Modifier.height(8.dp))

    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier =
          Modifier
            .clickable { customizeExpanded = !customizeExpanded }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = "Customize · ${selectedItems.size} items · ${textSizeSp.roundToInt()} sp",
          style = MaterialTheme.typography.labelLarge.tabular(),
          color = if (isRunning) contentColor else MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.SemiBold,
        )
        Icon(
          imageVector = if (customizeExpanded) KernelIcons.ExpandLess else KernelIcons.ExpandMore,
          contentDescription = null,
          tint = if (isRunning) contentColor else MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val showReset = customizeExpanded && (selectedItems != DefaultOverlayItems || textSizeSp != DefaultOverlayTextSizeSp)
        AnimatedVisibility(
          visible = showReset,
          enter = fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
          exit = fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
        ) {
          Surface(
            onClick = onResetItems,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
          ) {
            Text(
              text = "Reset",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            )
          }
        }
        if (onAddQuickSettingsTile != null) {
          FilledTonalIconButton(
            onClick = onAddQuickSettingsTile,
            modifier = Modifier.size(34.dp),
          ) {
            Icon(
              imageVector = KernelIcons.QuickTile,
              contentDescription = "Add Quick Settings tile",
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    AnimatedVisibility(
      visible = customizeExpanded,
      enter =
        expandVertically(
          animationSpec = spring(dampingRatio = 0.9f, stiffness = 450f),
        ) + fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
      exit =
        shrinkVertically(
          animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f),
        ) + fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1600f)),
    ) {
      Column(
        modifier = Modifier.padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          OverlayMetricItem.entries.forEach { item ->
            val selected = item in selectedItems
            FilterChip(
              selected = selected,
              onClick = { onToggleItem(item) },
              label = { Text(text = item.displayLabel) },
            )
          }
        }

        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Overlay text size",
              style = MaterialTheme.typography.labelMedium,
              color = contentColor.copy(alpha = 0.8f),
            )
            Text(
              text = "${textSizeSp.roundToInt()} sp",
              style = MaterialTheme.typography.labelMedium.tabular(),
              fontWeight = FontWeight.SemiBold,
            )
          }
          Slider(
            value = textSizeSp,
            onValueChange = { raw ->
              val snapped = raw.roundToInt().toFloat()
              if (snapped != textSizeSp) {
                onTextSizeChanged(snapped)
              }
            },
            valueRange = MinOverlayTextSizeSp..MaxOverlayTextSizeSp,
            steps = (MaxOverlayTextSizeSp - MinOverlayTextSizeSp).toInt() - 1,
          )
        }
      }
    }
  }
}

private fun formatKbAsGb(kb: Long): String =
  String.format(Locale.US, "%.2f GB", kb.toDouble() / (1024.0 * 1024.0))

private fun formatBytesAsMb(bytes: Long): String =
  String.format(Locale.US, "%.0f MB", bytes.toDouble() / (1024.0 * 1024.0))
