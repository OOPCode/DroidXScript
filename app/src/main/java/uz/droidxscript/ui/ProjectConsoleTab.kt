package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.IsolateDiagnostics
import uz.droidxscript.runtime.RuntimeSnapshot
import uz.droidxscript.runtime.RuntimeStatus

/**
 * Per-project isolated Console tab with live diagnostics strip.
 */
@Composable
fun ProjectConsoleTab(
    projectName: String,
    entryPoint: String,
    snapshot: RuntimeSnapshot,
    entries: List<ConsoleEntry>,
    diagnostics: IsolateDiagnostics? = null,
    onRunEntryClick: () -> Unit,
    onStopClick: () -> Unit,
    onResetClick: () -> Unit,
    onClearClick: () -> Unit,
    onFeedback: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$projectName Console",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "${snapshot.status.name}: ${snapshot.statusMessage}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onClearClick) {
                    Text("Clear")
                }
                OutlinedButton(onClick = onResetClick) {
                    Text("Reset")
                }
            }
        }

        IsolateDiagnosticsStrip(diagnostics = diagnostics)

        ConsoleOutputPane(
            entries = entries,
            emptyText = "No output in $projectName yet",
            onFeedback = onFeedback,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onRunEntryClick,
                enabled = snapshot.status != RuntimeStatus.EXECUTING,
            ) {
                Text("Run $entryPoint")
            }
            if (snapshot.status == RuntimeStatus.EXECUTING) {
                Button(
                    onClick = onStopClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Stop")
                }
            }
        }
    }
}
