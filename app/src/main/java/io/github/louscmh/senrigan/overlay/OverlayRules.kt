package io.github.louscmh.senrigan.overlay

import androidx.compose.ui.geometry.Rect

/**
 * Rules that keep the overlay escapable (no Android dependencies, so they're unit-tested).
 *
 * The overlay is a frozen screenshot of one display state. If the display changes under it (the
 * screen turns off, or it rotates, 180° included), the screenshot no longer matches the screen and
 * the user could end up stuck behind it, so the overlay closes. The exit control must always be on
 * the current screen, and the bubble must come back whenever the overlay closes.
 */
object OverlayRules {
    /** Close when the display rotation differs from the one the screenshot was taken in. */
    fun closeOnRotation(sessionRotation: Int, rotationNow: Int): Boolean = sessionRotation != rotationNow

    /**
     * Where the exit control goes before any panel adjustment: the bubble's rect if it is fully
     * on [screen]; a bubble rect partly or wholly off screen (e.g. taken in another orientation)
     * is pulled back on screen; no bubble → the bubble's default spot (right edge, mid-height).
     */
    fun exitAnchor(bubble: Rect?, screen: Rect, defaultSizePx: Float): Rect {
        val size = bubble?.width?.takeIf { it > 0f } ?: defaultSizePx
        val r = bubble ?: Rect(screen.right - size, screen.center.y - size / 2, screen.right, screen.center.y + size / 2)
        return clampInto(r, screen)
    }

    /** [r] moved (not resized) so it lies inside [screen]. */
    fun clampInto(r: Rect, screen: Rect): Rect {
        val dx = when {
            r.width >= screen.width -> screen.left - r.left
            r.left < screen.left -> screen.left - r.left
            r.right > screen.right -> screen.right - r.right
            else -> 0f
        }
        val dy = when {
            r.height >= screen.height -> screen.top - r.top
            r.top < screen.top -> screen.top - r.top
            r.bottom > screen.bottom -> screen.bottom - r.bottom
            else -> 0f
        }
        return r.translate(dx, dy)
    }
}
