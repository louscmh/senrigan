# Senrigan: lookup panel & card review design (v1)

## Principles
- The frozen screenshot is never moved, scaled or redrawn. The only things drawn on it are the
  spotlight and the highlights (see Overlay).
- In landscape the panel docks on the side **away from the tapped word**: tap in the left half
  → panel on the right, tap in the right half → panel on the left, so it never covers the word.
  It stays on that side while it's open. Default width 330 px, user-adjustable later.
- In portrait the panel is a **sheet**, also on the side away from the tapped word (see
  Portrait). Found on the phone: a side panel in portrait covers the tapped word.
- Both can be overridden in Settings › Panel (see Panel position setting).
- The panel stays clear of the camera cutout and status bar (safe-drawing insets); the
  screenshot and the highlight still cover the whole display.
- Dark panel, rounded corners (~18 px), Noto Sans JP for Japanese, Inter for UI text.

## Palette (dark, slightly blue-tinted greys; as in the mockups)
- Panel background `#16171c` (slightly transparent on the overlay), surfaces `#20222a` / `#1d1e24`,
  buttons and chips `#2a2c35`, tags `#3b3d48`, borders `#2f313b`.
- Text `#ececf1`, secondary `#c7c9d3`, muted `#9a9caa`.
- Highlight on the frozen screen stays gold/fluorescent; mined state green `#8fe39b` on `#1e3427`;
  JPDB badge gold `#f0d48a` on `#3a3420`; links/progress `#8ab4ff`.
- Default landscape panel width 330 px.

## Dictionary order
- Default priority when both are installed: Jitendex first, then JMdict, whatever order they
  were imported in (implemented in `SqlDictionaryStore`: a new Jitendex is inserted above an
  installed JMdict). The user can reorder later in settings; re-imports keep their position.

## Overlay (frozen screen)
- **While OCR runs:** a soft diagonal shimmer sweeps across the frozen screen.
- **When OCR finishes:** the tappable line boxes flash briefly (gold outline, light fill,
  ~0.7 s), then the screen settles into a **spotlight**: the frozen screen is dimmed by 25%,
  and only the tappable lines stay undimmed. Ignored lines (no Japanese) and furigana stay
  dimmed. The dim amount is one tunable constant (`SPOTLIGHT_DIM` in `OverlayUi.kt`, 0.25;
  15% was too subtle on dark dialogue boxes). Phase 5: a user setting, Settings › Overlay ›
  Spotlight dim, a slider from about 0 to 50% (default 25%).
- **Finger down:** the character under the finger gets a white box, following the finger until
  it lifts; the tap counts where the finger is released.
- **Press and drag (v0.1.1):** press on a character and drag to another one of the same text
  (line wraps included): the span between them gets the white box, and releasing looks up
  exactly that span (deinflection still applies; no shorter or longer match is substituted). No
  entry for it: the no-match state with the span as the text. A press released on the character
  it started on is a tap; a drag that starts on empty space is a tap where it ends.
- **Taps:**
  - On a word: opens the panel, or switches it to the new word. Other words stay tappable while
    it's open.
  - On empty space: with the panel open, closes only the panel; with no panel, does nothing.
  - The panel's own ✕ closes only the panel.
- **Exit:** Back, or the round **exit control at the bubble's position and size**: the bubble's eye
  with a small ✕ badge, so it reads as "leave Senrigan" and differs from the panel's own ✕ (which
  only closes the panel). Drawn above everything. When the panel or sheet would cover it, it
  moves just outside the panel's inner edge (same height for a side panel, same x for a sheet).
  Tapping empty space never exits. The system bars can't be shown over the overlay (see
  docs/DEVELOPING.md › Overlay rules); phase 5 adds an optional setting, off by default, "Edge swipes close the
  overlay" (inward swipe from the left/right edge = Back, swipe up from the bottom = Home).
- The panel keeps its slight transparency (about 95% opaque).

