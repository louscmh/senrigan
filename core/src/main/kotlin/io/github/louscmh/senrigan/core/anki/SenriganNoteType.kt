package io.github.louscmh.senrigan.core.anki

/**
 * Senrigan's own note type, created in AnkiDroid on first setup and selected as the mining note
 * type (design/mining-note.md › Senrigan note type). One card: the word and the sentence on the
 * front; on the back the word with furigana (in place of a separate reading line), the sentence,
 * the word audio, the picture, the definition and the source.
 *
 * [VERSION] is written into the CSS as a marker comment. When a newer Senrigan ships a new
 * version, the templates and CSS are updated in place, but only while the marker is still there:
 * a user who edits the note type and removes the marker keeps their version.
 */
object SenriganNoteType {
    const val NAME = "Senrigan"
    const val VERSION = 9
    const val CARD_NAME = "Recognition"

    val FIELDS = listOf("Word", "Reading", "WordFurigana", "Definition", "Sentence", "Picture", "WordAudio", "SentenceAudio", "Source")

    /** Its field mapping: every field has the role of the same name (NoteMapping.detect finds them all). */
    val mapping: NoteMapping get() = NoteMapping.detect(NAME, FIELDS)

    private const val MARKER = "senrigan-notetype v"

    /** The version in a note type's CSS, or null if the marker is gone (the user's own edits). */
    fun versionOf(css: String): Int? = Regex("$MARKER(\\d+)").find(css)?.groupValues?.get(1)?.toIntOrNull()

    val FRONT = """
        <div class="sr">
          <div class="sr-word">{{Word}}</div>
          <div class="sr-sentence">{{Sentence}}</div>
        </div>
    """.trimIndent()

    /**
     * The divider sits outside the column, so it spans the card's full width. It has no
     * `id="answer"` (v8): Anki and AnkiDroid scroll to the element with that id when the answer
     * is shown, which pushed the word and sentence off the top of the screen on any back taller
     * than the screen. Without it the back opens at the top, where the front was.
     *
     * The script at the end repairs cards mined with v0.1.0: their Definition has the
     * dictionary's styles on several lines, and AnkiDroid shows a field's line breaks as `<br>`,
     * which broke every rule. It takes those `<br>` out of the style element again. Newer cards
     * have the styles on one line (DefinitionHtml.scopedStyles) and don't need it. Kept on one
     * line itself, with no `//` comments, for the same reason.
     */
    val BACK = """
        <div class="sr">
          <div class="sr-word">{{#WordFurigana}}{{furigana:WordFurigana}}{{/WordFurigana}}{{^WordFurigana}}{{Word}}{{/WordFurigana}}</div>
          <div class="sr-sentence">{{Sentence}}</div>
        </div>
        <hr class="sr-divider">
        <div class="sr sr-back">
          {{#WordAudio}}<div class="sr-audio">{{WordAudio}}</div>{{/WordAudio}}
          {{#Picture}}<div class="sr-picture">{{Picture}}</div>{{/Picture}}
          <div class="sr-definition">{{Definition}}</div>
          {{#Source}}<div class="sr-source">{{Source}}</div>{{/Source}}
        </div>
        <script>document.querySelectorAll(".sr-definition style").forEach(function (s) { if (s.textContent.indexOf("<br") >= 0) s.textContent = s.textContent.replace(/<br *\/?>/gi, " "); });</script>
    """.trimIndent()

