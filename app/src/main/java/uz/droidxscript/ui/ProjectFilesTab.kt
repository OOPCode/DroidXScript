package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectFileEntry

private enum class FileFilterArea(val label: String) {
    ALL("All"),
    SRC("src/"),
    DATA("data/"),
}

/**
 * Ergonomic file manager for project `src/` and `data/` files with search, area filters,
 * tap-to-open cards, and a clean overflow menu for entry point, copy snippet, duplicate,
 * rename, export, and delete actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectFilesTab(
    workspaceState: ProjectWorkspaceUiState,
    onOpenFile: (ProjectFileArea, String) -> Unit,
    onNewFileClick: (ProjectFileArea) -> Unit,
    onImportFileClick: () -> Unit,
    onExportFileClick: (ProjectFileArea, String) -> Unit,
    onDuplicateFileClick: (ProjectFileArea, String) -> Unit,
    onRenameFileClick: (ProjectFileArea, String) -> Unit,
    onDeleteFileClick: (ProjectFileArea, String) -> Unit,
    onSetEntryPoint: (String) -> Unit,
    onExportProjectZipClick: () -> Unit,
    onShareProjectClick: () -> Unit,
    onRefreshFilesClick: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var areaFilter by remember { mutableStateOf(FileFilterArea.ALL) }
    val clipboard = LocalClipboardManager.current

    val query = searchQuery.trim()
    val filteredSrc = remember(workspaceState.srcFiles, query) {
        if (query.isEmpty()) workspaceState.srcFiles
        else workspaceState.srcFiles.filter { it.relativePath.contains(query, ignoreCase = true) }
    }
    val filteredData = remember(workspaceState.dataFiles, query) {
        if (query.isEmpty()) workspaceState.dataFiles
        else workspaceState.dataFiles.filter { it.relativePath.contains(query, ignoreCase = true) }
    }

    val totalCount = workspaceState.srcFiles.size + workspaceState.dataFiles.size

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(
                onClick = {
                    val defaultArea = if (areaFilter == FileFilterArea.DATA) ProjectFileArea.DATA else ProjectFileArea.SRC
                    onNewFileClick(defaultArea)
                },
                enabled = !workspaceState.isSwitching,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("files_new_button"),
            ) {
                Text("+ New File")
            }
            OutlinedButton(
                onClick = onImportFileClick,
                enabled = !workspaceState.isSwitching,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Import")
            }
            OutlinedButton(
                onClick = onExportProjectZipClick,
                enabled = !workspaceState.isSwitching,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Export .zip")
            }
            OutlinedButton(
                onClick = onShareProjectClick,
                enabled = !workspaceState.isSwitching,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Share")
            }
            TextButton(
                onClick = onRefreshFilesClick,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text("Refresh")
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            label = { Text("Filter files...") },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    TextButton(
                        onClick = { searchQuery = "" },
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Text("\u00D7")
                    }
                }
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("files_search_input"),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = areaFilter == FileFilterArea.ALL,
                onClick = { areaFilter = FileFilterArea.ALL },
                label = { Text("All ($totalCount)") },
            )
            FilterChip(
                selected = areaFilter == FileFilterArea.SRC,
                onClick = { areaFilter = FileFilterArea.SRC },
                label = { Text("src/ (${workspaceState.srcFiles.size})") },
            )
            FilterChip(
                selected = areaFilter == FileFilterArea.DATA,
                onClick = { areaFilter = FileFilterArea.DATA },
                label = { Text("data/ (${workspaceState.dataFiles.size})") },
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (areaFilter != FileFilterArea.DATA) {
                item(key = "header_src") {
                    Text(
                        text = "Source Modules (src/)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (filteredSrc.isEmpty()) {
                    item(key = "empty_src") {
                        Text(
                            text = if (query.isEmpty()) "No source files." else "No src/ files match '$query'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                } else {
                    items(filteredSrc, key = { "src:${it.relativePath}" }) { entry ->
                        ProjectFileCard(
                            entry = entry,
                            isEntryPoint = entry.relativePath == workspaceState.activeEntryPoint,
                            isCurrentlyOpen = workspaceState.activeFileArea == ProjectFileArea.SRC &&
                                workspaceState.activeFilePath == entry.relativePath,
                            canDelete = workspaceState.srcFiles.size > 1,
                            onOpen = { onOpenFile(ProjectFileArea.SRC, entry.relativePath) },
                            onSetEntry = { onSetEntryPoint(entry.relativePath) },
                            onCopySnippet = {
                                val snippet = "require(\"./${entry.relativePath}\")"
                                clipboard.setText(AnnotatedString(snippet))
                                onFeedback("Copied $snippet")
                            },
                            onDuplicate = { onDuplicateFileClick(ProjectFileArea.SRC, entry.relativePath) },
                            onRename = { onRenameFileClick(ProjectFileArea.SRC, entry.relativePath) },
                            onExport = { onExportFileClick(ProjectFileArea.SRC, entry.relativePath) },
                            onDelete = { onDeleteFileClick(ProjectFileArea.SRC, entry.relativePath) },
                        )
                    }
                }
            }

            if (areaFilter != FileFilterArea.SRC) {
                item(key = "header_data") {
                    Text(
                        text = "Project Data Files (data/ — droidx.fs root)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (filteredData.isEmpty()) {
                    item(key = "empty_data") {
                        Text(
                            text = if (query.isEmpty()) {
                                "No files in data/ yet. Tap + New File or Import, or write via droidx.fs."
                            } else {
                                "No data/ files match '$query'."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                } else {
                    items(filteredData, key = { "data:${it.relativePath}" }) { entry ->
                        ProjectFileCard(
                            entry = entry,
                            isEntryPoint = false,
                            isCurrentlyOpen = workspaceState.activeFileArea == ProjectFileArea.DATA &&
                                workspaceState.activeFilePath == entry.relativePath,
                            canDelete = true,
                            onOpen = { onOpenFile(ProjectFileArea.DATA, entry.relativePath) },
                            onSetEntry = null,
                            onCopySnippet = {
                                val snippet = "await droidx.fs.readText(\"${entry.relativePath}\")"
                                clipboard.setText(AnnotatedString(snippet))
                                onFeedback("Copied $snippet")
                            },
                            onDuplicate = { onDuplicateFileClick(ProjectFileArea.DATA, entry.relativePath) },
                            onRename = { onRenameFileClick(ProjectFileArea.DATA, entry.relativePath) },
                            onExport = { onExportFileClick(ProjectFileArea.DATA, entry.relativePath) },
                            onDelete = { onDeleteFileClick(ProjectFileArea.DATA, entry.relativePath) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectFileCard(
    entry: ProjectFileEntry,
    isEntryPoint: Boolean,
    isCurrentlyOpen: Boolean,
    canDelete: Boolean,
    onOpen: () -> Unit,
    onSetEntry: (() -> Unit)?,
    onCopySnippet: () -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val badgeLabel = when {
        entry.relativePath.endsWith(".js", ignoreCase = true) ||
            entry.relativePath.endsWith(".mjs", ignoreCase = true) ||
            entry.relativePath.endsWith(".cjs", ignoreCase = true) -> "JS"
        entry.relativePath.endsWith(".json", ignoreCase = true) -> "JSON"
        entry.isTextEditable -> "TXT"
        else -> "BIN"
    }
    val badgeColor = when (badgeLabel) {
        "JS" -> MaterialTheme.colorScheme.primaryContainer
        "JSON" -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeContentColor = when (badgeLabel) {
        "JS" -> MaterialTheme.colorScheme.onPrimaryContainer
        "JSON" -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val leafName = entry.relativePath.substringAfterLast('/')
    val parentFolder = if ('/' in entry.relativePath) entry.relativePath.substringBeforeLast('/') + "/" else null

    Surface(
        onClick = onOpen,
        tonalElevation = if (isCurrentlyOpen) 4.dp else 1.dp,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = badgeColor,
                contentColor = badgeContentColor,
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = leafName,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isCurrentlyOpen || isEntryPoint) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isEntryPoint) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                text = "ENTRY",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Text(
                    text = buildString {
                        if (parentFolder != null) {
                            append(parentFolder)
                            append(" \u2022 ")
                        }
                        append(formatSize(entry.sizeBytes))
                        if (isCurrentlyOpen) append(" \u2022 Open")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box {
                TextButton(
                    onClick = { menuExpanded = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("\u22EE", style = MaterialTheme.typography.titleMedium)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(if (entry.isTextEditable) "Open in Editor" else "View Info") },
                        onClick = { menuExpanded = false; onOpen() },
                    )
                    if (onSetEntry != null && !isEntryPoint) {
                        DropdownMenuItem(
                            text = { Text("Set as Entry Point") },
                            onClick = { menuExpanded = false; onSetEntry() },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (entry.area == ProjectFileArea.SRC) "Copy require(...)" else "Copy fs.readText(...)"
                            )
                        },
                        onClick = { menuExpanded = false; onCopySnippet() },
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate") },
                        onClick = { menuExpanded = false; onDuplicate() },
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = { menuExpanded = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Export File") },
                        onClick = { menuExpanded = false; onExport() },
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Delete",
                                color = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        enabled = canDelete,
                        onClick = { menuExpanded = false; onDelete() },
                    )
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
