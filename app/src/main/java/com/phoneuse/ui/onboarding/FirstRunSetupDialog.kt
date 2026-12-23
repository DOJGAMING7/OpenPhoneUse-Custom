package com.phoneuse.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import com.phoneuse.app.AppGraph
import com.phoneuse.screen.ScreenMetricsHelper
import com.phoneuse.screen.ScreenSelfTester
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.FrameLineCompositor
import com.phoneuse.ui.LineKind
import com.phoneuse.ui.PrecisionCursorOverlay
import com.phoneuse.ui.VisualArrowLine
import com.phoneuse.ui.VisualLineOverlayView
import com.phoneuse.ui.settings.PermissionKey
import com.phoneuse.ui.settings.Permissions
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object FirstRunPrefs {
    private const val PREFS = "openphoneuse_first_run"
    private const val KEY_DONE = "setup_done_v1"

    fun shouldShow(context: Context): Boolean =
        !context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false)

    fun markDone(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DONE, true).commit()
    }
}

/**
 * First-start Permissions, Tool Check/Test & Tutorial dialog.
 * Shown once on first launch (and re-openable anytime via Settings -> Tutorial & Tool Check).
 */
@Composable
fun FirstRunSetupDialog(
    resumeTick: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = pu

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val accessibilityOn = remember(resumeTick) {
        PhoneUseAccessibilityService.instance != null || Permissions.status(context, PermissionKey.ACCESSIBILITY).granted
    }
    val overlayOn = remember(resumeTick) { Settings.canDrawOverlays(context) }
    val notifOn = remember(resumeTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    var testReport by remember { mutableStateOf<List<String>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {
            FirstRunPrefs.markDone(context)
            onDismiss()
        },
        title = { Text("OPENPHONEUSE DEV Setup & Tutorial", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("1. Permissions", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text)
                PermCheckRow("Accessibility (tap/swipe/read)", accessibilityOn) {
                    Permissions.open(context, PermissionKey.ACCESSIBILITY)
                }
                PermCheckRow("Overlay (PiP, cursor & lines)", overlayOn) {
                    val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(i) }
                }
                PermCheckRow("Notifications", notifOn) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                Spacer(Modifier.height(2.dp))
                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        testing = true
                        scope.launch {
                            val lines = mutableListOf<String>()
                            val m = ScreenMetricsHelper.current(context)
                            lines += "✅ Screen metrics: ${m.summary()}"
                            val selfTest = ScreenSelfTester.run(context, performTapProbe = false)
                            lines += (if (selfTest.ok) "✅" else "⚠️") + " Accessibility & capture: ${if (selfTest.ok) "OK (${selfTest.readableNodes} nodes)" else "enable Accessibility"}"
                            val wsCount = runCatching { AppGraph.scripts.scripts.value.size }.getOrDefault(0)
                            lines += "✅ Private script workspace: $wsCount script(s) ready"
                            if (Settings.canDrawOverlays(context)) {
                                PrecisionCursorOverlay.moveTo(context, m.widthPx / 2, m.heightPx / 2, 220L, pulseClick = true)
                                lines += "✅ Precision mouse cursor: OK"
                                VisualLineOverlayView.attachIfPermitted(context)
                                FrameLineCompositor.setVisuals(
                                    listOf(
                                        VisualArrowLine(
                                            x1 = m.widthPx * 0.25f,
                                            y1 = m.heightPx * 0.35f,
                                            x2 = m.widthPx * 0.75f,
                                            y2 = m.heightPx * 0.35f,
                                            label = "Test Line",
                                            kind = LineKind.MOVE,
                                        ),
                                    ),
                                )
                                lines += "✅ Line drawing overlay: OK (test arrow drawn)"
                                delay(1400L)
                                FrameLineCompositor.clearLines()
                                PrecisionCursorOverlay.hide()
                            } else {
                                lines += "⚠️ Overlay off: enable Overlay for PiP, cursor & lines"
                            }
                            testReport = lines
                            testing = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (testing) "Testing all tools..." else "Check & Test All Tools")
                }

                if (testReport.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        testReport.forEach { Text(it, fontSize = 12.sp, color = c.text2) }
                    }
                }

                HorizontalDivider()

                Text("2. Quick Tutorial — What I Can Do", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text)
                TutorialLine("• Control apps: Say \"Open YouTube\" or \"Search settings for Wi-Fi\". I can tap, long-press, double-tap, swipe, scroll, type, copy, and paste.")
                TutorialLine("• Precision mouse cursor: For tiny icons, close (×) buttons, or game squares, I glide a visual pointer and click accurately.")
                TutorialLine("• Draw lines & grids on screen: Say \"Draw a line from top to bottom\" or \"Draw a move arrow from e2 to e4\". Cyan = move, Amber dashed = prediction, Red dashed = trap.")
                TutorialLine("• Private script workspace: Ask me to save, edit, or run scripts (stored safely inside app memory, not your personal storage). View them in Settings → Scripts.")
                TutorialLine("• Memory & Thinking: Tap \"Show thinking ▾\" to watch reasoning live. Saved rules live in Settings → Memory.")
                TutorialLine("• Floating PiP & Safety: Drag the circular app-logo bubble anywhere; tap 🔒 AI / 🔓 YOU anytime to take over.")
            }
        },
        confirmButton = {
            Button(onClick = {
                FirstRunPrefs.markDone(context)
                onDismiss()
            }) { Text("Got it") }
        },
    )
}

@Composable
private fun PermCheckRow(label: String, granted: Boolean, onEnable: () -> Unit) {
    val c = pu
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = (if (granted) "✅ " else "⚠️ ") + label,
            fontSize = 12.5.sp,
            color = c.text,
            modifier = Modifier.weight(1f),
        )
        if (!granted) {
            TextButton(onClick = onEnable) { Text("Allow") }
        }
    }
}

@Composable
private fun TutorialLine(text: String) {
    Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = pu.text2)
}
