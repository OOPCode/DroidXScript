package uz.droidxscript.runtime

/**
 * Generates CommonJS-compatible cross-script `require(...)`, async `droidx.require(...)`,
 * and `droidx.modules` cache/introspection helpers for [JsBootstrap].
 */
internal object JsBootstrapModules {

    fun buildModulesSupportSection(): String = """
    const MAX_MODULE_DEPTH = 64;
    const moduleRegistry = new Map();
    const moduleCache = Object.create(null);
    let moduleLoadDepth = 0;

    function makeModuleError(code, message) {
        const err = new Error("[" + code + "] " + message);
        err.code = code;
        return err;
    }

    function normalizeModuleCandidates(specifier, parentFilename) {
        if (typeof specifier !== "string") {
            throw makeModuleError("INVALID_ARGS", "Module specifier must be a string.");
        }
        const trimmed = specifier.trim();
        if (!trimmed) {
            throw makeModuleError("INVALID_ARGS", "Module specifier must not be empty.");
        }
        if (trimmed.indexOf("\u0000") !== -1 || trimmed.indexOf("\\") !== -1 || trimmed.startsWith("/")) {
            throw makeModuleError("ACCESS_DENIED", "Invalid module specifier: " + specifier);
        }
        const isRelative = trimmed.startsWith("./");
        const parts = trimmed.split("/");
        const cleanParts = [];
        for (let i = 0; i < parts.length; i++) {
            const p = parts[i];
            if (!p || p === ".") continue;
            if (p === "..") {
                throw makeModuleError("ACCESS_DENIED", "Parent traversal ('..') is not permitted: " + specifier);
            }
            cleanParts.push(p);
        }
        if (cleanParts.length === 0) {
            throw makeModuleError("INVALID_ARGS", "Invalid module specifier: " + specifier);
        }
        const cleanPath = cleanParts.join("/");
        const bases = [];
        if (isRelative && typeof parentFilename === "string" && parentFilename.indexOf("/") !== -1) {
            const parentDir = parentFilename.slice(0, parentFilename.lastIndexOf("/"));
            if (parentDir) {
                bases.push(parentDir + "/" + cleanPath);
            }
        }
        bases.push(cleanPath);

        const candidates = [];
        const seen = new Set();
        for (let i = 0; i < bases.length; i++) {
            const base = bases[i];
            if (!seen.has(base)) {
                seen.add(base);
                candidates.push(base);
            }
            if (!base.toLowerCase().endsWith(".js")) {
                const withExt = base + ".js";
                if (!seen.has(withExt)) {
                    seen.add(withExt);
                    candidates.push(withExt);
                }
            }
        }
        return candidates;
    }

    function lookupRegisteredModule(specifier, parentFilename) {
        const candidates = normalizeModuleCandidates(specifier, parentFilename);
        for (let i = 0; i < candidates.length; i++) {
            const found = moduleRegistry.get(candidates[i].toLowerCase());
            if (found) {
                return found;
            }
        }
        return null;
    }

    function syncModules(entries) {
        const incoming = Array.isArray(entries) ? entries : [];
        const nextScripts = new Map();
        for (let i = 0; i < incoming.length; i++) {
            const item = incoming[i];
            if (item && typeof item.name === "string" && typeof item.source === "string") {
                nextScripts.set(item.name.toLowerCase(), {
                    name: item.name,
                    source: item.source,
                    origin: "script"
                });
            }
        }

        let anyScriptChanged = false;
        for (const [key, prev] of Array.from(moduleRegistry.entries())) {
            if (prev.origin === "script") {
                const updated = nextScripts.get(key);
                if (!updated || updated.source !== prev.source) {
                    anyScriptChanged = true;
                }
                moduleRegistry.delete(key);
            }
        }
        if (anyScriptChanged) {
            for (const k of Object.keys(moduleCache)) {
                delete moduleCache[k];
            }
        }

        for (const [key, entry] of nextScripts.entries()) {
            moduleRegistry.set(key, entry);
        }
    }

    function evaluateModuleEntry(entry) {
        const cached = moduleCache[entry.name];
        if (cached) {
            return cached.exports;
        }
        if (moduleLoadDepth >= MAX_MODULE_DEPTH) {
            throw makeModuleError(
                "RESOURCE_LIMIT_EXCEEDED",
                "Maximum module require depth (" + MAX_MODULE_DEPTH + ") exceeded while loading '" + entry.name + "'."
            );
        }

        const mod = {
            id: entry.name,
            filename: entry.name,
            exports: {},
            loaded: false
        };
        moduleCache[entry.name] = mod;
        const childRequire = createRequireFn(entry.name);
        moduleLoadDepth++;
        try {
            const compiled = new Function(
                "exports",
                "require",
                "module",
                "__filename",
                "\"use strict\";\n" + entry.source
            );
            compiled(mod.exports, childRequire, mod, entry.name);
            mod.loaded = true;
            return mod.exports;
        } catch (err) {
            delete moduleCache[entry.name];
            throw err;
        } finally {
            moduleLoadDepth--;
        }
    }

    function createRequireFn(parentFilename) {
        const requireFn = (specifier) => {
            const entry = lookupRegisteredModule(specifier, parentFilename);
            if (!entry) {
                throw makeModuleError(
                    "IO_ERROR",
                    "Module not found in workspace scripts: " + specifier + ". For droidx.fs files created at runtime, use await droidx.require(...)."
                );
            }
            return evaluateModuleEntry(entry);
        };
        requireFn.resolve = (specifier) => {
            const entry = lookupRegisteredModule(specifier, parentFilename);
            if (!entry) {
                throw makeModuleError("IO_ERROR", "Cannot resolve module: " + specifier);
            }
            return entry.name;
        };
        requireFn.cache = moduleCache;
        return requireFn;
    }

    const rootRequire = createRequireFn("");
    Object.defineProperty(globalThis, "require", {
        value: rootRequire,
        writable: true,
        enumerable: true,
        configurable: true
    });
    """.trimIndent()

