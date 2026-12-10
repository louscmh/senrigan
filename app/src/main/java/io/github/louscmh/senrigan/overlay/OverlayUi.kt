package io.github.louscmh.senrigan.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import io.github.louscmh.senrigan.ocr.Box as OcrBox
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.tap.CharRef
import io.github.louscmh.senrigan.ocr.tap.Hit
import io.github.louscmh.senrigan.ocr.tap.Run
import io.github.louscmh.senrigan.ocr.tap.TapResolver
import androidx.compose.runtime.rememberUpdatedState
import io.github.louscmh.senrigan.ocr.tap.TapMapper
import io.github.louscmh.senrigan.ocr.tap.TapResult
import io.github.louscmh.senrigan.panel.ExitControl
import io.github.louscmh.senrigan.panel.LookupPanel
import io.github.louscmh.senrigan.panel.OcrResultCard
import io.github.louscmh.senrigan.panel.OfflineChip
import io.github.louscmh.senrigan.panel.PanelContainer
import io.github.louscmh.senrigan.panel.PanelAudio
import io.github.louscmh.senrigan.panel.PanelMining
import io.github.louscmh.senrigan.panel.PanelTextScale
import io.github.louscmh.senrigan.panel.PanelSnackbar
import io.github.louscmh.senrigan.panel.choosePanelSide
import io.github.louscmh.senrigan.panel.exitPosition
import io.github.louscmh.senrigan.panel.sidePanelEdges


/** The flash of the tappable line boxes when OCR finishes, before the spotlight settles. */
private const val FLASH_MS = 700f

/** How long the snackbar stays: "Added" with Undo (design/panel.md: ~4 s), and errors. */
private const val SNACK_MS = 4_000L
private const val SNACK_ERROR_MS = 6_000L

/**
 * The full-screen overlay. The screenshot is drawn at (0, 0) at 1:1 pixel scale and never moved,
 * scaled or redrawn: the window covers the whole display (system bars included), so each
 * screenshot pixel lands exactly on the screen pixel it was captured from and the game looks
 * frozen. Taps arrive in the same pixel coordinates as the OCR boxes.
 *
 * Layers, bottom to top: screenshot, shimmer (while OCR runs) or spotlight, gold match highlight,
 * finger-down highlight, chips, cards and panel (inside the safe-drawing insets), exit control
 * (where the bubble was, moved out of the panel's way).
 */
