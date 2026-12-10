# Developing Senrigan

Senrigan (千理眼) is an Android app for reading Japanese in games: capture the screen, tap a word
where it appears, read the dictionary entry, mine a card to AnkiDroid. The name is a pun on 千里眼
(*senrigan*, "clairvoyance"), with 理 ("reason, understanding") in place of 里; keep the 理 spelling.

This document is for people working on the code: how it is built, tested and measured, and the
rules the code follows. Design specs live in [`design/`](../design), the lookup engine has its own
notes in [`core/README.md`](../core/README.md), the OCR prototype in
[`prototype/README.md`](../prototype/README.md).

## Modules

- `app/`: the Android app (Kotlin, Jetpack Compose): accessibility service, overlay, panel, mining,
  settings screens.
- `core/`: the lookup engine, pure Kotlin with no Android dependencies, so it is tested on the JVM:
  Yomitan dictionary import into SQLite, deinflection, longest-match lookup and ranking, glossary
  parsing, card HTML, word audio sources.
- `ocr/`: pure Kotlin: the `ocr.json` model, the Lens client and normalizer, ML Kit normalizer, tap
  mapping, runs, sentences and look-back lookup. **This code is the source of truth** for OCR
  normalization and tap logic.
- `cli/`: a desktop tool over `:core` (`senrigan-cli import|list|lookup`), and the home of
  `JdbcSqlDriver`. Never shipped in the app.
- `prototype/`: the Python prototype that defined `ocr.json` and the tap rules. Frozen as tooling
  (Lens capture, review renders, fixture import); change logic in Kotlin first.
- `tools/`: memcheck, icon renderer, rule and schema exporters, audio fixture download.

Package and IDs: Kotlin packages `io.github.louscmh.senrigan.*`; application ID
`io.github.louscmh.senrigan` (debug builds `….debug`, the release check build `….check`). Display
name "Senrigan", 千理眼 on Japanese phones (`values-ja/strings.xml`).

## How it works

1. The app idles as an AccessibilityService: no work and no CPU use until triggered. The only idle
   work is one callback per app switch, which stores the foreground package.
