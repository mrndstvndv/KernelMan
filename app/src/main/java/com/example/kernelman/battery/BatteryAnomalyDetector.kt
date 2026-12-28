package com.example.kernelman.battery

import com.example.kernelman.cpu.CpuClusters
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Deterministic rules that turn one cycle's data into calm, plain-English flags with raw evidence attached. */
object BatteryAnomalyDetector {
  private const val MAX_APPS_PER_RULE = 3
  private const val MINUTE_MS = 60_000L
  private const val HOUR_MS = 60 * MINUTE_MS

  private const val MIN_DRAIN_PCT = 5.0
  private const val BG_DRAIN_WARNING_PCT = 8.0
  private const val BG_DRAIN_HIGH_PCT = 15.0
  private const val BG_CPU_MS_PER_STANDBY_HOUR = 4.0 * MINUTE_MS
  private const val MIN_BG_CPU_MS = 10 * MINUTE_MS

  private const val WAKELOCK_MS_PER_SCREEN_OFF_HOUR = 5.0 * MINUTE_MS
  private const val MIN_WAKELOCK_MS = 15 * MINUTE_MS
  private const val RESTLESS_SLEEP_PCT = 70.0
  private const val POOR_SLEEP_PCT = 50.0

  private const val MIN_WAKEUPS = 30
  private const val WAKEUPS_PER_HOUR_WATCH = 20.0
  private const val WAKEUPS_PER_HOUR_WARNING = 50.0

  private const val POCKET_BATTERY_HIGH_C = 41.0
  private const val HOT_CHARGE_WARNING_C = 42.0
  private const val HOT_CHARGE_HIGH_C = 44.0
  private const val MIN_THROTTLED_CHECKPOINTS = 3
  private const val MIN_WARM_THROTTLED_CHECKPOINTS = 5
  private const val WARM_THROTTLE_BATTERY_C = 39.0
  private const val WARM_THROTTLE_SKIN_C = 42.0
  private const val WARM_THROTTLE_CPU_C = 68.0

  private const val STANDBY_DRAIN_WARNING = 3.5
  private const val STANDBY_DRAIN_HIGH = 6.0
  private const val MIN_STANDBY_WINDOW_MS = 30 * MINUTE_MS
  private const val MIN_STANDBY_DROP_PCT = 2
  private const val RUNAWAY_CORE_PCT = 90.0

  private const val BG_NETWORK_BYTES = 100_000_000L

  private const val MIN_BOOST_CHECKPOINTS = 4
  private const val HIGH_FLOOR_KHZ = 1_000_000L
  private const val PINNED_WATCH_PCT = 40.0
  private const val PINNED_WARNING_PCT = 65.0
  private const val PINNED_WARM_BATTERY_C = 37.0

  private const val LOGD_UID = 1036
  private const val LOGD_CPU_WARNING_MS = 3 * MINUTE_MS
  private const val LOGD_CPU_RATE_BASE_MS = 2 * MINUTE_MS
  private const val LOGD_CPU_PER_HOUR_MS = 1.5 * MINUTE_MS
  private const val LOGD_CPU_HIGH_MS = 8 * MINUTE_MS
  private const val LOGD_SAMPLE_WARNING_PCT = 15.0
  private const val LOGD_SAMPLE_HIGH_PCT = 30.0
  private const val HAL_CPU_WARNING_MS = 5 * MINUTE_MS
  private const val HAL_CPU_HIGH_MS = 10 * MINUTE_MS
  private const val HAL_MIN_SHARE_PCT = 4.0
  private const val HAL_SAMPLE_WARNING_PCT = 20.0
  private const val HAL_SAMPLE_HIGH_PCT = 30.0

  private val doctorProcessTokens =
    listOf("logd", "system log", "composer", "surfaceflinger", "citsensorservice", "displayfeature")
  private val composerHalTokens =
    listOf("display.composer", "graphics.composer", "hwcomposer", "citsensorservice")

  /** Kernel-side mirrors of app wakelocks or of simply being plugged in; naming them would blame nobody useful. */
  private val ignoredKernelWakelocks = listOf("PowerManagerService", "ssusb", "usb", "charger", "power-supply", "battery")

  fun isSystemDoctorRelevant(anomaly: BatteryAnomaly): Boolean {
    if (anomaly.ruleId == AnomalyRule.SYSTEM_HAL_CHATTER) return true
    val combined = listOfNotNull(anomaly.processName, anomaly.displayName).joinToString(" ").lowercase()
    return doctorProcessTokens.any { combined.contains(it) }
  }

