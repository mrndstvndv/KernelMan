package com.example.kernelman.thermal

import android.service.quicksettings.Tile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OverlayTileTest {
  @Test
  fun `tile presentation reflects active, off, and missing permission states`() {
    val active = resolveOverlayTilePresentation(isRunning = true, canDrawOverlays = true)
    assertEquals(Tile.STATE_ACTIVE, active.tileState)
    assertEquals(OverlayTileSubtitle.ACTIVE, active.subtitle)

    // Even if permission state flickers, a running service reports active so user can stop it.
    val activeWithoutPerm = resolveOverlayTilePresentation(isRunning = true, canDrawOverlays = false)
    assertEquals(Tile.STATE_ACTIVE, activeWithoutPerm.tileState)
    assertEquals(OverlayTileSubtitle.ACTIVE, activeWithoutPerm.subtitle)

    val inactiveWithPerm = resolveOverlayTilePresentation(isRunning = false, canDrawOverlays = true)
    assertEquals(Tile.STATE_INACTIVE, inactiveWithPerm.tileState)
    assertEquals(OverlayTileSubtitle.OFF, inactiveWithPerm.subtitle)

    val inactiveWithoutPerm = resolveOverlayTilePresentation(isRunning = false, canDrawOverlays = false)
    assertEquals(Tile.STATE_INACTIVE, inactiveWithoutPerm.tileState)
    assertEquals(OverlayTileSubtitle.NEEDS_PERMISSION, inactiveWithoutPerm.subtitle)
  }

  @Test
  fun `overlay preferences defaults and interval clamping`() {
    val defaults = OverlayPreferences()
    assertFalse(defaults.useFahrenheit)
    assertEquals(DefaultOverlayIntervalMs, defaults.intervalMs)

    assertEquals(MinOverlayIntervalMs, clampOverlayIntervalMs(0L))
    assertEquals(MinOverlayIntervalMs, clampOverlayIntervalMs(100L))
    assertEquals(500L, clampOverlayIntervalMs(500L))
    assertEquals(5_000L, clampOverlayIntervalMs(5_000L))
  }
}
