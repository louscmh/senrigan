package io.github.louscmh.senrigan.core.anki

import io.github.louscmh.senrigan.core.glossary.Glossary
import io.github.louscmh.senrigan.core.glossary.Rich
import io.github.louscmh.senrigan.core.glossary.Sense
import io.github.louscmh.senrigan.core.glossary.SenseGroup
import io.github.louscmh.senrigan.core.glossary.Tag
import io.github.louscmh.senrigan.core.present.DefinitionRow
import io.github.louscmh.senrigan.core.present.DictionaryView
import io.github.louscmh.senrigan.core.present.EntryView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime

class MiningNoteTest {
    private fun dict(title: String, vararg glosses: String) = DictionaryView(
        1, "$title [test]", title,
        Glossary(listOf(SenseGroup(listOf(Tag("5-dan"), Tag("intransitive")), glosses.map { Sense(glosses = listOf(Rich.of(it))) }))),
        rows = listOf(DefinitionRow(glosses.joinToString(",", "[", "]") { "\"$it\"" }, listOf("v5u", "vi"))),
        styles = if (title == "Jitendex") "span[title] { cursor: help; }" else null,
    )

    private val tatakau = EntryView(
        term = "戦う", reading = "たたかう", sourceText = "戦って", inflections = listOf(listOf("-て")),
        common = true, frequencyRank = 607,
        dictionaries = listOf(dict("Jitendex", "to make war (on)", "to compete (against)"), dict("JMdict", "to fight")),
    )

    private fun input(entry: EntryView = tatakau, game: String? = "Play Books") = MiningNote.Input(
        entry, "まずは本気で戦ってみよう……", matchStart = 6, matchEnd = 9,
        pictureFile = "senrigan_20261202-091512.webp", gameName = game, date = LocalDate.of(2026, 12, 2),
    )

    /** A mining note type with the usual field names. */
    private val miningFields = listOf("Word", "Reading", "Definition", "Sentence", "Picture", "WordAudio", "SentenceAudio", "Source")

    @Test
    fun `values follow the agreed mapping`() {
        val v = MiningNote.values(input())
        assertEquals("戦う", v[NoteRole.TERM])                                          // dictionary form
        assertEquals("たたかう", v[NoteRole.READING])
        assertEquals("まずは本気で<b>戦って</b>みよう……", v[NoteRole.SENTENCE])  // inflected form in bold
        assertEquals("<img src=\"senrigan_20261202-091512.webp\" style=\"max-width: min(100%, 32em); height: auto;\">", v[NoteRole.PICTURE])
        assertEquals("戦[たたか]う", v[NoteRole.WORD_FURIGANA])
        assertEquals("", v[NoteRole.WORD_AUDIO])
        assertEquals("", v[NoteRole.SENTENCE_AUDIO])
        assertEquals("Play Books · 2026-12-02", v[NoteRole.SOURCE])
        // As Yomitan writes {glossary}: label with tags and dictionary, items in a list, scoped styles.
        assertEquals(
            "<div style=\"text-align: left;\" class=\"yomitan-glossary\"><ol><li data-dictionary=\"Jitendex [test]\">" +
                "<i>(v5u, vi, Jitendex [test])</i> <ul><li>to make war (on)</li><li>to compete (against)</li></ul></li></ol>" +
                "<style>.yomitan-glossary [data-dictionary=\"Jitendex [test]\"] span[title] { cursor: help; }</style></div>",
            v[NoteRole.DEFINITION],
        )
    }

    /**
     * AnkiDroid shows a line break in a field as `<br>`; inside `<style>` that broke every rule
     * (cards from v0.1.0: Jitendex tags run together, no example boxes).
     */
    @Test
    fun `the definition field has no line breaks, also in the dictionary's styles`() {
        val css = "span[data-sc-class=\"tag\"] {\n    border-radius: 0.3em;\r\n    margin-right: 0.5em;\n}\n\n" +
            "li[data-sc-content=\"sense\"] {\n    padding-left: 0.25em;\n    & ul[data-sc-content=\"glossary\"] {\n        list-style-type: none;\n    }\n}\n"
        val html = DefinitionHtml.render("Jitendex [test]", emptyList(), css)
        assertTrue('\n' !in html && '\r' !in html, html)
        assertEquals(
            "<div style=\"text-align: left;\" class=\"yomitan-glossary\"><ol></ol><style>" +
                ".yomitan-glossary [data-dictionary=\"Jitendex [test]\"] span[data-sc-class=\"tag\"] { border-radius: 0.3em; margin-right: 0.5em; } " +
                ".yomitan-glossary [data-dictionary=\"Jitendex [test]\"] li[data-sc-content=\"sense\"] { padding-left: 0.25em; " +
                "& ul[data-sc-content=\"glossary\"] { list-style-type: none; } }</style></div>",
            html,
        )
    }

