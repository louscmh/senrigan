package io.github.louscmh.senrigan.service

import io.github.louscmh.senrigan.settings.BubbleAppsMode
import io.github.louscmh.senrigan.settings.VolumeKeyTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerRulesTest {
    @Test
    fun `bubble visibility per app and hide until app switch`() {
        assertTrue(TriggerRules.bubbleShown(BubbleAppsMode.ALL, emptySet(), "game", null))
        assertTrue(TriggerRules.bubbleShown(BubbleAppsMode.ALL, emptySet(), null, null))
        assertTrue(TriggerRules.bubbleShown(BubbleAppsMode.SELECTED, setOf("game"), "game", null))
        assertFalse(TriggerRules.bubbleShown(BubbleAppsMode.SELECTED, setOf("game"), "launcher", null))
        assertFalse(TriggerRules.bubbleShown(BubbleAppsMode.SELECTED, setOf("game"), null, null))
        // Hidden in this app until another comes to the front.
        assertFalse(TriggerRules.bubbleShown(BubbleAppsMode.ALL, emptySet(), "game", hiddenIn = "game"))
        assertTrue(TriggerRules.bubbleShown(BubbleAppsMode.ALL, emptySet(), "other", hiddenIn = "game"))
        // Never over Senrigan's own settings screens, whatever the mode.
        assertFalse(TriggerRules.bubbleShown(BubbleAppsMode.ALL, emptySet(), "game", null, ownScreen = true))
        assertFalse(TriggerRules.bubbleShown(BubbleAppsMode.SELECTED, setOf("game"), "game", null, ownScreen = true))
    }

    private fun detector(t: VolumeKeyTrigger) = VolumeKeyDetector { t }
    private fun VolumeKeyDetector.up(down: Boolean, at: Long, repeat: Int = 0) = onKey(volumeUp = true, volumeDown = false, down = down, repeat = repeat, at = at)

    @Test
    fun `double press of the chosen key captures and only the second press is swallowed`() {
        val d = detector(VolumeKeyTrigger.UP_DOUBLE)
        assertEquals(VolumeKeyDetector.Result(false, false), d.up(true, 0))     // first press: volume steps
        assertEquals(VolumeKeyDetector.Result(false, false), d.up(false, 80))
        assertEquals(VolumeKeyDetector.Result(true, true), d.up(true, 300))      // second, in time: capture
        assertEquals(VolumeKeyDetector.Result(true, false), d.up(false, 380))
        // A third press right after starts over (no capture).
        assertEquals(VolumeKeyDetector.Result(false, false), d.up(true, 500))
        assertEquals(VolumeKeyDetector.Result(false, false), d.up(false, 560))
        // Too slow: two separate presses, both pass through.
        assertEquals(VolumeKeyDetector.Result(false, false), d.up(true, 2_000))
        // The other volume key and other triggers never react.
        assertEquals(VolumeKeyDetector.Result(false, false), d.onKey(false, true, true, 0, 2_100))
        assertEquals(VolumeKeyDetector.Result(false, false), detector(VolumeKeyTrigger.OFF).up(true, 0))
    }

    @Test
    fun `long press captures once after the hold and swallows the rest`() {
        val d = VolumeKeyDetector { VolumeKeyTrigger.DOWN_LONG }
        fun down(at: Long, repeat: Int) = d.onKey(false, true, true, repeat, at)
        fun up(at: Long) = d.onKey(false, true, false, 0, at)
        assertEquals(VolumeKeyDetector.Result(false, false), down(0, 0))
        assertEquals(VolumeKeyDetector.Result(false, false), down(400, 1))       // held, not long enough yet
        assertEquals(VolumeKeyDetector.Result(true, true), down(550, 2))         // long: capture
        assertEquals(VolumeKeyDetector.Result(true, false), down(600, 3))        // more repeats swallowed
        assertEquals(VolumeKeyDetector.Result(true, false), up(700))
        // A short press is just a volume press.
        assertEquals(VolumeKeyDetector.Result(false, false), down(1_000, 0))
        assertEquals(VolumeKeyDetector.Result(false, false), up(1_100))
    }
}
