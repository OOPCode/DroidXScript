package uz.droidxscript.background

import org.json.JSONObject

enum class ExecutionTrigger {
    BACKGROUND_SERVICE,
    BOOT_RESTART,
    WATCHDOG_RESTART,
    SCHEDULED_JOB,
    SHORTCUT,
    QUICK_TILE,
    SHARE_INTENT,
    INTERACTIVE,
}

enum class BackgroundRunState {
    STARTING,
    RUNNING,
    KEEP_ALIVE,
    STOPPING,
    COMPLETED,
    FAILED,
    STOPPED,
}

data class ActiveBackgroundProject(
    val projectId: String,
    val projectName: String,
    val entryPoint: String,
    val runId: String,
    val trigger: ExecutionTrigger,
    val state: BackgroundRunState,
    val startedAtMs: Long,
    val keepAlive: Boolean,
    val wakeLockActive: Boolean,
    val lastMessage: String,
    val sessionId: String? = null,
    val restartCount: Int = 0,
)

data class BackgroundRuntimeState(
    val activeProjects: List<ActiveBackgroundProject> = emptyList(),
    val maxConcurrent: Int = 4,
    val serviceRunning: Boolean = false,
    val pendingRecoveryCount: Int = 0,
)

enum class ScheduledJobKind {
    ONCE,
    PERIODIC,
}

data class ScheduledJobRecord(
    val jobId: String,
    val projectId: String,
    val projectName: String,
    val kind: ScheduledJobKind,
    val delaySeconds: Long = 0L,
    val intervalMinutes: Long = 0L,
    val requiresNetwork: Boolean = false,
    val requiresCharging: Boolean = false,
    val workName: String,
    val createdAtMs: Long,
    val schedulerJobId: Int = 0,
    val lastRunState: String = "ENQUEUED",
    val liveState: String = "UNKNOWN",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("jobId", jobId)
        .put("projectId", projectId)
        .put("projectName", projectName)
        .put("kind", kind.name)
        .put("delaySeconds", delaySeconds)
        .put("intervalMinutes", intervalMinutes)
        .put("requiresNetwork", requiresNetwork)
        .put("requiresCharging", requiresCharging)
        .put("workName", workName)
        .put("createdAtMs", createdAtMs)
        .put("schedulerJobId", schedulerJobId)
        .put("lastRunState", lastRunState)

    companion object {
        fun fromJson(json: JSONObject): ScheduledJobRecord {
            val kind = runCatching {
                ScheduledJobKind.valueOf(json.optString("kind", ScheduledJobKind.ONCE.name))
            }.getOrDefault(ScheduledJobKind.ONCE)
            val lastState = json.optString("lastRunState", "ENQUEUED").ifBlank { "ENQUEUED" }
            return ScheduledJobRecord(
                jobId = json.getString("jobId"),
                projectId = json.getString("projectId"),
                projectName = json.optString("projectName", json.getString("projectId")),
                kind = kind,
                delaySeconds = json.optLong("delaySeconds", 0L),
                intervalMinutes = json.optLong("intervalMinutes", 0L),
                requiresNetwork = json.optBoolean("requiresNetwork", false),
                requiresCharging = json.optBoolean("requiresCharging", false),
                workName = json.getString("workName"),
                createdAtMs = json.optLong("createdAtMs", 0L),
                schedulerJobId = json.optInt("schedulerJobId", 0),
                lastRunState = lastState,
                liveState = lastState,
            )
        }
    }
}
