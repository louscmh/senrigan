package io.github.louscmh.senrigan.core.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Cases checked against Yomitan's distributeFurigana / furiganaPlain behaviour. */
class FuriganaTest {
    @Test
    fun `readings go to the kanji runs, kana stays bare`() {
        assertEquals("誰[だれ]も", Furigana.brackets("誰も", "だれも"))
        assertEquals("引[ひ]き 出[だ]し", Furigana.brackets("引き出し", "ひきだし"))
        assertEquals("お 母[かあ]さん", Furigana.brackets("お母さん", "おかあさん"))
        assertEquals("行[い]く", Furigana.brackets("行く", "いく"))
        // A compound is one run: nothing here knows single kanji readings.
        assertEquals("野球[やきゅう]", Furigana.brackets("野球", "やきゅう"))
        assertEquals("顔黒[がんぐろ]", Furigana.brackets("顔黒", "がんぐろ"))
    }

    @Test
    fun `kana words and script differences`() {
        assertEquals("ひらがな", Furigana.brackets("ひらがな", "ひらがな"))
        // Katakana over a hiragana reading: Yomitan marks the reading.
        assertEquals("イマイチ[いまいち]", Furigana.brackets("イマイチ", "いまいち"))
        // ー counts as the previous vowel when matching kana runs.
        assertEquals(listOf(Furigana.Segment("珈琲", "コーヒー")), Furigana.distribute("珈琲", "コーヒー"))
    }

    @Test
    fun `impossible or ambiguous splits give the whole reading to the whole term`() {
        assertEquals("日[ひ]の 出[で]", Furigana.brackets("日の出", "ひので"))
        // The kana run の isn't in the reading.
        assertEquals("日の出[ひいで]", Furigana.brackets("日の出", "ひいで"))
        // Two kanji runs around a kana that appears twice in the reading: ambiguous.
        assertEquals(listOf(Furigana.Segment("木と木", "きときときと")), Furigana.distribute("木と木", "きときときと"))
    }
}
