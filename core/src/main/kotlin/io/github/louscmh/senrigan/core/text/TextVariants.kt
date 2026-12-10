package io.github.louscmh.senrigan.core.text

/**
 * A text preprocessor with several options; each option either leaves the text alone or
 * produces a variant. Mirrors Yomitan's TextProcessor/`_getTextVariants`.
 */
class TextProcessor(val id: String, val options: List<(String) -> String>)

object TextVariants {
    /** Yomitan's Japanese preprocessors that matter for dictionary lookup, in Yomitan's order. */
    val japanese: List<TextProcessor> = listOf(
        TextProcessor("convertHalfWidthCharacters", listOf({ it }, JapaneseText::halfWidthKatakanaToFullWidth)),
        TextProcessor("normalizeCombiningCharacters", listOf({ it }, JapaneseText::normalizeCombining)),
        TextProcessor(
            "alphanumericWidthVariants",
            listOf({ it }, JapaneseText::fullWidthAlphanumericToAscii, JapaneseText::asciiAlphanumericToFullWidth),
        ),
        TextProcessor(
            "convertHiraganaToKatakana",
            listOf({ it }, JapaneseText::hiraganaToKatakana, JapaneseText::katakanaToHiragana),
        ),
        TextProcessor(
            "collapseEmphaticSequences",
            listOf({ it }, { JapaneseText.collapseEmphatic(it, full = false) }, { JapaneseText.collapseEmphatic(it, full = true) }),
        ),
    )

    /**
     * Every distinct variant of [text] with the processor chains that produce it. A processor
     * only joins a chain when it actually changed the text, so the original text maps to `[[]]`.
     */
    fun generate(text: String, processors: List<TextProcessor> = japanese): Map<String, List<List<String>>> {
        var current: Map<String, List<List<String>>> = mapOf(text to listOf(emptyList()))
        for (processor in processors) {
            val next = LinkedHashMap<String, MutableList<List<String>>>()
            for ((variant, chains) in current) {
                for (option in processor.options) {
                    val result = option(variant)
                    val newChains = if (result == variant) chains else chains.map { it + processor.id }
                    val bucket = next.getOrPut(result) { mutableListOf() }
                    for (chain in newChains) if (chain !in bucket) bucket += chain
                }
            }
            current = next
        }
        return current
    }
}
