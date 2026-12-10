package io.github.louscmh.senrigan.core.glossary

/**
 * One dictionary's definitions for a term, as a small document. [GlossaryParser] builds it from
 * Yomitan glossaries (plain strings or structured content); the panel renders it with Compose.
 * The card's Definition field doesn't use this model: it's the dictionary's own structured
 * content as Yomitan writes it (io.github.louscmh.senrigan.core.anki.DefinitionHtml).
 *
 * Senses are numbered by the renderers, 1… across all groups of one dictionary.
 */
data class Glossary(val groups: List<SenseGroup>) {
    val senses: List<Sense> get() = groups.flatMap { it.senses }
    val isEmpty: Boolean get() = senses.isEmpty()

    operator fun plus(other: Glossary) = Glossary(groups + other.groups)

    /** The same glossary with every tag (group and sense tags) passed through [f]. */
    fun mapTags(f: (Tag) -> Tag) = Glossary(groups.map { g ->
        g.copy(tags = g.tags.map(f), senses = g.senses.map { s -> s.copy(tags = s.tags.map(f)) })
    })

    companion object {
        val EMPTY = Glossary(emptyList())
    }
}

/** Senses sharing [tags] (Jitendex groups senses by part of speech; JMdict has one sense per group). */
data class SenseGroup(val tags: List<Tag>, val senses: List<Sense>)

data class Sense(
    /** Tags on this sense only (usage, field, dialect, …); group tags are on the [SenseGroup]. */
    val tags: List<Tag> = emptyList(),
    /** Glosses, shown joined with "; ". */
    val glosses: List<Rich>,
    val notes: List<Note> = emptyList(),
    val references: List<Reference> = emptyList(),
    val examples: List<Example> = emptyList(),
) {
    /** Some senses have no glosses, only an explanation (Jitendex `info-gloss`) or examples. */
    val hasContent: Boolean get() = glosses.isNotEmpty() || notes.isNotEmpty() || examples.isNotEmpty()
}

data class Tag(
    val label: String,
    val description: String? = null,
    val kind: Kind = Kind.OTHER,
    /** The tag's category in the dictionary's tag bank ("partOfSpeech", "archaism", "name", …), if it has one. */
    val category: String? = null,
    /** For a tag the dictionary draws inside its definitions: its `data-sc-content` name ("misc-info", …). */
    val content: String? = null,
    /** The colours the dictionary's own stylesheet gives that tag ([TagStyles]), if any. */
    val style: Style? = null,
) {
    enum class Kind { PART_OF_SPEECH, USAGE, FIELD, DIALECT, POPULAR, OTHER }

    /** Colours as 0xAARRGGBB ints (`:core` has no colour type); [text] null = not set by the dictionary. */
    data class Style(val background: Int, val text: Int? = null)
}

/** A note on a sense, e.g. "oft. as で〜", with an optional label ("Note", "Info", "Source"). */
data class Note(val label: String?, val text: Rich)

/** A cross-reference ("See also 来る", "Antonym 短い") with the target's first gloss if given. */
data class Reference(val label: String, val target: Rich, val query: String?, val gloss: String?)

/** An example sentence; [sentence] marks the looked-up word with [Span.Text.keyword]. */
data class Example(val sentence: Rich, val translation: Rich?)

/** Inline text: plain runs and ruby, some marked as the keyword (the looked-up word). */
data class Rich(val spans: List<Span>) {
    /** Text without readings, e.g. for copying or plain-text fields. */
    val plainText: String get() = spans.joinToString("") { it.text }

    val isBlank: Boolean get() = plainText.isBlank()

    fun trim(): Rich {
        val list = spans.toMutableList()
        while (list.isNotEmpty() && list.first().text.isBlank()) list.removeAt(0)
        while (list.isNotEmpty() && list.last().text.isBlank()) list.removeAt(list.lastIndex)
        if (list.isEmpty()) return Rich(emptyList())
        (list.first() as? Span.Text)?.let { list[0] = it.copy(text = it.text.trimStart()) }
        (list.last() as? Span.Text)?.let { list[list.lastIndex] = it.copy(text = it.text.trimEnd()) }
        return Rich(list)
    }

    companion object {
        fun of(text: String) = Rich(listOf(Span.Text(text)))
    }
}

sealed interface Span {
    val text: String
    val keyword: Boolean

    data class Text(override val text: String, override val keyword: Boolean = false) : Span

    /** [text] with its reading [ruby] above it (Yomitan `<ruby>base<rt>reading</rt></ruby>`). */
    data class Ruby(override val text: String, val ruby: String, override val keyword: Boolean = false) : Span
}
