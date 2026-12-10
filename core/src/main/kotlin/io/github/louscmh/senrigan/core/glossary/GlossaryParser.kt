package io.github.louscmh.senrigan.core.glossary

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/**
 * Yomitan glossary JSON (one term row's glossary array) → [Glossary].
 *
 * Structured content is read by its `data-content` markers, which Jitendex and JMdict (the
 * Yomitan exports) use consistently:
 * - Jitendex: `sense-group` (with `part-of-speech-info` tag spans) › `sense` › `glossary`, plus
 *   `extra-info` blocks (`example-sentence`, `xref`, `antonym`, `sense-note`, `info-gloss`,
 *   `lang-source`) and tag spans (`misc-info`, `field-info`, `dialect-info`).
 * - JMdict: one sense per term row: `glossary`, `examples` (alternating ja/en items),
 *   `references`/`antonyms` (with `refGlosses`), `notes`, `infoGlossary`, `sourceLanguages`.
 * Forms tables and attribution are left out. Content without markers falls back to list items as
 * glosses, or the whole text. Plain-string glossaries become one gloss each.
 */
object GlossaryParser {
    private val SKIP = setOf("forms", "formsTable", "attribution", "attribution-footnote")
    private val TAG_KINDS = mapOf(
        "part-of-speech-info" to Tag.Kind.PART_OF_SPEECH,
        "misc-info" to Tag.Kind.USAGE,
        "field-info" to Tag.Kind.FIELD,
        "dialect-info" to Tag.Kind.DIALECT,
    )

    /**
     * [definitionTags] are the term row's own tags (JMdict puts parts of speech there); they go on
     * the group when the content has no sense groups of its own.
     */
    fun parse(glossaryJson: String, definitionTags: List<Tag> = emptyList()): Glossary {
        val items = runCatching { Json.parseToJsonElement(glossaryJson) }.getOrNull() as? JsonArray
            ?: return Glossary.EMPTY
        val plain = mutableListOf<Rich>()
        val contents = mutableListOf<JsonElement>()
        for (item in items) {
            when {
                item is JsonPrimitive && item.isString -> item.content.trim().takeIf { it.isNotEmpty() }?.let { plain += Rich.of(it) }
                item is JsonObject && item.str("type") == "text" -> item.str("text")?.trim()?.takeIf { it.isNotEmpty() }?.let { plain += Rich.of(it) }
                item is JsonObject && item.str("type") == "structured-content" -> item["content"]?.let { contents += it }
                else -> Unit // images and unknown item types
            }
        }

        val groups = mutableListOf<SenseGroup>()
        val loose = mutableListOf<Sense>()
        if (plain.isNotEmpty()) loose += Sense(glosses = plain)
        for (content in contents) {
            val found = findAll(content, "sense-group")
            // Older layout: a `glossary` list whose items each hold a sense (tag span + nested list).
            val nested = findAll(content, "glossary").flatMap { items(it) }.filter { hasNestedList(it) }
            when {
                found.isNotEmpty() -> found.forEach { groups += group(it) }
                findAll(content, "sense").isNotEmpty() -> loose += findAll(content, "sense").map(::sense)
                nested.isNotEmpty() -> loose += nested.map(::sense).filter { it.hasContent }
                else -> sense(content).takeIf { it.hasContent }?.let { loose += it }
            }
        }
        if (loose.isNotEmpty()) groups.add(0, SenseGroup(definitionTags, loose))
        return Glossary(groups.filter { it.senses.isNotEmpty() })
    }

    private fun group(node: JsonElement): SenseGroup {
        val tags = mutableListOf<Tag>()
        collectGroupTags(node["content"], tags)
        val senses = findAll(node["content"], "sense").map(::sense)
        return SenseGroup(tags, senses.ifEmpty { listOf(sense(node)) }.filter { it.hasContent })
    }

    /** Tag spans of a group outside its senses (Jitendex: the part of speech before the list). */
    private fun collectGroupTags(node: JsonElement?, out: MutableList<Tag>) {
        when (node) {
            is JsonArray -> node.forEach { collectGroupTags(it, out) }
            is JsonObject -> {
                if (node.dataContent == "sense") return
                tagOf(node)?.let { out += it; return }
                collectGroupTags(node["content"], out)
            }
            else -> Unit
        }
    }

    private fun sense(node: JsonElement): Sense {
        val b = SenseBuilder()
        walkSense(node, b)
        return Sense(b.tags, b.glosses, b.notes, b.references, b.examples)
    }

    private class SenseBuilder {
        val tags = mutableListOf<Tag>()
        val glosses = mutableListOf<Rich>()
        val notes = mutableListOf<Note>()
        val references = mutableListOf<Reference>()
        val examples = mutableListOf<Example>()
        val looseItems = mutableListOf<Rich>()
    }

