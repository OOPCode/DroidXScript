package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeDispatcherTest {

    @Test
    fun dispatch_deviceGetInfo_returnsDeviceMetadata() = runTest {
        val handler = DeviceApiHandler {
            DeviceInfo(
                androidVersion = "13",
                sdkLevel = 33,
                manufacturer = "INFINIX",
                model = "Infinix X6831",
            )
        }
        val dispatcher = BridgeDispatcher(handler)

        assertEquals(
            setOf("device.getInfo", "device.getBattery", "device.getNetwork", "device.getLocale"),
            dispatcher.allowedMethods(),
        )

        val responseRaw = dispatcher.dispatch(
            InboundBridgeMessage.Request(
                id = "request-1",
                method = "device.getInfo",
                args = JSONObject(),
            )
        )
        val response = JSONObject(responseRaw)

        assertTrue(response.getBoolean("success"))
        val result = response.getJSONObject("result")
        assertEquals("13", result.getString("androidVersion"))
        assertEquals(33, result.getInt("sdkLevel"))
        assertEquals("INFINIX", result.getString("manufacturer"))
        assertEquals("Infinix X6831", result.getString("model"))
    }

    @Test
    fun dispatch_unknownMethod_returnsMethodNotFoundError() = runTest {
        val dispatcher = BridgeDispatcher(
            DeviceApiHandler {
                DeviceInfo("13", 33, "Test", "Model")
            }
        )

        val responseRaw = dispatcher.dispatch(
            InboundBridgeMessage.Request(
                id = "request-9",
                method = "fs.readFile",
                args = JSONObject(),
            )
        )
        val response = JSONObject(responseRaw)

        assertFalse(response.getBoolean("success"))
        assertEquals("request-9", response.getString("id"))
        assertEquals(
            BridgeErrorCode.METHOD_NOT_FOUND.name,
            response.getJSONObject("error").getString("code"),
        )
    }

    @Test
    fun dispatch_throwingHandler_returnsInternalError() = runTest {
        val dispatcher = BridgeDispatcher(
            DeviceApiHandler {
                error("Simulated failure")
            }
        )

        val responseRaw = dispatcher.dispatch(
            InboundBridgeMessage.Request(
                id = "request-10",
                method = "device.getInfo",
                args = JSONObject(),
            )
        )
        val response = JSONObject(responseRaw)

        assertFalse(response.getBoolean("success"))
        val errorObj = response.getJSONObject("error")
        assertEquals(BridgeErrorCode.INTERNAL_ERROR.name, errorObj.getString("code"))
        assertEquals("Simulated failure", errorObj.getString("message"))
    }

    @Test
    fun multiModule_validatesPrefixesAndPropagatesBridgeExceptionAndCancellation() = runTest {
        val customModule = object : BridgeModule {
            override val namespace: String = "custom"
            override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
                "custom.fail" to { _, _ ->
                    throw BridgeException(BridgeErrorCode.QUOTA_EXCEEDED, "Custom limit hit")
                },
                "custom.ok" to { ctx, _ ->
                    JSONObject().put("scriptId", ctx.scriptId)
                },
            )
        }
        val dispatcher = BridgeDispatcher(
            listOf(
                DeviceBridgeModule(DeviceApiHandler { DeviceInfo("13", 33, "T", "M") }),
                customModule,
            )
        )

        assertEquals(
            setOf(
                "device.getInfo",
                "device.getBattery",
                "device.getNetwork",
                "device.getLocale",
                "custom.fail",
                "custom.ok",
            ),
            dispatcher.allowedMethods(),
        )

        val okResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("m1", "custom.ok", JSONObject()),
                BridgeContext(scriptId = "abc"),
            )
        )
        assertEquals("abc", okResp.getJSONObject("result").getString("scriptId"))

        val errResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("m2", "custom.fail", JSONObject()),
                BridgeContext(scriptId = "abc"),
            )
        )
        assertFalse(errResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.QUOTA_EXCEEDED.name, errResp.getJSONObject("error").getString("code"))
        assertEquals("Custom limit hit", errResp.getJSONObject("error").getString("message"))

        val cancelledResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("m3", "custom.ok", JSONObject()),
                BridgeContext(scriptId = "abc", isCancelled = { true }),
            )
        )
        assertFalse(cancelledResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.INTERNAL_ERROR.name, cancelledResp.getJSONObject("error").getString("code"))

        val capabilityBlocked = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("m4", "custom.ok", JSONObject()),
                BridgeContext(scriptId = "abc", capabilityChecker = { ns -> ns != "custom" }),
            )
        )
        assertFalse(capabilityBlocked.getBoolean("success"))
        assertEquals(BridgeErrorCode.ACCESS_DENIED.name, capabilityBlocked.getJSONObject("error").getString("code"))
    }

    @Test
    fun constructor_rejectsInvalidNamespacePrefixAndDuplicates() {
        val badPrefixModule = object : BridgeModule {
            override val namespace: String = "alpha"
            override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
                "beta.run" to { _, _ -> JSONObject() },
            )
        }
        assertTrue(runCatching { BridgeDispatcher(listOf(badPrefixModule)) }.exceptionOrNull() is IllegalArgumentException)

        val dupModule = object : BridgeModule {
            override val namespace: String = "device"
            override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
                "device.getInfo" to { _, _ -> JSONObject() },
            )
        }
        assertTrue(
            runCatching {
                BridgeDispatcher(listOf(DeviceBridgeModule(), dupModule))
            }.exceptionOrNull() is IllegalArgumentException
        )
    }
}
