package com.phoneuse.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class LineKind(val color: Int, val dashed: Boolean) {
    /** Solid Cyan move arrow */
    MOVE(Color.parseColor("#00E5FF"), dashed = false),
    /** Dashed Amber prediction arrow */
    PREDICTION(Color.parseColor("#FFB300"), dashed = true),
    /** Dashed Red smart trap arrow */
    TRAP(Color.parseColor("#FF5252"), dashed = true),
}

data class VisualArrowLine(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val label: String = "",
    val kind: LineKind = LineKind.MOVE,
)

data class CalibratedGrid(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cols: Int = 8,
    val rows: Int = 8,
) {
    fun squareCenter(square: String): Pair<Float, Float>? {
        val s = square.trim().lowercase()
        if (s.length < 2) return null
        val file = s[0] - 'a'
        val rank = s[1].digitToIntOrNull() ?: return null
        if (file !in 0 until cols || rank !in 1..rows) return null
        val cellW = (right - left) / cols
        val cellH = (bottom - top) / rows
        val cx = left + (file + 0.5f) * cellW
        val cy = top + ((rows - rank) + 0.5f) * cellH
        return cx to cy
    }
}

/**
 * Shared state + Bitmap compositor so BOTH the user overlay (`VisualLineOverlayView`)
 * and the frames sent to Master AI (`FrameLineCompositor`) show the exact same lines,
 * labels, and calibrated 8x8 grid simultaneously.
 *
 * Crash Safety Rule: ALWAYS calls bitmap.copy(ARGB_8888, true) before drawing and NEVER
 * recycles a Bitmap owned by the caller or an AtomicReference.
 */
object FrameLineCompositor {
    @Volatile
    var lines: List<VisualArrowLine> = emptyList()

    @Volatile
    var grid: CalibratedGrid? = null

    @Volatile
    var onVisualsChanged: (() -> Unit)? = null

    fun setVisuals(newLines: List<VisualArrowLine>, newGrid: CalibratedGrid? = grid) {
        lines = newLines.toList()
        grid = newGrid
        onVisualsChanged?.invoke()
    }

    fun addLine(line: VisualArrowLine) {
        lines = lines + line
        onVisualsChanged?.invoke()
    }

    fun clearLines() {
        lines = emptyList()
        onVisualsChanged?.invoke()
    }

    fun setGridEnabled(newGrid: CalibratedGrid?) {
        grid = newGrid
        onVisualsChanged?.invoke()
    }

