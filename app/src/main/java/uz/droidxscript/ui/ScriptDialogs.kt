package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import uz.droidxscript.platform.ScriptUiDialog
import uz.droidxscript.scripts.ScriptMetadata

/**
 * Active modal dialog state for script workspace CRUD operations.
 */
sealed class ScriptDialogState {
    data object None : ScriptDialogState()
    data class Create(val error: String? = null) : ScriptDialogState()
    data class Rename(val script: ScriptMetadata, val error: String? = null) : ScriptDialogState()
    data class Delete(val script: ScriptMetadata, val error: String? = null) : ScriptDialogState()
}

@Composable
fun ScriptDialogHost(
    dialogState: ScriptDialogState,
    onDismiss: () -> Unit,
    onConfirmCreate: (String) -> Unit,
    onConfirmRename: (String) -> Unit,
    onConfirmDelete: () -> Unit,
) {
    when (dialogState) {
        ScriptDialogState.None -> Unit
        is ScriptDialogState.Create -> CreateScriptDialog(
            error = dialogState.error,
            onDismiss = onDismiss,
            onConfirm = onConfirmCreate,
        )
        is ScriptDialogState.Rename -> RenameScriptDialog(
            script = dialogState.script,
            error = dialogState.error,
            onDismiss = onDismiss,
            onConfirm = onConfirmRename,
        )
        is ScriptDialogState.Delete -> DeleteScriptDialog(
            script = dialogState.script,
            error = dialogState.error,
            onDismiss = onDismiss,
            onConfirm = onConfirmDelete,
        )
    }
}

@Composable
private fun CreateScriptDialog(
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Script") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Script name (e.g. helper.js)") },
                    modifier = Modifier.fillMaxWidth(),
                    isError = error != null,
                )
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun RenameScriptDialog(
    script: ScriptMetadata,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(script.id) { mutableStateOf(script.name) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Script") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("New script name") },
                    modifier = Modifier.fillMaxWidth(),
                    isError = error != null,
                )
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) {
                Text("Rename")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun DeleteScriptDialog(
    script: ScriptMetadata,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete Script") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Delete \"${script.name}\" and its isolated droidx.storage data? This cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
fun ScriptUiDialogHost(
    dialog: ScriptUiDialog?,
    onAlertOk: (String) -> Unit,
    onConfirmResult: (String, Boolean) -> Unit,
    onPromptResult: (String, String?) -> Unit,
) {
    when (dialog) {
        null -> Unit
        is ScriptUiDialog.Alert -> {
            AlertDialog(
                onDismissRequest = { onAlertOk(dialog.id) },
                title = { Text(dialog.title) },
                text = { Text(dialog.message) },
                confirmButton = {
                    TextButton(onClick = { onAlertOk(dialog.id) }) {
                        Text("OK")
                    }
                },
            )
        }
        is ScriptUiDialog.Confirm -> {
            AlertDialog(
                onDismissRequest = { onConfirmResult(dialog.id, false) },
                title = { Text(dialog.title) },
                text = { Text(dialog.message) },
                confirmButton = {
                    TextButton(onClick = { onConfirmResult(dialog.id, true) }) {
                        Text("OK")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onConfirmResult(dialog.id, false) }) {
                        Text("Cancel")
                    }
                },
            )
        }
        is ScriptUiDialog.Prompt -> {
            var input by remember(dialog.id) { mutableStateOf(dialog.defaultValue) }
            AlertDialog(
                onDismissRequest = { onPromptResult(dialog.id, null) },
                title = { Text(dialog.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (dialog.message.isNotEmpty()) {
                            Text(dialog.message)
                        }
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("script_prompt_input"),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { onPromptResult(dialog.id, input) }) {
                        Text("OK")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onPromptResult(dialog.id, null) }) {
                        Text("Cancel")
                    }
                },
            )
        }
    }
}