@Composable
fun OverlayScreen(
    session: OverlaySession,
    debug: Boolean,
    onTap: (Offset) -> Unit,
    onClose: () -> Unit,
    /** Press and drag across text: look up exactly the characters from the first hit to the second. */
    onSelectSpan: (Hit, Hit) -> Unit = { _, _ -> },
    /** A chip of the panel's alternatives row: show that match for the same tap. */
    onAlternative: (TapResolver.Candidate) -> Unit = {},
    onSaveFixture: (() -> Unit)? = null,
    onRetry: () -> Unit = {},
    mining: io.github.louscmh.senrigan.service.OverlayMining? = null,
    audio: io.github.louscmh.senrigan.service.OverlayAudio? = null,
) {
    val image = remember(session) { session.screenshot.asImageBitmap() }
    val spotlightContext = LocalContext.current
    val phase = session.phase
    val ready = phase as? OverlaySession.Phase.Ready
    // Where the finger is while it's down: its character is highlighted before release.
    var pressedAt by remember(session) { mutableStateOf<Offset?>(null) }
    val pressed: CharRef? = pressedAt?.let { p ->
        ready?.let { TapMapper.hitTest(it.doc, p.x.toDouble(), p.y.toDouble(), it.runs)?.ref }
    }
    // A press that was dragged onto another character: the span being selected (first, last).
    var dragSpan by remember(session) { mutableStateOf<Pair<Hit, Hit>?>(null) }
    // The gesture block below starts once per session; this lets it see the phase as it is now.
    val currentReady by rememberUpdatedState(ready)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(session) {
                // Like detectTapGestures, but reports the finger position while it's down, and the
                // tap is where the finger is released. Taps the panel or ✕ consumed don't count.
                //
                // Press on a character and drag to another one of the same text: a selection. From
                // then on the span from the first character to the one under the finger is shown,
                // and releasing looks up exactly that span instead of tapping. The drag has to
                // pass the touch slop too, so a tap that lands on a character boundary stays a tap.
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun hitAt(p: Offset): Hit? =
                        currentReady?.let { TapMapper.hitTest(it.doc, p.x.toDouble(), p.y.toDouble(), it.runs) }
                    val first = hitAt(down.position)
                    var last: Hit? = null
                    var position = down.position
                    pressedAt = position
                    var released = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        position = change.position
                        if (!change.pressed) {
                            change.consume()
                            released = true
                            break
                        }
                        if (first != null) {
                            // Off the text or onto another text: the selection keeps its last end.
                            val under = hitAt(position)?.takeIf { it.run == first.run }
                            val selecting = last != null ||
                                (under != null && under.ref != first.ref && (position - down.position).getDistance() > viewConfiguration.touchSlop)
                            if (selecting && under != null) last = under
                        }
                        if (last != null) {
                            pressedAt = null
                            dragSpan = first!! to last
                        } else {
                            pressedAt = position
                        }
                    }
                    pressedAt = null
                    dragSpan = null
                    val end = last
                    if (released) if (first != null && end != null) onSelectSpan(first, end) else onTap(position)
                }
            },
    ) {
        val screenWidthPx = constraints.maxWidth.toFloat()
        val screenHeightPx = constraints.maxHeight.toFloat()
        // Black first: the window is opaque, so anything the screenshot doesn't cover (a fixture of
        // the other orientation) would otherwise keep old frames and smear.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black)
            drawImage(image, topLeft = Offset.Zero)
        }
        when (phase) {
            OverlaySession.Phase.Loading -> Shimmer()
            is OverlaySession.Phase.Ready -> {
                Spotlight(phase.doc, remember(phase) { io.github.louscmh.senrigan.settings.SettingsStore.get(spotlightContext)[io.github.louscmh.senrigan.settings.Settings.SpotlightDim] })
                session.tap?.let { Highlight(phase.doc, it) }
                pressed?.let { PressedChar(phase.doc, it) }
                dragSpan?.let { (from, to) -> SelectedSpan(phase.doc, phase.runs[from.run], from.offset, to.offset) }
            }
            is OverlaySession.Phase.Failed, OverlaySession.Phase.Black -> Unit
        }
        // UI (chips, panel, cards) stays clear of the camera cutout, status bar and gesture bar;
        // only the screenshot and the highlights, which must line up with it, cover the display.
        val panel = session.panel
        val context = LocalContext.current
        val settings = remember { io.github.louscmh.senrigan.settings.SettingsStore.get(context) }
        // Panel width and text size (Settings › Panel), read when a panel opens.
        val panelLook = remember(panel) {
            settings[io.github.louscmh.senrigan.settings.Settings.PanelWidthDp].dp to settings[io.github.louscmh.senrigan.settings.Settings.PanelTextScale]
        }
        val positions = remember(panel) {
            settings[io.github.louscmh.senrigan.settings.Settings.PanelLandscape] to settings[io.github.louscmh.senrigan.settings.Settings.PanelPortrait]
        }
        val side = if (panel != null && ready != null) {
            val ref = panel.tap.hit.ref
            val box = ready.doc.line(ref.block, ref.line).chars[ref.char].box
            choosePanelSide(screenWidthPx, screenHeightPx, box.cx.toFloat(), box.cy.toFloat(), positions.first, positions.second)
        } else null
        var panelBounds by remember(session) { mutableStateOf<Rect?>(null) }
        val panelMining = PanelMining(
            minedDeck = { e -> mining?.minedDeck(session, e.term, e.reading) },
            busy = session.mining,
            onShown = { e -> mining?.checkMined(session, e) },
            onQuickAdd = { e -> mining?.quickAdd(session, e) },
            onReview = { e -> mining?.openReview(session, e) },
        )
        val panelAudio = PanelAudio(
            state = { e -> session.audio[OverlaySession.minedKey(e.term, e.reading)] },
            onPlay = { e -> audio?.play(session, e.term, e.reading) },
        )
        val snack = session.snack
        LaunchedEffect(snack?.id) {
            if (snack == null) return@LaunchedEffect
            kotlinx.coroutines.delay(if (snack.undo != null) SNACK_MS else SNACK_ERROR_MS)
            if (session.snack?.id == snack.id) session.snack = null
        }
        val snackbar: (@Composable () -> Unit)? = snack?.let { s ->
            {
                PanelSnackbar(s.text, s.undo?.let { added -> { mining?.undo(session, added, s.term, s.reading); Unit } })
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            when (phase) {
                OverlaySession.Phase.Loading -> Unit
                OverlaySession.Phase.Black -> OcrResultCard(
                    "This screen can't be captured",
                    "Protected content (e.g. an Incognito tab) shows up black.",
                    onRetry = null, onExit = onClose, modifier = Modifier.align(Alignment.Center),
                )
                is OverlaySession.Phase.Failed -> OcrResultCard(
                    "Couldn't read the screen", phase.message, onRetry, onClose, Modifier.align(Alignment.Center),
                )
                is OverlaySession.Phase.Ready -> {
                    if (phase.runs.isEmpty()) {
                        OcrResultCard(
                            "No text found",
                            if (phase.engine == "mlkit") "Read with offline OCR." else null,
                            onRetry, onClose, Modifier.align(Alignment.Center),
                        )
                    }
                    if (phase.engine == "mlkit" && phase.note != "forced") {
                        OfflineChip(phase, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
                    }
                    if (debug) {
                        Row(Modifier.align(Alignment.TopStart)) {
                            Chip(listOfNotNull("${phase.engine} · ${phase.doc.blocks.size} blocks", phase.note).joinToString(" · "))
                            onSaveFixture?.let { save ->
                                Chip(if (session.fixtureSaved) "Saved ✓" else "Save fixture",
                                    Modifier.clickable(enabled = !session.fixtureSaved, onClick = save))
                            }
                        }
                    }
                    // Sheets (portrait) live inside the safe-drawing insets.
                    if (panel != null && side != null && side.isSheet) {
                        PanelContainer(side, maxWidth, maxHeight, onBounds = { panelBounds = it }, bottomBar = snackbar) {
                            PanelTextScale(panelLook.second) {
                                LookupPanel(panel, onClose = { session.panel = null }, importing = session.importing, mining = panelMining, audio = panelAudio, onAlternative = onAlternative)
                            }
                        }
                    }
                }
            }
        }
        // Side panels (landscape) take the whole window and keep their own edges: clear of the
        // system bars, and of the camera cutout's bounding rect with only a small gap.
        if (ready != null && panel != null && side != null && !side.isSheet) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                PanelContainer(side, maxWidth, maxHeight, onBounds = { panelBounds = it }, sideWidth = panelLook.first,
                    edges = sidePanelEdges(), bottomBar = snackbar) {
                    PanelTextScale(panelLook.second) {
                        LookupPanel(panel, onClose = { session.panel = null }, importing = session.importing, mining = panelMining, audio = panelAudio, onAlternative = onAlternative)
                    }
                }
            }
        }
        // Always present while the overlay is up (OverlayRules): the bubble's spot, pulled onto
        // the current screen, then moved out of the panel's way.
        val density = LocalDensity.current
        val screen = Rect(0f, 0f, screenWidthPx, screenHeightPx)
        val anchor = OverlayRules.exitAnchor(
            session.exitButton?.let { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) },
            screen, with(density) { 48.dp.toPx() },
        )
        val at = exitPosition(anchor, if (panel != null) panelBounds else null, side, with(density) { 8.dp.toPx() }, screen)
        ExitControl(at, onClose)
    }
}

