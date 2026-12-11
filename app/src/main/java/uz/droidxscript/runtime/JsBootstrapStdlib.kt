package uz.droidxscript.runtime

/**
 * Generates the JavaScript Standard Library (`storage`, `permissions`, `time` + global timers,
 * `http`, `fs`, `clipboard`, `ui`, `crypto`, `notifications`, `lifecycle`, `scheduler`) and pure-JS
 * Web utility polyfills (`atob`, `btoa`, `TextEncoder`, `TextDecoder`, `URLSearchParams`) for [JsBootstrap].
 */
internal object JsBootstrapStdlib {

    fun buildWebUtilitiesSection(): String = """
    const B64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    const B64_LOOKUP = (() => {
        const table = new Int16Array(256);
        table.fill(-1);
        for (let i = 0; i < B64_CHARS.length; i++) {
            table[B64_CHARS.charCodeAt(i)] = i;
        }
        table[61] = -2; // '='
        return table;
    })();

    if (typeof globalThis.btoa !== "function") {
        Object.defineProperty(globalThis, "btoa", {
            value: (data) => {
                const str = String(data);
                let out = "";
                for (let i = 0; i < str.length; i += 3) {
                    const c1 = str.charCodeAt(i);
                    if (c1 > 255) throw new Error("btoa failed: character out of Latin1 range.");
                    const has2 = i + 1 < str.length;
                    const has3 = i + 2 < str.length;
                    const c2 = has2 ? str.charCodeAt(i + 1) : 0;
                    const c3 = has3 ? str.charCodeAt(i + 2) : 0;
                    if (c2 > 255 || c3 > 255) throw new Error("btoa failed: character out of Latin1 range.");
                    const triplet = (c1 << 16) | (c2 << 8) | c3;
                    out += B64_CHARS[(triplet >> 18) & 63];
                    out += B64_CHARS[(triplet >> 12) & 63];
                    out += has2 ? B64_CHARS[(triplet >> 6) & 63] : "=";
                    out += has3 ? B64_CHARS[triplet & 63] : "=";
                }
                return out;
            },
            writable: true,
            enumerable: false,
            configurable: true
        });
    }

    if (typeof globalThis.atob !== "function") {
        Object.defineProperty(globalThis, "atob", {
            value: (encoded) => {
                const clean = String(encoded).replace(/[\t\n\f\r ]+/g, "");
                if (clean.length % 4 === 1) {
                    throw new Error("atob failed: invalid base64 string length.");
                }
                let out = "";
                let buffer = 0;
                let bits = 0;
                for (let i = 0; i < clean.length; i++) {
                    const code = clean.charCodeAt(i);
                    const val = code < 256 ? B64_LOOKUP[code] : -1;
                    if (val === -1) {
                        throw new Error("atob failed: invalid base64 character.");
                    }
                    if (val === -2) {
                        break;
                    }
                    buffer = (buffer << 6) | val;
                    bits += 6;
                    if (bits >= 8) {
                        bits -= 8;
                        out += String.fromCharCode((buffer >> bits) & 0xff);
                    }
                }
                return out;
            },
            writable: true,
            enumerable: false,
            configurable: true
        });
    }

    if (typeof globalThis.TextEncoder !== "function") {
        class DroidXTextEncoder {
            get encoding() { return "utf-8"; }
            encode(input = "") {
                const str = String(input);
                const bytes = [];
                for (let i = 0; i < str.length; i++) {
                    let cp = str.charCodeAt(i);
                    if (cp < 0x80) {
                        bytes.push(cp);
                    } else if (cp < 0x800) {
                        bytes.push(0xc0 | (cp >> 6), 0x80 | (cp & 0x3f));
                    } else if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < str.length) {
                        const lo = str.charCodeAt(++i);
                        cp = 0x10000 + (((cp & 0x3ff) << 10) | (lo & 0x3ff));
                        bytes.push(
                            0xf0 | (cp >> 18),
                            0x80 | ((cp >> 12) & 0x3f),
                            0x80 | ((cp >> 6) & 0x3f),
                            0x80 | (cp & 0x3f)
                        );
                    } else {
                        bytes.push(0xe0 | (cp >> 12), 0x80 | ((cp >> 6) & 0x3f), 0x80 | (cp & 0x3f));
                    }
                }
                return new Uint8Array(bytes);
            }
            encodeInto(source, destination) {
                const str = String(source === undefined ? "" : source);
                let read = 0;
                let written = 0;
                const cap = destination.length;
                for (let i = 0; i < str.length; i++) {
                    const c = str.charCodeAt(i);
                    let cp = c;
                    let units = 1;
                    if (c >= 0xd800 && c <= 0xdbff && i + 1 < str.length) {
                        const lo = str.charCodeAt(i + 1);
                        if (lo >= 0xdc00 && lo <= 0xdfff) {
                            cp = 0x10000 + (((c & 0x3ff) << 10) | (lo & 0x3ff));
                            units = 2;
                        }
                    }
                    const needed = cp < 0x80 ? 1 : (cp < 0x800 ? 2 : (cp < 0x10000 ? 3 : 4));
                    if (written + needed > cap) break;
                    if (needed === 1) {
                        destination[written++] = cp;
                    } else if (needed === 2) {
                        destination[written++] = 0xc0 | (cp >> 6);
                        destination[written++] = 0x80 | (cp & 0x3f);
                    } else if (needed === 3) {
                        destination[written++] = 0xe0 | (cp >> 12);
                        destination[written++] = 0x80 | ((cp >> 6) & 0x3f);
                        destination[written++] = 0x80 | (cp & 0x3f);
                    } else {
                        destination[written++] = 0xf0 | (cp >> 18);
                        destination[written++] = 0x80 | ((cp >> 12) & 0x3f);
                        destination[written++] = 0x80 | ((cp >> 6) & 0x3f);
                        destination[written++] = 0x80 | (cp & 0x3f);
                    }
                    read += units;
                    if (units === 2) i++;
                }
                return { read: read, written: written };
            }
        }
        Object.defineProperty(globalThis, "TextEncoder", {
            value: DroidXTextEncoder,
            writable: true,
            enumerable: false,
            configurable: true
        });
    }

    if (typeof globalThis.TextDecoder !== "function") {
        class DroidXTextDecoder {
            constructor(label = "utf-8") {
                this.encoding = String(label || "utf-8").toLowerCase();
            }
            decode(input) {
                if (input === undefined || input === null) return "";
                const bytes = input instanceof Uint8Array
                    ? input
                    : (ArrayBuffer.isView(input)
                        ? new Uint8Array(input.buffer, input.byteOffset, input.byteLength)
                        : new Uint8Array(input));
                let out = "";
                for (let i = 0; i < bytes.length;) {
                    const b1 = bytes[i++];
                    if (b1 < 0x80) {
                        out += String.fromCharCode(b1);
                    } else if ((b1 & 0xe0) === 0xc0 && i < bytes.length) {
                        const b2 = bytes[i++];
                        out += String.fromCharCode(((b1 & 0x1f) << 6) | (b2 & 0x3f));
                    } else if ((b1 & 0xf0) === 0xe0 && i + 1 < bytes.length) {
                        const b2 = bytes[i++];
                        const b3 = bytes[i++];
                        out += String.fromCharCode(((b1 & 0x0f) << 12) | ((b2 & 0x3f) << 6) | (b3 & 0x3f));
                    } else if ((b1 & 0xf8) === 0xf0 && i + 2 < bytes.length) {
                        const b2 = bytes[i++];
                        const b3 = bytes[i++];
                        const b4 = bytes[i++];
                        let cp = ((b1 & 0x07) << 18) | ((b2 & 0x3f) << 12) | ((b3 & 0x3f) << 6) | (b4 & 0x3f);
                        cp -= 0x10000;
                        out += String.fromCharCode(0xd800 | (cp >> 10), 0xdc00 | (cp & 0x3ff));
                    } else {
                        out += "\ufffd";
                    }
                }
                return out;
            }
        }
        Object.defineProperty(globalThis, "TextDecoder", {
            value: DroidXTextDecoder,
            writable: true,
            enumerable: false,
            configurable: true
        });
    }

    if (typeof globalThis.URLSearchParams !== "function") {
        function safeDecodeQueryPart(str) {
            const plusFixed = str.replace(/\+/g, " ");
            try {
                return decodeURIComponent(plusFixed);
            } catch (_e) {
                return plusFixed;
            }
        }
        class DroidXURLSearchParams {
            constructor(init = "") {
                this._entries = [];
                if (typeof init === "string") {
                    const raw = init.startsWith("?") ? init.slice(1) : init;
                    if (raw.length > 0) {
                        const pairs = raw.split("&");
                        for (let i = 0; i < pairs.length; i++) {
                            const part = pairs[i];
                            const eq = part.indexOf("=");
                            const k = eq >= 0 ? part.slice(0, eq) : part;
                            const v = eq >= 0 ? part.slice(eq + 1) : "";
                            this._entries.push([
                                safeDecodeQueryPart(k),
                                safeDecodeQueryPart(v)
                            ]);
                        }
                    }
                } else if (Array.isArray(init)) {
                    for (let i = 0; i < init.length; i++) {
                        this._entries.push([String(init[i][0]), String(init[i][1])]);
                    }
                } else if (init && typeof init === "object") {
                    const keys = Object.keys(init);
                    for (let i = 0; i < keys.length; i++) {
                        this._entries.push([keys[i], String(init[keys[i]])]);
                    }
                }
            }
            append(name, value) { this._entries.push([String(name), String(value)]); }
            delete(name) {
                const k = String(name);
                this._entries = this._entries.filter((e) => e[0] !== k);
            }
            get(name) {
                const k = String(name);
                for (let i = 0; i < this._entries.length; i++) {
                    if (this._entries[i][0] === k) return this._entries[i][1];
                }
                return null;
            }
            getAll(name) {
                const k = String(name);
                return this._entries.filter((e) => e[0] === k).map((e) => e[1]);
            }
            has(name) { return this.get(name) !== null; }
            set(name, value) {
                const k = String(name);
                const v = String(value);
                let replaced = false;
                const next = [];
                for (let i = 0; i < this._entries.length; i++) {
                    if (this._entries[i][0] === k) {
                        if (!replaced) {
                            next.push([k, v]);
                            replaced = true;
                        }
                    } else {
                        next.push(this._entries[i]);
                    }
                }
                if (!replaced) next.push([k, v]);
                this._entries = next;
            }
            toString() {
                return this._entries
                    .map((e) => encodeURIComponent(e[0]) + "=" + encodeURIComponent(e[1]))
                    .join("&");
            }
            *entries() { for (const e of this._entries) yield [e[0], e[1]]; }
            *keys() { for (const e of this._entries) yield e[0]; }
            *values() { for (const e of this._entries) yield e[1]; }
            forEach(cb, thisArg) {
                for (const e of this._entries) cb.call(thisArg, e[1], e[0], this);
            }
            [Symbol.iterator]() { return this.entries(); }
        }
        Object.defineProperty(globalThis, "URLSearchParams", {
            value: DroidXURLSearchParams,
            writable: true,
            enumerable: false,
            configurable: true
        });
    }
    """.trimIndent()

