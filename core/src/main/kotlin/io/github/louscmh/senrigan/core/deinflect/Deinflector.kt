package io.github.louscmh.senrigan.core.deinflect

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * Rule-based deinflection, ported from Yomitan's `LanguageTransformer`
 * (ext/js/language/language-transformer.js, GPL-3.0-or-later). The rules themselves are
 * data in `deinflect/ja-transforms.json`, generated from Yomitan's japanese-transforms.js.
 *
 * Conditions are bit flags: a leaf condition (e.g. `v1d`) gets one bit, a parent
 * (e.g. `v` = v1|v5|vk|vs|vz) is the OR of its children. A rule applies when the current
 * text's conditions share a bit with the rule's `conditionsIn` (or the text is the raw
 * input, conditions = 0). Expansion is breadth-first, like Yomitan.
 */
class Deinflector private constructor(
    private val transforms: List<Transform>,
    private val conditionFlags: Map<String, Int>,
    private val partOfSpeechFlags: Map<String, Int>,
) {
    class Transform internal constructor(
        val id: String,
        val name: String,
        val description: String?,
        internal val rules: List<Rule>,
    ) {
        /** Cheap prefilter standing in for Yomitan's per-transform heuristic regex. */
        internal val suffixLastChars: Set<Char> =
            rules.filter { it.type == RuleType.SUFFIX && it.inflected.isNotEmpty() }.map { it.inflected.last() }.toSet()
        internal val wholeWords: Set<String> = rules.filter { it.type == RuleType.WHOLE_WORD }.map { it.inflected }.toSet()
    }

    internal enum class RuleType { SUFFIX, WHOLE_WORD }

    internal class Rule(
        val type: RuleType,
        val inflected: String,
        val deinflected: String,
        val conditionsIn: Int,
        val conditionsOut: Int,
    )

    /**
     * A deinflection candidate. [trace] lists transform ids from the dictionary form outwards,
     * e.g. 食べさせられなかった → 食べる has a trace like `[causative, …, negative, -た]`
     * (same order Yomitan shows in its inflection chain).
     */
    data class Candidate(val text: String, val conditions: Int, val trace: List<String>)

    private class Frame(val transform: Int, val rule: Int, val text: String)
    private class Node(val text: String, val conditions: Int, val trace: List<Frame>)

    val ruleCount: Int get() = transforms.sumOf { it.rules.size }

    fun transform(id: String): Transform? = transforms.firstOrNull { it.id == id }

    /** All candidates for [source], starting with [source] itself (conditions 0, empty trace). */
    fun deinflect(source: String): List<Candidate> {
        val results = ArrayList<Node>()
        results += Node(source, 0, emptyList())
        var i = 0
        while (i < results.size) {
            val node = results[i++]
            val text = node.text
            if (text.isEmpty()) continue
            val last = text.last()
            for ((ti, transform) in transforms.withIndex()) {
                if (last !in transform.suffixLastChars && text !in transform.wholeWords) continue
                for ((ri, rule) in transform.rules.withIndex()) {
                    if (!conditionsMatch(node.conditions, rule.conditionsIn)) continue
                    val matches = when (rule.type) {
                        RuleType.SUFFIX -> text.endsWith(rule.inflected)
                        RuleType.WHOLE_WORD -> text == rule.inflected
                    }
                    if (!matches) continue
                    if (node.trace.any { it.transform == ti && it.rule == ri && it.text == text }) continue // cycle
                    val newText = when (rule.type) {
                        RuleType.SUFFIX -> text.substring(0, text.length - rule.inflected.length) + rule.deinflected
                        RuleType.WHOLE_WORD -> rule.deinflected
                    }
                    // Newest frame first, as in Yomitan's _extendTrace.
                    results += Node(newText, rule.conditionsOut, listOf(Frame(ti, ri, text)) + node.trace)
                }
            }
        }
        return results.map { n -> Candidate(n.text, n.conditions, n.trace.map { transforms[it.transform].id }) }
    }

    private val posCache = ConcurrentHashMap<String, Int>()

    /**
     * Condition flags for a dictionary entry's space-separated `rules` field (e.g. "v1 vt").
     * Only dictionary-form conditions count, as in Yomitan's getConditionFlagsFromPartsOfSpeech.
     */
    fun partOfSpeechFlags(rules: String): Int = posCache.getOrPut(rules) {
        rules.split(' ').fold(0) { acc, pos -> acc or (partOfSpeechFlags[pos] ?: 0) }
    }

    fun conditionFlags(conditions: Collection<String>): Int = conditions.fold(0) { acc, c -> acc or (conditionFlags[c] ?: 0) }

    companion object {
        /** If [current] is 0 anything matches; otherwise the two must share a condition. */
        fun conditionsMatch(current: Int, next: Int): Boolean = current == 0 || (current and next) != 0

        /** Yomitan's Japanese rules, loaded once from the bundled resource. */
        val japanese: Deinflector by lazy {
            val stream = Deinflector::class.java.getResourceAsStream("/deinflect/ja-transforms.json")
                ?: error("deinflect/ja-transforms.json missing from resources")
            fromJson(stream.use { it.readBytes().decodeToString() })
        }

        fun fromJson(json: String): Deinflector {
            val root = Json.parseToJsonElement(json).jsonObject
            val conditions = root["conditions"]!!.jsonObject

            // Port of LanguageTransformer._getConditionFlagsMap: leaves get a bit each,
            // parents resolve once all their subconditions have flags.
            val flags = LinkedHashMap<String, Int>()
            var nextBit = 0
            var pending = conditions.entries.toList()
            while (pending.isNotEmpty()) {
                val retry = ArrayList<Map.Entry<String, kotlinx.serialization.json.JsonElement>>()
                for (entry in pending) {
                    val subs = entry.value.jsonObject["subConditions"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                    if (subs.isEmpty()) {
                        check(nextBit < 32) { "Too many conditions for an Int bitmask" }
                        flags[entry.key] = 1 shl nextBit++
                    } else if (subs.all { it in flags }) {
                        flags[entry.key] = subs.fold(0) { acc, s -> acc or flags.getValue(s) }
                    } else {
                        retry += entry
                    }
                }
                check(retry.size < pending.size) { "Cycle in subConditions" }
                pending = retry
            }
            val posFlags = conditions.filter { (_, v) -> v.jsonObject["isDictionaryForm"]!!.jsonPrimitive.boolean }
                .mapValues { flags.getValue(it.key) }

            fun resolve(names: List<String>, where: String) = names.fold(0) { acc, c ->
                acc or (flags[c] ?: error("Unknown condition '$c' in $where"))
            }

            val transforms = root["transforms"]!!.jsonArray.map { t ->
                val o = t.jsonObject
                val id = o.str("id")!!
                Transform(
                    id = id,
                    name = o.str("name") ?: id,
                    description = o.str("description"),
                    rules = o["rules"]!!.jsonArray.map { r ->
                        val ro = r.jsonObject
                        Rule(
                            type = when (val type = ro.str("type")) {
                                "suffix" -> RuleType.SUFFIX
                                "wholeWord" -> RuleType.WHOLE_WORD
                                else -> error("Unsupported rule type $type in $id")
                            },
                            inflected = ro.str("inflected")!!,
                            deinflected = ro.str("deinflected")!!,
                            conditionsIn = resolve(ro["conditionsIn"]!!.jsonArray.map { it.jsonPrimitive.content }, id),
                            conditionsOut = resolve(ro["conditionsOut"]!!.jsonArray.map { it.jsonPrimitive.content }, id),
                        )
                    },
                )
            }
            return Deinflector(transforms, flags, posFlags)
        }

        private fun JsonObject.str(key: String): String? =
            this[key]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.jsonPrimitive?.content
    }
}
