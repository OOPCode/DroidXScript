package uz.droidxscript.reflection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper

/**
 * Concrete Kotlin adapters for common abstract Android callback classes that cannot be created
 * via `java.lang.reflect.Proxy`.
 */
object AndroidCallbackAdapters {

    fun createBroadcastReceiver(
        sessionId: String,
        asyncCallbackHandler: AsyncCallbackHandler,
        eventSink: CallbackEventSink,
        isCancelled: () -> Boolean,
        contextSanitizer: (Context?) -> Context? = { it },
    ): CallbackHandleDescriptor {
        return asyncCallbackHandler.registerCallbackInstance(
            sessionId = sessionId,
            isCancelled = isCancelled,
        ) { callbackId, activeFlag ->
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    asyncCallbackHandler.emitCallbackEvent(
                        sessionId = sessionId,
                        callbackId = callbackId,
                        activeFlag = activeFlag,
                        isCancelled = isCancelled,
                        methodName = "onReceive",
                        rawArgs = arrayOf(contextSanitizer(context), intent),
                        eventSink = eventSink,
                    )
                }
            }
        }
    }

    fun createNetworkCallback(
        sessionId: String,
        asyncCallbackHandler: AsyncCallbackHandler,
        eventSink: CallbackEventSink,
        isCancelled: () -> Boolean,
    ): CallbackHandleDescriptor {
        return asyncCallbackHandler.registerCallbackInstance(
            sessionId = sessionId,
            isCancelled = isCancelled,
        ) { callbackId, activeFlag ->
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    emit("onAvailable", arrayOf(network))
                }

                override fun onLost(network: Network) {
                    emit("onLost", arrayOf(network))
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    emit("onCapabilitiesChanged", arrayOf(network, networkCapabilities))
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    emit("onLinkPropertiesChanged", arrayOf(network, linkProperties))
                }

                override fun onUnavailable() {
                    emit("onUnavailable", emptyArray())
                }

                override fun onLosing(network: Network, maxMsToLive: Int) {
                    emit("onLosing", arrayOf(network, maxMsToLive))
                }

                override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                    emit("onBlockedStatusChanged", arrayOf(network, blocked))
                }

                private fun emit(methodName: String, rawArgs: Array<Any?>) {
                    asyncCallbackHandler.emitCallbackEvent(
                        sessionId = sessionId,
                        callbackId = callbackId,
                        activeFlag = activeFlag,
                        isCancelled = isCancelled,
                        methodName = methodName,
                        rawArgs = rawArgs,
                        eventSink = eventSink,
                    )
                }
            }
        }
    }

    fun createContentObserver(
        sessionId: String,
        asyncCallbackHandler: AsyncCallbackHandler,
        eventSink: CallbackEventSink,
        isCancelled: () -> Boolean,
    ): CallbackHandleDescriptor {
        return asyncCallbackHandler.registerCallbackInstance(
            sessionId = sessionId,
            isCancelled = isCancelled,
        ) { callbackId, activeFlag ->
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    asyncCallbackHandler.emitCallbackEvent(
                        sessionId = sessionId,
                        callbackId = callbackId,
                        activeFlag = activeFlag,
                        isCancelled = isCancelled,
                        methodName = "onChange",
                        rawArgs = arrayOf(selfChange, uri?.toString()),
                        eventSink = eventSink,
                    )
                }
            }
        }
    }
}
