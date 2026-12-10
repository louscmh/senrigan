import json
import sys
from pathlib import Path

import pytest

PROTO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PROTO))

FIXTURES = PROTO.parent / "fixtures"
# Captures from real games: development repo only. Tests that need one skip without it.
PRIVATE_FIXTURES = PROTO.parent / "fixtures-private"
LENS_FIXTURES = sorted(p.parent.name for root in (FIXTURES, PRIVATE_FIXTURES) for p in root.glob("*/lens.json"))


def fixture_path(name: str) -> Path:
    """fixtures/<name>, or fixtures-private/<name> when it's there (for collection-time loops)."""
    private = PRIVATE_FIXTURES / name
    return private if private.is_dir() else FIXTURES / name


def fixture_dir(name: str) -> Path:
    """Like fixture_path, but skips the test when the fixture is in neither folder."""
    if fixture_path(name).is_dir():
        return fixture_path(name)
    pytest.skip(f"fixture {name} not available (fixtures-private/ is in the development repo only)")


def load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


@pytest.fixture(scope="session")
def lookup():
    """Real dictionary lookups via senrigan-cli; tests using this skip if CLI or DB is missing."""
    from gameocr_proto.lookup import Lookup, LookupUnavailable

    try:
        lk = Lookup()
    except LookupUnavailable as e:
        pytest.skip(str(e))
    yield lk
    lk.close()


def make_doc(lines: list[dict], width: int = 1000, height: int = 1000) -> dict:
    """Hand-built ocr.json: each line spec is
    {text, x, y (top-left of first char), size (char advance), orientation='horizontal',
     angle=0, furigana=False, block=<int, default: own block>}."""
    from gameocr_proto.geometry import Box
    from gameocr_proto.ocr import finish_doc

    blocks: dict[int, dict] = {}
    for i, spec in enumerate(lines):
        text, size = spec["text"], spec["size"]
        vertical = spec.get("orientation", "horizontal") == "vertical"
        n = len(text)
        w, h = (size, size * n) if vertical else (size * n, size)
        line_box = Box(spec["x"] + w / 2, spec["y"] + h / 2, w, h, spec.get("angle", 0.0))
        axis = "y" if vertical else "x"
        chars = [{"text": c, "box": line_box.sub_box(axis, k / n, (k + 1) / n).to_json(), "estimated": True}
                 for k, c in enumerate(text)]
        line = {"text": text, "box": line_box.to_json(), "orientation": spec.get("orientation", "horizontal"),
                "furigana": False, "ignored": False, "chars": chars}
        b = blocks.setdefault(spec.get("block", i), {"box": line_box.to_json(), "orientation": line["orientation"], "lines": []})
        b["lines"].append(line)
    doc = {"version": 2, "source": "test", "image": {"width": width, "height": height},
           "blocks": [blocks[k] for k in sorted(blocks)]}
    finish_doc(doc)
    return doc
