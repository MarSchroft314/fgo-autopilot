package com.chaldea.autopilot.service

import com.chaldea.autopilot.viewport.RegionBounds
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class HumanTapPoint(
    val x: Float,
    val y: Float,
    val durationMs: Long,
    val preDelayMs: Long,
    val driftX: Float,
    val driftY: Float
)

/**
 * Generates human-like touch coordinates, durations, and timing intervals to avoid
 * robotic fixed-pixel / fixed-millisecond tap signatures.
 */
object HumanGestureDispatcher {

    /**
     * Generates a Box-Muller Gaussian-distributed tap point strictly clamped inside [bounds].
     */
    fun sampleHumanTap(
        bounds: RegionBounds,
        jitterRadiusRatio: Float = 0.28f,
        random: Random = Random.Default
    ): HumanTapPoint {
        val marginX = min(4f, bounds.width * 0.1f)
        val marginY = min(4f, bounds.height * 0.1f)

        val safeLeft = bounds.left + marginX
        val safeRight = maxOf(safeLeft, bounds.right - marginX)
        val safeTop = bounds.top + marginY
        val safeBottom = maxOf(safeTop, bounds.bottom - marginY)

        val sigmaX = (bounds.width * jitterRadiusRatio * 0.45f).coerceAtLeast(1f)
        val sigmaY = (bounds.height * jitterRadiusRatio * 0.45f).coerceAtLeast(1f)

        val gx = nextGaussian(random)
        val gy = nextGaussian(random)

        val x = (bounds.centerX + gx.toFloat() * sigmaX).coerceIn(safeLeft, safeRight)
        val y = (bounds.centerY + gy.toFloat() * sigmaY).coerceIn(safeTop, safeBottom)

        val durationMs = random.nextLong(48L, 96L)
        val preDelayMs = random.nextLong(190L, 420L)
        val driftX = (random.nextFloat() - 0.5f) * 3.0f
        val driftY = (random.nextFloat() - 0.5f) * 3.0f

        return HumanTapPoint(x, y, durationMs, preDelayMs, driftX, driftY)
    }

    private fun nextGaussian(random: Random): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-9)
        val u2 = random.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * Math.PI * u2)
    }
}
