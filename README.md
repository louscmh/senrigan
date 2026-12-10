<p align="center">
  <img src="docs/media/icon.png" width="96" alt="Senrigan icon">
</p>

<h1 align="center">Senrigan 千理眼</h1>

<p align="center">
  <b>A thousand-word eye for your phone.</b><br>
  Tap the eye, tap any Japanese on your screen (a game, a manga, a stray tweet) and understand it on the spot.<br>
  Keep the good ones as AnkiDroid cards in one tap.
</p>

<p align="center">
  <a href="https://github.com/louscmh/senrigan/releases"><img src="https://img.shields.io/github/v/release/louscmh/senrigan?include_prereleases&label=Download%20APK&style=for-the-badge" alt="Download APK"></a>
</p>

<p align="center">
  <img src="docs/media/senrigan-definition.png" width="560" alt="A playful dictionary entry for 千理眼 (senrigan): classically 千里眼, clairvoyance, an eye that sees a thousand ri; in this spelling, the power to understand a thousand things at a glance">
</p>

---

## Features

- **Works on anything on your screen.** Games, manga readers, browsers, video players: if you can see the text, you can look it up.
- **Tap or drag.** Tap a word to look it up, or press and drag to choose exactly the part you want.
- **One-tap AnkiDroid cards.** The word, its reading, the definition, the sentence it appeared in, a screenshot and pronunciation audio, ready to review.
- **Proper dictionaries.** Uses Yomitan-format dictionaries. Recommended ones download during setup and tell you when they update.
- **Smart lookups.** Handles conjugated verbs and adjectives, shows readings above the kanji, and suggests the other words your tap could mean.
- **Works offline.** Reads the screen with Google Lens when you're online, and on the phone itself when you're not.

<p align="center">
  <img src="docs/media/demo.gif" width="300" alt="Tapping a word on a Japanese web page and adding it to AnkiDroid">
  &nbsp;&nbsp;
  <img src="docs/media/home.png" width="300" alt="Home screen">
</p>

## Get started

1. Download the latest APK from [Releases](https://github.com/louscmh/senrigan/releases) and open it on your phone.
2. Open Senrigan and follow the setup. When it asks for screen access, Android may block it as a *restricted setting*: go to **Settings › Apps › Senrigan › ⋮ › Allow restricted settings**, then come back.
3. Download the recommended dictionaries, connect AnkiDroid if you want flashcards, and you're ready. Open any app and tap the eye.

**Tip:** in Android's accessibility settings you can give Senrigan a shortcut, so you can turn the eye on and off without opening the app.

## Requirements

- Android 11 or later
- [AnkiDroid](https://github.com/ankidroid/Anki-Android), only if you want flashcards
- Google Play services, only for offline reading

## Privacy

- Senrigan takes a screenshot **only when you tap the eye**. When you're online, that screenshot is sent to Google Lens to read its text. Offline reading stays on your phone.
- Once a day, Senrigan checks GitHub for a newer version. You can turn this off in Setup & about.
- No accounts, no analytics, no ads.

## Troubleshooting

- **The eye disappears after a while.** Your phone is closing Senrigan in the background. Set its battery usage to *Unrestricted*; [dontkillmyapp.com](https://dontkillmyapp.com) has steps for your phone brand.
- **Something else?** Open an [issue](https://github.com/louscmh/senrigan/issues) with your phone model and Android version.

## Credits

Senrigan stands on the shoulders of these projects:

- [Yomitan](https://github.com/yomidevs/yomitan): dictionary format, deinflection rules and lookup logic
- [Jitendex](https://jitendex.org) and [JMdict](https://www.edrdg.org/jmdict/j_jmdict.html) (EDRDG): dictionaries
- [JPDB](https://jpdb.io): frequency data
- [JapanesePod101](https://www.japanesepod101.com): pronunciation audio
- [chrome-lens-py](https://github.com/bropines/chrome-lens-py): Google Lens client
- Inspired by [Kotohori](https://github.com/DuoX371/kotohori) (my friend's work!), [Tekisuto](https://github.com/abaga129/tekisuto) and [YomiNinja](https://github.com/matt-m-o/YomiNinja)

Full licence texts are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Licence

Senrigan is free software under the [GNU GPL v3.0 or later](LICENSE).

Release APKs are signed with this certificate (SHA-256), so you can check that a download is genuine:
`00:0B:A2:1A:E6:72:7D:F3:26:05:4B:D7:71:57:63:0F:C7:55:76:40:01:BE:D4:68:9B:6B:E2:75:8C:3A:A0:FB`

Building from source or contributing? See [docs/DEVELOPING.md](docs/DEVELOPING.md).
