package com.phoneuse.screen

import android.content.Context
import com.phoneuse.agent.DeviceController
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.delay

data class ScreenSelfTestResult(
    val ok: Boolean,
    val metrics: LiveScreenMetrics,
    val readableNodes: Int,
    val packageName: String?,
    val captureMode: CaptureRoute,
    val screenshotWorked: Boolean,
    val postTapChanged: Boolean,
    val testedPoint: Pair<Int, Int>,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Runs an on-demand Auto-Calibrate + Test & Confirm Screen check:
 * 1) Reads live WindowMetrics & orientation
 * 2) Reads Accessibility UI nodes & screenshot availability
 * 3) Optionally performs a safe neutral center-edge tap test and checks for screen/hash changes after 300ms
 */
object ScreenSelfTester {
    const val POST_TAP_VERIFY_DELAY_MS = 300L

    suspend fun run(
        context: Context,
        controller: DeviceController? = PhoneUseAccessibilityService.instance?.controller,
        performTapProbe: Boolean = false,
    ): ScreenSelfTestResult {
        val metrics = ScreenMetricsHelper.current(context)
        if (controller == null) {
            return ScreenSelfTestResult(
                ok = false,
                metrics = metrics,
                readableNodes = 0,
                packageName = null,
                captureMode = CaptureRoute.TAKE_SCREENSHOT,
                screenshotWorked = false,
                postTapChanged = false,
                testedPoint = metrics.clamp(metrics.widthPx / 2, metrics.heightPx / 2),
                detail = "Accessibility service is not enabled yet. Enable it in Permissions to calibrate live touches.",
            )
        }

        val snapBefore = runCatching { controller.snapshot() }.getOrNull()
        val nodeCount = snapBefore?.let { countNodes(it.roots) } ?: 0
        val hashBefore = runCatching { controller.screenHash() }.getOrNull()
        val shotOk = runCatching { controller.canCaptureScreen() }.getOrDefault(false)
        val route = SmartCaptureRouter.decide(
            metrics = metrics,
            readableNodeCount = nodeCount,
            waitTurnActive = false,
            studyModeActive = false,
        )

        val safePoint = metrics.clamp(metrics.widthPx / 2, metrics.heightPx / 2)
        var changed = false
        if (performTapProbe) {
            val tapped = runCatching { controller.tap(safePoint.first, safePoint.second) }.getOrDefault(false)
            if (tapped) {
                delay(POST_TAP_VERIFY_DELAY_MS)
                val hashAfter = runCatching { controller.screenHash() }.getOrNull()
                changed = hashBefore != null && hashAfter != null && hashBefore != hashAfter
            }
        }

        val ok = snapBefore != null || shotOk
        val detail = buildString {
            append("Calibrated ${metrics.summary()}")
            append(" · UI nodes: $nodeCount")
            append(" · Capture: ${route.name}")
            append(" · Screenshot: ${if (shotOk) "OK" else "blocked/unavailable"}")
            if (performTapProbe) {
                append(" · Tap(${safePoint.first},${safePoint.second}) changed after ${POST_TAP_VERIFY_DELAY_MS}ms: $changed")
            }
        }
        return ScreenSelfTestResult(
            ok = ok,
            metrics = metrics,
            readableNodes = nodeCount,
            packageName = snapBefore?.packageName,
            captureMode = route,
            screenshotWorked = shotOk,
            postTapChanged = changed,
            testedPoint = safePoint,
            detail = detail,
        )
    }

    /** Verifies whether a tap caused a screen change after 300ms. */
    suspend fun verifyPostTapChange(
        controller: DeviceController,
        hashBefore: Int?,
        delayMs: Long = POST_TAP_VERIFY_DELAY_MS,
    ): Boolean {
        delay(delayMs)
        val hashAfter = runCatching { controller.screenHash() }.getOrNull() ?: return false
        return hashBefore == null || hashBefore != hashAfter
    }

    fun countNodes(roots: List<UiNode>): Int {
        var total = 0
        val stack = ArrayDeque(roots)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (!node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank() || node.isActionable) {
                total++
            }
            stack.addAll(node.children)
        }
        return total
    }
}
