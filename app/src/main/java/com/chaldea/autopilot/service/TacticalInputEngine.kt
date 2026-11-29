package com.chaldea.autopilot.service

import com.chaldea.autopilot.viewport.RegionBounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Play-Protect-Compliant Input Dispatcher.
 * Operates without BIND_ACCESSIBILITY_SERVICE by dispatching Gaussian-humanized taps/swipes
 * through local shell / wireless ADB input when enabled, paired with TargetReticleOverlay
 * visual targeting over the FGO screen.
 */
object TacticalInputEngine {

    @Volatile
    var autoShellTapEnabled: Boolean = true

    suspend fun tapHumanized(bounds: RegionBounds, jitterRadiusRatio: Float = 0.28f): Boolean {
        val sample = HumanGestureDispatcher.sampleHumanTap(bounds, jitterRadiusRatio)
        delay(sample.preDelayMs)
        if (!autoShellTapEnabled) return false

        val x = sample.x.roundToInt()
        val y = sample.y.roundToInt()
        return execShell("input tap $x $y")
    }

    suspend fun swipeHumanized(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L
    ): Boolean {
        delay(Random.nextLong(160L, 280L))
        if (!autoShellTapEnabled) return false

        val jitterX = ((Random.nextFloat() - 0.5f) * 16f).roundToInt()
        val sx = startX.roundToInt() + jitterX
        val sy = startY.roundToInt()
        val ex = endX.roundToInt() + (jitterX / 2)
        val ey = endY.roundToInt()
        return execShell("input swipe $sx $sy $ex $ey $durationMs")
    }

    private suspend fun execShell(cmd: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val process = ProcessBuilder("sh", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val exitCode = process.waitFor()
            exitCode == 0
        } catch (_: Exception) {
            false
        }
    }
}
