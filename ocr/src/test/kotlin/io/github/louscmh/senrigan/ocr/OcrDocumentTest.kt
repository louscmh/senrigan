package io.github.louscmh.senrigan.ocr

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class OcrDocumentTest {
    companion object {
        @JvmStatic
        fun fixtures() = Fixtures.names
    }

    @Test
    fun `fixtures are found`() {
        assertTrue(Fixtures.names.containsAll(listOf("synthetic-horizontal", "synthetic-vertical", "synthetic-kana", "synthetic-dialogue")),
            Fixtures.names.toString())
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    fun `ocr json round-trips through the model unchanged`(name: String) {
        val original = Fixtures.json(name, "ocr.json")
        val doc = OcrDocument.fromJson(original.toString())
        assertEquals(OcrDocument.SCHEMA_VERSION, doc.version)
        val diff = jsonDiff(original, Json.parseToJsonElement(doc.toJson()))
        assertTrue(diff.isEmpty(), diff.take(10).joinToString("\n"))
    }

    @ParameterizedTest
    @MethodSource("fixtures")
    fun `line text is its characters and block text is its main lines`(name: String) {
        val doc = Fixtures.ocr(name)
        for (block in doc.blocks) {
            assertEquals(block.lines.filter { !it.furigana && !it.ignored }.joinToString("") { it.text }, block.text)
            for (line in block.lines) {
                assertEquals(line.text, line.chars.joinToString("") { it.text })
                assertEquals(line.text.codePointCount(0, line.text.length), line.chars.size)
            }
        }
    }
}
