package uz.droidxscript.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Dynamically monitors system broadcasts (power, battery, screen, user unlock) and default
 * network availability while [DroidXForegroundService] is active, forwarding events onto [DroidXEventBus].
 */
class SystemEventMonitor(
    context: Context,
    private val eventBus: DroidXEventBus,
) {
    private val appContext = context.applicationContext
    private var receiver: BroadcastReceiver? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (receiver != null) return

        val br = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val topic = when (action) {
                    Intent.ACTION_POWER_CONNECTED -> "system.power.connected"
                    Intent.ACTION_POWER_DISCONNECTED -> "system.power.disconnected"
                    Intent.ACTION_BATTERY_LOW -> "system.battery.low"
                    Intent.ACTION_BATTERY_OKAY -> "system.battery.okay"
                    Intent.ACTION_SCREEN_ON -> "system.screen.on"
                    Intent.ACTION_SCREEN_OFF -> "system.screen.off"
                    Intent.ACTION_USER_PRESENT -> "system.user.present"
                    else -> return
                }
                runCatching {
                    eventBus.emit(
                        sourceProjectId = SYSTEM_SOURCE_ID,
                        topic = topic,
                        payload = JSONObject().put("action", action),
                    )
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(appContext, br, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = br
        }

        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runCatching {
                        eventBus.emit(
                            sourceProjectId = SYSTEM_SOURCE_ID,
                            topic = "system.network.available",
                            payload = JSONObject().put("networkId", network.toString()),
                        )
                    }
                }

                override fun onLost(network: Network) {
                    runCatching {
                        eventBus.emit(
                            sourceProjectId = SYSTEM_SOURCE_ID,
                            topic = "system.network.lost",
                            payload = JSONObject().put("networkId", network.toString()),
                        )
                    }
                }
            }
            runCatching {
                cm.registerDefaultNetworkCallback(cb)
                connectivityManager = cm
                networkCallback = cb
            }
        }
    }

    fun stop() {
        receiver?.let { br ->
            runCatching { appContext.unregisterReceiver(br) }
        }
        receiver = null

        val cm = connectivityManager
        val cb = networkCallback
        if (cm != null && cb != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        connectivityManager = null
        networkCallback = null
    }

    companion object {
        const val SYSTEM_SOURCE_ID = "system"
    }
}