  fun detect(detail: CycleDetail, nowMs: Long): List<BatteryAnomaly> {
    val context = Context(detail, nowMs)
    return (
      context.backgroundDrain() +
        context.sleepBlockers() +
        context.wakeupStorms() +
        context.pocketHeat() +
        context.hotCharging() +
        context.sustainedHeat() +
        context.runawayDrain() +
        context.networkChatter() +
        context.pinnedBoostFloor() +
        context.systemHalChatter()
    ).sortedByDescending { it.severity }
  }

  private class Context(detail: CycleDetail, private val nowMs: Long) {
    private val cycle = detail.cycle
    private val samples = detail.samples
    private val plugSessions = detail.plugSessions
    private val heatSpikes = detail.heatSpikes
    private val kernel = detail.kernelWakelocks
    private val allUsage = detail.appUsage
    private val apps = detail.appUsage.filter { it.processName.isEmpty() }
    private val userApps = apps.filter { !it.isSystem && !AppUsageCalculator.isSystemApp(it.uid, it.packageName) }
    private val screenOffHours = cycle.screenOffMs.toDouble() / HOUR_MS

    fun backgroundDrain(): List<BatteryAnomaly> {
      if (cycle.dischargePctTotal < MIN_DRAIN_PCT) return emptyList()
      return userApps
        .filter { app ->
          val busyInStandby =
            cycle.screenOffMs >= HOUR_MS &&
              app.bgCpuMs >= MIN_BG_CPU_MS &&
              app.bgCpuMs / screenOffHours >= BG_CPU_MS_PER_STANDBY_HOUR
          app.backgroundSharePct >= BG_DRAIN_WARNING_PCT || busyInStandby
        }.sortedByDescending(AppPowerUsage::backgroundSharePct)
        .take(MAX_APPS_PER_RULE)
        .map { app ->
          val share = app.backgroundSharePct
          val summary =
            if (share >= BG_DRAIN_WARNING_PCT) {
              "${app.name} used ${BatteryFormat.decimal(share, 0)}% of your battery in the background."
            } else {
              "${app.name} kept working in the background for ${BatteryFormat.duration(app.bgCpuMs)} of processor time."
            }
          anomaly(
            rule = AnomalyRule.BG_DRAIN,
            severity = if (share >= BG_DRAIN_HIGH_PCT) AnomalySeverity.HIGH else AnomalySeverity.WARNING,
            app = app,
            title = "${app.name} is busy in the background",
            summary = summary,
            hint = "Restrict its background battery use in App Info, or force stop it if you aren't using it.",
            evidence =
              listOf(
                "backgroundSharePct" to share,
                "estimatedMah" to app.estimatedMah,
                "bgCpuMs" to app.bgCpuMs,
                "fgCpuMs" to app.fgCpuMs,
                "screenOffMs" to cycle.screenOffMs,
              ),
          )
        }
    }

