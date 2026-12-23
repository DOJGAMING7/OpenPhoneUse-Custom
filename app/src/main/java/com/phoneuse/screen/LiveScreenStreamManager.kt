package com.phoneuse.screen

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Continuous RAM-backed MediaProjection + ImageReader frame streamer.
 * - Never recycles a Bitmap held inside [latestFrameRef] so callers copying/compressing frames never crash.
 * - Always registers a [MediaProjection.Callback] to release VirtualDisplay & ImageReader onStop().
 * - Produces 720p max-edge, 60% JPEG frames for fast Master AI vision perception.
 */
object LiveScreenStreamManager {
    private const val TAG = "LiveScreenStream"
    const val MASTER_AI_MAX_SIDE_PX = 1280
    const val MASTER_AI_JPEG_QUALITY = 60

    private val lock = Any()
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null

    private val latestFrameRef = AtomicReference<Bitmap?>(null)
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _lastFrameTimestampMs = MutableStateFlow(0L)
    val lastFrameTimestampMs: StateFlow<Long> = _lastFrameTimestampMs.asStateFlow()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system/user; releasing VirtualDisplay and ImageReader")
            stop()
        }
    }

    /**
     * Must ONLY be called from [MediaProjectionCaptureService] AFTER startForeground(..., MEDIA_PROJECTION).
     */
    @SuppressLint("WrongConstant")
    internal fun startFromForegroundService(context: Context, resultCode: Int, data: Intent): Boolean {
        synchronized(lock) {
            stopLocked()
            return try {
                val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = mgr.getMediaProjection(resultCode, data) ?: return false
                val thread = HandlerThread("opu-projection-frames").apply { start() }
                val bgHandler = Handler(thread.looper)
                val metrics = ScreenMetricsHelper.current(context)
                val scale = minOf(1f, MASTER_AI_MAX_SIDE_PX.toFloat() / maxOf(metrics.widthPx, metrics.heightPx).toFloat())
                val width = (metrics.widthPx * scale).toInt().coerceAtLeast(2)
                val height = (metrics.heightPx * scale).toInt().coerceAtLeast(2)
                val densityDpi = context.resources.displayMetrics.densityDpi

                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                reader.setOnImageAvailableListener({ r ->
                    val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                    try {
                        val plane = image.planes.firstOrNull() ?: return@setOnImageAvailableListener
                        val rowStride = plane.rowStride
                        val pixelStride = plane.pixelStride
                        val rowPadding = rowStride - pixelStride * width
                        val paddedWidth = width + if (pixelStride > 0) rowPadding / pixelStride else 0
                        val fullBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
                        fullBitmap.copyPixelsFromBuffer(plane.buffer)
                        val cropped = if (paddedWidth != width) {
                            Bitmap.createBitmap(fullBitmap, 0, 0, width, height).also { fullBitmap.recycle() }
                        } else {
                            fullBitmap
                        }
                        // Do NOT recycle the displaced bitmap: another thread may still be copying/encoding it.
                        latestFrameRef.set(cropped)
                        _lastFrameTimestampMs.value = System.currentTimeMillis()
                    } catch (t: Throwable) {
                        Log.w(TAG, "Frame acquire error", t)
                    } finally {
                        runCatching { image.close() }
                    }
                }, bgHandler)

                projection.registerCallback(projectionCallback, bgHandler)
                val display = projection.createVirtualDisplay(
                    "OpenPhoneUseStream",
                    width,
                    height,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    bgHandler,
                )

                mediaProjection = projection
                imageReader = reader
                virtualDisplay = display
                handlerThread = thread
                handler = bgHandler
                _active.value = true
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start MediaProjection stream", t)
                stopLocked()
                false
            }
        }
    }

    /** Returns an independent mutable ARGB_8888 copy of the latest frame so callers can draw safely. */
    fun copyLatestFrame(): Bitmap? {
        val current = latestFrameRef.get() ?: return null
        if (current.isRecycled) return null
        return runCatching { current.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
    }

    /** Encodes a copy of the latest frame as JPEG (default 60% quality for Master AI). */
    fun latestJpeg(quality: Int = MASTER_AI_JPEG_QUALITY): ByteArray? {
        val copy = copyLatestFrame() ?: return null
        return try {
            ByteArrayOutputStream().use { out ->
                copy.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 95), out)
                out.toByteArray()
            }
        } finally {
            copy.recycle()
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    private fun stopLocked() {
        _active.value = false
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { imageReader?.close() }
        imageReader = null
        val proj = mediaProjection
        mediaProjection = null
        if (proj != null) {
            runCatching { proj.unregisterCallback(projectionCallback) }
            runCatching { proj.stop() }
        }
        runCatching { handlerThread?.quitSafely() }
        handlerThread = null
        handler = null
        latestFrameRef.set(null)
    }
}
