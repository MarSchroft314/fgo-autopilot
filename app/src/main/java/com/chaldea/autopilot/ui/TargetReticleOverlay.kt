package com.chaldea.autopilot.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.chaldea.autopilot.viewport.RegionBounds

data class TargetReticle(
    val bounds: RegionBounds,
    val label: String,
    val isPrimary: Boolean = true
)

/**
 * 100% Touch-Pass-Through Tactical Reticle Overlay.
 * Draws glowing Saint Quartz Cyan / Command Gold highlights directly over the exact
 * skill, enemy boss target, or 3 command cards selected by AutonomousBattleBrain
 * without consuming touches (FLAG_NOT_TOUCHABLE) or requiring Accessibility permission.
 */
class TargetReticleOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var canvasView: ReticleCanvasView? = null

    fun show() {
        mainHandler.post {
            if (canvasView != null) return@post
            val view = ReticleCanvasView(context)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            canvasView = view
            windowManager.addView(view, params)
        }
    }

    fun updateTargets(targets: List<TargetReticle>) {
        mainHandler.post {
            canvasView?.setTargets(targets)
        }
    }

    fun clear() {
        updateTargets(emptyList())
    }

    fun dismiss() {
        mainHandler.post {
            canvasView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: IllegalArgumentException) {
                }
            }
            canvasView = null
        }
    }

    private class ReticleCanvasView(context: Context) : View(context) {
        private var currentTargets: List<TargetReticle> = emptyList()

        private val cyanStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }

        private val goldStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F0B90B")
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(44, 56, 189, 248)
            style = Paint.Style.FILL
        }

        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E60D1117")
            style = Paint.Style.FILL
        }

        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F0F6FC")
            textSize = 30f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }

        fun setTargets(targets: List<TargetReticle>) {
            currentTargets = targets
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            for (target in currentTargets) {
                val rect = RectF(
                    target.bounds.left,
                    target.bounds.top,
                    target.bounds.right,
                    target.bounds.bottom
                )
                canvas.drawRoundRect(rect, 18f, 18f, fillPaint)
                canvas.drawRoundRect(rect, 18f, 18f, if (target.isPrimary) goldStroke else cyanStroke)

                val badgeW = labelPaint.measureText(target.label) + 28f
                val cx = rect.centerX()
                val topY = (rect.top - 42f).coerceAtLeast(16f)
                val badgeRect = RectF(cx - badgeW / 2f, topY, cx + badgeW / 2f, topY + 38f)
                canvas.drawRoundRect(badgeRect, 10f, 10f, badgeBgPaint)
                canvas.drawText(target.label, cx, topY + 29f, labelPaint)
            }
        }
    }
}
