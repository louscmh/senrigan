package io.github.louscmh.senrigan.ocr.tap

import io.github.louscmh.senrigan.ocr.Axis
import io.github.louscmh.senrigan.ocr.OcrBlock
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.OcrLine
import io.github.louscmh.senrigan.ocr.Orientation
import kotlin.math.abs
import kotlin.math.max

/** A character in a document: block, line and character (code point) index. */
data class CharRef(val block: Int, val line: Int, val char: Int)

/**
 * Text a reader sees as continuous: the main lines of a block joined without separators,
 * extended into following blocks when the text clearly continues there. Lookups and sentences
 * work on run text. [chars] holds one string per code point, parallel to [refs].
 */
class Run(val refs: List<CharRef>, val chars: List<String>) {
    val text: String = chars.joinToString("")
    val length: Int get() = chars.size

    /** Text of characters [start, end) (code-point offsets). */
    fun slice(start: Int, end: Int): String = chars.subList(start, end).joinToString("")
}

data class Hit(
    val ref: CharRef,
    /** Index into [TapMapper.runs]. */
    val run: Int,
    /** Character (code point) offset in that run. */
    val offset: Int,
    /** Pixels from the line box (0 = inside). */
    val distance: Double,
)

/** A sentence of a run: run offsets [start, end), code points. */
data class Sentence(val text: String, val start: Int, val end: Int)

/** Tap → character mapping, runs and sentences. Ported from prototype/gameocr_proto/tap.py. */
object TapMapper {
    /**
     * A tap further than this many line-thicknesses from every line is "no hit" (the overlay
     * closes on taps outside text).
     */
    const val MAX_TAP_DISTANCE = 1.0

    private val SENTENCE_END = "。！？!?".toSet()
    private val CLOSERS = "」』）)〉》】\"'”’".toSet()

    fun runs(doc: OcrDocument): List<Run> {
        val refs = mutableListOf<MutableList<CharRef>>()
        val chars = mutableListOf<MutableList<String>>()
        var prev: OcrBlock? = null
        for ((bi, block) in doc.blocks.withIndex()) {
            val lines = mainLines(block)
            if (lines.isEmpty()) continue
            if (prev == null || !continues(prev, block)) {
                refs += mutableListOf<CharRef>()
                chars += mutableListOf<String>()
            }
            for ((li, line) in lines) for ((ci, ch) in line.chars.withIndex()) {
                refs.last() += CharRef(bi, li, ci)
                chars.last() += ch.text
            }
            prev = block
        }
        return refs.indices.map { Run(refs[it], chars[it]) }
    }

    /**
     * Map a tap to the nearest character of the nearest main line.
     *
     * Inside a line box, the character under the tap wins (or the nearest along the reading axis,
     * for taps in a gap). Outside every box, the nearest line counts only within
     * [MAX_TAP_DISTANCE] line-thicknesses; beyond that the result is null ("no hit").
     */
    fun hitTest(doc: OcrDocument, x: Double, y: Double, runs: List<Run> = runs(doc)): Hit? {
        var best: Triple<Double, Int, Int>? = null // distance, block, line
        for ((bi, block) in doc.blocks.withIndex()) for ((li, line) in mainLines(block)) {
            val d = line.box.distance(x, y)
            if (d > MAX_TAP_DISTANCE * line.thickness) continue
            if (best == null || d < best.first) best = Triple(d, bi, li)
        }
        val (d, bi, li) = best ?: return null
        val line = doc.line(bi, li)

        // Nearest character along the reading axis, in the line's frame (handles rotation).
        val vertical = line.readingAxis == Axis.Y
        fun axisOf(p: Pair<Double, Double>) = if (vertical) p.second else p.first
        val tapPos = axisOf(line.box.toLocal(x, y))
        val ci = line.chars.indices.minBy { i ->
            val cb = line.chars[i].box
            val center = axisOf(line.box.toLocal(cb.cx, cb.cy))
            val half = (if (vertical) cb.h else cb.w) / 2
            max(abs(tapPos - center) - half, 0.0) + abs(tapPos - center) * 1e-6 // tie-break: closer center
        }
        val ref = CharRef(bi, li, ci)
        for ((ri, run) in runs.withIndex()) {
            val offset = run.refs.indexOf(ref)
            if (offset >= 0) return Hit(ref, ri, offset, d)
        }
        error("hit character is not in any run")
    }

    /** The sentence containing run character [offset]: split after 。！？!? plus any closers. */
    fun sentenceAt(run: Run, offset: Int): Sentence {
        val cs = run.chars
        fun isEnd(i: Int) = cs[i].length == 1 && cs[i][0] in SENTENCE_END
        fun isCloser(i: Int) = cs[i].length == 1 && cs[i][0] in CLOSERS
        val bounds = mutableListOf(0)
        var i = 0
        while (i < cs.size) {
            if (isEnd(i)) {
                var j = i + 1
                while (j < cs.size && (isEnd(j) || isCloser(j))) j++
                bounds += j
                i = j
            } else {
                i++
            }
        }
        if (bounds.last() != cs.size) bounds += cs.size
        for ((start, end) in bounds.zipWithNext()) {
            if (offset in start until end) {
                // Leading spaces belong to no sentence; trim spaces only.
                var s = start
                while (s < end && cs[s].isBlank()) s++
                return Sentence(run.slice(s, end).trimEnd(), s, end)
            }
        }
        return Sentence(run.text, 0, cs.size)
    }

    internal fun mainLines(block: OcrBlock): List<Pair<Int, OcrLine>> =
        block.lines.withIndex().filter { it.value.isMain }.map { it.index to it.value }

    private fun endsSentence(text: String): Boolean {
        var t = text.trimEnd()
        while (t.isNotEmpty() && t.last() in CLOSERS) t = t.dropLast(1)
        return t.isNotEmpty() && t.last() in SENTENCE_END
    }

    /** Does block [next] continue the text of block [prev]? */
    private fun continues(prev: OcrBlock, next: OcrBlock): Boolean {
        if (prev.orientation != next.orientation || endsSentence(prev.text)) return false
        val last = mainLines(prev).lastOrNull()?.second ?: return false
        val first = mainLines(next).firstOrNull()?.second ?: return false
        val lb = last.box
        val fb = first.box
        val lt = last.thickness
        val ft = first.thickness
        // Same text size: keeps e.g. a speaker name (smaller font) out of the dialogue below it.
        if (lt / ft !in 0.75..1.33) return false
        val t = max(lt, ft)
        val gap: Double
        val aligned: Boolean
        if (prev.orientation == Orientation.VERTICAL) {
            // Next column is to the left, close by, starting at about the same height.
            gap = (lb.cx - lb.w / 2) - (fb.cx + fb.w / 2)
            aligned = abs((lb.cy - lb.h / 2) - (fb.cy - fb.h / 2)) < 1.0 * t
        } else {
            // Next line is below, close by, starting at about the same x.
            gap = (fb.cy - fb.h / 2) - (lb.cy + lb.h / 2)
            aligned = abs((lb.cx - lb.w / 2) - (fb.cx - fb.w / 2)) < 2.0 * t
        }
        return gap > -0.5 * t && gap < 1.5 * t && aligned
    }
}
