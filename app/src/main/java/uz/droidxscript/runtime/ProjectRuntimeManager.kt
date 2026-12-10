package uz.droidxscript.runtime

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.droidxscript.bridge.BridgeDispatcher
import uz.droidxscript.bridge.ClipboardBridgeModule
import uz.droidxscript.bridge.CryptoBridgeModule
import uz.droidxscript.bridge.DeviceApiHandler
import uz.droidxscript.bridge.DeviceBridgeModule
import uz.droidxscript.bridge.FsBridgeModule
import uz.droidxscript.bridge.HttpBridgeModule
import uz.droidxscript.bridge.ModuleBridgeModule
import uz.droidxscript.bridge.ModuleSourceProvider
import uz.droidxscript.bridge.PermissionBridgeModule
import uz.droidxscript.bridge.ReflectionBridgeModule
import uz.droidxscript.bridge.StorageBridgeModule
import uz.droidxscript.bridge.TimerBridgeModule
import uz.droidxscript.bridge.UiBridgeModule
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.projects.ProjectPolicy
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionRuntime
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
    private val scriptExecutor: ScriptExecutor = ScriptExecutor(),
) {
    private val appContext = context.applicationContext
    private val replFileStore = WorkspaceFileStore(
        baseDir = File(appContext.filesDir, REPL_OWNER_ID),
        dirName = "data",
    )

    private val policyCache = ConcurrentHashMap<String, ProjectPolicy>()
    private val projectLabels = ConcurrentHashMap<String, String>()
    private val projectSessions = ConcurrentHashMap<String, IsolateSession>()

    private val _replPolicy = MutableStateFlow(
        ProjectPolicy.defaultWithMode(appSettingsStore.settings.value.defaultReflectionMode)
    )
    val replPolicy: StateFlow<ProjectPolicy> = _replPolicy.asStateFlow()

    private val bridgeDispatcher = BridgeDispatcher(
        listOf(
            DeviceBridgeModule(deviceApiHandler),
            StorageBridgeModule(storageStore),
            ReflectionBridgeModule(reflectionRuntime),
            PermissionBridgeModule(permissionCoordinator),
            TimerBridgeModule(timerManager),
            HttpBridgeModule(),
            FsBridgeModule { bridgeCtx ->
                if (bridgeCtx.scriptId == REPL_OWNER_ID) {
                    replFileStore
                } else {
                    projectRepository.fileStoreForProject(bridgeCtx.scriptId)
                }
            },
            ClipboardBridgeModule(appContext),
            UiBridgeModule(uiCoordinator),
            CryptoBridgeModule(),
            ModuleBridgeModule(
                sourceProvider = object : ModuleSourceProvider {
                    override suspend fun listModules(ownerId: String): List<String> {
                        if (ownerId == REPL_OWNER_ID) return emptyList()
                        return projectRepository.listFiles(ownerId, uz.droidxscript.projects.ProjectFileArea.SRC)
                            .map { it.relativePath }
                    }

                    override suspend fun loadSource(ownerId: String, candidatePath: String): Pair<String, String>? {
                        if (ownerId == REPL_OWNER_ID) return null
                        return projectRepository.loadSourceFileByName(ownerId, candidatePath)
                    }

                    override fun workspaceFileStore(ownerId: String): WorkspaceFileStore {
                        return if (ownerId == REPL_OWNER_ID) {
                            replFileStore
                        } else {
                            projectRepository.fileStoreForProject(ownerId)
                        }
                    }
                }
            ),
        )
    )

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
    )

    fun sessionForProject(projectId: String): IsolateSession {
        return projectSessions.computeIfAbsent(projectId) {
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
            )
        }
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
        projectSessions.remove(projectId)?.close()
        policyCache.remove(projectId)
        projectLabels.remove(projectId)
    }

    fun shutdown() {
        projectSessions.values.toList().forEach { it.close() }
        projectSessions.clear()
        policyCache.clear()
        projectLabels.clear()
        replSession.close()
    }

    companion object {
        const val REPL_OWNER_ID = "repl"
    }
}
