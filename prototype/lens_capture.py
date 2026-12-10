"""Send fixtures/<name>/screenshot.png to Google Lens and save the raw response as lens.json.

Fixtures that already have a lens.json are skipped unless --force is given, so saved
responses (the offline test inputs) are never overwritten by accident.

lens.json layout:
    {
      "capture": {"client": "chrome-lens-py 4.0.0", "captured_at": ISO-8601,
                  "image_size": [width, height]},       # original pixels; Lens boxes are normalized
      "objects_response": { ... }                      # LensOverlayObjectsResponse, protobuf → JSON,
    }                                                  # original proto field names

Usage:
    .venv/bin/python lens_capture.py                 # every fixture without a lens.json
    .venv/bin/python lens_capture.py name1 name2     # just these
    .venv/bin/python lens_capture.py --force name1   # re-capture even if lens.json exists
"""

import argparse
import asyncio
import datetime as dt
import json
import sys
from pathlib import Path

from google.protobuf.json_format import MessageToDict

ROOT = Path(__file__).resolve().parent.parent
FIXTURES = ROOT / "fixtures"
PRIVATE_FIXTURES = ROOT / "fixtures-private"  # captures from real games, development repo only


def fixture_dirs(names: list[str]) -> list[Path]:
    if names:
        dirs = [PRIVATE_FIXTURES / n if (PRIVATE_FIXTURES / n).is_dir() else FIXTURES / n for n in names]
        missing = [d.name for d in dirs if not (d / "screenshot.png").is_file()]
        if missing:
            sys.exit(f"no screenshot.png for: {', '.join(missing)}")
        return dirs
    return sorted(p.parent for p in FIXTURES.glob("*/screenshot.png"))


async def capture(dirs: list[Path], force: bool) -> int:
    from chrome_lens_py import LensAPI, __version__

    todo = [d for d in dirs if force or not (d / "lens.json").exists()]
    for d in dirs:
        if d not in todo:
            print(f"skip {d.name}: lens.json exists (use --force to re-capture)")
    if not todo:
        return 0

    failures = 0
    async with LensAPI() as api:
        for d in todo:
            try:
                result = await api.process_image(
                    str(d / "screenshot.png"),
                    ocr_language="ja",
                    output_format="detailed",
                    include_raw_response=True,
                )
            except Exception as e:  # keep going; report at the end
                print(f"FAIL {d.name}: {type(e).__name__}: {e}")
                failures += 1
                continue
            raw = MessageToDict(result["raw_response_objects"], preserving_proto_field_name=True)
            out = {
                "capture": {
                    "client": f"chrome-lens-py {__version__}",
                    "captured_at": dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds"),
                    "image_size": result["image_size"],
                },
                "objects_response": raw,
            }
            (d / "lens.json").write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
            print(f"ok   {d.name}: {result.get('detected_language')} → lens.json")
    return failures


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("names", nargs="*", help="fixture names (default: all)")
    ap.add_argument("--force", action="store_true", help="re-capture fixtures that already have lens.json")
    args = ap.parse_args()
    dirs = fixture_dirs(args.names)
    if not dirs:
        sys.exit("no fixtures/<name>/screenshot.png found")
    sys.exit(1 if asyncio.run(capture(dirs, args.force)) else 0)


if __name__ == "__main__":
    main()
