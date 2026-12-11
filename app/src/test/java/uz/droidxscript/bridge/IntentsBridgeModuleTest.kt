package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.platform.InboundIntentPayload
import uz.droidxscript.platform.LaunchIntentStore

class IntentsBridgeModuleTest {

    @Test
    fun intentsBridge_dispatchesGatewayCallsAndConsumesLastIntent() = runTest {
        val store = LaunchIntentStore()
        store.record(
            InboundIntentPayload(
                action = "android.intent.action.SEND",
                mimeType = "text/plain",
                text = "Shared text",
                subject = "Subj",
            )
        )

        var openedUrl: String? = null
        var sharedText: Pair<String, String?>? = null
        var launchedPkg: String? = null
        var sentAction: String? = null

        val fakeGateway = object : IntentGateway {
            override fun openUrl(url: String) { openedUrl = url }
            override fun shareText(text: String, title: String?) { sharedText = text to title }
            override fun launchApp(packageName: String): Boolean {
                launchedPkg = packageName
                return packageName == "com.example.ok"
            }
            override fun sendBroadcast(action: String, extras: Map<String, Any?>, targetPackage: String?) {
                sentAction = action
            }
        }

        val dispatcher = BridgeDispatcher(listOf(IntentsBridgeModule(store, fakeGateway)))
        val ctx = BridgeContext("p1", "s1")

        // Peek preserves payload
        val peek = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("1", "intents.getLastIntent", JSONObject()), ctx))
        assertTrue(peek.getJSONObject("result").getBoolean("hasIntent"))
        assertEquals("Shared text", peek.getJSONObject("result").getJSONObject("intent").getString("text"))

        // Consume clears payload
        val consume = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("2", "intents.getLastIntent", JSONObject().put("consume", true)), ctx))
        assertTrue(consume.getJSONObject("result").getBoolean("hasIntent"))
        val after = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("3", "intents.getLastIntent", JSONObject()), ctx))
        assertFalse(after.getJSONObject("result").getBoolean("hasIntent"))

        dispatcher.dispatch(InboundBridgeMessage.Request("4", "intents.openUrl", JSONObject().put("url", "https://droidx.uz")), ctx)
        assertEquals("https://droidx.uz", openedUrl)

        dispatcher.dispatch(InboundBridgeMessage.Request("5", "intents.shareText", JSONObject().put("text", "hi").put("title", "T")), ctx)
        assertEquals("hi" to "T", sharedText)

        val launchOk = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("6", "intents.launchApp", JSONObject().put("packageName", "com.example.ok")), ctx))
        assertEquals("com.example.ok", launchedPkg)
        assertTrue(launchOk.getJSONObject("result").getBoolean("launched"))

        dispatcher.dispatch(
            InboundBridgeMessage.Request(
                "7",
                "intents.sendBroadcast",
                JSONObject().put("action", "uz.droidx.PING").put("extras", JSONObject().put("n", 1)),
            ),
            ctx,
        )
        assertEquals("uz.droidx.PING", sentAction)
    }

    @Test
    fun getLastIntent_hidesTargetedProjectIntentFromOtherProjects() = runTest {
        val store = LaunchIntentStore()
        store.record(
            InboundIntentPayload(
                action = "uz.droidx.action.RUN_PROJECT",
                projectId = "proj-target",
            )
        )
        val fakeGateway = object : IntentGateway {
            override fun openUrl(url: String) = Unit
            override fun shareText(text: String, title: String?) = Unit
            override fun launchApp(packageName: String): Boolean = false
            override fun sendBroadcast(action: String, extras: Map<String, Any?>, targetPackage: String?) = Unit
        }
        val dispatcher = BridgeDispatcher(listOf(IntentsBridgeModule(store, fakeGateway)))

        // Unrelated project cannot see or consume targeted intent
        val otherResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("1", "intents.getLastIntent", JSONObject().put("consume", true)),
                BridgeContext("proj-other", "s-other"),
            )
        )
        assertFalse(otherResp.getJSONObject("result").getBoolean("hasIntent"))

        // Target project still sees and consumes it
        val targetResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("2", "intents.getLastIntent", JSONObject().put("consume", true)),
                BridgeContext("proj-target", "s-target"),
            )
        )
        assertTrue(targetResp.getJSONObject("result").getBoolean("hasIntent"))
        assertEquals("proj-target", targetResp.getJSONObject("result").getJSONObject("intent").getString("projectId"))
    }
}
