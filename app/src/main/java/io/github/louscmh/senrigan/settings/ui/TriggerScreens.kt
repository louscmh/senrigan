package io.github.louscmh.senrigan.settings.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons
import io.github.louscmh.senrigan.settings.BubbleAction
import io.github.louscmh.senrigan.settings.BubbleAppsMode
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.VolumeKeyTrigger
import io.github.louscmh.senrigan.settings.rememberSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Bubble: size, opacity (with a preview over a game-like backdrop), what a tap and a long press
 * do, which apps show it, and the Quick Settings tile.
 */
@Composable
fun BubbleScreen(open: (SettingsScreen) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val size by rememberSetting(Settings.BubbleSizeDp)
    val opacity by rememberSetting(Settings.BubbleOpacity)
    var sizeDraft by remember(size) { mutableFloatStateOf(size.toFloat()) }
    var opacityDraft by remember(opacity) { mutableFloatStateOf(opacity) }
    SettingsPage("Bubble", onBack, icon = PanelIcons.Eye, tint = Lantern.Violet) {
        // Preview: the bubble at the chosen size and opacity on a busy backdrop, as over a game.
        Box(
            Modifier.fillMaxWidth().height(140.dp).background(
                Brush.linearGradient(listOf(Color(0xFF3A5A8C), Color(0xFF8C5A3A), Color(0xFF2E4A2E))),
                RoundedCornerShape(Lantern.Radius),
            ),
            contentAlignment = Alignment.Center, // not at the edge, where the real bubble may sit
        ) {
            Box(
                Modifier.size(sizeDraft.dp).alpha(opacityDraft)
                    .background(Color(0xDC1E1E24), CircleShape).border(1.5.dp, Color(0xA0FFD25A), CircleShape),
                contentAlignment = Alignment.Center,
            ) { PanelIcon(PanelIcons.Eye, Color.White, (sizeDraft / 2).roundToInt()) }
        }
        Section("Look") {
            val r = Settings.BubbleSizeDp.range
            SliderRow(
                "Size", "${sizeDraft.roundToInt()} dp", sizeDraft, r.first.toFloat()..r.last.toFloat(), steps = (r.last - r.first) / 4 - 1,
                onChange = { sizeDraft = it }, onChangeFinished = { store[Settings.BubbleSizeDp] = (sizeDraft / 4).roundToInt() * 4 },
            )
            RowDivider()
            SliderRow(
                "Opacity", "${(opacityDraft * 100).roundToInt()}%", opacityDraft, Settings.BubbleOpacity.range, steps = 6,
                onChange = { opacityDraft = it }, onChangeFinished = { store[Settings.BubbleOpacity] = (opacityDraft * 10).roundToInt() / 10f },
            )
            Text(
                "Drag the bubble to move it.",
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = PanelFonts.ui(12, color = Lantern.Text3),
            )
        }
        Section("Gestures") {
            val tap by rememberSetting(Settings.BubbleTap)
            val long by rememberSetting(Settings.BubbleLongPress)
            PickerRow("Tap", tap.label, BubbleAction.entries.map { it.label }) { l -> store[Settings.BubbleTap] = BubbleAction.entries.first { it.label == l } }
            RowDivider()
            PickerRow("Long press", long.label, BubbleAction.entries.map { it.label }) { l -> store[Settings.BubbleLongPress] = BubbleAction.entries.first { it.label == l } }
            val volume by rememberSetting(Settings.VolumeKey)
            if (tap != BubbleAction.CAPTURE && long != BubbleAction.CAPTURE) {
                Text(
                    if (volume == VolumeKeyTrigger.OFF) "Neither gesture looks up text. Only the Quick Settings tile can."
                    else "Neither gesture looks up text: use the volume-key shortcut or the Quick Settings tile.",
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = PanelFonts.ui(12, color = Lantern.Gold),
                )
            }
        }
        Section("Where") {
            val shownIn by rememberSetting(Settings.BubbleShownIn)
            val apps by rememberSetting(Settings.BubbleApps)
            NavRow("Show bubble in", if (shownIn == BubbleAppsMode.ALL) "All apps" else "${apps.size} selected ${if (apps.size == 1) "app" else "apps"}") {
                open(SettingsScreen.BUBBLE_APPS)
            }
            // The volume-key shortcut is deferred (docs/DEVELOPING.md › Backlog): its screen stays, its row is hidden.
            RowDivider()
            TileRow()
        }
    }
}

