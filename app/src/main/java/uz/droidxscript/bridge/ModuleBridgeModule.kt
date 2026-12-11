package uz.droidxscript.bridge

import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.WorkspaceAccessDeniedException
import uz.droidxscript.storage.WorkspaceFileStore
import uz.droidxscript.storage.WorkspaceInvalidArgumentException
import uz.droidxscript.storage.WorkspaceIoException
import uz.droidxscript.storage.WorkspaceQuotaExceededException

interface ModuleSourceProvider {
    suspend fun listModules(ownerId: String): List<String>
    suspend fun loadSource(ownerId: String, candidatePath: String): Pair<String, String>?
    fun workspaceFileStore(ownerId: String): WorkspaceFileStore?
}

/**
 * Bridge module exposing workspace/project script discovery and dynamic loading
 * under the `modules.*` namespace (`droidx.require`, `droidx.modules.*`).
 */
class ModuleBridgeModule(
    private val sourceProvider: ModuleSourceProvider,
    private val maxModuleBytes: Int = DEFAULT_MAX_MODULE_BYTES,
) : BridgeModule {

    constructor(
        scriptRepository: ScriptRepository,
        workspaceFileStore: WorkspaceFileStore? = null,
        maxModuleBytes: Int = DEFAULT_MAX_MODULE_BYTES,
    ) : this(
        sourceProvider = object : ModuleSourceProvider {
            override suspend fun listModules(ownerId: String): List<String> {
                return scriptRepository.listScripts().map { it.name }
            }

            override suspend fun loadSource(ownerId: String, candidatePath: String): Pair<String, String>? {
                if ('/' in candidatePath) return null
                return scriptRepository.loadScriptByName(candidatePath)?.let { (meta, source) ->
                    meta.name to source
                }
            }

            override fun workspaceFileStore(ownerId: String): WorkspaceFileStore? = workspaceFileStore
        },
        maxModuleBytes = maxModuleBytes,
    )

    override val namespace: String = "modules"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "modules.list" to ::handleList,
        "modules.load" to ::handleLoad,
    )

    private suspend fun handleList(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val names = sourceProvider.listModules(context.scriptId)
        return JSONObject().put("scripts", JSONArray(names))
    }

    private suspend fun handleLoad(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val rawSpecifier = args.opt("specifier") as? String
            ?: throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "Argument 'specifier' must be a non-empty string",
            )
        val rawParentFilename = args.opt("parentFilename") as? String
        val candidates = resolveCandidates(rawSpecifier, rawParentFilename)

        for (candidate in candidates) {
            val found = sourceProvider.loadSource(context.scriptId, candidate)
            if (found != null) {
                val (name, source) = found
                enforceSizeLimit(name, source)
                return JSONObject()
                    .put("name", name)
                    .put("source", source)
                    .put("origin", "script")
            }
        }

        val store = sourceProvider.workspaceFileStore(context.scriptId)
        if (store != null) {
            for (candidate in candidates) {
                val exists = try {
                    store.stat(candidate).let { it.exists && it.isFile }
                } catch (e: WorkspaceInvalidArgumentException) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid module path", e)
                } catch (e: WorkspaceAccessDeniedException) {
                    throw BridgeException(BridgeErrorCode.ACCESS_DENIED, e.message ?: "Access denied", e)
                }
                if (!exists) continue

                val source = try {
                    store.readText(candidate)
                } catch (e: WorkspaceQuotaExceededException) {
                    throw BridgeException(BridgeErrorCode.QUOTA_EXCEEDED, e.message ?: "Module exceeds size limit", e)
                } catch (e: WorkspaceInvalidArgumentException) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGS, e.message ?: "Invalid module path", e)
                } catch (e: WorkspaceAccessDeniedException) {
                    throw BridgeException(BridgeErrorCode.ACCESS_DENIED, e.message ?: "Access denied", e)
                } catch (e: WorkspaceIoException) {
                    throw BridgeException(BridgeErrorCode.IO_ERROR, e.message ?: "Failed reading module", e)
                }
                enforceSizeLimit(candidate, source)
                return JSONObject()
                    .put("name", candidate)
                    .put("source", source)
                    .put("origin", "workspace")
            }
        }

        throw BridgeException(BridgeErrorCode.IO_ERROR, "Module not found: $rawSpecifier")
    }

    private fun enforceSizeLimit(name: String, source: String) {
        val byteLen = source.toByteArray(Charsets.UTF_8).size
        if (byteLen > maxModuleBytes) {
            throw BridgeException(
                BridgeErrorCode.QUOTA_EXCEEDED,
                "Module '$name' ($byteLen bytes) exceeds limit ($maxModuleBytes bytes)",
            )
        }
    }

    private fun resolveCandidates(raw: String, rawParentFilename: String?): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Module specifier must not be blank")
        }
        if ('\u0000' in trimmed || '\\' in trimmed || trimmed.startsWith("/")) {
            throw BridgeException(
                BridgeErrorCode.ACCESS_DENIED,
                "Invalid module specifier path: $raw",
            )
        }
        val isRelative = trimmed == "." || trimmed == ".." || trimmed.startsWith("./") || trimmed.startsWith("../")
        val stack = ArrayList<String>()
        if (isRelative && !rawParentFilename.isNullOrBlank()) {
            val cleanParent = rawParentFilename.trim().replace('\\', '/').trimStart('/')
            val slashIdx = cleanParent.lastIndexOf('/')
            if (slashIdx > 0) {
                for (seg in cleanParent.substring(0, slashIdx).split('/')) {
                    if (seg.isNotEmpty() && seg != "." && seg != "..") {
                        stack.add(seg)
                    }
                }
            }
        }
        for (segment in trimmed.split('/')) {
            when (segment) {
                "", "." -> continue
                ".." -> {
                    if (stack.isEmpty()) {
                        throw BridgeException(
                            BridgeErrorCode.ACCESS_DENIED,
                            "Parent traversal ('..') escapes workspace root: $raw",
                        )
                    }
                    stack.removeAt(stack.lastIndex)
                }
                else -> stack.add(segment)
            }
        }
        if (stack.isEmpty()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid module specifier: $raw")
        }
        val cleanPath = stack.joinToString("/")
        val hasKnownExt = KNOWN_EXTENSIONS.any { cleanPath.endsWith(it, ignoreCase = true) }
        return buildList {
            add(cleanPath)
            if (!hasKnownExt) {
                for (ext in KNOWN_EXTENSIONS) {
                    add("$cleanPath$ext")
                }
                for (ext in KNOWN_EXTENSIONS) {
                    add("$cleanPath/index$ext")
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_MODULE_BYTES = 512 * 1024
        private val KNOWN_EXTENSIONS = listOf(".js", ".cjs", ".mjs", ".json")
    }
}
