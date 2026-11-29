package com.chaldea.autopilot.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.chaldea.autopilot.viewport.RegionBounds
import kotlinx.coroutines.delay

/**
 * AccessibilityService responsible for:
 *  1. Dispatching human-like Gaussian-randomized touch gestures without root or APK modification.
 *  2. Hardware Emergency Kill-Switch via the physical Volume-Down button.
 */
class AutopilotAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AutopilotAccessibilityService? = null
            private set

        @Volatile
        var onEmergencyStopRequested: (() -> Unit)? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen observation is handled via MediaProjection in-memory frames.
    }

    override fun onInterrupt() {
        instance = null
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    /**
     * Hardware Emergency Kill-Switch: Pressing Volume Down immediately halts all automation.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            onEmergencyStopRequested?.invoke()
        }
        return super.onKeyEvent(event)
    }

    /**
     * Dispatches a human-randomized tap inside [bounds] with randomized hold duration and micro-drift.
     */
    suspend fun tapHumanized(bounds: RegionBounds, jitterRadiusRatio: Float = 0.28f) {
        val sample = HumanGestureDispatcher.sampleHumanTap(bounds, jitterRadiusRatio)
        delay(sample.preDelayMs)

        val path = Path().apply {
            moveTo(sample.x, sample.y)
            lineTo(sample.x + sample.driftX, sample.y + sample.driftY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, sample.durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        dispatchGesture(gesture, null, null)
    }

    /**
     * Dispatches a smooth human-like swipe gesture (used for Support List scrolling).
     */
    suspend fun swipeHumanized(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L
    ) {
        delay(kotlin.random.Random.nextLong(160L, 280L))
        val jitterX = (kotlin.random.Random.nextFloat() - 0.5f) * 16f
        val path = Path().apply {
            moveTo(startX + jitterX, startY)
            lineTo(endX + jitterX * 0.5f, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }
}
