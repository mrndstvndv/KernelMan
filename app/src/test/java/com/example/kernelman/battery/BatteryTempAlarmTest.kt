package com.example.kernelman.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTempAlarmTest {
  private val alarm = BatteryTempAlarm()

  private fun alerts(limitC: Int?, vararg temps: Double) = temps.map { alarm.onReading(it, limitC) }

  @Test
  fun `fires on reaching the limit exactly and only once`() {
    assertEquals(listOf(false, true, false, false), alerts(38, 37.9, 38.0, 38.4, 39.5))
  }

  @Test
  fun `hovering around the limit does not repeat the alert`() {
    assertEquals(listOf(true, false, false, false), alerts(38, 38.0, 37.5, 36.1, 38.2))
  }

  @Test
  fun `cooling two degrees below the limit re-arms it`() {
    assertEquals(listOf(true, false, true), alerts(38, 38.0, 36.0, 38.0))
  }

  @Test
  fun `changing the limit while hot alerts again only if the new limit is reached`() {
    assertTrue(alarm.onReading(39.0, 38))
    assertFalse(alarm.onReading(39.0, 42))
    assertTrue(alarm.onReading(39.0, 37))
  }

  @Test
  fun `off never fires and turning it on while hot does`() {
    assertFalse(alarm.onReading(45.0, null))
    assertTrue(alarm.onReading(45.0, 38))
  }
}
