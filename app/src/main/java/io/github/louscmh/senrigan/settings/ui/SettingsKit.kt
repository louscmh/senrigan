package io.github.louscmh.senrigan.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.foundation.Canvas
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons

/**
 * A settings screen: optional back button and title, then a scrolling column of sections.
 * [icon] in [tint]: the screen's tile colour (design/theme.md › Tile colours), next to the title.
 */
@Composable
fun SettingsPage(
    title: String?,
    onBack: (() -> Unit)?,
    icon: PanelIcons? = null,
    tint: Color = Lantern.Text2,
    header: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The status bar and cutout stay clear (the scroll area starts below them); the navigation
    // bar's space is at the end of the content, so the last row scrolls above it.
    Box(
        Modifier.fillMaxSize().background(Lantern.Bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (onBack != null) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Back", onClick = onBack),
                            contentAlignment = Alignment.Center,
                        ) { PanelIcon(PanelIcons.ChevronLeft, Lantern.Text, 20) }
                    }
                    if (icon != null) PanelIcon(icon, tint, 22, Modifier.padding(start = if (onBack != null) 0.dp else 4.dp, end = 4.dp))
                    Text(title, Modifier.semantics { heading() }, style = PanelFonts.ui(20, FontWeight.SemiBold, Lantern.Text))
                }
            }
            header?.invoke()
            content()
        }
    }
}

/** A section: a small caps title (optional), an optional note, then a card of rows. */
@Composable
fun Section(title: String? = null, note: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(
                title.uppercase(), Modifier.padding(horizontal = 4.dp).semantics { heading() },
                style = PanelFonts.ui(12, FontWeight.SemiBold, Lantern.Text3).copy(letterSpacing = 0.96.sp),
            )
        }
        if (note != null) Text(note, Modifier.padding(horizontal = 4.dp), style = PanelFonts.ui(12, color = Lantern.Text3).copy(lineHeight = 18.sp))
        Card(content = content)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // animateRows: when a row appears or goes (a problem fixed, a download queued), the card's
    // height animates and everything below moves with it.
    Column(modifier.fillMaxWidth().lanternCard().clip(RoundedCornerShape(Lantern.Radius)).animateRows().padding(vertical = 4.dp), content = content)
}

@Composable
fun RowDivider() {
    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(Lantern.Divider))
}

/** Title + optional subtitle, with whatever trails it (a switch, a chevron, a value). */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .let { if (onClick != null) it.clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke(this)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = PanelFonts.ui(14, color = if (enabled) Lantern.Text else Lantern.Text3))
            if (subtitle != null) Text(subtitle, style = PanelFonts.japanese(12, color = Lantern.Text3).copy(lineHeight = 17.sp))
        }
        trailing?.invoke(this)
    }
}

/** A row that opens a sub-screen. */
@Composable
fun NavRow(title: String, subtitle: String? = null, onClick: () -> Unit) =
    SettingRow(title, subtitle, onClick, onClickLabel = "Open $title", trailing = { PanelIcon(PanelIcons.ChevronRight, Lantern.Text3, 16) })

/** A row with a value but nothing to open yet (a setting whose screen comes in a later milestone). */
@Composable
fun ValueRow(title: String, subtitle: String?, enabled: Boolean = true) = SettingRow(title, subtitle, enabled = enabled)

@Composable
fun ToggleRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    SettingRow(title, subtitle, onClick = { onChange(!checked) }, enabled = enabled, trailing = {
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Lantern.Vermilion, checkedThumbColor = Lantern.OnButton, checkedBorderColor = Lantern.Vermilion,
                uncheckedTrackColor = Lantern.Control, uncheckedThumbColor = Lantern.Text3, uncheckedBorderColor = Lantern.Control,
            ),
        )
    })

