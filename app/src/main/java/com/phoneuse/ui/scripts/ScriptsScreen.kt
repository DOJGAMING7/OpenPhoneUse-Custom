package com.phoneuse.ui.scripts

import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phoneuse.app.AppGraph
import com.phoneuse.memory.SubScriptEntry
import com.phoneuse.script.NativeScriptEngine
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scripts by AppGraph.scripts.scripts.collectAsState()
    val folders = remember(scripts) { listOf("All") + AppGraph.scripts.folders() }
    var selectedFolder by remember { mutableStateOf("All") }
    var editing by remember { mutableStateOf<SubScriptEntry?>(null) }
    var creating by remember { mutableStateOf(false) }

    val filtered = remember(scripts, selectedFolder) {
        if (selectedFolder == "All") scripts else scripts.filter { it.folder == selectedFolder }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Scripts", fontWeight = FontWeight.SemiBold) },
                actions = {
                    TextButton(onClick = { creating = true }) { Text("+ New") }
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
                Text(
                    text = "Native commands run locally at 0 API calls (OPEN_APP:, GRID: ON/OFF, WAIT_TURN: 15s, DRAW_AND_MOVE: e2 -> e4 | \"label\", TAP: x,y, HANDOFF_TO_AI: \"...\"). AIs can also append via WRITE_SUBSCRIPT[folder/name]: ...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(folders) { folder ->
                        FilterChip(
                            selected = selectedFolder == folder,
                            onClick = { selectedFolder = folder },
                            label = { Text(folder) },
                        )
                    }
                }
            }
            items(filtered, key = { it.path }) { entry ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = entry.path,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = entry.content.ifBlank { "(empty)" },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 5,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val controller = PhoneUseAccessibilityService.instance?.controller
                                if (controller == null) {
                                    Toast.makeText(context, "Enable Accessibility service first", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                scope.launch {
                                    val report = NativeScriptEngine(AppGraph.scripts).execute(
                                        scriptPathOrContent = entry.content,
                                        device = controller,
                                    )
                                    Toast.makeText(
                                        context,
                                        "Executed ${report.executedCommands.size} native cmd(s)",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }) {
                                Text("Run (0 API)")
                            }
                            OutlinedButton(onClick = { editing = entry }) { Text("Edit") }
                            TextButton(onClick = { AppGraph.scripts.deleteScript(entry.path) }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        ScriptEditorDialog(
            initialPath = editing?.path ?: "chess/custom",
            initialContent = editing?.content.orEmpty(),
            isNew = creating,
            onDismiss = {
                creating = false
                editing = null
            },
            onSave = { path, body ->
                AppGraph.scripts.writeScript(path, body, append = false)
                creating = false
                editing = null
            },
        )
    }
}

@Composable
private fun ScriptEditorDialog(
    initialPath: String,
    initialContent: String,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var path by remember { mutableStateOf(initialPath) }
    var body by remember { mutableStateOf(initialContent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New Sub-Script" else "Edit Sub-Script") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("Folder / Name (e.g. chess/openings)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("Commands") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(path, body) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
