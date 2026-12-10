package io.github.louscmh.senrigan.core.lookup

import io.github.louscmh.senrigan.core.dict.DictionaryImporter
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.testing.Fixtures
import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TermLookupTest {
    @TempDir
    lateinit var tmp: File

    private val db = JdbcSqlDriver.inMemory()
    private val store = SqlDictionaryStore(db)
    private lateinit var jmdict: DictionaryInfo
    private lateinit var jitendex: DictionaryInfo
    private lateinit var lookup: TermLookup

    @BeforeEach
    fun setUp() {
        val importer = DictionaryImporter(store)
        jmdict = importer.import(Fixtures.zip(Fixtures.MINI_JMDICT, tmp))
        jitendex = importer.import(Fixtures.zip(Fixtures.MINI_JITENDEX, tmp))
        lookup = TermLookup(store)
    }

    @AfterEach
    fun close() = db.close()

    private fun LookupResult.top() = groups.first()
    private fun LookupResult.terms() = groups.map { "${it.term}【${it.reading}】" }

    @Test
    fun `groups definitions from both dictionaries under one term and reading`() {
        val r = lookup.lookup("食べる")
        val top = r.top()
        assertEquals("食べる" to "たべる", top.term to top.reading)
        assertEquals(listOf("Mini Jitendex", "Mini JMdict"), top.dictionaries.map { it.dictionaryTitle }) // Jitendex first by default
        val jmdictDefs = top.dictionaries.single { it.dictionaryTitle == "Mini JMdict" }.definitions.single()
        val jitendexDefs = top.dictionaries.single { it.dictionaryTitle == "Mini Jitendex" }.definitions.single()
        assertEquals("""["to eat"]""", jmdictDefs.glossaryJson)
        assertTrue(jitendexDefs.glossaryJson.contains("structured-content"))
        assertEquals(listOf("v1"), jmdictDefs.partsOfSpeech)
        assertEquals(listOf("v1", "vt"), jmdictDefs.definitionTags)
    }

    @Test
    fun `priority order changes the order of dictionaries within a group`() {
        store.setPriorityOrder(listOf(jmdict.id, jitendex.id))
        assertEquals(listOf("Mini JMdict", "Mini Jitendex"), lookup.lookup("食べる").top().dictionaries.map { it.dictionaryTitle })
    }

    @Test
    fun `disabled dictionary disappears from results`() {
        store.setEnabled(jitendex.id, false)
        assertEquals(listOf("Mini JMdict"), lookup.lookup("食べる").top().dictionaries.map { it.dictionaryTitle })
        store.setEnabled(jmdict.id, false)
        assertTrue(lookup.lookup("食べる").groups.isEmpty())
    }

    @Test
    fun `same term with different readings forms separate groups, ordered by dictionary priority`() {
        // Both from JMdict, but なま is also in Jitendex. Same dictionary index (0), same score:
        // falls through to term length / text, then definition count → なま (2 definitions) first.
        val r = lookup.lookup("生")
        assertEquals(listOf("生【なま】", "生【せい】"), r.terms())
    }

    @Test
    fun `frequency dictionary reorders ties`() {
        lookup.frequencyDictionaryId = jitendex.id // rank-based: せい=300 beats なま=1200
        val r = lookup.lookup("生")
        assertEquals(listOf("生【せい】", "生【なま】"), r.terms())
        assertEquals(300.0, r.groups[0].frequency)
        assertEquals(1200.0, r.groups[1].frequency)
    }

    @Test
    fun `longest match wins, shorter matches follow`() {
        val r = lookup.lookup("日本語の本を読む")
        assertEquals(3, r.matchLength)
        assertEquals(listOf("日本語【にほんご】", "日本【にほん】", "日【ひ】"), r.terms())
        assertEquals(listOf("Mini Jitendex", "Mini JMdict"), r.top().dictionaries.map { it.dictionaryTitle }) // Jitendex first by default
    }

    @Test
    fun `lookup starts at the given index`() {
        val text = "日本語の本を読む"
        val book = lookup.lookup(text, index = 4)
        assertEquals(4, book.start)
        assertEquals(1, book.matchLength)
        assertEquals("本", book.top().term)

        val read = lookup.lookup(text, index = 6)
        assertEquals("読む", read.top().term)
        assertEquals(2, read.matchLength)
    }

    @Test
    fun `deep deinflection - 食べさせられなかった`() {
        val r = lookup.lookup("食べさせられなかったから")
        assertEquals(10, r.matchLength)
        val top = r.top()
        assertEquals("食べる", top.term)
        assertEquals("食べさせられなかった", top.sourceText)
        assertEquals(listOf(listOf("causative", "potential or passive", "negative", "-た")), top.inflectionChains)
        assertEquals(2, top.dictionaries.size)
    }

    @Test
    fun `deep deinflection - 行っちゃった mid-sentence`() {
        val text = "昨日、行っちゃったよ"
        val r = lookup.lookup(text, index = 3)
        assertEquals("行っちゃった".length, r.matchLength)
        assertEquals("行く", r.top().term)
        assertEquals(listOf(listOf("-ちゃう", "-た")), r.top().inflectionChains)
        assertEquals(listOf("Mini Jitendex", "Mini JMdict"), r.top().dictionaries.map { it.dictionaryTitle }) // Jitendex first by default
        // 行って is also the te-form of 行う, so it's a genuine second match; 行く wins on score
        // (JMdict scores common words higher; everything before that in the ranking ties).
        assertEquals(listOf("行く【いく】", "行う【おこなう】"), r.terms())
    }

    @Test
    fun `progressive and polite forms`() {
        assertEquals("読む", lookup.lookup("読んでいた").top().term)
        assertEquals("いる", lookup.lookup("いました").top().term)
        // 勉強 is a noun with vs; 勉強しています → 勉強 (2 chars) since 勉強する isn't an entry.
        val r = lookup.lookup("勉強しています")
        assertEquals("勉強", r.top().term)
        assertEquals(2, r.matchLength)
    }

    @Test
    fun `part of speech blocks wrong deinflections`() {
        // 見せられる could be a godan passive of a hypothetical 見す; only the v1 reading of 見せる is valid.
        val r = lookup.lookup("見せられる")
        assertEquals("見せる", r.top().term)
        assertEquals(listOf(listOf("potential or passive")), r.top().inflectionChains)
    }

    @Test
    fun `uninflected match ranks above an inflected one of equal length`() {
        // "いる" is both the dictionary form of いる and (via deinflection) nothing longer.
        val r = lookup.lookup("いる")
        assertEquals("いる", r.top().term)
        assertEquals(listOf(emptyList<String>()), r.top().inflectionChains)
    }

    @Test
    fun `hiragana input finds katakana entries and vice versa`() {
        val tv = lookup.lookup("てれびを見る")
        assertEquals("テレビ", tv.top().term)
        assertEquals(3, tv.matchLength)
        assertEquals(listOf(listOf("convertHiraganaToKatakana")), tv.top().textProcessorChains)

        assertEquals("食べる", lookup.lookup("タベル").top().term)
    }

    @Test
    fun `half-width katakana`() {
        assertEquals("テレビ", lookup.lookup("ﾃﾚﾋﾞ").top().term)
    }

    @Test
    fun `punctuation and whitespace stop the scan`() {
        assertTrue(lookup.lookup("「本」", index = 0).groups.isEmpty())
        val r = lookup.lookup("「本」", index = 1)
        assertEquals("本", r.top().term)
        assertEquals(1, r.matchLength)
        assertTrue(lookup.lookup("本 本", index = 1).groups.isEmpty())
    }

    @Test
    fun `no match and out of range`() {
        assertEquals(0, lookup.lookup("ぬ").matchLength)
        assertTrue(lookup.lookup("本", index = 5).groups.isEmpty())
        assertNull(lookup.lookup("本").top().frequency)
    }

    // --- cross-script demotion (v0.1.1) -------------------------------------------------------

    @Test
    fun `katakana word before hiragana - シマだ gives シマ, not 島田`() {
        // シマだ → しまだ is a reading of 島田 (3 characters), but only through kana conversion
        // across the katakana/hiragana boundary.
        val r = lookup.lookup("昔から俺たちのシマだ。", index = 7)
        assertEquals("シマ", r.top().term)
        assertEquals("シマ", r.top().sourceText)
        assertEquals(2, r.matchLength)
        assertEquals(false, r.top().crossScript)
        // 島 (しま, one script after conversion) and する (シ read as し, its stem) are ordinary
        // matches; 島田 is still there, last.
        assertEquals(listOf("シマ【シマ】", "島【しま】", "する【する】", "島田【しまだ】"), r.terms())
        val shimada = r.groups.last()
        assertEquals("シマだ", shimada.sourceText)
        assertTrue(shimada.crossScript)
    }

    @Test
    fun `hiragana word before katakana - さっきダチ gives さっき, not 殺気立つ`() {
        val r = lookup.lookup("ついさっきダチになったんだ。", index = 2)
        assertEquals("さっき", r.top().term)
        assertEquals(3, r.matchLength)
        val seething = r.groups.single { it.term == "殺気立つ" }
        assertEquals("さっきダチ", seething.sourceText)
        assertTrue(seething.crossScript)
        assertEquals("ダチ", lookup.lookup("ついさっきダチになったんだ。", index = 5).top().term)
    }

    @Test
    fun `a cross-script match still wins when nothing else matches`() {
        val r = lookup.lookup("ッキダチ") // no entry starts with ッ as written
        assertTrue(r.groups.isEmpty())
        val only = lookup.lookup("サぼる") // サ and サぼ match nothing; さぼる is サボる
        assertEquals(listOf("サボる【さぼる】"), only.terms())
        assertTrue(only.top().crossScript)
        assertEquals(3, only.matchLength)
    }

    @Test
    fun `mixed-script words that match as written are not demoted`() {
        val r = lookup.lookup("サボるな")
        assertEquals("サボる", r.top().term)
        assertEquals(false, r.top().crossScript)
        val inflected = lookup.lookup("サボった")
        assertEquals("サボる", inflected.top().term)
        assertEquals(false, inflected.top().crossScript)
    }

    @Test
    fun `kana conversion within one script is not demoted`() {
        assertEquals(false, lookup.lookup("てれびを見る").top().crossScript)
        assertEquals(false, lookup.lookup("タベル").top().crossScript)
        assertEquals("サボる", lookup.lookup("さぼる").top().term)
        assertEquals("殺気立つ", lookup.lookup("サッキダチ").top().term) // all katakana: one script
        assertEquals("テレビ", lookup.lookup("てーれーび".replace("ー", "")).top().term)
    }

    @Test
    fun `exact lookup matches the whole text only`() {
        assertEquals(listOf("島田【しまだ】"), lookup.lookupExact("シマだ").terms()) // the user's own choice: no shorter match
        assertEquals("食べる", lookup.lookupExact("食べさせられなかった").top().term)
        assertEquals("行く", lookup.lookupExact("行っちゃった").top().term)
        assertTrue(lookup.lookupExact("食べさせられなかったから").groups.isEmpty()) // から isn't part of the word
        assertTrue(lookup.lookupExact("本。").groups.isEmpty())
        assertTrue(lookup.lookupExact("").groups.isEmpty())
    }
}
