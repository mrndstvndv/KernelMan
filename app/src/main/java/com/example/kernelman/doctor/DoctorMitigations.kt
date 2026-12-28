package com.example.kernelman.doctor

object DoctorMitigations {
  const val ID_XIAOMI_CITSENSOR = "xiaomi_citsensorservice"

  private val validServiceNameRegex = Regex("^[A-Za-z0-9_.-]+$")

  val all: List<VendorServiceMitigation> =
    listOf(
      VendorServiceMitigation(
        id = ID_XIAOMI_CITSENSOR,
        title = "Xiaomi Under-Display ALS / CWB Daemon",
        serviceName = "citsensorservice",
        description =
          "Stops Xiaomi's factory/display ALS helper daemon (citsensorservice), which can trigger " +
            "5×/sec SDM Concurrent Writeback (CWB) captures in display.composer-service and heavy " +
            "libsensor-parseRGB logcat chatter when displayfeature_aidl-service keeps the ambient light sensor open.",
        sideEffects =
          "Auto-brightness and sunlight mode ALS readings will not subtract OLED pixel glow while stopped " +
            "(safe if Auto-Brightness is OFF). Fingerprint, gyro, accelerometer, and proximity sensors are unaffected. " +
            "display.composer-service may log a harmless 1×/sec binder lookup warning. Reverts automatically on reboot " +
            "unless Stop on boot is enabled.",
        detectionHint =
          "Shown when init.svc.citsensorservice exists. Look for high display.composer-service CPU, " +
            "libsensor-parseRGB or SDM CWB logcat spam, or an ambient light sensor held open by displayfeature_aidl-service.",
        signalTokens =
          listOf(
            "citsensorservice",
            "libsensor-parseRGB",
            "displayfeature_aidl",
            "tsl2522",
            "CWB",
            "composer-service",
          ),
      ),
    )

  fun findById(id: String): VendorServiceMitigation? = all.firstOrNull { it.id == id }

  fun isValidServiceName(serviceName: String): Boolean =
    serviceName.isNotEmpty() && !serviceName.contains("..") && validServiceNameRegex.matches(serviceName)

  fun matchesScan(
    mitigation: VendorServiceMitigation,
    scan: DoctorScanSnapshot?,
  ): Boolean {
    if (scan == null || mitigation.signalTokens.isEmpty()) return false
    val tokens = mitigation.signalTokens.map { it.lowercase() }
    fun containsAny(text: String): Boolean {
      val lower = text.lowercase()
      return tokens.any { lower.contains(it) }
    }

    val logcatMatch =
      scan.logcat.detectedSpamPatterns.any(::containsAny) ||
        scan.logcat.topRecentTags.any { it.count >= 5 && containsAny(it.tag) } ||
        scan.logcat.chattiestEntries.any { it.sizeBytes >= 500_000L && containsAny(it.processName) }

    val displayMatch =
      (scan.display.composerCpuPct ?: 0.0) >= 15.0 &&
        scan.display.composerProcessName?.let(::containsAny) == true

    val sensorMatch =
      scan.sensors.connections.any { connection ->
        connection.isAmbientLight &&
          (containsAny(connection.packageName) || containsAny(connection.sensorName))
      }

    return logcatMatch || displayMatch || sensorMatch
  }
}
