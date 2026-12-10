package io.github.louscmh.senrigan.debug

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.ImageView
import java.io.File

/**
 * Debug builds only: stands in for a game that hides the system bars. Shows a pushed fixture's
 * screenshot full screen, bars hidden, swipe from an edge to reveal them for a moment (the
 * immersive behaviour games use). For testing the overlay's interaction with the system bars.
 *
 *     adb shell am start -n io.github.louscmh.senrigan.debug/io.github.louscmh.senrigan.debug.ImmersiveTestActivity --es fixture game_screenshot_1
 */
class ImmersiveTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra("fixture") ?: "synthetic-dialogue"
        val png = File(getExternalFilesDir("fixtures"), "$name/screenshot.png")
        setContentView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            BitmapFactory.decodeFile(png.path)?.let(::setImageBitmap)
            setBackgroundColor(0xFF33395A.toInt())
        })
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        }
    }
}
