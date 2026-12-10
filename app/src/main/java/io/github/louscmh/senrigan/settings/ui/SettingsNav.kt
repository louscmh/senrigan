package io.github.louscmh.senrigan.settings.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The app's screens and the moves between them, starting at [start]. Navigation is a single
 * remembered value; Back goes to the screen a sub-screen was opened from ([parentOf]). Screens
 * slide (design/theme.md › Motion), and the back gesture previews the screen behind (predictive
 * back): the gesture's progress drives the same transition a tap would animate.
 */
@Composable
fun SettingsNav(start: SettingsScreen) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    var screen by rememberSaveable { mutableStateOf(start) }
    // Which way the slide goes: set by every move, read by the transition below.
    var goingBack by remember { mutableStateOf(false) }
    val still = LocalReduceMotion.current
    val open = { s: SettingsScreen -> goingBack = false; screen = s }
    val back = { goingBack = true; screen = parentOf(screen) }

    // A transition that can be driven by hand: the back gesture seeks it (predictive
    // back previews the screen behind), a tap animates it. It follows `screen`.
    val nav = remember { SeekableTransitionState(screen) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(screen) {
        if (nav.currentState == screen && nav.targetState == screen) return@LaunchedEffect
        if (still) nav.snapTo(screen) else nav.animateTo(screen)
    }

    // Inside setup, Back steps back (its own BackHandler, which comes first). On its
    // first step: the first run leaves the app (setup shows again next time); "Run
    // setup again" returns here.
    val firstRun = screen == SettingsScreen.ONBOARDING && !store[Settings.OnboardingDone]
    PredictiveBackHandler(enabled = screen != SettingsScreen.HOME && !firstRun) { progress ->
        val from = screen
        val to = parentOf(from)
        goingBack = true
        try {
            progress.collect { if (!still) nav.seekTo(Motion.seekFraction(it.progress), targetState = to) }
            screen = to // the LaunchedEffect above finishes the slide
        } catch (e: CancellationException) {
            // Gesture let go before the threshold: slide back to where it was. This coroutine is
            // being cancelled, so the slide runs in the screen's own scope.
            scope.launch { if (!still) nav.animateTo(from) else nav.snapTo(from) }
            throw e
        }
    }

    Box(Modifier.fillMaxSize().background(Lantern.Bg)) {
        rememberTransition(nav, label = "screens").AnimatedContent(
            transitionSpec = { with(Motion) { screens(forward = !goingBack, still = still) } },
        ) { shown ->
            when (shown) {
                SettingsScreen.HOME -> HomeScreen(open = open)
                SettingsScreen.ONBOARDING -> OnboardingScreen { open(SettingsScreen.HOME) }
                SettingsScreen.BUBBLE -> BubbleScreen(open, back)
                SettingsScreen.BUBBLE_APPS -> BubbleAppsScreen(back)
                SettingsScreen.VOLUME_KEY -> VolumeKeyScreen(back)
                SettingsScreen.PANEL -> PanelScreen(back)
                SettingsScreen.DICTIONARIES -> DictionariesScreen(back)
                SettingsScreen.ANKI -> AnkiScreen(back)
                SettingsScreen.ABOUT -> AboutScreen(back)
                SettingsScreen.MINED -> MinedScreen(back)
                SettingsScreen.SETUP -> SetupScreen(open, back)
            }
        }
    }
}

/** The screen a sub-screen was opened from: where Back goes. */
fun parentOf(s: SettingsScreen) = when (s) {
    SettingsScreen.ABOUT -> SettingsScreen.SETUP
    SettingsScreen.BUBBLE_APPS, SettingsScreen.VOLUME_KEY -> SettingsScreen.BUBBLE
    else -> SettingsScreen.HOME
}
