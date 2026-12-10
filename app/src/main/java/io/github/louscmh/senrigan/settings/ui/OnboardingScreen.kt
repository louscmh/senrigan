package io.github.louscmh.senrigan.settings.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import io.github.louscmh.senrigan.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.louscmh.senrigan.anki.AnkiDroid
import io.github.louscmh.senrigan.anki.AnkiPermissionActivity
import io.github.louscmh.senrigan.anki.MiningSettings
import io.github.louscmh.senrigan.core.dict.DictionaryCatalog
import io.github.louscmh.senrigan.data.ImportWorker
import io.github.louscmh.senrigan.data.active
import io.github.louscmh.senrigan.data.waiting
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons
import io.github.louscmh.senrigan.recognition.OfflineOcrModel
import io.github.louscmh.senrigan.service.SenriganService
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.rememberSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The six setup steps, in order (the "First-run setup" mockup). */
private enum class Step { WELCOME, SCREEN_ACCESS, STAY_RUNNING, DICTIONARIES, ANKI, TRY_IT }

/**
 * First-run setup (phase 5, milestone 5). Shown until [Settings.OnboardingDone]; "Run setup again"
 * in Settings › System reopens it. Every step reads the live state when the screen comes back
 * (from Accessibility settings, the battery dialog, AnkiDroid's permission), so the rows and the
 * main button update by themselves. Finishing marks setup done and calls [onFinish], which shows
 * the settings. [startStep] is for screenshot tests (the last step can't be reached by tapping
 * without the service on).
 */
