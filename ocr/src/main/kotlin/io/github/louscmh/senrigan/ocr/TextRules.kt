package io.github.louscmh.senrigan.ocr

/**
 * Character classes and the text fixes applied while normalizing OCR output: half-width
 * punctuation next to Japanese text, and Lens's `・・・` for `…`.
 * Ported from prototype/gameocr_proto/ocr.py.
 */
object TextRules {
    /** Relative advance: East Asian Width narrow (Na) or half-width (H) = ½, else 1. */
    fun charWeight(cp: Int): Double = if (isNarrow(cp)) 0.5 else 1.0

    /** Unicode 15 EastAsianWidth.txt classes Na and H (Java has no API for this). */
    private fun isNarrow(cp: Int): Boolean =
        cp in 0x20..0x7E || cp in 0xA2..0xA3 || cp in 0xA5..0xA6 || cp == 0xAC || cp == 0xAF ||
            cp in 0x27E6..0x27ED || cp in 0x2985..0x2986 ||
            cp == 0x20A9 || cp in 0xFF61..0xFFBE || cp in 0xFFC2..0xFFC7 || cp in 0xFFCA..0xFFCF ||
            cp in 0xFFD2..0xFFD7 || cp in 0xFFDA..0xFFDC || cp in 0xFFE8..0xFFEE

    fun isKana(cp: Int): Boolean = cp in 0x3040..0x30FF || cp == 'ー'.code

    /** Kana, kanji (incl. extensions), CJK punctuation and full-width forms. */
    fun isJapanese(cp: Int): Boolean =
        isKana(cp) || cp in 0x3000..0x303F || cp in 0x3400..0x9FFF || cp in 0xF900..0xFAFF ||
            cp in 0xFF01..0xFF9F || cp in 0x20000..0x3FFFF

    /** Kana (incl. half-width katakana) or kanji: what makes a line worth tapping. */
    fun isJapaneseLetter(cp: Int): Boolean =
        isKana(cp) || cp in 0xFF66..0xFF9D || cp in 0x3400..0x9FFF || cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x3FFFF || cp == '々'.code || cp == '〆'.code || cp == 'ヶ'.code

    /** Half-width punctuation that OCR engines emit for full-width glyphs; mapped 1:1. */
    val HALF_TO_FULL: Map<Int, Int> = mapOf(
        '!' to '！', '?' to '？', '(' to '（', ')' to '）', ':' to '：', ';' to '；', '~' to '～',
        '｡' to '。', '｢' to '「', '｣' to '」', '､' to '、', '･' to '・',
    ).entries.associate { (k, v) -> k.code to v.code }

    private val PUNCT: Set<Int> = HALF_TO_FULL.keys + HALF_TO_FULL.values

    /**
     * Make half-width punctuation full-width when it sits next to Japanese text: the nearest
     * non-punctuation character before or after it (skipping runs like `!?`, no whitespace in
     * between) is Japanese. `Wi-Fi?` stays; `うん!!` becomes `うん！！`. Same code-point count.
     */
    fun normalizePunctuation(text: String): String {
        val cps = text.codePoints().toArray()
        fun neighbor(start: Int, step: Int): Int? {
            var i = start + step
            while (i in cps.indices && cps[i] in PUNCT) i += step
            return if (i in cps.indices && !isSpace(cps[i])) cps[i] else null
        }
        val out = StringBuilder(text.length)
        for ((i, cp) in cps.withIndex()) {
            val full = HALF_TO_FULL[cp]
            val near = full != null && listOf(neighbor(i, -1), neighbor(i, 1)).any { it != null && isJapanese(it) }
            out.appendCodePoint(if (near) full!! else cp)
        }
        return out.toString()
    }

    private fun isSpace(cp: Int) = Character.isWhitespace(cp) || Character.isSpaceChar(cp)

    /**
     * Lens reads `……` as `・・・・・・`. Each run of three `・` (counted from the start of a run of
     * dots) becomes one `…` whose box is the union of the dot boxes; leftover dots stay.
     */
    fun mergeEllipsis(chars: List<OcrChar>): List<OcrChar> {
        val out = ArrayList<OcrChar>(chars.size)
        var i = 0
        while (i < chars.size) {
            if (i + 2 < chars.size && (0..2).all { chars[i + it].text == "・" }) {
                val dots = chars.subList(i, i + 3)
                out += OcrChar("…", Box.union(dots.map { it.box }).rounded(), dots.all { it.estimated })
                i += 3
            } else {
                out += chars[i]
                i++
            }
        }
        return out
    }
}

/** The code points of a string as one-character strings. */
internal fun String.codePointStrings(): List<String> =
    codePoints().toArray().map { String(Character.toChars(it)) }
