package com.phoneuse.agent

import android.content.Context
import com.phoneuse.memory.AppMemoryStore
import com.phoneuse.memory.AppPlaybookManager
import com.phoneuse.memory.ExecutionLayer
import com.phoneuse.memory.ScriptFolderManager
import com.phoneuse.memory.TaskHistorySession
import com.phoneuse.memory.TaskHistoryStore
import com.phoneuse.memory.TaskStepEntry
import com.phoneuse.network.AiImagePayload
import com.phoneuse.network.ModelRouteTarget
import com.phoneuse.network.UniversalAiAdapter
import com.phoneuse.screen.LiveScreenStreamManager
import com.phoneuse.screen.ScreenMetricsHelper
import com.phoneuse.script.NativeScriptEngine
import com.phoneuse.tools.WebRescueSearchTool
import com.phoneuse.ui.FrameLineCompositor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OrchestratorConfig(
    val masterAiMode: MasterAiMode = MasterAiMode.AUTO,
    val masterChain: List<ModelRouteTarget> = emptyList(),
    val solverChain: List<ModelRouteTarget> = emptyList(),
    val webRescueApiKey: String = "",
    val webRescueOpenRouterKey: String = "",
)

/**
 * Zero-Waste 3-Tier Execution Ladder:
 * - Level 1 (On-Device Native — 0 API calls): NativeScriptEngine + matching sub-scripts
 * - Level 2 (Master AI Only — fast vision, 720p 60% JPEG with composited visual lines): DIRECT_ACT:
 * - Level 3 (Main Solver — strictly 100% TEXT-ONLY): woken ONLY when Master AI flags NEED_MAIN_SOLVER:,
 *   stuck recovery, or Auto-Web Search Rescue.
 */
