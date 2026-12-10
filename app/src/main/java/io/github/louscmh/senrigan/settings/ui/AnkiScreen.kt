package io.github.louscmh.senrigan.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.louscmh.senrigan.anki.AnkiDroid
import io.github.louscmh.senrigan.anki.AnkiPermissionActivity
import io.github.louscmh.senrigan.anki.Miner
import io.github.louscmh.senrigan.anki.MiningSettings
import io.github.louscmh.senrigan.core.anki.NoteMapping
import io.github.louscmh.senrigan.core.anki.NoteRole
import io.github.louscmh.senrigan.core.anki.SenriganNoteType
import io.github.louscmh.senrigan.panel.PanelFonts
import io.github.louscmh.senrigan.panel.PanelIcon
import io.github.louscmh.senrigan.panel.PanelIcons
import io.github.louscmh.senrigan.settings.DuplicateScope
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.settings.rememberSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings › Anki (the "Anki" mockup): connection, target deck, mining note type, what goes into
 * each of its fields, the default picture, and where "already mined" looks
 * (design/mining-note.md). The note type starts as Senrigan's own (created on first setup).
 */
@Composable
fun AnkiScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val anki = remember { AnkiDroid(context) }
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    var installed by remember { mutableStateOf(anki.isInstalled) }
    var connected by remember { mutableStateOf(anki.hasPermission) }
    // Last known values (AppData): the screen opens with them, then re-reads AnkiDroid.
    val data = remember { AppData.get(context) }
    val cached by data.anki.collectAsState()
    val noteTypes = cached?.noteTypes
    val decks = cached?.decks.orEmpty()
    val mapping = cached?.mapping
    val checked = cached?.checked.orEmpty()
    var error by remember { mutableStateOf<String?>(null) }
    fun reloadChecked() { data.setAnki(cached?.copy(checked = MiningSettings.configured(context))) }
    fun setMapping(m: NoteMapping) { data.setAnki(cached?.copy(mapping = m, checked = MiningSettings.configured(context))) }
    LaunchedEffect(resumed, connected) {
        installed = anki.isInstalled
        connected = anki.hasPermission
        if (!installed || !connected) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            data.readAnki().onSuccess { error = null }.onFailure { error = it.message }
        }
    }

    SettingsPage("Anki", onBack, icon = PanelIcons.Deck, tint = Lantern.AnkiTile) {
        when {
            !installed -> Card {
                StatusRow(
                    Lantern.Gold, "AnkiDroid isn't installed", null,
                    onClick = { SystemScreens.getAnkiDroid(context) },
                    trailing = { PillButton("Get AnkiDroid", onClickLabel = "Open AnkiDroid's store page") { SystemScreens.getAnkiDroid(context) } },
                )
            }
            !connected -> Card {
                StatusRow(
                    Lantern.Gold, "AnkiDroid not connected", "Tap Connect to add cards.",
                    onClick = { AnkiPermissionActivity.start(context) { connected = it } },
                    trailing = { Text("Connect", style = PanelFonts.ui(12, color = Lantern.Vermilion)) },
                )
            }
            else -> {
                val deck by rememberSetting(Settings.Deck)
                val types = noteTypes
                val m = mapping
                Card {
                    StatusRow(Lantern.Live, "AnkiDroid connected", null)
                    RowDivider()
                    // The saved deck is offered even if it's gone (it's created again on the next card).
                    PickerRow("Deck", deck, decks.let { if (deck in it) it else listOf(deck) + it }) { store[Settings.Deck] = it }
                    if (deck == Miner.TEST_DECK) {
                        Text(
                            "The test deck. Pick your own deck to mine for real.",
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), style = PanelFonts.ui(12, color = Lantern.Gold),
                        )
                    }
                    RowDivider()
                    if (types != null && m != null) {
                        PickerRow(
                            "Note type", m.noteType, types.map { it.first },
                        ) { name ->
                            // A note type configured before keeps its mapping; a new one is detected from field names.
                            val chosen = MiningSettings.configured(context).firstOrNull { it.noteType == name }
                                ?: NoteMapping.detect(name, types.first { it.first == name }.second)
                            MiningSettings.setActive(context, chosen)
                            setMapping(chosen)
                        }
                    }
                }
                error?.let { Card { SettingRow("Couldn't read AnkiDroid", it) } }
                if (m != null) FieldsSection(m) { new ->
                    MiningSettings.setActive(context, new)
                    setMapping(new)
                }
                Section("Cards") {
                    val picture by rememberSetting(Settings.DefaultPicture)
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Picture on new cards", style = PanelFonts.ui(14, color = Lantern.Text))
                        Segmented(Miner.Picture.entries, picture, { it.label }) { store[Settings.DefaultPicture] = it }
                    }
                }
                if (types != null && m != null) DuplicatesSection(types, m, checked) { reloadChecked() }
            }
        }
    }
}

