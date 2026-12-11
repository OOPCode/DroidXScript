package uz.droidxscript.bridge

import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.projects.ProjectEnvStore

/**
 * Exposes read-only per-project environment variables and secrets under `droidx.env.*`.
 */
class EnvBridgeModule(
    private val envStore: ProjectEnvStore,
    private val replOwnerId: String = "repl",
) : BridgeModule {

    override val namespace: String = "env"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "env.get" to ::handleGet,
        "env.has" to ::handleHas,
        "env.keys" to ::handleKeys,
        "env.all" to ::handleAll,
    )

    private suspend fun handleGet(context: BridgeContext, args: JSONObject): JSONObject {
        val key = requireKeyArg(args)
        if (context.scriptId == replOwnerId) {
            return JSONObject().put("found", false).put("value", JSONObject.NULL)
        }
        val entry = runCatching { envStore.get(context.scriptId, key) }.getOrElse { err ->
            throw mapEnvError(err)
        }
        return if (entry != null) {
            JSONObject().put("found", true).put("value", entry.value)
        } else {
            JSONObject().put("found", false).put("value", JSONObject.NULL)
        }
    }

    private suspend fun handleHas(context: BridgeContext, args: JSONObject): JSONObject {
        val key = requireKeyArg(args)
        if (context.scriptId == replOwnerId) {
            return JSONObject().put("exists", false)
        }
        val entry = runCatching { envStore.get(context.scriptId, key) }.getOrElse { err ->
            throw mapEnvError(err)
        }
        return JSONObject().put("exists", entry != null)
    }

    private suspend fun handleKeys(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        if (context.scriptId == replOwnerId) {
            return JSONObject().put("keys", JSONArray())
        }
        val entries = runCatching { envStore.listEntries(context.scriptId) }.getOrElse { err ->
            throw mapEnvError(err)
        }
        val arr = JSONArray()
        for (item in entries) {
            arr.put(item.key)
        }
        return JSONObject().put("keys", arr)
    }

    private suspend fun handleAll(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val map = if (context.scriptId == replOwnerId) {
            emptyMap()
        } else {
            runCatching { envStore.getAllMap(context.scriptId) }.getOrElse { err ->
                throw mapEnvError(err)
            }
        }
        val values = JSONObject()
        for ((k, v) in map) {
            values.put(k, v)
        }
        return JSONObject().put("values", values)
    }

    private fun requireKeyArg(args: JSONObject): String {
        val raw = args.opt("key") as? String
        val trimmed = raw?.trim()
        if (trimmed.isNullOrEmpty()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'key' must be a non-empty string")
        }
        return trimmed
    }

    private fun mapEnvError(err: Throwable): BridgeException {
        return when (err) {
            is IllegalArgumentException -> BridgeException(BridgeErrorCode.INVALID_ARGS, err.message ?: "Invalid env key", err)
            else -> BridgeException(BridgeErrorCode.STORAGE_ERROR, err.message ?: "Failed reading env", err)
        }
    }
}
