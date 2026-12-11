package uz.droidxscript.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uz.droidxscript.reflection.ClassInspection

/**
 * In-app API Explorer documenting all `droidx.*` namespaces with runnable REPL snippets
 * plus a live on-device Android/JVM Class Inspector powered by [ReflectionRuntime].
 */
@Composable
fun ApiDocsScreen(
    inspectionResult: ClassInspection?,
    inspectionError: String?,
    isInspecting: Boolean,
    onInspectClass: (String) -> Unit,
    onRunSnippetInRepl: (String) -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    var classNameInput by remember { mutableStateOf("android.os.BatteryManager") }

    val filtered = remember(searchQuery, selectedCategory) {
        val q = searchQuery.trim()
        ApiCatalog.ENTRIES.filter { entry ->
            val catOk = selectedCategory == "All" || entry.category == selectedCategory
            val qOk = q.isEmpty() ||
                entry.namespace.contains(q, ignoreCase = true) ||
                entry.title.contains(q, ignoreCase = true) ||
                entry.summary.contains(q, ignoreCase = true) ||
                entry.signature.contains(q, ignoreCase = true)
            catOk && qOk
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "inspector_card") {
            Surface(
                tonalElevation = 2.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Live Android Class Inspector",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = classNameInput,
                            onValueChange = { classNameInput = it },
                            singleLine = true,
                            label = { Text("Class (e.g. android.os.Build)") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("docs_inspect_input"),
                        )
                        Button(
                            onClick = { onInspectClass(classNameInput) },
                            enabled = !isInspecting && classNameInput.isNotBlank(),
                            modifier = Modifier.testTag("docs_inspect_button"),
                        ) {
                            Text(if (isInspecting) "..." else "Inspect")
                        }
                    }
                    if (inspectionError != null) {
                        Text(
                            text = inspectionError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (inspectionResult != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${inspectionResult.className} (ctors=${inspectionResult.constructors.size}, methods=${inspectionResult.methods.size}, fields=${inspectionResult.fields.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            inspectionResult.constructors.take(5).forEach { c ->
                                Text(
                                    text = "new (${c.parameterTypes.joinToString(", ") { it.substringAfterLast('.') }})",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                )
                            }
                            inspectionResult.fields.take(12).forEach { f ->
                                val mod = if (f.isStatic) "static " else ""
                                Text(
                                    text = "$mod${f.name}: ${f.type.substringAfterLast('.')}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            inspectionResult.methods.take(20).forEach { m ->
                                val mod = if (m.isStatic) "static " else ""
                                val params = m.parameterTypes.joinToString(", ") { it.substringAfterLast('.') }
                                Text(
                                    text = "$mod${m.name}($params): ${m.returnType.substringAfterLast('.')}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "docs_filter_header") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    label = { Text("Search droidx.* APIs...") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("docs_search_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ApiCatalog.CATEGORIES.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) },
                        )
                    }
                }
            }
        }

        items(filtered, key = { it.namespace }) { entry ->
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "droidx.${entry.namespace} — ${entry.title}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = entry.category,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = entry.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = entry.signature,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = entry.exampleSnippet,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                copyToClipboard(context, "droidx.${entry.namespace}", entry.exampleSnippet)
                                onFeedback("Copied droidx.${entry.namespace} snippet")
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Copy", fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = { onRunSnippetInRepl(entry.exampleSnippet) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Run in REPL", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
