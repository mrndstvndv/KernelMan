package com.example.kernelman.profile

/** How the CPU caps in effect right now compare with the profile that was last applied. */
enum class ProfileLiveStatus { IN_EFFECT, THROTTLED, OVERRIDDEN }

/** Returns null when none of the profile's policies could be read. A raised cap outranks a lowered one. */
fun profileLiveStatus(profile: CpuProfile, liveMaxFreqsKhz: Map<String, Long>): ProfileLiveStatus? {
  val differences = profile.policies.mapNotNull { policy -> liveMaxFreqsKhz[policy.policyName]?.compareTo(policy.maxFreqKhz) }
  return when {
    differences.isEmpty() -> null
    differences.any { it > 0 } -> ProfileLiveStatus.OVERRIDDEN
    differences.any { it < 0 } -> ProfileLiveStatus.THROTTLED
    else -> ProfileLiveStatus.IN_EFFECT
  }
}
