"""Phone captures → fixtures.

The debug app's "Save fixture" action writes `screenshot.png`, `lens.pb` (Lens's raw
`LensOverlayServerResponse`, exactly as it arrived) and `meta.json`. `import_capture` turns that
into the fixture layout: `lens.json` in the same format `lens_capture.py` writes (the
`objects_response` converted with `MessageToDict`), ready for `proto.py normalize`.

`lens.pb` is decoded with chrome-lens-py's generated protobuf classes, the library
`lens_capture.py` already uses, so both paths produce identical JSON.
"""

from __future__ import annotations

import datetime as dt
import json
from pathlib import Path

from google.protobuf.json_format import MessageToDict
from PIL import Image


def objects_response_from_pb(raw: bytes) -> dict:
    """`LensOverlayServerResponse` bytes → its `objects_response` as `lens.json` stores it."""
    from chrome_lens_py.utils.protobufs.lens_overlay_server_pb2 import LensOverlayServerResponse

    response = LensOverlayServerResponse()
    response.ParseFromString(raw)
    if not response.HasField("objects_response"):
        raise ValueError("lens.pb has no objects_response")
    return MessageToDict(response.objects_response, preserving_proto_field_name=True)


def _captured_at(meta: dict) -> str:
    """meta.json's ISO instant ("…Z", with fractions) → lens_capture.py's format (seconds, +00:00)."""
    raw = meta.get("captured_at")
    if not raw:
        return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    t = dt.datetime.fromisoformat(raw.replace("Z", "+00:00"))
    return t.astimezone(dt.timezone.utc).isoformat(timespec="seconds")


def import_capture(d: Path, force: bool = False) -> Path:
    """Write `d/lens.json` from `d/lens.pb` (+ `meta.json`, `screenshot.png`). Returns its path."""
    pb = d / "lens.pb"
    out = d / "lens.json"
    if not pb.exists():
        raise FileNotFoundError(f"{d.name}: no lens.pb (read by ML Kit?): run lens_capture.py {d.name}")
    if out.exists() and not force:
        raise FileExistsError(f"{d.name}: lens.json exists (use --force to replace it)")
    meta_file = d / "meta.json"
    meta = json.loads(meta_file.read_text(encoding="utf-8")) if meta_file.exists() else {}
    with Image.open(d / "screenshot.png") as img:
        size = list(img.size)
    doc = {
        "capture": {
            "client": f"senrigan {meta.get('app_version', '?')} ({meta.get('device', 'Android')})",
            "captured_at": _captured_at(meta),
            "image_size": size,
        },
        "objects_response": objects_response_from_pb(pb.read_bytes()),
    }
    out.write_text(json.dumps(doc, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return out
