package io.github.louscmh.senrigan.overlay

import io.github.louscmh.senrigan.ocr.tap.Hit
import io.github.louscmh.senrigan.ocr.tap.TapResolver
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy

/**
 * The full-screen overlay window (TYPE_ACCESSIBILITY_OVERLAY) over the frozen screenshot. It is
 * laid out from the physical top-left corner of the display, through the status bar, navigation
 * bar and display cutout, so screenshot pixels map 1:1 onto screen pixels. Back closes it.
 *
 * One window per capture: [show] adds it, [dismiss] removes it and recycles the screenshot bitmap
 * so the ~10 MB of pixels are freed as soon as the overlay closes.
 */
class OverlayWindow(
    private val context: Context,
    private val debug: Boolean,
    private val onTap: (OverlaySession, Offset) -> Unit,
    /** A press dragged from one character to another (same text): look up exactly that span. */
    private val onSelectSpan: (OverlaySession, Hit, Hit) -> Unit,
    /** A chip of the panel's alternatives row. */
    private val onAlternative: (OverlaySession, TapResolver.Candidate) -> Unit,
    /** Debug builds only: the "Save fixture" action; null hides it. */
    private val onSaveFixture: ((OverlaySession) -> Unit)?,
    /** OCR failed or found no text: the card's Retry. */
    private val onRetry: (OverlaySession) -> Unit = {},
    /** The panel's mining actions (AnkiDroid); null = buttons do nothing (tests). */
    private val mining: io.github.louscmh.senrigan.service.OverlayMining? = null,
    /** Word audio (the panel's speaker); null = silent (tests). */
    private val audio: io.github.louscmh.senrigan.service.OverlayAudio? = null,
    private val onDismissed: () -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var root: FrameLayout? = null
    private var lifecycle: OverlayLifecycleOwner? = null

    var session: OverlaySession? = null
        private set

    val isShowing: Boolean get() = root != null

    fun show(session: OverlaySession) {
        dismiss()
        this.session = session
        val owner = OverlayLifecycleOwner()
        val compose = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    OverlayScreen(
                        session, debug,
                        onTap = { offset -> onTap(session, offset) },
                        onSelectSpan = { from, to -> onSelectSpan(session, from, to) },
                        onAlternative = { candidate -> onAlternative(session, candidate) },
                        onClose = ::dismiss,
                        onSaveFixture = onSaveFixture?.let { save -> { save(session) } },
                        onRetry = { onRetry(session) },
                        mining = mining,
                        audio = audio,
                    )
                }
            }
        }
        // A FrameLayout subclass so the Back key reaches us (the window is focusable for this).
        val frame = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) dismiss()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            // The screen turned off: close (the overlay would otherwise sit over the lock screen
            // when it comes back). Android calls this on attached views from its display state
            // listener; ACTION_SCREEN_OFF and plain DisplayListeners didn't arrive on Android 17.
            override fun onScreenStateChanged(screenState: Int) {
                super.onScreenStateChanged(screenState)
                if (screenState == SCREEN_STATE_OFF) {
                    android.util.Log.i("Senrigan", "closing overlay: screen off")
                    post { dismiss() }
                }
            }

            // The display rotated (OverlayRules.closeOnRotation): the frozen screenshot no longer
            // matches. 90° changes the configuration; 180° doesn't, but the insets change (the
            // camera cutout moves to the other edge), so both hooks check the rotation.
            override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
                closeIfRotated()
                return super.onApplyWindowInsets(insets)
            }

            override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
                super.onConfigurationChanged(newConfig)
                closeIfRotated()
            }

            private fun closeIfRotated() {
                val now = display?.rotation ?: return
                if (OverlayRules.closeOnRotation(session.rotation, now)) {
                    android.util.Log.i("Senrigan", "closing overlay: rotated ${session.rotation} → $now")
                    post { dismiss() }
                }
            }
        }
        frame.addView(compose)
        owner.attach(frame)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0 // don't shrink the window to avoid system bars
            title = "Senrigan overlay"
        }
        windowManager.addView(frame, params)
        root = frame
        lifecycle = owner
    }

    /**
     * Hides the overlay without closing it (invisible, not touchable, not focused) while an
     * activity of ours is up over the game (AnkiDroid's permission dialog, the review page): the
     * accessibility overlay sits above every app window and the keyboard.
     */
    fun setHidden(hidden: Boolean) {
        val frame = root ?: return
        frame.visibility = if (hidden) android.view.View.INVISIBLE else android.view.View.VISIBLE
        val lp = frame.layoutParams as? WindowManager.LayoutParams ?: return
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.flags = if (hidden) lp.flags or flags else lp.flags and flags.inv()
        runCatching { windowManager.updateViewLayout(frame, lp) }
    }

    /**
     * Removes the window, frees the screenshot and calls onDismissed (which brings the bubble
     * back). Never throws part-way: onDismissed runs even if the window was already gone.
     */
    fun dismiss() {
        val frame = root ?: return
        root = null
        try {
            windowManager.removeView(frame)
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("Senrigan", "overlay window already removed", e)
        } finally {
            lifecycle?.destroy()
            lifecycle = null
            session?.screenshot?.recycle()
            session = null
            onDismissed()
        }
    }
}
