package io.github.louscmh.senrigan.ocr

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The ocr.json format (schema: prototype/README.md, version 2), produced from Lens and ML Kit
 * alike. Blocks are in reading order; a block's [OcrBlock.text] is its main lines (not furigana,
 * not ignored) joined without separators. Character indexes are code points: one [OcrChar] per
 * code point.
 */
@Serializable
data class OcrDocument(
    val version: Int = SCHEMA_VERSION,
    val source: String,
    val image: ImageSize,
    val blocks: List<OcrBlock>,
) {
    fun line(block: Int, line: Int): OcrLine = blocks[block].lines[line]

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 2

        val JSON = Json {
            encodeDefaults = true
            prettyPrint = false
        }

        fun fromJson(text: String): OcrDocument = JSON.decodeFromString(serializer(), text)
    }
}

@Serializable
data class ImageSize(val width: Int, val height: Int)

@Serializable
data class OcrBlock(
    val box: Box,
    val orientation: Orientation,
    val lines: List<OcrLine>,
    val text: String = "",
)

@Serializable
data class OcrLine(
    val text: String,
    val box: Box,
    val orientation: Orientation,
    /** Ruby text: never a tap target, not part of block text or sentences. */
    val furigana: Boolean = false,
    /** No kana or kanji (misread icons, UI labels): treated like furigana. */
    val ignored: Boolean = false,
    val chars: List<OcrChar>,
) {
    /** Lines that count as text: tap targets, runs and sentences. */
    val isMain: Boolean get() = !furigana && !ignored && text.isNotEmpty()

    /** Size across the reading axis. */
    val thickness: Double get() = if (orientation == Orientation.VERTICAL) box.w else box.h

    val readingAxis: Axis get() = if (orientation == Orientation.VERTICAL) Axis.Y else Axis.X
}

@Serializable
data class OcrChar(
    val text: String,
    val box: Box,
    /** True when the box was estimated by splitting a word or line box; false if the engine gave it. */
    val estimated: Boolean,
)

@Serializable
enum class Orientation {
    @SerialName("horizontal") HORIZONTAL,

    /** Top to bottom, columns right to left. */
    @SerialName("vertical") VERTICAL,
}
