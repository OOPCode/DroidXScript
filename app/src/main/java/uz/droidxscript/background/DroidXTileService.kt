package uz.droidxscript.background

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import uz.droidxscript.MainApplication
import uz.droidxscript.projects.ProjectRepository

/**
 * Android Quick Settings Tile that displays and toggles background execution for the
 * user-configured project (defaulting to the protected `Default` project).
 */
class DroidXTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartListening() {
        super.onStartListening()
        refreshTileAsync()
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext as? MainApplication ?: return
        tileScope.launch {
            val targetId = resolveTargetProjectId(app)
            val isRunning = app.backgroundExecutionManager.isProjectRunning(targetId)
            runCatching {
                if (isRunning) {
                    app.backgroundExecutionManager.stopProject(targetId, reason = "quick_tile", removeFromRegistry = true)
                } else {
                    app.backgroundExecutionManager.startProject(
                        projectId = targetId,
                        trigger = ExecutionTrigger.QUICK_TILE,
                        ensureForegroundService = true,
                    )
                }
            }.onFailure { err ->
                Log.w(TAG, "Quick Tile toggle failed for '$targetId'", err)
            }
            refreshTileAsync()
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun refreshTileAsync() {
        val app = applicationContext as? MainApplication ?: return
        tileScope.launch {
            val targetId = resolveTargetProjectId(app)
            val project = runCatching { app.projectRepository.getProject(targetId) }.getOrNull()
            val running = app.backgroundExecutionManager.isProjectRunning(targetId)
            val tile = qsTile ?: return@launch
            tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = (project?.name ?: "DroidXScript").take(18)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (running) "Running BG" else "Tap to Run BG"
            }
            runCatching { tile.updateTile() }
        }
    }

    private suspend fun resolveTargetProjectId(app: MainApplication): String {
        val configured = app.appSettingsStore.settings.value.quickTileProjectId
        val exists = runCatching { app.projectRepository.getProject(configured) }.isSuccess
        return if (exists) configured else ProjectRepository.DEFAULT_PROJECT_ID
    }

    companion object {
        private const val TAG = "DroidXTileService"
    }
}
