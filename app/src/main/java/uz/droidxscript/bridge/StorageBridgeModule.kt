package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.storage.ScriptStorageStore
import uz.droidxscript.storage.StorageAccessDeniedException
import uz.droidxscript.storage.StorageGetResult
import uz.droidxscript.storage.StorageInvalidArgumentException
import uz.droidxscript.storage.StorageIoException
import uz.droidxscript.storage.StorageQuotaExceededException

/**
 * Bridge module exposing per-script persistent key-value storage under `droidx.storage.*`.
 */
class StorageBridgeModule(
    private val storageStore: ScriptStorageStore,
) : BridgeModule {

    override val namespace: String = "storage"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "storage.get" to ::handleGet,
        "storage.set" to ::handleSet,
        "storage.remove" to ::handleRemove,
        "storage.clear" to ::handleClear,
        "storage.keys" to ::handleKeys,
    )

    private suspend fun handleGet(context: BridgeContext, args: JSONObject): JSONObject {
        val key = requireStringKey(args)
        val result = mapStorageCall {
            storageStore.get(
                scriptId = context.scriptId,
                key = key,
                isAllowed = { !context.isCancelled() },
            )
        }
        return when (result) {
            is StorageGetResult.Found -> JSONObject()
                .put("found", true)
                .put("value", result.value)
            StorageGetResult.NotFound -> JSONObject()
                .put("found", false)
        }
    }

    private suspend fun handleSet(context: BridgeContext, args: JSONObject): JSONObject {
        val key = requireStringKey(args)
        if (!args.has("value")) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'value' is required")
        }
        val value = args.get("value")
        mapStorageCall {
            storageStore.set(
                scriptId = context.scriptId,
                key = key,
                value = value,
                isAllowed = { !context.isCancelled() },
            )
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleRemove(context: BridgeContext, args: JSONObject): JSONObject {
        val key = requireStringKey(args)
        val removed = mapStorageCall {
            storageStore.remove(
                scriptId = context.scriptId,
                key = key,
                isAllowed = { !context.isCancelled() },
            )
        }
        return JSONObject().put("removed", removed)
    }

    private suspend fun handleClear(context: BridgeContext, @Suppress("UNUSED_PARAMETER") args: JSONObject): JSONObject {
        mapStorageCall {
            storageStore.clear(
                scriptId = context.scriptId,
                isAllowed = { !context.isCancelled() },
            )
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleKeys(context: BridgeContext, @Suppress("UNUSED_PARAMETER") args: JSONObject): JSONObject {
        val keys = mapStorageCall {
            storageStore.keys(
                scriptId = context.scriptId,
                isAllowed = { !context.isCancelled() },
            )
        }
        return JSONObject().put("keys", JSONArray(keys))
    }

    private fun requireStringKey(args: JSONObject): String {
        return args.opt("key") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'key' must be a string")
    }

    private inline fun <T> mapStorageCall(block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: StorageInvalidArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid storage argument", e)
        } catch (e: StorageQuotaExceededException) {
            throw BridgeException(BridgeErrorCode.QUOTA_EXCEEDED, e.message ?: "Storage quota exceeded", e)
        } catch (e: StorageAccessDeniedException) {
            throw BridgeException(BridgeErrorCode.STORAGE_ERROR, e.message ?: "Storage access denied", e)
        } catch (e: StorageIoException) {
            throw BridgeException(BridgeErrorCode.STORAGE_ERROR, e.message ?: "Storage I/O error", e)
        }
    }
}
