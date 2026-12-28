package com.example.kernelman.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kernelman.battery.AnomalyRule
import com.example.kernelman.battery.BatteryFormat
import com.example.kernelman.battery.BatteryHealthSummary
import com.example.kernelman.battery.BatteryInsights
import com.example.kernelman.battery.ClusterFreqResidency
import com.example.kernelman.battery.CycleTrends
import com.example.kernelman.battery.HealthProjection
import com.example.kernelman.battery.ProfileComparisonRow
import com.example.kernelman.battery.RepeatOffender
import com.example.kernelman.battery.WearStress
import com.example.kernelman.cpu.CpuClusters
import com.example.kernelman.ui.theme.tabular
import kotlin.math.roundToInt

private const val MAX_OFFENDERS = 6
private const val MAX_TOP_CLOCKS = 3

/** Two glanceable lines; everything else lives in the sheet it opens. */
@Composable
fun BatteryHealthStripCard(health: BatteryHealthSummary, onOpen: () -> Unit, modifier: Modifier = Modifier) {
  KernelCard(modifier = modifier, contentPadding = PaddingValues(0.dp)) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(role = Role.Button, onClickLabel = "Open battery insights", onClick = onOpen)
          .padding(16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      UsageIcon(bitmap = null, fallback = KernelIcons.Heart)
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = health.healthPct?.let { "Battery health · ${percent(it)}" } ?: "Battery insights",
          style = MaterialTheme.typography.titleMedium.tabular(),
        )
        Text(
          text = health.projection?.let { projectionHeadline(it, health.healthPct) } ?: "View health & trends",
          style = MaterialTheme.typography.bodySmall.tabular(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        imageVector = KernelIcons.ExpandMore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp).rotate(-90f),
      )
    }
  }
}

/** The body of the insights sheet. [residency] belongs to the cycle currently shown on the Battery screen. */
@Composable
fun BatteryInsightsContent(insights: BatteryInsights, residency: List<ClusterFreqResidency>, cycleName: String) {
  HealthSection(insights.health)
  CareSection(insights.health)
  insights.trends?.let { TrendsSection(it) }
  if (insights.profiles.isNotEmpty()) ProfilesSection(insights.profiles)
  if (insights.repeatOffenders.isNotEmpty()) RepeatOffendersSection(insights.repeatOffenders)
  if (residency.isNotEmpty()) ResidencySection(residency, cycleName)
}

@Composable
private fun InsightsSection(title: String, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(text = title, style = MaterialTheme.typography.titleMedium)
    content()
  }
}

@Composable
private fun HealthSection(health: BatteryHealthSummary) {
  val projection = health.projection
  val healthPct = health.healthPct
  KernelCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, border = null, verticalSpacing = 10.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = healthPct?.let(::percent) ?: "–",
        style = MaterialTheme.typography.displaySmall.tabular(),
        modifier = Modifier.weight(1f),
      )
      if (projection != null) {
        StatusPill(
          text = projection.confidence.label,
          containerColor = MaterialTheme.colorScheme.secondaryContainer,
          contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
    }
    Text(
      text =
        when {
          healthPct == null -> "This phone doesn't report its battery capacity, and there isn't enough history to measure it yet."
          projection == null -> "Too little wear or history to predict how it will age."
          else -> projectionSentence(projection, healthPct)
        },
      style = MaterialTheme.typography.bodyMedium.tabular(),
    )
    health.reportedFullMah?.let { full ->
      DetailLine("Reported by the battery", "$full mAh" + health.designMah?.let { " of $it mAh" }.orEmpty())
    }
    health.measuredFullMah?.let { measured ->
      val readings = "${health.measurementCount} ${if (health.measurementCount == 1) "reading" else "readings"}"
      DetailLine("Measured while charging and in use", "$measured mAh · $readings")
    }
    health.hardwareCycleCount?.let { DetailLine("Charge cycles so far", it.toString()) }
    projection?.wearPctPer100Cycles?.let { DetailLine("Wear per 100 cycles", "${BatteryFormat.decimal(it)}%") }
  }
}

@Composable
private fun CareSection(health: BatteryHealthSummary) {
  val care = health.care
  InsightsSection("Battery care") {
    Text(text = care.verdict, style = MaterialTheme.typography.bodyMedium)
    DetailLine("At 38°C or more, per cycle", BatteryFormat.duration(care.avgWarm38MsPerCycle))
    care.avgPeakChargingTempC?.let { peak ->
      DetailLine("Usual charging peak", BatteryFormat.temp(peak) + if (care.mainStress == WearStress.HOT_CHARGING) " · hot" else "")
    }
    care.avgPeakChargePct?.let { DetailLine("Usually charged to", percent(it)) }
    if (care.totalBypassMs > 0L) DetailLine("Time on Bypass", BatteryFormat.duration(care.totalBypassMs))
  }
}

