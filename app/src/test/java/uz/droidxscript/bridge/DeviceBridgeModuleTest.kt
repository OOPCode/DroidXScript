package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceBridgeModuleTest {

    private fun testHandler(): DeviceApiHandler = DeviceApiHandler(
        infoProvider = { DeviceInfo("14", 34, "Infinix", "X6831") },
        batteryProvider = {
            BatteryInfo(
                level = 84,
                isCharging = true,
                status = "charging",
                plugged = "usb",
                temperatureC = 31.5,
                voltageMv = 4210,
                health = "good",
                present = true,
            )
        },
        networkProvider = {
            NetworkInfo(
                connected = true,
                validated = true,
                metered = false,
                transport = "wifi",
                transports = listOf("wifi"),
            )
        },
        localeProvider = {
            LocaleInfo(
                languageTag = "uz-UZ",
                language = "uz",
                country = "UZ",
                displayName = "Uzbek (Uzbekistan)",
                timezoneId = "Asia/Tashkent",
                timezoneOffsetMs = 18_000_000,
            )
        },
    )

    @Test
    fun deviceBridge_exposesInfoBatteryNetworkAndLocale() = runTest {
        val dispatcher = BridgeDispatcher(listOf(DeviceBridgeModule(testHandler())))
        val ctx = BridgeContext(scriptId = "main", sessionId = "s1")

        val info = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("1", "device.getInfo", JSONObject()), ctx))
        assertTrue(info.getBoolean("success"))
        assertEquals(34, info.getJSONObject("result").getInt("sdkLevel"))

        val battery = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("2", "device.getBattery", JSONObject()), ctx))
        assertTrue(battery.getBoolean("success"))
        val bRes = battery.getJSONObject("result")
        assertEquals(84, bRes.getInt("level"))
        assertTrue(bRes.getBoolean("isCharging"))
        assertEquals("charging", bRes.getString("status"))
        assertEquals("usb", bRes.getString("plugged"))
        assertEquals(31.5, bRes.getDouble("temperatureC"), 0.001)
        assertEquals(4210, bRes.getInt("voltageMv"))
        assertEquals("good", bRes.getString("health"))
        assertTrue(bRes.getBoolean("present"))

        val network = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("3", "device.getNetwork", JSONObject()), ctx))
        assertTrue(network.getBoolean("success"))
        val nRes = network.getJSONObject("result")
        assertTrue(nRes.getBoolean("connected"))
        assertTrue(nRes.getBoolean("validated"))
        assertFalse(nRes.getBoolean("metered"))
        assertEquals("wifi", nRes.getString("transport"))
        assertEquals(listOf("wifi"), List(nRes.getJSONArray("transports").length()) { nRes.getJSONArray("transports").getString(it) })

        val locale = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("4", "device.getLocale", JSONObject()), ctx))
        assertTrue(locale.getBoolean("success"))
        val lRes = locale.getJSONObject("result")
        assertEquals("uz-UZ", lRes.getString("languageTag"))
        assertEquals("uz", lRes.getString("language"))
        assertEquals("UZ", lRes.getString("country"))
        assertEquals("Asia/Tashkent", lRes.getString("timezoneId"))
        assertEquals(18_000_000, lRes.getInt("timezoneOffsetMs"))
    }

    @Test
    fun deviceBridge_mapsSecurityExceptionToPermissionDenied() = runTest {
        val handler = DeviceApiHandler(
            networkProvider = {
                throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, "ACCESS_NETWORK_STATE denied")
            }
        )
        val dispatcher = BridgeDispatcher(listOf(DeviceBridgeModule(handler)))
        val resp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("5", "device.getNetwork", JSONObject()),
                BridgeContext(scriptId = "main"),
            )
        )
        assertFalse(resp.getBoolean("success"))
        assertEquals(BridgeErrorCode.PERMISSION_DENIED.name, resp.getJSONObject("error").getString("code"))
    }
}