    @Test
    fun `definition falls back to the next dictionary that has the word`() {
        assertTrue("to fight" in MiningNote.definition(tatakau.copy(dictionaries = listOf(dict("JMdict", "to fight")))))
        val emptyFirst = tatakau.copy(dictionaries = listOf(DictionaryView(1, "Jitendex", "Jitendex", Glossary.EMPTY), dict("JMdict", "to fight")))
        assertTrue("to fight" in MiningNote.definition(emptyFirst))
        assertEquals("", MiningNote.definition(tatakau.copy(dictionaries = emptyList())))
    }

    @Test
    fun `escaping, unknown game, tags, ASCII media names`() {
        assertEquals("a&lt;b&gt;<b>&amp;</b>c", MiningNote.sentence("a<b>&c", 4, 5))
        assertEquals("2026-12-02", MiningNote.valueOf(NoteRole.SOURCE, input(game = null)))
        assertEquals(listOf("senrigan", "senrigan::play_books"), MiningNote.tags("Play Books"))
        assertEquals(listOf("senrigan", "senrigan::青空文庫"), MiningNote.tags(" 青空文庫 "))
        assertEquals(listOf("senrigan"), MiningNote.tags(null))
        assertEquals("senrigan_20261202-091512.webp", MiningNote.pictureName(LocalDateTime.of(2026, 12, 2, 9, 15, 12)))
        val audio = MiningNote.audioName("戦う", "たたかう")
        assertTrue(Regex("senrigan_[0-9a-f]{12}\\.mp3").matches(audio), audio)
        assertEquals(audio, MiningNote.audioName("戦う", "たたかう"))
        assertTrue(audio != MiningNote.audioName("戦う", "たたかい"))
    }

    @Test
    fun `auto-select picks the note type whose fields fit mining, by field names only`() {
        val collection = listOf(
            "Basic" to listOf("Front", "Back"),
            "Vocab N2" to listOf("Expression", "Reading", "Meaning", "Notes"),
            "Grammar" to listOf("Grammar point", "Basic point meaning", "Sample sentence", "Sentence translation"),
            "Sentence miner" to miningFields,
            "Cloze" to listOf("Text", "Back Extra"),
        )
        val m = NoteMapping.autoSelect(collection)!!
        assertEquals("Sentence miner", m.noteType)
        assertEquals(
            mapOf(
                NoteRole.TERM to "Word", NoteRole.READING to "Reading", NoteRole.DEFINITION to "Definition",
                NoteRole.SENTENCE to "Sentence", NoteRole.PICTURE to "Picture", NoteRole.WORD_AUDIO to "WordAudio",
                NoteRole.SENTENCE_AUDIO to "SentenceAudio", NoteRole.SOURCE to "Source",
            ),
            m.roles,
        )
        // Without it, the vocab type still fits (term + reading + meaning); Basic and Cloze never do.
        assertEquals("Vocab N2", NoteMapping.autoSelect(collection.filterNot { it.first == "Sentence miner" })?.noteType)
        assertNull(NoteMapping.autoSelect(listOf("Basic" to listOf("Front", "Back"), "Cloze" to listOf("Text", "Back Extra"))))
        // Names are matched loosely: case, spaces, underscores, dashes.
        assertEquals("Word Audio", NoteMapping.detect("x", listOf("word", "Word Audio")).roles[NoteRole.WORD_AUDIO])
    }

