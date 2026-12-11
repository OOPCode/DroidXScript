package uz.droidxscript.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uz.droidxscript.MainApplication

/**
 * Restarts projects marked `autoStartOnBoot = true` when the device boots or app package is updated.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ALLOWED_ACTIONS) return

        val app = context.applicationContext as? MainApplication ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val bootProjects = runCatching {
                    app.projectRepository.listProjects().filter { it.autoStartOnBoot }
                }.getOrDefault(emptyList())
                if (bootProjects.isNotEmpty()) {
                    val fgsResult = runCatching {
                        DroidXForegroundService.startForBoot(context.applicationContext)
                    }
                    fgsResult.onFailure { err ->
                        Log.w(TAG, "Unable to start foreground service after $action; falling back to JobScheduler", err)
                        val limit = app.appSettingsStore.settings.value.maxConcurrentBackgroundIsolates
                        for (proj in bootProjects.take(limit)) {
                            runCatching {
                                app.schedulerGateway.scheduleOnce(
                                    projectId = proj.id,
                                    jobId = "boot-${proj.id.take(24)}",
                                    delaySeconds = 0L,
                                    requiresNetwork = false,
                                    requiresCharging = false,
                                )
                            }
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "DroidXBootReceiver"
        private val ALLOWED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
