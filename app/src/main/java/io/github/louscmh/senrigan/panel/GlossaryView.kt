package io.github.louscmh.senrigan.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louscmh.senrigan.core.glossary.Glossary
import io.github.louscmh.senrigan.core.glossary.Rich
import io.github.louscmh.senrigan.core.glossary.Sense
import io.github.louscmh.senrigan.core.glossary.Span
import io.github.louscmh.senrigan.core.glossary.Tag

/**
 * A [Glossary] in the panel: per group its tag chips, then its senses numbered across the
 * dictionary (glosses joined with "; "), each with its notes, references and example sentences.
 * (The card's Definition field is the dictionary's own HTML instead: core.anki.DefinitionHtml.)
 *
 * [hoistedTags]: the first group's tags are already shown above (the panel's tag row), so they
 * aren't repeated here.
 */
@Composable
fun GlossaryView(
    glossary: Glossary,
    modifier: Modifier = Modifier,
    hoistedTags: Boolean = false,
    /** False: senses and notes only, without references and examples (a compact preview). */
    extras: Boolean = true,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var number = 1
        glossary.groups.forEachIndexed { gi, group ->
            // JMdict has one group per sense, usually with the same tags: don't repeat them.
            val repeated = gi > 0 && group.tags == glossary.groups[gi - 1].tags
            if (group.tags.isNotEmpty() && !(hoistedTags && gi == 0) && !repeated) TagRow(group.tags)
            for (sense in group.senses) SenseView(number++, sense, extras)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagRow(tags: List<Tag>, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        leading?.invoke()
        tags.forEach { TagChip(it) }
    }
}

/** A tag chip in its colours ([TagColors]): by tag-bank category, or the dictionary's own. */
@Composable
fun TagChip(tag: Tag) = TagChip(tag.label, TagColors.of(tag))

@Composable
fun TagChip(label: String, colors: TagColors.Chip = TagColors.Neutral) {
    Text(
        label,
        Modifier.background(colors.background, RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
        style = PanelFonts.ui(11, FontWeight.SemiBold, colors.text),
    )
}

@Composable
private fun SenseView(number: Int, sense: Sense, extras: Boolean = true) {
    Row {
        Text("$number.", Modifier.width(22.dp), style = PanelFonts.ui(14, color = PanelColors.Gloss).copy(lineHeight = 21.sp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The sense's own tags are small chips in the first line of the glosses. Text can't
            // hold composables directly: each chip is an inline placeholder ("inline content")
            // whose size has to be given up front, so the label is measured first.
            val measurer = rememberTextMeasurer()
            val density = androidx.compose.ui.platform.LocalDensity.current
            val chipStyle = PanelFonts.ui(10, FontWeight.SemiBold)
            val chips = sense.tags.mapIndexed { i, tag ->
                val labelWidth = with(density) { measurer.measure(tag.label, chipStyle, maxLines = 1, softWrap = false).size.width.toSp() }
                "tag$i" to androidx.compose.foundation.text.InlineTextContent(
                    androidx.compose.ui.text.Placeholder(
                        (labelWidth.value + 11f).sp, 16.sp, androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter,
                    ),
                ) {
                    val colors = TagColors.of(tag)
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxSize().background(colors.background, RoundedCornerShape(4.dp)),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) { Text(tag.label, style = chipStyle.copy(color = colors.text), maxLines = 1, softWrap = false) }
                }
            }.toMap()
            val glosses = buildAnnotatedString {
                sense.tags.forEachIndexed { i, tag ->
                    appendInlineContent("tag$i", tag.label)
                    append(" ")
                }
                sense.glosses.forEachIndexed { i, g ->
                    if (i > 0) append("; ")
                    append(rich(g))
                }
            }
            if (glosses.isNotEmpty()) Text(glosses, inlineContent = chips, style = PanelFonts.ui(14, color = PanelColors.Gloss).copy(lineHeight = 21.sp))
            sense.notes.forEach { note ->
                Text(
                    buildAnnotatedString {
                        note.label?.let { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(it) }; append(": ") }
                        append(rich(note.text))
                    },
                    style = PanelFonts.ui(12, color = PanelColors.TextMuted).copy(lineHeight = 18.sp),
                )
            }
            if (extras) sense.references.forEach { ref ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = PanelColors.TextMuted)) { append(ref.label + " ") }
                        withStyle(SpanStyle(color = PanelColors.Link)) { append(rich(ref.target)) }
                        ref.gloss?.let { withStyle(SpanStyle(color = PanelColors.TextMuted)) { append("  $it") } }
                    },
                    style = PanelFonts.ui(12).copy(lineHeight = 18.sp),
                )
            }
            if (extras) sense.examples.forEach { ex ->
                Column(
                    Modifier.fillMaxWidth().background(PanelColors.Surface, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    RubyText(ex.sentence, PanelFonts.japanese(14), keywordColor = PanelColors.Keyword)
                    ex.translation?.let { Text(rich(it), style = PanelFonts.ui(12, color = PanelColors.TextMuted).copy(lineHeight = 18.sp)) }
                }
            }
        }
    }
}

