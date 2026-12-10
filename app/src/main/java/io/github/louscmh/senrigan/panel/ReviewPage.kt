package io.github.louscmh.senrigan.panel

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louscmh.senrigan.anki.Miner
import io.github.louscmh.senrigan.core.anki.MiningNote
import io.github.louscmh.senrigan.core.anki.NoteRole

/**
 * What the review page shows: the draft, and where it goes ([noteType] with [fields], role →
 * field name, from the field mapping; roles without a field aren't shown) and [deck].
 */
data class ReviewData(
    val draft: Miner.Draft,
    val noteType: String,
    val fields: Map<NoteRole, String>,
    val deck: String,
    /** The deck a note for this term is already in, if any (shown, adding again still works). */
    val minedDeck: String? = null,
    /** The word audio as known when the page opened (null: not asked yet, the page fetches it). */
    val audioKnown: io.github.louscmh.senrigan.core.audio.AudioResult? = null,
    val audioSource: String = "JapanesePod101",
)

/** The review page's word-audio row: its state and actions (the activity plays and fetches). */
class ReviewAudio(
    val state: AudioState? = null,
    val onPlay: () -> Unit = {},
    val onRemove: () -> Unit = {},
    /** Fetch again (after a failure, or to bring back a removed clip). */
    val onFind: () -> Unit = {},
)

/**
 * The card review / edit page (design/panel.md › Card review / edit page), shown by
 * [io.github.louscmh.senrigan.anki.ReviewActivity]. Top bar: back, title, deck and note type chips, Add to Anki. Left (landscape) or
 * top (portrait): the picture with Full screen / Crop to text / No picture. Then the fields of
 * the mining note type, editable. Sentence keeps the tapped word bold through edits; Definition
 * picks a dictionary, or is edited as HTML.
 */
@Composable
fun ReviewPage(
    data: ReviewData,
    /** The picture choices, already cut (full screen, crop to text). */
    pictures: Map<Miner.Picture, ImageBitmap>,
    busy: Boolean,
    onChange: (Miner.Draft) -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    audio: ReviewAudio = ReviewAudio(),
) {
    val draft = data.draft
    Column(
        modifier.fillMaxSize()
            .background(PanelColors.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
    ) {
        TopBar(data, busy, onBack, onAdd)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // From the screen, not this box: the keyboard shortens the box, and flipping layouts
            // then would drop the focused field (and the keyboard with it).
            val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val pictureWidth = maxWidth * 0.38f
            if (landscape) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.width(pictureWidth).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                        PictureSection(draft, pictures, onChange)
                        AudioRow(data, audio)
                    }
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) { Fields(data, onChange) }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PictureSection(draft, pictures, onChange)
                    AudioRow(data, audio)
                    Fields(data, onChange)
                }
            }
        }
    }
}