/** A coloured status dot, title and detail (the status card). */
@Composable
fun StatusRow(color: Color, title: String, subtitle: String?, onClick: (() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null) =
    SettingRow(title, subtitle, onClick, leading = { Box(Modifier.size(10.dp).background(color, CircleShape)) }, trailing = trailing)

/** A slider with its title and the current value on one line above it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
    onChangeFinished: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        Row {
            Text(title, Modifier.weight(1f), style = PanelFonts.ui(14, color = Lantern.Text))
            Text(valueLabel, style = PanelFonts.ui(14, color = Lantern.Text3))
        }
        // Slim: a 4 dp track (vermilion up to the value) and an 18 dp thumb, instead of Material's
        // thick track with a tall bar thumb. The slider's touch area stays full height.
        // Custom thumb and track need the SliderState form. The caller owns the value: the state
        // only reports drags (onChange) and is set back to [value] on every recomposition.
        val state = remember(steps, range) { SliderState(value, steps, range) }
        SideEffect { if (state.value != value) state.value = value }
        Slider(
            state = state, onValueChange = onChange, onValueChangeFinished = onChangeFinished,
            thumb = {
                Box(Modifier.size(18.dp).shadow(3.dp, CircleShape).background(Lantern.Text, CircleShape))
            },
            track = { state ->
                val fraction = state.coercedValueAsFraction
                Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                    val y = size.height / 2
                    val w = size.height
                    drawLine(Lantern.Control, Offset(0f, y), Offset(size.width, y), w, StrokeCap.Round)
                    if (fraction > 0f) drawLine(Lantern.Vermilion, Offset(0f, y), Offset(size.width * fraction, y), w, StrokeCap.Round)
                }
            },
        )
    }
}

/** Equal options, one selected (the mockups' segmented control). */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(
        modifier.fillMaxWidth().background(Lantern.Bg, RoundedCornerShape(12.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (option in options) {
            val on = option == selected
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp)
                    .background(if (on) Lantern.Control else Color.Transparent, RoundedCornerShape(9.dp))
                    .clickable(role = Role.RadioButton, onClickLabel = label(option)) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option), Modifier.padding(horizontal = 4.dp),
                    style = PanelFonts.ui(12, if (on) FontWeight.SemiBold else FontWeight.Normal, if (on) Lantern.Text else Lantern.Text3),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A labelled choice from a list (deck, note type): small label above the value, a menu on tap. */
@Composable
fun PickerRow(label: String, value: String, options: List<String>, detail: String? = null, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClickLabel = "Choose $label") { open = true }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = PanelFonts.ui(12, color = Lantern.Text3))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(value, style = PanelFonts.japanese(14, color = Lantern.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (detail != null) Text(detail, style = PanelFonts.ui(12, color = Lantern.Text3), maxLines = 1)
                }
            }
            PanelIcon(PanelIcons.ChevronDown, Lantern.Text3, 16)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for (o in options) DropdownMenuItem(text = { Text(o, style = PanelFonts.japanese(14, color = Lantern.Text)) }, onClick = { open = false; onPick(o) })
        }
    }
}

/** The big rounded main action at the bottom of a screen ("Add dictionaries…"): vermilion. */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(27.dp)
    Box(
        modifier.fillMaxWidth().heightIn(min = 54.dp)
            .let { if (enabled) it.shadow(8.dp, shape, ambientColor = Lantern.Vermilion.copy(alpha = 0.25f), spotColor = Lantern.Vermilion.copy(alpha = 0.25f)) else it }
            .clip(shape)
            .let { if (enabled) it.background(Lantern.buttonBrush) else it.background(Lantern.Control) }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, Modifier.padding(horizontal = 16.dp), style = PanelFonts.ui(16, FontWeight.SemiBold, if (enabled) Lantern.OnButton else Lantern.Text3)) }
}

/** A small pill button at the end of a row ("Download", "Update"); plain greyed text while disabled. */
@Composable
fun PillButton(text: String, enabled: Boolean = true, onClickLabel: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp))
            .background(if (enabled) Lantern.Control else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = PanelFonts.ui(13, FontWeight.Medium, if (enabled) Lantern.Text else Lantern.Text3), maxLines = 1) }
}

/** Small spacer for the end of a column. */
@Composable
fun Gap(h: Int = 4) = Spacer(Modifier.height(h.dp))
