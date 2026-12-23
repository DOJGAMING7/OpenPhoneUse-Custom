package com.phoneuse.script

import com.phoneuse.agent.DeviceController
import com.phoneuse.memory.GamePlaybook
import com.phoneuse.memory.InputMechanic
import com.phoneuse.memory.ScriptFolderManager
import com.phoneuse.ui.FrameLineCompositor
import com.phoneuse.ui.LineKind
import com.phoneuse.ui.VisualArrowLine
import kotlinx.coroutines.delay

data class ScriptExecutionReport(
    val executedCommands: List<String>,
    val handoffPrompt: String? = null,
    val gridEnabled: Boolean = false,
)

/**
 * Executes native sub-script commands locally at 0 API cost:
 *   OPEN_APP: com.chess
 *   GRID: ON | OFF
 *   WAIT_TURN: 15s
 *   DRAW_AND_MOVE: e2 -> e4 | "King's Pawn"
 *   PRED: e7 -> e5 | "Expected reply"
 *   TRAP: d1 -> h5 | "Queen threat"
 *   TAP: 540,1200
 *   HANDOFF_TO_AI: "Analyze opponent reply"
 */
class NativeScriptEngine(
    private val scripts: ScriptFolderManager,
) {
    suspend fun execute(
        scriptPathOrContent: String,
        device: DeviceController,
        playbook: GamePlaybook? = null,
        onLog: (String) -> Unit = {},
    ): ScriptExecutionReport {
        val raw = scripts.getScript(scriptPathOrContent)?.content ?: scriptPathOrContent
        val executed = mutableListOf<String>()
        var handoff: String? = null
        var gridOn = FrameLineCompositor.grid != null

        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            when {
                line.startsWith("OPEN_APP:", ignoreCase = true) -> {
                    val pkg = line.substringAfter(":").trim()
                    if (pkg.isNotEmpty()) {
                        device.launchApp(pkg)
                        executed += "OPEN_APP:$pkg"
                        onLog("[NATIVE] Opened $pkg")
                        delay(450L)
                    }
                }

                line.startsWith("GRID:", ignoreCase = true) -> {
                    val on = line.substringAfter(":").trim().equals("ON", ignoreCase = true)
                    gridOn = on
                    FrameLineCompositor.setGridEnabled(if (on) playbook?.boardBounds?.toCalibratedGrid() else null)
                    executed += "GRID:${if (on) "ON" else "OFF"}"
                    onLog("[NATIVE] Grid ${if (on) "ON" else "OFF"}")
                }

                line.startsWith("WAIT_TURN:", ignoreCase = true) -> {
                    val token = line.substringAfter(":").trim().lowercase().removeSuffix("s")
                    val seconds = token.toLongOrNull()?.coerceIn(1L, 120L) ?: 10L
                    val hashStart = runCatching { device.screenHash() }.getOrNull()
                    val deadline = System.currentTimeMillis() + seconds * 1000L
                    while (System.currentTimeMillis() < deadline) {
                        delay(450L)
                        val now = runCatching { device.screenHash() }.getOrNull()
                        if (hashStart != null && now != null && now != hashStart) break
                    }
                    executed += "WAIT_TURN:${seconds}s"
                    onLog("[NATIVE] Waited turn (${seconds}s cap)")
                }

                line.startsWith("DRAW_AND_MOVE:", ignoreCase = true) -> {
                    val spec = line.substringAfter(":").trim()
                    val parsed = parseArrowSpec(spec, playbook, LineKind.MOVE)
                    if (parsed != null) {
                        FrameLineCompositor.addLine(parsed)
                        val x1 = parsed.x1.toInt()
                        val y1 = parsed.y1.toInt()
                        val x2 = parsed.x2.toInt()
                        val y2 = parsed.y2.toInt()
                        if (playbook?.inputMechanic == InputMechanic.DRAG) {
                            device.swipe(x1, y1, x2, y2, durationMs = 320L)
                        } else {
                            device.tap(x1, y1)
                            delay(140L)
                            device.tap(x2, y2)
                        }
                        executed += "DRAW_AND_MOVE:$spec"
                        onLog("[NATIVE] Move ${parsed.label.ifBlank { spec }}")
                    }
                }

                line.startsWith("PRED:", ignoreCase = true) -> {
                    val spec = line.substringAfter(":").trim()
                    parseArrowSpec(spec, playbook, LineKind.PREDICTION)?.let {
                        FrameLineCompositor.addLine(it)
                        executed += "PRED:$spec"
                        onLog("[NATIVE] Prediction line drawn")
                    }
                }

                line.startsWith("TRAP:", ignoreCase = true) -> {
                    val spec = line.substringAfter(":").trim()
                    parseArrowSpec(spec, playbook, LineKind.TRAP)?.let {
                        FrameLineCompositor.addLine(it)
                        executed += "TRAP:$spec"
                        onLog("[NATIVE] Trap line drawn")
                    }
                }

                line.startsWith("TAP:", ignoreCase = true) -> {
                    val coords = line.substringAfter(":").trim().split(",").mapNotNull { it.trim().toIntOrNull() }
                    if (coords.size >= 2) {
                        device.tap(coords[0], coords[1])
                        executed += "TAP:${coords[0]},${coords[1]}"
                        onLog("[NATIVE] Tap (${coords[0]}, ${coords[1]})")
                        delay(200L)
                    }
                }

                line.startsWith("HANDOFF_TO_AI:", ignoreCase = true) -> {
                    handoff = line.substringAfter(":").trim().trim('"')
                    executed += "HANDOFF_TO_AI"
                    onLog("[NATIVE] Handoff to AI: $handoff")
                    break
                }
            }
        }
        return ScriptExecutionReport(executed, handoff, gridOn)
    }

    private fun parseArrowSpec(spec: String, playbook: GamePlaybook?, kind: LineKind): VisualArrowLine? {
        val parts = spec.split("|", limit = 2)
        val movePart = parts[0].trim()
        val label = parts.getOrNull(1)?.trim()?.trim('"').orEmpty()
        val endpoints = movePart.split("->").map { it.trim() }
        if (endpoints.size != 2) return null

        val p1 = resolvePoint(endpoints[0], playbook) ?: return null
        val p2 = resolvePoint(endpoints[1], playbook) ?: return null
        return VisualArrowLine(p1.first.toFloat(), p1.second.toFloat(), p2.first.toFloat(), p2.second.toFloat(), label, kind)
    }

    private fun resolvePoint(token: String, playbook: GamePlaybook?): Pair<Int, Int>? {
        if (token.contains(",")) {
            val nums = token.split(",").mapNotNull { it.trim().toIntOrNull() }
            if (nums.size >= 2) return nums[0] to nums[1]
        }
        val bounds = playbook?.boardBounds ?: FrameLineCompositor.grid?.let {
            com.phoneuse.memory.BoardBounds(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt(), it.cols, it.rows)
        }
        return bounds?.squareToCoordinates(token, playbook?.isFlipped == true)
    }
}
