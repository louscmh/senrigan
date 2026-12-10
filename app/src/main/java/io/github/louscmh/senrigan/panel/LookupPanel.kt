package io.github.louscmh.senrigan.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louscmh.senrigan.core.glossary.Rich
import io.github.louscmh.senrigan.core.glossary.Span
import io.github.louscmh.senrigan.core.text.Furigana
import io.github.louscmh.senrigan.core.present.EntryView
import io.github.louscmh.senrigan.ocr.tap.SentenceWindow
import io.github.louscmh.senrigan.ocr.tap.TapResolver
import io.github.louscmh.senrigan.ocr.tap.TapResult

/**
 * Everything the panel needs for one tap. [entries] are the lookup groups (best first), already
 * presented; [frequencyLabel] names the frequency dictionary for the rank badge ("JPDB").
 */
class PanelData(
    val tap: TapResult,
    val entries: List<EntryView>,
    val hasDictionaries: Boolean,
    val frequencyLabel: String?,
)

/**
 * The panel's mining hooks (milestone 2). [minedDeck]: the deck a note for this entry is already
 * in ("" if it's in one whose name isn't known), null if not mined or not known yet. [onShown]
 * runs when an entry is shown, to look up its mined state. [onReview] with null = "Mine anyway".
 */
class PanelMining(
    val minedDeck: (EntryView) -> String? = { null },
    val busy: Boolean = false,
    val onShown: (EntryView) -> Unit = {},
    val onQuickAdd: (EntryView) -> Unit = {},
    val onReview: (EntryView?) -> Unit = {},
)

/**
 * The panel's text size (Settings.PanelTextScale): scales every sp inside [content] by [scale],
 * on top of the phone's own font size. Icons and spacing (dp) stay as they are.
 */
@Composable
fun PanelTextScale(scale: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        LocalDensity provides androidx.compose.ui.unit.Density(d.density, d.fontScale * scale),
        content = content,
    )
}

/** Import still running while the overlay is open (design/panel.md › Panel states, 5). */
data class ImportProgress(val name: String, val fraction: Float?)

/**
 * The lookup panel's content, top to bottom (design/panel.md › Lookup panel): sentence header,
 * term row with the two mine buttons, inflection trace, badges, part-of-speech tags, the first
 * dictionary's senses, the other dictionaries collapsed, other matches. Scrolls in its container.
 */
@Composable
fun LookupPanel(
    data: PanelData,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    importing: ImportProgress? = null,
    mining: PanelMining = PanelMining(),
    audio: PanelAudio = PanelAudio(),
    /** A chip of the alternatives row was tapped: show that match instead (a new [PanelData]). */
    onAlternative: (TapResolver.Candidate) -> Unit = {},
) {
    // Which lookup group is shown: "other matches" switch it. Reset for each tap.
    var selected by remember(data.tap) { mutableIntStateOf(0) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        importing?.let { ImportStrip(it) }
        val entry = data.entries.getOrNull(selected)
        // Sentence, alternatives and headword sit closer together than the sections below them.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SentenceHeader(data.tap, onClose)
            if (data.tap.alternatives.size > 1) AlternativesRow(data.tap, onAlternative)
            if (data.hasDictionaries && entry != null) TermRow(
                entry.term, entry.reading, mining.minedDeck(entry), mining.busy, { mining.onQuickAdd(entry) }, { mining.onReview(entry) },
            )
        }
        when {
            !data.hasDictionaries -> Text(
                "No dictionaries installed. Add some in the Senrigan app.",
                style = PanelFonts.ui(13, color = PanelColors.TextSecondary),
            )
            entry == null -> NoMatch(data.tap) { mining.onReview(null) }
            else -> {
                androidx.compose.runtime.LaunchedEffect(entry) { mining.onShown(entry) }
                EntryContent(entry, data.frequencyLabel) { SpeakerChip(audio.state(entry), { audio.onPlay(entry) }) }
                val others = data.entries.withIndex().filter { it.index != selected }
                if (others.isNotEmpty()) OtherMatches(others.map { it.value }) { e -> selected = data.entries.indexOf(e) }
            }
        }
    }
}

// ---- header ----

/**
 * The sentence on one line, tapped word bold white, the rest grey: a window around the word
 * when it doesn't fit (never just the start). Tap to expand to the full sentence, wrapped.
 */
