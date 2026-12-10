package io.github.louscmh.senrigan.core.text

/**
 * Splits a term's reading over its kanji and kana, ported from Yomitan's `distributeFurigana`
 * and the `furiganaPlain` Anki helper (ext/js/language/ja/japanese.js,
 * ext/js/templates/anki-template-renderer.js; GPL-3.0-or-later, commit 64b4eba).
 *
 * The term is cut into runs of kana and non-kana; kana runs must appear in the reading, and the
 * reading between them goes to the non-kana run. So 誰も/だれも → 誰[だれ]も and
 * 引き出し/ひきだし → 引[ひ]き 出[だ]し; a kanji compound stays one run (野球[やきゅう]), since
 * nothing here knows the readings of single kanji. If the split is ambiguous or impossible, the
 * whole term gets the whole reading.
 */
object Furigana {
    data class Segment(val text: String, val reading: String)

    fun distribute(term: String, reading: String): List<Segment> {
        if (reading == term) return listOf(Segment(term, ""))
        val groups = mutableListOf<Group>()
        var pre: Group? = null
        var isKanaPre: Boolean? = null
        var i = 0
        while (i < term.length) {
            val cp = term.codePointAt(i)
            val c = String(Character.toChars(cp))
            val isKana = isKana(cp)
            if (isKana == isKanaPre) {
                pre!!.text += c
            } else {
                pre = Group(isKana, c)
                groups.add(pre)
                isKanaPre = isKana
            }
            i += c.length
        }
        for (g in groups) if (g.isKana) g.textNormalized = toHiragana(g.text)
        return segmentize(reading, toHiragana(reading), groups, 0) ?: listOf(Segment(term, reading))
    }

    /**
     * Anki's bracket format (`{{furigana:Field}}`): 誰[だれ]も, 引[ひ]き 出[だ]し. A space goes
     * before each reading segment that follows other text, so Anki knows where the base starts.
     */
    fun brackets(term: String, reading: String): String = buildString {
        for ((text, r) in distribute(term, reading)) {
            if (r.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append(text).append('[').append(r).append(']')
            } else {
                append(text)
            }
        }
    }

    private class Group(val isKana: Boolean, var text: String, var textNormalized: String? = null)

    private fun segmentize(reading: String, readingNormalized: String, groups: List<Group>, start: Int): List<Segment>? {
        val groupCount = groups.size - start
        if (groupCount <= 0) return if (reading.isEmpty()) emptyList() else null
        val group = groups[start]
        val textLength = group.text.length
        if (group.isKana) {
            val normalized = group.textNormalized
            if (normalized != null && readingNormalized.startsWith(normalized)) {
                val segments = segmentize(reading.substring(textLength), readingNormalized.substring(textLength), groups, start + 1)
                if (segments != null) {
                    return if (reading.startsWith(group.text)) listOf(Segment(group.text, "")) + segments
                    else kanaSegments(group.text, reading) + segments
                }
            }
            return null
        }
        var result: List<Segment>? = null
        var i = reading.length
        while (i >= textLength) {
            val segments = segmentize(reading.substring(i), readingNormalized.substring(i), groups, start + 1)
            if (segments != null) {
                if (result != null) return null // more than one way to split the tail: ambiguous
                result = listOf(Segment(group.text, reading.substring(0, i))) + segments
            }
            if (groupCount == 1) break // only one way to split the last non-kana group
            i--
        }
        return result
    }

    /** A kana run whose script differs from the reading's (カタカナ over かたかな): reading only where they differ. */
    private fun kanaSegments(text: String, reading: String): List<Segment> {
        val out = mutableListOf<Segment>()
        var start = 0
        var state = reading.getOrNull(0) == text[0]
        for (i in 1 until text.length) {
            val newState = reading.getOrNull(i) == text[i]
            if (state == newState) continue
            out.add(Segment(text.substring(start, i), if (state) "" else reading.substring(start, i)))
            state = newState
            start = i
        }
        out.add(Segment(text.substring(start), if (state) "" else reading.substring(start, text.length)))
        return out
    }

    private fun isKana(cp: Int) = cp in 0x3040..0x309F || cp in 0x30A0..0x30FF

    /** Yomitan's convertKatakanaToHiragana: ヴ etc. shift down, ヵヶ stay, ー becomes the previous vowel. */
    private fun toHiragana(text: String): String {
        val sb = StringBuilder()
        for (c in text) {
            when {
                c == 'ヵ' || c == 'ヶ' -> sb.append(c)
                c == 'ー' -> sb.append(sb.lastOrNull()?.let(::prolonged) ?: c)
                c in 'ァ'..'ヶ' -> sb.append(c - 0x60)
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private val VOWELS = mapOf(
        'a' to "あかさたなはまやらわがざだばぱぁゃゎアカサタナハマヤラワガザダバパァャヮ",
        'i' to "いきしちにひみりぎじぢびぴぃイキシチニヒミリギジヂビピィ",
        'u' to "うくすつぬふむゆるぐずづぶぷぅゅっウクスツヌフムユルグズヅブプゥュッヴ",
        'e' to "えけせてねへめれげぜでべぺぇエケセテネヘメレゲゼデベペェ",
        'o' to "おこそとのほもよろをごぞどぼぽぉょオコソトノホモヨロヲゴゾドボポォョ",
    )

    private fun prolonged(previous: Char): Char? = when (VOWELS.entries.firstOrNull { previous in it.value }?.key) {
        'a' -> 'あ'
        'i' -> 'い'
        'u' -> 'う'
        'e' -> 'え'
        'o' -> 'う'
        else -> null
    }
}