@Composable
private fun TrendsSection(trends: CycleTrends) {
  val recent = trends.recent
  val earlier = trends.earlier
  fun line(now: String?, before: String?) = (now ?: "–") + if (before != null) " · was $before" else ""
  InsightsSection("Cycle averages") {
    Text(
      text =
        if (earlier != null) {
          "Last ${recent.cycleCount} finished cycles compared with the ${earlier.cycleCount} before"
        } else {
          "Across ${recent.cycleCount} finished cycles"
        },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    DetailLine("Time on battery", line(BatteryFormat.duration(recent.avgOnBatteryMs), earlier?.let { BatteryFormat.duration(it.avgOnBatteryMs) }))
    DetailLine("Screen on", line(BatteryFormat.duration(recent.avgScreenOnMs), earlier?.let { BatteryFormat.duration(it.avgScreenOnMs) }))
    DetailLine("Drain in use", line(recent.activePctPerHour?.let(BatteryFormat::rate), earlier?.activePctPerHour?.let(BatteryFormat::rate)))
    DetailLine("Drain on standby", line(recent.standbyPctPerHour?.let(BatteryFormat::rate), earlier?.standbyPctPerHour?.let(BatteryFormat::rate)))
    DetailLine("Deep sleep", line(recent.deepSleepPct?.let(::percent), earlier?.deepSleepPct?.let(::percent)))
    DetailLine("Battery temperature", line(recent.batteryTempC?.let(BatteryFormat::temp), earlier?.batteryTempC?.let(BatteryFormat::temp)))
  }
}

@Composable
private fun ProfilesSection(profiles: List<ProfileComparisonRow>) {
  InsightsSection(if (profiles.size > 1) "CPU profiles compared" else "CPU profile") {
    profiles.forEach { profile ->
      val figures =
        listOfNotNull(
          profile.activePctPerHour?.let { "${BatteryFormat.rate(it)} in use" },
          profile.standbyPctPerHour?.let { "${BatteryFormat.rate(it)} standby" },
          profile.batteryTempC?.let { "battery ${BatteryFormat.temp(it)}" },
          profile.cpuTempC?.let { "CPU ${BatteryFormat.temp(it)}" },
        )
      NamedRow(
        title = profile.profileName,
        trailing = cycleCount(profile.cycleCount),
        description = figures.joinToString(" · ").ifEmpty { "Still measuring" },
      )
    }
  }
}

@Composable
private fun RepeatOffendersSection(offenders: List<RepeatOffender>) {
  InsightsSection("Repeat offenders") {
    offenders.take(MAX_OFFENDERS).forEach { offender ->
      NamedRow(title = offender.name, trailing = cycleCount(offender.cycleCount), description = ruleDescription(offender.topRule))
    }
  }
}

@Composable
private fun ResidencySection(residency: List<ClusterFreqResidency>, cycleName: String) {
  val labels = CpuClusters.labels(residency.map(ClusterFreqResidency::policyName))
  InsightsSection("Processor speeds · $cycleName") {
    residency.forEach { cluster ->
      Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(text = labels[cluster.policyName].orEmpty(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
          Text(text = "${BatteryFormat.share(cluster.highBandPct)} at high speed", style = MaterialTheme.typography.labelMedium.tabular())
        }
        ProportionBar(fraction = (cluster.highBandPct / 100.0).toFloat(), color = MaterialTheme.colorScheme.primary)
        val clocks = cluster.topFrequencies.take(MAX_TOP_CLOCKS).joinToString(" · ") { "${BatteryFormat.frequency(it.freqKhz)} ${BatteryFormat.share(it.pct)}" }
        Text(text = "Mostly $clocks", style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        cluster.minPinnedPct?.takeIf { it >= 1.0 }?.let { pinned ->
          Text(
            text = "Speed floor held up in ${BatteryFormat.share(pinned)} of screen-on readings",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun NamedRow(title: String, trailing: String, description: String) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(text = trailing, style = MaterialTheme.typography.labelMedium.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(text = description, style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

private fun percent(value: Double): String = "${BatteryFormat.decimal(value, 0)}%"

private fun cycleCount(count: Int): String = if (count == 1) "1 cycle" else "$count cycles"

private fun ruleDescription(rule: AnomalyRule): String =
  when (rule) {
    AnomalyRule.BG_DRAIN -> "Drains the battery in the background"
    AnomalyRule.SLEEP_BLOCKER -> "Keeps the phone awake"
    AnomalyRule.WAKEUP_STORM -> "Wakes the phone too often"
    AnomalyRule.POCKET_HEAT -> "Warms the phone while idle"
    AnomalyRule.HOT_CHARGING -> "Charging runs hot"
    AnomalyRule.SUSTAINED_HEAT_THROTTLE -> "Heats the phone until it slows down"
    AnomalyRule.RUNAWAY_DRAIN_SPIKE -> "Gets stuck using the processor"
    AnomalyRule.BG_NETWORK_CHATTER -> "Uses a lot of background data"
    AnomalyRule.BOOST_FLOOR_PINNED -> "Holds the processor at high speed"
    AnomalyRule.SYSTEM_HAL_CHATTER -> "System daemon or HAL chatter"
  }

/** Predictions are rounded so they don't claim precision they lack. */
internal fun projectionHeadline(projection: HealthProjection, healthPct: Double?): String {
  val target = percent(projection.targetHealthPct)
  if (healthPct != null && healthPct <= projection.targetHealthPct) return "At or below $target, consider a replacement"
  return listOfNotNull(projection.remainingCycles?.let { "~${roundCycles(it)} cycles" }, projection.estimatedMonths?.let(::calendarEstimate))
    .joinToString(" or ") + " to $target"
}

private fun projectionSentence(projection: HealthProjection, healthPct: Double): String {
  val target = percent(projection.targetHealthPct)
  if (healthPct <= projection.targetHealthPct) return "At or below $target, where most makers suggest a replacement."
  val time = projection.estimatedMonths?.let(::calendarEstimate)
  val cycles = projection.remainingCycles?.let { "about ${roundCycles(it)} more full cycles" }
  return "Should reach $target in " + listOfNotNull(cycles, time).joinToString(", or ") + if (time != null) " at your current pace." else "."
}

private fun roundCycles(cycles: Double): Int = if (cycles >= 100.0) (cycles / 10.0).roundToInt() * 10 else cycles.roundToInt()

internal fun calendarEstimate(months: Double): String =
  when {
    months < 1.5 -> "~1 month"
    months < 24.0 -> "~${months.roundToInt()} months"
    months < 120.0 -> "~${(months / 12.0).roundToInt()} years"
    else -> "10+ years"
  }
