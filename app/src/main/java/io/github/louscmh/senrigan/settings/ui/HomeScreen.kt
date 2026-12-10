package io.github.louscmh.senrigan.settings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.louscmh.senrigan.BuildConfig
import io.github.louscmh.senrigan.R
import io.github.louscmh.senrigan.anki.AnkiDroid
import io.github.louscmh.senrigan.data.Dictionaries
import io.github.louscmh.senrigan.data.AppUpdateCheck
import io.github.louscmh.senrigan.data.DictionaryUpdateCheck
import io.github.louscmh.senrigan.data.MinedWord
import io.github.louscmh.senrigan.data.MiningLog
import io.github.louscmh.senrigan.data.active
import io.github.louscmh.senrigan.data.waiting
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons
import io.github.louscmh.senrigan.recognition.OcrEngine
import io.github.louscmh.senrigan.recognition.OfflineOcrModel
import io.github.louscmh.senrigan.service.SenriganService
import io.github.louscmh.senrigan.settings.BubbleAppsMode
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.rememberSetting
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** The app's screens (phase 5; the home screen and theme in design/theme.md). */
enum class SettingsScreen { HOME, ONBOARDING, BUBBLE, BUBBLE_APPS, VOLUME_KEY, PANEL, DICTIONARIES, ANKI, ABOUT, MINED, SETUP }

/** The Anki tile: AnkiDroid missing, not connected yet, or the deck cards go to. */
sealed interface AnkiTile {
    data object NotInstalled : AnkiTile
    data object NotConnected : AnkiTile
    data class Deck(val name: String) : AnkiTile
}

/** Everything the home screen shows (gathered in [HomeScreen]; screenshot tests pass their own). */
data class HomeState(
    val serviceOn: Boolean,
    val online: Boolean,
    /** Offline OCR model not ready: what it's doing ("offline OCR downloading 40%"); null when ready. */
    val offlineOcr: String?,
    val batteryOptimised: Boolean,
    /** Words mined per day, the last 7 days, oldest first (the last one is today). */
    val bars: List<Int>,
    val recent: List<MinedWord>,
    val dictionaries: Int,
    val importing: Boolean,
    val updates: Int,
    val anki: AnkiTile,
    val bubble: String,
    val panel: String,
    val autoplay: Boolean,
    /** A newer release on GitHub ("v1.0.1"), or null (AppUpdateCheck). */
    val update: String? = null,
)

class HomeActions(
    val open: (SettingsScreen) -> Unit,
    val accessibility: () -> Unit = {},
    val battery: () -> Unit = {},
    val getAnkiDroid: () -> Unit = {},
    val setAutoplay: (Boolean) -> Unit = {},
    val openUpdate: () -> Unit = {},
)

/**
 * The home screen ("Home: FINAL + title", design/theme.md › Home layout): the banner with the
 * title row (the info button opens Setup & about) and the status card (service, today's count,
 * the week's bars), the four tiles, Recently mined, then Autoplay.
 */
