package io.github.louscmh.senrigan.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.louscmh.senrigan.panel.LandscapePosition
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcons
import io.github.louscmh.senrigan.panel.PortraitPosition
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.rememberSetting
import kotlin.math.roundToInt

/**
 * Settings › Panel: where the lookup panel opens (design/panel.md › Panel position setting), its
 * width in landscape and its text size. Changes apply to the next panel that opens.
 */
@Composable
fun PanelScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    SettingsPage("Panel", onBack, icon = PanelIcons.PanelLayout, tint = Lantern.Sky) {
        Section("Position", note = "Auto keeps the panel away from the tapped word.") {
            val landscape by rememberSetting(Settings.PanelLandscape)
            val portrait by rememberSetting(Settings.PanelPortrait)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Landscape", style = PanelFonts.ui(13, color = Lantern.Text2))
                Segmented(LandscapePosition.entries, landscape, { it.label }) { store[Settings.PanelLandscape] = it }
                Text("Portrait", Modifier.padding(top = 6.dp), style = PanelFonts.ui(13, color = Lantern.Text2))
                Segmented(PortraitPosition.entries, portrait, { it.label }) { store[Settings.PanelPortrait] = it }
            }
        }
        Section("Overlay") {
            val dim by rememberSetting(Settings.SpotlightDim)
            var dimDraft by remember(dim) { mutableFloatStateOf(dim) }
            SliderRow(
                "Background dim", "${(dimDraft * 100).roundToInt()}%", dimDraft, Settings.SpotlightDim.range, steps = 9,
                onChange = { dimDraft = it }, onChangeFinished = { store[Settings.SpotlightDim] = dimDraft },
            )
        }
        Section("Size") {
            val width by rememberSetting(Settings.PanelWidthDp)
            var widthDraft by remember(width) { mutableFloatStateOf(width.toFloat()) }
            val r = Settings.PanelWidthDp.range
            SliderRow(
                "Width in landscape", "${widthDraft.roundToInt()} dp", widthDraft, r.first.toFloat()..r.last.toFloat(),
                steps = (r.last - r.first) / 10 - 1,
                onChange = { widthDraft = it }, onChangeFinished = { store[Settings.PanelWidthDp] = (widthDraft / 10).roundToInt() * 10 },
            )
            RowDivider()
            val scale by rememberSetting(Settings.PanelTextScale)
            var scaleDraft by remember(scale) { mutableFloatStateOf(scale) }
            SliderRow(
                "Text size", "${(scaleDraft * 100).roundToInt()}%", scaleDraft, Settings.PanelTextScale.range,
                steps = 8, // 85 … 130% in 5% steps
                onChange = { scaleDraft = it }, onChangeFinished = { store[Settings.PanelTextScale] = (scaleDraft * 20).roundToInt() / 20f },
            )
            // A sample at the chosen size, in the panel's fonts.
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                Text("行く", style = PanelFonts.japanese((34 * scaleDraft).roundToInt()))
                Text("to go; to move (towards)", style = PanelFonts.ui((14 * scaleDraft).roundToInt(), color = Lantern.Text2))
            }
        }
    }
}
