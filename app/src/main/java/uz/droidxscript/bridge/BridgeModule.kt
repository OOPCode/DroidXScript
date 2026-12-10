package uz.droidxscript.bridge

import org.json.JSONObject

/**
 * Per-isolate execution context supplied to bridge module handlers.
 */
data class BridgeContext(
    val scriptId: String,
    val sessionId: String = scriptId,
    val isCancelled: () -> Boolean = { false },
    val postEvent: (event: String, payload: JSONObject) -> Unit = { _, _ -> },
    val capabilityChecker: (namespace: String) -> Boolean = { true },
)

/**
 * Typed bridge failure carrying an explicit [BridgeErrorCode] for JS-facing errors.
 */
class BridgeException(
    val code: BridgeErrorCode,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

typealias BridgeMethodHandler = suspend (context: BridgeContext, args: JSONObject) -> JSONObject

/**
 * Modular host capability provider registered in the [BridgeDispatcher] allowlist.
 */
interface BridgeModule {
    val namespace: String
    fun handlers(): Map<String, BridgeMethodHandler>
}
