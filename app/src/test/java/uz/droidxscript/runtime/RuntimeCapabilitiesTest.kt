package uz.droidxscript.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeCapabilitiesTest {

    @Test
    fun fullCapabilities_haveNoWarnings() {
        val caps = RuntimeCapabilities(
            sandboxSupported = true,
            messagePorts = true,
            promiseReturn = true,
            isolateTermination = true,
            consoleMessaging = true,
            evaluateWithoutTransactionLimit = true,
            isolateMaxHeapSize = true,
        )

        assertTrue(caps.bridgeAvailable)
        assertTrue(caps.canStopIsolate)
        assertTrue(caps.compatibilityWarnings().isEmpty())
    }

    @Test
    fun unsupportedSandbox_producesClearCompatibilityWarning() {
        val caps = RuntimeCapabilities(sandboxSupported = false)

        assertFalse(caps.bridgeAvailable)
        assertFalse(caps.canStopIsolate)
        val warnings = caps.compatibilityWarnings()
        assertTrue(warnings.any { it.contains("JavaScriptSandbox is not supported") })
    }

    @Test
    fun missingOptionalFeatures_produceActionableWarnings() {
        val caps = RuntimeCapabilities(
            sandboxSupported = true,
            messagePorts = false,
            promiseReturn = false,
            isolateTermination = false,
        )

        assertFalse(caps.bridgeAvailable)
        assertFalse(caps.canStopIsolate)
        val warnings = caps.compatibilityWarnings()
        assertTrue(warnings.any { it.contains("JS_FEATURE_MESSAGE_PORTS") })
        assertTrue(warnings.any { it.contains("JS_FEATURE_PROMISE_RETURN") })
        assertTrue(warnings.any { it.contains("JS_FEATURE_ISOLATE_TERMINATION") })
    }
}
