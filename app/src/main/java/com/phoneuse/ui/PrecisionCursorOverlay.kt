package com.phoneuse.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.phoneuse.screen.ScreenMetricsHelper

/**
 * Non-touchable floating Mouse / Precision Cursor overlay so the AI can visually aim
 * and operate tiny buttons, sliders, close icons, or game squares with pinpoint accuracy.
 * Auto-hides after 3.5s of inactivity.
 */
class PrecisionCursorOverlay(context: Context) : View(context) {
    private var cursorX = 0f
    private var cursorY = 0f
    private var rippleRadius = 0f
    private var rippleAlpha = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.FILL
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rippleAlpha > 0 && rippleRadius > 0f) {
            ripplePaint.alpha = rippleAlpha
            canvas.drawCircle(cursorX, cursorY, rippleRadius, ripplePaint)
        }
        // Pinpoint cyan crosshair dot at exact click coordinate
        canvas.drawCircle(cursorX, cursorY, 5f, dotPaint)
        // Crisp arrow pointer anchored at (cursorX, cursorY)
        val path = Path().apply {
            moveTo(cursorX, cursorY)
            lineTo(cursorX, cursorY + 40f)
            lineTo(cursorX + 10f, cursorY + 30f)
            lineTo(cursorX + 19f, cursorY + 46f)
            lineTo(cursorX + 26f, cursorY + 42f)
            lineTo(cursorX + 17f, cursorY + 26f)
            lineTo(cursorX + 30f, cursorY + 26f)
            close()
        }
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
    }

    companion object {
        private const val AUTO_HIDE_MS = 3500L
        private val main = Handler(Looper.getMainLooper())
        private var overlayView: PrecisionCursorOverlay? = null
        private var wm: WindowManager? = null
        private var moveAnimator: ValueAnimator? = null
        private var rippleAnimator: ValueAnimator? = null
        private var currentX = 360f
        private var currentY = 640f
        private val hideRunnable = Runnable { hide() }

        private fun ensureAttached(context: Context): PrecisionCursorOverlay? {
            if (!Settings.canDrawOverlays(context)) return null
            overlayView?.let { return it }
            val app = context.applicationContext
            val manager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = PrecisionCursorOverlay(app)
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            return runCatching {
                manager.addView(view, params)
                wm = manager
                overlayView = view
                view
            }.getOrNull()
        }

        fun moveTo(context: Context, x: Int, y: Int, durationMs: Long = 220L, pulseClick: Boolean = false) {
            val app = context.applicationContext
            val (cx, cy) = ScreenMetricsHelper.current(app).clamp(x, y)
            main.post {
                val view = ensureAttached(app) ?: return@post
                main.removeCallbacks(hideRunnable)
                val startX = currentX
                val startY = currentY
                val endX = cx.toFloat()
                val endY = cy.toFloat()
                moveAnimator?.cancel()
                moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = durationMs.coerceIn(60L, 1200L)
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        val f = anim.animatedValue as Float
                        currentX = startX + (endX - startX) * f
                        currentY = startY + (endY - startY) * f
                        view.cursorX = currentX
                        view.cursorY = currentY
                        view.invalidate()
                    }
                    start()
                }
                if (pulseClick) pulseRipple(view)
                main.postDelayed(hideRunnable, AUTO_HIDE_MS)
            }
        }

        private fun pulseRipple(view: PrecisionCursorOverlay) {
            rippleAnimator?.cancel()
            rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320L
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    view.rippleRadius = 8f + 38f * f
                    view.rippleAlpha = ((1f - f) * 230).toInt().coerceIn(0, 255)
                    view.invalidate()
                }
                start()
            }
        }

        fun hide() {
            main.post {
                main.removeCallbacks(hideRunnable)
                moveAnimator?.cancel()
                rippleAnimator?.cancel()
                val v = overlayView
                val m = wm
                if (v != null && m != null) {
                    runCatching { m.removeView(v) }
                }
                overlayView = null
                wm = null
            }
        }
    }
}
