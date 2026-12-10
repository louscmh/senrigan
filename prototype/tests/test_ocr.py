"""Normalization of saved Lens responses (offline)."""

import pytest
from conftest import FIXTURES, LENS_FIXTURES, fixture_dir, load_json, make_doc

from gameocr_proto.geometry import Box
from gameocr_proto.ocr import char_weight, merge_ellipsis, normalize_lens, normalize_punctuation


@pytest.mark.parametrize("name", LENS_FIXTURES)
def test_matches_committed_ocr_json(name):
    """ocr.json is the golden output (regenerate with `proto.py normalize`)."""
    doc = normalize_lens(load_json(fixture_dir(name) / "lens.json"))
    assert doc == load_json(fixture_dir(name) / "ocr.json")


@pytest.mark.parametrize("name", LENS_FIXTURES)
def test_structure_invariants(name):
    doc = normalize_lens(load_json(fixture_dir(name) / "lens.json"))
    W, H = doc["image"]["width"], doc["image"]["height"]
    assert doc["version"] == 2 and doc["source"] == "lens"
    for block in doc["blocks"]:
        assert block["orientation"] in ("horizontal", "vertical")
        assert block["text"] == "".join(l["text"] for l in block["lines"] if not l["furigana"] and not l["ignored"])
        for line in block["lines"]:
            assert line["orientation"] == block["orientation"]
            assert line["text"] == "".join(c["text"] for c in line["chars"])
            lb = Box.from_json(line["box"])
            assert -1 <= lb.cx <= W + 1 and -1 <= lb.cy <= H + 1
            for c in line["chars"]:
                assert len(c["text"]) == 1 and c["estimated"] is True
                cb = Box.from_json(c["box"])
                # Character centers sit inside (or within a pixel or two of) their line box.
                assert lb.distance(cb.cx, cb.cy) < 3, (c, line["text"])


def test_horizontal_fixture_details():
    doc = load_json(FIXTURES / "synthetic-horizontal" / "ocr.json")
    lines = [(l["text"], l["furigana"]) for b in doc["blocks"] for l in b["lines"]]
    assert ("がっこう", True) in lines and ("ざんねん", True) in lines
    assert ("昨日、学校に行っちゃったんだけど、", False) in lines
    assert all(b["orientation"] == "horizontal" for b in doc["blocks"])
    # Characters advance left to right.
    main = next(l for b in doc["blocks"] for l in b["lines"] if l["text"].startswith("昨日"))
    xs = [c["box"]["cx"] for c in main["chars"]]
    assert xs == sorted(xs)


def test_vertical_fixture_details():
    doc = load_json(FIXTURES / "synthetic-vertical" / "ocr.json")
    assert [b["orientation"] for b in doc["blocks"]] == ["vertical", "vertical"]
    col = doc["blocks"][0]["lines"][0]
    ys = [c["box"]["cy"] for c in col["chars"]]
    assert ys == sorted(ys)  # top to bottom
    assert col["box"]["h"] > 5 * col["box"]["w"]


@pytest.mark.parametrize("raw,expected", [
    ("本当に残念だ!", "本当に残念だ！"),
    ("うん!!", "うん！！"),
    ("え?!本当", "え？！本当"),
    ("何?", "何？"),
    ("(笑)", "（笑）"),
    ("!?どうして", "！？どうして"),        # leading: the next non-punctuation char is Japanese
    ("ｶﾀｶﾅ｡｢ｶｷ｣", "ｶﾀｶﾅ。「ｶｷ」"),          # half-width katakana punctuation
    ("Wi-Fi?", "Wi-Fi?"),                  # Latin text stays half-width
    ("OK! いいよ", "OK! いいよ"),            # a space separates it from the Japanese
    ("HP:100", "HP:100"),
    ("！？", "！？"),                       # already full-width
])
def test_half_width_punctuation_next_to_japanese_becomes_full_width(raw, expected):
    out = normalize_punctuation(raw)
    assert out == expected and len(out) == len(raw)


def test_lens_punctuation_is_normalized_in_ocr_json():
    """Lens returned the full-width ！ of 「本当に残念だ！」 as ASCII !; ocr.json has ！ in the
    line, its characters and the block text."""
    doc = normalize_lens(load_json(FIXTURES / "synthetic-horizontal" / "lens.json"))
    line = next(l for b in doc["blocks"] for l in b["lines"] if l["text"].startswith("誰も"))
    assert line["text"].endswith("本当に残念だ！") and "!" not in line["text"]
    assert any(b["text"].endswith("残念だ！") for b in doc["blocks"])
    assert line["chars"][-1]["text"] == "！"


def test_char_weights():
    assert char_weight("あ") == 1.0 and char_weight("A") == 0.5 and char_weight("ｱ") == 0.5


