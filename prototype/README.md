# OCR prototype (phase 2)

Python prototype for the OCR → tap → lookup pipeline, run on saved game screenshots. It defines
the **`ocr.json`** format that the Android app will produce from both Lens and ML Kit, and the
tap-mapping rules the app's overlay will use.

## Setup

```sh
cd prototype
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt   # needs apt python3.12-venv
# Lookup backend: the Kotlin :cli plus a dictionary database (≈75 s import, ≈230 MB)
(cd .. && ./gradlew :cli:installDist)
../cli/build/install/senrigan-cli/bin/senrigan-cli import .cache/dicts.db \
    ~/dicts/JMdict_english_with_examples.zip ~/dicts/jitendex-yomitan.zip \
    ~/dicts/JPDB_v2.2_Frequency_Kana_2024-10-13.zip
```

`.venv/` and `.cache/` are gitignored. Without the CLI or database, everything works except
dictionary lookups (tests that need them are skipped).

## Commands

| Command | What |
|---|---|
| `.venv/bin/python make_synthetic.py` | Render `fixtures/synthetic-*/screenshot.png` (stand-ins until real captures exist) |
| `.venv/bin/python lens_capture.py [name…] [--force]` | Upload `fixtures/<name>/screenshot.png` to Google Lens, save `lens.json`. Skips fixtures that already have one unless `--force`. |
| `.venv/bin/python proto.py normalize [name…]` | `lens.json` → `ocr.json` (committed as golden output) |
| `.venv/bin/python proto.py tap <name> X Y` | Resolve one tap: character, sentence, best lookup match (JSON) |
| `.venv/bin/python proto.py review [name…]` | Render `review/<name>.png` with boxes and every tap in `fixtures/<name>/taps.json` |
| `.venv/bin/python proto.py import <name…> [--force]` | A capture saved on the phone ("Save fixture", see docs/DEVELOPING.md › Fixtures from the phone) → `lens.json` (same format as `lens_capture.py`) → `ocr.json`. Accepts fixture names or directory paths. |
| `.venv/bin/python -m pytest -p no:cacheprovider tests` | Offline tests (+ lookup tests when the DB exists) |

