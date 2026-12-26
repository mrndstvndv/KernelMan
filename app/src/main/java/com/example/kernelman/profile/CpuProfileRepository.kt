package com.example.kernelman.profile

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.kernelman.swap.SwapApplyResult
import com.example.kernelman.swap.SwapApplyStatus
import com.example.kernelman.swap.SwapSettings
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val DataStoreName = "cpu_profiles"
private val Context.cpuProfileDataStore by preferencesDataStore(name = DataStoreName)

class CpuProfileRepository(private val context: Context) {
  private companion object {
    const val tag = "CpuProfileRepository"
    val profilesJsonKey = stringPreferencesKey("cpu_profiles_json")
    val lastAppliedProfileIdKey = stringPreferencesKey("last_applied_profile_id")
    val lastAppliedAtEpochMsKey = longPreferencesKey("last_applied_at_epoch_ms")
    val bootApplyEnabledKey = booleanPreferencesKey("boot_apply_enabled")
    val bootApplyDelaySecondsKey = intPreferencesKey("boot_apply_delay_seconds")
    val bootProfileModeKey = stringPreferencesKey("boot_profile_mode")
    val bootProfileIdKey = stringPreferencesKey("boot_profile_id")
    val bootApplyLastAttemptAtEpochMsKey = longPreferencesKey("boot_apply_last_attempt_at_epoch_ms")
    val bootApplyLastResultKey = stringPreferencesKey("boot_apply_last_result")
    val bootApplyLastMessageKey = stringPreferencesKey("boot_apply_last_message")
    val swapDisableAtBootKey = booleanPreferencesKey("swap_disable_at_boot")
    val swapApplyLastAttemptAtEpochMsKey = longPreferencesKey("swap_apply_last_attempt_at_epoch_ms")
    val swapApplyLastResultKey = stringPreferencesKey("swap_apply_last_result")
    val swapApplyLastMessageKey = stringPreferencesKey("swap_apply_last_message")
  }

  private val json = Json { ignoreUnknownKeys = true }

  val state: Flow<CpuProfileState> =
    context.cpuProfileDataStore.data
      .catch { throwable ->
        if (throwable is IOException) {
          Log.e(tag, "state read failed", throwable)
          emit(emptyPreferences())
          return@catch
        }
        throw throwable
      }.map(::toState)

  suspend fun createProfile(name: String, snapshot: KernelProfileSnapshot): CpuProfile {
    require(snapshot.cpuPolicies.isNotEmpty() || snapshot.gpuPolicies.isNotEmpty()) {
      "Profile must contain at least one CPU or GPU setting."
    }

    var createdProfile: CpuProfile? = null
    context.cpuProfileDataStore.edit { preferences ->
      val store = readStore(preferences)
      val validatedName = validateName(store.profiles, name)
      val now = System.currentTimeMillis()
      val profile =
        CpuProfile(
          id = UUID.randomUUID().toString(),
          name = validatedName,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
          policies = snapshot.cpuPolicies,
          gpuPolicies = snapshot.gpuPolicies,
          touchBoost = snapshot.touchBoost,
        )

      writeStore(preferences, store.copy(profiles = store.profiles + profile))
      createdProfile = profile
    }

    return createdProfile ?: error("Failed to create profile")
  }

  suspend fun updateProfile(profileId: String, snapshot: KernelProfileSnapshot) {
    require(snapshot.cpuPolicies.isNotEmpty() || snapshot.gpuPolicies.isNotEmpty()) {
      "Profile must contain at least one CPU or GPU setting."
    }

    context.cpuProfileDataStore.edit { preferences ->
      val store = readStore(preferences)
      val index = store.profiles.indexOfFirst { it.id == profileId }
      if (index == -1) throw IllegalArgumentException("Profile not found")

      val currentProfile = store.profiles[index]
      val updatedProfile =
        currentProfile.copy(
          updatedAtEpochMs = System.currentTimeMillis(),
          policies = snapshot.cpuPolicies,
          gpuPolicies = snapshot.gpuPolicies,
          // Without a value the phone couldn't show the control, which is no reason to forget what was saved.
          touchBoost = snapshot.touchBoost ?: currentProfile.touchBoost,
        )

      writeStore(preferences, store.copy(profiles = store.profiles.toMutableList().apply { set(index, updatedProfile) }))
    }
  }

