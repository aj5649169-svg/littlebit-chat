package com.littlebit.chat.ui.rich

import kotlin.math.abs
import kotlin.math.atan2

/** Chart calculations share the same coordinates for drawing and touch selection. */
internal object ChartGeometry {
    data class Axis(val scale: Double, val lower: Double, val upper: Double) {
        fun fraction(value: Double): Float =
            if (upper == lower) 0.5f else ((value / scale - lower) / (upper - lower)).toFloat().coerceIn(0f, 1f)
    }

    fun axis(values: List<Double>): Axis {
        val scale = values.maxOfOrNull { abs(it) }?.takeIf { it > 0 } ?: 1.0
        val lower = minOf(0.0, (values.minOrNull() ?: 0.0) / scale)
        val upper = maxOf(0.0, (values.maxOrNull() ?: 0.0) / scale)
        return Axis(scale, lower, upper)
    }

    fun pieFractions(values: List<Double>): List<Double> {
        if (values.isEmpty() || values.any { !it.isFinite() || it <= 0.0 }) return emptyList()
        val scale = values.maxOrNull() ?: return emptyList()
        val scaled = values.map { it / scale }
        val sum = scaled.sum()
        return scaled.map { it / sum }
    }

    /** Clockwise angle from twelve o'clock. Only the visible ring responds. */
    fun pieIndex(fractions: List<Double>, dx: Float, dy: Float, radius: Float): Int? {
        if (radius <= 0f) return null
        val x = dx.toDouble() / radius
        val y = dy.toDouble() / radius
        val squared = x * x + y * y
        if (squared !in (0.52 * 0.52)..1.0) return null
        val angle = (atan2(y, x) / (2 * Math.PI) + 1.25) % 1.0
        var end = 0.0
        fractions.forEachIndexed { index, fraction ->
            end += fraction
            if (angle < end) return index
        }
        return fractions.indexOfLast { it > 0.0 }.takeIf { it >= 0 }
    }

    fun nearest(count: Int, x: Float, y: Float, pointX: (Int) -> Float, pointY: (Int) -> Float): Int? =
        (0 until count).minByOrNull { index ->
            val dx = x - pointX(index)
            val dy = y - pointY(index)
            dx * dx + dy * dy
        }
}
