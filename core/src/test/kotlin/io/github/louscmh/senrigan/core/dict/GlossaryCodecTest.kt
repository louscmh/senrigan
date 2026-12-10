package io.github.louscmh.senrigan.core.dict

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class GlossaryCodecTest {
    private val structured =
        """[{"type":"structured-content","content":[{"tag":"ol","data":{"content":"glossary"},"content":""" +
            """[{"tag":"li","content":[{"tag":"span","title":"v1","data":{"code":"v1"},"content":"v1"},""" +
            """{"tag":"ul","content":[{"tag":"li","content":"to eat"},{"tag":"li","content":"to live on (e.g. a salary)"}]}]}]}]}]"""

    private val samples = List(40) { i -> structured.replace("to eat", "sense number $i") }

    @Test
    fun `round-trips with and without a preset`() {
        for (codec in listOf(GlossaryCodec(null), GlossaryCodec(GlossaryCodec.buildPreset(samples)))) {
            for (json in listOf(structured, """["to eat"]""", "[]", """["日本語・にほんご 🎌"]""", structured.repeat(50))) {
                assertEquals(json, codec.decode(codec.encode(json)))
            }
        }
    }

    @Test
    fun `preset makes small structured rows much smaller`() {
        val plain = GlossaryCodec(null).encode(structured).size
        val primed = GlossaryCodec(GlossaryCodec.buildPreset(samples)).encode(structured).size
        assertTrue(primed * 3 < plain) { "primed $primed vs plain $plain" }
        assertTrue(plain < structured.length)
    }

    @Test
    fun `tiny rows fall back to raw when compression doesn't help`() {
        val blob = GlossaryCodec(null).encode("[]")
        assertEquals(0, blob[0].toInt())
        assertEquals("[]", GlossaryCodec(null).decode(blob))
    }

    @Test
    fun `preset is capped at the DEFLATE window`() {
        assertNull(GlossaryCodec.buildPreset(emptyList()))
        val big = GlossaryCodec.buildPreset(List(1000) { structured })!!
        assertTrue(big.size <= GlossaryCodec.MAX_PRESET_BYTES)
        val huge = GlossaryCodec.buildPreset(listOf("x".repeat(100_000)))!!
        assertEquals(GlossaryCodec.MAX_PRESET_BYTES, huge.size)
    }

    @Test
    fun `decoding with the wrong preset fails loudly`() {
        val blob = GlossaryCodec(GlossaryCodec.buildPreset(samples)).encode(structured)
        assertThrows<Exception> {
            val decoded = GlossaryCodec(null).decode(blob)
            check(decoded == structured)
        }
    }
}
