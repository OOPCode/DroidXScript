package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationBridgeModuleTest {

    private class FakeNotificationGateway(
        var permitted: Boolean = true,
        var enabled: Boolean = true,
    ) : NotificationGateway {
        val shown = linkedMapOf<String, String>()

        override fun hasPermission(): Boolean = permitted
        override fun areNotificationsEnabled(): Boolean = permitted && enabled

        override fun show(
            scriptId: String,
            logicalId: String,
            title: String,
            body: String,
            priority: String,
            ongoing: Boolean,
            silent: Boolean,
        ): String {
            if (!areNotificationsEnabled()) {
                throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, "Notifications permission missing")
            }
            shown["$scriptId/$logicalId"] = "$title:$body:$priority:$ongoing:$silent"
            return logicalId
        }

        override fun cancel(scriptId: String, logicalId: String): Boolean {
            return shown.remove("$scriptId/$logicalId") != null
        }

        override fun cancelAll(scriptId: String): Int {
            val prefix = "$scriptId/"
            val keys = shown.keys.filter { it.startsWith(prefix) }
            keys.forEach { shown.remove(it) }
            return keys.size
        }
    }

    @Test
    fun notificationsModule_handlesShowCancelPermissionAndValidation() = runTest {
        val gateway = FakeNotificationGateway()
        val dispatcher = BridgeDispatcher(listOf(NotificationBridgeModule(gateway)))
        val ctx = BridgeContext(scriptId = "proj-a")

        val enabledResp = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("n1", "notifications.areEnabled", JSONObject()), ctx)
        )
        assertTrue(enabledResp.getBoolean("success"))
        assertTrue(enabledResp.getJSONObject("result").getBoolean("enabled"))

        val showResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "n2",
                    "notifications.show",
                    JSONObject()
                        .put("id", "alert1")
                        .put("title", "Sensor Alert")
                        .put("body", "Threshold exceeded")
                        .put("priority", "high"),
                ),
                ctx,
            )
        )
        assertTrue(showResp.getBoolean("success"))
        assertEquals("alert1", showResp.getJSONObject("result").getString("id"))
        assertEquals("Sensor Alert:Threshold exceeded:high:false:false", gateway.shown["proj-a/alert1"])

        // Invalid priority -> INVALID_ARGS
        val badPriority = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "n3",
                    "notifications.show",
                    JSONObject().put("priority", "urgent"),
                ),
                ctx,
            )
        )
        assertFalse(badPriority.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, badPriority.getJSONObject("error").getString("code"))

        // Cancel & CancelAll
        val cancelResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("n4", "notifications.cancel", JSONObject().put("id", "alert1")),
                ctx,
            )
        )
        assertTrue(cancelResp.getJSONObject("result").getBoolean("cancelled"))

        dispatcher.dispatch(
            InboundBridgeMessage.Request("n5", "notifications.show", JSONObject().put("title", "Auto")),
            ctx,
        )
        val cancelAllResp = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("n6", "notifications.cancelAll", JSONObject()), ctx)
        )
        assertEquals(1, cancelAllResp.getJSONObject("result").getInt("cancelledCount"))

        // Denied when permission missing
        gateway.permitted = false
        val deniedResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("n7", "notifications.show", JSONObject().put("title", "Blocked")),
                ctx,
            )
        )
        assertFalse(deniedResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.PERMISSION_DENIED.name, deniedResp.getJSONObject("error").getString("code"))
    }
}
