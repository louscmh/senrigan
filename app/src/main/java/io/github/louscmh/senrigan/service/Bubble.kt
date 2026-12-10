package io.github.louscmh.senrigan.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import io.github.louscmh.senrigan.R
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating trigger button: a small round window of type TYPE_ACCESSIBILITY_OVERLAY (only an
 * accessibility service may add these; they float over every app, no "draw over apps" permission).
 * Tap = [onTap], long press = [onLongPress] (what they do is a setting); drag to move, released
 * against the nearest side edge. Position, size and opacity are settings (Settings › Trigger ›
 * Bubble); [applyLook] picks up changes while it's on screen. [allowed] false (per-app visibility,
 * "hide until I switch apps") takes the window off screen until allowed again. A plain View
 * rather than Compose: it stays on screen all the time, so it should cost as little memory as
 * possible.
 */
class Bubble(
    private val context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit = {},
    /** The screen turned off (a capture in progress must be abandoned). */
    private val onScreenOff: () -> Unit = {},
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val settings = SettingsStore.get(context)
    private val density = context.resources.displayMetrics.density
    private var sizePx = (settings[Settings.BubbleSizeDp] * density).roundToInt()
    private var opacity = settings[Settings.BubbleOpacity]

    private val view = object : ImageView(context) {
        override fun onScreenStateChanged(screenState: Int) {
            super.onScreenStateChanged(screenState)
            if (screenState == SCREEN_STATE_OFF) onScreenOff()
        }
    }.apply {
        setImageResource(R.drawable.ic_notification)
        val pad = (sizePx / 4f).roundToInt() // 12 dp at the default 48 dp
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(220, 30, 30, 36))
            setStroke((1.5f * density).roundToInt(), Color.argb(160, 255, 210, 90))
        }
        alpha = opacity
        contentDescription = context.getString(R.string.bubble_description)
    }

    private val params = WindowManager.LayoutParams(
        sizePx, sizePx,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // Not focusable: keys and the keyboard keep going to the game.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    /** show() was called (and not remove()). */
    private var started = false
    /** The window is on screen: started and allowed. */
    private var shown = false
    private var hidden = false

    /** False: kept off screen (not in this app, or hidden until the app changes). */
    var allowed = true
        private set

    fun show() {
        if (started) return
        started = true
        view.setOnTouchListener(DragListener())
        attach()
    }

    fun remove() {
        started = false
        detach()
    }

    fun setAllowed(value: Boolean) {
        if (value == allowed) return
        allowed = value
        if (value) attach() else detach()
    }

    private fun attach() {
        if (!started || !allowed || shown) return
        placeFromPrefs()
        windowManager.addView(view, params)
        shown = true
    }

    private fun detach() {
        if (!shown) return
        runCatching { windowManager.removeView(view) }
        shown = false
    }

    /** Size and opacity changed (Settings › Trigger › Bubble): apply them now. */
    fun applyLook() {
        sizePx = (settings[Settings.BubbleSizeDp] * density).roundToInt()
        opacity = settings[Settings.BubbleOpacity]
        val pad = (sizePx / 4f).roundToInt()
        view.setPadding(pad, pad, pad, pad)
        if (!hidden) view.alpha = opacity
        params.width = sizePx
        params.height = sizePx
        if (shown) {
            placeFromPrefs()
            windowManager.updateViewLayout(view, params)
        }
    }

    /** Hide without removing (e.g. so it isn't in the screenshot); [onHidden] runs once it's off screen. */
    fun hide(onHidden: () -> Unit) {
        if (!shown || hidden) {
            onHidden()
            return
        }
        hidden = true
        // [onHidden] runs exactly once: when the transparent frame is on screen, or after
        // HIDE_TIMEOUT_MS. With the screen off no frame is ever drawn, so without the timeout the
        // capture never continued and the bubble stayed invisible (the "stuck" bug).
        var done = false
        val once = Runnable {
            if (done) return@Runnable
            done = true
            view.removeCallbacks(timeoutRunnable)
            onHidden()
        }
        timeoutRunnable = once
        view.postDelayed(once, HIDE_TIMEOUT_MS)
        // Draw a transparent frame rather than setting INVISIBLE: INVISIBLE on a window's root view
        // hides the surface through the window manager on its own schedule, and the bubble was
        // still in ~2 of 5 screenshots. A drawn frame can be tracked.
        view.alpha = 0f
        val root = if (Build.VERSION.SDK_INT >= 33) view.rootSurfaceControl else null
        if (root != null) {
            // API 33+: attach an (empty) transaction to that frame; its committed listener fires
            // once SurfaceFlinger has applied the frame, so the next screenshot can't contain the
            // bubble. (Counting vsyncs after the frame commit still failed under load.)
            val t = SurfaceControl.Transaction()
            t.addTransactionCommittedListener(context.mainExecutor) { view.postOnAnimation(once) }
            root.applyTransactionOnDraw(t)
        } else {
            // API 30–32: frame handed to the compositor, then two vsyncs for it to be latched.
            view.viewTreeObserver.registerFrameCommitCallback {
                view.post { view.postOnAnimation { view.postOnAnimation(once) } }
            }
        }
        view.invalidate()
    }

    private var timeoutRunnable: Runnable? = null

    fun unhide() {
        timeoutRunnable?.let { view.removeCallbacks(it) }
        hidden = false
        view.alpha = opacity // its normal opacity (this used to be 1, so the bubble came back fully opaque)
    }

    /** Debug checks: the bubble is on screen and visible (shown, not hidden, at its normal opacity). */
    val isVisible: Boolean get() = shown && !hidden && view.alpha == opacity && view.isAttachedToWindow

    /** Where the bubble sits, in screen pixels (the overlay puts its exit ✕ there). */
    fun bounds(): android.graphics.Rect = android.graphics.Rect(params.x, params.y, params.x + sizePx, params.y + sizePx)

    /** Re-clamp after rotation or a screen size change. */
    fun onScreenChanged() {
        if (!shown) return
        placeFromPrefs()
        windowManager.updateViewLayout(view, params)
    }

    private fun screen() = windowManager.currentWindowMetrics.bounds

    private fun placeFromPrefs() {
        val b = screen()
        val right = settings[Settings.BubbleOnRight]
        val yFraction = settings[Settings.BubbleY]
        params.x = if (right) b.width() - sizePx else 0
        params.y = ((b.height() - sizePx) * yFraction).roundToInt().coerceIn(0, maxOf(0, b.height() - sizePx))
    }

    private inner class DragListener : android.view.View.OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var longPressed = false
        // A press held this long without moving is a long press (the system's timeout).
        private val longPress = Runnable {
            if (dragging) return@Runnable
            longPressed = true
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onLongPress()
        }

        @SuppressLint("ClickableViewAccessibility") // the tap is reported through onTap
        override fun onTouch(v: android.view.View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                    longPressed = false
                    view.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && !longPressed && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        view.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        params.x = (startX + dx).roundToInt()
                        params.y = (startY + dy).roundToInt()
                        windowManager.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(longPress)
                    if (longPressed) {
                        // Handled when the hold passed the timeout.
                    } else if (dragging) {
                        val b = screen()
                        settings[Settings.BubbleOnRight] = params.x + sizePx / 2 > b.width() / 2
                        settings[Settings.BubbleY] = params.y.toFloat() / maxOf(1, b.height() - sizePx)
                        placeFromPrefs()
                        windowManager.updateViewLayout(view, params)
                    } else {
                        onTap()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(longPress)
                    dragging = false
                }
            }
            return true
        }
    }

    companion object {
        /** Upper bound on waiting for the hidden frame (normally ~2 frames; never with the screen off). */
        private const val HIDE_TIMEOUT_MS = 500L
    }
}
