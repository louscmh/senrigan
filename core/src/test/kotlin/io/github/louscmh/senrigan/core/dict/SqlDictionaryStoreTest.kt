package io.github.louscmh.senrigan.core.dict

import io.github.louscmh.senrigan.core.testing.Fixtures
import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SqlDictionaryStoreTest {
    @TempDir
    lateinit var tmp: File

    private val db = JdbcSqlDriver.inMemory()
    private val store = SqlDictionaryStore(db)
    private val importer = DictionaryImporter(store)

    @AfterEach
    fun close() = db.close()

    private fun import(name: String, indexTransform: (String) -> String = { it }) =
        importer.import(Fixtures.zip(name, tmp, indexTransform))

    private fun count(table: String, dictId: Long? = null): Long =
        if (dictId == null) db.query("SELECT COUNT(*) FROM $table") { it.getLong(0) }.single()
        else db.query("SELECT COUNT(*) FROM $table WHERE dict_id = ?", listOf(dictId)) { it.getLong(0) }.single()

    @Test
    fun `imports index metadata and counts`() {
        val jmdict = import(Fixtures.MINI_JMDICT)
        val jitendex = import(Fixtures.MINI_JITENDEX)

        assertEquals("Mini JMdict", jmdict.title)
        assertEquals("jmdict-test-1", jmdict.index.revision)
        assertEquals(29, jmdict.termCount)
        assertEquals(6, jmdict.tagCount)
        assertEquals(0, jmdict.termMetaCount)
        assertEquals(7, jitendex.termCount)
        assertEquals(5, jitendex.termMetaCount)
        assertEquals("rank-based", jitendex.index.frequencyMode)

        // Enabled; Jitendex is placed above JMdict (see the dictionary-order test).
        assertEquals(listOf("Mini Jitendex" to 0, "Mini JMdict" to 1), store.dictionaries().map { it.title to it.priority })
        assertTrue(store.dictionaries().all { it.enabled })
    }

    @Test
    fun `Jitendex comes before JMdict by default whatever the import order`() {
        fun order() = store.dictionaries().map { it.title to it.priority }

        // JMdict first, then Jitendex: Jitendex is inserted above it.
        import(Fixtures.MINI_JMDICT)
        import(Fixtures.MINI_JITENDEX)
        assertEquals(listOf("Mini Jitendex" to 0, "Mini JMdict" to 1), order())

        // Other dictionaries go to the bottom, after both.
        import(Fixtures.MINI_JMDICT) { it.replace("Mini JMdict", "Other dict") }
        assertEquals(listOf("Mini Jitendex" to 0, "Mini JMdict" to 1, "Other dict" to 2), order())

        // Jitendex imported first, then JMdict: JMdict simply goes to the bottom.
        store.dictionaries().forEach { store.deleteDictionary(it.id) }
        import(Fixtures.MINI_JITENDEX)
        import(Fixtures.MINI_JMDICT)
        assertEquals(listOf("Mini Jitendex" to 0, "Mini JMdict" to 1), order())

        // Jitendex after a non-JMdict dictionary and JMdict: above JMdict only.
        store.dictionaries().forEach { store.deleteDictionary(it.id) }
        import(Fixtures.MINI_JMDICT) { it.replace("Mini JMdict", "Other dict") }
        import(Fixtures.MINI_JMDICT)
        import(Fixtures.MINI_JITENDEX)
        assertEquals(listOf("Other dict" to 0, "Mini Jitendex" to 1, "Mini JMdict" to 2), order())

        // A re-import keeps the priority the dictionary has (the user's order wins later).
        store.setPriorityOrder(store.dictionaries().reversed().map { it.id })
        import(Fixtures.MINI_JITENDEX) { it.replace("\"revision\": \"", "\"revision\": \"2-") }
        assertEquals(listOf("Mini JMdict" to 0, "Mini Jitendex" to 1, "Other dict" to 2), order())
    }

    @Test
    fun `import reports progress once per bank`() {
        val calls = mutableListOf<Pair<Int, Int>>()
        importer.import(Fixtures.zip("mini-jmdict", tmp)) { done, total -> calls += done to total }
        val total = calls.first().second
        assertTrue(total > 0)
        assertEquals((0..total).map { it to total }, calls)
    }

    @Test
    fun `empty reading is stored as the expression`() {
        import(Fixtures.MINI_JMDICT)
        val tv = store.findTerms(listOf("テレビ")).single()
        assertEquals("テレビ", tv.record.reading)
    }

    @Test
    fun `plain and structured glossaries are kept as raw JSON`() {
        import(Fixtures.MINI_JMDICT)
        import(Fixtures.MINI_JITENDEX)
        val (plain, structured) = store.findTerms(listOf("食べる")).partition { it.dictionaryId == 1L }

        assertEquals("""["to eat"]""", plain.single().record.glossaryJson)

        val json = Json.parseToJsonElement(structured.single().record.glossaryJson).jsonArray
        val first = json.first().jsonObject
        assertEquals("structured-content", first["type"]!!.jsonPrimitive.content)
        // Byte-for-byte equal to the source element (compact form).
        val source = Json.parseToJsonElement(File(Fixtures.dictionaryDir(Fixtures.MINI_JITENDEX), "term_bank_1.json").readText())
            .jsonArray.first { it.jsonArray[0].jsonPrimitive.content == "食べる" }.jsonArray[5]
        assertEquals(source.toString(), structured.single().record.glossaryJson)
    }

    @Test
    fun `glossaries are stored compressed with a per-dictionary preset`() {
        val jitendex = import(Fixtures.MINI_JITENDEX)
        val preset = db.query("SELECT glossary_preset FROM dictionaries WHERE id = ?", listOf(jitendex.id)) { it.getBlob(0) }.single()
        assertTrue(preset!!.isNotEmpty())

        val (stored, json) = db.query("SELECT glossary FROM terms WHERE expression = '食べる'") { it.getBlob(0)!! }.single() to
            store.findTerms(listOf("食べる")).single().record.glossaryJson
        assertEquals(1, stored[0].toInt()) // DEFLATE
        assertTrue(stored.size * 2 < json.encodeToByteArray().size) { "${stored.size} vs ${json.length}" }
    }

    @Test
    fun `refuses a database with an unknown schema version`() {
        db.execute("PRAGMA user_version = 1")
        val e = assertThrows<IllegalStateException> { SqlDictionaryStore(db) }
        assertTrue("re-import" in e.message!!)
    }

    @Test
    fun `styles css is stored per dictionary and replaced on re-import`() {
        val jitendex = import(Fixtures.MINI_JITENDEX)
        val jmdict = import(Fixtures.MINI_JMDICT)
        assertTrue(store.styles(jitendex.id)!!.contains("span[data-sc-class=\"tag\"]"))
        assertEquals(null, store.styles(jmdict.id))
        import(Fixtures.MINI_JITENDEX) { it.replace("\"revision\": \"", "\"revision\": \"2-") }
        assertEquals(1L, count("dictionary_styles"))
        store.deleteDictionary(jitendex.id)
        assertEquals(0L, count("dictionary_styles"))
    }

    @Test
    fun `a v2 database is upgraded in place, keeping its dictionaries`() {
        v3Database().use { old ->
            old.execute("DROP TABLE dictionary_styles")
            old.execute("PRAGMA user_version = 2")
            val reopened = SqlDictionaryStore(old)
            assertEquals(4L, old.query("PRAGMA user_version") { it.getLong(0) }.single())
            assertEquals("""["to eat"]""", reopened.findTerms(listOf("食べる")).single().record.glossaryJson)
            assertEquals(null, reopened.styles(1L))
        }
    }

    /** A database as v0.1.0–v0.1.2 left it (schema v3, frozen in schema/v3.sql), with two dictionaries. */
    private fun v3Database(): JdbcSqlDriver {
        val old = JdbcSqlDriver.inMemory()
        val sql = javaClass.getResource("/schema/v3.sql")!!.readText()
        sql.lines().filterNot { it.startsWith("--") }.joinToString("\n").split(";").map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { old.execute(it) }
        val insert = """INSERT INTO dictionaries (id, title, revision, format, sequenced, author, url, description,
            attribution, source_language, target_language, frequency_mode, imported_at, priority, enabled,
            glossary_preset, term_count, term_meta_count, tag_count) VALUES (?,?,?,3,1,?,NULL,NULL,NULL,NULL,NULL,NULL,1,?,?,NULL,?,0,0)"""
        old.execute(insert, listOf(1L, "JMdict [2026-11-26]", "JMdict.2026-11-26", "yomitan-import", 1L, 1L, 1L))
        old.execute(insert, listOf(2L, "Jitendex.org [2026-11-23]", "2026.11.23.0", "Stephen Kraus", 0L, 0L, 0L))
        old.execute(
            "INSERT INTO terms (dict_id, expression, reading, rules, score, glossary) VALUES (1, '食べる', 'たべる', 'v1', 0, ?)",
            listOf(GlossaryCodec(null).encode("[\"to eat\"]")),
        )
        return old
    }

    @Test
    fun `a v3 database is migrated to v4 in place, keeping dictionaries, order and settings`() {
        v3Database().use { old ->
            val migrated = SqlDictionaryStore(old)
            assertEquals(4L, old.query("PRAGMA user_version") { it.getLong(0) }.single())
            val dicts = migrated.dictionaries()
            assertEquals(listOf("Jitendex.org [2026-11-23]" to 0, "JMdict [2026-11-26]" to 1), dicts.map { it.title to it.priority })
            assertEquals(listOf(false, true), dicts.map { it.enabled })
            // index.json was never stored, so there is nothing to backfill the update address from.
            assertTrue(dicts.all { !it.index.isUpdatable && it.index.indexUrl == null && it.index.downloadUrl == null })
            assertEquals("""["to eat"]""", migrated.findTerms(listOf("食べる")).single().record.glossaryJson)
            // Reopening the migrated database leaves it as it is.
            assertEquals(dicts, SqlDictionaryStore(old).dictionaries())
        }
    }

    @Test
    fun `a newer build of a migrated dictionary replaces it and stores its update address`() {
        v3Database().use { old ->
            val migrated = SqlDictionaryStore(old)
            val url = "https://example.org/JMdict_english_with_examples.json"
            val updated = DictionaryImporter(migrated).import(Fixtures.zip(Fixtures.MINI_JMDICT, tmp) {
                it.replace("\"Mini JMdict\"", "\"JMdict [2026-12-08]\"").replace("senrigan tests", "yomitan-import")
                    .replace("\"format\": 3", "\"format\": 3, \"isUpdatable\": true, \"indexUrl\": \"$url\", \"downloadUrl\": \"https://example.org/j.zip\"")
            })
            assertEquals(1L, updated.id)
            assertEquals(1, updated.priority)
            assertTrue(updated.enabled)
            assertFalse(migrated.dictionaries().first { it.id == 2L }.enabled)
            assertEquals(2, migrated.dictionaries().size)
            assertEquals(Triple(true, url, "https://example.org/j.zip"), updated.index.let { Triple(it.isUpdatable, it.indexUrl, it.downloadUrl) })

            // The next build is found by its update address, even under another title.
            val next = DictionaryImporter(migrated).import(Fixtures.zip(Fixtures.MINI_JMDICT, tmp) {
                it.replace("\"Mini JMdict\"", "\"JMdict (renamed)\"").replace("\"format\": 3", "\"format\": 3, \"indexUrl\": \"$url\"")
            })
            assertEquals(1L, next.id)
            assertEquals(2, migrated.dictionaries().size)
        }
    }

    @Test
    fun `a dictionary of another author with the same series title is added, not replaced`() {
        import(Fixtures.MINI_JMDICT) { it.replace("\"Mini JMdict\"", "\"Words [1]\"") }
        import(Fixtures.MINI_JMDICT) { it.replace("\"Mini JMdict\"", "\"Words [2]\"").replace("senrigan tests", "someone else") }
        assertEquals(2, store.dictionaries().size)
        import(Fixtures.MINI_JMDICT) { it.replace("\"Mini JMdict\"", "\"Words [3]\"") }
        assertEquals(listOf("Words [3]", "Words [2]"), store.dictionaries().map { it.title })
    }

    @Test
    fun `series titles drop a trailing bracket`() {
        assertEquals("JMdict", seriesTitle("JMdict [2026-12-08]"))
        assertEquals("Jitendex.org", seriesTitle("Jitendex.org [2026-11-23]"))
        assertEquals("JPDBv2㋕", seriesTitle("JPDBv2㋕"))
    }

    @Test
    fun `reopening an existing database keeps its data`() {
        import(Fixtures.MINI_JMDICT)
        val reopened = SqlDictionaryStore(db)
        assertEquals("""["to eat"]""", reopened.findTerms(listOf("食べる")).single().record.glossaryJson)
    }

    @Test
    fun `compact reclaims space after delete`() {
        val dbFile = File(tmp, "compact.db")
        JdbcSqlDriver.file(dbFile).use { fileDb ->
            val fileStore = SqlDictionaryStore(fileDb)
            val info = DictionaryImporter(fileStore).import(Fixtures.zip(Fixtures.MINI_JITENDEX, tmp))
            fileStore.deleteDictionary(info.id)
            fileStore.compact()
            val freePages = fileDb.query("PRAGMA freelist_count") { it.getLong(0) }.single()
            assertEquals(0L, freePages)
        }
    }

    @Test
    fun `re-import replaces instead of duplicating and keeps settings`() {
        val first = import(Fixtures.MINI_JMDICT)
        import(Fixtures.MINI_JITENDEX)
        store.setPriorityOrder(listOf(2L, 1L))
        store.setEnabled(first.id, false)
        val termsBefore = count("terms")

        val again = import(Fixtures.MINI_JMDICT) { it.replace("jmdict-test-1", "jmdict-test-2") }

        assertEquals(first.id, again.id)
        assertEquals("jmdict-test-2", again.index.revision)
        assertEquals(1, again.priority)
        assertFalse(again.enabled)
        assertEquals(2, store.dictionaries().size)
        assertEquals(termsBefore, count("terms"))
        assertEquals(29L, count("terms", first.id))
        assertEquals(6L, count("tags", first.id))
    }

    @Test
    fun `failed import leaves the previous version intact`() {
        val first = import(Fixtures.MINI_JMDICT)
        assertThrows<IllegalStateException> {
            store.replaceDictionary(first.index.copy(revision = "broken")) { w ->
                w.addTerm(TermRecord("壊", "こわ", null, "", 0, "[]", null, null))
                error("simulated failure halfway through")
            }
        }
        val after = store.dictionaries().single()
        assertEquals("jmdict-test-1", after.index.revision)
        assertEquals(29L, count("terms"))
    }

    @Test
    fun `delete removes one dictionary only`() {
        val jmdict = import(Fixtures.MINI_JMDICT)
        val jitendex = import(Fixtures.MINI_JITENDEX)

        assertTrue(store.deleteDictionary(jmdict.id))
        assertFalse(store.deleteDictionary(jmdict.id))

        assertEquals(listOf(jitendex.id), store.dictionaries().map { it.id })
        assertEquals(0, store.dictionaries().single().priority)
        assertEquals(0L, count("terms", jmdict.id))
        assertEquals(0L, count("tags", jmdict.id))
        assertEquals(7L, count("terms"))
        assertEquals(5L, count("term_meta"))
    }

    @Test
    fun `disabled dictionaries are excluded from term queries`() {
        val jmdict = import(Fixtures.MINI_JMDICT)
        import(Fixtures.MINI_JITENDEX)
        assertEquals(2, store.findTerms(listOf("食べる")).size)
        store.setEnabled(jmdict.id, false)
        assertEquals(listOf(2L), store.findTerms(listOf("食べる")).map { it.dictionaryId })
    }

    @Test
    fun `terms are found by expression or reading`() {
        import(Fixtures.MINI_JMDICT)
        assertEquals(setOf("生"), store.findTerms(listOf("なま")).map { it.record.expression }.toSet())
        assertEquals(2, store.findTerms(listOf("生")).size)
    }

    @Test
    fun `priority order must list every dictionary`() {
        import(Fixtures.MINI_JMDICT)
        import(Fixtures.MINI_JITENDEX)
        assertThrows<IllegalArgumentException> { store.setPriorityOrder(listOf(1L)) }
        store.setPriorityOrder(listOf(2L, 1L))
        assertEquals(listOf("Mini Jitendex", "Mini JMdict"), store.dictionaries().map { it.title })
    }

    @Test
    fun `tags and term meta are queryable`() {
        val jmdict = import(Fixtures.MINI_JMDICT)
        val jitendex = import(Fixtures.MINI_JITENDEX)
        assertEquals("Ichidan verb", store.findTags(jmdict.id, listOf("v1")).single().notes)
        val meta = store.findTermMeta(listOf("生", "日本語"), listOf(jitendex.id))
        assertEquals(listOf("freq", "freq", "pitch"), meta.map { it.record.mode }.sorted())
    }

    @Test
    fun `rejects unsupported formats and missing index`() {
        val e = assertThrows<DictionaryImportException> {
            import(Fixtures.MINI_JMDICT) { it.replace("\"format\": 3", "\"format\": 1") }
        }
        assertTrue("unsupported dictionary format 1" in e.message!!)

        val noIndex = File(tmp, "empty.zip").apply {
            java.util.zip.ZipOutputStream(outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("term_bank_1.json")); it.write("[]".toByteArray()) }
        }
        assertThrows<DictionaryImportException> { importer.import(noIndex) }
        assertTrue(store.dictionaries().isEmpty())
    }

    /** Banks are streamed row by row, so broken JSON surfaces mid-bank; it must still fail cleanly. */
    @Test
    fun `rejects banks that are not a JSON array of rows`() {
        fun zipWith(name: String, bank: String) = File(tmp, "$name.zip").apply {
            java.util.zip.ZipOutputStream(outputStream()).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("index.json"))
                z.write("""{"title": "$name", "revision": "1", "format": 3}""".toByteArray())
                z.putNextEntry(java.util.zip.ZipEntry("term_meta_bank_1.json"))
                z.write(bank.toByteArray())
            }
        }
        for ((name, bank) in listOf(
            "truncated" to """[["猫", "freq", 5], ["犬", "fre""",
            "object" to """{"rows": []}""",
        )) {
            val e = assertThrows<DictionaryImportException>(name) { importer.import(zipWith(name, bank)) }
            assertTrue("term_meta_bank_1.json" in e.message!!, e.message)
        }
        assertTrue(store.dictionaries().isEmpty())
    }

    @Test
    fun `streams a single large bank`() {
        val rows = (1..50_000).joinToString(",", "[", "]") { """["語$it", "freq", $it]""" }
        val zip = File(tmp, "big.zip").apply {
            java.util.zip.ZipOutputStream(outputStream()).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("index.json"))
                z.write("""{"title": "Big freq", "revision": "1", "format": 3}""".toByteArray())
                z.putNextEntry(java.util.zip.ZipEntry("term_meta_bank_1.json"))
                z.write(rows.toByteArray())
            }
        }
        val info = importer.import(zip)
        assertEquals(50_000L, count("term_meta", info.id))
    }
}