## Lookup panel (landscape), top to bottom
1. **Header row:** the sentence on one line (left, fills the space) + close X (right).
   - Tapped word in **bold white**, the rest grey. No highlight block.
   - One line only. If it doesn't fit, show a **window around the tapped word** with `…`
     on the cut side(s). Never just cut off the end: the tapped word must always be visible,
     even when it's near the end of a long sentence (行こう in `synthetic-dialogue`; the first
     placeholder panel cut off the end and hid words like it).
     Tap the sentence to expand it.
   - Cards always get the full, untrimmed sentence.
   - **Alternatives row (v0.1.1),** right under the header, only when more than one match
     covers the tapped character: one chip per match, labelled with its term, in reading order
     (by start, then length), e.g. `シマ · 島田` for a tap on シマだ. The shown one is lit; tapping
     another switches the entry, the gold highlight, the bold part of the sentence and what gets
     mined. Scrolls sideways. A term is listed once, and of the cross-script matches (below)
     only the longest match of all.
   - **Which match is shown first:** the longest one covering the tapped character, looking
     back up to 4 characters, except that a match which only exists through kana conversion
     across a katakana/hiragana boundary (シマだ → しまだ → 島田, さっきダチ → 殺気立つ) ranks below
     every match that doesn't. Words written across the boundary that match as written (サボる)
     are unaffected.
2. **Term row (v0.1.2):** the headword (large) with its reading as furigana above it. Right side,
   bottom-aligned with the headword: two 44 px round buttons (quick add, +). The speaker is not
   here: it's a chip in the tag row (5), so long headwords (風が吹けば桶屋が儲かる) get the width.
   - **Headword:** the reading is split the way the cards split it (`Furigana.distribute`):
     centred over the whole word when it's all kanji (媽祖, 症状), only over the kanji of a mixed
     word (分かる → わ over 分), none for a kana word. Room for the furigana is reserved only when
     the word has some, so a kana word (ついさっき) sits right under the row above. A reading
     narrower than its base is spread across it, the free space shared equally around each kana,
     so half a gap at each end (できごと over 出来事; like CSS `ruby-align: space-around`); a single
     kana stays centred. A reading wider than its base stays centred and may reach a little into
     the panel's padding; wider still, it is squeezed. Example sentences follow the same rules. A headword too wide for the space left of the buttons is drawn smaller (34 sp
     down to 22 sp, e.g. 取り締まり役); past that it wraps onto a second line. The buttons never
     wrap or move.
   - **Spacing:** the sentence row, the alternatives row and the term row are 2 dp apart (the
     furigana or the headword's own line height is the gap); the sections below are 10 dp apart.
   - Left (stacked-cards-plus icon): **quick add** to Anki, no review.
   - Right (+): opens the **card review / edit page**.
   - **Mined state** (a note of the mining type with this term + reading exists anywhere in the
     collection; design/mining-note.md › Duplicate check):
     both buttons turn green-tinted. Quick add swaps its + for a check inside the card stack;
     review/edit keeps its + with a small green check badge. A small "In Anki · <deck>" line
     appears under the headword. Both buttons stay fully usable: adding again makes another card.
3. **Inflection trace** from the deinflector rule chain, Yomitan style (e.g. `« -おう (volitional)`).
4. **Badges:** dictionary name (Jitendex; the "dictionary" tag colour), common marker (the
   "popular" colour), JPDB frequency rank (gold, as before).
5. **Tag row:** the word-audio speaker chip, then the tags (5-dan, intransitive, kana, …) as
   coloured chips (`TagColors.kt`). A word without tags has just the speaker chip.
   - **Word audio:** a neutral grey chip the height of the tags, icon only, first in the row; the
     area that takes the tap is about 44 dp around it. Tap to play (tap again to stop).
     It pulses while the clip loads, turns blue while playing, and is crossed out and dimmed when
     the source has no clip; after a failed fetch (offline) the snackbar says so and the next tap
     retries. Clips are kept for the capture (gone when the overlay closes); the player is
     released after each clip. Autoplay on lookup is a phase 5 setting (off by default).
   - A tag from the dictionary's **tag bank** (JMdict's definition tags) is coloured by its
     category there, with Yomitan's category colours darkened so the light chip text keeps a
     contrast of at least 4.5:1 (`TagColorsTest`): part of speech `#565656`, expression `#8a5e1e`,
     archaism `#a33e3b`, name and frequency `#2f6e31`, popular `#0a5fa8`, frequent `#2a6f86`,
     dictionary `#7b4a99`, pronunciation dictionary `#6640be`.
   - A tag the dictionary **draws inside its definitions** (Jitendex's part of speech, "kana",
     "colloquial", field and dialect tags) uses the colours of the dictionary's own `styles.css`,
     as the card does (`TagStyles` in `:core` reads the `data-sc-content` rules). If its text
     colour can't be read on its background, white or black is used instead.
   - No category, an unknown one, or no rule in the stylesheet: neutral grey `#3b3d48`.
   - Tags on a single sense are small chips at the start of that sense's glosses.
