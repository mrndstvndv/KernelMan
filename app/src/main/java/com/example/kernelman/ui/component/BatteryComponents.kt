package com.example.kernelman.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kernelman.battery.AnomalyRule
import com.example.kernelman.battery.AnomalySeverity
import com.example.kernelman.battery.AppPowerUsage
import com.example.kernelman.battery.BatteryAnomaly
import com.example.kernelman.battery.BatteryCycle
import com.example.kernelman.battery.BatteryCycleEngine
import com.example.kernelman.battery.BatteryFormat
import com.example.kernelman.battery.CycleDetail
import com.example.kernelman.battery.CycleStatus
import com.example.kernelman.battery.KernelWakelockDelta
import com.example.kernelman.battery.LiveSummary
import com.example.kernelman.battery.PlugKind
import com.example.kernelman.battery.PlugSession
import com.example.kernelman.battery.TelemetrySample
import com.example.kernelman.battery.WakelockKind
import com.example.kernelman.ui.theme.OnStatusAmberContainerDark
import com.example.kernelman.ui.theme.OnStatusAmberContainerLight
import com.example.kernelman.ui.theme.OnStatusGreenContainerDark
import com.example.kernelman.ui.theme.OnStatusGreenContainerLight
import com.example.kernelman.ui.theme.StatusAmberContainerDark
import com.example.kernelman.ui.theme.StatusAmberContainerLight
import com.example.kernelman.ui.theme.StatusGreenContainerDark
import com.example.kernelman.ui.theme.StatusGreenContainerLight
import com.example.kernelman.ui.theme.tabular
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// M3 Expressive motion: spatial springs may overshoot, effects springs never do.
private const val SPATIAL_DAMPING = 0.8f
private const val SPATIAL_STIFFNESS = 380f
private const val EFFECTS_STIFFNESS = 1600f

@Immutable
data class StatusTone(val container: Color, val content: Color)

object StatusTones {
  // Follows the scheme actually in use rather than the system setting.
  private val isDark: Boolean
    @Composable get() = MaterialTheme.colorScheme.surface.luminance() < 0.5f

  val green: StatusTone
    @Composable get() =
      if (isDark) {
        StatusTone(StatusGreenContainerDark, OnStatusGreenContainerDark)
      } else {
        StatusTone(StatusGreenContainerLight, OnStatusGreenContainerLight)
      }

  val amber: StatusTone
    @Composable get() =
      if (isDark) {
        StatusTone(StatusAmberContainerDark, OnStatusAmberContainerDark)
      } else {
        StatusTone(StatusAmberContainerLight, OnStatusAmberContainerLight)
      }

  val error: StatusTone
    @Composable get() = StatusTone(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)

  val neutral: StatusTone
    @Composable get() = StatusTone(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)

  /** A saturated amber that stays visible as a thin line on a card in both themes. */
  val amberLine: Color
    @Composable get() = if (isDark) Color(0xFFFFB951) else Color(0xFFB26A00)
}

@Composable
fun AnomalySeverity.tone(): StatusTone =
  when (this) {
    AnomalySeverity.HIGH -> StatusTones.error
    AnomalySeverity.WARNING -> StatusTones.amber
    AnomalySeverity.WATCH -> StatusTones.neutral
  }

private fun clockTime(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

private fun dayLabel(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
  val day = Calendar.getInstance().apply { timeInMillis = ms }
  val reference = Calendar.getInstance().apply { timeInMillis = nowMs }
  fun sameDay() = day.get(Calendar.YEAR) == reference.get(Calendar.YEAR) && day.get(Calendar.DAY_OF_YEAR) == reference.get(Calendar.DAY_OF_YEAR)
  if (sameDay()) return "Today"
  reference.add(Calendar.DAY_OF_YEAR, -1)
  if (sameDay()) return "Yesterday"
  return SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(ms))
}

fun cycleLabel(cycle: BatteryCycle): String =
  if (cycle.status == CycleStatus.ACTIVE) "Current" else "${dayLabel(cycle.startedAtMs)} · ${BatteryFormat.duration(cycle.onBatteryMs)}"

// region Cycle selector

@Composable
fun CycleSelectorStrip(
  cycles: List<BatteryCycle>,
  shownCycleId: Long?,
  onSelect: (BatteryCycle) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    cycles.forEach { cycle ->
      val label = listOfNotNull(cycleLabel(cycle), cycle.activeProfileName).joinToString(" · ")
      TogglePill(text = label, selected = cycle.id == shownCycleId, onClick = { onSelect(cycle) })
    }
  }
}

