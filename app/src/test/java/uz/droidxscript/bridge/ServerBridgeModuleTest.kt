package uz.droidxscript.bridge

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.server.LocalHttpServerManager
import java.net.HttpURLConnection
import java.net.URL

class ServerBridgeModuleTest {

    @Test
    fun serverBridge_roundTripsHttpRequestOverEventsAndRespond() = runBlocking {
        val manager = LocalHttpServerManager(requestTimeoutMs = 3_000L)
        try {
            val module = ServerBridgeModule(manager)
            val dispatcher = BridgeDispatcher(listOf(module))
            val eventDeferred = CompletableDeferred<JSONObject>()
            val ctx = BridgeContext(
                scriptId = "p1",
                sessionId = "s1",
                postEvent = { event, payload ->
                    if (event == "server_request") {
                        eventDeferred.complete(payload)
                    }
                },
            )

            val startRes = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("1", "server.start", JSONObject().put("host", "127.0.0.1").put("port", 0)),
                    ctx,
                )
            )
            assertTrue(startRes.getBoolean("success"))
            val url = startRes.getJSONObject("result").getString("url")
            val serverId = startRes.getJSONObject("result").getString("serverId")

            val clientDeferred = async(Dispatchers.IO) {
                val conn = URL("$url/hello?name=world").openConnection() as HttpURLConnection
                val code = conn.responseCode
                val text = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                code to text
            }

            val inbound = eventDeferred.await()
            assertEquals("/hello", inbound.getString("path"))
            assertEquals("world", inbound.getJSONObject("query").getString("name"))

            val respRes = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "2",
                        "server.respond",
                        JSONObject()
                            .put("requestId", inbound.getString("requestId"))
                            .put("status", 200)
                            .put("headers", JSONObject().put("Content-Type", "application/json"))
                            .put("body", """{"ok":true}"""),
                    ),
                    ctx,
                )
            )
            assertTrue(respRes.getJSONObject("result").getBoolean("delivered"))

            val (code, text) = clientDeferred.await()
            assertEquals(200, code)
            assertEquals("""{"ok":true}""", text)

            val stopRes = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("3", "server.stop", JSONObject().put("serverId", serverId)),
                    ctx,
                )
            )
            assertTrue(stopRes.getJSONObject("result").getBoolean("stopped"))

            val listAfter = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("4", "server.list", JSONObject()), ctx))
            assertEquals(0, listAfter.getJSONObject("result").getJSONArray("servers").length())
            assertFalse(manager.stopServer("s1", serverId))
        } finally {
            manager.shutdown()
        }
    }
}
