package io.github.louscmh.senrigan.overlay

import androidx.compose.ui.geometry.Rect
import io.github.louscmh.senrigan.panel.PanelSide
import io.github.louscmh.senrigan.panel.exitPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The overlay must stay escapable: see [OverlayRules]. */
class OverlayRulesTest {
    private val portrait = Rect(0f, 0f, 1080f, 2316f)
    private val landscape = Rect(0f, 0f, 2316f, 1080f)

    private fun Rect.inside(screen: Rect) = left >= screen.left && top >= screen.top && right <= screen.right && bottom <= screen.bottom

    @Test
    fun `any rotation change closes the overlay, 180 degrees included`() {
        assertFalse(OverlayRules.closeOnRotation(1, 1))
        assertTrue(OverlayRules.closeOnRotation(0, 1)) // portrait → landscape
        assertTrue(OverlayRules.closeOnRotation(1, 3)) // landscape → reverse landscape (no config change)
        assertTrue(OverlayRules.closeOnRotation(0, 2))
    }

    @Test
    fun `exit control is always on the current screen`() {
        // The bubble's rect from portrait (right edge, y=1091) seen on a landscape screen.
        val portraitBubble = Rect(945f, 1091f, 1080f, 1226f)
        val a = OverlayRules.exitAnchor(portraitBubble, landscape, 135f)
        assertTrue(a.inside(landscape))
        assertEquals(135f, a.width)

        // Unknown bubble: the bubble's default spot, right edge mid-height.
        val d = OverlayRules.exitAnchor(null, landscape, 135f)
        assertEquals(Rect(2181f, 472.5f, 2316f, 607.5f), d)

        // Fully on screen: unchanged.
        val ok = Rect(945f, 1091f, 1080f, 1226f)
        assertEquals(ok, OverlayRules.exitAnchor(ok, portrait, 135f))

        // Moved out of a panel's way, it still stays on screen (panel docked right, full width).
        val moved = exitPosition(ok, Rect(0f, 0f, 1080f, 2316f), PanelSide.RIGHT, 22f, portrait)
        assertTrue(moved.inside(portrait))
    }

    /**
     * Portrait sheets: the exit control moves off the sheet (below a top sheet, above a bottom
     * one), at the default half height and dragged to the 92 % maximum, whatever the bubble's
     * height on the right edge. Screen 1080×2316 with a 90 px status bar and a 130 px 3-button bar.
     */
    @Test
    fun `exit control never overlaps a portrait sheet`() {
        val safeTop = 90f
        val safeBottom = 2316f - 130f
        val h = safeBottom - safeTop
        for (fraction in listOf(0.3f, 0.5f, 0.92f)) {
            val top = Rect(0f, safeTop, 1080f, safeTop + h * fraction)
            val bottom = Rect(0f, safeBottom - h * fraction, 1080f, safeBottom)
            for (y in listOf(0f, 399f, 1091f, 2000f, 2181f)) {
                val bubble = Rect(945f, y, 1080f, y + 135f)
                for ((sheet, side) in listOf(top to PanelSide.TOP, bottom to PanelSide.BOTTOM)) {
                    val at = exitPosition(bubble, sheet, side, 22f, portrait)
                    assertTrue("$side $fraction y=$y → $at", at.inside(portrait))
                    assertFalse("$side $fraction y=$y → $at overlaps $sheet", at.overlaps(sheet))
                }
            }
        }
    }
}
