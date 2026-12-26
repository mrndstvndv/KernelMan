package com.example.kernelman.profile

import android.util.Log
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.cpu.CpuPolicyApi
import com.example.kernelman.gpu.GpuPolicy
import com.example.kernelman.gpu.GpuPolicyApi
import com.example.kernelman.powerhint.TouchBoostApi
import com.example.kernelman.powerhint.TouchBoostError
import com.example.kernelman.powerhint.TouchBoostException

class KernelProfileApplier(private val profileRepository: CpuProfileRepository) {
  private companion object {
    const val tag = "KernelProfileApplier"
  }

  suspend fun apply(profile: CpuProfile) {
    val currentCpuPolicies = if (profile.policies.isNotEmpty()) CpuPolicyApi.loadPolicies() else emptyList()
    val currentGpuPolicies = if (profile.gpuPolicies.isNotEmpty()) GpuPolicyApi.loadPolicies() else emptyList()
    val compatibilityIssue = findProfileCompatibilityIssue(profile, currentCpuPolicies, currentGpuPolicies)
    if (compatibilityIssue != null) throw IllegalArgumentException(compatibilityIssue)

    applyCpuPolicies(profile, currentCpuPolicies)
    applyGpuPolicies(profile, currentGpuPolicies)
    applyTouchBoost(profile, currentCpuPolicies)
    profileRepository.setLastApplied(profile.id, System.currentTimeMillis())
  }

  private suspend fun applyCpuPolicies(profile: CpuProfile, currentCpuPolicies: List<CpuPolicy>) {
    for (savedPolicy in profile.policies) {
      val currentPolicy =
        currentCpuPolicies.firstOrNull { it.name == savedPolicy.policyName }
          ?: throw IllegalArgumentException("CPU policy ${savedPolicy.policyName} is no longer available.")

      CpuPolicyApi.applyPolicy(currentPolicy, savedPolicy.minFreqKhz, savedPolicy.maxFreqKhz, savedPolicy.governor)
    }
  }

  /** Runs last: a phone without a compatible PowerHAL should still get the rest of the profile. */
  private suspend fun applyTouchBoost(profile: CpuProfile, currentCpuPolicies: List<CpuPolicy>) {
    val touchBoost = profile.touchBoost ?: return
    try {
      TouchBoostApi.apply(touchBoost, currentCpuPolicies.ifEmpty { CpuPolicyApi.loadPolicies() })
    } catch (exception: TouchBoostException) {
      if (exception.error !is TouchBoostError.Unsupported) throw exception
      Log.w(tag, "Skipping Touch Boost for ${profile.name}: ${exception.error.summary}")
    }
  }

  private suspend fun applyGpuPolicies(profile: CpuProfile, currentGpuPolicies: List<GpuPolicy>) {
    for (savedPolicy in profile.gpuPolicies) {
      val currentPolicy =
        currentGpuPolicies.firstOrNull { it.name == savedPolicy.policyName }
          ?: throw IllegalArgumentException("GPU policy ${savedPolicy.policyName} is no longer available.")

      GpuPolicyApi.applyPolicy(
        policy = currentPolicy,
        minFreqHz = savedPolicy.minFreqHz,
        maxFreqHz = savedPolicy.maxFreqHz,
        governor = savedPolicy.governor,
        defaultPowerLevel = savedPolicy.defaultPowerLevel,
      )
    }
  }
}
