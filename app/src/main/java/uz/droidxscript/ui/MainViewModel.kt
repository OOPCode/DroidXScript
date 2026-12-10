package uz.droidxscript.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uz.droidxscript.MainApplication
import uz.droidxscript.projects.BridgeCapability
import uz.droidxscript.projects.CustomStrictAllowlist
import uz.droidxscript.projects.ProjectArchiveManager
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectFileEntry
import uz.droidxscript.projects.ProjectMetadata
import uz.droidxscript.projects.ProjectPolicy
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.projects.StrictAllowlistCategory
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.ProjectRuntimeManager
import uz.droidxscript.runtime.RuntimeCapabilities
import uz.droidxscript.runtime.RuntimeSnapshot
import uz.droidxscript.runtime.RuntimeStatus
import uz.droidxscript.runtime.SandboxProvider
import uz.droidxscript.settings.AppSettings
import uz.droidxscript.settings.AppSettingsStore
import uz.droidxscript.storage.ScriptStorageStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream

enum class AppSection(val title: String) {
    PROJECTS("Projects"),
    REPL("REPL"),
    SETTINGS("Settings"),
}

enum class ProjectTab(val label: String) {
    EDITOR("Editor"),
    CONSOLE("Console"),
    POLICY("Policy"),
    FILES("Files"),
}

data class ProjectWorkspaceUiState(
    val projects: List<ProjectMetadata> = emptyList(),
    val activeProjectId: String = ProjectRepository.DEFAULT_PROJECT_ID,
    val activeProjectName: String = ProjectRepository.DEFAULT_PROJECT_NAME,
    val activeEntryPoint: String = ProjectMetadata.DEFAULT_ENTRY_POINT,
    val isActiveProjectDefault: Boolean = true,
    val activePolicy: ProjectPolicy = ProjectPolicy(),
    val srcFiles: List<ProjectFileEntry> = emptyList(),
    val dataFiles: List<ProjectFileEntry> = emptyList(),
    val activeFileArea: ProjectFileArea = ProjectFileArea.SRC,
    val activeFilePath: String = ProjectMetadata.DEFAULT_ENTRY_POINT,
    val isActiveFileTextEditable: Boolean = true,
    val isDirty: Boolean = false,
    val isSwitching: Boolean = false,
    val feedbackMessage: String? = null,
)