@Composable
private fun TogglePill(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    modifier = modifier.semantics { this.selected = selected },
    shape = CircleShape,
    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium.tabular(),
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
    )
  }
}

/** Compact two-option switch used for `Battery | Heat` and `Apps | System & Processes`. */
@Composable
fun MiniSegmentedSwitch(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .padding(3.dp),
  ) {
    options.forEachIndexed { index, label ->
      val selected = index == selectedIndex
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier =
          Modifier
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab) { onSelect(index) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
      )
    }
  }
}

// endregion

// region Hero

@Composable
fun BatteryHeroCard(
  detail: CycleDetail,
  live: LiveSummary?,
  modifier: Modifier = Modifier,
) {
  val cycle = detail.cycle
  val isCurrent = cycle.status == CycleStatus.ACTIVE
  var chartMode by rememberSaveable { mutableIntStateOf(0) }

  KernelCard(
    modifier = modifier,
    shape = RoundedCornerShape(KernelTokens.HeroCornerRadius),
    contentPadding = PaddingValues(20.dp),
    verticalSpacing = 16.dp,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = BatteryFormat.duration(cycle.onBatteryMs),
          style = MaterialTheme.typography.displaySmall.tabular(),
          maxLines = 1,
          modifier = Modifier.weight(1f),
        )
        HealthPill(detail)
      }
      Text(
        text = heroSubtitle(cycle, live.takeIf { isCurrent }),
        style = MaterialTheme.typography.bodyMedium.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      cycle.activeProfileName?.let { profile ->
        Text(
          text = "$profile profile",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (chartMode == 1) HeatLegend() else BatteryLegend(detail)
      MiniSegmentedSwitch(options = listOf("Battery", "Heat"), selectedIndex = chartMode, onSelect = { chartMode = it })
    }
    CycleTimelineChart(samples = detail.samples, plugSessions = detail.plugSessions, showHeat = chartMode == 1)
  }
}

private fun heroSubtitle(cycle: BatteryCycle, live: LiveSummary?): String {
  val levels = if (cycle.startPct != null && cycle.endPct != null) "${cycle.startPct}% → ${cycle.endPct}%" else null
  if (cycle.status == CycleStatus.COMPLETED) return listOfNotNull("Completed", levels).joinToString(" · ")
  val sample = live?.sample
  val outlook =
    when {
      sample?.isBypass == true -> "Bypass active"
      sample?.isCharging == true -> "Charging" + (sample.powerMw?.let { " at ${BatteryFormat.watts(it / 1000.0)}" } ?: "")
      sample?.usbOnline == true -> "Plugged in"
      else -> BatteryCycleEngine.estimateRemainingMs(cycle, cycle.endPct)?.let { "~${BatteryFormat.duration(it)} left" }
    }
  return listOfNotNull(levels, outlook).joinToString(" · ").ifEmpty { "On battery" }
}

@Composable
private fun HealthPill(detail: CycleDetail) {
  // "Watch" items are worth listing, but they shouldn't make a healthy phone look unwell.
  val flagged = detail.anomalies.count { it.severity >= AnomalySeverity.WARNING }
  val severe = detail.anomalies.filter { it.severity == AnomalySeverity.HIGH }
  val onlyHeat = severe.all { it.ruleId == AnomalyRule.HOT_CHARGING || it.ruleId == AnomalyRule.POCKET_HEAT }
  val (text, tone) =
    when {
      severe.isNotEmpty() -> (if (onlyHeat) "Running hot" else "Heavy drain") to StatusTones.error
      flagged == 1 -> "1 needs attention" to StatusTones.amber
      flagged > 1 -> "$flagged need attention" to StatusTones.amber
      else -> "Running smoothly" to StatusTones.green
    }
  StatusPill(text = text, containerColor = tone.container, contentColor = tone.content)
}

@Composable
private fun BatteryLegend(detail: CycleDetail) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    LegendItem(color = MaterialTheme.colorScheme.primary, label = "Battery")
    if (detail.samples.any(::isWarm)) LegendItem(color = StatusTones.amberLine, label = "Warm")
  }
}

