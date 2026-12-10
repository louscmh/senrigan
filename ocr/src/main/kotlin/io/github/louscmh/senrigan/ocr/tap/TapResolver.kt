package io.github.louscmh.senrigan.ocr.tap

import io.github.louscmh.senrigan.core.lookup.LookupResult
import io.github.louscmh.senrigan.core.lookup.TermGroup
import io.github.louscmh.senrigan.core.lookup.TermLookup
import io.github.louscmh.senrigan.ocr.OcrDocument

/** A dictionary lookup at a UTF-16 index; [TermLookup.lookup] in the app, a fake in tests. */
fun interface TextLookup {
    fun lookup(text: String, utf16Index: Int): LookupResult

    /** Matches for exactly [text] (see [TermLookup.lookupExact]). */
    fun lookupExact(text: String): LookupResult {
        val result = lookup(text, 0)
        val groups = result.groups.filter { it.sourceText == text }
        return LookupResult(0, if (groups.isEmpty()) 0 else text.length, groups)
    }

    companion object {
        fun of(lookup: TermLookup) = object : TextLookup {
            override fun lookup(text: String, utf16Index: Int) = lookup.lookup(text, utf16Index)
            override fun lookupExact(text: String) = lookup.lookupExact(text)
        }
    }
}

/** Everything a tap resolves to. Offsets ([matchStart], [matchLength]) are code points in [run]. */
data class TapResult(
    val hit: Hit,
    val char: String,
    val run: Run,
    val sentence: Sentence,
    /** Null when no lookup was done; otherwise the groups of the shown match (may be empty). */
    val lookup: LookupResult?,
    val matchStart: Int,
    val matchLength: Int,
    /**
     * Every match that covers the tapped character, the shown one included, in reading order
     * (by start, then length). The panel offers them as a row to switch between ([select]).
     */
    val alternatives: List<TapResolver.Candidate> = emptyList(),
    /** The span was selected by hand (press and drag), not found from a tap. */
    val manual: Boolean = false,
) {
    val groups: List<TermGroup> get() = lookup?.groups.orEmpty()
    val term: String? get() = groups.firstOrNull()?.term

    /** The characters covered by the match, possibly on several lines (for highlighting). */
    val matched: List<CharRef> get() = run.refs.subList(matchStart, matchStart + matchLength)
    val matchedText: String get() = run.slice(matchStart, matchStart + matchLength)

    /** The same tap showing another of its [alternatives]. */
    fun select(candidate: TapResolver.Candidate): TapResult =
        copy(lookup = candidate.result, matchStart = candidate.start, matchLength = candidate.length)
}

/**
 * Full tap resolution: hit test → run → sentence → dictionary lookup → matched characters.
 *
 * Lookup start: Yomitan scans forward from the tapped character, so tapping the middle of a word
 * (ウ in ユウキ) finds only its tail (ウキ). Here every start from [MAX_BACKTRACK] characters
 * before the tap up to the tap itself is looked up, and every match that covers the tapped
 * character is a [Candidate]: one per start and matched length. The best one wins:
 * 1. matches that aren't cross-script ([TermGroup.crossScript]: さっきダチ read as さっきだち →
 *    殺気立つ) before those that are, so a tap on ダ gives ダチ;
 * 2. then the longest;
 * 3. then the top entry's frequency rank, then the start nearest the tap.
 *
 * The rest are kept as alternatives. Ported from prototype/gameocr_proto/resolve.py (rule 1 and
 * the alternatives are newer than the prototype).
 */
object TapResolver {
    const val MAX_BACKTRACK = 4

    fun resolve(doc: OcrDocument, x: Double, y: Double, lookup: TextLookup?, runs: List<Run> = TapMapper.runs(doc)): TapResult? {
        val hit = TapMapper.hitTest(doc, x, y, runs) ?: return null
        val run = runs[hit.run]
        val ref = hit.ref
        val base = TapResult(
            hit = hit,
            char = doc.line(ref.block, ref.line).chars[ref.char].text,
            run = run,
            sentence = TapMapper.sentenceAt(run, hit.offset),
            lookup = null,
            matchStart = hit.offset,
            matchLength = 0,
        )
        if (lookup == null) return base
        val candidates = candidates(lookup, run, hit.offset)
        val best = best(candidates, hit.offset) ?: Candidate(hit.offset, 0, lookup.lookup(run.text, utf16Index(run, hit.offset)).withoutGroups())
        return base.copy(lookup = best.result, matchStart = best.start, matchLength = best.length, alternatives = candidates)
    }

