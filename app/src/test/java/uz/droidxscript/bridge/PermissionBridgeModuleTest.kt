package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.droidxscript.platform.PermissionCoordinator

class PermissionBridgeModuleTest {

    @Test
    fun checkAndRequest_handleGrantedDeniedAndUnattachedActivityCleanly() = runTest {
        val grantedSet = mutableSetOf("android.permission.INTERNET", "android.permission.VIBRATE")
        val coordinator = PermissionCoordinator(
            appContext = null,
            permissionChecker = { _, perm -> perm in grantedSet },
        )
        val dispatcher = BridgeDispatcher(listOf(PermissionBridgeModule(coordinator)))
        val ctx = BridgeContext(scriptId = "test", sessionId = "s1")

        val checkGranted = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "1",
                    "permissions.check",
                    JSONObject().put("permission", "android.permission.INTERNET"),
                ),
                ctx,
            )
        )
        assertTrue(checkGranted.getBoolean("success"))
        assertTrue(checkGranted.getJSONObject("result").getBoolean("granted"))
        assertEquals("granted", checkGranted.getJSONObject("result").getString("status"))

        val checkDenied = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "2",
                    "permissions.check",
                    JSONObject().put("permission", "android.permission.CAMERA"),
                ),
                ctx,
            )
        )
        assertTrue(checkDenied.getBoolean("success"))
        assertFalse(checkDenied.getJSONObject("result").getBoolean("granted"))
        assertEquals("denied", checkDenied.getJSONObject("result").getString("status"))

        val checkMultiple = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "3",
                    "permissions.checkMultiple",
                    JSONObject().put(
                        "permissions",
                        JSONArray().put("android.permission.INTERNET").put("android.permission.CAMERA"),
                    ),
                ),
                ctx,
            )
        )
        val multiResults = checkMultiple.getJSONObject("result").getJSONObject("results")
        assertTrue(multiResults.getBoolean("android.permission.INTERNET"))
        assertFalse(multiResults.getBoolean("android.permission.CAMERA"))

        // Requesting an already-granted permission returns immediately without needing an Activity
        val reqGranted = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "4",
                    "permissions.request",
                    JSONObject().put("permission", "android.permission.VIBRATE"),
                ),
                ctx,
            )
        )
        assertTrue(reqGranted.getBoolean("success"))
        assertTrue(reqGranted.getJSONObject("result").getBoolean("granted"))

        // Requesting an ungranted permission without an attached foreground Activity fails cleanly
        val reqHeadless = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "5",
                    "permissions.request",
                    JSONObject().put("permission", "android.permission.CAMERA"),
                ),
                ctx,
            )
        )
        assertFalse(reqHeadless.getBoolean("success"))
        assertEquals(BridgeErrorCode.UNSUPPORTED.name, reqHeadless.getJSONObject("error").getString("code"))

        // Blank permission fails with INVALID_ARGS
        val invalid = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "6",
                    "permissions.check",
                    JSONObject().put("permission", "   "),
                ),
                ctx,
            )
        )
        assertFalse(invalid.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, invalid.getJSONObject("error").getString("code"))
    }
}