    /**
     * Returns a brand-new mutable ARGB_8888 Bitmap with the current grid & arrow lines drawn on it.
     * Caller owns the returned copy; the input [source] is never modified or recycled.
     */
    fun burnIntoCopy(
        source: Bitmap,
        sourceScreenWidth: Float = source.width.toFloat(),
        sourceScreenHeight: Float = source.height.toFloat(),
        activeLines: List<VisualArrowLine> = lines,
        activeGrid: CalibratedGrid? = grid,
    ): Bitmap {
        val copy = source.copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(source.width.coerceAtLeast(1), source.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val scaleX = if (sourceScreenWidth > 0f) copy.width / sourceScreenWidth else 1f
        val scaleY = if (sourceScreenHeight > 0f) copy.height / sourceScreenHeight else 1f
        val canvas = Canvas(copy)
        drawAll(canvas, scaleX, scaleY, activeLines, activeGrid)
        return copy
    }

    /** Burns lines onto a copy of [source] and returns JPEG bytes (default 60% quality for Master AI). */
    fun burnToJpeg(
        source: Bitmap,
        screenWidth: Float = source.width.toFloat(),
        screenHeight: Float = source.height.toFloat(),
        quality: Int = 60,
    ): ByteArray {
        val composited = burnIntoCopy(source, screenWidth, screenHeight)
        return try {
            ByteArrayOutputStream().use { out ->
                composited.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 95), out)
                out.toByteArray()
            }
        } finally {
            if (composited !== source) composited.recycle()
        }
    }

    /** Shared Canvas drawing routine used by BOTH the live overlay View and Bitmap frame burns. */
    fun drawAll(
        canvas: Canvas,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        activeLines: List<VisualArrowLine> = lines,
        activeGrid: CalibratedGrid? = grid,
    ) {
        val strokeScale = ((scaleX + scaleY) * 0.5f).coerceAtLeast(0.4f)
        activeGrid?.let { drawGrid(canvas, it, scaleX, scaleY, strokeScale) }
        for (line in activeLines) {
            drawArrow(canvas, line, scaleX, scaleY, strokeScale)
        }
    }

    private fun drawGrid(canvas: Canvas, g: CalibratedGrid, sx: Float, sy: Float, strokeScale: Float) {
        val l = g.left * sx
        val t = g.top * sy
        val r = g.right * sx
        val b = g.bottom * sy
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 0, 229, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2f * strokeScale
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 22f * strokeScale
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        canvas.drawRect(l, t, r, b, paint)
        val cw = (r - l) / g.cols
        val ch = (b - t) / g.rows
        for (i in 1 until g.cols) {
            val x = l + cw * i
            canvas.drawLine(x, t, x, b, paint)
        }
        for (j in 1 until g.rows) {
            val y = t + ch * j
            canvas.drawLine(l, y, r, y, paint)
        }
        // Chess coordinates on border squares
        if (g.cols == 8 && g.rows == 8) {
            for (file in 0 until 8) {
                val chLabel = ('a' + file).toString()
                canvas.drawText(chLabel, l + (file + 0.42f) * cw, b - 8f * strokeScale, textPaint)
            }
            for (rank in 1..8) {
                val y = t + ((8 - rank) + 0.35f) * ch
                canvas.drawText(rank.toString(), l + 6f * strokeScale, y, textPaint)
            }
        }
    }

    private fun drawArrow(canvas: Canvas, line: VisualArrowLine, sx: Float, sy: Float, strokeScale: Float) {
        val x1 = line.x1 * sx
        val y1 = line.y1 * sy
        val x2 = line.x2 * sx
        val y2 = line.y2 * sy

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = line.kind.color
            style = Paint.Style.STROKE
            strokeWidth = 7f * strokeScale
            strokeCap = Paint.Cap.ROUND
            if (line.kind.dashed) {
                pathEffect = DashPathEffect(floatArrayOf(20f * strokeScale, 14f * strokeScale), 0f)
            }
        }
        canvas.drawLine(x1, y1, x2, y2, paint)

        // Arrowhead
        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val headLen = 24f * strokeScale
        val headSpread = 0.52
        val path = Path().apply {
            moveTo(x2, y2)
            lineTo((x2 - headLen * cos(angle - headSpread)).toFloat(), (y2 - headLen * sin(angle - headSpread)).toFloat())
            lineTo((x2 - headLen * cos(angle + headSpread)).toFloat(), (y2 - headLen * sin(angle + headSpread)).toFloat())
            close()
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = line.kind.color
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, fillPaint)

        // Optional label pill at midpoint
        if (line.label.isNotBlank()) {
            val midX = (x1 + x2) * 0.5f
            val midY = (y1 + y2) * 0.5f - 14f * strokeScale
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 24f * strokeScale
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            val tw = textPaint.measureText(line.label)
            val padX = 12f * strokeScale
            val padY = 8f * strokeScale
            val pillRect = RectF(midX - tw * 0.5f - padX, midY - 22f * strokeScale - padY, midX + tw * 0.5f + padX, midY + padY)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(205, 18, 18, 22)
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = line.kind.color
                style = Paint.Style.STROKE
                strokeWidth = 2f * strokeScale
            }
            canvas.drawRoundRect(pillRect, 12f * strokeScale, 12f * strokeScale, bgPaint)
            canvas.drawRoundRect(pillRect, 12f * strokeScale, 12f * strokeScale, borderPaint)
            canvas.drawText(line.label, midX, midY, textPaint)
        }
    }
}
