package io.github.louscmh.senrigan.panel

import androidx.compose.ui.graphics.Color
import io.github.louscmh.senrigan.core.glossary.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagColorsTest {
    @Test
    fun `every category colour keeps the chip text readable`() {
        for ((category, background) in TagColors.Categories) {
            val ratio = TagColors.contrast(PanelColors.Text, background)
            assertTrue("$category: $ratio", ratio >= TagColors.MIN_CONTRAST)
        }
        assertTrue(TagColors.contrast(TagColors.Neutral.text, TagColors.Neutral.background) >= TagColors.MIN_CONTRAST)
    }

    @Test
    fun `a tag is coloured by its dictionary style, then its category, else neutral`() {
        val brown = Tag.Style(0xFFA52A2A.toInt(), 0xFFFFFFFF.toInt())
        assertEquals(Color(0xFFA52A2A), TagColors.of(Tag("kana", style = brown, category = "archaism")).background)
        assertEquals(TagColors.Categories["archaism"], TagColors.of(Tag("archaic", category = "archaism")).background)
        assertEquals(TagColors.Categories["partOfSpeech"], TagColors.of(Tag("noun", kind = Tag.Kind.PART_OF_SPEECH)).background)
        assertEquals(TagColors.Neutral.background, TagColors.of(Tag("usually kana", kind = Tag.Kind.USAGE)).background)
        assertEquals(TagColors.Neutral.background, TagColors.of(Tag("x", category = "made-up")).background)
    }

    @Test
    fun `a dictionary's unreadable or missing text colour is replaced`() {
        // Orange with black text: kept.
        assertEquals(Color.Black, TagColors.dictionary(Tag.Style(0xFFFFA500.toInt(), 0xFF000000.toInt())).text)
        // Yellow with white text can't be read: black instead. No text colour: the better of the two.
        assertEquals(Color.Black, TagColors.dictionary(Tag.Style(0xFFFFFF00.toInt(), 0xFFFFFFFF.toInt())).text)
        assertEquals(Color.White, TagColors.dictionary(Tag.Style(0xFF800080.toInt())).text)
    }
}
