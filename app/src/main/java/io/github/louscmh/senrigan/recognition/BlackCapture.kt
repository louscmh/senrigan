package io.github.louscmh.senrigan.recognition

import android.content.Context
import android.graphics.Bitmap
import android.view.WindowInsets
import android.view.WindowManager
import io.github.louscmh.senrigan.ocr.BlackScreen

/**
 * Whether [screenshot] is black apart from the system bars: protected content (a secure window,
 * such as an Incognito tab) shows up black in screenshots. Then OCR is skipped. The bars are
 * left out because the system still draws them (clock, icons) over a black app; their sizes come
 * from the current window metrics, ignoring whether the bars are shown, so a game with hidden
 * bars just has those bands left out of the check too.
 *
 * Reads every 4th pixel of every 4th row, one row at a time (a few milliseconds, no full copy).
 */
object BlackCapture {
    fun isBlack(context: Context, screenshot: Bitmap): Boolean {
        if (screenshot.isRecycled) return false
        val insets = context.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val w = screenshot.width
        return BlackScreen.isBlack(w, screenshot.height, insets.top, insets.bottom, insets.left, insets.right) { y, row ->
            screenshot.getPixels(row, 0, w, 0, y, w, 1)
        }
    }
}