private val HighlightGold = Color(0xFFFFC94D)

/** [b] padded by [pad] on every side as a rounded rect, rotated with the box, added to this path. */
private fun Path.addBox(b: OcrBox, pad: Float, radius: Float) {
    val w = b.w.toFloat() / 2 + pad
    val h = b.h.toFloat() / 2 + pad
    val shape = Path().apply { addRoundRect(RoundRect(-w, -h, w, h, CornerRadius(radius))) }
    // Matrix ops apply to the points in reverse order: rotate about the origin, then move into place.
    shape.transform(Matrix().apply { translate(b.cx.toFloat(), b.cy.toFloat()); rotateZ(b.angle.toFloat()) })
    addPath(shape)
}

/**
 * The tappable lines, shown when OCR finishes: their boxes flash briefly, then the frozen screen
 * settles to dimmed by [dimAmount] (Settings.SpotlightDim) everywhere except the tappable (main) lines. Ignored lines
 * and furigana aren't tappable, so they stay dimmed.
 */
@Composable
private fun Spotlight(doc: OcrDocument, dimAmount: Float) {
    val holes = remember(doc) {
        Path().apply {
            for (block in doc.blocks) for (line in block.lines) {
                if (!line.isMain) continue
                val t = line.thickness.toFloat()
                addBox(line.box, pad = t * 0.15f, radius = t * 0.3f)
            }
        }
    }
    val time = remember(doc) { Animatable(0f) }
    LaunchedEffect(doc) { time.animateTo(FLASH_MS, tween(FLASH_MS.toInt(), easing = LinearEasing)) }
    Canvas(Modifier.fillMaxSize()) {
        val t = time.value
        // Boxes: quick fade in (0–120 ms), hold, fade out (350–700 ms). Dim: fades in from 250 ms.
        val flash = when {
            t < 120f -> t / 120f
            t < 350f -> 1f
            else -> (1f - (t - 350f) / (FLASH_MS - 350f)).coerceAtLeast(0f)
        }
        val dim = dimAmount * ((t - 250f) / (FLASH_MS - 250f)).coerceIn(0f, 1f)
        if (dim > 0f) clipPath(holes, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = dim)) }
        if (flash > 0f) {
            drawPath(holes, Color.White.copy(alpha = 0.22f * flash))
            drawPath(holes, HighlightGold.copy(alpha = 0.9f * flash), style = Stroke(width = 2.dp.toPx()))
        }
    }
}

