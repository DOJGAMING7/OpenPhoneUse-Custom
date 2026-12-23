package com.phoneuse.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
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
import com.phoneuse.screen.LiveScreenStreamManager
import com.phoneuse.screen.MediaProjectionCaptureService
import com.phoneuse.screen.ScreenSelfTester
import com.phoneuse.screen.SmartCaptureRouter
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
    val liveStreamActive by LiveScreenStreamManager.active.collectAsState()
    val owner by com.phoneuse.agent.HumanControlLockManager.owner.collectAsState()
    var liveSharingEnabled by remember { mutableStateOf(SmartCaptureRouter.load(context)) }
    val learnPrefs = remember { context.getSharedPreferences("openphoneuse_learn", Context.MODE_PRIVATE) }
    var autoLearnEnabled by remember { mutableStateOf(learnPrefs.getBoolean("auto_learn_enabled", true)) }
    var lastTestResult by remember { mutableStateOf<String?>(null) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            SmartCaptureRouter.setLiveSharingEnabled(context, true)
            liveSharingEnabled = true
            MediaProjectionCaptureService.start(context, result.resultCode, data)
            Toast.makeText(context, "Live Screen Sharing ON (fast mode)", Toast.LENGTH_SHORT).show()
        } else {
            SmartCaptureRouter.onProjectionDeclined()
            SmartCaptureRouter.setLiveSharingEnabled(context, false)
            liveSharingEnabled = false
            Toast.makeText(context, "Live Screen Sharing cancelled", Toast.LENGTH_SHORT).show()
        }
    }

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

                // Step 8: Opt-in Live Screen Sharing (MediaProjection) for fast games like chess — never asks every time!
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (liveStreamActive) "Live Screen Sharing (Active)" else "Live Screen Sharing (Fast Mode)",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            "Enable manually for chess & fast games — won't prompt on normal tasks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = liveSharingEnabled || liveStreamActive,
                        onCheckedChange = { enable ->
                            if (enable) {
                                val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                projectionLauncher.launch(mgr.createScreenCaptureIntent())
                            } else {
                                SmartCaptureRouter.setLiveSharingEnabled(context, false)
                                liveSharingEnabled = false
                                MediaProjectionCaptureService.stop(context)
                            }
                        },
                    )
                }

                // Step 9: Auto-Learn & Important Notes + 1-Tap Screen Lock/Unlock
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Learn & Save Important Notes", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Remember useful rules, tips & fixes across tasks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoLearnEnabled,
                        onCheckedChange = { enable ->
                            autoLearnEnabled = enable
                            learnPrefs.edit().putBoolean("auto_learn_enabled", enable).commit()
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (owner == com.phoneuse.agent.ControlOwner.AI) "Screen Control: LOCKED (AI)" else "Screen Control: UNLOCKED (YOU)",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            "Unlock anytime when stuck so you can use your screen freely",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { com.phoneuse.agent.HumanControlLockManager.toggle() }) {
                        Text(if (owner == com.phoneuse.agent.ControlOwner.AI) "🔓 Unlock" else "🔒 Lock")
                    }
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

        // 3. 2-Option Provider Setup: Master AI (DeepSeek Vision) & Model (NVIDIA Text-Only)
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            var masterUrl by remember(cfg.masterPrimary.baseUrl) { mutableStateOf(cfg.masterPrimary.baseUrl.ifBlank { "https://openrouter.ai/api/v1/" }) }
            var masterKey by remember(cfg.masterPrimary.apiKey) { mutableStateOf(cfg.masterPrimary.apiKey) }
            var masterModel by remember(cfg.masterPrimary.modelId) { mutableStateOf(cfg.masterPrimary.modelId.ifBlank { "deepseek/deepseek-v4.1-flash-1214" }) }
            var masterStatus by remember { mutableStateOf<String?>(null) }
            var masterTesting by remember { mutableStateOf(false) }

            var nvidiaUrl by remember(cfg.solverPrimary.baseUrl) { mutableStateOf(cfg.solverPrimary.baseUrl.ifBlank { "https://integrate.api.nvidia.com/v1/" }) }
            var nvidiaKey by remember(cfg.solverPrimary.apiKey) { mutableStateOf(cfg.solverPrimary.apiKey) }
            var nvidiaModel by remember(cfg.solverPrimary.modelId) { mutableStateOf(cfg.solverPrimary.modelId.ifBlank { "meta/llama-3.1-70b-instruct" }) }
            var nvidiaStatus by remember { mutableStateOf<String?>(null) }
            var nvidiaTesting by remember { mutableStateOf(false) }

            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Master AI (DeepSeek · Supports Images)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = masterUrl, onValueChange = { masterUrl = it }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = masterKey, onValueChange = { masterKey = it }, label = { Text("API Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = masterModel, onValueChange = { masterModel = it }, label = { Text("Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            AppGraph.customConfig.update {
                                it.copy(masterPrimary = ModelRouteTarget(masterUrl.trim(), masterModel.trim(), masterKey.trim(), "Master AI (DeepSeek)"))
                            }
                            Toast.makeText(context, "Master AI saved", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save") }
                    OutlinedButton(
                        enabled = !masterTesting,
                        onClick = {
                            val target = ModelRouteTarget(masterUrl.trim(), masterModel.trim(), masterKey.trim(), "Master AI (DeepSeek)")
                            AppGraph.customConfig.update { it.copy(masterPrimary = target) }
                            masterTesting = true
                            scope.launch {
                                val t0 = System.currentTimeMillis()
                                masterStatus = runCatching {
                                    AppGraph.aiAdapter.streamSingle(target, "Reply OK.", "ping", emptyList(), textOnly = false)
                                }.fold(
                                    onSuccess = { "✅ Connected (${String.format(java.util.Locale.US, "%.1fs", (System.currentTimeMillis() - t0) / 1000.0)})" },
                                    onFailure = { "❌ ${it.message?.take(80) ?: "Failed"}" },
                                )
                                masterTesting = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (masterTesting) "Testing..." else "Test") }
                }
                masterStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                Spacer(Modifier.height(6.dp))

                Text("2. Model (NVIDIA · Text-Only)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = nvidiaUrl, onValueChange = { nvidiaUrl = it }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = nvidiaKey, onValueChange = { nvidiaKey = it }, label = { Text("API Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = nvidiaModel, onValueChange = { nvidiaModel = it }, label = { Text("Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            AppGraph.customConfig.update {
                                it.copy(solverPrimary = ModelRouteTarget(nvidiaUrl.trim(), nvidiaModel.trim(), nvidiaKey.trim(), "Model (NVIDIA Text-Only)"))
                            }
                            Toast.makeText(context, "NVIDIA Model saved (text-only)", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Save") }
                    OutlinedButton(
                        enabled = !nvidiaTesting,
                        onClick = {
                            val target = ModelRouteTarget(nvidiaUrl.trim(), nvidiaModel.trim(), nvidiaKey.trim(), "Model (NVIDIA Text-Only)")
                            AppGraph.customConfig.update { it.copy(solverPrimary = target) }
                            nvidiaTesting = true
                            scope.launch {
                                val t0 = System.currentTimeMillis()
                                nvidiaStatus = runCatching {
                                    AppGraph.aiAdapter.streamSingle(target, "Reply OK.", "ping", emptyList(), textOnly = true)
                                }.fold(
                                    onSuccess = { "✅ Connected (${String.format(java.util.Locale.US, "%.1fs", (System.currentTimeMillis() - t0) / 1000.0)})" },
                                    onFailure = { "❌ ${it.message?.take(80) ?: "Failed"}" },
                                )
                                nvidiaTesting = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (nvidiaTesting) "Testing..." else "Test") }
                }
                nvidiaStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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
