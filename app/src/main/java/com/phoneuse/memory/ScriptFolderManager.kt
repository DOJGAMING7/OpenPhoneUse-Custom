package com.phoneuse.memory

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class SubScriptEntry(
    val path: String, // e.g., "chess/openings"
    val folder: String,
    val name: String,
    val content: String,
    val updatedAtMs: Long,
)

/**
 * Folder-organized sub-scripts (e.g., chess/openings, chess/prediction-lines, chess/smart-traps)
 * editable by the user in the native Scripts tab AND writable/appendable by AIs via:
 *   WRITE_SUBSCRIPT[folder/name]: ...
 */
class ScriptFolderManager(context: Context) {
    private val rootDir = File(context.applicationContext.filesDir, "scripts").apply { mkdirs() }

    private val _scripts = MutableStateFlow<List<SubScriptEntry>>(emptyList())
    val scripts: StateFlow<List<SubScriptEntry>> = _scripts.asStateFlow()

    init {
        ensureSeedScripts()
        reload()
    }

    private fun ensureSeedScripts() {
        val seedMarker = File(rootDir, ".seeded_v1")
        if (seedMarker.exists()) return
        writeScript(
            "chess/openings",
            """
            # Chess Opening Script (0 API calls)
            GRID: ON
            DRAW_AND_MOVE: e2 -> e4 | "King's Pawn"
            WAIT_TURN: 15s
            HANDOFF_TO_AI: "Analyze opponent reply and update chess/prediction-lines"
            """.trimIndent(),
            append = false,
        )
        writeScript(
            "chess/prediction-lines",
            """
            # Prediction lines drawn in Amber (dashed)
            # Example:
            # PRED: e7 -> e5 | "Expected reply"
            """.trimIndent(),
            append = false,
        )
        writeScript(
            "chess/smart-traps",
            """
            # Smart trap alerts drawn in Red (dashed)
            # Example:
            # TRAP: d1 -> h5 | "Queen threat"
            """.trimIndent(),
            append = false,
        )
        runCatching { seedMarker.writeText("ok") }
    }

    private fun sanitizePath(rawPath: String): Pair<String, String> {
        val cleaned = rawPath.trim()
            .replace('\\', '/')
            .trim('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .map { seg -> seg.replace(Regex("[^a-zA-Z0-9._-]"), "_") }
        val folder = if (cleaned.size >= 2) cleaned.dropLast(1).joinToString("/") else "general"
        val name = (cleaned.lastOrNull() ?: "untitled").removeSuffix(".txt")
        return folder to name
    }

    private fun fileFor(folder: String, name: String): File {
        val dir = File(rootDir, folder).apply { mkdirs() }
        return File(dir, "$name.txt")
    }

    fun reload() {
        val list = mutableListOf<SubScriptEntry>()
        rootDir.walkTopDown()
            .filter { it.isFile && it.extension == "txt" }
            .forEach { file ->
                val rel = file.relativeTo(rootDir).path.replace('\\', '/').removeSuffix(".txt")
                val folder = rel.substringBeforeLast('/', "general")
                val name = rel.substringAfterLast('/')
                list += SubScriptEntry(
                    path = "$folder/$name",
                    folder = folder,
                    name = name,
                    content = runCatching { file.readText() }.getOrDefault(""),
                    updatedAtMs = file.lastModified(),
                )
            }
        _scripts.value = list.sortedBy { it.path.lowercase() }
    }

    fun folders(): List<String> = _scripts.value.map { it.folder }.distinct().sorted()

    fun getScript(path: String): SubScriptEntry? {
        val (folder, name) = sanitizePath(path)
        val key = "$folder/$name"
        return _scripts.value.firstOrNull { it.path == key }
    }

    fun writeScript(path: String, content: String, append: Boolean = false): SubScriptEntry {
        val (folder, name) = sanitizePath(path)
        val file = fileFor(folder, name)
        if (append && file.exists()) {
            val prev = runCatching { file.readText() }.getOrDefault("")
            val sep = if (prev.isEmpty() || prev.endsWith("\n")) "" else "\n"
            file.writeText(prev + sep + content)
        } else {
            file.writeText(content)
        }
        reload()
        return SubScriptEntry("$folder/$name", folder, name, file.readText(), file.lastModified())
    }

    fun deleteScript(path: String): Boolean {
        val (folder, name) = sanitizePath(path)
        val file = fileFor(folder, name)
        val ok = file.exists() && file.delete()
        if (ok) reload()
        return ok
    }

    /**
     * Parses AI directives matching:
     *   WRITE_SUBSCRIPT[folder/name]: single or multiline content
     * Returns the list of updated script paths.
     */
    fun applyAiWriteDirectives(aiText: String, append: Boolean = true): List<String> {
        val regex = Regex("""WRITE_SUBSCRIPT\[([^\]]+)\]:\s*(.+)""")
        val updated = mutableListOf<String>()
        for (line in aiText.lineSequence()) {
            val m = regex.find(line.trim()) ?: continue
            val path = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            if (path.isNotBlank() && body.isNotBlank()) {
                val saved = writeScript(path, body, append = append)
                updated += saved.path
            }
        }
        return updated
    }

    fun findMatchingScript(goal: String): SubScriptEntry? {
        val normalized = goal.lowercase()
        return _scripts.value.firstOrNull { entry ->
            val nameSpaced = entry.name.lowercase().replace('-', ' ').replace('_', ' ')
            val firstLineTrigger = entry.content.lineSequence()
                .firstOrNull { it.trim().startsWith("# ON_TASK:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()?.lowercase()
                ?.takeIf { it.isNotBlank() }
            normalized.contains(entry.path.lowercase()) ||
                (firstLineTrigger != null && normalized.contains(firstLineTrigger)) ||
                (nameSpaced.length >= 4 && normalized.contains(nameSpaced)) ||
                (entry.name.equals("open", ignoreCase = true) && normalized.contains(entry.folder.lowercase())) ||
                (entry.folder == "chess" && entry.name == "openings" && normalized.contains("chess") && normalized.contains("open"))
        }
    }
}