/** Each field of the note type and what Senrigan puts in it (field → content, as in the mockup). */
@Composable
private fun FieldsSection(m: NoteMapping, onChange: (NoteMapping) -> Unit) {
    Section(
        "Fields",
        note = if (m.noteType == SenriganNoteType.NAME) "Set automatically." else null,
    ) {
        // Sentence audio is never filled (out of scope), so it isn't offered.
        val roles = NoteRole.entries.filter { it != NoteRole.SENTENCE_AUDIO }
        m.fields.forEachIndexed { i, field ->
            if (i > 0) RowDivider()
            val role = m.roles.entries.firstOrNull { it.value == field }?.key
            var open by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 16.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(field, Modifier.width(116.dp), style = PanelFonts.ui(13, color = Lantern.Text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                PanelIcon(PanelIcons.ChevronRight, Lantern.Handle, 14)
                Box(Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp)).background(Lantern.Banner)
                            .clickable(role = Role.Button, onClickLabel = "Choose what goes into $field") { open = true }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Sentence audio is never filled (out of scope): shown as what it is, nothing.
                        val empty = role == null || role == NoteRole.SENTENCE_AUDIO
                        Text(
                            if (empty) "Nothing" else roleLabel(role!!), Modifier.weight(1f),
                            style = PanelFonts.ui(13, color = if (empty) Lantern.Text3 else Lantern.Text),
                        )
                        PanelIcon(PanelIcons.ChevronDown, Lantern.Text3, 14)
                    }
                    DropdownMenu(open, onDismissRequest = { open = false }) {
                        (listOf<NoteRole?>(null) + roles).forEach { r ->
                            DropdownMenuItem(
                                text = { Text(r?.let(::roleLabel) ?: "Nothing") },
                                onClick = {
                                    open = false
                                    // One field per role and one role per field: the role leaves any other field.
                                    val next = m.roles.filter { (k, v) -> v != field && k != r }.toMutableMap()
                                    if (r != null) next[r] = field
                                    onChange(m.copy(roles = next))
                                },
                            )
                        }
                    }
                }
            }
        }
        if (NoteMapping.score(m) == 0) {
            Text(
                "Give a field the term, and one the sentence or definition, or cards will be mostly empty.",
                Modifier.padding(16.dp), style = PanelFonts.ui(12, color = Lantern.Danger),
            )
        }
    }
}

private fun roleLabel(r: NoteRole) = when (r) {
    NoteRole.TERM -> "Term"
    NoteRole.WORD_FURIGANA -> "Term with furigana"
    NoteRole.READING -> "Reading"
    NoteRole.DEFINITION -> "Definition (HTML)"
    NoteRole.SENTENCE -> "Sentence, word in bold"
    NoteRole.PICTURE -> "Screenshot"
    NoteRole.WORD_AUDIO -> "Word audio"
    NoteRole.SENTENCE_AUDIO -> "Sentence audio"
    NoteRole.SOURCE -> "Game name · date"
}

/** Where "already mined" looks, and with "Note types", which ones (design/mining-note.md › Duplicate check). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DuplicatesSection(
    noteTypes: List<Pair<String, List<String>>>,
    active: NoteMapping,
    checked: List<NoteMapping>,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val scope by rememberSetting(Settings.DuplicateCheck)
    Section("Already mined check") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Count a word as mined if it's already in:",
                style = PanelFonts.ui(13, color = Lantern.Text2).copy(lineHeight = 19.sp),
            )
            Segmented(DuplicateScope.entries, scope, {
                when (it) {
                    DuplicateScope.DECK -> "This deck"
                    DuplicateScope.NOTE_TYPES -> "Note types"
                    DuplicateScope.COLLECTION -> "Whole collection"
                }
            }) { store[Settings.DuplicateCheck] = it }
            Text(
                when (scope) {
                    DuplicateScope.DECK -> "Only in ${store[Settings.Deck]}."
                    DuplicateScope.NOTE_TYPES -> "In any deck."
                    DuplicateScope.COLLECTION -> "Any note type, any deck."
                },
                style = PanelFonts.ui(12, color = Lantern.Text3),
            )
            if (scope != DuplicateScope.COLLECTION) {
                Text("Note types checked", style = PanelFonts.ui(12, color = Lantern.Text3))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in checked) {
                        val removable = m.noteType != active.noteType
                        Row(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(Lantern.Control)
                                .let { if (removable) it.clickable(role = Role.Button, onClickLabel = "Stop checking ${m.noteType}") { MiningSettings.remove(context, m.noteType); onChanged() } else it }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(m.noteType, style = PanelFonts.ui(12, color = Lantern.Text))
                            if (removable) PanelIcon(PanelIcons.Close, Lantern.Text3, 12)
                        }
                    }
                    val addable = noteTypes.filter { (name, _) -> checked.none { it.noteType == name } }
                    if (addable.isNotEmpty()) {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            Text(
                                "+ Add",
                                Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Lantern.Control, RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button, onClickLabel = "Add a note type to check") { open = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                style = PanelFonts.ui(12, color = Lantern.Text3),
                            )
                            DropdownMenu(open, onDismissRequest = { open = false }) {
                                for ((name, fields) in addable) DropdownMenuItem(
                                    text = { Text(name) },
                                    onClick = {
                                        open = false
                                        MiningSettings.addChecked(context, NoteMapping.detect(name, fields))
                                        onChanged()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
