package com.phoneuse.screen

enum class CaptureRoute {
    /** Lightweight AccessibilityService.takeScreenshot() + UI tree (zero casting pop-ups). */
    TAKE_SCREENSHOT,

    /** Continuous MediaProjection + ImageReader RAM streaming (games, sparse UI trees, live wait loops, Study Mode). */
    MEDIA_PROJECTION,
}

/**
 * Decides per task whether lightweight Accessibility screenshots are sufficient or whether
 * continuous MediaProjection streaming should be used. Remembers session-level declines silently.
 */
object SmartCaptureRouter {
    const val SPARSE_NODE_THRESHOLD = 3

    @Volatile
    var userDeclinedProjectionThisSession: Boolean = false

    fun decide(
        metrics: LiveScreenMetrics,
        readableNodeCount: Int,
        waitTurnActive: Boolean = false,
        studyModeActive: Boolean = false,
        projectionAvailable: Boolean = true,
    ): CaptureRoute {
        if (userDeclinedProjectionThisSession || !projectionAvailable) {
            return CaptureRoute.TAKE_SCREENSHOT
        }
        val needsLiveStream =
            metrics.isHorizontal ||
                readableNodeCount < SPARSE_NODE_THRESHOLD ||
                waitTurnActive ||
                studyModeActive
        return if (needsLiveStream) CaptureRoute.MEDIA_PROJECTION else CaptureRoute.TAKE_SCREENSHOT
    }

    fun onProjectionDeclined() {
        userDeclinedProjectionThisSession = true
    }

    fun resetSessionDecline() {
        userDeclinedProjectionThisSession = false
    }
}
