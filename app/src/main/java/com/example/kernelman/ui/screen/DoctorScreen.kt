package com.example.kernelman.ui.screen

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kernelman.doctor.ActiveSensorsReport
import com.example.kernelman.doctor.DisplayHealthReport
import com.example.kernelman.doctor.DoctorBootApplyResult
import com.example.kernelman.doctor.DoctorBootApplyStatus
import com.example.kernelman.doctor.DoctorScanSnapshot
import com.example.kernelman.doctor.DoctorSeverity
import com.example.kernelman.doctor.LogcatChatterReport
import com.example.kernelman.doctor.MitigationLiveStatus
import com.example.kernelman.doctor.MitigationVerification
import com.example.kernelman.doctor.VendorServiceState
import com.example.kernelman.ui.component.KernelCard
import com.example.kernelman.ui.component.KernelIcons
import com.example.kernelman.ui.component.KernelTokens
import com.example.kernelman.ui.component.SectionLabel
import com.example.kernelman.ui.component.StatusPill
import com.example.kernelman.ui.component.StatusTone
import com.example.kernelman.ui.component.StatusTones
import com.example.kernelman.ui.theme.tabular
import java.util.Locale

@Composable
fun DoctorScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: DoctorViewModel = viewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  DoctorScreen(
    state = state,
    onBack = onBack,
    onRunScan = viewModel::runDiagnosticScan,
    onRefreshMitigations = viewModel::refreshMitigations,
    onToggleMitigation = viewModel::toggleMitigation,
    onApplyOnBootChanged = viewModel::setApplyOnBoot,
    onSnackbarShown = viewModel::consumeSnackbar,
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DoctorScreen(
  state: DoctorUiState,
  onBack: () -> Unit,
  onRunScan: () -> Unit,
  onRefreshMitigations: () -> Unit,
  onToggleMitigation: (String) -> Unit,
  onApplyOnBootChanged: (String, Boolean) -> Unit,
  onSnackbarShown: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

  LaunchedEffect(state.snackbarMessage) {
    val message = state.snackbarMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(message)
    onSnackbarShown()
  }

  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = "System Doctor",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
          )
        },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(imageVector = KernelIcons.ArrowBack, contentDescription = "Back")
          }
        },
        actions = {
          IconButton(
            onClick = onRefreshMitigations,
            enabled = !state.isScanning && state.togglingMitigationId == null,
          ) {
            Icon(imageVector = KernelIcons.Refresh, contentDescription = "Refresh services")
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
    containerColor = MaterialTheme.colorScheme.surface,
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentPadding =
        PaddingValues(
          start = KernelTokens.ScreenHorizontalPadding,
          end = KernelTokens.ScreenHorizontalPadding,
          top = 8.dp,
          bottom = 32.dp,
        ),
      verticalArrangement = Arrangement.spacedBy(KernelTokens.CardGap),
    ) {
      item(key = "hero_scan") {
        DoctorHeroScanCard(
          scan = state.scan,
          isScanning = state.isScanning,
          errorMessage = state.errorMessage,
          onRunScan = onRunScan,
        )
      }

      state.scan?.let { scan ->
        item(key = "diag_label") {
          SectionLabel(title = "Diagnostics")
        }
        item(key = "logcat_card") {
          LogcatChatterCard(report = scan.logcat)
        }
        item(key = "display_card") {
          DisplayHealthCard(report = scan.display)
        }
        item(key = "sensors_card") {
          ActiveSensorsCard(report = scan.sensors)
        }
      }

      item(key = "mitigations_label") {
        SectionLabel(
          title = "Vendor Service Mitigations",
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      if (state.isLoadingMitigations && state.mitigations.isEmpty()) {
        item(key = "mitigations_loading") {
          KernelCard(verticalSpacing = 8.dp) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
              Text(
                text = "Checking known vendor services…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else if (state.mitigations.isEmpty()) {
        item(key = "mitigations_empty") {
          KernelCard(verticalSpacing = 4.dp) {
            Text(
              text = "No known vendor daemon mitigations detected on this device.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Mitigations appear automatically only when the corresponding init service exists.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      } else {
        items(items = state.mitigations, key = { it.mitigation.id }) { status ->
          MitigationCard(
            status = status,
            isToggling = state.togglingMitigationId == status.mitigation.id,
            isVerifying = state.verifyingMitigationId == status.mitigation.id,
            controlsEnabled = state.togglingMitigationId == null && state.verifyingMitigationId == null && !state.isScanning,
            onToggle = { onToggleMitigation(status.mitigation.id) },
            onApplyOnBootChanged = { enabled -> onApplyOnBootChanged(status.mitigation.id, enabled) },
          )
        }
      }

      if (state.bootApplyStatus.lastResult != null) {
        item(key = "doctor_boot_status") {
          DoctorBootStatusCard(status = state.bootApplyStatus)
        }
      }
    }
  }
}

@Composable
private fun DoctorHeroScanCard(
  scan: DoctorScanSnapshot?,
  isScanning: Boolean,
  errorMessage: String?,
  onRunScan: () -> Unit,
) {
  val overallSeverity = scan?.overallSeverity
  val tone = overallSeverity?.toTone() ?: StatusTones.neutral
  val pillText =
    when {
      isScanning -> "Scanning…"
      overallSeverity == DoctorSeverity.HIGH -> "Issues found"
      overallSeverity == DoctorSeverity.WATCH -> "Worth checking"
      overallSeverity == DoctorSeverity.OK -> "Looks healthy"
      else -> "On-demand"
    }
  val summary =
    when {
      isScanning -> "Keep screen still — sampling SurfaceFlinger & composer CPU for 2 seconds, then inspecting logcat and active sensors…"
      scan != null -> "Last scanned ${formatRelativeTime(scan.scannedAtMs)}. Diagnostics only run when you tap Scan."
      else -> "Inspect logcat chatter, compositor CPU, Cat::High 120 Hz layers, and stuck ambient light sensors. Nothing is stopped automatically."
    }

  KernelCard(shape = RoundedCornerShape(KernelTokens.HeroCornerRadius), verticalSpacing = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f).padding(end = 8.dp),
      ) {
        Icon(
          imageVector = KernelIcons.Shield,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(22.dp),
        )
        Text(
          text = "HAL & Daemon Diagnostics",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
      StatusPill(text = pillText, containerColor = tone.container, contentColor = tone.content)
    }

    Text(
      text = summary,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (errorMessage != null) {
      Surface(
        shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
      ) {
        Text(
          text = errorMessage,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
      }
    }

    Button(
      onClick = onRunScan,
      enabled = !isScanning,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text =
          when {
            isScanning -> "Sampling compositor & scanning…"
            scan == null -> "Run Diagnostic Scan"
            else -> "Run Scan Again"
          },
      )
    }
  }
}

@Composable
private fun LogcatChatterCard(report: LogcatChatterReport) {
  val tone = report.severity.toTone()
  KernelCard(verticalSpacing = 10.dp) {
    CardHeader(
      title = "Logcat Chatter",
      badgeText = report.severity.toLabel(),
      tone = tone,
    )

    Surface(
      shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
      Text(
        text = "Note: logd writes to an in-memory RAM ring buffer (no UFS/flash wear), but high chatter wastes CPU and battery.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      )
    }

    val rateText =
      report.recentLinesPerSecond?.let { lps ->
        String.format(Locale.US, "%.1f lines/s (%d lines over %.1fs)", lps, report.recentLineCount, report.recentSpanSeconds ?: 0.0)
      } ?: "${report.recentLineCount} recent lines sampled"
    Text(
      text = rateText,
      style = MaterialTheme.typography.bodyMedium.tabular(),
      fontWeight = FontWeight.Medium,
    )

    if (report.detectedSpamPatterns.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        report.detectedSpamPatterns.forEach { pattern ->
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = KernelIcons.Warning,
              contentDescription = null,
              tint = StatusTones.amberLine,
              modifier = Modifier.size(16.dp),
            )
            Text(text = pattern, style = MaterialTheme.typography.bodySmall)
          }
        }
      }
    }

    if (report.chattiestEntries.isNotEmpty()) {
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      Text(
        text = "Chattiest UIDs / processes",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      report.chattiestEntries.take(5).forEach { entry ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
          ) {
            Text(
              text = entry.processName,
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = formatChatterIdentity(entry.uid),
              style = MaterialTheme.typography.labelSmall.tabular(),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          val prunedSuffix = if (entry.prunedCount > 0L) " · ${entry.prunedCount} pruned" else ""
          Text(
            text = formatBytes(entry.sizeBytes) + prunedSuffix,
            style = MaterialTheme.typography.bodySmall.tabular(),
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }

    if (report.topRecentTags.isNotEmpty()) {
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      Text(
        text = "Top recent tags",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      report.topRecentTags.take(5).forEach { tagEntry ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = tagEntry.tag,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
          )
          Text(
            text = "${tagEntry.count} lines",
            style = MaterialTheme.typography.bodySmall.tabular(),
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
private fun DisplayHealthCard(report: DisplayHealthReport) {
  val tone = report.severity.toTone()
  KernelCard(verticalSpacing = 10.dp) {
    CardHeader(
      title = "Display & Compositor Health",
      badgeText = report.severity.toLabel(),
      tone = tone,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      MetricTile(
        label = "surfaceflinger",
        value = report.surfaceFlingerCpuPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
        modifier = Modifier.weight(1f),
      )
      MetricTile(
        label = report.composerProcessName?.substringAfterLast('.') ?: "display.composer",
        value = report.composerCpuPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
        modifier = Modifier.weight(1f),
      )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

    if (report.highRateLayers.isEmpty()) {
      Text(
        text = "No Cat::High layers locking high refresh rate.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Text(
        text = "High refresh-rate layers (${report.highRateLayers.size})",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      report.highRateLayers.take(6).forEach { layer ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = layer.name,
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            layer.frameRect?.let { rect ->
              Text(
                text = rect,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          StatusPill(
            text = layer.vote,
            containerColor = StatusTones.amber.container,
            contentColor = StatusTones.amber.content,
          )
        }
      }
    }
  }
}

@Composable
private fun ActiveSensorsCard(report: ActiveSensorsReport) {
  val tone = report.severity.toTone()
  KernelCard(verticalSpacing = 10.dp) {
    CardHeader(
      title = "Active Sensor Listeners",
      badgeText = report.severity.toLabel(),
      tone = tone,
    )

    if (report.connections.isEmpty()) {
      Text(
        text = "No active sensor listeners reported.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      report.connections.take(8).forEach { conn ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
              text = conn.sensorName,
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            val rateSuffix = conn.requestedRateHz?.let { String.format(Locale.US, " · %.1f Hz", it) }.orEmpty()
            Text(
              text = conn.packageName + rateSuffix,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (conn.isAmbientLight) {
            StatusPill(
              text = "ALS",
              containerColor = tone.container,
              contentColor = tone.content,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MitigationCard(
  status: MitigationLiveStatus,
  isToggling: Boolean,
  isVerifying: Boolean,
  controlsEnabled: Boolean,
  onToggle: () -> Unit,
  onApplyOnBootChanged: (Boolean) -> Unit,
) {
  val mitigation = status.mitigation
  val isRunning = status.state.isRunning
  val stateTone =
    when (status.state) {
      VendorServiceState.RUNNING, VendorServiceState.RESTARTING ->
        if (status.triggeredByScan) StatusTones.error else StatusTones.amber
      VendorServiceState.STOPPED -> StatusTones.green
      VendorServiceState.ABSENT, VendorServiceState.UNKNOWN -> StatusTones.neutral
    }

  KernelCard(verticalSpacing = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = mitigation.title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = mitigation.serviceName,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      StatusPill(text = status.state.label, containerColor = stateTone.container, contentColor = stateTone.content)
    }

    if (status.triggeredByScan) {
      StatusPill(
        text = "Matched scan findings",
        containerColor = StatusTones.amber.container,
        contentColor = StatusTones.amber.content,
      )
    }

    Text(
      text = mitigation.description,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Surface(
      shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          imageVector = KernelIcons.Warning,
          contentDescription = null,
          tint = StatusTones.amberLine,
          modifier = Modifier.size(18.dp).padding(top = 1.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Side effects",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = mitigation.sideEffects,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    Text(
      text = mitigation.detectionHint,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (isRunning) {
      Button(
        onClick = onToggle,
        enabled = controlsEnabled,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        ToggleButtonLabel(isToggling = isToggling, isVerifying = isVerifying, idleLabel = "Stop ${mitigation.serviceName}")
      }
    } else {
      FilledTonalButton(
        onClick = onToggle,
        enabled = controlsEnabled,
        modifier = Modifier.fillMaxWidth(),
      ) {
        ToggleButtonLabel(isToggling = isToggling, isVerifying = isVerifying, idleLabel = "Start ${mitigation.serviceName}")
      }
    }

    status.lastVerification?.let { verification ->
      VerificationPanel(verification = verification)
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = "Stop on boot", style = MaterialTheme.typography.titleSmall)
        Text(
          text = "Automatically reapply stop ${mitigation.serviceName} after reboot.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(
        checked = status.applyOnBoot,
        onCheckedChange = onApplyOnBootChanged,
      )
    }
  }
}

@Composable
private fun ToggleButtonLabel(
  isToggling: Boolean,
  isVerifying: Boolean,
  idleLabel: String,
) {
  Text(
    text =
      when {
        isToggling -> "Applying…"
        isVerifying -> "Verifying CPU delta (2s)…"
        else -> idleLabel
      },
  )
}

@Composable
private fun VerificationPanel(verification: MitigationVerification) {
  val tone = if (verification.stateMatched) StatusTones.green else StatusTones.amber
  Surface(
    shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
    color = tone.container.copy(alpha = 0.5f),
    contentColor = tone.content,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text =
          if (verification.stateMatched) {
            "Verified: ${verification.confirmedState.label}"
          } else {
            "Target ${verification.targetState.label}, got ${verification.confirmedState.label}"
          },
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
      )
      val compDelta = formatDelta(verification.beforeCompositorCpuPct, verification.afterCompositorCpuPct)
      val sfDelta = formatDelta(verification.beforeSurfaceFlingerCpuPct, verification.afterSurfaceFlingerCpuPct)
      if (compDelta != null) {
        Text(text = "display.composer CPU: $compDelta", style = MaterialTheme.typography.bodySmall.tabular())
      }
      if (sfDelta != null) {
        Text(text = "surfaceflinger CPU: $sfDelta", style = MaterialTheme.typography.bodySmall.tabular())
      }
    }
  }
}

@Composable
private fun DoctorBootStatusCard(status: DoctorBootApplyStatus) {
  val tone =
    when (status.lastResult) {
      DoctorBootApplyResult.SUCCESS -> StatusTones.green
      DoctorBootApplyResult.FAILED -> StatusTones.error
      DoctorBootApplyResult.SKIPPED, null -> StatusTones.neutral
    }
  val label =
    when (status.lastResult) {
      DoctorBootApplyResult.SUCCESS -> "Success"
      DoctorBootApplyResult.FAILED -> "Failed"
      DoctorBootApplyResult.SKIPPED -> "Skipped"
      null -> "Unknown"
    }
  KernelCard(verticalSpacing = 6.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Last boot mitigation run",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        status.lastMessage?.let { msg ->
          Text(text = msg, style = MaterialTheme.typography.bodySmall)
        }
        status.lastAttemptAtEpochMs?.let { ts ->
          Text(
            text = formatRelativeTime(ts),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      StatusPill(text = label, containerColor = tone.container, contentColor = tone.content)
    }
  }
}

@Composable
private fun CardHeader(
  title: String,
  badgeText: String,
  tone: StatusTone,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    StatusPill(text = badgeText, containerColor = tone.container, contentColor = tone.content)
  }
}

@Composable
private fun MetricTile(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(KernelTokens.InnerTileCornerRadius),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = value,
        style = MaterialTheme.typography.titleLarge.tabular(),
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
private fun DoctorSeverity.toTone(): StatusTone =
  when (this) {
    DoctorSeverity.OK -> StatusTones.green
    DoctorSeverity.WATCH -> StatusTones.amber
    DoctorSeverity.HIGH -> StatusTones.error
  }

private fun DoctorSeverity.toLabel(): String =
  when (this) {
    DoctorSeverity.OK -> "OK"
    DoctorSeverity.WATCH -> "Watch"
    DoctorSeverity.HIGH -> "High"
  }

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
    else -> "$bytes B"
  }

private fun formatChatterIdentity(rawId: String): String {
  val trimmed = rawId.trim()
  return if ('/' in trimmed) {
    val pid = trimmed.substringBefore('/').trim()
    val uid = trimmed.substringAfter('/').trim()
    "PID $pid · UID $uid"
  } else {
    "UID $trimmed"
  }
}

private fun formatDelta(
  before: Double?,
  after: Double?,
): String? {
  if (before == null && after == null) return null
  val b = before?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—"
  val a = after?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—"
  return "$b → $a"
}

private fun formatRelativeTime(timestampMs: Long): String =
  DateUtils.getRelativeTimeSpanString(timestampMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
