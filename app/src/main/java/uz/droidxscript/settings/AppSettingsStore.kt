package uz.droidxscript.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionAccessMode

/**
 * Global runtime configuration persisted across launches.
 */
data class AppSettings(
    val maxConcurrentBackgroundIsolates: Int = DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES,
    val backgroundHeapMb: Int = DEFAULT_BACKGROUND_HEAP_MB,
    val interactiveHeapMb: Int = DEFAULT_INTERACTIVE_HEAP_MB,
    val defaultReflectionMode: ReflectionAccessMode = ReflectionAccessMode.FULL_HOST_ACCESS,
    val quickTileProjectId: String = ProjectRepository.DEFAULT_PROJECT_ID,
) {
    companion object {
        const val MIN_CONCURRENT_BACKGROUND_ISOLATES = 1
        const val MAX_CONCURRENT_BACKGROUND_ISOLATES = 8
        const val DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES = 4

        const val MIN_BACKGROUND_HEAP_MB = 16
        const val MAX_BACKGROUND_HEAP_MB = 128
        const val DEFAULT_BACKGROUND_HEAP_MB = 32

        const val MIN_INTERACTIVE_HEAP_MB = 32
        const val MAX_INTERACTIVE_HEAP_MB = 256
        const val DEFAULT_INTERACTIVE_HEAP_MB = 64
    }
}

/**
 * SharedPreferences-backed store for process-wide runtime settings.
 */
class AppSettingsStore(
    private val prefs: SharedPreferences? = null,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val _settings = MutableStateFlow(loadInitial())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        val raw = transform(_settings.value)
        val clamped = clamp(raw)
        _settings.value = clamped
        persist(clamped)
        return clamped
    }

    fun setMaxConcurrentBackgroundIsolates(count: Int) {
        update { it.copy(maxConcurrentBackgroundIsolates = count) }
    }

    fun setBackgroundHeapMb(mb: Int) {
        update { it.copy(backgroundHeapMb = mb) }
    }

    fun setInteractiveHeapMb(mb: Int) {
        update { it.copy(interactiveHeapMb = mb) }
    }

    fun setDefaultReflectionMode(mode: ReflectionAccessMode) {
        update { it.copy(defaultReflectionMode = mode) }
    }

    fun setQuickTileProjectId(projectId: String) {
        val clean = projectId.trim().ifEmpty { ProjectRepository.DEFAULT_PROJECT_ID }
        update { it.copy(quickTileProjectId = clean) }
    }

    private fun loadInitial(): AppSettings {
        val p = prefs ?: return AppSettings()
        val modeRaw = p.getString(KEY_REFLECTION_ACCESS_MODE, null)
        val mode = modeRaw?.let { runCatching { ReflectionAccessMode.valueOf(it) }.getOrNull() }
            ?: ReflectionAccessMode.FULL_HOST_ACCESS
        return clamp(
            AppSettings(
                maxConcurrentBackgroundIsolates = p.getInt(
                    KEY_MAX_BG_ISOLATES,
                    AppSettings.DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES,
                ),
                backgroundHeapMb = p.getInt(KEY_BG_HEAP_MB, AppSettings.DEFAULT_BACKGROUND_HEAP_MB),
                interactiveHeapMb = p.getInt(KEY_INTERACTIVE_HEAP_MB, AppSettings.DEFAULT_INTERACTIVE_HEAP_MB),
                defaultReflectionMode = mode,
                quickTileProjectId = p.getString(KEY_QUICK_TILE_PROJECT_ID, ProjectRepository.DEFAULT_PROJECT_ID)
                    ?.ifBlank { ProjectRepository.DEFAULT_PROJECT_ID }
                    ?: ProjectRepository.DEFAULT_PROJECT_ID,
            )
        )
    }

    private fun persist(value: AppSettings) {
        prefs?.edit()
            ?.putInt(KEY_MAX_BG_ISOLATES, value.maxConcurrentBackgroundIsolates)
            ?.putInt(KEY_BG_HEAP_MB, value.backgroundHeapMb)
            ?.putInt(KEY_INTERACTIVE_HEAP_MB, value.interactiveHeapMb)
            ?.putString(KEY_REFLECTION_ACCESS_MODE, value.defaultReflectionMode.name)
            ?.putString(KEY_QUICK_TILE_PROJECT_ID, value.quickTileProjectId)
            ?.apply()
    }

    private fun clamp(value: AppSettings): AppSettings = value.copy(
        maxConcurrentBackgroundIsolates = value.maxConcurrentBackgroundIsolates.coerceIn(
            AppSettings.MIN_CONCURRENT_BACKGROUND_ISOLATES,
            AppSettings.MAX_CONCURRENT_BACKGROUND_ISOLATES,
        ),
        backgroundHeapMb = value.backgroundHeapMb.coerceIn(
            AppSettings.MIN_BACKGROUND_HEAP_MB,
            AppSettings.MAX_BACKGROUND_HEAP_MB,
        ),
        interactiveHeapMb = value.interactiveHeapMb.coerceIn(
            AppSettings.MIN_INTERACTIVE_HEAP_MB,
            AppSettings.MAX_INTERACTIVE_HEAP_MB,
        ),
    )

    companion object {
        const val PREFS_NAME = "droidx_settings"
        const val KEY_REFLECTION_ACCESS_MODE = "reflection_access_mode"
        const val KEY_MAX_BG_ISOLATES = "max_concurrent_background_isolates"
        const val KEY_BG_HEAP_MB = "background_heap_mb"
        const val KEY_INTERACTIVE_HEAP_MB = "interactive_heap_mb"
        const val KEY_QUICK_TILE_PROJECT_ID = "quick_tile_project_id"
    }
}
