package com.example.kernelman.thermal

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

const val DefaultOverlayTextSizeSp = 11f
const val MinOverlayTextSizeSp = 8f
const val MaxOverlayTextSizeSp = 20f
const val DefaultOverlayIntervalMs = 1_000L
const val MinOverlayIntervalMs = 250L

fun clampOverlayTextSizeSp(sizeSp: Float): Float =
  sizeSp.coerceIn(MinOverlayTextSizeSp, MaxOverlayTextSizeSp)

fun clampOverlayIntervalMs(intervalMs: Long): Long =
  intervalMs.coerceAtLeast(MinOverlayIntervalMs)

enum class OverlayMetricItem(
  val shortLabel: String,
  val displayLabel: String,
) {
  CPU_TEMP("CPU", "CPU Temp"),
  CPU_LOAD("CPU%", "CPU Load"),
  GPU_TEMP("GPU", "GPU Temp"),
  GPU_LOAD("GPU%", "GPU Load"),
  GPU_CLOCK("GPU", "GPU Clock"),
  RAM_USAGE("RAM", "RAM Used"),
  BATTERY_TEMP("BAT", "Battery Temp"),
  BOARD_TEMP("BRD", "Board / Skin"),
  BATTERY_WATTS("PWR", "Battery Watts"),
  BATTERY_PERCENT("BATT", "Battery %"),
  BYPASS_STATUS("BYP", "Bypass Status"),
}

val DefaultOverlayItems: List<OverlayMetricItem> =
  listOf(
    OverlayMetricItem.CPU_TEMP,
    OverlayMetricItem.GPU_TEMP,
    OverlayMetricItem.BATTERY_TEMP,
    OverlayMetricItem.BOARD_TEMP,
    OverlayMetricItem.BATTERY_WATTS,
  )

data class OverlayPreferences(
  val selectedItems: List<OverlayMetricItem> = DefaultOverlayItems,
  val textSizeSp: Float = DefaultOverlayTextSizeSp,
  val useFahrenheit: Boolean = false,
  val intervalMs: Long = DefaultOverlayIntervalMs,
)

fun encodeOverlayItems(items: List<OverlayMetricItem>): String =
  items.distinct().joinToString(separator = ",") { it.name }

fun decodeOverlayItems(raw: String?): List<OverlayMetricItem> {
  if (raw.isNullOrBlank()) return DefaultOverlayItems
  val parsed =
    raw
      .split(',')
      .map(String::trim)
      .filter(String::isNotEmpty)
      .mapNotNull { token -> OverlayMetricItem.entries.firstOrNull { it.name == token } }
      .distinct()
  return parsed.ifEmpty { DefaultOverlayItems }
}

private const val OverlayPrefsDataStoreName = "thermal_overlay_prefs"
private val Context.thermalOverlayDataStore by preferencesDataStore(name = OverlayPrefsDataStoreName)

class OverlayPreferencesRepository(private val context: Context) {
  private companion object {
    const val tag = "OverlayPrefsRepo"
    val selectedItemsKey = stringPreferencesKey("overlay_selected_items")
    val textSizeSpKey = floatPreferencesKey("overlay_text_size_sp")
    val useFahrenheitKey = booleanPreferencesKey("overlay_use_fahrenheit")
    val intervalMsKey = longPreferencesKey("overlay_interval_ms")
  }

  val preferences: Flow<OverlayPreferences> =
    context.thermalOverlayDataStore.data
      .catch { throwable ->
        if (throwable is IOException) {
          Log.e(tag, "overlay prefs read failed", throwable)
          emit(emptyPreferences())
          return@catch
        }
        throw throwable
      }.map { prefs ->
        OverlayPreferences(
          selectedItems = decodeOverlayItems(prefs[selectedItemsKey]),
          textSizeSp = clampOverlayTextSizeSp(prefs[textSizeSpKey] ?: DefaultOverlayTextSizeSp),
          useFahrenheit = prefs[useFahrenheitKey] ?: false,
          intervalMs = clampOverlayIntervalMs(prefs[intervalMsKey] ?: DefaultOverlayIntervalMs),
        )
      }

  val selectedItems: Flow<List<OverlayMetricItem>> = preferences.map { it.selectedItems }

  suspend fun toggleItem(item: OverlayMetricItem) {
    context.thermalOverlayDataStore.edit { prefs ->
      val current = decodeOverlayItems(prefs[selectedItemsKey]).toMutableSet()
      if (item in current) {
        if (current.size <= 1) return@edit
        current.remove(item)
      } else {
        current.add(item)
      }
      val ordered = OverlayMetricItem.entries.filter { it in current }
      prefs[selectedItemsKey] = encodeOverlayItems(ordered)
    }
  }

  suspend fun setTextSizeSp(sizeSp: Float) {
    context.thermalOverlayDataStore.edit { prefs ->
      prefs[textSizeSpKey] = clampOverlayTextSizeSp(sizeSp)
    }
  }

  suspend fun setUseFahrenheit(useFahrenheit: Boolean) {
    context.thermalOverlayDataStore.edit { prefs ->
      prefs[useFahrenheitKey] = useFahrenheit
    }
  }

  suspend fun setIntervalMs(intervalMs: Long) {
    context.thermalOverlayDataStore.edit { prefs ->
      prefs[intervalMsKey] = clampOverlayIntervalMs(intervalMs)
    }
  }

  suspend fun resetDefaults() {
    context.thermalOverlayDataStore.edit { prefs ->
      prefs[selectedItemsKey] = encodeOverlayItems(DefaultOverlayItems)
      prefs[textSizeSpKey] = DefaultOverlayTextSizeSp
    }
  }
}
