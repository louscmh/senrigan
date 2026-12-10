package io.github.louscmh.senrigan.core.text

import java.text.Normalizer

/** Kana/width helpers. Self-contained; behaviour modelled on Yomitan's Japanese text preprocessors. */
object JapaneseText {
    private const val HIRAGANA_START = 'ぁ'
    private const val HIRAGANA_END = 'ゖ'
    private const val KANA_OFFSET = 0x60 // ァ (U+30A1) - ぁ (U+3041)

    fun isHiragana(c: Char) = c in '぀'..'ゟ'
    fun isKatakana(c: Char) = c in '゠'..'ヿ'
    fun isKana(c: Char) = isHiragana(c) || isKatakana(c)

    /**
     * Does [text] contain both hiragana and katakana letters? The marks both scripts share
     * (ー, ・, ゠ and the voicing marks) count as neither; half-width katakana counts as katakana.
     */
    fun mixesKanaScripts(text: String): Boolean {
        var hiragana = false
        var katakana = false
        for (c in text) {
            when (c) {
                in HIRAGANA_START..HIRAGANA_END, 'ゝ', 'ゞ' -> hiragana = true
                in 'ァ'..'ヺ', 'ヽ', 'ヾ', in 'ｦ'..'ｯ', in 'ｱ'..'ﾝ' -> katakana = true
            }
            if (hiragana && katakana) return true
        }
        return false
    }

    fun katakanaToHiragana(text: String): String = text.mapChars { c ->
        when (c) {
            in 'ァ'..'ヶ' -> c - KANA_OFFSET
            'ヽ' -> 'ゝ'
            'ヾ' -> 'ゞ'
            else -> c
        }
    }

    fun hiraganaToKatakana(text: String): String = text.mapChars { c ->
        when (c) {
            in HIRAGANA_START..HIRAGANA_END -> c + KANA_OFFSET
            'ゝ' -> 'ヽ'
            'ゞ' -> 'ヾ'
            else -> c
        }
    }

    /** ＡＢＣ１２３ → ABC123 (full-width ASCII letters and digits only). */
    fun fullWidthAlphanumericToAscii(text: String): String = text.mapChars { c ->
        if (c in '０'..'９' || c in 'Ａ'..'Ｚ' || c in 'ａ'..'ｚ') c - 0xFEE0 else c
    }

    /** ABC123 → ＡＢＣ１２３. */
    fun asciiAlphanumericToFullWidth(text: String): String = text.mapChars { c ->
        if (c in '0'..'9' || c in 'A'..'Z' || c in 'a'..'z') c + 0xFEE0 else c
    }

    /** ｶﾞｷﾞｮｳ → ガギョウ, including voiced/semi-voiced marks that follow a half-width kana. */
    fun halfWidthKatakanaToFullWidth(text: String): String {
        if (text.none { it in '｡'..'ﾟ' }) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val full = HALF_TO_FULL[c]
            if (full == null) {
                sb.append(c); i++; continue
            }
            val next = text.getOrNull(i + 1)
            val combined = when (next) {
                'ﾞ' -> DAKUTEN[full]
                'ﾟ' -> HANDAKUTEN[full]
                else -> null
            }
            if (combined != null) {
                sb.append(combined); i += 2
            } else {
                sb.append(full); i++
            }
        }
        return sb.toString()
    }

    /**
     * NFC: joins combining (han)dakuten (か + U+3099 → が) and maps CJK compatibility
     * ideographs to their unified forms.
     */
    fun normalizeCombining(text: String): String =
        if (Normalizer.isNormalized(text, Normalizer.Form.NFC)) text else Normalizer.normalize(text, Normalizer.Form.NFC)

    /**
     * すっっごーーい → すっごーい (collapse) or すごい (full). Only runs between other characters
     * are touched, so leading/trailing っ/ー are kept, as in Yomitan's collapseEmphaticSequences.
     */
    fun collapseEmphatic(text: String, full: Boolean): String {
        if (text.none { it in EMPHATIC }) return text
        val start = text.indexOfFirst { it !in EMPHATIC }
        if (start < 0) return text
        val end = text.indexOfLast { it !in EMPHATIC }
        val sb = StringBuilder(text.substring(0, start))
        var i = start
        while (i <= end) {
            val c = text[i]
            if (c in EMPHATIC) {
                var j = i
                while (j <= end && text[j] == c) j++
                if (!full) sb.append(c)
                i = j
            } else {
                sb.append(c); i++
            }
        }
        sb.append(text, end + 1, text.length)
        return sb.toString()
    }

    private val EMPHATIC = setOf('っ', 'ッ', 'ー')

    private inline fun String.mapChars(f: (Char) -> Char): String {
        var changed = false
        val chars = CharArray(length) { i -> f(this[i]).also { if (it != this[i]) changed = true } }
        return if (changed) String(chars) else this
    }

    private val HALF_TO_FULL: Map<Char, Char> = run {
        val half = "｡｢｣､･ｦｧｨｩｪｫｬｭｮｯｰｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝﾞﾟ"
        val full = "。「」、・ヲァィゥェォャュョッーアイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワン゛゜"
        check(half.length == full.length)
        half.indices.associate { half[it] to full[it] }
    }

    private val DAKUTEN: Map<Char, Char> = run {
        val base = "カキクケコサシスセソタチツテトハヒフヘホウ"
        val voiced = "ガギグゲゴザジズゼゾダヂヅデドバビブベボヴ"
        base.indices.associate { base[it] to voiced[it] }
    }

    private val HANDAKUTEN: Map<Char, Char> = run {
        val base = "ハヒフヘホ"
        val semi = "パピプペポ"
        base.indices.associate { base[it] to semi[it] }
    }
}
