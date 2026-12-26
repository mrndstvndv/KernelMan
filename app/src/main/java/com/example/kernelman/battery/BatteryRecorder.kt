package com.example.kernelman.battery

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.example.kernelman.profile.CpuProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the notification and the Battery screen show about right now. */
data class LiveSummary(
  val sample: TelemetrySample,
  val cycle: BatteryCycle? = null,
  val plugSession: PlugSession? = null,
)

/**
 * The only writer of the battery history. The service, the Battery screen and the CLI export all record through
 * here, so checkpoints never interleave.
 */
class BatteryRecorder private constructor(private val context: Context) {
  private val database = BatteryDatabase.get(context)
  private val mutex = Mutex()
  private var state: EngineState? = null
  private var anchor: StatsAnchor? = null
  private var lastDeep: TelemetrySample? = null
  private val labels = HashMap<String, String>()

  /** Tracks exact screen-on time between checkpoints; fed by the service's screen broadcasts. */
  val screenClock = ScreenClock()

  private val mutableLive = MutableStateFlow<LiveSummary?>(null)
  val live: StateFlow<LiveSummary?> = mutableLive.asStateFlow()

  private val mutableRevision = MutableStateFlow(0L)

  /** Increases whenever stored data changes. */
  val revision: StateFlow<Long> = mutableRevision.asStateFlow()

  val lastSample: TelemetrySample?
    get() = state?.lastSample

  /** Records one checkpoint and returns high-severity flags seen for the first time. */
  suspend fun checkpoint(trigger: SampleTrigger): List<BatteryAnomaly> =
    withContext(Dispatchers.IO) {
      mutex.withLock { recordLocked(trigger) }
    }