6. **Senses:** numbered list, then Jitendex example sentences (word highlighted, translation below).
   Rendered from Yomitan structured content (HTML/WebView is fine).
7. **Lower-priority dictionaries collapsed:** e.g. "JMdict · 4 senses ›".
8. **Other matches** below (e.g. 行う おこなう), scroll to see them: other entries for the same
   span only (other readings, homographs). Shorter and longer spans are in the alternatives row.
- The panel scrolls vertically; content below the fold is expected.
- Gold highlight stays on the matched span in the game's own text on the frozen screen.

## Portrait: sheet on the side away from the tapped word
- Word in the top half of the screen → sheet slides up from the bottom.
- Word in the bottom half (the usual dialogue box) → sheet drops down from the top, below the
  status bar, so the dialogue stays visible.
- Sheet takes about half the screen height; a drag handle on the edge facing the screen
  pulls it taller. Same content and order as the landscape panel.
- The exit ✕ stays at the bubble's position and must stay clear of the sheet.

## Panel position setting (Settings › Panel)
- Landscape: Auto / Left / Right. Portrait: Auto / Top / Bottom.
- Auto = the side away from the tapped word (default). A fixed side may cover the word;
  that's the user's choice.
- Width of the landscape side panel: 280–420 dp in steps of 10, default 330 (still at most 60% of
  the screen). Text size: 85–130% in 5% steps, default 100%; it scales the panel's text (sp) on
  top of the phone's font size, not its icons or spacing. Both apply to the next panel that opens.

## Panel states
1. **After quick add:** snackbar at the panel bottom, "Added to <deck>" + Undo (~4 s; Undo
   deletes the note). Buttons switch to the mined state immediately.
2. **No dictionary match:** sentence row as usual, the text run from the tap shown greyed as
   the headword, "No match in your dictionaries", buttons Copy text / Mine anyway (opens the
   review page with an empty definition). For a hand-selected span, the span is the text.
3. **OCR found no text / failed:** centred card on the frozen screen with the reason, Retry and
   Exit. Same card for errors (e.g. no network and no offline model).
   **Black capture:** when the screenshot is black apart from the system bars (protected content,
   e.g. an Incognito tab), OCR is skipped and the card says "This screen can't be captured",
   with Exit only (`BlackScreen` in `:ocr`: at most 0.02% lit pixels, bars left out, so a dark
   scene with one short line of text still goes to OCR). A band of 3% of the shorter side along
   each edge is left out too: Samsung's Edge panel handle is drawn over protected content
   (real capture: `fixtures/protected-incognito`).
4. **Read with offline OCR:** small chip at the top, "Offline OCR · may be less accurate",
   fades after ~3 s. Only when Lens failed or was skipped.
5. **Dictionaries still importing:** results from finished dictionaries show normally, with a
   progress strip at the top naming the dictionary still importing.

## Card review / edit page (full screen)
- An **activity over the game**, not part of the overlay: the accessibility overlay is drawn above
  the keyboard, so text fields in it can't be typed into. The overlay hides (not closes) while the
  page is up and comes back on Add or Back; leaving the page any other way (Home, recents) closes
  the overlay and brings the bubble back. The page opens in the capture's rotation, so the
  overlay's rotation guard doesn't close it. AnkiDroid's permission prompt (first mining) works
  the same way: overlay hidden, system dialog, overlay back.
- Landscape: picture left, fields right. Portrait: one column, picture on top. The layout follows
  the screen's orientation, not the space left by the keyboard.
- Top bar: back, "Review card", **Add to Anki**; below it chips for the deck, the note type and,
  if mined, "In Anki · <deck>".
- Left column: screenshot preview with "Full screen" / "Crop to text" toggle; word audio row
  under it (play, the source's name, Remove; or "No audio on JapanesePod101", "Couldn't fetch
  the audio" with Retry, "No audio" with Add audio after Remove). Shown only if the note type
  has a word-audio field.
- Fields, editable, labelled with the note type's field name: Term, Reading, Sentence (the
  tapped word stays bold through edits; if it's edited away, no bold), Definition (pick the
  dictionary, shown as it goes on the card, without examples and references; or "Edit HTML"),
  Source (game title + date). Only roles mapped to a field are shown.
- Picture choices are cut from the screenshot when the page opens (full ≤ 1280 px, crop to the
  tapped text block), so the page doesn't depend on the overlay's screenshot.
- Fields come from the mining note type and its field mapping (design/mining-note.md).
