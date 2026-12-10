package io.github.louscmh.senrigan.cli

import io.github.louscmh.senrigan.core.db.SqlCursor
import io.github.louscmh.senrigan.core.db.SqlDriver
import io.github.louscmh.senrigan.core.db.SqlStatement
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** [SqlDriver] over sqlite-jdbc: used by the CLI and by :core tests. The app uses Android's SQLiteDatabase instead. */
class JdbcSqlDriver private constructor(private val conn: Connection) : SqlDriver {
    private var depth = 0

    companion object {
        fun inMemory() = JdbcSqlDriver(DriverManager.getConnection("jdbc:sqlite::memory:"))

        fun file(file: File) = JdbcSqlDriver(DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")).apply {
            // Same settings the Android side will use for a write-rarely, read-often database.
            execute("PRAGMA journal_mode=WAL")
            execute("PRAGMA synchronous=NORMAL")
        }
    }

    override fun execute(sql: String, args: List<Any?>) {
        if (sql.trimStart().startsWith("PRAGMA", ignoreCase = true)) {
            conn.createStatement().use { it.execute(sql) } // PRAGMAs may return a row; plain execute is fine
            return
        }
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, v -> bindValue(ps, i + 1, v) }
            ps.execute()
        }
    }

    override fun <T> query(sql: String, args: List<Any?>, mapper: (SqlCursor) -> T): List<T> =
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, v -> bindValue(ps, i + 1, v) }
            ps.executeQuery().use { rs ->
                val cursor = ResultSetCursor(rs)
                val out = ArrayList<T>()
                while (rs.next()) out += mapper(cursor)
                out
            }
        }

    override fun prepare(sql: String): SqlStatement {
        val ps = conn.prepareStatement(sql)
        return object : SqlStatement {
            override fun bind(index: Int, value: Any?) = bindValue(ps, index, value)
            override fun execute() {
                ps.executeUpdate()
            }
            override fun close() = ps.close()
        }
    }

    override fun <T> transaction(block: () -> T): T {
        if (depth == 0) conn.autoCommit = false
        depth++
        try {
            val result = block()
            depth--
            if (depth == 0) {
                conn.commit()
                conn.autoCommit = true
            }
            return result
        } catch (e: Throwable) {
            depth--
            if (depth == 0) {
                conn.rollback()
                conn.autoCommit = true
            }
            throw e
        }
    }

    override fun close() = conn.close()

    private fun bindValue(ps: PreparedStatement, index: Int, value: Any?) {
        when (value) {
            null -> ps.setObject(index, null)
            is Long -> ps.setLong(index, value)
            is Int -> ps.setLong(index, value.toLong())
            is Double -> ps.setDouble(index, value)
            is Boolean -> ps.setLong(index, if (value) 1 else 0)
            is String -> ps.setString(index, value)
            is ByteArray -> ps.setBytes(index, value)
            else -> throw IllegalArgumentException("Unsupported SQL argument type ${value::class}")
        }
    }

    private class ResultSetCursor(private val rs: ResultSet) : SqlCursor {
        override fun getLong(index: Int): Long = rs.getLong(index + 1)
        override fun getLongOrNull(index: Int): Long? = rs.getLong(index + 1).takeUnless { rs.wasNull() }
        override fun getString(index: Int): String? = rs.getString(index + 1)
        override fun getBlob(index: Int): ByteArray? = rs.getBytes(index + 1)
    }
}
