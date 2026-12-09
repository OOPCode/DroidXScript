package uz.droidxscript

import android.app.Application
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.ScriptStorageStore

/**
 * Application entry point owning process-scoped runtime, reflection, workspace, and per-script storage singletons.
 */
class MainApplication : Application() {

    lateinit var scriptRepository: ScriptRepository
        private set

    lateinit var scriptStorageStore: ScriptStorageStore
        private set

    lateinit var reflectionRuntime: ReflectionRuntime
        private set

    lateinit var runtimeManager: RuntimeManager
        private set

    override fun onCreate() {
        super.onCreate()
        scriptRepository = ScriptRepository(filesDir)
        scriptStorageStore = ScriptStorageStore(filesDir)
        reflectionRuntime = ReflectionRuntime(applicationContext)
        runtimeManager = RuntimeManager(
            context = applicationContext,
            storageStore = scriptStorageStore,
            reflectionRuntime = reflectionRuntime,
        )
    }

    override fun onTerminate() {
        if (::runtimeManager.isInitialized) {
            runtimeManager.shutdown()
        }
        super.onTerminate()
    }
}
