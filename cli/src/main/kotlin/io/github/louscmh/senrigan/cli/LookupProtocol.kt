package io.github.louscmh.senrigan.cli

import io.github.louscmh.senrigan.core.deinflect.Deinflector
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.lookup.LookupResult
import io.github.louscmh.senrigan.core.lookup.TermLookup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * One lookup per JSON line.
 *
 * Request:  `{"text": "...", "index": 3, "maxLength": 16, "maxGroups": 10}`
 *           (`index` and lengths are UTF-16 code units, like Kotlin/Java strings;
 *           `maxLength` and `maxGroups` are optional)
 * Response: `{"index": 3, "matchLength": 6, "groups": [{"term", "reading", "sourceText",
 *           "frequency", "inflectionChains": [["-ちゃう", "-た"]], "inflectionNames": [[…]],
 *           "dictionaries": [{"title", "definitions": [{"glossary": <raw JSON array>,
 *           "definitionTags": [], "partsOfSpeech": [], "termTags": [], "score": 0}]}]}]}`
 *           or `{"error": "message"}` for a bad request.
 */
class LookupProtocol(private val lookup: TermLookup, private val deinflector: Deinflector = Deinflector.japanese) {

    fun handle(line: String): String = try {
        val req = Json.parseToJsonElement(line).jsonObject
        val text = req["text"]?.jsonPrimitive?.content ?: error("missing \"text\"")
        val index = req["index"]?.jsonPrimitive?.int ?: error("missing \"index\"")
        val maxLength = req["maxLength"]?.jsonPrimitive?.intOrNull ?: TermLookup.DEFAULT_MAX_LENGTH
        val maxGroups = req["maxGroups"]?.jsonPrimitive?.intOrNull ?: 10
        toJson(lookup.lookup(text, index, maxLength), maxGroups).toString()
    } catch (e: Exception) {
        buildJsonObject { put("error", "${e::class.simpleName}: ${e.message}") }.toString()
    }

    private fun toJson(r: LookupResult, maxGroups: Int): JsonObject = buildJsonObject {
        put("index", r.start)
        put("matchLength", r.matchLength)
        putJsonArray("groups") {
            for (g in r.groups.take(maxGroups)) {
                add(
                    buildJsonObject {
                        put("term", g.term)
                        put("reading", g.reading)
                        put("sourceText", g.sourceText)
                        put("frequency", g.frequency?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("inflectionChains", strings2(g.inflectionChains))
                        put(
                            "inflectionNames",
                            strings2(g.inflectionChains.map { chain -> chain.map { deinflector.transform(it)?.name ?: it } }),
                        )
                        putJsonArray("dictionaries") {
                            for (d in g.dictionaries) {
                                add(
                                    buildJsonObject {
                                        put("title", d.dictionaryTitle)
                                        putJsonArray("definitions") {
                                            for (def in d.definitions) {
                                                add(
                                                    buildJsonObject {
                                                        put("glossary", Json.parseToJsonElement(def.glossaryJson))
                                                        put("definitionTags", strings(def.definitionTags))
                                                        put("partsOfSpeech", strings(def.partsOfSpeech))
                                                        put("termTags", strings(def.termTags))
                                                        put("score", def.score)
                                                    },
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    },
                )
            }
        }
    }

    private fun strings(xs: List<String>): JsonArray = buildJsonArray { xs.forEach { add(JsonPrimitive(it)) } }
    private fun strings2(xss: List<List<String>>): JsonArray = buildJsonArray { xss.forEach { add(strings(it)) } }

    companion object {
        fun dictionaryJson(d: DictionaryInfo): JsonElement = buildJsonObject {
            put("id", d.id)
            put("title", d.title)
            put("revision", d.index.revision)
            put("priority", d.priority)
            put("enabled", d.enabled)
            put("terms", d.termCount)
            put("termMeta", d.termMetaCount)
            put("tags", d.tagCount)
            put("frequencyMode", d.index.frequencyMode?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }
}
