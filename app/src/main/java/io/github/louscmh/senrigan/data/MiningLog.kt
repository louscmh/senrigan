package io.github.louscmh.senrigan.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One word Senrigan sent to AnkiDroid. */
data class MinedWord(
    val noteId: Long,
    val term: String,
    val reading: String,
    /** The first gloss, plain text, cut to about 60 characters ("" when there's no definition). */
    val gloss: String,
    /** The app it was mined in (its launcher name); null if unknown. */
    val source: String?,
    val minedAt: Instant,
)

/**
 * The mining log (design/theme.md › Mining log): a row for every note Senrigan adds to AnkiDroid,
 * removed again on Undo. It feeds the home screen's counts and "Recently mined". It records
 * Senrigan's own adds and undos only: notes edited or deleted later in AnkiDroid stay as they were.
 *
 * Its own small SQLite file (`mining-log.db`), apart from the dictionaries. Like the dictionary
 * store, **schema changes are migrations, never resets**: bump [VERSION], add a step to
 * [MIGRATIONS] that keeps the rows, freeze the old DDL in `app/src/test/resources/schema/` and test
 * the step (MiningLogTest).
 *
 * The service (adds, undos) and the app's screens run in one process, so [changes] tells open
 * screens to re-read.
 */
class MiningLog private constructor(context: Context) : SQLiteOpenHelper(context, FILE, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        for (sql in SCHEMA) db.execSQL(sql)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (v in oldVersion until newVersion) {
            val step = MIGRATIONS[v] ?: error("No mining log migration from version $v")
            step(db)
        }
    }

    fun add(word: MinedWord) {
        writableDatabase.insertWithOnConflict(
            "mined", null,
            ContentValues().apply {
                put("note_id", word.noteId)
                put("term", word.term)
                put("reading", word.reading)
                put("gloss", word.gloss)
                put("source", word.source)
                put("mined_at", word.minedAt.toEpochMilli())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        changed()
    }

    fun remove(noteId: Long) {
        writableDatabase.delete("mined", "note_id = ?", arrayOf(noteId.toString()))
        changed()
    }

    /** Newest first; [limit] null = all. */
    fun recent(limit: Int? = null): List<MinedWord> =
        readableDatabase.query("mined", COLUMNS, null, null, null, null, "mined_at DESC, note_id DESC", limit?.toString()).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    MinedWord(
                        c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                        if (c.isNull(4)) null else c.getString(4), Instant.ofEpochMilli(c.getLong(5)),
                    ),
                )
            }
        }

    /** When each word of the last [days] days (local time) was mined, for [dailyCounts]. */
    fun timesSince(today: LocalDate, zone: ZoneId, days: Int = 7): List<Instant> {
        val from = today.minusDays(days - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
        return readableDatabase.query("mined", arrayOf("mined_at"), "mined_at >= ?", arrayOf(from.toString()), null, null, null).use { c ->
            buildList { while (c.moveToNext()) add(Instant.ofEpochMilli(c.getLong(0))) }
        }
    }

    private fun changed() { changesFlow.value++ }

    companion object {
        const val FILE = "mining-log.db"
        const val VERSION = 1

        /** The current schema (version [VERSION]); frozen copies in app/src/test/resources/schema/. */
        val SCHEMA = listOf(
            "CREATE TABLE mined (note_id INTEGER PRIMARY KEY, term TEXT NOT NULL, reading TEXT NOT NULL, " +
                "gloss TEXT NOT NULL, source TEXT, mined_at INTEGER NOT NULL)",
            "CREATE INDEX mined_by_time ON mined (mined_at)",
        )

        /** Upgrade steps: MIGRATIONS[n] takes the file from version n to n + 1. None yet. */
        val MIGRATIONS: Map<Int, (SQLiteDatabase) -> Unit> = emptyMap()

        private val COLUMNS = arrayOf("note_id", "term", "reading", "gloss", "source", "mined_at")

        private val changesFlow = MutableStateFlow(0)
        /** Bumped on every add and remove. */
        val changes: StateFlow<Int> get() = changesFlow

        @Volatile private var instance: MiningLog? = null
        fun get(context: Context): MiningLog = instance ?: synchronized(this) {
            instance ?: MiningLog(context.applicationContext).also { instance = it }
        }

        /** Tests: forget the open file (Robolectric gives every test a fresh app). */
        @androidx.annotation.VisibleForTesting
        internal fun closeForTests() = synchronized(this) { instance?.close(); instance = null }

        /** Words per day for the [days] days up to [today], oldest first. */
        fun dailyCounts(times: List<Instant>, today: LocalDate, zone: ZoneId, days: Int = 7): List<Int> {
            val first = today.minusDays(days - 1L)
            val counts = IntArray(days)
            for (t in times) {
                val d = t.atZone(zone).toLocalDate()
                if (d < first || d > today) continue
                counts[(d.toEpochDay() - first.toEpochDay()).toInt()]++
            }
            return counts.toList()
        }

        /** [text] on one line, cut at a word boundary to about [max] characters. */
        fun shortGloss(text: String, max: Int = 60): String {
            val one = text.replace(Regex("\\s+"), " ").trim()
            if (one.length <= max) return one
            val cut = one.take(max)
            // At a gloss boundary if there's one past halfway, else between words.
            val at = cut.lastIndexOfAny(charArrayOf(';', ',')).takeIf { it > max / 2 }
                ?: cut.lastIndexOf(' ').takeIf { it > max / 2 } ?: max
            return cut.take(at).trimEnd(' ', ';', ',') + "…"
        }
    }
}
