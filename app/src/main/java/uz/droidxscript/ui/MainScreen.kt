package uz.droidxscript.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.ConsoleLevel
import uz.droidxscript.runtime.RuntimeSnapshot
import uz.droidxscript.runtime.RuntimeStatus

/**
 * Minimal single-screen Compose UI with script workspace selector and console viewer.
 */
@Composable
fun MainScreen(
    code: String,
    workspaceState: WorkspaceUiState,
    dialogState: ScriptDialogState,
    runtimeSnapshot: RuntimeSnapshot,
    consoleEntries: List<ConsoleEntry>,
    reflectionAccessMode: ReflectionAccessMode = ReflectionAccessMode.FULL_HOST_ACCESS,
    onCodeChanged: (String) -> Unit,
    onRunClick: () -> Unit,
    onSaveClick: () -> Unit,
    onStopClick: () -> Unit,
    onRestartClick: () -> Unit,
    onClearClick: () -> Unit,
    onSelectScript: (String) -> Unit,
    onNewScriptClick: () -> Unit,
    onRenameScriptClick: () -> Unit,
    onDeleteScriptClick: () -> Unit,
    onImportScriptClick: () -> Unit = {},
    onExportScriptClick: () -> Unit = {},
    onToggleReflectionMode: () -> Unit = {},
    onDismissDialog: () -> Unit,
    onConfirmCreateScript: (String) -> Unit,
    onConfirmRenameScript: (String) -> Unit,
    onConfirmDeleteScript: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(consoleEntries.size) {
        if (consoleEntries.isNotEmpty()) {
            listState.animateScrollToItem(consoleEntries.lastIndex)
        }
    }

    val editorLabel = buildString {
        append(workspaceState.activeScriptName)
        if (workspaceState.isDirty) {
            append(" *")
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HeaderSection(
            snapshot = runtimeSnapshot,
            reflectionAccessMode = reflectionAccessMode,
            feedbackMessage = workspaceState.feedbackMessage,
            onToggleReflectionMode = onToggleReflectionMode,
        )

        ScriptWorkspaceBar(
            workspaceState = workspaceState,
            runtimeStatus = runtimeSnapshot.status,
            onSelectScript = onSelectScript,
            onNewScriptClick = onNewScriptClick,
            onRenameScriptClick = onRenameScriptClick,
            onDeleteScriptClick = onDeleteScriptClick,
            onImportScriptClick = onImportScriptClick,
            onExportScriptClick = onExportScriptClick,
        )

        OutlinedTextField(
            value = code,
            onValueChange = onCodeChanged,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            label = { Text(editorLabel) },
            placeholder = { Text("Enter JavaScript code...") },
            textStyle = LocalTextStyle.current.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        )

        ControlsRow(
            snapshot = runtimeSnapshot,
            isSwitchingScript = workspaceState.isSwitchingScript,
            onRunClick = onRunClick,
            onSaveClick = onSaveClick,
            onStopClick = onStopClick,
            onRestartClick = onRestartClick,
        )

        ConsoleSection(
            entries = consoleEntries,
            listState = listState,
            onClearClick = onClearClick,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }

    ScriptDialogHost(
        dialogState = dialogState,
        onDismiss = onDismissDialog,
        onConfirmCreate = onConfirmCreateScript,
        onConfirmRename = onConfirmRenameScript,
        onConfirmDelete = onConfirmDeleteScript,
    )
}

@Composable
private fun ScriptWorkspaceBar(
    workspaceState: WorkspaceUiState,
    runtimeStatus: RuntimeStatus,
    onSelectScript: (String) -> Unit,
    onNewScriptClick: () -> Unit,
    onRenameScriptClick: () -> Unit,
    onDeleteScriptClick: () -> Unit,
    onImportScriptClick: () -> Unit,
    onExportScriptClick: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isBusy = runtimeStatus == RuntimeStatus.EXECUTING || workspaceState.isSwitchingScript

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { menuExpanded = true },
                enabled = !isBusy,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val selectorText = buildString {
                    append(workspaceState.activeScriptName)
                    if (workspaceState.isDirty) append(" *")
                    append(" \u25BE")
                }
                Text(
                    text = selectorText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                workspaceState.scripts.forEach { script ->
                    val isSelected = script.id == workspaceState.activeScriptId
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (isSelected) "\u2713 ${script.name}" else script.name,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onSelectScript(script.id)
                        },
                    )
                }
            }
        }

        val compactPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        Row(
            modifier = Modifier
                .weight(1.3f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onNewScriptClick,
                enabled = !isBusy,
                contentPadding = compactPadding,
            ) {
                Text("New")
            }
            TextButton(
                onClick = onRenameScriptClick,
                enabled = !isBusy,
                contentPadding = compactPadding,
            ) {
                Text("Rename")
            }
            TextButton(
                onClick = onDeleteScriptClick,
                enabled = !isBusy && !workspaceState.isActiveScriptDefault,
                contentPadding = compactPadding,
            ) {
                Text("Delete")
            }
            TextButton(
                onClick = onImportScriptClick,
                enabled = !isBusy,
                contentPadding = compactPadding,
            ) {
                Text("Import")
            }
            TextButton(
                onClick = onExportScriptClick,
                enabled = !isBusy,
                contentPadding = compactPadding,
            ) {
                Text("Export")
            }
        }
    }
}

