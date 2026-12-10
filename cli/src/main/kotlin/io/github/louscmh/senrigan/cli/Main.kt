package io.github.louscmh.senrigan.cli

import io.github.louscmh.senrigan.core.dict.DictionaryImporter
import io.github.louscmh.senrigan.core.dict.DictionaryInfo
import io.github.louscmh.senrigan.core.dict.SqlDictionaryStore
import io.github.louscmh.senrigan.core.lookup.TermLookup
import kotlinx.serialization.json.JsonArray
import java.io.File
import java.io.PrintStream
import kotlin.system.exitProcess
import kotlin.time.measureTimedValue

private const val USAGE = """senrigan-cli — dictionary tools over :core

  senrigan-cli import <db> <zip>...        import (or replace) Yomitan dictionaries, then compact
  senrigan-cli list <db>                   print the dictionaries as a JSON array
  senrigan-cli lookup <db> [--freq auto|<title>]
                                          read lookup requests (JSON lines) from stdin, write
                                          results (JSON lines) to stdout; see LookupProtocol.
                                          --freq auto uses the first frequency-only dictionary.
  senrigan-cli card <db> <term> [reading]  print the card fields Senrigan would mine for a word
                                          (word furigana, definition HTML), to compare cards
"""

fun main(args: Array<String>) {
    // Japanese in JSON output must survive whatever locale the shell has.
    val out = PrintStream(System.out, true, "UTF-8")
    val code = try {
        run(args.toList(), out)
    } catch (e: IllegalArgumentException) {
        System.err.println("error: ${e.message}\n\n$USAGE")
        64
    }
    exitProcess(code)
}

fun run(args: List<String>, out: PrintStream): Int {
    require(args.size >= 2) { "missing command or database" }
    val (command, dbPath) = args
    val rest = args.drop(2)
    JdbcSqlDriver.file(File(dbPath)).use { db ->
        val store = SqlDictionaryStore(db)
        when (command) {
            "import" -> {
                require(rest.isNotEmpty()) { "import needs at least one zip" }
                val importer = DictionaryImporter(store)
                for (zip in rest) {
                    val (info, took) = measureTimedValue { importer.import(File(zip)) }
                    System.err.println("imported '${info.title}' (${info.termCount} terms, ${info.termMetaCount} meta) in ${took.inWholeMilliseconds} ms")
                }
                store.compact()
                out.println(JsonArray(store.dictionaries().map(LookupProtocol::dictionaryJson)))
            }
            "list" -> out.println(JsonArray(store.dictionaries().map(LookupProtocol::dictionaryJson)))
            "lookup" -> {
                val lookup = TermLookup(store)
                lookup.frequencyDictionaryId = frequencyDictionary(store.dictionaries(), rest)?.id
                val protocol = LookupProtocol(lookup)
                val reader = System.`in`.bufferedReader(Charsets.UTF_8)
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    out.println(protocol.handle(line))
                    out.flush()
                }
            }
            "card" -> {
                val term = rest.getOrNull(0) ?: throw IllegalArgumentException("card needs a term")
                val reading = rest.getOrNull(1)
                val groups = TermLookup(store).lookup(term).groups.filter { it.term == term && (reading == null || it.reading == reading) }
                val entry = groups.firstOrNull()?.let { io.github.louscmh.senrigan.core.present.EntryPresenter(store).present(it) }
                    ?: throw IllegalArgumentException("no entry for $term ${reading.orEmpty()}")
                out.println("WordFurigana: " + io.github.louscmh.senrigan.core.text.Furigana.brackets(entry.term, entry.reading))
                out.println("Definition:")
                out.println(io.github.louscmh.senrigan.core.anki.MiningNote.definition(entry))
            }
            else -> throw IllegalArgumentException("unknown command '$command'")
        }
    }
    return 0
}

private fun frequencyDictionary(dictionaries: List<DictionaryInfo>, rest: List<String>): DictionaryInfo? {
    val i = rest.indexOf("--freq")
    if (i < 0) return null
    val wanted = rest.getOrNull(i + 1) ?: throw IllegalArgumentException("--freq needs 'auto' or a title")
    val found = if (wanted == "auto") {
        dictionaries.firstOrNull { it.termCount == 0 && it.termMetaCount > 0 }
    } else {
        dictionaries.firstOrNull { it.title == wanted }
    }
    if (found == null && wanted != "auto") throw IllegalArgumentException("no dictionary titled '$wanted'")
    found?.let { System.err.println("frequency dictionary: '${it.title}'") }
    return found
}
