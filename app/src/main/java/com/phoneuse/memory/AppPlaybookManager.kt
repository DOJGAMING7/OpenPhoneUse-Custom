package com.phoneuse.memory

import android.content.Context
import com.phoneuse.ui.CalibratedGrid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class InputMechanic {
    TAP_TWO_SQUARES,
    DRAG,
}

@Serializable
data class BoardBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val cols: Int = 8,
    val rows: Int = 8,
) {
    fun toCalibratedGrid(): CalibratedGrid = CalibratedGrid(
        left = left.toFloat(),
        top = top.toFloat(),
        right = right.toFloat(),
        bottom = bottom.toFloat(),
        cols = cols,
        rows = rows,
    )

    /** Exact coordinate math for algebraic squares (e.g., "e2" -> pixel center x,y). */
    fun squareToCoordinates(square: String, flipped: Boolean = false): Pair<Int, Int>? {
        val s = square.trim().lowercase()
        if (s.length < 2) return null
        val fileRaw = s[0] - 'a'
        val rankRaw = s[1].digitToIntOrNull() ?: return null
        if (fileRaw !in 0 until cols || rankRaw !in 1..rows) return null
        val file = if (flipped) (cols - 1 - fileRaw) else fileRaw
        val rankIndexFromTop = if (flipped) (rankRaw - 1) else (rows - rankRaw)
        val cellW = (right - left).toFloat() / cols
        val cellH = (bottom - top).toFloat() / rows
        val cx = (left + (file + 0.5f) * cellW).toInt()
        val cy = (top + (rankIndexFromTop + 0.5f) * cellH).toInt()
        return cx to cy
    }
}

@Serializable
data class GamePlaybook(
    val packageName: String,
    val displayName: String = packageName,
    val boardBounds: BoardBounds? = null,
    val turnIndicatorCue: String = "",
    val inputMechanic: InputMechanic = InputMechanic.TAP_TWO_SQUARES,
    val isFlipped: Boolean = false,
    val notes: String = "",
    val studiedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Manages permanent per-app GamePlaybook JSONs produced by the "Study App (5-Min Calibration)" mode.
 * Study mode observes new apps/games without making random moves.
 */
class AppPlaybookManager(context: Context) {
    private val file = File(File(context.applicationContext.filesDir, "app_memory").apply { mkdirs() }, "playbooks.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _playbooks = MutableStateFlow<Map<String, GamePlaybook>>(emptyMap())
    val playbooks: StateFlow<Map<String, GamePlaybook>> = _playbooks.asStateFlow()

    private val _studyModeActive = MutableStateFlow(false)
    val studyModeActive: StateFlow<Boolean> = _studyModeActive.asStateFlow()

    private val _studyStartedAtMs = MutableStateFlow(0L)
    val studyStartedAtMs: StateFlow<Long> = _studyStartedAtMs.asStateFlow()

    private val _studyTargetPackage = MutableStateFlow<String?>(null)
    val studyTargetPackage: StateFlow<String?> = _studyTargetPackage.asStateFlow()

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            _playbooks.value = json.decodeFromString<Map<String, GamePlaybook>>(file.readText())
        }
    }

    private fun persist() {
        runCatching { file.writeText(json.encodeToString(_playbooks.value)) }
    }

    fun startStudySession(packageName: String? = null) {
        _studyTargetPackage.value = packageName
        _studyStartedAtMs.value = System.currentTimeMillis()
        _studyModeActive.value = true
    }

    fun stopStudySession() {
        _studyModeActive.value = false
        _studyStartedAtMs.value = 0L
        _studyTargetPackage.value = null
    }

    fun studyRemainingMs(): Long {
        if (!_studyModeActive.value) return 0L
        val elapsed = System.currentTimeMillis() - _studyStartedAtMs.value
        return (STUDY_DURATION_MS - elapsed).coerceAtLeast(0L)
    }

    fun savePlaybook(playbook: GamePlaybook) {
        _playbooks.value = _playbooks.value + (playbook.packageName to playbook)
        persist()
    }

    fun getPlaybook(packageName: String): GamePlaybook? = _playbooks.value[packageName]

    fun deletePlaybook(packageName: String) {
        _playbooks.value = _playbooks.value - packageName
        persist()
    }

    fun mergeAll(incoming: Map<String, GamePlaybook>) {
        if (incoming.isEmpty()) return
        _playbooks.value = _playbooks.value + incoming
        persist()
    }

    companion object {
        const val STUDY_DURATION_MS = 5 * 60 * 1000L
    }
}
