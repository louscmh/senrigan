package io.github.louscmh.senrigan.ocr

import io.github.louscmh.senrigan.ocr.lens.LensLayout
import io.github.louscmh.senrigan.ocr.lens.LensLine
import io.github.louscmh.senrigan.ocr.lens.LensParagraph
import io.github.louscmh.senrigan.ocr.lens.LensWord
import io.github.louscmh.senrigan.ocr.lens.NormBox

/**
 * Hand-built documents (port of prototype/tests/conftest.py `make_doc`). Each [Spec] is one line:
 * top-left of its first character at ([x], [y]), [size] = character advance, its own block unless
 * [block] is given.
 */
data class Spec(
    val text: String,
    val x: Double,
    val y: Double,
    val size: Double,
    val vertical: Boolean = false,
    val angle: Double = 0.0,
    val block: Int? = null,
)

fun makeDoc(vararg specs: Spec, width: Int = 1000, height: Int = 1000): OcrDocument {
    val blocks = sortedMapOf<Int, MutableList<OcrLine>>()
    for ((i, s) in specs.withIndex()) {
        val cps = s.text.codePointStrings()
        val n = cps.size
        val (w, h) = if (s.vertical) s.size to s.size * n else s.size * n to s.size
        val lineBox = Box(s.x + w / 2, s.y + h / 2, w, h, s.angle)
        val axis = if (s.vertical) Axis.Y else Axis.X
        val chars = cps.mapIndexed { k, c ->
            OcrChar(c, lineBox.subBox(axis, k.toDouble() / n, (k + 1).toDouble() / n).rounded(), estimated = true)
        }
        val orientation = if (s.vertical) Orientation.VERTICAL else Orientation.HORIZONTAL
        blocks.getOrPut(s.block ?: i) { mutableListOf() } += OcrLine(s.text, lineBox.rounded(), orientation, chars = chars)
    }
    val doc = OcrDocument(
        source = "test",
        image = ImageSize(width, height),
        blocks = blocks.values.map { lines -> OcrBlock(lines.first().box, lines.first().orientation, lines) },
    )
    return DocumentPasses.finish(doc)
}

fun OcrDocument.allLines(): List<OcrLine> = blocks.flatMap { it.lines }

/**
 * One paragraph of a hand-built Lens reply: a single line whose [words] sit side by side, [size] px
 * per character, top-left of the first word at ([x], [y]). [rotation] is Lens's rotation_z in
 * radians; [vertical] its top-to-bottom writing direction (Lens reports misread icons that way).
 */
data class LensSpec(
    val words: List<String>,
    val x: Double,
    val y: Double,
    val size: Double,
    val rotation: Double = 0.0,
    val vertical: Boolean = false,
)

/**
 * A Lens reply built by hand, as [LensLayout.fromLensJson] would read it from a saved lens.json:
 * for Lens's quirks (dots for an ellipsis, icons read as letters) without a real capture.
 */
fun lensLayout(vararg specs: LensSpec, width: Int = 1280, height: Int = 720): LensLayout {
    fun norm(x: Double, y: Double, w: Double, h: Double, rotation: Double) =
        NormBox((x + w / 2) / width, (y + h / 2) / height, w / width, h / height, rotation)
    return LensLayout(width, height, specs.map { s ->
        var x = s.x
        val words = s.words.map { text ->
            val w = s.size * text.codePointCount(0, text.length)
            LensWord(text, "", norm(x, s.y, w, s.size, s.rotation)).also { x += w }
        }
        val box = norm(s.x, s.y, x - s.x, s.size, s.rotation)
        LensParagraph(box, s.vertical, listOf(LensLine(box, words)))
    })
}
