package uz.droidxscript.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uz.droidxscript.MainApplication
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.runtime.RuntimeSnapshot
import uz.droidxscript.runtime.RuntimeStatus
import uz.droidxscript.scripts.ScriptMetadata
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.ScriptStorageStore

/**
 * UI state describing the active script workspace and editor save status.
 */
data class WorkspaceUiState(
    val scripts: List<ScriptMetadata> = emptyList(),
    val activeScriptId: String = ScriptRepository.MAIN_SCRIPT_ID,
    val activeScriptName: String = ScriptRepository.MAIN_SCRIPT_FILE_NAME,
    val isActiveScriptDefault: Boolean = true,
    val isDirty: Boolean = false,
    val isSwitchingScript: Boolean = false,
    val feedbackMessage: String? = null,
)

/**
 * State holder connecting the minimal Compose screen to [RuntimeManager], [ScriptRepository],
 * and [ScriptStorageStore].
 */
class MainViewModel(
    private val runtimeManager: RuntimeManager,
    private val scriptRepository: ScriptRepository,
    private val scriptStorageStore: ScriptStorageStore,
    private val reflectionRuntime: ReflectionRuntime? = null,
    private val onPersistReflectionMode: (ReflectionAccessMode) -> Unit = {},
) : ViewModel() {

    private val _editorText = MutableStateFlow("")
    val editorText: StateFlow<String> = _editorText.asStateFlow()

    private val _workspaceState = MutableStateFlow(WorkspaceUiState())
    val workspaceState: StateFlow<WorkspaceUiState> = _workspaceState.asStateFlow()

    private val _dialogState = MutableStateFlow<ScriptDialogState>(ScriptDialogState.None)
    val dialogState: StateFlow<ScriptDialogState> = _dialogState.asStateFlow()

    private val _reflectionAccessMode = MutableStateFlow(
        reflectionRuntime?.accessMode ?: ReflectionAccessMode.FULL_HOST_ACCESS
    )
    val reflectionAccessMode: StateFlow<ReflectionAccessMode> = _reflectionAccessMode.asStateFlow()

    val runtimeSnapshot: StateFlow<RuntimeSnapshot> = runtimeManager.snapshot
    val consoleEntries: StateFlow<List<ConsoleEntry>> = runtimeManager.consoleEntries

    private val workspaceMutex = Mutex()
    private var lastSavedText: String = ""
    private var loadedInitialScript = false
    private var userEditedBeforeLoad = false
    private var autosaveJob: Job? = null

    init {
        viewModelScope.launch {
            workspaceMutex.withLock {
                val scripts = runCatching { scriptRepository.listScripts() }.getOrElse { emptyList() }
                val initialScript = scripts.firstOrNull { it.id == ScriptRepository.MAIN_SCRIPT_ID }
                    ?: scripts.firstOrNull()
                val targetId = initialScript?.id ?: ScriptRepository.MAIN_SCRIPT_ID
                val loaded = runCatching { scriptRepository.loadScript(targetId) }
                    .getOrDefault(ScriptRepository.DEFAULT_SCRIPT)

                if (!userEditedBeforeLoad) {
                    _editorText.value = loaded
                    lastSavedText = loaded
                } else {
                    lastSavedText = loaded
                }
                loadedInitialScript = true
                _workspaceState.value = WorkspaceUiState(
                    scripts = scripts,
                    activeScriptId = targetId,
                    activeScriptName = initialScript?.name ?: ScriptRepository.MAIN_SCRIPT_FILE_NAME,
                    isActiveScriptDefault = initialScript?.isDefault ?: true,
                    isDirty = _editorText.value != lastSavedText,
                )
            }
        }
        viewModelScope.launch {
            runtimeManager.initialize()
        }
    }

    fun onCodeChanged(newCode: String) {
        userEditedBeforeLoad = true
        _editorText.value = newCode
        val dirty = newCode != lastSavedText
        _workspaceState.update {
            it.copy(
                isDirty = dirty,
                feedbackMessage = null,
            )
        }
        autosaveJob?.cancel()
        if (dirty) {
            val targetId = _workspaceState.value.activeScriptId
            autosaveJob = viewModelScope.launch {
                delay(AUTOSAVE_DEBOUNCE_MS)
                persistIfCurrent(targetId = targetId, expectedCode = newCode)
            }
        } else {
            autosaveJob = null
        }
    }

    fun runScript() {
        val code = _editorText.value
        viewModelScope.launch {
            runtimeManager.executeScript(code)
        }
    }

    fun saveScript() {
        viewModelScope.launch {
            workspaceMutex.withLock {
                autosaveJob?.cancel()
                autosaveJob = null
                val targetId = _workspaceState.value.activeScriptId
                val targetName = _workspaceState.value.activeScriptName
                val code = _editorText.value
                runCatching {
                    withContext(NonCancellable) {
                        scriptRepository.saveScript(targetId, code)
                    }
                }.onSuccess { saved ->
                    if (saved) {
                        lastSavedText = code
                        val updatedList = runCatching { scriptRepository.listScripts() }
                            .getOrDefault(_workspaceState.value.scripts)
                        val activeMeta = updatedList.firstOrNull { it.id == targetId }
                        _workspaceState.update {
                            it.copy(
                                scripts = updatedList,
                                activeScriptName = activeMeta?.name ?: targetName,
                                isDirty = _editorText.value != code,
                                feedbackMessage = "Saved ${activeMeta?.name ?: targetName}",
                            )
                        }
                    }
                }.onFailure { err ->
                    _workspaceState.update {
                        it.copy(feedbackMessage = "Save failed: ${err.message}")
                    }
                }
            }
        }
    }

    fun flushSaveAsync() {
        if (!loadedInitialScript || _editorText.value == lastSavedText) {
            return
        }
        viewModelScope.launch {
            workspaceMutex.withLock {
                flushPendingSaveLocked()
            }
        }
    }

    fun selectScript(scriptId: String) {
        if (scriptId == _workspaceState.value.activeScriptId &&
            runtimeSnapshot.value.activeScriptId == scriptId
        ) {
            return
        }
        if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
            _workspaceState.update {
                it.copy(feedbackMessage = "Stop execution before switching scripts")
            }
            return
        }

        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitchingScript = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) {
                        return@withLock
                    }
                    if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
                        _workspaceState.update {
                            it.copy(feedbackMessage = "Stop execution before switching scripts")
                        }
                        return@withLock
                    }

                    val scripts = scriptRepository.listScripts()
                    val targetMeta = scripts.firstOrNull { it.id == scriptId }
                        ?: throw NoSuchElementException("Script not found: $scriptId")
                    val code = scriptRepository.loadScript(scriptId)

                    val switched = runtimeManager.selectScript(scriptId, targetMeta.name)
                    if (!switched) {
                        _workspaceState.update {
                            it.copy(feedbackMessage = "Stop execution before switching scripts")
                        }
                        return@withLock
                    }

                    lastSavedText = code
                    userEditedBeforeLoad = false
                    _editorText.value = code
                    _workspaceState.update {
                        it.copy(
                            scripts = scripts,
                            activeScriptId = targetMeta.id,
                            activeScriptName = targetMeta.name,
                            isActiveScriptDefault = targetMeta.isDefault,
                            isDirty = false,
                            feedbackMessage = null,
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _workspaceState.update {
                        it.copy(feedbackMessage = "Failed opening script: ${t.message}")
                    }
                } finally {
                    _workspaceState.update { it.copy(isSwitchingScript = false) }
                }
            }
        }
    }

    fun openCreateDialog() {
        _dialogState.value = ScriptDialogState.Create()
    }

    fun openRenameDialog() {
        val state = _workspaceState.value
        val activeMeta = state.scripts.firstOrNull { it.id == state.activeScriptId } ?: return
        _dialogState.value = ScriptDialogState.Rename(script = activeMeta)
    }

    fun openDeleteDialog() {
        val state = _workspaceState.value
        val activeMeta = state.scripts.firstOrNull { it.id == state.activeScriptId } ?: return
        if (activeMeta.isDefault || activeMeta.id == ScriptRepository.MAIN_SCRIPT_ID) {
            _workspaceState.update {
                it.copy(feedbackMessage = "Default script main.js cannot be deleted")
            }
            return
        }
        _dialogState.value = ScriptDialogState.Delete(script = activeMeta)
    }

    fun dismissDialog() {
        _dialogState.value = ScriptDialogState.None
    }

    fun createScript(name: String) {
        if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
            _dialogState.value = ScriptDialogState.Create(error = "Stop execution before creating a script")
            return
        }

        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitchingScript = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) {
                        return@withLock
                    }
                    if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
                        _dialogState.value = ScriptDialogState.Create(
                            error = "Stop execution before creating a script"
                        )
                        return@withLock
                    }

                    val created = scriptRepository.createScript(name)
                    val switched = runtimeManager.selectScript(created.id, created.name)
                    val updatedList = scriptRepository.listScripts()

                    if (!switched) {
                        _dialogState.value = ScriptDialogState.Create(
                            error = "Stop execution before switching to new script"
                        )
                        _workspaceState.update { it.copy(scripts = updatedList) }
                        return@withLock
                    }

                    val initialCode = ScriptRepository.DEFAULT_NEW_SCRIPT
                    lastSavedText = initialCode
                    userEditedBeforeLoad = false
                    _editorText.value = initialCode
                    _dialogState.value = ScriptDialogState.None
                    _workspaceState.update {
                        it.copy(
                            scripts = updatedList,
                            activeScriptId = created.id,
                            activeScriptName = created.name,
                            isActiveScriptDefault = created.isDefault,
                            isDirty = false,
                            feedbackMessage = "Created ${created.name}",
                        )
                    }
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = ScriptDialogState.Create(error = e.message ?: "Invalid script name")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = ScriptDialogState.Create(
                        error = t.message ?: "Failed to create script"
                    )
                } finally {
                    _workspaceState.update { it.copy(isSwitchingScript = false) }
                }
            }
        }
    }

    fun renameActiveScript(newName: String) {
        val activeMeta = currentActiveMetadata() ?: return
        viewModelScope.launch {
            workspaceMutex.withLock {
                try {
                    val renamed = scriptRepository.renameScript(activeMeta.id, newName)
                    val updatedList = scriptRepository.listScripts()
                    _dialogState.value = ScriptDialogState.None
                    _workspaceState.update {
                        it.copy(
                            scripts = updatedList,
                            activeScriptName = renamed.name,
                            feedbackMessage = "Renamed to ${renamed.name}",
                        )
                    }
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = ScriptDialogState.Rename(
                        script = activeMeta,
                        error = e.message ?: "Invalid script name",
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = ScriptDialogState.Rename(
                        script = activeMeta,
                        error = t.message ?: "Rename failed",
                    )
                }
            }
        }
    }

    fun deleteActiveScript() {
        val target = currentActiveMetadata() ?: return
        if (target.isDefault || target.id == ScriptRepository.MAIN_SCRIPT_ID) {
            _dialogState.value = ScriptDialogState.Delete(
                script = target,
                error = "Default script main.js cannot be deleted",
            )
            return
        }
        if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
            _dialogState.value = ScriptDialogState.Delete(
                script = target,
                error = "Stop execution before deleting a script",
            )
            return
        }

        viewModelScope.launch {
            workspaceMutex.withLock {
                autosaveJob?.cancel()
                autosaveJob = null
                _workspaceState.update { it.copy(isSwitchingScript = true, feedbackMessage = null) }
                try {
                    val switched = runtimeManager.selectScript(
                        scriptId = ScriptRepository.MAIN_SCRIPT_ID,
                        scriptName = ScriptRepository.MAIN_SCRIPT_FILE_NAME,
                    )
                    if (!switched) {
                        _dialogState.value = ScriptDialogState.Delete(
                            script = target,
                            error = "Stop execution before deleting a script",
                        )
                        return@withLock
                    }

                    withContext(NonCancellable) {
                        scriptStorageStore.deleteStorage(target.id)
                        scriptRepository.deleteScript(target.id)
                    }

                    val updatedList = scriptRepository.listScripts()
                    val mainMeta = updatedList.firstOrNull { it.id == ScriptRepository.MAIN_SCRIPT_ID }
                    val mainId = mainMeta?.id ?: ScriptRepository.MAIN_SCRIPT_ID
                    val mainCode = scriptRepository.loadScript(mainId)

                    lastSavedText = mainCode
                    userEditedBeforeLoad = false
                    _editorText.value = mainCode
                    _dialogState.value = ScriptDialogState.None
                    _workspaceState.update {
                        it.copy(
                            scripts = updatedList,
                            activeScriptId = mainId,
                            activeScriptName = mainMeta?.name ?: ScriptRepository.MAIN_SCRIPT_FILE_NAME,
                            isActiveScriptDefault = mainMeta?.isDefault ?: true,
                            isDirty = false,
                            feedbackMessage = "Deleted ${target.name}",
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = ScriptDialogState.Delete(
                        script = target,
                        error = t.message ?: "Delete failed",
                    )
                } finally {
                    _workspaceState.update { it.copy(isSwitchingScript = false) }
                }
            }
        }
    }

    fun stopExecution() {
        viewModelScope.launch {
            runtimeManager.stopExecution()
        }
    }

    fun restartRuntime() {
        viewModelScope.launch {
            runtimeManager.restart()
        }
    }

    fun clearConsole() {
        runtimeManager.clearConsole()
    }

    fun setFeedbackMessage(message: String?) {
        _workspaceState.update { it.copy(feedbackMessage = message) }
    }

    fun toggleReflectionAccessMode() {
        val next = when (_reflectionAccessMode.value) {
            ReflectionAccessMode.FULL_HOST_ACCESS -> ReflectionAccessMode.STRICT
            ReflectionAccessMode.STRICT -> ReflectionAccessMode.FULL_HOST_ACCESS
        }
        setReflectionAccessMode(next)
    }

    fun setReflectionAccessMode(mode: ReflectionAccessMode) {
        reflectionRuntime?.setAccessMode(mode)
        onPersistReflectionMode(mode)
        _reflectionAccessMode.value = mode
        val label = when (mode) {
            ReflectionAccessMode.FULL_HOST_ACCESS -> "FULL_HOST_ACCESS"
            ReflectionAccessMode.STRICT -> "STRICT (allowlist)"
        }
        _workspaceState.update {
            it.copy(feedbackMessage = "Reflection mode: $label")
        }
    }

    fun importScript(
        suggestedName: String,
        content: String,
    ) {
        if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
            _workspaceState.update {
                it.copy(feedbackMessage = "Stop execution before importing a script")
            }
            return
        }

        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitchingScript = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) {
                        return@withLock
                    }
                    if (runtimeSnapshot.value.status == RuntimeStatus.EXECUTING) {
                        _workspaceState.update {
                            it.copy(feedbackMessage = "Stop execution before importing a script")
                        }
                        return@withLock
                    }

                    val created = withContext(NonCancellable) {
                        scriptRepository.importScript(suggestedName = suggestedName, content = content)
                    }
                    val switched = runtimeManager.selectScript(created.id, created.name)
                    val updatedList = scriptRepository.listScripts()

                    if (!switched) {
                        _workspaceState.update {
                            it.copy(
                                scripts = updatedList,
                                feedbackMessage = "Stop execution before switching to imported script",
                            )
                        }
                        return@withLock
                    }

                    lastSavedText = content
                    userEditedBeforeLoad = false
                    _editorText.value = content
                    _workspaceState.update {
                        it.copy(
                            scripts = updatedList,
                            activeScriptId = created.id,
                            activeScriptName = created.name,
                            isActiveScriptDefault = created.isDefault,
                            isDirty = false,
                            feedbackMessage = "Imported ${created.name}",
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _workspaceState.update {
                        it.copy(feedbackMessage = "Import failed: ${t.message}")
                    }
                } finally {
                    _workspaceState.update { it.copy(isSwitchingScript = false) }
                }
            }
        }
    }

    private fun currentActiveMetadata(): ScriptMetadata? {
        val state = _workspaceState.value
        return state.scripts.firstOrNull { it.id == state.activeScriptId }
    }

    private suspend fun persistIfCurrent(
        targetId: String,
        expectedCode: String,
    ) {
        workspaceMutex.withLock {
            if (!loadedInitialScript) return
            if (_workspaceState.value.activeScriptId != targetId) return
            if (_editorText.value != expectedCode) return
            if (expectedCode == lastSavedText) {
                _workspaceState.update { it.copy(isDirty = false) }
                return
            }

            val saved = runCatching {
                withContext(NonCancellable) {
                    scriptRepository.saveScript(targetId, expectedCode)
                }
            }.getOrElse { err ->
                _workspaceState.update {
                    it.copy(feedbackMessage = "Autosave failed: ${err.message}")
                }
                return
            }

            if (!saved) {
                return
            }

            if (_workspaceState.value.activeScriptId == targetId) {
                lastSavedText = expectedCode
                val updatedList = runCatching { scriptRepository.listScripts() }
                    .getOrDefault(_workspaceState.value.scripts)
                _workspaceState.update {
                    it.copy(
                        scripts = updatedList,
                        isDirty = _editorText.value != expectedCode,
                    )
                }
            }
        }
    }

    private suspend fun flushPendingSaveLocked(): Boolean {
        autosaveJob?.cancel()
        autosaveJob = null
        if (!loadedInitialScript) return true
        val currentId = _workspaceState.value.activeScriptId
        val currentCode = _editorText.value
        if (currentCode == lastSavedText) {
            _workspaceState.update { it.copy(isDirty = false) }
            return true
        }
        val saved = runCatching {
            withContext(NonCancellable) {
                scriptRepository.saveScript(currentId, currentCode)
            }
        }.getOrElse { err ->
            _workspaceState.update {
                it.copy(feedbackMessage = "Save failed: ${err.message}")
            }
            return false
        }
        if (saved && _workspaceState.value.activeScriptId == currentId) {
            lastSavedText = currentCode
            _workspaceState.update {
                it.copy(isDirty = _editorText.value != currentCode)
            }
        }
        return true
    }

    companion object {
        const val AUTOSAVE_DEBOUNCE_MS = 800L

        fun factory(application: MainApplication): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(
                        runtimeManager = application.runtimeManager,
                        scriptRepository = application.scriptRepository,
                        scriptStorageStore = application.scriptStorageStore,
                        reflectionRuntime = application.reflectionRuntime,
                        onPersistReflectionMode = application::persistReflectionAccessMode,
                    ) as T
                }
            }
        }
    }
}