  suspend fun renameProfile(profileId: String, name: String) {
    context.cpuProfileDataStore.edit { preferences ->
      val store = readStore(preferences)
      val index = store.profiles.indexOfFirst { it.id == profileId }
      if (index == -1) throw IllegalArgumentException("Profile not found")

      val validatedName = validateName(store.profiles, name, profileId)
      val currentProfile = store.profiles[index]
      val renamedProfile = currentProfile.copy(name = validatedName, updatedAtEpochMs = System.currentTimeMillis())

      writeStore(preferences, store.copy(profiles = store.profiles.toMutableList().apply { set(index, renamedProfile) }))
    }
  }

  suspend fun deleteProfile(profileId: String) {
    context.cpuProfileDataStore.edit { preferences ->
      val store = readStore(preferences)
      val updatedProfiles = store.profiles.filterNot { it.id == profileId }
      if (updatedProfiles.size == store.profiles.size) throw IllegalArgumentException("Profile not found")

      writeStore(preferences, store.copy(profiles = updatedProfiles))

      if (preferences[lastAppliedProfileIdKey] == profileId) {
        preferences.remove(lastAppliedProfileIdKey)
        preferences.remove(lastAppliedAtEpochMsKey)
      }

      if (preferences[bootProfileIdKey] == profileId) {
        preferences[bootApplyEnabledKey] = false
        preferences.remove(bootProfileIdKey)
      }
    }
  }

  suspend fun setLastApplied(profileId: String, appliedAtEpochMs: Long) {
    context.cpuProfileDataStore.edit { preferences ->
      val store = readStore(preferences)
      if (store.profiles.none { it.id == profileId }) throw IllegalArgumentException("Profile not found")

      preferences[lastAppliedProfileIdKey] = profileId
      preferences[lastAppliedAtEpochMsKey] = appliedAtEpochMs
    }
  }

  suspend fun setBootApplyEnabled(enabled: Boolean) {
    context.cpuProfileDataStore.edit { preferences ->
      preferences[bootApplyEnabledKey] = enabled
    }
  }

  suspend fun setBootApplyDelaySeconds(delaySeconds: Int) {
    context.cpuProfileDataStore.edit { preferences ->
      preferences[bootApplyDelaySecondsKey] = clampProfileBootDelaySeconds(delaySeconds)
    }
  }

  suspend fun setBootProfileMode(mode: ProfileBootMode) {
    context.cpuProfileDataStore.edit { preferences ->
      preferences[bootProfileModeKey] = mode.name
    }
  }

  suspend fun setBootSpecificProfile(profileId: String?) {
    context.cpuProfileDataStore.edit { preferences ->
      if (profileId == null) {
        preferences.remove(bootProfileIdKey)
        return@edit
      }

      val store = readStore(preferences)
      if (store.profiles.none { it.id == profileId }) throw IllegalArgumentException("Profile not found")
      preferences[bootProfileIdKey] = profileId
    }
  }

  suspend fun setBootApplyStatus(status: ProfileBootApplyStatus) {
    context.cpuProfileDataStore.edit { preferences ->
      writeNullableLong(preferences, bootApplyLastAttemptAtEpochMsKey, status.lastAttemptAtEpochMs)
      writeNullableString(preferences, bootApplyLastResultKey, status.lastResult?.name)
      writeNullableString(preferences, bootApplyLastMessageKey, status.lastMessage)
    }
  }

  suspend fun setSwapDisableAtBoot(disabled: Boolean) {
    context.cpuProfileDataStore.edit { preferences ->
      preferences[swapDisableAtBootKey] = disabled
    }
  }

  suspend fun setSwapApplyStatus(status: SwapApplyStatus) {
    context.cpuProfileDataStore.edit { preferences ->
      writeNullableLong(preferences, swapApplyLastAttemptAtEpochMsKey, status.lastAttemptAtEpochMs)
      writeNullableString(preferences, swapApplyLastResultKey, status.lastResult?.name)
      writeNullableString(preferences, swapApplyLastMessageKey, status.lastMessage)
    }
  }

