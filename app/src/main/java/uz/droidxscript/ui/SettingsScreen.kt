package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uz.droidxscript.projects.ProjectMetadata
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.runtime.RuntimeCapabilities
import uz.droidxscript.settings.AppSettings

/**
 * Global runtime and multi-isolate settings screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    capabilities: RuntimeCapabilities,
    projects: List<ProjectMetadata> = emptyList(),
    onSetMaxBackgroundIsolates: (Int) -> Unit,
    onSetBackgroundHeapMb: (Int) -> Unit,
    onSetInteractiveHeapMb: (Int) -> Unit,
    onSetDefaultReflectionMode: (ReflectionAccessMode) -> Unit,
    onSetQuickTileProject: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Runtime & Multi-Isolate Settings",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Max Parallel Background Isolates",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Default 4 (allowed 1..8) enforced by the Background Execution Engine",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { onSetMaxBackgroundIsolates(settings.maxConcurrentBackgroundIsolates - 1) },
                            enabled = settings.maxConcurrentBackgroundIsolates > AppSettings.MIN_CONCURRENT_BACKGROUND_ISOLATES,
                            modifier = Modifier.testTag("settings_parallel_minus"),
                        ) {
                            Text("-")
                        }
                        Text(
                            text = settings.maxConcurrentBackgroundIsolates.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("settings_parallel_value"),
                        )
                        OutlinedButton(
                            onClick = { onSetMaxBackgroundIsolates(settings.maxConcurrentBackgroundIsolates + 1) },
                            enabled = settings.maxConcurrentBackgroundIsolates < AppSettings.MAX_CONCURRENT_BACKGROUND_ISOLATES,
                            modifier = Modifier.testTag("settings_parallel_plus"),
                        ) {
                            Text("+")
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Interactive Isolate Heap Limit (Projects & REPL)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf(32, 64, 128).forEach { mb ->
                            FilterChip(
                                selected = settings.interactiveHeapMb == mb,
                                onClick = { onSetInteractiveHeapMb(mb) },
                                label = { Text("$mb MiB") },
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Background Isolate Heap Limit",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf(16, 32, 48, 64).forEach { mb ->
                            FilterChip(
                                selected = settings.backgroundHeapMb == mb,
                                onClick = { onSetBackgroundHeapMb(mb) },
                                label = { Text("$mb MiB") },
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Default Reflection Mode for New Projects & REPL",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ReflectionAccessMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.defaultReflectionMode == mode,
                                onClick = { onSetDefaultReflectionMode(mode) },
                                label = {
                                    Text(
                                        if (mode == ReflectionAccessMode.FULL_HOST_ACCESS) "FULL_HOST_ACCESS" else "STRICT"
                                    )
                                },
                            )
                        }
                    }
                }

                if (projects.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp)

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Quick Settings Tile Target Project",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Project toggled by the Android Quick Settings notification shade tile",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            projects.forEach { project ->
                                FilterChip(
                                    selected = settings.quickTileProjectId == project.id,
                                    onClick = { onSetQuickTileProject(project.id) },
                                    label = { Text(project.name) },
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "AndroidX JavaScriptSandbox Capabilities",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )

        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CapabilityRow("JavaScriptSandbox Supported", capabilities.sandboxSupported)
                CapabilityRow("MessagePorts (JS_FEATURE_MESSAGE_PORTS)", capabilities.messagePorts)
                CapabilityRow("Promise Return (JS_FEATURE_PROMISE_RETURN)", capabilities.promiseReturn)
                CapabilityRow("Isolate Termination (JS_FEATURE_ISOLATE_TERMINATION)", capabilities.isolateTermination)
                CapabilityRow("Large Return (EVALUATE_WITHOUT_TRANSACTION_LIMIT)", capabilities.evaluateWithoutTransactionLimit)
                CapabilityRow("Per-Isolate Heap Limit (ISOLATE_MAX_HEAP_SIZE)", capabilities.isolateMaxHeapSize)
            }
        }
    }
}

@Composable
private fun CapabilityRow(label: String, supported: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (supported) "YES" else "NO",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (supported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}
