package uz.droidxscript

import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectPolicy
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.RuntimeStatus
import uz.droidxscript.settings.AppSettings

/**
 * End-to-end instrumentation tests against the live [MainActivity] Compose UI,
 * covering `droidx.ui.*` dialogs, reflection mode header badge, Side Panel navigation
 * (Projects / REPL / Settings), and Policy custom allowlist editing.
 */
@RunWith(AndroidJUnit4::class)
class UiAndActivityIntegrationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val app: MainApplication
        get() = composeRule.activity.application as MainApplication

    private fun defaultProjectSession() =
        app.projectRuntimeManager.sessionForProject(ProjectRepository.DEFAULT_PROJECT_ID)

    @Before
    fun awaitRuntimeReady() = runBlocking {
        composeRule.runOnUiThread {
            composeRule.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                composeRule.activity.setShowWhenLocked(true)
                composeRule.activity.setTurnScreenOn(true)
            }
        }
        app.appSettingsStore.setDefaultReflectionMode(ReflectionAccessMode.FULL_HOST_ACCESS)
        app.appSettingsStore.setMaxConcurrentBackgroundIsolates(
            AppSettings.DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES
        )
        val defaultPolicy = ProjectPolicy(reflectionMode = ReflectionAccessMode.FULL_HOST_ACCESS)
        app.projectRepository.savePolicy(ProjectRepository.DEFAULT_PROJECT_ID, defaultPolicy)
        app.projectRuntimeManager.applyProjectPolicy(ProjectRepository.DEFAULT_PROJECT_ID, defaultPolicy)
        defaultProjectSession().initialize()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            defaultProjectSession().snapshot.value.status == RuntimeStatus.READY
        }
    }

    @After
    fun restoreDefaults() = runBlocking {
        app.appSettingsStore.setDefaultReflectionMode(ReflectionAccessMode.FULL_HOST_ACCESS)
        app.appSettingsStore.setMaxConcurrentBackgroundIsolates(
            AppSettings.DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES
        )
        val defaultPolicy = ProjectPolicy(reflectionMode = ReflectionAccessMode.FULL_HOST_ACCESS)
        app.projectRepository.savePolicy(ProjectRepository.DEFAULT_PROJECT_ID, defaultPolicy)
        app.projectRuntimeManager.applyProjectPolicy(ProjectRepository.DEFAULT_PROJECT_ID, defaultPolicy)
        Unit
    }

    @Test
    fun uiAlertAndToast_renderAndResolveOnRealActivity() = runBlocking {
        val deferred = CoroutineScope(Dispatchers.Default).async {
            defaultProjectSession().execute(
                """
                await droidx.ui.toast("Hello from test");
                await droidx.ui.alert("AlertTitle", "AlertBody");
                "alert-done";
                """.trimIndent()
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("AlertTitle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("AlertBody").assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()

        val result = withTimeout(5_000) { deferred.await() }
        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        assertEquals("alert-done", (result as ExecutionResult.Success).value)
    }

    @Test
    fun uiConfirm_handlesOkAndCancelOnRealActivity() = runBlocking {
        val okDeferred = CoroutineScope(Dispatchers.Default).async {
            defaultProjectSession().execute("""await droidx.ui.confirm("ConfirmTitle", "Proceed?");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("ConfirmTitle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("OK").performClick()
        val okRes = withTimeout(5_000) { okDeferred.await() }
        assertEquals("true", (okRes as ExecutionResult.Success).value)

        val cancelDeferred = CoroutineScope(Dispatchers.Default).async {
            defaultProjectSession().execute("""await droidx.ui.confirm("ConfirmCancel", "Proceed?");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("ConfirmCancel").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Cancel").performClick()
        val cancelRes = withTimeout(5_000) { cancelDeferred.await() }
        assertEquals("false", (cancelRes as ExecutionResult.Success).value)
    }

    @Test
    fun uiPrompt_acceptsInputAndHandlesCancelOnRealActivity() = runBlocking {
        val inputDeferred = CoroutineScope(Dispatchers.Default).async {
            defaultProjectSession().execute("""await droidx.ui.prompt("PromptTitle", "Enter name", "init");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("PromptTitle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("script_prompt_input").performTextReplacement("DroidXUser")
        composeRule.onNodeWithText("OK").performClick()
        val inputRes = withTimeout(5_000) { inputDeferred.await() }
        assertEquals("DroidXUser", (inputRes as ExecutionResult.Success).value)

        val cancelDeferred = CoroutineScope(Dispatchers.Default).async {
            defaultProjectSession().execute("""await droidx.ui.prompt("PromptCancel", "Enter name", "init");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("PromptCancel").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Cancel").performClick()
        val cancelRes = withTimeout(5_000) { cancelDeferred.await() }
        assertEquals("null", (cancelRes as ExecutionResult.Success).value)
    }

    @Test
    fun reflectionModeBadge_togglesStrictAndFullHostAccessOnActiveProject() = runBlocking {
        composeRule.onNodeWithTag("reflection_mode_badge").assertIsDisplayed()
        composeRule.onNodeWithText("API: FULL").assertIsDisplayed()

        composeRule.onNodeWithTag("reflection_mode_badge").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("API: STRICT").fetchSemanticsNodes().isNotEmpty()
        }

        val blockedRes = defaultProjectSession().execute(
            """
            try {
              await droidx.android.invokeStatic("java.lang.Runtime", "getRuntime", []);
              return "UNEXPECTED_OK";
            } catch (e) {
              return e.code;
            }
            """.trimIndent()
        )
        assertEquals("ACCESS_DENIED", (blockedRes as ExecutionResult.Success).value)

        composeRule.onNodeWithTag("reflection_mode_badge").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("API: FULL").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun drawerNavigation_replSettingsAndPolicyCustomAllowlistWorkEndToEnd() {
        // 1. Open Side Panel -> REPL -> evaluate JS
        composeRule.onNodeWithTag("drawer_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("REPL").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("drawer_nav_repl").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Eval").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("repl_input").performTextReplacement("10 + 32")
        composeRule.onNodeWithTag("repl_eval_button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("[=>] 42").fetchSemanticsNodes().isNotEmpty()
        }

        // 2. Open Side Panel -> Settings -> adjust parallel background isolates stepper (4 -> 5 -> 4)
        composeRule.onNodeWithTag("drawer_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("drawer_nav_settings").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Max Parallel Background Isolates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("4").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_parallel_plus").performClick()
        assertEquals(5, app.appSettingsStore.settings.value.maxConcurrentBackgroundIsolates)
        composeRule.onNodeWithTag("settings_parallel_minus").performClick()
        assertEquals(4, app.appSettingsStore.settings.value.maxConcurrentBackgroundIsolates)

        // 3. Back to Projects -> Policy tab -> add custom package prefix
        composeRule.onNodeWithTag("drawer_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("Projects").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("drawer_nav_projects").performClick()
        composeRule.onNodeWithTag("project_tab_policy").performClick()
        composeRule.onNodeWithTag("policy_allowlist_input").performScrollTo().performTextReplacement("java.net.")
        composeRule.onNodeWithTag("policy_allowlist_add").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("java.net.").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun fileManagerTab_createsFiltersAndOpensFileInEditor() {
        try {
            composeRule.onNodeWithTag("project_tab_files").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("+ New File").fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("files_new_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("New Project File").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("create_file_path_input").performTextReplacement("ui_test_helper.js")
            composeRule.onNodeWithText("Create").performClick()

            // Creating an editable file opens it right in the Editor tab
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("src/ui_test_helper.js").fetchSemanticsNodes().isNotEmpty()
            }

            // Switch back to Files tab, filter by name, tap card to open again
            composeRule.onNodeWithTag("project_tab_files").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("ui_test_helper.js").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("files_search_input").performTextReplacement("ui_test_helper")
            composeRule.onNodeWithText("ui_test_helper.js").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("src/ui_test_helper.js").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            runBlocking {
                runCatching {
                    app.projectRepository.deleteFile(
                        ProjectRepository.DEFAULT_PROJECT_ID,
                        ProjectFileArea.SRC,
                        "ui_test_helper.js",
                    )
                }
            }
        }
    }

    @Test
    fun drawerNavigation_backgroundAndPermissionsAndPolicyBgSwitchesWork() {
        val originalKeepAlive = runBlocking {
            app.projectRepository.getProject(ProjectRepository.DEFAULT_PROJECT_ID).keepAlive
        }
        try {
            // 1. Open Side Panel -> Background & Jobs
            composeRule.onNodeWithTag("drawer_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("Background & Jobs").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("drawer_nav_background").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("Background Engine").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("bg_active_count").assertIsDisplayed()

            // 2. Open Side Panel -> Permissions
            composeRule.onNodeWithTag("drawer_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("Permissions").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("drawer_nav_permissions").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("Background Survival & Battery").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("permissions_filter_runtime").performClick()
            composeRule.onNodeWithTag("permissions_filter_special").performClick()

            // 3. Back to Projects -> Policy -> toggle keep-alive switch persists to repository
            composeRule.onNodeWithTag("drawer_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                composeRule.onAllNodesWithText("Projects").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("drawer_nav_projects").performClick()
            composeRule.onNodeWithTag("project_tab_policy").performClick()
            composeRule.onNodeWithTag("policy_keep_alive_switch").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                runBlocking {
                    app.projectRepository.getProject(ProjectRepository.DEFAULT_PROJECT_ID).keepAlive != originalKeepAlive
                }
            }
        } finally {
            runBlocking {
                app.projectRepository.updateBackgroundConfig(
                    ProjectRepository.DEFAULT_PROJECT_ID,
                    keepAlive = originalKeepAlive,
                )
            }
        }
    }
}
