"""Lookups through the Kotlin CLI. Index conversion tests are offline; the rest skip if the CLI
or the dictionary database (prototype/.cache/dicts.db) is missing."""

import pytest
from conftest import FIXTURES, LENS_FIXTURES, fixture_path, load_json, make_doc

from gameocr_proto.lookup import cp_length, first_gloss, utf16_index
from gameocr_proto.resolve import best_lookup, resolve_tap


def test_utf16_conversion_handles_surrogate_pairs():
    text = "𠮟る事"  # 𠮟 is outside the BMP: 2 UTF-16 units
    assert utf16_index(text, 0) == 0
    assert utf16_index(text, 1) == 2
    assert utf16_index(text, 3) == 4
    assert cp_length(text, 0, 3) == 2   # 𠮟る
    assert cp_length(text, 2, 2) == 2   # る事


def test_first_gloss_skips_tags():
    group = {"dictionaries": [{"definitions": [{"glossary": [{"type": "structured-content", "content": [
        {"tag": "span", "title": "noun", "content": "n"},
        {"tag": "ul", "content": [{"tag": "li", "content": "school"}]},
    ]}]}]}]}
    assert first_gloss(group) == "school"
    assert first_gloss({"dictionaries": [{"definitions": [{"glossary": ["to go"]}]}]}) == "to go"


LOOKUP_CASES = [
    pytest.param(name, tap, id=f"{name}#{i + 1}")
    for name in LENS_FIXTURES if (fixture_path(name) / "taps.json").exists()
    for i, tap in enumerate(load_json(fixture_path(name) / "taps.json"))
    if "term" in tap["expect"]
]


@pytest.mark.parametrize("name,tap", LOOKUP_CASES)
def test_fixture_tap_lookups(lookup, name, tap):
    doc = load_json(fixture_path(name) / "ocr.json")
    r = resolve_tap(doc, tap["x"], tap["y"], lookup)
    assert r.term == tap["expect"]["term"], (tap["note"], r.lookup["groups"][:3] if r.lookup else None)
    if "matched" in tap["expect"]:
        assert r.matched_text == tap["expect"]["matched"], tap["note"]


def test_match_spanning_a_line_wrap(lookup):
    """A word wrapped across two lines of a block is matched and highlighted on both lines."""
    doc = make_doc([
        {"text": "今日は勉", "x": 100, "y": 100, "size": 40, "block": 0},
        {"text": "強する。", "x": 100, "y": 150, "size": 40, "block": 0},
    ])
    r = resolve_tap(doc, 100 + 40 * 3 + 20, 120, lookup)  # 勉
    assert r.term == "勉強"
    assert {ref.line for ref in r.matched} == {0, 1}


# --- lookup start selection (offline, with a fake dictionary) ------------------------------

class FakeLookup:
    """Longest match against a fixed word list; frequency rank = position in the list."""

    def __init__(self, words: list[str]):
        self.words = words
        self.calls: list[int] = []

    def lookup(self, text: str, index: int, max_groups: int = 5) -> dict:
        self.calls.append(index)
        hits = [w for w in self.words if text.startswith(w, index)]
        if not hits:
            return {"index": index, "matchLength": 0, "groups": []}
        n = max(len(w) for w in hits)
        groups = [{"term": w, "frequency": float(self.words.index(w) + 1)} for w in hits if len(w) == n]
        return {"index": index, "matchLength": n, "groups": groups}


def test_backtrack_prefers_longer_match_covering_the_tap():
    lk = FakeLookup(["ウキ", "ユウキ"])
    start, res = best_lookup(lk, "ユウキ", 1)
    assert (start, res["groups"][0]["term"]) == (0, "ユウキ")


def test_backtrack_drops_matches_that_end_before_the_tap():
    lk = FakeLookup(["学校", "に"])
    start, res = best_lookup(lk, "学校に", 2)   # 学校 is longer but doesn't cover に
    assert (start, res["groups"][0]["term"]) == (2, "に")


def test_backtrack_tries_at_most_four_characters_back():
    lk = FakeLookup(["あいうえおか", "か"])
    start, res = best_lookup(lk, "あいうえおか", 5)
    assert res["groups"][0]["term"] == "か" and start == 5
    assert sorted(lk.calls) == [1, 2, 3, 4, 5]


def test_backtrack_ties_broken_by_frequency_rank_then_nearest_start():
    # Two 2-character matches cover い: あい (rank 2) and いう (rank 1) → いう wins.
    start, res = best_lookup(FakeLookup(["いう", "あい"]), "あいう", 1)
    assert (start, res["groups"][0]["term"]) == (1, "いう")
    start, res = best_lookup(FakeLookup(["あい", "いう"]), "あいう", 1)
    assert (start, res["groups"][0]["term"]) == (0, "あい")


def test_backtrack_without_any_covering_match_returns_plain_lookup():
    start, res = best_lookup(FakeLookup(["学校"]), "学校に", 2)
    assert start == 2 and res["groups"] == [] and res["matchLength"] == 0


def test_resolve_tap_highlights_from_the_match_start():
    doc = make_doc([{"text": "ユウキ", "x": 100, "y": 100, "size": 40}])
    r = resolve_tap(doc, 160, 120, FakeLookup(["ウキ", "ユウキ"]))  # middle of ウ
    assert r.char == "ウ" and r.match_start == 0 and r.matched_text == "ユウキ"


def test_middle_of_name_tap_finds_the_whole_word(lookup):
    """Tapping ウ in ユウキ used to look up ウキ (scan from the tap); backtracking finds ユウキ."""
    doc = make_doc([{"text": "ユウキ", "x": 100, "y": 100, "size": 40}])
    r = resolve_tap(doc, 160, 120, lookup)
    assert r.matched_text == "ユウキ" and r.term == "勇気"
