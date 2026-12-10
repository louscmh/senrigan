# Senrigan app icon spec

## Concept
An eye whose inset iris is a small window onto a landscape: sky, a red sun, Mt Fuji with a snow cap,
and a calm lake with three ripple lines. Behind the eye, a faint seigaiha (青海波) wave pattern with a
light print grain. Flat, minimal, graphic. The eye itself has no grain.

## Geometry (108 x 108 adaptive-icon units; everything important inside the central 72 x 72)
- Eye almond: `M24 56 Q54 22 84 56 Q54 90 24 56 Z`, white fill; outline stroke 3, round joins, drawn on top of everything.
- Iris: circle centre (54, 56), r 13; contents clipped to it; iris ring stroke 2.
- Inside the iris:
  - Sky: fills the iris.
  - Sun: circle (62, 49.5) r 2.6.
  - Mountain: `M40 61 L51 49 L54.5 52 L57 49.5 L68 61 Z` (base line y = 61).
  - Snow cap: `M48.5 51.9 L51 49 L54.5 52 L57 49.5 L59.4 52.3 L56.8 51.8 L54.6 53.8 L51.3 51.9 Z`.
  - Water: rect from y 61 to the bottom of the iris.
  - Ripples: strokes 0.8, round caps: `M45 63.2 H53`, `M56 65.4 H64`, `M47 67.6 H58`.
- Background: solid colour + seigaiha pattern (tile 14 x 7: concentric circles r 7 / 4.5 / 2 at (7,7), (0,0), (14,0); fill = background, stroke 0.8 = pattern line colour) + grain at ~18% (background layer only).

## Palettes
| Role | Lantern (dark, default) | Shrine (light) |
|---|---|---|
| Background | `#1c2a4f` | `#e7edf6` |
| Pattern line | `#26375f` | `#d3dcea` |
| Eye white | `#f6f0e2` | `#fdfaf3` |
| Sky | `#5d86c6` | `#a3c3e8` |
| Sun | `#ec5a3e` | `#e0533b` |
| Mountain | `#1a2d63` | `#2a4f9c` |
| Snow | `#eef3fb` | `#ffffff` |
| Water | `#2d4e91` | `#3f6db4` |
| Ripples | `#f2c14e` | `#f6d37a` |
| Outline (ink) | `#0d1530` | `#18264b` |

## Android implementation
- Adaptive icon: **background layer** = PNG (colour + seigaiha + grain; vector drawables can't do grain),
  **foreground layer** = vector drawable of the eye (crisp at every size).
- **Monochrome layer** (Android 13+ themed icons): eye outline, iris ring and mountain silhouette in one colour.
- **Launcher icon: Lantern only, for now, and no icon picker.** Shrine is kept here as a possible
  light alternative later (an "App icon" choice via activity-aliases), but it isn't built.
- Also export a 512 x 512 PNG for a store listing later.
- Check the result at real size on the phone with the round and squircle masks.

Built in phase 5, milestone 5: `res/drawable/ic_launcher_foreground.xml` and `ic_launcher_monochrome.xml`
(vectors), `res/drawable-nodpi/ic_launcher_background.png` and `design/icon/senrigan-icon-512.png` (rendered by
`java tools/icon/IconRender.java` from the repo root, which also writes mask previews to `review/`).
