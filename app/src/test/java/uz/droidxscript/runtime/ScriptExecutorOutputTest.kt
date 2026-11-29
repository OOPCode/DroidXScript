package uz.droidxscript.runtime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptExecutorOutputTest {

    private val executor = ScriptExecutor()

    @Test
    fun parseExecutionPlan_handlesModesAndMalformedJson() {
        val exprPlan = executor.parseExecutionPlan("""{"mode":"expression","expr":"1 + 2"}""")
        assertEquals("expression", exprPlan.mode)
        assertEquals("1 + 2", exprPlan.expr)

        val splitPlan = executor.parseExecutionPlan("""{"mode":"split","prefix":"let x = 1;","expr":"x + 2"}""")
        assertEquals("split", splitPlan.mode)
        assertEquals("let x = 1;", splitPlan.prefix)
        assertEquals("x + 2", splitPlan.expr)

        val fallbackPlan = executor.parseExecutionPlan("not-json")
        assertEquals("raw", fallbackPlan.mode)
    }

    @Test
    fun parseExecutionOutput_successEnvelopeWithValue() {
        val raw = JSONObject()
            .put("__droidxEnvelope", true)
            .put("ok", true)
            .put("hasValue", true)
            .put("value", "3")
            .put("valueType", "number")
            .toString()

        val result = executor.parseExecutionOutput(raw, expectsEnvelope = true)

        assertTrue(result is ExecutionResult.Success)
        val success = result as ExecutionResult.Success
        assertTrue(success.hasValue)
        assertEquals("3", success.value)
        assertEquals("number", success.valueType)
    }

    @Test
    fun parseExecutionOutput_successEnvelopeUndefined() {
        val raw = JSONObject()
            .put("__droidxEnvelope", true)
            .put("ok", true)
            .put("hasValue", false)
            .put("value", JSONObject.NULL)
            .put("valueType", "undefined")
            .toString()

        val result = executor.parseExecutionOutput(raw, expectsEnvelope = true)

        assertTrue(result is ExecutionResult.Success)
        val success = result as ExecutionResult.Success
        assertFalse(success.hasValue)
        assertNull(success.value)
    }

    @Test
    fun parseExecutionOutput_errorEnvelope() {
        val raw = JSONObject()
            .put("__droidxEnvelope", true)
            .put("ok", false)
            .put("errorName", "Error")
            .put("errorMessage", "Async boom")
            .put("stack", "Error: Async boom\n    at <anonymous>:1:1")
            .toString()

        val result = executor.parseExecutionOutput(raw, expectsEnvelope = true)

        assertTrue(result is ExecutionResult.Failure)
        val failure = result as ExecutionResult.Failure
        assertEquals("Error", failure.errorName)
        assertEquals("Async boom", failure.message)
        assertTrue(failure.stack?.contains("Async boom") == true)
    }

    @Test
    fun parseExecutionOutput_rawModeDoesNotParseEnvelope() {
        val spoofed = """{"__droidxEnvelope":true,"ok":false,"errorName":"Fake","errorMessage":"Fake"}"""
        val result = executor.parseExecutionOutput(spoofed, expectsEnvelope = false)

        assertTrue(result is ExecutionResult.Success)
        val success = result as ExecutionResult.Success
        assertTrue(success.hasValue)
        assertEquals(spoofed, success.value)
    }
}
