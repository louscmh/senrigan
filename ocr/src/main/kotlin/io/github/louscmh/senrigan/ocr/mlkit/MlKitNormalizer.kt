package io.github.louscmh.senrigan.ocr.mlkit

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
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** A point in image pixels. */
data class Point(val x: Double, val y: Double)

/**
 * ML Kit's text result as plain data (the app copies `com.google.mlkit.vision.text.Text` into
 * this), so the conversion to ocr.json can be tested on the JVM. Corner points are ML Kit's: four
 * points clockwise from the top-left of the text as read.
 */
data class MlKitText(val width: Int, val height: Int, val blocks: List<MlKitBlock>)

data class MlKitBlock(val lines: List<MlKitLine>)

data class MlKitLine(val text: String, val corners: List<Point>, val elements: List<MlKitElement>)

data class MlKitElement(val text: String, val corners: List<Point>, val symbols: List<MlKitSymbol>)

data class MlKitSymbol(val text: String, val corners: List<Point>)

/**
 * ML Kit (Japanese text recognition) → ocr.json. ML Kit gives block → line → element → symbol
 * boxes, so character boxes are real ([OcrChar.estimated] = false) when symbols are present.
 * It has no writing direction: a line is vertical when it's clearly taller than wide and its
 * symbols advance downwards.
 */
object MlKitNormalizer {
    fun normalize(text: MlKitText): OcrDocument {
        val blocks = text.blocks.mapNotNull { block ->
            val lines = block.lines.mapNotNull(::line)
            if (lines.isEmpty()) return@mapNotNull null
            val vertical = lines.count { it.orientation == Orientation.VERTICAL } * 2 > lines.size
            val orientation = if (vertical) Orientation.VERTICAL else Orientation.HORIZONTAL
            OcrBlock(
                box = Box.union(lines.map { it.box }).rounded(),
                orientation = orientation,
                lines = lines.map { it.copy(orientation = orientation) },
            )
        }
        return DocumentPasses.finish(OcrDocument(source = "mlkit", image = ImageSize(text.width, text.height), blocks = blocks))
    }

    private fun line(line: MlKitLine): OcrLine? {
        val symbols = line.elements.flatMap { it.symbols }.filter { it.text.isNotBlank() }
        val raw: List<Pair<String, Box?>> = if (symbols.isNotEmpty()) {
            symbols.flatMap { s -> s.text.codePointStrings().map { it to boxOf(s.corners) } }
        } else {
            line.text.codePointStrings().filter { it.isNotBlank() }.map { it to null }
        }
        if (raw.isEmpty()) return null
        val box = boxOf(line.corners)
        val vertical = isVertical(box, raw.mapNotNull { it.second })
        val lineBox = if (vertical) uprightTall(box) else box
        val axis = if (vertical) Axis.Y else Axis.X

        val texts = TextRules.normalizePunctuation(raw.joinToString("") { it.first }).codePointStrings()
        val chars = if (raw.all { it.second != null }) {
            texts.mapIndexed { i, t -> OcrChar(t, raw[i].second!!.let { if (vertical) uprightTall(it) else it }.rounded(), estimated = false) }
        } else {
            // No symbol boxes: split the line box by character width, like Lens words.
            val weights = texts.map { TextRules.charWeight(it.codePointAt(0)) }
            val total = weights.sum()
            var pos = 0.0
            texts.mapIndexed { i, t ->
                val start = pos
                pos += weights[i] / total
                OcrChar(t, lineBox.subBox(axis, start, pos).rounded(), estimated = true)
            }
        }
        val merged = TextRules.mergeEllipsis(chars)
        return OcrLine(
            text = merged.joinToString("") { it.text },
            box = lineBox.rounded(),
            orientation = if (vertical) Orientation.VERTICAL else Orientation.HORIZONTAL,
            chars = merged,
        )
    }

    /** A rotated box from four corners (top-left, top-right, bottom-right, bottom-left as read). */
    fun boxOf(c: List<Point>): Box {
        require(c.size == 4) { "expected 4 corner points, got ${c.size}" }
        val cx = c.sumOf { it.x } / 4
        val cy = c.sumOf { it.y } / 4
        val w = (hypot(c[1].x - c[0].x, c[1].y - c[0].y) + hypot(c[2].x - c[3].x, c[2].y - c[3].y)) / 2
        val h = (hypot(c[3].x - c[0].x, c[3].y - c[0].y) + hypot(c[2].x - c[1].x, c[2].y - c[1].y)) / 2
        val angle = Math.toDegrees(atan2(c[1].y - c[0].y, c[1].x - c[0].x))
        return Box(cx, cy, w, h, angle)
    }

    /**
     * ML Kit reports vertical text either as a tall upright box or as a wide box rotated by ±90°.
     * ocr.json wants vertical lines as tall boxes with angle ≈ 0 (reading axis = local y).
     */
    private fun uprightTall(b: Box): Box =
        if (abs(abs(b.angle) - 90) < 20) Box(b.cx, b.cy, b.h, b.w, 0.0) else b

    private fun isVertical(line: Box, symbols: List<Box>): Boolean {
        val upright = uprightTall(line)
        if (upright.h < 1.5 * upright.w) return false
        if (symbols.size < 2) return true
        val dy = symbols.last().cy - symbols.first().cy
        val dx = symbols.last().cx - symbols.first().cx
        return dy > abs(dx)
    }
}