@Composable
private fun SentenceHeader(tap: TapResult, onClose: () -> Unit) {
    var expanded by remember(tap) { mutableStateOf(false) }
    val s = tap.sentence
    val chars = tap.run.chars.subList(s.start, s.end)
    val matchStart = (tap.matchStart - s.start).coerceIn(0, chars.size)
    val matchEnd = (matchStart + tap.matchLength.coerceAtLeast(1)).coerceAtMost(chars.size)
    val style = PanelFonts.japanese(13, color = PanelColors.TextSecondary).copy(lineHeight = 20.sp)
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(
            Modifier.weight(1f)
                .background(PanelColors.Surface, RoundedCornerShape(10.dp))
                .clickable(onClickLabel = if (expanded) "Collapse sentence" else "Show the whole sentence") { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            val measurer = rememberTextMeasurer()
            val maxPx = constraints.maxWidth
            val window = remember(tap, maxPx, expanded) {
                if (expanded) SentenceWindow.Window(chars.joinToString(""), chars.subList(0, matchStart).joinToString("").length,
                    chars.subList(0, matchEnd).joinToString("").length, cutStart = false, cutEnd = false)
                else SentenceWindow.fit(chars, matchStart, matchEnd) { line ->
                    measurer.measure(line, style.copy(fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false).size.width <= maxPx
                }
            }
            Text(
                buildAnnotatedString {
                    append(window.text.substring(0, window.matchStart))
                    withStyle(SpanStyle(color = PanelColors.Text, fontWeight = FontWeight.Bold)) {
                        append(window.text.substring(window.matchStart, window.matchEnd))
                    }
                    append(window.text.substring(window.matchEnd))
                },
                style = style,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                softWrap = expanded,
                overflow = TextOverflow.Clip,
            )
        }
        RoundIconButton(PanelIcons.Close, "Close panel", size = 36, background = null, onClick = onClose)
    }
}

/**
 * The other matches under the tapped character (design/panel.md › Alternatives row): one chip per
 * match in reading order, the shown one lit. シマ · 島田 for a tap on シマだ. Scrolls sideways when
 * the chips don't fit.
 */
@Composable
private fun AlternativesRow(tap: TapResult, onSelect: (TapResolver.Candidate) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (c in tap.alternatives) {
            val shown = c.start == tap.matchStart && c.length == tap.matchLength
            val label = c.term.orEmpty()
            Box(
                // 34 dp tall to stay tappable; the visible chip inside is smaller.
                Modifier.heightIn(min = 34.dp)
                    .clickable(enabled = !shown, role = Role.Button) { onSelect(c) }
                    .semantics { contentDescription = if (shown) "$label, shown" else "Show $label" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier
                        .background(if (shown) PanelColors.Button else PanelColors.SurfaceLow, RoundedCornerShape(8.dp))
                        .then(if (shown) Modifier.border(1.dp, PanelColors.Jpdb.copy(alpha = 0.7f), RoundedCornerShape(8.dp)) else Modifier)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    style = PanelFonts.japanese(14, if (shown) FontWeight.Bold else FontWeight.Normal, if (shown) PanelColors.Text else PanelColors.TextSecondary),
                    maxLines = 1,
                )
            }
        }
    }
}

// ---- entry ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryContent(entry: EntryView, frequencyLabel: String?, speaker: @Composable () -> Unit) {
    var expandedDictionaries by remember(entry) { mutableStateOf(setOf<Long>()) }
    entry.inflections.firstOrNull()?.let { chain ->
        Text("« " + chain.joinToString(" › "), style = PanelFonts.japanese(13, color = PanelColors.TextMuted))
    }
    val primary = entry.dictionaries.firstOrNull()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        primary?.let { Badge(it.shortTitle, TagColors.category("dictionary")) }
        if (entry.common) Badge("★ common", TagColors.category("popular"))
        entry.frequencyRank?.let { Badge("${frequencyLabel ?: "Freq"} #%,d".format(it), gold = true) }
    }
    // The speaker chip, then the first group's tags. Without tags the row is just the speaker.
    TagRow(primary?.glossary?.groups?.firstOrNull()?.tags.orEmpty(), leading = speaker)
    primary?.let { GlossaryView(it.glossary, hoistedTags = true) }
    for (d in entry.dictionaries.drop(1)) {
        val open = d.id in expandedDictionaries
        CollapsedDictionary("${d.shortTitle} · ${d.senseCount} ${if (d.senseCount == 1) "sense" else "senses"}", open) {
            expandedDictionaries = if (open) expandedDictionaries - d.id else expandedDictionaries + d.id
        }
        if (open) GlossaryView(d.glossary)
    }
}

/**
 * The headword with its furigana, and on its right the quick add and review buttons. Under it,
 * when the word is already mined, the deck it's in. (The speaker is a chip in the tag row, so the
 * headword gets the width.)
 */
