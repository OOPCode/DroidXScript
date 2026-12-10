package uz.droidxscript

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.RuntimeStatus

/**
 * End-to-end instrumentation tests against the live [MainActivity] Compose UI,
 * covering `droidx.ui.*` Material 3 dialogs and dynamic reflection mode toggling.
 */
@RunWith(AndroidJUnit4::class)
class UiAndActivityIntegrationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val app: MainApplication
        get() = composeRule.activity.application as MainApplication

    @Before
    fun awaitRuntimeReady() {
        app.reflectionRuntime.setAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
        app.persistReflectionAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
        composeRule.waitUntil(timeoutMillis = 15_000) {
            app.runtimeManager.snapshot.value.status == RuntimeStatus.READY
        }
    }

    @After
    fun restoreDefaultMode() {
        app.reflectionRuntime.setAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
        app.persistReflectionAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
    }

    @Test
    fun uiAlertAndToast_renderAndResolveOnRealActivity() = runBlocking {
        val deferred = async(Dispatchers.Default) {
            app.runtimeManager.executeScript(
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
        val okDeferred = async(Dispatchers.Default) {
            app.runtimeManager.executeScript("""await droidx.ui.confirm("ConfirmTitle", "Proceed?");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("ConfirmTitle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("OK").performClick()
        val okRes = withTimeout(5_000) { okDeferred.await() }
        assertEquals("true", (okRes as ExecutionResult.Success).value)

        val cancelDeferred = async(Dispatchers.Default) {
            app.runtimeManager.executeScript("""await droidx.ui.confirm("ConfirmCancel", "Proceed?");""")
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
        val inputDeferred = async(Dispatchers.Default) {
            app.runtimeManager.executeScript("""await droidx.ui.prompt("PromptTitle", "Enter name", "init");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("PromptTitle").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("script_prompt_input").performTextReplacement("DroidXUser")
        composeRule.onNodeWithText("OK").performClick()
        val inputRes = withTimeout(5_000) { inputDeferred.await() }
        assertEquals("DroidXUser", (inputRes as ExecutionResult.Success).value)

        val cancelDeferred = async(Dispatchers.Default) {
            app.runtimeManager.executeScript("""await droidx.ui.prompt("PromptCancel", "Enter name", "init");""")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("PromptCancel").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Cancel").performClick()
        val cancelRes = withTimeout(5_000) { cancelDeferred.await() }
        assertEquals("null", (cancelRes as ExecutionResult.Success).value)
    }

    @Test
    fun reflectionModeBadge_togglesStrictAndFullHostAccessInUi() = runBlocking {
        composeRule.onNodeWithTag("reflection_mode_badge").assertIsDisplayed()
        composeRule.onNodeWithText("API: FULL").assertIsDisplayed()

        composeRule.onNodeWithTag("reflection_mode_badge").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithText("API: STRICT").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(ReflectionAccessMode.STRICT, app.reflectionRuntime.accessMode)

        val blockedRes = app.runtimeManager.executeScript(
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
        assertEquals(ReflectionAccessMode.FULL_HOST_ACCESS, app.reflectionRuntime.accessMode)
    }
}
