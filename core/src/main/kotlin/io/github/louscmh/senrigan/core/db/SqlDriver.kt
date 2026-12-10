package io.github.louscmh.senrigan.core.db

/**
 * The small slice of SQLite that the dictionary store needs.
 *
 * `:core` can't depend on Android, so the store is written against this interface instead.
 * Implementations: a JDBC/sqlite-jdbc driver for JVM tests, and (phase 3) a thin wrapper
 * around Android's `SQLiteDatabase` in the app. Arguments may be `Long`, `Int`, `Double`,
 * `String`, `Boolean`, `ByteArray` (BLOB) or `null`.
 */
interface SqlDriver : AutoCloseable {
    fun execute(sql: String, args: List<Any?> = emptyList())

    fun <T> query(sql: String, args: List<Any?> = emptyList(), mapper: (SqlCursor) -> T): List<T>

    /** A reusable statement for bulk inserts; bind with 1-based indexes, then [SqlStatement.execute]. */
    fun prepare(sql: String): SqlStatement

    /** Runs [block] in a transaction. Nested calls join the outer transaction; a throw rolls back. */
    fun <T> transaction(block: () -> T): T
}

/** Read access to the current row; column indexes are 0-based, like Android's `Cursor`. */
interface SqlCursor {
    fun getLong(index: Int): Long
    fun getLongOrNull(index: Int): Long?
    fun getString(index: Int): String?
    fun getBlob(index: Int): ByteArray?
}

interface SqlStatement : AutoCloseable {
    fun bind(index: Int, value: Any?)
    fun execute()
}

/** Binds [args] positionally (1-based) and executes. */
fun SqlStatement.execute(vararg args: Any?) {
    args.forEachIndexed { i, v -> bind(i + 1, v) }
    execute()
}
