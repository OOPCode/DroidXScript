package uz.droidxscript.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uz.droidxscript.platform.PermissionCatalog
import uz.droidxscript.platform.PermissionCategory
import uz.droidxscript.platform.PermissionStatusItem
import uz.droidxscript.platform.SpecialPermissionKind

private enum class PermissionFilter(val label: String) {
    ALL("All"),
    RUNTIME("Runtime"),
    SPECIAL("Special"),
    NORMAL("Normal"),
}

/**
 * Android permission control center and Doze/Battery optimization resilience dashboard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionsScreen(
    items: List<PermissionStatusItem>,
    isIgnoringBatteryOptimizations: Boolean,
    onRequestRuntimePermission: (String) -> Unit,
    onRefreshPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf(PermissionFilter.ALL) }
    val applicable = items.filter { it.applicable }
    val grantedCount = applicable.count { it.granted }

    val filtered = when (filter) {
        PermissionFilter.ALL -> applicable
        PermissionFilter.RUNTIME -> applicable.filter { it.definition.category == PermissionCategory.RUNTIME }
        PermissionFilter.SPECIAL -> applicable.filter { it.definition.category == PermissionCategory.SPECIAL }
        PermissionFilter.NORMAL -> applicable.filter { it.definition.category == PermissionCategory.NORMAL }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            tonalElevation = 2.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("permissions_doze_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Background Survival & Battery",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (isIgnoringBatteryOptimizations) {
                                "Doze exemption granted — uninterrupted background execution allowed"
                            } else {
                                "Battery optimized — grant Doze exemption for reliable long-running scripts"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        color = if (isIgnoringBatteryOptimizations) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = if (isIgnoringBatteryOptimizations) "EXEMPT" else "OPTIMIZED",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!isIgnoringBatteryOptimizations) {
                        Button(
                            onClick = {
                                PermissionCatalog.launchSettingsSafely(
                                    context,
                                    SpecialPermissionKind.BATTERY_OPTIMIZATION,
                                )
                            },
                        ) {
                            Text("Exempt Doze")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            PermissionCatalog.launchSettingsSafely(
                                context,
                                SpecialPermissionKind.APP_DETAILS,
                            )
                        },
                    ) {
                        Text("App Settings")
                    }
                    OutlinedButton(onClick = onRefreshPermissions) {
                        Text("Refresh")
                    }
                }

                Text(
                    text = "OEM Survival Tip: Set Battery usage to Unrestricted, enable Auto-Start (Xiaomi/MIUI, Samsung, Infinix/XOS, Oppo/ColorOS, Vivo), and lock DroidXScript in Recents.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Permissions ($grantedCount / ${applicable.size} granted)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PermissionFilter.entries.forEach { f ->
                val tag = when (f) {
                    PermissionFilter.RUNTIME -> "permissions_filter_runtime"
                    PermissionFilter.SPECIAL -> "permissions_filter_special"
                    PermissionFilter.NORMAL -> "permissions_filter_normal"
                    PermissionFilter.ALL -> "permissions_filter_all"
                }
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(f.label) },
                    modifier = Modifier.testTag(tag),
                )
            }
        }

        Surface(
            tonalElevation = 1.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                filtered.forEachIndexed { idx, item ->
                    val def = item.definition
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = def.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Surface(
                                    color = if (item.granted) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.errorContainer
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = if (item.granted) "GRANTED" else "DENIED",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = def.permission,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = def.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (!item.granted) {
                            when (def.category) {
                                PermissionCategory.RUNTIME -> OutlinedButton(
                                    onClick = { onRequestRuntimePermission(def.permission) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Request", maxLines = 1, softWrap = false)
                                }
                                PermissionCategory.SPECIAL -> OutlinedButton(
                                    onClick = {
                                        val kind = def.specialKind ?: SpecialPermissionKind.APP_DETAILS
                                        PermissionCatalog.launchSettingsSafely(context, kind)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Settings", maxLines = 1, softWrap = false)
                                }
                                PermissionCategory.NORMAL -> Unit
                            }
                        }
                    }
                    if (idx < filtered.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}