@Composable
fun OnboardingScreen(startStep: Int = 0, onFinish: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    // rememberSaveable: the step survives rotation and the activity being recreated.
    var stepIndex by rememberSaveable { mutableIntStateOf(startStep) }
    val step = Step.entries[stepIndex]
    fun next() { stepIndex = (stepIndex + 1).coerceAtMost(Step.entries.lastIndex) }
    fun finish() {
        store[Settings.OnboardingDone] = true
        onFinish()
    }
    BackHandler(enabled = stepIndex > 0) { stepIndex-- }

    // Live state, re-read on every resume.
    var resumed by remember { mutableIntStateOf(0) }
    var serviceOn by remember { mutableStateOf(SenriganService.isOn(context)) }
    // The service's own signal: flips as soon as it connects or is turned off, even while this
    // screen stays in front (e.g. the accessibility shortcut used over the app).
    val connected by SenriganService.connected.collectAsState()
    LaunchedEffect(connected) { serviceOn = SenriganService.isOn(context) }
    var unrestricted by remember { mutableStateOf(SystemScreens.isUnrestricted(context)) }
    var notifications by remember { mutableStateOf(SystemScreens.notificationsAllowed(context)) }
    val anki = remember { AnkiDroid(context) }
    var ankiInstalled by remember { mutableStateOf(anki.isInstalled) }
    var ankiConnected by remember { mutableStateOf(anki.hasPermission) }
    LifecycleResumeEffect(Unit) {
        serviceOn = SenriganService.isOn(context)
        unrestricted = SystemScreens.isUnrestricted(context)
        notifications = SystemScreens.notificationsAllowed(context)
        ankiInstalled = anki.isInstalled
        ankiConnected = anki.hasPermission
        resumed++
        onPauseOrDispose { }
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifications = it }

    val dictionaries = rememberDictionaries()
    val installed by (dictionaries?.installed ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val work by remember { AppData.get(context) }.jobs.collectAsState()
    // The import that has its turn, and the ones queued behind it (or waiting for a connection).
    val importing = work.active()
    val queued = work.waiting()
    val ocr by OfflineOcrModel.state.collectAsState()
    val import = rememberImport()
    val download = rememberDownload()

    // AnkiDroid: once connected, set up mining (creates the Senrigan note type) and list the decks.
    var decks by remember { mutableStateOf<List<String>>(emptyList()) }
    var ankiError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(resumed, ankiConnected, step) {
        if (step != Step.ANKI || !ankiInstalled || !ankiConnected) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                MiningSettings.activeMapping(context, anki)
                decks = anki.deckNames()
                ankiError = null
            }.onFailure { ankiError = it.message }
        }
    }
    val deck by rememberSetting(Settings.Deck)

    val dictionaryCount = installed.size
    val dictionariesNote = if (dictionaryCount == 0) "None yet" else "$dictionaryCount installed"
    val ankiNote = when {
        !ankiInstalled -> "Not installed (optional)"
        ankiConnected -> "Connected"
        else -> "Not connected (optional)"
    }

    // The background stays; the steps slide over it (back: from the left).
    val still = LocalReduceMotion.current
    Box(Modifier.fillMaxSize().background(Lantern.Bg)) {
        Seigaiha(Modifier.matchParentSize(), Lantern.Bg, Lantern.WaveLineOnBg, fade = listOf(0f to 1f, 0.45f to 0.85f, 1f to 0f))
        AnimatedContent(
            stepIndex,
            transitionSpec = { with(Motion) { steps(forward = targetState > initialState, still = still) } },
            label = "step",
        ) { shown ->
    // Inside: the step being shown (during a slide, the old and the new one are both drawn).
    @Suppress("NAME_SHADOWING") val stepIndex = shown
    when (Step.entries[shown]) {
        Step.WELCOME -> StepPage(
            stepIndex, null, "See every word",
            "Tap the eye in any media, then tap a word to read and extract it.",
            primary = "Get started" to { next() },
            secondary = "I've done this before" to { finish() },
            hero = { EyeHero() },
            items = null,
        )

        Step.SCREEN_ACCESS -> StepPage(
            stepIndex, PanelIcons.Access, "Let Senrigan read the screen",
            "Senrigan takes a screenshot only when you tap the bubble, and sends it to Google Lens to read the text.",
            primary = if (serviceOn) "Continue" to { next() } else "Open accessibility settings" to { SystemScreens.accessibilitySettings(context) },
            secondary = if (serviceOn) null else "Allow restricted settings" to { SystemScreens.appDetails(context) },
            help = if (serviceOn) null else
                "Find Senrigan under Installed apps and turn it on. If the switch is greyed out (\"Restricted setting\"), " +
                    "tap Allow restricted settings below, then ⋮ › Allow restricted settings, and come back here.",
        ) {
            Item(serviceOn, "Accessibility service", if (serviceOn) "On" else "Not on yet")
        }

        Step.STAY_RUNNING -> {
            val (label, action) = when {
                !unrestricted -> "Set battery to Unrestricted" to { SystemScreens.requestUnrestricted(context) }
                !notifications -> "Allow notifications" to { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
                else -> "Continue" to { next() }
            }
            StepPage(
                stepIndex, PanelIcons.Battery, "Keep the bubble alive",
                "Without this, the phone may close Senrigan and the bubble disappears.",
                primary = label to action,
                secondary = if (unrestricted && notifications) null else "Skip" to { next() },
            ) {
                Item(unrestricted, "Battery: Unrestricted", if (unrestricted) "Done" else "Recommended")
                RowDivider()
                Item(notifications, "Notifications", if (notifications) "Allowed" else "For import progress")
            }
        }

        Step.DICTIONARIES -> {
            val busy = importing != null || queued > 0
            val recommended = DictionaryCatalog.notInstalled(installed)
            fun downloadAll() = download(recommended.map { it.name to it.downloadUrl })
            StepPage(
                stepIndex, PanelIcons.Book, "Add your dictionaries",
                "Download the recommended ones, or add Yomitan dictionary files (.zip).",
                primary = when {
                    busy || dictionaryCount > 0 -> "Continue" to { next() }
                    recommended.isNotEmpty() -> "Download all (~${recommended.sumOf { it.sizeMb }} MB)" to { downloadAll() }
                    else -> "Add dictionaries from files…" to { import(true) }
                },
                secondary = when {
                    busy -> null
                    dictionaryCount > 0 || recommended.isEmpty() -> "Add from files…" to { import(true) }
                    else -> "Skip" to { next() }
                },
            ) {
                for ((i, d) in installed.withIndex()) {
                    if (i > 0) RowDivider()
                    Item(true, shortName(d.title), "Installed")
                }
                if (busy) {
                    if (installed.isNotEmpty()) RowDivider()
                    StatusRow(
                        Lantern.Vermilion, importing?.let { importStatus(it).first } ?: "Waiting for a connection",
                        (if (importing != null) queued else queued - 1).let { more ->
                            if (more > 0) "$more more waiting" else "You can continue meanwhile"
                        },
                    )
                }
                if (recommended.isNotEmpty()) {
                    if (installed.isNotEmpty() || busy) RowDivider()
                    RecommendedRows(recommended, work, onCancel = { ImportWorker.cancelDownload(context, it.downloadUrl) }) { entries ->
                        download(entries.map { it.name to it.downloadUrl })
                    }
                }
                RowDivider()
                when (val m = ocr) {
                    OfflineOcrModel.State.Ready -> Item(true, "Offline OCR model", "Ready")
                    OfflineOcrModel.State.Checking -> StatusRow(Lantern.Vermilion, "Offline OCR model", "Checking…")
                    is OfflineOcrModel.State.Downloading -> StatusRow(Lantern.Vermilion, "Offline OCR model", "Downloading" + (m.percent?.let { " ($it%)" } ?: "…"))
                    is OfflineOcrModel.State.Failed -> Item(false, "Offline OCR model", "Not available (${m.message})")
                }
            }
        }

        Step.ANKI -> StepPage(
            stepIndex, PanelIcons.Cards, "Connect AnkiDroid",
            "Pick the deck to mine into.",
            primary = when {
                !ankiInstalled -> "Get AnkiDroid" to { SystemScreens.getAnkiDroid(context) }
                !ankiConnected -> "Connect AnkiDroid" to { AnkiPermissionActivity.start(context) { ankiConnected = it } }
                else -> "Continue" to { next() }
            },
            secondary = if (ankiInstalled && ankiConnected) null else "Skip, look up only" to { next() },
            help = ankiError?.let { "AnkiDroid: $it" },
        ) {
            Item(ankiConnected, "AnkiDroid", ankiNote)
            if (ankiConnected) {
                RowDivider()
                PickerRow("Deck", deck, decks.let { if (deck in it) it else listOf(deck) + it }) { store[Settings.Deck] = it }
            }
        }

        Step.TRY_IT -> StepPage(
            stepIndex, PanelIcons.Check, "You're set",
            "Leave Senrigan and open any game or app. The eye bubble stays on screen; tap it to start mining.",
            primary = "Open settings" to { finish() },
            secondary = null,
        ) {
            Item(serviceOn, "Screen access", if (serviceOn) "On" else "Off: the bubble won't appear")
            RowDivider()
            val stillImporting = importing != null || queued > 0
            Item(
                dictionaryCount > 0 || stillImporting, "Dictionaries",
                when {
                    !stillImporting -> dictionariesNote
                    dictionaryCount == 0 -> "Importing…"
                    else -> "$dictionariesNote, more importing"
                },
            )
            RowDivider()
            Item(ankiConnected, "AnkiDroid", ankiNote)
        }
    }
        }
    }
}