    /**
     * A hand-selected span: the characters from [from] to [to] (either order, same run), looked
     * up as exactly that text. Null when the two are in different runs. With no match the span is
     * still the "match" (highlighted, and what "Mine anyway" takes).
     */
    fun resolveSpan(doc: OcrDocument, from: Hit, to: Hit, lookup: TextLookup?, runs: List<Run> = TapMapper.runs(doc)): TapResult? {
        if (from.run != to.run) return null
        val run = runs[from.run]
        val start = minOf(from.offset, to.offset)
        val end = maxOf(from.offset, to.offset) + 1
        val first = run.refs[start]
        val result = lookup?.lookupExact(run.slice(start, end))
        return TapResult(
            hit = from.copy(ref = first, offset = start),
            char = doc.line(first.block, first.line).chars[first.char].text,
            run = run,
            sentence = TapMapper.sentenceAt(run, start),
            lookup = result,
            matchStart = start,
            matchLength = end - start,
            manual = true,
        )
    }

    /** A match starting at run offset [start] covering [length] characters (code points); [result] holds its groups only. */
    data class Candidate(val start: Int, val length: Int, val result: LookupResult) {
        val term: String? get() = result.groups.firstOrNull()?.term
        val crossScript: Boolean get() = result.groups.firstOrNull()?.crossScript ?: false
    }

    /** The best match covering run character [offset] (see the class doc), or one without groups at [offset]. */
    fun bestLookup(lookup: TextLookup, run: Run, offset: Int): Candidate =
        best(candidates(lookup, run, offset), offset)
            ?: Candidate(offset, 0, lookup.lookup(run.text, utf16Index(run, offset)).withoutGroups())

    /**
     * Every match covering run character [offset], in reading order: by start, then length. A
     * term reached from several spans (行く from 行っちゃった and from 行っ) is listed once, with
     * its best span. Of the cross-script matches only the longest match of all is kept (島田 for
     * シマだ: the one a plain longest-match rule would show); shorter ones are noise (のシ → ノシ).
     */
    fun candidates(lookup: TextLookup, run: Run, offset: Int): List<Candidate> {
        val text = run.text
        val all = (maxOf(0, offset - MAX_BACKTRACK)..offset).flatMap { start ->
            val utf16Start = utf16Index(run, start)
            // One lookup returns matches of several lengths (食べる, 食); each length is a candidate.
            lookup.lookup(text, utf16Start).groups.groupBy { it.sourceText.length }.mapNotNull { (utf16Length, groups) ->
                val length = codePoints(run, utf16Start, utf16Length)
                if (start + length > offset) Candidate(start, length, LookupResult(utf16Start, utf16Length, groups)) else null
            }
        }
        val longest = all.maxOfOrNull { it.length } ?: 0
        return all.filter { !it.crossScript || it.length == longest }.groupBy { it.result.groups.first().let { g -> g.term to g.reading } }
            .map { (_, sameTerm) -> sameTerm.minWith(ranking(offset)) }
            .sortedWith(compareBy({ it.start }, { it.length }))
    }

    private fun best(candidates: List<Candidate>, offset: Int): Candidate? = candidates.minWithOrNull(ranking(offset))

    private fun ranking(offset: Int): Comparator<Candidate> = compareBy(
        { it.crossScript },
        { -it.length },
        { it.result.groups.first().frequency ?: Double.POSITIVE_INFINITY },
        { offset - it.start },
    )

    private fun LookupResult.withoutGroups() = LookupResult(start, 0, emptyList())

    /** UTF-16 index of run character [cpIndex]. */
    fun utf16Index(run: Run, cpIndex: Int): Int = (0 until cpIndex).sumOf { run.chars[it].length }

    /** Number of run characters covering [utf16Length] units from [utf16Start]. */
    fun codePoints(run: Run, utf16Start: Int, utf16Length: Int): Int {
        var pos = 0
        var count = 0
        for (c in run.chars) {
            if (pos >= utf16Start + utf16Length) break
            if (pos >= utf16Start) count++
            pos += c.length
        }
        return count
    }
}