2. Trigger: a floating bubble (size, opacity, per-app visibility, tap and long-press actions;
   never over Senrigan's own settings screens) or the Quick Settings tile.
3. The bubble hides, a screenshot is taken (`AccessibilityService.takeScreenshot`, API 30+) and the
   screen is frozen.
4. OCR: Google Lens first; ML Kit Japanese (offline, Play Services) when Lens errors, takes longer
   than 4 s, or the phone is offline (then Lens is skipped). Furigana is filtered (boxes much
   smaller than the line they sit on).
5. A full-screen `TYPE_ACCESSIBILITY_OVERLAY` with invisible tap targets over each OCR line; a
   loading shimmer while OCR runs. When OCR finishes, the tappable lines flash, then stay lit in
   a spotlight (the rest dimmed, 25% by default).
6. A tap maps its x-position to a character in the line; a Yomitan-style longest-match scan with
   deinflection looks back up to 4 characters. Matches that only exist through kana conversion
   across a katakana/hiragana boundary (シマだ → 島田) rank last. Press and drag looks up exactly
   that span.
7. The lookup panel: the word with its reading as furigana, tags coloured by category, definitions
   per dictionary (in the user's order), and a row of the other matches under the tap. Docked on
   the side away from the tapped word in landscape, a top or bottom sheet in portrait
   ([`design/panel.md`](../design/panel.md)).
8. Mining: one tap sends a note to AnkiDroid (its content provider) in the user's mining note type
   ([`design/mining-note.md`](../design/mining-note.md)): word, reading, definition, sentence,
   screenshot, word audio (JapanesePod101). The review page lets the fields be edited first.
9. Tapping empty space closes the panel; Back, or the ✕ that replaces the bubble while the overlay
   is open, returns to the game.

Out of scope: sentence or game audio recording; desktop or iOS versions.

### What goes over the network

- A capture's screenshot to Google Lens (unless the phone is offline).
- The ML Kit Japanese model, downloaded by Play Services when the app opens.
- Dictionary downloads and their update checks (the Dictionaries screen, at most once a day).
- Word audio from JapanesePod101, when a word's audio is played or added to a card.
- The app update check (`AppUpdateCheck`): GitHub's list of releases
  (`api.github.com/repos/louscmh/senrigan/releases`, no account), at most once a day when the
  app opens, never from the service. Drafts are skipped; the highest version by semantic
  versioning order wins (`AppVersion`: 1.0.0-beta < 1.0.0-beta.2 < 1.0.0). A pre-release (a
  version with a suffix) is offered only when the installed version is one too: 1.0.0 isn't
  offered 1.1.0-beta, 1.0.0-beta.2 is offered 1.0.0-beta.3 or 1.0.0. If it's newer than the
  installed version, a banner on the home screen opens its release page; nothing is downloaded or installed. Offline or on an error nothing is shown and the next
  start asks again. Turned off with Setup & about › Check for updates.

## Build and install

Toolchain: JDK 17, the Android SDK (compileSdk 37.1: `platforms/android-37.1`,
`build-tools/37.0.0`), Gradle through the wrapper. Versions live in `gradle/libs.versions.toml`
(AGP 9, Kotlin built into AGP: only the Compose compiler plugin is applied). `local.properties`
(gitignored) holds `sdk.dir`, or set `ANDROID_HOME`. minSdk is 30, which
`AccessibilityService.takeScreenshot` needs.

Set `LANG=C.UTF-8` (or another UTF-8 locale) before running Gradle: test names and reports
contain Japanese, and Gradle can't read report files named after them otherwise. Gradle's console
prints Japanese as `?` without it; the UTF-8 XML reports in `<module>/build/test-results/` are
always readable.

```
./gradlew test                    # :core, :ocr, :cli and app unit tests (JVM)
./gradlew installDebug            # io.github.louscmh.senrigan.debug (debug tools on)
./gradlew installReleaseCheck     # release build (R8 on) signed with the debug key, as ….check
./gradlew assembleRelease         # the release APK, signed with the release key (below)
```

`releaseCheck` is the release build with its own application ID, so it installs next to the debug
app. Use it to check that R8 didn't break anything (R8 only runs in release builds) and for memory
measurements. Only one Senrigan accessibility service should be on at a time. Debug builds are
labelled "Senrigan (debug)" (`src/debug/res`).

On some phones with a secure folder or work profile, install with `adb install --user 0 <apk>`.

### Release signing

The release key is a keystore kept outside the repository (PKCS12, alias `senrigan`, RSA 4096).
Gradle reads its path, passwords and alias from `local.properties` (gitignored):

```
senrigan.signing.storeFile=/path/to/senrigan-release.jks
senrigan.signing.storePassword=…
senrigan.signing.keyAlias=senrigan
senrigan.signing.keyPassword=…
```

or from the environment variables `SENRIGAN_SIGNING_STORE_FILE`, `…_STORE_PASSWORD`,
`…_KEY_ALIAS`, `…_KEY_PASSWORD`. Without them `assembleRelease` builds an unsigned APK. The output
is `app/build/outputs/apk/release/app-release.apk`.

Android only installs an update signed with the same key, so the keystore and its password are
backed up together. Release certificate SHA-256:
`00:0B:A2:1A:E6:72:7D:F3:26:05:4B:D7:71:57:63:0F:C7:55:76:40:01:BE:D4:68:9B:6B:E2:75:8C:3A:A0:FB`.

A release: bump `versionCode` and `versionName` in `app/build.gradle.kts`, `assembleRelease`,
install over the previous version, tag `v<version>`.

## Tests

- `./gradlew test`: unit tests of every module. Lookup tests against the real dictionaries skip
  when the prototype's database (`prototype/.cache/dicts.db`, see `prototype/README.md`) is
  missing.
- `./gradlew :app:verifyRoborazziDebug`: screenshot tests of the panel, overlay states and the
  app's screens, rendered on the JVM by Robolectric (`PanelScreenshotTest`,
  `SettingsScreenshotTest`, `SettingsNavTest`; reference images in `app/src/test/screenshots/`,
  committed). After an intended change, `./gradlew :app:recordRoborazziDebug`, then look at the
  new images.
- `./gradlew :core:integrationTest` with `SENRIGAN_JMDICT`, `SENRIGAN_JITENDEX` and `SENRIGAN_FREQ`
  pointing at real dictionary zips: import time, database size, lookup latency
  ([`core/README.md`](../core/README.md)).
- Word audio: `./gradlew :core:test` runs the audio tests offline against saved replies (download
  them with `tools/audio-fixtures/fetch.sh`; they are JapanesePod101's recordings, so they stay
  out of git and the tests that need them skip); `SENRIGAN_AUDIO_LIVE=1 ./gradlew :core:test
  --tests '*WordAudioTest*'` also asks the live service.
- `SENRIGAN_LENS_LIVE=1 ./gradlew :ocr:test --tests '*LensClientLiveTest*'` uploads a synthetic
  fixture to Google Lens.
- The prototype: `cd prototype && .venv/bin/python -m pytest -p no:cacheprovider tests`.

## Fixtures

A fixture is a folder with `screenshot.png`, `lens.json` (Lens's reply, as saved), `ocr.json`
(normalized) and usually `taps.json` (tap cases with the expected character, sentence and match).
`:ocr` and the prototype run every fixture through the normalizer, the tap mapper and the lookup.

- `fixtures/`: synthetic screenshots rendered by `prototype/make_synthetic.py` (sentences written
  for them): landscape dialogue with furigana and a wrapped sentence, vertical text, katakana next
  to hiragana, a long line with a made-up title, black (protected) captures.
- `fixtures-private/`: captures from real games, used as extra regression data where they exist.
  Game art and dialogue aren't ours to publish, so this folder isn't part of the published source;
  tests that need one of them skip without it (`Fixtures.has` in `:ocr`, `fixture_dir` in the
  prototype). Lens's quirks found on those captures (an ellipsis read as half-width dots, icons
  read as rotated letters) are also tested on hand-built Lens replies (`lensLayout` in
  `ocr/src/test/.../TestDocs.kt`).

Every OCR or tap-mapping bug gets a fixture-based regression test: save a fixture, then add a
`taps.json` case for the bug.

### Fixtures from the phone

On debug builds the overlay has a **Save fixture** chip next to the debug label. It writes the
capture to the app's storage:

```
/sdcard/Android/data/io.github.louscmh.senrigan.debug/files/captures/capture-<yyyyMMdd-HHmmss>/
  screenshot.png   full-resolution screenshot
  lens.pb          Lens's raw reply (missing if ML Kit read the screen)
  meta.json        app version, time, foreground app package, OCR engine, screen size and rotation
```

To turn it into a fixture (logcat tag `SenriganDebug` prints the exact pull command):

```
adb pull /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/captures/<capture> fixtures-private/<name>
cd prototype && .venv/bin/python proto.py import <name>      # lens.pb → lens.json → ocr.json
```

For an ML Kit capture there is no `lens.pb`: run `.venv/bin/python lens_capture.py <name>`
instead. Captures from games go in `fixtures-private/` (gitignored there: add them with
`git add -f`). Before committing, black out player IDs, usernames and other personal info in
`screenshot.png`, then re-run Lens (`lens_capture.py <name> --force`, then
`proto.py normalize <name>`), so `lens.json` and `ocr.json` don't contain them either. Then add a
`taps.json` case for the bug the fixture is for.

## Debug builds

Debug builds carry tools that release builds don't have (`app/src/debug/`; `src/release` has
empty stubs). They need the debug app's accessibility service on:

