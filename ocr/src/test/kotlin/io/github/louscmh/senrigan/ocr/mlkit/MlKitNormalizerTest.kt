package io.github.louscmh.senrigan.ocr.mlkit

import io.github.louscmh.senrigan.ocr.Orientation
import io.github.louscmh.senrigan.ocr.tap.TapMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MlKitNormalizerTest {
    /** Axis-aligned corners for a box with top-left (x, y). */
    private fun rect(x: Double, y: Double, w: Double, h: Double) =
        listOf(Point(x, y), Point(x + w, y), Point(x + w, y + h), Point(x, y + h))

    /** A horizontal line of [text] at (x, y), each character [size] px, with symbol boxes. */
    private fun hLine(text: String, x: Double, y: Double, size: Double, symbols: Boolean = true): MlKitLine {
        val syms = text.mapIndexed { i, c -> MlKitSymbol(c.toString(), rect(x + i * size, y, size, size)) }
        return MlKitLine(text, rect(x, y, size * text.length, size),
            listOf(MlKitElement(text, rect(x, y, size * text.length, size), if (symbols) syms else emptyList())))
    }

    private fun vLine(text: String, x: Double, y: Double, size: Double): MlKitLine {
        val syms = text.mapIndexed { i, c -> MlKitSymbol(c.toString(), rect(x, y + i * size, size, size)) }
        return MlKitLine(text, rect(x, y, size, size * text.length), listOf(MlKitElement(text, rect(x, y, size, size * text.length), syms)))
    }

    @Test
    fun `horizontal line with symbol boxes gives real character boxes`() {
        val doc = MlKitNormalizer.normalize(MlKitText(1000, 500, listOf(MlKitBlock(listOf(hLine("学校に行く", 100.0, 100.0, 40.0))))))
        assertEquals("mlkit", doc.source)
        val line = doc.blocks.single().lines.single()
        assertEquals(Orientation.HORIZONTAL, line.orientation)
        assertEquals("学校に行く", line.text)
        assertTrue(line.chars.none { it.estimated })
        assertEquals(listOf(120.0, 160.0, 200.0, 240.0, 280.0), line.chars.map { it.box.cx })
        assertEquals("学校に行く", doc.blocks.single().text)
        // Taps land on the right character.
        assertEquals(3, TapMapper.hitTest(doc, 245.0, 120.0)!!.ref.char)
    }

    @Test
    fun `line without symbols gets estimated boxes`() {
        val doc = MlKitNormalizer.normalize(MlKitText(1000, 500, listOf(MlKitBlock(listOf(hLine("学校", 100.0, 100.0, 40.0, symbols = false))))))
        val chars = doc.blocks.single().lines.single().chars
        assertTrue(chars.all { it.estimated })
        assertEquals(listOf(120.0, 160.0), chars.map { it.box.cx })
    }

    @Test
    fun `tall line whose symbols go down is vertical`() {
        val doc = MlKitNormalizer.normalize(MlKitText(1000, 1000, listOf(MlKitBlock(listOf(vLine("縦書きです", 500.0, 100.0, 40.0))))))
        val block = doc.blocks.single()
        assertEquals(Orientation.VERTICAL, block.orientation)
        assertEquals(Orientation.VERTICAL, block.lines.single().orientation)
        assertEquals(3, TapMapper.hitTest(doc, 520.0, 100.0 + 40 * 3 + 5)!!.ref.char)
    }

    @Test
    fun `vertical line reported as a box rotated by 90 degrees is made upright`() {
        // Wide box rotated 90° clockwise: corners start top-right and go down.
        val corners = listOf(Point(540.0, 100.0), Point(540.0, 300.0), Point(500.0, 300.0), Point(500.0, 100.0))
        val syms = "縦書きです".mapIndexed { i, c ->
            MlKitSymbol(c.toString(), listOf(Point(540.0, 100.0 + 40 * i), Point(540.0, 140.0 + 40 * i), Point(500.0, 140.0 + 40 * i), Point(500.0, 100.0 + 40 * i)))
        }
        val line = MlKitLine("縦書きです", corners, listOf(MlKitElement("縦書きです", corners, syms)))
        val out = MlKitNormalizer.normalize(MlKitText(1000, 1000, listOf(MlKitBlock(listOf(line))))).blocks.single().lines.single()
        assertEquals(Orientation.VERTICAL, out.orientation)
        assertEquals(0.0, out.box.angle)
        assertTrue(out.box.h > out.box.w)
        assertEquals(120.0, out.chars[0].box.cy, 1e-6)
    }

    @Test
    fun `single short line stays horizontal`() {
        val doc = MlKitNormalizer.normalize(MlKitText(1000, 500, listOf(MlKitBlock(listOf(hLine("名", 100.0, 100.0, 40.0))))))
        assertEquals(Orientation.HORIZONTAL, doc.blocks.single().orientation)
    }

    @Test
    fun `punctuation ellipsis and ignored lines are handled like Lens`() {
        val doc = MlKitNormalizer.normalize(MlKitText(1000, 500, listOf(
            MlKitBlock(listOf(hLine("うん!!・・・", 100.0, 100.0, 40.0))),
            MlKitBlock(listOf(hLine("SKIP", 100.0, 300.0, 20.0))),
        )))
        val main = doc.blocks[0].lines.single()
        assertEquals("うん！！…", main.text)
        assertFalse(main.ignored)
        assertTrue(doc.blocks[1].lines.single().ignored)
    }

    @Test
    fun `rotated horizontal line keeps its angle`() {
        // 30° clockwise, 200 x 40, centered at (300, 300).
        val a = Math.toRadians(30.0)
        fun p(u: Double, v: Double) = Point(300 + u * Math.cos(a) - v * Math.sin(a), 300 + u * Math.sin(a) + v * Math.cos(a))
        val b = MlKitNormalizer.boxOf(listOf(p(-100.0, -20.0), p(100.0, -20.0), p(100.0, 20.0), p(-100.0, 20.0)))
        assertEquals(30.0, b.angle, 1e-9)
        assertEquals(200.0, b.w, 1e-9)
        assertEquals(40.0, b.h, 1e-9)
    }
}
