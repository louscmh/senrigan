package io.github.louscmh.senrigan.ocr.lens

import io.github.louscmh.senrigan.ocr.Axis
import io.github.louscmh.senrigan.ocr.Box
import io.github.louscmh.senrigan.ocr.DocumentPasses
import io.github.louscmh.senrigan.ocr.ImageSize
import io.github.louscmh.senrigan.ocr.OcrBlock
import io.github.louscmh.senrigan.ocr.OcrChar
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.OcrLine
import io.github.louscmh.senrigan.ocr.Orientation
import io.github.louscmh.senrigan.ocr.TextRules
import io.github.louscmh.senrigan.ocr.codePointStrings
import kotlin.math.max

/**
 * Lens layout → ocr.json (schema: prototype/README.md). Lens gives paragraph → line → word boxes
 * but no character boxes, so those are estimated by splitting each word box along the reading
 * axis, weighted by character width. Ported from prototype/gameocr_proto/ocr.py.
 */
object LensNormalizer {
    fun normalize(layout: LensLayout): OcrDocument {
        val w = layout.imageWidth
        val h = layout.imageHeight
        val blocks = layout.paragraphs.mapNotNull { para ->
            val orientation = if (para.vertical) Orientation.VERTICAL else Orientation.HORIZONTAL
            val axis = if (para.vertical) Axis.Y else Axis.X
            val lines = para.lines.mapNotNull { line ->
                val words = normalizeWords(line.words.filter { it.text.isNotEmpty() })
                if (words.isEmpty()) return@mapNotNull null
                val chars = ArrayList<OcrChar>()
                var prevBox: Box? = null
                for ((i, word) in words.withIndex()) {
                    val wbox = word.box?.toPixels(w, h) ?: error("Lens word without geometry: ${word.text}")
                    // A separator only matters between words; Lens also puts one after the last word.
                    val sep = if (i > 0) words[i - 1].separator else null
                    if (prevBox != null && !sep.isNullOrEmpty()) chars += splitChars(sep, gapBox(prevBox, wbox, axis), axis)
                    chars += splitChars(word.text, wbox, axis)
                    prevBox = wbox
                }
                val merged = TextRules.mergeEllipsis(chars)
                OcrLine(
                    text = merged.joinToString("") { it.text },
                    box = line.box.toPixels(w, h).rounded(),
                    orientation = orientation,
                    chars = merged,
                )
            }
            if (lines.isEmpty()) null
            else OcrBlock(box = para.box.toPixels(w, h).rounded(), orientation = orientation, lines = lines)
        }
        return DocumentPasses.finish(OcrDocument(source = "lens", image = ImageSize(w, h), blocks = blocks))
    }

    /**
     * normalizePunctuation over a whole line (so neighbours in other words count), written back
     * into the words before character boxes are estimated (full-width glyphs get full width).
     */
    private fun normalizeWords(words: List<LensWord>): List<LensWord> {
        val pieces = words.flatMap { listOf(it.text, it.separator.orEmpty()) }
        val normalized = TextRules.normalizePunctuation(pieces.joinToString("")).codePointStrings()
        var pos = 0
        return words.map { word ->
            val n = word.text.codePointCount(0, word.text.length)
            val s = word.separator.orEmpty().let { it.codePointCount(0, it.length) }
            val text = normalized.subList(pos, pos + n).joinToString("")
            val sep = normalized.subList(pos + n, pos + n + s).joinToString("")
            pos += n + s
            // Keep "missing" and "empty" separators apart, as the input had them.
            word.copy(text = text, separator = if (word.separator == null) null else sep)
        }
    }

    /** Estimated per-character boxes: [box] divided along [axis] by character width. */
    private fun splitChars(text: String, box: Box, axis: Axis): List<OcrChar> {
        val cps = text.codePoints().toArray()
        val weights = cps.map { TextRules.charWeight(it) }
        val total = weights.sum().takeIf { it > 0 } ?: 1.0
        var pos = 0.0
        return cps.mapIndexed { i, cp ->
            val start = pos
            pos += weights[i] / total
            OcrChar(String(Character.toChars(cp)), box.subBox(axis, start, pos).rounded(), estimated = true)
        }
    }

    /** Box for an inter-word separator: the space between two word boxes along the reading axis. */
    private fun gapBox(prev: Box, next: Box, axis: Axis): Box = if (axis == Axis.X) {
        val left = prev.cx + prev.w / 2
        val right = next.cx - next.w / 2
        Box((left + right) / 2, (prev.cy + next.cy) / 2, max(right - left, 0.0), prev.h, prev.angle)
    } else {
        val top = prev.cy + prev.h / 2
        val bottom = next.cy - next.h / 2
        Box((prev.cx + next.cx) / 2, (top + bottom) / 2, prev.w, max(bottom - top, 0.0), prev.angle)
    }

    private fun NormBox.toPixels(w: Int, h: Int) =
        Box(centerX * w, centerY * h, width * w, height * h, Math.toDegrees(rotationZ))
}