    private fun walkSense(node: JsonElement?, b: SenseBuilder, top: Boolean = true) {
        when (node) {
            is JsonArray -> node.forEach { walkSense(it, b, false) }
            is JsonPrimitive -> if (node.isString && top) node.content.trim().takeIf { it.isNotEmpty() }?.let { b.glosses += Rich.of(it) }
            is JsonObject -> {
                val dc = node.dataContent
                tagOf(node)?.let { b.tags += it; return }
                when (dc) {
                    in SKIP -> return
                    "glossary" -> { b.glosses += items(node).map { inline(it).trim() }.filterNot { it.isBlank }; return }
                    "example-sentence" -> { example(node)?.let { b.examples += it }; return }
                    "examples" -> { b.examples += pairedExamples(node); return }
                    "xref", "antonym" -> { reference(node, if (dc == "antonym") "Antonym" else "See also")?.let { b.references += it }; return }
                    "references", "antonyms" -> { b.references += items(node).mapNotNull { listReference(it, dc) }; return }
                    "sense-note", "info-gloss", "lang-source" -> { labelled(node)?.let { b.notes += it }; return }
                    "notes", "infoGlossary", "sourceLanguages" -> {
                        val label = when (dc) { "infoGlossary" -> "Info"; "sourceLanguages" -> "Source"; else -> null }
                        b.notes += items(node).map { Note(label, inline(it).trim()) }.filterNot { it.text.isBlank }
                        return
                    }
                }
                if (dc == null && node.str("tag") == "li" && !hasNestedList(node) && findAll(node["content"], "glossary").isEmpty()) {
                    // A list item outside any marked block: a gloss for marker-less content.
                    inline(node).trim().takeIf { !it.isBlank }?.let { b.glosses += it }
                    return
                }
                walkSense(node["content"], b, false)
                if (top && b.glosses.isEmpty() && node.str("tag") == null) {
                    inline(node).trim().takeIf { !it.isBlank }?.let { b.glosses += it }
                }
            }
            else -> Unit
        }
    }

    private fun tagOf(node: JsonObject): Tag? {
        val data = node["data"] as? JsonObject
        val dc = data?.str("content")
        // Marked tags, or (older layout) a span with a title and a tag code.
        val isTag = data?.str("class") == "tag" || dc in TAG_KINDS || (node["title"] != null && data?.get("code") != null)
        if (!isTag || node.str("tag") != "span") return null
        val label = inline(node).plainText.trim().ifEmpty { return null }
        return Tag(label, node.str("title"), TAG_KINDS[dc] ?: Tag.Kind.OTHER, content = dc)
    }

    private fun example(node: JsonObject): Example? {
        val a = findAll(node["content"], "example-sentence-a").firstOrNull()?.let { inline(it).trim() }
        val b = findAll(node["content"], "example-sentence-b").firstOrNull()?.let { inline(it).trim() }
        return a?.takeIf { !it.isBlank }?.let { Example(it, b?.takeIf { t -> !t.isBlank }) }
    }

    /** JMdict `examples`: a Japanese item, then its English item (`lang: en`). */
    private fun pairedExamples(node: JsonObject): List<Example> {
        val out = mutableListOf<Example>()
        var pending: Rich? = null
        for (li in items(node)) {
            val text = inline(li).trim()
            if ((li as? JsonObject)?.str("lang") == "en") {
                pending?.let { out += Example(it, text) }
                pending = null
            } else {
                pending?.let { out += Example(it, null) }
                pending = text
            }
        }
        pending?.let { out += Example(it, null) }
        return out
    }

    private fun reference(node: JsonObject, defaultLabel: String): Reference? {
        val label = findAll(node["content"], "reference-label").firstOrNull()?.let { inline(it).plainText.trim() }
        val link = firstTag(node, "a") ?: return null
        val gloss = (findAll(node["content"], "xref-glossary") + findAll(node["content"], "antonym-glossary"))
            .firstOrNull()?.let { inline(it).plainText.trim() }
        return Reference(label?.takeIf { it.isNotEmpty() } ?: defaultLabel, inline(link).trim(), query(link), gloss)
    }

    /** JMdict `references`/`antonyms` item: "see: " <a>来る</a> <span refGlosses> 1. to come</span>. */
    private fun listReference(li: JsonElement, kind: String?): Reference? {
        val obj = li as? JsonObject ?: return null
        val link = firstTag(obj, "a") ?: return null
        val gloss = findAll(obj["content"], "refGlosses").firstOrNull()?.let { inline(it).plainText.trim() }
        val label = if (kind == "antonyms") "Antonym" else "See also"
        return Reference(label, inline(link).trim(), query(link), gloss)
    }

