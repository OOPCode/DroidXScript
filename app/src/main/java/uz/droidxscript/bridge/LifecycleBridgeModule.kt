package uz.droidxscript.bridge

import org.json.JSONObject
import uz.droidxscript.background.LifecycleController

/**
 * Exposes script runtime lifecycle awareness (`isBackground`, `keepAlive`, `onStop`)
 * via `droidx.lifecycle.*`.
 */
class LifecycleBridgeModule(
    private val controller: LifecycleController,
) : BridgeModule {

    override val namespace: String = "lifecycle"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "lifecycle.getState" to ::handleGetState,
        "lifecycle.keepAlive" to ::handleKeepAlive,
        "lifecycle.registerOnStop" to ::handleRegisterOnStop,
        "lifecycle.ackStop" to ::handleAckStop,
    )

    private suspend fun handleGetState(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val info = controller.getState(context.sessionId, context.scriptId)
        return JSONObject()
            .put("projectId", info.projectId)
            .put("isBackground", info.isBackground)
            .put("trigger", info.trigger)
            .put("keepAlive", info.keepAlive)
    }

    private suspend fun handleKeepAlive(context: BridgeContext, args: JSONObject): JSONObject {
        val rawEnabled = args.opt("enabled")
        val enabled = when (rawEnabled) {
            null, JSONObject.NULL -> true
            is Boolean -> rawEnabled
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGS, "lifecycle.keepAlive requires a boolean 'enabled'")
        }
        val res = controller.setKeepAlive(context.sessionId, context.scriptId, enabled)
        return JSONObject()
            .put("keepAlive", res.keepAlive)
            .put("isBackground", res.isBackground)
            .put("applied", res.applied)
    }

    private suspend fun handleRegisterOnStop(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        controller.markOnStopRegistered(context.sessionId)
        return JSONObject().put("registered", true)
    }

    private suspend fun handleAckStop(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        controller.ackStop(context.sessionId)
        return JSONObject().put("acked", true)
    }
}
