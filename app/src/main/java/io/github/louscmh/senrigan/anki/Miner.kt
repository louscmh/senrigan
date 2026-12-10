package io.github.louscmh.senrigan.anki

import android.util.Log
import io.github.louscmh.senrigan.data.MinedWord
import io.github.louscmh.senrigan.data.MiningLog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import io.github.louscmh.senrigan.core.anki.MiningNote
import io.github.louscmh.senrigan.settings.DuplicateScope
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import io.github.louscmh.senrigan.core.audio.AudioResult
import io.github.louscmh.senrigan.core.text.Furigana
import io.github.louscmh.senrigan.core.text.Html
import io.github.louscmh.senrigan.core.anki.NoteMapping
import io.github.louscmh.senrigan.core.anki.NoteRole
import io.github.louscmh.senrigan.core.present.EntryView
import io.github.louscmh.senrigan.ocr.OcrDocument
import io.github.louscmh.senrigan.ocr.tap.TapResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Mining: a panel entry + the capture → a note of the mining note type in AnkiDroid (phase 4,
 * milestone 2; values by role per MiningNote, fields per the user's NoteMapping). [draft] builds
 * the editable values (the review page edits them; quick add sends them as they are), [add] sends
 * a draft, [existing] is the duplicate check behind the "mined" state.
 */
class Miner(private val context: Context) {
    val anki = AnkiDroid(context)

    enum class Picture(val label: String) { FULL("Full screen"), CROP("Crop to text"), NONE("No picture") }

    /**
     * The note before it's sent, as the review page edits it: plain text (escaped when the note is
     * built), except [definition], which is HTML. [entry] is null for "Mine anyway" (no match).
     */
    data class Draft(
        val term: String,
        val reading: String,
        val sentence: String,
        /** UTF-16 range of the bold (matched) text in [sentence]; empty = no bold. */
        val bold: IntRange?,
        val definition: String,
        /** The dictionary [definition] came from; null when there's none or it was edited by hand. */
        val definitionFrom: Long?,
        val source: String,
        val tags: List<String>,
        val picture: Picture,
        /** Screenshot area for [Picture.CROP]: the tapped text block plus a margin, in pixels. */
        val cropRect: Rect,
        val capturedAt: Instant,
        val entry: EntryView?,
        /** The word's audio clip, if there is one (stored in Anki as senrigan_<hash>.mp3 on add). */
        val audio: AudioResult.Clip? = null,
        /** The app it was mined in (launcher name), for the mining log. */
        val app: String? = null,
    ) {
        /** The note's values by role (the picture is added when it's stored). */
        fun values(): Map<NoteRole, String> = mapOf(
            NoteRole.TERM to Html.escape(term),
            NoteRole.READING to Html.escape(reading),
            NoteRole.WORD_FURIGANA to if (reading.isEmpty()) Html.escape(term) else Html.escape(Furigana.brackets(term, reading)),
            NoteRole.DEFINITION to definition,
            NoteRole.SENTENCE to (bold?.let { MiningNote.sentence(sentence, it.first, it.last + 1) } ?: Html.escape(sentence)),
            NoteRole.SOURCE to Html.escape(source),
            NoteRole.WORD_AUDIO to "",
            NoteRole.SENTENCE_AUDIO to "",
        )

        /** [sentence] edited: the bold word follows the edit (MiningNote.rebold). */
        fun withSentence(new: String) = copy(sentence = new, bold = bold?.let { MiningNote.rebold(sentence, it.first, it.last + 1, new) })
    }

    /** A note that went in, for the snackbar's Undo. */
    data class Added(val noteId: Long, val deck: String)

    /**
     * The draft for [entry] (null: "Mine anyway", term = the text from the tap, no definition).
     * Values as in MiningNote; the sentence is the whole OCR sentence.
     */
    fun draft(entry: EntryView?, tap: TapResult, doc: OcrDocument, screenshot: Bitmap, foregroundPackage: String?, capturedAt: Instant, noMatchText: String = tap.char): Draft {
        val s = tap.sentence
        val chars = tap.run.chars.subList(s.start, s.end)
        val ms = (tap.matchStart - s.start).coerceIn(0, chars.size)
        val me = (ms + tap.matchLength.coerceAtLeast(1)).coerceAtMost(chars.size)
        val sentence = chars.joinToString("")
        val utf16Start = chars.subList(0, ms).joinToString("").length
        val utf16End = chars.subList(0, me).joinToString("").length
        val game = gameName(foregroundPackage)
        val date = LocalDateTime.ofInstant(capturedAt, ZoneId.systemDefault()).toLocalDate()
        val firstDictionary = entry?.dictionaries?.firstOrNull { !it.glossary.isEmpty }
        val bold = if (entry != null) utf16Start until utf16End
        else sentence.indexOf(noMatchText).takeIf { it >= 0 && noMatchText.isNotEmpty() }?.let { it until it + noMatchText.length }
        return Draft(
            term = entry?.term ?: noMatchText,
            reading = entry?.reading.orEmpty(),
            sentence = sentence,
            bold = bold,
            definition = firstDictionary?.let(MiningNote::definition).orEmpty(),
            definitionFrom = firstDictionary?.id,
            source = listOfNotNull(game?.trim()?.takeIf { it.isNotEmpty() }, date.toString()).joinToString(" · "),
            tags = MiningNote.tags(game),
            picture = SettingsStore.get(context)[Settings.DefaultPicture],
            cropRect = textBlockRect(doc, tap, screenshot.width, screenshot.height),
            capturedAt = capturedAt,
            entry = entry,
            app = game?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** The game's name: the foreground app's launcher label (null if unknown or not visible). */
    fun gameName(packageName: String?): String? {
        if (packageName == null) return null
        return runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrNull()
    }

    /**
     * The picture for [draft], made now (call before the screenshot can be recycled): the full
     * screenshot or the crop, scaled so its long edge is at most [MAX_EDGE] px.
     */
    fun picture(draft: Draft, screenshot: Bitmap): Bitmap? {
        if (draft.picture == Picture.NONE || screenshot.isRecycled) return null
        val r = if (draft.picture == Picture.CROP) draft.cropRect else Rect(0, 0, screenshot.width, screenshot.height)
        val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(r.width(), r.height()))
        // createBitmap returns the screenshot itself for the whole area (it's immutable): never
        // hand that out or recycle it, the overlay is still drawing it. Always return a new bitmap.
        val region = Bitmap.createBitmap(screenshot, r.left, r.top, r.width(), r.height())
        val out = if (scale >= 1f) region.copy(region.config ?: Bitmap.Config.ARGB_8888, false)
        else Bitmap.createScaledBitmap(region, (r.width() * scale).roundToInt(), (r.height() * scale).roundToInt(), true)
        if (region !== screenshot && region !== out) region.recycle()
        return out
    }

    /** Both pictures for the review page (full and crop), cut now while the screenshot is alive. */
    fun pictures(draft: Draft, screenshot: Bitmap): Map<Picture, Bitmap> = buildMap {
        for (p in listOf(Picture.FULL, Picture.CROP)) picture(draft.copy(picture = p), screenshot)?.let { put(p, it) }
    }

    /** The mining note type and its fields (saved, or auto-selected on first use). */
    suspend fun mapping(): NoteMapping = withContext(Dispatchers.IO) { MiningSettings.activeMapping(context, anki) }

    /** Sends [draft] (with [picture], from [picture]; recycled here) to the target deck (MiningSettings.deck). Off the main thread. */
    suspend fun add(draft: Draft, picture: Bitmap?): Added = withContext(Dispatchers.IO) {
        if (!anki.isInstalled) throw AnkiDroid.AnkiException("AnkiDroid isn't installed")
        val mapping = MiningSettings.activeMapping(context, anki)
        val modelId = anki.modelId(mapping.noteType)
        val deck = MiningSettings.deck(context)
        val deckId = anki.deckId(deck)
        val audioValue = draft.audio?.let { clip ->
            val name = MiningNote.audioName(draft.term, draft.reading).substringBeforeLast('.') + "." + clip.extension
            val dir = File(context.cacheDir, "anki-media").apply { mkdirs() }
            val file = File(dir, name)
            try {
                file.writeBytes(clip.bytes)
                "[sound:${anki.addMedia(file, name)}]"
            } finally {
                file.delete()
            }
        }.orEmpty()
        val pictureValue = picture?.let { bitmap ->
            val name = MiningNote.pictureName(LocalDateTime.ofInstant(draft.capturedAt, ZoneId.systemDefault()))
            val dir = File(context.cacheDir, "anki-media").apply { mkdirs() }
            val file = File(dir, name)
            try {
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, it) }
                MiningNote.picture(anki.addMedia(file, name))
            } finally {
                file.delete()
                bitmap.recycle()
            }
        }.orEmpty()
        val fields = mapping.fieldValues(draft.values() + (NoteRole.PICTURE to pictureValue) + (NoteRole.WORD_AUDIO to audioValue))
        val added = Added(anki.addNote(modelId, deckId, fields, draft.tags), deck)
        // The mining log (home screen counts, Recently mined); a failure there never fails the add.
        runCatching { MiningLog.get(context).add(MinedWord(added.noteId, draft.term, draft.reading, gloss(draft), draft.app, Instant.now())) }
            .onFailure { Log.w("Senrigan", "mining log", it) }
        added
    }

    /** Deletes the note, and its row in the mining log (also when the note was already gone). */
    suspend fun undo(added: Added): Boolean = withContext(Dispatchers.IO) {
        runCatching { MiningLog.get(context).remove(added.noteId) }.onFailure { Log.w("Senrigan", "mining log", it) }
        anki.deleteNote(added.noteId)
    }

    /** The log's short gloss: the first sense of the first dictionary with one, else the definition as text. */
    private fun gloss(draft: Draft): String {
        val sense = draft.entry?.dictionaries?.firstOrNull { !it.glossary.isEmpty }?.glossary?.senses?.firstOrNull { it.glosses.isNotEmpty() }
        val text = sense?.glosses?.joinToString("; ") { g -> g.spans.joinToString("") { it.text } }
            ?: android.text.Html.fromHtml(draft.definition, android.text.Html.FROM_HTML_MODE_COMPACT).toString()
        return MiningLog.shortGloss(text)
    }

    /**
     * The duplicate check ("already mined"), in the scope set in Settings › Anki
     * (Settings.DuplicateCheck): a note with this term + reading of a chosen note type (default),
     * of a chosen note type in the target deck, or of any note type with a term field.
     */
    suspend fun existing(term: String, reading: String): AnkiDroid.Existing? = withContext(Dispatchers.IO) {
        if (!anki.isInstalled || !anki.hasPermission) return@withContext null
        runCatching {
            MiningSettings.activeMapping(context, anki) // first use: sets up the note types
            val settings = SettingsStore.get(context)
            val search = when (settings[Settings.DuplicateCheck]) {
                DuplicateScope.NOTE_TYPES -> NoteMapping.duplicateSearch(MiningSettings.configured(context), term, reading)
                DuplicateScope.DECK -> NoteMapping.duplicateSearch(MiningSettings.configured(context), term, reading, deck = settings[Settings.Deck])
                DuplicateScope.COLLECTION -> NoteMapping.duplicateSearch(NoteMapping.collectionMappings(anki.noteTypes()), term, reading)
            } ?: return@runCatching null
            anki.findExisting(search)
        }.getOrNull()
    }

    companion object {
        /** The default target deck, and the one debug tools and test mining use (docs/DEVELOPING.md › Debug builds). */
        const val TEST_DECK = "senrigan-test"
        const val MAX_EDGE = 960
        const val WEBP_QUALITY = 80

        /** The tapped line's block (all its lines), plus a margin, clamped to the screenshot. */
        fun textBlockRect(doc: OcrDocument, tap: TapResult, width: Int, height: Int): Rect {
            val block = doc.blocks[tap.hit.ref.block]
            val points = block.lines.flatMap { it.box.corners() }
            val left = points.minOf { it.first }; val right = points.maxOf { it.first }
            val top = points.minOf { it.second }; val bottom = points.maxOf { it.second }
            val margin = maxOf(24.0, (bottom - top) * 0.25)
            return Rect(
                (left - margin).roundToInt().coerceIn(0, width - 1),
                (top - margin).roundToInt().coerceIn(0, height - 1),
                (right + margin).roundToInt().coerceIn(1, width),
                (bottom + margin).roundToInt().coerceIn(1, height),
            )
        }
    }
}
