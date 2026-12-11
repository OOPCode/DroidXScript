package uz.droidxscript

import android.app.Application
import uz.droidxscript.background.ActiveBackgroundRegistry
import uz.droidxscript.background.BackgroundExecutionManager
import uz.droidxscript.background.DroidXEventBus
import uz.droidxscript.background.ExecutionLogStore
import uz.droidxscript.background.LifecycleRegistry
import uz.droidxscript.background.ScheduledJobStore
import uz.droidxscript.bridge.AndroidIntentGateway
import uz.droidxscript.bridge.AndroidNotificationGateway
import uz.droidxscript.bridge.DeviceApiHandler
import uz.droidxscript.bridge.HttpBridgeModule
import uz.droidxscript.bridge.IntentGateway
import uz.droidxscript.bridge.JobSchedulerGateway
import uz.droidxscript.bridge.NotificationGateway
import uz.droidxscript.bridge.SchedulerGateway
import uz.droidxscript.platform.ActivityProvider
import uz.droidxscript.platform.LaunchIntentStore
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.projects.ProjectArchiveManager
import uz.droidxscript.projects.ProjectEnvStore
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionPolicy
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.runtime.ProjectRuntimeManager
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.runtime.SandboxProvider
import uz.droidxscript.runtime.TimerManager
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.server.LocalHttpServerManager
import uz.droidxscript.settings.AppSettingsStore
import uz.droidxscript.storage.ScriptStorageStore
import uz.droidxscript.storage.WorkspaceFileStore

/**
 * Application entry point owning process-scoped runtime, reflection, background execution,
 * scheduling, notifications, platform delegates, workspace, and per-project storage singletons.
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

    lateinit var projectEnvStore: ProjectEnvStore
        private set

    lateinit var projectArchiveManager: ProjectArchiveManager
        private set

    lateinit var localHttpServerManager: LocalHttpServerManager
        private set

    lateinit var eventBus: DroidXEventBus
        private set

    lateinit var launchIntentStore: LaunchIntentStore
        private set

    lateinit var intentGateway: IntentGateway
        private set

    lateinit var httpBridgeModule: HttpBridgeModule
        private set

    lateinit var projectRuntimeManager: ProjectRuntimeManager
        private set

    lateinit var executionLogStore: ExecutionLogStore
        private set

    lateinit var lifecycleRegistry: LifecycleRegistry
        private set

    lateinit var notificationGateway: NotificationGateway
        private set

    lateinit var scheduledJobStore: ScheduledJobStore
        private set

    lateinit var schedulerGateway: SchedulerGateway
        private set

    lateinit var activeBackgroundRegistry: ActiveBackgroundRegistry
        private set

    lateinit var backgroundExecutionManager: BackgroundExecutionManager
        private set

    @Deprecated("Legacy flat script store retained for migration and RuntimeIntegrationTest compatibility")
    @Suppress("DEPRECATION")
    val scriptRepository: ScriptRepository by lazy { ScriptRepository(filesDir) }

    lateinit var scriptStorageStore: ScriptStorageStore
        private set

    @Deprecated("Legacy workspace file store retained for migration and RuntimeIntegrationTest compatibility")
    val workspaceFileStore: WorkspaceFileStore by lazy { WorkspaceFileStore(filesDir) }

    lateinit var timerManager: TimerManager
        private set

    lateinit var reflectionRuntime: ReflectionRuntime
        private set

    private lateinit var deviceApiHandler: DeviceApiHandler

    @Volatile
    private var legacyRuntimeInitialized = false

    @Deprecated("Legacy single-isolate facade retained for RuntimeIntegrationTest compatibility")
    @Suppress("DEPRECATION")
    val runtimeManager: RuntimeManager by lazy {
        legacyRuntimeInitialized = true
        RuntimeManager(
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
    }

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
        scriptStorageStore = ScriptStorageStore(filesDir)
        projectRepository = ProjectRepository(
            baseDir = filesDir,
            defaultReflectionModeProvider = { appSettingsStore.settings.value.defaultReflectionMode },
        )
        projectEnvStore = ProjectEnvStore(projectRepository)
        projectArchiveManager = ProjectArchiveManager(projectRepository)
        localHttpServerManager = LocalHttpServerManager()
        eventBus = DroidXEventBus()
        launchIntentStore = LaunchIntentStore()
        intentGateway = AndroidIntentGateway(applicationContext)
        httpBridgeModule = HttpBridgeModule()
        timerManager = TimerManager()

        executionLogStore = ExecutionLogStore(filesDir)
        lifecycleRegistry = LifecycleRegistry()
        notificationGateway = AndroidNotificationGateway(applicationContext)
        scheduledJobStore = ScheduledJobStore(filesDir)
        schedulerGateway = JobSchedulerGateway(
            context = applicationContext,
            projectRepository = projectRepository,
            scheduledJobStore = scheduledJobStore,
        )
        activeBackgroundRegistry = ActiveBackgroundRegistry(applicationContext)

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
        deviceApiHandler = DeviceApiHandler(applicationContext)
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
            notificationGateway = notificationGateway,
            lifecycleController = lifecycleRegistry,
            schedulerGateway = schedulerGateway,
            projectEnvStore = projectEnvStore,
            localHttpServerManager = localHttpServerManager,
            eventBus = eventBus,
            launchIntentStore = launchIntentStore,
            intentGateway = intentGateway,
            httpBridgeModule = httpBridgeModule,
        )
        backgroundExecutionManager = BackgroundExecutionManager(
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
            notificationGateway = notificationGateway,
            lifecycleRegistry = lifecycleRegistry,
            schedulerGateway = schedulerGateway,
            executionLogStore = executionLogStore,
            activeBackgroundRegistry = activeBackgroundRegistry,
            projectEnvStore = projectEnvStore,
            localHttpServerManager = localHttpServerManager,
            eventBus = eventBus,
            launchIntentStore = launchIntentStore,
            intentGateway = intentGateway,
            httpBridgeModule = httpBridgeModule,
        )
    }

    fun persistReflectionAccessMode(mode: ReflectionAccessMode) {
        appSettingsStore.setDefaultReflectionMode(mode)
    }

    override fun onTerminate() {
        if (::backgroundExecutionManager.isInitialized) {
            backgroundExecutionManager.shutdown()
        }
        if (::projectRuntimeManager.isInitialized) {
            projectRuntimeManager.shutdown()
        }
        if (::localHttpServerManager.isInitialized) {
            localHttpServerManager.shutdown()
        }
        if (::httpBridgeModule.isInitialized) {
            httpBridgeModule.shutdown()
        }
        if (legacyRuntimeInitialized) {
            @Suppress("DEPRECATION")
            runtimeManager.shutdown()
        }
        if (::sandboxProvider.isInitialized) {
            sandboxProvider.shutdown()
        }
        super.onTerminate()
    }
}
