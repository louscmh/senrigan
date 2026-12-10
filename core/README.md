# :core

Pure Kotlin/JVM module for the lookup engine: Yomitan dictionary import, deinflection,
and longest-match scanning. **No Android dependencies.**

```
./gradlew :core:test                 # unit tests (fixture dictionaries, in-memory SQLite)
SENRIGAN_JMDICT=~/dicts/JMdict_english_with_examples.zip \
SENRIGAN_JITENDEX=~/dicts/jitendex-yomitan.zip \
SENRIGAN_FREQ=~/dicts/<frequency-dict>.zip \
  ./gradlew :core:integrationTest    # real dictionaries: import time, DB size, lookup latency
```

All variables are optional; the test is skipped unless JMdict or Jitendex is set, and
`SENRIGAN_FREQ` adds a Yomitan frequency dictionary for ranking.

Run Gradle with a UTF-8 locale (`LANG=C.UTF-8`, set in the container's `.bashrc`); under the
POSIX locale the JVM can't read report files whose names contain Japanese test names. Test JVMs
put their temp files under `build/tmp/test-jvm/`, not `/tmp`.

## Packages

| Package | What |
|---|---|
| `db` | `SqlDriver`: the minimal SQLite surface (execute, query, prepared statements, transactions). |
| `dict` | `DictionaryStore` interface, `SqlDictionaryStore` (schema + queries), `DictionaryImporter` (zip → store). |
| `deinflect` | `Deinflector`: port of Yomitan's `LanguageTransformer`; rules in `resources/deinflect/ja-transforms.json`. |
| `text` | Kana/width helpers and Yomitan-style text variants (hiragana↔katakana, half-width, …). |
| `lookup` | `TermLookup`: scan from a character index, deinflect, query, group by term + reading, rank. |

## Dictionary storage

Storage sits behind `DictionaryStore`. There is one SQL implementation (`SqlDictionaryStore`)
written against `SqlDriver`, so the schema and queries are written and tested once:

- **JVM tests:** `JdbcSqlDriver` (sqlite-jdbc, test-only dependency) in `src/test/.../testing/`.
- **Android app (phase 3):** a small `SqlDriver` adapter around `android.database.sqlite.SQLiteDatabase`.

Schema (v4, tracked in `PRAGMA user_version`): `dictionaries` (title unique, revision, priority,
enabled, counts, glossary preset, and from v4 the update address from index.json:
`is_updatable`, `index_url`, `download_url`), `terms` (indexed on `expression`, `reading`,
`dict_id`), `term_meta` (freq/pitch/ipa as raw JSON), `tags`, `dictionary_styles` (v3).
Older databases (v2, v3) are migrated in place, step by step (`SqlDictionaryStore.MIGRATIONS`),
keeping the dictionaries and their order and settings; `SqlDictionaryStoreTest` migrates a
frozen v3 database (`src/test/resources/schema/v3.sql`). A database from an unknown version is
refused. Dictionaries imported before v4 have no update address (index.json wasn't stored);
the recommended ones are still checked through `DictionaryCatalog`.

Glossaries are stored compressed (`GlossaryCodec`): raw DEFLATE per row, primed with a 32 KB
preset built from ~512 glossaries sampled across the dictionary at import. Reads decode back to
the exact source JSON array (plain strings or structured content). This took the real JMdict +
Jitendex database from 816 MB to 184 MB, at the cost of slower imports (see below).
`compact()` runs VACUUM to reclaim space after deleting or replacing a dictionary.

Importing a newer build of an installed dictionary replaces it in one transaction and keeps its
id, priority and enabled flag; a failed import leaves the old version untouched. The installed
one is found by its update address (`indexUrl`), else the same title, else the same series:
the title without a trailing `[...]` (often the build date, "JMdict [2026-12-08]") and the same
author, when exactly one matches.

Recommended dictionaries (`DictionaryCatalog`: Jitendex, JMdict English with examples, JPDB
frequency) are downloaded from their official sources by the app (`ZipDownload`, https only,
also after redirects); `DictionaryUpdates` fetches a dictionary's latest index.json and calls a
different revision an update.

Not imported yet: `kanji_bank_*`, `kanji_meta_bank_*`, and media files referenced by structured
content (images).

## Deinflection rules

`resources/deinflect/ja-transforms.json` is generated from Yomitan's `japanese-transforms.js`
(GPL-3.0-or-later) by `tools/yomitan-export/export_transforms.py`, which parses the JS as text
(it never executes it). The source commit is recorded in the JSON's `_source` field; see the
script's docstring to regenerate.

## Ranking

Port of Yomitan's `Translator._sortTermDictionaryEntries`: longest source text, then shortest
text-processing chain, shortest deinflection chain, exact term match, frequency (only when a
frequency dictionary is set via `TermLookup.frequencyDictionaryId`), dictionary priority, score,
term length/text, definition count. Results are grouped by term + reading (Yomitan's "group"
mode); inside a group, definitions are ordered by dictionary priority, then score.

Differences from Yomitan: no "primary reading" match (no reading is passed in), no user text
replacements, and only these text preprocessors: half-width katakana, combining marks (NFC),
alphanumeric width, hiragana↔katakana, emphatic sequences.

Without a frequency dictionary, ties fall back to dictionary score. For example 行っちゃった ranks
行う above 行く with the real JMdict, exactly as Yomitan does, because JMdict scores 行う higher.

## Measured (desktop JVM, both real dictionaries, 2026-11-27)

| | Uncompressed | Compressed glossaries (current) |
|---|---|---|
| JMdict (528,500 terms) import | ~8 s | ~30 s |
| Jitendex (437,367 terms) import | ~12 s | ~37 s |
| Database size | 816 MB | 184 MB |
| Glossary bytes (JMdict / Jitendex) | 145 / 446 MB | 23 / 51 MB |
| Lookup latency, 100 lookups | median 0.86 ms, p95 3.1 ms | median 1.03 ms, p95 3.9 ms |

Remaining size: `terms` table 131 MB (74 MB of it glossaries), indexes on reading 24 MB,
expression 20 MB, dict_id 9 MB. Import time is dominated by DEFLATE re-reading the 32 KB preset
for every row; an 8 KB preset would import ~30% faster but compress Jitendex 6.7x instead of 8.8x.
