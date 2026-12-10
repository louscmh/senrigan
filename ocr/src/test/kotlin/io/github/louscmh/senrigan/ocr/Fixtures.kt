package io.github.louscmh.senrigan.ocr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import kotlin.math.abs

/**
 * The repo's fixtures: fixtures/ (synthetic, published) and fixtures-private/ (captures from real
 * games, development repo only; may be missing). Both folders are set by ocr/build.gradle.kts.
 */
object Fixtures {
    val dir: File = File(System.getProperty("senrigan.fixtures") ?: error("senrigan.fixtures not set"))
    val privateDir: File = File(System.getProperty("senrigan.privateFixtures").orEmpty())

    private fun named(root: File): List<File> = root.listFiles().orEmpty().filter { File(it, "lens.json").isFile }

    /** Fixture names that have a saved Lens response, from both folders. */
    val names: List<String> = (named(dir) + named(privateDir)).map { it.name }.sorted()

    fun dir(name: String): File = File(dir, name).takeIf { it.isDirectory } ?: File(privateDir, name)

    /** Whether [name] is available (a private fixture is missing outside the development repo). */
    fun has(name: String): Boolean = dir(name).isDirectory

    fun file(name: String, file: String): File = File(dir(name), file)

    fun json(name: String, file: String): JsonElement = Json.parseToJsonElement(file(name, file).readText())

    fun ocr(name: String): OcrDocument = OcrDocument.fromJson(file(name, "ocr.json").readText())
}

/**
 * Differences between two JSON trees, numbers compared with [tolerance] (Python and Kotlin may
 * round the last decimal of a box coordinate differently). Empty when they match.
 */
fun jsonDiff(expected: JsonElement, actual: JsonElement, tolerance: Double = 0.0, path: String = "$"): List<String> {
    fun num(e: JsonElement) = (e as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.doubleOrNull
    val en = num(expected)
    val an = num(actual)
    return when {
        en != null && an != null -> if (abs(en - an) <= tolerance + 1e-9) emptyList() else listOf("$path: $en != $an")
        expected is JsonObject && actual is JsonObject -> {
            val keys = expected.keys + actual.keys
            keys.flatMap { k ->
                val e = expected[k]
                val a = actual[k]
                if (e == null || a == null) listOf("$path.$k: missing on ${if (e == null) "expected" else "actual"} side")
                else jsonDiff(e, a, tolerance, "$path.$k")
            }
        }
        expected is JsonArray && actual is JsonArray ->
            if (expected.size != actual.size) listOf("$path: ${expected.size} items != ${actual.size}")
            else expected.indices.flatMap { jsonDiff(expected[it], actual[it], tolerance, "$path[$it]") }
        expected is JsonNull && actual is JsonNull -> emptyList()
        else -> if (expected == actual) emptyList() else listOf("$path: $expected != $actual")
    }
}

/** One entry of a fixture's taps.json: `{x, y, note, expect: {hit?, char?, sentence?, term?, matched?}}`. */
data class TapCase(val fixture: String, val index: Int, val x: Double, val y: Double, val note: String, val expect: JsonObject) {
    val expectHit: Boolean get() = (expect["hit"] as? JsonPrimitive)?.booleanOrNull != false
    fun expectString(key: String): String? = (expect[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun has(key: String): Boolean = key in expect

    override fun toString() = "$fixture#${index + 1} ($note)"

    companion object {
        fun all(): List<TapCase> = Fixtures.names.filter { Fixtures.file(it, "taps.json").isFile }.flatMap { name ->
            (Fixtures.json(name, "taps.json") as JsonArray).mapIndexed { i, e ->
                val o = e as JsonObject
                TapCase(name, i, (o["x"] as JsonPrimitive).doubleOrNull!!, (o["y"] as JsonPrimitive).doubleOrNull!!,
                    (o["note"] as? JsonPrimitive)?.content.orEmpty(), o["expect"] as JsonObject)
            }
        }
    }
}
