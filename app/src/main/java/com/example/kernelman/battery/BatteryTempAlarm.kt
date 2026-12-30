package com.example.kernelman.battery

/** Fires once when the battery reaches the limit, then stays quiet until it has clearly cooled down. */
class BatteryTempAlarm {
  private var armed = true
  private var lastLimitC: Int? = null

  /** Returns true when an alert is due. A null [limitC] means the alert is off. */
  fun onReading(tempC: Double, limitC: Int?): Boolean {
    // A new limit is a new question, even if the old one already fired.
    if (limitC != lastLimitC) armed = true
    lastLimitC = limitC
    if (limitC == null) return false
    if (tempC <= limitC - REARM_BELOW_C) armed = true
    if (!armed || tempC < limitC) return false
    armed = false
    return true
  }

  companion object {
    const val REARM_BELOW_C = 2.0
  }
}
