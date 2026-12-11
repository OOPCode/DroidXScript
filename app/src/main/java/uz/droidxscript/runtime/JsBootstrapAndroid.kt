package uz.droidxscript.runtime

/**
 * Generates the JavaScript `droidx.android.*` Proxy & Reflection runtime helpers for [JsBootstrap].
 */
internal object JsBootstrapAndroid {

    fun buildAndroidSection(): String = """
            const liveNonCallbackHandles = new Set();
            const handleGcRegistry = (typeof FinalizationRegistry === "function")
                ? new FinalizationRegistry((handleId) => {
                    if (liveNonCallbackHandles.delete(handleId)) {
                        invoke("android.release", { handle: handleId }).catch(() => {});
                    }
                })
                : null;

            function createHandleProxy(handleId, className, callbackId = null) {
                const target = Object.freeze({
                    __droidxHandle: handleId,
                    className: className,
                    callbackId: callbackId
                });
                const proxy = new Proxy(target, {
                    get: (t, prop) => {
                        if (prop === Symbol.toStringTag) {
                            return "[DroidXHandle " + t.className + "]";
                        }
                        if (typeof prop === "symbol") {
                            return undefined;
                        }
                        if (prop === "then" || prop === "catch" || prop === "finally" || prop === "toJSON") {
                            return undefined;
                        }
                        if (prop === "constructor" || prop === "__proto__") {
                            return undefined;
                        }
                        if (prop === "__droidxHandle" || prop === "${'$'}handle") {
                            return t.__droidxHandle;
                        }
                        if (prop === "className" || prop === "${'$'}className") {
                            return t.className;
                        }
                        if (prop === "callbackId" || prop === "${'$'}callbackId") {
                            return t.callbackId;
                        }
                        if (prop === "${'$'}release") {
                            return () => {
                                liveNonCallbackHandles.delete(t.__droidxHandle);
                                return invoke("android.release", { handle: t.__droidxHandle }).then((res) => {
                                    const released = !!(res && res.released);
                                    if (released) {
                                        unregisterCallbackByHandle(t.__droidxHandle, t.callbackId);
                                    }
                                    return released;
                                });
                            };
                        }
                        if (prop === "${'$'}get") {
                            return (fieldName) => {
                                if (typeof fieldName !== "string" || fieldName.length === 0) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Field name must be a non-empty string.")
                                    );
                                }
                                return invoke("android.getField", {
                                    handle: t.__droidxHandle,
                                    field: fieldName
                                }).then(unwrapAndroidResult);
                            };
                        }
                        if (prop === "${'$'}set") {
                            return function(fieldName, value, options = undefined) {
                                if (typeof fieldName !== "string" || fieldName.length === 0) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Field name must be a non-empty string.")
                                    );
                                }
                                if (arguments.length < 2 || value === undefined) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Field value must not be undefined.")
                                    );
                                }
                                return invoke("android.setField", {
                                    handle: t.__droidxHandle,
                                    field: fieldName,
                                    value: value,
                                    mainThread: !!(options && options.mainThread)
                                }).then(() => undefined);
                            };
                        }
                        if (prop === "${'$'}describe") {
                            return () => invoke("android.describe", { handle: t.__droidxHandle });
                        }
                        if (prop === "${'$'}inspect") {
                            return () => invoke("android.inspect", { handle: t.__droidxHandle });
                        }
                        if (prop === "${'$'}invoke") {
                            return (methodName, args = [], options = undefined) => {
                                if (typeof methodName !== "string" || methodName.length === 0) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Method name must be a non-empty string.")
                                    );
                                }
                                if (!Array.isArray(args)) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Invocation args must be an array.")
                                    );
                                }
                                return invoke("android.invoke", {
                                    handle: t.__droidxHandle,
                                    method: methodName,
                                    args: args,
                                    mainThread: !!(options && options.mainThread)
                                }).then(unwrapAndroidResult);
                            };
                        }
                        return (...args) => invoke("android.invoke", {
                            handle: t.__droidxHandle,
                            method: String(prop),
                            args: args
                        }).then(unwrapAndroidResult);
                    }
                });
                handleProxies.add(proxy);
                if (!callbackId && handleGcRegistry) {
                    liveNonCallbackHandles.add(handleId);
                    handleGcRegistry.register(proxy, handleId, proxy);
                }
                return proxy;
            }

            function createClassProxy(className) {
                if (typeof className !== "string" || !className.trim()) {
                    throw createBridgeError("INVALID_ARGS", "Class name must be a non-empty string.");
                }
                const normalizedClass = className.trim();
                const target = Object.freeze({ className: normalizedClass });
                const proxy = new Proxy(target, {
                    get: (t, prop) => {
                        if (prop === Symbol.toStringTag) {
                            return "[DroidXClass " + t.className + "]";
                        }
                        if (typeof prop === "symbol") {
                            return undefined;
                        }
                        if (prop === "then" || prop === "catch" || prop === "finally" || prop === "toJSON") {
                            return undefined;
                        }
                        if (prop === "constructor" || prop === "__proto__") {
                            return undefined;
                        }
                        if (prop === "${'$'}className" || prop === "className") {
                            return t.className;
                        }
                        if (prop === "${'$'}new") {
                            return (...args) => invoke("android.newInstance", {
                                className: t.className,
                                args: args
                            }).then(wrapAndroidValue);
                        }
                        if (prop === "${'$'}get") {
                            return (fieldName) => {
                                if (typeof fieldName !== "string" || fieldName.length === 0) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Field name must be a non-empty string.")
                                    );
                                }
                                return invoke("android.getStaticField", {
                                    className: t.className,
                                    field: fieldName
                                }).then(unwrapAndroidResult);
                            };
                        }
                        if (prop === "${'$'}set") {
                            return function(fieldName, value, options = undefined) {
                                if (typeof fieldName !== "string" || fieldName.length === 0) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Field name must be a non-empty string.")
                                    );
                                }
                                if (arguments.length < 2 || value === undefined) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Field value must not be undefined.")
                                    );
                                }
                                return invoke("android.setStaticField", {
                                    className: t.className,
                                    field: fieldName,
                                    value: value,
                                    mainThread: !!(options && options.mainThread)
                                }).then(() => undefined);
                            };
                        }
                        if (prop === "${'$'}describe") {
                            return () => invoke("android.describe", { className: t.className });
                        }
                        if (prop === "${'$'}inspect") {
                            return () => invoke("android.inspect", { className: t.className });
                        }
                        if (prop === "${'$'}invoke") {
                            return (methodName, args = [], options = undefined) => {
                                if (typeof methodName !== "string" || methodName.length === 0) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Method name must be a non-empty string.")
                                    );
                                }
                                if (!Array.isArray(args)) {
                                    return Promise.reject(
                                        createBridgeError("INVALID_ARGS", "Invocation args must be an array.")
                                    );
                                }
                                return invoke("android.invokeStatic", {
                                    className: t.className,
                                    method: methodName,
                                    args: args,
                                    mainThread: !!(options && options.mainThread)
                                }).then(unwrapAndroidResult);
                            };
                        }
                        return (...args) => invoke("android.invokeStatic", {
                            className: t.className,
                            method: String(prop),
                            args: args
                        }).then(unwrapAndroidResult);
                    }
                });
                classProxies.add(proxy);
                return proxy;
            }

            function wrapAndroidValue(value) {
                if (value === null || typeof value !== "object") {
                    return value;
                }
                if (handleProxies.has(value) || classProxies.has(value)) {
                    return value;
                }
                if (Array.isArray(value)) {
                    return value.map(wrapAndroidValue);
                }
                if (typeof value.__droidxHandle === "string" && typeof value.className === "string") {
                    const cbId = typeof value.callbackId === "string" ? value.callbackId : null;
                    return createHandleProxy(value.__droidxHandle, value.className, cbId);
                }
                const out = {};
                const keys = Object.keys(value);
                for (let i = 0; i < keys.length; i++) {
                    const k = keys[i];
                    Object.defineProperty(out, k, {
                        value: wrapAndroidValue(value[k]),
                        writable: true,
                        enumerable: true,
                        configurable: true
                    });
                }
                return out;
            }

            function unwrapAndroidResult(res) {
                return wrapAndroidValue(res ? res.value : null);
            }

            function extractHandleId(handleOrId) {
                if (typeof handleOrId === "string" && handleOrId.length > 0) {
                    return handleOrId;
                }
                if (handleOrId && typeof handleOrId === "object") {
                    if (typeof handleOrId.${'$'}handle === "string" && handleOrId.${'$'}handle.length > 0) {
                        return handleOrId.${'$'}handle;
                    }
                    if (typeof handleOrId.__droidxHandle === "string" && handleOrId.__droidxHandle.length > 0) {
                        return handleOrId.__droidxHandle;
                    }
                }
                throw createBridgeError("INVALID_ARGS", "Expected a native handle or non-empty handle ID.");
            }

            const androidApi = Object.freeze({
                getContext: () => invoke("android.getContext", {}).then(wrapAndroidValue),
                getActivity: () => invoke("android.getActivity", {}).then(wrapAndroidValue),
                getSystemService: (name, options = undefined) => {
                    if (typeof name !== "string" || name.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Service name must be a non-empty string."));
                    }
                    return invoke("android.getSystemService", {
                        name: name,
                        mainThread: !!(options && options.mainThread)
                    }).then(wrapAndroidValue);
                },
                newInstance: (className, args = [], options = undefined) => {
                    if (typeof className !== "string" || className.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Class name must be a non-empty string."));
                    }
                    if (!Array.isArray(args)) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Invocation args must be an array."));
                    }
                    return invoke("android.newInstance", {
                        className: className,
                        args: args,
                        mainThread: !!(options && options.mainThread)
                    }).then(wrapAndroidValue);
                },
                invokeStatic: (className, method, args = [], options = undefined) => {
                    if (
                        typeof className !== "string" || className.length === 0 ||
                        typeof method !== "string" || method.length === 0
                    ) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "className and method must be non-empty strings.")
                        );
                    }
                    if (!Array.isArray(args)) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Invocation args must be an array."));
                    }
                    return invoke("android.invokeStatic", {
                        className: className,
                        method: method,
                        args: args,
                        mainThread: !!(options && options.mainThread)
                    }).then(unwrapAndroidResult);
                },
                invoke: (handleOrId, method, args = [], options = undefined) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    if (typeof method !== "string" || method.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Method name must be a non-empty string."));
                    }
                    if (!Array.isArray(args)) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Invocation args must be an array."));
                    }
                    return invoke("android.invoke", {
                        handle: handleId,
                        method: method,
                        args: args,
                        mainThread: !!(options && options.mainThread)
                    }).then(unwrapAndroidResult);
                },
                getStaticField: (className, field) => {
                    if (
                        typeof className !== "string" || className.length === 0 ||
                        typeof field !== "string" || field.length === 0
                    ) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "className and field must be non-empty strings.")
                        );
                    }
                    return invoke("android.getStaticField", {
                        className: className,
                        field: field
                    }).then(unwrapAndroidResult);
                },
                getField: (handleOrId, field) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    if (typeof field !== "string" || field.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Field name must be a non-empty string."));
                    }
                    return invoke("android.getField", {
                        handle: handleId,
                        field: field
                    }).then(unwrapAndroidResult);
                },
                setStaticField: function(className, field, value, options = undefined) {
                    if (
                        typeof className !== "string" || className.length === 0 ||
                        typeof field !== "string" || field.length === 0
                    ) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "className and field must be non-empty strings.")
                        );
                    }
                    if (arguments.length < 3 || value === undefined) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Field value must not be undefined."));
                    }
                    return invoke("android.setStaticField", {
                        className: className,
                        field: field,
                        value: value,
                        mainThread: !!(options && options.mainThread)
                    }).then(() => undefined);
                },
                setField: function(handleOrId, field, value, options = undefined) {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    if (typeof field !== "string" || field.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Field name must be a non-empty string."));
                    }
                    if (arguments.length < 3 || value === undefined) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Field value must not be undefined."));
                    }
                    return invoke("android.setField", {
                        handle: handleId,
                        field: field,
                        value: value,
                        mainThread: !!(options && options.mainThread)
                    }).then(() => undefined);
                },
                newArray: (componentType, spec) => {
                    if (typeof componentType !== "string" || componentType.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "componentType must be a non-empty string."));
                    }
                    const payload = { componentType: componentType };
                    if (typeof spec === "number") {
                        payload.length = spec;
                    } else if (Array.isArray(spec)) {
                        payload.values = spec;
                    } else if (spec && typeof spec === "object") {
                        if (spec.length !== undefined) payload.length = spec.length;
                        if (spec.values !== undefined) payload.values = spec.values;
                        if (spec.base64 !== undefined) payload.base64 = spec.base64;
                    } else {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "newArray requires a length, array, or options object.")
                        );
                    }
                    return invoke("android.newArray", payload).then(wrapAndroidValue);
                },
                arrayLength: (handleOrId) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    return invoke("android.arrayLength", { handle: handleId }).then((res) => res ? res.length : 0);
                },
                arrayGet: (handleOrId, index) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    return invoke("android.arrayGet", { handle: handleId, index: index }).then(unwrapAndroidResult);
                },
                arraySet: function(handleOrId, index, value) {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    if (arguments.length < 3 || value === undefined) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Array element value must not be undefined."));
                    }
                    return invoke("android.arraySet", {
                        handle: handleId,
                        index: index,
                        value: value
                    }).then(() => undefined);
                },
                arrayToBase64: (handleOrId) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    return invoke("android.arrayToBase64", { handle: handleId }).then((res) => res ? res.base64 : "");
                },
                createCallback: (interfaceName, handlers) => {
                    if (typeof interfaceName !== "string" || interfaceName.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "interfaceName must be a non-empty string."));
                    }
                    if (typeof handlers !== "function" && (handlers === null || typeof handlers !== "object")) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "handlers must be a function or handler object.")
                        );
                    }
                    return invoke("android.createCallback", { interfaceName: interfaceName }).then((res) => {
                        if (res && typeof res.callbackId === "string") {
                            callbackHandlers.set(res.callbackId, handlers);
                            if (typeof res.__droidxHandle === "string") {
                                handleToCallbackId.set(res.__droidxHandle, res.callbackId);
                            }
                        }
                        return wrapAndroidValue(res);
                    });
                },
                createBroadcastReceiver: (onReceive) => {
                    const handler = typeof onReceive === "function"
                        ? onReceive
                        : (onReceive && typeof onReceive.onReceive === "function" ? onReceive : null);
                    if (!handler) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "createBroadcastReceiver requires an onReceive function.")
                        );
                    }
                    return invoke("android.createBroadcastReceiver", {}).then((res) => {
                        if (res && typeof res.callbackId === "string") {
                            callbackHandlers.set(res.callbackId, handler);
                            if (typeof res.__droidxHandle === "string") {
                                handleToCallbackId.set(res.__droidxHandle, res.callbackId);
                            }
                        }
                        return wrapAndroidValue(res);
                    });
                },
                createNetworkCallback: (handlers) => {
                    if (handlers === null || typeof handlers !== "object") {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "createNetworkCallback requires a handler object.")
                        );
                    }
                    return invoke("android.createNetworkCallback", {}).then((res) => {
                        if (res && typeof res.callbackId === "string") {
                            callbackHandlers.set(res.callbackId, handlers);
                            if (typeof res.__droidxHandle === "string") {
                                handleToCallbackId.set(res.__droidxHandle, res.callbackId);
                            }
                        }
                        return wrapAndroidValue(res);
                    });
                },
                createContentObserver: (onChange) => {
                    const handler = typeof onChange === "function"
                        ? onChange
                        : (onChange && typeof onChange.onChange === "function" ? onChange : null);
                    if (!handler) {
                        return Promise.reject(
                            createBridgeError("INVALID_ARGS", "createContentObserver requires an onChange function.")
                        );
                    }
                    return invoke("android.createContentObserver", {}).then((res) => {
                        if (res && typeof res.callbackId === "string") {
                            callbackHandlers.set(res.callbackId, handler);
                            if (typeof res.__droidxHandle === "string") {
                                handleToCallbackId.set(res.__droidxHandle, res.callbackId);
                            }
                        }
                        return wrapAndroidValue(res);
                    });
                },
                using: async (fn) => {
                    if (typeof fn !== "function") {
                        throw createBridgeError("INVALID_ARGS", "droidx.android.using requires a function.");
                    }
                    const tracked = [];
                    const scope = Object.freeze({
                        track: (handleOrNull) => {
                            if (handleOrNull && typeof handleOrNull === "object" && typeof handleOrNull.${'$'}release === "function") {
                                tracked.push(handleOrNull);
                            }
                            return handleOrNull;
                        }
                    });
                    try {
                        return await fn(scope);
                    } finally {
                        for (let i = tracked.length - 1; i >= 0; i--) {
                            try {
                                await tracked[i].${'$'}release();
                            } catch (_releaseErr) {
                                // Best-effort cleanup
                            }
                        }
                    }
                },
                release: (handleOrId) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    liveNonCallbackHandles.delete(handleId);
                    const callbackIdHint = (handleOrId && typeof handleOrId === "object" && typeof handleOrId.${'$'}callbackId === "string")
                        ? handleOrId.${'$'}callbackId
                        : null;
                    return invoke("android.release", { handle: handleId }).then((res) => {
                        const released = !!(res && res.released);
                        if (released) {
                            unregisterCallbackByHandle(handleId, callbackIdHint);
                        }
                        return released;
                    });
                },
                releaseAll: () => invoke("android.releaseAll", {}).then((res) => {
                    liveNonCallbackHandles.clear();
                    callbackHandlers.clear();
                    handleToCallbackId.clear();
                    return res ? res.releasedCount : 0;
                }),
                describe: (handleOrId) => {
                    let handleId;
                    try {
                        handleId = extractHandleId(handleOrId);
                    } catch (err) {
                        return Promise.reject(err);
                    }
                    return invoke("android.describe", { handle: handleId });
                },
                inspect: (target) => {
                    if (typeof target === "string" && target.trim().length > 0) {
                        return invoke("android.inspect", { className: target.trim() });
                    }
                    if (target && typeof target === "object") {
                        if (typeof target.${'$'}handle === "string" && target.${'$'}handle.length > 0) {
                            return invoke("android.inspect", { handle: target.${'$'}handle });
                        }
                        if (typeof target.__droidxHandle === "string" && target.__droidxHandle.length > 0) {
                            return invoke("android.inspect", { handle: target.__droidxHandle });
                        }
                        if (typeof target.${'$'}className === "string" && target.${'$'}className.length > 0) {
                            return invoke("android.inspect", { className: target.${'$'}className });
                        }
                    }
                    return Promise.reject(
                        createBridgeError("INVALID_ARGS", "inspect requires a non-empty className string or native handle.")
                    );
                },
                getAccessMode: () => invoke("android.getAccessMode", {}).then((res) => res ? res.mode : "UNKNOWN"),
                class: (className) => createClassProxy(className),
                typed: (typeName, value) => ({ __type: typeName, value: value })
            });
    """.trimIndent()

