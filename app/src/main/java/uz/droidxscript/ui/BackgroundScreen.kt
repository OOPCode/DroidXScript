package uz.droidxscript.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uz.droidxscript.background.ActiveBackgroundProject
import uz.droidxscript.background.BackgroundRunState
import uz.droidxscript.background.BackgroundRuntimeState
import uz.droidxscript.background.ExecutionRunSummary
import uz.droidxscript.background.ScheduledJobKind
import uz.droidxscript.background.ScheduledJobRecord
import uz.droidxscript.projects.ProjectMetadata
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.IsolateDiagnostics
import uz.droidxscript.server.ActiveServerInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Control center for running background projects, scheduled JobScheduler jobs,
 * and persistent per-project execution logs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackgroundScreen(
    backgroundState: BackgroundRuntimeState,
    projects: List<ProjectMetadata>,
    activeProjectId: String,
    scheduledJobs: List<ScheduledJobRecord>,
    recentRunLogs: List<ExecutionRunSummary>,
    selectedLogText: Pair<ExecutionRunSummary, String>?,
    activeServers: List<ActiveServerInfo> = emptyList(),
    liveBgProjectName: String? = null,
    liveBgConsole: List<ConsoleEntry> = emptyList(),
    liveBgDiagnostics: IsolateDiagnostics? = null,
    onStartProjectBackground: (String) -> Unit,
    onStopProjectBackground: (String) -> Unit,
    onStopAllBackground: () -> Unit,
    onStopLocalServer: (String) -> Unit = {},
    onOpenLiveBgConsole: (ActiveBackgroundProject) -> Unit = {},
    onCloseLiveBgConsole: () -> Unit = {},
    onFeedback: (String) -> Unit = {},
    onScheduleJob: (
        projectId: String,
        jobId: String,
        isPeriodic: Boolean,
        intervalMinutes: Long,
        delaySeconds: Long,
        requiresNetwork: Boolean,
        requiresCharging: Boolean,
    ) -> Unit,
    onCancelScheduledJob: (projectId: String, jobId: String) -> Unit,
    onRefreshClick: () -> Unit,
    onOpenRunLog: (ExecutionRunSummary) -> Unit,
    onCloseRunLog: () -> Unit,
    onClearProjectLogs: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showScheduleDialog by remember { mutableStateOf(false) }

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
                .testTag("bg_status_card"),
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Background Engine",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (backgroundState.serviceRunning) {
                                "ForegroundService active (specialUse + START_STICKY)"
                            } else {
                                "Engine idle — starts ForegroundService when a project runs"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        color = if (backgroundState.activeProjects.isNotEmpty()) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = "Active: ${backgroundState.activeProjects.size} / ${backgroundState.maxConcurrent}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("bg_active_count"),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = { showScheduleDialog = true },
                        modifier = Modifier.testTag("bg_schedule_button"),
                    ) {
                        Text("+ Schedule Job")
                    }
                    OutlinedButton(onClick = onRefreshClick) {
                        Text("Refresh")
                    }
                    if (backgroundState.activeProjects.isNotEmpty()) {
                        Button(
                            onClick = onStopAllBackground,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier.testTag("bg_stop_all_button"),
                        ) {
                            Text("Stop All")
                        }
                    }
                }
            }
        }

        // Active Background Projects
        Text(
            text = "Active Background Isolates (${backgroundState.activeProjects.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (backgroundState.activeProjects.isEmpty()) {
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No projects are currently running in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        } else {
            backgroundState.activeProjects.forEach { active ->
                ActiveBackgroundCard(
                    item = active,
                    onStopClick = { onStopProjectBackground(active.projectId) },
                    onLiveConsoleClick = { onOpenLiveBgConsole(active) },
                    onViewLogClick = {
                        onOpenRunLog(
                            ExecutionRunSummary(
                                runId = active.runId,
                                projectId = active.projectId,
                                projectName = active.projectName,
                                entryPoint = active.entryPoint,
                                trigger = active.trigger,
                                state = active.state,
                                startedAtMs = active.startedAtMs,
                                summary = active.lastMessage,
                            )
                        )
                    },
                )
            }
        }

        if (activeServers.isNotEmpty()) {
            Text(
                text = "Active Local HTTP Servers (${activeServers.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    activeServers.forEachIndexed { idx, srv ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = srv.url,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                val lanText = if (srv.lanUrls.isNotEmpty()) {
                                    " • LAN: ${srv.lanUrls.joinToString(", ")}"
                                } else ""
                                Text(
                                    text = "Requests: ${srv.requestCount} • Host: ${srv.host}$lanText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = {
                                        val copyVal = srv.lanUrls.firstOrNull() ?: srv.url
                                        copyToClipboard(context, "DroidX Server URL", copyVal)
                                        onFeedback("Copied $copyVal")
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                ) {
                                    Text("Copy")
                                }
                                TextButton(
                                    onClick = { onStopLocalServer(srv.serverId) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                ) {
                                    Text("Stop")
                                }
                            }
                        }
                        if (idx < activeServers.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                }
            }
        }

        // Quick Launch
        val runningIds = backgroundState.activeProjects.map { it.projectId }.toSet()
        val idleProjects = projects.filter { it.id !in runningIds }
        if (idleProjects.isNotEmpty()) {
            Text(
                text = "Launch Project in Background",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    idleProjects.forEachIndexed { idx, proj ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = proj.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (proj.keepAlive) MiniBadge("Keep-Alive")
                                    if (proj.autoStartOnBoot) MiniBadge("Boot")
                                    if (proj.wakeLock) MiniBadge("WakeLock")
                                }
                                Text(
                                    text = "entry: ${proj.entryPoint}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { onStartProjectBackground(proj.id) },
                                enabled = backgroundState.activeProjects.size < backgroundState.maxConcurrent,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("Start BG")
                            }
                        }
                        if (idx < idleProjects.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                }
            }
        }

        // Scheduled Jobs (JobScheduler)
        Text(
            text = "Scheduled Jobs (${scheduledJobs.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (scheduledJobs.isEmpty()) {
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No scheduled jobs. Tap '+ Schedule Job' or use droidx.scheduler.* in scripts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        } else {
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    scheduledJobs.forEachIndexed { idx, job ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "${job.projectName} • ${job.jobId}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val timing = if (job.kind == ScheduledJobKind.PERIODIC) {
                                    "Periodic every ${job.intervalMinutes} min"
                                } else {
                                    "One-time (${job.delaySeconds}s delay)"
                                }
                                val constraints = buildList {
                                    if (job.requiresNetwork) add("Network")
                                    if (job.requiresCharging) add("Charging")
                                }.joinToString(", ")
                                Text(
                                    text = buildString {
                                        append(timing)
                                        append(" • ")
                                        append(job.liveState)
                                        if (constraints.isNotEmpty()) append(" [$constraints]")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = { onCancelScheduledJob(job.projectId, job.jobId) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("Cancel")
                            }
                        }
                        if (idx < scheduledJobs.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                }
            }
        }

        // Persistent Run History & Logs
        Text(
            text = "Recent Run Logs (${recentRunLogs.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (recentRunLogs.isEmpty()) {
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No persistent background or scheduled job logs yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        } else {
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    recentRunLogs.forEachIndexed { idx, run ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenRunLog(run) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = run.projectName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    MiniBadge(run.trigger.name)
                                    MiniBadge(
                                        text = run.state.name,
                                        isError = run.state == BackgroundRunState.FAILED,
                                    )
                                }
                                Text(
                                    text = "${formatRunTime(run.startedAtMs)} • ${run.summary}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "Log ›",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (idx < recentRunLogs.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }

    if (showScheduleDialog && projects.isNotEmpty()) {
        ScheduleJobDialog(
            projects = projects,
            defaultProjectId = activeProjectId,
            onDismiss = { showScheduleDialog = false },
            onConfirm = { projectId, jobId, isPeriodic, intervalMin, delaySec, reqNet, reqCharge ->
                showScheduleDialog = false
                onScheduleJob(projectId, jobId, isPeriodic, intervalMin, delaySec, reqNet, reqCharge)
            },
        )
    }

    if (selectedLogText != null) {
        val (summary, logBody) = selectedLogText
        AlertDialog(
            onDismissRequest = onCloseRunLog,
            title = { Text("${summary.projectName} — ${summary.state.name}") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${summary.runId} • ${summary.trigger.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = logBody,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseRunLog) {
                    Text("Close")
                }
            },
            dismissButton = {
                TextButton(onClick = { onClearProjectLogs(summary.projectId) }) {
                    Text("Clear Project Logs")
                }
            },
        )
    }

    if (liveBgProjectName != null) {
        AlertDialog(
            onDismissRequest = onCloseLiveBgConsole,
            title = { Text("Live Console — $liveBgProjectName") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IsolateDiagnosticsStrip(diagnostics = liveBgDiagnostics)
                    ConsoleOutputPane(
                        entries = liveBgConsole,
                        emptyText = "Waiting for background script output...",
                        onFeedback = onFeedback,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseLiveBgConsole) {
                    Text("Close")
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveBackgroundCard(
    item: ActiveBackgroundProject,
    onStopClick: () -> Unit,
    onLiveConsoleClick: () -> Unit,
    onViewLogClick: () -> Unit,
) {
    Surface(
        tonalElevation = 2.dp,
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.projectName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${item.entryPoint} • ${item.lastMessage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = onLiveConsoleClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("Live")
                    }
                    OutlinedButton(
                        onClick = onViewLogClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("Log")
                    }
                    Button(
                        onClick = onStopClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("Stop")
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MiniBadge(item.state.name)
                if (item.keepAlive) MiniBadge("Keep-Alive")
                if (item.wakeLockActive) MiniBadge("WakeLock")
                if (item.restartCount > 0) MiniBadge("Recovery #${item.restartCount}")
                MiniBadge("Started ${formatRunTime(item.startedAtMs)}")
            }
        }
    }
}

@Composable
private fun MiniBadge(
    text: String,
    isError: Boolean = false,
) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleJobDialog(
    projects: List<ProjectMetadata>,
    defaultProjectId: String,
    onDismiss: () -> Unit,
    onConfirm: (
        projectId: String,
        jobId: String,
        isPeriodic: Boolean,
        intervalMinutes: Long,
        delaySeconds: Long,
        requiresNetwork: Boolean,
        requiresCharging: Boolean,
    ) -> Unit,
) {
    var selectedProjectId by remember { mutableStateOf(defaultProjectId) }
    var jobId by remember { mutableStateOf("job_${System.currentTimeMillis() % 10000}") }
    var isPeriodic by remember { mutableStateOf(false) }
    var numberInput by remember { mutableStateOf("10") }
    var requiresNetwork by remember { mutableStateOf(false) }
    var requiresCharging by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Schedule Background Job") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Project:", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    projects.forEach { proj ->
                        FilterChip(
                            selected = selectedProjectId == proj.id,
                            onClick = { selectedProjectId = proj.id },
                            label = { Text(proj.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isPeriodic,
                        onClick = {
                            isPeriodic = false
                            if ((numberInput.toLongOrNull() ?: 0L) == 15L) numberInput = "10"
                        },
                        label = { Text("One-Time") },
                    )
                    FilterChip(
                        selected = isPeriodic,
                        onClick = {
                            isPeriodic = true
                            if ((numberInput.toLongOrNull() ?: 0L) < 15L) numberInput = "15"
                        },
                        label = { Text("Periodic (>= 15m)") },
                    )
                }

                OutlinedTextField(
                    value = jobId,
                    onValueChange = { jobId = it },
                    singleLine = true,
                    label = { Text("Job ID") },
                )

                OutlinedTextField(
                    value = numberInput,
                    onValueChange = { numberInput = it.filter { ch -> ch.isDigit() } },
                    singleLine = true,
                    label = { Text(if (isPeriodic) "Interval (minutes, min 15)" else "Initial delay (seconds)") },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Requires Network", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = requiresNetwork, onCheckedChange = { requiresNetwork = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Requires Charging", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = requiresCharging, onCheckedChange = { requiresCharging = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val value = numberInput.toLongOrNull() ?: if (isPeriodic) 15L else 0L
                    onConfirm(
                        selectedProjectId,
                        jobId,
                        isPeriodic,
                        if (isPeriodic) value else 15L,
                        if (isPeriodic) 0L else value,
                        requiresNetwork,
                        requiresCharging,
                    )
                },
            ) {
                Text("Schedule")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun formatRunTime(timestampMs: Long): String {
    val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    return fmt.format(Date(timestampMs))
}
