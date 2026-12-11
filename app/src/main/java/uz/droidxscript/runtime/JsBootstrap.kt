package uz.droidxscript.runtime

import org.json.JSONObject

/**
 * Builds the JavaScript bootstrap script injected once into each newly created JavaScriptIsolate.
 *
 * Preserves native JavaScript `let`/`const` top-level semantics without custom JS parsing or
 * lexical rewriting, delegates `droidx.android.*` generation to [JsBootstrapAndroid] and
 * Standard Library / Web utilities generation to [JsBootstrapStdlib], and provides an internal
 * result adapter that converts execution values and Promises into JSON envelopes.
 */
object JsBootstrap {

    fun buildBootstrapScript(
        bridgePortName: String,
        bridgeEnabled: Boolean,
        promiseReturnSupported: Boolean,
    ): String {
        val quotedPortName = JSONObject.quote(bridgePortName)
        val header = if (bridgeEnabled) "(async () => {" else "(() => {"
        val webUtilities = JsBootstrapStdlib.buildWebUtilitiesSection()
        val modulesSupport = JsBootstrapModules.buildModulesSupportSection(bridgeEnabled = bridgeEnabled)

        val portSetup = if (bridgeEnabled) {
            val stdlibSection = JsBootstrapStdlib.buildStdlibSection()
            val androidSection = JsBootstrapAndroid.buildAndroidSection()
            val modulesSection = JsBootstrapModules.buildModulesBridgeSection()
            """
            const port = await android.getNamedPort($quotedPortName);
            let nextRequestId = 0;
            const pendingRequests = new Map();
            const callbackHandlers = new Map();
            const handleToCallbackId = new Map();
            const activeTimers = new Map();
            const lifecycleStopHandlers = [];
            const serverHandlers = new Map();
            let pendingServerStarts = 0;
            const earlyServerRequests = [];
            const eventListeners = new Map();

            function unregisterCallbackByHandle(handleId, callbackIdHint) {
                const mappedId = handleToCallbackId.get(handleId);
                handleToCallbackId.delete(handleId);
                const cbId = mappedId || callbackIdHint;
                if (cbId) {
                    callbackHandlers.delete(cbId);
                }
            }

            function createBridgeError(code, message) {
                const err = new Error("[" + code + "] " + message);
                err.code = code;
                return err;
            }

            port.onmessage = (event) => {
                let msg;
                try {
                    msg = typeof event.data === "string" ? JSON.parse(event.data) : null;
                } catch (_err) {
                    return;
                }
                if (!msg) {
                    return;
                }
                if (msg.type === "event") {
                    if (msg.event === "callback" && msg.payload && typeof msg.payload.callbackId === "string") {
                        const handlerEntry = callbackHandlers.get(msg.payload.callbackId);
                        if (!handlerEntry) {
                            return;
                        }
                        const methodName = msg.payload.method;
                        const wrappedArgs = Array.isArray(msg.payload.args)
                            ? msg.payload.args.map(wrapAndroidValue)
                            : [];
                        try {
                            if (typeof handlerEntry === "function") {
                                handlerEntry(...wrappedArgs);
                            } else if (handlerEntry && typeof handlerEntry[methodName] === "function") {
                                handlerEntry[methodName](...wrappedArgs);
                            }
                        } catch (cbErr) {
                            emitConsole("error", ["Callback error (" + String(methodName) + "):", cbErr]);
                        }
                    } else if (msg.event === "timer" && msg.payload && typeof msg.payload.timerId === "string") {
                        const timerEntry = activeTimers.get(msg.payload.timerId);
                        if (!timerEntry) {
                            return;
                        }
                        if (!msg.payload.repeat) {
                            activeTimers.delete(msg.payload.timerId);
                        }
                        try {
                            timerEntry.fn(...timerEntry.args);
                        } catch (timerErr) {
                            emitConsole("error", ["Timer error:", timerErr]);
                        }
                    } else if (msg.event === "lifecycle_stop") {
                        const handlers = lifecycleStopHandlers.slice();
                        const info = msg.payload || {};
                        Promise.allSettled(
                            handlers.map((fn) => Promise.resolve().then(() => fn(info)))
                        ).finally(() => {
                            invoke("lifecycle.ackStop", {}).catch(() => {});
                        });
                    } else if (msg.event === "server_request" && msg.payload && typeof msg.payload.requestId === "string") {
                        const srvHandler = serverHandlers.get(msg.payload.serverId);
                        if (!srvHandler) {
                            if (pendingServerStarts > 0 && earlyServerRequests.length < 32) {
                                earlyServerRequests.push(msg.payload);
                                return;
                            }
                            invoke("server.respond", {
                                requestId: msg.payload.requestId,
                                status: 404,
                                body: "No handler registered"
                            }).catch(() => {});
                            return;
                        }
                        dispatchServerRequest(srvHandler, msg.payload);
                    } else if (msg.event === "bus_event" && msg.payload && typeof msg.payload.topic === "string") {
                        const evTopic = msg.payload.topic;
                        for (const [subId, entry] of Array.from(eventListeners.entries())) {
                            if (entry.topic === "*" || entry.topic === evTopic) {
                                if (entry.once) {
                                    eventListeners.delete(subId);
                                    invoke("events.unsubscribe", { subId: subId }).catch(() => {});
                                }
                                try {
                                    entry.fn(msg.payload);
                                } catch (evErr) {
                                    emitConsole("error", ["Event handler error (" + evTopic + "):", evErr]);
                                }
                            }
                        }
                    }
                    return;
                }
                if (msg.type !== "response" || typeof msg.id !== "string") {
                    return;
                }
                const entry = pendingRequests.get(msg.id);
                if (!entry) {
                    return;
                }
                pendingRequests.delete(msg.id);
                if (msg.success === true) {
                    entry.resolve(msg.result);
                } else {
                    const errCode = msg.error && msg.error.code ? msg.error.code : "BRIDGE_ERROR";
                    const errMsg = msg.error && msg.error.message ? msg.error.message : "Bridge call failed";
                    entry.reject(createBridgeError(errCode, errMsg));
                }
            };

            function invoke(method, args) {
                return new Promise((resolve, reject) => {
                    const id = "request-" + (++nextRequestId);
                    pendingRequests.set(id, { resolve, reject });
                    try {
                        port.postMessage(JSON.stringify({
                            id: id,
                            type: "request",
                            method: method,
                            args: args === undefined ? {} : args
                        }));
                    } catch (err) {
                        pendingRequests.delete(id);
                        reject(err);
                    }
                });
            }

            function emitConsole(level, args) {
                const formatted = [];
                for (let i = 0; i < args.length; i++) {
                    formatted.push(formatConsoleArg(args[i]));
                }
                try {
                    port.postMessage(JSON.stringify({
                        type: "event",
                        event: "console",
                        payload: {
                            level: level,
                            message: formatted.join(" ")
                        }
                    }));
                } catch (_err) {
                    // Best-effort console forwarding
                }
            }

            const consoleApi = Object.freeze({
                log: (...args) => emitConsole("log", args),
                info: (...args) => emitConsole("info", args),
                warn: (...args) => emitConsole("warn", args),
                error: (...args) => emitConsole("error", args),
                clear: () => emitConsole("clear", [])
            });

            Object.defineProperty(globalThis, "console", {
                value: consoleApi,
                writable: true,
                enumerable: true,
                configurable: true
            });

$stdlibSection

$androidSection

$modulesSection

            const droidxApi = Object.freeze({
                device: Object.freeze({
                    getInfo: () => invoke("device.getInfo", {}),
                    getBattery: () => invoke("device.getBattery", {}),
                    getNetwork: () => invoke("device.getNetwork", {}),
                    getLocale: () => invoke("device.getLocale", {})
                }),
                storage: storageApi,
                android: androidApi,
                permissions: permissionsApi,
                time: timeApi,
                http: httpApi,
                fs: fsApi,
                clipboard: clipboardApi,
                ui: uiApi,
                crypto: cryptoApi,
                notifications: notificationsApi,
                lifecycle: lifecycleApi,
                scheduler: schedulerApi,
                env: envApi,
                server: serverApi,
                events: eventsApi,
                intents: intentsApi,
                require: asyncRequireModule,
                modules: modulesApi
            });
            """.trimIndent()
        } else {
            val unsupportedStdlib = JsBootstrapStdlib.buildUnsupportedStdlibEntries()
            val unsupportedAndroid = JsBootstrapAndroid.buildUnsupportedAndroidEntry()
            val unsupportedModules = JsBootstrapModules.buildUnsupportedModulesEntries()
            """
            const unsupportedBridgeError = () => Promise.reject(
                new Error("DroidX bridge is unavailable on this device (MessagePort or Promise return feature is unsupported).")
            );
            const droidxApi = Object.freeze({
                device: Object.freeze({
                    getInfo: unsupportedBridgeError,
                    getBattery: unsupportedBridgeError,
                    getNetwork: unsupportedBridgeError,
                    getLocale: unsupportedBridgeError
                }),
$unsupportedStdlib,
$unsupportedAndroid,
$unsupportedModules
            });
            """.trimIndent()
        }

        return """
$header
    "use strict";

    const handleProxies = new WeakSet();
    const classProxies = new WeakSet();

$webUtilities

$modulesSupport

    function createCircularReplacer() {
        const seen = new WeakSet();
        return (_key, value) => {
            if (typeof value === "bigint") {
                return value.toString() + "n";
            }
            if (typeof value === "object" && value !== null) {
                if (handleProxies.has(value)) {
                    return "[NativeObject " + value.${"$"}className + "#" + value.${"$"}handle + "]";
                }
                if (classProxies.has(value)) {
                    return "[JavaClass " + value.${"$"}className + "]";
                }
                if (seen.has(value)) {
                    return "[Circular]";
                }
                seen.add(value);
            }
            return value;
        };
    }

    function formatValue(value) {
        if (value === undefined) return "undefined";
        if (value === null) return "null";
        const kind = typeof value;
        if (kind === "string") return value;
        if (kind === "number" || kind === "boolean") return String(value);
        if (kind === "bigint") return value.toString() + "n";
        if (kind === "symbol" || kind === "function") return value.toString();
        if (kind === "object") {
            if (handleProxies.has(value)) {
                return "[NativeObject " + value.${"$"}className + "#" + value.${"$"}handle + "]";
            }
            if (classProxies.has(value)) {
                return "[JavaClass " + value.${"$"}className + "]";
            }
        }
        if (value instanceof Error) {
            return value.stack ? String(value.stack) : (value.name + ": " + value.message);
        }
        try {
            const json = JSON.stringify(value, createCircularReplacer(), 2);
            if (json !== undefined) {
                return json;
            }
        } catch (_err) {
            // Fallback below
        }
        try {
            return Object.prototype.toString.call(value);
        } catch (_err2) {
            return "[Unserializable Object]";
        }
    }

    function formatConsoleArg(value) {
        return formatValue(value);
    }

    function serializeEnvelopeOk(value) {
        const hasValue = value !== undefined;
        return JSON.stringify({
            __droidxEnvelope: true,
            ok: true,
            hasValue: hasValue,
            value: hasValue ? formatValue(value) : null,
            valueType: value === null ? "null" : typeof value
        });
    }

    function serializeEnvelopeError(err) {
        const errorName = (err && typeof err === "object" && err.name)
            ? String(err.name)
            : "Error";
        const errorMessage = (err && typeof err === "object" && err.message !== undefined)
            ? String(err.message)
            : formatValue(err);
        const stack = (err && typeof err === "object" && err.stack)
            ? String(err.stack)
            : null;
        return JSON.stringify({
            __droidxEnvelope: true,
            ok: false,
            errorName: errorName,
            errorMessage: errorMessage,
            stack: stack
        });
    }

    const promiseReturnEnabled = $promiseReturnSupported;

    function adaptResult(value) {
        if (
            value !== null &&
            (typeof value === "object" || typeof value === "function") &&
            typeof value.then === "function"
        ) {
            if (!promiseReturnEnabled) {
                return serializeEnvelopeError(
                    new Error("Async Promise execution requires JS_FEATURE_PROMISE_RETURN, which is unsupported on this device.")
                );
            }
            return Promise.resolve(value).then(serializeEnvelopeOk, serializeEnvelopeError);
        }
        return serializeEnvelopeOk(value);
    }

    function canParseAsExpression(snippet) {
        const trimmed = snippet.trim();
        if (!trimmed) {
            return null;
        }
        // Keep function/class declarations and block statements in raw top-level scope.
        if (/^(?:async\s+)?function\b|^class\b|^\{/.test(trimmed)) {
            return null;
        }
        const body = trimmed.replace(/;+\s*$/, "");
        if (!body) {
            return null;
        }
        try {
            new Function("return (\n" + body + "\n);");
            return body;
        } catch (_err) {
            return null;
        }
    }

    function canParseAsScript(snippet) {
        try {
            new Function(snippet);
            return true;
        } catch (_err) {
            return false;
        }
    }

    const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;

    function canParseAsAsyncExpression(snippet) {
        const trimmed = snippet.trim();
        if (!trimmed) {
            return null;
        }
        if (/^(?:async\s+)?function\b|^class\b|^\{/.test(trimmed)) {
            return null;
        }
        const body = trimmed.replace(/;+\s*$/, "");
        if (!body) {
            return null;
        }
        try {
            new AsyncFunction("return (\n" + body + "\n);");
            return body;
        } catch (_err) {
            return null;
        }
    }

    function canParseAsAsyncBody(snippet) {
        try {
            new AsyncFunction(snippet);
            return true;
        } catch (_err) {
            return false;
        }
    }

    function prepareExecution(code) {
        if (typeof code !== "string" || !code.trim()) {
            return JSON.stringify({ mode: "empty" });
        }

        const wholeExpr = canParseAsExpression(code);
        if (wholeExpr !== null) {
            return JSON.stringify({ mode: "expression", expr: wholeExpr });
        }

        // Check if the final expression after preceding top-level statements can be adapted
        // without rewriting any declarations or altering let/const scope.
        const newlineIndices = [];
        for (let i = 0; i < code.length; i++) {
            if (code.charCodeAt(i) === 10) {
                newlineIndices.push(i);
            }
        }

        const minCheckIndex = Math.max(0, newlineIndices.length - 40);
        for (let i = newlineIndices.length - 1; i >= minCheckIndex; i--) {
            const splitPos = newlineIndices[i];
            const prefix = code.slice(0, splitPos);
            const suffix = code.slice(splitPos + 1);
            if (!prefix.trim() || !suffix.trim()) {
                continue;
            }
            const suffixExpr = canParseAsExpression(suffix);
            if (suffixExpr === null) {
                continue;
            }
            if (!canParseAsScript(prefix)) {
                continue;
            }
            const endsWithSemicolon = prefix.trimEnd().endsWith(";");
            const startsWithContinuation = /^[+\-*/%&|^=?:.,(\[`]/.test(suffix.trimStart());
            if (!endsWithSemicolon && startsWithContinuation) {
                continue;
            }
            return JSON.stringify({
                mode: "split",
                prefix: prefix,
                expr: suffixExpr
            });
        }

        // Support top-level `await` by checking if the script is invalid as sync script
        // yet valid inside an async wrapper, while leaving authentic SyntaxErrors to raw mode.
        if (!canParseAsScript(code)) {
            const asyncWholeExpr = canParseAsAsyncExpression(code);
            if (asyncWholeExpr !== null) {
                return JSON.stringify({ mode: "async_expression", expr: asyncWholeExpr });
            }

            for (let i = newlineIndices.length - 1; i >= minCheckIndex; i--) {
                const splitPos = newlineIndices[i];
                const prefix = code.slice(0, splitPos);
                const suffix = code.slice(splitPos + 1);
                if (!prefix.trim() || !suffix.trim()) {
                    continue;
                }
                const asyncSuffixExpr = canParseAsAsyncExpression(suffix);
                if (asyncSuffixExpr === null) {
                    continue;
                }
                if (!canParseAsAsyncBody(prefix)) {
                    continue;
                }
                const endsWithSemicolon = prefix.trimEnd().endsWith(";");
                const startsWithContinuation = /^[+\-*/%&|^=?:.,(\[`]/.test(suffix.trimStart());
                if (!endsWithSemicolon && startsWithContinuation) {
                    continue;
                }
                return JSON.stringify({
                    mode: "async_split",
                    prefix: prefix,
                    expr: asyncSuffixExpr
                });
            }

            if (canParseAsAsyncBody(code)) {
                return JSON.stringify({ mode: "async_raw" });
            }
        }

        return JSON.stringify({ mode: "raw" });
    }

$portSetup

    Object.defineProperty(globalThis, "droidx", {
        value: droidxApi,
        writable: false,
        enumerable: true,
        configurable: false
    });

    Object.defineProperty(globalThis, "__droidx", {
        value: Object.freeze({
            adaptResult: adaptResult,
            prepareExecution: prepareExecution,
            syncModules: syncModules,
            setModulesEnabled: setModulesEnabled,
            setCurrentFile: setCurrentFile
        }),
        writable: false,
        enumerable: false,
        configurable: false
    });

    return "READY";
})();
        """.trimIndent()
    }
}
