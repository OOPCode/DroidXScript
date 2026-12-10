package uz.droidxscript.runtime

import android.content.Context
import android.util.Log
import androidx.concurrent.futures.await
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptConsoleCallback
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.TerminationInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uz.droidxscript.bridge.BridgeDispatcher
import uz.droidxscript.bridge.ClipboardBridgeModule
import uz.droidxscript.bridge.CryptoBridgeModule
import uz.droidxscript.bridge.DeviceApiHandler
import uz.droidxscript.bridge.DeviceBridgeModule
import uz.droidxscript.bridge.DroidXBridge
import uz.droidxscript.bridge.FsBridgeModule
import uz.droidxscript.bridge.HttpBridgeModule
import uz.droidxscript.bridge.ModuleBridgeModule
import uz.droidxscript.bridge.PermissionBridgeModule
import uz.droidxscript.bridge.ReflectionBridgeModule
import uz.droidxscript.bridge.StorageBridgeModule
import uz.droidxscript.bridge.TimerBridgeModule
import uz.droidxscript.bridge.UiBridgeModule
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.ScriptStorageStore
import uz.droidxscript.storage.WorkspaceFileStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Owns the single process-wide JavaScriptSandbox, active JavaScriptIsolate,
 * feature detection, MessagePort bridge lifecycle, and execution state machine.
 */