/**
 * The Quick Settings tile: on Android 13+ Senrigan can offer to add it (the system asks the user);
 * before that it's added from the Quick Settings edit screen.
 */
@Composable
private fun TileRow() {
    val context = LocalContext.current
    var added by remember { mutableStateOf(false) }
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        SettingRow(
            "Quick Settings tile", if (added) "Added" else null,
            onClick = {
                val sbm = context.getSystemService(android.app.StatusBarManager::class.java)
                sbm.requestAddTileService(
                    android.content.ComponentName(context, io.github.louscmh.senrigan.service.CaptureTileService::class.java),
                    "Senrigan",
                    android.graphics.drawable.Icon.createWithResource(context, io.github.louscmh.senrigan.R.drawable.ic_notification),
                    context.mainExecutor,
                ) { result ->
                    added = result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                        result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                }
            },
            trailing = { if (!added) Text("Add", style = PanelFonts.ui(13, color = Lantern.Vermilion)) },
        )
    } else {
        SettingRow("Quick Settings tile", "Add the Senrigan tile from the Quick Settings edit screen")
    }
}

private class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap?)

/**
 * Settings › Trigger › Show bubble in: every app, or only the chosen ones (a list of the phone's
 * apps with a search). Elsewhere the bubble stays hidden; the tile and the volume key still work.
 */
@Composable
fun BubbleAppsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val mode by rememberSetting(Settings.BubbleShownIn)
    val selected by rememberSetting(Settings.BubbleApps)
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(mode) {
        if (mode != BubbleAppsMode.SELECTED || apps != null) return@LaunchedEffect
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val iconPx = (40 * context.resources.displayMetrics.density).roundToInt()
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                .map { it.activityInfo }
                .filter { it.packageName != context.packageName }
                .distinctBy { it.packageName }
                .map { a ->
                    AppEntry(
                        a.packageName, a.loadLabel(pm).toString(),
                        runCatching { a.loadIcon(pm).toBitmap(iconPx, iconPx).asImageBitmap() }.getOrNull(),
                    )
                }
                .sortedBy { it.label.lowercase() }
        }
    }
    SettingsPage("Show bubble in", onBack, icon = PanelIcons.Eye, tint = Lantern.Violet) {
        Section(note = "The Quick Settings tile works in every app.") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Segmented(BubbleAppsMode.entries, mode, { if (it == BubbleAppsMode.ALL) "All apps" else "Selected apps" }) {
                    store[Settings.BubbleShownIn] = it
                }
            }
        }
        if (mode == BubbleAppsMode.SELECTED) {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search apps") },
                textStyle = PanelFonts.japanese(14, color = Lantern.Text),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Lantern.Violet, unfocusedBorderColor = Lantern.Control,
                    focusedContainerColor = Lantern.CardBottom, unfocusedContainerColor = Lantern.CardBottom,
                    cursorColor = Lantern.Violet,
                ),
            )
            // The app list is read when this screen opens (icons aren't kept in memory between
            // visits: the service shares this process), so it fades in over the loading row.
            val still = LocalReduceMotion.current
            Crossfade(apps, animationSpec = if (still) snap() else tween(Motion.VALUE_MS), label = "apps") { list ->
            if (list == null) {
                Card { SettingRow("Loading apps…", null) }
            } else {
                val q = query.trim().lowercase()
                val shown = list.filter { q.isEmpty() || q in it.label.lowercase() || q in it.pkg }
                    // Chosen apps first, so they're easy to find and to untick.
                    .sortedByDescending { it.pkg in selected }
                Section("${selected.size} selected") {
                    shown.forEachIndexed { i, app ->
                        if (i > 0) RowDivider()
                        val on = app.pkg in selected
                        SettingRow(
                            app.label, app.pkg,
                            onClick = { store[Settings.BubbleApps] = if (on) selected - app.pkg else selected + app.pkg },
                            leading = {
                                if (app.icon != null) Image(app.icon, contentDescription = null, Modifier.size(40.dp))
                                else Box(Modifier.size(40.dp).background(Lantern.Banner, RoundedCornerShape(10.dp)))
                            },
                            trailing = {
                                Checkbox(
                                    checked = on, onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(checkedColor = Lantern.Vermilion, uncheckedColor = Lantern.Text3, checkmarkColor = Lantern.Bg),
                                )
                            },
                        )
                    }
                    if (shown.isEmpty()) SettingRow("No app matches “$query”", null)
                }
            }
            }
        }
    }
}

