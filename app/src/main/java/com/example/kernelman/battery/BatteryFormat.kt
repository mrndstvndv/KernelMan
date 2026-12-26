package com.example.kernelman.battery

import java.util.Locale

/** Compact, locale-stable formatting shared by the UI, notification, anomaly text and exports. */
object BatteryFormat {
  fun duration(ms: Long): String {
    val totalMinutes = ms.coerceAtLeast(0L) / 60_000L
    val days = totalMinutes / 1_440L
    val hours = totalMinutes / 60L % 24L
    val minutes = totalMinutes % 60L
    return when {
      days > 0L -> "${days}d ${hours}h"
      hours > 0L -> "${hours}h ${minutes}m"
      ms in 1L until 60_000L -> "${ms / 1_000L}s"
      else -> "${minutes}m"
    }
  }

  fun decimal(value: Double, digits: Int = 1): String = String.format(Locale.US, "%.${digits}f", value)

  fun rate(pctPerHour: Double): String = "${decimal(pctPerHour)}%/hr"

  fun temp(celsius: Double): String = "${decimal(celsius)}°C"

  fun watts(watts: Double): String = "${decimal(watts)} W"

  fun mah(mah: Double): String = if (mah < 10.0) "${decimal(mah)} mAh" else "${decimal(mah, 0)} mAh"

  fun share(pct: Double): String = if (pct in 0.0..0.95) "<1%" else "${decimal(pct, 0)}%"

  fun frequency(khz: Long): String = if (khz >= 1_000_000L) "${decimal(khz / 1e6, 2)} GHz" else "${decimal(khz / 1e3, 0)} MHz"

  fun bytes(bytes: Long): String =
    when {
      bytes >= 1_000_000_000L -> "${decimal(bytes / 1e9)} GB"
      bytes >= 1_000_000L -> "${decimal(bytes / 1e6, 0)} MB"
      bytes >= 1_000L -> "${decimal(bytes / 1e3, 0)} KB"
      else -> "$bytes B"
    }
}
