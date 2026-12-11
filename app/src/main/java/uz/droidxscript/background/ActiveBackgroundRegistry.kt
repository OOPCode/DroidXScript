package uz.droidxscript.background

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight persistence tracking active background project IDs across `START_STICKY`
 * foreground service restarts after OS process kills.
 */
class ActiveBackgroundRegistry(
    private val prefs: SharedPreferences? = null,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val lock = Any()
    private val inMemoryFallback = LinkedHashSet<String>()

    fun addActiveProject(projectId: String) {
        synchronized(lock) {
            val next = getActiveProjectIds().toMutableSet().apply { add(projectId) }
            persistLocked(next)
        }
    }

    fun removeActiveProject(projectId: String) {
        synchronized(lock) {
            val next = getActiveProjectIds().toMutableSet().apply { remove(projectId) }
            persistLocked(next)
        }
    }

    fun getActiveProjectIds(): Set<String> {
        synchronized(lock) {
            val p = prefs ?: return inMemoryFallback.toSet()
            return p.getStringSet(KEY_ACTIVE_PROJECTS, emptySet())?.toSet() ?: emptySet()
        }
    }

    fun clear() {
        synchronized(lock) {
            persistLocked(emptySet())
        }
    }

    private fun persistLocked(ids: Set<String>) {
        inMemoryFallback.clear()
        inMemoryFallback.addAll(ids)
        prefs?.edit()?.putStringSet(KEY_ACTIVE_PROJECTS, HashSet(ids))?.commit()
    }

    companion object {
        const val PREFS_NAME = "droidx_bg_registry"
        private const val KEY_ACTIVE_PROJECTS = "active_project_ids"
    }
}
