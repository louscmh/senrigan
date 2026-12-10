package io.github.louscmh.senrigan.core.present

import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import io.github.louscmh.senrigan.core.dict.DictionaryImporter
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.dict.TagRecord
import io.github.louscmh.senrigan.core.glossary.Tag
import io.github.louscmh.senrigan.core.lookup.TermLookup
import io.github.louscmh.senrigan.core.testing.Fixtures
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EntryPresenterTest {
    @TempDir
    lateinit var tmp: File

    private val db = JdbcSqlDriver.inMemory()
    private val store = SqlDictionaryStore(db)
    private val importer = DictionaryImporter(store)

    @AfterEach
    fun close() = db.close()

    /** A Jitendex-titled dictionary with one term in the real Jitendex layout and its ★ tag. */
    private fun importJitendexStyle() {
        val glossary = javaClass.getResource("/glossary/jitendex-style.json")!!.readText()
        val row = """["歩く", "あるく", "★ priority form", "v5", 100, $glossary, 1, ""]"""
        val zip = File(tmp, "jitendex-style.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()) }
            put("index.json", """{"title": "Jitendex.org [test]", "revision": "1", "format": 3}""")
            put("term_bank_1.json", "[$row]")
            put("tag_bank_1.json", """[["★", "popular", 0, "high priority entry", 0], ["priority form", "frequent", 0, "", 0]]""")
            put("styles.css", """span[data-sc-content="part-of-speech-info"] { background-color: #565656; color: white; }""")
        }
        importer.import(zip)
    }

    @Test
    fun `tags carry their tag-bank category or the dictionary's own colours`() {
        importer.import(Fixtures.zip(Fixtures.MINI_JMDICT, tmp))
        importJitendexStyle()
        val presenter = EntryPresenter(store)
        // JMdict: definition tags, categories from the tag bank.
        val eat = presenter.present(TermLookup(store).lookup("食べる").groups.first()).dictionaries.single()
        assertEquals(listOf("partOfSpeech", "partOfSpeech"), eat.glossary.groups.single().tags.map { it.category })
        assertEquals(listOf(null, null), eat.glossary.groups.single().tags.map { it.style })
        // Jitendex: tags drawn in the definition, coloured by its styles.css where it has a rule.
        val walk = presenter.present(TermLookup(store).lookup("歩く").groups.first()).dictionaries.single()
        val pos = walk.glossary.groups[0].tags
        assertEquals(listOf("part-of-speech-info", "part-of-speech-info"), pos.map { it.content })
        assertEquals(Tag.Style(0xFF565656.toInt(), 0xFFFFFFFF.toInt()), pos[0].style)
        assertEquals(listOf(null, null), pos.map { it.category })
        val usage = walk.glossary.senses.flatMap { it.tags }.filter { it.content == "misc-info" }
        assertTrue(usage.isNotEmpty() && usage.all { it.style == null }, "$usage")
    }

    @Test
    fun `JMdict chips, Jitendex first, frequency rank and inflection names`() {
        importer.import(Fixtures.zip(Fixtures.MINI_JMDICT, tmp))
        val jitendex = importer.import(Fixtures.zip(Fixtures.MINI_JITENDEX, tmp))
        val lookup = TermLookup(store, frequencyDictionaryId = jitendex.id)
        val presenter = EntryPresenter(store)

        val eat = presenter.present(lookup.lookup("食べる").groups.first())
        assertEquals("食べる" to "たべる", eat.term to eat.reading)
        assertEquals(listOf("Mini Jitendex", "Mini JMdict"), eat.dictionaries.map { it.shortTitle })
        assertEquals(500, eat.frequencyRank)
        assertTrue(eat.inflections.isEmpty())

        // JMdict "v1 vt" → short labels, tag-bank descriptions, as the group's chips.
        val jmdict = eat.dictionaries[1].glossary.groups.single()
        assertEquals(listOf("1-dan", "transitive"), jmdict.tags.map { it.label })
        assertEquals(listOf("Ichidan verb", "transitive verb"), jmdict.tags.map { it.description })
        assertEquals(Tag.Kind.PART_OF_SPEECH, jmdict.tags[0].kind)
        assertEquals(listOf("to eat"), jmdict.senses.single().glosses.map { it.plainText })

        val inflected = presenter.present(lookup.lookup("食べさせられなかった").groups.first())
        assertEquals("食べる", inflected.term)
        assertEquals(listOf(listOf("causative", "potential or passive", "negative", "-た")), inflected.inflections)
    }

    @Test
    fun `Jitendex popular tag makes it common and frequency tags are not chips`() {
        importJitendexStyle()
        val entry = EntryPresenter(store).present(TermLookup(store).lookup("歩く").groups.first())
        assertTrue(entry.common)
        val d = entry.dictionaries.single()
        assertEquals("Jitendex", d.shortTitle)
        assertEquals(3, d.senseCount)
        // The ★ / priority form tags are on the term row, not chips; the content's own tags are.
        assertEquals(listOf("5-dan", "intransitive"), d.glossary.groups[0].tags.map { it.label })
        assertFalse(d.glossary.groups.flatMap { it.tags }.any { it.label == "★" || it.label.startsWith("priority") })
    }

    /** Real case (JMdict 戦う): a definition tagged "forms" only lists spellings; it isn't a sense. */
    @Test
    fun `JMdict forms pseudo-definition is skipped and repeated group tags are shown once in HTML`() {
        val zip = File(tmp, "jmdict-forms.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()) }
            put("index.json", """{"title": "JMdict [test]", "revision": "1", "format": 3}""")
            put("term_bank_1.json", """[
                ["戦う", "たたかう", "1 v5u vi", "v5", 2, ["to make war"], 10, ""],
                ["戦う", "たたかう", "2 v5u vi", "v5", 1, ["to compete"], 10, ""],
                ["戦う", "たたかう", "forms", "", 0, [{"type": "structured-content", "content": {"tag": "ul", "content": [{"tag": "li", "content": "戦う（★）"}, {"tag": "li", "content": "闘う（★）"}]}}], 10, ""]
            ]""")
            put("tag_bank_1.json", """[["v5u", "partOfSpeech", 0, "Godan verb with 'u' ending", 0], ["vi", "partOfSpeech", 0, "intransitive verb", 0], ["forms", "", 0, "spelling and reading variants", 0]]""")
        }
        importer.import(zip)
        val d = EntryPresenter(store).present(TermLookup(store).lookup("戦う").groups.first()).dictionaries.single()
        assertEquals(listOf("to make war", "to compete"), d.glossary.senses.flatMap { s -> s.glosses.map { it.plainText } })
        // The card keeps every row as stored, forms included, with tags in tag-bank order then name.
        assertEquals(3, d.rows.size)
        assertEquals(listOf("1", "v5u", "vi"), d.rows[0].tags)
        assertEquals(listOf("forms"), d.rows[2].tags)
        val html = io.github.louscmh.senrigan.core.anki.DefinitionHtml.render(d)
        assertTrue("<li data-dictionary=\"JMdict [test]\"><i>(1, v5u, vi, JMdict [test])</i> to make war</li>" in html, html)
        assertTrue("戦う（★）" in html, html)
    }

    @Test
    fun `chip rules`() {
        assertNull(EntryPresenter.chip("1", null)) // JMdict sense numbers
        assertNull(EntryPresenter.chip("⭐", TagRecord("⭐", "popular", 0, "popular term", 0)))
        assertNull(EntryPresenter.chip("news1k", TagRecord("news1k", "frequent", 0, "", 0)))
        assertEquals(Tag("usually kana", "word usually written using kana alone", Tag.Kind.USAGE),
            EntryPresenter.chip("uk", TagRecord("uk", "", 0, "word usually written using kana alone", 0)))
        assertEquals("archaism", EntryPresenter.chip("arch", TagRecord("arch", "archaism", 0, "archaic", 0))?.category)
        assertEquals("5-dan", EntryPresenter.chip("v5r", null)?.label)
        assertEquals("v9z", EntryPresenter.chip("v9z", null)?.label)
        assertEquals("Jitendex", EntryPresenter.shortTitle("Jitendex.org [2026-11-23]"))
        assertEquals("JMdict", EntryPresenter.shortTitle("JMdict (English)"))
    }
}