/** A status row: green when done, a grey dot when still to do. */
@Composable
private fun Item(done: Boolean, title: String, note: String) =
    StatusRow(if (done) Lantern.Live else Lantern.Handle, title, note)

/**
 * One step: the progress bar, a [hero] picture or an [icon], title, text, a card of status rows,
 * optional help, then the main button and a quieter second action, pinned to the bottom. Title,
 * text and buttons rise in, one after the other (not when the system removes animations).
 */
@Composable
private fun StepPage(
    index: Int,
    icon: PanelIcons?,
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>?,
    help: String? = null,
    hero: (@Composable () -> Unit)? = null,
    items: (@Composable ColumnScope.() -> Unit)?,
) {
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)
                    .semantics { contentDescription = "Step ${index + 1} of ${Step.entries.size}" },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (i in Step.entries.indices) {
                    Box(Modifier.weight(1f).height(4.dp).background(if (i <= index) Lantern.Gold else Lantern.Control, RoundedCornerShape(2.dp)))
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 28.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = if (hero != null) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                if (hero != null) {
                    hero()
                } else if (icon != null) {
                    Box(Modifier.size(56.dp).lanternCard(RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        PanelIcon(icon, Lantern.Gold, 28)
                    }
                }
                val align = if (hero != null) TextAlign.Center else TextAlign.Start
                Text(
                    title, Modifier.riseIn(0).semantics { heading() },
                    style = PanelFonts.ui(if (hero != null) 28 else 24, FontWeight.SemiBold, Lantern.Text).copy(lineHeight = 34.sp), textAlign = align,
                )
                Text(body, Modifier.riseIn(1), style = PanelFonts.ui(15, color = Lantern.Text2).copy(lineHeight = 24.sp), textAlign = align)
                if (items != null) Card(Modifier.riseIn(2), content = items)
                if (help != null) {
                    Text(
                        help,
                        Modifier.fillMaxWidth().background(Lantern.Gold.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                            .border(1.dp, Lantern.Gold.copy(alpha = 0.25f), RoundedCornerShape(12.dp)).padding(14.dp),
                        style = PanelFonts.ui(13, color = Lantern.Gold).copy(lineHeight = 19.sp),
                    )
                }
            }
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).riseIn(2), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton(primary.first, onClick = primary.second)
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
                        .let { if (secondary != null) it.clickable(role = Role.Button, onClick = secondary.second) else it },
                    contentAlignment = Alignment.Center,
                ) {
                    if (secondary != null) Text(secondary.first, style = PanelFonts.ui(14, color = Lantern.Text2))
                }
            }
        }
    }
}

/** Rises 10 dp and fades in over 0.5 s, [order] × 0.12 s after the step appears. */
@Composable
private fun Modifier.riseIn(order: Int): Modifier {
    if (LocalReduceMotion.current) return this
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, tween(500, delayMillis = order * 120, easing = LinearOutSlowInEasing)) }
    val shift = with(LocalDensity.current) { 10.dp.toPx() }
    return graphicsLayer { alpha = t.value; translationY = (1f - t.value) * shift }
}

/** The welcome picture: the app icon's eye (its own colours) on a disc. */
@Composable
private fun EyeHero() {
    Box(
        Modifier.padding(top = 8.dp).size(232.dp).background(Lantern.Banner, CircleShape).border(1.5.dp, Lantern.Control, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // The drawable is 64 × 40 units with the eye 60 units wide: 178 dp → an eye 167 dp wide.
        Image(
            painterResource(R.drawable.eye), contentDescription = "An eye with a mountain inside its iris",
            Modifier.width(178.dp).aspectRatio(64f / 40f),
        )
    }
}
