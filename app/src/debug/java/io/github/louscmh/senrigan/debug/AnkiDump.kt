package io.github.louscmh.senrigan.debug

import android.content.Context
import android.database.Cursor
import android.net.Uri
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Debug builds only: dumps AnkiDroid's note types (models) through its content provider
 * (FlashCardsContract, `content://com.ichi2.anki.flashcards`): the note types that fit mining
 * (NoteMapping.score > 0, by field names) in full, for local reference. Every column the provider
 * returns is kept as-is, so nothing depends on guessing column names. The dump is someone's card
 * template: keep it local (design/local/, gitignored), never commit it.
 *
 *     adb shell pm grant io.github.louscmh.senrigan.debug com.ichi2.anki.permission.READ_WRITE_DATABASE
 *     adb shell am broadcast -a io.github.louscmh.senrigan.debug.DUMP_ANKI
 *     adb pull /sdcard/Android/data/io.github.louscmh.senrigan.debug/files/anki/notetypes.json
 *
 * Only note types and templates are read; no notes or cards.
 */
object AnkiDump {
    private val MODELS = Uri.parse("content://com.ichi2.anki.flashcards/models")
    private const val FIELD_SEPARATOR = '\u001f'

    /** Writes `files/anki/notetypes.json` and returns it. */
    fun dump(context: Context): File {
        val resolver = context.contentResolver
        val models = resolver.query(MODELS, null, null, null, null)?.use { rows(it) }
            ?: error("AnkiDroid provider returned no cursor (AnkiDroid API disabled or permission missing?)")
        val withTemplates = models.map { model ->
            val id = model["_id"]?.toString()?.trim('"') ?: error("model without _id: $model")
            val templates = resolver.query(Uri.withAppendedPath(MODELS, "$id/templates"), null, null, null, null)
                ?.use { rows(it) }.orEmpty()
            model to templates
        }
        fun templateName(t: JsonObject) = (t["card_template_name"] ?: t["name"])?.let { (it as? JsonPrimitive)?.content }
        val matches = withTemplates.filter { (model, _) ->
            val name = (model["name"] as? JsonPrimitive)?.content.orEmpty()
            val fields = (model["field_names"] as? JsonPrimitive)?.content.orEmpty().split(FIELD_SEPARATOR)
            io.github.louscmh.senrigan.core.anki.NoteMapping.score(io.github.louscmh.senrigan.core.anki.NoteMapping.detect(name, fields)) > 0
        }

        val out = buildJsonObject {
            put("source", "AnkiDroid FlashCardsContract (content://com.ichi2.anki.flashcards/models)")
            put("matching_note_types", matches.size)
            put("note_types", buildJsonArray {
                for ((model, templates) in matches) add(buildJsonObject {
                    model["name"]?.let { put("name", it) }
                    (model["field_names"] as? JsonPrimitive)?.content?.let { names ->
                        put("fields", JsonArray(names.split(FIELD_SEPARATOR).map(::JsonPrimitive)))
                    }
                    model["css"]?.let { put("css", it) }
                    put("card_types", JsonArray(templates))
                    put("model_columns", JsonObject(model - "css"))
                })
            })
            // Every note type's name and card types, to spot near-matches (no templates or CSS).
            put("all_note_types", buildJsonArray {
                for ((model, templates) in withTemplates) add(buildJsonObject {
                    model["name"]?.let { put("name", it) }
                    put("card_types", JsonArray(templates.mapNotNull { templateName(it)?.let(::JsonPrimitive) }))
                })
            })
        }
        val dir = File(context.getExternalFilesDir("anki"), "").apply { mkdirs() }
        return File(dir, "notetypes.json").apply {
            writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), out) + "\n")
        }
    }

    private fun rows(c: Cursor): List<JsonObject> = buildList {
        while (c.moveToNext()) add(JsonObject(c.columnNames.withIndex().associate { (i, name) -> name to value(c, i) }))
    }

    private fun value(c: Cursor, i: Int): JsonElement = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JsonNull
        Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(c.getLong(i))
        Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(c.getDouble(i))
        Cursor.FIELD_TYPE_BLOB -> JsonPrimitive("<blob ${c.getBlob(i).size} bytes>")
        else -> JsonPrimitive(c.getString(i))
    }
}
