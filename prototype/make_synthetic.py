"""Render synthetic game screenshots into fixtures/synthetic-*/screenshot.png.

They stand in for real game captures until those exist, and cover two layouts the app must
handle: a landscape dialogue box with furigana and a sentence that wraps across lines, and a
portrait screen with vertical (top-to-bottom, right-to-left) text. A third has katakana words
next to hiragana (the cross-script lookup cases); a fourth a long line that wraps mid-sentence and
a made-up title in brackets that no dictionary has. All the sentences are written for these
fixtures. Two portrait phone captures test the black
screen check (BlackScreen in :ocr): one of protected content (black, only the system bars drawn)
and a dark scene with one short line of text, which must still go to OCR.

Usage: .venv/bin/python make_synthetic.py [name ...]   (no names: all of them)
"""

from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
FONT_PATH = "/usr/local/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
FONT_INDEX_JP = 0  # Noto Sans CJK JP inside the collection


def font(size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(FONT_PATH, size, index=FONT_INDEX_JP)


def horizontal() -> Image.Image:
    """1280x720 scene with a dialogue box; furigana above 学校 and 残念."""
    img = Image.new("RGB", (1280, 720), (54, 78, 110))
    d = ImageDraw.Draw(img)
    # "Scenery": a few shapes so the image isn't just text.
    d.rectangle((0, 420, 1280, 720), fill=(70, 110, 60))
    d.ellipse((980, 60, 1120, 200), fill=(240, 220, 140))
    # Dialogue box.
    d.rounded_rectangle((60, 440, 1220, 690), radius=18, fill=(15, 15, 30), outline=(230, 230, 230), width=3)
    d.text((90, 455), "ユウキ", font=font(30), fill=(255, 210, 120))

    main = font(44)
    ruby = font(18)
    lines = [
        # (text, [(ruby text, start index, length)])
        ("昨日、学校に行っちゃったんだけど、", [("がっこう", 3, 2)]),
        ("誰もいなかった。本当に残念だ！", [("ざんねん", 12, 2)]),
    ]
    y = 530
    for text, rubies in lines:
        x0 = 100
        d.text((x0, y), text, font=main, fill=(255, 255, 255))
        for ruby_text, start, length in rubies:
            left = x0 + d.textlength(text[:start], font=main)
            width = d.textlength(text[start:start + length], font=main)
            rw = d.textlength(ruby_text, font=ruby)
            d.text((left + (width - rw) / 2, y - 22), ruby_text, font=ruby, fill=(255, 255, 255))
        y += 80
    return img


def vertical() -> Image.Image:
    """720x1280 portrait page with two vertical columns, read right to left."""
    img = Image.new("RGB", (720, 1280), (245, 240, 228))
    d = ImageDraw.Draw(img)
    f = font(52)
    columns = ["食べさせられなかったのは、", "本当に残念だった。"]
    x = 520
    for col in columns:
        y = 140
        for ch in col:
            w = d.textlength(ch, font=f)
            # Vertical punctuation sits in the top-right of its cell.
            if ch in "、。":
                d.text((x + 26, y - 26), ch, font=f, fill=(20, 20, 20))
            else:
                d.text((x + (52 - w) / 2, y), ch, font=f, fill=(20, 20, 20))
            y += 62
        x -= 110
    return img


def kana() -> Image.Image:
    """1280x720 dialogue box where katakana words sit next to hiragana (シマだ, さっきダチ, サボる)."""
    img = Image.new("RGB", (1280, 720), (38, 44, 72))
    d = ImageDraw.Draw(img)
    d.rectangle((0, 380, 1280, 720), fill=(60, 62, 84))
    d.ellipse((120, 70, 230, 180), fill=(230, 232, 240))
    d.rounded_rectangle((60, 400, 1220, 700), radius=18, fill=(15, 15, 30), outline=(230, 230, 230), width=3)
    d.text((90, 415), "ハルカ", font=font(30), fill=(255, 210, 120))
    main = font(44)
    y = 475
    for text in ["駅前の通りは昔から俺たちのシマだ。", "あいつとはついさっきダチになったんだ。", "明日の授業をサボるつもりか？"]:
        d.text((100, y), text, font=main, fill=(255, 255, 255))
        y += 70
    return img


def dialogue() -> Image.Image:
    """1280x720 dialogue box: a sentence that wraps onto a second line just before its end (行こう
    near the end of a long line), then a made-up title, 「霜鍔卿」, that no dictionary has."""
    img = Image.new("RGB", (1280, 720), (44, 58, 52))
    d = ImageDraw.Draw(img)
    d.rectangle((0, 360, 1280, 720), fill=(58, 70, 60))
    d.polygon(((760, 360), (930, 150), (1100, 360)), fill=(80, 96, 88))
    d.text((40, 24), "SKIP ▶", font=font(26), fill=(230, 230, 230))
    d.rounded_rectangle((50, 430, 1230, 700), radius=18, fill=(15, 15, 30), outline=(230, 230, 230), width=3)
    d.text((80, 445), "ミナト", font=font(30), fill=(255, 210, 120))
    main = font(38)
    y = 505
    for text in ["細かい話は後回しだ……とにかく港の倉庫へ行こうじゃな", "いか。「霜鍔卿」の噂が本当かどうか、確かめてやる。"]:
        d.text((90, y), text, font=main, fill=(255, 255, 255))
        y += 64
    return img


# The black captures: 1080x2316 portrait, status bar 0-100 px, gesture bar 2260-2316 px
# (BlackScreenTest leaves out the same bands).
STATUS_BAR = 100
NAV_BAR = 56


def system_bars(img: Image.Image) -> None:
    """The clock and icons of a status bar and a gesture pill, drawn by the system over any app."""
    d = ImageDraw.Draw(img)
    w, h = img.size
    d.text((60, 28), "12:34", font=font(40), fill=(255, 255, 255))
    for i in range(3):  # signal, wifi, battery
        x = w - 220 + i * 60
        d.rounded_rectangle((x, 40, x + 36, 76), radius=6, fill=(255, 255, 255))
    d.rounded_rectangle((w // 2 - 110, h - 30, w // 2 + 110, h - 20), radius=5, fill=(255, 255, 255))


def black() -> Image.Image:
    """A capture of protected content (an Incognito tab, a video app): black but for the bars."""
    img = Image.new("RGB", (1080, 2316), (0, 0, 0))
    system_bars(img)
    return img


def black_text() -> Image.Image:
    """A dark game scene, black but for one short line of narration: not protected content."""
    img = black()
    d = ImageDraw.Draw(img)
    d.text((300, 1130), "……誰かいるの？", font=font(36), fill=(220, 220, 220))
    return img


RENDERS = {
    "synthetic-horizontal": horizontal,
    "synthetic-vertical": vertical,
    "synthetic-kana": kana,
    "synthetic-dialogue": dialogue,
    "synthetic-black": black,
    "synthetic-black-text": black_text,
}


def main() -> None:
    import sys
    names = sys.argv[1:] or list(RENDERS)
    for name in names:
        render = RENDERS[name]
        out = ROOT / "fixtures" / name / "screenshot.png"
        out.parent.mkdir(parents=True, exist_ok=True)
        render().save(out)
        print(f"wrote {out.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
