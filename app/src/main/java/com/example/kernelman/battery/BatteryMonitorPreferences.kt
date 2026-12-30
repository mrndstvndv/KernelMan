package com.example.kernelman.battery

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.batteryMonitorDataStore by preferencesDataStore(name = "battery_monitor_prefs")

class BatteryMonitorPreferences(private val context: Context) {
  private companion object {
    const val tag = "BatteryMonitorPrefs"
    val monitoringEnabledKey = booleanPreferencesKey("monitoring_enabled")
    val startOnBootKey = booleanPreferencesKey("start_on_boot")
    val alertsEnabledKey = booleanPreferencesKey("alerts_enabled")
    val tempAlertEnabledKey = booleanPreferencesKey("temp_alert_enabled")
    val tempAlertCKey = intPreferencesKey("temp_alert_c")
    val meaningfulChargeDeltaKey = intPreferencesKey("meaningful_charge_delta_pct")
    val retentionDaysKey = intPreferencesKey("retention_days")
  }

  val preferences: Flow<MonitorPreferences> =
    context.batteryMonitorDataStore.data
      .catch { throwable ->
        if (throwable !is IOException) throw throwable
        Log.e(tag, "preferences read failed", throwable)
        emit(emptyPreferences())
      }.map { stored ->
        MonitorPreferences(
          monitoringEnabled = stored[monitoringEnabledKey] ?: false,
          startOnBoot = stored[startOnBootKey] ?: true,
          alertsEnabled = stored[alertsEnabledKey] ?: false,
          tempAlertEnabled = stored[tempAlertEnabledKey] ?: true,
          tempAlertC = (stored[tempAlertCKey] ?: DEFAULT_TEMP_ALERT_C).coerceIn(TEMP_ALERT_RANGE_C),
          meaningfulChargeDeltaPct = (stored[meaningfulChargeDeltaKey] ?: DEFAULT_MEANINGFUL_CHARGE_DELTA_PCT).coerceIn(5, 50),
          retentionDays = (stored[retentionDaysKey] ?: 0).coerceAtLeast(0),
        )
      }

  suspend fun setMonitoringEnabled(enabled: Boolean) {
    context.batteryMonitorDataStore.edit { it[monitoringEnabledKey] = enabled }
  }

  suspend fun setStartOnBoot(enabled: Boolean) {
    context.batteryMonitorDataStore.edit { it[startOnBootKey] = enabled }
  }

  suspend fun setAlertsEnabled(enabled: Boolean) {
    context.batteryMonitorDataStore.edit { it[alertsEnabledKey] = enabled }
  }

  suspend fun setTempAlertEnabled(enabled: Boolean) {
    context.batteryMonitorDataStore.edit { it[tempAlertEnabledKey] = enabled }
  }

  suspend fun setTempAlertC(celsius: Int) {
    context.batteryMonitorDataStore.edit { it[tempAlertCKey] = celsius.coerceIn(TEMP_ALERT_RANGE_C) }
  }

  suspend fun setMeaningfulChargeDeltaPct(deltaPct: Int) {
    context.batteryMonitorDataStore.edit { it[meaningfulChargeDeltaKey] = deltaPct.coerceIn(5, 50) }
  }

  suspend fun setRetentionDays(days: Int) {
    context.batteryMonitorDataStore.edit { it[retentionDaysKey] = days.coerceAtLeast(0) }
  }
}
