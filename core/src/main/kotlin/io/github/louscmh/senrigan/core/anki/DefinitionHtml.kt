package io.github.louscmh.senrigan.core.anki

import io.github.louscmh.senrigan.core.glossary.CssScope
import io.github.louscmh.senrigan.core.glossary.StructuredContentHtml
import io.github.louscmh.senrigan.core.present.DefinitionRow
import io.github.louscmh.senrigan.core.present.DictionaryView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/**
 * The Definition field, in the HTML Yomitan's default `{glossary}` field writes (group mode), so
 * cards look the same as cards mined with Yomitan and the dictionary's own styles apply. Ported
 * from Yomitan's default Anki field templates ("glossary", "glossary-single":
 * ext/data/templates/default-anki-field-templates.handlebars) and the scoped dictionary styles
 * (ext/js/data/anki-note-data-creator.js; GPL-3.0-or-later, commit 64b4eba):
 *
 * ```
 * <div style="text-align: left;" class="yomitan-glossary"><ol>
 *   <li data-dictionary="Jitendex.org [2026-11-23]"><i>(★, priority form, Jitendex.org [2026-11-23])</i> …content…</li>
 * </ol><style>.yomitan-glossary [data-dictionary="Jitendex.org [2026-11-23]"] …</style></div>
 * ```
 *
 * One `<li>` per term-bank row of the dictionary, labelled with the row's definition tags and the
 * dictionary's title; a row with several glossary items lists them in a `<ul>`. The class name
 * and `data-dictionary` are kept as Yomitan writes them: dictionary styles and note types made
 * for Yomitan's cards select on them. Differences: one dictionary per field (the one the user
 * picked; Yomitan writes all of them), the scoped styles appear once, after the list (Yomitan
 * repeats them after every row; the rules are the same), and they are written on one line (see
 * [scopedStyles]).
 */
object DefinitionHtml {
    fun render(dictionary: DictionaryView): String = render(dictionary.title, dictionary.rows, dictionary.styles)

    fun render(dictionaryTitle: String, rows: List<DefinitionRow>, styles: String?): String = buildString {
        append("<div style=\"text-align: left;\" class=\"yomitan-glossary\"><ol>")
        for (row in rows) {
            append("<li data-dictionary=\"").append(escape(dictionaryTitle)).append("\">")
            // glossary-single: "(tag, tag, Dictionary) " in italics.
            val label = row.tags + dictionaryTitle
            append("<i>(").append(label.joinToString(", ") { escape(it) }).append(")</i> ")
            val items = runCatching { Json.parseToJsonElement(row.glossaryJson) as? JsonArray }.getOrNull().orEmpty()
            if (items.size <= 1) {
                items.forEach { append(StructuredContentHtml.glossaryItem(it)) }
            } else {
                append("<ul>")
                items.forEach { append("<li>").append(StructuredContentHtml.glossaryItem(it)).append("</li>") }
                append("</ul>")
            }
            append("</li>")
        }
        append("</ol>")
        if (!styles.isNullOrBlank()) append("<style>").append(scopedStyles(styles, dictionaryTitle)).append("</style>")
        append("</div>")
    }

    /**
     * `addGlossaryScopeToCss(addDictionaryScopeToCss(css, title))`, on one line.
     *
     * One line because AnkiDroid shows a line break in a field as `<br>`, also inside `<style>`,
     * where it is a syntax error at the start of every rule and declaration: none of the
     * dictionary's styles applied (Jitendex's tags ran together as "nounsuruintransitive", its
     * example boxes were gone). A field must not contain a line break anywhere; the content's
     * own are already `<br>` (StructuredContentHtml).
     */
    fun scopedStyles(css: String, dictionaryTitle: String): String {
        val title = dictionaryTitle.replace("\\", "\\\\").replace("\"", "\\\"")
        return CssScope.scope(CssScope.scope(css, "[data-dictionary=\"$title\"]"), ".yomitan-glossary")
            .replace(LINE_BREAKS, " ").trim()
    }

    private val LINE_BREAKS = Regex("""[ \t]*[\r\n]+\s*""")

    /** Handlebars' escapeExpression, which the templates use for `{{name}}` and `{{dictionary}}`. */
    fun escape(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#x27;")
            '`' -> append("&#x60;")
            '=' -> append("&#x3D;")
            else -> append(c)
        }
    }
}
