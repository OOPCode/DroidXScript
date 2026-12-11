package uz.droidxscript.background

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import uz.droidxscript.MainApplication
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectPolicy
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.IsolateSession
import uz.droidxscript.runtime.RuntimeStatus
import uz.droidxscript.runtime.ScriptExecutor
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Native Android [JobService] running scheduled JavaScript projects headlessly on an isolated
 * [IsolateSession] backed by the shared [uz.droidxscript.runtime.SandboxProvider], logging
 * execution into [ExecutionLogStore].
 */
class ScriptJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val runningCoroutines = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val projectId = params.extras.getString(KEY_PROJECT_ID)?.takeIf { it.isNotBlank() } ?: return false
        val jobId = params.extras.getString(KEY_JOB_ID)?.takeIf { it.isNotBlank() } ?: "job"
        val timeoutMs = params.extras.getLong(KEY_TIMEOUT_MS, DEFAULT_TIMEOUT_MS)
            .coerceIn(5_000L, MAX_TIMEOUT_MS)

        val app = applicationContext as? MainApplication ?: return false
        val sysJobId = params.jobId
        val maxConcurrent = app.appSettingsStore.settings.value.maxConcurrentBackgroundIsolates
        val activeBgCount = app.backgroundExecutionManager.state.value.activeProjects.size
        if (activeBgCount + runningJobIds.size >= maxConcurrent) {
            Log.w(TAG, "Deferring scheduled job '$jobId': concurrent isolate limit ($maxConcurrent) reached")
            jobFinished(params, true)
            return false
        }
        runningJobIds.add(sysJobId)

        val coroutineJob = serviceScope.launch {
            var session: IsolateSession? = null
            var finalState = BackgroundRunState.FAILED
            var finalSummary = "Failed"
            var finalRecordState = "FAILED"
            var needsReschedule = false
            val runId = "job-${jobId.take(24)}-${UUID.randomUUID().toString().take(8)}"
            var logStarted = false

            try {
                val projectRepository = app.projectRepository
                val logStore = app.executionLogStore

                val meta = runCatching { projectRepository.getProject(projectId) }.getOrElse { err ->
                    Log.w(TAG, "Scheduled project '$projectId' no longer exists", err)
                    app.scheduledJobStore.updateLastRunState(projectId, jobId, "FAILED")
                    return@launch
                }
                val initialPolicy = runCatching { projectRepository.loadPolicy(projectId) }
                    .getOrDefault(ProjectPolicy.defaultWithMode(app.appSettingsStore.settings.value.defaultReflectionMode))
                val entryCode = runCatching {
                    projectRepository.readFileText(projectId, ProjectFileArea.SRC, meta.entryPoint)
                }.getOrElse { err ->
                    Log.w(TAG, "Unable to read entry point for scheduled project '$projectId'", err)
                    app.scheduledJobStore.updateLastRunState(projectId, jobId, "FAILED")
                    return@launch
                }

                logStore.startRun(
                    projectId = projectId,
                    projectName = meta.name,
                    entryPoint = meta.entryPoint,
                    runId = runId,
                    trigger = ExecutionTrigger.SCHEDULED_JOB,
                )
                logStarted = true

                val jobSession = IsolateSession(
                    ownerId = projectId,
                    labelProvider = { "${meta.name} [Job:$jobId]" },
                    sandboxProvider = app.sandboxProvider,
                    bridgeDispatcher = app.backgroundExecutionManager.bridgeDispatcher,
                    scriptExecutor = ScriptExecutor(),
                    reflectionRuntime = app.reflectionRuntime,
                    timerManager = app.timerManager,
                    uiCoordinator = app.uiCoordinator,
                    policyProvider = { initialPolicy },
                    moduleSnapshotProvider = { projectRepository.loadAllSourceFiles(projectId) },
                    maxHeapBytesProvider = {
                        app.appSettingsStore.settings.value.backgroundHeapMb.toLong() * 1024L * 1024L
                    },
                    sessionPrefix = "job",
                    onConsoleLine = { level, msg ->
                        logStore.appendLine(projectId, runId, level.name, msg)
                    },
                    onSessionClosedExtra = { sid ->
                        app.lifecycleRegistry.unregisterSession(sid)
                        app.localHttpServerManager.releaseSession(sid)
                        app.eventBus.releaseSession(sid)
                        app.httpBridgeModule.releaseSession(sid)
                    },
                )
                session = jobSession

                withTimeout(timeoutMs) {
                    val snap = jobSession.initialize()
                    val sid = jobSession.currentSessionId()
                    if (snap.status != RuntimeStatus.READY || sid == null) {
                        finalState = BackgroundRunState.FAILED
                        finalSummary = snap.statusMessage
                        finalRecordState = "FAILED"
                        needsReschedule = true
                        return@withTimeout
                    }
                    app.lifecycleRegistry.registerSession(
                        sessionId = sid,
                        projectId = projectId,
                        isBackground = true,
                        trigger = ExecutionTrigger.SCHEDULED_JOB,
                        initialKeepAlive = false,
                    )

                    when (val execRes = jobSession.execute(entryCode, filename = meta.entryPoint)) {
                        is ExecutionResult.Success -> {
                            finalState = BackgroundRunState.COMPLETED
                            finalSummary = execRes.value?.take(120)?.let { "Result: $it" } ?: "Completed"
                            finalRecordState = "SUCCEEDED"
                        }
                        is ExecutionResult.Failure -> {
                            finalState = BackgroundRunState.FAILED
                            finalSummary = "${execRes.errorName}: ${execRes.message}"
                            finalRecordState = "FAILED"
                            needsReschedule = execRes.errorName == "SandboxDead"
                        }
                    }
                }
            } catch (ce: CancellationException) {
                finalState = BackgroundRunState.STOPPED
                finalSummary = "Scheduled job cancelled or timed out"
                finalRecordState = "CANCELLED"
            } catch (t: Throwable) {
                finalState = BackgroundRunState.FAILED
                finalSummary = t.message?.takeIf { it.isNotBlank() } ?: (t::class.simpleName ?: "Job error")
                finalRecordState = "FAILED"
            } finally {
                withContext(NonCancellable) {
                    runCatching { session?.close() }
                    if (logStarted) {
                        app.executionLogStore.finishRun(
                            projectId = projectId,
                            runId = runId,
                            state = finalState,
                            summary = finalSummary,
                        )
                    }
                    app.scheduledJobStore.updateLastRunState(projectId, jobId, finalRecordState)
                    runningJobIds.remove(sysJobId)
                    runningCoroutines.remove(sysJobId)
                    runCatching { jobFinished(params, needsReschedule) }
                }
            }
        }
        runningCoroutines[sysJobId] = coroutineJob
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val sysJobId = params.jobId
        runningJobIds.remove(sysJobId)
        runningCoroutines.remove(sysJobId)?.cancel()
        return false
    }

    override fun onDestroy() {
        for (id in runningCoroutines.keys.toList()) {
            runningJobIds.remove(id)
        }
        runningCoroutines.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DroidXJobService"
        const val KEY_PROJECT_ID = "projectId"
        const val KEY_JOB_ID = "jobId"
        const val KEY_TIMEOUT_MS = "timeoutMs"
        const val DEFAULT_TIMEOUT_MS = 8L * 60_000L
        const val MAX_TIMEOUT_MS = 9L * 60_000L

        val runningJobIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    }
}
