package uz.droidxscript.runtime

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.droidxscript.background.DroidXEventBus
import uz.droidxscript.background.LifecycleController
import uz.droidxscript.background.LifecycleRegistry
import uz.droidxscript.background.ScheduledJobStore
import uz.droidxscript.bridge.AndroidIntentGateway
import uz.droidxscript.bridge.AndroidNotificationGateway
import uz.droidxscript.bridge.BridgeDispatcher
import uz.droidxscript.bridge.DeviceApiHandler
import uz.droidxscript.bridge.HttpBridgeModule
import uz.droidxscript.bridge.IntentGateway
import uz.droidxscript.bridge.JobSchedulerGateway
import uz.droidxscript.bridge.NotificationGateway
import uz.droidxscript.bridge.SchedulerGateway
import uz.droidxscript.platform.LaunchIntentStore
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.projects.ProjectEnvStore
import uz.droidxscript.projects.ProjectPolicy
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.server.LocalHttpServerManager
import uz.droidxscript.settings.AppSettingsStore
import uz.droidxscript.storage.ScriptStorageStore
import uz.droidxscript.storage.WorkspaceFileStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates independent [IsolateSession] instances per project and for the dedicated interactive
 * REPL on top of one shared [SandboxProvider].
 */
class ProjectRuntimeManager(
    context: Context,
    private val sandboxProvider: SandboxProvider,
    private val projectRepository: ProjectRepository,
    private val storageStore: ScriptStorageStore,
    private val appSettingsStore: AppSettingsStore,
    private val reflectionRuntime: ReflectionRuntime,
    private val timerManager: TimerManager,
    private val uiCoordinator: UiCoordinator,
    permissionCoordinator: PermissionCoordinator,
    deviceApiHandler: DeviceApiHandler = DeviceApiHandler(context.applicationContext),
    notificationGateway: NotificationGateway = AndroidNotificationGateway(context.applicationContext),
    lifecycleController: LifecycleController = LifecycleRegistry(),
    schedulerGateway: SchedulerGateway = JobSchedulerGateway(
        context = context.applicationContext,
        projectRepository = projectRepository,
        scheduledJobStore = ScheduledJobStore(context.applicationContext.filesDir),
    ),
    private val scriptExecutor: ScriptExecutor = ScriptExecutor(),
    projectEnvStore: ProjectEnvStore = ProjectEnvStore(projectRepository),
    private val localHttpServerManager: LocalHttpServerManager = LocalHttpServerManager(),
    private val eventBus: DroidXEventBus = DroidXEventBus(),
    launchIntentStore: LaunchIntentStore = LaunchIntentStore(),
    intentGateway: IntentGateway = AndroidIntentGateway(context.applicationContext),
    private val httpBridgeModule: HttpBridgeModule = HttpBridgeModule(),
) {
    private val appContext = context.applicationContext
    private val replFileStore = WorkspaceFileStore(
        baseDir = File(appContext.filesDir, REPL_OWNER_ID),
        dirName = "data",
    )

    private val policyCache = ConcurrentHashMap<String, ProjectPolicy>()
    private val projectLabels = ConcurrentHashMap<String, String>()
    private val projectSessions = ConcurrentHashMap<String, IsolateSession>()
    private val sessionAccessOrder = LinkedHashMap<String, Long>(16, 0.75f, true)

    private val _replPolicy = MutableStateFlow(
        ProjectPolicy.defaultWithMode(appSettingsStore.settings.value.defaultReflectionMode)
    )
    val replPolicy: StateFlow<ProjectPolicy> = _replPolicy.asStateFlow()

    private val bridgeDispatcher: BridgeDispatcher = BridgeDispatcherFactory.create(
        appContext = appContext,
        projectRepository = projectRepository,
        storageStore = storageStore,
        reflectionRuntime = reflectionRuntime,
        timerManager = timerManager,
        uiCoordinator = uiCoordinator,
        permissionCoordinator = permissionCoordinator,
        deviceApiHandler = deviceApiHandler,
        notificationGateway = notificationGateway,
        lifecycleController = lifecycleController,
        schedulerGateway = schedulerGateway,
        replFileStore = replFileStore,
        replOwnerId = REPL_OWNER_ID,
        envStore = projectEnvStore,
        localHttpServerManager = localHttpServerManager,
        eventBus = eventBus,
        launchIntentStore = launchIntentStore,
        intentGateway = intentGateway,
        httpBridgeModule = httpBridgeModule,
    )

    private val sessionCleanup: (String) -> Unit = { closedSessionId ->
        localHttpServerManager.releaseSession(closedSessionId)
        eventBus.releaseSession(closedSessionId)
        httpBridgeModule.releaseSession(closedSessionId)
    }

    val replSession: IsolateSession = IsolateSession(
        ownerId = REPL_OWNER_ID,
        labelProvider = { "REPL" },
        sandboxProvider = sandboxProvider,
        bridgeDispatcher = bridgeDispatcher,
        scriptExecutor = scriptExecutor,
        reflectionRuntime = reflectionRuntime,
        timerManager = timerManager,
        uiCoordinator = uiCoordinator,
        policyProvider = { _replPolicy.value },
        moduleSnapshotProvider = { emptyMap() },
        maxHeapBytesProvider = {
            appSettingsStore.settings.value.interactiveHeapMb.toLong() * 1024L * 1024L
        },
        onSessionClosedExtra = sessionCleanup,
    )

    fun sessionForProject(projectId: String): IsolateSession {
        val session = projectSessions.computeIfAbsent(projectId) {
            IsolateSession(
                ownerId = projectId,
                labelProvider = { projectLabels[projectId] ?: projectId },
                sandboxProvider = sandboxProvider,
                bridgeDispatcher = bridgeDispatcher,
                scriptExecutor = scriptExecutor,
                reflectionRuntime = reflectionRuntime,
                timerManager = timerManager,
                uiCoordinator = uiCoordinator,
                policyProvider = {
                    policyCache[projectId] ?: ProjectPolicy.defaultWithMode(
                        appSettingsStore.settings.value.defaultReflectionMode
                    )
                },
                moduleSnapshotProvider = {
                    projectRepository.loadAllSourceFiles(projectId)
                },
                maxHeapBytesProvider = {
                    appSettingsStore.settings.value.interactiveHeapMb.toLong() * 1024L * 1024L
                },
                onSessionClosedExtra = sessionCleanup,
            )
        }
        val toEvict = synchronized(sessionAccessOrder) {
            sessionAccessOrder[projectId] = System.currentTimeMillis()
            if (projectSessions.size > MAX_IDLE_INTERACTIVE_SESSIONS) {
                sessionAccessOrder.keys.filter { it != projectId }.firstOrNull { candidateId ->
                    val candidate = projectSessions[candidateId] ?: return@firstOrNull false
                    val sid = candidate.currentSessionId()
                    val status = candidate.snapshot.value.status
                    status != RuntimeStatus.EXECUTING &&
                        (sid == null || (timerManager.activeTimerCount(sid) == 0 &&
                            localHttpServerManager.listServersForSession(sid).isEmpty()))
                }
            } else {
                null
            }
        }
        if (toEvict != null) {
            synchronized(sessionAccessOrder) {
                sessionAccessOrder.remove(toEvict)
            }
            projectSessions.remove(toEvict)?.close()
        }
        return session
    }

    suspend fun ensureProjectLoaded(
        projectId: String,
        projectName: String? = null,
    ): IsolateSession {
        if (!projectName.isNullOrBlank()) {
            projectLabels[projectId] = projectName
        }
        if (!policyCache.containsKey(projectId)) {
            policyCache[projectId] = runCatching { projectRepository.loadPolicy(projectId) }
                .getOrDefault(ProjectPolicy.defaultWithMode(appSettingsStore.settings.value.defaultReflectionMode))
        }
        return sessionForProject(projectId)
    }

    fun updateProjectLabel(projectId: String, projectName: String) {
        projectLabels[projectId] = projectName
    }

    fun applyProjectPolicy(projectId: String, policy: ProjectPolicy) {
        policyCache[projectId] = policy
        projectSessions[projectId]?.applyLivePolicy(policy)
    }

    fun setReplReflectionMode(mode: ReflectionAccessMode) {
        val next = _replPolicy.value.copy(reflectionMode = mode)
        _replPolicy.value = next
        replSession.applyLivePolicy(next)
    }

    fun closeProjectSession(projectId: String) {
        synchronized(sessionAccessOrder) {
            sessionAccessOrder.remove(projectId)
        }
        projectSessions.remove(projectId)?.close()
        policyCache.remove(projectId)
        projectLabels.remove(projectId)
    }

    fun shutdown() {
        synchronized(sessionAccessOrder) {
            sessionAccessOrder.clear()
        }
        projectSessions.values.toList().forEach { it.close() }
        projectSessions.clear()
        policyCache.clear()
        projectLabels.clear()
        replSession.close()
    }

    companion object {
        const val REPL_OWNER_ID = "repl"
        private const val MAX_IDLE_INTERACTIVE_SESSIONS = 6
    }
}
