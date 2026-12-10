package io.github.louscmh.senrigan.data

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MiningLogTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val log get() = MiningLog.get(ApplicationProvider.getApplicationContext())
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Instant = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant()
    private fun word(id: Long, t: Instant, term: String = "語$id") = MinedWord(id, term, "ご", "word", "Game", t)

    @After fun close() = MiningLog.closeForTests()

    @Test fun `add, then undo removes it`() {
        val before = MiningLog.changes.value
        log.add(word(1, at(2026, 12, 10, 9)))
        log.add(word(2, at(2026, 12, 10, 10)))
        assertEquals(listOf(2L, 1L), log.recent().map { it.noteId })
        log.remove(2)
        assertEquals(listOf(1L), log.recent().map { it.noteId })
        assertEquals(before + 3, MiningLog.changes.value)
    }

    @Test fun `recent keeps every field, newest first, limited`() {
        for (i in 1L..7L) log.add(word(100 + i, at(2026, 12, 10, 8 + i.toInt())))
        log.add(MinedWord(200, "分かる", "わかる", "to understand", null, at(2026, 12, 10, 20)))
        val r = log.recent(5)
        assertEquals(5, r.size)
        assertEquals(MinedWord(200, "分かる", "わかる", "to understand", null, at(2026, 12, 10, 20)), r[0])
    }

    @Test fun `days are local days, counted around midnight`() {
        val today = LocalDate.of(2026, 12, 10)
        val times = listOf(
            at(2026, 12, 3, 23, 59), // 8 days ago: out
            at(2026, 12, 4, 0, 1), // the first of the 7 days
            at(2026, 12, 9, 23, 59),
            at(2026, 12, 10, 0, 0),
            at(2026, 12, 10, 12),
            at(2026, 12, 11, 0, 30), // tomorrow (clock change, bad time): out
        )
        assertEquals(listOf(1, 0, 0, 0, 0, 1, 2), MiningLog.dailyCounts(times, today, zone))
    }

    @Test fun `timesSince reads the last 7 local days`() {
        log.add(word(301, at(2026, 12, 3, 23)))
        log.add(word(302, at(2026, 12, 4, 1)))
        log.add(word(303, at(2026, 12, 10, 1)))
        assertEquals(listOf(at(2026, 12, 4, 1), at(2026, 12, 10, 1)), log.timesSince(LocalDate.of(2026, 12, 10), zone).sorted())
    }

    @Test fun `a fresh file has the frozen v1 schema`() {
        val frozen = javaClass.getResource("/schema/mining-log-v1.sql")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("--") }.map { it.trimEnd(';') }
        assertEquals(1, MiningLog.VERSION)
        val actual = log.readableDatabase.rawQuery("SELECT sql FROM sqlite_master WHERE name IN ('mined', 'mined_by_time') ORDER BY type DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        assertEquals(frozen, actual)
    }

    @Test fun `short gloss cuts at a word boundary`() {
        assertEquals("to go; to move", MiningLog.shortGloss("to go;\n to move"))
        val long = "to understand; to comprehend; to grasp; to see; to get; to follow; to become clear"
        val s = MiningLog.shortGloss(long)
        assertEquals("to understand; to comprehend; to grasp; to see; to get…", s)
    }
}
