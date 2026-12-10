package io.github.louscmh.senrigan.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.louscmh.senrigan.BuildConfig

/**
 * Settings › About & credits: the version, the licence (GPL-3.0-or-later, as Yomitan, whose code
 * Senrigan ports; THIRD_PARTY_NOTICES.md lists everything ported), and the credits each installed
 * dictionary asks for (its index's attribution). Also the acknowledgements, the same as the
 * README's: the one place in the app other apps are named (docs/DEVELOPING.md › Conventions).
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val dictionaries = rememberDictionaries()
    val installed by (dictionaries?.installed ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    SettingsPage("About & credits", onBack) {
        Section {
            SettingRow("Senrigan 千理眼", "Version ${BuildConfig.VERSION_NAME}" + if (BuildConfig.DEBUG) " (debug)" else "")
            RowDivider()
            SettingRow(
                "Licence: GPL-3.0-or-later",
                "Deinflection rules, ranking, dictionary HTML, furigana and word audio lookup are ported from Yomitan (GPL-3.0-or-later); the Google Lens client from chrome-lens-py (MIT).",
            )
            RowDivider()
            SettingRow("Word audio", "JapanesePod101")
            RowDivider()
            SettingRow("Offline OCR", "Google ML Kit text recognition (Japanese)")
        }
        Section("Acknowledgements", note = "Senrigan was inspired by, and learned from, these projects.") {
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            ACKNOWLEDGEMENTS.forEachIndexed { i, (name, url, what) ->
                if (i > 0) RowDivider()
                SettingRow(name, what, onClick = { runCatching { uri.openUri(url) } }, onClickLabel = "Open $name's page", trailing = {
                    androidx.compose.material3.Text("Open", style = io.github.louscmh.senrigan.panel.PanelFonts.ui(12, color = Lantern.Vermilion))
                })
            }
        }
        if (installed.isNotEmpty()) Section("Dictionaries") {
            installed.forEachIndexed { i, d ->
                if (i > 0) RowDivider()
                SettingRow(
                    d.title,
                    listOfNotNull(d.index.author, d.index.attribution, d.index.url).joinToString("\n").ifEmpty { "No credit line in this dictionary." },
                )
            }
        }
    }
}

/** The README's Acknowledgements (keep the two in step). */
private val ACKNOWLEDGEMENTS = listOf(
    Triple(
        "Yomitan", "https://github.com/yomidevs/yomitan",
        "Dictionary format, lookup and ranking. The deinflection rules and ranking are ported from Yomitan (GPL-3.0-or-later), which is why Senrigan is GPL-3.0-or-later.",
    ),
    Triple("Jitendex", "https://jitendex.org", "Dictionary."),
    Triple("JMdict (EDRDG)", "https://www.edrdg.org/jmdict/j_jmdict.html", "Dictionary."),
    Triple("JPDB", "https://jpdb.io", "Frequency data."),
    Triple("JapanesePod101", "https://www.japanesepod101.com", "Pronunciation audio."),
    Triple("chrome-lens-py", "https://github.com/bropines/chrome-lens-py", "Google Lens OCR from code: Senrigan's Lens client is ported from it (MIT)."),
    Triple("Kotohori", "https://github.com/DuoX371/kotohori", "An Android mining app whose panel and card workflow shaped Senrigan's."),
    Triple("Tekisuto", "https://github.com/abaga129/tekisuto", "An Android mining app whose panel and card workflow shaped Senrigan's."),
    Triple("YomiNinja", "https://github.com/matt-m-o/YomiNinja", "In-place, tappable OCR text over a frozen screen."),
)
