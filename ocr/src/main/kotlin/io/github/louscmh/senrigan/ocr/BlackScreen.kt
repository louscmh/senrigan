package io.github.louscmh.senrigan.ocr

/**
 * Whether a screenshot is black apart from the system bars: what a capture of protected content
 * (a secure window, e.g. an Incognito tab or a video app) looks like. Such a capture is not sent
 * to OCR; the overlay says the screen can't be captured instead of "No text found".
 *
 * The system bars are left out ([top], [bottom], [left], [right] in pixels): they are drawn by
 * the system and still show the clock and icons over a black app. So is a narrow band at the left
 * and right edges ([EDGE_FRACTION] of the shorter side), where the system draws handles over
 * every app (Samsung's Edge panel handle: a grey strip about 12 px wide, found in a real
 * Incognito capture, fixtures/protected-incognito). Everything else must be dark, with only a few
 * stray pixels allowed: a dark game scene with even one short line of text has far more lit
 * pixels than that, so it still goes to OCR.
 */
object BlackScreen {
    /** Every [STEP]th pixel of every [STEP]th row is read (text strokes are wider than this). */
    const val STEP = 4

    /** A pixel is lit when one of its channels is above this (0–255). */
    const val LIT = 24

    /** The band left out at the left and right edges, as a fraction of the shorter side (32 px on a 1080 px wide phone). */
    const val EDGE_FRACTION = 0.03

    /** Lit pixels allowed, as a fraction of those read. */
    const val MAX_LIT_FRACTION = 0.0002

    /**
     * [readRow] fills its array with row y's pixels as ARGB ints (`Bitmap.getPixels` order),
     * from x = 0 to width - 1.
     */
    fun isBlack(
        width: Int,
        height: Int,
        top: Int = 0,
        bottom: Int = 0,
        left: Int = 0,
        right: Int = 0,
        readRow: (y: Int, row: IntArray) -> Unit,
    ): Boolean {
        val edge = (minOf(width, height) * EDGE_FRACTION).toInt()
        val x0 = (left + edge).coerceIn(0, width)
        val x1 = (width - right - edge).coerceIn(x0, width)
        val y0 = top.coerceIn(0, height)
        val y1 = (height - bottom).coerceIn(y0, height)
        if (x1 - x0 < STEP || y1 - y0 < STEP) return false
        val samples = ((x1 - x0 + STEP - 1) / STEP).toLong() * ((y1 - y0 + STEP - 1) / STEP)
        val allowed = (samples * MAX_LIT_FRACTION).toLong()
        val row = IntArray(width)
        var lit = 0L
        var y = y0
        while (y < y1) {
            readRow(y, row)
            var x = x0
            while (x < x1) {
                if (isLit(row[x]) && ++lit > allowed) return false
                x += STEP
            }
            y += STEP
        }
        return true
    }

    private fun isLit(argb: Int): Boolean =
        (argb shr 16 and 0xFF) > LIT || (argb shr 8 and 0xFF) > LIT || (argb and 0xFF) > LIT
}
