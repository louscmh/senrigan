package io.github.louscmh.senrigan.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.louscmh.senrigan.BuildConfig
import io.github.louscmh.senrigan.data.AppUpdateCheck
import io.github.louscmh.senrigan.data.MinedWord
import kotlinx.coroutines.launch
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.rememberSetting
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** "See all": every word in the mining log, newest first, under day headings. */
@Composable
fun MinedScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val words by remember { AppData.get(context) }.mined.collectAsState()
    MinedContent(words, LocalDate.now(), ZoneId.systemDefault(), onBack)
}

@Composable
fun MinedContent(words: List<MinedWord>?, today: LocalDate, zone: ZoneId, onBack: () -> Unit) {
    SettingsPage("Mined", onBack, icon = PanelIcons.Pickaxe, tint = Lantern.Vermilion) {
        when {
            words == null -> Unit
            words.isEmpty() -> Card { SettingRow("Nothing mined yet", null) }
            else -> {
                val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                for ((day, list) in words.groupBy { it.minedAt.atZone(zone).toLocalDate() }) {
                    val title = when (day) {
                        today -> "Today"
                        today.minusDays(1) -> "Yesterday"
                        else -> day.format(format)
                    } + " · ${list.size}"
                    Section(title) {
                        list.forEachIndexed { i, w ->
                            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Lantern.DividerMined))
                            MinedRow(w, trailing = listOfNotNull(w.source, w.minedAt.atZone(zone).toLocalTime().format(timeFormat)).joinToString(" · "))
                        }
                    }
                }
            }
        }
    }
}

/**
 * "Setup, about & credits": battery, the online OCR timeout, setup again, and About (the old
 * System section, plus the timeout from the old Overlay section).
 */
@Composable
fun SetupScreen(open: (SettingsScreen) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    var unrestricted by remember { mutableStateOf(SystemScreens.isUnrestricted(context)) }
    LifecycleResumeEffect(Unit) { unrestricted = SystemScreens.isUnrestricted(context); onPauseOrDispose { } }
    var choosingTimeout by remember { mutableStateOf(false) }
    val timeout by rememberSetting(Settings.LensTimeoutMs)
    val checkUpdates by rememberSetting(Settings.UpdateCheck)
    val scope = rememberCoroutineScope()
    SettingsPage("Setup & about", onBack) {
        Card {
            SettingRow(
                "Battery: " + if (unrestricted) "Unrestricted" else "Optimised",
                if (unrestricted) null else "The bubble may disappear",
                // Unrestricted: the app's system page (to change it back); otherwise the system's
                // one-tap "always run in background" dialog.
                onClick = { if (unrestricted) SystemScreens.appDetails(context) else SystemScreens.requestUnrestricted(context) },
                trailing = {
                    Text(if (unrestricted) "OK" else "Change", style = PanelFonts.ui(12, color = if (unrestricted) Lantern.Live else Lantern.Vermilion))
                },
            )
            RowDivider()
            NavRow("Online OCR timeout", "${seconds(timeout)}, then offline OCR") { choosingTimeout = true }
            RowDivider()
            NavRow("Run setup again") { open(SettingsScreen.ONBOARDING) }
            RowDivider()
            ToggleRow("Check for updates", "Version ${BuildConfig.VERSION_NAME}", checkUpdates) { on ->
                store[Settings.UpdateCheck] = on
                if (on) scope.launch { AppUpdateCheck.checkIfDue(context) }
            }
            RowDivider()
            NavRow("About & credits") { open(SettingsScreen.ABOUT) }
        }
    }
    if (choosingTimeout) TimeoutDialog(timeout, onPick = { store[Settings.LensTimeoutMs] = it }) { choosingTimeout = false }
}

private fun seconds(ms: Int) = if (ms % 1000 == 0) "${ms / 1000} s" else "%.1f s".format(ms / 1000f)

@Composable
private fun TimeoutDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(2_000, 3_000, 4_000, 5_000, 6_000, 8_000, 10_000)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Online OCR timeout") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (o in options) {
                    SettingRow(
                        seconds(o) + if (o == Settings.LensTimeoutMs.default) " (default)" else "",
                        onClick = { onPick(o); onDismiss() },
                        trailing = { if (o == current) PanelIcon(PanelIcons.Check, Lantern.Vermilion, 18) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Lantern.Banner,
    )
}
