package com.phoneuse.memory

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class DeadZoneCoord(
    val x: Int,
    val y: Int,
    val note: String = "",
    val recordedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class LearnedAppRule(
    val packageName: String,
    val rules: List<String> = emptyList(),
    val unresponsiveCoords: List<DeadZoneCoord> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class AppMemoryBackup(
    val version: Int = 1,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val apps: Map<String, LearnedAppRule> = emptyMap(),
    val playbooks: Map<String, GamePlaybook> = emptyMap(),
)

/**
 * Persistent cross-session per-app memory store holding learned rules, winning web-rescue fixes,
 * user guidance from Strike-7 pauses, and unresponsive coordinate dead-zones.
 * Supports full JSON Export / Import so APK updates never wipe learned skills.
 */
class AppMemoryStore(context: Context) {
    private val file = File(File(context.applicationContext.filesDir, "app_memory").apply { mkdirs() }, "learned_rules.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _apps = MutableStateFlow<Map<String, LearnedAppRule>>(emptyMap())
    val apps: StateFlow<Map<String, LearnedAppRule>> = _apps.asStateFlow()

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val map = json.decodeFromString<Map<String, LearnedAppRule>>(file.readText())
            _apps.value = map
        }
    }

    private fun persist() {
        runCatching {
            file.writeText(json.encodeToString(_apps.value))
        }
    }

    fun getForApp(packageName: String): LearnedAppRule =
        _apps.value[packageName] ?: LearnedAppRule(packageName)

    fun saveRule(packageName: String, rule: String) {
        val pkg = packageName.ifBlank { "global" }
        val trimmed = rule.trim()
        if (trimmed.isEmpty()) return
        val current = getForApp(pkg)
        if (trimmed in current.rules) return
        val updated = current.copy(
            rules = (current.rules + trimmed).takeLast(60),
            updatedAtMs = System.currentTimeMillis(),
        )
        _apps.value = _apps.value + (pkg to updated)
        persist()
    }

    fun recordUnresponsiveCoord(packageName: String, x: Int, y: Int, note: String = "no screen change") {
        val pkg = packageName.ifBlank { "global" }
        val current = getForApp(pkg)
        val updated = current.copy(
            unresponsiveCoords = (current.unresponsiveCoords + DeadZoneCoord(x, y, note)).takeLast(40),
            updatedAtMs = System.currentTimeMillis(),
        )
        _apps.value = _apps.value + (pkg to updated)
        persist()
    }

    fun isDeadZone(packageName: String, x: Int, y: Int, radiusPx: Int = 35): Boolean {
        val r2 = radiusPx * radiusPx
        return getForApp(packageName).unresponsiveCoords.any { d ->
            val dx = d.x - x
            val dy = d.y - y
            dx * dx + dy * dy <= r2
        }
    }

    fun promptSummaryFor(packageName: String): String {
        val entry = _apps.value[packageName] ?: return ""
        return buildString {
            if (entry.rules.isNotEmpty()) {
                appendLine("Learned rules for $packageName:")
                entry.rules.forEach { appendLine("- $it") }
            }
            if (entry.unresponsiveCoords.isNotEmpty()) {
                appendLine("Avoid unresponsive coords:")
                entry.unresponsiveCoords.takeLast(8).forEach {
                    appendLine("- (${it.x}, ${it.y}) ${it.note}")
                }
            }
        }.trim()
    }

    fun exportJson(playbookManager: AppPlaybookManager? = null): String {
        val backup = AppMemoryBackup(
            apps = _apps.value,
            playbooks = playbookManager?.playbooks?.value.orEmpty(),
        )
        return json.encodeToString(backup)
    }

    fun importJson(rawJson: String, playbookManager: AppPlaybookManager? = null): Boolean {
        return runCatching {
            val backup = json.decodeFromString<AppMemoryBackup>(rawJson)
            val mergedApps = _apps.value.toMutableMap()
            backup.apps.forEach { (pkg, rule) ->
                val prev = mergedApps[pkg]
                if (prev == null) {
                    mergedApps[pkg] = rule
                } else {
                    mergedApps[pkg] = prev.copy(
                        rules = (prev.rules + rule.rules).distinct(),
                        unresponsiveCoords = (prev.unresponsiveCoords + rule.unresponsiveCoords).distinctBy { it.x to it.y },
                        updatedAtMs = maxOf(prev.updatedAtMs, rule.updatedAtMs),
                    )
                }
            }
            _apps.value = mergedApps
            persist()
            playbookManager?.mergeAll(backup.playbooks)
            true
        }.getOrDefault(false)
    }
}
