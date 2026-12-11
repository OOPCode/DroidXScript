package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uz.droidxscript.projects.BridgeCapability
import uz.droidxscript.projects.EnvEntry
import uz.droidxscript.projects.ProjectPolicy
import uz.droidxscript.projects.StrictAllowlistCategory
import uz.droidxscript.reflection.ReflectionAccessMode

/**
 * Per-project security policy editor: toggles Reflection mode (`FULL_HOST_ACCESS` vs `STRICT`),
 * individual `droidx.*` bridge capabilities, and the custom `STRICT` allowlist.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectPolicyTab(
    projectName: String,
    policy: ProjectPolicy,
    keepAlive: Boolean,
    autoStartOnBoot: Boolean,
    wakeLock: Boolean,
    restartOnCrash: Boolean = false,
    envEntries: List<EnvEntry> = emptyList(),
    onSetKeepAlive: (Boolean) -> Unit,
    onSetAutoStartOnBoot: (Boolean) -> Unit,
    onSetWakeLock: (Boolean) -> Unit,
    onSetRestartOnCrash: (Boolean) -> Unit = {},
    onSetEnvVariable: (key: String, value: String, isSecret: Boolean) -> Unit = { _, _, _ -> },
    onRemoveEnvVariable: (key: String) -> Unit = {},
    onToggleReflectionMode: () -> Unit,
    onSetCapabilityEnabled: (BridgeCapability, Boolean) -> Unit,
    onAddAllowlistItem: (StrictAllowlistCategory, String) -> Unit,
    onRemoveAllowlistItem: (StrictAllowlistCategory, String) -> Unit,
    onResetAllowlistDefaults: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedCategory by remember { mutableStateOf(StrictAllowlistCategory.PACKAGES) }
    var newEntryText by remember { mutableStateOf("") }
    var envKeyInput by remember { mutableStateOf("") }
    var envValueInput by remember { mutableStateOf("") }
    var revealedEnvKeys by remember { mutableStateOf(setOf<String>()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            tonalElevation = 2.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                val modeButtonText = if (policy.reflectionMode == ReflectionAccessMode.FULL_HOST_ACCESS) {
                    "Switch to STRICT"
                } else {
                    "Switch to FULL"
                }
                val modeSummary = if (policy.reflectionMode == ReflectionAccessMode.FULL_HOST_ACCESS) {
                    "FULL_HOST_ACCESS: Broad Android/JVM API access within OS permissions"
                } else {
                    "STRICT: Only custom allowlisted packages, classes, services, and listeners"
                }
                if (maxWidth < 420.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "$projectName \u2014 Reflection Mode",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = modeSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onToggleReflectionMode,
                            modifier = Modifier.testTag("policy_mode_toggle"),
                        ) {
                            Text(modeButtonText)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "$projectName \u2014 Reflection Mode",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = modeSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onToggleReflectionMode,
                            modifier = Modifier.testTag("policy_mode_toggle"),
                        ) {
                            Text(modeButtonText)
                        }
                    }
                }
            }
        }

        Text(
            text = "Background Execution Options",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )

        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                PolicyOptionSwitchRow(
                    title = "Keep Alive in Background",
                    subtitle = "Stay running inside ForegroundService until explicitly stopped or lifecycle.keepAlive(false)",
                    checked = keepAlive,
                    onCheckedChange = onSetKeepAlive,
                    testTag = "policy_keep_alive_switch",
                )
                HorizontalDivider(thickness = 0.5.dp)
                PolicyOptionSwitchRow(
                    title = "Auto-Start on Device Boot",
                    subtitle = "Restart this project in the Background Engine on BOOT_COMPLETED",
                    checked = autoStartOnBoot,
                    onCheckedChange = onSetAutoStartOnBoot,
                    testTag = "policy_autostart_switch",
                )
                HorizontalDivider(thickness = 0.5.dp)
                PolicyOptionSwitchRow(
                    title = "Acquire Partial Wake Lock",
                    subtitle = "Keep CPU awake while this project is running in the background",
                    checked = wakeLock,
                    onCheckedChange = onSetWakeLock,
                    testTag = "policy_wakelock_switch",
                )
                HorizontalDivider(thickness = 0.5.dp)
                PolicyOptionSwitchRow(
                    title = "Auto-Restart on Crash (Watchdog)",
                    subtitle = "Automatically recover Keep-Alive projects with backoff (5s -> 15s -> 60s, max 3)",
                    checked = restartOnCrash,
                    onCheckedChange = onSetRestartOnCrash,
                    testTag = "policy_restart_crash_switch",
                )
            }
        }

        Text(
            text = "Environment Variables & Secrets (droidx.env.*)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = envKeyInput,
                onValueChange = { envKeyInput = it },
                singleLine = true,
                label = { Text("KEY") },
                placeholder = { Text("API_TOKEN") },
                modifier = Modifier
                    .weight(0.9f)
                    .testTag("policy_env_key_input"),
            )
            OutlinedTextField(
                value = envValueInput,
                onValueChange = { envValueInput = it },
                singleLine = true,
                label = { Text("Value") },
                modifier = Modifier
                    .weight(1.1f)
                    .testTag("policy_env_value_input"),
            )
            Button(
                onClick = {
                    val cleanKey = envKeyInput.trim()
                    if (cleanKey.isNotEmpty()) {
                        onSetEnvVariable(cleanKey, envValueInput, true)
                        envKeyInput = ""
                        envValueInput = ""
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.testTag("policy_env_add_button"),
            ) {
                Text("Save")
            }
        }

        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (envEntries.isEmpty()) {
                    Text(
                        text = "No env variables yet. Secrets are excluded from .droidx.zip exports by default.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(6.dp),
                    )
                } else {
                    envEntries.forEach { entry ->
                        val isRevealed = entry.key in revealedEnvKeys
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.key,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (isRevealed) entry.value else "\u2022".repeat(8),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row {
                                TextButton(
                                    onClick = {
                                        revealedEnvKeys = if (isRevealed) {
                                            revealedEnvKeys - entry.key
                                        } else {
                                            revealedEnvKeys + entry.key
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(if (isRevealed) "Hide" else "Show")
                                }
                                TextButton(
                                    onClick = { onRemoveEnvVariable(entry.key) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text("Remove")
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        }

        Text(
            text = "Project Bridge Capabilities",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )

        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                BridgeCapability.entries.forEachIndexed { index, cap ->
                    val enabled = cap in policy.enabledCapabilities
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cap.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "droidx.${cap.namespace}.* — ${cap.description}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { checked -> onSetCapabilityEnabled(cap, checked) },
                        )
                    }
                    if (index < BridgeCapability.entries.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Custom STRICT Allowlist",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onResetAllowlistDefaults) {
                Text("Reset Defaults")
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StrictAllowlistCategory.entries.forEach { category ->
                FilterChip(
                    selected = selectedCategory == category,
                    onClick = { selectedCategory = category },
                    label = { Text(category.label) },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = newEntryText,
                onValueChange = { newEntryText = it },
                singleLine = true,
                label = { Text("Add ${selectedCategory.label}") },
                placeholder = { Text(selectedCategory.placeholder) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("policy_allowlist_input"),
            )
            Button(
                onClick = {
                    val trimmed = newEntryText.trim()
                    if (trimmed.isNotEmpty()) {
                        onAddAllowlistItem(selectedCategory, trimmed)
                        newEntryText = ""
                    }
                },
                modifier = Modifier.testTag("policy_allowlist_add"),
            ) {
                Text("Add")
            }
        }

        val currentItems = policy.strictAllowlist.itemsFor(selectedCategory)
        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (currentItems.isEmpty()) {
                    Text(
                        text = "No entries in ${selectedCategory.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp),
                    )
                } else {
                    currentItems.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = entry,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { onRemoveAllowlistItem(selectedCategory, entry) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text("Remove")
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PolicyOptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
