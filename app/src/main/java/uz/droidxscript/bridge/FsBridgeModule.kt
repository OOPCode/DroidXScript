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
    private val fileStore: WorkspaceFileStore,
) : BridgeModule {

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
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val content = mapFsCall { fileStore.readText(path) }
        return JSONObject().put("content", content)
    }

    private suspend fun handleWriteText(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val content = args.opt("content") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'content' must be a string")
        mapFsCall { fileStore.writeText(path, content) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleAppendText(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val content = args.opt("content") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'content' must be a string")
        mapFsCall { fileStore.appendText(path, content) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleReadBase64(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val b64 = mapFsCall { fileStore.readBase64(path) }
        return JSONObject().put("base64", b64)
    }

    private suspend fun handleWriteBase64(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val b64 = args.opt("base64") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'base64' must be a string")
        mapFsCall { fileStore.writeBase64(path, b64) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleExists(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path", allowEmpty = true)
        val exists = mapFsCall { fileStore.exists(path) }
        return JSONObject().put("exists", exists)
    }

    private suspend fun handleStat(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path", allowEmpty = true)
        val st = mapFsCall { fileStore.stat(path) }
        return JSONObject()
            .put("exists", st.exists)
            .put("isFile", st.isFile)
            .put("isDirectory", st.isDirectory)
            .put("sizeBytes", st.sizeBytes)
            .put("lastModifiedMs", st.lastModifiedMs)
    }

    private suspend fun handleList(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = (args.opt("path") as? String) ?: ""
        val entries = mapFsCall { fileStore.list(path) }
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
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        mapFsCall { fileStore.mkdir(path) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleRemove(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val path = requirePath(args, "path")
        val recursive = (args.opt("recursive") as? Boolean) ?: false
        val removed = mapFsCall { fileStore.remove(path, recursive) }
        return JSONObject().put("removed", removed)
    }

    private suspend fun handleCopy(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val from = requirePath(args, "from")
        val to = requirePath(args, "to")
        mapFsCall { fileStore.copy(from, to) }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleMove(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val from = requirePath(args, "from")
        val to = requirePath(args, "to")
        mapFsCall { fileStore.move(from, to) }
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
