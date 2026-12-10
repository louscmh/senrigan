package io.github.louscmh.senrigan.panel

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.louscmh.senrigan.core.glossary.Tag

/**
 * Tag chip colours (design/panel.md › Tags).
 *
 * - A tag from the dictionary's tag bank is coloured by its category there, with Yomitan's
 *   category colours darkened for this palette so the light chip text keeps a contrast of at
 *   least 4.5:1 (checked in TagColorsTest).
 * - A tag the dictionary draws inside its definitions (Jitendex's "kana", "colloquial", …) uses
 *   the colours of the dictionary's own stylesheet, as the card does.
 * - Anything else is neutral grey.
 */
object TagColors {
    class Chip(val background: Color, val text: Color)

    val Neutral = Chip(PanelColors.Tag, PanelColors.Text)

    private val Name = Color(0xFF2F6E31)
    private val PartOfSpeech = Color(0xFF565656)

    /** Tag-bank category → chip background. Categories not listed here stay neutral. */
    val Categories: Map<String, Color> = mapOf(
        "name" to Name,
        "expression" to Color(0xFF8A5E1E),
        "popular" to Color(0xFF0A5FA8),
        "frequent" to Color(0xFF2A6F86),
        "archaism" to Color(0xFFA33E3B),
        "dictionary" to Color(0xFF7B4A99),
        "frequency" to Name,
        "partOfSpeech" to PartOfSpeech,
        "pronunciation-dictionary" to Color(0xFF6640BE),
    )

    fun category(name: String?): Chip = Categories[name]?.let { Chip(it, PanelColors.Text) } ?: Neutral

    fun of(tag: Tag): Chip {
        tag.style?.let { return dictionary(it) }
        if (tag.category != null) return category(tag.category)
        // Drawn by a dictionary that has no colour for it: parts of speech still read as such.
        return if (tag.kind == Tag.Kind.PART_OF_SPEECH) category("partOfSpeech") else Neutral
    }

    /**
     * The dictionary's own colours. Its text colour is kept when it's readable on its background;
     * otherwise (or when it sets none) white or black, whichever contrasts more.
     */
    fun dictionary(style: Tag.Style): Chip {
        val background = Color(style.background).copy(alpha = 1f)
        val own = style.text?.let { Color(it).copy(alpha = 1f) }
        if (own != null && contrast(own, background) >= MIN_CONTRAST) return Chip(background, own)
        val text = if (contrast(Color.White, background) >= contrast(Color.Black, background)) Color.White else Color.Black
        return Chip(background, text)
    }

    /** WCAG contrast ratio of two opaque colours, 1 (same) to 21 (black on white). */
    fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    const val MIN_CONTRAST = 4.5f
}
