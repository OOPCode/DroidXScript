package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uz.droidxscript.storage.ScriptStorageStore

class StorageBridgeModuleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun storageDispatch_supportsAllOperationsAndCrossScriptIsolation() = runTest {
        val store = ScriptStorageStore(tempFolder.newFolder("files"))
        val dispatcher = BridgeDispatcher(
            listOf(
                DeviceBridgeModule(DeviceApiHandler { DeviceInfo("13", 33, "Test", "Device") }),
                StorageBridgeModule(store),
            )
        )

        assertEquals(
            setOf(
                "device.getInfo",
                "device.getBattery",
                "device.getNetwork",
                "device.getLocale",
                "storage.get",
                "storage.set",
                "storage.remove",
                "storage.clear",
                "storage.keys",
            ),
            dispatcher.allowedMethods(),
        )

        val ctxA = BridgeContext(scriptId = "script-a")
        val ctxB = BridgeContext(scriptId = "script-b")

        // Missing key -> found = false
        val missingResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r1", "storage.get", JSONObject().put("key", "count")),
                ctxA,
            )
        )
        assertTrue(missingResp.getBoolean("success"))
        assertFalse(missingResp.getJSONObject("result").getBoolean("found"))

        // Set null + typed object in script-a
        dispatcher.dispatch(
            InboundBridgeMessage.Request(
                "r2",
                "storage.set",
                JSONObject().put("key", "nullVal").put("value", JSONObject.NULL),
            ),
            ctxA,
        )
        dispatcher.dispatch(
            InboundBridgeMessage.Request(
                "r3",
                "storage.set",
                JSONObject().put("key", "__proto__").put("value", JSONObject().put("x", 7)),
            ),
            ctxA,
        )

        // Verify null returns found=true & value=null
        val nullGetResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r4", "storage.get", JSONObject().put("key", "nullVal")),
                ctxA,
            )
        )
        assertTrue(nullGetResp.getJSONObject("result").getBoolean("found"))
        assertTrue(nullGetResp.getJSONObject("result").isNull("value"))

        // Verify __proto__ stored safely and isolated from script-b
        val protoRespA = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r5", "storage.get", JSONObject().put("key", "__proto__")),
                ctxA,
            )
        )
        assertEquals(7, protoRespA.getJSONObject("result").getJSONObject("value").getInt("x"))

        val protoRespB = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r6", "storage.get", JSONObject().put("key", "__proto__")),
                ctxB,
            )
        )
        assertFalse(protoRespB.getJSONObject("result").getBoolean("found"))

        // Keys & remove & clear
        val keysResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r7", "storage.keys", JSONObject()),
                ctxA,
            )
        )
        assertEquals(listOf("__proto__", "nullVal").toString(), keysResp.getJSONObject("result").getJSONArray("keys").let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        }.toString())

        val removeResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r8", "storage.remove", JSONObject().put("key", "__proto__")),
                ctxA,
            )
        )
        assertTrue(removeResp.getJSONObject("result").getBoolean("removed"))

        dispatcher.dispatch(
            InboundBridgeMessage.Request("r9", "storage.clear", JSONObject()),
            ctxA,
        )
        val keysAfterClear = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("r10", "storage.keys", JSONObject()),
                ctxA,
            )
        )
        assertEquals(0, keysAfterClear.getJSONObject("result").getJSONArray("keys").length())
    }

    @Test
    fun storageDispatch_mapsErrorsCorrectly() = runTest {
        val store = ScriptStorageStore(tempFolder.newFolder("files"))
        val dispatcher = BridgeDispatcher(listOf(StorageBridgeModule(store)))
        val ctx = BridgeContext(scriptId = "script-x")

        // Missing value arg -> INVALID_ARGS
        val invalidArgs = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("e1", "storage.set", JSONObject().put("key", "a")),
                ctx,
            )
        )
        assertFalse(invalidArgs.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, invalidArgs.getJSONObject("error").getString("code"))

        // Oversized UTF-8 value -> QUOTA_EXCEEDED
        val quotaResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "e2",
                    "storage.set",
                    JSONObject().put("key", "big").put("value", "é".repeat(33_000)),
                ),
                ctx,
            )
        )
        assertFalse(quotaResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.QUOTA_EXCEEDED.name, quotaResp.getJSONObject("error").getString("code"))

        // Deleted script -> STORAGE_ERROR
        store.deleteStorage("script-x")
        val deletedResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("e3", "storage.set", JSONObject().put("key", "a").put("value", 1)),
                ctx,
            )
        )
        assertFalse(deletedResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.STORAGE_ERROR.name, deletedResp.getJSONObject("error").getString("code"))
    }
}