/**
 * Text with furigana: the base text is one text layout (so it wraps like any text and every base
 * character sits on the same baseline), with room above each line; the readings are painted above
 * their characters from the layout's character positions. A reading narrower than its base is
 * spread evenly across it; one as wide or wider is centred. A reading wider than its base may
 * overhang by half the font size on each side; wider still, it's squeezed horizontally, so readings
 * never push characters apart. Text without any ruby is a plain [Text]. The keyword is drawn in
 * [keywordColor].
 */
@Composable
fun RubyText(
    r: Rich,
    style: androidx.compose.ui.text.TextStyle,
    keywordColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    /** The readings' size and colour, and the base text's line height, in multiples of the font size. */
    rubyScale: Float = RUBY_SCALE,
    rubyColor: androidx.compose.ui.graphics.Color = PanelColors.TextMuted,
    lineScale: Float = BASE_LINE,
    /** Line height of text without any ruby (no room is reserved above it). */
    plainLineScale: Float = 1.5f,
    /** How far a reading may reach past the text's left and right edges, in multiples of the font size. */
    bleed: Float = 0f,
) {
    if (r.spans.none { it is Span.Ruby && it.ruby.isNotEmpty() }) {
        Text(rich(r, keyword = SpanStyle(color = keywordColor)), modifier, style = style.copy(lineHeight = (style.fontSize.value * plainLineScale).sp))
        return
    }
    val size = style.fontSize.value
    val rubySpace = rubyScale + RUBY_MARGIN
    val rubyStyle = style.copy(
        fontSize = (size * rubyScale).sp, fontWeight = FontWeight.Normal, lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified,
    )
    // Each line: the reading's space on top, then the base text at its usual 1.35 line height.
    // Bottom alignment puts all the extra height above the glyphs, on every line.
    val baseStyle = style.copy(
        lineHeight = (size * (lineScale + rubySpace)).sp,
        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Bottom,
            androidx.compose.ui.text.style.LineHeightStyle.Trim.None,
        ),
    )
    val text = remember(r, keywordColor) { rich(r, keyword = SpanStyle(color = keywordColor)) }
    // Where each reading goes: its base's UTF-16 range in [text].
    val rubies = remember(r) {
        var at = 0
        buildList {
            for (span in r.spans) {
                if (span is Span.Ruby && span.ruby.isNotEmpty()) add(Triple(at, at + span.text.length, span))
                at += span.text.length
            }
        }
    }
    val measurer = rememberTextMeasurer()
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    androidx.compose.foundation.text.BasicText(
        text,
        modifier.drawWithContent {
            drawContent()
            val l = layout ?: return@drawWithContent
            val fontPx = size.sp.toPx()
            for ((start, end, span) in rubies) {
                val color = if (span.keyword) keywordColor else rubyColor
                // A base that wraps onto the next line: its reading is split by character count.
                val pieces = (start until end).groupBy { l.getLineForOffset(it) }.entries.toList()
                var used = 0
                pieces.forEachIndexed { i, (line, offsets) ->
                    val count = if (i == pieces.lastIndex) span.ruby.length - used
                    else (span.ruby.length * offsets.size / (end - start)).coerceAtLeast(1)
                    val from = used.coerceAtMost(span.ruby.length)
                    val reading = span.ruby.substring(from, (used + count).coerceIn(from, span.ruby.length))
                    used += count
                    if (reading.isEmpty()) return@forEachIndexed
                    val left = offsets.minOf { l.getBoundingBox(it).left }
                    val right = offsets.maxOf { l.getBoundingBox(it).right }
                    val measured = measurer.measure(reading, rubyStyle.copy(color = color), maxLines = 1, softWrap = false)
                    // Narrower than its base (できごと over 出来事): the kana are spread over the base's
                    // width, the free space shared equally around each one, so half a gap at each
                    // end (CSS ruby-align: space-around). One kana alone stays centred.
                    val kana = reading.codePoints().toArray().map { String(Character.toChars(it)) }
                    if (kana.size > 1 && measured.size.width < right - left) {
                        val glyphs = kana.map { measurer.measure(it, rubyStyle.copy(color = color), maxLines = 1, softWrap = false) }
                        val gap = ((right - left) - glyphs.sumOf { it.size.width }) / kana.size
                        val baseTop = l.getLineBaseline(line) - fontPx * CJK_ASCENT
                        var x = left + gap / 2
                        for (g in glyphs) {
                            val y = baseTop - fontPx * RUBY_GAP - (g.firstBaseline + fontPx * rubyScale * CJK_DESCENT)
                            withTransform({ translate(x, y) }) { drawText(g) }
                            x += g.size.width + gap
                        }
                        return@forEachIndexed
                    }
                    val allowed = (right - left) + fontPx * OVERHANG * 2
                    val scaleX = if (measured.size.width > allowed) allowed / measured.size.width else 1f
                    val width = measured.size.width * scaleX
                    val edge = fontPx * bleed
                    val x = ((left + right) / 2 - width / 2).coerceIn(-edge, (this.size.width + edge - width).coerceAtLeast(-edge))
                    // The reading's glyph bottom (its baseline + CJK descent) a small gap above the base
                    // glyphs' top (the em box above the baseline). From baselines, so not font-specific.
                    val baseTop = l.getLineBaseline(line) - fontPx * CJK_ASCENT
                    val rubyInkBottom = measured.firstBaseline + fontPx * rubyScale * CJK_DESCENT
                    val y = baseTop - fontPx * RUBY_GAP - rubyInkBottom
                    withTransform({ translate(x, y); scale(scaleX, 1f, androidx.compose.ui.geometry.Offset.Zero) }) {
                        drawText(measured)
                    }
                }
            }
        },
        style = baseStyle,
        onTextLayout = { layout = it },
    )
}

/**
 * Furigana size in multiples of the base font size; the space reserved above each line is that
 * plus [RUBY_MARGIN].
 */
private const val RUBY_SCALE = 0.55f
private const val RUBY_MARGIN = 0.05f
private const val BASE_LINE = 1.35f

/** How far a reading may reach past its base on each side before it's squeezed. */
private const val OVERHANG = 0.5f

/** A CJK glyph's em box around the baseline (Noto Sans CJK: 0.88 up, 0.12 down). */
private const val CJK_ASCENT = 0.88f
private const val CJK_DESCENT = 0.12f

/** Space between a reading and its base, in multiples of the base font size. */
private const val RUBY_GAP = 0.06f

/** [Rich] → AnnotatedString: ruby is drawn as its base text; the keyword gets [keyword]. */
fun rich(r: Rich, keyword: SpanStyle = SpanStyle(fontWeight = FontWeight.Bold)): AnnotatedString = buildAnnotatedString {
    for (s in r.spans) {
        val text = when (s) {
            is Span.Text -> s.text
            is Span.Ruby -> s.text
        }
        if (s.keyword) withStyle(keyword) { append(text) } else append(text)
    }
}
