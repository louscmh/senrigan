package io.github.louscmh.senrigan.core.present

import io.github.louscmh.senrigan.core.deinflect.Deinflector
import io.github.louscmh.senrigan.core.dict.DictionaryStore
import io.github.louscmh.senrigan.core.dict.TagRecord
import io.github.louscmh.senrigan.core.glossary.Glossary
import io.github.louscmh.senrigan.core.glossary.GlossaryParser
import io.github.louscmh.senrigan.core.glossary.Tag
import io.github.louscmh.senrigan.core.glossary.TagStyles
import io.github.louscmh.senrigan.core.lookup.TermGroup

/** What the lookup panel shows for one term + reading (design/panel.md › Lookup panel). */
data class EntryView(
    val term: String,
    val reading: String,
    /** The text that matched in the game, e.g. 行こう for 行く. */
    val sourceText: String,
    /** Deinflection chains as display names, e.g. [["causative", "negative", "-た"]]; empty if not inflected. */
    val inflections: List<List<String>>,
    /** A dictionary marks the entry as common (JMdict ⭐, Jitendex ★). */
    val common: Boolean,
    /** Frequency rank from the frequency dictionary (lower = more common), if any. */
    val frequencyRank: Int?,
    /** In priority order; the first is shown expanded, the rest collapsed. */
    val dictionaries: List<DictionaryView>,
)

data class DictionaryView(
    val id: Long,
    val title: String,
    val shortTitle: String,
    val glossary: Glossary,
    /** The term-bank rows as stored (all of them, JMdict's "forms" row included), for the card's HTML. */
    val rows: List<DefinitionRow> = emptyList(),
    /** The dictionary's styles.css, if it has one (for the card's HTML). */
    val styles: String? = null,
) {
    val senseCount: Int get() = glossary.senses.size
}

/** One term-bank row: its glossary array as JSON and its definition tag names, in Yomitan's order. */
data class DefinitionRow(val glossaryJson: String, val tags: List<String>)

/**
 * [TermGroup] (lookup result) → [EntryView]: parses each dictionary's glossaries into one
 * [Glossary], turns tag codes into display chips (with the dictionary's tag bank for categories
 * and descriptions), and works out the badges. Tag-bank reads go to the store, so call it off the
 * main thread.
 */
class EntryPresenter(private val store: DictionaryStore, private val deinflector: Deinflector = Deinflector.japanese) {

    fun present(group: TermGroup): EntryView {
        var common = false
        val dictionaries = group.dictionaries.mapNotNull { dict ->
            val names = dict.definitions.flatMap { it.definitionTags + it.termTags }.distinct()
            val records = if (names.isEmpty()) emptyMap() else store.findTags(dict.dictionaryId, names).associateBy { it.name }
            if (names.any { isPopular(it, records[it]) }) common = true
            // JMdict ships a pseudo-definition tagged "forms" that only lists the spellings.
            val glossary = dict.definitions.filterNot { "forms" in it.definitionTags }.fold(Glossary.EMPTY) { acc, def ->
                val chips = def.definitionTags.mapNotNull { chip(it, records[it]) }
                acc + GlossaryParser.parse(def.glossaryJson, chips)
            }
            if (glossary.isEmpty) return@mapNotNull null
            // Tags the dictionary draws itself get the colours its stylesheet gives them.
            val tagStyles = tagStyles(dict.dictionaryId)
            val styled = if (tagStyles.isEmpty()) glossary else glossary.mapTags { t -> tagStyles[t.content]?.let { t.copy(style = it) } ?: t }
            val rows = dict.definitions.map { def -> DefinitionRow(def.glossaryJson, sortTags(def.definitionTags, records)) }
            DictionaryView(dict.dictionaryId, dict.dictionaryTitle, shortTitle(dict.dictionaryTitle), styled, rows, styles(dict.dictionaryId))
        }
        val inflections = group.inflectionChains.filter { it.isNotEmpty() }
            .map { chain -> chain.map { deinflector.transform(it)?.name ?: it } }
            .distinct()
        return EntryView(
            term = group.term,
            reading = group.reading,
            sourceText = group.sourceText,
            inflections = inflections,
            common = common,
            frequencyRank = group.frequency?.toInt(),
            dictionaries = dictionaries,
        )
    }

    private val stylesCache = HashMap<Long, String?>()