Lens client: [chrome-lens-py](https://github.com/bropines/chrome-lens-py) 4.0.0 (MIT), which
talks to the same unofficial protobuf endpoint as Chrome's Lens overlay. Screenshots passed to
`lens_capture.py` are uploaded to Google.

## Fixtures

`fixtures/<name>/`:

| File | Source | Committed |
|---|---|---|
| `screenshot.png` | game capture (or `make_synthetic.py`) | yes |
| `lens.json` | `lens_capture.py` or `proto.py import`: raw Lens response (see below) | yes, never overwritten without `--force` |
| `lens.pb` | phone capture: Lens's raw `LensOverlayServerResponse` bytes | no (`lens.json` holds the same data) |
| `meta.json` | phone capture: app version, time, foreground app, OCR engine, screen size/rotation | yes |
| `ocr.json` | `proto.py normalize` | yes (golden; tests compare against it) |
| `taps.json` | hand-written: `[{x, y, note, expect: {hit?, char?, sentence?, term?, matched?}}]` | yes |

`lens.json` = `{"capture": {client, captured_at, image_size: [w, h]}, "objects_response": …}` where
`objects_response` is Lens's `LensOverlayObjectsResponse` protobuf converted to JSON with the
original field names.

## What Lens returns

Observed on the synthetic fixtures (2026-11-27):

- **Detail level: paragraph → line → word.** No character boxes. Every level has
  `bounding_box {center_x, center_y, width, height, rotation_z, coordinate_type: NORMALIZED}`
  (0..1 of the image; `rotation_z` in radians). Japanese "words" are morpheme-like chunks:
  `行っ|ちゃっ|た|ん|だ|けど`, `食べ|させ|られ|なかっ|た`. Words carry `text_separator`
  (`""` inside Japanese text, `" "` after the last word of a line).
- **Vertical text:** paragraphs get `writing_direction: WRITING_DIRECTION_TOP_TO_BOTTOM`
  (horizontal paragraphs have no direction field). Vertical lines are tall unrotated boxes
  (`rotation_z ≈ 0`) with words ordered top to bottom.
- **Columns of different lengths become separate paragraphs**, so a sentence can continue in
  the next paragraph (handled by *runs*, below).
- **Furigana comes back as ordinary lines inside the paragraph, in reading order**, e.g. the
  ruby `がっこう` is line 0 and `ざんねん` sits between the two main lines. It must be filtered.
- Lens may normalize characters: the full-width `！` came back as ASCII `!` (undone in
  `ocr.json`, see *Punctuation* below).
- Speaker names in a different font size are their own paragraph.
- On real game screenshots (2026-11-27): the ellipsis `……` came back as `・・・・・・`, and UI icons
  were read as single letters (`B`, `M`, `It`, `Q`, even Arabic `احا`), often with a -90° rotation.

## `ocr.json` schema (version 2)

```jsonc
{
  "version": 2,
  "source": "lens",                       // or "mlkit"
  "image": {"width": 1280, "height": 720},  // pixels of the screenshot
  "blocks": [                             // Lens paragraphs / ML Kit text blocks, in reading order
    {
      "box": Box,
      "orientation": "horizontal",        // or "vertical" (top-to-bottom, columns right-to-left)
      "text": "昨日、学校に…",              // main lines (not furigana, not ignored) joined
      "lines": [
        {
          "text": "昨日、学校に行っちゃったんだけど、",   // == "".join(chars[].text)
          "box": Box,
          "orientation": "horizontal",
          "furigana": false,              // true: ruby text; never a tap target, not in text/sentences
          "ignored": false,               // true: no kana/kanji (icons, UI labels); same treatment
          "chars": [
            {"text": "昨", "box": Box, "estimated": true}   // false if the OCR engine gave char boxes
          ]
        }
      ]
    }
  ]
}
```

`Box = {"cx", "cy", "w", "h", "angle"}`: center and size in image pixels, `angle` in degrees
clockwise. `w` and `h` are measured in the box's own (unrotated) frame, so the reading axis of a
horizontal line is its `w`, of a vertical line its `h`. A line's *thickness* is `h` (horizontal)
or `w` (vertical).

Rules for producers:

- **Character boxes** (when the engine has none) are estimated by splitting each word box along
  the reading axis, weighted by character width (half-width = ½). Separators between words get
  the gap between the word boxes; a separator after the last word is dropped.
- **Furigana:** a line is furigana if it is kana-only, at most 0.6× the thickness of another line
  of the same orientation, overlaps it along the reading axis, and sits on its ruby side
  (above a horizontal line, right of a vertical one) with a gap under half that line's thickness.
  Any block counts, since Lens may put ruby in its own paragraph.
- **Punctuation:** half-width punctuation next to Japanese text is made full-width
  (`! ? ( ) : ; ~` and half-width katakana `｡｢｣､･`), so `うん!!` → `うん！！` while `Wi-Fi?` stays.
  "Next to" = the nearest non-punctuation character on either side, without a space between,
  is Japanese. The mapping is 1:1, so indexes don't shift.
- **Ellipsis:** Lens reads `……` as `・・・・・・`. Each run of three `・` becomes one `…` whose box is
  the union of the three dot boxes (leftover dots stay). This runs after character boxes are
  estimated, so it does change indexes.
- **Ignored lines:** a line with no kana or kanji (`B`, `M` and `احا` misread from icons, `SKIP`,
  `UID:…`) gets `ignored: true`. It stays in the file for debugging but is never a tap target,
  never part of a run or sentence, and never the base of furigana.
- Indexes are **code points** (one `chars[]` entry per code point). The Kotlin lookup uses UTF-16
  indexes; convert at the boundary (see `gameocr_proto/lookup.py`).

## Tap mapping, runs and sentences (`gameocr_proto/tap.py`)

- **Hit test:** the tap is measured against every non-furigana line box (in the box's rotated
  frame). Inside a box, or within **one line-thickness** of it, the nearest line wins and the
  character nearest along the reading axis is the hit. Further away than that from every line:
  **no hit** (the app dismisses the overlay).
- **Runs:** a block's non-furigana lines joined, extended into the next block when the text
  clearly continues: same orientation, the previous block doesn't end a sentence, similar line
  thickness (0.75–1.33×, which keeps speaker names out), adjacent (gap < 1.5 thicknesses), and
  aligned (next column starts at the same height / next line at the same x).
- **Sentence:** the run split after `。！？!?` (plus any closing `」』）…`); the sentence containing
  the tapped character.
- **Lookup:** on the run text, so words wrapped across lines or columns match. Starts from the
  tapped character and up to 4 characters before it are all tried; matches that don't cover the
  tapped character are dropped, and the longest wins (ties: the better frequency rank of the top
  entry, then the start nearest the tap). Tapping ウ in ユウキ finds 勇気, not ウキ. The match
  maps back to characters (possibly on several lines) for highlighting.