/** Back, title, Add to Anki; below them, where the card goes (deck, note type) and its mined state. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBar(data: ReviewData, busy: Boolean, onBack: () -> Unit, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoundIconButton(PanelIcons.ChevronLeft, "Back to the panel", size = 44, background = null, onClick = onBack)
            Text("Review card", Modifier.weight(1f), style = PanelFonts.ui(17, FontWeight.SemiBold), maxLines = 1)
            WideButton(if (busy) "Adding…" else "Add to Anki", enabled = !busy, primary = true, onClick = onAdd)
        }
        FlowRow(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InfoChip(data.deck)
            InfoChip(data.noteType)
            data.minedDeck?.let { InfoChip(if (it.isEmpty()) "In Anki" else "In Anki · $it", mined = true) }
        }
    }
}

@Composable
private fun InfoChip(text: String, mined: Boolean = false) {
    Text(
        text,
        Modifier.background(if (mined) PanelColors.MinedBg else PanelColors.Button, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 4.dp),
        style = PanelFonts.ui(12, FontWeight.Medium, if (mined) PanelColors.Mined else PanelColors.TextSecondary),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

// ---- picture ----

@Composable
private fun PictureSection(draft: Miner.Draft, pictures: Map<Miner.Picture, ImageBitmap>, onChange: (Miner.Draft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("Picture")
        val image = pictures[draft.picture]
        if (image != null) {
            Canvas(
                Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1))
                    .border(1.dp, PanelColors.Border, RoundedCornerShape(8.dp)),
            ) {
                drawImage(image, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            }
        } else {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).background(PanelColors.SurfaceLow, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("No picture", style = PanelFonts.ui(13, color = PanelColors.TextMuted)) }
        }
        Segmented(Miner.Picture.entries.map { it.label }, Miner.Picture.entries.indexOf(draft.picture)) {
            onChange(draft.copy(picture = Miner.Picture.entries[it]))
        }
    }
}

/** A row of options, one selected (picture choice, definition source). */
@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(PanelColors.SurfaceLow, RoundedCornerShape(10.dp)).padding(3.dp)) {
        options.forEachIndexed { i, label ->
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp)
                    .background(if (i == selected) PanelColors.Button else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, style = PanelFonts.ui(12, if (i == selected) FontWeight.SemiBold else FontWeight.Normal,
                        if (i == selected) PanelColors.Text else PanelColors.TextMuted),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---- word audio ----

/**
 * Word audio (design/panel.md › Card review): play, the source's name and remove when there's a
 * clip; otherwise what happened (looking, none, failed: retry; removed: add back). Shown only if
 * the note type has a word-audio field.
 */
@Composable
private fun AudioRow(data: ReviewData, audio: ReviewAudio) {
    val field = data.fields[NoteRole.WORD_AUDIO] ?: return
    val hasClip = data.draft.audio != null
    Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(if (field == NoteRole.WORD_AUDIO.label) field else "$field · ${NoteRole.WORD_AUDIO.label}")
        Row(
            Modifier.fillMaxWidth().background(PanelColors.Surface, RoundedCornerShape(10.dp)).padding(start = 4.dp, end = 4.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                hasClip -> {
                    SpeakerButton(if (audio.state == AudioState.PLAYING) AudioState.PLAYING else AudioState.READY, audio.onPlay)
                    Text(data.audioSource, Modifier.weight(1f), style = PanelFonts.ui(13, color = PanelColors.TextSecondary))
                    SmallAction("Remove", audio.onRemove)
                }
                audio.state == AudioState.LOADING -> {
                    SpeakerButton(AudioState.LOADING, {})
                    Text("Looking for audio…", Modifier.weight(1f), style = PanelFonts.ui(13, color = PanelColors.TextMuted))
                }
                audio.state == AudioState.NONE -> {
                    SpeakerButton(AudioState.NONE, {})
                    Text("No audio on ${data.audioSource}", Modifier.weight(1f), style = PanelFonts.ui(13, color = PanelColors.TextMuted))
                }
                audio.state == AudioState.FAILED -> {
                    SpeakerButton(AudioState.FAILED, audio.onFind)
                    Text("Couldn't fetch the audio", Modifier.weight(1f), style = PanelFonts.ui(13, color = PanelColors.TextMuted))
                    SmallAction("Retry", audio.onFind)
                }
                else -> { // removed by the user (or not fetched)
                    Text("No audio", Modifier.weight(1f).padding(start = 12.dp), style = PanelFonts.ui(13, color = PanelColors.TextMuted))
                    SmallAction("Add audio", audio.onFind)
                }
            }
        }
    }
}

@Composable
private fun SmallAction(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier.heightIn(min = 44.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp).wrapContentHeight(),
        style = PanelFonts.ui(13, FontWeight.SemiBold, PanelColors.Link),
    )
}

// ---- fields ----

@Composable
private fun Fields(data: ReviewData, onChange: (Miner.Draft) -> Unit) {
    val d = data.draft
    fun label(role: NoteRole) = data.fields[role]?.let { field -> if (field == role.label) field else "$field · ${role.label}" }
    label(NoteRole.TERM)?.let { Field(it, d.term, japanese = true, big = true) { v -> onChange(d.copy(term = v)) } }
    label(NoteRole.READING)?.let { Field(it, d.reading, japanese = true) { v -> onChange(d.copy(reading = v)) } }
    label(NoteRole.SENTENCE)?.let { Field(it, d.sentence, japanese = true, bold = d.bold, singleLine = false) { v -> onChange(d.withSentence(v)) } }
    label(NoteRole.DEFINITION)?.let { DefinitionField(it, d, onChange) }
    label(NoteRole.SOURCE)?.let { Field(it, d.source) { v -> onChange(d.copy(source = v)) } }
}