    @Test
    fun `field values follow the note type field order and the duplicate search covers the collection`() {
        val m = NoteMapping.detect("Sentence miner", miningFields)
        val fields = m.fieldValues(MiningNote.values(input()))
        assertEquals(miningFields.size, fields.size)
        assertEquals("戦う", fields[0])
        assertEquals("Play Books · 2026-12-02", fields[7])

        // Unmapped fields stay empty.
        val partial = NoteMapping("Vocab", listOf("Expression", "Notes", "Reading"), mapOf(NoteRole.TERM to "Expression", NoteRole.READING to "Reading"))
        assertEquals(listOf("戦う", "", "たたかう"), partial.fieldValues(MiningNote.values(input())))

        // No deck in the search: the whole collection. Quotes and wildcards match literally.
        assertEquals("\"note:Sentence miner\" \"Word:戦う\" \"Reading:たたかう\"", m.duplicateSearch("戦う", "たたかう"))
        assertEquals("\"note:Sentence miner\" \"Word:a\\_b\\*\" \"Reading:\\\"x\"", m.duplicateSearch("a_b*", "\"x"))
        // Several configured note types: any of them counts as mined.
        assertEquals(
            "(\"note:Senrigan\" \"Word:戦う\" \"Reading:たたかう\") OR (\"note:Sentence miner\" \"Word:戦う\" \"Reading:たたかう\")",
            NoteMapping.duplicateSearch(listOf(SenriganNoteType.mapping, m, m), "戦う", "たたかう"),
        )
        assertNull(NoteMapping("Basic", listOf("Front"), emptyMap()).duplicateSearch("a", "b"))
    }

    @Test
    fun `an edited sentence keeps the bold word where it still is`() {
        val old = "猫が来た。猫を見た。"
        // Bold is the second 猫 (index 5).
        assertEquals(5..5, MiningNote.rebold(old, 5, 6, old))
        // Text cut before it: the second 猫 moved to index 0, the closest one wins.
        assertEquals(0..0, MiningNote.rebold(old, 5, 6, "猫を見た。"))
        // Text added after it: it stays at 5, not the first 猫.
        assertEquals(5..5, MiningNote.rebold(old, 5, 6, "猫が来た。猫を見たよ。"))
        // The bold word was edited away.
        assertEquals(null, MiningNote.rebold("戦ってる", 0, 2, "闘ってる"))
        assertEquals(null, MiningNote.rebold("abc", 1, 1, "abc"))
    }

    @Test
    fun `the Senrigan note type maps every field to its role`() {
        val m = SenriganNoteType.mapping
        assertEquals(SenriganNoteType.FIELDS.size, m.roles.size)
        assertEquals("WordFurigana", m.roles[NoteRole.WORD_FURIGANA])
        assertEquals(SenriganNoteType.VERSION, SenriganNoteType.versionOf(SenriganNoteType.CSS))
        assertNull(SenriganNoteType.versionOf(".card { color: red; }"))
        assertTrue("{{furigana:WordFurigana}}" in SenriganNoteType.BACK)
    }

    @Test
    fun `duplicate scopes - this deck, the chosen note types, the whole collection`() {
        val senrigan = SenriganNoteType.mapping
        val notes = "\"note:Senrigan\" \"Word:戦う\" \"Reading:たたかう\""
        assertEquals(notes, NoteMapping.duplicateSearch(listOf(senrigan), "戦う", "たたかう"))
        assertEquals("\"deck:日本語::Mining\" ($notes)", NoteMapping.duplicateSearch(listOf(senrigan), "戦う", "たたかう", deck = "日本語::Mining"))
        // Deck names are escaped like the rest (a _ is a wildcard to Anki).
        assertTrue(NoteMapping.duplicateSearch(listOf(senrigan), "a", "b", deck = "my_deck")!!.startsWith("\"deck:my\\_deck\""))
        // Whole collection: every note type with a term field, by field names; Basic has none.
        val collection = NoteMapping.collectionMappings(listOf(
            "Basic" to listOf("Front", "Back"),
            "Senrigan" to SenriganNoteType.FIELDS,
            "Vocab N2" to listOf("Expression", "Reading", "Meaning"),
        ))
        assertEquals(listOf("Senrigan", "Vocab N2"), collection.map { it.noteType })
        assertEquals(
            "($notes) OR (\"note:Vocab N2\" \"Expression:戦う\" \"Reading:たたかう\")",
            NoteMapping.duplicateSearch(collection, "戦う", "たたかう"),
        )
    }
}
