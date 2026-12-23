package com.phoneuse.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Non-touchable transparent system overlay (FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE)
 * that renders the exact same solid Cyan move arrows, dashed Amber prediction lines,
 * dashed Red trap lines, labels, and calibrated 8x8 grids as [FrameLineCompositor].
 */
class VisualLineOverlayView(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        FrameLineCompositor.drawAll(canvas)
    }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        private var overlayView: VisualLineOverlayView? = null
        private var windowManager: WindowManager? = null

        fun attachIfPermitted(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            main.post {
                if (overlayView != null) {
                    overlayView?.invalidate()
                    return@post
                }
                val app = context.applicationContext
                val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val view = VisualLineOverlayView(app)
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
                runCatching {
                    wm.addView(view, params)
                    windowManager = wm
                    overlayView = view
                    FrameLineCompositor.onVisualsChanged = { refresh() }
                }
            }
            return true
        }

        fun refresh() {
            main.post { overlayView?.invalidate() }
        }

        fun detach() {
            main.post {
                FrameLineCompositor.onVisualsChanged = null
                val v = overlayView
                val wm = windowManager
                if (v != null && wm != null) {
                    runCatching { wm.removeView(v) }
                }
                overlayView = null
                windowManager = null
            }
        }
    }
}
