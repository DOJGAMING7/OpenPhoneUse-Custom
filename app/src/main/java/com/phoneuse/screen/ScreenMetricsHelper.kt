package com.phoneuse.screen

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager

enum class ScreenOrientationMode { VERTICAL, HORIZONTAL }

data class LiveScreenMetrics(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val rotation: Int,
    val orientation: ScreenOrientationMode,
) {
    val isHorizontal: Boolean get() = orientation == ScreenOrientationMode.HORIZONTAL

    /** Clamps an arbitrary pixel coordinate strictly inside [1 .. widthPx-1, 1 .. heightPx-1]. */
    fun clamp(x: Int, y: Int): Pair<Int, Int> {
        val safeW = maxOf(widthPx, 2)
        val safeH = maxOf(heightPx, 2)
        return x.coerceIn(1, safeW - 1) to y.coerceIn(1, safeH - 1)
    }

    /** Clamps floating-point coordinates safely inside live screen bounds. */
    fun clamp(x: Float, y: Float): Pair<Int, Int> = clamp(x.toInt(), y.toInt())

    /** Clamps a floating window's top-left corner so its entire rect stays visible after rotation. */
    fun clampOverlayOrigin(x: Int, y: Int, overlayWidth: Int, overlayHeight: Int, marginPx: Int = 8): Pair<Int, Int> {
        val maxX = maxOf(marginPx, widthPx - overlayWidth - marginPx)
        val maxY = maxOf(marginPx, heightPx - overlayHeight - marginPx)
        return x.coerceIn(marginPx, maxX) to y.coerceIn(marginPx, maxY)
    }

    fun summary(): String = "${widthPx}×${heightPx} (${orientation.name}, rot=${rotation * 90}°)"
}

/**
 * Reads live display dimensions and rotation using WindowManager.currentWindowMetrics on API 30+
 * with DisplayMetrics fallback on older configurations.
 */
object ScreenMetricsHelper {
    @Suppress("DEPRECATION")
    fun current(context: Context): LiveScreenMetrics {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val bounds: Rect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds
        } else {
            val dm = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { context.display }.getOrNull() ?: wm.defaultDisplay
        } else {
            wm.defaultDisplay
        }
        val rotation = display?.rotation ?: Surface.ROTATION_0
        val w = bounds.width().coerceAtLeast(2)
        val h = bounds.height().coerceAtLeast(2)
        val orientation = when {
            w > h -> ScreenOrientationMode.HORIZONTAL
            h > w -> ScreenOrientationMode.VERTICAL
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE -> ScreenOrientationMode.HORIZONTAL
            else -> ScreenOrientationMode.VERTICAL
        }
        return LiveScreenMetrics(
            widthPx = w,
            heightPx = h,
            density = density,
            rotation = rotation,
            orientation = orientation,
        )
    }

    /** Convenience helper to clamp (x, y) straight from a Context. */
    fun clampToScreen(context: Context, x: Int, y: Int): Pair<Int, Int> = current(context).clamp(x, y)
}