```
adb shell settings put secure enabled_accessibility_services \
    io.github.louscmh.senrigan.debug/io.github.louscmh.senrigan.service.SenriganService
```

`adb shell am force-stop`, reinstalling or uninstalling an app turn its accessibility service off;
re-enable it as above and check with `adb shell dumpsys accessibility`.

- **Debug trigger:** opens the overlay on a saved fixture instead of a live screenshot. Copy the
  fixture to the phone first (create the folder with `run-as`: the app can't read a folder that
  `adb push` creates, because it belongs to the shell user), then fire it:

  ```
  adb shell run-as io.github.louscmh.senrigan.debug mkdir -p /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/fixtures/<name>
  adb push fixtures/<name>/. /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/fixtures/<name>/
  adb shell am broadcast -a io.github.louscmh.senrigan.debug.DEBUG_OVERLAY --es fixture <name> \
      [--ei tap_x <px> --ei tap_y <px>]
  ```

  The receiver is registered by the running service; with the service unbound the broadcast logs
  a warning and does nothing.
- **OCR engine:** debug builds have an engine setting on the home screen (Auto / Lens only / ML
  Kit only) to test the ML Kit path without going offline. The ML Kit model download is requested
  when the app opens, not at the first offline capture.
- **State dump:** `adb shell am broadcast -a io.github.louscmh.senrigan.debug.DUMP_STATE` logs
  overlay, capturing, bubble visibility, guards and rotation (tag `SenriganDebug`). A closed
  overlay with the bubble not visible logs `INVARIANT` (tag `Senrigan`).
- **Mining:** test cards go to a dedicated AnkiDroid deck, `senrigan-test` (the default target
  deck). `adb shell am broadcast -a io.github.louscmh.senrigan.debug.ANKI_TEST_NOTES` logs the
  notes in that deck tagged `senrigan` (fields cut to 160 characters); `--es dump_id <id>` writes
  one note's full fields to `files/notes/<id>.txt` in the debug app's external files folder;
  `--es delete_ids <id,id>` deletes the given test notes; `--ez decks true` also logs every deck's
  name.
