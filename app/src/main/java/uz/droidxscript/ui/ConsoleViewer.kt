package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.ConsoleLevel

/**
 * Shared console stream renderer used by both per-project Console tabs and the dedicated REPL.
 */
@Composable
fun ConsoleOutputPane(
    entries: List<ConsoleEntry>,
    emptyText: String = "No output yet",
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    Surface(
        modifier = modifier,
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
                    text = emptyText,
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
