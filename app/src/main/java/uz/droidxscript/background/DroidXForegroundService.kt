package uz.droidxscript.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import uz.droidxscript.MainActivity
import uz.droidxscript.MainApplication
import uz.droidxscript.R

/**
 * Sticky `specialUse` foreground service hosting long-running background JavaScript isolates.
 * Calls `startForeground` immediately on every start command to satisfy Android 12+ foreground limits.
 */
class DroidXForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var stateObserverJob: Job? = null
    private var systemEventMonitor: SystemEventMonitor? = null

    @Volatile
    private var initialBootstrapCompleted = false

    @Volatile
    private var hasPromotedToForeground = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val app = application as MainApplication
        promoteToForeground(app.backgroundExecutionManager.state.value)
        app.backgroundExecutionManager.setServiceRunning(true)
        systemEventMonitor = SystemEventMonitor(applicationContext, app.eventBus).also {
            it.start()
        }

        stateObserverJob = serviceScope.launch {
            app.backgroundExecutionManager.state.collect { bgState ->
                val count = bgState.activeProjects.size
                if (count > 0 || bgState.pendingRecoveryCount > 0) {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildOngoingNotification(bgState))
                } else if (initialBootstrapCompleted && hasPromotedToForeground) {
                    stopForegroundAndSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val app = application as MainApplication
        val currentState = app.backgroundExecutionManager.state.value
        promoteToForeground(currentState)

        when (intent?.action) {
            ACTION_STOP_ALL -> {
                initialBootstrapCompleted = true
                serviceScope.launch {
                    app.backgroundExecutionManager.stopAll("notification_stop_all")
                    stopForegroundAndSelf()
                }
            }
            ACTION_RESTORE_BOOT -> {
                initialBootstrapCompleted = false
                serviceScope.launch {
                    try {
                        app.backgroundExecutionManager.startBootProjects()
                    } finally {
                        initialBootstrapCompleted = true
                        val s = app.backgroundExecutionManager.state.value
                        if (s.activeProjects.isEmpty() && s.pendingRecoveryCount == 0) {
                            stopForegroundAndSelf()
                        }
                    }
                }
            }
            null -> {
                // START_STICKY process-death restart from OS
                initialBootstrapCompleted = false
                serviceScope.launch {
                    try {
                        app.backgroundExecutionManager.restoreAfterServiceRestart()
                    } finally {
                        initialBootstrapCompleted = true
                        val s = app.backgroundExecutionManager.state.value
                        if (s.activeProjects.isEmpty() && s.pendingRecoveryCount == 0) {
                            stopForegroundAndSelf()
                        }
                    }
                }
            }
            else -> {
                initialBootstrapCompleted = true
                val s = app.backgroundExecutionManager.state.value
                if (s.activeProjects.isEmpty() && s.pendingRecoveryCount == 0) {
                    stopForegroundAndSelf()
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        val app = application as MainApplication
        systemEventMonitor?.stop()
        systemEventMonitor = null
        app.backgroundExecutionManager.setServiceRunning(false)
        stateObserverJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteToForeground(state: BackgroundRuntimeState) {
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildOngoingNotification(state),
            fgType,
        )
        hasPromotedToForeground = true
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildOngoingNotification(state: BackgroundRuntimeState): Notification {
        val count = state.activeProjects.size
        val title = when {
            count == 0 && state.pendingRecoveryCount > 0 ->
                "Recovering ${state.pendingRecoveryCount} background project(s)..."
            count == 0 -> "DroidXScript Background Engine"
            count == 1 -> "Running 1 background project"
            else -> "Running $count background projects"
        }
        val namesSummary = when {
            count == 0 && state.pendingRecoveryCount > 0 -> "Watchdog restart pending..."
            count == 0 -> "Preparing background scripts..."
            else -> state.activeProjects.joinToString(", ") { it.projectName }
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_SECTION, MainActivity.SECTION_EXTRA_BACKGROUND)
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, DroidXForegroundService::class.java).apply {
            action = ACTION_STOP_ALL
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_droidx_notification)
            .setContentTitle(title)
            .setContentText(namesSummary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(namesSummary))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "Stop All", stopPending)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "DroidXScript Background Engine",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps user-started DroidXScript projects alive in the background"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "droidx_background_engine"
        const val NOTIFICATION_ID = 1001
        const val ACTION_SYNC = "uz.droidxscript.action.BG_SYNC"
        const val ACTION_RESTORE_BOOT = "uz.droidxscript.action.BG_BOOT"
        const val ACTION_STOP_ALL = "uz.droidxscript.action.BG_STOP_ALL"

        fun sync(context: Context) {
            val app = context.applicationContext as? MainApplication ?: return
            val bg = app.backgroundExecutionManager.state.value
            if (bg.activeProjects.isEmpty() && bg.pendingRecoveryCount == 0) {
                return
            }
            val intent = Intent(context, DroidXForegroundService::class.java).apply {
                action = ACTION_SYNC
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startForBoot(context: Context) {
            val intent = Intent(context, DroidXForegroundService::class.java).apply {
                action = ACTION_RESTORE_BOOT
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
