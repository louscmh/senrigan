package io.github.louscmh.senrigan.ocr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BoxTest {
    private fun assertClose(expected: Double, actual: Double) = assertEquals(expected, actual, 1e-9)

    @Test
    fun `distance is zero inside and to the nearest edge outside`() {
        val b = Box(100.0, 100.0, 40.0, 20.0)
        assertClose(0.0, b.distance(110.0, 105.0))
        assertClose(5.0, b.distance(100.0, 115.0))          // below
        assertClose(5.0, b.distance(125.0, 100.0))          // right
        assertClose(5.0, b.distance(123.0, 114.0))          // corner: hypot(3, 4)
    }

    @Test
    fun `local frame round-trips and follows rotation`() {
        val b = Box(50.0, 50.0, 40.0, 10.0, 90.0)
        val (x, y) = b.fromLocal(20.0, 0.0)                  // right end of the box's own x axis
        assertClose(50.0, x); assertClose(70.0, y)           // rotated 90° clockwise: points down
        val (u, v) = b.toLocal(x, y)
        assertClose(20.0, u); assertClose(0.0, v)
        assertClose(0.0, b.distance(50.0, 69.0))
        assertClose(4.0, b.distance(59.0, 50.0))             // across the 10 px thickness
    }

    @Test
    fun `sub box slices along an axis`() {
        val b = Box(100.0, 50.0, 80.0, 20.0)
        val s = b.subBox(Axis.X, 0.25, 0.5)
        assertEquals(Box(90.0, 50.0, 20.0, 20.0), s)           // x 60..140 → slice 80..100
        val v = Box(50.0, 100.0, 20.0, 80.0).subBox(Axis.Y, 0.0, 0.25)
        assertEquals(Box(50.0, 70.0, 20.0, 20.0), v)
    }

    @Test
    fun `union covers every box in the first box's frame`() {
        val u = Box.union(listOf(Box(115.0, 50.0, 10.0, 4.0), Box(125.0, 50.0, 10.0, 4.0), Box(135.0, 50.0, 10.0, 4.0)))
        assertClose(125.0, u.cx); assertClose(30.0, u.w); assertClose(4.0, u.h)
        val r = Box.union(listOf(Box(0.0, 0.0, 10.0, 4.0, 90.0), Box(0.0, 10.0, 10.0, 4.0, 90.0), Box(0.0, 20.0, 10.0, 4.0, 90.0)))
        assertClose(0.0, r.cx); assertClose(10.0, r.cy); assertClose(30.0, r.w); assertClose(4.0, r.h)
    }

    @Test
    fun `rounding matches Python round to 2 decimals`() {
        // Values checked against CPython: round(2.345, 2) == 2.35 (binary value is just above),
        // round(0.125, 2) == 0.12 (exact half, to even), round(-0.001, 2) == -0.0.
        assertEquals(Box(1.0, 2.35, 0.12, -0.0, 0.0), Box(1.004, 2.345, 0.125, -0.001, 0.0).rounded())
    }
}
