package uz.droidxscript.background

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Atomic JSON file store for scheduled `JobScheduler` job records under `<baseDir>/scheduled_jobs.json`.
 */
class ScheduledJobStore(
    private val baseDir: File,
) {
    private val storeFile = File(baseDir, FILE_NAME)
    private val lock = Any()

    fun listAll(): List<ScheduledJobRecord> {
        synchronized(lock) {
            return readLocked()
        }
    }

    fun listForProject(projectId: String): List<ScheduledJobRecord> {
        synchronized(lock) {
            return readLocked().filter { it.projectId == projectId }
        }
    }

    fun get(projectId: String, jobId: String): ScheduledJobRecord? {
        synchronized(lock) {
            return readLocked().firstOrNull { it.projectId == projectId && it.jobId == jobId }
        }
    }

    fun allocateSchedulerJobId(projectId: String, jobId: String): Int {
        synchronized(lock) {
            val all = readLocked()
            val existing = all.firstOrNull { it.projectId == projectId && it.jobId == jobId }
            if (existing != null && existing.schedulerJobId > 0) {
                return existing.schedulerJobId
            }
            val used = all.map { it.schedulerJobId }.toHashSet()
            val seed = ((projectId.hashCode() * 31 + jobId.hashCode()) and 0x7FFF_FFFF) % JOB_ID_SPAN
            var candidate = JOB_ID_MIN + seed
            while (candidate in used) {
                candidate = if (candidate + 1 >= JOB_ID_MIN + JOB_ID_SPAN) JOB_ID_MIN else candidate + 1
            }
            return candidate
        }
    }

    fun updateLastRunState(projectId: String, jobId: String, lastRunState: String) {
        synchronized(lock) {
            val all = readLocked()
            val idx = all.indexOfFirst { it.projectId == projectId && it.jobId == jobId }
            if (idx < 0) return
            val updated = all.toMutableList()
            updated[idx] = updated[idx].copy(
                lastRunState = lastRunState,
                liveState = lastRunState,
            )
            writeLocked(updated)
        }
    }

    fun put(record: ScheduledJobRecord) {
        synchronized(lock) {
            val current = readLocked()
                .filterNot { it.projectId == record.projectId && it.jobId == record.jobId }
            writeLocked(listOf(record) + current)
        }
    }

    fun remove(projectId: String, jobId: String): ScheduledJobRecord? {
        synchronized(lock) {
            val all = readLocked()
            val target = all.firstOrNull { it.projectId == projectId && it.jobId == jobId } ?: return null
            writeLocked(all.filterNot { it.projectId == projectId && it.jobId == jobId })
            return target
        }
    }

    fun removeAllForProject(projectId: String): List<ScheduledJobRecord> {
        synchronized(lock) {
            val all = readLocked()
            val removed = all.filter { it.projectId == projectId }
            if (removed.isNotEmpty()) {
                writeLocked(all.filterNot { it.projectId == projectId })
            }
            return removed
        }
    }

    private fun readLocked(): List<ScheduledJobRecord> {
        if (!storeFile.exists() || !storeFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(storeFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("jobs") ?: JSONArray()
            val out = ArrayList<ScheduledJobRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                out.add(ScheduledJobRecord.fromJson(obj))
            }
            out.sortedByDescending { it.createdAtMs }
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(records: List<ScheduledJobRecord>) {
        baseDir.mkdirs()
        val arr = JSONArray()
        for (item in records) {
            arr.put(item.toJson())
        }
        val payload = JSONObject()
            .put("version", 1)
            .put("jobs", arr)
            .toString(2)
        val tmp = File(baseDir, ".$FILE_NAME.droidx.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(payload.toByteArray(Charsets.UTF_8))
                fos.flush()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    storeFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), storeFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    companion object {
        const val FILE_NAME = "scheduled_jobs.json"
        private const val JOB_ID_MIN = 20_000
        private const val JOB_ID_SPAN = 900_000
    }
}
