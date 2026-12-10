package io.github.louscmh.senrigan.core.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JapaneseTextTest {
    @Test
    fun `kana conversion`() {
        assertEquals("テレビ", JapaneseText.hiraganaToKatakana("てれび"))
        assertEquals("たべる", JapaneseText.katakanaToHiragana("タベル"))
        assertEquals("らーめん", JapaneseText.katakanaToHiragana("ラーメン")) // ー is kept
    }

    @Test
    fun `half-width katakana with voicing marks`() {
        assertEquals("テレビ", JapaneseText.halfWidthKatakanaToFullWidth("ﾃﾚﾋﾞ"))
        assertEquals("パン", JapaneseText.halfWidthKatakanaToFullWidth("ﾊﾟﾝ"))
        assertEquals("ヴ", JapaneseText.halfWidthKatakanaToFullWidth("ｳﾞ"))
    }

    @Test
    fun `width and combining normalisation`() {
        assertEquals("ABC123", JapaneseText.fullWidthAlphanumericToAscii("ＡＢＣ１２３"))
        assertEquals("ＣＤ", JapaneseText.asciiAlphanumericToFullWidth("CD"))
        assertEquals("が", JapaneseText.normalizeCombining("が"))
    }

    @Test
    fun `emphatic sequences`() {
        assertEquals("すっごーい", JapaneseText.collapseEmphatic("すっっごーーい", full = false))
        assertEquals("すごい", JapaneseText.collapseEmphatic("すっっごーーい", full = true))
        assertEquals("っす", JapaneseText.collapseEmphatic("っす", full = true)) // leading run kept
    }

    @Test
    fun `variants record the processors that changed the text`() {
        val v = TextVariants.generate("てれび")
        assertEquals(listOf(emptyList<String>()), v["てれび"])
        assertEquals(listOf(listOf("convertHiraganaToKatakana")), v["テレビ"])
        assertTrue(v.size <= 4)
    }
}