    fun sleepBlockers(): List<BatteryAnomaly> {
      if (screenOffHours <= 0.0) return emptyList()
      fun blocks(durationMs: Long) =
        durationMs >= MIN_WAKELOCK_MS && durationMs / screenOffHours >= WAKELOCK_MS_PER_SCREEN_OFF_HOUR

      val sleepPct = cycle.deepSleepPct
      val sleptPoorly = cycle.screenOffMs >= HOUR_MS && sleepPct != null && sleepPct < RESTLESS_SLEEP_PCT
      val severity =
        if (sleptPoorly && sleepPct < POOR_SLEEP_PCT) AnomalySeverity.HIGH else AnomalySeverity.WARNING
      val sleepEvidence =
        listOf<Pair<String, Any?>>(
          "deepSleepPct" to sleepPct,
          "awakeScreenOffMs" to cycle.awakeScreenOffMs,
          "screenOffMs" to cycle.screenOffMs,
        )

      // A wakelock total includes screen-on time, so an app can't have kept the phone awake for longer than it was awake.
      val appBlockers =
        apps
          .filter { blocks(minOf(it.wakelockMs, cycle.awakeScreenOffMs)) }
          .sortedByDescending(AppPowerUsage::wakelockMs)
          .take(MAX_APPS_PER_RULE)
          .mapIndexed { index, app ->
            val heldMs = minOf(app.wakelockMs, cycle.awakeScreenOffMs)
            anomaly(
              rule = AnomalyRule.SLEEP_BLOCKER,
              severity = if (index == 0) severity else AnomalySeverity.WARNING,
              app = app,
              title = "${app.name} kept your phone awake",
              summary = "${app.name} kept your phone awake for about ${BatteryFormat.duration(heldMs)} with the screen off.",
              hint =
                if (app.isSystem) {
                  "This is part of Android. Restarting the phone usually clears it if it keeps happening."
                } else {
                  "Restrict its background battery use in App Info unless you were playing audio or downloading."
                },
              evidence =
                listOf(
                  "wakelockMs" to app.wakelockMs,
                  "topWakelock" to app.topWakelocks.firstOrNull()?.name,
                  "topWakelockMs" to app.topWakelocks.firstOrNull()?.durationMs,
                ) + sleepEvidence,
            )
          }
      if (appBlockers.isNotEmpty()) return appBlockers

      val kernelBlocker =
        kernel
          .filter { it.kind == WakelockKind.KWL && ignoredKernelWakelocks.none { token -> it.name.contains(token, ignoreCase = true) } }
          .filter { blocks(it.durationMs) }
          .maxByOrNull(KernelWakelockDelta::durationMs)
      if (kernelBlocker == null && !sleptPoorly) return emptyList()

      val restedPct = sleepPct?.let { BatteryFormat.decimal(it, 0) }
      return listOf(
        anomaly(
          rule = AnomalyRule.SLEEP_BLOCKER,
          severity = severity,
          processName = kernelBlocker?.name,
          displayName = if (kernelBlocker != null) "Android hardware driver" else "Standby",
          title = "Your phone didn't rest well",
          summary =
            when {
              sleptPoorly && kernelBlocker != null ->
                "Your phone only slept for $restedPct% of its idle time — the “${kernelBlocker.name}” driver kept it awake."
              sleptPoorly -> "Your phone only slept for $restedPct% of its idle time, with no single app to blame."
              else ->
                "The “${kernelBlocker?.name}” driver kept your phone awake for " +
                  "${BatteryFormat.duration(kernelBlocker?.durationMs ?: 0L)} with the screen off."
            },
          hint = "Turning off unused Wi-Fi, Bluetooth, mobile data or location overnight often helps. A restart can too.",
          evidence =
            listOf(
              "kernelWakelock" to kernelBlocker?.name,
              "kernelWakelockMs" to kernelBlocker?.durationMs,
            ) + sleepEvidence,
        ),
      )
    }

    fun wakeupStorms(): List<BatteryAnomaly> {
      if (cycle.screenOffMs < MIN_STANDBY_WINDOW_MS) return emptyList()
      return userApps
        .filter { it.alarmWakeups >= MIN_WAKEUPS && it.alarmWakeups / screenOffHours >= WAKEUPS_PER_HOUR_WATCH }
        .sortedByDescending(AppPowerUsage::alarmWakeups)
        .take(MAX_APPS_PER_RULE)
        .map { app ->
          val perHour = app.alarmWakeups / screenOffHours
          anomaly(
            rule = AnomalyRule.WAKEUP_STORM,
            severity = if (perHour >= WAKEUPS_PER_HOUR_WARNING) AnomalySeverity.WARNING else AnomalySeverity.WATCH,
            app = app,
            title = "${app.name} keeps waking your phone",
            summary = "${app.name} woke your phone ${app.alarmWakeups} times while idle.",
            hint = "Lower its sync or refresh frequency, or restrict its background battery use in App Info.",
            evidence =
              listOf(
                "alarmWakeups" to app.alarmWakeups,
                "wakeupsPerScreenOffHour" to perHour,
                "screenOffMs" to cycle.screenOffMs,
              ),
          )
        }
    }

