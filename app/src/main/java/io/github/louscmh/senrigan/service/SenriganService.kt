package io.github.louscmh.senrigan.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.provider.Settings as AndroidSettings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.geometry.Offset
import io.github.louscmh.senrigan.BuildConfig
import io.github.louscmh.senrigan.core.present.EntryPresenter
import io.github.louscmh.senrigan.data.Dictionaries
import io.github.louscmh.senrigan.data.ImportWorker
import io.github.louscmh.senrigan.data.active
import io.github.louscmh.senrigan.data.importJobs
import io.github.louscmh.senrigan.panel.ImportProgress
import io.github.louscmh.senrigan.panel.PanelData
import io.github.louscmh.senrigan.ocr.tap.Hit
import io.github.louscmh.senrigan.ocr.tap.TapResolver
import io.github.louscmh.senrigan.ocr.tap.TapResult
import io.github.louscmh.senrigan.ocr.tap.TextLookup
import io.github.louscmh.senrigan.debug.DebugHooks
import io.github.louscmh.senrigan.overlay.OverlayRules
import io.github.louscmh.senrigan.overlay.OverlaySession
import io.github.louscmh.senrigan.overlay.OverlayWindow
import io.github.louscmh.senrigan.settings.BubbleAction
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.VolumeKeyTrigger
import io.github.louscmh.senrigan.recognition.BlackCapture
import io.github.louscmh.senrigan.recognition.OcrEngine
import io.github.louscmh.senrigan.recognition.Recognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app's long-lived part. Enabled by the user in Accessibility settings (or, on debug builds,
 * `adb shell settings put secure enabled_accessibility_services
 * io.github.louscmh.senrigan.debug/io.github.louscmh.senrigan.service.SenriganService`).
 *
 * It subscribes to no accessibility events (see res/xml/accessibility_service.xml), so between
 * captures it only keeps the bubble window alive: no work, no CPU.
 */
class SenriganService : AccessibilityService() {
    private var bubble: Bubble? = null
    private var capturing = false
    private var uninstallDebugHooks: () -> Unit = {}

    /** Coroutines for OCR and lookups; cancelled with the service. */
    val scope = MainScope()

