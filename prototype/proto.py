"""Prototype commands.

  .venv/bin/python proto.py normalize [fixture…]   lens.json → ocr.json (all fixtures by default)
  .venv/bin/python proto.py tap <fixture> X Y       resolve one tap, print JSON (uses lookup if available)
  .venv/bin/python proto.py review [fixture…]       render review/<fixture>.png using fixtures/<f>/taps.json
  .venv/bin/python proto.py import <fixture…> [--force]
                                                    phone capture (lens.pb + meta.json) → lens.json → ocr.json
"""

from __future__ import annotations

import argparse
import json
import sys
from contextlib import nullcontext
from pathlib import Path

from PIL import Image

from gameocr_proto.lensimport import import_capture
from gameocr_proto.lookup import Lookup, LookupUnavailable
from gameocr_proto.ocr import normalize_lens
from gameocr_proto.render import render
from gameocr_proto.resolve import resolve_tap

ROOT = Path(__file__).resolve().parent.parent
FIXTURES = ROOT / "fixtures"
PRIVATE_FIXTURES = ROOT / "fixtures-private"  # captures from real games, development repo only
REVIEW = ROOT / "review"


def fixtures(names: list[str]) -> list[Path]:
    roots = (FIXTURES, PRIVATE_FIXTURES)
    if names:
        dirs = [next((r / n for r in roots if (r / n).is_dir()), FIXTURES / n) for n in names]
    else:
        dirs = sorted((p.parent for r in roots for p in r.glob("*/lens.json")), key=lambda d: d.name)
    for d in dirs:
        if not (d / "lens.json").exists():
            sys.exit(f"{d.name}: no lens.json (run lens_capture.py)")
    return dirs


def load_doc(d: Path) -> dict:
    return normalize_lens(json.loads((d / "lens.json").read_text(encoding="utf-8")))


def open_lookup():
    try:
        return Lookup()
    except LookupUnavailable as e:
        print(f"(lookup disabled: {e})", file=sys.stderr)
        return nullcontext(None)


def cmd_normalize(args) -> None:
    for d in fixtures(args.names):
        doc = load_doc(d)
        (d / "ocr.json").write_text(json.dumps(doc, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
        n_lines = sum(len(b["lines"]) for b in doc["blocks"])
        n_furi = sum(l["furigana"] for b in doc["blocks"] for l in b["lines"])
        print(f"{d.name}: {len(doc['blocks'])} blocks, {n_lines} lines ({n_furi} furigana) → ocr.json")


def cmd_tap(args) -> None:
    doc = load_doc(fixtures([args.fixture])[0])
    with open_lookup() as lk:
        print(json.dumps(resolve_tap(doc, args.x, args.y, lk).to_json(), ensure_ascii=False, indent=1))


def cmd_review(args) -> None:
    REVIEW.mkdir(exist_ok=True)
    with open_lookup() as lk:
        for d in fixtures(args.names):
            doc = load_doc(d)
            taps_file = d / "taps.json"
            taps = json.loads(taps_file.read_text(encoding="utf-8")) if taps_file.exists() else []
            results = [resolve_tap(doc, t["x"], t["y"], lk) for t in taps]
            img = render(Image.open(d / "screenshot.png"), doc, results, d.name)
            out = REVIEW / f"{d.name}.png"
            img.save(out)
            print(f"{d.name}: {len(results)} taps → {out.relative_to(ROOT)}")


def cmd_import(args) -> None:
    """A capture saved by the debug app and pulled into fixtures/<name>/ (or any directory)."""
    failed = False
    for name in args.names:
        d = Path(name) if ("/" in name or Path(name).is_dir()) else FIXTURES / name
        try:
            out = import_capture(d, force=args.force)
        except (FileNotFoundError, FileExistsError, ValueError) as e:
            print(f"skip {e}", file=sys.stderr)
            failed = True
            continue
        doc = normalize_lens(json.loads(out.read_text(encoding="utf-8")))
        (d / "ocr.json").write_text(json.dumps(doc, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
        n_lines = sum(len(b["lines"]) for b in doc["blocks"])
        print(f"{d.name}: lens.pb → lens.json → ocr.json ({len(doc['blocks'])} blocks, {n_lines} lines)")
    if failed:
        sys.exit(1)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(required=True)
    p = sub.add_parser("normalize"); p.add_argument("names", nargs="*"); p.set_defaults(fn=cmd_normalize)
    p = sub.add_parser("tap"); p.add_argument("fixture"); p.add_argument("x", type=float); p.add_argument("y", type=float)
    p.set_defaults(fn=cmd_tap)
    p = sub.add_parser("review"); p.add_argument("names", nargs="*"); p.set_defaults(fn=cmd_review)
    p = sub.add_parser("import"); p.add_argument("names", nargs="+"); p.add_argument("--force", action="store_true")
    p.set_defaults(fn=cmd_import)
    args = ap.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