    fun pocketHeat(): List<BatteryAnomaly> {
      val spike =
        heatSpikes
          .filter { !it.screenOn && !it.isCharging && !it.isBypass }
          .filter {
            (it.peakBatteryTempC ?: 0.0) >= BatteryCycleEngine.IDLE_BATTERY_HEAT_C ||
              (it.peakCpuTempC ?: 0.0) >= BatteryCycleEngine.IDLE_CPU_HEAT_C
          }.maxByOrNull { maxOf(it.peakBatteryTempC ?: 0.0, (it.peakCpuTempC ?: 0.0) - 17.0) } ?: return emptyList()
      val batteryC = spike.peakBatteryTempC
      val batteryWarm = batteryC != null && batteryC >= BatteryCycleEngine.IDLE_BATTERY_HEAT_C
      val shown = if (batteryWarm) BatteryFormat.temp(batteryC) else "processor ${BatteryFormat.temp(spike.peakCpuTempC ?: 0.0)}"
      val culprit = spike.topProcesses.firstOrNull()?.name
      return listOf(
        anomaly(
          rule = AnomalyRule.POCKET_HEAT,
          severity = if (batteryC != null && batteryC >= POCKET_BATTERY_HIGH_C) AnomalySeverity.HIGH else AnomalySeverity.WARNING,
          processName = culprit,
          displayName = culprit ?: "Idle heat",
          title = "Your phone got warm while idle",
          summary =
            "Your phone got warm ($shown) while idle" + if (culprit != null) " — $culprit kept the processor busy." else ".",
          hint = "If it wasn't in the sun or a warm pocket, close recent apps or restart the phone.",
          evidence =
            listOf(
              "peakBatteryTempC" to batteryC,
              "peakCpuTempC" to spike.peakCpuTempC,
              "startedAtMs" to spike.startedAtMs,
              "endedAtMs" to spike.endedAtMs,
              "topProcesses" to spike.topProcesses.joinToString { it.name },
            ),
        ),
      )
    }

    fun hotCharging(): List<BatteryAnomaly> {
      val session =
        plugSessions
          .filter { it.kind != PlugKind.BYPASS && (it.peakBatteryTempC ?: 0.0) >= HOT_CHARGE_WARNING_C }
          .maxByOrNull { it.peakBatteryTempC ?: 0.0 } ?: return emptyList()
      val peakC = session.peakBatteryTempC ?: return emptyList()
      return listOf(
        anomaly(
          rule = AnomalyRule.HOT_CHARGING,
          severity = if (peakC >= HOT_CHARGE_HIGH_C) AnomalySeverity.HIGH else AnomalySeverity.WARNING,
          displayName = "Charging",
          title = "Charging ran hot",
          summary = "Charging ran hot — the battery peaked at ${BatteryFormat.temp(peakC)}.",
          hint = "Take the case off, avoid heavy use while charging, or use a slower charger. Heat ages the battery.",
          evidence =
            listOf(
              "peakBatteryTempC" to peakC,
              "peakWatts" to session.peakWatts,
              "chargerType" to session.chargerType,
              "startPct" to session.startPct,
              "endPct" to session.endPct,
              "startedAtMs" to session.startedAtMs,
            ),
        ),
      )
    }

    fun sustainedHeat(): List<BatteryAnomaly> {
      val warmThrottled =
        samples.filter {
          it.screenOn && !it.usbOnline && it.isThrottling &&
            ((it.batteryTempC ?: 0.0) >= WARM_THROTTLE_BATTERY_C ||
              (it.skinTempC ?: 0.0) >= WARM_THROTTLE_SKIN_C ||
              (it.cpuTempC ?: 0.0) >= WARM_THROTTLE_CPU_C)
        }
      val hot =
        warmThrottled.filter {
          (it.batteryTempC ?: 0.0) >= BatteryCycleEngine.ACTIVE_BATTERY_HEAT_C ||
            (it.cpuTempC ?: 0.0) >= BatteryCycleEngine.ACTIVE_CPU_HEAT_C
        }
      if (hot.size < MIN_THROTTLED_CHECKPOINTS && warmThrottled.size < MIN_WARM_THROTTLED_CHECKPOINTS) return emptyList()
      val cpuPeak = warmThrottled.mapNotNull(TelemetrySample::cpuTempC).maxOrNull()
      val batteryPeak = warmThrottled.mapNotNull(TelemetrySample::batteryTempC).maxOrNull()
      val skinPeak = warmThrottled.mapNotNull(TelemetrySample::skinTempC).maxOrNull()
      val foreground =
        warmThrottled.mapNotNull(TelemetrySample::foregroundPackage).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
      val app = foreground?.let { pkg -> apps.firstOrNull { it.packageName == pkg } }
      val name = app?.name ?: foreground
      val severe = (cpuPeak ?: 0.0) >= 85.0 || (batteryPeak ?: 0.0) >= 45.0 || (skinPeak ?: 0.0) >= 46.0 || warmThrottled.size >= 8
      val shown =
        when {
          cpuPeak != null && cpuPeak >= BatteryCycleEngine.ACTIVE_CPU_HEAT_C ->
            "The processor ran hot (${BatteryFormat.temp(cpuPeak)})"
          batteryPeak != null && batteryPeak >= BatteryCycleEngine.ACTIVE_BATTERY_HEAT_C ->
            "The battery ran hot (${BatteryFormat.temp(batteryPeak)})"
          batteryPeak != null && batteryPeak >= WARM_THROTTLE_BATTERY_C ->
            "The battery ran warm (${BatteryFormat.temp(batteryPeak)})"
          skinPeak != null && skinPeak >= WARM_THROTTLE_SKIN_C ->
            "The phone ran warm (${BatteryFormat.temp(skinPeak)} board)"
          else ->
            "The processor ran warm (${BatteryFormat.temp(cpuPeak ?: 0.0)})"
        }
      return listOf(
        anomaly(
          rule = AnomalyRule.SUSTAINED_HEAT_THROTTLE,
          severity = if (severe) AnomalySeverity.WARNING else AnomalySeverity.WATCH,
          uid = app?.uid,
          packageName = foreground,
          displayName = name ?: "Heavy use",
          title = "Heat slowed your phone down",
          summary = "$shown and slowed down" + if (name != null) " during $name." else " while you were using it.",
          hint = "Lower the graphics settings or brightness, or take a short break to let the phone cool.",
          evidence =
            listOf(
              "throttledCheckpoints" to warmThrottled.size,
              "peakCpuTempC" to cpuPeak,
              "peakBatteryTempC" to batteryPeak,
              "peakSkinTempC" to skinPeak,
              "batteryWarm38Ms" to cycle.batteryWarm38Ms,
              "foregroundPackage" to foreground,
            ),
        ),
      )
    }

