package com.phoneuse.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phoneuse.agent.MasterAiMode
import com.phoneuse.app.AppGraph
import com.phoneuse.network.ModelRouteTarget
import com.phoneuse.network.UniversalAiAdapter
import com.phoneuse.screen.ScreenSelfTester
import com.phoneuse.ui.FloatingPiPWindowManager
import kotlinx.coroutines.launch

/**
 * Native Material 3 configuration card for OpenPhoneUse v1.0 Custom Build:
 * - Floating PiP Overlay toggle
 * - Master AI Mode selector (OFF | AUTO | ON)
 * - OpenCode Zen 1-click free model presets
 * - Fallback Model Chains (Primary + Backup 1 + Backup 2) for Master AI & Main Solver
 * - Auto-Calibrate + Test & Confirm Screen Now
 * - Study App (5-Min Calibration)
 * - App Memory & Playbooks JSON Export / Import
 * - Web Rescue Search keys (Tavily / OpenRouter :online)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomBuildSettingsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by AppGraph.customConfig.data.collectAsState()
    val pipShowing by FloatingPiPWindowManager.showing.collectAsState()
    val studyActive by AppGraph.playbooks.studyModeActive.collectAsState()
    val playbooks by AppGraph.playbooks.playbooks.collectAsState()
    var lastTestResult by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val payload = AppGraph.appMemory.exportJson(AppGraph.playbooks)
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray()) }
            }.onSuccess {
                Toast.makeText(context, "Exported App Memory & Playbooks", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.onSuccess { text ->
                val ok = AppGraph.appMemory.importJson(text, AppGraph.playbooks)
                Toast.makeText(context, if (ok) "Imported JSON backup" else "Invalid backup JSON", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Floating PiP + Master AI Mode
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("OpenPhoneUse v1.0 Custom Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Floating PiP Overlay", style = MaterialTheme.typography.bodyLarge)
                        Text("Draggable dual-mode chat, telemetry & lock pill", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = pipShowing,
                        onCheckedChange = { enable ->
                            if (enable) {
                                if (!Settings.canDrawOverlays(context)) {
                                    Toast.makeText(context, "Grant Display over other apps first", Toast.LENGTH_LONG).show()
                                    val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    runCatching { context.startActivity(i) }
                                } else {
                                    FloatingPiPWindowManager.show(context)
                                }
                            } else {
                                FloatingPiPWindowManager.dismiss()
                            }
                        },
                    )
                }

                Text("Master AI Mode", style = MaterialTheme.typography.labelLarge)
                val modes = listOf(MasterAiMode.OFF to "OFF", MasterAiMode.AUTO to "AUTO", MasterAiMode.ALWAYS_ON to "ON")
                val activeMode = cfg.masterModeEnum()
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { idx, (mode, label) ->
                        SegmentedButton(
                            selected = activeMode == mode,
                            onClick = {
                                AppGraph.customConfig.setMasterMode(mode)
                                AppGraph.orchestrator.setMasterAiMode(mode)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                        ) {
                            Text(label)
                        }
                    }
                }
            }
        }

        // 2. Auto-Calibrate + Test & Confirm Screen Now + Study Mode
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Screen Calibration & Study Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            val res = ScreenSelfTester.run(context, performTapProbe = false)
                            lastTestResult = res.detail
                        }
                    }) {
                        Text("Test & Confirm Screen")
                    }
                    OutlinedButton(onClick = {
                        if (studyActive) {
                            AppGraph.playbooks.stopStudySession()
                            Toast.makeText(context, "Study mode stopped", Toast.LENGTH_SHORT).show()
                        } else {
                            AppGraph.playbooks.startStudySession()
                            Toast.makeText(context, "5-Min Study Calibration started (observe only)", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text(if (studyActive) "Stop Study" else "Study App (5m)")
                    }
                }
                lastTestResult?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "Saved Game Playbooks: ${playbooks.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 3. OpenCode Zen 1-Click Free Presets & Fallback Chains
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("OpenCode Zen Free Presets (Main Solver)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(UniversalAiAdapter.OPENCODE_ZEN_FREE_PRESETS) { preset ->
                        AssistChip(
                            onClick = {
                                AppGraph.customConfig.applyOpenCodeZenPreset(preset)
                                Toast.makeText(context, "Solver Primary set to $preset", Toast.LENGTH_SHORT).show()
                            },
                            label = { Text(preset) },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                TargetEditorRow("Master AI Primary", cfg.masterPrimary) { updated ->
                    AppGraph.customConfig.update { it.copy(masterPrimary = updated) }
                }
                TargetEditorRow("Main Solver Primary (Text-Only)", cfg.solverPrimary) { updated ->
                    AppGraph.customConfig.update { it.copy(solverPrimary = updated) }
                }
                OutlinedTextField(
                    value = cfg.tavilyApiKey,
                    onValueChange = { v -> AppGraph.customConfig.update { it.copy(tavilyApiKey = v) } },
                    label = { Text("Tavily Web Rescue API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cfg.openRouterRescueKey,
                    onValueChange = { v -> AppGraph.customConfig.update { it.copy(openRouterRescueKey = v) } },
                    label = { Text("OpenRouter :online Rescue Key (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 4. App Memory & Playbooks JSON Backup
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App Memory & Playbooks Backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { exportLauncher.launch("openphoneuse-memory.json") }) {
                        Text("Export JSON")
                    }
                    OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) {
                        Text("Import JSON")
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetEditorRow(
    title: String,
    target: ModelRouteTarget,
    onChange: (ModelRouteTarget) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            value = target.baseUrl,
            onValueChange = { onChange(target.copy(baseUrl = it)) },
            label = { Text("Base URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = target.modelId,
            onValueChange = { onChange(target.copy(modelId = it)) },
            label = { Text("Model ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = target.apiKey,
            onValueChange = { onChange(target.copy(apiKey = it)) },
            label = { Text("API Key (blank allowed for local)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
