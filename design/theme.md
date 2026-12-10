# Senrigan app theme: "Lantern" (app screens)

Applies to the app's own screens: home, settings sub-screens, dictionaries, Anki, onboarding, about.
**Not** to the overlay panel, which keeps its neutral dark grey (it sits on top of games).

## Palette (desaturated slate + icon accents)
| Token | Value | Use |
|---|---|---|
| bg | `#191e2a` | screen background |
| banner | `#252c3d` | header banner base |
| wave-line | `#353d52` | seigaiha strokes |
| card-top / card-bottom | `#282c3a` → `#20242f` | card gradient |
| divider | `#2f3546` (lists) / `#3b4255` (recently mined rows) | |
| control | `#323a4f` | toggle tracks, chips |
| text | `#f3efe6` | primary |
| text-2 | `#b4b9c6` | secondary |
| text-3 | `#8a90a0` | muted, values |
| live | `#6ee0a0` (dot gradient `#8ff0b8`→`#45c987`) | "Watching" / service on |
| gold | `#e9c063` | "new": update badges, today's bar |
| vermilion | `#e2614a` | mining, primary buttons |

Status colours: green = on/live, gold = new/attention, vermilion = mining/action. Never gold for "on".

## Tile colours (meaning, not decoration)
| Tile | Colour | Meaning |
|---|---|---|
| Dictionaries | jade teal `#4fb3a1` | reading / knowledge |
| Anki | vermilion `#e2614a` | mining |
| Bubble | violet `#a08ad8` | capture / the eye |
| Panel | sky `#6aa6e0` | display / layout |
Each tile's icon is drawn in its colour.

## Surfaces
- **Cards and tiles:** `linear-gradient(155–180deg, card-top, card-bottom)`, 1 px border `rgba(255,255,255,.06)`,
  inner top highlight `inset 0 1px 0 rgba(255,255,255,.05)`, soft shadow `0 6px 18px rgba(0,0,0,.18)`, radius 20.
- **Tiles** add a corner glow: `radial-gradient(120% 90% at 0% 0%, <tile colour> @ 24%, transparent 62%)`.
- **Recently mined** card: vermilion glow from the right edge, `linear-gradient(270deg, vermilion @ 11% → 3.5% at 45% → 0 at 75%)`.
- **Status card:** glassy over the banner, `linear-gradient(160deg, rgba(40,46,62,.82), rgba(20,24,34,.86))`,
  faint green glow bottom-right, border `rgba(255,255,255,.08)`, radius 22.
- **Bars:** gradients (today gold, other days slate `#59617a`→`#3c4356`).

## Home layout (top to bottom)
1. Banner with seigaiha (tile 40×20, concentric circles r 20/13.5/7), fading to the banner colour at the top.
   - Title row, 14 dp below the status bar: the icon's eye alone (`drawable/eye.xml`, shared with the
     welcome illustration; ~32 dp wide), "Senrigan" (16 sp semibold) over 千理眼 (9 sp, Text3,
     letter-spaced), left-aligned; at the right a 34 dp round glass button (fill rgba(20,24,34,0.55),
     1 dp border rgba(255,255,255,0.08)) with an info icon that opens Setup & about.
   - Update row, only when GitHub has a newer release (`AppUpdateCheck`): a gold pill 12 dp below
     the title row (Gold at 16% fill, 35% border, 14 dp corners, min 44 dp tall): gold dot,
     "Update available · v1.0.1" (14 sp semibold, Gold), gold chevron. Opens the release page in
     the browser. Folds in and out like the status card's attention rows.
   - Status card 12 dp below the title row (or the update row), 20 dp above the banner's bottom edge.
   - Top half: live dot with pulse ring, "Watching", "Bubble on · online OCR", chevron (opens accessibility).
   - Bottom half: today's count (large), "mined today · N this week", 7-day bars.
