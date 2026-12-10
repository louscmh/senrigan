package io.github.louscmh.senrigan

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.lifecycle.lifecycleScope
import io.github.louscmh.senrigan.data.AppUpdateCheck
import io.github.louscmh.senrigan.panel.PanelFonts
import kotlinx.coroutines.launch
import io.github.louscmh.senrigan.recognition.OfflineOcrModel
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.ui.AppData
import io.github.louscmh.senrigan.settings.ui.SettingsNav
import io.github.louscmh.senrigan.settings.ui.SettingsScreen
import io.github.louscmh.senrigan.settings.ui.SettingsTheme

/**
 * The app's screen: the settings list with its sub-screens (phase 5; the overlay itself lives in
 * the accessibility service). The screens and the moves between them: [SettingsNav].
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app's screens are always dark (design/theme.md): light status and navigation bar icons.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // Fetch the offline OCR model now, while the phone is likely online, not at the first
        // offline capture when it's needed and can't be downloaded.
        OfflineOcrModel.ensure(this)
        // Open with data in place (design/theme.md › No pop-in): start loading now and hold the
        // first frame until the home screen's data and the UI font are there, at most 600 ms.
        // The font (Inter) comes from the downloadable-fonts provider, asynchronously: without
        // this, the first frame uses the fallback font and the layout shifts when Inter arrives.
        // preload() fills the same process-wide font cache the screens then read.
        val data = AppData.get(this)
        var fontReady = false
        lifecycleScope.launch {
            runCatching { createFontFamilyResolver(this@MainActivity).preload(PanelFonts.Ui) }
            fontReady = true
        }
        val shownAt = SystemClock.uptimeMillis()
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val go = (data.ready && fontReady) || SystemClock.uptimeMillis() - shownAt > 600
                if (go) content.viewTreeObserver.removeOnPreDrawListener(this)
                return go // false: skip this frame, the system tries again on the next one
            }
        })
        setContent {
            SettingsTheme {
                val store = remember { SettingsStore.get(this) }
                // First run (or "Run setup again"): the setup steps instead of the settings list.
                SettingsNav(if (store[Settings.OnboardingDone]) SettingsScreen.HOME else SettingsScreen.ONBOARDING)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Is there a newer release? At most once a day, only while the app is open, never in the
        // service (AppUpdateCheck); the home screen's banner shows the answer when it comes in.
        lifecycleScope.launch { AppUpdateCheck.checkIfDue(this@MainActivity) }
    }
}