    private fun labelled(node: JsonObject): Note? {
        val label = (findAll(node["content"], "sense-note-label") + findAll(node["content"], "info-gloss-label") +
            findAll(node["content"], "lang-source-label")).firstOrNull()?.let { inline(it).plainText.trim().trimEnd(':') }
        val content = (findAll(node["content"], "sense-note-content") + findAll(node["content"], "info-gloss-content") +
            findAll(node["content"], "lang-source-content")).firstOrNull()?.let { inline(it).trim() }
            ?: inline(node).trim()
        return if (content.isBlank) null else Note(label?.takeIf { it.isNotEmpty() }, content)
    }

    // ---- inline text ----

    /** Text and ruby under [node]; `example-keyword` spans are marked; footnotes and readings are dropped. */
    fun inline(node: JsonElement?): Rich {
        val out = mutableListOf<Span>()
        inlineInto(node, out, keyword = false)
        return Rich(merge(out))
    }

    private fun inlineInto(node: JsonElement?, out: MutableList<Span>, keyword: Boolean) {
        when (node) {
            is JsonArray -> node.forEach { inlineInto(it, out, keyword) }
            is JsonPrimitive -> if (node.isString) out += Span.Text(node.content, keyword)
            is JsonObject -> {
                val dc = node.dataContent
                if (dc in SKIP) return
                when (node.str("tag")) {
                    "rt", "rp", "img" -> return
                    "br" -> { out += Span.Text("\n", keyword); return }
                    "ruby" -> {
                        val base = mutableListOf<Span>()
                        val content = node["content"]
                        val children = (content as? JsonArray)?.toList() ?: listOfNotNull(content)
                        children.filter { (it as? JsonObject)?.str("tag") !in setOf("rt", "rp") }.forEach { inlineInto(it, base, keyword) }
                        val reading = children.filter { (it as? JsonObject)?.str("tag") == "rt" }.joinToString("") { textOf(it) }
                        val baseText = base.joinToString("") { it.text }
                        out += if (reading.isEmpty()) Span.Text(baseText, keyword) else Span.Ruby(baseText, reading, keyword)
                        return
                    }
                }
                inlineInto(node["content"], out, keyword || dc == "example-keyword")
            }
            else -> Unit
        }
    }

    private fun merge(spans: List<Span>): List<Span> {
        val out = mutableListOf<Span>()
        for (s in spans) {
            val last = out.lastOrNull()
            if (s is Span.Text && last is Span.Text && last.keyword == s.keyword) out[out.lastIndex] = Span.Text(last.text + s.text, s.keyword)
            else if (s.text.isNotEmpty()) out += s
        }
        return out
    }

    private fun textOf(node: JsonElement?): String = when (node) {
        is JsonArray -> node.joinToString("") { textOf(it) }
        is JsonPrimitive -> if (node.isString) node.content else ""
        is JsonObject -> textOf(node["content"])
        else -> ""
    }

    // ---- tree helpers ----

    /** Direct list items of a list node (or the node's children when it isn't a list). */
    private fun items(node: JsonObject): List<JsonElement> {
        val content = node["content"]
        val children = (content as? JsonArray)?.toList() ?: listOfNotNull(content)
        val lis = children.filter { (it as? JsonObject)?.str("tag") == "li" }
        return lis.ifEmpty { children }
    }

    /** Elements with `data-content == name`, outermost first (no nested matches inside a match). */
    private fun findAll(node: JsonElement?, name: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        fun go(n: JsonElement?) {
            when (n) {
                is JsonArray -> n.forEach(::go)
                is JsonObject -> if (n.dataContent == name) out += n else go(n["content"])
                else -> Unit
            }
        }
        go(node)
        return out
    }

    private fun hasNestedList(node: JsonElement?): Boolean = when (node) {
        is JsonArray -> node.any(::hasNestedList)
        is JsonObject -> node["content"].let { c ->
            val children = (c as? JsonArray)?.toList() ?: listOfNotNull(c)
            children.any { (it as? JsonObject)?.str("tag") in setOf("ul", "ol") || hasNestedList(it) }
        }
        else -> false
    }

    private fun firstTag(node: JsonElement?, tag: String): JsonObject? = when (node) {
        is JsonArray -> node.firstNotNullOfOrNull { firstTag(it, tag) }
        is JsonObject -> if (node.str("tag") == tag) node else firstTag(node["content"], tag)
        else -> null
    }

    /** `?query=来る&wildcards=off` → 来る. */
    private fun query(link: JsonObject): String? {
        val href = link.str("href") ?: return null
        val q = href.substringAfter("query=", "").substringBefore('&').ifEmpty { return null }
        return runCatching { URLDecoder.decode(q, "UTF-8") }.getOrDefault(q)
    }

    private val JsonObject.dataContent: String? get() = (this["data"] as? JsonObject)?.str("content")

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private operator fun JsonElement.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
}
