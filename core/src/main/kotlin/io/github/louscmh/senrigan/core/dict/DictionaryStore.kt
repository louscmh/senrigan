package io.github.louscmh.senrigan.core.dict

/**
 * Dictionary storage. Lookup and import code only see this interface; the one real
 * implementation is [SqlDictionaryStore].
 */
interface DictionaryStore {
    /** All dictionaries, highest priority first. */
    fun dictionaries(): List<DictionaryInfo>

    /**
     * Imports a dictionary atomically. If one with the same title exists it is replaced
     * (same id, priority and enabled flag; new revision and contents). If [write] throws,
     * nothing changes.
     *
     * [glossarySamples] are representative glossary JSON strings from this dictionary; the
     * store may use them to tune compression (see [GlossaryCodec]). Empty = no tuning.
     */
    fun replaceDictionary(
        index: DictionaryIndex,
        glossarySamples: List<String> = emptyList(),
        write: (DictionaryWriter) -> Unit,
    ): DictionaryInfo

    /** Deletes one dictionary and all its rows. Returns false if [id] doesn't exist. */
    fun deleteDictionary(id: Long): Boolean

    /** Sets priority from list position (first = highest). Must list every dictionary id exactly once. */
    fun setPriorityOrder(ids: List<Long>)

    fun setEnabled(id: Long, enabled: Boolean)

    /** Terms from enabled dictionaries whose expression or reading exactly equals one of [texts]. */
    fun findTerms(texts: Collection<String>): List<StoredTerm>

    /** Term meta (frequency, pitch, …) for [expressions] from the given dictionaries. */
    fun findTermMeta(expressions: Collection<String>, dictionaryIds: Collection<Long>): List<StoredTermMeta>

    /** Tag definitions by name for one dictionary. */
    fun findTags(dictionaryId: Long, names: Collection<String>): List<TagRecord>

    /** The dictionary's styles.css as imported, or null if it has none. */
    fun styles(dictionaryId: Long): String? = null

    /** Reclaims space left by deleted or replaced dictionaries. Slow; run it after deletes, not per lookup. */
    fun compact()
}

/** Receives a dictionary's rows during [DictionaryStore.replaceDictionary]. */
interface DictionaryWriter {
    /** The dictionary's styles.css (Yomitan applies it to the dictionary's content, also on cards). */
    fun setStyles(css: String) = Unit
    fun addTerm(term: TermRecord)
    fun addTermMeta(meta: TermMetaRecord)
    fun addTag(tag: TagRecord)
}