2. 2×2 tiles: Dictionaries (update badge), Anki (deck), Bubble (size · apps), Panel (position · width · dim).
3. "Recently mined" with a vermilion pickaxe icon and "See all": term, reading, meaning, source app.
4. Small list: Autoplay word audio (Setup & about is the title row's info button).

Recently mined and the counts need a small local log of mined notes (term, reading, gloss, source, time).

## Motion
- Seigaiha scrolls horizontally, one tile width (40 px) per 7 s, linear, seamless loop. Banner/welcome background only.
- Live dot: pulse ring scaling 1 → 2.6, fading out, every 2 s.
- Onboarding: the last step has one button, "Open settings" (to home); its text says to leave and
  tap the bubble in any game or app.
- Onboarding: title/body/buttons rise in (≈0.5 s, staggered ~0.12 s); steps slide horizontally
  with the screens' curve and duration (they share one background, so both move the full width).
- Between screens (from home and between settings screens): 300 ms, emphasized easing
  (cubic 0.2, 0, 0, 1). The new screen slides in from the right over the old one, which shifts a
  fifth of the width left and fades; Back reverses it (the old screen slides off to the right).
- Predictive back: the back gesture drives that same transition, so the screen behind shows while
  the finger moves, and it follows the finger linearly. Let go early and it slides back.
- Sliders: slim, a 4 dp track (vermilion up to the value) and an 18 dp thumb.
- Everything stops when the system "remove animations / reduce motion" setting is on; screens
  switch instantly.
- No blinking eye.

## No pop-in
- A screen opens with its data already there. The counts, the mining log, the dictionary list and
  its size, the download jobs and what was last read from AnkiDroid are kept for the process
  (`AppData`), and screens start from the last known values. On a cold start, the first frame
  waits (at most 600 ms) until the home screen's data and the UI font (a downloadable font) are
  loaded.
- Exception: the installed-apps list ("Show bubble in" › Selected apps) is read when that screen
  opens. Its icons aren't kept, because the service shares the process and its memory budget. The
  list fades in over a "Loading apps…" row.
- When a value changes while a screen is open (a mined count, download progress, a tile's
  value), the text cross-fades (`FadeText`), bars and progress glide, and rows that appear or go
  (attention rows, a running download) fold open or closed.
- Check after changes: open each screen from home on the phone, capture just after the slide and
  1.5 s later; nothing below the status bar may differ. Same for a cold start (first frame
  against 1.5 s later).

## Copy
Keep text only if it helps the user decide something or fix a problem. Values next to rows, no explanation lines.

## Mining log
The home screen's counts, the week's bars, "Recently mined" and the Mined list ("See all") come from
a small local log (`data/MiningLog.kt`, its own SQLite file `mining-log.db`): term, reading, a short
gloss, the source app and the time, written on every successful add (quick add, the review page,
"Mine anyway") and removed on Undo.

**It reflects Senrigan's own adds and undos, not later changes in Anki.** A note edited, moved or
deleted in AnkiDroid stays in the log as it was added; notes added in AnkiDroid or another app never
appear. It starts empty (v0.2.0): nothing is read back from AnkiDroid.

The log is a database: schema changes are migrations (`MiningLog.MIGRATIONS`), never resets, with
the old DDL frozen in `app/src/test/resources/schema/mining-log-v<N>.sql` (as for the dictionaries).

## In the code
- Tokens and surfaces: `settings/ui/LanternTheme.kt` (`Lantern`, `lanternCard`, `Seigaiha`,
  `LiveDot`, `SettingsTheme`); the kit (`SettingsKit.kt`) draws from it.
- Home: `HomeScreen.kt` (`HomeState` → `HomeContent`, so screenshot tests pass their own state).
  Rows that left the old home screen: Show bubble in and the Quick Settings tile → Bubble;
  Background dim → Panel; battery, online OCR timeout, setup again, About → "Setup & about".
- Problems to fix show in the status card only while they're true (battery optimised, AnkiDroid
  not installed), each with its fix.
- "Remove animations" (animator duration scale 0) is read once per screen (`LocalReduceMotion`):
  the seigaiha, the live dot's pulse, the steps' slide and the rise-in all stand still.
- Motion: `Motion.kt` (curve, durations, `screens`/`steps` transitions, `FadeText`, `animateRows`);
  navigation and predictive back: `SettingsNav.kt`; last known values: `AppData.kt`.
- Screenshot tests: `SettingsScreenshotTest` (home states, Mined, Setup & about, Bubble, Anki,
  Dictionaries, onboarding welcome, screen access and the last step); `SettingsNavTest` (the back
  gesture's preview, cancel and finish, played through the back dispatcher).
