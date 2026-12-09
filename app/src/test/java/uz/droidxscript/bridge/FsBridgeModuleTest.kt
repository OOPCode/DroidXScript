package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.storage.WorkspaceFileStore
import java.nio.file.Files

class FsBridgeModuleTest {

    @Test
    fun fsDispatch_supportsCrudListingAndErrorMapping() = runTest {
        val tempRoot = Files.createTempDirectory("fs_bridge_test").toFile()
        try {
            val store = WorkspaceFileStore(tempRoot)
            val dispatcher = BridgeDispatcher(listOf(FsBridgeModule(store)))
            val ctx = BridgeContext("test", "s1")

            val writeResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "1",
                        "fs.writeText",
                        JSONObject().put("path", "dir/a.txt").put("content", "abc"),
                    ),
                    ctx,
                )
            )
            assertTrue(writeResp.getBoolean("success"))

            val readResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("2", "fs.readText", JSONObject().put("path", "dir/a.txt")),
                    ctx,
                )
            )
            assertEquals("abc", readResp.getJSONObject("result").getString("content"))

            val listResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("3", "fs.list", JSONObject().put("path", "dir")),
                    ctx,
                )
            )
            assertEquals("a.txt", listResp.getJSONObject("result").getJSONArray("entries").getJSONObject(0).getString("name"))

            val escapeResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("4", "fs.readText", JSONObject().put("path", "../../secret.txt")),
                    ctx,
                )
            )
            assertFalse(escapeResp.getBoolean("success"))
            assertEquals(BridgeErrorCode.ACCESS_DENIED.name, escapeResp.getJSONObject("error").getString("code"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
