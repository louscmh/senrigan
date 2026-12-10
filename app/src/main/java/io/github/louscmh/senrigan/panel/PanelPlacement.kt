package io.github.louscmh.senrigan.panel

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.content.edit
import io.github.louscmh.senrigan.R
import kotlin.math.roundToInt

/** Settings › Panel (design/panel.md › Panel position setting; Settings.PanelLandscape/PanelPortrait). Auto = away from the tapped word. */
enum class LandscapePosition(val label: String) { AUTO("Auto"), LEFT("Left"), RIGHT("Right") }
enum class PortraitPosition(val label: String) { AUTO("Auto"), TOP("Top"), BOTTOM("Bottom") }

enum class PanelSide {
    LEFT, RIGHT, TOP, BOTTOM;

    val isSheet: Boolean get() = this == TOP || this == BOTTOM
}

/**
 * Which side the panel goes: landscape → a side panel away from the tapped word (tap in the left
 * half → right); portrait → a sheet away from it (word in the top half → from the bottom, in the
 * bottom half, the usual dialogue box, → from the top). A fixed setting wins.
 */
fun choosePanelSide(
    screenWidth: Float, screenHeight: Float, tapX: Float, tapY: Float,
    landscape: LandscapePosition, portrait: PortraitPosition,
): PanelSide = if (screenWidth > screenHeight) {
    when (landscape) {
        LandscapePosition.LEFT -> PanelSide.LEFT
        LandscapePosition.RIGHT -> PanelSide.RIGHT
        LandscapePosition.AUTO -> if (tapX < screenWidth / 2) PanelSide.RIGHT else PanelSide.LEFT
    }
} else {
    when (portrait) {
        PortraitPosition.TOP -> PanelSide.TOP
        PortraitPosition.BOTTOM -> PanelSide.BOTTOM
        PortraitPosition.AUTO -> if (tapY < screenHeight / 2) PanelSide.BOTTOM else PanelSide.TOP
    }
}

/**
 * The panel's container on [side], inside a box that already has the safe-drawing insets. Side
 * panels: 330 dp (at most 60% of the width), full height, 12 dp from the edges. Sheets: full
 * width, half the height, a drag handle on the edge facing the screen pulls them taller.
 * Background at 95% opacity; taps inside never reach the frozen screen. [onBounds] reports the
 * panel's bounds in window pixels (for moving the exit control out of its way).
 */
@Composable
fun BoxScope.PanelContainer(
    side: PanelSide,
    maxWidth: Dp,
    maxHeight: Dp,
    onBounds: (Rect) -> Unit,
    /** Side panels: their width (Settings.PanelWidthDp), at most 60% of the screen. */
    sideWidth: Dp = PanelDimens.PanelWidth,
    /** Side panels: space to the screen edges (see [sidePanelEdges]); sheets ignore it. */
    edges: PaddingValues = PaddingValues(12.dp),
    /** Drawn over the content at the panel's bottom edge (the snackbar); not scrolled. */
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val bg = PanelColors.Background.copy(alpha = PanelColors.BackgroundAlpha)
    val consumeTaps = Modifier.pointerInput(Unit) { detectTapGestures { } }
    val report = Modifier.onGloballyPositioned { onBounds(it.boundsInRoot()) }
    if (!side.isSheet) {
        val width = min(sideWidth, maxWidth * 0.6f)
        Box(
            Modifier.align(if (side == PanelSide.RIGHT) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(edges).width(width).fillMaxHeight()
                .shadow(16.dp, RoundedCornerShape(PanelDimens.Radius), clip = false)
                .background(bg, RoundedCornerShape(PanelDimens.Radius))
                .then(consumeTaps).then(report),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 16.dp)) { content() }
            bottomBar?.let { Box(Modifier.align(Alignment.BottomCenter).padding(10.dp)) { it() } }
        }
    } else {
        var fraction by remember(side) { mutableFloatStateOf(0.5f) }
        val density = LocalDensity.current
        val heightPx = with(density) { maxHeight.toPx() }
        val shape = if (side == PanelSide.BOTTOM) RoundedCornerShape(topStart = PanelDimens.SheetRadius, topEnd = PanelDimens.SheetRadius)
        else RoundedCornerShape(bottomStart = PanelDimens.SheetRadius, bottomEnd = PanelDimens.SheetRadius)
        val handle = @Composable {
            Box(
                Modifier.fillMaxWidth().height(24.dp)
                    .pointerInput(side) {
                        detectVerticalDragGestures { change, dy ->
                            change.consume()
                            val delta = (if (side == PanelSide.BOTTOM) -dy else dy) / heightPx
                            fraction = (fraction + delta).coerceIn(0.3f, 0.92f)
                        }
                    }
                    .semantics { contentDescription = "Drag to resize" },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(40.dp, 4.dp).background(PanelColors.Handle, RoundedCornerShape(2.dp))) }
        }
        Box(
            Modifier.align(if (side == PanelSide.BOTTOM) Alignment.BottomCenter else Alignment.TopCenter)
                .fillMaxWidth().height(maxHeight * fraction)
                .shadow(16.dp, shape, clip = false)
                .background(bg, shape)
                .then(consumeTaps).then(report),
        ) {
            Column {
                if (side == PanelSide.BOTTOM) handle()
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 10.dp, top = if (side == PanelSide.TOP) 8.dp else 0.dp, bottom = 8.dp),
                ) { content() }
                if (side == PanelSide.TOP) handle()
            }
            bottomBar?.let {
                Box(Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = if (side == PanelSide.TOP) 28.dp else 10.dp)) { it() }
            }
        }
    }
}

