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
                val hasBootProjects = runCatching {
                    app.projectRepository.listProjects().any { it.autoStartOnBoot }
                }.getOrDefault(false)
                if (hasBootProjects) {
                    runCatching {
                        DroidXForegroundService.startForBoot(context.applicationContext)
                    }.onFailure { err ->
                        Log.w(TAG, "Unable to start foreground service after $action", err)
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
