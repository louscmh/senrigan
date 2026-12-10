package io.github.louscmh.senrigan.anki

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

/**
 * AnkiDroid through its content provider (FlashCardsContract, `content://com.ichi2.anki.flashcards`),
 * without the API library: models, decks, notes, cards and media. Every call does I/O against
 * AnkiDroid's collection, so call it off the main thread.
 *
 * Column and URI names follow AnkiDroid's FlashCardsContract (api/, LGPL-3.0); the add-note flow
 * (insert the note, then move its cards into the deck) follows its AddContentApi.addNote.
 */
class AnkiDroid(private val context: Context) {
    class AnkiException(message: String) : Exception(message)

    /** A note found by the duplicate search, and the deck its first card is in. */
    data class Existing(val noteId: Long, val deckName: String?)

    val isInstalled: Boolean
        get() = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    private val resolver get() = context.contentResolver

    /** Every note type in the collection: name and field names, in collection order. */
    fun noteTypes(): List<Pair<String, List<String>>> =
        resolver.query(MODELS, arrayOf("_id", "name", "field_names"), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(1) to c.getString(2).orEmpty().split(FIELD_SEPARATOR)) }
        } ?: throw AnkiException("AnkiDroid returned no note types")

    fun modelId(name: String): Long =
        resolver.query(MODELS, arrayOf("_id", "name"), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) return c.getLong(0)
            null
        } ?: throw AnkiException("Note type \"$name\" not found in AnkiDroid")

    /** A note type's id and CSS, or null if there's none with that name. */
    fun noteType(name: String): Pair<Long, String>? =
        resolver.query(MODELS, arrayOf("_id", "name", "css"), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) return c.getLong(0) to c.getString(2).orEmpty()
            null
        }

    /**
     * Creates a note type with one card type (AnkiDroid's AddContentApi.addNewCustomModel: insert
     * the model, then set its template). Returns its id.
     */
    fun createNoteType(name: String, fields: List<String>, css: String, cardName: String, front: String, back: String): Long {
        val values = ContentValues().apply {
            put("name", name)
            put("field_names", fields.joinToString(FIELD_SEPARATOR))
            put("num_cards", 1)
            put("css", css)
            put("sort_field_index", 0)
        }
        val uri = resolver.insert(MODELS, values) ?: throw AnkiException("AnkiDroid didn't create the note type \"$name\"")
        val id = uri.lastPathSegment?.toLongOrNull() ?: throw AnkiException("AnkiDroid returned no note type id")
        setTemplate(id, 0, cardName, front, back)
        return id
    }

    /** Replaces a note type's CSS and its first card type's templates (Senrigan's own type, on a new version). */
    fun updateNoteType(id: Long, css: String, cardName: String, front: String, back: String) {
        resolver.update(Uri.withAppendedPath(MODELS, id.toString()), ContentValues().apply { put("css", css) }, null, null)
        setTemplate(id, 0, cardName, front, back)
    }

    private fun setTemplate(modelId: Long, ord: Int, name: String, front: String, back: String) {
        val values = ContentValues().apply {
            put("card_template_name", name)
            put("question_format", front)
            put("answer_format", back)
        }
        resolver.update(Uri.withAppendedPath(MODELS, "$modelId/templates/$ord"), values, null, null)
    }

    /** Every deck's name, in AnkiDroid's order ("Parent::Child" for subdecks). */
    fun deckNames(): List<String> =
        resolver.query(DECKS, arrayOf("deck_id", "deck_name"), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(1)) }
        } ?: throw AnkiException("AnkiDroid returned no decks")

    /** The deck's id, creating the deck if it doesn't exist. */
    fun deckId(name: String): Long {
        resolver.query(DECKS, arrayOf("deck_id", "deck_name"), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) return c.getLong(0)
        }
        val uri = resolver.insert(DECKS, ContentValues().apply { put("deck_name", name) })
            ?: throw AnkiException("Couldn't create the deck \"$name\"")
        return uri.lastPathSegment?.toLongOrNull() ?: throw AnkiException("AnkiDroid returned no deck id")
    }

    private fun deckName(id: Long): String? =
        resolver.query(DECKS, arrayOf("deck_id", "deck_name"), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getLong(0) == id) return c.getString(1)
            null
        }

    /** Adds a note and moves its cards into [deckId]. Returns the note id. */
    fun addNote(modelId: Long, deckId: Long, fields: List<String>, tags: List<String>): Long {
        val values = ContentValues().apply {
            put("mid", modelId)
            put("flds", fields.joinToString(FIELD_SEPARATOR))
            put("tags", tags.joinToString(" "))
        }
        val noteUri = resolver.insert(NOTES, values) ?: throw AnkiException("AnkiDroid didn't add the note")
        val noteId = noteUri.lastPathSegment?.toLongOrNull() ?: throw AnkiException("AnkiDroid returned no note id")
        // New cards go to the note type's default deck; move each into the target deck.
        val cards = Uri.withAppendedPath(noteUri, "cards")
        val ords = resolver.query(cards, arrayOf("ord"), null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getInt(0)) }
        }.orEmpty()
        for (ord in ords) {
            resolver.update(Uri.withAppendedPath(cards, ord.toString()), ContentValues().apply { put("deck_id", deckId) }, null, null)
        }
        return noteId
    }

    /** Replaces a note's fields (all of them, in the note type's order). */
    fun updateNoteFields(noteId: Long, fields: List<String>): Boolean =
        resolver.update(Uri.withAppendedPath(NOTES, noteId.toString()), ContentValues().apply { put("flds", fields.joinToString(FIELD_SEPARATOR)) }, null, null) > 0

    /** Undo: removes the note (and its cards). */
    fun deleteNote(noteId: Long): Boolean = resolver.delete(Uri.withAppendedPath(NOTES, noteId.toString()), null, null) > 0

    /**
     * The first note matching an Anki search ([io.github.louscmh.senrigan.core.anki.NoteMapping.duplicateSearch]),
     * anywhere in the collection, with the deck of its first card; null if none.
     */
    fun findExisting(search: String): Existing? {
        val noteId = resolver.query(NOTES, arrayOf("_id"), search, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        } ?: return null
        val deckId = resolver.query(Uri.withAppendedPath(NOTES, "$noteId/cards"), arrayOf("deck_id"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }
        return Existing(noteId, deckId?.let(::deckName))
    }

    /** Notes matching an Anki search: id and fields (debug tools; the panel uses [findExisting]). */
    fun notes(search: String): List<Pair<Long, List<String>>> =
        resolver.query(NOTES, arrayOf("_id", "flds"), search, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1).orEmpty().split(FIELD_SEPARATOR)) }
        }.orEmpty()

    /**
     * Copies [file] into AnkiDroid's media folder as [preferredName] (AnkiDroid may rename it to
     * avoid a clash) and returns the stored file name, for `<img src>` / `[sound:]`.
     */
    fun addMedia(file: File, preferredName: String): String {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        context.grantUriPermission(PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            val values = ContentValues().apply {
                put("file_uri", uri.toString())
                put("preferred_name", preferredName.substringBeforeLast('.'))
            }
            val result = resolver.insert(MEDIA, values) ?: throw AnkiException("AnkiDroid didn't store the media file ${file.name}")
            return result.lastPathSegment ?: preferredName
        } finally {
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    companion object {
        const val PACKAGE = "com.ichi2.anki"
        const val PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
        private const val AUTHORITY = "content://com.ichi2.anki.flashcards"
        private val MODELS = Uri.parse("$AUTHORITY/models")
        private val DECKS = Uri.parse("$AUTHORITY/decks")
        private val NOTES = Uri.parse("$AUTHORITY/notes")
        private val MEDIA = Uri.parse("$AUTHORITY/media")
        private const val FIELD_SEPARATOR = "\u001f"
    }
}
