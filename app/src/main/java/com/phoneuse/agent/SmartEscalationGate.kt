package com.phoneuse.agent

enum class MasterAiMode {
    OFF,
    AUTO,
    ALWAYS_ON,
}

sealed interface MasterAiDecision {
    /** Execute immediately without waking up Main Solver. */
    data class DirectAct(val instruction: String) : MasterAiDecision

    /** Wake up the text-only Main Solver model for heavy math, strategy, or stuck recovery. */
    data class NeedMainSolver(val reason: String) : MasterAiDecision

    /** Generic response with no explicit escalation prefix. */
    data class Plain(val text: String) : MasterAiDecision
}

/**
 * Parses Master AI routing tags and decides whether Level 3 (text-only Main Solver) should wake up.
 */
object SmartEscalationGate {
    private const val DIRECT_PREFIX = "DIRECT_ACT:"
    private const val SOLVER_PREFIX = "NEED_MAIN_SOLVER:"

    fun parseMasterResponse(raw: String): MasterAiDecision {
        val trimmed = raw.trim()
        val line = trimmed.lineSequence().firstOrNull {
            it.trimStart().startsWith(DIRECT_PREFIX, ignoreCase = true) ||
                it.trimStart().startsWith(SOLVER_PREFIX, ignoreCase = true)
        }?.trim() ?: trimmed

        return when {
            line.startsWith(DIRECT_PREFIX, ignoreCase = true) ->
                MasterAiDecision.DirectAct(line.substringAfter(":").trim())
            line.startsWith(SOLVER_PREFIX, ignoreCase = true) ->
                MasterAiDecision.NeedMainSolver(line.substringAfter(":").trim())
            else -> MasterAiDecision.Plain(trimmed)
        }
    }

    fun shouldUseMasterAi(
        mode: MasterAiMode,
        hasMasterModel: Boolean,
        isHorizontalGame: Boolean,
        readableNodeCount: Int,
        studyModeActive: Boolean,
    ): Boolean {
        if (!hasMasterModel || mode == MasterAiMode.OFF) return false
        if (mode == MasterAiMode.ALWAYS_ON) return true
        return isHorizontalGame || readableNodeCount < 3 || studyModeActive
    }
}
