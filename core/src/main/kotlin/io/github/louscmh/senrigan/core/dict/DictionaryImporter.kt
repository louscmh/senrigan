package io.github.louscmh.senrigan.core.dict

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.zip.ZipFile

/**
 * Imports Yomitan-format dictionary zips (format 3): `index.json`, `term_bank_*.json`,
 * `term_meta_bank_*.json`, `tag_bank_*.json`, `styles.css`. Kanji banks and media files are skipped for now.
 *
 * Bank files are parsed one at a time and streamed into the store inside a single
 * transaction, so peak memory is about one bank file (~1-5 MB of JSON).
 */
class DictionaryImporter(private val store: DictionaryStore) {

    /**
     * Import [zipFile], replacing any dictionary with the same title. [onProgress] is called with
     * (bank files done, bank files total) after each bank, on the calling thread.
     */
    fun import(zipFile: File, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): DictionaryInfo = ZipFile(zipFile).use { zip ->
        val indexEntry = zip.getEntry("index.json")
            ?: throw DictionaryImportException("${zipFile.name}: no index.json at the zip root")
        val index = parseIndex(parse(zip.getInputStream(indexEntry).readBytes()))

        // Banks are numbered from 1; import them in numeric order so row order is deterministic.
        fun banks(prefix: String) = zip.entries().asSequence()
            .mapNotNull { e -> BANK_RE.matchEntire(e.name)?.takeIf { it.groupValues[1] == prefix }?.let { it.groupValues[2].toInt() to e } }
            .sortedBy { it.first }
            .map { it.second }
            .toList()

        val tagBanks = banks("tag_bank")
        val termBanks = banks("term_bank")
        val metaBanks = banks("term_meta_bank")
        val total = tagBanks.size + termBanks.size + metaBanks.size
        var done = 0
        onProgress(0, total)
        // styles.css at the root: the dictionary's look, applied to its content on cards too.
        val styles = zip.getEntry("styles.css")?.let { e -> zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) } }
        store.replaceDictionary(index, sampleGlossaries(zip, termBanks)) { writer ->
            styles?.takeIf { it.isNotBlank() }?.let(writer::setStyles)
            for (entry in tagBanks) {
                eachRow(zip, entry) { row -> writer.addTag(parseTag(row)) }
                onProgress(++done, total)
            }
            for (entry in termBanks) {
                eachRow(zip, entry) { row -> writer.addTerm(parseTerm(row)) }
                onProgress(++done, total)
            }
            for (entry in metaBanks) {
                eachRow(zip, entry) { row -> writer.addTermMeta(parseTermMeta(row)) }
                onProgress(++done, total)
            }
        }
    }

    /**
     * Glossaries spread across the dictionary (a few evenly spaced banks, evenly spaced rows),
     * used to build the compression preset. Costs one extra parse of up to [SAMPLE_BANKS] banks.
     */
    private fun sampleGlossaries(zip: ZipFile, termBanks: List<java.util.zip.ZipEntry>): List<String> {
        if (termBanks.isEmpty()) return emptyList()
        val picks = (0 until minOf(SAMPLE_BANKS, termBanks.size))
            .map { termBanks[it * termBanks.size / minOf(SAMPLE_BANKS, termBanks.size)] }
            .distinct()
        val perBank = SAMPLE_GLOSSARIES / picks.size
        return picks.flatMap { entry ->
            // Glossaries only (not whole rows), so a sample bank costs little memory.
            val glossaries = mutableListOf<String>()
            eachRow(zip, entry) { row -> row.getOrNull(5)?.let { glossaries += it.toString() } }
            val step = maxOf(1, glossaries.size / perBank)
            glossaries.indices.step(step).take(perBank).map { glossaries[it] }
        }
    }

    /**
     * Streams a bank's rows one at a time instead of parsing the whole file into one JSON tree:
     * single-bank dictionaries (JPDB's frequency list is one 31 MB `term_meta_bank_1.json`)
     * would otherwise need several hundred MB of heap, more than an Android app gets.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private inline fun eachRow(zip: ZipFile, entry: java.util.zip.ZipEntry, onRow: (JsonArray) -> Unit) {
        zip.getInputStream(entry).buffered().use { stream ->
            // Creating the sequence already reads the opening '[', so it can throw too.
            val rows = try {
                Json.decodeToSequence(stream, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).iterator()
            } catch (e: SerializationException) {
                throw invalidBank(entry, e)
            }
            var i = 0
            while (true) {
                val row = try {
                    if (!rows.hasNext()) break
                    rows.next()
                } catch (e: SerializationException) {
                    throw invalidBank(entry, e)
                }
                try {
                    onRow(row.jsonArray)
                } catch (e: DictionaryImportException) {
                    throw e
                } catch (e: Exception) {
                    throw DictionaryImportException("${entry.name}[$i]: malformed row: ${e.message}", e)
                }
                i++
            }
        }
    }

    private fun invalidBank(entry: java.util.zip.ZipEntry, e: SerializationException) =
        DictionaryImportException("${entry.name}: invalid JSON (expected an array of rows): ${e.message}", e)

    private fun parse(bytes: ByteArray): JsonElement =
        try {
            Json.parseToJsonElement(bytes.decodeToString())
        } catch (e: Exception) {
            throw DictionaryImportException("Invalid JSON: ${e.message}", e)
        }

    companion object {
        private const val SAMPLE_BANKS = 4
        private const val SAMPLE_GLOSSARIES = 512
        private val BANK_RE = Regex("""(term_bank|term_meta_bank|tag_bank)_(\d+)\.json""")

        fun parseIndex(json: JsonElement): DictionaryIndex {
            val o = json as? JsonObject ?: throw DictionaryImportException("index.json: expected an object")
            fun str(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val title = str("title") ?: throw DictionaryImportException("index.json: missing title")
            val revision = str("revision") ?: throw DictionaryImportException("index.json: missing revision")
            val format = ((o["format"] ?: o["version"]) as? JsonPrimitive)?.intOrNull
                ?: throw DictionaryImportException("index.json: missing format")
            if (format != 3) throw DictionaryImportException("$title: unsupported dictionary format $format (only 3 is supported)")
            return DictionaryIndex(
                title = title,
                revision = revision,
                format = format,
                sequenced = (o["sequenced"] as? JsonPrimitive)?.booleanOrNull ?: false,
                author = str("author"),
                url = str("url"),
                description = str("description"),
                attribution = str("attribution"),
                sourceLanguage = str("sourceLanguage"),
                targetLanguage = str("targetLanguage"),
                frequencyMode = str("frequencyMode"),
                isUpdatable = (o["isUpdatable"] as? JsonPrimitive)?.booleanOrNull ?: false,
                indexUrl = str("indexUrl"),
                downloadUrl = str("downloadUrl"),
            )
        }

        /** `[expression, reading, definitionTags, rules, score, glossary[], sequence, termTags]` */
        fun parseTerm(row: JsonArray): TermRecord {
            val expression = row.string(0)!!
            val glossary = row[5] as? JsonArray ?: throw IllegalArgumentException("glossary is not an array")
            return TermRecord(
                expression = expression,
                reading = row.string(1).orEmpty().ifEmpty { expression },
                definitionTags = row.string(2),
                rules = row.string(3).orEmpty(),
                score = (row.getOrNull(4) as? JsonPrimitive)?.intOrNull ?: 0,
                glossaryJson = glossary.toString(),
                sequence = (row.getOrNull(6) as? JsonPrimitive)?.longOrNull,
                termTags = row.string(7),
            )
        }

        /** `[expression, mode, data]` */
        fun parseTermMeta(row: JsonArray) = TermMetaRecord(
            expression = row.string(0)!!,
            mode = row.string(1)!!,
            dataJson = row[2].toString(),
        )

        /** `[name, category, order, notes, score]` */
        fun parseTag(row: JsonArray) = TagRecord(
            name = row.string(0)!!,
            category = row.string(1).orEmpty(),
            order = (row.getOrNull(2) as? JsonPrimitive)?.intOrNull ?: 0,
            notes = row.string(3).orEmpty(),
            score = (row.getOrNull(4) as? JsonPrimitive)?.intOrNull ?: 0,
        )

        private fun JsonArray.string(i: Int): String? = when (val v = getOrNull(i)) {
            null, JsonNull -> null
            is JsonPrimitive -> v.contentOrNull
            else -> throw IllegalArgumentException("field $i is not a string")
        }
    }
}
