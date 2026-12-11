package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.background.DroidXEventBus

class EventsBridgeModuleTest {

    @Test
    fun eventsBridge_subscribeEmitRecentAndUnsubscribeWork() = runTest {
        val bus = DroidXEventBus()
        val dispatcher = BridgeDispatcher(listOf(EventsBridgeModule(bus)))
        val capturedEvents = mutableListOf<JSONObject>()
        val ctx = BridgeContext(
            scriptId = "proj-a",
            sessionId = "sess-a",
            postEvent = { event, payload ->
                if (event == "bus_event") {
                    capturedEvents += payload
                }
            },
        )

        val subResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("1", "events.subscribe", JSONObject().put("topic", "sync.done")),
                ctx,
            )
        )
        assertTrue(subResp.getBoolean("success"))
        val subId = subResp.getJSONObject("result").getString("subId")

        val emitResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "2",
                    "events.emit",
                    JSONObject().put("topic", "sync.done").put("payload", JSONObject().put("count", 5)),
                ),
                BridgeContext("proj-b", "sess-b"),
            )
        )
        assertTrue(emitResp.getBoolean("success"))
        assertEquals(1, capturedEvents.size)
        assertEquals("proj-b", capturedEvents[0].getString("sourceProjectId"))
        assertEquals(5, capturedEvents[0].getJSONObject("payload").getInt("count"))

        val recentResp = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("3", "events.recent", JSONObject().put("topic", "sync.done")), ctx)
        )
        assertEquals(1, recentResp.getJSONObject("result").getJSONArray("events").length())

        val unsubResp = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("4", "events.unsubscribe", JSONObject().put("subId", subId)), ctx)
        )
        assertTrue(unsubResp.getJSONObject("result").getBoolean("unsubscribed"))
    }
}