@Composable
fun HomeScreen(open: (SettingsScreen) -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }

    var serviceOn by remember { mutableStateOf(SenriganService.isOn(context)) }
    // The service's own signal: flips as soon as it connects or is turned off, even while this
    // screen stays in front (e.g. the accessibility shortcut used over the app).
    val connected by SenriganService.connected.collectAsState()
    LaunchedEffect(connected) { serviceOn = SenriganService.isOn(context) }
    val anki = remember { AnkiDroid(context) }
    var ankiInstalled by remember { mutableStateOf(anki.isInstalled) }
    var ankiConnected by remember { mutableStateOf(anki.hasPermission) }
    var optimised by remember { mutableStateOf(!SystemScreens.isUnrestricted(context)) }
    var online by remember { mutableStateOf(SystemScreens.isOnline(context)) }
    var resumed by remember { mutableIntStateOf(0) }
    // Re-checked whenever the screen comes back (from Accessibility settings, the battery dialog…).
    LifecycleResumeEffect(Unit) {
        serviceOn = SenriganService.isOn(context)
        ankiInstalled = anki.isInstalled
        ankiConnected = anki.hasPermission
        optimised = !SystemScreens.isUnrestricted(context)
        online = SystemScreens.isOnline(context)
        resumed++
        onPauseOrDispose { }
    }

    // The mining log (AppData: re-read on every add or undo, and on resume for the day change).
    val data = remember { AppData.get(context) }
    LaunchedEffect(resumed) { if (resumed > 1) data.refresh() }
    val mined by data.mined.collectAsState()
    val log = mined.orEmpty()
    val bars = remember(log, resumed) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        MiningLog.dailyCounts(log.map { it.minedAt }, today, zone)
    }
    val recent = remember(log) { log.take(5) }

    val dictionaries = rememberDictionaries()
    val installed by (dictionaries?.installed ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val work by data.jobs.collectAsState()
    val updates = remember(installed, resumed) { DictionaryUpdateCheck.cached(context)?.pending(installed)?.size ?: 0 }
    val ocr by OfflineOcrModel.state.collectAsState()

    val deck by rememberSetting(Settings.Deck)
    val size by rememberSetting(Settings.BubbleSizeDp)
    val shownIn by rememberSetting(Settings.BubbleShownIn)
    val apps by rememberSetting(Settings.BubbleApps)
    val landscape by rememberSetting(Settings.PanelLandscape)
    val width by rememberSetting(Settings.PanelWidthDp)
    val dim by rememberSetting(Settings.SpotlightDim)
    val autoplay by rememberSetting(Settings.AutoplayAudio)
    // Written by the check MainActivity starts: the banner appears when its answer comes in.
    val checkUpdates by rememberSetting(Settings.UpdateCheck)
    val updateJson by rememberSetting(Settings.AppUpdate)
    val update = remember(updateJson, checkUpdates) {
        if (checkUpdates) AppUpdateCheck.available(AppUpdateCheck.decode(updateJson), BuildConfig.VERSION_NAME) else null
    }

    val state = HomeState(
        serviceOn = serviceOn,
        online = online,
        offlineOcr = when (val m = ocr) {
            OfflineOcrModel.State.Ready, OfflineOcrModel.State.Checking -> null
            is OfflineOcrModel.State.Downloading -> "offline OCR downloading" + (m.percent?.let { " $it%" } ?: "…")
            is OfflineOcrModel.State.Failed -> "offline OCR not available"
        },
        batteryOptimised = optimised,
        bars = bars,
        recent = recent,
        dictionaries = installed.size,
        importing = work.active() != null || work.waiting() > 0,
        updates = updates,
        anki = when {
            !ankiInstalled -> AnkiTile.NotInstalled
            !ankiConnected -> AnkiTile.NotConnected
            else -> AnkiTile.Deck(deck)
        },
        bubble = "$size dp · " + if (shownIn == BubbleAppsMode.ALL) "all apps" else "${apps.size} ${if (apps.size == 1) "app" else "apps"}",
        panel = "${landscape.label} · $width dp · dim ${(dim * 100).roundToInt()}%",
        autoplay = autoplay,
        update = update?.let { "v" + it.tag.removePrefix("v") },
    )
    HomeContent(
        state,
        HomeActions(
            open = open,
            accessibility = { SystemScreens.accessibilitySettings(context) },
            battery = { SystemScreens.requestUnrestricted(context) },
            getAnkiDroid = { SystemScreens.getAnkiDroid(context) },
            setAutoplay = { store[Settings.AutoplayAudio] = it },
            openUpdate = { update?.let { SystemScreens.openUrl(context, it.url) } },
        ),
        debug = if (BuildConfig.DEBUG) ({ DebugSection() }) else null,
    )
}

@Composable
fun HomeContent(state: HomeState, actions: HomeActions, debug: (@Composable () -> Unit)? = null) {
    Box(Modifier.fillMaxSize().background(Lantern.Bg), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        ) {
            Banner(state, actions)
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Tiles(state, actions)
                RecentlyMined(state.recent, Modifier.padding(top = 10.dp)) { actions.open(SettingsScreen.MINED) }
                Card(Modifier.padding(top = 4.dp)) {
                    ToggleRow("Autoplay word audio", null, state.autoplay) { actions.setAutoplay(it) }
                }
                debug?.invoke()
            }
        }
        // Behind the status bar: the banner's colour, so scrolled content doesn't run under the icons.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Lantern.Banner.copy(alpha = 0.97f)))
    }
}

