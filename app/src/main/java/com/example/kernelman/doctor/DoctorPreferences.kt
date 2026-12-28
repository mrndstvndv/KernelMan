package com.example.kernelman.doctor

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private const val DoctorPrefsDataStoreName = "system_doctor_prefs"
private val Context.systemDoctorDataStore by preferencesDataStore(name = DoctorPrefsDataStoreName)

internal fun encodeMitigationIds(ids: Collection<String>): String =
  ids
    .map(String::trim)
    .filter { it.isNotEmpty() && DoctorMitigations.findById(it) != null }
    .distinct()
    .sorted()
    .joinToString(separator = ",")

internal fun decodeMitigationIds(raw: String?): Set<String> {
  if (raw.isNullOrBlank()) return emptySet()
  return raw
    .split(',')
    .map(String::trim)
    .filter { it.isNotEmpty() && DoctorMitigations.findById(it) != null }
    .toSet()
}

class DoctorPreferencesRepository(private val context: Context) {
  private companion object {
    const val tag = "DoctorPrefsRepo"
    val stopOnBootIdsKey = stringPreferencesKey("doctor_stop_on_boot_ids")
    val bootApplyTimeKey = longPreferencesKey("doctor_boot_apply_time_ms")
    val bootApplyResultKey = stringPreferencesKey("doctor_boot_apply_result")
    val bootApplyMessageKey = stringPreferencesKey("doctor_boot_apply_message")
  }

  val preferences: Flow<DoctorPreferencesState> =
    context.systemDoctorDataStore.data
      .catch { throwable ->
        if (throwable is IOException) {
          Log.e(tag, "system doctor prefs read failed", throwable)
          emit(emptyPreferences())
          return@catch
        }
        throw throwable
      }.map { prefs ->
        val result =
          prefs[bootApplyResultKey]?.let { raw ->
            DoctorBootApplyResult.entries.firstOrNull { it.name == raw }
          }
        DoctorPreferencesState(
          stopOnBootMitigationIds = decodeMitigationIds(prefs[stopOnBootIdsKey]),
          bootApplyStatus =
            DoctorBootApplyStatus(
              lastAttemptAtEpochMs = prefs[bootApplyTimeKey],
              lastResult = result,
              lastMessage = prefs[bootApplyMessageKey],
            ),
        )
      }

  suspend fun setStopOnBoot(
    mitigationId: String,
    enabled: Boolean,
  ) {
    if (DoctorMitigations.findById(mitigationId) == null) return
    context.systemDoctorDataStore.edit { prefs ->
      val current = decodeMitigationIds(prefs[stopOnBootIdsKey]).toMutableSet()
      if (enabled) {
        current.add(mitigationId)
      } else {
        current.remove(mitigationId)
      }
      prefs[stopOnBootIdsKey] = encodeMitigationIds(current)
    }
  }

  suspend fun setBootApplyStatus(status: DoctorBootApplyStatus) {
    context.systemDoctorDataStore.edit { prefs ->
      status.lastAttemptAtEpochMs?.let { prefs[bootApplyTimeKey] = it } ?: prefs.remove(bootApplyTimeKey)
      status.lastResult?.let { prefs[bootApplyResultKey] = it.name } ?: prefs.remove(bootApplyResultKey)
      status.lastMessage?.let { prefs[bootApplyMessageKey] = it } ?: prefs.remove(bootApplyMessageKey)
    }
  }
}
