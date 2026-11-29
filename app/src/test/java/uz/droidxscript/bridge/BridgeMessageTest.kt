package uz.droidxscript.bridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeMessageTest {

    @Test
    fun parseInbound_validRequestWithArgs_succeeds() {
        val raw = """{"id":"request-1","type":"request","method":"device.getInfo","args":{"verbose":true}}"""
        val result = BridgeProtocol.parseInbound(raw)

        assertTrue(result is ParseResult.Valid)
        val req = (result as ParseResult.Valid).message as InboundBridgeMessage.Request
        assertEquals("request-1", req.id)
        assertEquals("device.getInfo", req.method)
        assertTrue(req.args.getBoolean("verbose"))
    }

    @Test
    fun parseInbound_validRequestWithoutArgs_defaultsToEmptyObject() {
        val raw = """{"id":"request-2","type":"request","method":"device.getInfo"}"""
        val result = BridgeProtocol.parseInbound(raw)

        assertTrue(result is ParseResult.Valid)
        val req = (result as ParseResult.Valid).message as InboundBridgeMessage.Request
        assertEquals(0, req.args.length())
    }

    @Test
    fun parseInbound_validConsoleEvent_succeeds() {
        val raw = """{"type":"event","event":"console","payload":{"level":"warn","message":"Careful"}}"""
        val result = BridgeProtocol.parseInbound(raw)

        assertTrue(result is ParseResult.Valid)
        val evt = (result as ParseResult.Valid).message as InboundBridgeMessage.ConsoleEvent
        assertEquals("warn", evt.level)
        assertEquals("Careful", evt.message)
    }

    @Test
    fun parseInbound_malformedJson_returnsInvalidWithoutId() {
        val result = BridgeProtocol.parseInbound("{not valid json")

        assertTrue(result is ParseResult.Invalid)
        val invalid = result as ParseResult.Invalid
        assertNull(invalid.requestId)
        assertEquals(BridgeErrorCode.INVALID_MESSAGE, invalid.code)
    }

    @Test
    fun parseInbound_nonObjectArgs_returnsInvalidArgsWithRequestId() {
        val raw = """{"id":"request-3","type":"request","method":"device.getInfo","args":[1,2,3]}"""
        val result = BridgeProtocol.parseInbound(raw)

        assertTrue(result is ParseResult.Invalid)
        val invalid = result as ParseResult.Invalid
        assertEquals("request-3", invalid.requestId)
        assertEquals(BridgeErrorCode.INVALID_ARGS, invalid.code)
    }

    @Test
    fun parseInbound_missingMethod_returnsInvalidWithRequestId() {
        val raw = """{"id":"request-4","type":"request"}"""
        val result = BridgeProtocol.parseInbound(raw)

        assertTrue(result is ParseResult.Invalid)
        val invalid = result as ParseResult.Invalid
        assertEquals("request-4", invalid.requestId)
        assertEquals(BridgeErrorCode.INVALID_MESSAGE, invalid.code)
    }

    @Test
    fun parseInbound_oversizedPayload_isRejected() {
        val huge = "a".repeat(BridgeProtocol.MAX_MESSAGE_BYTES + 10)
        val result = BridgeProtocol.parseInbound(huge)

        assertTrue(result is ParseResult.Invalid)
        assertEquals(BridgeErrorCode.INVALID_MESSAGE, (result as ParseResult.Invalid).code)
    }

    @Test
    fun parseInbound_unsupportedConsoleLevel_isRejected() {
        val raw = """{"type":"event","event":"console","payload":{"level":"trace","message":"x"}}"""
        val result = BridgeProtocol.parseInbound(raw)

        assertTrue(result is ParseResult.Invalid)
        assertEquals(BridgeErrorCode.INVALID_MESSAGE, (result as ParseResult.Invalid).code)
    }

    @Test
    fun buildResponses_matchProtocolSchema() {
        val okJson = JSONObject(
            BridgeProtocol.buildSuccessResponse(
                id = "request-1",
                result = JSONObject().put("model", "Pixel"),
            )
        )
        assertEquals("request-1", okJson.getString("id"))
        assertEquals("response", okJson.getString("type"))
        assertTrue(okJson.getBoolean("success"))
        assertEquals("Pixel", okJson.getJSONObject("result").getString("model"))

        val errJson = JSONObject(
            BridgeProtocol.buildErrorResponse(
                id = "request-2",
                code = BridgeErrorCode.METHOD_NOT_FOUND,
                message = "Unknown",
            )
        )
        assertEquals("request-2", errJson.getString("id"))
        assertEquals("response", errJson.getString("type"))
        assertEquals(false, errJson.getBoolean("success"))
        assertEquals("METHOD_NOT_FOUND", errJson.getJSONObject("error").getString("code"))
        assertEquals("Unknown", errJson.getJSONObject("error").getString("message"))
    }
}
