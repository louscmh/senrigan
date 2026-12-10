package io.github.louscmh.senrigan.core.dict

/** A title without a trailing `[...]` (often the build date): "JMdict [2026-12-08]" → "JMdict". */
fun seriesTitle(title: String): String = title.replace(SERIES_SUFFIX, "")

private val SERIES_SUFFIX = Regex("""\s*\[[^\]]*]\s*$""")

/** Contents of a Yomitan dictionary's `index.json`. */
data class DictionaryIndex(
    val title: String,
    val revision: String,
    val format: Int,
    val sequenced: Boolean = false,
    val author: String? = null,
    val url: String? = null,
    val description: String? = null,
    val attribution: String? = null,
    val sourceLanguage: String? = null,
    val targetLanguage: String? = null,
    /** "rank-based" (lower = more common) or "occurrence-based" (higher = more common), for frequency dictionaries. */
    val frequencyMode: String? = null,
    /** The dictionary can be updated from [indexUrl] (a newer index.json) and [downloadUrl] (its zip). */
    val isUpdatable: Boolean = false,
    val indexUrl: String? = null,
    val downloadUrl: String? = null,
)

/** An imported dictionary plus the user's settings for it. */
data class DictionaryInfo(
    val id: Long,
    val index: DictionaryIndex,
    /** 0 = highest priority. */
    val priority: Int,
    val enabled: Boolean,
    val termCount: Int,
    val termMetaCount: Int,
    val tagCount: Int,
    val importedAtMillis: Long,
) {
    val title: String get() = index.title
}

/** One row of a `term_bank_*.json` (format 3). */
data class TermRecord(
    val expression: String,
    /** Never empty: an empty reading in the source means "same as expression". */
    val reading: String,
    val definitionTags: String?,
    /** Space-separated parts of speech used for deinflection matching, e.g. "v1", "v5", "adj-i". */
    val rules: String,
    val score: Int,
    /** The glossary array exactly as in the source: strings and/or structured-content objects. */
    val glossaryJson: String,
    val sequence: Long?,
    val termTags: String?,
)

/** One row of a `term_meta_bank_*.json`: mode is "freq", "pitch" or "ipa"; data kept as raw JSON. */
data class TermMetaRecord(val expression: String, val mode: String, val dataJson: String)

/** One row of a `tag_bank_*.json`. */
data class TagRecord(val name: String, val category: String, val order: Int, val notes: String, val score: Int)

/** A term row read back from the store. */
data class StoredTerm(
    val id: Long,
    val dictionaryId: Long,
    val record: TermRecord,
)

data class StoredTermMeta(val dictionaryId: Long, val record: TermMetaRecord)

class DictionaryImportException(message: String, cause: Throwable? = null) : Exception(message, cause)
