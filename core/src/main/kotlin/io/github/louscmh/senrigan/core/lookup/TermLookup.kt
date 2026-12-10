package io.github.louscmh.senrigan.core.lookup

import io.github.louscmh.senrigan.core.deinflect.Deinflector
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.DictionaryStore
import io.github.louscmh.senrigan.core.dict.StoredTerm
import io.github.louscmh.senrigan.core.text.JapaneseText
import io.github.louscmh.senrigan.core.text.TextProcessor
import io.github.louscmh.senrigan.core.text.TextVariants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Result of a lookup at one position in a string. */
data class LookupResult(
    /** Index in the input where scanning started. */
    val start: Int,
    /** UTF-16 length of the best group's source text (what the overlay should highlight); 0 if nothing matched. */
    val matchLength: Int,
    /** Term + reading groups, best first. */
    val groups: List<TermGroup>,
)

/** All definitions for one term + reading, across dictionaries. */
data class TermGroup(
    val term: String,
    val reading: String,
    /** The longest piece of the input that led to this term (e.g. 食べさせられなかった). */
    val sourceText: String,
    /** Deinflection chains (transform ids, dictionary form outwards); `[]` means no deinflection. */
    val inflectionChains: List<List<String>>,
    val textProcessorChains: List<List<String>>,
    /** Value from the configured frequency dictionary, if any. */
    val frequency: Double?,
    /** One block per dictionary, in the user's priority order. */
    val dictionaries: List<DictionaryDefinitions>,
    /**
     * The match only exists through kana conversion of a source that mixes katakana and hiragana
     * (シマだ read as しまだ → 島田). Such groups rank below every other group, whatever their length.
     */
    val crossScript: Boolean = false,
)

data class DictionaryDefinitions(
    val dictionaryId: Long,
    val dictionaryTitle: String,
    val definitions: List<TermDefinition>,
)

data class TermDefinition(
    val termId: Long,
    /** Glossary array as raw JSON (strings and/or structured content). */
    val glossaryJson: String,
    val definitionTags: List<String>,
    val termTags: List<String>,
    val partsOfSpeech: List<String>,
    val score: Int,
    val sequence: Long?,
)

/**
 * Yomitan-style term lookup: scan from a character index, try every prefix (longest first),
 * expand text variants and deinflections, query the store in one batch, and rank the results
 * the way Yomitan's Translator does. Ported from Yomitan's translator.js (GPL-3.0-or-later).
 *
 * One rule is Senrigan's own: cross-script matches ([TermGroup.crossScript]) are demoted. Games
 * write words in katakana for emphasis (昔から俺たちのシマだ, ついさっきダチになった), and Yomitan's
 * "longest match first" then joins the katakana word to the hiragana around it (シマだ → 島田,
 * さっきダチ → 殺気立つ). A mixed-script source that matches as written (サボる) is not demoted.
 */
