package uz.droidxscript.scripts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Persists multiple user scripts and workspace metadata (`index.json`) in app-private storage.
 * Adopts existing `main.js` automatically and protects it from deletion.
 */
@Deprecated("Legacy Phase 1-4 flat script store retained for migration and legacy tests; use ProjectRepository.")
class ScriptRepository(
    baseDir: File,
) {
    private val scriptsDir = File(baseDir, SCRIPTS_DIR_NAME)
    private val indexFile = File(scriptsDir, INDEX_FILE_NAME)
    private val mutex = Mutex()

    suspend fun loadScript(): String = loadScript(MAIN_SCRIPT_ID)

    suspend fun saveScript(code: String) {
        saveScript(MAIN_SCRIPT_ID, code)
    }

    suspend fun listScripts(): List<ScriptMetadata> = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureWorkspaceInitializedLocked().sortedWith(SCRIPT_COMPARATOR)
        }
    }

    suspend fun loadScript(scriptId: String): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked()
            val entry = entries.firstOrNull { it.id == scriptId }
                ?: throw NoSuchElementException("Script not found: $scriptId")
            loadScriptEntryLocked(entry)
        }
    }

    suspend fun loadScriptByName(name: String): Pair<ScriptMetadata, String>? = withContext(Dispatchers.IO) {
        val target = name.trim()
        if (target.isEmpty()) return@withContext null
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked()
            val entry = entries.firstOrNull { it.name.equals(target, ignoreCase = true) }
                ?: return@withLock null
            val source = loadScriptEntryLocked(entry)
            entry to source
        }
    }

    suspend fun loadAllScripts(): Map<String, String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked().sortedWith(SCRIPT_COMPARATOR)
            val result = LinkedHashMap<String, String>(entries.size)
            for (entry in entries) {
                val scriptFile = resolveScriptFileLocked(entry.fileName)
                val source = if (scriptFile.exists()) {
                    scriptFile.readText(Charsets.UTF_8)
                } else if (entry.isDefault) {
                    writeTextAtomicLocked(scriptFile, DEFAULT_SCRIPT)
                    DEFAULT_SCRIPT
                } else {
                    continue
                }
                result[entry.name] = source
            }
            result
        }
    }

    suspend fun importScript(
        suggestedName: String,
        content: String,
    ): ScriptMetadata = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked().toMutableList()
            val uniqueName = buildUniqueImportName(suggestedName = suggestedName, existing = entries)
            val id = UUID.randomUUID().toString()
            val fileName = "$id.js"
            val now = System.currentTimeMillis()
            val metadata = ScriptMetadata(
                id = id,
                name = uniqueName,
                fileName = fileName,
                isDefault = false,
                createdAtMs = now,
                updatedAtMs = now,
            )

            val scriptFile = resolveScriptFileLocked(fileName)
            writeTextAtomicLocked(scriptFile, content)
            entries.add(metadata)
            writeIndexLocked(entries)
            metadata
        }
    }

    private fun loadScriptEntryLocked(entry: ScriptMetadata): String {
        val scriptFile = resolveScriptFileLocked(entry.fileName)
        if (!scriptFile.exists()) {
            if (entry.isDefault) {
                writeTextAtomicLocked(scriptFile, DEFAULT_SCRIPT)
            } else {
                throw NoSuchElementException("Script file missing for: ${entry.id}")
            }
        }
        return scriptFile.readText(Charsets.UTF_8)
    }

    /**
     * Saves [code] for [scriptId]. Returns `false` without creating any file if [scriptId]
     * is no longer present in `index.json` (protecting against stale autosave after deletion).
     */
    suspend fun saveScript(scriptId: String, code: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked().toMutableList()
            val index = entries.indexOfFirst { it.id == scriptId }
            if (index < 0) {
                return@withLock false
            }
            val current = entries[index]
            val scriptFile = resolveScriptFileLocked(current.fileName)
            writeTextAtomicLocked(scriptFile, code)

            val now = System.currentTimeMillis()
            entries[index] = current.copy(updatedAtMs = now)
            writeIndexLocked(entries)
            true
        }
    }

    suspend fun createScript(
        name: String,
        initialCode: String = DEFAULT_NEW_SCRIPT,
    ): ScriptMetadata = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked().toMutableList()
            val normalizedName = normalizeAndValidateName(rawName = name, existing = entries)
            val id = UUID.randomUUID().toString()
            val fileName = "$id.js"
            val now = System.currentTimeMillis()
            val metadata = ScriptMetadata(
                id = id,
                name = normalizedName,
                fileName = fileName,
                isDefault = false,
                createdAtMs = now,
                updatedAtMs = now,
            )

            val scriptFile = resolveScriptFileLocked(fileName)
            writeTextAtomicLocked(scriptFile, initialCode)
            entries.add(metadata)
            writeIndexLocked(entries)
            metadata
        }
    }

    suspend fun renameScript(scriptId: String, newName: String): ScriptMetadata = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = ensureWorkspaceInitializedLocked().toMutableList()
            val index = entries.indexOfFirst { it.id == scriptId }
            if (index < 0) {
                throw NoSuchElementException("Script not found: $scriptId")
            }
            val existing = entries[index]
            val normalizedName = normalizeAndValidateName(
                rawName = newName,
                existing = entries,
                excludeScriptId = scriptId,
            )
            val updated = existing.copy(
                name = normalizedName,
                updatedAtMs = System.currentTimeMillis(),
            )
            entries[index] = updated
            writeIndexLocked(entries)
            updated
        }
    }

    suspend fun deleteScript(scriptId: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (scriptId == MAIN_SCRIPT_ID) {
                throw IllegalArgumentException("Default script main.js cannot be deleted")
            }
            val entries = ensureWorkspaceInitializedLocked().toMutableList()
            val index = entries.indexOfFirst { it.id == scriptId }
            if (index < 0) {
                throw NoSuchElementException("Script not found: $scriptId")
            }
            val target = entries.removeAt(index)
            if (target.isDefault) {
                throw IllegalArgumentException("Default script main.js cannot be deleted")
            }
            writeIndexLocked(entries)

            val scriptFile = resolveScriptFileLocked(target.fileName)
            File(scriptFile.parentFile, "${scriptFile.name}.tmp").delete()
            scriptFile.delete()
        }
    }

    private fun ensureWorkspaceInitializedLocked(): List<ScriptMetadata> {
        if (!scriptsDir.exists() && !scriptsDir.mkdirs() && !scriptsDir.isDirectory) {
            throw IllegalStateException("Unable to create scripts directory: ${scriptsDir.absolutePath}")
        }

        val mainFile = resolveScriptFileLocked(MAIN_SCRIPT_FILE_NAME)
        if (!mainFile.exists()) {
            writeTextAtomicLocked(mainFile, DEFAULT_SCRIPT)
        }

        val now = System.currentTimeMillis()
        if (!indexFile.exists()) {
            val mainCreatedAt = mainFile.lastModified().takeIf { it > 0L } ?: now
            val initial = listOf(
                ScriptMetadata(
                    id = MAIN_SCRIPT_ID,
                    name = MAIN_SCRIPT_FILE_NAME,
                    fileName = MAIN_SCRIPT_FILE_NAME,
                    isDefault = true,
                    createdAtMs = mainCreatedAt,
                    updatedAtMs = mainCreatedAt,
                )
            )
            writeIndexLocked(initial)
            return initial
        }

        val parsed = readIndexLocked().toMutableList()
        var modified = false
        val mainIndex = parsed.indexOfFirst { it.id == MAIN_SCRIPT_ID }
        if (mainIndex < 0) {
            val mainCreatedAt = mainFile.lastModified().takeIf { it > 0L } ?: now
            parsed.add(
                0,
                ScriptMetadata(
                    id = MAIN_SCRIPT_ID,
                    name = MAIN_SCRIPT_FILE_NAME,
                    fileName = MAIN_SCRIPT_FILE_NAME,
                    isDefault = true,
                    createdAtMs = mainCreatedAt,
                    updatedAtMs = mainCreatedAt,
                )
            )
            modified = true
        } else {
            val currentMain = parsed[mainIndex]
            if (!currentMain.isDefault || currentMain.fileName != MAIN_SCRIPT_FILE_NAME) {
                parsed[mainIndex] = currentMain.copy(
                    isDefault = true,
                    fileName = MAIN_SCRIPT_FILE_NAME,
                )
                modified = true
            }
        }

        if (modified) {
            writeIndexLocked(parsed)
        }
        return parsed
    }

    private fun readIndexLocked(): List<ScriptMetadata> {
        val raw = indexFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) return emptyList()

        val root = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            throw IllegalStateException("Corrupt scripts index.json", e)
        }
        val array = root.optJSONArray("scripts") ?: JSONArray()
        val result = ArrayList<ScriptMetadata>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            val fileName = obj.optString("fileName", "").trim()
            if (id.isEmpty() || name.isEmpty() || !isSafeFileName(fileName)) {
                throw IllegalStateException("Invalid entry in scripts index.json at position $i")
            }
            resolveScriptFileLocked(fileName)
            result.add(
                ScriptMetadata(
                    id = id,
                    name = name,
                    fileName = fileName,
                    isDefault = id == MAIN_SCRIPT_ID || obj.optBoolean("isDefault", false),
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L),
                )
            )
        }
        return result
    }

    private fun writeIndexLocked(scripts: List<ScriptMetadata>) {
        val array = JSONArray()
        for (item in scripts) {
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("fileName", item.fileName)
                    .put("isDefault", item.isDefault)
                    .put("createdAtMs", item.createdAtMs)
                    .put("updatedAtMs", item.updatedAtMs)
            )
        }
        val root = JSONObject()
            .put("version", INDEX_SCHEMA_VERSION)
            .put("scripts", array)
        writeTextAtomicLocked(indexFile, root.toString())
    }

    private fun normalizeAndValidateName(
        rawName: String,
        existing: List<ScriptMetadata>,
        excludeScriptId: String? = null,
    ): String {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Script name cannot be blank")
        }
        if ('/' in trimmed || '\\' in trimmed || '\u0000' in trimmed || '\n' in trimmed || '\r' in trimmed) {
            throw IllegalArgumentException("Script name cannot contain path separators or control characters")
        }
        if (trimmed.contains("..")) {
            throw IllegalArgumentException("Script name cannot contain '..'")
        }
        if (trimmed.startsWith(".")) {
            throw IllegalArgumentException("Script name cannot start with '.'")
        }

        val normalized = if (trimmed.endsWith(".js", ignoreCase = true)) {
            trimmed.dropLast(3) + ".js"
        } else {
            "$trimmed.js"
        }

        if (normalized.removeSuffix(".js").isBlank()) {
            throw IllegalArgumentException("Script name cannot be blank")
        }
        if (normalized.length > MAX_SCRIPT_NAME_LENGTH) {
            throw IllegalArgumentException("Script name cannot exceed $MAX_SCRIPT_NAME_LENGTH characters")
        }

        val duplicate = existing.any { item ->
            item.id != excludeScriptId && item.name.equals(normalized, ignoreCase = true)
        }
        if (duplicate) {
            throw IllegalArgumentException("A script named '$normalized' already exists")
        }
        return normalized
    }

    private fun buildUniqueImportName(
        suggestedName: String,
        existing: List<ScriptMetadata>,
    ): String {
        val leaf = suggestedName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("\u0000", "")
            .replace("\n", "")
            .replace("\r", "")
            .replace("..", "")
            .trim()
            .trimStart('.')
        val rawBase = if (leaf.endsWith(".js", ignoreCase = true)) {
            leaf.dropLast(3).trim()
        } else {
            leaf
        }
        val cleanBase = rawBase.trimStart('.').ifBlank { "imported" }
        val maxBaseLen = MAX_SCRIPT_NAME_LENGTH - 3 // ".js"

        val baseCandidate = "${cleanBase.take(maxBaseLen)}.js"
        if (existing.none { it.name.equals(baseCandidate, ignoreCase = true) }) {
            return baseCandidate
        }

        var counter = 2
        while (true) {
            val suffix = "_$counter"
            val allowedBaseLen = (maxBaseLen - suffix.length).coerceAtLeast(1)
            val candidate = "${cleanBase.take(allowedBaseLen)}$suffix.js"
            if (existing.none { it.name.equals(candidate, ignoreCase = true) }) {
                return candidate
            }
            counter++
        }
    }

    private fun isSafeFileName(fileName: String): Boolean {
        if (fileName.isEmpty() || '/' in fileName || '\\' in fileName || '\u0000' in fileName) {
            return false
        }
        if (fileName.contains("..") || fileName.startsWith(".")) {
            return false
        }
        return true
    }

    private fun resolveScriptFileLocked(fileName: String): File {
        require(isSafeFileName(fileName)) { "Unsafe script filename: $fileName" }
        val file = File(scriptsDir, fileName)
        require(file.canonicalFile.parentFile == scriptsDir.canonicalFile) {
            "Resolved script path escapes scripts directory: $fileName"
        }
        return file
    }

    private fun writeTextAtomicLocked(targetFile: File, content: String) {
        if (!scriptsDir.exists() && !scriptsDir.mkdirs() && !scriptsDir.isDirectory) {
            throw IllegalStateException("Unable to create scripts directory: ${scriptsDir.absolutePath}")
        }
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        val bytes = content.toByteArray(Charsets.UTF_8)
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            val tmpPath = tmpFile.toPath()
            val targetPath = targetFile.toPath()
            try {
                Files.move(
                    tmpPath,
                    targetPath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    companion object {
        const val SCRIPTS_DIR_NAME = "scripts"
        const val INDEX_FILE_NAME = "index.json"
        const val INDEX_SCHEMA_VERSION = 1
        const val MAIN_SCRIPT_ID = "main"
        const val MAIN_SCRIPT_FILE_NAME = "main.js"
        const val MAX_SCRIPT_NAME_LENGTH = 64

        val DEFAULT_SCRIPT: String = """
            (async () => {
              console.log("DroidXScript initialized");
              const info = await droidx.device.getInfo();
              console.log("Device:", info);
              console.log("SDK:", info.sdkLevel);
              return info;
            })();
        """.trimIndent()

        const val DEFAULT_NEW_SCRIPT: String = """console.log("Hello from DroidXScript");"""

        private val SCRIPT_COMPARATOR = Comparator<ScriptMetadata> { a, b ->
            when {
                a.isDefault != b.isDefault -> if (a.isDefault) -1 else 1
                a.createdAtMs != b.createdAtMs -> a.createdAtMs.compareTo(b.createdAtMs)
                else -> a.name.lowercase().compareTo(b.name.lowercase())
            }
        }
    }
}