/** The banner: seigaiha under the status bar, the title row and the status card on it. */
@Composable
private fun Banner(state: HomeState, actions: HomeActions) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Lantern.Banner)) {
        Seigaiha(
            Modifier.matchParentSize(), Lantern.Banner, Lantern.WaveLine,
            fade = listOf(0f to 0.95f, 0.55f to 0.25f, 1f to 0f),
        )
        Column(Modifier.fillMaxWidth()) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            TitleRow(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) { actions.open(SettingsScreen.SETUP) }
            AttentionSlot(state.update != null) {
                UpdateRow(state.update.orEmpty(), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), actions.openUpdate)
            }
            StatusCard(state, actions, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp))
        }
    }
}

/** The icon's eye, "Senrigan" over 千理眼, and a round glass info button for Setup & about. */
@Composable
private fun TitleRow(modifier: Modifier, onInfo: () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The drawable is 64 × 40 with the eye 60 wide: 34 dp → an eye about 32 dp wide.
        Image(painterResource(R.drawable.eye), contentDescription = null, Modifier.width(34.dp).aspectRatio(64f / 40f))
        Column(Modifier.weight(1f).padding(start = 10.dp).semantics(mergeDescendants = true) { heading() }) {
            Text("Senrigan", style = PanelFonts.ui(16, FontWeight.SemiBold, Lantern.Text).copy(lineHeight = 19.sp))
            Text("千理眼", style = PanelFonts.ui(9, color = Lantern.Text3).copy(letterSpacing = 2.sp, lineHeight = 12.sp))
        }
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(Color(0x8C141822))
                .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                .clickable(role = Role.Button, onClick = onInfo)
                .semantics { contentDescription = "Setup, about & credits" },
            contentAlignment = Alignment.Center,
        ) {
            PanelIcon(PanelIcons.Info, Lantern.Text2, 18)
        }
    }
}

/** "Update available · v1.0.1": a gold pill that opens the release page in the browser. */
@Composable
private fun UpdateRow(tag: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape)
            .background(Lantern.Gold.copy(alpha = 0.16f))
            .border(1.dp, Lantern.Gold.copy(alpha = 0.35f), shape)
            .clickable(role = Role.Button, onClickLabel = "Open the release page", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(Lantern.Gold, CircleShape))
        Text("Update available · $tag", Modifier.weight(1f), style = PanelFonts.ui(14, FontWeight.SemiBold, Lantern.Gold))
        PanelIcon(PanelIcons.ChevronRight, Lantern.Gold, 18)
    }
}

@Composable
private fun StatusCard(state: HomeState, actions: HomeActions, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xD1282E3E), Color(0xDB141822)), start = Offset(0f, 0f), end = Offset(600f, 1200f)))
            .drawBehind {
                if (state.serviceOn) drawRect(
                    Brush.radialGradient(
                        0f to Lantern.Live.copy(alpha = 0.10f), 0.6f to Lantern.Live.copy(alpha = 0f),
                        center = Offset(size.width, size.height), radius = size.width * 0.8f,
                    ),
                )
            }
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.08f))), shape),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open accessibility settings", onClick = actions.accessibility)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LiveDot(state.serviceOn)
            Column(Modifier.weight(1f)) {
                FadeText(if (state.serviceOn) "Watching" else "Off", style = PanelFonts.ui(20, FontWeight.SemiBold, Lantern.Text))
                FadeText(
                    if (state.serviceOn) listOfNotNull(
                        "Bubble on",
                        when {
                            state.online -> "online OCR"
                            state.offlineOcr == null -> "offline OCR"
                            else -> null // the model's state says it
                        },
                        state.offlineOcr,
                    ).joinToString(" · ")
                    else "Turn on in Accessibility settings",
                    style = PanelFonts.ui(13, color = Lantern.Text2),
                )
            }
            PanelIcon(PanelIcons.ChevronRight, Lantern.Text3, 18)
        }
        // A problem fixed (or new) while the screen is open: its row folds away (or opens).
        // Only these rows animate: animating the whole card's height made it grow 2 px just
        // after the first frame, as its texts settled.
        AttentionSlot(state.batteryOptimised) {
            CardDivider()
            AttentionRow("Battery optimised", "The bubble may disappear", "Change", actions.battery)
        }
        AttentionSlot(state.anki == AnkiTile.NotInstalled) {
            CardDivider()
            AttentionRow("AnkiDroid isn't installed", null, "Get AnkiDroid", actions.getAnkiDroid)
        }
        CardDivider()
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Bottom) {
            val today = state.bars.lastOrNull() ?: 0
            Column(Modifier.weight(1f)) {
                FadeText("$today", style = PanelFonts.ui(40, FontWeight.SemiBold, Lantern.Text).copy(lineHeight = 40.sp))
                FadeText("mined today · ${state.bars.sum()} this week", Modifier.padding(top = 6.dp), style = PanelFonts.ui(13, color = Lantern.Text2))
            }
            WeekBars(state.bars)
        }
    }
}