@Composable
private fun TermRow(
    term: String,
    reading: String,
    minedDeck: String?,
    busy: Boolean,
    onQuickAdd: () -> Unit,
    onReview: () -> Unit,
) {
    val mined = minedDeck != null
    Column {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Headword(term, reading, Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoundIconButton(if (mined) PanelIcons.QuickAddMined else PanelIcons.QuickAdd, "Quick add to Anki", mined = mined, enabled = !busy, onClick = onQuickAdd)
                RoundIconButton(PanelIcons.Plus, "Review and edit card", mined = mined, badge = mined, enabled = !busy, onClick = onReview)
            }
        }
        // Mined (anywhere in the collection): which deck it's in. Adding again still works.
        if (mined) Text(
            if (minedDeck.isNullOrEmpty()) "In Anki" else "In Anki · $minedDeck",
            Modifier.padding(top = 2.dp),
            style = PanelFonts.ui(11, FontWeight.Medium, PanelColors.Mined),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The headword with its reading as furigana, split the way the cards split it
 * ([Furigana.distribute]): over the whole word when it's all kanji (症状), only over the kanji
 * of a mixed word (分かる), none for a kana word, which then gets no empty space above it either.
 *
 * A word too wide for the space left of the buttons is drawn smaller, down to [HEADWORD_MIN_SP];
 * past that it wraps onto a second line. The buttons never move.
 */
@Composable
private fun Headword(term: String, reading: String, modifier: Modifier = Modifier) {
    val text = remember(term, reading) {
        Rich(Furigana.distribute(term, reading).map { (base, r) -> if (r.isEmpty()) Span.Text(base) else Span.Ruby(base, r) })
    }
    // BoxWithConstraints: a Box that tells its content how much room it has, here the width.
    BoxWithConstraints(modifier) {
        val full = PanelFonts.japanese(HEADWORD_SP, FontWeight.Bold)
        val measurer = rememberTextMeasurer()
        val wanted = remember(term, constraints.maxWidth, measurer) { measurer.measure(term, full, maxLines = 1, softWrap = false).size.width }
        val size = if (wanted <= constraints.maxWidth) HEADWORD_SP.toFloat()
        // A little under the exact ratio, so rounding never tips the last character onto a new line.
        else (HEADWORD_SP * 0.98f * constraints.maxWidth / wanted).coerceAtLeast(HEADWORD_MIN_SP)
        RubyText(
            text, full.copy(fontSize = size.sp), keywordColor = PanelColors.Text,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = if (reading.isEmpty() || reading == term) term else "$term, $reading" },
            rubyScale = 0.4f, rubyColor = PanelColors.Reading, lineScale = 1.12f, plainLineScale = 1.12f,
            // A reading wider than its word (症状, しょうじょう) stays centred: it may reach into the panel's padding.
            bleed = 0.3f,
        )
    }
}

private const val HEADWORD_SP = 34
private const val HEADWORD_MIN_SP = 22f

@Composable
private fun Badge(text: String, colors: TagColors.Chip = TagColors.Chip(PanelColors.Button, PanelColors.Text), gold: Boolean = false) {
    Text(
        text,
        Modifier.background(if (gold) PanelColors.JpdbBg else colors.background, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 3.dp),
        style = PanelFonts.ui(12, if (gold) FontWeight.SemiBold else FontWeight.Medium, if (gold) PanelColors.Jpdb else colors.text),
    )
}

@Composable
private fun CollapsedDictionary(label: String, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .background(PanelColors.SurfaceLow, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = PanelFonts.ui(13, color = PanelColors.TextSecondary))
        PanelIcon(if (open) PanelIcons.ChevronDown else PanelIcons.ChevronRight, PanelColors.TextSecondary, 16)
    }
}

@Composable
private fun OtherMatches(others: List<EntryView>, onSelect: (EntryView) -> Unit) {
    Column {
        HorizontalDivider(color = PanelColors.Button)
        Spacer(Modifier.size(4.dp))
        others.forEach { e ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { onSelect(e) }
                    .semantics { contentDescription = "Show ${e.term}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    buildAnnotatedString {
                        append(e.term)
                        if (e.reading != e.term) withStyle(SpanStyle(fontSize = 12.sp)) { append("  " + e.reading) }
                    },
                    style = PanelFonts.japanese(18, color = Color8f91a0),
                )
            }
        }
    }
}

private val Color8f91a0 = androidx.compose.ui.graphics.Color(0xFF8F91A0)

// ---- states ----

/** No dictionary match (Panel states, 2): the text from the tap greyed as the headword. */
@Composable
private fun NoMatch(tap: TapResult, onMineAnyway: () -> Unit) {
    val text = noMatchText(tap)
    Text(text, style = PanelFonts.japanese(28, FontWeight.Bold, Color8f91a0))
    Text(
        if (tap.manual) "No match for this selection."
        else "No match. Probably a name or a made-up word.",
        style = PanelFonts.ui(13, color = PanelColors.TextSecondary).copy(lineHeight = 19.sp))
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WideButton("Copy text", Modifier.weight(1f)) { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }
        // Opens the review page with the text as the term and an empty definition.
        WideButton("Mine anyway", Modifier.weight(1f), onClick = onMineAnyway)
    }
}

