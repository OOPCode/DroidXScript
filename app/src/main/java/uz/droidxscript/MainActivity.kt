package uz.droidxscript

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uz.droidxscript.ui.MainScreen
import uz.droidxscript.ui.MainViewModel
import uz.droidxscript.ui.ScriptUiDialogHost
import uz.droidxscript.ui.theme.DroidXScriptTheme
import java.io.ByteArrayOutputStream

class MainActivity : ComponentActivity() {

    private lateinit var mainViewModel: MainViewModel
    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var importScriptLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var exportScriptLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MainApplication
        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { results ->
            app.permissionCoordinator.onPermissionsResult(results)
        }
        importScriptLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                handleImportUri(uri)
            }
        }
        exportScriptLauncher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/javascript")
        ) { uri ->
            if (uri != null) {
                handleExportUri(uri)
            }
        }
        app.activityProvider.attach(this)
        app.permissionCoordinator.attach(this, permissionLauncher)
        mainViewModel = ViewModelProvider(this, MainViewModel.factory(app))[MainViewModel::class.java]

        setContent {
            DroidXScriptTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val code by mainViewModel.editorText.collectAsState()
                    val workspaceState by mainViewModel.workspaceState.collectAsState()
                    val dialogState by mainViewModel.dialogState.collectAsState()
                    val runtimeSnapshot by mainViewModel.runtimeSnapshot.collectAsState()
                    val consoleEntries by mainViewModel.consoleEntries.collectAsState()
                    val reflectionAccessMode by mainViewModel.reflectionAccessMode.collectAsState()
                    val scriptUiDialog by app.uiCoordinator.activeDialog.collectAsState()

                    MainScreen(
                        code = code,
                        workspaceState = workspaceState,
                        dialogState = dialogState,
                        runtimeSnapshot = runtimeSnapshot,
                        consoleEntries = consoleEntries,
                        reflectionAccessMode = reflectionAccessMode,
                        onCodeChanged = mainViewModel::onCodeChanged,
                        onRunClick = mainViewModel::runScript,
                        onSaveClick = mainViewModel::saveScript,
                        onStopClick = mainViewModel::stopExecution,
                        onRestartClick = mainViewModel::restartRuntime,
                        onClearClick = mainViewModel::clearConsole,
                        onSelectScript = mainViewModel::selectScript,
                        onNewScriptClick = mainViewModel::openCreateDialog,
                        onRenameScriptClick = mainViewModel::openRenameDialog,
                        onDeleteScriptClick = mainViewModel::openDeleteDialog,
                        onImportScriptClick = { importScriptLauncher.launch(arrayOf("*/*")) },
                        onExportScriptClick = {
                            exportScriptLauncher.launch(mainViewModel.workspaceState.value.activeScriptName)
                        },
                        onToggleReflectionMode = mainViewModel::toggleReflectionAccessMode,
                        onDismissDialog = mainViewModel::dismissDialog,
                        onConfirmCreateScript = mainViewModel::createScript,
                        onConfirmRenameScript = mainViewModel::renameActiveScript,
                        onConfirmDeleteScript = mainViewModel::deleteActiveScript,
                    )

                    ScriptUiDialogHost(
                        dialog = scriptUiDialog,
                        onAlertOk = app.uiCoordinator::submitAlertOk,
                        onConfirmResult = app.uiCoordinator::submitConfirm,
                        onPromptResult = app.uiCoordinator::submitPrompt,
                    )
                }
            }
        }
    }

    private fun handleImportUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val displayName = queryDisplayName(uri)
                    ?: uri.lastPathSegment?.substringAfterLast('/')
                    ?: "imported.js"
                val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                    readBoundedUtf8Bytes(stream)
                } ?: throw IllegalStateException("Unable to open selected document")
                displayName to bytes.toString(Charsets.UTF_8)
            }.onSuccess { (name, content) ->
                mainViewModel.importScript(suggestedName = name, content = content)
            }.onFailure { err ->
                mainViewModel.setFeedbackMessage("Import failed: ${err.message}")
            }
        }
    }

    private fun handleExportUri(uri: Uri) {
        val codeToExport = mainViewModel.editorText.value
        val exportedName = mainViewModel.workspaceState.value.activeScriptName
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val out = contentResolver.openOutputStream(uri, "wt")
                    ?: contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Unable to open destination document")
                out.use { stream ->
                    stream.write(codeToExport.toByteArray(Charsets.UTF_8))
                    stream.flush()
                }
            }.onSuccess {
                mainViewModel.setFeedbackMessage("Exported $exportedName")
            }.onFailure { err ->
                mainViewModel.setFeedbackMessage("Export failed: ${err.message}")
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }

    private fun readBoundedUtf8Bytes(stream: java.io.InputStream): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > MAX_IMPORT_SCRIPT_BYTES) {
                throw IllegalArgumentException("File exceeds ${MAX_IMPORT_SCRIPT_BYTES / 1024} KiB import limit")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_IMPORT_SCRIPT_BYTES = 512 * 1024
    }

    override fun onStop() {
        super.onStop()
        if (::mainViewModel.isInitialized) {
            mainViewModel.flushSaveAsync()
        }
    }

    override fun onDestroy() {
        val app = application as MainApplication
        app.uiCoordinator.detachActivity(isChangingConfigurations = isChangingConfigurations)
        app.permissionCoordinator.detach(this, isChangingConfigurations = isChangingConfigurations)
        app.activityProvider.detach(this)
        super.onDestroy()
    }
}
