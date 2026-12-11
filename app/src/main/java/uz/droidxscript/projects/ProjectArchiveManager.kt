package uz.droidxscript.projects

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Imports, exports, and prepares shareable `.zip` archives for complete DroidXScript projects
 * (`project.json`, `policy.json`, `src/`, and `data/`), with zip-slip and size-bomb guards.
 */
class ProjectArchiveManager(
    private val projectRepository: ProjectRepository,
    private val envStore: ProjectEnvStore = ProjectEnvStore(projectRepository),
) {
    suspend fun exportProjectToZip(
        projectId: String,
        outputStream: OutputStream,
        includeSecrets: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val (meta, policy) = projectRepository.snapshotForArchive(projectId)
        val srcEntries = projectRepository.listFiles(projectId, ProjectFileArea.SRC)
        val dataEntries = projectRepository.listFiles(projectId, ProjectFileArea.DATA)

        var totalBytes = 0L
        ZipOutputStream(outputStream.buffered()).use { zip ->
            writeZipEntry(
                zip = zip,
                entryName = ProjectRepository.PROJECT_META_FILE,
                bytes = meta.toJson().toString(2).toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(
                zip = zip,
                entryName = ProjectRepository.POLICY_FILE,
                bytes = policy.toJson().toString(2).toByteArray(Charsets.UTF_8),
            )
            if (includeSecrets) {
                val envEntries = envStore.listEntries(projectId)
                if (envEntries.isNotEmpty()) {
                    val arr = JSONArray()
                    for (entry in envEntries) {
                        arr.put(
                            JSONObject()
                                .put("key", entry.key)
                                .put("value", entry.value)
                                .put("isSecret", entry.isSecret)
                        )
                    }
                    val envBytes = JSONObject()
                        .put("version", ProjectEnvStore.ENV_SCHEMA_VERSION)
                        .put("entries", arr)
                        .toString(2)
                        .toByteArray(Charsets.UTF_8)
                    if (envBytes.size <= ProjectRepository.MAX_PROJECT_FILE_BYTES) {
                        writeZipEntry(zip, ProjectRepository.ENV_FILE, envBytes)
                    }
                }
            }

            for (entry in srcEntries) {
                val bytes = projectRepository.readFileBytes(projectId, ProjectFileArea.SRC, entry.relativePath)
                totalBytes += bytes.size
                require(totalBytes <= MAX_ARCHIVE_TOTAL_BYTES) {
                    "Project archive exceeds ${MAX_ARCHIVE_TOTAL_BYTES / (1024 * 1024)} MiB export limit"
                }
                writeZipEntry(zip, "${ProjectFileArea.SRC.dirName}/${entry.relativePath}", bytes)
            }

            for (entry in dataEntries) {
                val bytes = projectRepository.readFileBytes(projectId, ProjectFileArea.DATA, entry.relativePath)
                totalBytes += bytes.size
                require(totalBytes <= MAX_ARCHIVE_TOTAL_BYTES) {
                    "Project archive exceeds ${MAX_ARCHIVE_TOTAL_BYTES / (1024 * 1024)} MiB export limit"
                }
                writeZipEntry(zip, "${ProjectFileArea.DATA.dirName}/${entry.relativePath}", bytes)
            }
            zip.finish()
        }
    }

    suspend fun exportProjectToCacheFile(
        projectId: String,
        cacheDir: File,
    ): File = withContext(Dispatchers.IO) {
        val meta = projectRepository.getProject(projectId)
        val shareDir = File(cacheDir, SHARED_PROJECTS_CACHE_DIR).apply { mkdirs() }
        shareDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name.endsWith(".zip")) {
                old.delete()
            }
        }
        val safeName = meta.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "project" }
        val outFile = File(shareDir, "$safeName.droidx.zip")
        FileOutputStream(outFile).use { fos ->
            exportProjectToZip(projectId, fos)
            fos.flush()
        }
        outFile
    }

    suspend fun importProjectFromZip(
        inputStream: InputStream,
        fallbackName: String = "Imported Project",
    ): ProjectMetadata = withContext(Dispatchers.IO) {
        var metaJson: JSONObject? = null
        var policyJson: JSONObject? = null
        var envJson: JSONObject? = null
        val srcFiles = LinkedHashMap<String, ByteArray>()
        val dataFiles = LinkedHashMap<String, ByteArray>()

        var entryCount = 0
        var totalExtractedBytes = 0L

        ZipInputStream(inputStream.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    entryCount++
                    require(entryCount <= MAX_ARCHIVE_ENTRIES) {
                        "Archive exceeds maximum entry count ($MAX_ARCHIVE_ENTRIES)"
                    }

                    val normalizedName = sanitizeArchivePath(entry.name)
                    val bytes = readBoundedZipEntryBytes(
                        zip = zip,
                        maxFileBytes = ProjectRepository.MAX_PROJECT_FILE_BYTES,
                        remainingTotal = MAX_ARCHIVE_TOTAL_BYTES - totalExtractedBytes,
                    )
                    totalExtractedBytes += bytes.size

                    when {
                        normalizedName == ProjectRepository.PROJECT_META_FILE -> {
                            metaJson = JSONObject(bytes.toString(Charsets.UTF_8))
                        }
                        normalizedName == ProjectRepository.POLICY_FILE -> {
                            policyJson = JSONObject(bytes.toString(Charsets.UTF_8))
                        }
                        normalizedName == ProjectRepository.ENV_FILE -> {
                            envJson = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull()
                        }
                        normalizedName.startsWith("${ProjectFileArea.SRC.dirName}/") -> {
                            val rel = normalizedName.removePrefix("${ProjectFileArea.SRC.dirName}/")
                            srcFiles[rel] = bytes
                        }
                        normalizedName.startsWith("${ProjectFileArea.DATA.dirName}/") -> {
                            val rel = normalizedName.removePrefix("${ProjectFileArea.DATA.dirName}/")
                            dataFiles[rel] = bytes
                        }
                    }
                } finally {
                    zip.closeEntry()
                }
            }
        }

        require(entryCount > 0) { "Selected ZIP archive is empty" }
        val parsedName = metaJson?.optString("name", "")?.takeIf { it.isNotBlank() }
            ?: fallbackName.removeSuffix(".droidx.zip").removeSuffix(".zip").ifBlank { "Imported Project" }
        val entryPoint = metaJson?.optString("entryPoint", ProjectMetadata.DEFAULT_ENTRY_POINT)
            ?.takeIf { it.isNotBlank() } ?: ProjectMetadata.DEFAULT_ENTRY_POINT
        val keepAlive = metaJson?.optBoolean("keepAlive", false) ?: false
        val autoStartOnBoot = metaJson?.optBoolean("autoStartOnBoot", false) ?: false
        val wakeLock = metaJson?.optBoolean("wakeLock", false) ?: false
        val restartOnCrash = metaJson?.optBoolean("restartOnCrash", false) ?: false
        val policy = ProjectPolicy.fromJson(policyJson)

        val imported = projectRepository.createImportedProject(
            preferredName = parsedName,
            entryPoint = entryPoint,
            keepAlive = keepAlive,
            autoStartOnBoot = autoStartOnBoot,
            wakeLock = wakeLock,
            restartOnCrash = restartOnCrash,
            policy = policy,
            srcFiles = srcFiles,
            dataFiles = dataFiles,
        )
        val envArray = envJson?.optJSONArray("entries")
        if (envArray != null) {
            for (i in 0 until envArray.length()) {
                val item = envArray.optJSONObject(i) ?: continue
                val key = item.optString("key", "").trim()
                if (key.isEmpty()) continue
                val value = item.optString("value", "")
                val isSecret = item.optBoolean("isSecret", true)
                runCatching { envStore.set(imported.id, key, value, isSecret = isSecret) }
            }
        }
        imported
    }

    private fun writeZipEntry(zip: ZipOutputStream, entryName: String, bytes: ByteArray) {
        val entry = ZipEntry(entryName)
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun sanitizeArchivePath(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Empty archive entry name" }
        require('\u0000' !in trimmed && '\\' !in trimmed && !trimmed.startsWith("/")) {
            "Unsafe archive entry path: $raw"
        }
        val segments = trimmed.split('/')
        val clean = ArrayList<String>(segments.size)
        for (seg in segments) {
            when {
                seg.isEmpty() || seg == "." -> throw IllegalArgumentException("Invalid archive path: $raw")
                seg == ".." -> throw IllegalArgumentException("Zip-slip path traversal blocked: $raw")
                seg.startsWith(".") -> throw IllegalArgumentException("Hidden dot entry blocked: $raw")
                else -> clean.add(seg)
            }
        }
        require(clean.isNotEmpty()) { "Invalid archive path: $raw" }
        return clean.joinToString("/")
    }

    private fun readBoundedZipEntryBytes(
        zip: InputStream,
        maxFileBytes: Int,
        remainingTotal: Long,
    ): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var entryTotal = 0L
        while (true) {
            val read = zip.read(buffer)
            if (read <= 0) break
            entryTotal += read
            require(entryTotal <= maxFileBytes) {
                "Archive entry exceeds ${maxFileBytes / 1024} KiB limit"
            }
            require(entryTotal <= remainingTotal) {
                "Archive extracted content exceeds ${MAX_ARCHIVE_TOTAL_BYTES / (1024 * 1024)} MiB limit"
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val SHARED_PROJECTS_CACHE_DIR = "shared_projects"
        const val MAX_ARCHIVE_ENTRIES = 256
        const val MAX_ARCHIVE_TOTAL_BYTES = 16L * 1024 * 1024
    }
}