@Composable
private fun HeaderSection(
    snapshot: RuntimeSnapshot,
    reflectionAccessMode: ReflectionAccessMode,
    feedbackMessage: String?,
    onToggleReflectionMode: () -> Unit,
) {
    val statusContainerColor = when (snapshot.status) {
        RuntimeStatus.READY -> MaterialTheme.colorScheme.primaryContainer
        RuntimeStatus.EXECUTING -> MaterialTheme.colorScheme.tertiaryContainer
        RuntimeStatus.FAILED, RuntimeStatus.TERMINATED -> MaterialTheme.colorScheme.errorContainer
        RuntimeStatus.UNINITIALIZED, RuntimeStatus.INITIALIZING -> MaterialTheme.colorScheme.secondaryContainer
    }
    val statusContentColor = when (snapshot.status) {
        RuntimeStatus.READY -> MaterialTheme.colorScheme.onPrimaryContainer
        RuntimeStatus.EXECUTING -> MaterialTheme.colorScheme.onTertiaryContainer
        RuntimeStatus.FAILED, RuntimeStatus.TERMINATED -> MaterialTheme.colorScheme.onErrorContainer
        RuntimeStatus.UNINITIALIZED, RuntimeStatus.INITIALIZING -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val modeLabel = when (reflectionAccessMode) {
        ReflectionAccessMode.FULL_HOST_ACCESS -> "API: FULL"
        ReflectionAccessMode.STRICT -> "API: STRICT"
    }
    val modeContainerColor = when (reflectionAccessMode) {
        ReflectionAccessMode.FULL_HOST_ACCESS -> MaterialTheme.colorScheme.secondaryContainer
        ReflectionAccessMode.STRICT -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val modeContentColor = when (reflectionAccessMode) {
        ReflectionAccessMode.FULL_HOST_ACCESS -> MaterialTheme.colorScheme.onSecondaryContainer
        ReflectionAccessMode.STRICT -> MaterialTheme.colorScheme.onTertiaryContainer
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "DroidXScript",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onToggleReflectionMode,
                    color = modeContainerColor,
                    contentColor = modeContentColor,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("reflection_mode_badge"),
                ) {
                    Text(
                        text = modeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    color = statusContainerColor,
                    contentColor = statusContentColor,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = snapshot.status.name,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }

        val warnings = snapshot.capabilities.compatibilityWarnings()
        val isErrorState = snapshot.status == RuntimeStatus.FAILED ||
            snapshot.status == RuntimeStatus.TERMINATED
        val showWarning = isErrorState ||
            (snapshot.capabilities.sandboxSupported && warnings.isNotEmpty())

        if (showWarning || feedbackMessage != null) {
            val detail = when {
                feedbackMessage != null -> feedbackMessage
                isErrorState -> snapshot.statusMessage
                else -> warnings.joinToString(" ")
            }
            val color = if (isErrorState && feedbackMessage == null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
    }
}

@Composable
private fun ControlsRow(
    snapshot: RuntimeSnapshot,
    isSwitchingScript: Boolean,
    onRunClick: () -> Unit,
    onSaveClick: () -> Unit,
    onStopClick: () -> Unit,
    onRestartClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onRunClick,
            enabled = snapshot.status == RuntimeStatus.READY && !isSwitchingScript,
        ) {
            Text("Run")
        }

        OutlinedButton(
            onClick = onSaveClick,
            enabled = !isSwitchingScript,
        ) {
            Text("Save")
        }

        if (snapshot.capabilities.canStopIsolate) {
            Button(
                onClick = onStopClick,
                enabled = snapshot.status == RuntimeStatus.EXECUTING,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text("Stop")
            }
        }

        when (snapshot.status) {
            RuntimeStatus.READY -> {
                OutlinedButton(
                    onClick = onRestartClick,
                    enabled = !isSwitchingScript,
                ) {
                    Text("Reset")
                }
            }
            RuntimeStatus.FAILED, RuntimeStatus.TERMINATED -> {
                OutlinedButton(
                    onClick = onRestartClick,
                    enabled = !isSwitchingScript,
                ) {
                    Text("Restart")
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun ConsoleSection(
    entries: List<ConsoleEntry>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onClearClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Console",
                style = MaterialTheme.typography.titleSmall,
            )
            TextButton(onClick = onClearClick) {
                Text("Clear")
            }
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(8.dp),
            tonalElevation = 2.dp,
        ) {
            if (entries.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "No output yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(entries, key = { it.id }) { entry ->
                            ConsoleEntryRow(entry)
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsoleEntryRow(entry: ConsoleEntry) {
    val prefix = when (entry.level) {
        ConsoleLevel.LOG -> "[LOG]"
        ConsoleLevel.INFO -> "[INFO]"
        ConsoleLevel.WARN -> "[WARN]"
        ConsoleLevel.ERROR -> "[ERR]"
        ConsoleLevel.RESULT -> "[=>]"
        ConsoleLevel.SYSTEM -> "[SYS]"
    }
    val textColor = when (entry.level) {
        ConsoleLevel.ERROR -> MaterialTheme.colorScheme.error
        ConsoleLevel.WARN -> MaterialTheme.colorScheme.tertiary
        ConsoleLevel.RESULT -> MaterialTheme.colorScheme.primary
        ConsoleLevel.SYSTEM -> MaterialTheme.colorScheme.onSurfaceVariant
        ConsoleLevel.LOG, ConsoleLevel.INFO -> MaterialTheme.colorScheme.onSurface
    }
    Spacer(modifier = Modifier.height(1.dp))
    Text(
        text = "$prefix ${entry.message}",
        color = textColor,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
}