/**
 * Gold highlight on the matched span, in the game's own text: one rounded box per line the match
 * touches (a word can wrap onto the next line or column), rotated with the line. With no
 * dictionary match, just the tapped character.
 */
@Composable
private fun Highlight(doc: OcrDocument, tap: TapResult) {
    val refs = tap.matched.ifEmpty { listOf(tap.hit.ref) }
    val boxes = refs.groupBy { it.block to it.line }.map { (key, chars) ->
        val line = doc.line(key.first, key.second)
        OcrBox.union(chars.map { line.chars[it.char].box })
    }
    Canvas(Modifier.fillMaxSize()) {
        for (b in boxes) {
            val pad = minOf(b.w, b.h) * 0.08f.toDouble()
            val w = (b.w + 2 * pad).toFloat()
            val h = (b.h + 2 * pad).toFloat()
            val topLeft = Offset(b.cx.toFloat() - w / 2, b.cy.toFloat() - h / 2)
            val radius = CornerRadius(h.coerceAtMost(w) * 0.18f)
            rotate(b.angle.toFloat(), pivot = Offset(b.cx.toFloat(), b.cy.toFloat())) {
                drawRoundRect(HighlightGold.copy(alpha = 0.28f), topLeft, Size(w, h), radius)
                drawRoundRect(HighlightGold, topLeft, Size(w, h), radius, style = Stroke(width = 2.dp.toPx()))
            }
        }
    }
}

/**
 * The span being selected by a drag (white, like the pressed character): one box per line it
 * touches, from run offset [a] to [b] in either order.
 */
@Composable
private fun SelectedSpan(doc: OcrDocument, run: Run, a: Int, b: Int) {
    val refs = run.refs.subList(minOf(a, b), maxOf(a, b) + 1)
    val path = Path().apply {
        refs.groupBy { it.block to it.line }.forEach { (key, chars) ->
            val line = doc.line(key.first, key.second)
            val box = OcrBox.union(chars.map { line.chars[it.char].box })
            val s = minOf(box.w, box.h).toFloat()
            addBox(box, pad = s * 0.12f, radius = s * 0.2f)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        drawPath(path, Color.White.copy(alpha = 0.30f))
        drawPath(path, Color.White, style = Stroke(width = 2.dp.toPx()))
    }
}

/** The character under the finger while it's down (white, so it reads apart from the gold match). */
@Composable
private fun PressedChar(doc: OcrDocument, ref: CharRef) {
    val box = doc.line(ref.block, ref.line).chars[ref.char].box
    Canvas(Modifier.fillMaxSize()) {
        val s = minOf(box.w, box.h).toFloat()
        val path = Path().apply { addBox(box, pad = s * 0.12f, radius = s * 0.2f) }
        drawPath(path, Color.White.copy(alpha = 0.30f))
        drawPath(path, Color.White, style = Stroke(width = 2.dp.toPx()))
    }
}

/** A soft diagonal sheen sweeping across the frozen screen while OCR runs. */
@Composable
private fun Shimmer() {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )
    Canvas(Modifier.fillMaxSize()) {
        val band = size.width * 0.35f
        val x = (size.width + size.height) * progress - size.height
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent,
                0.5f to Color.White.copy(alpha = 0.16f),
                1f to Color.Transparent,
                start = Offset(x, 0f),
                end = Offset(x + band, band),
            ),
        )
    }
}

@Composable
private fun Chip(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier
            .padding(24.dp)
            .background(Color(0xCC1E1E24), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        color = Color.White,
        fontSize = 13.sp,
    )
}
