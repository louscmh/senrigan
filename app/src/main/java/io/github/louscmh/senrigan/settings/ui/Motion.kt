package io.github.louscmh.senrigan.settings.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow

/**
 * Motion for the app's screens (design/theme.md › Motion): one curve and one duration for moving
 * between screens and between setup steps, a cross-fade for values that change while a screen is
 * open, and animated height for rows that come and go. Everything is instant when the system's
 * "Remove animations" is on ([LocalReduceMotion]).
 */
object Motion {
    /** Material's "emphasized" curve: quick start, long gentle settle. */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val SCREEN_MS = 300
    const val VALUE_MS = 220

    /**
     * The point in a screen transition where the screens have moved [moved] (0–1) of the way, so
     * a back gesture's progress can drive the transition with the screen following the finger
     * (the emphasized curve alone would move it most of the way in the first half).
     */
    fun seekFraction(moved: Float): Float {
        var lo = 0f
        var hi = 1f
        repeat(20) {
            val mid = (lo + hi) / 2
            if (Emphasized.transform(mid) < moved) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    /**
     * Between screens: forward, the new screen slides in from the right over the old one, which
     * shifts a fifth of the width left and fades; back is the same in reverse (the old screen on top).
     */
    fun <S> AnimatedContentTransitionScope<S>.screens(forward: Boolean, still: Boolean): ContentTransform {
        if (still) return EnterTransition.None togetherWith ExitTransition.None
        val t = tween<androidx.compose.ui.unit.IntOffset>(SCREEN_MS, easing = Emphasized)
        val f = tween<Float>(SCREEN_MS, easing = Emphasized)
        return if (forward) {
            slideInHorizontally(t) { it } togetherWith (slideOutHorizontally(t) { -it / 5 } + fadeOut(f, targetAlpha = 0.3f))
        } else {
            (slideInHorizontally(t) { -it / 5 } + fadeIn(f, initialAlpha = 0.3f)) togetherWith slideOutHorizontally(t) { it }
        }.apply { targetContentZIndex = if (forward) 1f else -1f }
    }

    /** Between setup steps: both steps move the whole width (they share one background) and fade. */
    fun <S> AnimatedContentTransitionScope<S>.steps(forward: Boolean, still: Boolean): ContentTransform {
        if (still) return EnterTransition.None togetherWith ExitTransition.None
        val dir = if (forward) 1 else -1
        val t = tween<androidx.compose.ui.unit.IntOffset>(SCREEN_MS, easing = Emphasized)
        return (slideInHorizontally(t) { it * dir } + fadeIn(tween(SCREEN_MS, easing = Emphasized))) togetherWith
            (slideOutHorizontally(t) { -it * dir } + fadeOut(tween(SCREEN_MS * 2 / 3)))
    }
}

/** Text that cross-fades when it changes (counts, progress, tile values) instead of jumping. */
@Composable
fun FadeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val still = LocalReduceMotion.current
    AnimatedContent(
        text, modifier,
        transitionSpec = {
            if (still) EnterTransition.None togetherWith ExitTransition.None
            else fadeIn(tween(Motion.VALUE_MS)) togetherWith fadeOut(tween(Motion.VALUE_MS))
        },
        contentAlignment = Alignment.CenterStart,
        label = "value",
    ) { Text(it, style = style, maxLines = maxLines, overflow = overflow) }
}

/** Animates this layout's height when rows appear or disappear (instant without animations). */
@Composable
fun Modifier.animateRows(): Modifier =
    if (LocalReduceMotion.current) this else animateContentSize(tween(Motion.VALUE_MS, easing = Motion.Emphasized))
