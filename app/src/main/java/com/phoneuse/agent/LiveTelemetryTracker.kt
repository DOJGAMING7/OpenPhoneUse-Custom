package com.phoneuse.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class PiPChatEntry(
    val id: Long = System.nanoTime(),
    val role: String, // "USER", "MASTER", "SOLVER", "NATIVE", "RESCUE", "SYSTEM"
    val text: String,
    val isThought: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class LiveTelemetryState(
    val running: Boolean = false,
    val elapsedMs: Long = 0L,
    val lastInputTokens: Int = 0,
    val lastOutputTokens: Int = 0,
    val sessionInputTokens: Int = 0,
    val sessionOutputTokens: Int = 0,
    val activeTierLabel: String = "IDLE",
    val liveThought: String = "",
    val liveContent: String = "",
    val chatLog: List<PiPChatEntry> = emptyList(),
) {
    /** Formatted stopwatch with 0.1s resolution (e.g., "12.4s"). */
    val stopwatchText: String
        get() = String.format(Locale.US, "%.1fs", elapsedMs / 1000.0)
}

/**
 * Tracks live SSE streaming thoughts, content, 0.1s stopwatch, token counters, and mini-chat log
 * for the Freedive-style Floating PiP Window.
 */
object LiveTelemetryTracker {
    private val _state = MutableStateFlow(LiveTelemetryState())
    val state: StateFlow<LiveTelemetryState> = _state.asStateFlow()

    /** Per-message saved thinking/reasoning keyed by ChatMessage.id (in-memory for fast toggle). */
    private val _messageThoughts = MutableStateFlow<Map<Long, String>>(emptyMap())
    val messageThoughts: StateFlow<Map<Long, String>> = _messageThoughts.asStateFlow()

    fun saveThoughtForMessage(messageId: Long, text: String = _state.value.liveThought) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _messageThoughts.update { it + (messageId to clean.takeLast(3000)) }
    }

    @Volatile
    private var runStartedAtMs: Long = 0L

    fun startRun(tierLabel: String = "STARTING") {
        runStartedAtMs = System.currentTimeMillis()
        _state.update {
            it.copy(
                running = true,
                elapsedMs = 0L,
                activeTierLabel = tierLabel,
                liveThought = "",
                liveContent = "",
            )
        }
    }

    fun tickStopwatch() {
        if (runStartedAtMs <= 0L) return
        val elapsed = (System.currentTimeMillis() - runStartedAtMs).coerceAtLeast(0L)
        _state.update { if (it.running) it.copy(elapsedMs = elapsed) else it }
    }

    fun setTier(label: String) {
        _state.update { it.copy(activeTierLabel = label) }
    }

    fun appendThought(delta: String) {
        _state.update { it.copy(liveThought = (it.liveThought + delta).takeLast(1200)) }
    }

    fun appendContent(delta: String) {
        _state.update { it.copy(liveContent = (it.liveContent + delta).takeLast(1200)) }
    }

    fun clearLiveStream() {
        _state.update { it.copy(liveThought = "", liveContent = "") }
    }

    fun recordTokens(inputTokens: Int, outputTokens: Int) {
        _state.update {
            it.copy(
                lastInputTokens = inputTokens,
                lastOutputTokens = outputTokens,
                sessionInputTokens = it.sessionInputTokens + inputTokens,
                sessionOutputTokens = it.sessionOutputTokens + outputTokens,
            )
        }
    }

    fun addChat(role: String, text: String, isThought: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _state.update {
            it.copy(chatLog = (it.chatLog + PiPChatEntry(role = role, text = clean, isThought = isThought)).takeLast(100))
        }
    }

    fun finishRun(statusLabel: String = "IDLE") {
        tickStopwatch()
        runStartedAtMs = 0L
        _state.update {
            it.copy(
                running = false,
                activeTierLabel = statusLabel,
            )
        }
    }

    fun resetSessionCounters() {
        runStartedAtMs = 0L
        _state.value = LiveTelemetryState()
    }
}
