package io.github.louscmh.senrigan.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.louscmh.senrigan.data.MinedWord
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Screenshot tests of the app's own screens in the Lantern theme (design/theme.md), recorded and
 * checked like the panel's (PanelScreenshotTest). Animations are off (the system's "remove
 * animations"), so the seigaiha and the live dot are drawn still. Phone-sized portrait, tall
 * enough to show a whole screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w392dp-h1100dp-port-xhdpi")
class SettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Before fun workManager() = WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())

    /** Every test gets a fresh app, so the screens' shared data (AppData) starts over too. */
    @After fun forgetAppData() = AppData.closeForTests()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    private fun show(content: @Composable () -> Unit) = compose.setContent { SettingsTheme(reduceMotion = true, content = content) }

    private val zone = ZoneId.of("Asia/Tokyo")
    private val today = LocalDate.of(2026, 12, 10)
    private fun at(daysAgo: Long, h: Int, m: Int) = LocalDateTime.of(today.minusDays(daysAgo), java.time.LocalTime.of(h, m)).atZone(zone).toInstant()
    private val words = listOf(
        MinedWord(6, "シマ", "", "turf; territory", "Books", at(0, 21, 40)),
        MinedWord(5, "ダチ", "", "friend; buddy", "Books", at(0, 21, 12)),
        MinedWord(4, "媽祖", "まそ", "Mazu (sea goddess)", "Chrome", at(0, 9, 5)),
        MinedWord(3, "名誉毀損", "めいよきそん", "defamation; libel", "Books", at(1, 23, 50)),
        MinedWord(2, "分かる", "わかる", "to understand; to comprehend; to grasp; to see; to get…", "Chrome", at(1, 20, 1)),
        MinedWord(1, "行く", "いく", "to go; to move (towards)", null, at(4, 18, 30)),
    )

    private val home = HomeState(
        serviceOn = true, online = true, offlineOcr = null, batteryOptimised = false,
        bars = listOf(4, 9, 0, 7, 5, 11, 12), recent = words.take(5),
        dictionaries = 3, importing = false, updates = 1, anki = AnkiTile.Deck("日本語::Mining"),
        bubble = "48 dp · all apps", panel = "Auto · 330 dp · dim 40%", autoplay = false,
    )

    @Test fun homeWatching() {
        show { HomeContent(home, HomeActions(open = {})) }
        shot("home_watching")
    }

    /** First run: service off, nothing mined, no dictionaries, AnkiDroid missing, battery optimised. */
    @Test fun homeOffEmpty() {
        show {
            HomeContent(
                home.copy(
                    serviceOn = false, batteryOptimised = true, bars = List(7) { 0 }, recent = emptyList(),
                    dictionaries = 0, updates = 0, anki = AnkiTile.NotInstalled,
                ),
                HomeActions(open = {}),
            )
        }
        shot("home_off_empty")
    }

    @Test fun homeOfflineImporting() {
        show {
            HomeContent(
                home.copy(online = false, offlineOcr = "offline OCR downloading 40%", importing = true, updates = 0, anki = AnkiTile.NotConnected),
                HomeActions(open = {}),
            )
        }
        shot("home_offline_importing")
    }

    /** A newer release on GitHub: the gold banner under the title row. */
    @Test fun homeUpdateAvailable() {
        show { HomeContent(home.copy(update = "v1.0.1"), HomeActions(open = {})) }
        shot("home_update_available")
    }

    @Test fun minedList() {
        show { MinedContent(words, today, zone, onBack = {}) }
        shot("settings_mined")
    }

    @Test fun setup() {
        show { SetupScreen(open = {}, onBack = {}) }
        shot("settings_setup")
    }

    @Test fun bubble() {
        show { BubbleScreen(open = {}, onBack = {}) }
        shot("settings_bubble")
    }

    /** AnkiDroid isn't installed on the test "phone": the Get AnkiDroid row. */
    @Test fun ankiNotInstalled() {
        show { AnkiScreen(onBack = {}) }
        shot("settings_anki_not_installed")
    }

    /** No dictionaries: the recommended list with Download. */
    @Test fun dictionariesEmpty() {
        show { DictionariesScreen(onBack = {}) }
        // The database opens on a background thread.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("RECOMMENDED").fetchSemanticsNodes().isNotEmpty() }
        shot("settings_dictionaries_empty")
    }

    @Test fun onboardingWelcomeAndScreenAccess() {
        show { OnboardingScreen(onFinish = {}) }
        shot("onboarding_welcome")
        compose.onNodeWithText("Get started").performClick()
        compose.waitForIdle()
        shot("onboarding_screen_access")
    }

    /** The last step: one button, Open settings. */
    @Test fun onboardingDone() {
        show { OnboardingScreen(onFinish = {}, startStep = 5) }
        shot("onboarding_done")
    }
}
