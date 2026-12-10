package io.github.louscmh.senrigan.core.glossary

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Yomitan structured content → HTML, as Yomitan writes it into an Anki field. Ported from
 * Yomitan's StructuredContentGenerator and the Anki template renderer's HTML normalisation
 * (ext/js/display/structured-content-generator.js, ext/js/templates/anki-template-renderer.js,
 * ext/js/dom/css-style-applier.js, ext/data/structured-content-style.json;
 * GPL-3.0-or-later, commit 64b4eba).
 *
 * Yomitan builds DOM nodes with `gloss-sc-*` classes and `data-sc-*` attributes, then for Anki:
 * replaces each class with the inline styles its rules give (structured-content-style.json),
 * drops the class, keeps only `data-sc-*` data attributes (the dictionary's styles.css selects on
 * them), and turns newlines in text into `<br>`. Text nodes give their parent `lang="ja"` when
 * no ancestor set a language. This does the same on a small element tree and serialises it like
 * the browser's innerHTML.
 *
 * Not ported: images (`img` and image glossaries). Yomitan copies the dictionary's media into
 * Anki for them; Senrigan doesn't import dictionary media, so they're left out.
 */
object StructuredContentHtml {
    /** One glossary item (a JSON string, `{type: text}`, or `{type: structured-content}`) → HTML. */
    fun glossaryItem(item: JsonElement): String = when {
        item is JsonPrimitive && item.isString -> multiLine(escape(item.content))
        item is JsonObject -> when ((item["type"] as? JsonPrimitive)?.content) {
            "text" -> multiLine(escape((item["text"] as? JsonPrimitive)?.content.orEmpty()))
            "structured-content" -> structuredContent(item["content"] ?: JsonNull)
            else -> "" // "image": see the class comment
        }
        else -> ""
    }

    /** `createStructuredContent`: a `<span>` (class `structured-content`, no style rule) holding the content. */
    fun structuredContent(content: JsonElement): String {
        val root = El("span", "structured-content")
        append(root, content, null)
        return buildString { serialize(normalize(root), this) }
    }

    // ---- building (StructuredContentGenerator) ----

    private sealed interface Node
    private class TextNode(val text: String) : Node
    private class El(val tag: String, className: String?) : Node {
        /** Attributes in insertion order, as the DOM keeps them ("class" first). */
        val attrs = LinkedHashMap<String, String>().apply { if (className != null) put("class", className) }
        /** Inline style declarations (`element.style.x = …`), in the order they were set. */
        val style = LinkedHashMap<String, String>()
        val children = mutableListOf<Node>()

        fun setStyle(property: String, value: String) {
            if (!attrs.containsKey("style")) attrs["style"] = "" // the attribute appears when the first style is set
            style.remove(property)
            style[property] = value
        }
    }

    private fun append(container: El, content: JsonElement, language: String?) {
        when (content) {
            is JsonPrimitive -> if (content.isString) {
                val text = content.content
                if (text.isNotEmpty()) {
                    container.children.add(TextNode(text))
                    if (language == null && isPartiallyJapanese(text)) container.attrs["lang"] = "ja"
                }
            }
            is JsonArray -> content.forEach { append(container, it, language) }
            is JsonObject -> element(content, language)?.let { container.children.add(it) }
            else -> Unit
        }
    }

    private fun element(content: JsonObject, language: String?): El? {
        val tag = (content["tag"] as? JsonPrimitive)?.content ?: return null
        return when (tag) {
            "br" -> simple(tag, content, language, children = false, styled = false)
            "ruby", "rt", "rp" -> simple(tag, content, language, children = true, styled = false)
            "table" -> El("div", "gloss-sc-table-container").also {
                it.children.add(simple(tag, content, language, children = true, styled = false))
            }
            "thead", "tbody", "tfoot", "tr" -> simple(tag, content, language, children = true, styled = false)
            "th", "td" -> simple(tag, content, language, children = true, styled = true, cell = true)
            "div", "span", "ol", "ul", "li", "details", "summary" -> simple(tag, content, language, children = true, styled = true)
            "a" -> link(content, language)
            else -> null // "img": see the class comment
        }
    }

