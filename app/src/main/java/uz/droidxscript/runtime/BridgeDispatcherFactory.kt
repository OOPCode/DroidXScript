package uz.droidxscript.runtime

import android.content.Context
import uz.droidxscript.background.DroidXEventBus
import uz.droidxscript.background.LifecycleController
import uz.droidxscript.bridge.AndroidIntentGateway
import uz.droidxscript.bridge.BridgeDispatcher
import uz.droidxscript.bridge.ClipboardBridgeModule
import uz.droidxscript.bridge.CryptoBridgeModule
import uz.droidxscript.bridge.DeviceApiHandler
import uz.droidxscript.bridge.DeviceBridgeModule
import uz.droidxscript.bridge.EnvBridgeModule
import uz.droidxscript.bridge.EventsBridgeModule
import uz.droidxscript.bridge.FsBridgeModule
import uz.droidxscript.bridge.HttpBridgeModule
import uz.droidxscript.bridge.IntentGateway
import uz.droidxscript.bridge.IntentsBridgeModule
import uz.droidxscript.bridge.LifecycleBridgeModule
import uz.droidxscript.bridge.ModuleBridgeModule
import uz.droidxscript.bridge.ModuleSourceProvider
import uz.droidxscript.bridge.NotificationBridgeModule
import uz.droidxscript.bridge.NotificationGateway
import uz.droidxscript.bridge.PermissionBridgeModule
import uz.droidxscript.bridge.ReflectionBridgeModule
import uz.droidxscript.bridge.SchedulerBridgeModule
import uz.droidxscript.bridge.SchedulerGateway
import uz.droidxscript.bridge.ServerBridgeModule
import uz.droidxscript.bridge.StorageBridgeModule
import uz.droidxscript.bridge.TimerBridgeModule
import uz.droidxscript.bridge.UiBridgeModule
import uz.droidxscript.platform.LaunchIntentStore
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.projects.ProjectEnvStore
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.server.LocalHttpServerManager
import uz.droidxscript.storage.ScriptStorageStore
import uz.droidxscript.storage.WorkspaceFileStore

/**
 * Centralized factory creating the full 18-module [BridgeDispatcher] shared by
 * interactive project isolates, REPL, foreground background isolates, and scheduled jobs.
 */
object BridgeDispatcherFactory {

    fun create(
        appContext: Context,
        projectRepository: ProjectRepository,
        storageStore: ScriptStorageStore,
        reflectionRuntime: ReflectionRuntime,
        timerManager: TimerManager,
        uiCoordinator: UiCoordinator,
        permissionCoordinator: PermissionCoordinator,
        deviceApiHandler: DeviceApiHandler,
        notificationGateway: NotificationGateway,
        lifecycleController: LifecycleController,
        schedulerGateway: SchedulerGateway,
        replFileStore: WorkspaceFileStore,
        replOwnerId: String = ProjectRuntimeManager.REPL_OWNER_ID,
        envStore: ProjectEnvStore = ProjectEnvStore(projectRepository),
        localHttpServerManager: LocalHttpServerManager = LocalHttpServerManager(),
        eventBus: DroidXEventBus = DroidXEventBus(),
        launchIntentStore: LaunchIntentStore = LaunchIntentStore(),
        intentGateway: IntentGateway = AndroidIntentGateway(appContext.applicationContext),
        httpBridgeModule: HttpBridgeModule = HttpBridgeModule(),
    ): BridgeDispatcher {
        val ctx = appContext.applicationContext
        return BridgeDispatcher(
            listOf(
                DeviceBridgeModule(deviceApiHandler),
                StorageBridgeModule(storageStore),
                ReflectionBridgeModule(reflectionRuntime),
                PermissionBridgeModule(permissionCoordinator),
                TimerBridgeModule(timerManager),
                httpBridgeModule,
                FsBridgeModule { bridgeCtx ->
                    if (bridgeCtx.scriptId == replOwnerId) {
                        replFileStore
                    } else {
                        projectRepository.fileStoreForProject(bridgeCtx.scriptId)
                    }
                },
                ClipboardBridgeModule(ctx),
                UiBridgeModule(uiCoordinator),
                CryptoBridgeModule(),
                NotificationBridgeModule(notificationGateway),
                LifecycleBridgeModule(lifecycleController),
                SchedulerBridgeModule(schedulerGateway),
                EnvBridgeModule(envStore, replOwnerId = replOwnerId),
                ServerBridgeModule(localHttpServerManager),
                EventsBridgeModule(eventBus),
                IntentsBridgeModule(launchIntentStore, intentGateway),
                ModuleBridgeModule(
                    sourceProvider = object : ModuleSourceProvider {
                        override suspend fun listModules(ownerId: String): List<String> {
                            if (ownerId == replOwnerId) return emptyList()
                            return projectRepository.listFiles(ownerId, ProjectFileArea.SRC)
                                .map { it.relativePath }
                        }

                        override suspend fun loadSource(ownerId: String, candidatePath: String): Pair<String, String>? {
                            if (ownerId == replOwnerId) return null
                            return projectRepository.loadSourceFileByName(ownerId, candidatePath)
                        }

                        override fun workspaceFileStore(ownerId: String): WorkspaceFileStore {
                            return if (ownerId == replOwnerId) {
                                replFileStore
                            } else {
                                projectRepository.fileStoreForProject(ownerId)
                            }
                        }
                    }
                ),
            )
        )
    }
}