    private fun styles(dictionaryId: Long): String? = synchronized(stylesCache) {
        stylesCache.getOrPut(dictionaryId) { store.styles(dictionaryId) }
    }

    private val tagStylesCache = HashMap<Long, Map<String, Tag.Style>>()

    private fun tagStyles(dictionaryId: Long): Map<String, Tag.Style> {
        val css = styles(dictionaryId)
        return synchronized(tagStylesCache) { tagStylesCache.getOrPut(dictionaryId) { TagStyles.parse(css) } }
    }

    companion object {
        /**
         * Definition tags in the order Yomitan lists them on cards: by the tag bank's order, then
         * by name (Yomitan's translator, _sortTags). Duplicates once.
         */
        fun sortTags(names: List<String>, records: Map<String, TagRecord>): List<String> =
            names.filter { it.isNotBlank() }.distinct()
                .sortedWith(compareBy<String> { records[it]?.order ?: 0 }.thenBy { it })

        /** "Jitendex.org [2026-11-23]" → "Jitendex", "JMdict [2026-11-26]" → "JMdict". */
        fun shortTitle(title: String): String =
            title.substringBefore(" [").substringBefore(" (").removeSuffix(".org").trim().ifEmpty { title }

        private fun isPopular(name: String, record: TagRecord?) = record?.category == "popular" || name == "★" || name == "⭐"

        /**
         * A definition tag as a chip, or null for tags that aren't shown as chips: popularity
         * and frequency (they're badges or nothing), sense numbers, unknown empties.
         */
        fun chip(name: String, record: TagRecord?): Tag? {
            if (name.isBlank() || name.all { it.isDigit() } || isPopular(name, record)) return null
            val category = record?.category
            if (category == "frequent" || category == "popular") return null
            val kind = when (category) {
                "partOfSpeech", "expression" -> Tag.Kind.PART_OF_SPEECH
                else -> Tag.Kind.USAGE
            }
            val description = record?.notes?.takeIf { it.isNotBlank() }
            return Tag(SHORT_LABELS[name] ?: name, description, kind, category = category?.takeIf { it.isNotBlank() })
        }

        /** JMdict tag codes → the short labels Jitendex shows for the same tags. */
        private val SHORT_LABELS = mapOf(
            "v1" to "1-dan", "v1-s" to "1-dan (spec.)", "v5k-s" to "5-dan (spec.)", "v5r-i" to "5-dan (spec.)",
            "v5u-s" to "5-dan (spec.)", "v5aru" to "5-dan (spec.)", "vk" to "kuru verb", "vs" to "suru verb",
            "vs-i" to "suru verb", "vs-s" to "suru verb (spec.)", "vz" to "zuru verb", "vt" to "transitive",
            "vi" to "intransitive", "n" to "noun", "n-adv" to "adverbial noun", "n-suf" to "noun suffix",
            "n-pref" to "noun prefix", "n-t" to "temporal noun", "adj-i" to "i-adj", "adj-ix" to "i-adj (yoi/ii)",
            "adj-na" to "na-adj", "adj-no" to "no-adj", "adj-pn" to "pre-noun adj", "adj-t" to "taru-adj",
            "adj-f" to "pre-noun adj", "adv" to "adverb", "adv-to" to "to-adverb", "aux" to "auxiliary",
            "aux-v" to "auxiliary verb", "aux-adj" to "auxiliary adj", "conj" to "conjunction", "cop" to "copula",
            "ctr" to "counter", "exp" to "expression", "int" to "interjection", "pn" to "pronoun", "pref" to "prefix",
            "prt" to "particle", "suf" to "suffix", "num" to "numeric", "unc" to "unclassified",
            "uk" to "usually kana", "col" to "colloquial", "hon" to "honorific", "hum" to "humble", "pol" to "polite",
            "sl" to "slang", "fam" to "familiar", "vulg" to "vulgar", "derog" to "derogatory", "abbr" to "abbreviation",
            "arch" to "archaic", "obs" to "obsolete", "rare" to "rare", "on-mim" to "onomatopoeia", "yoji" to "yojijukugo",
            "id" to "idiom", "proverb" to "proverb", "joc" to "jocular", "male" to "male", "fem" to "female",
            "form" to "formal", "poet" to "poetic",
        ) + (listOf("b", "g", "k", "m", "n", "r", "s", "t", "u").associate { "v5$it" to "5-dan" })
    }
}
