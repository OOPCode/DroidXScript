package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.storage.WorkspaceAccessDeniedException
import uz.droidxscript.storage.WorkspaceFileStore
import uz.droidxscript.storage.WorkspaceInvalidArgumentException
import uz.droidxscript.storage.WorkspaceIoException
import uz.droidxscript.storage.WorkspaceQuotaExceededException

/**
 * Bridge module exposing sandboxed app-private filesystem operations under `droidx.fs.*`.
 */
class FsBridgeModule(
    private val fileStoreProvider: (BridgeContext) -> WorkspaceFileStore,
) : BridgeModule {

    constructor(fileStore: WorkspaceFileStore) : this({ fileStore })

    override val namespace: String = "fs"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "fs.readText" to ::handleReadText,
        "fs.writeText" to ::handleWriteText,
        "fs.appendText" to ::handleAppendText,
        "fs.readBase64" to ::handleReadBase64,
        "fs.writeBase64" to ::handleWriteBase64,
        "fs.exists" to ::handleExists,
        "fs.stat" to ::handleStat,
        "fs.list" to ::handleList,
        "fs.mkdir" to ::handleMkdir,
        "fs.remove" to ::handleRemove,
        "fs.copy" to ::handleCopy,
        "fs.move" to ::handleMove,
    )

    private suspend fun handleReadText(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val content = mapFsCall { fileStoreProvider(context).readText(path) }
        return JSONObject().put("content", content)
    }

    private suspend fun handleWriteText(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val content = args.opt("content") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'content' must be a string")
        mapFsCall { fileStoreProvider(context).writeText(path, content) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleAppendText(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val content = args.opt("content") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'content' must be a string")
        mapFsCall { fileStoreProvider(context).appendText(path, content) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleReadBase64(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val b64 = mapFsCall { fileStoreProvider(context).readBase64(path) }
        return JSONObject().put("base64", b64)
    }

    private suspend fun handleWriteBase64(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val b64 = args.opt("base64") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'base64' must be a string")
        mapFsCall { fileStoreProvider(context).writeBase64(path, b64) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleExists(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path", allowEmpty = true)
        val exists = mapFsCall { fileStoreProvider(context).exists(path) }
        return JSONObject().put("exists", exists)
    }

    private suspend fun handleStat(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path", allowEmpty = true)
        val st = mapFsCall { fileStoreProvider(context).stat(path) }
        return JSONObject()
            .put("exists", st.exists)
            .put("isFile", st.isFile)
            .put("isDirectory", st.isDirectory)
            .put("sizeBytes", st.sizeBytes)
            .put("lastModifiedMs", st.lastModifiedMs)
    }

    private suspend fun handleList(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = (args.opt("path") as? String) ?: ""
        val entries = mapFsCall { fileStoreProvider(context).list(path) }
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(
                JSONObject()
                    .put("name", entry.name)
                    .put("isDirectory", entry.isDirectory)
                    .put("sizeBytes", entry.sizeBytes)
                    .put("lastModifiedMs", entry.lastModifiedMs)
            )
        }
        return JSONObject().put("entries", arr)
    }

    private suspend fun handleMkdir(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        mapFsCall { fileStoreProvider(context).mkdir(path) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleRemove(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val recursive = (args.opt("recursive") as? Boolean) ?: false
        val removed = mapFsCall { fileStoreProvider(context).remove(path, recursive) }
        return JSONObject().put("removed", removed)
    }

    private suspend fun handleCopy(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val from = requirePath(args, "from")
        val to = requirePath(args, "to")
        mapFsCall { fileStoreProvider(context).copy(from, to) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleMove(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val from = requirePath(args, "from")
        val to = requirePath(args, "to")
        mapFsCall { fileStoreProvider(context).move(from, to) }
        return JSONObject().put("ok", true)
    }

    private fun requirePath(args: JSONObject, key: String, allowEmpty: Boolean = false): String {
        val value = args.opt(key) as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be a string")
        if (!allowEmpty && value.isBlank()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must not be blank")
        }
        return value
    }

    private inline fun <T> mapFsCall(block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: WorkspaceInvalidArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid path or argument", e)
        } catch (e: WorkspaceAccessDeniedException) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, e.message ?: "Filesystem access denied", e)
        } catch (e: WorkspaceQuotaExceededException) {
            throw BridgeException(BridgeErrorCode.QUOTA_EXCEEDED, e.message ?: "Filesystem quota exceeded", e)
        } catch (e: WorkspaceIoException) {
            throw BridgeException(BridgeErrorCode.IO_ERROR, e.message ?: "Filesystem I/O error", e)
        }
    }
}
