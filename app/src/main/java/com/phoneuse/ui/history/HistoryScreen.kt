package com.phoneuse.ui.history

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phoneuse.app.AppGraph
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessions by AppGraph.taskHistory.sessions.collectAsState()
    val stats = remember(sessions) { AppGraph.taskHistory.lifetimeStats() }
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("History", fontWeight = FontWeight.SemiBold) },
                actions = {
                    if (sessions.isNotEmpty()) {
                        TextButton(onClick = { AppGraph.taskHistory.clearAll() }) { Text("Clear") }
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Lifetime Stats", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Tasks: ${stats.totalTasks} · Time: ${String.format(Locale.US, "%.1fs", stats.totalDurationMs / 1000.0)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Tokens: in ${stats.totalInputTokens} / out ${stats.totalOutputTokens} · Native 0-API steps: ${stats.totalNativeSteps}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (sessions.isEmpty()) {
                item {
                    Text(
                        text = "No task history yet. Run a task from Control or the Floating PiP overlay.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(sessions, key = { it.id }) { session ->
                var expanded by remember(session.id) { mutableStateOf(false) }
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                        .clickable { expanded = !expanded },
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = session.goal,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${dateFmt.format(Date(session.timestampMs))} · ${session.orientation} · ${session.status} · ${String.format(Locale.US, "%.1fs", session.durationMs / 1000.0)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Pkg: ${session.packageName.ifBlank { "unknown" }} · Tokens: ${session.inputTokens}/${session.outputTokens}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        AnimatedVisibility(
                            visible = expanded && session.steps.isNotEmpty(),
                            enter = fadeIn() + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column(modifier = Modifier.padding(top = 8.dp)) {
                                session.steps.forEach { step ->
                                    Text(
                                        text = "[${step.layer.name}] ${step.description}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    Toast.makeText(context, "Re-running: ${session.goal}", Toast.LENGTH_SHORT).show()
                                    val cfg = AppGraph.customConfig.data.value.toOrchestratorConfig()
                                    AppGraph.orchestrator.runGoal(
                                        goal = session.goal,
                                        device = PhoneUseAccessibilityService.instance?.controller,
                                        config = cfg,
                                    )
                                }
                            }) {
                                Text("Re-Run")
                            }
                            TextButton(onClick = { AppGraph.taskHistory.deleteSession(session.id) }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}