/**
 * Space between a side panel and the screen edges, in a window that covers the whole display.
 * Every edge clears the system bars plus the normal 12 dp margin, except an edge with the camera
 * cutout: there the panel clears the cutout's actual bounding rect plus only 4 dp, so the panel
 * isn't pushed further in than the hole requires.
 */
@Composable
fun sidePanelEdges(): PaddingValues {
    val view = LocalView.current
    val density = LocalDensity.current
    // Read through Compose so this recomposes when the insets change (e.g. after a rotation).
    val cutoutLeft = WindowInsets.displayCutout.getLeft(density, LayoutDirection.Ltr)
    val cutoutRight = WindowInsets.displayCutout.getRight(density, LayoutDirection.Ltr)
    val bars = WindowInsets.systemBars
    val barLeft = bars.getLeft(density, LayoutDirection.Ltr)
    val barRight = bars.getRight(density, LayoutDirection.Ltr)
    val barTop = bars.getTop(density)
    val barBottom = bars.getBottom(density)
    val rects = view.rootWindowInsets?.displayCutout?.boundingRects.orEmpty()
    val width = view.width
    // How far the cutout reaches in from each side edge (its bounding rect, not the full inset strip).
    val holeLeft = if (cutoutLeft > 0) rects.filter { it.left <= 0 }.maxOfOrNull { it.right } ?: cutoutLeft else 0
    val holeRight = if (cutoutRight > 0 && width > 0) rects.filter { it.right >= width }.maxOfOrNull { width - it.left } ?: cutoutRight else 0
    fun edge(hole: Int, bar: Int) = with(density) {
        if (hole > 0) maxOf(hole, bar).toDp() + CUTOUT_GAP else bar.toDp() + PANEL_MARGIN
    }
    return with(density) {
        PaddingValues(
            start = edge(holeLeft, barLeft),
            end = edge(holeRight, barRight),
            top = barTop.toDp() + PANEL_MARGIN,
            bottom = barBottom.toDp() + PANEL_MARGIN,
        )
    }
}

private val PANEL_MARGIN = 12.dp
private val CUTOUT_GAP = 4.dp

/**
 * Where the exit control goes: the bubble's spot, unless the panel covers it; then just outside
 * the panel's inner edge, at the same height (side panel) or the same x (sheet).
 */
fun exitPosition(bubble: Rect, panel: Rect?, side: PanelSide?, gapPx: Float, screen: Rect): Rect {
    if (panel == null || side == null || !panel.overlaps(bubble)) return bubble
    val moved = when (side) {
        PanelSide.RIGHT -> bubble.translate(panel.left - gapPx - bubble.right, 0f)
        PanelSide.LEFT -> bubble.translate(panel.right + gapPx - bubble.left, 0f)
        PanelSide.BOTTOM -> bubble.translate(0f, panel.top - gapPx - bubble.bottom)
        PanelSide.TOP -> bubble.translate(0f, panel.bottom + gapPx - bubble.top)
    }
    // Keep it on screen.
    val dx = when {
        moved.left < screen.left -> screen.left - moved.left
        moved.right > screen.right -> screen.right - moved.right
        else -> 0f
    }
    val dy = when {
        moved.top < screen.top -> screen.top - moved.top
        moved.bottom > screen.bottom -> screen.bottom - moved.bottom
        else -> 0f
    }
    return moved.translate(dx, dy)
}

/**
 * Leaves the overlay: the bubble's eye with a small ✕, so it reads as "close Senrigan", unlike
 * the panel's own ✕ (which only closes the panel).
 */
@Composable
fun ExitControl(at: Rect, onExit: () -> Unit) {
    val density = LocalDensity.current
    val size = with(density) { at.width.toDp() }
    Box(
        Modifier.offset { IntOffset(at.left.roundToInt(), at.top.roundToInt()) }.size(size)
            .semantics { contentDescription = "Exit Senrigan" },
    ) {
        Box(
            Modifier.matchParentSize()
                .background(PanelColors.Background.copy(alpha = 0.9f), CircleShape)
                .border(1.5.dp, androidx.compose.ui.graphics.Color(0xA0FFD25A), CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Exit Senrigan", onClick = onExit),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                painterResource(R.drawable.ic_notification), contentDescription = null, Modifier.size(size * 0.5f),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(PanelColors.Text),
            )
        }
        // Small ✕ badge on the top-right of the eye.
        Box(
            Modifier.align(Alignment.TopEnd).size(size * 0.38f)
                .background(PanelColors.Text, CircleShape)
                .border(2.dp, PanelColors.Background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            PanelIcon(PanelIcons.Close, PanelColors.Background, (size.value * 0.24f).roundToInt().coerceAtLeast(8))
        }
    }
}
