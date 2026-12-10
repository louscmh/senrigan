package io.github.louscmh.senrigan.anki

import android.content.Context
import android.util.Log
import io.github.louscmh.senrigan.core.anki.NoteMapping
import io.github.louscmh.senrigan.core.anki.NoteRole
import io.github.louscmh.senrigan.core.anki.SenriganNoteType
import io.github.louscmh.senrigan.settings.Settings
import io.github.louscmh.senrigan.settings.SettingsStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The target deck, the mining note types and their field mappings, on top of the settings store
 * (Settings.Deck, NoteMappings, ActiveNoteType, AnkiSetupVersion).
 *
 * Several note types can be configured: the **active** one gets new cards; all of them count for
 * the duplicate check, so words mined earlier with another note type show as mined. On first
 * setup Senrigan creates its own note type ([SenriganNoteType]) in AnkiDroid and makes it active;
 * a mapping saved before that (an older Senrigan) stays configured.
 */
object MiningSettings {
    /** The deck new cards go to (created in AnkiDroid if it doesn't exist). Default: Miner.TEST_DECK. */
    fun deck(context: Context): String = store(context)[Settings.Deck]

    fun setDeck(context: Context, name: String) { store(context)[Settings.Deck] = name }

    /** Every configured note type's mapping (the active one included). */
    fun configured(context: Context): List<NoteMapping> =
        runCatching { Json.parseToJsonElement(store(context)[Settings.NoteMappings]).jsonArray.mapNotNull(::decode) }
            .getOrNull().orEmpty().distinctBy { it.noteType }

    /** The active mapping, if set up. */
    fun active(context: Context): NoteMapping? {
        val name = store(context)[Settings.ActiveNoteType].ifEmpty { return configured(context).firstOrNull() }
        return configured(context).firstOrNull { it.noteType == name }
    }

    /** Makes [m] the active note type (replacing an older mapping of the same note type). */
    fun setActive(context: Context, m: NoteMapping) {
        val list = listOf(m) + configured(context).filter { it.noteType != m.noteType }
        save(context, list, m.noteType)
    }

    /** Counts [m]'s note type for the duplicate check too (Settings › Anki › note types checked). */
    fun addChecked(context: Context, m: NoteMapping) {
        if (configured(context).any { it.noteType == m.noteType }) return
        save(context, configured(context) + m, active(context)?.noteType)
    }

    /** Stops counting [noteType] for the duplicate check (not the active one). */
    fun remove(context: Context, noteType: String) {
        val active = active(context)?.noteType
        if (noteType == active) return
        save(context, configured(context).filter { it.noteType != noteType }, active)
    }

    private fun save(context: Context, list: List<NoteMapping>, active: String?) {
        val store = store(context)
        store[Settings.NoteMappings] = JsonArray(list.map(::encode)).toString()
        if (active != null) store[Settings.ActiveNoteType] = active
    }

    @Volatile
    private var checkedNoteType = false

    /**
     * The active mapping, setting up on first use: creates the Senrigan note type in AnkiDroid
     * (or updates it to this version's templates, while its version marker is there) and makes it
     * active if nothing was set up yet. Falls back to auto-selecting an existing note type if
     * creating fails. Does AnkiDroid I/O: off the main thread.
     */
    // One caller at a time: two at once (home screen and overlay, or two effects) would both see
    // no Senrigan note type and both create one (AnkiDroid then names the second "Senrigan+").
    @Synchronized
    fun activeMapping(context: Context, anki: AnkiDroid): NoteMapping {
        val store = store(context)
        if (!checkedNoteType || store[Settings.AnkiSetupVersion] < 1) {
            val senrigan = runCatching { ensureSenriganNoteType(anki) }
                .onFailure { Log.w("Senrigan", "couldn't set up the Senrigan note type", it) }
                .getOrNull()
            checkedNoteType = true
            if (store[Settings.AnkiSetupVersion] < 1) {
                val list = configured(context)
                if (senrigan != null) {
                    save(context, listOf(senrigan) + list.filter { it.noteType != senrigan.noteType }, senrigan.noteType)
                } else if (list.isEmpty()) {
                    val auto = NoteMapping.autoSelect(anki.noteTypes())
                        ?: throw AnkiDroid.AnkiException("Couldn't create Senrigan's note type, and no note type in AnkiDroid has fields for mining. Pick one in Senrigan's settings.")
                    save(context, listOf(auto), auto.noteType)
                }
                store[Settings.AnkiSetupVersion] = 1
            }
        }
        return active(context) ?: throw AnkiDroid.AnkiException("No mining note type set. Pick one in Senrigan's settings.")
    }

    /** The Senrigan note type exists (created if not) and is up to date; its mapping from its actual fields. */
    private fun ensureSenriganNoteType(anki: AnkiDroid): NoteMapping {
        val t = SenriganNoteType
        val existing = anki.noteType(t.NAME)
        if (existing == null) {
            anki.createNoteType(t.NAME, t.FIELDS, t.CSS, t.CARD_NAME, t.FRONT, t.BACK)
        } else {
            val version = t.versionOf(existing.second)
            if (version != null && version < t.VERSION) anki.updateNoteType(existing.first, t.CSS, t.CARD_NAME, t.FRONT, t.BACK)
        }
        val fields = anki.noteTypes().firstOrNull { it.first == t.NAME }?.second ?: t.FIELDS
        return NoteMapping.detect(t.NAME, fields)
    }

    private fun store(context: Context) = SettingsStore.get(context)

    private fun encode(m: NoteMapping): JsonElement = JsonObject(mapOf(
        "noteType" to JsonPrimitive(m.noteType),
        "fields" to JsonArray(m.fields.map(::JsonPrimitive)),
        "roles" to JsonObject(m.roles.map { (role, field) -> role.name to JsonPrimitive(field) }.toMap()),
    ))

    private fun decode(e: JsonElement): NoteMapping? = runCatching {
        val o = e.jsonObject
        NoteMapping(
            noteType = o.getValue("noteType").jsonPrimitive.content,
            fields = o.getValue("fields").jsonArray.map { it.jsonPrimitive.content },
            roles = o.getValue("roles").jsonObject.mapNotNull { (k, v) ->
                NoteRole.entries.firstOrNull { it.name == k }?.let { it to v.jsonPrimitive.content }
            }.toMap(),
        )
    }.getOrNull()
}
