package com.example.kernelman.thermal

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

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
}

val DefaultOverlayItems: List<OverlayMetricItem> =
  listOf(
    OverlayMetricItem.CPU_TEMP,
    OverlayMetricItem.GPU_TEMP,
    OverlayMetricItem.BATTERY_TEMP,
    OverlayMetricItem.BOARD_TEMP,
    OverlayMetricItem.BATTERY_WATTS,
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
  }

  val selectedItems: Flow<List<OverlayMetricItem>> =
    context.thermalOverlayDataStore.data
      .catch { throwable ->
        if (throwable is IOException) {
          Log.e(tag, "overlay prefs read failed", throwable)
          emit(emptyPreferences())
          return@catch
        }
        throw throwable
      }.map { preferences ->
        decodeOverlayItems(preferences[selectedItemsKey])
      }

  suspend fun toggleItem(item: OverlayMetricItem) {
    context.thermalOverlayDataStore.edit { preferences ->
      val current = decodeOverlayItems(preferences[selectedItemsKey]).toMutableSet()
      if (item in current) {
        if (current.size <= 1) return@edit
        current.remove(item)
      } else {
        current.add(item)
      }
      val ordered = OverlayMetricItem.entries.filter { it in current }
      preferences[selectedItemsKey] = encodeOverlayItems(ordered)
    }
  }

  suspend fun resetDefaults() {
    context.thermalOverlayDataStore.edit { preferences ->
      preferences[selectedItemsKey] = encodeOverlayItems(DefaultOverlayItems)
    }
  }
}