class RuntimeManager(
    context: Context,
    deviceApiHandler: DeviceApiHandler = DeviceApiHandler(context.applicationContext),
    storageStore: ScriptStorageStore = ScriptStorageStore(context.applicationContext.filesDir),
    workspaceFileStore: WorkspaceFileStore = WorkspaceFileStore(context.applicationContext.filesDir),
    private val scriptRepository: ScriptRepository = ScriptRepository(context.applicationContext.filesDir),
    private val timerManager: TimerManager = TimerManager(),
    private val uiCoordinator: UiCoordinator = UiCoordinator(context.applicationContext),
    private val scriptExecutor: ScriptExecutor = ScriptExecutor(),
    private val reflectionRuntime: ReflectionRuntime = ReflectionRuntime(context.applicationContext),
    permissionCoordinator: PermissionCoordinator = PermissionCoordinator(context.applicationContext),
    private val sandboxProvider: SandboxProvider = SandboxProvider(context.applicationContext),
) {
    private val appContext = context.applicationContext
    private val bridgeDispatcher = BridgeDispatcher(
        listOf(
            DeviceBridgeModule(deviceApiHandler),
            StorageBridgeModule(storageStore),
            ReflectionBridgeModule(reflectionRuntime),
            PermissionBridgeModule(permissionCoordinator),
            TimerBridgeModule(timerManager),
            HttpBridgeModule(),
            FsBridgeModule(workspaceFileStore),
            ClipboardBridgeModule(appContext),
            UiBridgeModule(uiCoordinator),
            CryptoBridgeModule(),
            ModuleBridgeModule(scriptRepository, workspaceFileStore),
        )
    )
    private val runtimeExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "DroidXRuntime").apply { isDaemon = true }
    }
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycleMutex = Mutex()
    private val activeExecutionGen = AtomicLong(0L)
    private val isolateGeneration = AtomicLong(0L)
    private val consoleEntryId = AtomicLong(0L)

    @Volatile
    private var currentScriptId: String = ScriptRepository.MAIN_SCRIPT_ID

    @Volatile
    private var sandbox: JavaScriptSandbox? = null

    @Volatile
    private var activeIsolate: JavaScriptIsolate? = null

    @Volatile
    private var activeBridge: DroidXBridge? = null

    @Volatile
    private var activeSessionId: String? = null

    @Volatile
    private var lastSyncedModules: Map<String, String>? = null

    private val _snapshot = MutableStateFlow(RuntimeSnapshot())
    val snapshot: StateFlow<RuntimeSnapshot> = _snapshot.asStateFlow()

    private val _consoleEntries = MutableStateFlow<List<ConsoleEntry>>(emptyList())
    val consoleEntries: StateFlow<List<ConsoleEntry>> = _consoleEntries.asStateFlow()

    /**
     * Initializes the sandbox and persistent JavaScriptIsolate if not already ready.
     */
    suspend fun initialize() {
        runtimeScope.async {
            lifecycleMutex.withLock {
                val currentStatus = _snapshot.value.status
                if (currentStatus == RuntimeStatus.READY || currentStatus == RuntimeStatus.EXECUTING) {
                    return@async
                }
                initializeInternal()
            }
        }.await()
    }

    /**
     * Switches the active script isolate. Recreates the isolate and MessagePort bridge when
     * moving to a different script ID, while preserving state when already active on [scriptId].
     *
     * Returns `false` if rejected because a script is currently executing.
     */
    suspend fun selectScript(
        scriptId: String,
        scriptName: String? = null,
    ): Boolean {
        return runtimeScope.async {
            lifecycleMutex.withLock {
                val currentStatus = _snapshot.value.status
                if (currentStatus == RuntimeStatus.EXECUTING) {
                    return@async false
                }

                if (currentScriptId == scriptId &&
                    currentStatus == RuntimeStatus.READY &&
                    activeIsolate != null
                ) {
                    return@async true
                }

                currentScriptId = scriptId
                isolateGeneration.incrementAndGet()
                activeExecutionGen.set(0L)
                closeIsolateAndBridgeInternal()

                val currentSandbox = sandbox
                val caps = _snapshot.value.capabilities
                if (currentSandbox != null && currentStatus == RuntimeStatus.READY) {
                    updateSnapshot(
                        status = RuntimeStatus.INITIALIZING,
                        capabilities = caps,
                        statusMessage = "Switching isolate to ${scriptName ?: scriptId}...",
                    )
                    try {
                        createAndBootstrapIsolate(currentSandbox, caps, scriptId)
                        updateSnapshot(
                            status = RuntimeStatus.READY,
                            capabilities = caps,
                            statusMessage = readyMessageFor(caps),
                        )
                        appendConsole(
                            ConsoleLevel.SYSTEM,
                            "Switched to ${scriptName ?: scriptId} (fresh isolate ready).",
                        )
                        return@async true
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed switching isolate for script $scriptId; reinitializing sandbox", t)
                        closeIsolateAndBridgeInternal()
                        closeSandboxInternal()
                        initializeInternal()
                        return@async true
                    }
                }

                if (currentStatus == RuntimeStatus.FAILED || currentStatus == RuntimeStatus.TERMINATED) {
                    closeSandboxInternal()
                }
                initializeInternal()
                true
            }
        }.await()
    }

    /**
     * Executes [code] inside the active persistent isolate.
     */
    suspend fun executeScript(code: String): ExecutionResult {
        return runtimeScope.async {
            val isolateToRun: JavaScriptIsolate
            val executionGeneration: Long

            lifecycleMutex.withLock {
                val current = _snapshot.value
                val isolate = activeIsolate
                if (current.status != RuntimeStatus.READY || isolate == null) {
                    val err = ExecutionResult.Failure(
                        errorName = "RuntimeNotReady",
                        message = "Runtime is ${current.status}: ${current.statusMessage}",
                    )
                    appendConsole(ConsoleLevel.ERROR, "${err.errorName}: ${err.message}")
                    return@async err
                }
                val currentGen = isolateGeneration.get()
                if (!activeExecutionGen.compareAndSet(0L, currentGen)) {
                    val err = ExecutionResult.Failure(
                        errorName = "ExecutionBusy",
                        message = "Another script evaluation is currently in progress",
                    )
                    appendConsole(ConsoleLevel.WARN, err.message)
                    return@async err
                }
                isolateToRun = isolate
                executionGeneration = currentGen
                updateSnapshot(
                    status = RuntimeStatus.EXECUTING,
                    statusMessage = "Executing script...",
                )
            }

            val result = try {
                syncWorkspaceModulesIfNeeded(isolateToRun)
                scriptExecutor.execute(isolate = isolateToRun, code = code)
            } finally {
                activeExecutionGen.compareAndSet(executionGeneration, 0L)
            }

            lifecycleMutex.withLock {
                logExecutionResult(result)

                // If stopExecution(), selectScript(), or a crash callback rotated the isolate during
                // evaluation, do not overwrite the newer runtime state.
                if (executionGeneration != isolateGeneration.get()) {
                    return@async result
                }

                if (result is ExecutionResult.Failure &&
                    (result.errorName == "SandboxDead" || result.errorName == "MemoryLimitExceeded")
                ) {
                    isolateGeneration.incrementAndGet()
                    closeIsolateAndBridgeInternal()
                    closeSandboxInternal()
                    updateSnapshot(
                        status = RuntimeStatus.TERMINATED,
                        statusMessage = "${result.errorName}: ${result.message}",
                    )
                } else if (result is ExecutionResult.Failure && result.errorName == "IsolateTerminated") {
                    isolateGeneration.incrementAndGet()
                    closeIsolateAndBridgeInternal()
                    updateSnapshot(
                        status = RuntimeStatus.TERMINATED,
                        statusMessage = "Isolate terminated: ${result.message}",
                    )
                } else if (_snapshot.value.status == RuntimeStatus.EXECUTING) {
                    val caps = _snapshot.value.capabilities
                    updateSnapshot(
                        status = RuntimeStatus.READY,
                        statusMessage = readyMessageFor(caps),
                    )
                }
            }

            result
        }.await()
    }

    /**
     * Stops an in-flight execution where capabilities allow it, and recreates a clean isolate.
     * On devices without JS_FEATURE_ISOLATE_TERMINATION, closes and recreates the sandbox.
     */
    suspend fun stopExecution() {
        runtimeScope.async {
            lifecycleMutex.withLock {
                if (_snapshot.value.status != RuntimeStatus.EXECUTING) {
                    return@async
                }
                val caps = _snapshot.value.capabilities
                isolateGeneration.incrementAndGet()
                activeExecutionGen.set(0L)

                if (caps.isolateTermination) {
                    closeIsolateAndBridgeInternal()
                    updateSnapshot(
                        status = RuntimeStatus.TERMINATED,
                        statusMessage = "Execution stopped; isolate terminated.",
                    )
                    appendConsole(
                        ConsoleLevel.SYSTEM,
                        "Execution stopped. Active isolate was terminated and JS state reset.",
                    )
                    val currentSandbox = sandbox
                    if (currentSandbox != null) {
                        recreateIsolateAfterStop(currentSandbox, caps)
                    } else {
                        initializeInternal()
                    }
                } else {
                    closeIsolateAndBridgeInternal()
                    closeSandboxInternal()
                    updateSnapshot(
                        status = RuntimeStatus.TERMINATED,
                        statusMessage = "Sandbox stopped to cancel execution.",
                    )
                    appendConsole(
                        ConsoleLevel.SYSTEM,
                        "Per-isolate termination is unsupported on this device; sandbox was closed and is restarting.",
                    )
                    initializeInternal()
                }
            }
        }.await()
    }

    /**
     * Restarts a failed or terminated runtime (or resets the active isolate).
     */
    suspend fun restart() {
        runtimeScope.async {
            lifecycleMutex.withLock {
                isolateGeneration.incrementAndGet()
                activeExecutionGen.set(0L)
                closeIsolateAndBridgeInternal()
                val status = _snapshot.value.status
                if (status == RuntimeStatus.FAILED || status == RuntimeStatus.TERMINATED) {
                    closeSandboxInternal()
                }
                initializeInternal()
            }
        }.await()
    }

    fun clearConsole() {
        _consoleEntries.value = emptyList()
    }

    /**
     * Releases all runtime resources when the process or test harness shuts down.
     */
    fun shutdown() {
        isolateGeneration.incrementAndGet()
        activeExecutionGen.set(0L)
        closeIsolateAndBridgeInternal()
        closeSandboxInternal()
        timerManager.shutdown()
        reflectionRuntime.shutdown()
        runtimeScope.cancel()
        runtimeExecutor.shutdownNow()
        updateSnapshot(
            status = RuntimeStatus.TERMINATED,
            statusMessage = "Runtime shut down",
        )
    }

    private suspend fun initializeInternal() {
        updateSnapshot(
            status = RuntimeStatus.INITIALIZING,
            statusMessage = "Checking JavaScriptSandbox availability...",
        )

        if (!JavaScriptSandbox.isSupported()) {
            val caps = RuntimeCapabilities(sandboxSupported = false)
            val msg = caps.compatibilityWarnings().first()
            updateSnapshot(
                status = RuntimeStatus.FAILED,
                capabilities = caps,
                statusMessage = msg,
            )
            appendConsole(ConsoleLevel.ERROR, msg)
            return
        }

        try {
            val existingSandbox = sandbox
            val (connectedSandbox, caps) = if (existingSandbox != null) {
                existingSandbox to probeCapabilities(existingSandbox)
            } else {
                updateSnapshot(
                    status = RuntimeStatus.INITIALIZING,
                    statusMessage = "Connecting to JavaScriptSandbox...",
                )
                sandboxProvider.acquireSandbox().also { (acquired, _) ->
                    sandbox = acquired
                }
            }
            updateSnapshot(
                status = RuntimeStatus.INITIALIZING,
                capabilities = caps,
                statusMessage = "Creating JavaScriptIsolate...",
            )

            createAndBootstrapIsolate(connectedSandbox, caps, currentScriptId)

            caps.compatibilityWarnings().forEach { warning ->
                appendConsole(ConsoleLevel.WARN, warning)
            }
            appendConsole(
                ConsoleLevel.SYSTEM,
                "Runtime ready (script=$currentScriptId, bridge=${caps.bridgeAvailable}, promiseReturn=${caps.promiseReturn}, isolateStop=${caps.isolateTermination})",
            )
            updateSnapshot(
                status = RuntimeStatus.READY,
                capabilities = caps,
                statusMessage = readyMessageFor(caps),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Runtime initialization failed", t)
            isolateGeneration.incrementAndGet()
            closeIsolateAndBridgeInternal()
            closeSandboxInternal()
            val reason = t.message?.takeIf { it.isNotBlank() }
                ?: (t::class.simpleName ?: "Initialization error")
            val message = "Runtime initialization failed: $reason"
            updateSnapshot(
                status = RuntimeStatus.FAILED,
                statusMessage = message,
            )
            appendConsole(ConsoleLevel.ERROR, message)
        }
    }

    private suspend fun recreateIsolateAfterStop(
        currentSandbox: JavaScriptSandbox,
        caps: RuntimeCapabilities,
    ) {
        updateSnapshot(
            status = RuntimeStatus.INITIALIZING,
            capabilities = caps,
            statusMessage = "Recreating JavaScriptIsolate...",
        )
        try {
            createAndBootstrapIsolate(currentSandbox, caps, currentScriptId)
            updateSnapshot(
                status = RuntimeStatus.READY,
                capabilities = caps,
                statusMessage = readyMessageFor(caps),
            )
            appendConsole(ConsoleLevel.SYSTEM, "Fresh JavaScriptIsolate is ready.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to recreate isolate after stop; resetting sandbox", t)
            closeIsolateAndBridgeInternal()
            closeSandboxInternal()
            initializeInternal()
        }
    }

    private suspend fun createAndBootstrapIsolate(
        connectedSandbox: JavaScriptSandbox,
        caps: RuntimeCapabilities,
        scriptId: String,
    ) {
        closeIsolateAndBridgeInternal()
        val gen = isolateGeneration.incrementAndGet()
        val sessionId = "$scriptId#$gen"
        activeSessionId = sessionId
        lastSyncedModules = null
        reflectionRuntime.beginSession(sessionId)

        val params = IsolateStartupParameters()
        if (connectedSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
            params.setMaxHeapSizeBytes(DEFAULT_MAX_HEAP_BYTES)
        }
        if (connectedSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
            params.setMaxEvaluationReturnSizeBytes(DEFAULT_MAX_EVALUATION_RETURN_BYTES)
        }

        val isolate = connectedSandbox.createIsolate(params)
        activeIsolate = isolate

        isolate.addOnTerminatedCallback(runtimeExecutor) { terminationInfo ->
            runtimeScope.launch {
                handleIsolateTermination(gen, terminationInfo)
            }
        }

        if (caps.bridgeAvailable) {
            val bridge = DroidXBridge(
                scriptId = scriptId,
                dispatcher = bridgeDispatcher,
                onConsoleEvent = { level, message ->
                    if (gen == isolateGeneration.get()) {
                        handleBridgeConsole(level, message)
                    }
                },
                onBridgeWarning = { warning ->
                    if (gen == isolateGeneration.get()) {
                        appendConsole(ConsoleLevel.WARN, "[Bridge] $warning")
                    }
                },
                sessionId = sessionId,
                onSessionClosed = { closedSessionId ->
                    timerManager.releaseSession(closedSessionId)
                    uiCoordinator.cancelSession(closedSessionId)
                    reflectionRuntime.releaseSession(closedSessionId)
                },
            )
            try {
                bridge.attach(connectedSandbox, isolate)
            } catch (t: Throwable) {
                bridge.close()
                throw t
            }
            activeBridge = bridge
        } else if (connectedSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_CONSOLE_MESSAGING)) {
            isolate.setConsoleCallback(
                runtimeExecutor,
                object : JavaScriptConsoleCallback {
                    override fun onConsoleMessage(message: JavaScriptConsoleCallback.ConsoleMessage) {
                        if (gen != isolateGeneration.get()) return
                        val level = when (message.level) {
                            JavaScriptConsoleCallback.ConsoleMessage.LEVEL_ERROR -> ConsoleLevel.ERROR
                            JavaScriptConsoleCallback.ConsoleMessage.LEVEL_WARNING -> ConsoleLevel.WARN
                            JavaScriptConsoleCallback.ConsoleMessage.LEVEL_INFO -> ConsoleLevel.INFO
                            else -> ConsoleLevel.LOG
                        }
                        appendConsole(level, message.message)
                    }

                    override fun onConsoleClear() {
                        if (gen == isolateGeneration.get()) {
                            clearConsole()
                        }
                    }
                },
            )
        }

        val bootstrapScript = JsBootstrap.buildBootstrapScript(
            bridgePortName = DroidXBridge.BRIDGE_PORT_NAME,
            bridgeEnabled = caps.bridgeAvailable,
            promiseReturnSupported = caps.promiseReturn,
        )
        val bootstrapResult = isolate.evaluateJavaScriptAsync(bootstrapScript).await()
        if (bootstrapResult != "READY") {
            throw IllegalStateException("Unexpected JS bootstrap result: '$bootstrapResult'")
        }
    }

    private suspend fun handleIsolateTermination(gen: Long, info: TerminationInfo) {
        lifecycleMutex.withLock {
            if (gen != isolateGeneration.get()) return
            isolateGeneration.incrementAndGet()
            activeExecutionGen.set(0L)

            closeIsolateAndBridgeInternal()
            if (info.status == TerminationInfo.STATUS_SANDBOX_DEAD ||
                info.status == TerminationInfo.STATUS_MEMORY_LIMIT_EXCEEDED
            ) {
                closeSandboxInternal()
            }

            val message = "Isolate terminated (${info.statusString}): ${info.message}"
            appendConsole(ConsoleLevel.ERROR, message)
            updateSnapshot(
                status = RuntimeStatus.TERMINATED,
                statusMessage = message,
            )
        }
    }

    private fun probeCapabilities(jsSandbox: JavaScriptSandbox): RuntimeCapabilities {
        return RuntimeCapabilities(
            sandboxSupported = true,
            messagePorts = jsSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS),
            promiseReturn = jsSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN),
            isolateTermination = jsSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION),
            consoleMessaging = jsSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_CONSOLE_MESSAGING),
            evaluateWithoutTransactionLimit = jsSandbox.isFeatureSupported(
                JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT
            ),
            isolateMaxHeapSize = jsSandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE),
        )
    }

    private fun handleBridgeConsole(level: String, message: String) {
        if (level == "clear") {
            clearConsole()
            return
        }
        val mapped = when (level) {
            "info" -> ConsoleLevel.INFO
            "warn" -> ConsoleLevel.WARN
            "error" -> ConsoleLevel.ERROR
            else -> ConsoleLevel.LOG
        }
        appendConsole(mapped, message)
    }

    private fun logExecutionResult(result: ExecutionResult) {
        when (result) {
            is ExecutionResult.Success -> {
                if (result.hasValue && result.value != null) {
                    appendConsole(ConsoleLevel.RESULT, result.value)
                }
            }

            is ExecutionResult.Failure -> {
                val detail = buildString {
                    append(result.errorName)
                    append(": ")
                    append(result.message)
                    if (!result.stack.isNullOrBlank() && !result.stack.contains(result.message)) {
                        append('\n')
                        append(result.stack)
                    }
                }
                appendConsole(ConsoleLevel.ERROR, detail)
            }
        }
    }

    private fun appendConsole(level: ConsoleLevel, message: String) {
        val entry = ConsoleEntry(
            id = consoleEntryId.incrementAndGet(),
            level = level,
            message = message,
        )
        _consoleEntries.update { existing ->
            val next = existing + entry
            if (next.size > MAX_CONSOLE_ENTRIES) {
                next.drop(next.size - MAX_CONSOLE_ENTRIES)
            } else {
                next
            }
        }
    }

    private fun updateSnapshot(
        status: RuntimeStatus,
        capabilities: RuntimeCapabilities = _snapshot.value.capabilities,
        statusMessage: String,
    ) {
        _snapshot.value = RuntimeSnapshot(
            status = status,
            capabilities = capabilities,
            statusMessage = statusMessage,
            activeScriptId = currentScriptId,
        )
    }

    private fun readyMessageFor(caps: RuntimeCapabilities): String {
        return if (caps.bridgeAvailable) {
            "Ready"
        } else {
            "Ready (limited compatibility mode)"
        }
    }

    private suspend fun syncWorkspaceModulesIfNeeded(isolate: JavaScriptIsolate) {
        val allScripts = runCatching { scriptRepository.loadAllScripts() }
            .getOrElse { err ->
                Log.w(TAG, "Failed loading workspace scripts for module sync", err)
                return
            }

        val maxTotalBytes = if (_snapshot.value.capabilities.evaluateWithoutTransactionLimit) {
            MAX_PRELOAD_MODULES_TOTAL_BYTES
        } else {
            MAX_PRELOAD_MODULES_BINDER_SAFE_BYTES
        }
        val boundedSnapshot = LinkedHashMap<String, String>(allScripts.size)
        var totalBytes = 0
        for ((name, source) in allScripts) {
            val sizeBytes = source.toByteArray(Charsets.UTF_8).size
            if (sizeBytes > ModuleBridgeModule.DEFAULT_MAX_MODULE_BYTES) {
                continue
            }
            if (totalBytes + sizeBytes > maxTotalBytes) {
                continue
            }
            boundedSnapshot[name] = source
            totalBytes += sizeBytes
        }

        if (boundedSnapshot == lastSyncedModules) {
            return
        }

        val payload = JSONArray()
        for ((name, source) in boundedSnapshot) {
            payload.put(
                JSONObject()
                    .put("name", name)
                    .put("source", source)
            )
        }
        runCatching {
            isolate.evaluateJavaScriptAsync("__droidx.syncModules($payload)").await()
            lastSyncedModules = boundedSnapshot
        }.onFailure { ce ->
            if (ce is CancellationException) throw ce
            Log.w(TAG, "Failed syncing workspace modules into isolate", ce)
        }
    }

    private fun closeIsolateAndBridgeInternal() {
        val closingSessionId = activeSessionId
        activeSessionId = null

        try {
            activeBridge?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed closing bridge", t)
        } finally {
            activeBridge = null
        }

        if (closingSessionId != null) {
            runCatching { timerManager.releaseSession(closingSessionId) }
            runCatching { uiCoordinator.cancelSession(closingSessionId) }
            try {
                reflectionRuntime.releaseSession(closingSessionId)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed releasing reflection session '$closingSessionId'", t)
            }
        }

        try {
            activeIsolate?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed closing isolate", t)
        } finally {
            activeIsolate = null
        }
    }

    private fun closeSandboxInternal() {
        val current = sandbox
        sandbox = null
        sandboxProvider.closeSandboxIfMatches(current)
    }

    companion object {
        private const val TAG = "DroidXRuntime"
        private const val DEFAULT_MAX_HEAP_BYTES = 64L * 1024 * 1024
        private const val DEFAULT_MAX_EVALUATION_RETURN_BYTES = 4 * 1024 * 1024
        private const val MAX_CONSOLE_ENTRIES = 500
        private const val MAX_PRELOAD_MODULES_TOTAL_BYTES = 1_500_000
        private const val MAX_PRELOAD_MODULES_BINDER_SAFE_BYTES = 512 * 1024
    }
}
