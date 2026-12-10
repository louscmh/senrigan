package io.github.louscmh.senrigan.settings.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The "Lantern" theme of the app's own screens (design/theme.md): every colour and surface in one
 * place. The overlay panel doesn't use it (it keeps PanelColors, neutral over games).
 */
object Lantern {
    val Bg = Color(0xFF191E2A)
    val Banner = Color(0xFF252C3D)
    val WaveLine = Color(0xFF353D52)
    /** Seigaiha strokes on the plain background (onboarding), one step fainter than on the banner. */
    val WaveLineOnBg = Color(0xFF2C3344)
    val CardTop = Color(0xFF282C3A)
    val CardBottom = Color(0xFF20242F)
    val Divider = Color(0xFF2F3546)
    val DividerMined = Color(0xFF3B4255)
    val Control = Color(0xFF323A4F)
    val Handle = Color(0xFF59617A)

    val Text = Color(0xFFF3EFE6)
    val Text2 = Color(0xFFB4B9C6)
    val Text3 = Color(0xFF8A90A0)

    /** On / live (never gold for "on"). */
    val Live = Color(0xFF6EE0A0)
    val LiveTop = Color(0xFF8FF0B8)
    val LiveBottom = Color(0xFF45C987)
    /** New / attention: update badges, today's bar, warnings. */
    val Gold = Color(0xFFE9C063)
    /** Mining and actions: primary buttons, switches, links. */
    val Vermilion = Color(0xFFE2614A)
    val Danger = Color(0xFFFF8A80)

    /** Tile colours: what each area means (design/theme.md › Tile colours). */
    val Jade = Color(0xFF4FB3A1) // Dictionaries
    val Violet = Color(0xFFA08AD8) // Bubble
    val Sky = Color(0xFF6AA6E0) // Panel
    val AnkiTile = Vermilion

    val Radius = 20.dp

    val cardBrush = Brush.verticalGradient(listOf(CardTop, CardBottom))
    val buttonBrush = Brush.verticalGradient(listOf(Color(0xFFE8735D), Color(0xFFD4553F)))
    val OnButton = Color(0xFFFFF8EF)
    val todayBar = Brush.verticalGradient(listOf(Color(0xFFF3D488), Color(0xFFD9A945)))
    val dayBar = Brush.verticalGradient(listOf(Color(0xFF59617A), Color(0xFF3C4356)))

    /** 1 px border, a little brighter at the top (the mockup's inner top highlight). */
    val edge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.11f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.05f)))
}

/** Material colours for the parts the kit doesn't draw itself (dialogs, menus, text fields). */
val LanternColorScheme = darkColorScheme(
    background = Lantern.Bg,
    surface = Lantern.Banner,
    surfaceContainer = Lantern.Banner,
    surfaceContainerHigh = Lantern.Banner,
    surfaceContainerHighest = Lantern.Control,
    surfaceContainerLow = Lantern.Banner,
    primary = Lantern.Vermilion,
    onPrimary = Lantern.OnButton,
    onSurface = Lantern.Text,
    onSurfaceVariant = Lantern.Text3,
    outline = Lantern.Control,
    error = Lantern.Danger,
)

/** True when the system's "Remove animations" is on (animator duration scale 0): nothing moves. */
val LocalReduceMotion = staticCompositionLocalOf { false }