    /**
     * Written for Senrigan (not taken from another note type). Night mode uses Senrigan's palette
     * (design/panel.md); light mode mirrors it. Sizes are px on `.card` and em below it, so the
     * reviewer's zoom scales the whole card. The definition column sets the variables Yomitan
     * dictionaries' styles read (`--text-color`, `--background-color`, `--font-size-no-units`),
     * so their tags and example boxes follow the card's colours and size.
     */
    val CSS = """
        /* $MARKER$VERSION: Senrigan updates this note type while this line is here. Remove it to keep your own changes. */
        .card {
          --sr-bg: #f7f7f9;
          --sr-text: #1d1e24;
          --sr-secondary: #44465a;
          --sr-muted: #74768a;
          --sr-line: #d6d7de;
          --sr-surface: #eceef3;
          --sr-gold: #b7791f;
          --sr-link: #2f6fd6;
          font-family: "Noto Sans CJK JP", "Noto Sans JP", "Hiragino Sans", "Yu Gothic", sans-serif;
          font-size: 18px;
          line-height: 1.5;
          text-align: center;
          color: var(--sr-text);
          background-color: var(--sr-bg) !important; /* AnkiDroid sets its own night background */
          margin: 0;
          padding: 0;
        }
        .card.nightMode, .card.night_mode, .nightMode .card, .night_mode .card {
          --sr-bg: #16171c;
          --sr-text: #ececf1;
          --sr-secondary: #c7c9d3;
          --sr-muted: #9a9caa;
          --sr-line: #3b3d48;
          --sr-surface: #20222a;
          --sr-gold: #ffc94d;
          --sr-link: #8ab4ff;
        }

        /* Column: centred, comfortable on phones and tablets. */
        .sr { max-width: 34em; margin: 0 auto; padding: 0 0.9em; }
        .sr:first-child { padding-top: 0.5em; }
        .sr-back { padding-bottom: 1.4em; }

        /*
         * Term: large and bold. The line is tall enough that the back's furigana fits in the
         * space above the glyphs, so the term sits at the same height on both sides of the card.
         */
        .sr-word { font-size: 1.6em; font-weight: 700; line-height: 2.2; letter-spacing: 0.02em; }
        .sr-word ruby rt { font-size: 0.42em; font-weight: 500; color: var(--sr-secondary); letter-spacing: 0.08em; }

        /* Sentence: a step smaller, the target word in gold. */
        .sr-sentence { font-size: 1.05em; line-height: 1.65; color: var(--sr-text); margin-top: 0.55em; }
        .sr-sentence b { color: var(--sr-gold); font-weight: 700; }

        /* Thin full-width divider on the back. */
        hr.sr-divider { border: none; border-top: 1px solid var(--sr-line); margin: 1em 0 0.9em; }

        /* Word audio: a round play button (Anki's replay button, recoloured). */
        .sr-audio { margin-bottom: 0.7em; }
        .sr-audio .replay-button, .sr-audio .soundLink { display: inline-block; text-decoration: none; }
        .sr-audio svg { width: 1.9em; height: 1.9em; vertical-align: middle; }
        .sr-audio svg circle { fill: var(--sr-text); stroke: none; }
        .sr-audio svg path { fill: var(--sr-bg); stroke: none; }

        /*
         * Picture: small by default (150 px tall, aspect ratio kept), full size while hovered,
         * which a tap does in AnkiDroid. An instant switch, no script. Never wider than the column.
         * !important because the mined <img> has its own inline size (MiningNote.picture).
         */
        .sr-picture { margin: 0 auto 0.9em; }
        .sr-picture img { display: block; margin: 0 auto; width: auto !important; height: 150px !important; max-width: min(90%, 28em) !important; object-fit: contain; border-radius: 0.4em; cursor: zoom-in; }
        .sr-picture img:hover { height: auto !important; max-height: 45vh; cursor: zoom-out; }

        /* Definition: left-aligned, narrower and smaller; the dictionary's own styles inside. */
        .sr-definition {
          --text-color: var(--sr-text);
          --fg: var(--sr-text);
          --background-color: var(--sr-bg);
          --canvas: var(--sr-bg);
          --font-size-no-units: 14;
          max-width: 40em;
          margin: 0 auto;
          font-size: 0.78em;
          line-height: 1.6;
          text-align: left;
        }
        .sr-definition ol, .sr-definition ul { margin: 0.2em 0; padding-left: 1.4em; }
        .sr-definition .yomitan-glossary > ol { padding-left: 1.5em; }
        .sr-definition .yomitan-glossary > ol > li + li { margin-top: 0.8em; }
        .sr-definition .yomitan-glossary > ol > li > i:first-child { color: var(--sr-muted); font-size: 0.9em; }
        .sr-definition a { color: var(--sr-link); }
        .sr-definition rt { color: var(--sr-secondary); }

        /* Source: small and muted at the bottom. */
        .sr-source { margin-top: 1.6em; font-size: 0.62em; color: var(--sr-muted); letter-spacing: 0.02em; }
    """.trimIndent()
}
