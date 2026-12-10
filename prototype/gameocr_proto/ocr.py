"""Normalize raw OCR output into the app's ocr.json format (schema: prototype/README.md).

Only Lens is implemented here; the Android app will produce the same format from Lens and
ML Kit. Lens gives paragraph → line → word boxes (normalized 0..1, rotation in radians);
character boxes are estimated by splitting each word box along the reading axis.
"""

from __future__ import annotations

import math
import unicodedata

from .geometry import Box

SCHEMA_VERSION = 2  # 2: lines carry `ignored`


def char_weight(ch: str) -> float:
    """Relative advance of a character: half-width forms take half the space of full-width ones."""
    return 0.5 if unicodedata.east_asian_width(ch) in ("Na", "H") else 1.0


def is_kana(ch: str) -> bool:
    return "぀" <= ch <= "ヿ" or ch == "ー"


def is_japanese(ch: str) -> bool:
    """Kana, kanji (incl. extensions), the iteration mark and CJK punctuation/full-width forms."""
    o = ord(ch)
    return (is_kana(ch) or 0x3000 <= o <= 0x303F or 0x3400 <= o <= 0x9FFF or 0xF900 <= o <= 0xFAFF
            or 0xFF01 <= o <= 0xFF9F or 0x20000 <= o <= 0x3FFFF)


def is_japanese_letter(ch: str) -> bool:
    """Kana (incl. half-width katakana) or kanji: what makes a line worth tapping. Punctuation,
    digits and Latin letters don't count, full-width or not."""
    o = ord(ch)
    return (is_kana(ch) or 0xFF66 <= o <= 0xFF9D or 0x3400 <= o <= 0x9FFF or 0xF900 <= o <= 0xFAFF
            or 0x20000 <= o <= 0x3FFFF or ch in "々〆ヶ")


# Half-width punctuation that OCR engines emit for full-width glyphs in Japanese text
# (Lens returned ！ as !). Mapped 1:1, so character indexes and boxes are unaffected.
HALF_TO_FULL = {
    "!": "！", "?": "？", "(": "（", ")": "）", ":": "：", ";": "；", "~": "～",
    "｡": "。", "｢": "「", "｣": "」", "､": "、", "･": "・",
}


def normalize_punctuation(text: str) -> str:
    """Make half-width punctuation full-width when it sits next to Japanese text: the nearest
    non-punctuation character before or after it (skipping runs like `!?`) is Japanese.
    `Wi-Fi?` and `(OK)` stay as they are; `うん!!` becomes `うん！！`."""
    def neighbor(i: int, step: int) -> str | None:
        i += step
        while 0 <= i < len(text) and (text[i] in HALF_TO_FULL or text[i] in HALF_TO_FULL.values()):
            i += step
        return text[i] if 0 <= i < len(text) and not text[i].isspace() else None

    out = list(text)
    for i, ch in enumerate(text):
        if ch in HALF_TO_FULL and any(n is not None and is_japanese(n) for n in (neighbor(i, -1), neighbor(i, 1))):
            out[i] = HALF_TO_FULL[ch]
    return "".join(out)


def _lens_box(geom: dict, width: int, height: int) -> Box:
    bb = geom["bounding_box"]
    if bb.get("coordinate_type", "NORMALIZED") != "NORMALIZED":
        raise ValueError(f"unsupported Lens coordinate type {bb.get('coordinate_type')}")
    return Box(
        cx=bb["center_x"] * width,
        cy=bb["center_y"] * height,
        w=bb["width"] * width,
        h=bb["height"] * height,
        angle=math.degrees(bb.get("rotation_z", 0.0)),
    )


def _split_chars(text: str, box: Box, axis: str) -> list[dict]:
    """Estimated per-character boxes: the word box divided along [axis] by character width."""
    weights = [char_weight(c) for c in text]
    total = sum(weights) or 1.0
    out, pos = [], 0.0
    for ch, wgt in zip(text, weights):
        start, pos = pos, pos + wgt / total
        out.append({"text": ch, "box": box.sub_box(axis, start, pos).to_json(), "estimated": True})
    return out


def _gap_box(prev: Box, nxt: Box, axis: str) -> Box:
    """Box for an inter-word separator: the space between two word boxes along the reading axis."""
    if axis == "x":
        left, right = prev.cx + prev.w / 2, nxt.cx - nxt.w / 2
        return Box((left + right) / 2, (prev.cy + nxt.cy) / 2, max(right - left, 0.0), prev.h, prev.angle)
    top, bottom = prev.cy + prev.h / 2, nxt.cy - nxt.h / 2
    return Box((prev.cx + nxt.cx) / 2, (top + bottom) / 2, prev.w, max(bottom - top, 0.0), prev.angle)


def merge_ellipsis(chars: list[dict]) -> list[dict]:
    """Lens reads the ellipsis `……` as `・・・・・・`. Each run of three ・ (counted from the start of a
    run of dots) becomes one `…` whose box is the union of the three dot boxes, so a line's
    text shows `……` and its character count matches the glyphs on screen."""
    out: list[dict] = []
    i = 0
    while i < len(chars):
        if all(i + k < len(chars) and chars[i + k]["text"] == "・" for k in range(3)):
            dots = chars[i:i + 3]
            out.append({"text": "…", "box": _union([Box.from_json(c["box"]) for c in dots]).to_json(),
                        "estimated": all(c["estimated"] for c in dots)})
            i += 3
        else:
            out.append(chars[i])
            i += 1
    return out


