package io.github.louscmh.senrigan.core.glossary

/**
 * The colours a dictionary's `styles.css` gives the tags it draws inside its definitions, so the
 * panel can show them the way the dictionary (and the card, which uses that stylesheet as is)
 * does. Jitendex, for example:
 *
 *     span[data-sc-content="misc-info"] { background-color: brown; color: white; }
 *
 * Only that shape is read: a rule whose selector names one `data-sc-content` value, and its
 * `background-color` (or a plain-colour `background`) and `color`. This is a text scan, not a CSS
 * engine: rules inside `@media` blocks, variables and gradients are skipped.
 */
object TagStyles {
    private val RULE = Regex("""([^{}]+)\{([^{}]*)\}""")
    private val COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
    private val SELECTOR = Regex("""^(?:span)?\[data-sc-content=["']?([\w-]+)["']?]$""")
    private val RGB = Regex("""rgba?\(\s*(\d{1,3})[\s,]+(\d{1,3})[\s,]+(\d{1,3})\s*(?:[,/]\s*[\d.]+%?\s*)?\)""")

    /** `data-sc-content` name → its colours; names without a background colour are left out. */
    fun parse(css: String?): Map<String, Tag.Style> {
        if (css.isNullOrBlank()) return emptyMap()
        val backgrounds = HashMap<String, Int>()
        val texts = HashMap<String, Int>()
        for (rule in RULE.findAll(css.replace(COMMENT, ""))) {
            val names = rule.groupValues[1].split(',').mapNotNull { SELECTOR.find(it.trim())?.groupValues?.get(1) }
            if (names.isEmpty()) continue
            for (declaration in rule.groupValues[2].split(';')) {
                val property = declaration.substringBefore(':', "").trim().lowercase()
                val value = color(declaration.substringAfter(':', "").replace("!important", "")) ?: continue
                when (property) {
                    "background-color", "background" -> names.forEach { backgrounds[it] = value }
                    "color" -> names.forEach { texts[it] = value }
                }
            }
        }
        return backgrounds.mapValues { (name, background) -> Tag.Style(background, texts[name]) }
    }

    /** A CSS colour as 0xAARRGGBB (opaque): `#rgb`, `#rrggbb`, `rgb(…)` or a common colour name. */
    fun color(value: String): Int? {
        val v = value.trim().lowercase()
        if (v.startsWith("#")) {
            val hex = v.drop(1)
            val rgb = when (hex.length) {
                3, 4 -> hex.take(3).map { "$it$it" }.joinToString("")
                6, 8 -> hex.take(6)
                else -> return null
            }
            return rgb.toIntOrNull(16)?.let { OPAQUE or it }
        }
        RGB.matchEntire(v)?.let { m ->
            val (r, g, b) = m.destructured.toList().map { it.toInt().coerceIn(0, 255) }
            return OPAQUE or (r shl 16) or (g shl 8) or b
        }
        return NAMED[v]?.let { OPAQUE or it }
    }

    private const val OPAQUE = 0xFF000000.toInt()

    /** The CSS colour names dictionaries are likely to use for a tag. */
    private val NAMED = mapOf(
        "black" to 0x000000, "white" to 0xFFFFFF, "gray" to 0x808080, "grey" to 0x808080,
        "silver" to 0xC0C0C0, "dimgray" to 0x696969, "dimgrey" to 0x696969, "darkgray" to 0xA9A9A9,
        "darkgrey" to 0xA9A9A9, "lightgray" to 0xD3D3D3, "lightgrey" to 0xD3D3D3,
        "red" to 0xFF0000, "darkred" to 0x8B0000, "crimson" to 0xDC143C, "firebrick" to 0xB22222,
        "maroon" to 0x800000, "brown" to 0xA52A2A, "orange" to 0xFFA500, "darkorange" to 0xFF8C00,
        "gold" to 0xFFD700, "yellow" to 0xFFFF00, "olive" to 0x808000, "green" to 0x008000,
        "darkgreen" to 0x006400, "seagreen" to 0x2E8B57, "lime" to 0x00FF00, "teal" to 0x008080,
        "cyan" to 0x00FFFF, "aqua" to 0x00FFFF, "blue" to 0x0000FF, "navy" to 0x000080,
        "darkblue" to 0x00008B, "royalblue" to 0x4169E1, "steelblue" to 0x4682B4,
        "dodgerblue" to 0x1E90FF, "indigo" to 0x4B0082, "purple" to 0x800080, "violet" to 0xEE82EE,
        "magenta" to 0xFF00FF, "fuchsia" to 0xFF00FF, "pink" to 0xFFC0CB, "tomato" to 0xFF6347,
        "slategray" to 0x708090, "slategrey" to 0x708090, "darkslategray" to 0x2F4F4F,
    )
}
