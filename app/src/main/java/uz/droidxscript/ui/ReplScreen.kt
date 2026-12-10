package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.RuntimeSnapshot
import uz.droidxscript.runtime.RuntimeStatus

/**
 * Standalone interactive JavaScript + Android REPL isolated from project isolates.
 */
@Composable
fun ReplScreen(
    replInput: String,
    snapshot: RuntimeSnapshot,
    consoleEntries: List<ConsoleEntry>,
    onInputChanged: (String) -> Unit,
    onEvalClick: () -> Unit,
    onHistoryPrevClick: () -> Unit,
    onHistoryNextClick: () -> Unit,
    onStopClick: () -> Unit,
    onResetClick: () -> Unit,
    onClearClick: () -> Unit,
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
                    text = "Interactive REPL Isolate",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Persistent let/const + top-level await (${snapshot.status.name})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onClearClick,
                    modifier = Modifier.testTag("repl_clear_button"),
                ) {
                    Text("Clear")
                }
                OutlinedButton(
                    onClick = onResetClick,
                    modifier = Modifier.testTag("repl_reset_button"),
                ) {
                    Text("Reset")
                }
            }
        }

        ConsoleOutputPane(
            entries = consoleEntries,
            emptyText = "REPL ready. Enter JS expression or await droidx.device.getInfo() below.",
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = replInput,
                onValueChange = onInputChanged,
                modifier = Modifier
                    .weight(1f)
                    .testTag("repl_input"),
                maxLines = 4,
                label = { Text("> eval JavaScript") },
                textStyle = LocalTextStyle.current.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                ),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    OutlinedButton(
                        onClick = onHistoryPrevClick,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("\u2191")
                    }
                    OutlinedButton(
                        onClick = onHistoryNextClick,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("\u2193")
                    }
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
                } else {
                    Button(
                        onClick = onEvalClick,
                        enabled = replInput.isNotBlank(),
                        modifier = Modifier.testTag("repl_eval_button"),
                    ) {
                        Text("Eval")
                    }
                }
            }
        }
    }
}