class TermLookup(
    private val store: DictionaryStore,
    private val deinflector: Deinflector = Deinflector.japanese,
    private val textProcessors: List<TextProcessor> = TextVariants.japanese,
    /** Dictionary whose `freq` term meta is used for ranking (Yomitan's "sort frequency dictionary"). */
    var frequencyDictionaryId: Long? = null,
) {
    /** Default scan length in code points, like Yomitan's scanning length. */
    companion object {
        const val DEFAULT_MAX_LENGTH = 16

        /** The text processor whose variants can join a katakana word to the hiragana next to it. */
        private const val KANA_CONVERSION = "convertHiraganaToKatakana"
    }

    private class Deinflection(
        val originalText: String,
        val transformedText: String,
        val deinflectedText: String,
        val conditions: Int,
        val textProcessorChains: List<List<String>>,
        val inflectionChain: List<String>,
        val crossScript: Boolean,
    )

    /** Mutable per-database-row entry, like Yomitan's ungrouped TermDictionaryEntry. */
    private class Entry(
        val row: StoredTerm,
        val dictionary: DictionaryInfo,
        val creationIndex: Int,
        var originalText: String,
        var transformedText: String,
        var exactTermMatch: Boolean,
        val textProcessorChains: MutableList<List<String>>,
        val inflectionChains: MutableList<List<String>>,
        var crossScript: Boolean,
    )

    private class Group(
        val term: String,
        val reading: String,
        val entries: MutableList<Entry> = mutableListOf(),
    ) {
        var frequencyOrder: Double = 0.0
        var frequency: Double? = null
        val crossScript get() = entries.all { it.crossScript }

        /** The entries that decide the group's source text: the ones matched as written, if any. */
        private val best get() = entries.filter { !it.crossScript }.ifEmpty { entries }
        val maxOriginalTextLength get() = best.maxOf { it.originalText.codePointCount(0, it.originalText.length) }
        val sourceText get() = best.maxBy { it.originalText.length }.originalText
        val dictionaryIndex get() = entries.minOf { it.dictionary.priority }
        val score get() = entries.maxOf { it.row.record.score }
        val exactMatchCount get() = if (entries.any { it.exactTermMatch }) 1 else 0
        val textProcessorChains get() = best.flatMap { it.textProcessorChains }.distinct()
        val inflectionChains get() = best.flatMap { it.inflectionChains }.distinct()
    }

    fun lookup(text: String, index: Int = 0, maxLength: Int = DEFAULT_MAX_LENGTH): LookupResult =
        lookup(text, index, maxLength, wholeTextOnly = false)

    /**
     * Matches for exactly [text] (a span the user selected by hand): no shorter prefixes, so every
     * group's source text is the whole of it. Deinflection still applies (食べさせられなかった →
     * 食べる). No groups when [text] contains a character that stops a scan (punctuation, spaces).
     */
    fun lookupExact(text: String): LookupResult =
        lookup(text, 0, text.codePointCount(0, text.length), wholeTextOnly = true)

    private fun lookup(text: String, index: Int, maxLength: Int, wholeTextOnly: Boolean): LookupResult {
        val scan = scanText(text, index, maxLength)
        if (scan.isEmpty() || (wholeTextOnly && scan != text)) return LookupResult(index, 0, emptyList())

        val deinflections = deinflections(scan, wholeTextOnly)
        val rows = store.findTerms(deinflections.map { it.deinflectedText }.toSet())
        if (rows.isEmpty()) return LookupResult(index, 0, emptyList())

        val dictionaries = store.dictionaries().associateBy { it.id }
        val matches = matchRowsToDeinflections(rows, deinflections)
        val entries = buildEntries(deinflections, matches, dictionaries)
        val groups = group(entries)
        applyFrequencies(groups, dictionaries)
        groups.sortWith(GROUP_COMPARATOR)

        val matchLength = groups.firstOrNull()?.sourceText?.length ?: 0
        return LookupResult(index, matchLength, groups.map { it.toResult() })
    }

    /** The text to scan: from [index], stopping at whitespace/punctuation, at most [maxLength] code points. */
    private fun scanText(text: String, index: Int, maxLength: Int): String {
        if (index !in text.indices) return ""
        var end = index
        var codePoints = 0
        while (end < text.length && codePoints < maxLength) {
            val cp = text.codePointAt(end)
            if (isStopCharacter(cp)) break
            end += Character.charCount(cp)
            codePoints++
        }
        return text.substring(index, end)
    }

    private fun isStopCharacter(cp: Int): Boolean {
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) return true
        if (cp == '・'.code || cp == '〜'.code || cp == '～'.code) return false
        return when (Character.getType(cp).toByte()) {
            Character.START_PUNCTUATION, Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION, Character.DASH_PUNCTUATION,
            Character.CONNECTOR_PUNCTUATION, Character.CONTROL -> true
            else -> false
        }
    }

    /** Port of Translator._getAlgorithmDeinflections: every prefix, longest first ([wholeOnly]: just the longest). */
    private fun deinflections(scan: String, wholeOnly: Boolean): List<Deinflection> {
        val out = ArrayList<Deinflection>()
        var end = scan.length
        while (end > 0) {
            val rawSource = scan.substring(0, end)
            val mixed = JapaneseText.mixesKanaScripts(rawSource)
            for ((source, chains) in TextVariants.generate(rawSource, textProcessors)) {
                // Cross-script: every way to this variant goes through kana conversion.
                val crossScript = mixed && chains.all { KANA_CONVERSION in it }
                for (candidate in deinflector.deinflect(source)) {
                    if (candidate.text.isEmpty()) continue
                    out += Deinflection(rawSource, source, candidate.text, candidate.conditions, chains, candidate.trace, crossScript)
                }
            }
            if (wholeOnly) break
            end = scan.offsetByCodePoints(end, -1)
        }
        return out
    }

    /** Port of Translator._matchEntriesToDeinflections: part-of-speech must fit the deinflection's conditions. */
    private fun matchRowsToDeinflections(rows: List<StoredTerm>, deinflections: List<Deinflection>): Map<Deinflection, List<StoredTerm>> {
        val byText = HashMap<String, MutableList<StoredTerm>>()
        for (row in rows) {
            byText.getOrPut(row.record.expression) { mutableListOf() } += row
            if (row.record.reading != row.record.expression) byText.getOrPut(row.record.reading) { mutableListOf() } += row
        }
        val out = LinkedHashMap<Deinflection, List<StoredTerm>>()
        for (d in deinflections) {
            val candidates = byText[d.deinflectedText] ?: continue
            val matched = candidates.filter { Deinflector.conditionsMatch(d.conditions, deinflector.partOfSpeechFlags(it.record.rules)) }
            if (matched.isNotEmpty()) out[d] = matched
        }
        return out
    }

    /** Port of Translator._getDictionaryEntries: one entry per row, keeping its longest source. */
    private fun buildEntries(
        deinflections: List<Deinflection>,
        matches: Map<Deinflection, List<StoredTerm>>,
        dictionaries: Map<Long, DictionaryInfo>,
    ): List<Entry> {
        val entries = LinkedHashMap<Long, Entry>()
        var creation = 0
        for (d in deinflections) {
            val rows = matches[d] ?: continue
            for (row in rows) {
                val dictionary = dictionaries[row.dictionaryId] ?: continue
                val existing = entries[row.id]
                if (existing == null) {
                    entries[row.id] = Entry(
                        row, dictionary, creation++, d.originalText, d.transformedText,
                        exactTermMatch = d.deinflectedText == row.record.expression,
                        textProcessorChains = d.textProcessorChains.toMutableList(),
                        inflectionChains = mutableListOf(d.inflectionChain),
                        crossScript = d.crossScript,
                    )
                    continue
                }
                // A source matched as written beats a cross-script one, even a longer one.
                if (d.crossScript && !existing.crossScript) continue
                if (existing.crossScript && !d.crossScript) {
                    existing.replaceWith(d, row)
                    continue
                }
                val existingLength = existing.transformedText.codePointCount(0, existing.transformedText.length)
                val newLength = d.transformedText.codePointCount(0, d.transformedText.length)
                when {
                    newLength < existingLength -> Unit
                    newLength > existingLength -> if (d.originalText != existing.transformedText) existing.replaceWith(d, row)
                    else -> {
                        if (d.inflectionChain !in existing.inflectionChains) existing.inflectionChains += d.inflectionChain
                        for (chain in d.textProcessorChains) {
                            if (existing.textProcessorChains.none { it.sorted() == chain.sorted() }) existing.textProcessorChains += chain
                        }
                        if (d.deinflectedText == row.record.expression) existing.exactTermMatch = true
                    }
                }
            }
        }
        return entries.values.toList()
    }

    private fun Entry.replaceWith(d: Deinflection, row: StoredTerm) {
        originalText = d.originalText
        transformedText = d.transformedText
        exactTermMatch = d.deinflectedText == row.record.expression
        textProcessorChains.apply { clear(); addAll(d.textProcessorChains) }
        inflectionChains.apply { clear(); add(d.inflectionChain) }
        crossScript = d.crossScript
    }

    private fun group(entries: List<Entry>): MutableList<Group> {
        val groups = LinkedHashMap<Pair<String, String>, Group>()
        for (e in entries) {
            val key = e.row.record.expression to e.row.record.reading
            groups.getOrPut(key) { Group(key.first, key.second) }.entries += e
        }
        return groups.values.toMutableList()
    }

    /** Port of Translator._updateSortFrequencies for one frequency dictionary. */
    private fun applyFrequencies(groups: List<Group>, dictionaries: Map<Long, DictionaryInfo>) {
        val freqDict = frequencyDictionaryId?.let { dictionaries[it] } ?: return
        val ascending = freqDict.index.frequencyMode != "occurrence-based" // rank-based: lower = more common
        val metas = store.findTermMeta(groups.map { it.term }.toSet(), listOf(freqDict.id))
            .filter { it.record.mode == "freq" }
            .groupBy { it.record.expression }
        for (g in groups) {
            val values = metas[g.term].orEmpty().mapNotNull { frequencyValue(it.record.dataJson, g.reading) }
            g.frequency = if (values.isEmpty()) null else if (ascending) values.min() else values.max()
            g.frequencyOrder = when {
                values.isEmpty() -> if (ascending) Double.MAX_VALUE else 0.0
                ascending -> values.min()
                else -> -values.max()
            }
        }
    }

    /** Frequency data may be a number, a string, {value}, or {reading, frequency: number | {value}}. */
    private fun frequencyValue(dataJson: String, reading: String): Double? {
        val data = runCatching { Json.parseToJsonElement(dataJson) }.getOrNull() ?: return null
        fun scalar(e: Any?): Double? = when (e) {
            is JsonPrimitive -> e.doubleOrNull ?: Regex("""^\s*(\d+(\.\d+)?)""").find(e.content)?.groupValues?.get(1)?.toDouble()
            is JsonObject -> (e["value"] as? JsonPrimitive)?.doubleOrNull
            else -> null
        }
        if (data is JsonObject && "frequency" in data) {
            val r = (data["reading"] as? JsonPrimitive)?.content
            if (r != null && r != reading) return null
            return scalar(data["frequency"])
        }
        return scalar(data)
    }

    private fun Group.toResult(): TermGroup {
        // Port of Translator._sortTermDictionaryEntryDefinitions (frequency is equal within a group).
        val sorted = entries.sortedWith(
            compareBy<Entry> { it.dictionary.priority }.thenByDescending { it.row.record.score }.thenBy { it.creationIndex },
        )
        val blocks = sorted.groupBy { it.dictionary.id }.map { (dictId, es) ->
            DictionaryDefinitions(
                dictionaryId = dictId,
                dictionaryTitle = es.first().dictionary.title,
                definitions = es.map { e ->
                    val r = e.row.record
                    TermDefinition(
                        termId = e.row.id,
                        glossaryJson = r.glossaryJson,
                        definitionTags = r.definitionTags.splitTags(),
                        termTags = r.termTags.splitTags(),
                        partsOfSpeech = r.rules.splitTags(),
                        score = r.score,
                        sequence = r.sequence,
                    )
                },
            )
        }
        return TermGroup(term, reading, sourceText, inflectionChains, textProcessorChains, frequency, blocks, crossScript)
    }

    private fun String?.splitTags(): List<String> = this?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()

    /**
     * Port of Translator._sortTermDictionaryEntries (minus primary-reading matching), with
     * Senrigan's cross-script demotion as the first key.
     */
    private val GROUP_COMPARATOR = Comparator<Group> { a, b ->
        var i = a.crossScript.compareTo(b.crossScript)
        if (i != 0) return@Comparator i
        i = b.maxOriginalTextLength.compareTo(a.maxOriginalTextLength)
        if (i != 0) return@Comparator i
        i = shortest(a.textProcessorChains).compareTo(shortest(b.textProcessorChains))
        if (i != 0) return@Comparator i
        i = shortest(a.inflectionChains).compareTo(shortest(b.inflectionChains))
        if (i != 0) return@Comparator i
        i = b.exactMatchCount.compareTo(a.exactMatchCount)
        if (i != 0) return@Comparator i
        i = a.frequencyOrder.compareTo(b.frequencyOrder)
        if (i != 0) return@Comparator i
        i = a.dictionaryIndex.compareTo(b.dictionaryIndex)
        if (i != 0) return@Comparator i
        i = b.score.compareTo(a.score)
        if (i != 0) return@Comparator i
        i = b.term.length.compareTo(a.term.length)
        if (i != 0) return@Comparator i
        i = a.term.compareTo(b.term)
        if (i != 0) return@Comparator i
        b.entries.size.compareTo(a.entries.size)
    }

    private fun shortest(chains: List<List<String>>): Int = chains.minOfOrNull { it.size } ?: 0
}
