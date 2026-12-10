"""Tap mapping, runs and sentences (offline)."""

import math

import pytest
from conftest import FIXTURES, LENS_FIXTURES, fixture_path, load_json, make_doc

from gameocr_proto.geometry import Box
from gameocr_proto.resolve import resolve_tap
from gameocr_proto.tap import Run, hit_test, runs, sentence_at

TAP_CASES = [
    pytest.param(name, i, tap, id=f"{name}#{i + 1}")
    for name in LENS_FIXTURES if (fixture_path(name) / "taps.json").exists()
    for i, tap in enumerate(load_json(fixture_path(name) / "taps.json"))
]


@pytest.mark.parametrize("name,i,tap", TAP_CASES)
def test_fixture_taps(name, i, tap):
    doc = load_json(fixture_path(name) / "ocr.json")
    r = resolve_tap(doc, tap["x"], tap["y"])
    exp = tap["expect"]
    if exp.get("hit") is False:
        assert r.hit is None, tap["note"]
        return
    assert r.hit is not None, tap["note"]
    assert r.char == exp["char"], tap["note"]
    if "sentence" in exp:
        assert r.sentence.text == exp["sentence"], tap["note"]


# --- hit test ------------------------------------------------------------------------------

LINE = {"text": "今日はいい天気", "x": 100, "y": 100, "size": 40}  # box x 100..380, y 100..140


def test_tap_inside_line_picks_character_under_finger():
    doc = make_doc([LINE])
    assert hit_test(doc, 105, 120).ref.char == 0
    assert hit_test(doc, 100 + 40 * 5 + 20, 120).ref.char == 5  # 天
    assert hit_test(doc, 379, 139).ref.char == 6


def test_nearby_tap_falls_back_to_nearest_character_within_one_line_height():
    doc = make_doc([LINE])
    above = hit_test(doc, 150, 100 - 39)  # 39 px above, line is 40 px thick
    assert above is not None and above.ref.char == 1 and above.distance == pytest.approx(39)
    right = hit_test(doc, 380 + 39, 120)
    assert right is not None and right.ref.char == 6


def test_tap_beyond_one_line_height_is_no_hit():
    doc = make_doc([LINE])
    assert hit_test(doc, 150, 100 - 41) is None       # above
    assert hit_test(doc, 150, 140 + 41) is None       # below
    assert hit_test(doc, 380 + 41, 120) is None       # right of the end
    assert hit_test(doc, 100 - 41, 120) is None       # left of the start
    assert hit_test(doc, 380 + 30, 140 + 30) is None  # diagonal: hypot(30, 30) ≈ 42 > 40
    assert hit_test(doc, 900, 900) is None


def test_threshold_scales_with_line_thickness():
    doc = make_doc([{"text": "小さい", "x": 100, "y": 100, "size": 10}])
    assert hit_test(doc, 110, 100 - 9) is not None
    assert hit_test(doc, 110, 100 - 11) is None


def test_nearest_line_wins_and_furigana_is_never_a_target():
    doc = make_doc([
        {"text": "がっこう", "x": 105, "y": 82, "size": 15},
        {"text": "学校です", "x": 100, "y": 100, "size": 40},
        {"text": "次の行", "x": 100, "y": 160, "size": 40},
    ])
    hit = hit_test(doc, 120, 88)  # on the furigana
    assert doc["blocks"][hit.ref.block]["lines"][hit.ref.line]["text"] == "学校です"
    assert hit.ref.char == 0
    hit = hit_test(doc, 120, 152)  # between the lines, nearer the second
    assert doc["blocks"][hit.ref.block]["lines"][hit.ref.line]["text"] == "次の行"


def test_rotated_line():
    doc = make_doc([{**LINE, "angle": 30.0}])
    line_box = Box.from_json(doc["blocks"][0]["lines"][0]["box"])
    # Walk along the rotated reading axis: each char center maps back to its own index.
    for k in range(7):
        x, y = line_box.from_local(-line_box.w / 2 + 40 * k + 20, 0)
        assert hit_test(doc, x, y).ref.char == k
    # A point 41 px off the rotated line (perpendicular) is outside the threshold.
    x, y = line_box.from_local(0, -20 - 41)
    assert hit_test(doc, x, y) is None
    assert math.isclose(line_box.distance(*line_box.from_local(0, -20 - 41)), 41, abs_tol=1e-6)


