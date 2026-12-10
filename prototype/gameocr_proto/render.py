"""Review images: the screenshot with OCR boxes and tap results, plus a caption panel."""

from __future__ import annotations

from PIL import Image, ImageDraw, ImageFont

from .geometry import Box
from .lookup import first_gloss
from .resolve import TapResult

FONT_PATH = "/usr/local/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
PANEL_W = 560

BLOCK = (80, 140, 255)
LINE = (40, 200, 90)
CHAR = (170, 170, 170)
FURIGANA = (235, 60, 60)
TAP = (255, 210, 0)
MATCH = (255, 120, 0)
MISS = (255, 0, 255)


def _font(size: int) -> ImageFont.FreeTypeFont:
    try:
        return ImageFont.truetype(FONT_PATH, size, index=0)
    except OSError:  # no CJK font: still render boxes, captions become tofu
        return ImageFont.load_default(size)


def _poly(draw: ImageDraw.ImageDraw, box: dict, color, width: int = 1, fill=None) -> None:
    pts = Box.from_json(box).corners()
    if fill is not None:
        draw.polygon(pts, fill=fill)
    draw.polygon(pts, outline=color, width=width)


def _wrap(draw: ImageDraw.ImageDraw, text: str, font, width: int) -> list[str]:
    lines, cur = [], ""
    for ch in text:
        if draw.textlength(cur + ch, font=font) > width:
            lines.append(cur)
            cur = ch
        else:
            cur += ch
    return lines + ([cur] if cur else [])


def render(screenshot: Image.Image, doc: dict, taps: list[TapResult], title: str) -> Image.Image:
    base = screenshot.convert("RGBA")
    overlay = Image.new("RGBA", base.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)

    for block in doc["blocks"]:
        _poly(d, block["box"], BLOCK, 2)
        for line in block["lines"]:
            if line["furigana"]:
                _poly(d, line["box"], FURIGANA, 2, fill=(*FURIGANA, 50))
                continue
            _poly(d, line["box"], LINE, 2)
            for ch in line["chars"]:
                _poly(d, ch["box"], CHAR, 1)

    for t in taps:
        for ref in t.matched:
            ch = doc["blocks"][ref.block]["lines"][ref.line]["chars"][ref.char]
            _poly(d, ch["box"], MATCH, 2, fill=(*MATCH, 70))
        if t.hit is not None:
            ref = t.hit.ref
            ch = doc["blocks"][ref.block]["lines"][ref.line]["chars"][ref.char]
            _poly(d, ch["box"], TAP, 3)

    img = Image.alpha_composite(base, overlay)
    d = ImageDraw.Draw(img)
    small = _font(16)
    for i, t in enumerate(taps, 1):
        color = TAP if t.hit is not None else MISS
        d.ellipse((t.x - 7, t.y - 7, t.x + 7, t.y + 7), outline=(0, 0, 0), fill=color, width=2)
        d.text((t.x + 9, t.y - 22), str(i), font=small, fill=color, stroke_width=2, stroke_fill=(0, 0, 0))

    # Caption panel on the right.
    out = Image.new("RGB", (img.width + PANEL_W, max(img.height, 200)), (24, 24, 28))
    out.paste(img.convert("RGB"), (0, 0))
    d = ImageDraw.Draw(out)
    x0, y = img.width + 16, 12
    big, mid = _font(22), _font(17)
    d.text((x0, y), title, font=big, fill=(255, 255, 255))
    y += 34
    legend = [("block", BLOCK), ("line", LINE), ("char (est.)", CHAR), ("furigana", FURIGANA), ("tap", TAP), ("match", MATCH)]
    lx = x0
    for name, color in legend:
        d.rectangle((lx, y + 4, lx + 12, y + 16), fill=color)
        d.text((lx + 16, y), name, font=small, fill=(220, 220, 220))
        lx += 22 + d.textlength(name, font=small) + 10
    y += 30
    for i, t in enumerate(taps, 1):
        if y > out.height - 40:
            d.text((x0, y), "…", font=mid, fill=(200, 200, 200))
            break
        head = f"{i}. ({t.x:.0f}, {t.y:.0f}) "
        if t.hit is None:
            d.text((x0, y), head + "no hit", font=mid, fill=MISS)
            y += 30
            continue
        groups = (t.lookup or {}).get("groups") or []
        if groups:
            g = groups[0]
            matched = t.matched_text
            word = f"{g['term']}【{g['reading']}】  ← {matched}"
            chains = " / ".join(" → ".join(c) for c in g.get("inflectionNames", []) if c)
            gloss = first_gloss(g)
        else:
            word, chains, gloss = f"「{t.char}」 (no dictionary match)" if t.lookup is not None else f"「{t.char}」", "", ""
        d.text((x0, y), head + word, font=mid, fill=TAP)
        y += 24
        for text, color in ((chains, (180, 180, 255)), (gloss, (230, 230, 230)), (f"文: {t.sentence.text if t.sentence else ''}", (170, 220, 170))):
            if not text:
                continue
            for wrapped in _wrap(d, text, mid, PANEL_W - 40)[:3]:
                d.text((x0 + 18, y), wrapped, font=mid, fill=color)
                y += 22
        y += 10
    return out
