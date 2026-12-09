package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class CryptoBridgeModuleTest {

    @Test
    fun cryptoOperations_matchKnownVectorsAndValidateArgs() = runTest {
        val dispatcher = BridgeDispatcher(listOf(CryptoBridgeModule()))
        val ctx = BridgeContext("test", "s1")

        // Known SHA-256 vector for "abc"
        val shaResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("1", "crypto.sha256", JSONObject().put("input", "abc")),
                ctx,
            )
        )
        assertTrue(shaResp.getBoolean("success"))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            shaResp.getJSONObject("result").getString("hex"),
        )

        // Known HMAC-SHA256 vector (RFC 4231 Test Case 2)
        val hmacResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "2",
                    "crypto.hmacSha256",
                    JSONObject().put("key", "Jefe").put("input", "what do ya want for nothing?"),
                ),
                ctx,
            )
        )
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            hmacResp.getJSONObject("result").getString("hex"),
        )

        val uuidResp = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("3", "crypto.randomUUID", JSONObject()), ctx)
        )
        assertEquals(36, uuidResp.getJSONObject("result").getString("uuid").length)

        val randResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("4", "crypto.randomBytes", JSONObject().put("length", 16)),
                ctx,
            )
        )
        assertEquals(16, Base64.getDecoder().decode(randResp.getJSONObject("result").getString("base64")).size)

        val b64Enc = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("5", "crypto.base64Encode", JSONObject().put("input", "DroidX")),
                ctx,
            )
        )
        val b64 = b64Enc.getJSONObject("result").getString("base64")
        assertEquals("RHJvaWRY", b64)

        val b64Dec = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("6", "crypto.base64Decode", JSONObject().put("base64", b64)),
                ctx,
            )
        )
        assertEquals("DroidX", b64Dec.getJSONObject("result").getString("text"))

        val badLen = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("7", "crypto.randomBytes", JSONObject().put("length", 0)),
                ctx,
            )
        )
        assertFalse(badLen.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, badLen.getJSONObject("error").getString("code"))

        val fractionalLen = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("8", "crypto.randomBytes", JSONObject().put("length", 3.5)),
                ctx,
            )
        )
        assertFalse(fractionalLen.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, fractionalLen.getJSONObject("error").getString("code"))
    }
}