def _union(boxes: list[Box]) -> Box:
    """Smallest box in the first box's (rotated) frame that contains all [boxes]."""
    ref = boxes[0]
    pts = [ref.to_local(x, y) for b in boxes for x, y in b.corners()]
    u0, u1 = min(p[0] for p in pts), max(p[0] for p in pts)
    v0, v1 = min(p[1] for p in pts), max(p[1] for p in pts)
    cx, cy = ref.from_local((u0 + u1) / 2, (v0 + v1) / 2)
    return Box(cx, cy, u1 - u0, v1 - v0, ref.angle)


def _normalize_words(words: list[dict]) -> list[dict]:
    """normalize_punctuation over a whole line (so neighbors in other words count), written back
    into copies of the words before character boxes are estimated (full-width glyphs get full
    width)."""
    pieces = []
    for w in words:
        pieces += [w["plain_text"], w.get("text_separator", "")]
    normalized = normalize_punctuation("".join(pieces))
    out, pos = [], 0
    for w in words:
        n, sep = len(w["plain_text"]), w.get("text_separator", "")
        out.append({**w, "plain_text": normalized[pos:pos + n], "text_separator": normalized[pos + n:pos + n + len(sep)]})
        pos += n + len(sep)
    return out


def normalize_lens(lens: dict) -> dict:
    """Raw lens.json (as saved by lens_capture.py) → ocr.json dict."""
    width, height = lens["capture"]["image_size"]
    text = lens["objects_response"].get("text", {})
    blocks = []
    for para in text.get("text_layout", {}).get("paragraphs", []):
        direction = para.get("writing_direction", "")
        orientation = "vertical" if direction == "WRITING_DIRECTION_TOP_TO_BOTTOM" else "horizontal"
        axis = "y" if orientation == "vertical" else "x"
        lines = []
        for line in para.get("lines", []):
            words = [w for w in line.get("words", []) if w.get("plain_text")]
            if not words:
                continue
            words = _normalize_words(words)
            chars: list[dict] = []
            prev_box = None
            for i, w in enumerate(words):
                wbox = _lens_box(w["geometry"], width, height) if "geometry" in w else None
                if wbox is None:
                    raise ValueError(f"Lens word without geometry: {w.get('plain_text')}")
                # A separator only matters between words; Lens also puts one after the last word.
                if prev_box is not None and words[i - 1].get("text_separator"):
                    sep = words[i - 1]["text_separator"]
                    chars += _split_chars(sep, _gap_box(prev_box, wbox, axis), axis)
                chars += _split_chars(w["plain_text"], wbox, axis)
                prev_box = wbox
            chars = merge_ellipsis(chars)
            lines.append({
                "text": "".join(c["text"] for c in chars),
                "box": _lens_box(line["geometry"], width, height).to_json(),
                "orientation": orientation,
                "furigana": False,
                "ignored": False,
                "chars": chars,
            })
        if not lines:
            continue
        blocks.append({
            "box": _lens_box(para["geometry"], width, height).to_json(),
            "orientation": orientation,
            "lines": lines,
        })
    doc = {
        "version": SCHEMA_VERSION,
        "source": "lens",
        "image": {"width": width, "height": height},
        "blocks": blocks,
    }
    finish_doc(doc)
    return doc


def finish_doc(doc: dict) -> None:
    """Producer-independent passes over a document whose lines have text, boxes and chars:
    flag ignored lines and furigana, then fill in each block's text."""
    for b in doc["blocks"]:
        for line in b["lines"]:
            # No kana or kanji (UI icons read as `B`, `M`, Arabic; `SKIP`; `UID:123`): kept for
            # debugging, but never a tap target and not part of any sentence.
            line["ignored"] = not any(is_japanese_letter(c) for c in line["text"])
    mark_furigana(doc)
    for b in doc["blocks"]:
        b["text"] = "".join(l["text"] for l in b["lines"] if not l["furigana"] and not l["ignored"])


# --- furigana -----------------------------------------------------------------------------

FURIGANA_MAX_RATIO = 0.6  # a ruby line is at most this thick relative to its base line


def _thickness(line: dict) -> float:
    b = line["box"]
    return b["w"] if line["orientation"] == "vertical" else b["h"]


def _is_ruby_of(ruby: dict, base: dict) -> bool:
    """True if [ruby] sits on the ruby side of [base] (above for horizontal, right for vertical),
    touching it, overlapping it along the reading axis, and much thinner."""
    if ruby["orientation"] != base["orientation"] or ruby is base:
        return False
    rt, bt = _thickness(ruby), _thickness(base)
    if rt > FURIGANA_MAX_RATIO * bt:
        return False
    rb, bb = Box.from_json(ruby["box"]), Box.from_json(base["box"])
    u, v = bb.to_local(rb.cx, rb.cy)  # ruby center in the base line's frame
    if base["orientation"] == "horizontal":
        along, across, base_len = u, -v, bb.w  # above = negative local y
        ruby_len = rb.w
    else:
        along, across, base_len = v, u, bb.h  # right = positive local x
        ruby_len = rb.h
    overlaps = abs(along) < (base_len + ruby_len) / 2
    gap = across - bt / 2 - rt / 2  # space between the two boxes on the ruby side
    return overlaps and across > 0 and gap < 0.5 * bt


def mark_furigana(doc: dict) -> None:
    """Flag kana-only lines that sit as ruby over a thicker line (in any block: Lens sometimes
    puts furigana in its own paragraph). Blocks that end up all-furigana are kept but flagged
    through their lines, so taps and sentences skip them."""
    all_lines = [l for b in doc["blocks"] for l in b["lines"] if not l.get("ignored")]
    for line in all_lines:
        if not line["text"] or not all(is_kana(c) for c in line["text"]):
            continue
        if any(_is_ruby_of(line, base) for base in all_lines):
            line["furigana"] = True