fun reduceMotion(context: Context): Boolean =
    AndroidSettings.Global.getFloat(context.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** The theme of the app's screens. [reduceMotion] null = follow the system setting. */
@Composable
fun SettingsTheme(reduceMotion: Boolean? = null, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val still = reduceMotion ?: remember { reduceMotion(context) }
    CompositionLocalProvider(LocalReduceMotion provides still) {
        MaterialTheme(colorScheme = LanternColorScheme, content = content)
    }
}

/**
 * A card surface: the gradient, the edge and a soft shadow; [glow] adds a tile's corner glow
 * (top left), [minedGlow] the vermilion glow from the right edge (Recently mined).
 */
fun Modifier.lanternCard(
    shape: Shape = RoundedCornerShape(Lantern.Radius),
    glow: Color? = null,
    minedGlow: Boolean = false,
    shadow: Dp = 6.dp,
): Modifier = this
    .shadow(shadow, shape, ambientColor = Color.Black.copy(alpha = 0.18f), spotColor = Color.Black.copy(alpha = 0.18f))
    .background(Lantern.cardBrush, shape)
    .let { m ->
        if (glow == null && !minedGlow) m else m.drawBehind {
            if (glow != null) drawRect(
                Brush.radialGradient(
                    0f to glow.copy(alpha = 0.24f), 0.62f to glow.copy(alpha = 0f),
                    center = Offset.Zero, radius = size.width * 1.2f,
                ),
            )
            if (minedGlow) drawRect(
                Brush.horizontalGradient(
                    0f to Lantern.Vermilion.copy(alpha = 0f), 0.25f to Lantern.Vermilion.copy(alpha = 0f),
                    0.55f to Lantern.Vermilion.copy(alpha = 0.035f), 1f to Lantern.Vermilion.copy(alpha = 0.11f),
                ),
            )
        }
    }
    .border(1.dp, Lantern.edge, shape)

/**
 * The seigaiha (青海波) wave pattern: tile 40 × 20 dp of concentric circles (r 20 / 13.5 / 7),
 * scrolling one tile to the left every 7 s, then a fade to [base] at the top. Still when the
 * system removes animations. The tile is drawn once into a bitmap and repeated as a shader, so a
 * frame is one rectangle.
 */
@Composable
fun Seigaiha(modifier: Modifier, base: Color, line: Color, fade: List<Pair<Float, Float>>) {
    val density = LocalDensity.current
    val tileW = with(density) { 40.dp.toPx() }.roundToInt().coerceAtLeast(2)
    val tileH = tileW / 2
    val brush = remember(tileW, base, line) { ShaderBrush(ImageShader(seigaihaTile(tileW, tileH, base, line, with(density) { 1.4.dp.toPx() }).asImageBitmap(), TileMode.Repeated, TileMode.Repeated)) }
    val still = LocalReduceMotion.current
    val shift = if (still) null else rememberInfiniteTransition("seigaiha").animateFloat(
        0f, tileW.toFloat(), infiniteRepeatable(tween(7_000, easing = LinearEasing)), label = "shift",
    )
    Canvas(modifier) {
        // Read the animated value here only: each frame redraws, nothing recomposes.
        val dx = shift?.value ?: 0f
        translate(left = -dx) { drawRect(brush, size = size.copy(width = size.width + tileW)) }
        drawRect(Brush.verticalGradient(*fade.map { (at, alpha) -> at to base.copy(alpha = alpha) }.toTypedArray()))
    }
}

private fun seigaihaTile(w: Int, h: Int, base: Color, line: Color, stroke: Float): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.drawColor(base.toArgb())
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = base.toArgb(); style = Paint.Style.FILL }
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = line.toArgb(); style = Paint.Style.STROKE; strokeWidth = stroke }
    val u = w / 40f
    // The mockup's pattern, in its order: the lower scale first, the two upper half-scales over it.
    for ((cx, cy) in listOf(20f to 20f, 0f to 0f, 40f to 0f)) {
        for (r in listOf(20f, 13.5f, 7f)) {
            c.drawCircle(cx * u, cy * u, r * u, fill)
            c.drawCircle(cx * u, cy * u, r * u, ring)
        }
    }
    return bmp
}

/** The status card's live dot: a green dot in a soft halo, with a ring pulsing out every 2 s. */
@Composable
fun LiveDot(on: Boolean, modifier: Modifier = Modifier) {
    val still = LocalReduceMotion.current || !on
    Box(
        modifier.size(44.dp).background(
            if (on) Brush.radialGradient(listOf(Lantern.Live.copy(alpha = 0.26f), Lantern.Live.copy(alpha = 0.05f)))
            else Brush.radialGradient(listOf(Lantern.Text3.copy(alpha = 0.18f), Lantern.Text3.copy(alpha = 0.03f))),
            CircleShape,
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (!still) {
            val t by rememberInfiniteTransition("pulse").animateFloat(
                0f, 1f, infiniteRepeatable(tween(2_000, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "pulse",
            )
            Box(
                Modifier.size(14.dp)
                    .graphicsLayer { val s = 1f + 1.6f * t; scaleX = s; scaleY = s; alpha = 0.55f * (1f - t) }
                    .background(Lantern.Live, CircleShape),
            )
        }
        Box(
            Modifier.size(14.dp).background(
                if (on) Brush.verticalGradient(listOf(Lantern.LiveTop, Lantern.LiveBottom)) else Brush.verticalGradient(listOf(Lantern.Text3, Lantern.Handle)),
                CircleShape,
            ),
        )
    }
}
