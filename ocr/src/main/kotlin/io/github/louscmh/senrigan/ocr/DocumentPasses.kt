package io.github.louscmh.senrigan.ocr

/**
 * Producer-independent passes over a document whose lines have text, boxes and chars (from Lens,
 * ML Kit or a test): flag ignored lines and furigana, then fill in each block's text.
 */
object DocumentPasses {
    /** A ruby line is at most this thick relative to its base line. */
    const val FURIGANA_MAX_RATIO = 0.6

    fun finish(doc: OcrDocument): OcrDocument {
        // No kana or kanji (UI icons read as `B`, `M`, Arabic; `SKIP`; `UID:123`): kept for
        // debugging, but never a tap target and not part of any sentence.
        val ignored = doc.mapLines { line ->
            line.copy(ignored = line.text.codePoints().noneMatch { TextRules.isJapaneseLetter(it) })
        }
        val marked = markFurigana(ignored)
        return marked.copy(blocks = marked.blocks.map { b ->
            b.copy(text = b.lines.filter { !it.furigana && !it.ignored }.joinToString("") { it.text })
        })
    }

    /**
     * Flag kana-only lines that sit as ruby over a thicker line, in any block (Lens sometimes puts
     * furigana in its own paragraph). Ignored lines are neither ruby nor bases.
     */
    fun markFurigana(doc: OcrDocument): OcrDocument {
        val bases = doc.blocks.flatMap { it.lines }.filter { !it.ignored }
        return doc.mapLines { line ->
            val kanaOnly = line.text.isNotEmpty() && line.text.codePoints().allMatch { TextRules.isKana(it) }
            if (!line.ignored && kanaOnly && bases.any { it !== line && isRubyOf(line, it) }) line.copy(furigana = true)
            else line
        }
    }

    /**
     * True if [ruby] sits on the ruby side of [base] (above a horizontal line, right of a vertical
     * one), touching it, overlapping it along the reading axis, and much thinner.
     */
    fun isRubyOf(ruby: OcrLine, base: OcrLine): Boolean {
        if (ruby.orientation != base.orientation) return false
        val rt = ruby.thickness
        val bt = base.thickness
        if (rt > FURIGANA_MAX_RATIO * bt) return false
        val rb = ruby.box
        val bb = base.box
        val (u, v) = bb.toLocal(rb.cx, rb.cy) // ruby center in the base line's frame
        val along: Double
        val across: Double
        val baseLen: Double
        val rubyLen: Double
        if (base.orientation == Orientation.HORIZONTAL) {
            along = u; across = -v; baseLen = bb.w; rubyLen = rb.w // above = negative local y
        } else {
            along = v; across = u; baseLen = bb.h; rubyLen = rb.h  // right = positive local x
        }
        val overlaps = kotlin.math.abs(along) < (baseLen + rubyLen) / 2
        val gap = across - bt / 2 - rt / 2
        return overlaps && across > 0 && gap < 0.5 * bt
    }
}

internal fun OcrDocument.mapLines(f: (OcrLine) -> OcrLine): OcrDocument =
    copy(blocks = blocks.map { b -> b.copy(lines = b.lines.map(f)) })
