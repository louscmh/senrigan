package io.github.louscmh.senrigan.ocr.lens

import io.github.louscmh.senrigan.ocr.Box
import io.github.louscmh.senrigan.ocr.Fixtures
import io.github.louscmh.senrigan.ocr.LensSpec
import io.github.louscmh.senrigan.ocr.OcrChar
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.Orientation
import io.github.louscmh.senrigan.ocr.Spec
import io.github.louscmh.senrigan.ocr.TextRules
import io.github.louscmh.senrigan.ocr.allLines
import io.github.louscmh.senrigan.ocr.jsonDiff
import io.github.louscmh.senrigan.ocr.lensLayout
import io.github.louscmh.senrigan.ocr.makeDoc
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource

/** Port of prototype/tests/test_ocr.py. */
class LensNormalizerTest {
    companion object {
        @JvmStatic
        fun fixtures() = Fixtures.names

        fun normalize(name: String): OcrDocument = LensNormalizer.normalize(LensLayout.fromLensJson(Fixtures.json(name, "lens.json")))
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    fun `matches the committed ocr json`(name: String) {
        // ocr.json was written by the Python prototype; box coordinates may differ in the last
        // rounded decimal between the two implementations.
        val diff = jsonDiff(Fixtures.json(name, "ocr.json"), Json.parseToJsonElement(normalize(name).toJson()), tolerance = 0.01)
        assertTrue(diff.isEmpty(), diff.take(10).joinToString("\n"))
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    fun `structure invariants`(name: String) {
        val doc = normalize(name)
        assertEquals(2, doc.version)
        assertEquals("lens", doc.source)
        for (block in doc.blocks) for (line in block.lines) {
            assertEquals(block.orientation, line.orientation)
            assertEquals(line.text, line.chars.joinToString("") { it.text })
            for (c in line.chars) {
                assertTrue(c.estimated)
                // Character centers sit inside (or within a pixel or two of) their line box.
                assertTrue(line.box.distance(c.box.cx, c.box.cy) < 3, "$c in ${line.text}")
            }
        }
    }

    @Test
    fun `horizontal fixture details`() {
        val doc = normalize("synthetic-horizontal")
        val lines = doc.allLines().associate { it.text to it.furigana }
        assertEquals(true, lines["がっこう"])
        assertEquals(true, lines["ざんねん"])
        assertEquals(false, lines["昨日、学校に行っちゃったんだけど、"])
        val main = doc.allLines().first { it.text.startsWith("昨日") }
        val xs = main.chars.map { it.box.cx }
        assertEquals(xs.sorted(), xs)
    }

    @Test
    fun `vertical fixture details`() {
        val doc = normalize("synthetic-vertical")
        assertEquals(listOf(Orientation.VERTICAL, Orientation.VERTICAL), doc.blocks.map { it.orientation })
        val col = doc.blocks[0].lines[0]
        val ys = col.chars.map { it.box.cy }
        assertEquals(ys.sorted(), ys)
        assertTrue(col.box.h > 5 * col.box.w)
    }

    @Test
    fun `char weights`() {
        assertEquals(1.0, TextRules.charWeight('あ'.code))
        assertEquals(0.5, TextRules.charWeight('A'.code))
        assertEquals(0.5, TextRules.charWeight('ｱ'.code))
    }

    // --- punctuation -----------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
        本当に残念だ!   | 本当に残念だ！
        うん!!          | うん！！
        え?!本当        | え？！本当
        何?             | 何？
        (笑)            | （笑）
        !?どうして      | ！？どうして
        ｶﾀｶﾅ｡｢ｶｷ｣       | ｶﾀｶﾅ。「ｶｷ」
        Wi-Fi?          | Wi-Fi?
        'OK! いいよ'    | 'OK! いいよ'
        HP:100          | HP:100
        ！？            | ！？""",
    )
    fun `half-width punctuation next to Japanese becomes full-width`(raw: String, expected: String) {
        val out = TextRules.normalizePunctuation(raw)
        assertEquals(expected, out)
        assertEquals(raw.codePointCount(0, raw.length), out.codePointCount(0, out.length))
    }

    @Test
    fun `lens punctuation is normalized in ocr json`() {
        val doc = normalize("synthetic-horizontal")
        val line = doc.allLines().first { it.text.startsWith("誰も") }
        assertTrue(line.text.endsWith("本当に残念だ！") && "!" !in line.text)
        assertTrue(doc.blocks.any { it.text.endsWith("残念だ！") })
        assertEquals("！", line.chars.last().text)
    }

    // --- furigana --------------------------------------------------------------------------

    @Test
    fun `furigana detection rules`() {
        val doc = makeDoc(
            Spec("がっこう", 110.0, 70.0, 12.0),   // ruby above 学校
            Spec("学校に行く", 100.0, 90.0, 30.0),
            Spec("ここ", 100.0, 200.0, 12.0),      // small but not over any line
            Spec("テスト", 100.0, 125.0, 12.0),    // small, kana, BELOW the line
            Spec("漢字", 400.0, 70.0, 12.0),       // not kana
            Spec("ほんとう", 400.0, 90.0, 25.0),   // kana but too thick
        )
        assertEquals(
            mapOf("がっこう" to true, "学校に行く" to false, "ここ" to false, "テスト" to false, "漢字" to false, "ほんとう" to false),
            doc.allLines().associate { it.text to it.furigana },
        )
    }

    @Test
    fun `vertical furigana sits to the right`() {
        val doc = makeDoc(
            Spec("学校", 500.0, 100.0, 40.0, vertical = true),
            Spec("がっこう", 542.0, 100.0, 16.0, vertical = true), // right: ruby
            Spec("ここ", 440.0, 100.0, 16.0, vertical = true),     // left: not ruby
        )
        assertEquals(mapOf("学校" to false, "がっこう" to true, "ここ" to false), doc.allLines().associate { it.text to it.furigana })
    }

    // --- ellipsis --------------------------------------------------------------------------

    private fun dots(text: String, x0: Double = 100.0, size: Double = 10.0) = text.codePoints().toArray().mapIndexed { k, cp ->
        val c = String(Character.toChars(cp))
        OcrChar(c, Box(x0 + size * k + size / 2, 50.0, size, if (c == "・") 4.0 else 20.0), estimated = true)
    }

    @Test
    fun `each three dots become one ellipsis with the union box`() {
        val out = TextRules.mergeEllipsis(dots("い・・・・・・お"))
        assertEquals("い……お", out.joinToString("") { it.text })
        assertEquals(Box(125.0, 50.0, 30.0, 4.0), out[1].box)   // dots 1-3 span x 110..140
        assertEquals(155.0, out[2].box.cx)
    }

    @Test
    fun `ellipsis leftover dots and single dots stay`() {
        assertEquals("…・", TextRules.mergeEllipsis(dots("・・・・")).joinToString("") { it.text })
        assertEquals("ア・イ・・", TextRules.mergeEllipsis(dots("ア・イ・・")).joinToString("") { it.text })
    }

    @Test
    fun `half-width dots from Lens become an ellipsis`() {
        // Lens read a game's …… as one word of six half-width dots between two words.
        val doc = LensNormalizer.normalize(lensLayout(LensSpec(listOf("後回し", "だ", "･･････", "とにかく", "行こう"), 100.0, 500.0, 40.0)))
        val line = doc.allLines().single()
        assertTrue("だ……とにかく" in line.text && "･" !in line.text && "・" !in line.text, line.text)
    }

    @Test
    fun `real fixture ellipsis`() {
        assumeTrue(Fixtures.has("game_screenshot_1"), "private fixture")
        val line = normalize("game_screenshot_1").allLines().first { "……" in it.text }
        assertTrue("･" !in line.text && "・" !in line.text, line.text)
    }

    // --- ignored lines ---------------------------------------------------------------------

    @Test
    fun `lines without kana or kanji are ignored`() {
        val doc = makeDoc(
            Spec("B", 10.0, 10.0, 20.0),
            Spec("احا", 100.0, 10.0, 20.0),
            Spec("UID:123456789", 200.0, 10.0, 10.0),
            Spec("！？…", 400.0, 10.0, 20.0),
            Spec("ＳＫＩＰ", 500.0, 10.0, 20.0),
            Spec("Space 次へ", 100.0, 200.0, 20.0),
            Spec("ﾃｽﾄ", 100.0, 300.0, 20.0),
        )
        assertEquals(
            mapOf("B" to true, "احا" to true, "UID:123456789" to true, "！？…" to true, "ＳＫＩＰ" to true,
                "Space 次へ" to false, "ﾃｽﾄ" to false),
            doc.allLines().associate { it.text to it.ignored },
        )
        assertEquals(listOf("", "", "", "", "", "Space 次へ", "ﾃｽﾄ"), doc.blocks.map { it.text })
    }

    @Test
    fun `icons Lens reads as letters are ignored, Japanese lines kept`() {
        // As Lens reports them: a vertical paragraph turned a quarter turn, a slightly turned one.
        val doc = LensNormalizer.normalize(lensLayout(
            LensSpec(listOf("B"), 1070.0, 40.0, 20.0, rotation = -1.5709, vertical = true),
            LensSpec(listOf("Q"), 1160.0, 40.0, 20.0, rotation = -1.3697),
            LensSpec(listOf("ミナト"), 80.0, 450.0, 30.0),
            LensSpec(listOf("港", "の", "倉庫", "へ", "行こう"), 90.0, 515.0, 40.0),
        ))
        val ignored = doc.allLines().associate { it.text.trim() to it.ignored }
        assertEquals(mapOf("B" to true, "Q" to true, "ミナト" to false, "港の倉庫へ行こう" to false), ignored)
    }

    @Test
    fun `real fixtures ignore misread icons and keep Japanese lines`() {
        assumeTrue(Fixtures.has("game_screenshot_1") && Fixtures.has("game_screenshot_3"), "private fixtures")
        for ((name, junk) in listOf("game_screenshot_1" to "B", "game_screenshot_3" to "Q")) {
            val lines = normalize(name).allLines()
            assertTrue(lines.any { it.ignored && it.text.trim() == junk }, "$name: $junk")
            assertFalse(lines.any { it.ignored && it.text.codePoints().anyMatch(TextRules::isKana) })
        }
    }
}
