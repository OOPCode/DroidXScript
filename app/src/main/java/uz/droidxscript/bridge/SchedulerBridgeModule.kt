package uz.droidxscript.bridge

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.background.ScheduledJobKind
import uz.droidxscript.background.ScheduledJobRecord
import uz.droidxscript.background.ScheduledJobStore
import uz.droidxscript.background.ScriptJobService
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.runtime.ProjectRuntimeManager
import java.util.UUID

interface SchedulerGateway {
    suspend fun scheduleOnce(
        projectId: String,
        jobId: String,
        delaySeconds: Long,
        requiresNetwork: Boolean,
        requiresCharging: Boolean,
    ): ScheduledJobRecord

    suspend fun schedulePeriodic(
        projectId: String,
        jobId: String,
        intervalMinutes: Long,
        requiresNetwork: Boolean,
        requiresCharging: Boolean,
    ): ScheduledJobRecord

    suspend fun listJobs(projectId: String? = null): List<ScheduledJobRecord>
    suspend fun cancelJob(projectId: String, jobId: String): Boolean
    suspend fun cancelAllForProject(projectId: String): Int
}

/**
 * Native Android [JobScheduler]-backed implementation of [SchedulerGateway] persisting job metadata
 * in [ScheduledJobStore] and running scripts headlessly via [ScriptJobService].
 */