    fun buildUnsupportedAndroidEntry(): String = """
                android: Object.freeze({
                    getContext: unsupportedBridgeError,
                    getActivity: unsupportedBridgeError,
                    getSystemService: unsupportedBridgeError,
                    newInstance: unsupportedBridgeError,
                    invokeStatic: unsupportedBridgeError,
                    invoke: unsupportedBridgeError,
                    getStaticField: unsupportedBridgeError,
                    getField: unsupportedBridgeError,
                    setStaticField: unsupportedBridgeError,
                    setField: unsupportedBridgeError,
                    newArray: unsupportedBridgeError,
                    arrayLength: unsupportedBridgeError,
                    arrayGet: unsupportedBridgeError,
                    arraySet: unsupportedBridgeError,
                    arrayToBase64: unsupportedBridgeError,
                    createCallback: unsupportedBridgeError,
                    createBroadcastReceiver: unsupportedBridgeError,
                    createNetworkCallback: unsupportedBridgeError,
                    createContentObserver: unsupportedBridgeError,
                    using: unsupportedBridgeError,
                    release: unsupportedBridgeError,
                    releaseAll: unsupportedBridgeError,
                    describe: unsupportedBridgeError,
                    inspect: unsupportedBridgeError,
                    getAccessMode: unsupportedBridgeError,
                    class: (className) => new Proxy(
                        Object.freeze({ className: String(className || "") }),
                        {
                            get: (t, prop) => {
                                if (prop === "then" || prop === "catch" || prop === "finally" || prop === "toJSON") {
                                    return undefined;
                                }
                                if (typeof prop === "symbol") return undefined;
                                if (prop === "${'$'}className" || prop === "className") return t.className;
                                return unsupportedBridgeError;
                            }
                        }
                    ),
                    typed: (typeName, value) => ({ __type: typeName, value: value })
                })
    """.trimIndent()
}
