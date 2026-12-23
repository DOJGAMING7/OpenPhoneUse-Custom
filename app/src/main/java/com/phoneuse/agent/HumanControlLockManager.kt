package com.phoneuse.agent

import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ControlOwner {
    AI,
    HUMAN,
}

/**
 * 1-Tap Human Takeover + automatic safety yield on password fields, OTP prompts, or CAPTCHAs.
 * Drives the [🔒 AI / 🔓 YOU] pill on the Floating PiP window.
 */
object HumanControlLockManager {
    private val _owner = MutableStateFlow(ControlOwner.AI)
    val owner: StateFlow<ControlOwner> = _owner.asStateFlow()

    private val _autoYieldReason = MutableStateFlow<String?>(null)
    val autoYieldReason: StateFlow<String?> = _autoYieldReason.asStateFlow()

    val isHumanControlled: Boolean get() = _owner.value == ControlOwner.HUMAN

    fun toggle(): ControlOwner {
        val next = if (_owner.value == ControlOwner.AI) ControlOwner.HUMAN else ControlOwner.AI
        _owner.value = next
        if (next == ControlOwner.AI) _autoYieldReason.value = null
        return next
    }

    fun yieldToHuman(reason: String) {
        _autoYieldReason.value = reason
        _owner.value = ControlOwner.HUMAN
        LiveTelemetryTracker.addChat("SYSTEM", "Control yielded to YOU: $reason")
    }

    fun handBackToAi() {
        _autoYieldReason.value = null
        _owner.value = ControlOwner.AI
        LiveTelemetryTracker.addChat("SYSTEM", "Control returned to AI")
    }

    /**
     * Scans a live [ScreenSnapshot] for password fields (`AccessibilityNodeInfo.isPassword`),
     * OTP verification prompts, or CAPTCHA text, and yields control immediately when found.
     */
    fun inspectAndAutoYieldIfSensitive(snapshot: ScreenSnapshot): String? {
        val reason = detectSensitivePrompt(snapshot.roots) ?: return null
        yieldToHuman(reason)
        return reason
    }

    fun detectSensitivePrompt(roots: List<UiNode>): String? {
        val stack = ArrayDeque(roots)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.password) return "Password field detected"
            val combined = listOfNotNull(node.text, node.contentDescription, node.hint)
                .joinToString(" ")
                .lowercase()
            if (combined.isNotBlank()) {
                when {
                    combined.contains("captcha") || combined.contains("verify you are human") || combined.contains("i'm not a robot") ->
                        return "CAPTCHA challenge detected"
                    combined.contains("one-time password") || combined.contains("otp") || combined.contains("verification code") ->
                        return "OTP / verification code detected"
                }
            }
            stack.addAll(node.children)
        }
        return null
    }
}