def test_furigana_detection_rules():
    doc = make_doc([
        {"text": "がっこう", "x": 110, "y": 70, "size": 12},               # ruby above 学校
        {"text": "学校に行く", "x": 100, "y": 90, "size": 30},
        {"text": "ここ", "x": 100, "y": 200, "size": 12},                   # small but not over any line
        {"text": "テスト", "x": 100, "y": 125, "size": 12},                 # small, kana, BELOW the line
        {"text": "漢字", "x": 400, "y": 70, "size": 12},                    # not kana
        {"text": "ほんとう", "x": 400, "y": 90, "size": 25},                # kana but too thick
    ])
    flagged = {l["text"]: l["furigana"] for b in doc["blocks"] for l in b["lines"]}
    assert flagged == {"がっこう": True, "学校に行く": False, "ここ": False, "テスト": False,
                       "漢字": False, "ほんとう": False}


def test_vertical_furigana_sits_to_the_right():
    doc = make_doc([
        {"text": "学校", "x": 500, "y": 100, "size": 40, "orientation": "vertical"},
        {"text": "がっこう", "x": 542, "y": 100, "size": 16, "orientation": "vertical"},  # right: ruby
        {"text": "ここ", "x": 440, "y": 100, "size": 16, "orientation": "vertical"},      # left: not ruby
    ])
    flagged = {l["text"]: l["furigana"] for b in doc["blocks"] for l in b["lines"]}
    assert flagged == {"学校": False, "がっこう": True, "ここ": False}


# --- ellipsis ------------------------------------------------------------------------------

def _dots(text: str, x0: float = 100, size: float = 10) -> list[dict]:
    return [{"text": c, "box": Box(x0 + size * k + size / 2, 50, size, 4 if c == "・" else 20).to_json(),
             "estimated": True} for k, c in enumerate(text)]


def test_each_three_dots_become_one_ellipsis_with_the_union_box():
    out = merge_ellipsis(_dots("い・・・・・・お"))
    assert "".join(c["text"] for c in out) == "い……お"
    first = out[1]["box"]
    # Dots 1-3 span x 110..140; union height is the dots' 4 px.
    assert (first["cx"], first["w"], first["h"]) == (125, 30, 4)
    assert out[2]["box"]["cx"] == 155


def test_ellipsis_leftover_dots_and_single_dots_stay():
    assert "".join(c["text"] for c in merge_ellipsis(_dots("・・・・"))) == "…・"
    assert "".join(c["text"] for c in merge_ellipsis(_dots("ア・イ・・"))) == "ア・イ・・"


def test_ellipsis_union_follows_rotation():
    boxes = [Box(0, 0, 10, 4, 90.0).to_json(), Box(0, 10, 10, 4, 90.0).to_json(), Box(0, 20, 10, 4, 90.0).to_json()]
    out = merge_ellipsis([{"text": "・", "box": b, "estimated": True} for b in boxes])
    b = Box.from_json(out[0]["box"])
    assert (round(b.cx, 6), round(b.cy, 6), round(b.w, 6), round(b.h, 6)) == (0, 10, 30, 4)


def test_real_fixture_ellipsis():
    """Lens read a game's …… as half-width dots (･･････, game_screenshot_1, private)."""
    doc = load_json(fixture_dir("game_screenshot_1") / "ocr.json")
    line = next(l for b in doc["blocks"] for l in b["lines"] if "……" in l["text"])
    assert "･" not in line["text"] and "・" not in line["text"]


# --- ignored lines -------------------------------------------------------------------------

def test_lines_without_kana_or_kanji_are_ignored():
    doc = make_doc([
        {"text": "B", "x": 10, "y": 10, "size": 20},
        {"text": "احا", "x": 100, "y": 10, "size": 20},
        {"text": "UID:123456789", "x": 200, "y": 10, "size": 10},
        {"text": "！？…", "x": 400, "y": 10, "size": 20},          # punctuation only
        {"text": "ＳＫＩＰ", "x": 500, "y": 10, "size": 20},      # full-width Latin
        {"text": "Space 次へ", "x": 100, "y": 200, "size": 20},
        {"text": "ﾃｽﾄ", "x": 100, "y": 300, "size": 20},          # half-width katakana
    ])
    ignored = {l["text"]: l["ignored"] for b in doc["blocks"] for l in b["lines"]}
    assert ignored == {"B": True, "احا": True, "UID:123456789": True, "！？…": True, "ＳＫＩＰ": True,
                       "Space 次へ": False, "ﾃｽﾄ": False}
    assert [b["text"] for b in doc["blocks"]] == ["", "", "", "", "", "Space 次へ", "ﾃｽﾄ"]


def test_real_fixtures_ignore_misread_icons():
    for name, junk in (("game_screenshot_1", "B"), ("game_screenshot_3", "Q")):
        doc = load_json(fixture_dir(name) / "ocr.json")
        lines = {l["text"]: l["ignored"] for b in doc["blocks"] for l in b["lines"]}
        assert any(t.strip() == junk or junk in t for t, ign in lines.items() if ign), (name, lines)
        assert not any(ign for t, ign in lines.items() if any("぀" <= c <= "ヿ" for c in t))