@Composable
private fun ColumnScope.AttentionSlot(visible: Boolean, content: @Composable () -> Unit) {
    val still = LocalReduceMotion.current
    AnimatedVisibility(
        visible,
        enter = if (still) EnterTransition.None else fadeIn(tween(Motion.VALUE_MS)) + expandVertically(tween(Motion.VALUE_MS, easing = Motion.Emphasized)),
        exit = if (still) ExitTransition.None else fadeOut(tween(Motion.VALUE_MS)) + shrinkVertically(tween(Motion.VALUE_MS, easing = Motion.Emphasized)),
    ) { Column { content() } }
}

@Composable
private fun CardDivider() = Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(Lantern.Divider))

/** A problem to fix, with the fix: a gold dot, what's wrong, and the action. */
@Composable
private fun AttentionRow(title: String, detail: String?, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClickLabel = action, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Centred under the live dot above (44 dp wide).
        Box(Modifier.padding(horizontal = 18.dp).size(8.dp).background(Lantern.Gold, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(title, style = PanelFonts.ui(14, color = Lantern.Text))
            if (detail != null) Text(detail, style = PanelFonts.ui(12, color = Lantern.Text3))
        }
        Text(action, style = PanelFonts.ui(13, FontWeight.SemiBold, Lantern.Vermilion))
    }
}

/** Seven bars, today's in gold; a day with nothing still shows a short stub. */
@Composable
private fun WeekBars(bars: List<Int>) {
    val max = bars.maxOrNull()?.coerceAtLeast(1) ?: 1
    Row(
        Modifier.height(56.dp).semantics { contentDescription = "Words mined, last 7 days: ${bars.joinToString(", ")}" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        bars.forEachIndexed { i, n ->
            val target = (if (n == 0) 4 else 10 + 46 * n / max).dp
            val h = if (LocalReduceMotion.current) target else animateDpAsState(target, tween(Motion.VALUE_MS, easing = Motion.Emphasized), label = "bar").value
            Box(
                Modifier.width(10.dp).height(h)
                    .background(if (i == bars.lastIndex) Lantern.todayBar else Lantern.dayBar, RoundedCornerShape(3.dp)),
            )
        }
    }
}

@Composable
private fun Tiles(state: HomeState, actions: HomeActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(
                Modifier.weight(1f), PanelIcons.Book, Lantern.Jade, "Dictionaries",
                when {
                    state.importing -> "Importing…"
                    state.dictionaries == 0 -> "None yet"
                    else -> "${state.dictionaries} installed"
                },
                attention = state.dictionaries == 0 && !state.importing,
                badge = state.updates.takeIf { it > 0 }?.let { "$it ${if (it == 1) "update" else "updates"}" },
            ) { actions.open(SettingsScreen.DICTIONARIES) }
            Tile(
                Modifier.weight(1f), PanelIcons.Deck, Lantern.AnkiTile, "Anki",
                when (val a = state.anki) {
                    AnkiTile.NotInstalled -> "Not installed"
                    AnkiTile.NotConnected -> "Not connected"
                    is AnkiTile.Deck -> a.name
                },
                attention = state.anki !is AnkiTile.Deck,
            ) { actions.open(SettingsScreen.ANKI) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.weight(1f), PanelIcons.Eye, Lantern.Violet, "Bubble", state.bubble) { actions.open(SettingsScreen.BUBBLE) }
            Tile(Modifier.weight(1f), PanelIcons.PanelLayout, Lantern.Sky, "Panel", state.panel) { actions.open(SettingsScreen.PANEL) }
        }
    }
}