- **Settings:** all of them are one file, `shared_prefs/settings.xml`
  (`adb shell run-as io.github.louscmh.senrigan.debug cat shared_prefs/settings.xml`). To reset one
  to its default, force-stop the app, delete its line with `run-as … sed`, then re-enable the
  service.
- **Quick Settings tile:** `adb shell cmd statusbar add-tile|click-tile|remove-tile
  io.github.louscmh.senrigan.debug/io.github.louscmh.senrigan.service.CaptureTileService`.
- Don't run `adb shell uiautomator dump` while the overlay is open: uiautomator attaches its own
  accessibility automation and the overlay closes. Take coordinates from screenshots instead.
- Rotate for tests with `adb shell cmd window user-rotation lock <0-3>` (the `user_rotation`
  setting doesn't rotate while the focused overlay is up).

### Overlay review loop

After a change to the overlay or the panel:

1. `./gradlew installDebug`
2. Fire the debug trigger with the relevant fixtures (landscape and portrait, short and long
   dialogue, vertical text, furigana).
3. `adb exec-out screencap -p > review/<name>.png` (`review/` is gitignored) and check the image;
   `scrcpy` mirrors the phone live.
4. Run the Roborazzi tests and re-record where the change was intended.

## Overlay rules

- **The overlay must always be escapable** (`overlay/OverlayRules.kt`, tested in
  `OverlayRulesTest`): it closes (freeing the screenshot) when the screen turns off or the display
  rotates (180° included); the exit control is always on screen; the bubble always comes back
  when it closes. Screen off is caught by `View.onScreenStateChanged` on the overlay and bubble
  views (`ACTION_SCREEN_OFF` and display listeners weren't delivered reliably on Android 17);
  rotation by the overlay window's insets and configuration callbacks.
- **Window type: `TYPE_ACCESSIBILITY_OVERLAY`.** `TYPE_APPLICATION_OVERLAY` was tried to make the
  system bars appear over the overlay, and didn't help: system bar visibility is controlled by
  the focused app window, which overlays of either type can't take over, so a game's "bars hidden"
  stays in force. With the application overlay the peek swipe no longer revealed the bars and a
  single back swipe stopped closing it, and it would add the "Display over other apps" permission.
  The accessibility overlay isn't told when transient bars appear (its insets stay 0). Current
  behaviour: with gesture navigation, the second back swipe closes the overlay (the first reveals
  hidden bars); with 3-button navigation the buttons are covered; the exit control (eye with ✕)
  is always there.
- **No text input in the overlay.** The keyboard is drawn below accessibility overlays, so
  anything typed goes in an activity (`ReviewActivity`): the overlay hides with
  `OverlayWindow.setHidden`, comes back when the activity closes, and closes if the user left some
  other way (Home), so the overlay and bubble never stay hidden.
- Screenshot bitmaps are released when the overlay closes.

## How the app decides the service is on

`SenriganService.isOn`: the service's own live signal (`connected`, set in `onServiceConnected`,
cleared in `onUnbind`/`onDestroy`; the home screen and setup follow it), or
`enabled_accessibility_services` naming it, compared as components
(`ComponentName.unflattenFromString`), so `pkg/.service.SenriganService` and the full
`pkg/io.github…SenriganService` both count (`ServiceEnabledTest`). Only the release package can
appear in the short form (its class name starts with the package name). Some phones write the
short form when the accessibility shortcut is assigned.

`adb shell dumpsys accessibility` lists every change to the enabled services with its cause under
"A11y Service CallStack History" (`performAccessibilityShortcutTargetService` = the shortcut).

## Performance budgets

- APK < 15 MB.
- Zero CPU when idle; the only idle work is one callback per app switch. (Exception, only while
  the user turns it on: the volume-key shortcut makes the service receive every key event.)
- Memory, as total PSS of the service process on the release build:
  - **< 50 MB before the first capture**
  - **< ~110 MB after use** (overlay closed, idle) with Lens
  - **~160 MB after an offline (ML Kit) capture**, until the process restarts: ML Kit's module and
    native heap stay in the process even after its client is closed (see v0.1.2 below)
  - **it levels off:** more captures must not keep adding memory

Captures leave GPU driver memory (`GL mtrack`, about 33–65 MB) that an accessibility service (a
foreground process) never gets to trim, and no public API releases it; hence the "after use"
budget.

### memcheck

`tools/memcheck/memcheck.py` checks all three on the phone, against the `releaseCheck` build
(`./gradlew installReleaseCheck`, dictionaries imported, a screen with Japanese text open):

```
python3 tools/memcheck/memcheck.py --tap X Y --empty X Y
```

`--tap` is a word, `--empty` a point with no text. It restarts the service fresh, does 10 captures
(each word tap checked from the screen: the panel must open; each capture closed with the
overlay's ✕, never Back) and checks all three budgets (exit code 0 = pass). Before every input it
checks the focused window, so input only goes to the app that was in front at the start or to the
overlay. The level-off check can fail on a one-off GPU spike at the last capture: run it again
before looking further. Run it after changes to the overlay, capture or OCR path. For the offline
budget add `--engine MLKIT --idle 100` (releaseCheck reads the engine from the global setting
`senrigan_check_ocr_engine`; release builds don't). CPU and battery: Perfetto traces.

## Measured on the phone

Galaxy S23 Ultra (1080×2316, Android 17), 2026-12-01.

| | debug | release (`releaseCheck`) |
|---|---|---|
| APK size | 40.8 MB | 3.1 MB (budget 15 MB) |
| Import JMdict (528,500 terms) | 91 s | 70 s |
| Import Jitendex (437,367 terms) | 122 s | 72 s |
| Import JPDB frequency (338,814 entries) | 12 s | 6 s |
| Database, all three | 237 MB | 237 MB |

Memory of the service process (release build, `dumpsys meminfo`, PSS; budget: idle < 50 MB):

| State | Java heap | Native | Graphics | Total PSS |
|---|---|---|---|---|
| Fresh, before any capture | 2 MB | 4 MB | 3 MB | **19 MB** |
| After 1 capture (overlay closed) | 16 MB | 18 MB | 42 MB | 94 MB |
| After 10 captures | 28 MB | 25 MB | 65 MB | 137 MB |
| 10 captures, 40 s idle (after GC) | 4 MB | 15 MB | 65 MB | **103 MB** |

The Java heap goes back down. Graphics stays: it's GPU driver memory (`GL mtrack`). It appears as
soon as the process uses the GPU, either to draw the overlay or to copy the screenshot out of its
GPU buffer. Android frees this memory when an app goes to the background, but an accessibility
service never does:
- `am send-trim-memory` is refused ("foreground process").
- The hidden `WindowManagerGlobal.trimMemory` is blocked for targetSdk 37.

Two experiments narrowed it down:
- Without drawing the screenshot, Graphics was still 36 MB after one capture.
- With the overlay rendered in software, it was 33 MB; the rest comes from the screenshot copy.

Decision (2026-12-01): the budget is < 50 MB before the first capture and < ~110 MB after use,
and memory must level off as captures add up. Updated 2026-12-09: after an offline (ML Kit)
capture, idle may reach about 160 MB until the process restarts; Lens-only use stays under
110 MB (see v0.1.2 below for why). First memcheck run, release build with all three
dictionaries, 10 live Lens captures of a Japanese web page, each with a word tapped:

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.3    3.8    2.7   19.0
after capture 1          17.2   18.2   40.8  104.0
after capture 5          15.2   18.5   52.2  114.0
after capture 10         15.3   18.7   54.6  116.8
idle 45 s                 4.2   14.1   54.6   98.4

PASS  before first capture 19.0 MB < 50 MB
PASS  after use (idle) 98.4 MB < 110 MB
PASS  levels off: non-Java PSS grew +2.6 MB from capture 5 to 10 (≤ 8 MB)
```

Right after a capture the total is ~115 MB until the Java heap is collected; the budget applies
once idle.

### v0.1.0, 2026-12-03

The signed release build (`io.github.louscmh.senrigan`, not `releaseCheck`), installed fresh and
set up through onboarding: all three dictionaries imported on the phone, AnkiDroid connected.
APK 4.0 MB (3.1 MB on 2026-12-01; since then mining, word audio, the settings screens, onboarding
and the launcher icon). `memcheck.py --package io.github.louscmh.senrigan --tap 430 1113`, 10
live Lens captures of a Japanese Wikipedia page, a word tapped each time:

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.5    3.8    2.7   16.7
after capture 1          13.0   19.0   45.2  100.4
after capture 5          10.9   22.1   63.9  120.8
after capture 10         10.9   21.3   57.1  113.6
idle 45 s                 4.7   16.6   57.1  102.6

PASS  before first capture 16.7 MB < 50 MB
PASS  after use (idle) 102.6 MB < 110 MB
PASS  levels off: non-Java PSS grew -7.3 MB from capture 5 to 10 (≤ 8 MB)
```

Idle after use is 4 MB higher than on 2026-12-01 (native +2.5 MB, Graphics +2.5 MB), with 7 MB
left under the budget.

### v0.1.1, 2026-12-09

The signed release build, installed over v0.1.0. APK 4.2 MB. Same check
(`--package io.github.louscmh.senrigan --tap 280 1255`, the same Wikipedia page in Chrome):

```
                         java native    gfx  total  (MB, PSS)
before first capture      1.5    3.9    3.2   16.9
after capture 1          10.2   11.6   32.3   65.0
after capture 5          10.8   20.6   58.4  102.5
after capture 10         10.9   21.5   55.8  101.3
idle 45 s                 2.9   16.8   55.8   88.7

PASS  before first capture 16.9 MB < 50 MB
PASS  after use (idle) 88.7 MB < 110 MB
PASS  levels off: non-Java PSS grew -1.3 MB from capture 5 to 10 (≤ 8 MB)
```

**The offline fallback was over the budget** (since accepted at ~160 MB, see v0.1.2). The run
before this one failed: at capture 4 Lens took longer than 4 s, ML Kit read the screen instead,
and native memory rose by 42 MB and stayed (19.6 → 61.1 MB; idle after use 155.9 MB, budget 110).
The ML Kit recognizer was created once and kept for the life of the service, model included. The
same held for v0.1.0; earlier checks never hit a fallback.

### v0.1.2, 2026-12-09

The signed release build, installed over v0.1.1. APK 4.2 MB.
`--package io.github.louscmh.senrigan --tap 80 640`, a page with three lines of Japanese in Chrome:

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.7    4.6    2.7   20.2
after capture 1           7.6   17.2   47.1   87.1
after capture 5           5.1   19.4   51.2   91.6
after capture 10          5.2   19.9   58.0   98.7
idle 45 s                 2.4   14.5   58.0   90.5

PASS  before first capture 20.2 MB < 50 MB
PASS  after use (idle) 90.5 MB < 110 MB
PASS  levels off: non-Java PSS grew +7.0 MB from capture 5 to 10 (≤ 8 MB)
```

**The offline fallback: improved, within its own budget (~160 MB).** ML Kit's client is now
closed 60 s after its last capture (`IdleClient` in `Recognizer`). Measured on the releaseCheck
build with every capture forced to ML Kit (`memcheck.py --engine MLKIT --captures 6 --idle 100
--tap 80 640`):

```
                         java native    gfx  total  (MB, PSS)
before first capture      4.1    6.0    3.2   34.9
after capture 6           7.9   53.9   59.8  172.3
idle 100 s                6.2   40.1   59.8  155.6     (client closed at 60 s)
```

The same build with Lens only idles at 92.9 MB, so about 60 MB stay after ML Kit has been used
and closed. None of it is held by the client any more:
- ML Kit's module stays loaded in the process: its code and the mapped model (`.apk mmap`
  17.9 MB against 3.4, `.so mmap` 14.6 against 2.5).
- Native heap 41 MB against 11: about 22 MB still allocated by the loaded module, and about
  19 MB that was freed but that the allocator hasn't returned to the system. `am
  send-trim-memory` doesn't move either.

Only ending the process that ran ML Kit gives this back, so after an offline capture idle stays
at about 160 MB until the service process restarts; this is the accepted budget for that case
(2026-12-09). Lens-only use stays under 110 MB. See Backlog for running ML Kit in its own process.

### v0.1.3, 2026-12-09

The signed release build, installed over v0.1.2. APK 4.2 MB. The dictionary database migrated
from schema v3 to v4 on the first start: same dictionaries (Jitendex.org, JMdict, JPDBv2㋕), same
order, all enabled, settings unchanged; the first update check offered a newer JMdict.
`--package io.github.louscmh.senrigan --tap 520 1465`, the Japanese Wikipedia page 日本語 in
Chrome:

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.6    3.9    2.7   18.7
after capture 1          13.7   19.1   50.0  100.5
after capture 5          11.5   21.2   63.6  114.9
after capture 10         11.5   21.5   63.8  115.7
idle 45 s                 4.7   16.0   63.8  103.3

PASS  before first capture 18.7 MB < 50 MB
PASS  after use (idle) 103.3 MB < 110 MB
PASS  levels off: non-Java PSS grew +0.7 MB from capture 5 to 10 (≤ 8 MB)
```

### v0.2.0, 2026-12-10

The signed release build, installed over a local v0.1.4 build. APK 4.3 MB. Settings, dictionaries
and their order unchanged; the pending JMdict update still offered. The mining log starts empty.
`--package io.github.louscmh.senrigan --tap 520 1465`, the Japanese Wikipedia page 日本語 in
Chrome:

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.7    4.0    3.2   17.2
after capture 1           8.6   11.8   34.8   66.4
after capture 5           6.5   13.4   48.0   79.6
after capture 10          6.6   13.8   48.1   80.5
idle 45 s                 3.5    9.1   48.1   72.6

PASS  before first capture 17.2 MB < 50 MB
PASS  after use (idle) 72.6 MB < 110 MB
PASS  levels off: non-Java PSS grew +0.8 MB from capture 5 to 10 (≤ 8 MB)
```

### v0.2.1, 2026-12-10

The signed release build, installed over v0.2.0. APK 4.3 MB. Settings, dictionaries and their
order unchanged; the pending JMdict update still offered. From this version memcheck checks every
word tap from the screen (the panel must open) and closes captures with the overlay's ✕ instead
of Back. `--package io.github.louscmh.senrigan --tap 160 1465 --empty 400 1680`, the Japanese
Wikipedia page 日本語 in Chrome; the panel opened on all 10 taps in both runs.

First run: FAIL on the level-off check only. The graphics memory jumped at the last capture
(46.6 → 63.4 MB) after four flat ones, the GPU driver variation described above:

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.8    4.0    3.2   18.2
after capture 5           8.7   20.8   46.6   91.2
after capture 10          8.9   21.2   63.4  108.3
idle 45 s                 4.0   15.8   63.4   97.8

PASS  before first capture 18.2 MB < 50 MB
PASS  after use (idle) 97.8 MB < 110 MB
FAIL  levels off: non-Java PSS grew +16.9 MB from capture 5 to 10 (≤ 8 MB)
```

Second run, all pass (this time the spike came at capture 6, 63.2 MB, and went back down):

```
                         java native    gfx  total  (MB, PSS)
before first capture      2.8    4.0    3.2   18.2
after capture 1          11.0   18.2   33.6   76.5
after capture 5           8.6   19.8   48.2   91.2
after capture 6           8.8   19.8   63.2  106.7
after capture 10          9.1   20.1   50.9   95.0
idle 45 s                 3.9   14.8   50.9   84.4

PASS  before first capture 18.2 MB < 50 MB
PASS  after use (idle) 84.4 MB < 110 MB
PASS  levels off: non-Java PSS grew +3.3 MB from capture 5 to 10 (≤ 8 MB)
```

Idle after use is higher than v0.2.0's 72.6 MB, and native heap is ~20 MB instead of ~14 MB. The
v0.2.0 run didn't verify its taps, so its panels may not have opened; nothing in v0.2.1 changed
the capture, OCR or panel path.

## Conventions

- **Kotlin, Jetpack Compose, own codebase.** Other mining apps and Yomitan are references. Code
  ported from a GPL project is noted in the file and in the commit
  ([`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md) lists everything ported).
- **Keep `:core` Android-free** so it stays testable on the JVM.
- **No other apps' names in code, identifiers, file names or docs** (the apps that inspired
  Senrigan, or a note type named after one). The mining note type is a user setting with a field
  mapping, auto-selected by field names, never by name. Credits appear in two places only: the
  README's Acknowledgements and the About & credits screen (`settings/ui/AboutScreen.kt`; keep the
  two lists in step), plus the licence notes for ported code.
- **Other people's media stays out of git:** game screenshots (`fixtures-private/`), word-audio
  clips (`core/src/test/resources/audio/local/`, downloaded by `tools/audio-fixtures/fetch.sh`),
  note-type templates from other people's collections (`design/local/`).
- **Dictionaries** are Yomitan-format zips imported into SQLite with indexes, never held in RAM.
  `:core`'s `SqlDictionaryStore` is written against a small `SqlDriver` interface (JDBC/sqlite-jdbc
  in tests, an `android.database.sqlite` adapter in the app). Glossaries are stored
  DEFLATE-compressed with a per-dictionary preset. The schema version is in `PRAGMA user_version`.
- **Databases change by migration, never by reset:** the dictionary store
  (`SqlDictionaryStore.MIGRATIONS`) and the mining log (`MiningLog.MIGRATIONS`, its own file
  `mining-log.db`). Bump the version, add a step that keeps the user's data, order and settings,
  and add a migration test from the previous schema, its DDL frozen in
  `core/src/test/resources/schema/v<N>.sql` or `app/src/test/resources/schema/mining-log-v<N>.sql`.
- **Settings:** every persisted setting is declared once in `app/.../settings/Settings.kt` (key,
  type, default, range) and read and written through `SettingsStore` (one SharedPreferences file;
  `rememberSetting` in Compose). Keys are stable; a renamed or moved setting needs a
  `SettingsMigration` step.
- **App screens:** the "Lantern" theme ([`design/theme.md`](../design/theme.md)); every colour and
  surface in `settings/ui/LanternTheme.kt`. The overlay panel keeps its own neutral palette
  (`PanelColors`). Screens slide with predictive back and open with their data in place: last
  known values live in `AppData`, changing values fade (`design/theme.md` › Motion, No pop-in).
  After changing a screen, open it from home on a phone and check that nothing moves after the
  slide.
- **Copy:** keep user-facing text only if it helps the user decide something or fix a problem;
  values next to rows, no explanation lines (`design/theme.md` › Copy).
- Black out player IDs, usernames and other personal info in screenshots before committing them,
  and re-run OCR so the saved replies don't contain them either.

## Backlog

- **Volume-key shortcut and edge swipes:** built, off by default, their settings rows hidden
  (`VolumeKeyDetector`, `VolumeKeyScreen`, `Settings.VolumeKey`, `Settings.EdgeSwipes`). The
  volume key triggers, but its first press changes the volume, so the system volume bar ends up in
  the screenshot. Planned fix: swallow every press of the chosen key; open the overlay on a double
  or long press without changing the volume; apply a single press with
  `AudioManager.adjustStreamVolume` once the ~300 ms double-press window has passed. Edge swipes:
  an inward swipe from the left or right edge = Back, a swipe up from the bottom edge = Home (both
  close the overlay). Keys injected with `adb shell input keyevent` don't reach an accessibility
  service's key filter, so the volume key needs real presses (debug builds log volume keys as
  `key 24 down …`, tag `Senrigan`).
- **ML Kit in its own process:** a service with `android:process`, bound for a capture, its
  process ended after the 60 s idle; the main process then never loads ML Kit (see v0.1.2 above).
  Measure with `memcheck.py --engine MLKIT --idle 100`.
- Mined list: tapping a row opens that note in AnkiDroid's browser (the log has the note id).
- A per-game list of character and place names, so names aren't split into dictionary words.
- A setting for the Lens timeout (default 4 s).
- More word audio sources (Jisho, a local audio collection) as further `AudioSource`s, with an
  order setting.
- An opt-in restart of the service after a long idle period, which frees the GPU memory left by
  captures (back to ~19 MB). Only if a phone starts killing the service for its memory use.

## History

Senrigan was built in phases; code comments refer to them ("phase 5, milestone 3").

0. Toolchain and Gradle scaffold (`:app`, `:core`).
1. Lookup core (`:core`): Yomitan import, deinflection (ported from Yomitan's rules),
   longest-match scan.
2. OCR prototype (Python, `prototype/`): Lens boxes and tap-to-character mapping on saved
   screenshots; the Lens responses became test fixtures.
3. Android shell: accessibility service, trigger, screenshot, OCR (Lens, ML Kit fallback),
   overlay with tap targets, the debug trigger and "Save fixture", the `releaseCheck` build.
4. Panel, mining and word audio. Milestone 1: the real panel (glossary parser and card HTML in
   `:core`, entry presenter, sentence window, landscape side panel and portrait sheets, screenshot
   tests). Milestone 2: AnkiDroid mining (client, note type and field mapping, quick add with
   Undo, mined state, review page, "Mine anyway"). Milestone 3: word audio (`AudioSource`,
   JapanesePod101, the speaker in the panel, audio on quick add).
5. Polish. Milestone 1: the settings store. 2: the settings screens and dictionary
   reorder/enable/delete. 3: trigger options (bubble size, opacity, apps, tap and long-press
   actions, Quick Settings tile). 4: edge swipes (deferred, see Backlog). 5: first-run setup,
   battery prompt, launcher icon ([`design/icon.md`](../design/icon.md)). 6: release check,
   memcheck, first release.

Releases:
- **v1.0.0-beta** (2026-12-10): the first public release; also the app update check. From here
  on the public releases and the development builds share one version number.

Pre-release history (private builds before the code was published):
- **v0.1.0** (2026-12-03): the first release.
- **v0.1.1** (2026-12-09): cross-script lookup ranking (シマだ → シマ, not 島田), the panel's row
  of other matches, press-and-drag span lookup, dictionary styles on cards.
- **v0.1.2** (2026-12-09): furigana over the headword, the speaker chip in the tag row, coloured
  tags, note type v8 (the back opens at the top), ML Kit's client closed after 60 s idle.
- **v0.1.3** (2026-12-09): note type v9 (small picture, full size on tap), a message for black
  (protected) captures, dictionary download with update checks, dictionary schema v4.
- **v0.2.0** (2026-12-10): dictionary downloads queued one at a time, each cancellable; service
  detection by component; the Lantern theme on every screen and the new home screen; the mining
  log; shorter copy.
- **v0.2.1** (2026-12-10): screen transitions with predictive back, no pop-in, the home title row,
  a single-button last setup step, slim sliders.