    fun buildStdlibSection(): String = """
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

            const permissionsApi = Object.freeze({
                check: (permission) => {
                    if (typeof permission !== "string" || permission.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Permission must be a non-empty string."));
                    }
                    return invoke("permissions.check", { permission: permission });
                },
                checkMultiple: (permissions) => {
                    if (!Array.isArray(permissions)) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "permissions must be an array."));
                    }
                    return invoke("permissions.checkMultiple", { permissions: permissions })
                        .then((res) => (res && res.results) ? res.results : {});
                },
                request: (permission) => {
                    if (typeof permission !== "string" || permission.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Permission must be a non-empty string."));
                    }
                    return invoke("permissions.request", { permission: permission });
                },
                requestMultiple: (permissions) => {
                    if (!Array.isArray(permissions)) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "permissions must be an array."));
                    }
                    return invoke("permissions.requestMultiple", { permissions: permissions })
                        .then((res) => (res && res.results) ? res.results : {});
                }
            });

            let nextTimerSeq = 1;
            function normalizeTimerDelay(ms) {
                const n = Number(ms);
                if (!Number.isFinite(n) || n < 0) return 0;
                return Math.floor(n);
            }

            function scheduleJsTimer(repeat, fn, delayMs, args) {
                if (typeof fn !== "function") {
                    throw createBridgeError("INVALID_ARGS", "Timer callback must be a function.");
                }
                const numericId = nextTimerSeq++;
                const timerId = "t-" + numericId;
                const delay = normalizeTimerDelay(delayMs);
                activeTimers.set(timerId, { fn: fn, args: args, repeat: repeat });
                const rpcMethod = repeat ? "time.setInterval" : "time.setTimeout";
                const payload = repeat
                    ? { timerId: timerId, intervalMs: delay }
                    : { timerId: timerId, delayMs: delay };
                invoke(rpcMethod, payload).catch((err) => {
                    activeTimers.delete(timerId);
                    emitConsole("error", ["Timer error:", err]);
                });
                return numericId;
            }

            function clearJsTimer(id) {
                if (typeof id !== "number" || !Number.isFinite(id) || id <= 0) return;
                const timerId = "t-" + Math.floor(id);
                if (!activeTimers.has(timerId)) return;
                activeTimers.delete(timerId);
                invoke("time.clearTimer", { timerId: timerId }).catch(() => {});
            }

            const setTimeoutFn = (fn, delayMs = 0, ...args) => scheduleJsTimer(false, fn, delayMs, args);
            const setIntervalFn = (fn, intervalMs = 0, ...args) => scheduleJsTimer(true, fn, intervalMs, args);

            Object.defineProperty(globalThis, "setTimeout", { value: setTimeoutFn, writable: true, enumerable: true, configurable: true });
            Object.defineProperty(globalThis, "clearTimeout", { value: clearJsTimer, writable: true, enumerable: true, configurable: true });
            Object.defineProperty(globalThis, "setInterval", { value: setIntervalFn, writable: true, enumerable: true, configurable: true });
            Object.defineProperty(globalThis, "clearInterval", { value: clearJsTimer, writable: true, enumerable: true, configurable: true });

            const timeApi = Object.freeze({
                sleep: (ms) => {
                    const n = Number(ms);
                    if (!Number.isFinite(n) || n < 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "sleep(ms) requires a non-negative finite number."));
                    }
                    return invoke("time.sleep", { ms: Math.floor(n) }).then(() => undefined);
                },
                now: () => invoke("time.now", {}),
                setTimeout: setTimeoutFn,
                clearTimeout: clearJsTimer,
                setInterval: setIntervalFn,
                clearInterval: clearJsTimer
            });

            function wrapHttpResponse(res, responseType) {
                const out = Object.assign({}, res);
                if (responseType === "json" && typeof res.body === "string") {
                    out.data = JSON.parse(res.body);
                }
                Object.defineProperty(out, "json", {
                    value: () => {
                        if (typeof res.body !== "string") {
                            throw createBridgeError("INVALID_ARGS", "HTTP response does not contain a text body.");
                        }
                        return JSON.parse(res.body);
                    },
                    enumerable: false,
                    configurable: true
                });
                return out;
            }

            let nextHttpReqSeq = 1;

            const httpApi = Object.freeze({
                createAbortController: () => {
                    const listeners = [];
                    const requestIds = new Set();
                    const signal = {
                        aborted: false,
                        reason: undefined,
                        _requestIds: requestIds,
                        addEventListener: (type, fn) => {
                            if (type === "abort" && typeof fn === "function") listeners.push(fn);
                        },
                        removeEventListener: (type, fn) => {
                            if (type !== "abort") return;
                            const idx = listeners.indexOf(fn);
                            if (idx >= 0) listeners.splice(idx, 1);
                        }
                    };
                    return Object.freeze({
                        signal: signal,
                        abort: (reason = undefined) => {
                            if (signal.aborted) return;
                            signal.aborted = true;
                            signal.reason = reason;
                            for (const reqId of Array.from(requestIds)) {
                                invoke("http.abort", { requestId: reqId }).catch(() => {});
                            }
                            requestIds.clear();
                            for (const fn of listeners.slice()) {
                                try { fn(reason); } catch (_e) {}
                            }
                        }
                    });
                },
                request: (options) => {
                    if (!options || typeof options !== "object" || typeof options.url !== "string" || options.url.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "http.request requires options with a non-empty url."));
                    }
                    const signal = options.signal;
                    if (signal && signal.aborted) {
                        return Promise.reject(createBridgeError("CANCELLED", "HTTP request aborted"));
                    }
                    const payload = { url: options.url };
                    let trackedReqId = null;
                    if (signal && signal._requestIds instanceof Set) {
                        trackedReqId = "httpreq-" + (nextHttpReqSeq++);
                        payload.requestId = trackedReqId;
                        signal._requestIds.add(trackedReqId);
                    }
                    const reqResponseType = options.responseType !== undefined
                        ? String(options.responseType).trim().toLowerCase()
                        : "text";
                    if (options.method !== undefined) payload.method = String(options.method);
                    if (options.timeoutMs !== undefined) payload.timeoutMs = options.timeoutMs;
                    if (options.followRedirects !== undefined) payload.followRedirects = !!options.followRedirects;
                    if (options.responseType !== undefined) payload.responseType = reqResponseType;
                    const headers = (options.headers && typeof options.headers === "object")
                        ? Object.assign({}, options.headers)
                        : {};
                    if (Array.isArray(options.multipart)) {
                        payload.multipart = options.multipart;
                    } else if (options.bodyBase64 !== undefined) {
                        payload.bodyBase64 = String(options.bodyBase64);
                    } else if (options.body !== undefined && options.body !== null) {
                        if (typeof options.body === "string") {
                            payload.body = options.body;
                        } else if (typeof options.body === "object") {
                            payload.body = JSON.stringify(options.body);
                            const hasCt = Object.keys(headers).some((k) => k.toLowerCase() === "content-type");
                            if (!hasCt) {
                                headers["Content-Type"] = "application/json; charset=utf-8";
                            }
                        } else {
                            payload.body = String(options.body);
                        }
                    }
                    payload.headers = headers;
                    return invoke("http.request", payload)
                        .then((res) => wrapHttpResponse(res, reqResponseType))
                        .finally(() => {
                            if (trackedReqId && signal && signal._requestIds instanceof Set) {
                                signal._requestIds.delete(trackedReqId);
                            }
                        });
                },
                fetch: (url, options = {}) => {
                    if (typeof url !== "string" || url.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "http.fetch requires a non-empty url string."));
                    }
                    return httpApi.request(Object.assign({}, options || {}, { url: url }));
                },
                get: (url, options = {}) => httpApi.fetch(url, Object.assign({}, options || {}, { method: "GET" })),
                post: (url, body = undefined, options = {}) => httpApi.fetch(url, Object.assign({}, options || {}, { method: "POST", body: body })),
                put: (url, body = undefined, options = {}) => httpApi.fetch(url, Object.assign({}, options || {}, { method: "PUT", body: body })),
                delete: (url, options = {}) => httpApi.fetch(url, Object.assign({}, options || {}, { method: "DELETE" }))
            });

            function requirePathArg(path, label = "path") {
                if (typeof path !== "string" || path.length === 0) {
                    throw createBridgeError("INVALID_ARGS", label + " must be a non-empty string.");
                }
            }

            const fsApi = Object.freeze({
                readText: (path) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.readText", { path: path }).then((res) => res ? res.content : "");
                },
                writeText: (path, content) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.writeText", { path: path, content: String(content === undefined ? "" : content) }).then(() => undefined);
                },
                appendText: (path, content) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.appendText", { path: path, content: String(content === undefined ? "" : content) }).then(() => undefined);
                },
                readBase64: (path) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.readBase64", { path: path }).then((res) => res ? res.base64 : "");
                },
                writeBase64: (path, base64) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    if (typeof base64 !== "string") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "base64 must be a string."));
                    }
                    return invoke("fs.writeBase64", { path: path, base64: base64 }).then(() => undefined);
                },
                exists: (path = "") => {
                    if (typeof path !== "string") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "path must be a string."));
                    }
                    return invoke("fs.exists", { path: path }).then((res) => !!(res && res.exists));
                },
                stat: (path = "") => {
                    if (typeof path !== "string") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "path must be a string."));
                    }
                    return invoke("fs.stat", { path: path });
                },
                list: (path = "") => invoke("fs.list", { path: typeof path === "string" ? path : "" }).then((res) => (res && Array.isArray(res.entries)) ? res.entries : []),
                mkdir: (path) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.mkdir", { path: path }).then(() => undefined);
                },
                remove: (path, recursive = false) => {
                    try { requirePathArg(path); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.remove", { path: path, recursive: !!recursive }).then((res) => !!(res && res.removed));
                },
                copy: (from, to) => {
                    try { requirePathArg(from, "from"); requirePathArg(to, "to"); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.copy", { from: from, to: to }).then(() => undefined);
                },
                move: (from, to) => {
                    try { requirePathArg(from, "from"); requirePathArg(to, "to"); } catch (e) { return Promise.reject(e); }
                    return invoke("fs.move", { from: from, to: to }).then(() => undefined);
                }
            });

            const clipboardApi = Object.freeze({
                getText: () => invoke("clipboard.getText", {}).then((res) => (res && typeof res.text === "string") ? res.text : null),
                setText: (text, label = "DroidXScript") => {
                    if (text === undefined || text === null) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Clipboard text must not be null or undefined."));
                    }
                    return invoke("clipboard.setText", { text: String(text), label: String(label || "DroidXScript") }).then(() => undefined);
                }
            });

            const uiApi = Object.freeze({
                toast: (message, long = false) => {
                    if (message === undefined || message === null) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "Toast message must not be null or undefined."));
                    }
                    return invoke("ui.toast", { message: String(message), long: !!long }).then(() => undefined);
                },
                alert: (title, message = "") => invoke("ui.alert", {
                    title: title === undefined || title === null ? "Alert" : String(title),
                    message: message === undefined || message === null ? "" : String(message)
                }).then(() => undefined),
                confirm: (title, message = "") => invoke("ui.confirm", {
                    title: title === undefined || title === null ? "Confirm" : String(title),
                    message: message === undefined || message === null ? "" : String(message)
                }).then((res) => !!(res && res.confirmed)),
                prompt: (title, message = "", defaultValue = "") => invoke("ui.prompt", {
                    title: title === undefined || title === null ? "Input" : String(title),
                    message: message === undefined || message === null ? "" : String(message),
                    defaultValue: defaultValue === undefined || defaultValue === null ? "" : String(defaultValue)
                }).then((res) => (res && typeof res.value === "string") ? res.value : null)
            });

            const cryptoApi = Object.freeze({
                sha256: (input, encoding = "utf8") => invoke("crypto.sha256", {
                    input: String(input === undefined ? "" : input),
                    encoding: String(encoding || "utf8")
                }).then((res) => res ? res.hex : ""),
                hmacSha256: (key, input, encoding = "utf8") => invoke("crypto.hmacSha256", {
                    key: String(key === undefined ? "" : key),
                    input: String(input === undefined ? "" : input),
                    encoding: String(encoding || "utf8")
                }).then((res) => res ? res.hex : ""),
                randomUUID: () => invoke("crypto.randomUUID", {}).then((res) => res ? res.uuid : ""),
                randomBytes: (length) => invoke("crypto.randomBytes", { length: length }).then((res) => res ? res.base64 : ""),
                base64Encode: (input) => invoke("crypto.base64Encode", { input: String(input === undefined ? "" : input) }).then((res) => res ? res.base64 : ""),
                base64Decode: (base64) => invoke("crypto.base64Decode", { base64: String(base64 === undefined ? "" : base64) }).then((res) => res ? res.text : "")
            });

            const notificationsApi = Object.freeze({
                show: (titleOrOptions, maybeBody = "") => {
                    let payload;
                    if (titleOrOptions && typeof titleOrOptions === "object") {
                        payload = {
                            id: titleOrOptions.id !== undefined ? String(titleOrOptions.id) : null,
                            title: titleOrOptions.title !== undefined ? String(titleOrOptions.title) : "DroidXScript",
                            body: titleOrOptions.body !== undefined ? String(titleOrOptions.body) : "",
                            priority: titleOrOptions.priority !== undefined ? String(titleOrOptions.priority) : "default",
                            ongoing: !!titleOrOptions.ongoing,
                            silent: titleOrOptions.silent === true
                        };
                    } else {
                        payload = {
                            title: titleOrOptions !== undefined && titleOrOptions !== null ? String(titleOrOptions) : "DroidXScript",
                            body: maybeBody !== undefined && maybeBody !== null ? String(maybeBody) : ""
                        };
                    }
                    return invoke("notifications.show", payload);
                },
                cancel: (id) => {
                    if (typeof id !== "string" || id.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "notifications.cancel requires a non-empty string id."));
                    }
                    return invoke("notifications.cancel", { id: id }).then((res) => !!(res && res.cancelled));
                },
                cancelAll: () => invoke("notifications.cancelAll", {}).then((res) => res ? res.cancelledCount : 0),
                areEnabled: () => invoke("notifications.areEnabled", {}).then((res) => !!(res && res.enabled))
            });

            const lifecycleApi = Object.freeze({
                getState: () => invoke("lifecycle.getState", {}),
                isBackground: () => invoke("lifecycle.getState", {}).then((res) => !!(res && res.isBackground)),
                keepAlive: (enabled = true) => invoke("lifecycle.keepAlive", { enabled: !!enabled }),
                onStop: (handler) => {
                    if (typeof handler !== "function") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "lifecycle.onStop requires a callback function."));
                    }
                    lifecycleStopHandlers.push(handler);
                    return invoke("lifecycle.registerOnStop", {}).then(() => undefined);
                }
            });

            const schedulerApi = Object.freeze({
                scheduleOnce: (options = {}) => {
                    if (!options || typeof options !== "object") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "scheduler.scheduleOnce requires an options object."));
                    }
                    const payload = {
                        delaySeconds: options.delaySeconds !== undefined ? options.delaySeconds : 0,
                        requiresNetwork: !!options.requiresNetwork,
                        requiresCharging: !!options.requiresCharging
                    };
                    if (options.jobId !== undefined && options.jobId !== null) payload.jobId = String(options.jobId);
                    if (options.projectId !== undefined && options.projectId !== null) payload.projectId = String(options.projectId);
                    return invoke("scheduler.scheduleOnce", payload);
                },
                schedulePeriodic: (options = {}) => {
                    if (!options || typeof options !== "object") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "scheduler.schedulePeriodic requires an options object."));
                    }
                    const payload = {
                        intervalMinutes: options.intervalMinutes,
                        requiresNetwork: !!options.requiresNetwork,
                        requiresCharging: !!options.requiresCharging
                    };
                    if (options.jobId !== undefined && options.jobId !== null) payload.jobId = String(options.jobId);
                    if (options.projectId !== undefined && options.projectId !== null) payload.projectId = String(options.projectId);
                    return invoke("scheduler.schedulePeriodic", payload);
                },
                list: (projectId = undefined) => {
                    const payload = projectId !== undefined && projectId !== null ? { projectId: String(projectId) } : {};
                    return invoke("scheduler.list", payload).then((res) => (res && Array.isArray(res.jobs)) ? res.jobs : []);
                },
                cancel: (jobId, projectId = undefined) => {
                    if (typeof jobId !== "string" || jobId.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "scheduler.cancel requires a non-empty jobId."));
                    }
                    const payload = { jobId: jobId };
                    if (projectId !== undefined && projectId !== null) payload.projectId = String(projectId);
                    return invoke("scheduler.cancel", payload).then((res) => !!(res && res.cancelled));
                },
                cancelAll: (projectId = undefined) => {
                    const payload = projectId !== undefined && projectId !== null ? { projectId: String(projectId) } : {};
                    return invoke("scheduler.cancelAll", payload).then((res) => res ? res.cancelledCount : 0);
                }
            });

            const envApi = Object.freeze({
                get: (key, defaultValue = null) => {
                    if (typeof key !== "string" || key.trim().length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "env.get requires a non-empty key string."));
                    }
                    return invoke("env.get", { key: key.trim() }).then((res) => (res && res.found === true) ? res.value : defaultValue);
                },
                has: (key) => {
                    if (typeof key !== "string" || key.trim().length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "env.has requires a non-empty key string."));
                    }
                    return invoke("env.has", { key: key.trim() }).then((res) => !!(res && res.exists));
                },
                keys: () => invoke("env.keys", {}).then((res) => (res && Array.isArray(res.keys)) ? res.keys : []),
                all: () => invoke("env.all", {}).then((res) => (res && res.values) ? res.values : {})
            });

            function createServerResponse(requestId) {
                let sent = false;
                let statusCode = 200;
                let statusText = "";
                const headers = {};
                function sendPayload(bodyFields) {
                    if (sent) return Promise.resolve({ delivered: false });
                    sent = true;
                    const payload = Object.assign({
                        requestId: requestId,
                        status: statusCode,
                        statusText: statusText,
                        headers: Object.assign({}, headers)
                    }, bodyFields);
                    return invoke("server.respond", payload);
                }
                const res = {
                    get sent() { return sent; },
                    status: (code, text = "") => {
                        statusCode = Number(code) || 200;
                        statusText = text ? String(text) : "";
                        return res;
                    },
                    header: (name, value) => {
                        if (typeof name === "string" && name.trim().length > 0 && value !== undefined && value !== null) {
                            headers[name.trim()] = String(value);
                        }
                        return res;
                    },
                    set: (name, value) => res.header(name, value),
                    text: (str) => {
                        if (!Object.keys(headers).some((k) => k.toLowerCase() === "content-type")) {
                            headers["Content-Type"] = "text/plain; charset=utf-8";
                        }
                        return sendPayload({ body: str === undefined || str === null ? "" : String(str) });
                    },
                    html: (str) => {
                        if (!Object.keys(headers).some((k) => k.toLowerCase() === "content-type")) {
                            headers["Content-Type"] = "text/html; charset=utf-8";
                        }
                        return sendPayload({ body: str === undefined || str === null ? "" : String(str) });
                    },
                    json: (data) => {
                        headers["Content-Type"] = "application/json; charset=utf-8";
                        return sendPayload({ body: JSON.stringify(data === undefined ? null : data) });
                    },
                    binary: (base64, contentType = "application/octet-stream") => {
                        if (!Object.keys(headers).some((k) => k.toLowerCase() === "content-type")) {
                            headers["Content-Type"] = String(contentType || "application/octet-stream");
                        }
                        return sendPayload({ bodyBase64: String(base64 || "") });
                    },
                    redirect: (location, code = 302) => {
                        statusCode = Number(code) || 302;
                        headers["Location"] = String(location || "/");
                        return sendPayload({ body: "" });
                    },
                    send: (body) => {
                        if (body === undefined || body === null) {
                            return sendPayload({ body: "" });
                        }
                        if (typeof body === "object") {
                            return res.json(body);
                        }
                        return res.text(String(body));
                    }
                };
                return res;
            }

            function dispatchServerRequest(handler, rawReq) {
                const req = Object.assign({}, rawReq, {
                    params: {},
                    json: () => JSON.parse(rawReq.body && rawReq.body.length > 0 ? rawReq.body : "null")
                });
                const res = createServerResponse(rawReq.requestId);
                try {
                    const out = handler(req, res);
                    if (out && typeof out.then === "function") {
                        out.then(() => {
                            if (!res.sent) {
                                res.status(204).send("");
                            }
                        }, (err) => {
                            emitConsole("error", ["Server handler error:", err]);
                            if (!res.sent) {
                                res.status(500).text("Internal Server Error: " + (err && err.message ? err.message : String(err))).catch(() => {});
                            }
                        });
                    }
                } catch (err) {
                    emitConsole("error", ["Server handler error:", err]);
                    if (!res.sent) {
                        res.status(500).text("Internal Server Error: " + (err && err.message ? err.message : String(err))).catch(() => {});
                    }
                }
            }

            function matchRoutePattern(pattern, path) {
                if (pattern === "*" || pattern === "/*") return { "*": path };
                const patSegs = pattern.split("/").filter((s) => s.length > 0);
                const pathSegs = path.split("/").filter((s) => s.length > 0);
                const params = {};
                for (let i = 0; i < patSegs.length; i++) {
                    const p = patSegs[i];
                    if (p === "*") {
                        params["*"] = pathSegs.slice(i).join("/");
                        return params;
                    }
                    if (i >= pathSegs.length) return null;
                    if (p.startsWith(":")) {
                        params[p.slice(1)] = pathSegs[i];
                    } else if (p !== pathSegs[i]) {
                        return null;
                    }
                }
                return patSegs.length === pathSegs.length ? params : null;
            }

            function createServerApp() {
                const middlewares = [];
                const routes = [];
                let activeServerId = null;

                const dispatchApp = async (req, res) => {
                    for (let i = 0; i < middlewares.length; i++) {
                        const mw = middlewares[i];
                        if (!mw.prefix || req.path === mw.prefix || req.path.startsWith(mw.prefix + "/")) {
                            let nextCalled = false;
                            await Promise.resolve(mw.fn(req, res, () => { nextCalled = true; }));
                            if (res.sent || !nextCalled) return;
                        }
                    }
                    for (let i = 0; i < routes.length; i++) {
                        const r = routes[i];
                        if (r.method !== "ALL" && r.method !== req.method) continue;
                        const params = matchRoutePattern(r.pattern, req.path);
                        if (params !== null) {
                            req.params = params;
                            await Promise.resolve(r.fn(req, res));
                            return;
                        }
                    }
                    if (!res.sent) {
                        await res.status(404).json({ error: "Not Found", path: req.path });
                    }
                };

                const app = {
                    use: (prefixOrFn, maybeFn = undefined) => {
                        if (typeof prefixOrFn === "function") {
                            middlewares.push({ prefix: "", fn: prefixOrFn });
                        } else if (typeof prefixOrFn === "string" && typeof maybeFn === "function") {
                            middlewares.push({ prefix: prefixOrFn.replace(/\/+$/, ""), fn: maybeFn });
                        } else {
                            throw createBridgeError("INVALID_ARGS", "app.use requires a handler function.");
                        }
                        return app;
                    },
                    route: (method, pattern, fn) => {
                        if (typeof pattern !== "string" || typeof fn !== "function") {
                            throw createBridgeError("INVALID_ARGS", "Route requires pattern string and handler function.");
                        }
                        routes.push({ method: String(method || "ALL").toUpperCase(), pattern: pattern, fn: fn });
                        return app;
                    },
                    get: (pattern, fn) => app.route("GET", pattern, fn),
                    post: (pattern, fn) => app.route("POST", pattern, fn),
                    put: (pattern, fn) => app.route("PUT", pattern, fn),
                    patch: (pattern, fn) => app.route("PATCH", pattern, fn),
                    delete: (pattern, fn) => app.route("DELETE", pattern, fn),
                    all: (pattern, fn) => app.route("ALL", pattern, fn),
                    listen: async (portOrOptions = 0) => {
                        const opts = (typeof portOrOptions === "number")
                            ? { port: portOrOptions }
                            : (portOrOptions && typeof portOrOptions === "object" ? portOrOptions : {});
                        const started = await serverApi.start(opts, dispatchApp);
                        activeServerId = started.serverId;
                        return started;
                    },
                    close: () => {
                        if (!activeServerId) return Promise.resolve(false);
                        const id = activeServerId;
                        activeServerId = null;
                        return serverApi.stop(id);
                    }
                };
                return app;
            }

            const serverApi = Object.freeze({
                create: () => createServerApp(),
                start: (optionsOrHandler, maybeHandler = undefined) => {
                    let options = {};
                    let handler = null;
                    if (typeof optionsOrHandler === "function") {
                        handler = optionsOrHandler;
                    } else {
                        options = optionsOrHandler && typeof optionsOrHandler === "object" ? optionsOrHandler : {};
                        handler = maybeHandler;
                    }
                    if (typeof handler !== "function") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "server.start requires a request handler function."));
                    }
                    const payload = {};
                    if (options.host !== undefined) payload.host = String(options.host);
                    if (options.port !== undefined) payload.port = options.port;
                    pendingServerStarts++;
                    return invoke("server.start", payload).then((info) => {
                        serverHandlers.set(info.serverId, handler);
                        pendingServerStarts = Math.max(0, pendingServerStarts - 1);
                        for (let i = earlyServerRequests.length - 1; i >= 0; i--) {
                            const queued = earlyServerRequests[i];
                            if (queued.serverId === info.serverId) {
                                earlyServerRequests.splice(i, 1);
                                dispatchServerRequest(handler, queued);
                            } else if (pendingServerStarts === 0 && !serverHandlers.has(queued.serverId)) {
                                earlyServerRequests.splice(i, 1);
                                invoke("server.respond", {
                                    requestId: queued.requestId,
                                    status: 404,
                                    body: "No handler registered"
                                }).catch(() => {});
                            }
                        }
                        return Object.assign({}, info, {
                            close: () => serverApi.stop(info.serverId)
                        });
                    }, (err) => {
                        pendingServerStarts = Math.max(0, pendingServerStarts - 1);
                        if (pendingServerStarts === 0 && earlyServerRequests.length > 0) {
                            while (earlyServerRequests.length > 0) {
                                const queued = earlyServerRequests.shift();
                                if (!serverHandlers.has(queued.serverId)) {
                                    invoke("server.respond", {
                                        requestId: queued.requestId,
                                        status: 404,
                                        body: "No handler registered"
                                    }).catch(() => {});
                                }
                            }
                        }
                        throw err;
                    });
                },
                stop: (serverId) => {
                    if (typeof serverId !== "string" || serverId.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "server.stop requires a non-empty serverId."));
                    }
                    serverHandlers.delete(serverId);
                    return invoke("server.stop", { serverId: serverId }).then((res) => !!(res && res.stopped));
                },
                list: () => invoke("server.list", {}).then((res) => (res && Array.isArray(res.servers)) ? res.servers : []),
                stopAll: () => {
                    serverHandlers.clear();
                    return invoke("server.stopAll", {}).then((res) => res ? res.stoppedCount : 0);
                }
            });

            const eventsApi = Object.freeze({
                emit: (topic, payload = null) => {
                    if (typeof topic !== "string" || topic.trim().length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "events.emit requires a non-empty topic string."));
                    }
                    return invoke("events.emit", { topic: topic.trim(), payload: payload === undefined ? null : payload });
                },
                on: (topic, handler) => {
                    if (typeof topic !== "string" || topic.trim().length === 0 || typeof handler !== "function") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "events.on requires a topic string and handler function."));
                    }
                    const cleanTopic = topic.trim();
                    return invoke("events.subscribe", { topic: cleanTopic }).then((res) => {
                        const subId = res.subId;
                        eventListeners.set(subId, { topic: cleanTopic, once: false, fn: handler });
                        return subId;
                    });
                },
                once: (topic, handler) => {
                    if (typeof topic !== "string" || topic.trim().length === 0 || typeof handler !== "function") {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "events.once requires a topic string and handler function."));
                    }
                    const cleanTopic = topic.trim();
                    return invoke("events.subscribe", { topic: cleanTopic }).then((res) => {
                        const subId = res.subId;
                        eventListeners.set(subId, { topic: cleanTopic, once: true, fn: handler });
                        return subId;
                    });
                },
                off: (subId) => {
                    if (typeof subId !== "string" || subId.length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "events.off requires a non-empty subscription ID."));
                    }
                    eventListeners.delete(subId);
                    return invoke("events.unsubscribe", { subId: subId }).then((res) => !!(res && res.unsubscribed));
                },
                recent: (topic = undefined, limit = undefined) => {
                    const payload = {};
                    if (topic !== undefined && topic !== null) payload.topic = String(topic);
                    if (limit !== undefined && limit !== null) payload.limit = limit;
                    return invoke("events.recent", payload).then((res) => (res && Array.isArray(res.events)) ? res.events : []);
                }
            });

            const intentsApi = Object.freeze({
                getLastIntent: (consume = false) => invoke("intents.getLastIntent", { consume: !!consume })
                    .then((res) => (res && res.hasIntent) ? res.intent : null),
                openUrl: (url) => {
                    if (typeof url !== "string" || url.trim().length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "intents.openUrl requires a non-empty url."));
                    }
                    return invoke("intents.openUrl", { url: url.trim() }).then(() => true);
                },
                shareText: (text, title = undefined) => {
                    if (text === undefined || text === null) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "intents.shareText requires text."));
                    }
                    const payload = { text: String(text) };
                    if (title !== undefined && title !== null) payload.title = String(title);
                    return invoke("intents.shareText", payload).then(() => true);
                },
                launchApp: (packageName) => {
                    if (typeof packageName !== "string" || packageName.trim().length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "intents.launchApp requires a packageName."));
                    }
                    return invoke("intents.launchApp", { packageName: packageName.trim() }).then((res) => !!(res && res.launched));
                },
                sendBroadcast: (action, extras = {}, packageName = undefined) => {
                    if (typeof action !== "string" || action.trim().length === 0) {
                        return Promise.reject(createBridgeError("INVALID_ARGS", "intents.sendBroadcast requires an action string."));
                    }
                    const payload = { action: action.trim() };
                    if (extras && typeof extras === "object") payload.extras = extras;
                    if (packageName !== undefined && packageName !== null) payload.packageName = String(packageName);
                    return invoke("intents.sendBroadcast", payload).then(() => true);
                }
            });
    """.trimIndent()

