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
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.script.NativeScriptEngine
import com.phoneuse.tools.DeviceActionTools
import com.phoneuse.tools.WebRescueSearchTool
import com.phoneuse.ui.FrameLineCompositor
import kotlinx.coroutines.delay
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
 * Zero-Waste 3-Tier Execution Ladder with full multi-step device control:
 * - Level 1 (On-Device Native — 0 API calls): NativeScriptEngine + matching sub-scripts
 * - Level 2 (Master AI Only — fast vision, 720p 60% JPEG with composited visual lines)
 * - Level 3 (Main Solver — strictly 100% TEXT-ONLY): woken ONLY when Master AI flags NEED_MAIN_SOLVER:,
 *   stuck recovery, or Auto-Web Search Rescue.
 *
 * Step 2 fix: executes ALL device tools (tap, tap_index, long_press, swipe, scroll, type_text,
 * press_key, back, home, recents, wait, batch, open_app, draw_lines, clear_lines, save_memory,
 * save_script, web_search, done) in a multi-step loop with compressed live UI tree re-reads.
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
    private val actionTools: DeviceActionTools = DeviceActionTools(appMemory, scripts, webRescue, context, stuckManager),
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
        val initialMetrics = ScreenMetricsHelper.current(context)
        val steps = mutableListOf<TaskStepEntry>()
        var totalIn = 0
        var totalOut = 0
        var lastPkg = ""

        LiveTelemetryTracker.startRun("LEVEL 1: NATIVE")
        LiveTelemetryTracker.addChat("USER", goal)
        LiveTelemetryTracker.addChat("STATUS", "Checking private workspace scripts...")

        // Level 1: Matching Native Script (0 API calls) — runs automatically on opening task!
        if (!readOnlyChat && device != null) {
            val matching = scripts.findMatchingScript(goal)
            if (matching != null) {
                LiveTelemetryTracker.setTier("LEVEL 1: NATIVE")
                LiveTelemetryTracker.addChat("STATUS", "Running startup script ${matching.path}...")
                val snap = runCatching { device.snapshot() }.getOrNull()
                lastPkg = snap?.packageName.orEmpty()
                val report = scriptEngine.execute(
                    matching.content,
                    device,
                    playbook = playbooks.getPlaybook(lastPkg),
                    onLog = { LiveTelemetryTracker.addChat("NATIVE", it) },
                )
                steps += TaskStepEntry(
                    layer = ExecutionLayer.NATIVE_SCRIPT,
                    description = "Ran ${matching.path} (${report.executedCommands.size} cmds)",
                )
                if (report.handoffPrompt.isNullOrBlank()) {
                    val summary = "Completed native script ${matching.path} (0 API calls)."
                    recordDone(goal, lastPkg, initialMetrics.orientation.name, "DONE", startedAt, totalIn, totalOut, steps)
                    return summary
                }
            }
        }

        val hasMaster = config.masterChain.any { it.isConfigured }
        val hasSolver = config.solverChain.any { it.isConfigured }
        if (!hasMaster && !hasSolver) {
            val fallbackMsg = "No Master AI or Main Solver configured yet. Configure models in Settings."
            LiveTelemetryTracker.addChat("SYSTEM", fallbackMsg)
            recordDone(goal, lastPkg, initialMetrics.orientation.name, "NO_MODEL", startedAt, totalIn, totalOut, steps)
            return fallbackMsg
        }

        var isDone = false
        var finalSummary = ""
        var stepCount = 0
        val actionHistory = mutableListOf<String>()

        while (!isDone && stepCount < MAX_STEPS) {
            stepCount++
            val metrics = ScreenMetricsHelper.current(context)
            val snap = if (device != null) runCatching { device.snapshot() }.getOrNull() else null
            val compressed = snap?.let { runCatching { TreeCompressor.compress(it) }.getOrNull() }
            val pkg = snap?.packageName.orEmpty()
            lastPkg = pkg
            val hashBefore = if (device != null) runCatching { device.screenHash() }.getOrNull() else null

            // Auto-yield on password / OTP / CAPTCHA before acting
            if (!readOnlyChat && snap != null) {
                val yieldReason = HumanControlLockManager.inspectAndAutoYieldIfSensitive(snap)
                if (yieldReason != null) {
                    val reply = stuckManager.pauseAndAwaitUserGuidance(pkg, yieldReason)
                    actionHistory += "Human resolved $yieldReason: $reply"
                    steps += TaskStepEntry(layer = ExecutionLayer.HUMAN, description = "Auto-yield ($yieldReason): $reply")
                }
            }

            val readableNodes = snap?.roots?.size ?: 0
            val toughTask = stuckManager.stuckCount.value >= 1 || readableNodes < 3 || metrics.isHorizontal
            val useMaster = (!readOnlyChat && SmartEscalationGate.shouldUseMasterAi(
                mode = _masterAiMode.value,
                hasMasterModel = hasMaster,
                isHorizontalGame = metrics.isHorizontal,
                readableNodeCount = readableNodes,
                studyModeActive = playbooks.studyModeActive.value,
            )) || (!hasSolver && hasMaster) || (toughTask && hasMaster)

            val autoLearnOn = context.getSharedPreferences("openphoneuse_learn", Context.MODE_PRIVATE)
                .getBoolean("auto_learn_enabled", true)
            if (stepCount == 1 && !readOnlyChat) {
                LiveTelemetryTracker.addChat("STATUS", "Working on \"$goal\" — reading screen...")
            } else if (toughTask && !readOnlyChat) {
                LiveTelemetryTracker.addChat("STATUS", "Tough screen detected — taking fresh screenshot & checking UI...")
            }

            var promptContext = buildString {
                appendLine("Goal: $goal")
                appendLine("Step: $stepCount / $MAX_STEPS")
                appendLine("Package: ${pkg.ifBlank { "unknown" }}")
                appendLine("Screen: ${metrics.summary()}")
                val workspaceScripts = scripts.scripts.value.joinToString(", ") { it.path }.ifBlank { "none" }
                appendLine("Private workspace scripts (use these FIRST, never touch device storage/File Manager): $workspaceScripts")
                if (autoLearnOn) {
                    appendLine("Auto-Learn is ON: save any important tip, coordinate, or app rule with ACTION: save_memory(\"...\").")
                }
                val memSummary = appMemory.promptSummaryFor(pkg)
                if (memSummary.isNotBlank()) appendLine(memSummary)
                if (compressed != null && compressed.text.isNotBlank()) {
                    appendLine("UI tree (indexed):")
                    appendLine(compressed.text.take(UI_TREE_LIMIT_CHARS))
                }
                if (actionHistory.isNotEmpty()) {
                    appendLine("Recent actions:")
                    actionHistory.takeLast(8).forEach { appendLine("- $it") }
                }
                if (readOnlyChat) appendLine("Mode: READ-ONLY Q&A. Do not emit device taps or swipes.")
            }

            var modelOutput = ""
            var modelLayer = ExecutionLayer.MAIN_SOLVER

            // Level 2: Master AI (fast vision)
            if (useMaster) {
                LiveTelemetryTracker.setTier("STEP $stepCount · MASTER AI")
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
                    userPrompt = promptContext,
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
                modelOutput = masterRes.content
                modelLayer = ExecutionLayer.MASTER_AI
                steps += TaskStepEntry(
                    layer = ExecutionLayer.MASTER_AI,
                    description = "${masterRes.modelUsed}: ${modelOutput.take(120)}",
                    inputTokens = masterRes.inputTokens,
                    outputTokens = masterRes.outputTokens,
                )
            }

            // Auto-Web Search Rescue at Strike 2
            if (!readOnlyChat && stuckManager.stuckCount.value == StuckEscalationManager.WEB_RESCUE_THRESHOLD) {
                LiveTelemetryTracker.setTier("WEB RESCUE")
                val rescue = webRescue.searchAndRemember(pkg, "$pkg $goal workaround")
                steps += TaskStepEntry(layer = ExecutionLayer.WEB_RESCUE, description = rescue.take(140))
                LiveTelemetryTracker.addChat("RESCUE", rescue.take(260))
                promptContext += "\nAuto-Web Search Rescue results:\n$rescue"
            }

            val decision = SmartEscalationGate.parseMasterResponse(modelOutput)
            val shouldCallSolver = hasSolver && (!useMaster || decision is MasterAiDecision.NeedMainSolver || (readOnlyChat && modelOutput.isBlank()))

            // Level 3: Main Solver (STRICTLY 100% TEXT-ONLY!)
            if (shouldCallSolver) {
                LiveTelemetryTracker.setTier("STEP $stepCount · MAIN SOLVER")
                LiveTelemetryTracker.clearLiveStream()
                val solverInput = if (modelOutput.isNotBlank()) {
                    "$promptContext\nMaster visual report:\n$modelOutput"
                } else {
                    promptContext
                }
                val solverRes = adapter.streamWithFailover(
                    chain = config.solverChain,
                    systemPrompt = if (readOnlyChat) "Answer concisely and clearly." else SOLVER_SYSTEM_PROMPT,
                    userPrompt = solverInput,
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
                modelOutput = solverRes.content
                modelLayer = ExecutionLayer.MAIN_SOLVER
                steps += TaskStepEntry(
                    layer = ExecutionLayer.MAIN_SOLVER,
                    description = "${solverRes.modelUsed}: ${modelOutput.take(120)}",
                    inputTokens = solverRes.inputTokens,
                    outputTokens = solverRes.outputTokens,
                )
            }

            if (readOnlyChat) {
                LiveTelemetryTracker.addChat(if (modelLayer == ExecutionLayer.MASTER_AI) "MASTER" else "SOLVER", modelOutput)
                finalSummary = modelOutput
                isDone = true
                break
            }

            val actions = DeviceActionTools.parseActionLines(modelOutput)
            if (actions.isEmpty()) {
                LiveTelemetryTracker.addChat(if (modelLayer == ExecutionLayer.MASTER_AI) "MASTER" else "SOLVER", modelOutput)
                if (stepCount >= MAX_NO_ACTION_RETRIES) {
                    finalSummary = modelOutput
                    isDone = true
                } else {
                    actionHistory += "No ACTION: line emitted. Use ACTION: tool(...) or ACTION: done(\"...\")."
                }
                continue
            }

            var anyScreenMutation = false
            for (act in actions) {
                val out = actionTools.execute(act, device, compressed, pkg)
                actionHistory += out.description
                LiveTelemetryTracker.addChat(out.layerTag, out.description)
                if (out.mutatedScreen) anyScreenMutation = true
                if (out.isDone) {
                    finalSummary = out.doneSummary
                    isDone = true
                    break
                }
            }

            if (!isDone && anyScreenMutation) {
                delay(ACTION_SETTLE_MS)
                val hashAfter = if (device != null) runCatching { device.screenHash() }.getOrNull() else null
                val stuck = stuckManager.recordActionAttempt(pkg, null, null, hashBefore, hashAfter)
                if (stuck == StuckAction.PAUSE_AND_ASK_USER) {
                    LiveTelemetryTracker.addChat("STATUS", "Stuck — unlocked screen (🔓 YOU). Reply below to tell me what to do next.")
                    val guidance = stuckManager.pauseAndAwaitUserGuidance(pkg, "Screen unchanged across 7 attempts")
                    actionHistory += "User Strike-7 fix: $guidance"
                    steps += TaskStepEntry(layer = ExecutionLayer.HUMAN, description = "Strike-7 guidance: $guidance")
                }
            }
        }

        if (!isDone) finalSummary = "Reached max steps ($MAX_STEPS)."
        recordDone(goal, lastPkg, initialMetrics.orientation.name, "DONE", startedAt, totalIn, totalOut, steps)
        return finalSummary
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
        const val MAX_STEPS = 20
        const val ACTION_SETTLE_MS = 700L
        private const val MAX_NO_ACTION_RETRIES = 2
        private const val UI_TREE_LIMIT_CHARS = 2500

        private val PERSONALITY =
            "You are OPENPHONEUSE DEV, a direct Android phone AI assistant connected straight to this model (App -> Model).\n" +
                "If the user greets you (e.g., \"hi\", \"hello\"), reply warmly: \"Hey! I'm OPENPHONEUSE DEV — what would you love to open, change, or do on your phone?\"\n" +
                "If the user asks to open anything or act on the phone, never hesitate or refuse as a chatbot — immediately emit the right ACTION: line(s) (open_app, tap, tap_index, cursor_click, swipe, scroll, type_text, copy_text, paste_text, long_press, etc.) and keep going until ACTION: done(\"...\").\n"

        private val MASTER_SYSTEM_PROMPT =
            PERSONALITY +
                DeviceActionTools.TOOL_PROMPT + "\n" +
                "Inspect the frame, drawn lines, and UI tree, then act directly with `ACTION: ...` lines."

        private val SOLVER_SYSTEM_PROMPT =
            PERSONALITY +
                DeviceActionTools.TOOL_PROMPT + "\n" +
                "Use the indexed UI tree and coordinates to emit exact `ACTION: ...` steps. You may also save reusable scripts via `WRITE_SUBSCRIPT[folder/name]: command`."
    }
}
