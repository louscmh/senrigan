package io.github.louscmh.senrigan.core.glossary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Synthetic samples in the real Jitendex and JMdict layouts (same data-content markers, own
 * glosses), plus plain strings and the older nested layout of the mini test dictionaries.
 */
class GlossaryParserTest {
    private fun resource(name: String) = javaClass.getResource("/glossary/$name")!!.readText()

    @Test
    fun `Jitendex sense groups, tags, glosses, examples, references and notes`() {
        val g = GlossaryParser.parse(resource("jitendex-style.json"))

        assertEquals(2, g.groups.size)
        val verb = g.groups[0]
        assertEquals(listOf("5-dan", "intransitive"), verb.tags.map { it.label })
        assertEquals(Tag.Kind.PART_OF_SPEECH, verb.tags[0].kind)
        assertEquals("Godan verb with 'ku' ending", verb.tags[0].description)
        assertEquals(2, verb.senses.size)

        val first = verb.senses[0]
        assertEquals(listOf("to walk somewhere", "to head off"), first.glosses.map { it.plainText })
        assertTrue(first.tags.isEmpty())
        val ex = first.examples.single()
        assertEquals("朝駅へ歩いた。", ex.sentence.plainText)
        assertEquals(Span.Ruby("駅", "えき"), ex.sentence.spans[1])
        // The keyword (歩いた) is marked, ruby included; the footnote [1] is dropped.
        assertEquals(listOf("歩", "いた"), ex.sentence.spans.filter { it.keyword }.map { it.text })
        assertEquals("I walked to the station in the morning.", ex.translation?.plainText)
        val ref = first.references.single()
        assertEquals("See also", ref.label)
        assertEquals("走る", ref.target.plainText)
        assertEquals("走る", ref.query)
        assertEquals("① to move fast on foot", ref.gloss)

        val second = verb.senses[1]
        assertEquals(listOf("colloquial"), second.tags.map { it.label })
        assertEquals(Tag.Kind.USAGE, second.tags[0].kind)
        assertEquals(listOf("to go well"), second.glosses.map { it.plainText })
        assertEquals(Note("Note", Rich.of("usu. as うまく〜")), second.notes.single())

        val noun = g.groups[1]
        assertEquals(listOf("noun"), noun.tags.map { it.label })
        assertEquals(listOf("a walk", "<stroll>"), noun.senses.single().glosses.map { it.plainText })
        // Forms and attribution are not senses or glosses.
        assertEquals(3, g.senses.size)
        assertFalse(g.senses.flatMap { it.glosses }.any { it.plainText == "歩く" || it.plainText == "Jitendex" })
    }

    @Test
    fun `JMdict glossary, notes, antonyms and paired examples become one sense`() {
        val pos = listOf(Tag("i-adj", "adjective (keiyoushi)", Tag.Kind.PART_OF_SPEECH))
        val g = GlossaryParser.parse(resource("jmdict-style.json"), pos)

        val group = g.groups.single()
        assertEquals(pos, group.tags)
        val s = group.senses.single()
        assertEquals(listOf("long (distance)", "lengthy"), s.glosses.map { it.plainText })
        assertEquals(listOf(Note(null, Rich.of("oft. as 長く")), Note("Info", Rich.of("of time as well"))), s.notes)
        val ant = s.references.single()
        assertEquals("Antonym", ant.label)
        assertEquals("短い", ant.target.plainText)
        assertEquals("短い", ant.query)
        assertEquals("1. short", ant.gloss)
        assertEquals(
            listOf("長い手紙を書いた。" to "I wrote a long letter.", "長い川だ。" to "It's a long river."),
            s.examples.map { it.sentence.plainText to it.translation?.plainText },
        )
    }

    @Test
    fun `plain strings and the older nested layout`() {
        val plain = GlossaryParser.parse("""["to eat", " ", {"type": "image", "path": "x.png"}, "to live on"]""")
        assertEquals(listOf("to eat", "to live on"), plain.senses.single().glosses.map { it.plainText })

        val nested = GlossaryParser.parse(
            """[{"type": "structured-content", "content": [{"tag": "ol", "data": {"content": "glossary"}, "content": [
                {"tag": "li", "content": [{"tag": "span", "title": "v1", "data": {"code": "v1"}, "content": "v1"}, {"tag": "ul", "content": [{"tag": "li", "content": "to eat"}]}]},
                {"tag": "li", "content": [{"tag": "span", "title": "vt", "data": {"code": "vt"}, "content": "vt"}, {"tag": "ul", "content": [{"tag": "li", "content": "to live on"}, {"tag": "li", "content": "to subsist on"}]}]}
            ]}]}]""",
        )
        assertEquals(listOf(listOf("to eat"), listOf("to live on", "to subsist on")), nested.senses.map { s -> s.glosses.map { it.plainText } })
        assertEquals(listOf(listOf("v1"), listOf("vt")), nested.senses.map { s -> s.tags.map { it.label } })
    }

    /** Real case (Jitendex 先生 sense 3): usage tags and an explanation, no glossary list. */
    @Test
    fun `a sense with only tags and an explanation keeps them apart`() {
        val g = GlossaryParser.parse(
            """[{"type": "structured-content", "content": {"tag": "div", "data": {"content": "sense-group"}, "content": [
                {"tag": "span", "title": "noun", "data": {"class": "tag", "code": "n", "content": "part-of-speech-info"}, "content": "noun"},
                {"tag": "ol", "content": {"tag": "li", "data": {"content": "sense"}, "content": [
                    {"tag": "span", "title": "familiar language", "data": {"class": "tag", "code": "fam", "content": "misc-info"}, "content": "familiar"},
                    {"tag": "span", "title": "jocular", "data": {"class": "tag", "code": "joc", "content": "misc-info"}, "content": "jocular"},
                    {"tag": "div", "data": {"content": "extra-info"}, "content": {"tag": "div", "data": {"class": "extra-box", "content": "info-gloss"}, "content": [
                        {"tag": "div", "data": {"content": "info-gloss-label"}, "content": "Explanation"},
                        {"tag": "div", "data": {"content": "info-gloss-content"}, "content": "teasing form of address"}
                    ]}}
                ]}}
            ]}}]""",
        )
        val s = g.senses.single()
        assertEquals(listOf("familiar", "jocular"), s.tags.map { it.label })
        assertTrue(s.glosses.isEmpty())
        assertEquals(Note("Explanation", Rich.of("teasing form of address")), s.notes.single())
    }

    @Test
    fun `broken or empty input gives an empty glossary`() {
        assertTrue(GlossaryParser.parse("not json").isEmpty)
        assertTrue(GlossaryParser.parse("[]").isEmpty)
        assertNull(GlossaryParser.parse("""[{"type": "image"}]""").senses.firstOrNull())
    }
}
