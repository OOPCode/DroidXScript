package uz.droidxscript

import android.os.Bundle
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
import uz.droidxscript.ui.MainScreen
import uz.droidxscript.ui.MainViewModel
import uz.droidxscript.ui.ScriptUiDialogHost
import uz.droidxscript.ui.theme.DroidXScriptTheme

class MainActivity : ComponentActivity() {

    private lateinit var mainViewModel: MainViewModel
    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MainApplication
        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { results ->
            app.permissionCoordinator.onPermissionsResult(results)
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
                    val scriptUiDialog by app.uiCoordinator.activeDialog.collectAsState()

                    MainScreen(
                        code = code,
                        workspaceState = workspaceState,
                        dialogState = dialogState,
                        runtimeSnapshot = runtimeSnapshot,
                        consoleEntries = consoleEntries,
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
