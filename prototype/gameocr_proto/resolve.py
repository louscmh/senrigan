"""Full tap resolution: hit test → run → sentence → dictionary lookup → matched characters.

Lookup start: Yomitan scans forward from the tapped character, so tapping the middle of a word
(ウ in ユウキ) finds only its tail (ウキ). Here every start from MAX_BACKTRACK characters before
the tap up to the tap itself is looked up; matches that don't cover the tapped character are
dropped, and the best remaining one wins by match length, then by ranking (the top entry's
frequency rank, then the start nearest the tap).
"""

from __future__ import annotations

from dataclasses import dataclass, field

from .lookup import Lookup
from .tap import CharRef, Hit, Sentence, hit_test, runs, sentence_at

MAX_BACKTRACK = 4  # lookup starts tried before the tapped character


@dataclass
class TapResult:
    x: float
    y: float
    hit: Hit | None
    char: str = ""
    run_text: str = ""
    sentence: Sentence | None = None
    lookup: dict | None = None
    matched: list[CharRef] = field(default_factory=list)  # characters covered by the best match
    match_start: int = 0  # run offset where the best match starts (<= hit.offset)

    @property
    def matched_text(self) -> str:
        return self.run_text[self.match_start:self.match_start + len(self.matched)]

    @property
    def term(self) -> str | None:
        groups = (self.lookup or {}).get("groups") or []
        return groups[0]["term"] if groups else None

    def to_json(self) -> dict:
        if self.hit is None:
            return {"x": self.x, "y": self.y, "hit": False}
        top = ((self.lookup or {}).get("groups") or [None])[0]
        return {
            "x": self.x, "y": self.y, "hit": True,
            "block": self.hit.ref.block, "line": self.hit.ref.line, "char": self.hit.ref.char,
            "charText": self.char, "runOffset": self.hit.offset, "distance": round(self.hit.distance, 1),
            "sentence": self.sentence.text if self.sentence else None,
            "matchStart": self.match_start,
            "matchedText": self.matched_text,
            "term": top["term"] if top else None,
            "reading": top["reading"] if top else None,
        }


def resolve_tap(doc: dict, x: float, y: float, lookup: Lookup | None = None) -> TapResult:
    all_runs = runs(doc)
    hit = hit_test(doc, x, y, all_runs)
    if hit is None:
        return TapResult(x, y, None)
    run = all_runs[hit.run]
    ref = hit.ref
    result = TapResult(
        x, y, hit,
        char=doc["blocks"][ref.block]["lines"][ref.line]["chars"][ref.char]["text"],
        run_text=run.text,
        sentence=sentence_at(run, hit.offset),
    )
    result.match_start = hit.offset
    if lookup is not None:
        start, result.lookup = best_lookup(lookup, run.text, hit.offset)
        n = result.lookup["matchLength"]
        result.match_start = start
        result.matched = run.refs[start:start + n]
    return result


def _rank(res: dict) -> float:
    freq = res["groups"][0].get("frequency")
    return float("inf") if freq is None else freq


def best_lookup(lookup: Lookup, text: str, offset: int) -> tuple[int, dict]:
    """(start, response) of the best match covering text[offset]; see the module docstring.
    With no covering match, the plain lookup at [offset] (which has no groups)."""
    candidates = []
    for start in range(max(0, offset - MAX_BACKTRACK), offset + 1):
        res = lookup.lookup(text, start)
        if res["groups"] and start + res["matchLength"] > offset:
            candidates.append((start, res))
    if not candidates:
        return offset, lookup.lookup(text, offset)
    return min(candidates, key=lambda c: (-c[1]["matchLength"], _rank(c[1]), offset - c[0]))
