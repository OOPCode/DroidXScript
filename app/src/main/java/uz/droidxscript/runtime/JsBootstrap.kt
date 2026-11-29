package uz.droidxscript.runtime

import org.json.JSONObject

/**
 * Builds the JavaScript bootstrap script injected once into each newly created JavaScriptIsolate.
 *
 * Preserves native JavaScript `let`/`const` top-level semantics without custom JS parsing or
 * lexical rewriting, exposes `console.*`, `droidx.device.getInfo()`, and `droidx.storage.*`,
 * and provides an internal result adapter that converts execution values and Promises into JSON envelopes.
 */
object JsBootstrap {

    fun buildBootstrapScript(
        bridgePortName: String,
        bridgeEnabled: Boolean,
        promiseReturnSupported: Boolean,
    ): String {
        val quotedPortName = JSONObject.quote(bridgePortName)
        val header = if (bridgeEnabled) "(async () => {" else "(() => {"
        val portSetup = if (bridgeEnabled) {
            """
            const port = await android.getNamedPort($quotedPortName);
            let nextRequestId = 0;
            const pendingRequests = new Map();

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
                if (!msg || msg.type !== "response" || typeof msg.id !== "string") {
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

            function validateStorageKey(key) {
                if (typeof key !== "string" || key.length === 0) {
                    return createBridgeError("INVALID_ARGS", "Storage key must be a non-empty string.");
                }
                return null;
            }

            function validateJsonValue(value, seen) {
                if (value === null) {
                    return;
                }
                const kind = typeof value;
                if (kind === "string" || kind === "boolean") {
                    return;
                }
                if (kind === "number") {
                    if (!Number.isFinite(value)) {
                        throw createBridgeError("INVALID_ARGS", "Storage numbers must be finite.");
                    }
                    return;
                }
                if (kind !== "object") {
                    throw createBridgeError(
                        "INVALID_ARGS",
                        "Storage value must be JSON-serializable (unsupported type: " + kind + ")."
                    );
                }
                if (seen.has(value)) {
                    throw createBridgeError("INVALID_ARGS", "Storage value cannot contain circular references.");
                }
                if (typeof value.toJSON === "function") {
                    seen.add(value);
                    try {
                        validateJsonValue(value.toJSON(), seen);
                    } finally {
                        seen.delete(value);
                    }
                    return;
                }
                seen.add(value);
                try {
                    if (Array.isArray(value)) {
                        for (let i = 0; i < value.length; i++) {
                            if (!(i in value)) {
                                throw createBridgeError(
                                    "INVALID_ARGS",
                                    "Storage arrays cannot be sparse or contain undefined elements."
                                );
                            }
                            validateJsonValue(value[i], seen);
                        }
                        return;
                    }
                    const proto = Object.getPrototypeOf(value);
                    if (proto !== Object.prototype && proto !== null) {
                        throw createBridgeError(
                            "INVALID_ARGS",
                            "Storage objects must be plain JSON objects or arrays."
                        );
                    }
                    const keys = Object.keys(value);
                    for (let i = 0; i < keys.length; i++) {
                        validateJsonValue(value[keys[i]], seen);
                    }
                } finally {
                    seen.delete(value);
                }
            }

            const storageApi = Object.freeze({
                get: (key, defaultValue = null) => {
                    const keyErr = validateStorageKey(key);
                    if (keyErr) {
                        return Promise.reject(keyErr);
                    }
                    return invoke("storage.get", { key: key }).then((res) => {
                        return (res && res.found === true) ? res.value : defaultValue;
                    });
                },
                set: function(key, value) {
                    const keyErr = validateStorageKey(key);
                    if (keyErr) {
                        return Promise.reject(keyErr);
                    }
                    if (arguments.length < 2 || value === undefined) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "Storage value must not be undefined.")
                        );
                    }
                    try {
                        validateJsonValue(value, new Set());
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    return invoke("storage.set", { key: key, value: value }).then(() => undefined);
                },
                remove: (key) => {
                    const keyErr = validateStorageKey(key);
                    if (keyErr) {
                        return Promise.reject(keyErr);
                    }
                    return invoke("storage.remove", { key: key }).then(() => undefined);
                },
                clear: () => invoke("storage.clear", {}).then(() => undefined),
                keys: () => invoke("storage.keys", {}).then((res) => {
                    return (res && Array.isArray(res.keys)) ? res.keys : [];
                })
            });

            const droidxApi = Object.freeze({
                device: Object.freeze({
                    getInfo: () => invoke("device.getInfo", {})
                }),
                storage: storageApi
            });
            """.trimIndent()
        } else {
            """
            const unsupportedBridgeError = () => Promise.reject(
                new Error("DroidX bridge is unavailable on this device (MessagePort or Promise return feature is unsupported).")
            );
            const droidxApi = Object.freeze({
                device: Object.freeze({
                    getInfo: unsupportedBridgeError
                }),
                storage: Object.freeze({
                    get: unsupportedBridgeError,
                    set: unsupportedBridgeError,
                    remove: unsupportedBridgeError,
                    clear: unsupportedBridgeError,
                    keys: unsupportedBridgeError
                })
            });
            """.trimIndent()
        }

        return """
$header
    "use strict";

    function createCircularReplacer() {
        const seen = new WeakSet();
        return (_key, value) => {
            if (typeof value === "bigint") {
                return value.toString() + "n";
            }
            if (typeof value === "object" && value !== null) {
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
            prepareExecution: prepareExecution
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