    fun buildModulesBridgeSection(): String = """
            async function asyncRequireModule(specifier) {
                let candidates;
                try {
                    candidates = normalizeModuleCandidates(specifier, "");
                } catch (err) {
                    return Promise.reject(err);
                }
                const loaded = await invoke("modules.load", { specifier: candidates[0] });
                const key = String(loaded.name).toLowerCase();
                const prev = moduleRegistry.get(key);
                if (prev && prev.source !== loaded.source) {
                    delete moduleCache[prev.name];
                }
                const entry = {
                    name: loaded.name,
                    source: loaded.source,
                    origin: loaded.origin || "workspace"
                };
                moduleRegistry.set(key, entry);
                return evaluateModuleEntry(entry);
            }

            const modulesApi = Object.freeze({
                list: () => invoke("modules.list", {}).then((res) => (res && Array.isArray(res.scripts)) ? res.scripts : []),
                resolve: (specifier) => rootRequire.resolve(specifier),
                clearCache: (specifier) => {
                    if (specifier === undefined || specifier === null) {
                        for (const k of Object.keys(moduleCache)) {
                            delete moduleCache[k];
                        }
                        return true;
                    }
                    const entry = lookupRegisteredModule(specifier, "");
                    if (entry && moduleCache[entry.name]) {
                        delete moduleCache[entry.name];
                        return true;
                    }
                    const candidates = normalizeModuleCandidates(specifier, "");
                    for (let i = 0; i < candidates.length; i++) {
                        if (moduleCache[candidates[i]]) {
                            delete moduleCache[candidates[i]];
                            return true;
                        }
                    }
                    return false;
                }
            });
    """.trimIndent()

    fun buildUnsupportedModulesEntries(): String = """
                require: unsupportedBridgeError,
                modules: Object.freeze({
                    list: unsupportedBridgeError,
                    resolve: (specifier) => rootRequire.resolve(specifier),
                    clearCache: () => false
                })
    """.trimIndent()
}