  private fun toState(preferences: Preferences): CpuProfileState {
    val store = readStore(preferences)
    return CpuProfileState(
      profiles = store.profiles.sortedByDescending(CpuProfile::updatedAtEpochMs),
      lastAppliedProfileId = preferences[lastAppliedProfileIdKey],
      lastAppliedAtEpochMs = preferences[lastAppliedAtEpochMsKey],
      bootSettings =
        ProfileBootSettings(
          enabled = preferences[bootApplyEnabledKey] ?: false,
          delaySeconds = clampProfileBootDelaySeconds(preferences[bootApplyDelaySecondsKey] ?: DefaultProfileBootDelaySeconds),
          mode = preferences[bootProfileModeKey].toProfileBootMode(),
          specificProfileId = preferences[bootProfileIdKey]?.takeIf { selectedProfileId ->
            store.profiles.any { it.id == selectedProfileId }
          },
        ),
      bootApplyStatus =
        ProfileBootApplyStatus(
          lastAttemptAtEpochMs = preferences[bootApplyLastAttemptAtEpochMsKey],
          lastResult = preferences[bootApplyLastResultKey].toProfileBootApplyResult(),
          lastMessage = preferences[bootApplyLastMessageKey]?.takeIf(String::isNotBlank),
        ),
      swapSettings = SwapSettings(disableAtBoot = preferences[swapDisableAtBootKey] ?: false),
      swapApplyStatus =
        SwapApplyStatus(
          lastAttemptAtEpochMs = preferences[swapApplyLastAttemptAtEpochMsKey],
          lastResult = preferences[swapApplyLastResultKey].toSwapApplyResult(),
          lastMessage = preferences[swapApplyLastMessageKey]?.takeIf(String::isNotBlank),
        ),
    )
  }

  private fun readStore(preferences: Preferences): CpuProfilesStore {
    val rawStore = preferences[profilesJsonKey].orEmpty()
    if (rawStore.isBlank()) return CpuProfilesStore()

    return runCatching { json.decodeFromString<CpuProfilesStore>(rawStore) }
      .onFailure { throwable -> Log.e(tag, "Failed to decode stored profiles", throwable) }
      .getOrDefault(CpuProfilesStore())
  }

  private fun writeStore(preferences: MutablePreferences, store: CpuProfilesStore) {
    preferences[profilesJsonKey] = json.encodeToString(store)
  }

  private fun writeNullableLong(preferences: MutablePreferences, key: Preferences.Key<Long>, value: Long?) {
    if (value == null) {
      preferences.remove(key)
      return
    }

    preferences[key] = value
  }

  private fun writeNullableString(preferences: MutablePreferences, key: Preferences.Key<String>, value: String?) {
    val normalizedValue = value?.trim().orEmpty()
    if (normalizedValue.isBlank()) {
      preferences.remove(key)
      return
    }

    preferences[key] = normalizedValue
  }

  private fun validateName(profiles: List<CpuProfile>, name: String, excludedProfileId: String? = null): String {
    val trimmedName = name.trim()
    if (trimmedName.isBlank()) throw IllegalArgumentException("Profile name is required")
    if (trimmedName.length > 40) throw IllegalArgumentException("Profile name must be 40 characters or less")

    val duplicateProfile =
      profiles.firstOrNull { profile ->
        profile.id != excludedProfileId && profile.name.equals(trimmedName, ignoreCase = true)
      }
    if (duplicateProfile != null) throw IllegalArgumentException("Profile name already exists")

    return trimmedName
  }

  private fun String?.toProfileBootMode(): ProfileBootMode = ProfileBootMode.entries.firstOrNull { it.name == this } ?: ProfileBootMode.LAST_APPLIED

  private fun String?.toProfileBootApplyResult(): ProfileBootApplyResult? = ProfileBootApplyResult.entries.firstOrNull { it.name == this }

  private fun String?.toSwapApplyResult(): SwapApplyResult? = SwapApplyResult.entries.firstOrNull { it.name == this }
}
