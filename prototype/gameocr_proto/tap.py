"""Tap → character mapping, text runs and sentence extraction on an ocr.json document.

A *run* is the text a reader sees as continuous: the main lines (not furigana, not ignored)
of a block joined
without separators, extended into following blocks when the text clearly continues there
(same orientation, adjacent, previous block not ending a sentence). Lens splits vertical
columns of different lengths into separate paragraphs, so runs are what let a sentence or a
word continue into the next column. Lookups and sentences both work on run text.
"""

from __future__ import annotations

from dataclasses import dataclass, field

from .geometry import Box

SENTENCE_END = set("。！？!?")
CLOSERS = set("」』）)〉》】\"'”’")

# A tap further than this many line-thicknesses from every line is "no hit" (the app dismisses
# the overlay on taps outside text).
MAX_TAP_DISTANCE = 1.0


@dataclass(frozen=True)
class CharRef:
    block: int
    line: int
    char: int


@dataclass
class Run:
    refs: list[CharRef] = field(default_factory=list)
    text: str = ""


@dataclass(frozen=True)
class Hit:
    ref: CharRef
    run: int          # index into runs(doc)
    offset: int       # character index in that run's text
    distance: float   # pixels from the line box (0 = inside)


@dataclass(frozen=True)
class Sentence:
    text: str
    start: int  # run offsets, end exclusive
    end: int


def _thickness(box: Box, orientation: str) -> float:
    return box.w if orientation == "vertical" else box.h


def _ends_sentence(text: str) -> bool:
    t = text.rstrip()
    while t and t[-1] in CLOSERS:
        t = t[:-1]
    return bool(t) and t[-1] in SENTENCE_END


def _main_lines(block: dict) -> list[tuple[int, dict]]:
    return [(i, l) for i, l in enumerate(block["lines"])
            if not l["furigana"] and not l.get("ignored") and l["text"]]


def _continues(prev: dict, nxt: dict) -> bool:
    """Does block [nxt] continue the text of block [prev]?"""
    if prev["orientation"] != nxt["orientation"] or _ends_sentence(prev["text"]):
        return False
    p_lines, n_lines = _main_lines(prev), _main_lines(nxt)
    if not p_lines or not n_lines:
        return False
    last, first = p_lines[-1][1], n_lines[0][1]
    lb, fb = Box.from_json(last["box"]), Box.from_json(first["box"])
    lt, ft = _thickness(lb, last["orientation"]), _thickness(fb, first["orientation"])
    # Same text size: keeps e.g. a speaker name (smaller font) out of the dialogue below it.
    if not 0.75 <= lt / ft <= 1.33:
        return False
    t = max(lt, ft)
    if prev["orientation"] == "vertical":
        # Next column is to the left, close by, starting at about the same height.
        gap = (lb.cx - lb.w / 2) - (fb.cx + fb.w / 2)
        aligned = abs((lb.cy - lb.h / 2) - (fb.cy - fb.h / 2)) < 1.0 * t
    else:
        # Next line is below, close by, starting at about the same x.
        gap = (fb.cy - fb.h / 2) - (lb.cy + lb.h / 2)
        aligned = abs((lb.cx - lb.w / 2) - (fb.cx - fb.w / 2)) < 2.0 * t
    return -0.5 * t < gap < 1.5 * t and aligned


def runs(doc: dict) -> list[Run]:
    out: list[Run] = []
    prev_block = None
    for bi, block in enumerate(doc["blocks"]):
        lines = _main_lines(block)
        if not lines:
            continue
        if prev_block is None or not _continues(prev_block, block):
            out.append(Run())
        run = out[-1]
        for li, line in lines:
            for ci, ch in enumerate(line["chars"]):
                run.refs.append(CharRef(bi, li, ci))
                run.text += ch["text"]
        prev_block = block
    return out


def hit_test(doc: dict, x: float, y: float, all_runs: list[Run] | None = None) -> Hit | None:
    """Map a tap to the nearest character of the nearest non-furigana line.

    Inside a line box, the character under the tap wins (or the nearest one along the reading
    axis, for taps in a gap). Outside every box, the nearest line counts only within
    MAX_TAP_DISTANCE line-thicknesses; beyond that the result is None ("no hit").
    """
    all_runs = runs(doc) if all_runs is None else all_runs
    best = None
    for bi, block in enumerate(doc["blocks"]):
        for li, line in _main_lines(block):
            box = Box.from_json(line["box"])
            d = box.distance(x, y)
            if d > MAX_TAP_DISTANCE * _thickness(box, line["orientation"]):
                continue
            if best is None or d < best[0]:
                best = (d, bi, li, line)
    if best is None:
        return None
    d, bi, li, line = best

    # Nearest character along the reading axis (in the line's frame, so rotation is handled).
    lbox = Box.from_json(line["box"])
    axis_index = 1 if line["orientation"] == "vertical" else 0
    tap_pos = lbox.to_local(x, y)[axis_index]

    def along_distance(ch: dict) -> float:
        cb = Box.from_json(ch["box"])
        center = lbox.to_local(cb.cx, cb.cy)[axis_index]
        half = (cb.h if line["orientation"] == "vertical" else cb.w) / 2
        return max(abs(tap_pos - center) - half, 0.0) + abs(tap_pos - center) * 1e-6  # tie-break: closer center

    ci = min(range(len(line["chars"])), key=lambda i: along_distance(line["chars"][i]))
    ref = CharRef(bi, li, ci)
    for ri, run in enumerate(all_runs):
        if ref in run.refs:
            return Hit(ref, ri, run.refs.index(ref), d)
    raise AssertionError("hit character is not in any run")


def sentence_at(run: Run, offset: int) -> Sentence:
    """The sentence containing run character [offset]: split after 。！？!? plus any closers."""
    text = run.text
    bounds = [0]
    i = 0
    while i < len(text):
        if text[i] in SENTENCE_END:
            j = i + 1
            while j < len(text) and (text[j] in SENTENCE_END or text[j] in CLOSERS):
                j += 1
            bounds.append(j)
            i = j
        else:
            i += 1
    if bounds[-1] != len(text):
        bounds.append(len(text))
    for start, end in zip(bounds, bounds[1:]):
        if start <= offset < end:
            # Leading spaces/openers belong to no one; trim spaces only.
            s = start
            while s < end and text[s].isspace():
                s += 1
            return Sentence(text[s:end].rstrip(), s, end)
    return Sentence(text, 0, len(text))
