package com.example.kernelman.bypass

import android.service.quicksettings.Tile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BypassTileTest {
  @Test
  fun `tile presentation maps off, auto, manual, limit, and unavailable states`() {
    val unavailable = resolveBypassTilePresentation(status = null, isModuleActive = false)
    assertEquals(Tile.STATE_INACTIVE, unavailable.tileState)
    assertNull(unavailable.quickMode)
    assertEquals(BypassTileSubtitleKind.UNAVAILABLE, unavailable.subtitleKind)

    val off =
      resolveBypassTilePresentation(
        status = BypassStatus(mode = "off", autoGameBypass = 0),
        isModuleActive = true,
      )
    assertEquals(Tile.STATE_INACTIVE, off.tileState)
    assertEquals(BypassQuickMode.OFF, off.quickMode)
    assertEquals(BypassTileSubtitleKind.OFF, off.subtitleKind)

    val autoIdle =
      resolveBypassTilePresentation(
        status = BypassStatus(mode = "off", autoGameBypass = 1, bypassNow = 0, bypassActive = 0),
        isModuleActive = true,
      )
    assertEquals(Tile.STATE_ACTIVE, autoIdle.tileState)
    assertEquals(BypassQuickMode.AUTO, autoIdle.quickMode)
    assertEquals(BypassTileSubtitleKind.AUTO, autoIdle.subtitleKind)

    val autoActive =
      resolveBypassTilePresentation(
        status = BypassStatus(mode = "off", autoGameBypass = 1, bypassNow = 1),
        isModuleActive = true,
      )
    assertEquals(Tile.STATE_ACTIVE, autoActive.tileState)
    assertEquals(BypassQuickMode.AUTO, autoActive.quickMode)
    assertEquals(BypassTileSubtitleKind.AUTO_ACTIVE, autoActive.subtitleKind)

    val manualActive =
      resolveBypassTilePresentation(
        status = BypassStatus(mode = "on", autoGameBypass = 0, bypassActive = 1),
        isModuleActive = true,
      )
    assertEquals(Tile.STATE_ACTIVE, manualActive.tileState)
    assertEquals(BypassQuickMode.MANUAL, manualActive.quickMode)
    assertEquals(BypassTileSubtitleKind.MANUAL_ACTIVE, manualActive.subtitleKind)

    val limit =
      resolveBypassTilePresentation(
        status = BypassStatus(mode = "limit", chargeLimit = 85),
        isModuleActive = true,
      )
    assertEquals(Tile.STATE_ACTIVE, limit.tileState)
    assertNull(limit.quickMode)
    assertEquals(BypassTileSubtitleKind.LIMIT, limit.subtitleKind)
    assertEquals(85, limit.chargeLimit)
  }

  @Test
  fun `applyBypassQuickMode sequences commands cleanly for off, auto, and manual`() = runTest {
    val calls = mutableListOf<String>()
    val ops =
      BypassQuickModeOps(
        setManualBypass = { enabled -> calls += "manual:$enabled" },
        setAutoGameBypass = { enabled -> calls += "auto:$enabled" },
      )

    applyBypassQuickMode(
      target = BypassQuickMode.AUTO,
      currentStatus = BypassStatus(mode = "on", autoGameBypass = 0),
      ops = ops,
    )
    assertEquals(listOf("manual:false", "auto:true"), calls)

    calls.clear()
    applyBypassQuickMode(
      target = BypassQuickMode.MANUAL,
      currentStatus = BypassStatus(mode = "off", autoGameBypass = 1),
      ops = ops,
    )
    assertEquals(listOf("manual:true", "auto:false"), calls)

    calls.clear()
    applyBypassQuickMode(
      target = BypassQuickMode.OFF,
      currentStatus = BypassStatus(mode = "off", autoGameBypass = 1),
      ops = ops,
    )
    assertEquals(listOf("manual:false", "auto:false"), calls)
  }

  @Test
  fun `applyBypassQuickMode preserves auto mode if manual bypass is refused`() = runTest {
    val calls = mutableListOf<String>()
    val ops =
      BypassQuickModeOps(
        setManualBypass = { enabled ->
          calls += "manual:$enabled"
          throw BypassException(BypassError.CommandFailed("bypassctl on", 1, "charger not connected"))
        },
        setAutoGameBypass = { enabled -> calls += "auto:$enabled" },
      )

    var threw = false
    try {
      applyBypassQuickMode(
        target = BypassQuickMode.MANUAL,
        currentStatus = BypassStatus(mode = "off", autoGameBypass = 1),
        ops = ops,
      )
    } catch (_: BypassException) {
      threw = true
    }

    assertTrue(threw)
    assertEquals(listOf("manual:true"), calls)
  }
}
