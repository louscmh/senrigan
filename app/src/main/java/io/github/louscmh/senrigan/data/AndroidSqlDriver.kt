package io.github.louscmh.senrigan.data

import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram
import android.database.sqlite.SQLiteQuery
import io.github.louscmh.senrigan.core.db.SqlCursor
import io.github.louscmh.senrigan.core.db.SqlDriver
import io.github.louscmh.senrigan.core.db.SqlStatement
import java.io.File

/**
 * [SqlDriver] over Android's built-in SQLite (`android.database.sqlite`), the app's counterpart of
 * the CLI's JdbcSqlDriver. `:core`'s SqlDictionaryStore only talks to this interface.
 *
 * Android's `rawQuery` can only bind arguments as strings, which would change how SQLite compares
 * numbers and blobs. Queries therefore go through [SQLiteDatabase.rawQueryWithFactory], whose
 * factory gets the compiled [SQLiteQuery] and binds each argument with its real type.
 */
class AndroidSqlDriver private constructor(private val db: SQLiteDatabase) : SqlDriver {
    companion object {
        fun open(file: File): AndroidSqlDriver {
            file.parentFile?.mkdirs()
            val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY)
            // Same settings as JdbcSqlDriver.file: write-rarely, read-often. WAL lets the overlay
            // read while an import writes.
            db.enableWriteAheadLogging()
            db.execPerConnectionSQL("PRAGMA synchronous=NORMAL", null)
            return AndroidSqlDriver(db)
        }
    }

    override fun execute(sql: String, args: List<Any?>) {
        if (sql.trimStart().startsWith("PRAGMA", ignoreCase = true) && args.isEmpty()) {
            // Some PRAGMAs return a row, which execSQL rejects; run them as a query instead.
            query(sql) { }
            return
        }
        if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args.map(::sqlValue).toTypedArray())
    }

    override fun <T> query(sql: String, args: List<Any?>, mapper: (SqlCursor) -> T): List<T> {
        val factory = SQLiteDatabase.CursorFactory { _, driver, table, query ->
            args.forEachIndexed { i, v -> bind(query, i + 1, v) }
            SQLiteCursor(driver, table, query)
        }
        return db.rawQueryWithFactory(factory, sql, null, "").use { c ->
            val cursor = object : SqlCursor {
                override fun getLong(index: Int) = c.getLong(index)
                override fun getLongOrNull(index: Int) = if (c.isNull(index)) null else c.getLong(index)
                override fun getString(index: Int): String? = if (c.isNull(index)) null else c.getString(index)
                override fun getBlob(index: Int): ByteArray? = if (c.isNull(index)) null else c.getBlob(index)
            }
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out += mapper(cursor)
            out
        }
    }

    override fun prepare(sql: String): SqlStatement {
        val st = db.compileStatement(sql)
        return object : SqlStatement {
            override fun bind(index: Int, value: Any?) = bind(st, index, value)
            override fun execute() = st.execute()
            override fun close() = st.close()
        }
    }

    /**
     * Nested calls join the outer transaction (SQLiteDatabase's own behaviour); a throw anywhere
     * rolls the whole thing back. Non-exclusive, so readers aren't blocked during an import.
     */
    override fun <T> transaction(block: () -> T): T {
        db.beginTransactionNonExclusive()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    override fun close() = db.close()

    private fun sqlValue(v: Any?): Any? = when (v) {
        null, is Long, is Double, is String, is ByteArray -> v
        is Int -> v.toLong()
        is Boolean -> if (v) 1L else 0L
        else -> throw IllegalArgumentException("Unsupported SQL argument type ${v::class}")
    }

    private fun bind(p: SQLiteProgram, index: Int, value: Any?) {
        when (val v = sqlValue(value)) {
            null -> p.bindNull(index)
            is Long -> p.bindLong(index, v)
            is Double -> p.bindDouble(index, v)
            is String -> p.bindString(index, v)
            is ByteArray -> p.bindBlob(index, v)
        }
    }
}
