package io.github.louscmh.senrigan.ocr.tap

import io.github.louscmh.senrigan.ocr.Fixtures
import io.github.louscmh.senrigan.ocr.Spec
import io.github.louscmh.senrigan.ocr.TapCase
import io.github.louscmh.senrigan.ocr.makeDoc
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import kotlin.math.hypot

/** Port of prototype/tests/test_tap.py. */
class TapMapperTest {
    companion object {
        @JvmStatic
        fun taps() = TapCase.all()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("taps")
    fun `fixture taps`(tap: TapCase) {
        val doc = Fixtures.ocr(tap.fixture)
        val runs = TapMapper.runs(doc)
        val hit = TapMapper.hitTest(doc, tap.x, tap.y, runs)
        if (!tap.expectHit) {
            assertNull(hit, tap.note)
            return
        }
        assertNotNull(hit, tap.note)
        val ref = hit!!.ref
        assertEquals(tap.expectString("char"), doc.line(ref.block, ref.line).chars[ref.char].text, tap.note)
        tap.expectString("sentence")?.let { assertEquals(it, TapMapper.sentenceAt(runs[hit.run], hit.offset).text, tap.note) }
    }

    // --- hit test --------------------------------------------------------------------------

    private val line = Spec("今日はいい天気", 100.0, 100.0, 40.0) // box x 100..380, y 100..140

    private fun hit(vararg specs: Spec, x: Double, y: Double) = makeDoc(*specs).let { TapMapper.hitTest(it, x, y) }

    @Test
    fun `tap inside line picks character under finger`() {
        assertEquals(0, hit(line, x = 105.0, y = 120.0)!!.ref.char)
        assertEquals(5, hit(line, x = 100.0 + 40 * 5 + 20, y = 120.0)!!.ref.char) // 天
        assertEquals(6, hit(line, x = 379.0, y = 139.0)!!.ref.char)
    }

    @Test
    fun `nearby tap falls back to nearest character within one line height`() {
        val above = hit(line, x = 150.0, y = 100.0 - 39)!!
        assertEquals(1, above.ref.char)
        assertEquals(39.0, above.distance, 1e-9)
        assertEquals(6, hit(line, x = 380.0 + 39, y = 120.0)!!.ref.char)
    }

    @Test
    fun `tap beyond one line height is no hit`() {
        assertNull(hit(line, x = 150.0, y = 100.0 - 41))      // above
        assertNull(hit(line, x = 150.0, y = 140.0 + 41))      // below
        assertNull(hit(line, x = 380.0 + 41, y = 120.0))      // right of the end
        assertNull(hit(line, x = 100.0 - 41, y = 120.0))      // left of the start
        assertNull(hit(line, x = 380.0 + 30, y = 140.0 + 30)) // diagonal: hypot(30, 30) ≈ 42 > 40
        assertNull(hit(line, x = 900.0, y = 900.0))
    }

    @Test
    fun `threshold scales with line thickness`() {
        val small = Spec("小さい", 100.0, 100.0, 10.0)
        assertNotNull(hit(small, x = 110.0, y = 100.0 - 9))
        assertNull(hit(small, x = 110.0, y = 100.0 - 11))
    }

    @Test
    fun `nearest line wins and furigana is never a target`() {
        val doc = makeDoc(
            Spec("がっこう", 105.0, 82.0, 15.0),
            Spec("学校です", 100.0, 100.0, 40.0),
            Spec("次の行", 100.0, 160.0, 40.0),
        )
        val onRuby = TapMapper.hitTest(doc, 120.0, 88.0)!!
        assertEquals("学校です", doc.line(onRuby.ref.block, onRuby.ref.line).text)
        assertEquals(0, onRuby.ref.char)
        val between = TapMapper.hitTest(doc, 120.0, 152.0)!!
        assertEquals("次の行", doc.line(between.ref.block, between.ref.line).text)
    }

    @Test
    fun `rotated line`() {
        val doc = makeDoc(line.copy(angle = 30.0))
        val box = doc.line(0, 0).box
        for (k in 0 until 7) {
            val (x, y) = box.fromLocal(-box.w / 2 + 40 * k + 20, 0.0)
            assertEquals(k, TapMapper.hitTest(doc, x, y)!!.ref.char)
        }
        // A point 41 px off the rotated line (perpendicular) is outside the threshold.
        val (x, y) = box.fromLocal(0.0, -20.0 - 41)
        assertNull(TapMapper.hitTest(doc, x, y))
        assertEquals(41.0, box.distance(x, y), 1e-6)
    }

    @Test
    fun `vertical line maps along y`() {
        val col = Spec("縦書きです", 500.0, 100.0, 40.0, vertical = true)
        assertEquals(3, hit(col, x = 520.0, y = 100.0 + 40 * 3 + 5)!!.ref.char)
        assertNotNull(hit(col, x = 520.0 + 40, y = 105.0))  // 20 px right of the column
        assertNull(hit(col, x = 520.0 + 70, y = 105.0))     // 50 px right: beyond one column width
    }

    @Test
    fun `ignored lines are never tap targets or sentences`() {
        val doc = makeDoc(
            Spec("M", 100.0, 100.0, 40.0),          // misread icon
            Spec("台詞です。", 100.0, 200.0, 40.0),
        )
        assertNull(TapMapper.hitTest(doc, 120.0, 120.0))
        val between = TapMapper.hitTest(doc, 120.0, 160.0)!!
        assertEquals("台詞です。", doc.line(between.ref.block, between.ref.line).text)
        assertEquals(listOf("台詞です。"), TapMapper.runs(doc).map { it.text })
    }

    @Test
    fun `ignored line inside a block does not break the run`() {
        val doc = makeDoc(
            Spec("続きは", 100.0, 100.0, 40.0, block = 0),
            Spec("A", 600.0, 100.0, 40.0, block = 0),
            Spec("次の行。", 100.0, 150.0, 40.0, block = 0),
        )
        assertEquals(listOf("続きは次の行。"), TapMapper.runs(doc).map { it.text })
    }

    // --- runs ------------------------------------------------------------------------------

    @Test
    fun `wrapped lines in a block form one run`() {
        val doc = makeDoc(
            Spec("長い文が次の", 100.0, 100.0, 40.0, block = 0),
            Spec("行に続く。", 100.0, 150.0, 40.0, block = 0),
        )
        assertEquals(listOf("長い文が次の行に続く。"), TapMapper.runs(doc).map { it.text })
    }

    @Test
    fun `runs continue across adjacent blocks only when text continues`() {
        val doc = makeDoc(
            Spec("続きは", 600.0, 100.0, 40.0, vertical = true),
            Spec("次の列", 540.0, 100.0, 40.0, vertical = true),
            Spec("終わり。", 480.0, 100.0, 40.0, vertical = true),
            Spec("新しい", 420.0, 100.0, 40.0, vertical = true),
        )
        assertEquals(listOf("続きは次の列終わり。", "新しい"), TapMapper.runs(doc).map { it.text })
    }

    @Test
    fun `runs do not merge different text sizes or distant blocks`() {
        val doc = makeDoc(
            Spec("名前", 100.0, 60.0, 24.0),          // speaker name, smaller
            Spec("台詞が始まる", 100.0, 100.0, 40.0),
            Spec("遠くの文", 100.0, 400.0, 40.0),     // same size, far below
        )
        assertEquals(listOf("名前", "台詞が始まる", "遠くの文"), TapMapper.runs(doc).map { it.text })
    }

    // --- sentences -------------------------------------------------------------------------

    private fun sentence(text: String, offset: Int) =
        TapMapper.sentenceAt(Run(text.map { CharRef(0, 0, 0) }, text.map { it.toString() }), offset).text

    @Test
    fun `sentence split keeps terminators and closers`() {
        val text = "「行くぞ！」彼は言った。本当に？うん!!最後"
        assertEquals("「行くぞ！」", sentence(text, 1))
        assertEquals("彼は言った。", sentence(text, 7))
        assertEquals("本当に？", sentence(text, 13))
        assertEquals("うん!!", sentence(text, 17))
        assertEquals("最後", sentence(text, text.length - 1))
    }

    @Test
    fun `sentence split on half-width marks`() {
        val text = "本当?うそ!え?!「まさか!」次"
        assertEquals("本当?", sentence(text, 0))
        assertEquals("うそ!", sentence(text, 3))
        assertEquals("え?!", sentence(text, 6))
        assertEquals("「まさか!」", sentence(text, 10))
        assertEquals("次", sentence(text, text.length - 1))
    }

    @Test
    fun `sentence offsets`() {
        val text = "一。二三。"
        val s = TapMapper.sentenceAt(Run(text.map { CharRef(0, 0, 0) }, text.map { it.toString() }), 3)
        assertEquals(Sentence("二三。", 2, 5), s)
    }

    @Test
    fun `offsets are code points`() {
        // 𠮟 is one character but two UTF-16 units.
        val doc = makeDoc(Spec("𠮟る。次", 100.0, 100.0, 40.0))
        val hit = TapMapper.hitTest(doc, 100.0 + 40 * 3 + 20, 120.0)!!
        assertEquals(3, hit.offset)
        assertEquals("次", TapMapper.sentenceAt(TapMapper.runs(doc)[0], hit.offset).text)
        assertEquals(hypot(0.0, 0.0), hit.distance)
    }
}
