package com.example.kernelman.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileLiveStatusTest {
  private val daily =
    CpuProfile(
      id = "daily",
      name = "daily",
      createdAtEpochMs = 0L,
      updatedAtEpochMs = 0L,
      policies =
        listOf(
          CpuProfilePolicy(policyName = "policy3", minFreqKhz = 480_000, maxFreqKhz = 1_920_000, governor = "walt"),
          CpuProfilePolicy(policyName = "policy7", minFreqKhz = 480_000, maxFreqKhz = 2_150_400, governor = "walt"),
        ),
    )

  private fun status(policy3: Long, policy7: Long) = profileLiveStatus(daily, mapOf("policy3" to policy3, "policy7" to policy7))

  @Test
  fun `matching caps are in effect`() = assertEquals(ProfileLiveStatus.IN_EFFECT, status(1_920_000, 2_150_400))

  @Test
  fun `lower caps mean the phone is throttled`() = assertEquals(ProfileLiveStatus.THROTTLED, status(1_593_600, 1_459_200))

  @Test
  fun `any raised cap means overridden`() {
    assertEquals(ProfileLiveStatus.OVERRIDDEN, status(2_188_800, 2_304_000))
    assertEquals(ProfileLiveStatus.OVERRIDDEN, status(1_593_600, 2_304_000))
  }

  @Test
  fun `unreadable caps are unknown`() = assertNull(profileLiveStatus(daily, emptyMap()))
}
