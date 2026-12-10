package io.github.louscmh.senrigan.core

import io.github.louscmh.senrigan.core.dict.DictionaryImporter
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.lookup.LookupResult
import io.github.louscmh.senrigan.core.lookup.TermLookup
import io.github.louscmh.senrigan.cli.JdbcSqlDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.time.measureTimedValue

/**
 * Runs only when SENRIGAN_JMDICT and/or SENRIGAN_JITENDEX point at real Yomitan zips.
 * SENRIGAN_FREQ optionally adds a Yomitan frequency dictionary (e.g. JPDB) for ranking:
 *
 *   SENRIGAN_JMDICT=~/dicts/JMdict_english.zip SENRIGAN_JITENDEX=~/dicts/jitendex-yomitan.zip \
 *   SENRIGAN_FREQ=~/dicts/JPDB.zip ./gradlew :core:integrationTest
 *
 * Reports import time, database size (with a per-table breakdown) and lookup latency
 * (median / p95 over 100 lookups), with and without frequency ranking.
 */
class RealDictionaryIntegrationTest {
    @TempDir
    lateinit var tmp: File

    private fun env(name: String): File? = System.getenv(name)?.takeIf { it.isNotBlank() }?.let(::File)?.also {
        require(it.isFile) { "$name=$it is not a file" }
    }

    @Test
    fun `import and look up real dictionaries`() {
        val jmdictZip = env("SENRIGAN_JMDICT")
        val jitendexZip = env("SENRIGAN_JITENDEX")
        val freqZip = env("SENRIGAN_FREQ")
        assumeTrue(jmdictZip != null || jitendexZip != null, "Set SENRIGAN_JMDICT and/or SENRIGAN_JITENDEX to run")

        val dbFile = File(tmp, "dictionaries.db")
        JdbcSqlDriver.file(dbFile).use { db ->
            val store = SqlDictionaryStore(db)
            val importer = DictionaryImporter(store)

            fun import(label: String, zip: File): DictionaryInfo {
                val (info, took) = measureTimedValue { importer.import(zip) }
                report(
                    "import $label: '${info.title}' rev ${info.index.revision} — ${info.termCount} terms, " +
                        "${info.termMetaCount} meta, ${info.tagCount} tags in ${took.inWholeMilliseconds} ms " +
                        "(zip ${mb(zip.length())})",
                )
                return info
            }

            val dictionaries = listOfNotNull(
                jmdictZip?.let { import("JMdict", it) },
                jitendexZip?.let { import("Jitendex", it) },
            )
            val freq = freqZip?.let { import("frequency", it) }
            if (freq != null) {
                assertTrue(freq.termMetaCount > 0) { "frequency dictionary has no term meta" }
                report("frequency dictionary mode: ${freq.index.frequencyMode ?: "(unset → rank-based)"}")
            }

            // Re-import must replace, not duplicate.
            dictionaries.first().let { first ->
                val zip = jmdictZip ?: jitendexZip!! // same order as `dictionaries`
                val (again, took) = measureTimedValue { importer.import(zip) }
                assertEquals(first.id, again.id)
                assertEquals(first.termCount, again.termCount)
                assertEquals(dictionaries.size + (if (freq != null) 1 else 0), store.dictionaries().size)
                report("re-import '${again.title}' (replace) in ${took.inWholeMilliseconds} ms")
            }

            reportSize(db, dbFile, "after re-import")
            val (_, compactTook) = measureTimedValue { store.compact() }
            reportSize(db, dbFile, "after compact (${compactTook.inWholeMilliseconds} ms)")
            reportBreakdown(db)

            val lookup = TermLookup(store)
            val titles = dictionaries.map { it.title }.toSet()

            fun check(text: String, index: Int, term: String, reading: String? = null): LookupResult {
                val r = lookup.lookup(text, index)
                assertTrue(r.groups.isNotEmpty()) { "no results for $text@$index" }
                val top = r.groups.first()
                assertEquals(term, top.term) { "$text@$index → ${r.groups.take(5).map { "${it.term}【${it.reading}】" }}" }
                if (reading != null) assertEquals(reading, top.reading)
                // Both dictionaries contribute definitions to the group when both are loaded.
                assertEquals(titles, top.dictionaries.map { it.dictionaryTitle }.toSet()) { "dictionaries for $term" }
                report(
                    "lookup $text@$index → ${top.term}【${top.reading}】 len=${r.matchLength} freq=${top.frequency} " +
                        "chains=${top.inflectionChains} dicts=${top.dictionaries.map { "${it.dictionaryTitle}×${it.definitions.size}" }}",
                )
                return r
            }

            fun checkAll() {
                check("食べさせられなかった", 0, "食べる", "たべる")
                check("日本語を勉強しています", 0, "日本語", "にほんご")
                check("日本語を勉強しています", 4, "勉強", "べんきょう")
                check("本を読んでいた", 2, "読む", "よむ")
                check("高くない", 0, "高い", "たかい")
            }

            // 行って is also the te-form of 行う. Real JMdict scores 行う (news1) above 行く, so without a
            // frequency dictionary Yomitan's ranking puts 行う first; with one, 行く should win.
            fun checkIku(): List<String> {
                val r = lookup.lookup("昨日、行っちゃったよ", 3)
                assertEquals("行っちゃった".length, r.matchLength)
                val top3 = r.groups.take(3)
                val iku = top3.firstOrNull { it.term == "行く" && it.reading == "いく" }
                assertTrue(iku != null) { "行く not in top 3: ${top3.map { "${it.term}【${it.reading}】" }}" }
                assertTrue(listOf("-ちゃう", "-た") in iku!!.inflectionChains)
                return top3.map { "${it.term}【${it.reading}】 freq=${it.frequency}" }
            }

            report("--- ranking without a frequency dictionary ---")
            checkAll()
            report("lookup 行っちゃった → ${checkIku()}")
            val plain = benchmark(lookup)
            report("lookup latency (no frequency) over 100 lookups: $plain")

            if (freq != null) {
                lookup.frequencyDictionaryId = freq.id
                report("--- ranking with frequency dictionary '${freq.title}' ---")
                checkAll()
                val top = checkIku()
                report("lookup 行っちゃった → $top")
                assertTrue(top.first().startsWith("行く【いく】")) { "with frequencies 行く should rank first: $top" }
                report("lookup latency (with frequency) over 100 lookups: ${benchmark(lookup)}")
            }
        }
    }

