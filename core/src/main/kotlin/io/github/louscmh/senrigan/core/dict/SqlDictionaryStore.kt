package io.github.louscmh.senrigan.core.dict

import io.github.louscmh.senrigan.core.db.SqlCursor
import io.github.louscmh.senrigan.core.db.SqlDriver
import io.github.louscmh.senrigan.core.db.execute
import java.util.concurrent.ConcurrentHashMap

/**
 * [DictionaryStore] on SQLite via [SqlDriver]. Terms are always read through the
 * `expression` / `reading` indexes; the only things cached in RAM are one 32 KB glossary
 * preset per dictionary. Glossaries are stored compressed ([GlossaryCodec]) and decoded
 * back to the exact source JSON on read.
 */
class SqlDictionaryStore(
    private val db: SqlDriver,
    private val clock: () -> Long = System::currentTimeMillis,
) : DictionaryStore {

    /** Decoders by dictionary id; decoding is stateless, so these are shared across threads. */
    private val codecs = ConcurrentHashMap<Long, GlossaryCodec>()

    init {
        val version = db.query("PRAGMA user_version") { it.getLong(0) }.first()
        val hasTables = db.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'terms'") { it.getLong(0) }.first() > 0
        when {
            version == SCHEMA_VERSION.toLong() -> Unit
            version == 0L && !hasTables -> db.transaction {
                SCHEMA.forEach { db.execute(it) }
                db.execute("PRAGMA user_version = $SCHEMA_VERSION")
            }
            // Older schemas are migrated in place, one step at a time, keeping the dictionaries.
            version in MIGRATIONS.keys -> db.transaction {
                for (from in version until SCHEMA_VERSION.toLong()) MIGRATIONS.getValue(from).forEach { db.execute(it) }
                db.execute("PRAGMA user_version = $SCHEMA_VERSION")
            }
            else -> throw IllegalStateException("Dictionary database has schema v$version, expected v$SCHEMA_VERSION; delete it and re-import")
        }
    }

    private fun codec(dictId: Long): GlossaryCodec = codecs.getOrPut(dictId) {
        val preset = db.query("SELECT glossary_preset FROM dictionaries WHERE id = ?", listOf(dictId)) { it.getBlob(0) }.firstOrNull()
        GlossaryCodec(preset)
    }

    override fun dictionaries(): List<DictionaryInfo> =
        db.query("SELECT $DICT_COLUMNS FROM dictionaries ORDER BY priority, id", mapper = ::readDictionary)

    private fun dictionary(id: Long): DictionaryInfo? =
        db.query("SELECT $DICT_COLUMNS FROM dictionaries WHERE id = ?", listOf(id), ::readDictionary).firstOrNull()

    override fun replaceDictionary(
        index: DictionaryIndex,
        glossarySamples: List<String>,
        write: (DictionaryWriter) -> Unit,
    ): DictionaryInfo = try {
        db.transaction {
            val existing = replaced(index)?.let { oldId ->
                db.query("SELECT id, priority, enabled FROM dictionaries WHERE id = ?", listOf(oldId)) {
                    Triple(it.getLong(0), it.getLong(1).toInt(), it.getLong(2) != 0L)
                }.first()
            }

            val id: Long
            val priority: Int
            val enabled: Boolean
            if (existing != null) {
                id = existing.first
                priority = existing.second
                enabled = existing.third
                deleteRows(id)
            } else {
                id = db.query("SELECT COALESCE(MAX(id), 0) + 1 FROM dictionaries") { it.getLong(0) }.first()
                priority = defaultPriority(index.title)
                db.execute("UPDATE dictionaries SET priority = priority + 1 WHERE priority >= ?", listOf(priority))
                enabled = true
            }
            val preset = GlossaryCodec.buildPreset(glossarySamples)

            db.execute(
                """INSERT INTO dictionaries (id, title, revision, format, sequenced, author, url, description,
                   attribution, source_language, target_language, frequency_mode, imported_at, priority, enabled,
                   glossary_preset, term_count, term_meta_count, tag_count, is_updatable, index_url, download_url)
                   VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,0,0,?,?,?)""",
                listOf(
                    id, index.title, index.revision, index.format, index.sequenced, index.author, index.url,
                    index.description, index.attribution, index.sourceLanguage, index.targetLanguage,
                    index.frequencyMode, clock(), priority, enabled, preset,
                    index.isUpdatable, index.indexUrl, index.downloadUrl,
                ),
            )

            val writer = SqlWriter(id, GlossaryCodec(preset))
            try {
                write(writer)
            } finally {
                writer.close()
            }
            db.execute(
                "UPDATE dictionaries SET term_count = ?, term_meta_count = ?, tag_count = ? WHERE id = ?",
                listOf(writer.terms, writer.metas, writer.tags, id),
            )
            dictionary(id)!!
        }
    } finally {
        codecs.clear() // the dictionary's preset may have changed (or the import rolled back)
    }

    private inner class SqlWriter(private val dictId: Long, private val codec: GlossaryCodec) : DictionaryWriter, AutoCloseable {
        private val insertTerm = db.prepare(
            """INSERT INTO terms (dict_id, expression, reading, definition_tags, rules, score, glossary, sequence,
               term_tags) VALUES (?,?,?,?,?,?,?,?,?)""",
        )
        private val insertMeta = db.prepare("INSERT INTO term_meta (dict_id, expression, mode, data) VALUES (?,?,?,?)")
        private val insertTag = db.prepare(
            "INSERT INTO tags (dict_id, name, category, sort_order, notes, score) VALUES (?,?,?,?,?,?)",
        )
        var terms = 0
        var metas = 0
        var tags = 0

        override fun addTerm(term: TermRecord) {
            insertTerm.execute(
                dictId, term.expression, term.reading, term.definitionTags, term.rules, term.score,
                codec.encode(term.glossaryJson), term.sequence, term.termTags,
            )
            terms++
        }

        override fun addTermMeta(meta: TermMetaRecord) {
            insertMeta.execute(dictId, meta.expression, meta.mode, meta.dataJson)
            metas++
        }

        override fun setStyles(css: String) {
            db.execute("INSERT OR REPLACE INTO dictionary_styles (dict_id, css) VALUES (?, ?)", listOf(dictId, css))
        }

        override fun addTag(tag: TagRecord) {
            insertTag.execute(dictId, tag.name, tag.category, tag.order, tag.notes, tag.score)
            tags++
        }

        override fun close() {
            insertTerm.close()
            insertMeta.close()
            insertTag.close()
        }
    }

    private fun deleteRows(id: Long) {
        db.execute("DELETE FROM terms WHERE dict_id = ?", listOf(id))
        db.execute("DELETE FROM term_meta WHERE dict_id = ?", listOf(id))
        db.execute("DELETE FROM dictionary_styles WHERE dict_id = ?", listOf(id))
        db.execute("DELETE FROM tags WHERE dict_id = ?", listOf(id))
        db.execute("DELETE FROM dictionaries WHERE id = ?", listOf(id))
    }

    /**
     * The installed dictionary that [index] replaces, if any: the one with the same update address
     * ([DictionaryIndex.indexUrl]), else the same title, else the same series, i.e. the same
     * title without its trailing `[...]` (many titles carry their build date, "JMdict
     * [2026-12-08]") and the same author, when exactly one installed dictionary matches. So a
     * newer build of a dictionary replaces the old one, keeping its place and on/off setting,
     * whether it comes from an update, a download or a file.
     */
    private fun replaced(index: DictionaryIndex): Long? {
        index.indexUrl?.let { url ->
            db.query("SELECT id FROM dictionaries WHERE index_url = ?", listOf(url)) { it.getLong(0) }.firstOrNull()?.let { return it }
        }
        db.query("SELECT id FROM dictionaries WHERE title = ?", listOf(index.title)) { it.getLong(0) }.firstOrNull()?.let { return it }
        val series = seriesTitle(index.title).takeIf { it != index.title } ?: return null
        return dictionaries()
            .filter { seriesTitle(it.title) == series && it.index.author == index.author }
            .singleOrNull()?.id
    }

    /**
     * Where a newly imported dictionary goes in the priority list (0 = first). New dictionaries go
     * to the bottom, except that Jitendex goes just above the first installed JMdict: with both
     * installed, Jitendex comes first by default, whichever was imported first (design/panel.md ›
     * Dictionary order). Priorities are kept 0..n-1, so the result is also the insert position.
     */
    private fun defaultPriority(title: String): Int {
        val ordered = dictionaries()
        if (isJitendex(title)) {
            ordered.indexOfFirst { isJmdict(it.title) }.takeIf { it >= 0 }?.let { return ordered[it].priority }
        }
        return ordered.size
    }

    override fun deleteDictionary(id: Long): Boolean = db.transaction {
        if (dictionary(id) == null) return@transaction false
        deleteRows(id)
        codecs.remove(id)
        // Close the gap so priorities stay 0..n-1.
        val remaining = dictionaries().map { it.id }
        remaining.forEachIndexed { i, dictId -> db.execute("UPDATE dictionaries SET priority = ? WHERE id = ?", listOf(i, dictId)) }
        true
    }

    override fun setPriorityOrder(ids: List<Long>) = db.transaction {
        val all = dictionaries().map { it.id }.toSet()
        require(ids.size == all.size && ids.toSet() == all) { "Priority order must list every dictionary once: $ids vs $all" }
        ids.forEachIndexed { i, id -> db.execute("UPDATE dictionaries SET priority = ? WHERE id = ?", listOf(i, id)) }
    }

    override fun setEnabled(id: Long, enabled: Boolean) {
        db.execute("UPDATE dictionaries SET enabled = ? WHERE id = ?", listOf(enabled, id))
    }

    override fun findTerms(texts: Collection<String>): List<StoredTerm> {
        if (texts.isEmpty()) return emptyList()
        val enabled = db.query("SELECT id FROM dictionaries WHERE enabled = 1") { it.getLong(0) }.toSet()
        if (enabled.isEmpty()) return emptyList()
        val seen = HashSet<Long>()
        val out = ArrayList<StoredTerm>()
        // Two indexed IN-lookups rather than one OR, so SQLite uses both indexes predictably.
        // Disabled dictionaries are filtered here instead of in SQL to keep the plan index-only.
        for (chunk in texts.distinct().chunked(MAX_ARGS)) {
            val placeholders = chunk.joinToString(",") { "?" }
            for (column in listOf("expression", "reading")) {
                db.query("SELECT $TERM_COLUMNS FROM terms WHERE $column IN ($placeholders)", chunk, ::readTerm)
                    .forEach { if (it.dictionaryId in enabled && seen.add(it.id)) out += it }
            }
        }
        return out
    }

    override fun findTermMeta(expressions: Collection<String>, dictionaryIds: Collection<Long>): List<StoredTermMeta> {
        if (expressions.isEmpty() || dictionaryIds.isEmpty()) return emptyList()
        val dictSet = dictionaryIds.toSet()
        return expressions.distinct().chunked(MAX_ARGS).flatMap { chunk ->
            db.query(
                "SELECT dict_id, expression, mode, data FROM term_meta WHERE expression IN (${chunk.joinToString(",") { "?" }})",
                chunk,
            ) { StoredTermMeta(it.getLong(0), TermMetaRecord(it.getString(1)!!, it.getString(2)!!, it.getString(3)!!)) }
                .filter { it.dictionaryId in dictSet }
        }
    }

    override fun findTags(dictionaryId: Long, names: Collection<String>): List<TagRecord> {
        if (names.isEmpty()) return emptyList()
        return names.distinct().chunked(MAX_ARGS).flatMap { chunk ->
            db.query(
                "SELECT name, category, sort_order, notes, score FROM tags WHERE dict_id = ? AND name IN (${chunk.joinToString(",") { "?" }})",
                listOf<Any?>(dictionaryId) + chunk,
            ) { TagRecord(it.getString(0)!!, it.getString(1)!!, it.getLong(2).toInt(), it.getString(3)!!, it.getLong(4).toInt()) }
        }
    }

    override fun styles(dictionaryId: Long): String? =
        db.query("SELECT css FROM dictionary_styles WHERE dict_id = ?", listOf(dictionaryId)) { it.getString(0) }.firstOrNull()

    override fun compact() {
        db.execute("VACUUM")
        // In WAL mode VACUUM writes the whole new file into the -wal first; fold it back into the
        // database and shrink the -wal to zero, or it sits on disk as a second copy.
        db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
    }

    private fun readDictionary(c: SqlCursor) = DictionaryInfo(
        id = c.getLong(0),
        index = DictionaryIndex(
            title = c.getString(1)!!,
            revision = c.getString(2)!!,
            format = c.getLong(3).toInt(),
            sequenced = c.getLong(4) != 0L,
            author = c.getString(5),
            url = c.getString(6),
            description = c.getString(7),
            attribution = c.getString(8),
            sourceLanguage = c.getString(9),
            targetLanguage = c.getString(10),
            frequencyMode = c.getString(11),
            isUpdatable = c.getLong(18) != 0L,
            indexUrl = c.getString(19),
            downloadUrl = c.getString(20),
        ),
        importedAtMillis = c.getLong(12),
        priority = c.getLong(13).toInt(),
        enabled = c.getLong(14) != 0L,
        termCount = c.getLong(15).toInt(),
        termMetaCount = c.getLong(16).toInt(),
        tagCount = c.getLong(17).toInt(),
    )

    private fun readTerm(c: SqlCursor) = StoredTerm(
        id = c.getLong(0),
        dictionaryId = c.getLong(1),
        record = TermRecord(
            expression = c.getString(2)!!,
            reading = c.getString(3)!!,
            definitionTags = c.getString(4),
            rules = c.getString(5)!!,
            score = c.getLong(6).toInt(),
            glossaryJson = codec(c.getLong(1)).decode(c.getBlob(7)!!),
            sequence = c.getLongOrNull(8),
            termTags = c.getString(9),
        ),
    )

    private companion object {
        /** Stays under SQLite's old 999 bound-parameter limit (Android API 30 ships SQLite 3.28). */
        const val MAX_ARGS = 500

        // Titles as the dictionaries ship them: "Jitendex.org [2026-11-23]", "JMdict [2026-11-26]",
        // "JMdict (English)".
        fun isJitendex(title: String) = title.contains("jitendex", ignoreCase = true)
        fun isJmdict(title: String) = title.contains("jmdict", ignoreCase = true)

        /**
         * Bump when the schema changes, and add a step to [MIGRATIONS] (no resets: the user's
         * dictionaries, order and settings are kept). v2: glossaries compressed as BLOBs with a
         * per-dictionary preset. v3: dictionary_styles (styles.css per dictionary). v4: the
         * update address from index.json (is_updatable, index_url, download_url).
         */
        const val SCHEMA_VERSION = 4

        /**
         * Statements that take a database from version `key` to `key + 1`, run in one transaction
         * with any later steps. Dictionaries imported before v4 keep null update addresses: the
         * database never stored their index.json, so there is nothing to fill them from.
         */
        val MIGRATIONS: Map<Long, List<String>> = mapOf(
            2L to listOf(STYLES_TABLE),
            3L to listOf(
                "ALTER TABLE dictionaries ADD COLUMN is_updatable INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE dictionaries ADD COLUMN index_url TEXT",
                "ALTER TABLE dictionaries ADD COLUMN download_url TEXT",
            ),
        )

        const val STYLES_TABLE = """CREATE TABLE IF NOT EXISTS dictionary_styles (
                dict_id INTEGER PRIMARY KEY,
                css TEXT NOT NULL)"""

        const val DICT_COLUMNS = "id, title, revision, format, sequenced, author, url, description, attribution, " +
            "source_language, target_language, frequency_mode, imported_at, priority, enabled, " +
            "term_count, term_meta_count, tag_count, is_updatable, index_url, download_url"
        const val TERM_COLUMNS = "id, dict_id, expression, reading, definition_tags, rules, score, glossary, sequence, term_tags"

        val SCHEMA = listOf(
            """CREATE TABLE IF NOT EXISTS dictionaries (
                id INTEGER PRIMARY KEY,
                title TEXT NOT NULL UNIQUE,
                revision TEXT NOT NULL,
                format INTEGER NOT NULL,
                sequenced INTEGER NOT NULL,
                author TEXT, url TEXT, description TEXT, attribution TEXT,
                source_language TEXT, target_language TEXT, frequency_mode TEXT,
                imported_at INTEGER NOT NULL,
                priority INTEGER NOT NULL,
                enabled INTEGER NOT NULL,
                glossary_preset BLOB,
                term_count INTEGER NOT NULL,
                term_meta_count INTEGER NOT NULL,
                tag_count INTEGER NOT NULL,
                is_updatable INTEGER NOT NULL DEFAULT 0,
                index_url TEXT,
                download_url TEXT)""",
            """CREATE TABLE IF NOT EXISTS terms (
                id INTEGER PRIMARY KEY,
                dict_id INTEGER NOT NULL,
                expression TEXT NOT NULL,
                reading TEXT NOT NULL,
                definition_tags TEXT,
                rules TEXT NOT NULL,
                score INTEGER NOT NULL,
                glossary BLOB NOT NULL,
                sequence INTEGER,
                term_tags TEXT)""",
            "CREATE INDEX IF NOT EXISTS terms_expression ON terms (expression)",
            "CREATE INDEX IF NOT EXISTS terms_reading ON terms (reading)",
            "CREATE INDEX IF NOT EXISTS terms_dict ON terms (dict_id)",
            """CREATE TABLE IF NOT EXISTS term_meta (
                id INTEGER PRIMARY KEY,
                dict_id INTEGER NOT NULL,
                expression TEXT NOT NULL,
                mode TEXT NOT NULL,
                data TEXT NOT NULL)""",
            "CREATE INDEX IF NOT EXISTS term_meta_expression ON term_meta (expression)",
            "CREATE INDEX IF NOT EXISTS term_meta_dict ON term_meta (dict_id)",
            """CREATE TABLE IF NOT EXISTS tags (
                id INTEGER PRIMARY KEY,
                dict_id INTEGER NOT NULL,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                notes TEXT NOT NULL,
                score INTEGER NOT NULL)""",
            "CREATE INDEX IF NOT EXISTS tags_dict_name ON tags (dict_id, name)",
            STYLES_TABLE,
        )
    }
}
