package com.example.kernelman.battery

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Serialized counters of a running cycle; dropped once it completes because the usage tables hold the result. */
data class StoredAnchor(val baseline: StatsSnapshot, val accumulated: StatsSnapshot, val latest: StatsSnapshot)

/** Local history. Nothing is pruned unless the user picks a retention window. */
class BatteryDatabase(context: Context, name: String? = DATABASE_NAME) :
  SQLiteOpenHelper(context.applicationContext, name, null, VERSION) {
  private val appContext = context.applicationContext
  private val json =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = false
    }

  init {
    setWriteAheadLoggingEnabled(true)
  }

  override fun onConfigure(db: SQLiteDatabase) {
    db.setForeignKeyConstraintsEnabled(true)
  }

  override fun onCreate(db: SQLiteDatabase) {
    schema.forEach(db::execSQL)
  }

  /** Only ever adds columns: the recorded history can't be recreated. Runs inside SQLiteOpenHelper's transaction. */
  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) upgradeToVersion2.forEach(db::execSQL)
  }

  // region Writing

  fun <T> transaction(block: () -> T): T {
    val db = writableDatabase
    db.beginTransaction()
    try {
      val result = block()
      db.setTransactionSuccessful()
      return result
    } finally {
      db.endTransaction()
    }
  }

  fun saveCycle(cycle: BatteryCycle) = upsert("cycles", cycle.id, cycle.toValues())

  fun savePlugSession(session: PlugSession) = upsert("plug_sessions", session.id, session.toValues())

  fun saveHeatSpike(spike: HeatSpike) = upsert("heat_spikes", spike.id, spike.toValues())

  fun insertSample(sample: TelemetrySample): Long =
    writableDatabase.insertOrThrow("telemetry_samples", null, sample.toValues())

  fun saveAnchor(cycleId: Long, anchor: StoredAnchor?) {
    val values =
      ContentValues().apply {
        put("baseline_stats_json", anchor?.let { json.encodeToString(StatsSnapshot.serializer(), it.baseline) })
        put("accumulated_stats_json", anchor?.let { json.encodeToString(StatsSnapshot.serializer(), it.accumulated) })
        put("latest_stats_json", anchor?.let { json.encodeToString(StatsSnapshot.serializer(), it.latest) })
      }
    writableDatabase.update("cycles", values, "id = ?", arrayOf(cycleId.toString()))
  }

  /** Kept out of [saveCycle], because the engine's copy of a cycle knows nothing about clocks and would erase them. */
  fun saveCpuResidency(cycleId: Long, residency: List<ClusterFreqResidency>) {
    val values = ContentValues().apply { put("cpu_freq_residency_json", encodeList(ClusterFreqResidency.serializer(), residency)) }
    writableDatabase.update("cycles", values, "id = ?", arrayOf(cycleId.toString()))
  }

  fun replaceUsage(cycleId: Long, usage: List<AppPowerUsage>, kernel: List<KernelWakelockDelta>) {
    val db = writableDatabase
    val args = arrayOf(cycleId.toString())
    db.delete("app_usage_snapshots", "cycle_id = ?", args)
    db.delete("kernel_wakelocks", "cycle_id = ?", args)
    usage.forEach { db.insertWithOnConflict("app_usage_snapshots", null, it.toValues(), SQLiteDatabase.CONFLICT_REPLACE) }
    kernel.forEach { row ->
      db.insertOrThrow(
        "kernel_wakelocks",
        null,
        ContentValues().apply {
          put("cycle_id", row.cycleId)
          put("kind", row.kind.name)
          put("name", row.name)
          put("duration_ms", row.durationMs)
          put("count", row.count)
        },
      )
    }
  }

  /** Replaces a cycle's flags, keeping the time each one was first seen. Returns only the ones that are new. */
  fun replaceAnomalies(cycleId: Long, anomalies: List<BatteryAnomaly>): List<BatteryAnomaly> {
    val known = anomalies(listOf(cycleId)).associateBy(BatteryAnomaly::key)
    val db = writableDatabase
    db.delete("anomalies", "cycle_id = ?", arrayOf(cycleId.toString()))
    anomalies.forEach { anomaly ->
      db.insertOrThrow(
        "anomalies",
        null,
        ContentValues().apply {
          put("cycle_id", cycleId)
          put("detected_at_ms", known[anomaly.key]?.detectedAtMs ?: anomaly.detectedAtMs)
          put("rule_id", anomaly.ruleId.name)
          put("severity", anomaly.severity.name)
          put("uid", anomaly.uid)
          put("package_name", anomaly.packageName)
          put("process_name", anomaly.processName)
          put("display_name", anomaly.displayName)
          put("title", anomaly.title)
          put("plain_summary", anomaly.plainSummary)
          put("action_hint", anomaly.actionHint)
          put("evidence_json", anomaly.evidence.toString())
        },
      )
    }
    return anomalies.filter { (known[it.key]?.severity ?: AnomalySeverity.WATCH) < it.severity || it.key !in known }
  }

  private fun upsert(table: String, id: Long, values: ContentValues) {
    // INSERT OR REPLACE would delete the old row first and cascade to everything recorded under the cycle.
    val db = writableDatabase
    if (db.update(table, values, "id = ?", arrayOf(id.toString())) == 0) {
      db.insertOrThrow(table, null, values)
    }
  }

  // endregion

  // region Reading

  fun cycles(limit: Int? = null): List<BatteryCycle> =
    query("SELECT $CYCLE_COLUMNS FROM cycles ORDER BY started_at_ms DESC, id DESC" + (limit?.let { " LIMIT $it" } ?: "")) { it.toCycle() }

  fun cycle(id: Long): BatteryCycle? =
    query("SELECT $CYCLE_COLUMNS FROM cycles WHERE id = $id") { it.toCycle() }.firstOrNull()

  fun cyclesOverlapping(fromMs: Long, toMs: Long): List<BatteryCycle> =
    query(
      "SELECT $CYCLE_COLUMNS FROM cycles WHERE started_at_ms <= $toMs AND (ended_at_ms IS NULL OR ended_at_ms >= $fromMs) " +
        "ORDER BY started_at_ms DESC, id DESC",
    ) { it.toCycle() }

  fun anchor(cycleId: Long): StoredAnchor? =
    query("SELECT baseline_stats_json, accumulated_stats_json, latest_stats_json FROM cycles WHERE id = $cycleId") { cursor ->
      val snapshots = (0..2).map { cursor.getString(it)?.let(::decodeStats) }
      val (baseline, accumulated, latest) = snapshots
      if (baseline != null && latest != null) StoredAnchor(baseline, accumulated ?: StatsSnapshot(), latest) else null
    }.firstOrNull()

  fun samples(cycleIds: Collection<Long>): List<TelemetrySample> =
    if (cycleIds.isEmpty()) emptyList() else samplesWhere("cycle_id IN (${cycleIds.joinToString()})")

  fun samplesBetween(fromMs: Long, toMs: Long): List<TelemetrySample> = samplesWhere("ts_ms BETWEEN $fromMs AND $toMs")

  fun lastSample(): TelemetrySample? =
    query("SELECT * FROM telemetry_samples ORDER BY id DESC LIMIT 1") { it.toSample() }.firstOrNull()

  fun plugSessions(cycleIds: Collection<Long>): List<PlugSession> =
    if (cycleIds.isEmpty()) emptyList() else plugSessionsWhere("cycle_id IN (${cycleIds.joinToString()})")

  fun plugSessionsBetween(fromMs: Long, toMs: Long): List<PlugSession> =
    plugSessionsWhere("started_at_ms <= $toMs AND (ended_at_ms IS NULL OR ended_at_ms >= $fromMs)")

  fun allPlugSessions(): List<PlugSession> = plugSessionsWhere("1")

  fun recentPlugSessions(limit: Int): List<PlugSession> =
    query("SELECT * FROM plug_sessions ORDER BY id DESC LIMIT $limit") { it.toPlugSession() }

  fun heatSpikes(cycleIds: Collection<Long>): List<HeatSpike> =
    if (cycleIds.isEmpty()) {
      emptyList()
    } else {
      query("SELECT * FROM heat_spikes WHERE cycle_id IN (${cycleIds.joinToString()}) ORDER BY started_at_ms, id") { it.toHeatSpike() }
    }

  fun appUsage(cycleIds: Collection<Long>): List<AppPowerUsage> =
    if (cycleIds.isEmpty()) {
      emptyList()
    } else {
      query(
        "SELECT * FROM app_usage_snapshots WHERE cycle_id IN (${cycleIds.joinToString()}) " +
          "ORDER BY cycle_id DESC, estimated_mah DESC, fg_cpu_ms + bg_cpu_ms DESC",
      ) { it.toAppUsage() }
    }

  fun kernelWakelocks(cycleIds: Collection<Long>): List<KernelWakelockDelta> =
    if (cycleIds.isEmpty()) {
      emptyList()
    } else {
      query("SELECT * FROM kernel_wakelocks WHERE cycle_id IN (${cycleIds.joinToString()}) ORDER BY cycle_id DESC, duration_ms DESC") {
        KernelWakelockDelta(
          cycleId = it.long("cycle_id"),
          kind = WakelockKind.valueOf(it.string("kind")),
          name = it.string("name"),
          durationMs = it.long("duration_ms"),
          count = it.int("count"),
        )
      }
    }

  fun anomalies(cycleIds: Collection<Long>): List<BatteryAnomaly> =
    if (cycleIds.isEmpty()) {
      emptyList()
    } else {
      query("SELECT * FROM anomalies WHERE cycle_id IN (${cycleIds.joinToString()}) ORDER BY id") { it.toAnomaly() }
        .sortedByDescending(BatteryAnomaly::severity)
    }

  fun detail(cycle: BatteryCycle): CycleDetail {
    val ids = listOf(cycle.id)
    return CycleDetail(
      cycle = cycle,
      samples = samples(ids),
      plugSessions = plugSessions(ids),
      heatSpikes = heatSpikes(ids),
      anomalies = anomalies(ids),
      appUsage = appUsage(ids),
      kernelWakelocks = kernelWakelocks(ids),
    )
  }

  /** Hottest battery and CPU readings seen while each app was in the foreground. */
  fun peakTempsByPackage(cycleId: Long): Map<String, Pair<Double?, Double?>> =
    query(
      "SELECT foreground_package, MAX(battery_temp_c) AS battery, MAX(cpu_temp_c) AS cpu FROM telemetry_samples " +
        "WHERE cycle_id = $cycleId AND foreground_package IS NOT NULL GROUP BY foreground_package",
    ) { it.string("foreground_package") to (it.doubleOrNull("battery") to it.doubleOrNull("cpu")) }.toMap()

  /** Rebuilds the engine's state after a process restart. */
  fun loadEngineState(): EngineState {
    val openPlug = query("SELECT * FROM plug_sessions WHERE ended_at_ms IS NULL ORDER BY id DESC LIMIT 1") { it.toPlugSession() }.firstOrNull()
    val chain = ArrayDeque<PlugSession>()
    if (openPlug != null) {
      // Sessions of one physical plug-in follow each other without a gap.
      var next: PlugSession = openPlug
      for (session in recentPlugSessions(MAX_PLUG_CHAIN)) {
        if (session.id >= next.id) continue
        if (session.endedAtMs != next.startedAtMs || session.cycleId != next.cycleId) break
        chain.addFirst(session)
        next = session
      }
    }
    return EngineState(
      activeCycle = query("SELECT $CYCLE_COLUMNS FROM cycles WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1") { it.toCycle() }.firstOrNull(),
      openPlug = openPlug,
      plugChain = chain.toList(),
      openHeatSpike = query("SELECT * FROM heat_spikes WHERE ended_at_ms IS NULL ORDER BY id DESC LIMIT 1") { it.toHeatSpike() }.firstOrNull(),
      lastSample = lastSample(),
      nextCycleId = nextId("cycles"),
      nextPlugId = nextId("plug_sessions"),
      nextSpikeId = nextId("heat_spikes"),
    )
  }

  // endregion

  // region Storage

  fun stats(): DatabaseStats =
    DatabaseStats(
      sizeBytes = listOf("", "-wal", "-shm").sumOf { File(appContext.getDatabasePath(DATABASE_NAME).path + it).length() },
      cycleCount = count("cycles"),
      sampleCount = count("telemetry_samples"),
      plugSessionCount = count("plug_sessions"),
      oldestMs = query("SELECT MIN(ts_ms) AS oldest FROM telemetry_samples") { it.longOrNull("oldest") }.firstOrNull(),
    )

  fun clearAll() {
    transaction {
      val db = writableDatabase
      // Children first, because rows recorded outside any cycle are not covered by the cascade.
      listOf("anomalies", "heat_spikes", "kernel_wakelocks", "app_usage_snapshots", "telemetry_samples", "plug_sessions", "cycles")
        .forEach { db.delete(it, null, null) }
    }
    writableDatabase.execSQL("VACUUM")
  }

  /** Deletes finished cycles that ended before [cutoffMs]. The active cycle is never touched. */
  fun pruneOlderThan(cutoffMs: Long): Int =
    transaction {
      val db = writableDatabase
      val args = arrayOf(cutoffMs.toString())
      db.delete("telemetry_samples", "cycle_id IS NULL AND ts_ms < ?", args)
      db.delete("plug_sessions", "cycle_id IS NULL AND ended_at_ms IS NOT NULL AND ended_at_ms < ?", args)
      db.delete("cycles", "status = 'COMPLETED' AND ended_at_ms < ?", args)
    }

  /** Copies a self-contained snapshot to [target] after flushing the write-ahead log into the main file. */
  fun copyTo(target: File) {
    target.parentFile?.mkdirs()
    val db = writableDatabase
    db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
    // Holding the write lock keeps the main file unchanged while it is copied.
    transaction {
      appContext.getDatabasePath(DATABASE_NAME).copyTo(target, overwrite = true)
    }
  }

  // endregion

  private fun samplesWhere(where: String): List<TelemetrySample> =
    query("SELECT * FROM telemetry_samples WHERE $where ORDER BY ts_ms, id") { it.toSample() }

  private fun plugSessionsWhere(where: String): List<PlugSession> =
    query("SELECT * FROM plug_sessions WHERE $where ORDER BY started_at_ms, id") { it.toPlugSession() }

  private fun count(table: String): Int = query("SELECT COUNT(*) FROM $table") { it.getInt(0) }.first()

  /** Uses AUTOINCREMENT's own counter so ids of deleted rows are never reused. */
  private fun nextId(table: String): Long =
    1L + (query("SELECT seq FROM sqlite_sequence WHERE name = '$table'") { it.getLong(0) }.firstOrNull() ?: 0L)

  /** Only ever called with constants and numbers in [sql]. */
  private fun <T> query(sql: String, map: (Cursor) -> T): List<T> =
    readableDatabase.rawQuery(sql, null).use { cursor ->
      buildList(cursor.count) { while (cursor.moveToNext()) add(map(cursor)) }
    }

  private fun decodeStats(raw: String): StatsSnapshot? =
    runCatching { json.decodeFromString(StatsSnapshot.serializer(), raw) }
      .onFailure { Log.e(tag, "Failed to decode stored counters", it) }
      .getOrNull()

  private fun <T> encodeList(serializer: KSerializer<T>, items: List<T>): String? =
    if (items.isEmpty()) null else json.encodeToString(ListSerializer(serializer), items)

  private fun <T> decodeList(serializer: KSerializer<T>, raw: String?): List<T> =
    if (raw.isNullOrEmpty()) emptyList() else runCatching { json.decodeFromString(ListSerializer(serializer), raw) }.getOrDefault(emptyList())

  private fun encodeFreqs(freqs: Map<String, Long>): String? = if (freqs.isEmpty()) null else json.encodeToString(freqsSerializer, freqs)

  private fun decodeFreqs(raw: String?): Map<String, Long> =
    if (raw.isNullOrEmpty()) emptyMap() else runCatching { json.decodeFromString(freqsSerializer, raw) }.getOrDefault(emptyMap())

  // region Row mapping

  private fun BatteryCycle.toValues() =
    ContentValues().apply {
      put("id", id)
      put("started_at_ms", startedAtMs)
      put("ended_at_ms", endedAtMs)
      put("status", status.name)
      put("start_pct", startPct)
      put("end_pct", endPct)
      put("start_charge_uah", startChargeUah)
      put("end_charge_uah", endChargeUah)
      put("charge_full_uah", chargeFullUah)
      put("charge_full_design_uah", chargeFullDesignUah)
      put("hardware_cycle_count", hardwareCycleCount)
      put("active_profile_id", activeProfileId)
      put("active_profile_name", activeProfileName)
      put("screen_on_ms", screenOnMs)
      put("screen_off_ms", screenOffMs)
      put("deep_sleep_ms", deepSleepMs)
      put("awake_screen_off_ms", awakeScreenOffMs)
      put("bypass_ms", bypassMs)
      put("charging_ms", chargingMs)
      put("top_up_count", topUpCount)
      put("discharge_pct_total", dischargePctTotal)
      put("screen_on_drop_pct", screenOnDropPct)
      put("screen_off_drop_pct", screenOffDropPct)
      put("avg_active_mw", avgActiveMw)
      put("avg_standby_mw", avgStandbyMw)
      put("battery_temp_avg_c", batteryTempAvgC)
      put("battery_temp_peak_c", batteryTempPeakC)
      put("cpu_temp_avg_c", cpuTempAvgC)
      put("cpu_temp_peak_c", cpuTempPeakC)
      put("skin_temp_peak_c", skinTempPeakC)
      put("battery_warm_38_ms", batteryWarm38Ms)
      put("battery_warm_42_ms", batteryWarm42Ms)
      put("throttle_event_count", throttleEventCount)
    }

  private fun Cursor.toCycle() =
    BatteryCycle(
      id = long("id"),
      startedAtMs = long("started_at_ms"),
      endedAtMs = longOrNull("ended_at_ms"),
      status = CycleStatus.valueOf(string("status")),
      startPct = intOrNull("start_pct"),
      endPct = intOrNull("end_pct"),
      startChargeUah = longOrNull("start_charge_uah"),
      endChargeUah = longOrNull("end_charge_uah"),
      chargeFullUah = longOrNull("charge_full_uah"),
      chargeFullDesignUah = longOrNull("charge_full_design_uah"),
      hardwareCycleCount = intOrNull("hardware_cycle_count"),
      activeProfileId = stringOrNull("active_profile_id"),
      activeProfileName = stringOrNull("active_profile_name"),
      screenOnMs = long("screen_on_ms"),
      screenOffMs = long("screen_off_ms"),
      deepSleepMs = long("deep_sleep_ms"),
      awakeScreenOffMs = long("awake_screen_off_ms"),
      bypassMs = long("bypass_ms"),
      chargingMs = long("charging_ms"),
      topUpCount = int("top_up_count"),
      dischargePctTotal = double("discharge_pct_total"),
      screenOnDropPct = double("screen_on_drop_pct"),
      screenOffDropPct = double("screen_off_drop_pct"),
      avgActiveMw = doubleOrNull("avg_active_mw"),
      avgStandbyMw = doubleOrNull("avg_standby_mw"),
      batteryTempAvgC = doubleOrNull("battery_temp_avg_c"),
      batteryTempPeakC = doubleOrNull("battery_temp_peak_c"),
      cpuTempAvgC = doubleOrNull("cpu_temp_avg_c"),
      cpuTempPeakC = doubleOrNull("cpu_temp_peak_c"),
      skinTempPeakC = doubleOrNull("skin_temp_peak_c"),
      batteryWarm38Ms = long("battery_warm_38_ms"),
      batteryWarm42Ms = long("battery_warm_42_ms"),
      throttleEventCount = int("throttle_event_count"),
      cpuFreqResidency = decodeList(ClusterFreqResidency.serializer(), stringOrNull("cpu_freq_residency_json")),
    )

  private fun PlugSession.toValues() =
    ContentValues().apply {
      put("id", id)
      put("cycle_id", cycleId)
      put("started_at_ms", startedAtMs)
      put("ended_at_ms", endedAtMs)
      put("kind", kind.name)
      put("ended_cycle", endedCycle)
      put("start_pct", startPct)
      put("end_pct", endPct)
      put("delta_pct", deltaPct)
      put("start_charge_uah", startChargeUah)
      put("end_charge_uah", endChargeUah)
      put("charger_type", chargerType)
      put("avg_watts", avgWatts)
      put("peak_watts", peakWatts)
      put("avg_battery_temp_c", avgBatteryTempC)
      put("peak_battery_temp_c", peakBatteryTempC)
      put("peak_cpu_temp_c", peakCpuTempC)
    }

  private fun Cursor.toPlugSession() =
    PlugSession(
      id = long("id"),
      cycleId = longOrNull("cycle_id"),
      startedAtMs = long("started_at_ms"),
      endedAtMs = longOrNull("ended_at_ms"),
      kind = PlugKind.valueOf(string("kind")),
      endedCycle = boolean("ended_cycle"),
      startPct = intOrNull("start_pct"),
      endPct = intOrNull("end_pct"),
      deltaPct = intOrNull("delta_pct"),
      startChargeUah = longOrNull("start_charge_uah"),
      endChargeUah = longOrNull("end_charge_uah"),
      chargerType = stringOrNull("charger_type"),
      avgWatts = doubleOrNull("avg_watts"),
      peakWatts = doubleOrNull("peak_watts"),
      avgBatteryTempC = doubleOrNull("avg_battery_temp_c"),
      peakBatteryTempC = doubleOrNull("peak_battery_temp_c"),
      peakCpuTempC = doubleOrNull("peak_cpu_temp_c"),
    )

  private fun TelemetrySample.toValues() =
    ContentValues().apply {
      put("cycle_id", cycleId)
      put("ts_ms", tsMs)
      put("trigger", trigger)
      put("capacity_pct", capacityPct)
      put("charge_uah", chargeUah)
      put("voltage_mv", voltageMv)
      put("current_ma", currentMa)
      put("power_mw", powerMw)
      put("battery_temp_c", batteryTempC)
      put("cpu_temp_c", cpuTempC)
      put("cpu_temp_avg_c", cpuTempAvgC)
      put("skin_temp_c", skinTempC)
      put("is_throttling", isThrottling)
      put("screen_on", screenOn)
      put("usb_online", usbOnline)
      put("is_charging", isCharging)
      put("is_bypass", isBypass)
      put("elapsed_realtime_ms", elapsedRealtimeMs)
      put("uptime_ms", uptimeMs)
      put("boot_count", bootCount)
      put("foreground_package", foregroundPackage)
      put("top_processes_json", encodeList(TopProcess.serializer(), topProcesses))
      put("screen_brightness", screenBrightness)
      put("refresh_rate_hz", refreshRateHz)
      put("cpu_min_freqs_json", encodeFreqs(cpuMinFreqsKhz))
      put("cpu_max_freqs_json", encodeFreqs(cpuMaxFreqsKhz))
      put("powerhal_min_boost", powerHalMinBoost)
    }

  private fun Cursor.toSample() =
    TelemetrySample(
      id = long("id"),
      cycleId = longOrNull("cycle_id"),
      tsMs = long("ts_ms"),
      trigger = string("trigger"),
      capacityPct = intOrNull("capacity_pct"),
      chargeUah = longOrNull("charge_uah"),
      voltageMv = intOrNull("voltage_mv"),
      currentMa = intOrNull("current_ma"),
      powerMw = intOrNull("power_mw"),
      batteryTempC = doubleOrNull("battery_temp_c"),
      cpuTempC = doubleOrNull("cpu_temp_c"),
      cpuTempAvgC = doubleOrNull("cpu_temp_avg_c"),
      skinTempC = doubleOrNull("skin_temp_c"),
      isThrottling = boolean("is_throttling"),
      screenOn = boolean("screen_on"),
      usbOnline = boolean("usb_online"),
      isCharging = boolean("is_charging"),
      isBypass = boolean("is_bypass"),
      elapsedRealtimeMs = long("elapsed_realtime_ms"),
      uptimeMs = long("uptime_ms"),
      bootCount = intOrNull("boot_count"),
      foregroundPackage = stringOrNull("foreground_package"),
      topProcesses = decodeList(TopProcess.serializer(), stringOrNull("top_processes_json")),
      screenBrightness = intOrNull("screen_brightness"),
      refreshRateHz = doubleOrNull("refresh_rate_hz"),
      cpuMinFreqsKhz = decodeFreqs(stringOrNull("cpu_min_freqs_json")),
      cpuMaxFreqsKhz = decodeFreqs(stringOrNull("cpu_max_freqs_json")),
      powerHalMinBoost = stringOrNull("powerhal_min_boost"),
    )

  private fun HeatSpike.toValues() =
    ContentValues().apply {
      put("id", id)
      put("cycle_id", cycleId)
      put("started_at_ms", startedAtMs)
      put("ended_at_ms", endedAtMs)
      put("peak_battery_temp_c", peakBatteryTempC)
      put("peak_cpu_temp_c", peakCpuTempC)
      put("screen_on", screenOn)
      put("is_charging", isCharging)
      put("is_bypass", isBypass)
      put("throttling", throttling)
      put("foreground_package", foregroundPackage)
      put("top_processes_json", encodeList(TopProcess.serializer(), topProcesses))
    }

  private fun Cursor.toHeatSpike() =
    HeatSpike(
      id = long("id"),
      cycleId = long("cycle_id"),
      startedAtMs = long("started_at_ms"),
      endedAtMs = longOrNull("ended_at_ms"),
      peakBatteryTempC = doubleOrNull("peak_battery_temp_c"),
      peakCpuTempC = doubleOrNull("peak_cpu_temp_c"),
      screenOn = boolean("screen_on"),
      isCharging = boolean("is_charging"),
      isBypass = boolean("is_bypass"),
      throttling = boolean("throttling"),
      foregroundPackage = stringOrNull("foreground_package"),
      topProcesses = decodeList(TopProcess.serializer(), stringOrNull("top_processes_json")),
    )

  private fun AppPowerUsage.toValues() =
    ContentValues().apply {
      put("cycle_id", cycleId)
      put("uid", uid)
      put("package_name", packageName)
      put("process_name", processName)
      put("display_label", displayLabel)
      put("is_system", isSystem)
      put("estimated_mah", estimatedMah)
      put("drain_share_pct", drainSharePct)
      put("fg_cpu_ms", fgCpuMs)
      put("bg_cpu_ms", bgCpuMs)
      put("wakelock_ms", wakelockMs)
      put("top_wakelocks_json", encodeList(NamedDuration.serializer(), topWakelocks))
      put("alarm_wakeups", alarmWakeups)
      put("job_ms", jobMs)
      put("mobile_bytes", mobileBytes)
      put("wifi_bytes", wifiBytes)
      put("background_bytes", backgroundBytes)
      put("fg_time_ms", fgTimeMs)
      put("bg_time_ms", bgTimeMs)
      put("proc_cpu_ticks", procCpuTicks)
      put("peak_battery_temp_c", peakBatteryTempC)
      put("peak_cpu_temp_c", peakCpuTempC)
    }

  private fun Cursor.toAppUsage() =
    AppPowerUsage(
      cycleId = long("cycle_id"),
      uid = int("uid"),
      packageName = stringOrNull("package_name"),
      processName = stringOrNull("process_name").orEmpty(),
      displayLabel = stringOrNull("display_label"),
      isSystem = boolean("is_system"),
      estimatedMah = double("estimated_mah"),
      drainSharePct = double("drain_share_pct"),
      fgCpuMs = long("fg_cpu_ms"),
      bgCpuMs = long("bg_cpu_ms"),
      wakelockMs = long("wakelock_ms"),
      topWakelocks = decodeList(NamedDuration.serializer(), stringOrNull("top_wakelocks_json")),
      alarmWakeups = int("alarm_wakeups"),
      jobMs = long("job_ms"),
      mobileBytes = long("mobile_bytes"),
      wifiBytes = long("wifi_bytes"),
      backgroundBytes = long("background_bytes"),
      fgTimeMs = long("fg_time_ms"),
      bgTimeMs = long("bg_time_ms"),
      procCpuTicks = long("proc_cpu_ticks"),
      peakBatteryTempC = doubleOrNull("peak_battery_temp_c"),
      peakCpuTempC = doubleOrNull("peak_cpu_temp_c"),
    )

  private fun Cursor.toAnomaly() =
    BatteryAnomaly(
      id = long("id"),
      cycleId = long("cycle_id"),
      detectedAtMs = long("detected_at_ms"),
      ruleId = AnomalyRule.valueOf(string("rule_id")),
      severity = AnomalySeverity.valueOf(string("severity")),
      uid = intOrNull("uid"),
      packageName = stringOrNull("package_name"),
      processName = stringOrNull("process_name"),
      displayName = stringOrNull("display_name"),
      title = string("title"),
      plainSummary = string("plain_summary"),
      actionHint = string("action_hint"),
      evidence =
        runCatching { json.decodeFromString(JsonObject.serializer(), string("evidence_json")) }.getOrDefault(JsonObject(emptyMap())),
    )

  private fun Cursor.string(name: String): String = getString(getColumnIndexOrThrow(name))

  private fun Cursor.stringOrNull(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }

  private fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))

  private fun Cursor.longOrNull(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }

  private fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))

  private fun Cursor.intOrNull(name: String): Int? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getInt(it) }

  private fun Cursor.double(name: String): Double = getDouble(getColumnIndexOrThrow(name))

  private fun Cursor.doubleOrNull(name: String): Double? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getDouble(it) }

  private fun Cursor.boolean(name: String): Boolean = int(name) != 0

  // endregion

  companion object {
    const val DATABASE_NAME = "kernelman_battery.db"
    private const val tag = "BatteryDatabase"
    private const val VERSION = 2
    private const val MAX_PLUG_CHAIN = 500
    private val freqsSerializer = MapSerializer(String.serializer(), Long.serializer())

    /** Everything except the large counter blobs, which are only needed by the recorder. */
    private const val CYCLE_COLUMNS =
      "id, started_at_ms, ended_at_ms, status, start_pct, end_pct, start_charge_uah, end_charge_uah, charge_full_uah, " +
        "charge_full_design_uah, hardware_cycle_count, active_profile_id, active_profile_name, screen_on_ms, screen_off_ms, " +
        "deep_sleep_ms, awake_screen_off_ms, bypass_ms, charging_ms, top_up_count, discharge_pct_total, screen_on_drop_pct, " +
        "screen_off_drop_pct, avg_active_mw, avg_standby_mw, battery_temp_avg_c, battery_temp_peak_c, cpu_temp_avg_c, " +
        "cpu_temp_peak_c, skin_temp_peak_c, battery_warm_38_ms, battery_warm_42_ms, throttle_event_count, cpu_freq_residency_json"

    @Volatile private var instance: BatteryDatabase? = null

    fun get(context: Context): BatteryDatabase =
      instance ?: synchronized(this) { instance ?: BatteryDatabase(context.applicationContext).also { instance = it } }

    /** Must stay in step with the matching columns in [schema], which only runs for new installs. */
    internal val upgradeToVersion2 =
      listOf(
        "ALTER TABLE cycles ADD COLUMN cpu_freq_residency_json TEXT",
        "ALTER TABLE telemetry_samples ADD COLUMN screen_brightness INTEGER",
        "ALTER TABLE telemetry_samples ADD COLUMN refresh_rate_hz REAL",
        "ALTER TABLE telemetry_samples ADD COLUMN cpu_min_freqs_json TEXT",
        "ALTER TABLE telemetry_samples ADD COLUMN cpu_max_freqs_json TEXT",
        "ALTER TABLE telemetry_samples ADD COLUMN powerhal_min_boost TEXT",
      )

    internal val schema =
      listOf(
        """
        CREATE TABLE cycles (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          started_at_ms INTEGER NOT NULL, ended_at_ms INTEGER, status TEXT NOT NULL,
          start_pct INTEGER, end_pct INTEGER, start_charge_uah INTEGER, end_charge_uah INTEGER,
          charge_full_uah INTEGER, charge_full_design_uah INTEGER, hardware_cycle_count INTEGER,
          active_profile_id TEXT, active_profile_name TEXT,
          screen_on_ms INTEGER, screen_off_ms INTEGER, deep_sleep_ms INTEGER, awake_screen_off_ms INTEGER,
          bypass_ms INTEGER, charging_ms INTEGER, top_up_count INTEGER,
          discharge_pct_total REAL, screen_on_drop_pct REAL, screen_off_drop_pct REAL,
          avg_active_mw REAL, avg_standby_mw REAL,
          battery_temp_avg_c REAL, battery_temp_peak_c REAL, cpu_temp_avg_c REAL, cpu_temp_peak_c REAL, skin_temp_peak_c REAL,
          battery_warm_38_ms INTEGER, battery_warm_42_ms INTEGER, throttle_event_count INTEGER,
          baseline_stats_json TEXT, accumulated_stats_json TEXT, latest_stats_json TEXT,
          cpu_freq_residency_json TEXT
        )
        """,
        "CREATE INDEX idx_cycles_started_at ON cycles(started_at_ms DESC)",
        """
        CREATE TABLE plug_sessions (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          cycle_id INTEGER REFERENCES cycles(id) ON DELETE CASCADE,
          started_at_ms INTEGER NOT NULL, ended_at_ms INTEGER,
          kind TEXT NOT NULL, ended_cycle INTEGER NOT NULL DEFAULT 0,
          start_pct INTEGER, end_pct INTEGER, delta_pct INTEGER,
          start_charge_uah INTEGER, end_charge_uah INTEGER, charger_type TEXT,
          avg_watts REAL, peak_watts REAL, avg_battery_temp_c REAL, peak_battery_temp_c REAL, peak_cpu_temp_c REAL
        )
        """,
        "CREATE INDEX idx_plug_sessions_cycle ON plug_sessions(cycle_id, started_at_ms)",
        "CREATE INDEX idx_plug_sessions_started ON plug_sessions(started_at_ms DESC)",
        """
        CREATE TABLE telemetry_samples (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          cycle_id INTEGER REFERENCES cycles(id) ON DELETE CASCADE,
          ts_ms INTEGER NOT NULL, trigger TEXT NOT NULL,
          capacity_pct INTEGER, charge_uah INTEGER, voltage_mv INTEGER, current_ma INTEGER, power_mw INTEGER,
          battery_temp_c REAL, cpu_temp_c REAL, cpu_temp_avg_c REAL, skin_temp_c REAL,
          is_throttling INTEGER NOT NULL DEFAULT 0,
          screen_on INTEGER NOT NULL, usb_online INTEGER NOT NULL, is_charging INTEGER NOT NULL, is_bypass INTEGER NOT NULL,
          elapsed_realtime_ms INTEGER, uptime_ms INTEGER, boot_count INTEGER,
          foreground_package TEXT, top_processes_json TEXT,
          screen_brightness INTEGER, refresh_rate_hz REAL, cpu_min_freqs_json TEXT, cpu_max_freqs_json TEXT, powerhal_min_boost TEXT
        )
        """,
        "CREATE INDEX idx_samples_cycle_ts ON telemetry_samples(cycle_id, ts_ms)",
        "CREATE INDEX idx_samples_ts ON telemetry_samples(ts_ms)",
        """
        CREATE TABLE app_usage_snapshots (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE,
          uid INTEGER NOT NULL, package_name TEXT, process_name TEXT, display_label TEXT, is_system INTEGER NOT NULL,
          estimated_mah REAL, drain_share_pct REAL,
          fg_cpu_ms INTEGER, bg_cpu_ms INTEGER, wakelock_ms INTEGER, top_wakelocks_json TEXT,
          alarm_wakeups INTEGER, job_ms INTEGER, mobile_bytes INTEGER, wifi_bytes INTEGER, background_bytes INTEGER,
          fg_time_ms INTEGER, bg_time_ms INTEGER, proc_cpu_ticks INTEGER,
          peak_battery_temp_c REAL, peak_cpu_temp_c REAL
        )
        """,
        "CREATE UNIQUE INDEX idx_app_usage_cycle_uid ON app_usage_snapshots(cycle_id, uid, process_name)",
        """
        CREATE TABLE kernel_wakelocks (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE,
          kind TEXT NOT NULL, name TEXT NOT NULL, duration_ms INTEGER NOT NULL, count INTEGER NOT NULL
        )
        """,
        "CREATE INDEX idx_kwl_cycle ON kernel_wakelocks(cycle_id, duration_ms DESC)",
        """
        CREATE TABLE heat_spikes (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE,
          started_at_ms INTEGER NOT NULL, ended_at_ms INTEGER,
          peak_battery_temp_c REAL, peak_cpu_temp_c REAL,
          screen_on INTEGER NOT NULL, is_charging INTEGER NOT NULL, is_bypass INTEGER NOT NULL, throttling INTEGER NOT NULL,
          foreground_package TEXT, top_processes_json TEXT
        )
        """,
        "CREATE INDEX idx_heat_spikes_cycle ON heat_spikes(cycle_id, started_at_ms)",
        """
        CREATE TABLE anomalies (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          cycle_id INTEGER NOT NULL REFERENCES cycles(id) ON DELETE CASCADE,
          detected_at_ms INTEGER NOT NULL, rule_id TEXT NOT NULL, severity TEXT NOT NULL,
          uid INTEGER, package_name TEXT, process_name TEXT, display_name TEXT,
          title TEXT NOT NULL, plain_summary TEXT NOT NULL, action_hint TEXT NOT NULL, evidence_json TEXT NOT NULL
        )
        """,
        "CREATE INDEX idx_anomalies_cycle ON anomalies(cycle_id, severity)",
      ).map(String::trimIndent)
  }
}
