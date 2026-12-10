package uz.droidxscript

import android.app.Application
import uz.droidxscript.platform.ActivityProvider
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionPolicy
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.runtime.TimerManager
import uz.droidxscript.scripts.ScriptRepository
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

    private val settingsPrefs by lazy {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    }

    override fun onCreate() {
        super.onCreate()
        activityProvider = ActivityProvider()
        permissionCoordinator = PermissionCoordinator(applicationContext)
        uiCoordinator = UiCoordinator(
            appContext = applicationContext,
            hasForegroundActivity = { activityProvider.currentActivity() != null },
        )
        scriptRepository = ScriptRepository(filesDir)
        scriptStorageStore = ScriptStorageStore(filesDir)
        workspaceFileStore = WorkspaceFileStore(filesDir)
        timerManager = TimerManager()

        val initialMode = loadPersistedReflectionAccessMode()
        val initialPolicy = when (initialMode) {
            ReflectionAccessMode.STRICT -> ReflectionPolicy.strict()
            ReflectionAccessMode.FULL_HOST_ACCESS -> ReflectionPolicy.fullHostAccess()
        }
        reflectionRuntime = ReflectionRuntime(
            appContext = applicationContext,
            policy = initialPolicy,
            activityProvider = { activityProvider.currentActivity() },
        )
        runtimeManager = RuntimeManager(
            context = applicationContext,
            storageStore = scriptStorageStore,
            workspaceFileStore = workspaceFileStore,
            scriptRepository = scriptRepository,
            timerManager = timerManager,
            uiCoordinator = uiCoordinator,
            reflectionRuntime = reflectionRuntime,
            permissionCoordinator = permissionCoordinator,
        )
    }

    fun persistReflectionAccessMode(mode: ReflectionAccessMode) {
        settingsPrefs.edit().putString(KEY_REFLECTION_ACCESS_MODE, mode.name).apply()
    }

    private fun loadPersistedReflectionAccessMode(): ReflectionAccessMode {
        val raw = settingsPrefs.getString(KEY_REFLECTION_ACCESS_MODE, null) ?: return ReflectionAccessMode.FULL_HOST_ACCESS
        return runCatching { ReflectionAccessMode.valueOf(raw) }.getOrDefault(ReflectionAccessMode.FULL_HOST_ACCESS)
    }

    override fun onTerminate() {
        if (::runtimeManager.isInitialized) {
            runtimeManager.shutdown()
        }
        super.onTerminate()
    }

    companion object {
        private const val PREFS_NAME = "droidx_settings"
        private const val KEY_REFLECTION_ACCESS_MODE = "reflection_access_mode"
    }
}
