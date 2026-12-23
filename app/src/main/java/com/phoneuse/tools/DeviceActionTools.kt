package com.phoneuse.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneuse.agent.DeviceController
import com.phoneuse.agent.GlobalAction
import com.phoneuse.agent.HumanControlLockManager
import com.phoneuse.agent.LiveTelemetryTracker
import com.phoneuse.agent.StuckEscalationManager
import com.phoneuse.memory.AppMemoryStore
import com.phoneuse.memory.ScriptFolderManager
import com.phoneuse.script.NativeScriptEngine
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode
import com.phoneuse.service.AccessibilityTreeReader
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.CalibratedGrid
import com.phoneuse.ui.FrameLineCompositor
import com.phoneuse.ui.LineKind
import com.phoneuse.ui.PrecisionCursorOverlay
import com.phoneuse.ui.VisualArrowLine
import com.phoneuse.ui.VisualLineOverlayView
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

data class ParsedDeviceAction(
    val name: String,
    val args: List<String>,
    val raw: String,
)

data class DeviceActionOutcome(
    val description: String,
    val mutatedScreen: Boolean = false,
    val isDone: Boolean = false,
    val doneSummary: String = "",
    val layerTag: String = "ACTION",
)

/**
 * Universal device-control executor for SmartOrchestrator so ANY model can fully operate
 * the Android device (not just open_app):
 *   open_app, tap, tap_index, long_press, swipe, scroll, type_text, press_key,
 *   back, home, recents, wait, batch, draw_lines, clear_lines,
 *   save_memory, save_script, web_search, done
 */
