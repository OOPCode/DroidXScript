package uz.droidxscript.projects

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface EnvValueCipher {
    fun encrypt(plaintext: String): String?
    fun decrypt(ciphertext: String): String?
}

internal object AndroidKeystoreEnvCipher : EnvValueCipher {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "droidxscript_env_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "v1:"
    private const val GCM_TAG_BITS = 128

    private val keyLock = Any()

    private fun getOrCreateKey(): SecretKey? = synchronized(keyLock) {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            if (existing != null) return@runCatching existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            keyGen.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            keyGen.generateKey()
        }.getOrNull()
    }

    override fun encrypt(plaintext: String): String? {
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val enc = Base64.getEncoder()
            "$PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(ct)}"
        }.getOrNull()
    }

    override fun decrypt(ciphertext: String): String? {
        if (!ciphertext.startsWith(PREFIX)) return null
        val rest = ciphertext.removePrefix(PREFIX)
        val colon = rest.indexOf(':')
        if (colon <= 0) return null
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val dec = Base64.getDecoder()
            val iv = dec.decode(rest.substring(0, colon))
            val ct = dec.decode(rest.substring(colon + 1))
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ct).toString(Charsets.UTF_8)
        }.getOrNull()
    }
}

data class EnvEntry(
    val key: String,
    val value: String,
    val isSecret: Boolean = true,
)

/**
 * Stores per-project environment variables and secrets under `filesDir/projects/<id>/env.json`
 * with bounded key/value limits, Android Keystore AES-GCM encryption when available, and atomic disk persistence.
 *
 * `env.json` is excluded from default `.droidx.zip` exports unless secrets are explicitly opted in.
 */
class ProjectEnvStore(
    private val projectRepository: ProjectRepository,
    private val cipher: EnvValueCipher = AndroidKeystoreEnvCipher,
) {
    private val projectLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun listEntries(projectId: String): List<EnvEntry> = withContext(Dispatchers.IO) {
        lockFor(projectId).withLock {
            readEntriesLocked(projectId).sortedBy { it.key.lowercase() }
        }
    }

    suspend fun get(projectId: String, key: String): EnvEntry? = withContext(Dispatchers.IO) {
        val cleanKey = normalizeKey(key)
        lockFor(projectId).withLock {
            readEntriesLocked(projectId).firstOrNull { it.key == cleanKey }
        }
    }

    suspend fun getAllMap(projectId: String): Map<String, String> = withContext(Dispatchers.IO) {
        lockFor(projectId).withLock {
            val entries = readEntriesLocked(projectId).sortedBy { it.key.lowercase() }
            val out = LinkedHashMap<String, String>(entries.size)
            for (entry in entries) {
                out[entry.key] = entry.value
            }
            out
        }
    }

    suspend fun set(
        projectId: String,
        key: String,
        value: String,
        isSecret: Boolean = true,
    ): EnvEntry = withContext(Dispatchers.IO) {
        val cleanKey = normalizeKey(key)
        val valueBytes = value.toByteArray(Charsets.UTF_8).size
        require(valueBytes <= MAX_VALUE_BYTES) {
            "Environment value for '$cleanKey' ($valueBytes bytes) exceeds ${MAX_VALUE_BYTES / 1024} KiB limit"
        }

        lockFor(projectId).withLock {
            val entries = readEntriesLocked(projectId).toMutableList()
            val idx = entries.indexOfFirst { it.key == cleanKey }
            val next = EnvEntry(key = cleanKey, value = value, isSecret = isSecret)
            if (idx >= 0) {
                entries[idx] = next
            } else {
                require(entries.size < MAX_ENTRIES_PER_PROJECT) {
                    "Environment variable limit ($MAX_ENTRIES_PER_PROJECT) reached for this project"
                }
                entries.add(next)
            }
            writeEntriesLocked(projectId, entries)
            next
        }
    }

    suspend fun remove(projectId: String, key: String): Boolean = withContext(Dispatchers.IO) {
        val cleanKey = normalizeKey(key)
        lockFor(projectId).withLock {
            val entries = readEntriesLocked(projectId).toMutableList()
            val removed = entries.removeAll { it.key == cleanKey }
            if (removed) {
                writeEntriesLocked(projectId, entries)
            }
            removed
        }
    }

    suspend fun clear(projectId: String) = withContext(Dispatchers.IO) {
        lockFor(projectId).withLock {
            val file = projectRepository.envFileForProject(projectId)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun lockFor(projectId: String): Mutex = projectLocks.computeIfAbsent(projectId) { Mutex() }

    private fun normalizeKey(rawKey: String): String {
        val clean = rawKey.trim()
        require(KEY_REGEX.matches(clean)) {
            "Invalid env key '$rawKey': use 1-64 chars [A-Za-z0-9_.-] starting with letter or '_'"
        }
        return clean
    }

    private fun readEntriesLocked(projectId: String): List<EnvEntry> {
        val file = runCatching { projectRepository.envFileForProject(projectId) }.getOrNull() ?: return emptyList()
        if (!file.exists() || !file.isFile) return emptyList()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("entries") ?: JSONArray()
            val out = ArrayList<EnvEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key", "").trim()
                if (!KEY_REGEX.matches(key)) continue
                val isSecret = obj.optBoolean("isSecret", true)
                val encValue = obj.optString("encValue", "")
                val value = if (encValue.isNotEmpty()) {
                    cipher.decrypt(encValue) ?: continue
                } else {
                    obj.optString("value", "")
                }
                out.add(EnvEntry(key = key, value = value, isSecret = isSecret))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun writeEntriesLocked(projectId: String, entries: List<EnvEntry>) {
        val file = projectRepository.envFileForProject(projectId)
        val sorted = entries.sortedBy { it.key.lowercase() }
        val arr = JSONArray()
        for (entry in sorted) {
            val encrypted = if (entry.isSecret) cipher.encrypt(entry.value) else null
            val obj = JSONObject()
                .put("key", entry.key)
                .put("isSecret", entry.isSecret)
            if (encrypted != null) {
                obj.put("encValue", encrypted)
            } else {
                obj.put("value", entry.value)
            }
            arr.put(obj)
        }
        val root = JSONObject()
            .put("version", ENV_SCHEMA_VERSION)
            .put("entries", arr)
        writeTextAtomicLocked(file, root.toString(2))
    }

    private fun writeTextAtomicLocked(targetFile: File, content: String) {
        targetFile.parentFile?.mkdirs()
        val tmp = File(targetFile.parentFile, ".${targetFile.name}.droidx.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    companion object {
        const val ENV_SCHEMA_VERSION = 1
        const val MAX_ENTRIES_PER_PROJECT = 128
        const val MAX_VALUE_BYTES = 16 * 1024
        private val KEY_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_.-]{0,63}$")
    }
}
