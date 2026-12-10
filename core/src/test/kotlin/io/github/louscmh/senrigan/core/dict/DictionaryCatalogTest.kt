package io.github.louscmh.senrigan.core.dict

import io.github.louscmh.senrigan.core.audio.HttpGet
import io.github.louscmh.senrigan.core.audio.HttpReply
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.IOException

class DictionaryCatalogTest {
    private fun info(id: Long, title: String, revision: String, author: String?, indexUrl: String? = null, downloadUrl: String? = null) =
        DictionaryInfo(
            id, DictionaryIndex(title, revision, 3, author = author, indexUrl = indexUrl, downloadUrl = downloadUrl, isUpdatable = indexUrl != null),
            priority = id.toInt(), enabled = true, termCount = 1, termMetaCount = 0, tagCount = 0, importedAtMillis = 0,
        )

    private val jitendex = DictionaryCatalog.entries.single { it.id == "jitendex" }
    private val jmdict = DictionaryCatalog.entries.single { it.id == "jmdict" }

    // As imported before schema v4: no update addresses stored.
    private val oldJitendex = info(1, "Jitendex.org [2026-11-23]", "2026.11.23.0", "Stephen Kraus")
    private val oldJmdict = info(2, "JMdict [2026-11-26]", "JMdict.2026-11-26", "yomitan-import")
    private val oldJpdb = info(3, "JPDBv2㋕", "JPDB v2.2 Frequency Kana 2024-10-13", "jpdb, Kuuube, Gecko")

    @Test
    fun `dictionaries imported before v4 are recognised by series title and author`() {
        assertEquals(listOf("jitendex", "jmdict", "jpdb-frequency"), listOf(oldJitendex, oldJmdict, oldJpdb).map { DictionaryCatalog.entryFor(it)?.id })
        assertEquals(emptyList<CatalogEntry>(), DictionaryCatalog.notInstalled(listOf(oldJitendex, oldJmdict, oldJpdb)))
        assertEquals(listOf("jmdict", "jpdb-frequency"), DictionaryCatalog.notInstalled(listOf(oldJitendex)).map { it.id })
    }

    @Test
    fun `a same-named dictionary by someone else is not the catalog's`() {
        assertNull(DictionaryCatalog.entryFor(info(4, "JMdict [2020-01-01]", "x", "someone else")))
    }

    @Test
    fun `the update address is the dictionary's own, else its catalog entry's`() {
        assertEquals(jitendex.indexUrl, DictionaryCatalog.indexUrlFor(oldJitendex))
        assertNull(DictionaryCatalog.indexUrlFor(oldJpdb)) // a fixed snapshot
        assertEquals("https://example.org/own.json", DictionaryCatalog.indexUrlFor(info(5, "Mine", "1", "me", indexUrl = "https://example.org/own.json")))
        assertNull(DictionaryCatalog.indexUrlFor(info(6, "Mine", "1", "me")))
    }

    private fun indexJson(title: String, revision: String, downloadUrl: String?) =
        """{"title": "$title", "revision": "$revision", "format": 3, "isUpdatable": true""" +
            (downloadUrl?.let { """, "downloadUrl": "$it"""" } ?: "") + "}"

    @Test
    fun `a different revision in the latest index json is an update`() {
        val replies = mapOf(
            jitendex.indexUrl!! to indexJson("Jitendex.org [2026-11-23]", "2026.11.23.0", jitendex.downloadUrl), // same
            jmdict.indexUrl!! to indexJson("JMdict [2026-12-08]", "JMdict.2026-12-08", jmdict.downloadUrl),
        )
        val asked = mutableListOf<String>()
        val http = HttpGet { url -> asked += url; HttpReply(200, "application/json", replies.getValue(url).toByteArray()) }
        val updates = DictionaryUpdates(http).check(listOf(oldJitendex, oldJmdict, oldJpdb))
        assertEquals(listOf(DictionaryUpdate(2, "JMdict [2026-12-08]", "JMdict.2026-12-08", jmdict.downloadUrl)), updates)
        assertEquals(listOf(jitendex.indexUrl, jmdict.indexUrl), asked) // nothing asked for JPDB
    }

    @Test
    fun `network errors and bad replies leave a dictionary out`() {
        val http = HttpGet { url -> if (url == jitendex.indexUrl) throw IOException("offline") else HttpReply(404, null, ByteArray(0)) }
        assertEquals(emptyList<DictionaryUpdate>(), DictionaryUpdates(http).check(listOf(oldJitendex, oldJmdict)))
    }

    @Test
    fun `an update without an https download is ignored`() {
        val own = info(7, "Mine", "1", "me", indexUrl = "https://example.org/own.json")
        assertNull(DictionaryUpdates.update(own, DictionaryIndex("Mine", "2", 3, downloadUrl = "http://example.org/x.zip")))
        assertNull(DictionaryUpdates.update(own, DictionaryIndex("Mine", "2", 3)))
        assertEquals("https://example.org/x.zip", DictionaryUpdates.update(own, DictionaryIndex("Mine", "2", 3, downloadUrl = "https://example.org/x.zip"))?.downloadUrl)
    }
}