    private fun reportSize(db: JdbcSqlDriver, dbFile: File, label: String) {
        db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        val pageSize = db.query("PRAGMA page_size") { it.getLong(0) }.single()
        val free = db.query("PRAGMA freelist_count") { it.getLong(0) }.single()
        report("database size $label: ${mb(dbFile.length())} (${mb(free * pageSize)} free pages)")
    }

    /** Per-table/index sizes via SQLite's dbstat virtual table, plus stored glossary bytes per dictionary. */
    private fun reportBreakdown(db: JdbcSqlDriver) {
        runCatching {
            db.query("SELECT name, SUM(pgsize) FROM dbstat GROUP BY name ORDER BY 2 DESC") { it.getString(0) to it.getLong(1) }
        }.onSuccess { rows ->
            report("size by table/index: " + rows.filter { it.second > 1024 * 1024 }.joinToString { "${it.first} ${mb(it.second)}" })
        }.onFailure { report("size breakdown unavailable (dbstat not compiled in): ${it.message}") }

        db.query(
            "SELECT d.title, SUM(LENGTH(t.glossary)) FROM terms t JOIN dictionaries d ON d.id = t.dict_id GROUP BY d.id",
        ) { it.getString(0) to it.getLong(1) }
            .forEach { (title, bytes) -> report("stored glossary bytes '$title': ${mb(bytes)}") }
    }

    private fun benchmark(lookup: TermLookup): String {
        // Game-dialogue-ish lines; tap positions cycle through each line.
        val lines = listOf(
            "お前はもう逃げられないぞ。覚悟しろ！",
            "昨日、学校に行っちゃったんだけど、誰もいなかった。",
            "この剣を使えば、魔王を倒せるかもしれない。",
            "食べさせられなかったのは、本当に残念だった。",
            "ここから先は危険だから、気をつけてください。",
            "彼女は笑いながら、手紙を読んでいた。",
            "もう少し待っていれば、きっと助けが来るはずだ。",
            "そんなこと、言われなくても分かってるよ。",
        )
        val taps = lines.flatMap { line -> line.indices.filter { line[it] !in "、。！？" }.map { line to it } }
        val sample = (0 until 100).map { taps[(it * 7) % taps.size] }

        repeat(20) { lookup.lookup(sample[it].first, sample[it].second) } // JIT / page-cache warm-up

        val timesMs = sample.map { (line, i) ->
            val start = System.nanoTime()
            lookup.lookup(line, i)
            (System.nanoTime() - start) / 1_000_000.0
        }.sorted()
        val median = (timesMs[49] + timesMs[50]) / 2
        val p95 = timesMs[94]
        return "median %.2f ms, p95 %.2f ms, max %.2f ms".format(median, p95, timesMs.last())
    }

    private fun mb(bytes: Long) = "%.1f MB".format(bytes / (1024.0 * 1024.0))

    private fun report(line: String) = println("[senrigan] $line")
}
