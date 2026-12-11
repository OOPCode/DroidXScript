package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.background.ExecutionTrigger
import uz.droidxscript.background.LifecycleRegistry

class LifecycleBridgeModuleTest {

    @Test
    fun lifecycleModule_tracksInteractiveAndBackgroundSessionsAndOnStopAck() = runTest {
        val registry = LifecycleRegistry()
        val dispatcher = BridgeDispatcher(listOf(LifecycleBridgeModule(registry)))

        // 1. Interactive fallback session (unregistered -> isBackground = false, keepAlive not applied)
        val interactiveCtx = BridgeContext(scriptId = "default", sessionId = "default#1")
        val interState = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("l1", "lifecycle.getState", JSONObject()), interactiveCtx)
        ).getJSONObject("result")
        assertFalse(interState.getBoolean("isBackground"))
        assertEquals("interactive", interState.getString("trigger"))

        val interKeepAlive = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("l2", "lifecycle.keepAlive", JSONObject().put("enabled", true)),
                interactiveCtx,
            )
        ).getJSONObject("result")
        assertFalse(interKeepAlive.getBoolean("applied"))

        // 2. Registered background session
        var lastKeepAlive: Boolean? = null
        val bgSessionId = "bg:proj1#1"
        registry.registerSession(
            sessionId = bgSessionId,
            projectId = "proj1",
            isBackground = true,
            trigger = ExecutionTrigger.BACKGROUND_SERVICE,
            initialKeepAlive = true,
            onKeepAliveChanged = { lastKeepAlive = it },
        )
        val bgCtx = BridgeContext(scriptId = "proj1", sessionId = bgSessionId)

        val bgState = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("l3", "lifecycle.getState", JSONObject()), bgCtx)
        ).getJSONObject("result")
        assertTrue(bgState.getBoolean("isBackground"))
        assertTrue(bgState.getBoolean("keepAlive"))
        assertEquals("background_service", bgState.getString("trigger"))

        // Invalid arg for keepAlive -> INVALID_ARGS
        val badKeepAlive = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("l4", "lifecycle.keepAlive", JSONObject().put("enabled", "yes")),
                bgCtx,
            )
        )
        assertFalse(badKeepAlive.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, badKeepAlive.getJSONObject("error").getString("code"))

        // Disable keepAlive -> notifies callback
        val disableResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("l5", "lifecycle.keepAlive", JSONObject().put("enabled", false)),
                bgCtx,
            )
        ).getJSONObject("result")
        assertTrue(disableResp.getBoolean("applied"))
        assertFalse(disableResp.getBoolean("keepAlive"))
        assertEquals(false, lastKeepAlive)

        // onStop registration and ack
        dispatcher.dispatch(InboundBridgeMessage.Request("l6", "lifecycle.registerOnStop", JSONObject()), bgCtx)
        assertTrue(registry.hasOnStopHandler(bgSessionId))
        val deferred = registry.prepareStopAck(bgSessionId)
        assertFalse(deferred.isCompleted)
        dispatcher.dispatch(InboundBridgeMessage.Request("l7", "lifecycle.ackStop", JSONObject()), bgCtx)
        assertTrue(deferred.isCompleted)
    }
}
