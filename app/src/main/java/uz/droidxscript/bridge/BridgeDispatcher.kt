package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException

/**
 * Explicit allowlist dispatcher for Kotlin <-> JavaScript RPC requests.
 * No reflection or unrestricted host object exposure is permitted.
 */
class BridgeDispatcher(
    modules: List<BridgeModule>,
) {
    constructor(deviceApiHandler: DeviceApiHandler) : this(
        listOf(DeviceBridgeModule(deviceApiHandler))
    )

    private val handlers: Map<String, BridgeMethodHandler>

    init {
        val registered = LinkedHashMap<String, BridgeMethodHandler>()
        for (module in modules) {
            val prefix = "${module.namespace}."
            for ((method, handler) in module.handlers()) {
                require(method.startsWith(prefix)) {
                    "Bridge method '$method' must start with module prefix '$prefix'"
                }
                require(!registered.containsKey(method)) {
                    "Duplicate bridge method registration: '$method'"
                }
                registered[method] = handler
            }
        }
        handlers = registered.toMap()
    }

    fun allowedMethods(): Set<String> = handlers.keys

    suspend fun dispatch(
        request: InboundBridgeMessage.Request,
        context: BridgeContext = BridgeContext(scriptId = "main"),
    ): String {
        if (context.isCancelled()) {
            return BridgeProtocol.buildErrorResponse(
                id = request.id,
                code = BridgeErrorCode.INTERNAL_ERROR,
                message = "Bridge session is closed",
            )
        }

        val handler = handlers[request.method]
            ?: return BridgeProtocol.buildErrorResponse(
                id = request.id,
                code = BridgeErrorCode.METHOD_NOT_FOUND,
                message = "Unknown bridge method: ${request.method}",
            )

        val ns = request.method.substringBefore('.')
        if (!context.capabilityChecker(ns)) {
            return BridgeProtocol.buildErrorResponse(
                id = request.id,
                code = BridgeErrorCode.ACCESS_DENIED,
                message = "Capability '$ns' is disabled by project policy",
            )
        }

        return try {
            val result = handler(context, request.args)
            BridgeProtocol.buildSuccessResponse(request.id, result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (be: BridgeException) {
            BridgeProtocol.buildErrorResponse(
                id = request.id,
                code = be.code,
                message = be.message,
            )
        } catch (t: Throwable) {
            val safeMessage = t.message?.takeIf { it.isNotBlank() } ?: "Host handler error"
            BridgeProtocol.buildErrorResponse(
                id = request.id,
                code = BridgeErrorCode.INTERNAL_ERROR,
                message = safeMessage,
            )
        }
    }
}