    private fun simple(tag: String, content: JsonObject, language: String?, children: Boolean, styled: Boolean, cell: Boolean = false): El {
        val node = El(tag, "gloss-sc-$tag")
        var lang = language
        (content["data"] as? JsonObject)?.let { setDataset(node, it) }
        (content["lang"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let {
            node.attrs["lang"] = it
            lang = it
        }
        if (cell) {
            (content["colSpan"] as? JsonPrimitive)?.intOrNull?.let { node.attrs["colspan"] = it.toString() }
            (content["rowSpan"] as? JsonPrimitive)?.intOrNull?.let { node.attrs["rowspan"] = it.toString() }
        }
        if (styled) {
            (content["style"] as? JsonObject)?.let { setContentStyle(node, it) }
            (content["title"] as? JsonPrimitive)?.takeIf { it.isString }?.let { node.attrs["title"] = it.content }
            if ((content["open"] as? JsonPrimitive)?.booleanOrNull == true) node.attrs["open"] = ""
        }
        if (children) append(node, content["content"] ?: JsonNull, lang)
        return node
    }

    /** `data: {content: "sense"}` → `data-sc-content="sense"` (dataset key `scContent`). */
    private fun setDataset(node: El, data: JsonObject) {
        for ((k, v) in data) {
            val key = "sc" + (if (k.isNotEmpty()) k[0].uppercaseChar() + k.substring(1) else k)
            if (Regex("-[a-z]").containsMatchIn(key)) continue // the DOM rejects such dataset keys
            val attr = "data-" + key.replace(Regex("[A-Z]")) { "-" + it.value.lowercase() }
            node.attrs[attr] = when (v) {
                is JsonPrimitive -> v.content
                else -> v.toString()
            }
        }
    }

    /** `_setStructuredContentElementStyle`: the structured-content style keys Yomitan copies, in its order. */
    private fun setContentStyle(node: El, s: JsonObject) {
        fun str(key: String) = (s[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun num(key: String) = (s[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        val simple = listOf(
            "fontStyle" to "font-style", "fontWeight" to "font-weight", "fontSize" to "font-size", "color" to "color",
            "background" to "background", "backgroundColor" to "background-color", "verticalAlign" to "vertical-align",
            "textAlign" to "text-align", "textEmphasis" to "text-emphasis", "textShadow" to "text-shadow",
        )
        for ((key, prop) in simple) str(key)?.let { node.setStyle(prop, it) }
        when (val line = s["textDecorationLine"]) {
            is JsonPrimitive -> if (line.isString) node.setStyle("text-decoration", line.content)
            is JsonArray -> node.setStyle("text-decoration", line.joinToString(" ") { (it as? JsonPrimitive)?.content.orEmpty() })
            else -> Unit
        }
        str("textDecorationStyle")?.let { node.setStyle("text-decoration-style", it) }
        str("textDecorationColor")?.let { node.setStyle("text-decoration-color", it) }
        for ((key, prop) in listOf(
            "borderColor" to "border-color", "borderStyle" to "border-style", "borderRadius" to "border-radius",
            "borderWidth" to "border-width", "clipPath" to "clip-path", "margin" to "margin",
        )) str(key)?.let { node.setStyle(prop, it) }
        for ((key, prop) in listOf(
            "marginTop" to "margin-top", "marginLeft" to "margin-left", "marginRight" to "margin-right", "marginBottom" to "margin-bottom",
        )) {
            num(key)?.let { node.setStyle(prop, "${fmt(it)}em") }
            str(key)?.let { node.setStyle(prop, it) }
        }
        for ((key, prop) in listOf(
            "padding" to "padding", "paddingTop" to "padding-top", "paddingLeft" to "padding-left", "paddingRight" to "padding-right",
            "paddingBottom" to "padding-bottom", "wordBreak" to "word-break", "whiteSpace" to "white-space", "cursor" to "cursor",
            "listStyleType" to "list-style-type",
        )) str(key)?.let { node.setStyle(prop, it) }
    }

    /** Links: internal ones (`?query`) point nowhere in Anki (`#`); external ones get a hidden icon span. */
    private fun link(content: JsonObject, language: String?): El {
        val href = (content["href"] as? JsonPrimitive)?.content.orEmpty()
        val internal = href.startsWith("?")
        val node = El("a", "gloss-link")
        node.attrs["data-external"] = (!internal).toString()
        val text = El("span", "gloss-link-text")
        node.children.add(text)
        var lang = language
        (content["lang"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let {
            node.attrs["lang"] = it
            lang = it
        }
        append(text, content["content"] ?: JsonNull, lang)
        if (!internal) node.children.add(El("span", "gloss-link-external-icon icon").also { it.attrs["data-icon"] = "external-link" })
        node.attrs["href"] = if (internal) "#" else href
        return node
    }

    // ---- normalising for Anki (_normalizeHtml + CssStyleApplier) ----

    /**
     * The rules from structured-content-style.json that can match what [element] builds (images
     * aren't built): selector class → declarations.
     */
    private val CLASS_STYLES = mapOf(
        "gloss-link-external-icon" to "display:none;",
        "gloss-sc-table-container" to "display:block;",
        "gloss-sc-table" to "table-layout:auto;border-collapse:collapse;",
        "gloss-sc-thead" to "font-weight:bold;",
        "gloss-sc-tfoot" to "font-weight:bold;",
        "gloss-sc-th" to "font-weight:bold;border-style:solid;padding:0.25em;vertical-align:top;border-width:1px;border-color:currentColor;",
        "gloss-sc-td" to "border-style:solid;padding:0.25em;vertical-align:top;border-width:1px;border-color:currentColor;",
    )

    private fun normalize(node: El): El {
        val className = node.attrs["class"]
        if (className != null) {
            val fromClasses = className.split(Regex("[\\t\\r\\n\\f ]+")).filter { it.isNotEmpty() }
                .mapNotNull { CLASS_STYLES[it] }.joinToString("")
            val inline = node.style.entries.joinToString(" ") { (p, v) -> "$p: $v;" }
            val css = fromClasses + inline
            node.attrs.remove("class")
            if (css.isNotEmpty()) node.attrs["style"] = css else node.attrs.remove("style")
        } else if (node.style.isNotEmpty()) {
            node.attrs["style"] = node.style.entries.joinToString(" ") { (p, v) -> "$p: $v;" }
        }
        // Only data-sc-* attributes survive (Yomitan's dataset key pattern /^sc([^a-z]|$)/).
        node.attrs.keys.removeAll { it.startsWith("data-") && !Regex("^data-sc(-|$)").containsMatchIn(it) }
        // Newlines in text become <br>.
        val children = node.children.flatMap { child ->
            when (child) {
                is TextNode -> if ('\n' !in child.text) listOf(child) else child.text.split('\n').flatMapIndexed { i, part ->
                    listOfNotNull(if (i > 0) El("br", null) else null, TextNode(part).takeIf { part.isNotEmpty() })
                }
                is El -> listOf(normalize(child))
            }
        }
        node.children.clear()
        node.children.addAll(children)
        return node
    }

    // ---- serialising (innerHTML) ----

    private val VOID = setOf("br", "img", "hr", "wbr")

    private fun serialize(node: Node, out: StringBuilder) {
        when (node) {
            is TextNode -> out.append(escape(node.text))
            is El -> {
                out.append('<').append(node.tag)
                for ((k, v) in node.attrs) out.append(' ').append(k).append("=\"").append(escapeAttribute(v)).append('"')
                out.append('>')
                if (node.tag in VOID) return
                node.children.forEach { serialize(it, out) }
                out.append("</").append(node.tag).append('>')
            }
        }
    }

    /** Text as innerHTML escapes it. */
    fun escape(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            ' ' -> append("&nbsp;")
            else -> append(c)
        }
    }

    private fun escapeAttribute(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '"' -> append("&quot;")
            ' ' -> append("&nbsp;")
            else -> append(c)
        }
    }

    private fun multiLine(html: String) = html.replace("\n", "<br>")

    private fun fmt(d: Double): String = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()

    /** Yomitan's isStringPartiallyJapanese: any kana, kanji, Japanese punctuation or full-width character. */
    internal fun isPartiallyJapanese(s: String): Boolean = s.codePoints().anyMatch { cp ->
        cp in 0x3040..0x309F || cp in 0x30A0..0x30FF ||
            cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x3347F || cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F ||
            cp in 0xFF66..0xFF9F || cp in 0x30FB..0x30FC || cp in 0xFF61..0xFF65 || cp in 0x3000..0x303F ||
            cp in 0xFF10..0xFF19 || cp in 0xFF21..0xFF3A || cp in 0xFF41..0xFF5A || cp in 0xFF01..0xFF0F ||
            cp in 0xFF1A..0xFF1F || cp in 0xFF3B..0xFF3F || cp in 0xFF5B..0xFF60 || cp in 0xFFE0..0xFFEE
    }
}
