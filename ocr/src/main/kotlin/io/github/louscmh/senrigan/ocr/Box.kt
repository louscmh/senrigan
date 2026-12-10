package io.github.louscmh.senrigan.ocr

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * A rotated box in image pixels: center ([cx], [cy]), size ([w], [h]), [angle] in degrees
 * clockwise (image y points down).
 *
 * [w] is always the extent along the box's own x axis and [h] along its own y axis, both before
 * rotation. For a horizontal line the reading axis is x; for a vertical line it is y.
 */
@Serializable
data class Box(
    val cx: Double,
    val cy: Double,
    val w: Double,
    val h: Double,
    val angle: Double = 0.0,
) {
    /** A point in the box's own frame: origin at the center, axes rotated with the box. */
    fun toLocal(x: Double, y: Double): Pair<Double, Double> {
        val a = Math.toRadians(angle)
        val dx = x - cx
        val dy = y - cy
        return Pair(dx * cos(a) + dy * sin(a), -dx * sin(a) + dy * cos(a))
    }

    fun fromLocal(u: Double, v: Double): Pair<Double, Double> {
        val a = Math.toRadians(angle)
        return Pair(cx + u * cos(a) - v * sin(a), cy + u * sin(a) + v * cos(a))
    }

    fun corners(): List<Pair<Double, Double>> {
        val hw = w / 2
        val hh = h / 2
        return listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh).map { (u, v) -> fromLocal(u, v) }
    }

    /** 0 inside the box, otherwise the distance to its nearest edge. */
    fun distance(x: Double, y: Double): Double {
        val (u, v) = toLocal(x, y)
        return hypot(max(abs(u) - w / 2, 0.0), max(abs(v) - h / 2, 0.0))
    }

    /** The slice [start, end] (fractions 0..1) along the box's local [axis]. */
    fun subBox(axis: Axis, start: Double, end: Double): Box = when (axis) {
        Axis.X -> {
            val (x, y) = fromLocal((start + end) / 2 * w - w / 2, 0.0)
            Box(x, y, (end - start) * w, h, angle)
        }
        Axis.Y -> {
            val (x, y) = fromLocal(0.0, (start + end) / 2 * h - h / 2)
            Box(x, y, w, (end - start) * h, angle)
        }
    }

    /** Length along [axis] in the box's own frame. */
    fun length(axis: Axis): Double = if (axis == Axis.X) w else h

    /** Coordinates rounded to 2 decimals, as written to ocr.json. */
    fun rounded(): Box = Box(round2(cx), round2(cy), round2(w), round2(h), round2(angle))

    companion object {
        /** Smallest box in the first box's (rotated) frame that contains all [boxes]. */
        fun union(boxes: List<Box>): Box {
            val ref = boxes.first()
            val pts = boxes.flatMap { b -> b.corners().map { (x, y) -> ref.toLocal(x, y) } }
            val u0 = pts.minOf { it.first }
            val u1 = pts.maxOf { it.first }
            val v0 = pts.minOf { it.second }
            val v1 = pts.maxOf { it.second }
            val (x, y) = ref.fromLocal((u0 + u1) / 2, (v0 + v1) / 2)
            return Box(x, y, u1 - u0, v1 - v0, ref.angle)
        }
    }
}

enum class Axis { X, Y }

/** Python's round(v, 2): the exact binary value rounded half-to-even, keeping the sign of zero. */
internal fun round2(v: Double): Double {
    val r = java.math.BigDecimal(v).setScale(2, java.math.RoundingMode.HALF_EVEN).toDouble()
    return if (r == 0.0) Math.copySign(0.0, v) else r
}
