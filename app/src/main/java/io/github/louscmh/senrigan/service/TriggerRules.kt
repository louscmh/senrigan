package io.github.louscmh.senrigan.service

import io.github.louscmh.senrigan.settings.BubbleAppsMode
import io.github.louscmh.senrigan.settings.VolumeKeyTrigger

/** The trigger's decisions as plain functions, so they're tested on the JVM (TriggerRulesTest). */
object TriggerRules {
    /**
     * Whether the bubble shows in [foreground] (the app in front, null if not known yet):
     * never over Senrigan's own settings screens ([ownScreen]); hidden by "hide until I switch
     * apps" until the foreground app changes; with "selected apps", only in those (an unknown app
     * counts as not selected).
     */
    fun bubbleShown(mode: BubbleAppsMode, apps: Set<String>, foreground: String?, hiddenIn: String?, ownScreen: Boolean = false): Boolean {
        if (ownScreen) return false
        if (hiddenIn != null && hiddenIn == foreground) return false
        return when (mode) {
            BubbleAppsMode.ALL -> true
            BubbleAppsMode.SELECTED -> foreground != null && foreground in apps
        }
    }
}

/**
 * The volume-key shortcut (Settings › Trigger): double press or long press of volume up or down
 * captures. Fed every key event the service sees; says whether to swallow it (so the volume
 * doesn't change) and whether to capture.
 *
 * - Double press: the first press passes through (the volume steps once, as usual); a second
 *   press within [DOUBLE_MS] of the first's release is swallowed and captures.
 * - Long press: the press passes through until it's held [LONG_MS]; from then its key repeats and
 *   its release are swallowed, and it captures once.
 * Other keys always pass through untouched.
 */
class VolumeKeyDetector(private val trigger: () -> VolumeKeyTrigger) {
    data class Result(val consume: Boolean, val capture: Boolean)

    private val pass = Result(consume = false, capture = false)
    private var lastUpAt = Long.MIN_VALUE / 2
    private var downAt = 0L
    private var swallowing = false
    private var fired = false

    /** [down] = ACTION_DOWN (repeats included, [repeat] > 0), else ACTION_UP. Times in ms. */
    fun onKey(volumeUp: Boolean, volumeDown: Boolean, down: Boolean, repeat: Int, at: Long): Result {
        val t = trigger()
        if (t == VolumeKeyTrigger.OFF) return pass
        val ours = if (t.up) volumeUp else volumeDown
        if (!ours) return pass
        return if (t.long) long(down, repeat, at) else double(down, repeat, at)
    }

    private fun double(down: Boolean, repeat: Int, at: Long): Result {
        if (down) {
            if (repeat > 0) return Result(consume = swallowing, capture = false)
            swallowing = at - lastUpAt <= DOUBLE_MS
            return Result(consume = swallowing, capture = swallowing)
        }
        val was = swallowing
        swallowing = false
        // A completed double press doesn't count as the first press of the next one.
        lastUpAt = if (was) Long.MIN_VALUE / 2 else at
        return Result(consume = was, capture = false)
    }

    private fun long(down: Boolean, repeat: Int, at: Long): Result {
        if (down) {
            if (repeat == 0) {
                downAt = at
                fired = false
                return pass
            }
            if (!fired && at - downAt >= LONG_MS) {
                fired = true
                return Result(consume = true, capture = true)
            }
            return Result(consume = fired, capture = false)
        }
        val was = fired
        fired = false
        return Result(consume = was, capture = false)
    }

    companion object {
        const val DOUBLE_MS = 400L
        const val LONG_MS = 500L
    }
}
