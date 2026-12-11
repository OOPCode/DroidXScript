package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectFileEntry
import uz.droidxscript.projects.ProjectMetadata

/**
 * Adaptive navigation drawer listing platform sections (`Projects`, `REPL`, `Background & Jobs`,
 * `Permissions`, `Settings`), independent projects, and quick-jump source files.
 */
@Composable
fun AppDrawerContent(
    activeSection: AppSection,
    activeBackgroundCount: Int,
    projects: List<ProjectMetadata>,
    activeProjectId: String,
    activeProjectSrcFiles: List<ProjectFileEntry>,
    activeFileArea: ProjectFileArea,
    activeFilePath: String,
    isBusy: Boolean,
    onSelectSection: (AppSection) -> Unit,
    onSelectProject: (String) -> Unit,
    onSelectFile: (ProjectFileArea, String) -> Unit,
    onNewFileClick: () -> Unit,
    onNewProjectClick: () -> Unit,
    onImportProjectZipClick: () -> Unit,
    onCloseDrawer: () -> Unit,
) {
    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 320.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "DroidXScript",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Android JavaScript Platform",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider()
        Spacer(modifier = Modifier.height(6.dp))

        NavigationDrawerItem(
            label = { Text("Projects") },
            selected = activeSection == AppSection.PROJECTS,
            onClick = {
                onSelectSection(AppSection.PROJECTS)
                onCloseDrawer()
            },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("drawer_nav_projects"),
        )
        NavigationDrawerItem(
            label = { Text("REPL") },
            selected = activeSection == AppSection.REPL,
            onClick = {
                onSelectSection(AppSection.REPL)
                onCloseDrawer()
            },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("drawer_nav_repl"),
        )
        NavigationDrawerItem(
            label = {
                Text(
                    if (activeBackgroundCount > 0) {
                        "Background & Jobs ($activeBackgroundCount)"
                    } else {
                        "Background & Jobs"
                    }
                )
            },
            selected = activeSection == AppSection.BACKGROUND,
            onClick = {
                onSelectSection(AppSection.BACKGROUND)
                onCloseDrawer()
            },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("drawer_nav_background"),
        )
        NavigationDrawerItem(
            label = { Text("Permissions") },
            selected = activeSection == AppSection.PERMISSIONS,
            onClick = {
                onSelectSection(AppSection.PERMISSIONS)
                onCloseDrawer()
            },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("drawer_nav_permissions"),
        )
        NavigationDrawerItem(
            label = { Text("API Docs & Inspector") },
            selected = activeSection == AppSection.DOCS,
            onClick = {
                onSelectSection(AppSection.DOCS)
                onCloseDrawer()
            },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("drawer_nav_docs"),
        )
        NavigationDrawerItem(
            label = { Text("Settings") },
            selected = activeSection == AppSection.SETTINGS,
            onClick = {
                onSelectSection(AppSection.SETTINGS)
                onCloseDrawer()
            },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("drawer_nav_settings"),
        )

        Spacer(modifier = Modifier.height(6.dp))
        HorizontalDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "PROJECTS (${projects.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        onCloseDrawer()
                        onImportProjectZipClick()
                    },
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("drawer_import_project"),
                ) {
                    Text("Import .zip")
                }
                OutlinedButton(
                    onClick = {
                        onCloseDrawer()
                        onNewProjectClick()
                    },
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("drawer_new_project"),
                ) {
                    Text("+ New")
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(projects, key = { it.id }) { project ->
                val selected = activeSection == AppSection.PROJECTS && project.id == activeProjectId
                NavigationDrawerItem(
                    label = {
                        Column {
                            Text(
                                text = project.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text(
                                text = "entry: ${project.entryPoint}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    selected = selected,
                    onClick = {
                        onSelectProject(project.id)
                        onCloseDrawer()
                    },
                )
            }

            if (activeSection == AppSection.PROJECTS && activeProjectSrcFiles.isNotEmpty()) {
                item(key = "active_files_divider") {
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ACTIVE PROJECT FILES",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                onCloseDrawer()
                                onNewFileClick()
                            },
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("+ File")
                        }
                    }
                }

                items(activeProjectSrcFiles, key = { "drawer_file_${it.relativePath}" }) { file ->
                    val isOpenFile = activeFileArea == ProjectFileArea.SRC && activeFilePath == file.relativePath
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = "src/${file.relativePath}",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        selected = isOpenFile,
                        onClick = {
                            onSelectFile(ProjectFileArea.SRC, file.relativePath)
                            onCloseDrawer()
                        },
                    )
                }
            }
        }
    }
}
