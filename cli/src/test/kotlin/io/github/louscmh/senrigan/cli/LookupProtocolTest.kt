package io.github.louscmh.senrigan.cli

import io.github.louscmh.senrigan.core.dict.DictionaryIndex
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.dict.TermRecord
import io.github.louscmh.senrigan.core.lookup.TermLookup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LookupProtocolTest {
    private val db = JdbcSqlDriver.inMemory()
    private val store = SqlDictionaryStore(db).apply {
        replaceDictionary(DictionaryIndex("Tiny", "1", 3)) { w ->
            w.addTerm(TermRecord("行く", "いく", "v5k-s", "v5", 0, """["to go"]""", 1, null))
            w.addTerm(TermRecord("学校", "がっこう", "n", "", 0, """[{"type":"structured-content","content":"school"}]""", 2, null))
        }
    }
    private val protocol = LookupProtocol(TermLookup(store))

    @AfterEach
    fun close() = db.close()

    private fun call(request: String) = Json.parseToJsonElement(protocol.handle(request)).jsonObject

    @Test
    fun `lookup returns groups with raw glossary JSON and inflection names`() {
        val r = call("""{"text": "昨日、行っちゃった", "index": 3}""")
        assertEquals(3, r["index"]!!.jsonPrimitive.int)
        assertEquals(6, r["matchLength"]!!.jsonPrimitive.int)
        val top = r["groups"]!!.jsonArray.first().jsonObject
        assertEquals("行く", top["term"]!!.jsonPrimitive.content)
        assertEquals("""[["-ちゃう","-た"]]""", top["inflectionChains"].toString())
        val def = top["dictionaries"]!!.jsonArray.single().jsonObject["definitions"]!!.jsonArray.single().jsonObject
        assertEquals("""["to go"]""", def["glossary"].toString())
    }

    @Test
    fun `structured content is passed through as JSON, not a string`() {
        val r = call("""{"text": "学校", "index": 0}""")
        val glossary = r["groups"]!!.jsonArray.first().jsonObject["dictionaries"]!!.jsonArray.single()
            .jsonObject["definitions"]!!.jsonArray.single().jsonObject["glossary"]!!
        assertEquals("structured-content", glossary.jsonArray.single().jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `no match and bad requests`() {
        assertEquals("""{"index":0,"matchLength":0,"groups":[]}""", protocol.handle("""{"text": "ぬ", "index": 0}"""))
        assertTrue(call("""{"index": 0}""")["error"]!!.jsonPrimitive.content.contains("text"))
        assertTrue(call("not json").containsKey("error"))
    }

    @Test
    fun `maxGroups limits output`() {
        val r = call("""{"text": "行く", "index": 0, "maxGroups": 0}""")
        assertEquals(0, r["groups"]!!.jsonArray.size)
        assertEquals(2, r["matchLength"]!!.jsonPrimitive.int)
    }
}
