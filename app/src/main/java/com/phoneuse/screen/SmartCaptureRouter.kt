package com.phoneuse.screen

import android.content.Context

enum class CaptureRoute {
    /** Lightweight AccessibilityService.takeScreenshot() + UI tree (zero casting pop-ups). */
    TAKE_SCREENSHOT,

    /** Continuous MediaProjection + ImageReader RAM streaming (only when enabled in Settings). */
    MEDIA_PROJECTION,
}

/**
 * Decides per task whether lightweight Accessibility screenshots are used or whether continuous
 * MediaProjection streaming is used.
 *
 * Step 8 rule: NEVER auto-prompts on every task — continuous Live Screen Sharing runs ONLY when
 * the user explicitly enables it in Settings (for fast games like chess, etc.).
 */
object SmartCaptureRouter {
    const val SPARSE_NODE_THRESHOLD = 3
    private const val PREFS = "openphoneuse_capture"
    private const val KEY_LIVE_SHARING = "live_sharing_enabled"

    @Volatile
    var liveSharingEnabledByUser: Boolean = false

    @Volatile
    var userDeclinedProjectionThisSession: Boolean = false

    fun load(context: Context): Boolean {
        val enabled = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_LIVE_SHARING, false)
        liveSharingEnabledByUser = enabled
        return enabled
    }

    fun setLiveSharingEnabled(context: Context, enabled: Boolean) {
        liveSharingEnabledByUser = enabled
        if (enabled) userDeclinedProjectionThisSession = false
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LIVE_SHARING, enabled).commit()
    }

    fun decide(
        metrics: LiveScreenMetrics,
        readableNodeCount: Int,
        waitTurnActive: Boolean = false,
        studyModeActive: Boolean = false,
        projectionAvailable: Boolean = true,
    ): CaptureRoute {
        // Strictly opt-in from Settings — zero unwanted casting pop-ups during normal use.
        if (!liveSharingEnabledByUser || userDeclinedProjectionThisSession || !projectionAvailable) {
            return CaptureRoute.TAKE_SCREENSHOT
        }
        val needsLiveStream =
            metrics.isHorizontal ||
                readableNodeCount < SPARSE_NODE_THRESHOLD ||
                waitTurnActive ||
                studyModeActive ||
                LiveScreenStreamManager.active.value
        return if (needsLiveStream) CaptureRoute.MEDIA_PROJECTION else CaptureRoute.TAKE_SCREENSHOT
    }

    fun onProjectionDeclined() {
        userDeclinedProjectionThisSession = true
    }

    fun resetSessionDecline() {
        userDeclinedProjectionThisSession = false
    }
}
