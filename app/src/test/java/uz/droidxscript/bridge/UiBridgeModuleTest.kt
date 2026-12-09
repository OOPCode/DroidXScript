package uz.droidxscript.bridge

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.platform.ScriptUiDialog
import uz.droidxscript.platform.UiCoordinator

class UiBridgeModuleTest {

    @Test
    fun uiDialogs_completeOnUserAction_failHeadless_andCancelOnSessionClose() = runTest {
        // Headless -> UNSUPPORTED
        val headless = UiCoordinator(appContext = null, hasForegroundActivity = { false })
        val headlessDispatcher = BridgeDispatcher(listOf(UiBridgeModule(headless)))
        val ctx = BridgeContext("test", "sess-ui")

        val unsupportedResp = JSONObject(
            headlessDispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "1",
                    "ui.alert",
                    JSONObject().put("title", "Hi").put("message", "World"),
                ),
                ctx,
            )
        )
        assertFalse(unsupportedResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.UNSUPPORTED.name, unsupportedResp.getJSONObject("error").getString("code"))

        // Foreground -> confirm & prompt succeed
        val fg = UiCoordinator(appContext = null, hasForegroundActivity = { true })
        val fgDispatcher = BridgeDispatcher(listOf(UiBridgeModule(fg)))

        val confirmJob = async {
            JSONObject(
                fgDispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "2",
                        "ui.confirm",
                        JSONObject().put("title", "Sure?").put("message", "Proceed"),
                    ),
                    ctx,
                )
            )
        }
        while (fg.activeDialog.value == null) {
            delay(10)
        }
        val confirmDialog = fg.activeDialog.value as ScriptUiDialog.Confirm
        fg.submitConfirm(confirmDialog.id, true)
        val confirmResp = confirmJob.await()
        assertTrue(confirmResp.getBoolean("success"))
        assertTrue(confirmResp.getJSONObject("result").getBoolean("confirmed"))

        val promptJob = async {
            JSONObject(
                fgDispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "3",
                        "ui.prompt",
                        JSONObject().put("title", "Name").put("message", "Enter").put("defaultValue", "x"),
                    ),
                    ctx,
                )
            )
        }
        while (fg.activeDialog.value == null) {
            delay(10)
        }
        val promptDialog = fg.activeDialog.value as ScriptUiDialog.Prompt
        fg.submitPrompt(promptDialog.id, "DroidX")
        val promptResp = promptJob.await()
        assertEquals("DroidX", promptResp.getJSONObject("result").getString("value"))

        // Session cancellation closes active dialog cleanly with CANCELLED
        val cancelJob = async {
            JSONObject(
                fgDispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "4",
                        "ui.alert",
                        JSONObject().put("title", "Wait").put("message", "Cancel me"),
                    ),
                    ctx,
                )
            )
        }
        while (fg.activeDialog.value == null) {
            delay(10)
        }
        fg.cancelSession("sess-ui")
        val cancelResp = cancelJob.await()
        assertFalse(cancelResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.CANCELLED.name, cancelResp.getJSONObject("error").getString("code"))

        // Config change detach preserves dialog; non-config detach cancels it cleanly
        val rotateJob = async {
            JSONObject(
                fgDispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "5",
                        "ui.confirm",
                        JSONObject().put("title", "Rotate").put("message", "Keep me"),
                    ),
                    ctx,
                )
            )
        }
        while (fg.activeDialog.value == null) {
            delay(10)
        }
        fg.detachActivity(isChangingConfigurations = true)
        val preserved = fg.activeDialog.value as ScriptUiDialog.Confirm
        fg.submitConfirm(preserved.id, true)
        assertTrue(rotateJob.await().getJSONObject("result").getBoolean("confirmed"))

        val finishJob = async {
            JSONObject(
                fgDispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "6",
                        "ui.alert",
                        JSONObject().put("title", "Finish").put("message", "Cancel on finish"),
                    ),
                    ctx,
                )
            )
        }
        while (fg.activeDialog.value == null) {
            delay(10)
        }
        fg.detachActivity(isChangingConfigurations = false)
        val finishResp = finishJob.await()
        assertFalse(finishResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.CANCELLED.name, finishResp.getJSONObject("error").getString("code"))
    }
}
