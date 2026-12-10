package io.github.louscmh.senrigan.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.graphics.ImageBitmap
import io.github.louscmh.senrigan.anki.Miner
import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import io.github.louscmh.senrigan.core.anki.NoteRole
import io.github.louscmh.senrigan.core.dict.DictionaryImporter
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.lookup.TermLookup
import io.github.louscmh.senrigan.core.present.EntryPresenter
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.tap.TapResolver
import io.github.louscmh.senrigan.ocr.tap.TextLookup
import org.junit.AfterClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Screenshot tests of the lookup panel (docs/DEVELOPING.md › Tests), rendered on the JVM by
 * Robolectric and compared by Roborazzi against the committed images in src/test/screenshots.
 *
 *     ./gradlew :app:recordRoborazziDebug   # after an intended change: record new images
 *     ./gradlew :app:verifyRoborazziDebug   # check nothing changed by accident
 *
 * The content is real: a fixture's tap goes through TapResolver, TermLookup and EntryPresenter
 * over test dictionaries (a synthetic 行く in the real Jitendex layout, the mini JMdict from
 * :core, a JPDB-style frequency list). Fonts are the JVM fallbacks, not Inter or Noto Sans CJK,
 * so glyph shapes differ from the phone; layout, colours and content are what's checked.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w823dp-h384dp-land-xhdpi")
class PanelScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")

    /** The frozen game screen behind the panel (a flat stand-in, like the mockups). */
    @Composable
    private fun Screen(
        side: PanelSide?,
        data: PanelData?,
        importing: ImportProgress? = null,
        mining: PanelMining = PanelMining(),
        snack: String? = null,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF33395A))) {
            Box(Modifier.fillMaxSize().padding(top = maxHeight * 0.55f).background(Color(0xFF2B2F45)))
            if (side != null && data != null) {
                val bar: (@Composable () -> Unit)? = snack?.let { { PanelSnackbar(it, onUndo = {}) } }
                PanelContainer(side, maxWidth, maxHeight, onBounds = {}, bottomBar = bar) {
                    LookupPanel(data, onClose = {}, importing = importing, mining = mining)
                }
            }
        }
    }

    /**
     * Furigana: every base character on one baseline, kana and kanji alike (the bug: kanji with
     * readings sat at a different height from the kana around them), and a long sentence that
     * wraps, with a reading much wider than its kanji (承る) squeezed rather than spreading it.
     */
    @Test
    @Config(qualifiers = "w384dp-h823dp-port-xhdpi")
    fun furiganaBaselineAndWrap() {
        fun ruby(vararg parts: Pair<String, String?>, keyword: String? = null) =
            io.github.louscmh.senrigan.core.glossary.Rich(parts.map { (base, reading) ->
                if (reading == null) io.github.louscmh.senrigan.core.glossary.Span.Text(base, keyword = base == keyword)
                else io.github.louscmh.senrigan.core.glossary.Span.Ruby(base, reading, keyword = base == keyword)
            })
        val short = ruby("魔王" to "まおう", "が" to null, "神" to "かみ", "に" to null, "野球" to "やきゅう", "で" to null,
            "勝負" to "しょうぶ", "を" to null, "挑" to "いど", "んだ。" to null, keyword = "魔王")
        val long = ruby("昨日" to "きのう", "、" to null, "魔王" to "まおう", "が" to null, "神" to "かみ", "に" to null,
            "野球" to "やきゅう", "で" to null, "勝負" to "しょうぶ", "を" to null, "挑" to "いど", "んだが、" to null,
            "九回裏" to "きゅうかいうら", "の" to null, "逆転満塁本塁打" to "ぎゃくてんまんるいほんるいだ", "で" to null,
            "呆気" to "あっけ", "なく" to null, "敗北" to "はいぼく", "した。ご" to null, "注文" to "ちゅうもん", "を" to null,
            "承" to "うけたまわ", "りました。" to null, "出来事" to "できごと", "の" to null, "一日千秋" to "いちじつせんしゅう", "。" to null, keyword = "魔王")
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                Modifier.fillMaxSize().background(PanelColors.Background).padding(16.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                for (r in listOf(short, long)) {
                    Box(Modifier.background(PanelColors.Surface, androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        RubyText(r, PanelFonts.japanese(14), keywordColor = PanelColors.Keyword)
                    }
                }
            }
        }
        shot("furigana_baseline_wrap")
    }

    /** Settings › Panel (phase 5): positions, width and text size with its sample, at the defaults. */
    @Test
    @Config(qualifiers = "w384dp-h823dp-port-xhdpi")
    fun settingsPanelScreen() {
        compose.setContent { io.github.louscmh.senrigan.settings.ui.SettingsTheme { io.github.louscmh.senrigan.settings.ui.PanelScreen(onBack = {}) } }
        shot("settings_panel")
    }

    /** The word-audio speaker in each state: unknown, loading (mid-pulse), playing, none, failed. */
    @Test
    fun speakerStates() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                Modifier.fillMaxSize().background(PanelColors.Background).padding(16.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
            ) {
                for (s in listOf(null, AudioState.LOADING, AudioState.PLAYING, AudioState.NONE, AudioState.FAILED)) {
                    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Text("いく", style = PanelFonts.japanese(12, color = PanelColors.Reading, letterSpacing = 3.6f))
                        SpeakerButton(s, {})
                        SpeakerChip(s, {}, Modifier.padding(horizontal = 12.dp))
                        androidx.compose.material3.Text(s?.name ?: "not asked yet", style = PanelFonts.ui(12, color = PanelColors.TextMuted))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(250)
        shot("panel_speaker_states")
    }

    /** Mined (a note exists in some deck): green buttons, "In Anki · deck", and the Added snackbar. */
    @Test
    fun minedWithSnackbar() {
        compose.setContent { Screen(PanelSide.RIGHT, ikou, mining = PanelMining(minedDeck = { "senrigan-test" }), snack = "Added to senrigan-test") }
        shot("panel_mined_snackbar")
    }

    @Test
    fun reviewPage() {
        // With a clip: play, source name, remove.
        val withClip = review.copy(draft = review.draft.copy(audio = io.github.louscmh.senrigan.core.audio.AudioResult.Clip(byteArrayOf(1), "audio/mpeg", "JapanesePod101")))
        compose.setContent { ReviewPage(withClip, pictures(), busy = false, onChange = {}, onBack = {}, onAdd = {}, audio = ReviewAudio(AudioState.READY)) }
        shot("review_landscape")
    }

    @Test
    @Config(qualifiers = "w384dp-h823dp-port-xhdpi")
    fun reviewPagePortraitCrop() {
        compose.setContent {
            // No clip on the source: the row says so.
            ReviewPage(review.copy(draft = review.draft.copy(picture = Miner.Picture.CROP)), pictures(), busy = false, onChange = {}, onBack = {}, onAdd = {}, audio = ReviewAudio(AudioState.NONE))
        }
        shot("review_portrait_crop")
    }

    /** Stand-in pictures: a game screen (background, dialogue box, a text block) and its crop. */
    private fun pictures(): Map<Miner.Picture, ImageBitmap> = mapOf(
        Miner.Picture.FULL to fakeScreenshot(1280, 597, 0f),
        Miner.Picture.CROP to fakeScreenshot(680, 160, 1f),
    )

    private fun fakeScreenshot(w: Int, h: Int, crop: Float): ImageBitmap {
        val image = ImageBitmap(w, h)
        if (crop > 0f) {
            val c = androidx.compose.ui.graphics.Canvas(image)
            val p = androidx.compose.ui.graphics.Paint()
            p.color = Color(0xFF2B2F45); c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            p.color = Color(0xFFD9D9E8); c.drawRect(40f, 40f, w - 40f, h - 40f, p)
            return image
        }
        val canvas = androidx.compose.ui.graphics.Canvas(image)
        val paint = androidx.compose.ui.graphics.Paint()
        paint.color = Color(0xFF33395A); canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.color = Color(0xFF2B2F45); canvas.drawRect(0f, h * 0.55f, w.toFloat(), h.toFloat(), paint)
        paint.color = Color(0xFFD9D9E8); canvas.drawRect(w * 0.39f, h * 0.81f, w * 0.65f, h * 0.89f, paint)
        return image
    }

    @Test
    fun landscapeRight() {
        compose.setContent { Screen(PanelSide.RIGHT, ikou) }
        shot("panel_landscape_right")
    }

    @Test
    fun landscapeLowerDictionaryExpanded() {
        compose.setContent { Screen(PanelSide.LEFT, ikou) }
        compose.onNodeWithText("Mini JMdict · 1 sense").performScrollTo().performClick()
        compose.onNodeWithText("Mini JMdict · 1 sense").performScrollTo()
        shot("panel_landscape_left_jmdict_open")
    }

    @Test
    fun noMatch() {
        compose.setContent { Screen(PanelSide.RIGHT, noMatch) }
        shot("panel_no_match")
    }

    /**
     * The alternatives row: a tap on シ of シマだ shows シマ (lit), with する (シ alone) and the
     * cross-script 島田 (シマだ) one tap away, in reading order.
     */
    @Test
    fun alternativesRow() {
        compose.setContent { Screen(PanelSide.RIGHT, turf) }
        shot("panel_alternatives")
    }

    /** The same tap after choosing 島田 in the row: the whole of シマだ is the match. */
    @Test
    fun alternativeChosen() {
        val tap = turf.tap.select(turf.tap.alternatives.single { it.term == "島田" })
        compose.setContent { Screen(PanelSide.RIGHT, panelFor(tap)) }
        shot("panel_alternative_chosen")
    }

    /** A hand-selected span with no entry (っきダ): the span as the headword, "Mine anyway". */
    @Test
    fun selectionNoMatch() {
        compose.setContent { Screen(PanelSide.RIGHT, selection) }
        shot("panel_selection_no_match")
    }

    /**
     * Headwords (design/panel.md › Headword): a kana word (no furigana, no empty space above it),
     * all kanji (the reading centred over the word), mixed (readings over the kanji only), one too
     * long for the space left of the buttons (drawn smaller), a proverb, a word without tags
     * (the tag row is just the speaker chip; its reading is spread across the kanji) and one that
     * wraps. The third also has chips of every colour: tag-bank categories, the dictionary's own,
     * neutral.
     */
    @Test
    @Config(qualifiers = "w384dp-h1700dp-port-xhdpi")
    fun headwords() {
        compose.setContent {
            androidx.compose.foundation.layout.Column(
                Modifier.fillMaxSize().background(PanelColors.Background).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
            ) {
                for (entry in headwordEntries) {
                    LookupPanel(PanelData(ikou.tap, listOf(entry), hasDictionaries = true, frequencyLabel = null), onClose = {}, modifier = Modifier.padding(end = 54.dp))
                }
            }
        }
        shot("panel_headwords")
    }

    @Test
    fun importing() {
        compose.setContent { Screen(PanelSide.RIGHT, ikou, ImportProgress("jitendex-yomitan", 0.62f)) }
        shot("panel_importing")
    }

    @Test
    @Config(qualifiers = "w384dp-h823dp-port-xhdpi")
    fun portraitBottomSheet() {
        compose.setContent { Screen(PanelSide.BOTTOM, ikou) }
        shot("panel_portrait_bottom_sheet")
    }

    @Test
    @Config(qualifiers = "w384dp-h823dp-port-xhdpi")
    fun portraitTopSheet() {
        compose.setContent { Screen(PanelSide.TOP, ikou) }
        shot("panel_portrait_top_sheet")
    }

    /** OCR card, offline chip, and the exit control (eye + ✕) next to the panel's own ✕. */
    @Test
    fun overlayStates() {
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF33395A))) {
                OfflineChip(key = Unit, Modifier.align(Alignment.TopCenter).padding(top = 8.dp), visibleMillis = Long.MAX_VALUE)
                OcrResultCard("No text found", "Lens found nothing to read on this screen.", {}, {}, Modifier.align(Alignment.Center))
                ExitControl(Rect(1500f, 400f, 1620f, 520f)) {}
            }
        }
        shot("overlay_states")
    }

    /** A black capture (protected content): OCR skipped, no Retry. */
    @Test
    fun blackCapture() {
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                OcrResultCard(
                    "This screen can't be captured",
                    "E.g. protected content or an Incognito tab: they show up black in screenshots.",
                    null, {}, Modifier.align(Alignment.Center),
                )
            }
        }
        shot("overlay_black_capture")
    }

    companion object {
        private val db = JdbcSqlDriver.inMemory()
        private val store = SqlDictionaryStore(db)
        private val lookup = TermLookup(store)

        private val root = File(System.getProperty("user.dir")).let { if (File(it, "fixtures").isDirectory) it else it.parentFile }

        init {
            val tmp = Files.createTempDirectory("panel-test").toFile()
            val importer = DictionaryImporter(store)
            importer.import(zip(File(root, "core/src/test/resources/dicts/mini-jmdict"), tmp))
            importer.import(zip(File(root, "app/src/test/resources/panel/jitendex-test"), tmp))
            lookup.frequencyDictionaryId = importer.import(zip(File(root, "app/src/test/resources/panel/jpdb-test"), tmp)).id
        }

        private fun zip(dir: File, tmp: File): File = File(tmp, dir.name + ".zip").also { out ->
            ZipOutputStream(out.outputStream()).use { z ->
                dir.listFiles()!!.filter { it.isFile }.sortedBy { it.name }.forEach { f ->
                    z.putNextEntry(ZipEntry(f.name)); z.write(f.readBytes()); z.closeEntry()
                }
            }
        }

        private fun document(fixture: String) = OcrDocument.fromJson(File(root, "fixtures/$fixture/ocr.json").readText())

        private fun panelAt(fixture: String, x: Double, y: Double): PanelData =
            panelFor(TapResolver.resolve(document(fixture), x, y, TextLookup.of(lookup))!!)

        private fun panelFor(tap: io.github.louscmh.senrigan.ocr.tap.TapResult): PanelData {
            val presenter = EntryPresenter(store)
            return PanelData(tap, tap.groups.map(presenter::present), hasDictionaries = true, frequencyLabel = "JPDB")
        }

        /** シ of 駅前の通りは昔から俺たちのシマだ。 in synthetic-kana. */
        val turf: PanelData by lazy { panelAt("synthetic-kana", 696.0, 510.0) }

        /** っきダ of ついさっきダチ, dragged over by hand: no entry. */
        val selection: PanelData by lazy {
            val doc = document("synthetic-kana")
            val runs = io.github.louscmh.senrigan.ocr.tap.TapMapper.runs(doc)
            fun hit(x: Double) = io.github.louscmh.senrigan.ocr.tap.TapMapper.hitTest(doc, x, 580.0, runs)!!
            panelFor(TapResolver.resolveSpan(doc, hit(474.0), hit(562.0), TextLookup.of(lookup), runs)!!)
        }

        /** 行こう near the end of a long line in synthetic-dialogue: 行く, volitional. */
        val ikou: PanelData by lazy { panelAt("synthetic-dialogue", 869.0, 535.0) }

        /** The review page for 行く, as Miner.draft builds it (values per design/mining-note.md). */
        val review: ReviewData by lazy {
            val entry = ikou.entries.first()
            val sentence = "せっかくだし、行こうか。"
            val draft = Miner.Draft(
                term = entry.term, reading = entry.reading, sentence = sentence, bold = 7 until 10,
                definition = io.github.louscmh.senrigan.core.anki.MiningNote.definition(entry),
                definitionFrom = entry.dictionaries.first().id,
                source = "Some Game · 2026-12-02", tags = listOf("senrigan"), picture = Miner.Picture.FULL,
                cropRect = android.graphics.Rect(860, 840, 1540, 1000), capturedAt = java.time.Instant.EPOCH, entry = entry,
            )
            val fields = mapOf(
                NoteRole.TERM to "Word", NoteRole.READING to "Reading", NoteRole.DEFINITION to "Definition",
                NoteRole.SENTENCE to "Sentence", NoteRole.PICTURE to "Picture", NoteRole.WORD_AUDIO to "WordAudio",
                NoteRole.SOURCE to "Source",
            )
            ReviewData(draft, "Sentence miner", fields, "senrigan-test")
        }

        private fun entry(term: String, reading: String, tags: List<io.github.louscmh.senrigan.core.glossary.Tag>, vararg senses: Pair<List<io.github.louscmh.senrigan.core.glossary.Tag>, String>) =
            io.github.louscmh.senrigan.core.present.EntryView(
                term, reading, term, emptyList(), common = false, frequencyRank = null,
                dictionaries = listOf(io.github.louscmh.senrigan.core.present.DictionaryView(
                    1, "Test [1]", "Test",
                    io.github.louscmh.senrigan.core.glossary.Glossary(listOf(io.github.louscmh.senrigan.core.glossary.SenseGroup(
                        tags,
                        senses.map { (t, gloss) -> io.github.louscmh.senrigan.core.glossary.Sense(t, listOf(io.github.louscmh.senrigan.core.glossary.Rich.of(gloss))) },
                    ))),
                )),
            )

        val headwordEntries by lazy {
            fun tag(label: String, category: String? = null, style: Int? = null) = io.github.louscmh.senrigan.core.glossary.Tag(
                label, category = category,
                style = style?.let { io.github.louscmh.senrigan.core.glossary.Tag.Style(0xFF000000.toInt() or it, 0xFFFFFFFF.toInt()) },
            )
            listOf(
                entry("ついさっき", "ついさっき", listOf(tag("adverb", "partOfSpeech")), emptyList<io.github.louscmh.senrigan.core.glossary.Tag>() to "just now; a moment ago"),
                entry("症状", "しょうじょう", listOf(tag("noun", "partOfSpeech")), emptyList<io.github.louscmh.senrigan.core.glossary.Tag>() to "symptoms; condition (of a patient)"),
                entry(
                    "分かる", "わかる",
                    listOf(
                        tag("5-dan", "partOfSpeech"), tag("expression", "expression"), tag("archaic", "archaism"), tag("name", "name"),
                        tag("news", "frequent"), tag("P", "popular"), tag("dict", "dictionary"), tag("pitch", "pronunciation-dictionary"),
                        tag("usually kana"), tag("other", "made-up"),
                    ),
                    listOf(tag("kana", style = 0xA52A2A), tag("colloquial", style = 0xA52A2A)) to "to understand; to comprehend; to grasp; to see; to get; to follow",
                    listOf(tag("computing", style = 0x800080), tag("Kansai", style = 0x008000), tag("plain")) to "to become clear; to be known",
                ),
                entry("取り締まり役", "とりしまりやく", listOf(tag("noun", "partOfSpeech")), emptyList<io.github.louscmh.senrigan.core.glossary.Tag>() to "company director; board member"),
                entry("風が吹けば桶屋が儲かる", "かぜがふけばおけやがもうかる", listOf(tag("expression", "expression")), emptyList<io.github.louscmh.senrigan.core.glossary.Tag>() to "any event can bring about an effect in an unexpected way"),
                // No tags: the row is just the speaker chip. できごと is spread over 出来事.
                entry("出来事", "できごと", emptyList(), emptyList<io.github.louscmh.senrigan.core.glossary.Tag>() to "incident; affair; happening; event"),
                entry("申し訳ございませんでしたでしょうか", "もうしわけございませんでしたでしょうか", listOf(tag("expression", "expression")), emptyList<io.github.louscmh.senrigan.core.glossary.Tag>() to "I'm very sorry"),
            )
        }

        /** 霜 in 「霜鍔卿」 (synthetic-dialogue): not in any dictionary. */
        val noMatch: PanelData by lazy { panelAt("synthetic-dialogue", 258.0, 599.0) }

        @JvmStatic
        @AfterClass
        fun close() = db.close()
    }
}
