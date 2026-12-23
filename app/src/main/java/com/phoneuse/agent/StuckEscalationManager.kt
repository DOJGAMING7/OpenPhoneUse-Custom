package com.phoneuse.agent

import com.phoneuse.memory.AppMemoryStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot

enum class StuckAction {
    NONE,
    TRIGGER_WEB_RESCUE,
    PAUSE_AND_ASK_USER,
}

/**
 * Tracks repeated coordinate loops (< 35px radius) and unchanged screen hashes.
 * - At Strike 2: triggers Auto-Web Search Rescue ([StuckAction.TRIGGER_WEB_RESCUE]).
 * - At Strike 7: NEVER ends or cancels the task — suspends cleanly via [CompletableDeferred],
 *   unlocks the screen for the user, asks in the PiP chatbox what to do, saves the user's
 *   guidance/manual fix to [AppMemoryStore], resets strikes, and resumes the exact same task!
 */
class StuckEscalationManager(
    private val appMemoryStore: AppMemoryStore? = null,
) {
    private val _stuckCount = MutableStateFlow(0)
    val stuckCount: StateFlow<Int> = _stuckCount.asStateFlow()

    private val _awaitingUserGuidance = MutableStateFlow(false)
    val awaitingUserGuidance: StateFlow<Boolean> = _awaitingUserGuidance.asStateFlow()

    private var lastX: Int? = null
    private var lastY: Int? = null
    private var lastScreenHash: Int? = null

    @Volatile
    private var pendingGuidance: CompletableDeferred<String>? = null

    fun recordActionAttempt(
        packageName: String,
        x: Int?,
        y: Int?,
        screenHashBefore: Int?,
        screenHashAfter: Int?,
    ): StuckAction {
        val sameScreen = screenHashBefore != null && screenHashAfter != null && screenHashBefore == screenHashAfter
        val sameSpot = if (x != null && y != null && lastX != null && lastY != null) {
            hypot((x - lastX!!).toDouble(), (y - lastY!!).toDouble()) < REPEAT_RADIUS_PX
        } else {
            false
        }

        lastX = x
        lastY = y
        lastScreenHash = screenHashAfter

        if (sameScreen || sameSpot) {
            val next = _stuckCount.value + 1
            _stuckCount.value = next
            if (sameScreen && x != null && y != null) {
                appMemoryStore?.recordUnresponsiveCoord(packageName, x, y, "Strike $next unchanged screen")
            }
            return when {
                next >= STRIKE_7_THRESHOLD -> StuckAction.PAUSE_AND_ASK_USER
                next == WEB_RESCUE_THRESHOLD -> StuckAction.TRIGGER_WEB_RESCUE
                else -> StuckAction.NONE
            }
        } else {
            reset()
            return StuckAction.NONE
        }
    }

    /**
     * Suspends the current task cleanly at Strike 7 WITHOUT cancelling or aborting it.
     * Unlocks the screen for the human and waits for their reply in the Floating PiP chatbox.
     */
    suspend fun pauseAndAwaitUserGuidance(packageName: String, reason: String): String {
        val deferred = CompletableDeferred<String>()
        pendingGuidance = deferred
        _awaitingUserGuidance.value = true
        HumanControlLockManager.yieldToHuman("Strike 7 pause — waiting for your guidance")
        LiveTelemetryTracker.setTier("PAUSED (STRIKE 7)")
        LiveTelemetryTracker.addChat(
            "SYSTEM",
            "Strike 7 reached ($reason). Screen unlocked for you — tell me what to do next or finish the step manually, then reply here to continue.",
        )
        return try {
            val guidance = deferred.await()
            if (guidance.isNotBlank()) {
                appMemoryStore?.saveRule(packageName, "User Strike-7 fix: $guidance")
            }
            reset()
            HumanControlLockManager.handBackToAi()
            guidance
        } finally {
            pendingGuidance = null
            _awaitingUserGuidance.value = false
        }
    }

    /** Supplies the user's answer from the Floating PiP chatbox to resume the suspended task. */
    fun submitUserGuidance(reply: String): Boolean {
        val deferred = pendingGuidance ?: return false
        return deferred.complete(reply.trim())
    }

    fun reset() {
        _stuckCount.value = 0
        lastX = null
        lastY = null
        lastScreenHash = null
    }

    companion object {
        const val REPEAT_RADIUS_PX = 35.0
        const val WEB_RESCUE_THRESHOLD = 2
        const val STRIKE_7_THRESHOLD = 7
    }
}
