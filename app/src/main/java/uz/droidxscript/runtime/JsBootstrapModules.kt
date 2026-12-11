package uz.droidxscript.runtime

/**
 * Generates CommonJS-compatible cross-script `require(...)`, async `droidx.require(...)`,
 * and `droidx.modules` cache/introspection helpers for [JsBootstrap].
 */
internal object JsBootstrapModules {

    fun buildModulesSupportSection(bridgeEnabled: Boolean = true): String = """
    const MAX_MODULE_DEPTH = 64;
    const srcRegistry = new Map();
    const workspaceRegistry = new Map();
    const moduleCache = Object.create(null);
    let moduleLoadDepth = 0;
    let modulesEnabled = true;
    let currentRootFilename = "";

    function makeModuleError(code, message) {
        const err = new Error("[" + code + "] " + message);
        err.code = code;
        return err;
    }

    function parentDirOf(filename) {
        if (typeof filename !== "string" || !filename) return "";
        const idx = filename.lastIndexOf("/");
        return idx > 0 ? filename.slice(0, idx) : "";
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
        const isRelative = trimmed === "." || trimmed === ".." || trimmed.startsWith("./") || trimmed.startsWith("../");
        const stack = [];
        if (isRelative) {
            const pDir = parentDirOf(parentFilename);
            if (pDir) {
                const pSegs = pDir.split("/");
                for (let i = 0; i < pSegs.length; i++) {
                    if (pSegs[i]) stack.push(pSegs[i]);
                }
            }
        }
        const parts = trimmed.split("/");
        for (let i = 0; i < parts.length; i++) {
            const p = parts[i];
            if (!p || p === ".") continue;
            if (p === "..") {
                if (stack.length === 0) {
                    throw makeModuleError("ACCESS_DENIED", "Path escapes workspace root: " + specifier);
                }
                stack.pop();
                continue;
            }
            stack.push(p);
        }
        if (stack.length === 0) {
            throw makeModuleError("INVALID_ARGS", "Invalid module specifier: " + specifier);
        }
        const cleanPath = stack.join("/");
        const candidates = [];
        const seen = new Set();
        function addCandidate(c) {
            if (!seen.has(c)) {
                seen.add(c);
                candidates.push(c);
            }
        }
        addCandidate(cleanPath);
        if (!/\.(?:js|cjs|mjs|json)$/i.test(cleanPath)) {
            addCandidate(cleanPath + ".js");
            addCandidate(cleanPath + ".cjs");
            addCandidate(cleanPath + ".mjs");
            addCandidate(cleanPath + ".json");
            addCandidate(cleanPath + "/index.js");
            addCandidate(cleanPath + "/index.cjs");
            addCandidate(cleanPath + "/index.mjs");
            addCandidate(cleanPath + "/index.json");
        }
        return candidates;
    }

    function lookupRegisteredModule(specifier, parentFilename, preferredOrigin = "script") {
        if (!modulesEnabled) {
            throw makeModuleError("ACCESS_DENIED", "Capability 'modules' is disabled by project policy.");
        }
        const candidates = normalizeModuleCandidates(specifier, parentFilename);
        const registries = preferredOrigin === "workspace"
            ? [workspaceRegistry, srcRegistry]
            : [srcRegistry, workspaceRegistry];
        for (let r = 0; r < registries.length; r++) {
            const reg = registries[r];
            for (let i = 0; i < candidates.length; i++) {
                const found = reg.get(candidates[i].toLowerCase());
                if (found) {
                    return found;
                }
            }
        }
        return null;
    }

    function clearCacheByOrigin(originPrefix) {
        for (const k of Object.keys(moduleCache)) {
            if (!originPrefix || k.startsWith(originPrefix)) {
                delete moduleCache[k];
            }
        }
    }

    function setModulesEnabled(enabled) {
        modulesEnabled = !!enabled;
        if (!modulesEnabled) {
            srcRegistry.clear();
            clearCacheByOrigin("script:");
        }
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

        let anyScriptChanged = nextScripts.size !== srcRegistry.size;
        if (!anyScriptChanged) {
            for (const [key, entry] of nextScripts.entries()) {
                const prev = srcRegistry.get(key);
                if (!prev || prev.source !== entry.source || prev.name !== entry.name) {
                    anyScriptChanged = true;
                    break;
                }
            }
        }
        srcRegistry.clear();
        for (const [key, entry] of nextScripts.entries()) {
            srcRegistry.set(key, entry);
        }
        if (anyScriptChanged) {
            clearCacheByOrigin("script:");
        }
    }

    function evaluateModuleEntry(entry) {
        const cacheKey = entry.origin + ":" + entry.name.toLowerCase();
        const cached = moduleCache[cacheKey];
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
        moduleCache[cacheKey] = mod;
        const childRequire = createRequireFn(entry.name, entry.origin);
        moduleLoadDepth++;
        try {
            if (entry.name.toLowerCase().endsWith(".json")) {
                mod.exports = JSON.parse(entry.source);
                mod.loaded = true;
                return mod.exports;
            }
            const compiled = new Function(
                "exports",
                "require",
                "module",
                "__filename",
                "__dirname",
                "\"use strict\";\n" + entry.source + "\n//# sourceURL=" + entry.name
            );
            compiled(mod.exports, childRequire, mod, entry.name, parentDirOf(entry.name));
            mod.loaded = true;
            return mod.exports;
        } catch (err) {
            delete moduleCache[cacheKey];
            throw err;
        } finally {
            moduleLoadDepth--;
        }
    }

    function createRequireFn(parentFilename, parentOrigin = "script") {
        const requireFn = (specifier) => {
            const entry = lookupRegisteredModule(specifier, parentFilename, parentOrigin);
            if (!entry) {
                throw makeModuleError(
                    "IO_ERROR",
                    "Module not found in workspace scripts: " + specifier + ". For droidx.fs files created at runtime, use await droidx.require(...)."
                );
            }
            return evaluateModuleEntry(entry);
        };
        requireFn.resolve = (specifier) => {
            const entry = lookupRegisteredModule(specifier, parentFilename, parentOrigin);
            if (!entry) {
                throw makeModuleError("IO_ERROR", "Cannot resolve module: " + specifier);
            }
            return entry.name;
        };
        requireFn.cache = moduleCache;
        ${if (bridgeEnabled) {
            "requireFn.async = (specifier) => asyncRequireModule(specifier, parentFilename, parentOrigin);"
        } else {
            "requireFn.async = () => Promise.reject(new Error(\"DroidX bridge is unavailable on this device.\"));"
        }}
        return requireFn;
    }

    function setCurrentFile(filename) {
        currentRootFilename = typeof filename === "string" ? filename : "";
        Object.defineProperty(globalThis, "__filename", {
            value: currentRootFilename,
            writable: true,
            enumerable: false,
            configurable: true
        });
        Object.defineProperty(globalThis, "__dirname", {
            value: parentDirOf(currentRootFilename),
            writable: true,
            enumerable: false,
            configurable: true
        });
        Object.defineProperty(globalThis, "require", {
            value: createRequireFn(currentRootFilename, "script"),
            writable: true,
            enumerable: true,
            configurable: true
        });
    }

    setCurrentFile("");
    """.trimIndent()

