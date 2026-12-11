package uz.droidxscript.bridge

import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.server.LocalHttpServerManager
import uz.droidxscript.server.OutboundHttpResponse
import java.util.Base64

/**
 * Bridge module exposing embedded localhost/LAN HTTP server lifecycle and request handling
 * under `droidx.server.*`.
 */
class ServerBridgeModule(
    private val serverManager: LocalHttpServerManager,
) : BridgeModule {

    override val namespace: String = "server"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "server.start" to ::handleStart,
        "server.respond" to ::handleRespond,
        "server.stop" to ::handleStop,
        "server.list" to ::handleList,
        "server.stopAll" to ::handleStopAll,
    )

    private suspend fun handleStart(context: BridgeContext, args: JSONObject): JSONObject {
        val host = (args.opt("host") as? String)?.trim()?.ifEmpty { "127.0.0.1" } ?: "127.0.0.1"
        val port = if (args.has("port") && args.get("port") != JSONObject.NULL) {
            val num = args.get("port") as? Number
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'port' must be a number")
            num.toInt()
        } else {
            0
        }

        val info = try {
            serverManager.startServer(
                sessionId = context.sessionId,
                ownerId = context.scriptId,
                host = host,
                port = port,
                onRequest = { req ->
                    if (!context.isCancelled()) {
                        context.postEvent("server_request", req.toJson())
                    }
                },
            )
        } catch (iae: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, iae.message ?: "Invalid server configuration", iae)
        } catch (ise: IllegalStateException) {
            throw BridgeException(BridgeErrorCode.QUOTA_EXCEEDED, ise.message ?: "Server limit exceeded", ise)
        } catch (se: SecurityException) {
            throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, se.message ?: "Socket permission denied", se)
        } catch (t: Throwable) {
            throw BridgeException(BridgeErrorCode.IO_ERROR, "Failed starting local HTTP server: ${t.message}", t)
        }

        return info.toJson()
    }

    private suspend fun handleRespond(context: BridgeContext, args: JSONObject): JSONObject {
        val requestId = (args.opt("requestId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'requestId' must be a non-empty string")
        val status = if (args.has("status") && args.get("status") != JSONObject.NULL) {
            (args.get("status") as? Number)?.toInt()
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'status' must be an integer")
        } else {
            200
        }
        val statusText = (args.opt("statusText") as? String) ?: ""

        val headers = LinkedHashMap<String, String>()
        val rawHeaders = args.opt("headers")
        if (rawHeaders is JSONObject) {
            val keys = rawHeaders.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = rawHeaders.opt(k)
                if (v != null && v != JSONObject.NULL) {
                    headers[k] = v.toString()
                }
            }
        }

        val bodyBytes = when {
            args.has("bodyBase64") && args.get("bodyBase64") != JSONObject.NULL -> {
                val b64 = args.get("bodyBase64") as? String
                    ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'bodyBase64' must be a string")
                try {
                    Base64.getDecoder().decode(b64)
                } catch (e: IllegalArgumentException) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid bodyBase64: ${e.message}", e)
                }
            }
            args.has("body") && args.get("body") != JSONObject.NULL -> {
                args.get("body").toString().toByteArray(Charsets.UTF_8)
            }
            else -> ByteArray(0)
        }

        if (bodyBytes.size > serverManager.maxBodyBytes) {
            throw BridgeException(
                BridgeErrorCode.QUOTA_EXCEEDED,
                "HTTP server response exceeds ${serverManager.maxBodyBytes} byte limit",
            )
        }

        val completed = serverManager.completeRequest(
            sessionId = context.sessionId,
            requestId = requestId,
            response = OutboundHttpResponse(
                status = status,
                statusText = statusText,
                headers = headers,
                bodyBytes = bodyBytes,
            ),
        )
        return JSONObject().put("delivered", completed)
    }

    private suspend fun handleStop(context: BridgeContext, args: JSONObject): JSONObject {
        val serverId = (args.opt("serverId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'serverId' must be a non-empty string")
        val stopped = serverManager.stopServer(context.sessionId, serverId)
        return JSONObject().put("stopped", stopped)
    }

    private suspend fun handleList(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val arr = JSONArray()
        for (item in serverManager.listServersForSession(context.sessionId)) {
            arr.put(item.toJson())
        }
        return JSONObject().put("servers", arr)
    }

    private suspend fun handleStopAll(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val count = serverManager.releaseSession(context.sessionId)
        return JSONObject().put("stoppedCount", count)
    }
}