  suspend fun clearHistory() =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        database.clearAll()
        // Ids continue from AUTOINCREMENT's counters, so nothing recorded later reuses a deleted id.
        state = database.loadEngineState()
        anchor = null
        lastDeep = null
        mutableLive.value = null
        mutableRevision.value += 1
      }
    }

  suspend fun pruneIfConfigured() =
    withContext(Dispatchers.IO) {
      val days = BatteryMonitorPreferences(context).preferences.first().retentionDays
      if (days <= 0) return@withContext
      mutex.withLock {
        val removed = database.pruneOlderThan(System.currentTimeMillis() - days * DAY_MS)
        if (removed > 0) mutableRevision.value += 1
      }
    }

  private suspend fun recordLocked(trigger: SampleTrigger): List<BatteryAnomaly> {
    val previous = state ?: restore()
    val preferences = BatteryMonitorPreferences(context).preferences.first()
    var input = BatteryTelemetryApi.readFast(context, trigger)
    if (input.sample.capacityPct == null) {
      // Without even a battery level there is nothing to record, and an empty row would distort the cycle.
      Log.w(tag, "Skipping $trigger checkpoint: no battery level available")
      return emptyList()
    }
    // While the service is off nothing feeds the clock, so the engine falls back to the last known screen state.
    val screenOnMs = screenClock.drain(SystemClock.elapsedRealtime())
    val last = previous.lastSample
    val plugChanged = last == null || last.usbOnline != input.sample.usbOnline
    val profile = readActiveProfile()

    val deep =
      if (CheckpointPolicy.needsDeep(trigger, input.sample, last, lastDeep)) {
        BatteryTelemetryApi.readDeep(context, asBaseline = anchor == null && !input.sample.usbOnline)
      } else {
        null
      }
    input =
      input.copy(
        sample = input.sample.copy(topProcesses = deep?.topProcesses.orEmpty()),
        activeProfileId = profile?.first,
        activeProfileName = profile?.second,
        screenOnDeltaMs = screenOnMs.takeIf { BatteryMonitorService.isRunning.value && last != null },
      )

    val engine = BatteryCycleEngine(EngineConfig(meaningfulChargeDeltaPct = preferences.meaningfulChargeDeltaPct))
    val result = engine.process(previous, input)

    deep?.let { reading -> anchor = anchor?.plusProcTicks(reading.procTicks)?.advance(reading.stats) }
    val finishedAnchor = anchor.takeIf { result.completedCycle != null }
    if (result.startedNewCycle || result.completedCycle != null) anchor = null
    val activeCycle = result.state.activeCycle
    if (activeCycle != null && anchor == null && deep != null) {
      // A finished cycle's last dump may be Android's final report of the old period, so read past it.
      val fresh = if (finishedAnchor != null) BatteryTelemetryApi.readDeep(context, asBaseline = true) else deep
      anchor = (fresh ?: deep).stats.takeIf(StatsSnapshot::hasBatteryStats)?.let(::StatsAnchor)
    }

    val evaluate = deep != null || result.completedCycle != null || result.heatSpikes.isNotEmpty() || (plugChanged && last != null)
    val news = mutableListOf<BatteryAnomaly>()
    database.transaction {
      result.completedCycle?.let { cycle ->
        database.saveCycle(cycle)
      }
      activeCycle?.let(database::saveCycle)
      result.plugSessions.forEach(database::savePlugSession)
      result.heatSpikes.forEach(database::saveHeatSpike)
      database.insertSample(result.sample)

      result.completedCycle?.let { cycle ->
        finishedAnchor?.let { saveUsage(cycle, it) }
        news += evaluateAnomalies(cycle, input.sample.tsMs)
        database.saveAnchor(cycle.id, null)
      }
      if (activeCycle != null) {
        if (deep != null) {
          anchor?.let { current ->
            saveUsage(activeCycle, current)
            database.saveAnchor(activeCycle.id, StoredAnchor(current.baseline, current.accumulated, current.latest))
          }
        }
        if (evaluate) news += evaluateAnomalies(activeCycle, input.sample.tsMs)
      }
    }

    if (deep != null) lastDeep = result.sample
    state = result.state
    mutableLive.value = LiveSummary(sample = result.sample, cycle = activeCycle, plugSession = result.state.openPlug)
    mutableRevision.value += 1
    return news.filter { it.severity == AnomalySeverity.HIGH }
  }

  private fun restore(): EngineState {
    val restored = database.loadEngineState()
    anchor = restored.activeCycle?.let { database.anchor(it.id) }?.let { StatsAnchor(it.baseline, it.accumulated, it.latest) }
    screenClock.drain(SystemClock.elapsedRealtime())
    screenClock.onScreenChanged(BatteryTelemetryApi.isScreenOn(context), SystemClock.elapsedRealtime())
    return restored
  }

  private fun saveUsage(cycle: BatteryCycle, anchor: StatsAnchor) {
    val total = anchor.total()
    val usage =
      AppUsageCalculator.build(
        cycle = cycle,
        total = total,
        labels = total.packages.values.distinct().associateWith(::resolveLabel),
        peakTempsByPackage = database.peakTempsByPackage(cycle.id),
      )
    database.replaceUsage(cycle.id, usage, AppUsageCalculator.kernelRows(cycle.id, total))
    database.saveCpuResidency(cycle.id, CpuResidencyCalculator.build(total.cpuTimeInState, database.samples(listOf(cycle.id))))
  }

  private fun evaluateAnomalies(cycle: BatteryCycle, nowMs: Long): List<BatteryAnomaly> =
    database.replaceAnomalies(cycle.id, BatteryAnomalyDetector.detect(database.detail(database.cycle(cycle.id) ?: cycle), nowMs))

  private fun resolveLabel(packageName: String): String =
    labels.getOrPut(packageName) { loadAppLabel(context.packageManager, packageName) }

  private suspend fun readActiveProfile(): Pair<String, String?>? =
    try {
      val profiles = CpuProfileRepository(context).state.first()
      profiles.lastAppliedProfileId?.let { id -> id to profiles.profiles.firstOrNull { it.id == id }?.name }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      Log.w(tag, "Active profile unavailable", throwable)
      null
    }

  companion object {
    private const val tag = "BatteryRecorder"
    private const val DAY_MS = 24 * 3_600_000L

    @Volatile private var instance: BatteryRecorder? = null

    fun get(context: Context): BatteryRecorder =
      instance ?: synchronized(this) { instance ?: BatteryRecorder(context.applicationContext).also { instance = it } }

    private val wellKnownLabels =
      mapOf(
        "com.google.android.gms" to "Google Play Services",
        "com.google.android.gsf" to "Google Services Framework",
        "com.android.systemui" to "System UI",
        "com.android.vending" to "Google Play Store",
      )

    fun loadAppLabel(packageManager: PackageManager, packageName: String): String =
      wellKnownLabels[packageName]
        ?: try {
          packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
          packageName
        }
  }
}
