package com.phoneuse.memory

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
enum class ExecutionLayer {
    NATIVE_SCRIPT,
    MASTER_AI,
    MAIN_SOLVER,
    WEB_RESCUE,
    HUMAN,
}

@Serializable
data class TaskStepEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val layer: ExecutionLayer,
    val description: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
)

@Serializable
data class TaskHistorySession(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val goal: String,
    val packageName: String = "",
    val orientation: String = "VERTICAL",
    val status: String = "DONE",
    val durationMs: Long = 0L,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val steps: List<TaskStepEntry> = emptyList(),
)

data class LifetimeHistoryStats(
    val totalTasks: Int = 0,
    val totalDurationMs: Long = 0L,
    val totalInputTokens: Int = 0,
    val totalOutputTokens: Int = 0,
    val totalNativeSteps: Int = 0,
)

/**
 * Persistent task, move, token, and time history across sessions.
 * Displayed in the native Material 3 History tab with lifetime stats and 1-tap Re-Run.
 */
class TaskHistoryStore(context: Context) {
    private val file = File(File(context.applicationContext.filesDir, "app_memory").apply { mkdirs() }, "task_history.json")
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _sessions = MutableStateFlow<List<TaskHistorySession>>(emptyList())
    val sessions: StateFlow<List<TaskHistorySession>> = _sessions.asStateFlow()

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            _sessions.value = json.decodeFromString<List<TaskHistorySession>>(file.readText())
                .sortedByDescending { it.timestampMs }
        }
    }

    private fun persist() {
        runCatching {
            file.writeText(json.encodeToString(_sessions.value.take(200)))
        }
    }

    fun recordSession(session: TaskHistorySession) {
        _sessions.value = (listOf(session) + _sessions.value).take(200)
        persist()
    }

    fun appendStep(sessionId: String, step: TaskStepEntry) {
        _sessions.value = _sessions.value.map { s ->
            if (s.id != sessionId) s else s.copy(
                steps = s.steps + step,
                inputTokens = s.inputTokens + step.inputTokens,
                outputTokens = s.outputTokens + step.outputTokens,
            )
        }
        persist()
    }

    fun deleteSession(sessionId: String) {
        _sessions.value = _sessions.value.filterNot { it.id == sessionId }
        persist()
    }

    fun clearAll() {
        _sessions.value = emptyList()
        persist()
    }

    fun lifetimeStats(): LifetimeHistoryStats {
        val list = _sessions.value
        return LifetimeHistoryStats(
            totalTasks = list.size,
            totalDurationMs = list.sumOf { it.durationMs },
            totalInputTokens = list.sumOf { it.inputTokens },
            totalOutputTokens = list.sumOf { it.outputTokens },
            totalNativeSteps = list.sumOf { s -> s.steps.count { it.layer == ExecutionLayer.NATIVE_SCRIPT } },
        )
    }
}