class JobSchedulerGateway(
    context: Context,
    private val projectRepository: ProjectRepository,
    private val scheduledJobStore: ScheduledJobStore,
) : SchedulerGateway {

    private val appContext = context.applicationContext
    private val jobScheduler: JobScheduler by lazy {
        appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
    }

    override suspend fun scheduleOnce(
        projectId: String,
        jobId: String,
        delaySeconds: Long,
        requiresNetwork: Boolean,
        requiresCharging: Boolean,
    ): ScheduledJobRecord = withContext(Dispatchers.IO) {
        val project = projectRepository.getProject(projectId)
        enforceJobQuota(projectId, jobId)
        val sysJobId = scheduledJobStore.allocateSchedulerJobId(projectId, jobId)
        val workName = uniqueWorkName(projectId, jobId)

        val record = ScheduledJobRecord(
            jobId = jobId,
            projectId = projectId,
            projectName = project.name,
            kind = ScheduledJobKind.ONCE,
            delaySeconds = delaySeconds,
            requiresNetwork = requiresNetwork,
            requiresCharging = requiresCharging,
            workName = workName,
            createdAtMs = System.currentTimeMillis(),
            schedulerJobId = sysJobId,
            lastRunState = "ENQUEUED",
            liveState = "ENQUEUED",
        )
        scheduledJobStore.put(record)

        val extras = PersistableBundle().apply {
            putString(ScriptJobService.KEY_PROJECT_ID, projectId)
            putString(ScriptJobService.KEY_JOB_ID, jobId)
        }
        val builder = JobInfo.Builder(sysJobId, ComponentName(appContext, ScriptJobService::class.java))
            .setMinimumLatency(delaySeconds * 1000L)
            .setPersisted(true)
            .setRequiredNetworkType(
                if (requiresNetwork) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE
            )
            .setRequiresCharging(requiresCharging)
            .setExtras(extras)

        if (delaySeconds == 0L && !requiresNetwork && !requiresCharging) {
            builder.setOverrideDeadline(1_000L)
        }

        val code = jobScheduler.schedule(builder.build())
        if (code != JobScheduler.RESULT_SUCCESS) {
            scheduledJobStore.remove(projectId, jobId)
            throw BridgeException(BridgeErrorCode.INTERNAL_ERROR, "Android JobScheduler rejected job")
        }
        record
    }

    override suspend fun schedulePeriodic(
        projectId: String,
        jobId: String,
        intervalMinutes: Long,
        requiresNetwork: Boolean,
        requiresCharging: Boolean,
    ): ScheduledJobRecord = withContext(Dispatchers.IO) {
        val project = projectRepository.getProject(projectId)
        enforceJobQuota(projectId, jobId)
        val sysJobId = scheduledJobStore.allocateSchedulerJobId(projectId, jobId)
        val workName = uniqueWorkName(projectId, jobId)

        val record = ScheduledJobRecord(
            jobId = jobId,
            projectId = projectId,
            projectName = project.name,
            kind = ScheduledJobKind.PERIODIC,
            intervalMinutes = intervalMinutes,
            requiresNetwork = requiresNetwork,
            requiresCharging = requiresCharging,
            workName = workName,
            createdAtMs = System.currentTimeMillis(),
            schedulerJobId = sysJobId,
            lastRunState = "ENQUEUED",
            liveState = "ENQUEUED",
        )
        scheduledJobStore.put(record)

        val extras = PersistableBundle().apply {
            putString(ScriptJobService.KEY_PROJECT_ID, projectId)
            putString(ScriptJobService.KEY_JOB_ID, jobId)
        }
        val builder = JobInfo.Builder(sysJobId, ComponentName(appContext, ScriptJobService::class.java))
            .setPeriodic(intervalMinutes * 60_000L)
            .setPersisted(true)
            .setRequiredNetworkType(
                if (requiresNetwork) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE
            )
            .setRequiresCharging(requiresCharging)
            .setExtras(extras)

        val code = jobScheduler.schedule(builder.build())
        if (code != JobScheduler.RESULT_SUCCESS) {
            scheduledJobStore.remove(projectId, jobId)
            throw BridgeException(BridgeErrorCode.INTERNAL_ERROR, "Android JobScheduler rejected periodic job")
        }
        record
    }

    override suspend fun listJobs(projectId: String?): List<ScheduledJobRecord> = withContext(Dispatchers.IO) {
        val stored = if (projectId == null) {
            scheduledJobStore.listAll()
        } else {
            scheduledJobStore.listForProject(projectId)
        }
        stored.map { rec ->
            val liveState = when {
                rec.schedulerJobId > 0 && rec.schedulerJobId in ScriptJobService.runningJobIds -> "RUNNING"
                rec.schedulerJobId > 0 && runCatching { jobScheduler.getPendingJob(rec.schedulerJobId) != null }.getOrDefault(false) -> "ENQUEUED"
                else -> rec.lastRunState
            }
            rec.copy(liveState = liveState)
        }
    }

    override suspend fun cancelJob(projectId: String, jobId: String): Boolean = withContext(Dispatchers.IO) {
        val removed = scheduledJobStore.remove(projectId, jobId)
        if (removed != null && removed.schedulerJobId > 0) {
            runCatching { jobScheduler.cancel(removed.schedulerJobId) }
        }
        removed != null
    }

    override suspend fun cancelAllForProject(projectId: String): Int = withContext(Dispatchers.IO) {
        val removed = scheduledJobStore.removeAllForProject(projectId)
        for (item in removed) {
            if (item.schedulerJobId > 0) {
                runCatching { jobScheduler.cancel(item.schedulerJobId) }
            }
        }
        removed.size
    }

    private fun enforceJobQuota(projectId: String, jobId: String) {
        val existing = scheduledJobStore.listForProject(projectId)
        if (existing.none { it.jobId == jobId } && existing.size >= MAX_JOBS_PER_PROJECT) {
            throw BridgeException(
                BridgeErrorCode.QUOTA_EXCEEDED,
                "Scheduled job limit ($MAX_JOBS_PER_PROJECT) exceeded for project '$projectId'",
            )
        }
    }

    companion object {
        const val MAX_JOBS_PER_PROJECT = 16

        fun uniqueWorkName(projectId: String, jobId: String): String = "droidx_job_${projectId}_$jobId"
    }
}

/**
 * Exposes Android [JobScheduler]-backed deferred and periodic script scheduling via `droidx.scheduler.*`.
 */
