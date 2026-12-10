package io.github.louscmh.senrigan.ocr.tap

import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.lookup.LookupResult
import io.github.louscmh.senrigan.core.lookup.TermGroup
import io.github.louscmh.senrigan.core.lookup.TermLookup
import io.github.louscmh.senrigan.ocr.Fixtures
import io.github.louscmh.senrigan.ocr.Spec
import io.github.louscmh.senrigan.ocr.TapCase
import io.github.louscmh.senrigan.ocr.makeDoc
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.io.File

/** Port of prototype/tests/test_lookup.py. Real-dictionary tests skip without the database. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TapResolverTest {
    /** Longest match against a fixed word list; frequency rank = position in the list. */
    class FakeLookup(private val words: List<String>) : TextLookup {
        val calls = mutableListOf<Int>()

        override fun lookup(text: String, utf16Index: Int): LookupResult {
            calls += utf16Index
            val hits = words.filter { text.startsWith(it, utf16Index) }
            if (hits.isEmpty()) return LookupResult(utf16Index, 0, emptyList())
            val n = hits.maxOf { it.length }
            val groups = hits.filter { it.length == n }.map { w ->
                TermGroup(term = w, reading = "", sourceText = w, inflectionChains = emptyList(),
                    textProcessorChains = emptyList(), frequency = (words.indexOf(w) + 1).toDouble(), dictionaries = emptyList())
            }
            return LookupResult(utf16Index, n, groups)
        }
    }

    private fun run(text: String) = TapMapper.runs(makeDoc(Spec(text, 100.0, 100.0, 40.0))).single()

    private fun best(words: List<String>, text: String, offset: Int) =
        TapResolver.bestLookup(FakeLookup(words), run(text), offset).let { it.start to it.result.groups.firstOrNull()?.term }

    @Test
    fun `backtrack prefers longer match covering the tap`() {
        assertEquals(0 to "ユウキ", best(listOf("ウキ", "ユウキ"), "ユウキ", 1))
    }

    @Test
    fun `backtrack drops matches that end before the tap`() {
        assertEquals(2 to "に", best(listOf("学校", "に"), "学校に", 2)) // 学校 is longer but doesn't cover に
    }

    @Test
    fun `backtrack tries at most four characters back`() {
        val lk = FakeLookup(listOf("あいうえおか", "か"))
        val c = TapResolver.bestLookup(lk, run("あいうえおか"), 5)
        assertEquals(5 to "か", c.start to c.result.groups.first().term)
        assertEquals(listOf(1, 2, 3, 4, 5), lk.calls.sorted())
    }

    @Test
    fun `backtrack ties broken by frequency rank then nearest start`() {
        assertEquals(1 to "いう", best(listOf("いう", "あい"), "あいう", 1)) // いう has the better rank
        assertEquals(0 to "あい", best(listOf("あい", "いう"), "あいう", 1))
    }

    @Test
    fun `backtrack without any covering match returns the plain lookup`() {
        val c = TapResolver.bestLookup(FakeLookup(listOf("学校")), run("学校に"), 2)
        assertEquals(2, c.start)
        assertEquals(0, c.length)
        assertEquals(emptyList<TermGroup>(), c.result.groups)
    }

    @Test
    fun `resolve highlights from the match start`() {
        val doc = makeDoc(Spec("ユウキ", 100.0, 100.0, 40.0))
        val r = TapResolver.resolve(doc, 160.0, 120.0, FakeLookup(listOf("ウキ", "ユウキ")))!! // middle of ウ
        assertEquals("ウ", r.char)
        assertEquals(0, r.matchStart)
        assertEquals("ユウキ", r.matchedText)
    }

    @Test
    fun `utf16 conversion handles surrogate pairs`() {
        val r = run("𠮟る事")              // 𠮟 is outside the BMP: 2 UTF-16 units
        assertEquals(0, TapResolver.utf16Index(r, 0))
        assertEquals(2, TapResolver.utf16Index(r, 1))
        assertEquals(4, TapResolver.utf16Index(r, 3))
        assertEquals(2, TapResolver.codePoints(r, 0, 3)) // 𠮟る
        assertEquals(2, TapResolver.codePoints(r, 2, 2)) // る事
    }

    @Test
    fun `match spanning a line wrap with a fake dictionary`() {
        val doc = makeDoc(Spec("今日は勉", 100.0, 100.0, 40.0, block = 0), Spec("強する。", 100.0, 150.0, 40.0, block = 0))
        val r = TapResolver.resolve(doc, 100.0 + 40 * 3 + 20, 120.0, FakeLookup(listOf("勉強")))!!
        assertEquals("勉強", r.matchedText)
        assertEquals(setOf(0, 1), r.matched.map { it.line }.toSet())
    }

    // --- cross-script matches, alternatives, hand-selected spans (v0.1.1) ---------------------

    /**
     * Every listed source text that the input starts with, ranked like TermLookup: matches as
     * written first, then longest. `"シマだ" to "島田"` is a cross-script match (source → term);
     * a plain string matches as written.
     */
    class ScriptLookup(vararg entries: Any) : TextLookup {
        private val entries = entries.map { if (it is Pair<*, *>) Triple(it.first as String, it.second as String, true) else Triple(it as String, it, false) }

        override fun lookup(text: String, utf16Index: Int): LookupResult {
            val groups = entries.filter { text.startsWith(it.first, utf16Index) }
                .sortedWith(compareBy({ it.third }, { -it.first.length }))
                .map { (source, term, cross) ->
                    TermGroup(term = term, reading = "", sourceText = source, inflectionChains = emptyList(),
                        textProcessorChains = emptyList(), frequency = null, dictionaries = emptyList(), crossScript = cross)
                }
            return LookupResult(utf16Index, groups.firstOrNull()?.sourceText?.length ?: 0, groups)
        }
    }

    private val turf = ScriptLookup("シマ", "シマだ" to "島田", "だ", "マ")
    private val pal = ScriptLookup("さっき", "さっきダチ" to "殺気立つ", "ダチ", "つい", "に", "チ")

    private fun tap(lookup: TextLookup, text: String, offset: Int): TapResult =
        TapResolver.resolve(makeDoc(Spec(text, 100.0, 100.0, 40.0)), 100.0 + 40 * offset + 20, 120.0, lookup)!!

    @Test
    fun `シマだ - tapping シ or マ gives シマ, tapping だ gives だ`() {
        for (offset in 0..1) {
            val r = tap(turf, "シマだ。", offset)
            assertEquals("シマ", r.term, "offset $offset")
            assertEquals("シマ", r.matchedText)
        }
        assertEquals("だ", tap(turf, "シマだ。", 2).term)
    }

    @Test
    fun `さっきダチ - tapping ダ or チ gives ダチ, tapping さ gives さっき`() {
        val text = "ついさっきダチになった"
        for (offset in 5..6) {
            val r = tap(pal, text, offset)
            assertEquals("ダチ", r.term, "offset $offset")
            assertEquals(5, r.matchStart)
        }
        for (offset in 2..4) assertEquals("さっき", tap(pal, text, offset).term, "offset $offset")
    }

    @Test
    fun `a cross-script match wins when it is the only one covering the tap`() {
        val r = tap(ScriptLookup("さっきダチ" to "殺気立つ"), "さっきダチ", 3)
        assertEquals("殺気立つ", r.term)
        assertEquals("さっきダチ", r.matchedText)
    }

    @Test
    fun `alternatives are every covering match, in reading order`() {
        fun TapResult.spans() = alternatives.map { "${it.start}:${run.slice(it.start, it.start + it.length)}→${it.term}" }
        assertEquals(listOf("0:シマ→シマ", "0:シマだ→島田", "1:マ→マ"), tap(turf, "シマだ。", 1).spans())
        assertEquals(listOf("0:シマだ→島田", "2:だ→だ"), tap(turf, "シマだ。", 2).spans())
        assertEquals(listOf("2:さっきダチ→殺気立つ", "5:ダチ→ダチ", "6:チ→チ"), tap(pal, "ついさっきダチになった", 6).spans())
        assertEquals(emptyList<String>(), tap(turf, "あシマだ。", 0).spans())
    }

    @Test
    fun `short cross-script matches are not offered as alternatives`() {
        // のシ → ノシ and きダチ → 木太刀 only exist through kana conversion and aren't the longest match.
        val lookup = ScriptLookup("シマ", "シマだ" to "島田", "のシ" to "ノシ", "ダチ", "さっきダチ" to "殺気立つ", "きダチ" to "木太刀")
        assertEquals(listOf("シマ", "島田"), tap(lookup, "のシマだ。", 1).alternatives.map { it.term })
        assertEquals(listOf("殺気立つ", "ダチ"), tap(lookup, "さっきダチ", 4).alternatives.map { it.term })
        // With nothing else to show, the longest cross-script match is still the result.
        assertEquals("ノシ", tap(ScriptLookup("のシ" to "ノシ"), "のシ", 1).term)
    }

    @Test
    fun `selecting an alternative switches the match and keeps the tap`() {
        val r = tap(turf, "シマだ。", 0)
        val other = r.select(r.alternatives.single { it.term == "島田" })
        assertEquals("島田", other.term)
        assertEquals("シマだ", other.matchedText)
        assertEquals(r.hit, other.hit)
        assertEquals(r.alternatives, other.alternatives)
        assertEquals(listOf("島田"), other.groups.map { it.term }) // only that span's groups
    }

    @Test
    fun `a hand-selected span is looked up as exactly that text`() {
        val doc = makeDoc(Spec("ついさっきダチになった", 100.0, 100.0, 40.0))
        val runs = TapMapper.runs(doc)
        fun hit(offset: Int) = TapMapper.hitTest(doc, 100.0 + 40 * offset + 20, 120.0, runs)!!
        val r = TapResolver.resolveSpan(doc, hit(2), hit(6), pal, runs)!!
        assertEquals("殺気立つ", r.term)
        assertEquals("さっきダチ", r.matchedText)
        assertEquals(true, r.manual)
        // Dragging backwards is the same span.
        assertEquals("さっきダチ", TapResolver.resolveSpan(doc, hit(6), hit(2), pal, runs)!!.matchedText)
        // No entry for the span: it's still what's selected (for "Mine anyway"), without groups.
        val none = TapResolver.resolveSpan(doc, hit(3), hit(5), pal, runs)!!
        assertEquals("っきダ", none.matchedText)
        assertEquals(emptyList<TermGroup>(), none.groups)
        // One character.
        assertEquals("に", TapResolver.resolveSpan(doc, hit(7), hit(7), pal, runs)!!.term)
    }

    @Test
    fun `a span across two runs is no selection`() {
        val doc = makeDoc(Spec("シマだ。", 100.0, 100.0, 40.0), Spec("ダチ", 100.0, 600.0, 40.0))
        val runs = TapMapper.runs(doc)
        val a = TapMapper.hitTest(doc, 120.0, 120.0, runs)!!
        val b = TapMapper.hitTest(doc, 120.0, 620.0, runs)!!
        assertEquals(null, TapResolver.resolveSpan(doc, a, b, turf, runs))
    }

    // --- real dictionaries -----------------------------------------------------------------

    @Test
    fun `real - シマだ and さっきダチ`() {
        val lookup = realLookup()
        val turfLine = "駅前の通りは昔から俺たちのシマだ。"
        assertEquals("シマ", tap(lookup, turfLine, 13).matchedText)
        assertEquals("シマ", tap(lookup, turfLine, 14).matchedText)
        val r = tap(lookup, turfLine, 13)
        assertEquals(true, r.alternatives.any { it.term == "島田" }, r.alternatives.map { it.term }.toString())
        val palLine = "あいつとはついさっきダチになったんだ。"
        for (offset in 10..11) {
            val p = tap(lookup, palLine, offset)
            assertEquals("ダチ", p.matchedText, "offset $offset: ${p.term}")
        }
        // In the fixture's line さっき follows つい, and ついさっき is an entry of its own: the longer
        // match as written wins (the look-back rule), with さっき as an alternative.
        val justNow = tap(lookup, palLine, 7)
        assertEquals("ついさっき", justNow.matchedText)
        assertEquals(true, justNow.alternatives.any { it.term == "さっき" }, justNow.alternatives.map { it.term }.toString())
        for (offset in 0..2) assertEquals("さっき", tap(lookup, "さっきダチになった", offset).matchedText, "offset $offset")
        assertEquals(true, tap(lookup, palLine, 10).alternatives.any { it.term == "殺気立つ" })
    }

    @Test
    fun `real - inflected and mixed-script words keep working`() {
        val lookup = realLookup()
        for (offset in 0..TapResolver.MAX_BACKTRACK) { // further in, the look-back no longer reaches 食
            val r = tap(lookup, "食べさせられなかったから", offset)
            assertEquals("食べる" to "食べさせられなかった", r.term to r.matchedText, "offset $offset")
        }
        for (offset in 0..TapResolver.MAX_BACKTRACK) {
            val r = tap(lookup, "行っちゃったよ", offset)
            assertEquals("行く" to "行っちゃった", r.term to r.matchedText, "offset $offset")
        }
        for (offset in 0..2) assertEquals("サボる", tap(lookup, "サボるな", offset).term, "offset $offset")
        assertEquals("食べる", lookup.lookupExact("食べさせられなかった").groups.first().term)
        assertEquals("島田", lookup.lookupExact("シマだ").groups.first().term)
    }

    private val db: JdbcSqlDriver? by lazy {
        File(System.getProperty("senrigan.dictsDb").orEmpty()).takeIf { it.isFile }?.let { JdbcSqlDriver.file(it) }
    }

    private val real: TextLookup? by lazy {
        db?.let { driver ->
            val store = SqlDictionaryStore(driver)
            val lookup = TermLookup(store)
            // Same as `senrigan-cli lookup --freq auto`: the first frequency-only dictionary.
            lookup.frequencyDictionaryId = store.dictionaries().firstOrNull { it.termCount == 0 && it.termMetaCount > 0 }?.id
            TextLookup.of(lookup)
        }
    }

    private fun realLookup(): TextLookup {
        assumeTrue(real != null, "no dictionary database at ${System.getProperty("senrigan.dictsDb")}")
        return real!!
    }

    @AfterAll
    fun close() {
        db?.close()
    }

    fun lookupTaps() = TapCase.all().filter { it.has("term") }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lookupTaps")
    fun `fixture tap lookups`(tap: TapCase) {
        val lookup = realLookup()
        val r = TapResolver.resolve(Fixtures.ocr(tap.fixture), tap.x, tap.y, lookup)!!
        assertEquals(tap.expectString("term"), r.term, "$tap: ${r.groups.take(3).map { it.term }}")
        tap.expectString("matched")?.let { assertEquals(it, r.matchedText, tap.toString()) }
    }

    @Test
    fun `middle of name tap finds the whole word`() {
        val lookup = realLookup()
        val r = TapResolver.resolve(makeDoc(Spec("ユウキ", 100.0, 100.0, 40.0)), 160.0, 120.0, lookup)!!
        assertEquals("ユウキ", r.matchedText)
        assertEquals("勇気", r.term)
    }

    @Test
    fun `real match spanning a line wrap`() {
        val lookup = realLookup()
        val doc = makeDoc(Spec("今日は勉", 100.0, 100.0, 40.0, block = 0), Spec("強する。", 100.0, 150.0, 40.0, block = 0))
        val r = TapResolver.resolve(doc, 100.0 + 40 * 3 + 20, 120.0, lookup)!!
        assertEquals("勉強", r.term)
        assertEquals(setOf(0, 1), r.matched.map { it.line }.toSet())
    }
}