/**
 * Settings › Trigger › Volume-key shortcut: off by default; on, a double press or a long press of
 * volume up or down looks up the screen. While it's on the service receives key events, which it
 * passes on except for the shortcut itself (docs/DEVELOPING.md › Performance budgets).
 */
@Composable
fun VolumeKeyScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val current by rememberSetting(Settings.VolumeKey)
    // The key and gesture are kept while it's off, so turning it back on restores them.
    var up by remember { mutableStateOf(current == VolumeKeyTrigger.OFF || current.up) }
    var long by remember { mutableStateOf(current.long) }
    fun combined() = when {
        up && long -> VolumeKeyTrigger.UP_LONG
        up -> VolumeKeyTrigger.UP_DOUBLE
        long -> VolumeKeyTrigger.DOWN_LONG
        else -> VolumeKeyTrigger.DOWN_DOUBLE
    }
    val on = current != VolumeKeyTrigger.OFF
    SettingsPage("Volume-key shortcut", onBack) {
        Card {
            ToggleRow("Use a volume key to look up text", if (on) describe(current) else "Off", on) { enable ->
                store[Settings.VolumeKey] = if (enable) combined() else VolumeKeyTrigger.OFF
            }
        }
        Section("Shortcut") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Key", style = PanelFonts.ui(13, color = Lantern.Text2))
                Segmented(listOf(true, false), up, { if (it) "Volume up" else "Volume down" }) {
                    up = it
                    if (on) store[Settings.VolumeKey] = combined()
                }
                Text("Gesture", Modifier.padding(top = 6.dp), style = PanelFonts.ui(13, color = Lantern.Text2))
                Segmented(listOf(false, true), long, { if (it) "Long press" else "Double press" }) {
                    long = it
                    if (on) store[Settings.VolumeKey] = combined()
                }
                Text(
                    if (long) "Hold the key for half a second. The volume changes one step before the lookup starts."
                    else "Press the key twice quickly. The first press still changes the volume by one step.",
                    style = PanelFonts.ui(12, color = Lantern.Text3).copy(lineHeight = 18.sp),
                )
            }
        }
        Text(
            "While the shortcut is on, Senrigan receives your key presses to watch for it, and passes every other key on unchanged. It never records them.",
            Modifier.padding(horizontal = 4.dp), style = PanelFonts.ui(12, color = Lantern.Text3).copy(lineHeight = 18.sp),
            maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
    }
}

fun describe(t: VolumeKeyTrigger): String = when (t) {
    VolumeKeyTrigger.OFF -> "Off"
    VolumeKeyTrigger.UP_DOUBLE -> "Double press volume up"
    VolumeKeyTrigger.UP_LONG -> "Long press volume up"
    VolumeKeyTrigger.DOWN_DOUBLE -> "Double press volume down"
    VolumeKeyTrigger.DOWN_LONG -> "Long press volume down"
}
