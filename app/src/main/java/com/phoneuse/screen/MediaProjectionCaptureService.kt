package com.phoneuse.screen

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.phoneuse.R

/**
 * Android 14 / 15 / 16 compliant foreground service for MediaProjection.
 * Always calls startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) BEFORE
 * calling MediaProjectionManager.getMediaProjection(resultCode, data).
 */
class MediaProjectionCaptureService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed for mediaProjection", t)
            SmartCaptureRouter.onProjectionDeclined()
            stopSelf()
            return START_NOT_STICKY
        }

        val action = intent?.action
        if (action == ACTION_STOP) {
            LiveScreenStreamManager.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            val started = LiveScreenStreamManager.startFromForegroundService(this, resultCode, data)
            if (!started) {
                SmartCaptureRouter.onProjectionDeclined()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        } else {
            SmartCaptureRouter.onProjectionDeclined()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        LiveScreenStreamManager.stop()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Live Screen Stream",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Streams live frames for OpenPhoneUse game & visual calibration."
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_stat_phoneuse)
            .setContentTitle("OpenPhoneUse live vision active")
            .setContentText("Streaming screen frames to Master AI")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "ProjectionService"
        private const val CHANNEL_ID = "openphoneuse_projection"
        private const val NOTIFICATION_ID = 4209
        const val ACTION_START = "com.phoneuse.projection.START"
        const val ACTION_STOP = "com.phoneuse.projection.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, MediaProjectionCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MediaProjectionCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
            LiveScreenStreamManager.stop()
        }
    }
}
