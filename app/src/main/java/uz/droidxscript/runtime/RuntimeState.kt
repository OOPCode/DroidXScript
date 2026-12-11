package uz.droidxscript.runtime

/**
 * Lifecycle state of the JavaScript runtime.
 */
enum class RuntimeStatus {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    EXECUTING,
    FAILED,
    TERMINATED,
}

/**
 * Detected capabilities of the device's AndroidX JavaScriptSandbox provider.
 */
data class RuntimeCapabilities(
    val sandboxSupported: Boolean = false,
    val messagePorts: Boolean = false,
    val promiseReturn: Boolean = false,
    val isolateTermination: Boolean = false,
    val consoleMessaging: Boolean = false,
    val evaluateWithoutTransactionLimit: Boolean = false,
    val isolateMaxHeapSize: Boolean = false,
) {
    val bridgeAvailable: Boolean
        get() = sandboxSupported && messagePorts && promiseReturn

    val canStopIsolate: Boolean
        get() = isolateTermination

    /**
     * Returns user-facing compatibility messages when required or optional features are absent.
     */
    fun compatibilityWarnings(): List<String> {
        if (!sandboxSupported) {
            return listOf(
                "JavaScriptSandbox is not supported on this device. Install or update Android System WebView."
            )
        }
        val warnings = mutableListOf<String>()
        if (!messagePorts) {
            warnings += "MessagePort communication (JS_FEATURE_MESSAGE_PORTS) is unavailable; droidx.* host APIs and bridge console forwarding are disabled."
        }
        if (!promiseReturn) {
            warnings += "Promise return (JS_FEATURE_PROMISE_RETURN) is unavailable; async Promise expressions and the MessagePort bridge cannot be awaited."
        }
        if (!isolateTermination) {
            warnings += "Per-isolate termination (JS_FEATURE_ISOLATE_TERMINATION) is unavailable; stopping a running script requires restarting the entire sandbox."
        }
        return warnings
    }
}

/**
 * Immutable UI-observable snapshot of the runtime state and detected capabilities.
 */
data class RuntimeSnapshot(
    val status: RuntimeStatus = RuntimeStatus.UNINITIALIZED,
    val capabilities: RuntimeCapabilities = RuntimeCapabilities(),
    val statusMessage: String = "Not initialized",
    val activeScriptId: String = DEFAULT_SCRIPT_ID,
) {
    companion object {
        const val DEFAULT_SCRIPT_ID = "main"
    }
}

/**
 * Runtime diagnostics snapshot for an active [IsolateSession].
 */
data class IsolateDiagnostics(
    val sessionId: String?,
    val ownerId: String,
    val status: RuntimeStatus,
    val heapLimitMb: Long,
    val uptimeMs: Long,
    val executionCount: Long,
    val restartCount: Long,
    val activeTimers: Int,
    val activeHandles: Int,
    val maxHandles: Int,
    val activeCallbacks: Int,
    val maxCallbacks: Int,
    val accessMode: String,
)

/**
 * Classification of entries displayed in the runtime console.
 */
enum class ConsoleLevel {
    LOG,
    INFO,
    WARN,
    ERROR,
    RESULT,
    SYSTEM,
}

/**
 * Single log/output line in the DroidXScript console.
 */
data class ConsoleEntry(
    val id: Long,
    val level: ConsoleLevel,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Normalized outcome of executing a JavaScript snippet.
 */
sealed class ExecutionResult {
    data class Success(
        val hasValue: Boolean,
        val value: String?,
        val valueType: String,
    ) : ExecutionResult()

    data class Failure(
        val errorName: String,
        val message: String,
        val stack: String? = null,
    ) : ExecutionResult()
}