@Composable
private fun Tile(
    modifier: Modifier,
    icon: PanelIcons,
    color: Color,
    title: String,
    subtitle: String,
    attention: Boolean = false,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Lantern.Radius)
    Column(
        modifier.height(112.dp).lanternCard(shape, glow = color).clip(shape)
            .clickable(role = Role.Button, onClickLabel = "Open $title", onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            PanelIcon(icon, color, 22)
            if (badge != null) FadeText(
                badge,
                Modifier.background(Lantern.Gold.copy(alpha = 0.16f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                style = PanelFonts.ui(11, FontWeight.SemiBold, Lantern.Gold),
            )
        }
        Column {
            Text(title, style = PanelFonts.ui(15, FontWeight.SemiBold, Lantern.Text))
            FadeText(
                subtitle, style = PanelFonts.japanese(12, color = if (attention) Lantern.Gold else Lantern.Text3),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentlyMined(words: List<MinedWord>, modifier: Modifier, seeAll: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PanelIcon(PanelIcons.Pickaxe, Lantern.Vermilion, 18)
            Text(
                "RECENTLY MINED", Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
                style = PanelFonts.ui(12, FontWeight.SemiBold, Lantern.Text3).copy(letterSpacing = 1.44.sp),
            )
            if (words.isNotEmpty()) Text(
                "See all",
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "See all mined words", onClick = seeAll)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                style = PanelFonts.ui(12, color = Lantern.Text2),
            )
        }
        Column(Modifier.fillMaxWidth().lanternCard(minedGlow = true).animateRows().padding(vertical = 2.dp)) {
            if (words.isEmpty()) {
                Text("Nothing mined yet", Modifier.padding(horizontal = 16.dp, vertical = 18.dp), style = PanelFonts.ui(13, color = Lantern.Text3))
            }
            words.forEachIndexed { i, w ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Lantern.DividerMined))
                MinedRow(w)
            }
        }
    }
}

/** One mined word: term with its reading, the short gloss, and [trailing] (the app it came from). */
@Composable
fun MinedRow(w: MinedWord, trailing: String? = w.source) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(w.term, style = PanelFonts.japanese(16, FontWeight.SemiBold, Lantern.Text), maxLines = 1)
                if (w.reading.isNotEmpty() && w.reading != w.term) {
                    Text(w.reading, Modifier.padding(bottom = 1.dp), style = PanelFonts.japanese(12, color = Lantern.Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (w.gloss.isNotEmpty()) Text(w.gloss, style = PanelFonts.ui(12, color = Lantern.Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) Text(trailing, Modifier.widthIn(max = 120.dp), style = PanelFonts.japanese(11, color = Lantern.Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The dictionary database, opened off the main thread; null until ready. */
@Composable
fun rememberDictionaries(): Dictionaries? {
    val context = LocalContext.current
    return remember { AppData.get(context) }.dictionaries.collectAsState().value
}

/** "Jitendex.org [2026-11-23]" → "Jitendex.org". */
fun shortName(title: String) = title.substringBefore(" [").trim()

/** Debug builds only: force an OCR engine, simulate an import (kept from the old home screen). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebugSection() {
    val context = LocalContext.current
    var engine by remember { mutableStateOf(OcrEngine.current(context)) }
    var importing by remember { mutableStateOf(OcrEngine.simulateImport(context)) }
    Section("Debug") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("OCR engine", style = PanelFonts.ui(14, color = Lantern.Text))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OcrEngine.entries.forEach { option ->
                    FilterChip(selected = engine == option, onClick = { engine = option; OcrEngine.set(context, option) }, label = { Text(option.label) })
                }
            }
        }
        RowDivider()
        ToggleRow("Simulate import in progress", null, importing) { importing = it; OcrEngine.setSimulateImport(context, it) }
    }
}