/**
 * Coordinates independent Project workspaces, per-project policies, dedicated REPL state,
 * global runtime settings, and archive import/export with per-project console isolation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val projectRuntimeManager: ProjectRuntimeManager,
    private val projectRepository: ProjectRepository,
    private val projectArchiveManager: ProjectArchiveManager,
    private val scriptStorageStore: ScriptStorageStore,
    private val appSettingsStore: AppSettingsStore,
    private val sandboxProvider: SandboxProvider,
) : ViewModel() {

    private val _activeSection = MutableStateFlow(AppSection.PROJECTS)
    val activeSection: StateFlow<AppSection> = _activeSection.asStateFlow()

    private val _activeProjectTab = MutableStateFlow(ProjectTab.EDITOR)
    val activeProjectTab: StateFlow<ProjectTab> = _activeProjectTab.asStateFlow()

    private val _workspaceState = MutableStateFlow(ProjectWorkspaceUiState())
    val workspaceState: StateFlow<ProjectWorkspaceUiState> = _workspaceState.asStateFlow()

    private val _editorText = MutableStateFlow("")
    val editorText: StateFlow<String> = _editorText.asStateFlow()

    private val _dialogState = MutableStateFlow<WorkspaceDialogState>(WorkspaceDialogState.None)
    val dialogState: StateFlow<WorkspaceDialogState> = _dialogState.asStateFlow()

    private val _replInput = MutableStateFlow("")
    val replInput: StateFlow<String> = _replInput.asStateFlow()

    private val _replHistory = MutableStateFlow<List<String>>(emptyList())
    private var replHistoryCursor = -1

    val appSettings: StateFlow<AppSettings> = appSettingsStore.settings
    val sandboxCapabilities: StateFlow<RuntimeCapabilities> = _workspaceState
        .map { sandboxProvider.currentCapabilities() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, sandboxProvider.currentCapabilities())

    val activeProjectSnapshot: StateFlow<RuntimeSnapshot> = _workspaceState
        .map { it.activeProjectId }
        .distinctUntilChanged()
        .flatMapLatest { projectId ->
            projectRuntimeManager.sessionForProject(projectId).snapshot
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, RuntimeSnapshot())

    val activeProjectConsole: StateFlow<List<ConsoleEntry>> = _workspaceState
        .map { it.activeProjectId }
        .distinctUntilChanged()
        .flatMapLatest { projectId ->
            projectRuntimeManager.sessionForProject(projectId).consoleEntries
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val replSnapshot: StateFlow<RuntimeSnapshot> = projectRuntimeManager.replSession.snapshot
    val replConsole: StateFlow<List<ConsoleEntry>> = projectRuntimeManager.replSession.consoleEntries
    val replPolicy: StateFlow<ProjectPolicy> = projectRuntimeManager.replPolicy

    val activeHeaderSnapshot: StateFlow<RuntimeSnapshot> = combine(
        _activeSection,
        activeProjectSnapshot,
        replSnapshot,
    ) { section, projSnap, replSnap ->
        when (section) {
            AppSection.REPL -> replSnap
            AppSection.PROJECTS, AppSection.SETTINGS -> projSnap
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RuntimeSnapshot())

    val activeHeaderReflectionMode: StateFlow<ReflectionAccessMode> = combine(
        _activeSection,
        _workspaceState,
        replPolicy,
        appSettings,
    ) { section, ws, replPol, settings ->
        when (section) {
            AppSection.PROJECTS -> ws.activePolicy.reflectionMode
            AppSection.REPL -> replPol.reflectionMode
            AppSection.SETTINGS -> settings.defaultReflectionMode
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, appSettingsStore.settings.value.defaultReflectionMode)

    private val workspaceMutex = Mutex()
    private var lastSavedText: String = ""
    private var loadedInitialProject = false
    private var userEditedBeforeLoad = false
    private var autosaveJob: Job? = null

    init {
        viewModelScope.launch {
            workspaceMutex.withLock {
                val projects = runCatching { projectRepository.listProjects() }.getOrElse { emptyList() }
                val initial = projects.firstOrNull { it.isDefault || it.id == ProjectRepository.DEFAULT_PROJECT_ID }
                    ?: projects.firstOrNull()
                if (initial != null) {
                    loadProjectIntoUiLocked(
                        project = initial,
                        allProjects = projects,
                        requestedPath = initial.entryPoint,
                        requestedArea = ProjectFileArea.SRC,
                        preservePendingInitialEdit = userEditedBeforeLoad,
                    )
                    projectRuntimeManager.ensureProjectLoaded(initial.id, initial.name)
                }
                loadedInitialProject = true
            }
        }
        viewModelScope.launch {
            projectRuntimeManager.sessionForProject(ProjectRepository.DEFAULT_PROJECT_ID).initialize()
        }
    }

    fun selectSection(section: AppSection) {
        _activeSection.value = section
        if (section == AppSection.REPL &&
            projectRuntimeManager.replSession.snapshot.value.status == RuntimeStatus.UNINITIALIZED
        ) {
            viewModelScope.launch {
                projectRuntimeManager.replSession.initialize()
            }
        }
    }

    fun selectProjectTab(tab: ProjectTab) {
        _activeProjectTab.value = tab
    }

    fun setFeedbackMessage(message: String?) {
        _workspaceState.update { it.copy(feedbackMessage = message) }
    }

    fun onCodeChanged(newCode: String) {
        val state = _workspaceState.value
        if (!state.isActiveFileTextEditable) return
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
            val targetProjectId = state.activeProjectId
            val targetArea = state.activeFileArea
            val targetPath = state.activeFilePath
            autosaveJob = viewModelScope.launch {
                delay(AUTOSAVE_DEBOUNCE_MS)
                persistIfCurrent(targetProjectId, targetArea, targetPath, newCode)
            }
        } else {
            autosaveJob = null
        }
    }

    fun saveActiveFile() {
        viewModelScope.launch {
            workspaceMutex.withLock {
                if (flushPendingSaveLocked()) {
                    val s = _workspaceState.value
                    _workspaceState.update { it.copy(feedbackMessage = "Saved ${s.activeFilePath}") }
                }
            }
        }
    }

    fun flushSaveAsync() {
        if (!loadedInitialProject || _editorText.value == lastSavedText) return
        viewModelScope.launch {
            workspaceMutex.withLock {
                flushPendingSaveLocked()
            }
        }
    }

    fun selectProject(projectId: String) {
        _activeSection.value = AppSection.PROJECTS
        if (projectId == _workspaceState.value.activeProjectId) {
            return
        }
        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitching = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val projects = projectRepository.listProjects()
                    val target = projects.firstOrNull { it.id == projectId }
                        ?: throw NoSuchElementException("Project not found: $projectId")
                    loadProjectIntoUiLocked(
                        project = target,
                        allProjects = projects,
                        requestedPath = target.entryPoint,
                        requestedArea = ProjectFileArea.SRC,
                    )
                    projectRuntimeManager.ensureProjectLoaded(target.id, target.name).initialize()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _workspaceState.update { it.copy(feedbackMessage = "Failed opening project: ${t.message}") }
                } finally {
                    _workspaceState.update { it.copy(isSwitching = false) }
                }
            }
        }
    }

    fun openProjectFile(area: ProjectFileArea, relativePath: String) {
        val cur = _workspaceState.value
        if (cur.activeFileArea == area && cur.activeFilePath == relativePath) {
            _activeProjectTab.value = ProjectTab.EDITOR
            return
        }
        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitching = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val projects = projectRepository.listProjects()
                    val active = projects.firstOrNull { it.id == _workspaceState.value.activeProjectId }
                        ?: return@withLock
                    loadProjectIntoUiLocked(
                        project = active,
                        allProjects = projects,
                        requestedPath = relativePath,
                        requestedArea = area,
                    )
                    _activeProjectTab.value = ProjectTab.EDITOR
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _workspaceState.update { it.copy(feedbackMessage = "Failed opening file: ${t.message}") }
                } finally {
                    _workspaceState.update { it.copy(isSwitching = false) }
                }
            }
        }
    }

    fun runActiveFile() {
        val state = _workspaceState.value
        val codeSnapshot = _editorText.value
        viewModelScope.launch {
            workspaceMutex.withLock {
                flushPendingSaveLocked()
            }
            val session = projectRuntimeManager.ensureProjectLoaded(state.activeProjectId, state.activeProjectName)
            val isActiveJs = state.activeFileArea == ProjectFileArea.SRC &&
                state.isActiveFileTextEditable &&
                (state.activeFilePath.endsWith(".js", ignoreCase = true) ||
                    state.activeFilePath.endsWith(".mjs", ignoreCase = true) ||
                    state.activeFilePath.endsWith(".cjs", ignoreCase = true))
            val codeToExecute = if (isActiveJs) {
                codeSnapshot
            } else {
                runCatching {
                    projectRepository.readFileText(
                        state.activeProjectId,
                        ProjectFileArea.SRC,
                        state.activeEntryPoint,
                    )
                }.getOrElse { err ->
                    session.appendConsole(
                        uz.droidxscript.runtime.ConsoleLevel.ERROR,
                        "Failed loading entry point '${state.activeEntryPoint}': ${err.message}",
                    )
                    return@launch
                }
            }
            session.execute(codeToExecute)
        }
    }

    fun runEntryPoint() {
        val state = _workspaceState.value
        viewModelScope.launch {
            workspaceMutex.withLock {
                flushPendingSaveLocked()
            }
            val session = projectRuntimeManager.ensureProjectLoaded(state.activeProjectId, state.activeProjectName)
            val entryCode = runCatching {
                projectRepository.readFileText(
                    state.activeProjectId,
                    ProjectFileArea.SRC,
                    state.activeEntryPoint,
                )
            }.getOrElse { err ->
                session.appendConsole(
                    uz.droidxscript.runtime.ConsoleLevel.ERROR,
                    "Failed loading entry point '${state.activeEntryPoint}': ${err.message}",
                )
                return@launch
            }
            session.execute(entryCode)
        }
    }

    fun stopActiveProject() {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            projectRuntimeManager.sessionForProject(projectId).stopExecution()
        }
    }

    fun resetActiveProject() {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            projectRuntimeManager.sessionForProject(projectId).reset()
        }
    }

    fun clearActiveProjectConsole() {
        val projectId = _workspaceState.value.activeProjectId
        projectRuntimeManager.sessionForProject(projectId).clearConsole()
    }

    // ---- Project & File CRUD ----

    fun openCreateProjectDialog() {
        _dialogState.value = WorkspaceDialogState.CreateProject()
    }

    fun openRenameProjectDialog() {
        val state = _workspaceState.value
        val active = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        _dialogState.value = WorkspaceDialogState.RenameProject(project = active)
    }

    fun openDeleteProjectDialog() {
        val state = _workspaceState.value
        val active = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        if (active.isDefault || active.id == ProjectRepository.DEFAULT_PROJECT_ID) {
            _workspaceState.update { it.copy(feedbackMessage = "Default project cannot be deleted") }
            return
        }
        _dialogState.value = WorkspaceDialogState.DeleteProject(project = active)
    }

    fun openCreateFileDialog(defaultArea: ProjectFileArea = ProjectFileArea.SRC) {
        _dialogState.value = WorkspaceDialogState.CreateFile(defaultArea = defaultArea)
    }

    fun openRenameFileDialog(area: ProjectFileArea, relativePath: String) {
        _dialogState.value = WorkspaceDialogState.RenameFile(area = area, currentPath = relativePath)
    }

    fun openDeleteFileDialog(area: ProjectFileArea, relativePath: String) {
        _dialogState.value = WorkspaceDialogState.DeleteFile(area = area, path = relativePath)
    }

    fun dismissDialog() {
        _dialogState.value = WorkspaceDialogState.None
    }

    fun createProject(name: String) {
        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitching = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val created = projectRepository.createProject(name)
                    val projects = projectRepository.listProjects()
                    loadProjectIntoUiLocked(
                        project = created,
                        allProjects = projects,
                        requestedPath = created.entryPoint,
                        requestedArea = ProjectFileArea.SRC,
                    )
                    _dialogState.value = WorkspaceDialogState.None
                    _activeSection.value = AppSection.PROJECTS
                    _activeProjectTab.value = ProjectTab.EDITOR
                    _workspaceState.update { it.copy(feedbackMessage = "Created project ${created.name}") }
                    projectRuntimeManager.ensureProjectLoaded(created.id, created.name).initialize()
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = WorkspaceDialogState.CreateProject(error = e.message ?: "Invalid project name")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = WorkspaceDialogState.CreateProject(error = t.message ?: "Create project failed")
                } finally {
                    _workspaceState.update { it.copy(isSwitching = false) }
                }
            }
        }
    }

    fun renameActiveProject(newName: String) {
        val state = _workspaceState.value
        val active = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        viewModelScope.launch {
            workspaceMutex.withLock {
                try {
                    val updated = projectRepository.renameProject(active.id, newName)
                    val projects = projectRepository.listProjects()
                    projectRuntimeManager.updateProjectLabel(updated.id, updated.name)
                    _dialogState.value = WorkspaceDialogState.None
                    _workspaceState.update {
                        it.copy(
                            projects = projects,
                            activeProjectName = updated.name,
                            feedbackMessage = "Renamed project to ${updated.name}",
                        )
                    }
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = WorkspaceDialogState.RenameProject(
                        project = active,
                        error = e.message ?: "Invalid project name",
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = WorkspaceDialogState.RenameProject(
                        project = active,
                        error = t.message ?: "Rename failed",
                    )
                }
            }
        }
    }

    fun duplicateActiveProject() {
        val activeId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitching = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val copy = projectRepository.duplicateProject(activeId)
                    val projects = projectRepository.listProjects()
                    loadProjectIntoUiLocked(
                        project = copy,
                        allProjects = projects,
                        requestedPath = copy.entryPoint,
                        requestedArea = ProjectFileArea.SRC,
                    )
                    _workspaceState.update { it.copy(feedbackMessage = "Duplicated as ${copy.name}") }
                    projectRuntimeManager.ensureProjectLoaded(copy.id, copy.name).initialize()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _workspaceState.update { it.copy(feedbackMessage = "Duplicate failed: ${t.message}") }
                } finally {
                    _workspaceState.update { it.copy(isSwitching = false) }
                }
            }
        }
    }

    fun deleteActiveProject() {
        val state = _workspaceState.value
        val active = state.projects.firstOrNull { it.id == state.activeProjectId } ?: return
        if (active.isDefault || active.id == ProjectRepository.DEFAULT_PROJECT_ID) {
            _dialogState.value = WorkspaceDialogState.DeleteProject(
                project = active,
                error = "Default project cannot be deleted",
            )
            return
        }
        if (activeProjectSnapshot.value.status == RuntimeStatus.EXECUTING) {
            _dialogState.value = WorkspaceDialogState.DeleteProject(
                project = active,
                error = "Stop execution before deleting this project",
            )
            return
        }

        viewModelScope.launch {
            workspaceMutex.withLock {
                autosaveJob?.cancel()
                autosaveJob = null
                _workspaceState.update { it.copy(isSwitching = true, feedbackMessage = null) }
                try {
                    projectRuntimeManager.closeProjectSession(active.id)
                    withContext(NonCancellable) {
                        scriptStorageStore.deleteStorage(active.id)
                        projectRepository.deleteProject(active.id)
                    }
                    val remaining = projectRepository.listProjects()
                    val fallback = remaining.firstOrNull { it.isDefault || it.id == ProjectRepository.DEFAULT_PROJECT_ID }
                        ?: remaining.first()
                    loadProjectIntoUiLocked(
                        project = fallback,
                        allProjects = remaining,
                        requestedPath = fallback.entryPoint,
                        requestedArea = ProjectFileArea.SRC,
                    )
                    _dialogState.value = WorkspaceDialogState.None
                    _workspaceState.update { it.copy(feedbackMessage = "Deleted project ${active.name}") }
                    projectRuntimeManager.ensureProjectLoaded(fallback.id, fallback.name).initialize()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = WorkspaceDialogState.DeleteProject(
                        project = active,
                        error = t.message ?: "Delete project failed",
                    )
                } finally {
                    _workspaceState.update { it.copy(isSwitching = false) }
                }
            }
        }
    }

    fun createProjectFile(area: ProjectFileArea, relativePath: String) {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val created = when (area) {
                        ProjectFileArea.SRC -> projectRepository.createSourceFile(projectId, relativePath)
                        ProjectFileArea.DATA -> {
                            val starter = if (relativePath.trim().endsWith(".json", ignoreCase = true)) {
                                "{\n  \n}\n"
                            } else {
                                ""
                            }
                            projectRepository.createDataFile(projectId, relativePath, starter)
                        }
                    }
                    val projects = projectRepository.listProjects()
                    val active = projects.first { it.id == projectId }
                    if (created.isTextEditable) {
                        loadProjectIntoUiLocked(
                            project = active,
                            allProjects = projects,
                            requestedPath = created.relativePath,
                            requestedArea = created.area,
                        )
                        _activeProjectTab.value = ProjectTab.EDITOR
                    } else {
                        val src = projectRepository.listFiles(projectId, ProjectFileArea.SRC)
                        val data = projectRepository.listFiles(projectId, ProjectFileArea.DATA)
                        _workspaceState.update { it.copy(projects = projects, srcFiles = src, dataFiles = data) }
                    }
                    _dialogState.value = WorkspaceDialogState.None
                    _workspaceState.update {
                        it.copy(feedbackMessage = "Created ${created.area.dirName}/${created.relativePath}")
                    }
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = WorkspaceDialogState.CreateFile(
                        defaultArea = area,
                        error = e.message ?: "Invalid file name",
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = WorkspaceDialogState.CreateFile(
                        defaultArea = area,
                        error = t.message ?: "Create file failed",
                    )
                }
            }
        }
    }

    fun duplicateProjectFile(area: ProjectFileArea, relativePath: String) {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                runCatching {
                    if (!flushPendingSaveLocked()) return@withLock
                    val duplicated = projectRepository.duplicateFile(projectId, area, relativePath)
                    val projects = projectRepository.listProjects()
                    val src = projectRepository.listFiles(projectId, ProjectFileArea.SRC)
                    val data = projectRepository.listFiles(projectId, ProjectFileArea.DATA)
                    _workspaceState.update {
                        it.copy(
                            projects = projects,
                            srcFiles = src,
                            dataFiles = data,
                            feedbackMessage = "Duplicated as ${area.dirName}/${duplicated.relativePath}",
                        )
                    }
                }.onFailure { err ->
                    _workspaceState.update { it.copy(feedbackMessage = "Duplicate failed: ${err.message}") }
                }
            }
        }
    }

    fun renameProjectFile(area: ProjectFileArea, oldPath: String, newPath: String) {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val renamed = projectRepository.renameFile(projectId, area, oldPath, newPath)
                    val projects = projectRepository.listProjects()
                    val active = projects.first { it.id == projectId }
                    val cur = _workspaceState.value
                    val nextPath = if (cur.activeFileArea == area && cur.activeFilePath == oldPath) {
                        renamed.relativePath
                    } else {
                        cur.activeFilePath
                    }
                    loadProjectIntoUiLocked(
                        project = active,
                        allProjects = projects,
                        requestedPath = nextPath,
                        requestedArea = cur.activeFileArea,
                    )
                    _dialogState.value = WorkspaceDialogState.None
                    _workspaceState.update { it.copy(feedbackMessage = "Renamed to ${renamed.relativePath}") }
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = WorkspaceDialogState.RenameFile(area, oldPath, error = e.message ?: "Invalid path")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = WorkspaceDialogState.RenameFile(area, oldPath, error = t.message ?: "Rename failed")
                }
            }
        }
    }

    fun deleteProjectFile(area: ProjectFileArea, path: String) {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                try {
                    autosaveJob?.cancel()
                    autosaveJob = null
                    val updatedMeta = projectRepository.deleteFile(projectId, area, path)
                    val projects = projectRepository.listProjects()
                    val cur = _workspaceState.value
                    val nextArea = if (cur.activeFileArea == area && cur.activeFilePath == path) {
                        ProjectFileArea.SRC
                    } else {
                        cur.activeFileArea
                    }
                    val nextPath = if (cur.activeFileArea == area && cur.activeFilePath == path) {
                        updatedMeta.entryPoint
                    } else {
                        cur.activeFilePath
                    }
                    loadProjectIntoUiLocked(
                        project = updatedMeta,
                        allProjects = projects,
                        requestedPath = nextPath,
                        requestedArea = nextArea,
                    )
                    _dialogState.value = WorkspaceDialogState.None
                    _workspaceState.update { it.copy(feedbackMessage = "Deleted ${area.dirName}/$path") }
                } catch (e: IllegalArgumentException) {
                    _dialogState.value = WorkspaceDialogState.DeleteFile(area, path, error = e.message ?: "Cannot delete")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _dialogState.value = WorkspaceDialogState.DeleteFile(area, path, error = t.message ?: "Delete failed")
                }
            }
        }
    }

    fun setEntryPoint(relativePath: String) {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                runCatching {
                    val updated = projectRepository.setEntryPoint(projectId, relativePath)
                    val projects = projectRepository.listProjects()
                    _workspaceState.update {
                        it.copy(
                            projects = projects,
                            activeEntryPoint = updated.entryPoint,
                            feedbackMessage = "Entry point: ${updated.entryPoint}",
                        )
                    }
                }.onFailure { err ->
                    _workspaceState.update { it.copy(feedbackMessage = "Set entry failed: ${err.message}") }
                }
            }
        }
    }

    fun refreshProjectFiles() {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                val src = runCatching { projectRepository.listFiles(projectId, ProjectFileArea.SRC) }.getOrNull()
                val data = runCatching { projectRepository.listFiles(projectId, ProjectFileArea.DATA) }.getOrNull()
                if (src != null && data != null) {
                    _workspaceState.update { it.copy(srcFiles = src, dataFiles = data) }
                }
            }
        }
    }

    fun importArbitraryFile(
        suggestedName: String,
        bytes: ByteArray,
        targetArea: ProjectFileArea? = null,
    ) {
        val projectId = _workspaceState.value.activeProjectId
        viewModelScope.launch {
            workspaceMutex.withLock {
                runCatching {
                    if (!flushPendingSaveLocked()) return@withLock
                    val imported = projectRepository.importArbitraryFile(
                        projectId = projectId,
                        suggestedName = suggestedName,
                        bytes = bytes,
                        targetArea = targetArea,
                    )
                    val projects = projectRepository.listProjects()
                    val active = projects.first { it.id == projectId }
                    if (imported.isTextEditable) {
                        loadProjectIntoUiLocked(
                            project = active,
                            allProjects = projects,
                            requestedPath = imported.relativePath,
                            requestedArea = imported.area,
                        )
                    } else {
                        val src = projectRepository.listFiles(projectId, ProjectFileArea.SRC)
                        val data = projectRepository.listFiles(projectId, ProjectFileArea.DATA)
                        _workspaceState.update {
                            it.copy(projects = projects, srcFiles = src, dataFiles = data)
                        }
                    }
                    imported
                }.onSuccess { imported ->
                    _workspaceState.update {
                        it.copy(feedbackMessage = "Imported ${imported.area.dirName}/${imported.relativePath}")
                    }
                }.onFailure { err ->
                    _workspaceState.update { it.copy(feedbackMessage = "Import failed: ${err.message}") }
                }
            }
        }
    }

    fun importProjectArchive(inputStream: InputStream, fallbackName: String) {
        viewModelScope.launch {
            workspaceMutex.withLock {
                _workspaceState.update { it.copy(isSwitching = true, feedbackMessage = null) }
                try {
                    if (!flushPendingSaveLocked()) return@withLock
                    val imported = projectArchiveManager.importProjectFromZip(inputStream, fallbackName)
                    val projects = projectRepository.listProjects()
                    loadProjectIntoUiLocked(
                        project = imported,
                        allProjects = projects,
                        requestedPath = imported.entryPoint,
                        requestedArea = ProjectFileArea.SRC,
                    )
                    _activeSection.value = AppSection.PROJECTS
                    _activeProjectTab.value = ProjectTab.FILES
                    _workspaceState.update { it.copy(feedbackMessage = "Imported project '${imported.name}'") }
                    projectRuntimeManager.ensureProjectLoaded(imported.id, imported.name).initialize()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _workspaceState.update { it.copy(feedbackMessage = "Project import failed: ${t.message}") }
                } finally {
                    _workspaceState.update { it.copy(isSwitching = false) }
                }
            }
        }
    }

    suspend fun exportProjectArchiveToStream(outputStream: OutputStream): String {
        val projectId = _workspaceState.value.activeProjectId
        val projectName = _workspaceState.value.activeProjectName
        workspaceMutex.withLock {
            flushPendingSaveLocked()
        }
        projectArchiveManager.exportProjectToZip(projectId, outputStream)
        return projectName
    }

    suspend fun prepareProjectShareZip(cacheDir: File): File {
        val projectId = _workspaceState.value.activeProjectId
        workspaceMutex.withLock {
            flushPendingSaveLocked()
        }
        return projectArchiveManager.exportProjectToCacheFile(projectId, cacheDir)
    }

    // ---- Per-Project & Header Reflection / Capability Policy ----

    fun toggleHeaderReflectionMode() {
        when (_activeSection.value) {
            AppSection.PROJECTS -> toggleActiveProjectReflectionMode()
            AppSection.REPL -> {
                val next = if (replPolicy.value.reflectionMode == ReflectionAccessMode.FULL_HOST_ACCESS) {
                    ReflectionAccessMode.STRICT
                } else {
                    ReflectionAccessMode.FULL_HOST_ACCESS
                }
                projectRuntimeManager.setReplReflectionMode(next)
                _workspaceState.update { it.copy(feedbackMessage = "REPL mode: ${next.name}") }
            }
            AppSection.SETTINGS -> {
                val cur = appSettings.value.defaultReflectionMode
                val next = if (cur == ReflectionAccessMode.FULL_HOST_ACCESS) {
                    ReflectionAccessMode.STRICT
                } else {
                    ReflectionAccessMode.FULL_HOST_ACCESS
                }
                appSettingsStore.setDefaultReflectionMode(next)
            }
        }
    }

    fun toggleActiveProjectReflectionMode() {
        val curPolicy = _workspaceState.value.activePolicy
        val nextMode = if (curPolicy.reflectionMode == ReflectionAccessMode.FULL_HOST_ACCESS) {
            ReflectionAccessMode.STRICT
        } else {
            ReflectionAccessMode.FULL_HOST_ACCESS
        }
        updateActiveProjectPolicy(curPolicy.copy(reflectionMode = nextMode)) {
            "Project reflection mode: ${nextMode.name}"
        }
    }

    fun setCapabilityEnabled(capability: BridgeCapability, enabled: Boolean) {
        val curPolicy = _workspaceState.value.activePolicy
        updateActiveProjectPolicy(curPolicy.withCapability(capability, enabled)) {
            "${capability.displayName}: ${if (enabled) "enabled" else "disabled"}"
        }
    }

    fun addStrictAllowlistItem(category: StrictAllowlistCategory, rawValue: String) {
        val curPolicy = _workspaceState.value.activePolicy
        val updatedAllowlist = try {
            curPolicy.strictAllowlist.addItem(category, rawValue)
        } catch (e: IllegalArgumentException) {
            _workspaceState.update { it.copy(feedbackMessage = e.message) }
            return
        }
        updateActiveProjectPolicy(curPolicy.copy(strictAllowlist = updatedAllowlist)) {
            "Added to ${category.label}: ${rawValue.trim()}"
        }
    }

    fun removeStrictAllowlistItem(category: StrictAllowlistCategory, value: String) {
        val curPolicy = _workspaceState.value.activePolicy
        val updatedAllowlist = curPolicy.strictAllowlist.removeItem(category, value)
        updateActiveProjectPolicy(curPolicy.copy(strictAllowlist = updatedAllowlist)) {
            "Removed from ${category.label}: $value"
        }
    }

    fun resetStrictAllowlistDefaults() {
        val curPolicy = _workspaceState.value.activePolicy
        updateActiveProjectPolicy(curPolicy.copy(strictAllowlist = CustomStrictAllowlist())) {
            "Restored default STRICT allowlist"
        }
    }

    private fun updateActiveProjectPolicy(
        nextPolicy: ProjectPolicy,
        feedbackBuilder: () -> String,
    ) {
        val projectId = _workspaceState.value.activeProjectId
        projectRuntimeManager.applyProjectPolicy(projectId, nextPolicy)
        _workspaceState.update {
            it.copy(
                activePolicy = nextPolicy,
                feedbackMessage = feedbackBuilder(),
            )
        }
        viewModelScope.launch {
            workspaceMutex.withLock {
                runCatching { projectRepository.savePolicy(projectId, nextPolicy) }
                    .onFailure { err ->
                        _workspaceState.update {
                            it.copy(feedbackMessage = "Failed saving policy: ${err.message}")
                        }
                    }
            }
        }
    }

    // ---- Dedicated REPL ----

    fun onReplInputChanged(text: String) {
        _replInput.value = text
        replHistoryCursor = -1
    }

    fun evalRepl() {
        val code = _replInput.value
        if (code.isBlank()) return
        _replInput.value = ""
        replHistoryCursor = -1
        _replHistory.update { existing ->
            if (existing.lastOrNull() == code) existing else (existing + code).takeLast(MAX_REPL_HISTORY)
        }
        viewModelScope.launch {
            projectRuntimeManager.replSession.execute(code, echoInput = true)
        }
    }

    fun replHistoryPrevious() {
        val history = _replHistory.value
        if (history.isEmpty()) return
        replHistoryCursor = if (replHistoryCursor < 0) {
            history.lastIndex
        } else {
            (replHistoryCursor - 1).coerceAtLeast(0)
        }
        _replInput.value = history[replHistoryCursor]
    }

    fun replHistoryNext() {
        val history = _replHistory.value
        if (replHistoryCursor < 0) return
        if (replHistoryCursor >= history.lastIndex) {
            replHistoryCursor = -1
            _replInput.value = ""
        } else {
            replHistoryCursor++
            _replInput.value = history[replHistoryCursor]
        }
    }

    fun stopRepl() {
        viewModelScope.launch {
            projectRuntimeManager.replSession.stopExecution()
        }
    }

    fun resetRepl() {
        viewModelScope.launch {
            projectRuntimeManager.replSession.reset()
        }
    }

    fun clearReplConsole() {
        projectRuntimeManager.replSession.clearConsole()
    }

    // ---- Global Settings ----

    fun setMaxBackgroundIsolates(count: Int) {
        appSettingsStore.setMaxConcurrentBackgroundIsolates(count)
    }

    fun setBackgroundHeapMb(mb: Int) {
        appSettingsStore.setBackgroundHeapMb(mb)
    }

    fun setInteractiveHeapMb(mb: Int) {
        appSettingsStore.setInteractiveHeapMb(mb)
    }

    fun setDefaultReflectionMode(mode: ReflectionAccessMode) {
        appSettingsStore.setDefaultReflectionMode(mode)
    }

    // ---- Internal Helpers ----

    private suspend fun loadProjectIntoUiLocked(
        project: ProjectMetadata,
        allProjects: List<ProjectMetadata>,
        requestedPath: String,
        requestedArea: ProjectFileArea,
        preservePendingInitialEdit: Boolean = false,
    ) {
        val policy = runCatching { projectRepository.loadPolicy(project.id) }
            .getOrDefault(ProjectPolicy.defaultWithMode(appSettingsStore.settings.value.defaultReflectionMode))
        val srcFiles = runCatching { projectRepository.listFiles(project.id, ProjectFileArea.SRC) }
            .getOrDefault(emptyList())
        val dataFiles = runCatching { projectRepository.listFiles(project.id, ProjectFileArea.DATA) }
            .getOrDefault(emptyList())

        val targetList = if (requestedArea == ProjectFileArea.SRC) srcFiles else dataFiles
        val resolvedEntry = targetList.firstOrNull { it.relativePath == requestedPath }
            ?: srcFiles.firstOrNull { it.relativePath == project.entryPoint }
            ?: srcFiles.firstOrNull()
        val resolvedArea = resolvedEntry?.area ?: ProjectFileArea.SRC
        val resolvedPath = resolvedEntry?.relativePath ?: project.entryPoint
        val isEditable = resolvedEntry?.isTextEditable ?: true

        val content = if (isEditable && resolvedEntry != null) {
            runCatching { projectRepository.readFileText(project.id, resolvedArea, resolvedPath) }
                .getOrDefault("")
        } else {
            ""
        }

        lastSavedText = content
        if (!preservePendingInitialEdit) {
            userEditedBeforeLoad = false
            _editorText.value = content
        }
        projectRuntimeManager.updateProjectLabel(project.id, project.name)
        projectRuntimeManager.applyProjectPolicy(project.id, policy)

        _workspaceState.value = ProjectWorkspaceUiState(
            projects = allProjects,
            activeProjectId = project.id,
            activeProjectName = project.name,
            activeEntryPoint = project.entryPoint,
            isActiveProjectDefault = project.isDefault,
            activePolicy = policy,
            srcFiles = srcFiles,
            dataFiles = dataFiles,
            activeFileArea = resolvedArea,
            activeFilePath = resolvedPath,
            isActiveFileTextEditable = isEditable,
            isDirty = if (isEditable) _editorText.value != lastSavedText else false,
            isSwitching = false,
            feedbackMessage = null,
        )
    }

    private suspend fun persistIfCurrent(
        targetProjectId: String,
        targetArea: ProjectFileArea,
        targetPath: String,
        expectedCode: String,
    ) {
        workspaceMutex.withLock {
            if (!loadedInitialProject) return
            val state = _workspaceState.value
            if (state.activeProjectId != targetProjectId ||
                state.activeFileArea != targetArea ||
                state.activeFilePath != targetPath ||
                !state.isActiveFileTextEditable
            ) {
                return
            }
            if (_editorText.value != expectedCode || expectedCode == lastSavedText) {
                _workspaceState.update { it.copy(isDirty = _editorText.value != lastSavedText) }
                return
            }

            runCatching {
                withContext(NonCancellable) {
                    projectRepository.writeFileText(targetProjectId, targetArea, targetPath, expectedCode)
                }
            }.onSuccess {
                val stillCurrent = _workspaceState.value.let {
                    it.activeProjectId == targetProjectId &&
                        it.activeFileArea == targetArea &&
                        it.activeFilePath == targetPath
                }
                if (stillCurrent) {
                    lastSavedText = expectedCode
                    val updatedList = runCatching { projectRepository.listFiles(targetProjectId, targetArea) }.getOrNull()
                    _workspaceState.update { cur ->
                        cur.copy(
                            srcFiles = if (targetArea == ProjectFileArea.SRC && updatedList != null) updatedList else cur.srcFiles,
                            dataFiles = if (targetArea == ProjectFileArea.DATA && updatedList != null) updatedList else cur.dataFiles,
                            isDirty = _editorText.value != expectedCode,
                        )
                    }
                }
            }.onFailure { err ->
                _workspaceState.update { it.copy(feedbackMessage = "Autosave failed: ${err.message}") }
            }
        }
    }

    private suspend fun flushPendingSaveLocked(): Boolean {
        autosaveJob?.cancel()
        autosaveJob = null
        if (!loadedInitialProject) return true
        val state = _workspaceState.value
        if (!state.isActiveFileTextEditable) {
            lastSavedText = ""
            return true
        }
        val currentCode = _editorText.value
        if (currentCode == lastSavedText) {
            _workspaceState.update { it.copy(isDirty = false) }
            return true
        }
        return runCatching {
            withContext(NonCancellable) {
                projectRepository.writeFileText(
                    projectId = state.activeProjectId,
                    area = state.activeFileArea,
                    relativePath = state.activeFilePath,
                    content = currentCode,
                )
            }
        }.onSuccess {
            lastSavedText = currentCode
            val updatedList = runCatching { projectRepository.listFiles(state.activeProjectId, state.activeFileArea) }.getOrNull()
            _workspaceState.update { cur ->
                cur.copy(
                    srcFiles = if (state.activeFileArea == ProjectFileArea.SRC && updatedList != null) updatedList else cur.srcFiles,
                    dataFiles = if (state.activeFileArea == ProjectFileArea.DATA && updatedList != null) updatedList else cur.dataFiles,
                    isDirty = _editorText.value != currentCode,
                )
            }
        }.onFailure { err ->
            _workspaceState.update { it.copy(feedbackMessage = "Save failed: ${err.message}") }
        }.isSuccess
    }

    companion object {
        const val AUTOSAVE_DEBOUNCE_MS = 800L
        private const val MAX_REPL_HISTORY = 50

        fun factory(application: MainApplication): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(
                        projectRuntimeManager = application.projectRuntimeManager,
                        projectRepository = application.projectRepository,
                        projectArchiveManager = application.projectArchiveManager,
                        scriptStorageStore = application.scriptStorageStore,
                        appSettingsStore = application.appSettingsStore,
                        sandboxProvider = application.sandboxProvider,
                    ) as T
                }
            }
        }
    }
}