class SmartOrchestrator(
    private val context: Context,
    private val adapter: UniversalAiAdapter,
    private val scripts: ScriptFolderManager,
    private val appMemory: AppMemoryStore,
    private val playbooks: AppPlaybookManager,
    private val history: TaskHistoryStore,
    private val stuckManager: StuckEscalationManager,
    private val webRescue: WebRescueSearchTool,
) {
    private val scriptEngine = NativeScriptEngine(scripts)

    private val _masterAiMode = MutableStateFlow(MasterAiMode.AUTO)
    val masterAiMode: StateFlow<MasterAiMode> = _masterAiMode.asStateFlow()

    fun setMasterAiMode(mode: MasterAiMode) {
        _masterAiMode.value = mode
    }

    suspend fun runGoal(
        goal: String,
        device: DeviceController?,
        config: OrchestratorConfig,
        readOnlyChat: Boolean = false,
    ): String {
        val startedAt = System.currentTimeMillis()
        val metrics = ScreenMetricsHelper.current(context)
        val snap = if (device != null) runCatching { device.snapshot() }.getOrNull() else null
        val pkg = snap?.packageName.orEmpty()
        val steps = mutableListOf<TaskStepEntry>()
        var totalIn = 0
        var totalOut = 0

        LiveTelemetryTracker.startRun("LEVEL 1: NATIVE")
        LiveTelemetryTracker.addChat("USER", goal)

        // Auto-yield on password / OTP / CAPTCHA before acting
        if (!readOnlyChat && snap != null) {
            val yieldReason = HumanControlLockManager.inspectAndAutoYieldIfSensitive(snap)
            if (yieldReason != null) {
                val reply = stuckManager.pauseAndAwaitUserGuidance(pkg, yieldReason)
                steps += TaskStepEntry(layer = ExecutionLayer.HUMAN, description = "Auto-yield ($yieldReason): $reply")
            }
        }

        // Level 1: Matching Native Script (0 API calls)
        if (!readOnlyChat && device != null) {
            val matching = scripts.findMatchingScript(goal)
            if (matching != null) {
                LiveTelemetryTracker.setTier("LEVEL 1: NATIVE")
                val report = scriptEngine.execute(
                    matching.content,
                    device,
                    playbook = playbooks.getPlaybook(pkg),
                    onLog = { LiveTelemetryTracker.addChat("NATIVE", it) },
                )
                steps += TaskStepEntry(
                    layer = ExecutionLayer.NATIVE_SCRIPT,
                    description = "Ran ${matching.path} (${report.executedCommands.size} cmds)",
                )
                if (report.handoffPrompt.isNullOrBlank()) {
                    val summary = "Completed native script ${matching.path} (0 API calls)."
                    recordDone(goal, pkg, metrics.orientation.name, "DONE", startedAt, totalIn, totalOut, steps)
                    return summary
                }
            }
        }

        // Prepare live frame copy with shared lines/grid burned in for Master AI
        val readableNodes = snap?.roots?.size ?: 0
        val useMaster = SmartEscalationGate.shouldUseMasterAi(
            mode = _masterAiMode.value,
            hasMasterModel = config.masterChain.any { it.isConfigured },
            isHorizontalGame = metrics.isHorizontal,
            readableNodeCount = readableNodes,
            studyModeActive = playbooks.studyModeActive.value,
        )

        var solverPromptContext = buildString {
            appendLine("Goal: $goal")
            appendLine("Package: ${pkg.ifBlank { "unknown" }}")
            appendLine("Screen: ${metrics.summary()}")
            val memSummary = appMemory.promptSummaryFor(pkg)
            if (memSummary.isNotBlank()) appendLine(memSummary)
            if (readOnlyChat) appendLine("Mode: READ-ONLY Q&A. Do not suggest destructive taps.")
        }

        // Level 2: Master AI (fast vision)
        if (useMaster) {
            LiveTelemetryTracker.setTier("LEVEL 2: MASTER AI")
            LiveTelemetryTracker.clearLiveStream()
            val images = buildList {
                val frame = LiveScreenStreamManager.copyLatestFrame()
                if (frame != null) {
                    val jpeg = FrameLineCompositor.burnToJpeg(frame, metrics.widthPx.toFloat(), metrics.heightPx.toFloat(), 60)
                    frame.recycle()
                    add(AiImagePayload(jpeg))
                } else if (device != null) {
                    val shot = runCatching { device.screenshot() }.getOrNull()
                    if (shot != null) add(AiImagePayload(shot.jpeg))
                }
            }

            val masterRes = adapter.streamWithFailover(
                chain = config.masterChain,
                systemPrompt = MASTER_SYSTEM_PROMPT,
                userPrompt = solverPromptContext,
                images = images,
                textOnly = false,
                onThoughtDelta = { LiveTelemetryTracker.appendThought(it) },
                onContentDelta = { LiveTelemetryTracker.appendContent(it) },
                onFailover = { failed, reason, next ->
                    LiveTelemetryTracker.addChat("SYSTEM", "Master failover: ${failed.modelId} ($reason) -> ${next?.modelId ?: "none"}")
                },
            )
            totalIn += masterRes.inputTokens
            totalOut += masterRes.outputTokens
            LiveTelemetryTracker.recordTokens(masterRes.inputTokens, masterRes.outputTokens)
            scripts.applyAiWriteDirectives(masterRes.content)
            steps += TaskStepEntry(
                layer = ExecutionLayer.MASTER_AI,
                description = "${masterRes.modelUsed}: ${masterRes.content.take(120)}",
                inputTokens = masterRes.inputTokens,
                outputTokens = masterRes.outputTokens,
            )

            when (val decision = SmartEscalationGate.parseMasterResponse(masterRes.content)) {
                is MasterAiDecision.DirectAct -> {
                    LiveTelemetryTracker.addChat("MASTER", "DIRECT_ACT: ${decision.instruction}")
                    recordDone(goal, pkg, metrics.orientation.name, "DONE", startedAt, totalIn, totalOut, steps)
                    return decision.instruction
                }
                is MasterAiDecision.NeedMainSolver -> {
                    solverPromptContext += "\nMaster AI escalation reason: ${decision.reason}\nMaster visual report:\n${masterRes.content}"
                }
                is MasterAiDecision.Plain -> {
                    if (config.solverChain.none { it.isConfigured }) {
                        LiveTelemetryTracker.addChat("MASTER", decision.text)
                        recordDone(goal, pkg, metrics.orientation.name, "DONE", startedAt, totalIn, totalOut, steps)
                        return decision.text
                    }
                    solverPromptContext += "\nMaster visual report:\n${decision.text}"
                }
            }
        }

        // Auto-Web Search Rescue at Strike 2
        if (stuckManager.stuckCount.value == StuckEscalationManager.WEB_RESCUE_THRESHOLD) {
            LiveTelemetryTracker.setTier("WEB RESCUE")
            val rescue = webRescue.searchAndRemember(pkg, "$pkg $goal workaround")
            steps += TaskStepEntry(layer = ExecutionLayer.WEB_RESCUE, description = rescue.take(140))
            LiveTelemetryTracker.addChat("RESCUE", rescue.take(260))
            solverPromptContext += "\nAuto-Web Search Rescue results:\n$rescue"
        }

        // Level 3: Main Solver (STRICTLY 100% TEXT-ONLY!)
        if (config.solverChain.any { it.isConfigured }) {
            LiveTelemetryTracker.setTier("LEVEL 3: MAIN SOLVER")
            LiveTelemetryTracker.clearLiveStream()
            val solverRes = adapter.streamWithFailover(
                chain = config.solverChain,
                systemPrompt = SOLVER_SYSTEM_PROMPT,
                userPrompt = solverPromptContext,
                images = emptyList(),
                textOnly = true, // ENFORCED: never send image_url/inlineData to Main Solver
                onThoughtDelta = { LiveTelemetryTracker.appendThought(it) },
                onContentDelta = { LiveTelemetryTracker.appendContent(it) },
                onFailover = { failed, reason, next ->
                    LiveTelemetryTracker.addChat("SYSTEM", "Solver failover: ${failed.modelId} ($reason) -> ${next?.modelId ?: "none"}")
                },
            )
            totalIn += solverRes.inputTokens
            totalOut += solverRes.outputTokens
            LiveTelemetryTracker.recordTokens(solverRes.inputTokens, solverRes.outputTokens)
            scripts.applyAiWriteDirectives(solverRes.content)
            steps += TaskStepEntry(
                layer = ExecutionLayer.MAIN_SOLVER,
                description = "${solverRes.modelUsed}: ${solverRes.content.take(120)}",
                inputTokens = solverRes.inputTokens,
                outputTokens = solverRes.outputTokens,
            )
            LiveTelemetryTracker.addChat("SOLVER", solverRes.content)
            recordDone(goal, pkg, metrics.orientation.name, "DONE", startedAt, totalIn, totalOut, steps)
            return solverRes.content
        }

        val fallbackMsg = "No Master AI or Main Solver configured yet. Configure models in Settings."
        LiveTelemetryTracker.addChat("SYSTEM", fallbackMsg)
        recordDone(goal, pkg, metrics.orientation.name, "NO_MODEL", startedAt, totalIn, totalOut, steps)
        return fallbackMsg
    }

    private fun recordDone(
        goal: String,
        pkg: String,
        orientation: String,
        status: String,
        startedAtMs: Long,
        inTokens: Int,
        outTokens: Int,
        steps: List<TaskStepEntry>,
    ) {
        val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        LiveTelemetryTracker.finishRun("IDLE")
        history.recordSession(
            TaskHistorySession(
                goal = goal,
                packageName = pkg,
                orientation = orientation,
                status = status,
                durationMs = duration,
                inputTokens = inTokens,
                outputTokens = outTokens,
                steps = steps,
            ),
        )
    }

    companion object {
        private const val MASTER_SYSTEM_PROMPT =
            "You are Master AI (fast visual perception tier). Inspect the frame and any drawn Cyan/Amber/Red lines.\n" +
                "If a direct move or answer suffices, reply starting with `DIRECT_ACT:`.\n" +
                "If deep math, strategy, or stuck recovery is required, reply starting with `NEED_MAIN_SOLVER:` followed by the exact visual state in text."

        private const val SOLVER_SYSTEM_PROMPT =
            "You are the Main Solver (100% text-only reasoning tier). Provide exact steps, strategy, or fixes.\n" +
                "You may save reusable scripts via `WRITE_SUBSCRIPT[folder/name]: command`."
    }
}