def test_vertical_line_maps_along_y():
    doc = make_doc([{"text": "縦書きです", "x": 500, "y": 100, "size": 40, "orientation": "vertical"}])
    assert hit_test(doc, 520, 100 + 40 * 3 + 5).ref.char == 3
    assert hit_test(doc, 520 + 40, 105) is not None   # 20 px right of the column
    assert hit_test(doc, 520 + 70, 105) is None       # 50 px right: beyond one column width


def test_ignored_lines_are_never_tap_targets_or_sentences():
    doc = make_doc([
        {"text": "M", "x": 100, "y": 100, "size": 40},              # misread icon
        {"text": "台詞です。", "x": 100, "y": 200, "size": 40},
    ])
    assert hit_test(doc, 120, 120) is None                          # on the icon: no hit
    hit = hit_test(doc, 120, 160)                                   # between: only the dialogue counts
    assert hit is not None and doc["blocks"][hit.ref.block]["lines"][hit.ref.line]["text"] == "台詞です。"
    assert [r.text for r in runs(doc)] == ["台詞です。"]


def test_ignored_line_inside_a_block_does_not_break_the_run():
    doc = make_doc([
        {"text": "続きは", "x": 100, "y": 100, "size": 40, "block": 0},
        {"text": "A", "x": 600, "y": 100, "size": 40, "block": 0},
        {"text": "次の行。", "x": 100, "y": 150, "size": 40, "block": 0},
    ])
    assert [r.text for r in runs(doc)] == ["続きは次の行。"]


# --- runs ----------------------------------------------------------------------------------

def test_wrapped_lines_in_a_block_form_one_run():
    doc = make_doc([
        {"text": "長い文が次の", "x": 100, "y": 100, "size": 40, "block": 0},
        {"text": "行に続く。", "x": 100, "y": 150, "size": 40, "block": 0},
    ])
    assert [r.text for r in runs(doc)] == ["長い文が次の行に続く。"]


def test_runs_continue_across_adjacent_blocks_only_when_text_continues():
    cols = [
        {"text": "続きは", "x": 600, "y": 100, "size": 40, "orientation": "vertical"},
        {"text": "次の列", "x": 540, "y": 100, "size": 40, "orientation": "vertical"},
        {"text": "終わり。", "x": 480, "y": 100, "size": 40, "orientation": "vertical"},
        {"text": "新しい", "x": 420, "y": 100, "size": 40, "orientation": "vertical"},
    ]
    assert [r.text for r in runs(make_doc(cols))] == ["続きは次の列終わり。", "新しい"]


def test_runs_do_not_merge_different_text_sizes_or_distant_blocks():
    doc = make_doc([
        {"text": "名前", "x": 100, "y": 60, "size": 24},          # speaker name, smaller
        {"text": "台詞が始まる", "x": 100, "y": 100, "size": 40},
        {"text": "遠くの文", "x": 100, "y": 400, "size": 40},      # same size, far below
    ])
    assert [r.text for r in runs(doc)] == ["名前", "台詞が始まる", "遠くの文"]


# --- sentences -----------------------------------------------------------------------------

def _sentence(text, offset):
    return sentence_at(Run(text=text, refs=[]), offset).text


def test_sentence_split_keeps_terminators_and_closers():
    text = "「行くぞ！」彼は言った。本当に？うん!!最後"
    assert _sentence(text, 1) == "「行くぞ！」"
    assert _sentence(text, 7) == "彼は言った。"
    assert _sentence(text, 13) == "本当に？"
    assert _sentence(text, 17) == "うん!!"
    assert _sentence(text, len(text) - 1) == "最後"


def test_sentence_split_on_half_width_marks():
    """Half-width !/? split like ！？, alone or in mixed runs, and closers stay attached."""
    text = "本当?うそ!え?!「まさか!」次"
    assert _sentence(text, 0) == "本当?"
    assert _sentence(text, 3) == "うそ!"
    assert _sentence(text, 6) == "え?!"
    assert _sentence(text, 10) == "「まさか!」"
    assert _sentence(text, len(text) - 1) == "次"


def test_sentence_offsets():
    s = sentence_at(Run(text="一。二三。", refs=[]), 3)
    assert (s.text, s.start, s.end) == ("二三。", 2, 5)
