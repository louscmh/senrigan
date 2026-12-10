package io.github.louscmh.senrigan.settings.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Predictive back in [SettingsNav]: the back gesture's progress previews the screen behind, letting
 * go early stays put, finishing goes back. The gesture is played through the activity's back
 * dispatcher, as the system does (the test phone uses 3-button navigation, which has no gesture).
 * Animations are on and the clock is advanced by hand (the home screen's seigaiha never stops).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w392dp-h1100dp-port-xhdpi")
class SettingsNavTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun workManager() = WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
    @After fun forgetAppData() = AppData.closeForTests()

    private val dispatcher get() = compose.activity.onBackPressedDispatcher
    private fun event(progress: Float) = BackEventCompat(10f, 800f, progress, BackEventCompat.EDGE_LEFT)

    /** Text only on the Bubble screen, and only on home. */
    private val onBubble = "Drag the bubble to move it."
    private val onHome = "RECENTLY MINED"
    private fun count(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun openBubble() {
        compose.mainClock.autoAdvance = false
        compose.setContent { SettingsTheme(reduceMotion = false) { SettingsNav(SettingsScreen.BUBBLE) } }
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodesWithText(onBubble).assertCountEquals(1)
        compose.onAllNodesWithText(onHome).assertCountEquals(0)
    }

    private fun gesture(vararg progress: Float) {
        compose.runOnUiThread {
            dispatcher.dispatchOnBackStarted(event(0f))
            for (p in progress) dispatcher.dispatchOnBackProgressed(event(p))
        }
        compose.mainClock.advanceTimeBy(100)
    }

    @Test fun halfwayShowsBothThenCancelStays() {
        openBubble()
        gesture(0.2f, 0.5f)
        // Mid-gesture: home is drawn behind the Bubble screen, which has moved halfway right.
        check(count(onHome) == 1 && count(onBubble) == 1) { "both screens should be drawn mid-gesture" }
        compose.onRoot().captureRoboImage("src/test/screenshots/nav_back_preview.png")

        compose.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onAllNodesWithText(onBubble).assertCountEquals(1)
        compose.onAllNodesWithText(onHome).assertCountEquals(0)
    }

    @Test fun finishedGestureGoesBack() {
        openBubble()
        gesture(0.3f, 0.6f)
        compose.runOnUiThread { dispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onAllNodesWithText(onHome).assertCountEquals(1)
        compose.onAllNodesWithText(onBubble).assertCountEquals(0)
    }
}
