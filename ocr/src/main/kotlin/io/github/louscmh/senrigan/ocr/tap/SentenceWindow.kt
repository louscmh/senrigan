package io.github.louscmh.senrigan.ocr.tap

/**
 * The one-line sentence in the panel header (design/panel.md › Lookup panel, 1): the whole
 * sentence if it fits, otherwise the widest window around the tapped word that fits, with `…` on
 * each side that was cut. The tapped word itself is never cut, even if it alone is too wide.
 */
object SentenceWindow {
    const val ELLIPSIS = "…"

    /**
     * [text] is what to draw; [matchStart]/[matchEnd] are UTF-16 indexes of the tapped word in it
     * (for bold), [cutStart]/[cutEnd] whether context was dropped on that side.
     */
    data class Window(val text: String, val matchStart: Int, val matchEnd: Int, val cutStart: Boolean, val cutEnd: Boolean)

    /**
     * [chars]: the sentence, one string per character (code point). The match is
     * `chars[matchStart until matchEnd]` (an empty match is treated as the single character at
     * [matchStart]). [fits] says whether a candidate line fits the available width.
     */
    fun fit(chars: List<String>, matchStart: Int, matchEnd: Int, fits: (String) -> Boolean): Window {
        val n = chars.size
        if (n == 0) return Window("", 0, 0, cutStart = false, cutEnd = false)
        val ms = matchStart.coerceIn(0, n - 1)
        val me = matchEnd.coerceIn(ms + 1, n)
        if (fits(chars.joinToString(""))) return window(chars, 0, n, ms, me)

        var l = ms
        var r = me
        var best = window(chars, l, r, ms, me)
        var leftOpen = l > 0
        var rightOpen = r < n
        var turnLeft = true
        // Grow one character at a time, alternating sides; a side that no longer fits is closed
        // and the other keeps growing alone.
        while (leftOpen || rightOpen) {
            val goLeft = if (leftOpen && rightOpen) turnLeft else leftOpen
            val candidate = if (goLeft) window(chars, l - 1, r, ms, me) else window(chars, l, r + 1, ms, me)
            if (fits(candidate.text)) {
                best = candidate
                if (goLeft) l-- else r++
            } else if (goLeft) {
                leftOpen = false
            } else {
                rightOpen = false
            }
            if (l == 0) leftOpen = false
            if (r == n) rightOpen = false
            turnLeft = !turnLeft
        }
        return best
    }

    private fun window(chars: List<String>, l: Int, r: Int, ms: Int, me: Int): Window {
        val cutStart = l > 0
        val cutEnd = r < chars.size
        val prefix = if (cutStart) ELLIPSIS else ""
        val before = chars.subList(l, ms).joinToString("")
        val match = chars.subList(ms, me).joinToString("")
        val after = chars.subList(me, r).joinToString("")
        val start = prefix.length + before.length
        return Window(prefix + before + match + after + (if (cutEnd) ELLIPSIS else ""), start, start + match.length, cutStart, cutEnd)
    }
}