    private val overlay: OverlayWindow by lazy {
        val saveFixture: ((OverlaySession) -> Unit)? =
            if (BuildConfig.DEBUG) { session -> DebugHooks.saveCapture(this, session) } else null
        OverlayWindow(this, BuildConfig.DEBUG, ::onOverlayTap, ::onOverlaySpan, ::onOverlayAlternative, saveFixture, onRetry = ::retry, mining = mining, audio = audio) { afterOverlayClosed() }
    }
    private val recognizer by lazy { Recognizer(this) }
    private val audio: OverlayAudio by lazy { OverlayAudio(this, scope) }
    private val mining: OverlayMining by lazy { OverlayMining(this, scope, { overlay }, audio) }
    private var ocrJob: Job? = null
    private var importWatch: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        connectedFlow.value = true
        bubble = Bubble(
            this,
            onTap = { bubbleAction(settings[Settings.BubbleTap]) },
            onLongPress = { bubbleAction(settings[Settings.BubbleLongPress]) },
            onScreenOff = { if (capturing || overlay.isShowing) closeOverlay("screen off (bubble)") },
        ).also { it.show() }
        updateBubbleAllowed()
        followTriggerSettings()
        uninstallDebugHooks = DebugHooks.install(this) // no-op in release builds
    }

    /** Bubble tap: hide the bubble, take a screenshot, freeze it in the overlay. */
    private fun capture() {
        if (capturing || overlay.isShowing) return
        val bubble = bubble ?: return
        if (!isScreenOn()) return
        capturing = true
        armGuards()
        val foreground = foregroundPackage
        val rotation = displayRotation()
        bubble.hide {
            // The screen may have turned off (or rotated) while the bubble was being hidden.
            if (!capturing || !isScreenOn() || displayRotation() != rotation) {
                abandonCapture()
                return@hide
            }
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    capturing = false
                    // The screenshot is a GPU (hardware) buffer; copy it into a normal bitmap so it
                    // can be drawn, encoded and read, then free the hardware buffer right away.
                    val bitmap = result.hardwareBuffer.use { buffer ->
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            ?: return@use null
                        hardware.copy(Bitmap.Config.ARGB_8888, false).also { hardware.recycle() }
                    }
                    if (bitmap == null) {
                        fail("Couldn't read the screenshot")
                        return
                    }
                    val session = OverlaySession(bitmap, "capture")
                    session.foregroundPackage = foreground
                    startSession(session)
                    recognize(session)
                }

                override fun onFailure(errorCode: Int) {
                    capturing = false
                    // ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT (3) = less than 1/3 s since the last one.
                    fail("Screenshot failed (error $errorCode)")
                }
            })
        }
    }

    /**
     * The app in the foreground (the game), from the last window-state-change event. Our own
     * windows, System UI (notification shade, volume panel, …) and keyboards are skipped, since
     * they appear over the game without replacing it. Null until the first app switch after the
     * service starts.
     */
    private var foregroundPackage: String? = null

    /** Keyboard (IME) packages, read once: their windows don't count as the foreground app. */
    private val inputMethodPackages: Set<String> by lazy {
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .inputMethodList.map { it.packageName }.toSet()
    }

    private fun fail(message: String) {
        abandonCapture()
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ---- keeping the overlay escapable (OverlayRules) ----

    private val displayManager by lazy { getSystemService(android.hardware.display.DisplayManager::class.java) }

    private fun displayRotation(): Int = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0

    private fun isScreenOn(): Boolean = getSystemService(android.os.PowerManager::class.java).isInteractive

    private var screenOffReceiver: android.content.BroadcastReceiver? = null
    private var displayListener: android.hardware.display.DisplayManager.DisplayListener? = null

    /**
     * While a capture or the overlay is up: close it when the screen turns off or the display
     * rotates (the frozen screenshot no longer matches, and the user could be stuck behind it).
     * Registered only then, so the idle service still does nothing.
     */
    private fun armGuards() {
        if (screenOffReceiver == null) {
            screenOffReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: android.content.Intent) = closeOverlay("screen off")
            }.also {
                registerReceiver(it, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
            }
        }
        if (displayListener == null) {
            displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    // Screen off is mainly caught by the overlay's and bubble's views
                    // (View.onScreenStateChanged); this and the receiver are backups.
                    val state = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.state
                    if (state != null && state != Display.STATE_ON) return closeOverlay("display off (state $state)")
                    val session = overlay.session ?: return
                    if (OverlayRules.closeOnRotation(session.rotation, displayRotation())) closeOverlay("display rotated")
                }
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
            }.also { displayManager.registerDisplayListener(it, android.os.Handler(mainLooper)) }
        }
    }

    private fun disarmGuards() {
        screenOffReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenOffReceiver = null
        displayListener?.let { displayManager.unregisterDisplayListener(it) }
        displayListener = null
    }

    /** Close the overlay (frees the screenshot), or abandon a capture that hasn't shown it yet. */
    private fun closeOverlay(reason: String) {
        Log.i(TAG, "closing overlay: $reason")
        if (overlay.isShowing) overlay.dismiss() else abandonCapture()
    }

    /** A capture that won't show an overlay: everything back as before the bubble tap. */
    private fun abandonCapture() {
        capturing = false
        disarmGuards()
        bubble?.unhide()
        checkBubbleBack()
    }

    /** The overlay closed (any way): stop its work, bring the bubble back. */
    private fun afterOverlayClosed() {
        audio.stop() // releases the player; the session's clips go with the session
        ocrJob?.cancel()
        importWatch?.cancel()
        capturing = false
        disarmGuards()
        bubble?.unhide()
        checkBubbleBack()
    }

    /** Debug builds: the bubble must be visible again shortly after the overlay or a capture ends. */
    private fun checkBubbleBack() {
        if (!BuildConfig.DEBUG) return
        android.os.Handler(mainLooper).postDelayed({
            val b = bubble
            // Kept off screen on purpose (per-app visibility) is fine; otherwise it must be back.
            if (!overlay.isShowing && !capturing && b != null && b.allowed && !b.isVisible) {
                Log.e(TAG, "INVARIANT: overlay closed but the bubble isn't visible")
                b.unhide()
            }
        }, 300)
    }

    /** Debug: one line of state for adb checks (DebugHooks DUMP_STATE). */
    fun debugState(): String = "overlay=${overlay.isShowing} capturing=$capturing bubbleVisible=${bubble?.isVisible} " +
        "guards=${screenOffReceiver != null && displayListener != null} rotation=${displayRotation()} " +
        "sessionRotation=${overlay.session?.rotation} exit=${overlay.session?.exitButton}"

    /**
     * OCR for a live capture. Started undispatched so the recognizer copies the screenshot before
     * anything else can run (e.g. a tap that closes the overlay and recycles it).
     */
    private fun recognize(session: OverlaySession) {
        if (BlackCapture.isBlack(this, session.screenshot)) {
            Log.d(TAG, "black capture (protected content): OCR skipped")
            session.phase = OverlaySession.Phase.Black
            return
        }
        ocrJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = recognizer.recognize(session.screenshot, scope, OcrEngine.current(this@SenriganService))
                session.rawLens = result.rawLens
                session.phase = OverlaySession.Phase.Ready(result.doc, result.engine, result.note)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "OCR failed", e)
                session.phase = OverlaySession.Phase.Failed("Couldn't read the text: ${e.message}")
            }
        }
    }

    /** OCR failed or found nothing: run it again on the same screenshot (the card's Retry). */
    private fun retry(session: OverlaySession) {
        if (overlay.session !== session) return
        ocrJob?.cancel()
        session.panel = null
        session.phase = OverlaySession.Phase.Loading
        recognize(session)
    }

    /** Show [session] in the overlay. */
    fun startSession(session: OverlaySession) {
        // Close a previous overlay first: its close brings the bubble back and disarms the guards,
        // which would otherwise undo the hide/arm below.
        if (overlay.isShowing) overlay.dismiss()
        session.rotation = displayRotation() // the overlay closes if this changes
        session.exitButton = bubble?.bounds()
        armGuards()
        bubble?.hide { }
        overlay.show(session)
        watchImports(session)
        if (BuildConfig.DEBUG) {
            val bounds = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
            Log.d(TAG, "session ${session.source}: screenshot ${session.screenshot.width}x${session.screenshot.height}, screen ${bounds.width()}x${bounds.height()}")
        }
    }

    /**
     * While the overlay is open, a running dictionary import shows as a strip in the panel
     * (design/panel.md › Panel states, 5). Lookups meanwhile use the dictionaries already done:
     * an import only becomes visible when its transaction commits.
     */
    private fun watchImports(session: OverlaySession) {
        importWatch?.cancel()
        if (OcrEngine.simulateImport(this)) {
            // Debug: a fake import that keeps moving, to check the panel's import strip.
            importWatch = scope.launch {
                var f = 0f
                while (true) {
                    session.importing = ImportProgress("jitendex-yomitan (simulated)", f)
                    f = if (f >= 1f) 0f else f + 0.02f
                    kotlinx.coroutines.delay(200)
                }
            }
            return
        }
        importWatch = scope.launch {
            importJobs(this@SenriganService).collect { infos ->
                val running = infos.active()
                session.importing = running?.progress?.let { p ->
                    val name = p.getString(ImportWorker.KEY_NAME)?.removeSuffix(".zip") ?: "dictionary"
                    val total = p.getInt(ImportWorker.KEY_TOTAL, 0)
                    ImportProgress(name, if (total > 0) p.getInt(ImportWorker.KEY_DONE, 0).toFloat() / total else null)
                }
            }
        }
    }

    /** A tap on the overlay, in screenshot pixels (also simulated by the debug trigger). */
    fun tapAt(session: OverlaySession, at: Offset) {
        onOverlayTap(session, at)
    }

    /**
     * A tap on text resolves to a character, its sentence and the best dictionary match (look-back
     * included) and opens the panel, or switches it to the new word. A tap on no text closes only
     * the panel; with no panel open (or before OCR has finished) it does nothing. The overlay
     * itself closes with Back or the ✕ that replaces the bubble.
     */
    private fun onOverlayTap(session: OverlaySession, at: Offset) {
        val ready = session.phase as? OverlaySession.Phase.Ready ?: return
        showPanel(session, "tap ${at.x},${at.y}") { lookup -> TapResolver.resolve(ready.doc, at.x.toDouble(), at.y.toDouble(), lookup, ready.runs) }
    }

    /** Press and drag from one character to another: the panel for exactly that span. */
    private fun onOverlaySpan(session: OverlaySession, from: Hit, to: Hit) {
        val ready = session.phase as? OverlaySession.Phase.Ready ?: return
        showPanel(session, "span ${from.offset}..${to.offset}") { lookup -> TapResolver.resolveSpan(ready.doc, from, to, lookup, ready.runs) }
    }

    /** A chip of the panel's alternatives row: the same tap, showing another match. */
    private fun onOverlayAlternative(session: OverlaySession, candidate: TapResolver.Candidate) {
        val tap = session.tap ?: return
        showPanel(session, "alternative") { tap.select(candidate) }
    }

    /**
     * Runs [resolve] (given the dictionary lookup, or null with no dictionaries) off the main
     * thread and shows its result in the panel; a null result closes the panel.
     */
    private fun showPanel(session: OverlaySession, what: String, resolve: (TextLookup?) -> TapResult?) {
        scope.launch {
            val panel = withContext(Dispatchers.IO) {
                val dictionaries = Dictionaries.get(this@SenriganService)
                val installed = dictionaries.installed.value
                val hasTerms = installed.any { it.enabled && it.termCount > 0 }
                val lookup = if (hasTerms) TextLookup.of(dictionaries.lookup) else null
                val result = resolve(lookup) ?: return@withContext null
                val presenter = EntryPresenter(dictionaries.store)
                val frequency = installed.firstOrNull { it.id == dictionaries.lookup.frequencyDictionaryId }
                PanelData(
                    tap = result,
                    entries = result.groups.take(MAX_GROUPS).map(presenter::present),
                    hasDictionaries = hasTerms,
                    frequencyLabel = frequency?.let { frequencyLabel(it.title) },
                )
            }
            if (overlay.session !== session) return@launch // closed meanwhile
            session.panel = panel // null (no text there) closes the panel if one is open
            // Settings › Lookup & mining › Autoplay word audio: the best match's clip.
            panel?.entries?.firstOrNull()?.let { first ->
                if (io.github.louscmh.senrigan.settings.SettingsStore.get(this@SenriganService)[io.github.louscmh.senrigan.settings.Settings.AutoplayAudio]) {
                    audio.play(session, first.term, first.reading, toggle = false)
                }
            }
            if (BuildConfig.DEBUG && panel != null) Log.d(TAG, "$what → ${panel.tap.char} ${panel.tap.matchedText} ${panel.tap.term} (of ${panel.tap.alternatives.map { it.term }})")
        }
    }

    /** "JPDBv2㋕" → "JPDB": the leading capitals of a frequency dictionary's title, for its badge. */
    private fun frequencyLabel(title: String): String =
        Regex("^[A-Z]+").find(title)?.value?.takeIf { it.length >= 2 } ?: EntryPresenter.shortTitle(title)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bubble?.onScreenChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString().orEmpty()
        if (pkg == packageName) {
            // Our settings screens (MainActivity) hide the bubble until another app comes to the
            // front. Our other windows (overlay, review page) leave everything as it is.
            if (cls == io.github.louscmh.senrigan.MainActivity::class.java.name && !ownScreenInFront) {
                ownScreenInFront = true
                updateBubbleAllowed()
            }
            return
        }
        if (pkg == "com.android.systemui" || pkg in inputMethodPackages) return
        // Real app switches name the activity (ChromeTabbedActivity, UnityPlayerActivity,
        // android.app.NativeActivity, …). Panels and popups name a plain view class instead, and
        // Samsung's launcher sends one of those when the notification shade closes over another
        // app, so they would wrongly replace the game.
        if (cls.startsWith("android.widget.") || cls.startsWith("android.view.")) return
        foregroundPackage = pkg
        ownScreenInFront = false
        // Per-app visibility; "hide until I switch apps" ends when another app comes to the front.
        if (bubbleHiddenIn != null && bubbleHiddenIn != pkg) bubbleHiddenIn = null
        updateBubbleAllowed()
    }

    // ---- trigger (phase 5, milestone 3) ----

    private val settings by lazy { SettingsStore.get(this) }

    /** Senrigan's own settings screens are in front: no bubble over them (until an app switch). */
    private var ownScreenInFront = false

    /** "Hide until I switch apps": the app the bubble was hidden in. */
    private var bubbleHiddenIn: String? = null

    private val volumeKey by lazy { VolumeKeyDetector { settings[Settings.VolumeKey] } }

    /** What a bubble tap or long press does (Settings › Trigger › Bubble). */
    private fun bubbleAction(action: BubbleAction) {
        when (action) {
            BubbleAction.CAPTURE -> capture()
            BubbleAction.HIDE_UNTIL_APP_SWITCH -> {
                bubbleHiddenIn = foregroundPackage ?: "?"
                updateBubbleAllowed()
                Toast.makeText(this, "Bubble hidden until you switch apps", Toast.LENGTH_SHORT).show()
            }
            BubbleAction.OPEN_SETTINGS -> startActivity(
                android.content.Intent(this, io.github.louscmh.senrigan.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            BubbleAction.NOTHING -> Unit
        }
    }

    private fun updateBubbleAllowed() {
        val b = bubble ?: return
        val hiddenIn = bubbleHiddenIn?.let { if (it == "?") foregroundPackage else it }
        b.setAllowed(TriggerRules.bubbleShown(settings[Settings.BubbleShownIn], settings[Settings.BubbleApps], foregroundPackage, hiddenIn, ownScreenInFront))
    }

    /** Settings that change while the service runs: bubble look, where it shows, the volume key. */
    private fun followTriggerSettings() {
        scope.launch {
            kotlinx.coroutines.flow.merge(settings.flow(Settings.BubbleSizeDp), settings.flow(Settings.BubbleOpacity))
                .collect { bubble?.applyLook() }
        }
        scope.launch {
            kotlinx.coroutines.flow.merge(settings.flow(Settings.BubbleShownIn), settings.flow(Settings.BubbleApps))
                .collect { updateBubbleAllowed() }
        }
        scope.launch { settings.flow(Settings.VolumeKey).collect { setKeyFiltering(it != VolumeKeyTrigger.OFF) } }
    }

    /**
     * Key events reach the service only while the volume-key shortcut is on (requested at run
     * time): off, the idle budget stays one callback per app switch.
     */
    private fun setKeyFiltering(on: Boolean) {
        val info = serviceInfo ?: return
        val flag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val next = if (on) info.flags or flag else info.flags and flag.inv()
        if (next == info.flags) return
        info.flags = next
        serviceInfo = info
    }

    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        val r = volumeKey.onKey(
            volumeUp = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP,
            volumeDown = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
            down = event.action == android.view.KeyEvent.ACTION_DOWN,
            repeat = event.repeatCount,
            at = event.eventTime,
        )
        // Debug builds: volume keys only (never other keys, which may be typing).
        val isVolume = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
        if (BuildConfig.DEBUG && isVolume) Log.d(TAG, "key ${event.keyCode} ${if (event.action == android.view.KeyEvent.ACTION_DOWN) "down" else "up"} repeat=${event.repeatCount} t=${event.eventTime} → $r")
        if (r.capture) android.os.Handler(mainLooper).post { capture() }
        return r.consume
    }

    /**
     * The Quick Settings tile: close the notification shade first (it would be in the
     * screenshot), then capture once it's gone.
     */
    fun captureFromTile() {
        if (android.os.Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        else performGlobalAction(GLOBAL_ACTION_BACK)
        android.os.Handler(mainLooper).postDelayed({ capture() }, TILE_CAPTURE_DELAY_MS)
    }

    override fun onInterrupt() = Unit

    /** The system unbinds when the service is turned off (Settings or the accessibility shortcut). */
    override fun onUnbind(intent: Intent?): Boolean {
        connectedFlow.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        connectedFlow.value = false
        uninstallDebugHooks()
        scope.cancel()
        recognizer.close()
        if (overlay.isShowing) overlay.dismiss()
        disarmGuards()
        bubble?.remove()
        bubble = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        /** The shade's closing animation, before the tile's capture. */
        private const val TILE_CAPTURE_DELAY_MS = 450L
        const val TAG = "Senrigan"

        /** Lookup groups shown per tap: the best match plus "other matches". */
        private const val MAX_GROUPS = 8

        /** The running service, if enabled and connected (main thread only). */
        @Volatile
        var instance: SenriganService? = null
            private set

        /**
         * Live signal from the service itself: true from onServiceConnected until onUnbind/onDestroy.
         * The app's screens run in the same process, so they can collect it and update at once.
         */
        val connected: StateFlow<Boolean> get() = connectedFlow
        private val connectedFlow = MutableStateFlow(false)

        /** Whether the service is on: connected right now, or enabled in Accessibility settings. */
        fun isOn(context: Context): Boolean = connectedFlow.value || isEnabled(context)

        /** Whether the user has enabled the service in Accessibility settings. */
        fun isEnabled(context: Context): Boolean = listsService(
            AndroidSettings.Secure.getString(context.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            ComponentName(context, SenriganService::class.java),
        )

        /**
         * Whether the `enabled_accessibility_services` value (entries separated by ':') names [me].
         * Entries come in either form, depending on how the service was turned on (Settings, the
         * accessibility shortcut, the phone maker's own screens): `pkg/full.Class` or `pkg/.Class`.
         * unflattenFromString expands the short form, so components are compared, not strings.
         */
        @VisibleForTesting
        internal fun listsService(setting: String?, me: ComponentName): Boolean =
            setting.orEmpty().split(':').any { entry ->
                ComponentName.unflattenFromString(entry.trim())?.let {
                    it.packageName == me.packageName && it.className == me.className
                } == true
            }
    }
}