    fun runawayDrain(): List<BatteryAnomaly> {
      val worst = standbyWindows().filter { it.ratePctPerHour >= STANDBY_DRAIN_WARNING }.maxByOrNull(StandbyWindow::ratePctPerHour)
      if (worst != null) {
        val culprit = userApps.maxByOrNull(AppPowerUsage::bgCpuMs)?.takeIf { it.bgCpuMs >= MINUTE_MS }
        return listOf(
          anomaly(
            rule = AnomalyRule.RUNAWAY_DRAIN_SPIKE,
            severity = if (worst.ratePctPerHour >= STANDBY_DRAIN_HIGH) AnomalySeverity.HIGH else AnomalySeverity.WARNING,
            displayName = "Standby drain",
            title = "Battery dropped fast on standby",
            summary =
              "Standby drain jumped to ${BatteryFormat.rate(worst.ratePctPerHour)} for ${BatteryFormat.duration(worst.durationMs)}" +
                if (culprit != null) " — ${culprit.name} was the busiest app in the background." else ".",
            hint = "Check the top background apps below. Poor mobile signal can also cause this.",
            evidence =
              listOf(
                "drainPctPerHour" to worst.ratePctPerHour,
                "dropPct" to worst.dropPct,
                "durationMs" to worst.durationMs,
                "startedAtMs" to worst.startedAtMs,
                "busiestApp" to culprit?.packageName,
              ),
          ),
        )
      }

      val runaway =
        samples
          .filter { !it.screenOn && !it.usbOnline }
          .mapNotNull { sample -> sample.topProcesses.firstOrNull()?.let { sample to it } }
          .filter { (_, process) -> process.cpuMs >= MIN_BG_CPU_MS && (process.cpuPct ?: 0.0) >= RUNAWAY_CORE_PCT }
          .filter { (sample, process) -> wasIdleThroughout(sample, process.measuredOverMs ?: 0L) }
          .maxByOrNull { (_, process) -> process.cpuMs } ?: return emptyList()
      val (sample, process) = runaway
      return listOf(
        anomaly(
          rule = AnomalyRule.RUNAWAY_DRAIN_SPIKE,
          severity = AnomalySeverity.WARNING,
          uid = process.uid,
          processName = process.name,
          displayName = process.name,
          title = "${process.name} got stuck working",
          summary = "${process.name} kept a processor core busy for ${BatteryFormat.duration(process.cpuMs)} while the screen was off.",
          hint = "Force stop the app it belongs to, or restart the phone if it is a system process.",
          evidence =
            listOf(
              "cpuMs" to process.cpuMs,
              "corePct" to process.cpuPct,
              "detectedInSampleAtMs" to sample.tsMs,
            ),
        ),
      )
    }