    fun buildUnsupportedStdlibEntries(): String = """
                storage: Object.freeze({
                    get: unsupportedBridgeError,
                    set: unsupportedBridgeError,
                    remove: unsupportedBridgeError,
                    clear: unsupportedBridgeError,
                    keys: unsupportedBridgeError
                }),
                permissions: Object.freeze({
                    check: unsupportedBridgeError,
                    checkMultiple: unsupportedBridgeError,
                    request: unsupportedBridgeError,
                    requestMultiple: unsupportedBridgeError
                }),
                time: Object.freeze({
                    sleep: unsupportedBridgeError,
                    now: unsupportedBridgeError,
                    setTimeout: unsupportedBridgeError,
                    clearTimeout: () => {},
                    setInterval: unsupportedBridgeError,
                    clearInterval: () => {}
                }),
                http: Object.freeze({
                    createAbortController: unsupportedBridgeError,
                    request: unsupportedBridgeError,
                    fetch: unsupportedBridgeError,
                    get: unsupportedBridgeError,
                    post: unsupportedBridgeError,
                    put: unsupportedBridgeError,
                    delete: unsupportedBridgeError
                }),
                fs: Object.freeze({
                    readText: unsupportedBridgeError,
                    writeText: unsupportedBridgeError,
                    appendText: unsupportedBridgeError,
                    readBase64: unsupportedBridgeError,
                    writeBase64: unsupportedBridgeError,
                    exists: unsupportedBridgeError,
                    stat: unsupportedBridgeError,
                    list: unsupportedBridgeError,
                    mkdir: unsupportedBridgeError,
                    remove: unsupportedBridgeError,
                    copy: unsupportedBridgeError,
                    move: unsupportedBridgeError
                }),
                clipboard: Object.freeze({
                    getText: unsupportedBridgeError,
                    setText: unsupportedBridgeError
                }),
                ui: Object.freeze({
                    toast: unsupportedBridgeError,
                    alert: unsupportedBridgeError,
                    confirm: unsupportedBridgeError,
                    prompt: unsupportedBridgeError
                }),
                crypto: Object.freeze({
                    sha256: unsupportedBridgeError,
                    hmacSha256: unsupportedBridgeError,
                    randomUUID: unsupportedBridgeError,
                    randomBytes: unsupportedBridgeError,
                    base64Encode: unsupportedBridgeError,
                    base64Decode: unsupportedBridgeError
                }),
                notifications: Object.freeze({
                    show: unsupportedBridgeError,
                    cancel: unsupportedBridgeError,
                    cancelAll: unsupportedBridgeError,
                    areEnabled: unsupportedBridgeError
                }),
                lifecycle: Object.freeze({
                    getState: unsupportedBridgeError,
                    isBackground: unsupportedBridgeError,
                    keepAlive: unsupportedBridgeError,
                    onStop: unsupportedBridgeError
                }),
                scheduler: Object.freeze({
                    scheduleOnce: unsupportedBridgeError,
                    schedulePeriodic: unsupportedBridgeError,
                    list: unsupportedBridgeError,
                    cancel: unsupportedBridgeError,
                    cancelAll: unsupportedBridgeError
                }),
                env: Object.freeze({
                    get: unsupportedBridgeError,
                    has: unsupportedBridgeError,
                    keys: unsupportedBridgeError,
                    all: unsupportedBridgeError
                }),
                server: Object.freeze({
                    create: unsupportedBridgeError,
                    start: unsupportedBridgeError,
                    stop: unsupportedBridgeError,
                    list: unsupportedBridgeError,
                    stopAll: unsupportedBridgeError
                }),
                events: Object.freeze({
                    emit: unsupportedBridgeError,
                    on: unsupportedBridgeError,
                    once: unsupportedBridgeError,
                    off: unsupportedBridgeError,
                    recent: unsupportedBridgeError
                }),
                intents: Object.freeze({
                    getLastIntent: unsupportedBridgeError,
                    openUrl: unsupportedBridgeError,
                    shareText: unsupportedBridgeError,
                    launchApp: unsupportedBridgeError,
                    sendBroadcast: unsupportedBridgeError
                })
    """.trimIndent()
}
