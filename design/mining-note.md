# Mining note: roles and field mapping

Senrigan fills a note type the user chooses (Settings, "mining note type"). The code knows
**roles**, not note types: a **field mapping** says which field of the chosen note type gets which
role. By default it's Senrigan's own note type (below), created on first setup. Other note types
can be picked; their roles are auto-detected from field names (`NoteMapping.detect`), never from
the note type's name, and can be changed per role.

Several note types can be **configured**: the active one gets new cards, and all of them count for
the duplicate check. A mapping saved before the Senrigan type existed stays configured, so words
mined with it show as mined.

## Roles and values

| Role | Value | Format |
|---|---|---|
| Term | the dictionary form of the matched entry (戦う, not 戦って) | plain text, HTML-escaped |
| Reading | its kana reading | plain text |
| Word furigana | the term with its reading in Anki's bracket format, split by Yomitan's furigana distribution (`Furigana` in `:core`): 誰[だれ]も, 引[ひ]き 出[だ]し; a kanji compound keeps one reading (野球[やきゅう]) | `{{furigana:…}}` input |
| Definition | the first dictionary that has the word (Jitendex by default; the next one if the first has nothing; the review page can pick another), as Yomitan's `{glossary}` writes it | HTML (`DefinitionHtml`, below) |
| Sentence | the full OCR sentence, never trimmed, with the matched (inflected) text in `<b>` | escaped text + `<b>` |
| Picture | the screenshot: full screen (default), cropped to the tapped text block, or none; long edge ≤ 960 px, WebP quality 80 | `<img src="senrigan_<yyyyMMdd-HHmmss>.webp" style="max-width: min(100%, 32em); height: auto;">` |
| Word audio | the word's clip from JapanesePod101 (term + reading, as Yomitan asks; its "not available" stand-in is recognised by hash and counts as no audio). Quick add waits up to 3 s for it, else adds the card without and says so in the snackbar; the review page can play, remove or re-fetch it | `[sound:senrigan_<hash>_<n>.mp3]` |
| Sentence audio | always empty (out of scope) | |
| Source | the game's name (launcher label of the foreground app) and the capture date | `Game · 2026-12-02`, or just the date |

### Definition HTML

Ported from Yomitan (GPL-3.0; the files say where from), so cards match cards mined with Yomitan:

- `StructuredContentHtml`: the dictionary's structured content as Yomitan's Anki export writes
  it. Its classes become inline styles (only tables and links have any), only `data-sc-*`
  attributes stay, Japanese text gets `lang="ja"`, internal links point to `#`. Images are left
  out (Senrigan doesn't import dictionary media).
- `DefinitionHtml`: the `glossary` field template:
  - `<div class="yomitan-glossary"><ol>`, then one `<li data-dictionary="…">` per term-bank row
  - each row starts with `<i>(tags, Dictionary title)</i>`, its tags ordered by the tag bank, then name
  - then the dictionary's styles.css (stored at import), scoped to
    `.yomitan-glossary [data-dictionary="…"]` like Yomitan's `addScopeToCss` (`CssScope`)
  - the class name and `data-dictionary` are kept as Yomitan writes them, because dictionary
    styles and existing note types select on them
- Differences from Yomitan: one dictionary per field, not all of them; the scoped styles
  appear once, not after every row; and they are written on one line.
- **No line breaks in a field.** AnkiDroid shows a field's line breaks as `<br>`, also inside
  `<style>`, where they break every rule. Cards from v0.1.0 had the styles on several lines, so
  no dictionary style applied (Jitendex's tags ran together, no example boxes). Since v0.1.1 the
  styles are on one line, and the Senrigan note type (v7) repairs the older cards when they are
  shown: a one-line script on the back takes the `<br>` out of the style element. Cards mined
  into another note type before v0.1.1 keep the problem; mine them again or add that script.
- `senrigan-cli card <db> <term> [reading]` prints a word's fields, to compare with Yomitan cards.

Tags on every note: `senrigan` and `senrigan::<game_slug>`. Media file names are ASCII only.
AnkiDroid's media API appends its own number to the name it's given (`senrigan_4397422fc9fb_<n>.mp3`,
`senrigan_20261202-094509_<n>.webp`); the field uses the name it returns.

## Duplicate check ("mined" state)

A note with the same Term and Reading, in the scope set in Settings › Anki › Already mined check:

- **Note types** (default): a note of any checked note type (Senrigan plus the configured ones;
  the screen adds and removes them), in any deck. The searches are joined with OR
  (`NoteMapping.duplicateSearch`).
- **This deck:** the same, only in the target deck (`"deck:…"`, subdecks included).
- **Whole collection:** any note type whose fields have a term (by field names,
  `NoteMapping.collectionMappings`), each searched by its own term and reading fields.

The panel names the deck the note is in. Adding again still makes another note. Checked on the
phone with the debug broadcast `ANKI_MINED --es term … --es reading …` (logs each scope's search
and result).

## Target deck

A setting on the home screen (AnkiDroid card › Target deck), from the collection's decks. Default
`senrigan-test`; the deck is created if it doesn't exist. Debug tools and test mining always use
`senrigan-test` (docs/DEVELOPING.md › Debug builds).

## Senrigan note type

`SenriganNoteType` in `:core`, created in AnkiDroid through its provider on first setup and made
the active mining note type.

- **Fields:** Word, Reading, WordFurigana, Definition, Sentence, Picture, WordAudio,
  SentenceAudio, Source.
- **One card, "Recognition":**
  - front: the word and the sentence (the tapped word in the accent colour)
  - back: the word with `{{furigana:WordFurigana}}` (in place of a separate reading line), the
    sentence, the word audio, a rule, then the picture, the definition and the source
- **CSS:** written for Senrigan:
  - layout: centred, a large bold term (1.6em of an 18px base), the sentence a step smaller
    (1.05em) with the target word in gold, a thin full-width divider on the back
  - word audio: a round play button (Anki's replay button, recoloured)
  - picture (v9): rounded, 150 px tall (aspect ratio kept) and full size while hovered
    (`height: auto; max-height: 45vh`), which a tap does in AnkiDroid; an instant switch, CSS
    only. `!important`, because the mined `<img>` has an inline size. Never wider than 90% / 28em
  - definition: left-aligned, 0.78em (about 14px), in a column up to 40em
  - source: small and muted at the bottom
  - night mode: Senrigan's palette (design/panel.md), with a matching light mode. The card's
    background is set with `!important`, because AnkiDroid sets its own night background.
  - dictionary styles: the definition column sets `--text-color`, `--background-color` and
    `--font-size-no-units`, so Yomitan dictionaries' styles (tags, example boxes) follow the card
  - sizes are px on `.card` and em below it, so the reviewer's zoom scales everything
  - the term's line is tall enough to hold the back's furigana above the glyphs, so the term
    doesn't move when the card flips
- **No `id="answer"` on the back (v8).** Anki and AnkiDroid scroll to the element with that id
  when the answer is shown; on a back taller than the screen that pushed the word and sentence
  off the top. The divider is `<hr class="sr-divider">`, so the back opens at the top.
- **Updates:** the CSS starts with a `senrigan-notetype v<N>` marker. A newer Senrigan updates the
  templates and CSS in place, but only while the marker is there; a user who edits the note type
  removes the line to keep their own version.

## Furigana alignment on cards
Readings narrower than their kanji are spread across them on cards too, without anything in the
note type: `ruby-align: space-around` is the CSS default and the phone's WebView applies it
(checked 2026-12-09 on Chromium 158; supported since Chromium 128). On an older WebView readings
are centred instead.