    fun networkChatter(): List<BatteryAnomaly> =
      userApps
        .filter { it.backgroundBytes >= BG_NETWORK_BYTES }
        .sortedByDescending(AppPowerUsage::backgroundBytes)
        .take(MAX_APPS_PER_RULE)
        .map { app ->
          anomaly(
            rule = AnomalyRule.BG_NETWORK_CHATTER,
            severity = AnomalySeverity.WATCH,
            app = app,
            title = "${app.name} used a lot of background data",
            summary = "${app.name} used ${BatteryFormat.bytes(app.backgroundBytes)} in the background.",
            hint = "Turn off background data for it in App Info, or limit its syncing to Wi-Fi.",
            evidence =
              listOf(
                "backgroundBytes" to app.backgroundBytes,
                "mobileBytes" to app.mobileBytes,
                "wifiBytes" to app.wifiBytes,
              ),
          )
        }

    /** A clock floor that stays up while the screen is on keeps the CPU from ever slowing down between touches. */
    fun pinnedBoostFloor(): List<BatteryAnomaly> {
      val readings = samples.filter { it.screenOn && !it.usbOnline && it.cpuMinFreqsKhz.isNotEmpty() }
      if (readings.size < MIN_BOOST_CHECKPOINTS) return emptyList()
      val lowestKhz = cycle.cpuFreqResidency.associate { it.policyName to it.lowestFreqKhz }
      fun pinnedPolicies(sample: TelemetrySample) =
        sample.cpuMinFreqsKhz.filter { (policy, khz) -> khz >= maxOf(HIGH_FLOOR_KHZ, (lowestKhz[policy] ?: 0L) * 2) }.keys
      fun boost(sample: TelemetrySample) = sample.powerHalMinBoost?.takeIf { BatteryTelemetryApi.boostFloorKhz(it) >= HIGH_FLOOR_KHZ }
      fun share(count: Int) = count * 100.0 / readings.size

      val pinnedPctByPolicy = readings.flatMap(::pinnedPolicies).groupingBy { it }.eachCount().mapValues { share(it.value) }
      val boosted = readings.filter { boost(it) != null }
      val worstPct = maxOf(pinnedPctByPolicy.values.maxOrNull() ?: 0.0, share(boosted.size))
      if (worstPct < PINNED_WATCH_PCT) return emptyList()

      val affected = readings.filter { boost(it) != null || pinnedPolicies(it).isNotEmpty() }
      val batteryC = affected.mapNotNull(TelemetrySample::batteryTempC).takeIf { it.isNotEmpty() }?.average()
      val warm = batteryC != null && batteryC >= PINNED_WARM_BATTERY_C
      // Without PowerHAL asking for it, the floor is more likely a profile's own minimum clock.
      val fromTouchBoost = boosted.isNotEmpty()
      fun perPolicy(values: Map<String, Any>) = CpuClusters.sort(values.keys).joinToString { "$it ${values[it]}" }.ifEmpty { null }
      return listOf(
        anomaly(
          rule = AnomalyRule.BOOST_FLOOR_PINNED,
          severity = if (worstPct >= PINNED_WARNING_PCT || warm) AnomalySeverity.WARNING else AnomalySeverity.WATCH,
          displayName = if (fromTouchBoost) "Touch boost" else "Processor speed floor",
          title = "Your processor rarely slowed down",
          summary =
            if (fromTouchBoost) {
              "Touch boost kept your processor speed floor high on most of this cycle, adding extra heat and drain."
            } else {
              "Your processor's minimum speed was held high for much of this cycle, adding extra heat and drain."
            },
          hint =
            if (fromTouchBoost) {
              "Open a profile in KernelMan and try Balanced Touch Boost to lower the touch floor."
            } else {
              "Open your profile in KernelMan and lower the minimum CPU speed, or try Balanced Touch Boost."
            },
          evidence =
            listOf(
              "pinnedPct" to worstPct,
              "pinnedPctByCluster" to perPolicy(pinnedPctByPolicy.mapValues { "${BatteryFormat.decimal(it.value, 0)}%" }),
              "medianMinFloorsKhz" to
                perPolicy(
                  readings
                    .flatMap { it.cpuMinFreqsKhz.entries }
                    .groupBy({ it.key }, { it.value })
                    .mapValues { (_, floors) -> floors.sorted()[floors.size / 2] },
                ),
              "highBandPctByCluster" to
                perPolicy(cycle.cpuFreqResidency.associate { it.policyName to "${BatteryFormat.decimal(it.highBandPct, 0)}%" }),
              "powerHalBoostPct" to share(boosted.size),
              "powerHalMinBoost" to boosted.lastOrNull()?.powerHalMinBoost,
              "batteryTempC" to batteryC,
              "screenOnCheckpoints" to readings.size,
            ),
        ),
      )
    }