class DeviceActionTools(
    private val appMemory: AppMemoryStore,
    private val scripts: ScriptFolderManager,
    private val webRescue: WebRescueSearchTool,
    private val context: Context? = null,
    private val stuckManager: StuckEscalationManager? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun execute(
        action: ParsedDeviceAction,
        device: DeviceController?,
        screen: CompressedScreen?,
        packageName: String,
    ): DeviceActionOutcome {
        val name = action.name.lowercase()
        val args = action.args
        return when (name) {
            "open_app" -> {
                val pkg = args.firstOrNull().orEmpty().trim()
                if (device == null || pkg.isEmpty()) return DeviceActionOutcome("open_app skipped (no device/pkg)")
                val ok = runCatching { device.launchApp(pkg) }.getOrDefault(false)
                DeviceActionOutcome("open_app($pkg) -> $ok", mutatedScreen = ok)
            }

            "tap" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("tap missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("tap missing y")
                if (device == null) return DeviceActionOutcome("tap($x,$y) skipped (Accessibility off)")
                val ok = runCatching { device.tap(x, y) }.getOrDefault(false)
                DeviceActionOutcome("tap($x, $y) -> $ok", mutatedScreen = ok)
            }

            "tap_index" -> {
                val idx = args.firstOrNull()?.toIntOrNull() ?: return DeviceActionOutcome("tap_index missing index")
                if (device == null || screen == null) return DeviceActionOutcome("tap_index($idx) skipped (no screen)")
                val node = screen.elements[idx] ?: return DeviceActionOutcome("tap_index($idx) not found")
                val clicked = runCatching { device.click(node) }.getOrDefault(false)
                val ok = if (clicked) true else {
                    val (cx, cy) = screen.tapPoint(idx)
                    runCatching { device.tap(cx, cy) }.getOrDefault(false)
                }
                DeviceActionOutcome("tap_index($idx) -> $ok", mutatedScreen = ok)
            }

            "long_press" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("long_press missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("long_press missing y")
                if (device == null) return DeviceActionOutcome("long_press($x,$y) skipped (Accessibility off)")
                context?.let { PrecisionCursorOverlay.moveTo(it, x, y, durationMs = 150L, pulseClick = true) }
                val ok = runCatching { device.longPress(x, y) }.getOrDefault(false)
                DeviceActionOutcome("long_press($x, $y) -> $ok", mutatedScreen = ok)
            }

            "double_tap" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("double_tap missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("double_tap missing y")
                if (device == null) return DeviceActionOutcome("double_tap($x,$y) skipped (Accessibility off)")
                context?.let { PrecisionCursorOverlay.moveTo(it, x, y, durationMs = 120L, pulseClick = true) }
                val ok = runCatching { device.multiTap(x, y, 2) }.getOrDefault(false)
                DeviceActionOutcome("double_tap($x, $y) -> $ok", mutatedScreen = ok)
            }

            "cursor_move" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_move missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_move missing y")
                context?.let { PrecisionCursorOverlay.moveTo(it, x, y, durationMs = 240L, pulseClick = false) }
                DeviceActionOutcome("cursor_move($x, $y)", mutatedScreen = false, layerTag = "CURSOR")
            }

            "cursor_click" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_click missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_click missing y")
                if (device == null) return DeviceActionOutcome("cursor_click($x,$y) skipped (Accessibility off)")
                context?.let {
                    PrecisionCursorOverlay.moveTo(it, x, y, durationMs = 240L, pulseClick = true)
                    delay(260L)
                }
                val ok = runCatching { device.tap(x, y) }.getOrDefault(false)
                DeviceActionOutcome("cursor_click($x, $y) -> $ok", mutatedScreen = ok, layerTag = "CURSOR")
            }

            "cursor_double_click" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_double_click missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_double_click missing y")
                if (device == null) return DeviceActionOutcome("cursor_double_click($x,$y) skipped (Accessibility off)")
                context?.let {
                    PrecisionCursorOverlay.moveTo(it, x, y, durationMs = 220L, pulseClick = true)
                    delay(240L)
                }
                val ok = runCatching { device.multiTap(x, y, 2) }.getOrDefault(false)
                DeviceActionOutcome("cursor_double_click($x, $y) -> $ok", mutatedScreen = ok, layerTag = "CURSOR")
            }

            "cursor_long_press" -> {
                val x = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_long_press missing x")
                val y = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_long_press missing y")
                if (device == null) return DeviceActionOutcome("cursor_long_press($x,$y) skipped (Accessibility off)")
                context?.let {
                    PrecisionCursorOverlay.moveTo(it, x, y, durationMs = 220L, pulseClick = true)
                    delay(240L)
                }
                val ok = runCatching { device.longPress(x, y) }.getOrDefault(false)
                DeviceActionOutcome("cursor_long_press($x, $y) -> $ok", mutatedScreen = ok, layerTag = "CURSOR")
            }

            "cursor_drag" -> {
                val x1 = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_drag missing x1")
                val y1 = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_drag missing y1")
                val x2 = args.getOrNull(2)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_drag missing x2")
                val y2 = args.getOrNull(3)?.toIntOrNull() ?: return DeviceActionOutcome("cursor_drag missing y2")
                val dur = args.getOrNull(4)?.toLongOrNull()?.coerceIn(120L, 4000L) ?: 420L
                if (device == null) return DeviceActionOutcome("cursor_drag skipped (Accessibility off)")
                context?.let {
                    PrecisionCursorOverlay.moveTo(it, x1, y1, durationMs = 160L, pulseClick = true)
                    delay(180L)
                    PrecisionCursorOverlay.moveTo(it, x2, y2, durationMs = dur, pulseClick = false)
                }
                val ok = runCatching { device.swipe(x1, y1, x2, y2, dur) }.getOrDefault(false)
                DeviceActionOutcome("cursor_drag($x1,$y1 -> $x2,$y2) -> $ok", mutatedScreen = ok, layerTag = "CURSOR")
            }

            "cursor_hide" -> {
                PrecisionCursorOverlay.hide()
                DeviceActionOutcome("cursor_hide()", mutatedScreen = false, layerTag = "CURSOR")
            }

            "copy_text" -> {
                val explicit = args.firstOrNull()?.takeIf { it.isNotBlank() }
                if (explicit != null) {
                    val cm = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (cm == null) return DeviceActionOutcome("copy_text failed (no ClipboardManager)")
                    cm.setPrimaryClip(ClipData.newPlainText("OPENDOJ", explicit))
                    DeviceActionOutcome("copy_text(\"${explicit.take(40)}\") -> true", mutatedScreen = false, layerTag = "CLIPBOARD")
                } else {
                    val svc = PhoneUseAccessibilityService.instance
                    val node = screen?.elements?.values?.let { findEditable(it) }
                    val ok = if (svc != null && node != null) {
                        runCatching { AccessibilityTreeReader(svc).resolve(node)?.performAction(AccessibilityNodeInfo.ACTION_COPY) == true }.getOrDefault(false)
                    } else false
                    DeviceActionOutcome("copy_text(selected) -> $ok", mutatedScreen = false, layerTag = "CLIPBOARD")
                }
            }

            "paste_text" -> {
                if (device == null) return DeviceActionOutcome("paste_text skipped (Accessibility off)")
                val targetNode = screen?.elements?.values?.let { findEditable(it) }
                    ?: runCatching { device.snapshot().roots }.getOrNull()?.let { findEditableInRoots(it) }
                    ?: return DeviceActionOutcome("paste_text: no editable field found")
                val svc = PhoneUseAccessibilityService.instance
                val pastedViaNode = if (svc != null) {
                    runCatching { AccessibilityTreeReader(svc).resolve(targetNode)?.performAction(AccessibilityNodeInfo.ACTION_PASTE) == true }.getOrDefault(false)
                } else false
                val ok = if (pastedViaNode) true else {
                    val cm = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (clip.isEmpty()) false else runCatching { device.setText(targetNode, clip) }.getOrDefault(false)
                }
                DeviceActionOutcome("paste_text() -> $ok", mutatedScreen = ok, layerTag = "CLIPBOARD")
            }

            "select_all" -> {
                val svc = PhoneUseAccessibilityService.instance
                val node = screen?.elements?.values?.let { findEditable(it) }
                val ok = if (svc != null && node != null) {
                    runCatching {
                        val live = AccessibilityTreeReader(svc).resolve(node) ?: return@runCatching false
                        val len = live.text?.length ?: 0
                        val bundle = Bundle().apply {
                            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                        }
                        live.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, bundle)
                    }.getOrDefault(false)
                } else false
                DeviceActionOutcome("select_all() -> $ok", mutatedScreen = false, layerTag = "CLIPBOARD")
            }

            "swipe" -> {
                val x1 = args.getOrNull(0)?.toIntOrNull() ?: return DeviceActionOutcome("swipe missing x1")
                val y1 = args.getOrNull(1)?.toIntOrNull() ?: return DeviceActionOutcome("swipe missing y1")
                val x2 = args.getOrNull(2)?.toIntOrNull() ?: return DeviceActionOutcome("swipe missing x2")
                val y2 = args.getOrNull(3)?.toIntOrNull() ?: return DeviceActionOutcome("swipe missing y2")
                val dur = args.getOrNull(4)?.toLongOrNull()?.coerceIn(80L, 4000L) ?: 320L
                if (device == null) return DeviceActionOutcome("swipe skipped (Accessibility off)")
                val ok = runCatching { device.swipe(x1, y1, x2, y2, dur) }.getOrDefault(false)
                DeviceActionOutcome("swipe($x1,$y1 -> $x2,$y2, ${dur}ms) -> $ok", mutatedScreen = ok)
            }

            "scroll" -> {
                val dir = args.firstOrNull()?.lowercase()?.takeIf { it in setOf("up", "down", "left", "right") } ?: "down"
                val idx = args.getOrNull(1)?.toIntOrNull()
                if (device == null) return DeviceActionOutcome("scroll($dir) skipped (Accessibility off)")
                val node = idx?.let { screen?.elements?.get(it) }
                val ok = runCatching { device.scroll(node, dir) }.getOrDefault(false)
                DeviceActionOutcome("scroll($dir) -> $ok", mutatedScreen = ok)
            }

            "type_text" -> {
                if (device == null) return DeviceActionOutcome("type_text skipped (Accessibility off)")
                val firstAsIdx = args.getOrNull(0)?.toIntOrNull()
                val targetNode: UiNode?
                val text: String
                val submit: Boolean
                if (firstAsIdx != null && args.size >= 2 && screen?.elements?.containsKey(firstAsIdx) == true) {
                    targetNode = screen.elements[firstAsIdx]
                    text = args[1]
                    submit = args.getOrNull(2)?.equals("true", ignoreCase = true) == true
                } else {
                    targetNode = screen?.elements?.values?.let { findEditable(it) }
                        ?: runCatching { device.snapshot().roots }.getOrNull()?.let { findEditableInRoots(it) }
                    text = args.getOrNull(0).orEmpty()
                    submit = args.getOrNull(1)?.equals("true", ignoreCase = true) == true
                }
                if (targetNode == null) return DeviceActionOutcome("type_text: no editable field found")
                val ok = runCatching { device.setText(targetNode, text) }.getOrDefault(false)
                if (ok && submit) runCatching { device.imeEnter(targetNode) }
                DeviceActionOutcome("type_text(\"${text.take(40)}\", submit=$submit) -> $ok", mutatedScreen = ok)
            }

            "press_key" -> {
                val key = args.firstOrNull().orEmpty().lowercase()
                if (device == null) return DeviceActionOutcome("press_key($key) skipped (Accessibility off)")
                val ok = when (key) {
                    "back" -> runCatching { device.globalAction(GlobalAction.BACK) }.getOrDefault(false)
                    "home" -> runCatching { device.globalAction(GlobalAction.HOME) }.getOrDefault(false)
                    "recents" -> runCatching { device.globalAction(GlobalAction.RECENTS) }.getOrDefault(false)
                    "notifications" -> runCatching { device.globalAction(GlobalAction.NOTIFICATIONS) }.getOrDefault(false)
                    "quick_settings" -> runCatching { device.globalAction(GlobalAction.QUICK_SETTINGS) }.getOrDefault(false)
                    "enter" -> {
                        val node = screen?.elements?.values?.let { findEditable(it) }
                        if (node != null) runCatching { device.imeEnter(node) }.getOrDefault(false) else false
                    }
                    else -> false
                }
                DeviceActionOutcome("press_key($key) -> $ok", mutatedScreen = ok)
            }

            "back" -> {
                val ok = device?.let { runCatching { it.globalAction(GlobalAction.BACK) }.getOrDefault(false) } ?: false
                DeviceActionOutcome("back() -> $ok", mutatedScreen = ok)
            }

            "home" -> {
                val ok = device?.let { runCatching { it.globalAction(GlobalAction.HOME) }.getOrDefault(false) } ?: false
                DeviceActionOutcome("home() -> $ok", mutatedScreen = ok)
            }

            "recents" -> {
                val ok = device?.let { runCatching { it.globalAction(GlobalAction.RECENTS) }.getOrDefault(false) } ?: false
                DeviceActionOutcome("recents() -> $ok", mutatedScreen = ok)
            }

            "wait" -> {
                val ms = args.firstOrNull()?.toLongOrNull()?.coerceIn(100L, 10_000L) ?: 800L
                delay(ms)
                DeviceActionOutcome("wait(${ms}ms)", mutatedScreen = false)
            }

            "batch" -> {
                val nested = parseBatch(args.joinToString(","))
                val log = mutableListOf<String>()
                var mutated = false
                for (sub in nested.take(10)) {
                    val out = execute(sub, device, screen, packageName)
                    log += out.description
                    if (out.mutatedScreen) {
                        mutated = true
                        delay(220L)
                    }
                    if (out.isDone) return out
                }
                DeviceActionOutcome("batch(${log.joinToString("; ")})", mutatedScreen = mutated)
            }

            "draw_line" -> {
                val x1 = args.getOrNull(0)?.toFloatOrNull() ?: return DeviceActionOutcome("draw_line missing x1")
                val y1 = args.getOrNull(1)?.toFloatOrNull() ?: return DeviceActionOutcome("draw_line missing y1")
                val x2 = args.getOrNull(2)?.toFloatOrNull() ?: return DeviceActionOutcome("draw_line missing x2")
                val y2 = args.getOrNull(3)?.toFloatOrNull() ?: return DeviceActionOutcome("draw_line missing y2")
                val label = args.getOrNull(4).orEmpty()
                val kind = when (args.getOrNull(5)?.uppercase()) {
                    "PREDICTION", "PRED", "AMBER" -> LineKind.PREDICTION
                    "TRAP", "RED" -> LineKind.TRAP
                    else -> LineKind.MOVE
                }
                context?.let { VisualLineOverlayView.attachIfPermitted(it) }
                FrameLineCompositor.addLine(VisualArrowLine(x1, y1, x2, y2, label, kind))
                DeviceActionOutcome("draw_line(${x1.toInt()},${y1.toInt()} -> ${x2.toInt()},${y2.toInt()}, $kind)", mutatedScreen = false, layerTag = "OVERLAY")
            }

            "draw_lines" -> {
                context?.let { VisualLineOverlayView.attachIfPermitted(it) }
                val count = applyDrawLines(args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
                DeviceActionOutcome("draw_lines($count)", mutatedScreen = false, layerTag = "OVERLAY")
            }

            "clear_lines" -> {
                FrameLineCompositor.clearLines()
                FrameLineCompositor.setGridEnabled(null)
                DeviceActionOutcome("clear_lines()", mutatedScreen = false, layerTag = "OVERLAY")
            }

            "save_memory" -> {
                val note = args.getOrNull(0).orEmpty()
                appMemory.saveRule(packageName, note)
                LiveTelemetryTracker.addChat("MEMORY", "Saved: $note")
                DeviceActionOutcome("save_memory: $note", layerTag = "MEMORY")
            }

            "save_script" -> {
                val folder = args.getOrNull(0).orEmpty().ifBlank { "general" }
                val sName = args.getOrNull(1).orEmpty().ifBlank { "untitled" }
                val body = args.getOrNull(2).orEmpty().replace("\\n", "\n")
                val saved = scripts.writeScript("$folder/$sName", body, append = false)
                LiveTelemetryTracker.addChat("SCRIPT", "Saved ${saved.path}")
                DeviceActionOutcome("save_script(${saved.path})", layerTag = "SCRIPT")
            }

            "append_script" -> {
                val path = args.getOrNull(0).orEmpty()
                val body = args.getOrNull(1).orEmpty().replace("\\n", "\n")
                if (path.isBlank() || body.isBlank()) return DeviceActionOutcome("append_script requires path and content")
                val saved = scripts.writeScript(path, body, append = true)
                LiveTelemetryTracker.addChat("SCRIPT", "Updated ${saved.path}")
                DeviceActionOutcome("append_script(${saved.path})", layerTag = "SCRIPT")
            }

            "list_scripts" -> {
                val list = scripts.scripts.value.joinToString(", ") { it.path }.ifBlank { "(empty)" }
                DeviceActionOutcome("workspace_scripts: $list", layerTag = "SCRIPT")
            }

            "read_script" -> {
                val path = args.firstOrNull().orEmpty()
                val entry = scripts.getScript(path)
                val out = if (entry == null) "read_script($path): not found in internal workspace" else "script[${entry.path}]:\n${entry.content.take(1200)}"
                DeviceActionOutcome(out, layerTag = "SCRIPT")
            }

            "run_script" -> {
                val path = args.firstOrNull().orEmpty()
                val entry = scripts.getScript(path)
                if (entry == null) return DeviceActionOutcome("run_script($path): not found in internal workspace", layerTag = "SCRIPT")
                if (device == null) return DeviceActionOutcome("run_script($path): Accessibility off", layerTag = "SCRIPT")
                val report = NativeScriptEngine(scripts).execute(
                    entry.content,
                    device,
                    onLog = { LiveTelemetryTracker.addChat("NATIVE", it) },
                )
                DeviceActionOutcome("run_script(${entry.path}): ${report.executedCommands.size} cmd(s)", mutatedScreen = report.executedCommands.isNotEmpty(), layerTag = "SCRIPT")
            }

            "delete_script" -> {
                val path = args.firstOrNull().orEmpty()
                val ok = scripts.deleteScript(path)
                DeviceActionOutcome("delete_script($path) -> $ok", layerTag = "SCRIPT")
            }

            "web_search" -> {
                val query = args.getOrNull(0).orEmpty()
                val res = webRescue.searchAndRemember(packageName, query)
                LiveTelemetryTracker.addChat("RESCUE", res.take(260))
                DeviceActionOutcome("web_search($query): ${res.take(220)}", layerTag = "WEB_RESCUE")
            }

            "get_screen" -> {
                if (device == null) return DeviceActionOutcome("get_screen() skipped (Accessibility off)")
                val fresh = runCatching { device.snapshot() }.getOrNull()
                val summary = if (fresh == null) "get_screen(): failed" else "get_screen(): pkg=${fresh.packageName}, nodes=${fresh.roots.size}"
                LiveTelemetryTracker.addChat("STATUS", "Reading screen (${fresh?.packageName ?: "unknown"})...")
                DeviceActionOutcome(summary, mutatedScreen = false, layerTag = "SCREEN")
            }

            "screenshot" -> {
                if (device == null) return DeviceActionOutcome("screenshot() skipped (Accessibility off)")
                LiveTelemetryTracker.addChat("STATUS", "Taking screenshot for closer inspection...")
                val shot = runCatching { device.screenshot() }.getOrNull()
                val ok = shot != null
                DeviceActionOutcome("screenshot() -> $ok (${shot?.size?.width ?: 0}x${shot?.size?.height ?: 0})", mutatedScreen = false, layerTag = "SCREEN")
            }

            "ask_user" -> {
                val question = args.joinToString(", ").ifBlank { "I'm stuck — what should I do next?" }
                HumanControlLockManager.yieldToHuman(question)
                val reply = stuckManager?.pauseAndAwaitUserGuidance(packageName, question) ?: "Continue"
                DeviceActionOutcome("user_reply: $reply", mutatedScreen = false, layerTag = "HUMAN")
            }

            "done" -> {
                val summary = args.joinToString(", ").ifBlank { "Done." }
                DeviceActionOutcome(summary, isDone = true, doneSummary = summary)
            }

            else -> DeviceActionOutcome("Ignored unknown action: ${action.raw}")
        }
    }

    private fun applyDrawLines(linesRaw: String, gridRaw: String): Int {
        if (gridRaw.contains(",")) {
            val g = gridRaw.split(",").mapNotNull { it.trim().toFloatOrNull() }
            if (g.size >= 4) FrameLineCompositor.setGridEnabled(CalibratedGrid(g[0], g[1], g[2], g[3], 8, 8))
        } else if (gridRaw.equals("OFF", ignoreCase = true)) {
            FrameLineCompositor.setGridEnabled(null)
        }
        val list = runCatching {
            val arr = json.parseToJsonElement(linesRaw) as? JsonArray ?: return@runCatching emptyList()
            arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val x1 = o.flt("x1") ?: return@mapNotNull null
                val y1 = o.flt("y1") ?: return@mapNotNull null
                val x2 = o.flt("x2") ?: return@mapNotNull null
                val y2 = o.flt("y2") ?: return@mapNotNull null
                val label = o.str("label").orEmpty()
                val kind = when (o.str("kind")?.uppercase()) {
                    "PREDICTION", "PRED", "AMBER" -> LineKind.PREDICTION
                    "TRAP", "RED" -> LineKind.TRAP
                    else -> LineKind.MOVE
                }
                VisualArrowLine(x1, y1, x2, y2, label, kind)
            }
        }.getOrDefault(emptyList())
        if (list.isNotEmpty()) FrameLineCompositor.setVisuals(list)
        return list.size
    }

    private fun findEditable(nodes: Collection<UiNode>): UiNode? =
        nodes.firstOrNull { it.editable && it.focused } ?: nodes.firstOrNull { it.editable }

    private fun findEditableInRoots(roots: List<UiNode>): UiNode? {
        var fallback: UiNode? = null
        val stack = ArrayDeque(roots)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (n.editable && n.focused) return n
            if (n.editable && fallback == null) fallback = n
            stack.addAll(n.children)
        }
        return fallback
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.flt(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull

    companion object {
        private val ACTION_LINE_REGEX = Regex("""^ACTION:\s*([a-zA-Z_][a-zA-Z0-9_]*)\((.*)\)\s*$""")

        fun parseActionLines(text: String): List<ParsedDeviceAction> =
            text.lineSequence().mapNotNull { raw ->
                val line = raw.trim()
                val m = ACTION_LINE_REGEX.find(line) ?: return@mapNotNull null
                ParsedDeviceAction(m.groupValues[1], splitArgs(m.groupValues[2]), line)
            }.toList()

        private fun parseBatch(raw: String): List<ParsedDeviceAction> {
            val cleaned = raw.trim().removePrefix("[").removeSuffix("]")
            val callRegex = Regex("""([a-zA-Z_][a-zA-Z0-9_]*)\(([^)]*)\)""")
            return callRegex.findAll(cleaned).map { m ->
                ParsedDeviceAction(m.groupValues[1], splitArgs(m.groupValues[2]), m.value)
            }.toList()
        }

        private fun splitArgs(raw: String): List<String> {
            if (raw.isBlank()) return emptyList()
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQuote: Char? = null
            var depth = 0
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                when {
                    inQuote != null -> {
                        if (ch == '\\' && i + 1 < raw.length) {
                            cur.append(raw[i + 1])
                            i++
                        } else if (ch == inQuote) {
                            inQuote = null
                        } else {
                            cur.append(ch)
                        }
                    }
                    ch == '"' || ch == '\'' -> inQuote = ch
                    ch == '[' || ch == '{' -> {
                        depth++
                        cur.append(ch)
                    }
                    ch == ']' || ch == '}' -> {
                        if (depth > 0) depth--
                        cur.append(ch)
                    }
                    ch == ',' && depth == 0 -> {
                        out += cur.toString().trim()
                        cur.clear()
                    }
                    else -> cur.append(ch)
                }
                i++
            }
            val tail = cur.toString().trim()
            if (tail.isNotEmpty() || out.isNotEmpty()) out += tail
            return out
        }

        const val TOOL_PROMPT =
            "You control this Android device directly. Emit one or more `ACTION: tool(...)` lines per turn:\n" +
                "- ACTION: open_app(\"package.name\")\n" +
                "- ACTION: tap(x, y)   or   ACTION: tap_index(n)\n" +
                "- ACTION: long_press(x, y) / ACTION: double_tap(x, y)\n" +
                "- PRECISION MOUSE CURSOR (use freely for tiny buttons, close icons, sliders, game squares, or hard targets):\n" +
                "  * ACTION: cursor_move(x, y)\n" +
                "  * ACTION: cursor_click(x, y)\n" +
                "  * ACTION: cursor_double_click(x, y)\n" +
                "  * ACTION: cursor_long_press(x, y)\n" +
                "  * ACTION: cursor_drag(x1, y1, x2, y2, durationMs)\n" +
                "  * ACTION: cursor_hide()\n" +
                "- CLIPBOARD & EDITING: ACTION: copy_text(\"text\") / ACTION: copy_text() / ACTION: paste_text() / ACTION: select_all()\n" +
                "- ACTION: swipe(x1, y1, x2, y2, durationMs)\n" +
                "- ACTION: scroll(\"up|down|left|right\")\n" +
                "- ACTION: type_text(\"text\", true)   or   ACTION: type_text(index, \"text\", true)\n" +
                "- ACTION: press_key(\"back|home|recents|enter|notifications\")\n" +
                "- ACTION: back() / ACTION: home() / ACTION: recents() / ACTION: wait(800)\n" +
                "- ACTION: batch([tap(100,200), swipe(500,1500,500,600,300)])\n" +
                "- VISUAL OVERLAY & DRAWING LINES (automatically shows on the user's screen! Use whenever asked to draw, highlight, point at, or show moves):\n" +
                "  * ACTION: draw_line(x1, y1, x2, y2, \"label\", \"MOVE|PREDICTION|TRAP\")\n" +
                "    Example (vertical line): ACTION: draw_line(540, 250, 540, 1900, \"line\", \"MOVE\")\n" +
                "  * ACTION: draw_lines(\"[{\\\"x1\\\":100,\\\"y1\\\":200,\\\"x2\\\":300,\\\"y2\\\":400,\\\"label\\\":\\\"move\\\",\\\"kind\\\":\\\"MOVE\\\"}]\", \"left,top,right,bottom\")\n" +
                "  * ACTION: clear_lines()\n" +
                "- ACTION: save_memory(\"rule or note\")\n" +
                "- PRIVATE INTERNAL SCRIPT WORKSPACE (isolated app storage — ALWAYS use this instead of the user's device storage/File Manager unless explicitly asked):\n" +
                "  * ACTION: list_scripts()\n" +
                "  * ACTION: read_script(\"folder/name\")\n" +
                "  * ACTION: save_script(\"folder\", \"name\", \"commands\")\n" +
                "  * ACTION: append_script(\"folder/name\", \"commands\")\n" +
                "  * ACTION: run_script(\"folder/name\")\n" +
                "  * ACTION: delete_script(\"folder/name\")\n" +
                "- ACTION: get_screen() / ACTION: screenshot() (use on tough tasks when UI is unclear)\n" +
                "- ACTION: ask_user(\"question\") (unlocks screen so the user can help, then continues the task)\n" +
                "- ACTION: web_search(\"query\")\n" +
                "- ACTION: done(\"short summary\")\n" +
                "Always narrate briefly what you're doing (e.g. \"Opening app...\", \"Searching...\"), call save_memory(...) for important discoveries, and call ask_user(...) if stuck."
    }
}
