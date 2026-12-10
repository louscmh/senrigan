package io.github.louscmh.senrigan.core.glossary

/**
 * Puts a scope selector in front of every style rule of a stylesheet, as Yomitan's
 * `addScopeToCssLegacy` does for a dictionary's styles.css before it goes into an Anki field
 * (ext/js/core/utilities.js; GPL-3.0-or-later, commit 64b4eba): `a, b {…}` → `S a, S b {…}`.
 *
 * Like Yomitan's (which uses the browser's CSS parser), it rewrites only the selectors of
 * top-level style rules: their bodies, nested rules (`& ul {…}`) included, stay as they are, so
 * nesting stays relative to the scoped parent. At-rules (`@media`, `@import`, …) are dropped, as
 * Yomitan drops non-style rules. Comments are removed.
 */
object CssScope {
    fun scope(css: String, scopeSelector: String): String {
        val src = stripComments(css)
        val out = mutableListOf<String>()
        var i = 0
        while (i < src.length) {
            // The prelude: up to the next top-level `{` or `;` (a statement at-rule).
            val preludeStart = i
            var quote: Char? = null
            while (i < src.length) {
                val c = src[i]
                if (quote != null) {
                    if (c == '\\') i++ else if (c == quote) quote = null
                } else if (c == '"' || c == '\'') quote = c
                else if (c == '{' || c == ';') break
                i++
            }
            if (i >= src.length) break
            val prelude = src.substring(preludeStart, i).trim()
            if (src[i] == ';') { i++; continue } // @import/@charset/…: dropped
            // The block: up to the matching `}`.
            val bodyStart = i + 1
            var depth = 1
            i++
            quote = null
            while (i < src.length && depth > 0) {
                val c = src[i]
                if (quote != null) {
                    if (c == '\\') i++ else if (c == quote) quote = null
                } else when (c) {
                    '"', '\'' -> quote = c
                    '{' -> depth++
                    '}' -> depth--
                }
                i++
            }
            val body = src.substring(bodyStart, (i - 1).coerceAtLeast(bodyStart))
            if (prelude.isEmpty() || prelude.startsWith("@")) continue
            val selectors = splitSelectors(prelude).joinToString(", ") { "$scopeSelector ${it.trim()}" }
            out.add("$selectors {${body.trimEnd()}\n}")
        }
        return out.joinToString("\n")
    }

    /** Splits a selector list on top-level commas (not inside `()`, `[]` or quotes). */
    private fun splitSelectors(prelude: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var quote: Char? = null
        var start = 0
        for ((i, c) in prelude.withIndex()) {
            if (quote != null) {
                if (c == quote) quote = null
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '(', '[' -> depth++
                ')', ']' -> depth--
                ',' -> if (depth == 0) {
                    parts.add(prelude.substring(start, i)); start = i + 1
                }
            }
        }
        parts.add(prelude.substring(start))
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun stripComments(css: String): String {
        val sb = StringBuilder(css.length)
        var i = 0
        var quote: Char? = null
        while (i < css.length) {
            val c = css[i]
            if (quote != null) {
                sb.append(c)
                if (c == '\\' && i + 1 < css.length) { sb.append(css[i + 1]); i += 2; continue }
                if (c == quote) quote = null
                i++
            } else if (c == '/' && i + 1 < css.length && css[i + 1] == '*') {
                val end = css.indexOf("*/", i + 2)
                i = if (end < 0) css.length else end + 2
            } else {
                if (c == '"' || c == '\'') quote = c
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