    fun systemHalChatter(): List<BatteryAnomaly> {
      val results = mutableListOf<BatteryAnomaly>()
      val onBatteryHours = cycle.onBatteryMs.toDouble() / HOUR_MS

      val logdUsage =
        allUsage.firstOrNull { it.processName.equals("logd", ignoreCase = true) }
          ?: allUsage.firstOrNull { it.uid == LOGD_UID && it.processName.isEmpty() }
      val logdCpuMs = logdUsage?.cpuMs ?: 0L
      val logdHighSamples =
        samples.count { sample ->
          sample.topProcesses.any { it.name.equals("logd", ignoreCase = true) && (it.cpuPct ?: 0.0) >= LOGD_SAMPLE_WARNING_PCT }
        }
      val logdPeakPct =
        samples
          .flatMap(TelemetrySample::topProcesses)
          .filter { it.name.equals("logd", ignoreCase = true) }
          .mapNotNull(TopProcess::cpuPct)
          .maxOrNull() ?: 0.0
      val logdFlagged =
        logdCpuMs >= LOGD_CPU_WARNING_MS ||
          (logdCpuMs >= LOGD_CPU_RATE_BASE_MS && onBatteryHours > 0.0 && logdCpuMs / onBatteryHours >= LOGD_CPU_PER_HOUR_MS) ||
          logdHighSamples >= 2
      if (logdFlagged) {
        val summary =
          if (logdCpuMs > 0L) {
            "logd used ${BatteryFormat.duration(logdCpuMs)} of processor time — a daemon or HAL may be spamming logs."
          } else {
            "logd stayed busy across $logdHighSamples snapshots (up to ${BatteryFormat.decimal(logdPeakPct, 0)}% CPU)."
          }
        results +=
          anomaly(
            rule = AnomalyRule.SYSTEM_HAL_CHATTER,
            severity = if (logdCpuMs >= LOGD_CPU_HIGH_MS || logdPeakPct >= LOGD_SAMPLE_HIGH_PCT) AnomalySeverity.HIGH else AnomalySeverity.WARNING,
            uid = logdUsage?.uid ?: LOGD_UID,
            processName = "logd",
            displayName = "System log (logd)",
            title = "Excessive logcat chatter detected",
            summary = summary,
            hint = "Open System Doctor to inspect the chattiest UIDs, top log tags, and vendor daemon mitigations.",
            evidence =
              listOf(
                "cpuMs" to logdCpuMs,
                "drainSharePct" to logdUsage?.drainSharePct,
                "highCpuSamples" to logdHighSamples,
                "peakCpuPct" to logdPeakPct.takeIf { it > 0.0 },
              ),
          )
      }

      val halNames =
        (
          allUsage
            .filter { it.processName.isNotEmpty() && composerHalTokens.any { token -> it.processName.contains(token, ignoreCase = true) } }
            .map(AppPowerUsage::processName) +
            samples
              .flatMap(TelemetrySample::topProcesses)
              .filter { proc -> composerHalTokens.any { token -> proc.name.contains(token, ignoreCase = true) } }
              .map(TopProcess::name)
        ).distinctBy { it.lowercase() }

      halNames.forEach { procName ->
        val usageRow =
          allUsage
            .filter { it.processName.equals(procName, ignoreCase = true) }
            .maxByOrNull(AppPowerUsage::cpuMs)
        val cpuMs = usageRow?.cpuMs ?: 0L
        val sharePct = usageRow?.drainSharePct ?: 0.0
        val highSamples =
          samples.count { sample ->
            sample.topProcesses.any { it.name.equals(procName, ignoreCase = true) && (it.cpuPct ?: 0.0) >= HAL_SAMPLE_WARNING_PCT }
          }
        val peakPct =
          samples
            .flatMap(TelemetrySample::topProcesses)
            .filter { it.name.equals(procName, ignoreCase = true) }
            .mapNotNull(TopProcess::cpuPct)
            .maxOrNull() ?: 0.0

        val flagged = (cpuMs >= HAL_CPU_WARNING_MS && sharePct >= HAL_MIN_SHARE_PCT) || highSamples >= 2
        if (!flagged) return@forEach

        val summary =
          if (cpuMs >= HAL_CPU_WARNING_MS) {
            "$procName used ${BatteryFormat.duration(cpuMs)} of processor time (${BatteryFormat.share(sharePct)} share)."
          } else {
            "$procName stayed busy across $highSamples snapshots (up to ${BatteryFormat.decimal(peakPct, 0)}% CPU)."
          }
        results +=
          anomaly(
            rule = AnomalyRule.SYSTEM_HAL_CHATTER,
            severity = if (cpuMs >= HAL_CPU_HIGH_MS || peakPct >= HAL_SAMPLE_HIGH_PCT) AnomalySeverity.HIGH else AnomalySeverity.WARNING,
            uid = usageRow?.uid,
            processName = procName,
            displayName = procName,
            title = "$procName ran unusually hot",
            summary = summary,
            hint = "Open System Doctor to check compositor load, active ALS sensors, and vendor daemon mitigations.",
            evidence =
              listOf(
                "cpuMs" to cpuMs,
                "drainSharePct" to sharePct,
                "highCpuSamples" to highSamples,
                "peakCpuPct" to peakPct.takeIf { it > 0.0 },
              ),
          )
      }

      return results
    }

