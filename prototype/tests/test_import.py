"""proto.py import: a phone capture's lens.pb → lens.json in lens_capture.py's format."""

import json
import shutil
from pathlib import Path

import pytest
from google.protobuf.json_format import ParseDict

from gameocr_proto.lensimport import import_capture, objects_response_from_pb
from gameocr_proto.ocr import normalize_lens

from conftest import fixture_dir


def _as_pb(objects_response: dict) -> bytes:
    """What the phone would have saved: the whole server response with this objects_response."""
    from chrome_lens_py.utils.protobufs.lens_overlay_server_pb2 import LensOverlayServerResponse

    response = LensOverlayServerResponse()
    ParseDict(objects_response, response.objects_response)
    return response.SerializeToString()


@pytest.mark.parametrize("name", ["synthetic-dialogue", "synthetic-kana", "synthetic-vertical", "game_screenshot_1"])
def test_pb_round_trip_matches_lens_json(name):
    lens = json.loads((fixture_dir(name) / "lens.json").read_text(encoding="utf-8"))
    assert objects_response_from_pb(_as_pb(lens["objects_response"])) == lens["objects_response"]


def test_import_capture_writes_lens_json_that_normalizes_like_the_original(tmp_path):
    src = fixture_dir("synthetic-dialogue")
    lens = json.loads((src / "lens.json").read_text(encoding="utf-8"))
    d = tmp_path / "capture-20261201-183632"
    d.mkdir()
    shutil.copy(src / "screenshot.png", d / "screenshot.png")
    (d / "lens.pb").write_bytes(_as_pb(lens["objects_response"]))
    (d / "meta.json").write_text(json.dumps({
        "app_version": "0.1.0", "device": "example phone",
        "captured_at": "2026-12-01T10:36:32.388057Z", "foreground_package": "com.example.game",
    }))

    out = json.loads(import_capture(d).read_text(encoding="utf-8"))

    assert out["capture"] == {
        "client": "senrigan 0.1.0 (example phone)",
        "captured_at": "2026-12-01T10:36:32+00:00",
        "image_size": lens["capture"]["image_size"],
    }
    assert out["objects_response"] == lens["objects_response"]
    assert normalize_lens(out) == normalize_lens(lens)


def test_import_capture_refuses_to_overwrite_and_needs_lens_pb(tmp_path):
    d = tmp_path / "mlkit-capture"
    d.mkdir()
    shutil.copy(fixture_dir("synthetic-dialogue") / "screenshot.png", d / "screenshot.png")
    with pytest.raises(FileNotFoundError, match="lens_capture.py"):
        import_capture(d)
    (d / "lens.pb").write_bytes(b"")
    (d / "lens.json").write_text("{}")
    with pytest.raises(FileExistsError, match="--force"):
        import_capture(d)
    with pytest.raises(ValueError, match="no objects_response"):
        import_capture(d, force=True)