@Composable
private fun HeatLegend() {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    LegendItem(color = StatusTones.amberLine, label = "Battery")
    LegendItem(color = MaterialTheme.colorScheme.primary, label = "CPU", dashed = true)
  }
}

@Composable
private fun LegendItem(color: Color, label: String, dashed: Boolean = false) {
  Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    Canvas(modifier = Modifier.size(width = 14.dp, height = 3.dp)) {
      drawLine(
        color = color,
        start = Offset(0f, center.y),
        end = Offset(size.width, center.y),
        strokeWidth = size.height,
        cap = StrokeCap.Round,
        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())) else null,
      )
    }
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

private fun isWarm(sample: TelemetrySample): Boolean = (sample.batteryTempC ?: 0.0) >= 38.0 || (sample.cpuTempC ?: 0.0) >= 70.0

/** Scrubbable timeline. Bands show what the phone was doing; the curve shows charge or temperature. */
@Composable
fun CycleTimelineChart(
  samples: List<TelemetrySample>,
  plugSessions: List<PlugSession>,
  showHeat: Boolean,
  modifier: Modifier = Modifier,
) {
  val points = remember(samples, showHeat) { samples.filter { if (showHeat) it.batteryTempC != null || it.cpuTempC != null else it.capacityPct != null } }
  if (points.size < 2 || points.last().tsMs <= points.first().tsMs) {
    Box(
      modifier = modifier.fillMaxWidth().height(CHART_HEIGHT),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "The chart appears as readings come in",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    return
  }

  var scrubbed by remember(points) { mutableStateOf<Int?>(null) }
  val startMs = points.first().tsMs
  val spanMs = (points.last().tsMs - startMs).toFloat()

  val primary = MaterialTheme.colorScheme.primary
  val amber = StatusTones.amberLine
  val green = StatusTones.green.content
  val grid = MaterialTheme.colorScheme.outlineVariant
  val screenOnBand = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
  val pluggedBand = green.copy(alpha = 0.16f)
  val surface = MaterialTheme.colorScheme.surfaceContainerLow
  val scrubLine = MaterialTheme.colorScheme.onSurfaceVariant
  val description = remember(points, showHeat) { describeChart(points, showHeat) }

  Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    BoxWithConstraints(
      modifier =
        Modifier
          .fillMaxWidth()
          .height(CHART_HEIGHT)
          .semantics { contentDescription = description },
    ) {
      Canvas(
        modifier =
          Modifier
            .matchParentSize()
            .clip(RoundedCornerShape(KernelTokens.InnerTileCornerRadius))
            .pointerInput(points) {
              fun indexAt(x: Float): Int {
                val ts = startMs + (x / size.width).coerceIn(0f, 1f) * spanMs
                return points.indices.minBy { abs(points[it].tsMs - ts) }
              }
              // Only horizontal movement is claimed, so the page still scrolls through the chart.
              awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                scrubbed = indexAt(down.position.x)
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                if (drag != null) {
                  scrubbed = indexAt(drag.position.x)
                  horizontalDrag(drag.id) { change ->
                    scrubbed = indexAt(change.position.x)
                    change.consume()
                  }
                }
                scrubbed = null
              }
            },
      ) {
        fun x(ms: Long): Float = (ms - startMs) / spanMs * size.width

        points.zipWithNext { from, to ->
          val band = if (from.usbOnline) pluggedBand else if (from.screenOn) screenOnBand else null
          if (band != null) drawRect(color = band, topLeft = Offset(x(from.tsMs), 0f), size = Size(x(to.tsMs) - x(from.tsMs), size.height))
        }

        val pad = 6.dp.toPx()
        if (showHeat) {
          val values = points.flatMap { listOfNotNull(it.batteryTempC, it.cpuTempC) }
          val low = minOf(values.min(), 25.0) - 2.0
          val high = maxOf(values.max(), HEAT_THRESHOLD_C + 5.0) + 2.0
          fun y(celsius: Double): Float = (pad + (high - celsius) / (high - low) * (size.height - 2 * pad)).toFloat()

          drawLine(
            color = grid,
            start = Offset(0f, y(HEAT_THRESHOLD_C)),
            end = Offset(size.width, y(HEAT_THRESHOLD_C)),
            strokeWidth = 1.dp.toPx(),
          )
          drawCurve(points.mapNotNull { p -> p.cpuTempC?.let { Offset(x(p.tsMs), y(it)) } }, primary.copy(alpha = 0.7f), dashed = true)
          drawCurve(points.mapNotNull { p -> p.batteryTempC?.let { Offset(x(p.tsMs), y(it)) } }, amber)
          points.filter(TelemetrySample::isThrottling).forEach { point ->
            drawLine(
              color = amber,
              start = Offset(x(point.tsMs), size.height),
              end = Offset(x(point.tsMs), size.height - 8.dp.toPx()),
              strokeWidth = 2.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
        } else {
          fun y(pct: Int): Float = pad + (100 - pct) / 100f * (size.height - 2 * pad)
          drawLine(color = grid.copy(alpha = 0.6f), start = Offset(0f, y(50)), end = Offset(size.width, y(50)), strokeWidth = 1.dp.toPx())

          val offsets = points.map { Offset(x(it.tsMs), y(it.capacityPct ?: 0)) }
          val fill =
            smoothPath(offsets).apply {
              lineTo(offsets.last().x, size.height)
              lineTo(offsets.first().x, size.height)
              close()
            }
          drawPath(fill, Brush.verticalGradient(listOf(primary.copy(alpha = 0.22f), primary.copy(alpha = 0.02f))))
          drawCurve(offsets, primary)
          points.indices.drop(1).forEach { index ->
            if (isWarm(points[index - 1]) || isWarm(points[index])) drawCurve(listOf(offsets[index - 1], offsets[index]), amber)
          }
          plugSessions.filter { it.startedAtMs in points.first().tsMs..points.last().tsMs }.forEach { session ->
            val center = Offset(x(session.startedAtMs), y(session.startPct ?: return@forEach))
            drawCircle(color = surface, radius = 5.dp.toPx(), center = center)
            drawCircle(color = green, radius = 3.5.dp.toPx(), center = center)
          }
        }

        scrubbed?.let { index ->
          val at = x(points[index].tsMs)
          drawLine(color = scrubLine, start = Offset(at, 0f), end = Offset(at, size.height), strokeWidth = 1.5.dp.toPx())
        }
      }

      if (showHeat) {
        Text(
          text = "Line marks 40°C",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
        )
      }

      scrubbed?.let { index ->
        val point = points[index]
        val fraction = (point.tsMs - startMs) / spanMs
        ScrubPill(
          sample = point,
          modifier =
            Modifier
              .align(Alignment.TopStart)
              .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val maxX = (constraints.maxWidth - placeable.width).coerceAtLeast(0)
                val left = (fraction * constraints.maxWidth - placeable.width / 2f).roundToInt().coerceIn(0, maxX)
                layout(constraints.maxWidth, placeable.height) { placeable.place(left, 0) }
              },
        )
      }
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      listOf(points.first().tsMs, points.last().tsMs).forEach { ms ->
        Text(
          text = clockTime(ms),
          style = MaterialTheme.typography.labelSmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

private val CHART_HEIGHT = 168.dp
private const val HEAT_THRESHOLD_C = 40.0

private fun smoothPath(points: List<Offset>): Path =
  Path().apply {
    points.firstOrNull()?.let { moveTo(it.x, it.y) }
    // Control points at the midpoint keep the curve between its neighbours, so it never invents a peak.
    points.zipWithNext { from, to ->
      val middle = (from.x + to.x) / 2f
      cubicTo(middle, from.y, middle, to.y, to.x, to.y)
    }
  }

private fun DrawScope.drawCurve(points: List<Offset>, color: Color, dashed: Boolean = false) {
  if (points.size < 2) return
  drawPath(
    path = smoothPath(points),
    color = color,
    style =
      Stroke(
        width = (if (dashed) 2.dp else 2.5.dp).toPx(),
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())) else null,
      ),
  )
}

private fun describeChart(points: List<TelemetrySample>, showHeat: Boolean): String {
  val window = "from ${clockTime(points.first().tsMs)} to ${clockTime(points.last().tsMs)}"
  if (!showHeat) return "Battery level $window: ${points.first().capacityPct}% to ${points.last().capacityPct}%"
  val battery = points.mapNotNull(TelemetrySample::batteryTempC).maxOrNull()?.let { "battery peaked at ${BatteryFormat.temp(it)}" }
  val cpu = points.mapNotNull(TelemetrySample::cpuTempC).maxOrNull()?.let { "processor peaked at ${BatteryFormat.temp(it)}" }
  return "Temperature $window: ${listOfNotNull(battery, cpu).joinToString()}"
}

@Composable
private fun ScrubPill(sample: TelemetrySample, modifier: Modifier = Modifier) {
  val readings =
    listOfNotNull(
      sample.capacityPct?.let { "$it%" },
      sample.powerMw?.let { BatteryFormat.watts(abs(it) / 1000.0) },
      sample.batteryTempC?.let { "Battery ${BatteryFormat.temp(it)}" },
      sample.cpuTempC?.let { "CPU ${BatteryFormat.temp(it)}" },
    )
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
    color = MaterialTheme.colorScheme.inverseSurface,
    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
  ) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
      Text(
        text = listOfNotNull(clockTime(sample.tsMs), sample.foregroundPackage?.substringAfterLast('.')).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall.tabular(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = readings.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium.tabular(),
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

// endregion

// region Metrics

@Composable
fun BatteryMetricGrid(
  cycle: BatteryCycle,
  onOpenHeat: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val sleepPct = cycle.deepSleepPct
  val restless = sleepPct != null && sleepPct < 70.0
  val peakC = cycle.batteryTempPeakC
  val warm = peakC != null && peakC >= BatteryCycleEngine.WARM_C

  KernelCard(modifier = modifier, contentPadding = PaddingValues(8.dp), verticalSpacing = 8.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      MetricTile(
        icon = KernelIcons.BatteryOutlined,
        label = "Screen on",
        value = BatteryFormat.duration(cycle.screenOnMs),
        caption = cycle.screenOnDrainPctPerHour?.let(BatteryFormat::rate) ?: "Measuring",
        modifier = Modifier.weight(1f),
      )
      MetricTile(
        icon = KernelIcons.Pause,
        label = "Standby",
        value = BatteryFormat.duration(cycle.screenOffMs),
        caption = cycle.screenOffDrainPctPerHour?.let(BatteryFormat::rate) ?: "Measuring",
        modifier = Modifier.weight(1f),
      )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      MetricTile(
        icon = KernelIcons.Moon,
        label = "Deep sleep",
        value = sleepPct?.let { "${BatteryFormat.decimal(it, 0)}%" } ?: "–",
        caption = if (sleepPct == null) "Measuring" else if (restless) "Restless" else "Rested",
        captionTone = if (restless) StatusTones.amber else null,
        modifier = Modifier.weight(1f),
      )
      MetricTile(
        icon = KernelIcons.Thermometer,
        label = "Heat",
        value = (if (warm) peakC else cycle.batteryTempAvgC ?: peakC)?.let(BatteryFormat::temp) ?: "–",
        caption = if (peakC == null) "Measuring" else if (warm) "Peak" else "Cool",
        captionTone = if (warm) StatusTones.amber else null,
        onClick = onOpenHeat,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun MetricTile(
  icon: ImageVector,
  label: String,
  value: String,
  caption: String,
  modifier: Modifier = Modifier,
  captionTone: StatusTone? = null,
  onClick: (() -> Unit)? = null,
) {
  Column(
    modifier =
      modifier
        .clip(RoundedCornerShape(KernelTokens.InnerTileCornerRadius))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open details", onClick = onClick) else Modifier)
        .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier.weight(1f),
      )
      if (onClick != null) {
        Icon(
          imageVector = KernelIcons.ExpandMore,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(16.dp).rotate(-90f),
        )
      }
    }
    Text(text = value, style = MaterialTheme.typography.titleLarge.tabular(), maxLines = 1)
    Box(modifier = Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
      if (captionTone != null) {
        StatusPill(text = caption, containerColor = captionTone.container, contentColor = captionTone.content)
      } else {
        Text(
          text = caption,
          style = MaterialTheme.typography.bodySmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
    }
  }
}

// endregion

// region Attention & consumers

@Composable
fun NeedsAttentionCard(
  anomalies: List<BatteryAnomaly>,
  icons: Map<String, ImageBitmap>,
  onOpen: (BatteryAnomaly) -> Unit,
  modifier: Modifier = Modifier,
  onOpenSystemDoctor: (() -> Unit)? = null,
) {
  if (anomalies.isEmpty()) return
  KernelCard(modifier = modifier, contentPadding = PaddingValues(vertical = 16.dp), verticalSpacing = 4.dp) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Needs attention",
        style = MaterialTheme.typography.titleMedium,
      )
      if (onOpenSystemDoctor != null) {
        androidx.compose.material3.TextButton(
          onClick = onOpenSystemDoctor,
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
          Text(text = "System Doctor", style = MaterialTheme.typography.labelLarge)
        }
      }
    }
    anomalies.forEach { anomaly ->
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onOpen(anomaly) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        UsageIcon(bitmap = anomaly.packageName?.let(icons::get), fallback = anomalyIcon(anomaly))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = anomaly.displayName ?: anomaly.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(text = anomaly.plainSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val tone = anomaly.severity.tone()
        StatusPill(text = severityLabel(anomaly.severity), containerColor = tone.container, contentColor = tone.content)
      }
    }
  }
}

fun severityLabel(severity: AnomalySeverity): String =
  when (severity) {
    AnomalySeverity.HIGH -> "High"
    AnomalySeverity.WARNING -> "Check"
    AnomalySeverity.WATCH -> "Watch"
  }

fun anomalyIcon(anomaly: BatteryAnomaly): ImageVector =
  when (anomaly.ruleId) {
    AnomalyRule.HOT_CHARGING -> KernelIcons.Plug
    AnomalyRule.POCKET_HEAT,
    AnomalyRule.SUSTAINED_HEAT_THROTTLE,
    -> KernelIcons.Thermometer
    AnomalyRule.SLEEP_BLOCKER -> KernelIcons.Moon
    AnomalyRule.RUNAWAY_DRAIN_SPIKE -> KernelIcons.Warning
    AnomalyRule.BOOST_FLOOR_PINNED -> KernelIcons.Touch
    AnomalyRule.SYSTEM_HAL_CHATTER -> KernelIcons.Shield
    else -> KernelIcons.Chip
  }

@Composable
fun UsageIcon(bitmap: ImageBitmap?, fallback: ImageVector, modifier: Modifier = Modifier) {
  if (bitmap != null) {
    Image(bitmap = bitmap, contentDescription = null, modifier = modifier.size(36.dp))
  } else {
    Box(
      modifier = modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
      contentAlignment = Alignment.Center,
    ) {
      Icon(imageVector = fallback, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

private const val COLLAPSED_CONSUMERS = 5
private const val EXPANDED_CONSUMERS = 25

@Composable
fun TopConsumersCard(
  detail: CycleDetail,
  icons: Map<String, ImageBitmap>,
  onOpen: (AppPowerUsage) -> Unit,
  modifier: Modifier = Modifier,
) {
  var tab by rememberSaveable { mutableIntStateOf(0) }
  var expanded by rememberSaveable { mutableStateOf(false) }
  val flaggedUids = remember(detail.anomalies) { detail.anomalies.filter { it.severity >= AnomalySeverity.WARNING }.mapNotNullTo(HashSet()) { it.uid } }
  val rows =
    remember(detail.appUsage, tab) {
      if (tab == 0) {
        detail.appUsage.filter { !it.isSystem && it.processName.isEmpty() }
      } else {
        // A system UID is shown through its processes; the UID row would count the same work twice.
        val split = detail.appUsage.filter { it.isSystem && it.processName.isNotEmpty() }
        val covered = split.mapTo(HashSet(), AppPowerUsage::uid)
        (split + detail.appUsage.filter { it.isSystem && it.processName.isEmpty() && it.uid !in covered })
          .sortedWith(compareByDescending(AppPowerUsage::estimatedMah).thenByDescending(AppPowerUsage::cpuMs))
      }
    }
  val wakelocks = remember(detail.kernelWakelocks) { detail.kernelWakelocks.filter { it.kind == WakelockKind.KWL }.take(COLLAPSED_CONSUMERS) }

  KernelCard(modifier = modifier, contentPadding = PaddingValues(vertical = 16.dp), verticalSpacing = 8.dp) {
    Text(text = "Top power consumers", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
    MiniSegmentedSwitch(
      options = listOf("Apps", "System & Processes"),
      selectedIndex = tab,
      onSelect = { tab = it },
      modifier = Modifier.padding(horizontal = 16.dp),
    )
    if (rows.isEmpty()) {
      Text(
        text = if (detail.appUsage.isEmpty()) "Per-app usage needs root and a few minutes on battery." else "Nothing to show yet.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      )
    }
    val largestShare = rows.maxOfOrNull(AppPowerUsage::drainSharePct)?.takeIf { it > 0.0 } ?: 1.0
    Column {
      rows.take(if (expanded) EXPANDED_CONSUMERS else COLLAPSED_CONSUMERS).forEach { usage ->
        ConsumerRow(
          usage = usage,
          icon = usage.packageName?.takeIf { usage.processName.isEmpty() }?.let(icons::get),
          fraction = (usage.drainSharePct / largestShare).toFloat(),
          flagged = !usage.isSystem && usage.uid in flaggedUids,
          onClick = { onOpen(usage) },
        )
      }
    }
    if (tab == 1 && wakelocks.isNotEmpty()) KernelWakelockList(wakelocks)
    if (rows.size > COLLAPSED_CONSUMERS) {
      ExpandToggle(text = if (expanded) "Show less" else "Show more", expanded = expanded, onClick = { expanded = !expanded })
    }
  }
}

@Composable
private fun ConsumerRow(
  usage: AppPowerUsage,
  icon: ImageBitmap?,
  fraction: Float,
  flagged: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    UsageIcon(bitmap = icon, fallback = KernelIcons.Chip)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = usage.name,
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Text(text = BatteryFormat.share(usage.drainSharePct), style = MaterialTheme.typography.titleSmall.tabular())
      }
      ProportionBar(fraction = fraction, color = if (flagged) StatusTones.amberLine else MaterialTheme.colorScheme.primary)
      Text(
        text = "${BatteryFormat.mah(usage.estimatedMah)} · ${BatteryFormat.duration(usage.fgCpuMs)} active / ${BatteryFormat.duration(usage.bgCpuMs)} bg",
        style = MaterialTheme.typography.bodySmall.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun ProportionBar(fraction: Float, color: Color) {
  val track = MaterialTheme.colorScheme.surfaceContainerHighest
  Canvas(modifier = Modifier.fillMaxWidth().height(6.dp)) {
    val radius = size.height / 2f
    drawLine(color = track, start = Offset(radius, radius), end = Offset(size.width - radius, radius), strokeWidth = size.height, cap = StrokeCap.Round)
    val end = (size.width * fraction.coerceIn(0f, 1f)).coerceIn(size.height, size.width) - radius
    drawLine(color = color, start = Offset(radius, radius), end = Offset(end, radius), strokeWidth = size.height, cap = StrokeCap.Round)
  }
}

@Composable
private fun KernelWakelockList(wakelocks: List<KernelWakelockDelta>) {
  Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
    Text(text = "Kernel wakelocks", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    wakelocks.forEach { DetailLine(label = it.name, value = "${BatteryFormat.duration(it.durationMs)} · ${it.count}×") }
  }
}

@Composable
fun DetailLine(label: String, value: String, modifier: Modifier = Modifier) {
  Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    Text(text = value, style = MaterialTheme.typography.bodySmall.tabular(), fontWeight = FontWeight.Medium)
  }
}

@Composable
private fun ExpandToggle(text: String, expanded: Boolean, onClick: () -> Unit) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp)
        .padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text = text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    ExpandArrow(expanded = expanded, tint = MaterialTheme.colorScheme.primary)
  }
}

@Composable
fun ExpandArrow(expanded: Boolean, tint: Color) {
  val rotation by animateFloatAsState(
    targetValue = if (expanded) 180f else 0f,
    animationSpec = spring(dampingRatio = SPATIAL_DAMPING, stiffness = SPATIAL_STIFFNESS),
    label = "expandArrow",
  )
  Icon(imageVector = KernelIcons.ExpandMore, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp).rotate(rotation))
}

@Composable
fun ExpandableContent(expanded: Boolean, content: @Composable () -> Unit) {
  AnimatedVisibility(
    visible = expanded,
    enter =
      expandVertically(spring(dampingRatio = SPATIAL_DAMPING, stiffness = SPATIAL_STIFFNESS)) +
        fadeIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = EFFECTS_STIFFNESS)),
    exit =
      shrinkVertically(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = SPATIAL_STIFFNESS)) +
        fadeOut(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = EFFECTS_STIFFNESS)),
  ) {
    content()
  }
}

// endregion

// region Plug sessions

@Composable
fun PlugSessionsCard(sessions: List<PlugSession>, modifier: Modifier = Modifier) {
  if (sessions.isEmpty()) return
  var expanded by rememberSaveable { mutableStateOf(false) }
  KernelCard(modifier = modifier, contentPadding = PaddingValues(0.dp), verticalSpacing = 0.dp) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Show every plug-in") { expanded = !expanded }
          .padding(16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      UsageIcon(bitmap = null, fallback = KernelIcons.Plug)
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = "Plug-ins & charges", style = MaterialTheme.typography.titleMedium)
        Text(
          text = plugSummary(sessions),
          style = MaterialTheme.typography.bodySmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      ExpandArrow(expanded = expanded, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    ExpandableContent(expanded) {
      Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        sessions.asReversed().forEach { session ->
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          PlugSessionRow(session)
        }
      }
    }
  }
}

/** Sessions that follow each other without a gap belong to one physical plug-in. */
internal fun countPlugIns(sessions: List<PlugSession>): Int =
  if (sessions.isEmpty()) 0 else 1 + sessions.zipWithNext().count { (previous, next) -> previous.endedAtMs != next.startedAtMs }

internal fun plugSummary(sessions: List<PlugSession>): String {
  if (sessions.size == 1 && sessions.first().kind == PlugKind.CHARGE) {
    val session = sessions.first()
    val levels = if (session.startPct != null && session.endPct != null) "${session.startPct}% → ${session.endPct}%" else "Charge"
    val time = session.endedAtMs?.let { " in ${BatteryFormat.duration(it - session.startedAtMs)}" } ?: " so far"
    val peak = session.peakBatteryTempC?.let { " · peak ${BatteryFormat.temp(it)}" }.orEmpty()
    return "Last charge: $levels$time$peak"
  }
  val plugIns = countPlugIns(sessions)
  val charges = sessions.filter { it.kind == PlugKind.CHARGE }
  val topUps = sessions.filter { it.kind == PlugKind.TOP_UP }
  val bypasses = sessions.filter { it.kind == PlugKind.BYPASS && it.endedAtMs != null }
  fun gain(items: List<PlugSession>) = items.sumOf { it.deltaPct ?: 0 }.let { if (it > 0) " (+$it%)" else "" }
  return listOfNotNull(
    if (plugIns == 1) "1 plug-in" else "$plugIns plug-ins",
    if (charges.isNotEmpty()) "${charges.size} ${if (charges.size == 1) "charge" else "charges"}${gain(charges)}" else null,
    if (topUps.isNotEmpty()) "${topUps.size} ${if (topUps.size == 1) "top-up" else "top-ups"}${gain(topUps)}" else null,
    if (bypasses.isNotEmpty()) "${bypasses.size} bypass (${BatteryFormat.duration(bypasses.sumOf { (it.endedAtMs ?: 0L) - it.startedAtMs })})" else null,
  ).joinToString(" · ")
}

@Composable
private fun PlugSessionRow(session: PlugSession) {
  val tone =
    when (session.kind) {
      PlugKind.CHARGE -> StatusTones.green
      PlugKind.BYPASS -> StatusTone(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
      PlugKind.TOP_UP -> StatusTones.neutral
    }
  val details =
    listOfNotNull(
      session.chargerType,
      session.avgWatts?.let { "avg ${BatteryFormat.watts(it)}" },
      session.peakWatts?.let { "peak ${BatteryFormat.watts(it)}" },
      session.peakBatteryTempC?.let { "battery ${BatteryFormat.temp(it)}" },
      session.peakCpuTempC?.let { "CPU ${BatteryFormat.temp(it)}" },
    )
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      StatusPill(text = session.kind.label, containerColor = tone.container, contentColor = tone.content)
      Text(
        text = "${session.startPct ?: "–"}% → ${session.endPct ?: "–"}%",
        style = MaterialTheme.typography.titleSmall.tabular(),
        modifier = Modifier.weight(1f),
      )
      Text(
        text = session.endedAtMs?.let { BatteryFormat.duration(it - session.startedAtMs) } ?: "Now",
        style = MaterialTheme.typography.labelMedium.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Text(
      text = "${dayLabel(session.startedAtMs)}, ${clockTime(session.startedAtMs)} – ${session.endedAtMs?.let(::clockTime) ?: "still plugged in"}",
      style = MaterialTheme.typography.bodySmall.tabular(),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (details.isNotEmpty()) {
      Text(text = details.joinToString(" · "), style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

// endregion
