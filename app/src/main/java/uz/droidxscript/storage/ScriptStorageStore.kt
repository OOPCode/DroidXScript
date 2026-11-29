package uz.droidxscript.storage

import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.ConcurrentHashMap

class StorageInvalidArgumentException(message: String) : IllegalArgumentException(message)

class StorageQuotaExceededException(message: String) : IllegalStateException(message)

class StorageAccessDeniedException(message: String) : IllegalStateException(message)

class StorageIoException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Outcome of reading a key from per-script persistent storage.
 */
sealed class StorageGetResult {
    data class Found(val value: Any) : StorageGetResult()
    data object NotFound : StorageGetResult()
}

/**
 * App-private, per-script JSON key-value store with UTF-8 byte quotas and atomic writes.
 *
 * Each script's data resides at `filesDir/storage/<scriptId>.json`. Per-script mutex locks and
 * deletion tombstones ensure concurrent or in-flight bridge operations cannot corrupt files,
 * affect another script's data, or recreate storage after a script is deleted.
 */
class ScriptStorageStore(
    baseDir: File,
) {
    private val storageDir = File(baseDir, STORAGE_DIR_NAME)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val deletedScripts = ConcurrentHashMap.newKeySet<String>()

    private fun lockFor(scriptId: String): Mutex = locks.computeIfAbsent(scriptId) { Mutex() }

    suspend fun get(
        scriptId: String,
        key: String,
        isAllowed: () -> Boolean = { true },
    ): StorageGetResult = withContext(Dispatchers.IO) {
        val targetFile = validateScriptIdAndResolveFile(scriptId)
        validateKey(key)

        lockFor(scriptId).withLock {
            ensureAccessibleLocked(scriptId, isAllowed)
            val entries = readEntriesLocked(scriptId, targetFile)
            if (entries.has(key)) {
                StorageGetResult.Found(entries.get(key))
            } else {
                StorageGetResult.NotFound
            }
        }
    }

    suspend fun set(
        scriptId: String,
        key: String,
        value: Any,
        isAllowed: () -> Boolean = { true },
    ): Unit = withContext(Dispatchers.IO) {
        val targetFile = validateScriptIdAndResolveFile(scriptId)
        validateKey(key)
        validateJsonValue(value)

        val serializedValueBytes = serializeJsonValue(value).toByteArray(Charsets.UTF_8).size
        if (serializedValueBytes > MAX_VALUE_UTF8_BYTES) {
            throw StorageQuotaExceededException(
                "Serialized value size ($serializedValueBytes UTF-8 bytes) exceeds per-value limit of $MAX_VALUE_UTF8_BYTES bytes"
            )
        }

        lockFor(scriptId).withLock {
            ensureAccessibleLocked(scriptId, isAllowed)
            val entries = readEntriesLocked(scriptId, targetFile)
            if (!entries.has(key) && entries.length() >= MAX_KEYS_PER_SCRIPT) {
                throw StorageQuotaExceededException(
                    "Maximum key count ($MAX_KEYS_PER_SCRIPT keys) reached for script '$scriptId'"
                )
            }

            entries.put(key, value)
            val payload = JSONObject()
                .put("version", SCHEMA_VERSION)
                .put("entries", entries)
            val payloadBytes = payload.toString().toByteArray(Charsets.UTF_8)
            if (payloadBytes.size > MAX_TOTAL_UTF8_BYTES) {
                throw StorageQuotaExceededException(
                    "Total storage size (${payloadBytes.size} UTF-8 bytes) exceeds script quota of $MAX_TOTAL_UTF8_BYTES bytes"
                )
            }

            writeAtomicLocked(scriptId, targetFile, payloadBytes)
        }
    }

    suspend fun remove(
        scriptId: String,
        key: String,
        isAllowed: () -> Boolean = { true },
    ): Boolean = withContext(Dispatchers.IO) {
        val targetFile = validateScriptIdAndResolveFile(scriptId)
        validateKey(key)

        lockFor(scriptId).withLock {
            ensureAccessibleLocked(scriptId, isAllowed)
            if (!targetFile.exists()) {
                return@withLock false
            }
            val entries = readEntriesLocked(scriptId, targetFile)
            if (!entries.has(key)) {
                return@withLock false
            }
            entries.remove(key)
            if (entries.length() == 0) {
                deleteFilePair(targetFile)
            } else {
                val payload = JSONObject()
                    .put("version", SCHEMA_VERSION)
                    .put("entries", entries)
                val payloadBytes = payload.toString().toByteArray(Charsets.UTF_8)
                writeAtomicLocked(scriptId, targetFile, payloadBytes)
            }
            true
        }
    }

    suspend fun clear(
        scriptId: String,
        isAllowed: () -> Boolean = { true },
    ): Unit = withContext(Dispatchers.IO) {
        val targetFile = validateScriptIdAndResolveFile(scriptId)

        lockFor(scriptId).withLock {
            ensureAccessibleLocked(scriptId, isAllowed)
            deleteFilePair(targetFile)
        }
    }

    suspend fun keys(
        scriptId: String,
        isAllowed: () -> Boolean = { true },
    ): List<String> = withContext(Dispatchers.IO) {
        val targetFile = validateScriptIdAndResolveFile(scriptId)

        lockFor(scriptId).withLock {
            ensureAccessibleLocked(scriptId, isAllowed)
            val entries = readEntriesLocked(scriptId, targetFile)
            val result = ArrayList<String>(entries.length())
            val iterator = entries.keys()
            while (iterator.hasNext()) {
                result.add(iterator.next())
            }
            result.sort()
            result
        }
    }

    /**
     * Permanently deletes a script's storage file and tombstones its [scriptId] so no queued
     * or in-flight bridge call can read, modify, or recreate it afterward.
     */
    suspend fun deleteStorage(scriptId: String): Unit = withContext(Dispatchers.IO) {
        val targetFile = validateScriptIdAndResolveFile(scriptId)
        lockFor(scriptId).withLock {
            deletedScripts.add(scriptId)
            deleteFilePair(targetFile)
        }
    }

    private fun ensureAccessibleLocked(scriptId: String, isAllowed: () -> Boolean) {
        if (deletedScripts.contains(scriptId)) {
            throw StorageAccessDeniedException("Storage for deleted script '$scriptId' is no longer accessible")
        }
        if (!isAllowed()) {
            throw StorageAccessDeniedException("Bridge session for script '$scriptId' is closed")
        }
    }

    private fun validateScriptIdAndResolveFile(scriptId: String): File {
        if (!SCRIPT_ID_REGEX.matches(scriptId)) {
            throw StorageInvalidArgumentException("Invalid script identifier: '$scriptId'")
        }
        val candidate = File(storageDir, "$scriptId.json")
        if (candidate.canonicalFile.parentFile != storageDir.canonicalFile) {
            throw StorageInvalidArgumentException("Resolved storage path escapes storage directory")
        }
        return candidate
    }

    private fun validateKey(key: String) {
        if (key.isEmpty()) {
            throw StorageInvalidArgumentException("Storage key must be non-empty")
        }
        val keyBytes = key.toByteArray(Charsets.UTF_8).size
        if (keyBytes > MAX_KEY_UTF8_BYTES) {
            throw StorageInvalidArgumentException(
                "Storage key exceeds maximum length ($keyBytes > $MAX_KEY_UTF8_BYTES UTF-8 bytes)"
            )
        }
    }

    private fun validateJsonValue(value: Any) {
        when (value) {
            JSONObject.NULL, is Boolean, is String -> return
            is Double -> {
                if (value.isNaN() || value.isInfinite()) {
                    throw StorageInvalidArgumentException("Storage numbers must be finite")
                }
            }
            is Float -> {
                if (value.isNaN() || value.isInfinite()) {
                    throw StorageInvalidArgumentException("Storage numbers must be finite")
                }
            }
            is Number -> return
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    validateJsonValue(value.get(i))
                }
            }
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val childKey = keys.next()
                    validateJsonValue(value.get(childKey))
                }
            }
            else -> throw StorageInvalidArgumentException(
                "Unsupported storage value type: ${value::class.java.simpleName}"
            )
        }
    }

    private fun readEntriesLocked(scriptId: String, targetFile: File): JSONObject {
        if (!targetFile.exists()) {
            return JSONObject()
        }
        val raw = try {
            targetFile.readText(Charsets.UTF_8)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            throw StorageIoException("Failed reading storage for script '$scriptId'", t)
        }
        if (raw.isBlank()) {
            return JSONObject()
        }
        return try {
            val root = JSONObject(raw)
            root.optJSONObject("entries")
                ?: throw StorageIoException("Corrupt storage schema for script '$scriptId'")
        } catch (e: JSONException) {
            throw StorageIoException("Corrupt storage JSON for script '$scriptId'", e)
        }
    }

    private fun writeAtomicLocked(scriptId: String, targetFile: File, payloadBytes: ByteArray) {
        if (!storageDir.exists() && !storageDir.mkdirs() && !storageDir.isDirectory) {
            throw StorageIoException("Failed creating storage directory: ${storageDir.absolutePath}")
        }
        val tmpFile = tmpFileFor(targetFile)
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(payloadBytes)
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
        } catch (ce: CancellationException) {
            tmpFile.delete()
            throw ce
        } catch (e: StorageIoException) {
            tmpFile.delete()
            throw e
        } catch (t: Throwable) {
            tmpFile.delete()
            throw StorageIoException("Failed writing storage for script '$scriptId'", t)
        }
    }

    private fun deleteFilePair(targetFile: File) {
        val tmpFile = tmpFileFor(targetFile)
        if (tmpFile.exists() && !tmpFile.delete()) {
            throw StorageIoException("Failed deleting temporary storage file: ${tmpFile.name}")
        }
        if (targetFile.exists() && !targetFile.delete()) {
            throw StorageIoException("Failed deleting storage file: ${targetFile.name}")
        }
    }

    private fun tmpFileFor(targetFile: File): File = File(targetFile.parentFile, "${targetFile.name}.tmp")

    companion object {
        const val STORAGE_DIR_NAME = "storage"
        const val SCHEMA_VERSION = 1
        const val MAX_KEY_UTF8_BYTES = 128
        const val MAX_KEYS_PER_SCRIPT = 256
        const val MAX_VALUE_UTF8_BYTES = 64 * 1024
        const val MAX_TOTAL_UTF8_BYTES = 512 * 1024

        private val SCRIPT_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

        /**
         * Serializes a single JSON value without relying on `JSONObject.valueToString`,
         * which is unavailable on AOSP `org.json`.
         */
        internal fun serializeJsonValue(value: Any): String {
            val wrapped = JSONArray().put(value).toString()
            return wrapped.substring(1, wrapped.length - 1)
        }
    }
}
