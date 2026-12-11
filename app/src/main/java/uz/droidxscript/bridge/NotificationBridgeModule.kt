package uz.droidxscript.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import uz.droidxscript.MainActivity
import uz.droidxscript.R
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

interface NotificationGateway {
    fun hasPermission(): Boolean
    fun areNotificationsEnabled(): Boolean
    fun show(
        scriptId: String,
        logicalId: String,
        title: String,
        body: String,
        priority: String,
        ongoing: Boolean,
        silent: Boolean,
    ): String

    fun cancel(scriptId: String, logicalId: String): Boolean
    fun cancelAll(scriptId: String): Int
}

class AndroidNotificationGateway(
    context: Context,
) : NotificationGateway {

    private val appContext = context.applicationContext
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val compatManager = NotificationManagerCompat.from(appContext)
    private val nextId = AtomicInteger(SCRIPT_NOTIFICATION_ID_START)
    private val idsByOwner = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    init {
        ensureChannels()
    }

    override fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun areNotificationsEnabled(): Boolean {
        return hasPermission() && compatManager.areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission")
    override fun show(
        scriptId: String,
        logicalId: String,
        title: String,
        body: String,
        priority: String,
        ongoing: Boolean,
        silent: Boolean,
    ): String {
        if (!hasPermission()) {
            throw BridgeException(
                BridgeErrorCode.PERMISSION_DENIED,
                "POST_NOTIFICATIONS permission is required to post notifications",
            )
        }
        if (!compatManager.areNotificationsEnabled()) {
            throw BridgeException(
                BridgeErrorCode.PERMISSION_DENIED,
                "App notifications are disabled in Android system settings",
            )
        }
        ensureChannels()

        val ownerMap = idsByOwner.computeIfAbsent(scriptId) { ConcurrentHashMap() }
        val androidId = ownerMap.computeIfAbsent(logicalId) { nextId.getAndIncrement() }

        val channelId = when {
            silent -> CHANNEL_SILENT
            priority.equals("high", ignoreCase = true) -> CHANNEL_HIGH
            else -> CHANNEL_DEFAULT
        }
        val compatPriority = when {
            silent -> NotificationCompat.PRIORITY_LOW
            priority.equals("high", ignoreCase = true) -> NotificationCompat.PRIORITY_HIGH
            else -> NotificationCompat.PRIORITY_DEFAULT
        }

        val tapIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tapPendingIntent = PendingIntent.getActivity(
            appContext,
            androidId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_droidx_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(compatPriority)
            .setOngoing(ongoing)
            .setSilent(silent)
            .setAutoCancel(!ongoing)
            .setContentIntent(tapPendingIntent)

        notificationManager.notify(androidId, builder.build())
        return logicalId
    }

    override fun cancel(scriptId: String, logicalId: String): Boolean {
        val ownerMap = idsByOwner[scriptId] ?: return false
        val androidId = ownerMap.remove(logicalId) ?: return false
        notificationManager.cancel(androidId)
        return true
    }

    override fun cancelAll(scriptId: String): Int {
        val ownerMap = idsByOwner.remove(scriptId) ?: return 0
        var count = 0
        for (androidId in ownerMap.values) {
            notificationManager.cancel(androidId)
            count++
        }
        return count
    }

    private fun ensureChannels() {
        val channels = listOf(
            NotificationChannel(
                CHANNEL_DEFAULT,
                "Script Notifications",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Standard notifications posted by DroidXScript projects"
            },
            NotificationChannel(
                CHANNEL_HIGH,
                "Urgent Script Alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "High-priority alerts posted by DroidXScript projects"
            },
            NotificationChannel(
                CHANNEL_SILENT,
                "Silent Script Notifications",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Low-priority silent notifications from background scripts"
                setSound(null, null)
                enableVibration(false)
            },
        )
        notificationManager.createNotificationChannels(channels)
    }

    companion object {
        const val CHANNEL_DEFAULT = "droidx_scripts"
        const val CHANNEL_HIGH = "droidx_scripts_high"
        const val CHANNEL_SILENT = "droidx_scripts_silent"
        private const val SCRIPT_NOTIFICATION_ID_START = 10_000
    }
}

/**
 * Exposes Android user notification posting and management via `droidx.notifications.*`.
 */
class NotificationBridgeModule(
    private val gateway: NotificationGateway,
) : BridgeModule {

    override val namespace: String = "notifications"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "notifications.show" to ::handleShow,
        "notifications.cancel" to ::handleCancel,
        "notifications.cancelAll" to ::handleCancelAll,
        "notifications.areEnabled" to ::handleAreEnabled,
    )

    private suspend fun handleShow(context: BridgeContext, args: JSONObject): JSONObject {
        val rawId = args.opt("id")
        val logicalId = when (rawId) {
            null, JSONObject.NULL -> "notif-${UUID.randomUUID().toString().take(8)}"
            is String -> rawId.trim().takeIf { it.isNotEmpty() && it.length <= 64 }
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "notifications.show 'id' must be a non-empty string up to 64 chars")
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGS, "notifications.show 'id' must be a string")
        }
        val title = (args.opt("title") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "DroidXScript"
        val body = (args.opt("body") as? String) ?: ""
        val priority = ((args.opt("priority") as? String)?.trim()?.lowercase() ?: "default")
        if (priority !in VALID_PRIORITIES) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "priority must be 'default', 'high', or 'low'")
        }
        val ongoing = args.optBoolean("ongoing", false)
        val silent = args.optBoolean("silent", priority == "low")

        val shownId = gateway.show(
            scriptId = context.scriptId,
            logicalId = logicalId,
            title = title.take(256),
            body = body.take(4096),
            priority = priority,
            ongoing = ongoing,
            silent = silent,
        )
        return JSONObject()
            .put("id", shownId)
            .put("shown", true)
    }

    private suspend fun handleCancel(context: BridgeContext, args: JSONObject): JSONObject {
        val id = (args.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "notifications.cancel requires a non-empty string 'id'")
        val cancelled = gateway.cancel(context.scriptId, id)
        return JSONObject().put("cancelled", cancelled)
    }

    private suspend fun handleCancelAll(context: BridgeContext, @Suppress("UNUSED_PARAMETER") args: JSONObject): JSONObject {
        val count = gateway.cancelAll(context.scriptId)
        return JSONObject().put("cancelledCount", count)
    }

    private suspend fun handleAreEnabled(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val hasPerm = gateway.hasPermission()
        val enabled = gateway.areNotificationsEnabled()
        return JSONObject()
            .put("enabled", enabled)
            .put("hasPermission", hasPerm)
    }

    companion object {
        private val VALID_PRIORITIES = setOf("default", "high", "low")
    }
}
