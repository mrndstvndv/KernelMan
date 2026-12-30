package com.example.kernelman.cpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuCeilingTest {
  @Test
  fun `ceiling covers every cpu of the policy and nothing else`() {
    assertEquals("3:1920000 4:1920000 5:1920000 6:1920000", CpuPolicyApi.ceilingValue(listOf(3, 4, 5, 6), 1_920_000))
    assertEquals("7:2150400", CpuPolicyApi.ceilingValue(listOf(7), 2_150_400))
  }

  @Test
  fun `no ceiling without known cpus`() = assertNull(CpuPolicyApi.ceilingValue(emptyList(), 1_920_000))

  @Test
  fun `live caps parse and skip unreadable policies`() {
    assertEquals(mapOf("policy0" to 1_593_600L, "policy7" to 2_150_400L), CpuPolicyApi.parseMaxFreqs("policy0 1593600\npolicy3 \npolicy7 2150400"))
  }
}
