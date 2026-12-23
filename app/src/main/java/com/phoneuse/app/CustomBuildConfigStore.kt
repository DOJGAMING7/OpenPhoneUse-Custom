package com.phoneuse.app

import android.content.Context
import com.phoneuse.agent.MasterAiMode
import com.phoneuse.agent.OrchestratorConfig
import com.phoneuse.network.ModelRouteTarget
import com.phoneuse.network.UniversalAiAdapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CustomBuildSettingsData(
    val masterAiMode: String = MasterAiMode.AUTO.name,
    val masterPrimary: ModelRouteTarget = ModelRouteTarget(
        baseUrl = "https://openrouter.ai/api/v1/",
        modelId = "deepseek/deepseek-v4.1-flash-1214",
        label = "Master Primary",
    ),
    val masterBackup1: ModelRouteTarget = ModelRouteTarget(
        baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        modelId = "gemini-2.0-flash",
        label = "Master Backup 1",
    ),
    val masterBackup2: ModelRouteTarget = ModelRouteTarget(
        baseUrl = "",
        modelId = "",
        label = "Master Backup 2",
    ),
    val solverPrimary: ModelRouteTarget = ModelRouteTarget(
        baseUrl = "https://integrate.api.nvidia.com/v1/",
        modelId = "meta/llama-3.1-70b-instruct",
        label = "Model (NVIDIA Text-Only)",
    ),
    val solverBackup1: ModelRouteTarget = ModelRouteTarget(
        baseUrl = "https://integrate.api.nvidia.com/v1/",
        modelId = "",
        label = "Solver Backup 1",
    ),
    val solverBackup2: ModelRouteTarget = ModelRouteTarget(
        baseUrl = UniversalAiAdapter.OPENCODE_ZEN_BASE_URL,
        modelId = "nemotron-3-ultra-free",
        label = "Solver Backup 2",
    ),
    val tavilyApiKey: String = "",
    val openRouterRescueKey: String = "",
) {
    fun masterModeEnum(): MasterAiMode =
        MasterAiMode.entries.firstOrNull { it.name == masterAiMode } ?: MasterAiMode.AUTO

    fun toOrchestratorConfig(): OrchestratorConfig = OrchestratorConfig(
        masterAiMode = masterModeEnum(),
        masterChain = listOf(masterPrimary, masterBackup1, masterBackup2),
        solverChain = listOf(solverPrimary, solverBackup1, solverBackup2),
        webRescueApiKey = tavilyApiKey,
        webRescueOpenRouterKey = openRouterRescueKey,
    )
}

/**
 * Persistent configuration store for OpenPhoneUse v1.0 Custom Build features:
 * Master AI mode, fallback chains (Primary + Backup 1 + Backup 2), OpenCode Zen presets,
 * and Web Search Rescue credentials.
 */
class CustomBuildConfigStore(context: Context) {
    private val file = File(File(context.applicationContext.filesDir, "app_memory").apply { mkdirs() }, "custom_build_config.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _data = MutableStateFlow(CustomBuildSettingsData())
    val data: StateFlow<CustomBuildSettingsData> = _data.asStateFlow()

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            _data.value = json.decodeFromString<CustomBuildSettingsData>(file.readText())
        }
    }

    fun update(transform: (CustomBuildSettingsData) -> CustomBuildSettingsData) {
        val next = transform(_data.value)
        _data.value = next
        runCatching { file.writeText(json.encodeToString(next)) }
    }

    fun setMasterMode(mode: MasterAiMode) {
        update { it.copy(masterAiMode = mode.name) }
    }

    fun applyOpenCodeZenPreset(modelId: String) {
        update {
            it.copy(
                solverPrimary = it.solverPrimary.copy(
                    baseUrl = UniversalAiAdapter.OPENCODE_ZEN_BASE_URL,
                    modelId = modelId,
                    label = "OpenCode Zen ($modelId)",
                ),
            )
        }
    }
}
