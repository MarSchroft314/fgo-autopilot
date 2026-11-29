package com.chaldea.autopilot.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.TextView
import com.chaldea.autopilot.R
import kotlin.math.abs

/**
 * Improvement #5: Transparent "Thought Bubble" Floating Mini-HUD.
 * Hardened with Impeccable (48dp touch targets, TalkBack live region, tabular numerals)
 * and Emil Kowalski tactile physics (touch-slop drag separation, screen bounds clamping,
 * and scale(0.97) press response respecting Reduce Motion).
 */
class FloatingHudOverlay(
    private val context: Context,
    private val onTogglePlayPause: () -> Unit,
    private val onToggleWatchLearn: () -> Unit,
    private val onSnipAttackTemplate: () -> Unit,
    private val onStopService: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null

    private var tvModeBadge: TextView? = null
    private var tvThoughtBubble: TextView? = null
    private var btnPlayPause: Button? = null

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    fun show() {
        mainHandler.post {
            if (rootView != null) return@post

            val themedContext = ContextThemeWrapper(context, R.style.Theme_FgoAutopilot)
            val view = LayoutInflater.from(themedContext).inflate(R.layout.overlay_floating_hud, null)
            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 32
                y = 120
            }

            tvModeBadge = view.findViewById(R.id.tvModeBadge)
            tvThoughtBubble = view.findViewById(R.id.tvThoughtBubble)
            btnPlayPause = view.findViewById(R.id.btnHudPlayPause)

            val btnWatch = view.findViewById<Button>(R.id.btnHudWatchLearn)
            val btnSnip = view.findViewById<Button>(R.id.btnHudSnip)
            val btnStop = view.findViewById<Button>(R.id.btnHudStop)

            btnPlayPause?.attachTactilePress(onTogglePlayPause)
            btnWatch?.attachTactilePress(onToggleWatchLearn)
            btnSnip?.attachTactilePress(onSnipAttackTemplate)
            btnStop?.attachTactilePress(onStopService)

            var initialX = 0
            var initialY = 0
            var touchX = 0f
            var touchY = 0f
            var isDragging = false

            view.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = layoutParams.x
                        initialY = layoutParams.y
                        touchX = event.rawX
                        touchY = event.rawY
                        isDragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - touchX
                        val dy = event.rawY - touchY
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            val metrics = DisplayMetrics()
                            @Suppress("DEPRECATION")
                            windowManager.defaultDisplay.getRealMetrics(metrics)
                            val maxX = (metrics.widthPixels - view.width).coerceAtLeast(0)
                            val maxY = (metrics.heightPixels - view.height).coerceAtLeast(0)
                            layoutParams.x = (initialX + dx.toInt()).coerceIn(0, maxX)
                            layoutParams.y = (initialY + dy.toInt()).coerceIn(0, maxY)
                            windowManager.updateViewLayout(view, layoutParams)
                        }
                        true
                    }
                    else -> false
                }
            }

            rootView = view
            params = layoutParams
            windowManager.addView(view, layoutParams)
        }
    }

    fun updateStatus(thoughtBubble: String, isMopUp: Boolean, isPaused: Boolean) {
        mainHandler.post {
            tvThoughtBubble?.text = thoughtBubble
            btnPlayPause?.text = if (isPaused) "PLAY" else "PAUSE"

            val badgeText = when {
                isPaused -> "PAUSED"
                isMopUp -> "MOP-UP MODE"
                else -> "AUTONOMOUS AI"
            }
            tvModeBadge?.text = badgeText

            val bgRes = if (isMopUp) R.drawable.bg_hud_mopup else R.drawable.bg_hud_pill
            rootView?.setBackgroundResource(bgRes)
        }
    }

    fun dismiss() {
        mainHandler.post {
            rootView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: IllegalArgumentException) {
                }
            }
            rootView = null
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
internal fun View.attachTactilePress(onClick: (() -> Unit)? = null) {
    if (onClick != null) setOnClickListener { onClick() }
    setOnTouchListener { v, event ->
        val animScale = Settings.Global.getFloat(
            v.context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        if (animScale > 0f) {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80L)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140L)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
            }
        }
        false
    }
}
