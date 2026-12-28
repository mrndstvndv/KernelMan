package com.example.kernelman.doctor

enum class DoctorSeverity {
  OK,
  WATCH,
  HIGH,
}

enum class VendorServiceState(val label: String) {
  ABSENT("Not present"),
  RUNNING("Running"),
  STOPPED("Stopped"),
  RESTARTING("Restarting"),
  UNKNOWN("Unknown"),
  ;

  val isPresent: Boolean
    get() = this != ABSENT

  val isRunning: Boolean
    get() = this == RUNNING || this == RESTARTING
}

data class VendorServiceMitigation(
  val id: String,
  val title: String,
  val serviceName: String,
  val description: String,
  val sideEffects: String,
  val detectionHint: String,
  val signalTokens: List<String> = emptyList(),
)

data class MitigationVerification(
  val targetState: VendorServiceState,
  val confirmedState: VendorServiceState,
  val beforeCompositorCpuPct: Double? = null,
  val afterCompositorCpuPct: Double? = null,
  val beforeSurfaceFlingerCpuPct: Double? = null,
  val afterSurfaceFlingerCpuPct: Double? = null,
  val measuredAtMs: Long = 0L,
) {
  val stateMatched: Boolean
    get() = confirmedState == targetState
}

data class MitigationLiveStatus(
  val mitigation: VendorServiceMitigation,
  val state: VendorServiceState,
  val applyOnBoot: Boolean = false,
  val triggeredByScan: Boolean = false,
  val lastVerification: MitigationVerification? = null,
)

data class LogcatChatterEntry(
  val uid: String,
  val processName: String,
  val sizeBytes: Long,
  val prunedCount: Long = 0L,
)

data class LogcatTagCount(
  val tag: String,
  val count: Int,
)

data class LogcatChatterReport(
  val chattiestEntries: List<LogcatChatterEntry> = emptyList(),
  val topRecentTags: List<LogcatTagCount> = emptyList(),
  val recentLineCount: Int = 0,
  val recentSpanSeconds: Double? = null,
  val recentLinesPerSecond: Double? = null,
  val detectedSpamPatterns: List<String> = emptyList(),
  val severity: DoctorSeverity = DoctorSeverity.OK,
)

data class HighRefreshRateLayer(
  val name: String,
  val vote: String,
  val frameRect: String? = null,
)

data class DisplayHealthReport(
  val surfaceFlingerCpuPct: Double? = null,
  val composerCpuPct: Double? = null,
  val composerProcessName: String? = null,
  val highRateLayers: List<HighRefreshRateLayer> = emptyList(),
  val severity: DoctorSeverity = DoctorSeverity.OK,
)

data class ActiveSensorConnection(
  val packageName: String,
  val pid: Int? = null,
  val uid: Int? = null,
  val sensorName: String,
  val sensorHandle: String? = null,
  val requestedRateHz: Double? = null,
  val isAmbientLight: Boolean = false,
)

data class ActiveSensorsReport(
  val connections: List<ActiveSensorConnection> = emptyList(),
  val severity: DoctorSeverity = DoctorSeverity.OK,
)

data class DoctorScanSnapshot(
  val scannedAtMs: Long,
  val logcat: LogcatChatterReport = LogcatChatterReport(),
  val display: DisplayHealthReport = DisplayHealthReport(),
  val sensors: ActiveSensorsReport = ActiveSensorsReport(),
) {
  val overallSeverity: DoctorSeverity
    get() = maxOf(logcat.severity, display.severity, sensors.severity)
}

enum class DoctorBootApplyResult {
  SUCCESS,
  FAILED,
  SKIPPED,
}

data class DoctorBootApplyStatus(
  val lastAttemptAtEpochMs: Long? = null,
  val lastResult: DoctorBootApplyResult? = null,
  val lastMessage: String? = null,
)

data class DoctorPreferencesState(
  val stopOnBootMitigationIds: Set<String> = emptySet(),
  val bootApplyStatus: DoctorBootApplyStatus = DoctorBootApplyStatus(),
)

data class DisplayCpuSample(
  val surfaceFlingerCpuPct: Double? = null,
  val composerCpuPct: Double? = null,
  val composerProcessName: String? = null,
)