/**
 * The run of same-script characters starting at the tapped one (霜鍔卿 in 「霜鍔卿」…), at most 12;
 * for a hand-selected span, that span.
 */
fun noMatchText(tap: TapResult): String {
    if (tap.manual) return tap.matchedText
    val chars = tap.run.chars
    val start = tap.hit.offset.coerceIn(0, (chars.size - 1).coerceAtLeast(0))
    if (chars.isEmpty()) return tap.char
    val kind = scriptOf(chars[start])
    var end = start + 1
    while (end < chars.size && end - start < 12 && scriptOf(chars[end]) == kind && kind != Script.OTHER) end++
    return chars.subList(start, end).joinToString("")
}

private enum class Script { KANJI, HIRAGANA, KATAKANA, LATIN, OTHER }

private fun scriptOf(c: String): Script {
    val cp = c.codePointAt(0)
    return when {
        cp in 0x3040..0x309F -> Script.HIRAGANA
        cp in 0x30A0..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9D -> Script.KATAKANA
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp == 0x3005 || cp in 0x20000..0x2FFFF -> Script.KANJI
        Character.isLetterOrDigit(cp) -> Script.LATIN
        else -> Script.OTHER
    }
}

/** Import in progress (Panel states, 5): a strip on top naming the dictionary still importing. */
@Composable
private fun ImportStrip(p: ImportProgress) {
    Column(
        Modifier.fillMaxWidth().background(PanelColors.Surface, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row {
            Text("Importing ${p.name}…", Modifier.weight(1f), style = PanelFonts.ui(12, color = PanelColors.TextSecondary))
            p.fraction?.let { Text("${(it * 100).toInt()}%", style = PanelFonts.ui(12, color = PanelColors.TextSecondary)) }
        }
        Box(Modifier.fillMaxWidth().size(height = 6.dp, width = 0.dp).background(PanelColors.Border, RoundedCornerShape(3.dp))) {
            Box(
                Modifier.fillMaxWidth(p.fraction ?: 0.3f).size(height = 6.dp, width = 0.dp)
                    .background(PanelColors.Link, RoundedCornerShape(3.dp)),
            )
        }
    }
}

// ---- small pieces ----

@Composable
fun WideButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp)
            .background(if (primary) PanelColors.Text.copy(alpha = 0.92f) else PanelColors.Button, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val color = when {
            primary -> androidx.compose.ui.graphics.Color(0xFF141416)
            enabled -> PanelColors.Text
            else -> PanelColors.TextMuted
        }
        Text(text, style = PanelFonts.ui(13, if (primary) FontWeight.SemiBold else FontWeight.Normal, color))
    }
}

@Composable
fun RoundIconButton(
    icon: PanelIcons,
    description: String,
    size: Int = 44,
    background: androidx.compose.ui.graphics.Color? = PanelColors.Button,
    mined: Boolean = false,
    /** A small green check badge on the button's corner (review/edit when mined). */
    badge: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (mined) PanelColors.MinedBg else background
    Box(Modifier.size(size.dp)) {
        Box(
            Modifier.matchParentSize()
                .let { if (bg != null) it.background(bg, CircleShape) else it }
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (mined) PanelColors.Mined else if (background == null) PanelColors.TextSecondary else PanelColors.Text
            PanelIcon(icon, if (enabled) tint else tint.copy(alpha = 0.45f), if (size >= 44) 20 else 18)
        }
        if (badge) Box(
            Modifier.align(Alignment.TopEnd).size(16.dp).background(PanelColors.Mined, CircleShape),
            contentAlignment = Alignment.Center,
        ) { PanelIcon(PanelIcons.Check, PanelColors.MinedBg, 11) }
    }
}

/**
 * The panel's snackbar (Panel states, 1): "Added to <deck>" with Undo, or an error. Sits at the
 * panel's bottom edge, over the content.
 */
@Composable
fun PanelSnackbar(text: String, onUndo: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp)
            .background(PanelColors.Snackbar, RoundedCornerShape(10.dp))
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = PanelFonts.ui(13, color = PanelColors.Text).copy(lineHeight = 18.sp))
        if (onUndo != null) Text(
            "Undo",
            Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onUndo).padding(horizontal = 12.dp).wrapContentHeight(),
            style = PanelFonts.ui(13, FontWeight.SemiBold, PanelColors.Link),
        )
    }
}