    fun buildModulesBridgeSection(): String = """
            async function asyncRequireModule(specifier, parentFilename = currentRootFilename, parentOrigin = "script") {
                if (!modulesEnabled) {
                    return Promise.reject(makeModuleError("ACCESS_DENIED", "Capability 'modules' is disabled by project policy."));
                }
                try {
                    normalizeModuleCandidates(specifier, parentFilename);
                } catch (err) {
                    return Promise.reject(err);
                }
                const loaded = await invoke("modules.load", {
                    specifier: specifier.trim(),
                    parentFilename: typeof parentFilename === "string" ? parentFilename : ""
                });
                const origin = loaded.origin === "workspace" ? "workspace" : "script";
                const registry = origin === "workspace" ? workspaceRegistry : srcRegistry;
                const key = String(loaded.name).toLowerCase();
                const prev = registry.get(key);
                if (prev && prev.source !== loaded.source) {
                    delete moduleCache[origin + ":" + prev.name.toLowerCase()];
                }
                const entry = {
                    name: loaded.name,
                    source: loaded.source,
                    origin: origin
                };
                registry.set(key, entry);
                return evaluateModuleEntry(entry);
            }

            const modulesApi = Object.freeze({
                list: () => invoke("modules.list", {}).then((res) => (res && Array.isArray(res.scripts)) ? res.scripts : []),
                resolve: (specifier) => globalThis.require.resolve(specifier),
                clearCache: (specifier) => {
                    if (specifier === undefined || specifier === null) {
                        clearCacheByOrigin("");
                        return true;
                    }
                    let cleared = false;
                    const candidates = normalizeModuleCandidates(specifier, currentRootFilename);
                    for (let i = 0; i < candidates.length; i++) {
                        const lower = candidates[i].toLowerCase();
                        for (const prefix of ["script:", "workspace:"]) {
                            if (moduleCache[prefix + lower]) {
                                delete moduleCache[prefix + lower];
                                cleared = true;
                            }
                        }
                    }
                    return cleared;
                }
            });
    """.trimIndent()

    fun buildUnsupportedModulesEntries(): String = """
                require: unsupportedBridgeError,
                modules: Object.freeze({
                    list: unsupportedBridgeError,
                    resolve: (specifier) => globalThis.require.resolve(specifier),
                    clearCache: () => false
                })
    """.trimIndent()
}
