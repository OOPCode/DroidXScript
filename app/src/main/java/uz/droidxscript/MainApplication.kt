package uz.droidxscript

import android.app.Application
import uz.droidxscript.bridge.DeviceApiHandler
import uz.droidxscript.platform.ActivityProvider
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.projects.ProjectArchiveManager
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionPolicy
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.runtime.ProjectRuntimeManager
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.runtime.SandboxProvider
import uz.droidxscript.runtime.TimerManager
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.settings.AppSettingsStore
import uz.droidxscript.storage.ScriptStorageStore
import uz.droidxscript.storage.WorkspaceFileStore

/**
 * Application entry point owning process-scoped runtime, reflection, platform delegates,
 * workspace, and per-script storage singletons.
 */
class MainApplication : Application() {

    lateinit var activityProvider: ActivityProvider
        private set

    lateinit var permissionCoordinator: PermissionCoordinator
        private set

    lateinit var uiCoordinator: UiCoordinator
        private set

    lateinit var appSettingsStore: AppSettingsStore
        private set

    lateinit var sandboxProvider: SandboxProvider
        private set

    lateinit var projectRepository: ProjectRepository
        private set

    lateinit var projectArchiveManager: ProjectArchiveManager
        private set

    lateinit var projectRuntimeManager: ProjectRuntimeManager
        private set

    lateinit var scriptRepository: ScriptRepository
        private set

    lateinit var scriptStorageStore: ScriptStorageStore
        private set

    lateinit var workspaceFileStore: WorkspaceFileStore
        private set

    lateinit var timerManager: TimerManager
        private set

    lateinit var reflectionRuntime: ReflectionRuntime
        private set

    lateinit var runtimeManager: RuntimeManager
        private set

    override fun onCreate() {
        super.onCreate()
        activityProvider = ActivityProvider()
        permissionCoordinator = PermissionCoordinator(applicationContext)
        uiCoordinator = UiCoordinator(
            appContext = applicationContext,
            hasForegroundActivity = { activityProvider.currentActivity() != null },
        )
        appSettingsStore = AppSettingsStore(applicationContext)
        sandboxProvider = SandboxProvider(applicationContext)
        scriptRepository = ScriptRepository(filesDir)
        scriptStorageStore = ScriptStorageStore(filesDir)
        workspaceFileStore = WorkspaceFileStore(filesDir)
        projectRepository = ProjectRepository(
            baseDir = filesDir,
            defaultReflectionModeProvider = { appSettingsStore.settings.value.defaultReflectionMode },
        )
        projectArchiveManager = ProjectArchiveManager(projectRepository)
        timerManager = TimerManager()

        val initialMode = appSettingsStore.settings.value.defaultReflectionMode
        val initialPolicy = when (initialMode) {
            ReflectionAccessMode.STRICT -> ReflectionPolicy.strict()
            ReflectionAccessMode.FULL_HOST_ACCESS -> ReflectionPolicy.fullHostAccess()
        }
        reflectionRuntime = ReflectionRuntime(
            appContext = applicationContext,
            policy = initialPolicy,
            activityProvider = { activityProvider.currentActivity() },
        )
        val deviceApiHandler = DeviceApiHandler(applicationContext)
        runtimeManager = RuntimeManager(
            context = applicationContext,
            deviceApiHandler = deviceApiHandler,
            storageStore = scriptStorageStore,
            workspaceFileStore = workspaceFileStore,
            scriptRepository = scriptRepository,
            timerManager = timerManager,
            uiCoordinator = uiCoordinator,
            reflectionRuntime = reflectionRuntime,
            permissionCoordinator = permissionCoordinator,
            sandboxProvider = sandboxProvider,
        )
        projectRuntimeManager = ProjectRuntimeManager(
            context = applicationContext,
            sandboxProvider = sandboxProvider,
            projectRepository = projectRepository,
            storageStore = scriptStorageStore,
            appSettingsStore = appSettingsStore,
            reflectionRuntime = reflectionRuntime,
            timerManager = timerManager,
            uiCoordinator = uiCoordinator,
            permissionCoordinator = permissionCoordinator,
            deviceApiHandler = deviceApiHandler,
        )
    }

    fun persistReflectionAccessMode(mode: ReflectionAccessMode) {
        appSettingsStore.setDefaultReflectionMode(mode)
    }

    override fun onTerminate() {
        if (::projectRuntimeManager.isInitialized) {
            projectRuntimeManager.shutdown()
        }
        if (::runtimeManager.isInitialized) {
            runtimeManager.shutdown()
        }
        if (::sandboxProvider.isInitialized) {
            sandboxProvider.shutdown()
        }
        super.onTerminate()
    }
}
