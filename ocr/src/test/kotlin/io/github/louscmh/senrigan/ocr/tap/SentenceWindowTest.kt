package io.github.louscmh.senrigan.ocr.tap

import io.github.louscmh.senrigan.ocr.codePointStrings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SentenceWindowTest {
    private val sentence = "細かい話は後回しだ……とにかく港の倉庫へ行こうじゃないか。".codePointStrings()

    private fun fitsIn(max: Int): (String) -> Boolean = { it.codePointCount(0, it.length) <= max }

    private fun match(word: String): Pair<Int, Int> {
        val start = sentence.joinToString("").indexOf(word) // all BMP: char index == code point index
        return start to start + word.length
    }

    @Test
    fun `the whole sentence when it fits`() {
        val (s, e) = match("行こう")
        val w = SentenceWindow.fit(sentence, s, e, fitsIn(100))
        assertEquals(sentence.joinToString(""), w.text)
        assertFalse(w.cutStart || w.cutEnd)
        assertEquals("行こう", w.text.substring(w.matchStart, w.matchEnd))
    }

    /** A word near the end of a long sentence: the first placeholder panel cut the end and hid it. */
    @Test
    fun `a word near the end stays visible, context taken from both sides`() {
        val (s, e) = match("行こう")
        val w = SentenceWindow.fit(sentence, s, e, fitsIn(16))
        assertTrue(w.text.codePointCount(0, w.text.length) <= 16, w.text)
        assertEquals("行こう", w.text.substring(w.matchStart, w.matchEnd))
        assertTrue(w.cutStart)
        assertTrue(w.text.startsWith("…"), w.text)
        // The end of the sentence is close: all of it fits, so no trailing ellipsis.
        assertEquals("…く港の倉庫へ行こうじゃないか。", w.text)
        assertFalse(w.cutEnd)
    }

    @Test
    fun `a word in the middle is centred, ellipsis on both sides`() {
        val (s, e) = match("とにかく")
        val w = SentenceWindow.fit(sentence, s, e, fitsIn(13))
        assertEquals("…しだ……とにかく港の倉…", w.text)
        assertTrue(w.cutStart && w.cutEnd)
        assertEquals("とにかく", w.text.substring(w.matchStart, w.matchEnd))
        assertTrue(w.text.codePointCount(0, w.text.length) <= 13)
    }

    @Test
    fun `a word at the start, and a match wider than the line`() {
        val start = SentenceWindow.fit(sentence, 0, 2, fitsIn(8))
        assertEquals("細かい話は後回…", start.text)
        assertFalse(start.cutStart)

        val (s, e) = match("後回し")
        val tooWide = SentenceWindow.fit(sentence, s, e, fitsIn(3))
        assertEquals("…後回し…", tooWide.text)
        assertEquals("後回し", tooWide.text.substring(tooWide.matchStart, tooWide.matchEnd))
    }

    @Test
    fun `empty match is the tapped character, empty sentence is empty`() {
        val w = SentenceWindow.fit(sentence, 5, 5, fitsIn(5))
        assertEquals("後", w.text.substring(w.matchStart, w.matchEnd))
        assertEquals("", SentenceWindow.fit(emptyList(), 0, 0, fitsIn(5)).text)
    }
}
