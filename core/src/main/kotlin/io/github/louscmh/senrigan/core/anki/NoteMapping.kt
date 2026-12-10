package io.github.louscmh.senrigan.core.anki

/**
 * The mining note type (a setting) and which of its fields gets which [NoteRole]. Fields without
 * a role are left empty; a role without a field isn't sent.
 */
data class NoteMapping(val noteType: String, val fields: List<String>, val roles: Map<NoteRole, String>) {
    /** Values for every field of the note type, in order, from values by role. */
    fun fieldValues(values: Map<NoteRole, String>): List<String> =
        fields.map { field -> roles.entries.firstOrNull { it.value == field }?.let { values[it.key] }.orEmpty() }

    /**
     * Anki search for notes of this type with the same term and reading, anywhere in the
     * collection (the "mined" state; its scope becomes a setting in phase 5). Quotes, backslashes
     * and Anki's wildcards (`*`, `_`) in names and values are escaped so they match literally.
     * Null when the mapping has no term field.
     */
    fun duplicateSearch(term: String, reading: String): String? {
        val termField = roles[NoteRole.TERM] ?: return null
        val parts = mutableListOf("\"note:${escape(noteType)}\"", "\"${escape(termField)}:${escape(term)}\"")
        roles[NoteRole.READING]?.let { parts += "\"${escape(it)}:${escape(reading)}\"" }
        return parts.joinToString(" ")
    }

    companion object {
        /**
         * The duplicate search over several note types (every configured one: the mining type
         * and others the user mined with before), joined with OR. Null if none has a term field.
         */
        fun duplicateSearch(mappings: List<NoteMapping>, term: String, reading: String, deck: String? = null): String? {
            val searches = mappings.distinctBy { it.noteType }.mapNotNull { it.duplicateSearch(term, reading) }
            val any = when (searches.size) {
                0 -> return null
                1 -> searches.single()
                else -> searches.joinToString(" OR ") { "($it)" }
            }
            // Only in [deck] (and its subdecks, as Anki's deck: search does).
            return if (deck == null) any else "\"deck:${escape(deck)}\" ($any)"
        }

        /**
         * "Whole collection" (Settings › Anki › already mined): every note type in the collection
         * whose fields have a term (by name, [detect]), searched by its own term and reading fields.
         */
        fun collectionMappings(noteTypes: List<Pair<String, List<String>>>): List<NoteMapping> =
            noteTypes.map { (name, fields) -> detect(name, fields) }.filter { NoteRole.TERM in it.roles }

        /**
         * Field name → role, by common names (case, spaces, underscores and dashes ignored), for
         * auto-selecting a note type on first setup. Each field gets at most one role and each
         * role at most one field (the first that fits).
         */
        private val NAMES: List<Pair<NoteRole, Set<String>>> = listOf(
            NoteRole.TERM to setOf("word", "expression", "term", "vocab", "vocabulary", "targetword"),
            NoteRole.WORD_FURIGANA to setOf("wordfurigana", "expressionfurigana", "termfurigana", "vocabfurigana", "furigana"),
            NoteRole.READING to setOf("reading", "kana", "wordreading", "expressionreading"),
            NoteRole.DEFINITION to setOf("definition", "meaning", "glossary", "gloss", "english", "definitions", "meanings"),
            NoteRole.SENTENCE to setOf("sentence", "example", "context", "examplesentence"),
            NoteRole.PICTURE to setOf("picture", "image", "screenshot", "photo"),
            NoteRole.WORD_AUDIO to setOf("wordaudio", "audio", "vocabaudio", "termaudio", "expressionaudio"),
            NoteRole.SENTENCE_AUDIO to setOf("sentenceaudio", "sentencesound", "exampleaudio"),
            NoteRole.SOURCE to setOf("source", "game"),
        )

        private fun normalise(name: String) = name.lowercase().filterNot { it == ' ' || it == '_' || it == '-' }

        /** Roles for a note type's [fields], guessed from their names. */
        fun detect(noteType: String, fields: List<String>): NoteMapping {
            val roles = linkedMapOf<NoteRole, String>()
            for ((role, names) in NAMES) {
                fields.firstOrNull { f -> normalise(f) in names && f !in roles.values }?.let { roles[role] = it }
            }
            return NoteMapping(noteType, fields, roles)
        }

        /** How well a mapping fits mining: one point per role, and the core roles must be there. */
        fun score(m: NoteMapping): Int {
            if (NoteRole.TERM !in m.roles || (NoteRole.SENTENCE !in m.roles && NoteRole.DEFINITION !in m.roles)) return 0
            return m.roles.size
        }

        /**
         * First setup: the note type that fits best ([score]), or null if none has at least a
         * term and a sentence or definition field. Ties keep the collection's order.
         */
        fun autoSelect(noteTypes: List<Pair<String, List<String>>>): NoteMapping? =
            noteTypes.map { (name, fields) -> detect(name, fields) }
                .filter { score(it) > 0 }
                .maxByOrNull { score(it) }

        private fun escape(s: String): String = buildString {
            for (c in s) {
                if (c == '\\' || c == '"' || c == '*' || c == '_') append('\\')
                append(c)
            }
        }
    }
}