class SchedulerBridgeModule(
    private val gateway: SchedulerGateway,
) : BridgeModule {

    override val namespace: String = "scheduler"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "scheduler.scheduleOnce" to ::handleScheduleOnce,
        "scheduler.schedulePeriodic" to ::handleSchedulePeriodic,
        "scheduler.list" to ::handleList,
        "scheduler.cancel" to ::handleCancel,
        "scheduler.cancelAll" to ::handleCancelAll,
    )

    private suspend fun handleScheduleOnce(context: BridgeContext, args: JSONObject): JSONObject {
        val targetProjectId = resolveTargetProjectId(context, args)
        val jobId = resolveJobId(args.opt("jobId"), allowAuto = true)
        val rawDelay = args.opt("delaySeconds")
        val delaySeconds = when (rawDelay) {
            null, JSONObject.NULL -> 0L
            is Number -> rawDelay.toLong()
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGS, "delaySeconds must be a number")
        }
        if (delaySeconds < 0L || delaySeconds > MAX_ONCE_DELAY_SECONDS) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "delaySeconds must be between 0 and $MAX_ONCE_DELAY_SECONDS",
            )
        }
        val requiresNetwork = args.optBoolean("requiresNetwork", false)
        val requiresCharging = args.optBoolean("requiresCharging", false)
        val rec = gateway.scheduleOnce(
            projectId = targetProjectId,
            jobId = jobId,
            delaySeconds = delaySeconds,
            requiresNetwork = requiresNetwork,
            requiresCharging = requiresCharging,
        )
        return recordToJson(rec)
    }

    private suspend fun handleSchedulePeriodic(context: BridgeContext, args: JSONObject): JSONObject {
        val targetProjectId = resolveTargetProjectId(context, args)
        val jobId = resolveJobId(args.opt("jobId"), allowAuto = true)
        val rawInterval = args.opt("intervalMinutes") as? Number
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "intervalMinutes is required (minimum $MIN_PERIODIC_MINUTES)")
        val intervalMinutes = rawInterval.toLong()
        if (intervalMinutes < MIN_PERIODIC_MINUTES || intervalMinutes > MAX_PERIODIC_MINUTES) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "intervalMinutes must be between $MIN_PERIODIC_MINUTES and $MAX_PERIODIC_MINUTES (Android JobScheduler minimum is 15 min)",
            )
        }
        val requiresNetwork = args.optBoolean("requiresNetwork", false)
        val requiresCharging = args.optBoolean("requiresCharging", false)
        val rec = gateway.schedulePeriodic(
            projectId = targetProjectId,
            jobId = jobId,
            intervalMinutes = intervalMinutes,
            requiresNetwork = requiresNetwork,
            requiresCharging = requiresCharging,
        )
        return recordToJson(rec)
    }

    private suspend fun handleList(context: BridgeContext, args: JSONObject): JSONObject {
        val targetProjectId = resolveTargetProjectId(context, args)
        val jobs = gateway.listJobs(targetProjectId)
        val arr = JSONArray()
        for (job in jobs) {
            arr.put(recordToJson(job))
        }
        return JSONObject().put("jobs", arr)
    }

    private suspend fun handleCancel(context: BridgeContext, args: JSONObject): JSONObject {
        val targetProjectId = resolveTargetProjectId(context, args)
        val jobId = resolveJobId(args.opt("jobId"), allowAuto = false)
        val cancelled = gateway.cancelJob(targetProjectId, jobId)
        return JSONObject().put("cancelled", cancelled)
    }

    private suspend fun handleCancelAll(context: BridgeContext, args: JSONObject): JSONObject {
        val targetProjectId = resolveTargetProjectId(context, args)
        val count = gateway.cancelAllForProject(targetProjectId)
        return JSONObject().put("cancelledCount", count)
    }

    private fun resolveTargetProjectId(context: BridgeContext, args: JSONObject): String {
        val requested = (args.opt("projectId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        if (context.scriptId == ProjectRuntimeManager.REPL_OWNER_ID) {
            return requested ?: ProjectRepository.DEFAULT_PROJECT_ID
        }
        if (requested != null && requested != context.scriptId) {
            throw BridgeException(
                BridgeErrorCode.ACCESS_DENIED,
                "Project scripts cannot schedule or manage jobs for another project",
            )
        }
        return context.scriptId
    }

    private fun resolveJobId(raw: Any?, allowAuto: Boolean): String {
        if (raw == null || raw === JSONObject.NULL) {
            if (allowAuto) return "job-${UUID.randomUUID().toString().take(8)}"
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "jobId is required")
        }
        if (raw !is String) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "jobId must be a string")
        }
        val clean = raw.trim()
        if (!SAFE_JOB_ID_REGEX.matches(clean)) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "jobId must be 1..64 alphanumeric, '.', '_', or '-' characters",
            )
        }
        return clean
    }

    private fun recordToJson(rec: ScheduledJobRecord): JSONObject = rec.toJson().put("state", rec.liveState)

    companion object {
        const val MIN_PERIODIC_MINUTES = 15L
        const val MAX_PERIODIC_MINUTES = 43_200L // 30 days
        const val MAX_ONCE_DELAY_SECONDS = 30L * 86_400L
        private val SAFE_JOB_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")
    }
}