@Composable
private fun Label(text: String) {
    Text(text, style = PanelFonts.ui(12, FontWeight.Medium, PanelColors.TextMuted))
}

/** A plain-text field; [bold] marks a range bold (the tapped word in the sentence). */
@Composable
private fun Field(
    label: String,
    value: String,
    japanese: Boolean = false,
    big: Boolean = false,
    bold: IntRange? = null,
    singleLine: Boolean = true,
    onValue: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(label)
        val style: TextStyle = if (japanese) PanelFonts.japanese(if (big) 24 else 16, if (big) FontWeight.Bold else FontWeight.Normal, PanelColors.Text)
        else PanelFonts.ui(14, color = PanelColors.Text)
        BasicTextField(
            value, onValue,
            Modifier.fillMaxWidth().background(PanelColors.Surface, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            textStyle = style.copy(lineHeight = (style.fontSize.value * 1.5f).sp),
            singleLine = singleLine,
            cursorBrush = SolidColor(PanelColors.Link),
            visualTransformation = bold?.let { BoldRange(it) } ?: VisualTransformation.None,
        )
    }
}

/** Shows [range] bold and in the highlight colour, without changing the text (offsets map 1:1). */
private class BoldRange(private val range: IntRange) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val start = range.first.coerceIn(0, text.length)
        val end = (range.last + 1).coerceIn(start, text.length)
        val styled = AnnotatedString(
            text.text,
            listOf(AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Bold, color = PanelColors.Keyword), start, end)),
        )
        return TransformedText(styled, OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is BoldRange && other.range == range
    override fun hashCode() = range.hashCode()
}

/**
 * Definition: which dictionary it comes from (or none), shown rendered; "Edit HTML" switches to
 * the raw HTML that goes on the card. Hand edits detach it from the dictionary.
 */
@Composable
private fun DefinitionField(label: String, d: Miner.Draft, onChange: (Miner.Draft) -> Unit) {
    var editHtml by remember { mutableStateOf(d.entry == null) }
    val dictionaries = d.entry?.dictionaries.orEmpty().filter { !it.glossary.isEmpty }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(label)
        if (dictionaries.isNotEmpty()) {
            val options = dictionaries.map { it.shortTitle } + "Edit HTML"
            val selected = if (editHtml || d.definitionFrom == null) options.lastIndex else dictionaries.indexOfFirst { it.id == d.definitionFrom }
            Segmented(options, selected) { i ->
                if (i == options.lastIndex) editHtml = true
                else {
                    editHtml = false
                    onChange(d.copy(definition = MiningNote.definition(dictionaries[i]), definitionFrom = dictionaries[i].id))
                }
            }
        }
        val from = dictionaries.firstOrNull { it.id == d.definitionFrom }
        if (!editHtml && from != null) {
            Column(Modifier.fillMaxWidth().background(PanelColors.Surface, RoundedCornerShape(10.dp)).padding(12.dp)) {
                GlossaryView(from.glossary)
            }
        } else {
            BasicTextField(
                d.definition, { onChange(d.copy(definition = it, definitionFrom = null)) },
                Modifier.fillMaxWidth().heightIn(min = 88.dp).background(PanelColors.Surface, RoundedCornerShape(10.dp)).padding(12.dp),
                textStyle = PanelFonts.ui(13, color = PanelColors.TextSecondary).copy(lineHeight = 19.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                cursorBrush = SolidColor(PanelColors.Link),
                decorationBox = { inner ->
                    if (d.definition.isEmpty()) Text("No definition. Type one.", style = PanelFonts.ui(13, color = PanelColors.TextMuted))
                    inner()
                },
            )
        }
    }
}