    /** Process CPU is measured between per-app snapshots, so part of it may belong to use before the screen went off. */
    private fun wasIdleThroughout(end: TelemetrySample, windowMs: Long): Boolean {
      val startMs = end.elapsedRealtimeMs - windowMs - MINUTE_MS
      return samples
        .filter { it.bootCount == end.bootCount && it.elapsedRealtimeMs in startMs..end.elapsedRealtimeMs }
        .none { it.screenOn || it.usbOnline }
    }

    /** Uninterrupted unplugged, screen-off stretches long enough for whole-percent readings to mean something. */
    private fun standbyWindows(): List<StandbyWindow> {
      val windows = mutableListOf<StandbyWindow>()
      var start: TelemetrySample? = null
      samples.zipWithNext { current, next ->
        val inStandby = !current.screenOn && !current.usbOnline && !BatteryCycleEngine.isReboot(current, next)
        if (inStandby && start == null) start = current
        val from = start
        if (from != null && (!inStandby || next.screenOn || next.usbOnline || next === samples.last())) {
          val end = if (inStandby) next else current
          val dropPct = (from.capacityPct ?: 0) - (end.capacityPct ?: from.capacityPct ?: 0)
          val durationMs = end.elapsedRealtimeMs - from.elapsedRealtimeMs
          if (durationMs >= MIN_STANDBY_WINDOW_MS && dropPct >= MIN_STANDBY_DROP_PCT) {
            windows += StandbyWindow(from.tsMs, durationMs, dropPct)
          }
          start = null
        }
      }
      return windows
    }

    private fun anomaly(
      rule: AnomalyRule,
      severity: AnomalySeverity,
      app: AppPowerUsage,
      title: String,
      summary: String,
      hint: String,
      evidence: List<Pair<String, Any?>>,
    ) = anomaly(
      rule = rule,
      severity = severity,
      uid = app.uid,
      packageName = app.packageName,
      displayName = app.name,
      title = title,
      summary = summary,
      hint = hint,
      evidence = evidence,
    )

    private fun anomaly(
      rule: AnomalyRule,
      severity: AnomalySeverity,
      uid: Int? = null,
      packageName: String? = null,
      processName: String? = null,
      displayName: String? = null,
      title: String,
      summary: String,
      hint: String,
      evidence: List<Pair<String, Any?>>,
    ) = BatteryAnomaly(
      cycleId = cycle.id,
      detectedAtMs = nowMs,
      ruleId = rule,
      severity = severity,
      uid = uid,
      packageName = packageName,
      processName = processName,
      displayName = displayName,
      title = title,
      plainSummary = summary,
      actionHint = hint,
      evidence = JsonObject(evidence.mapNotNull { (key, value) -> toJson(value)?.let { key to it } }.toMap()),
    )

    private fun toJson(value: Any?): JsonElement? =
      when (value) {
        null -> null
        is Double -> JsonPrimitive(Math.round(value * 100.0) / 100.0)
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        else -> value.toString().takeIf(String::isNotEmpty)?.let(::JsonPrimitive)
      }
  }

  private data class StandbyWindow(val startedAtMs: Long, val durationMs: Long, val dropPct: Int) {
    val ratePctPerHour: Double
      get() = dropPct * HOUR_MS.toDouble() / durationMs
  }
}
