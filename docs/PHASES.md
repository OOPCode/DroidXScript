# DroidXScript — Development Phases Specification (Phases 1–6 & Hardening)

This document tracks the implemented engineering milestones across all completed phases of DroidXScript. For the original Phase 1 foundation specification, see [PHASE1.md](PHASE1.md).

---

## Phase 1 — Core Runtime MVP
- **Runtime Core:** Process-scoped `JavaScriptSandbox`, persistent `JavaScriptIsolate` with native top-level `let`/`const` semantics, capability probing (`JS_FEATURE_*`), and graceful termination/crash handling.
- **Bridge Transport:** Bidirectional AndroidX `MessagePort` (`droidx_bridge`) with strict JSON-RPC envelope validation (`BridgeProtocol`), allowlist routing (`BridgeDispatcher`), and `console.*` forwarding.
- **Initial Host API:** `droidx.device.getInfo()`.

---

## Phase 2 — Script Workspace, Telemetry & Persistent Storage
- **Multi-script workspace:** Local script CRUD (`ScriptRepository`, `filesDir/scripts/index.json`), protected `main.js`, debounced editor autosave, and isolate reset on script switch.
- **Extensible Bridge Modules:** `BridgeModule`, `BridgeContext`, and `BridgeException` abstractions.
- **Device Telemetry (`droidx.device.*`):** `getInfo()`, `getBattery()`, `getNetwork()`, `getLocale()`.
- **Persistent Key-Value Storage (`droidx.storage.*`):** Per-script atomic JSON storage (`ScriptStorageStore`, `filesDir/storage/<id>.json`) with UTF-8 byte quotas and deletion tombstones.

---

## Reflection-based Android API Runtime (`droidx.android.*` & `droidx.permissions.*`)
- **Decoupled Reflection Engine (`uz.droidxscript.reflection`):** `ReflectionRuntime`, `AccessController`, `ClassResolver`, `MethodResolver`, `InvocationEngine`, `TypeConverter`, `ObjectManager`, `AsyncCallbackHandler`, `AndroidCallbackAdapters`.
- **Dual-Mode Policy:** `FULL_HOST_ACCESS` (default, public Android/JVM APIs within OS permissions with host-survival blocks) and `STRICT` (denylist + explicit allowlist).
- **Full Reflection Feature Set:** Constructors, static/instance methods, deterministic overload resolution + `varargs` + `droidx.android.typed(...)` hints, field reads & non-final field writes, handle-backed JVM arrays (`newArray`, `arrayLength`, `arrayGet`, `arraySet`, `arrayToBase64`), Host → JS dynamic interface proxies (`createCallback`), and abstract adapters (`createBroadcastReceiver`, `createNetworkCallback`, `createContentObserver`).
- **Runtime Permissions (`droidx.permissions.*`):** `PermissionCoordinator` + `ActivityProvider` (`check`, `checkMultiple`, `request`, `requestMultiple`).

---

## Phase 3 — Standard Library, Timers & Web Polyfills
- **Timers (`droidx.time.*` & globals):** `TimerManager`-backed `setTimeout`, `clearTimeout`, `setInterval`, `clearInterval`, `droidx.time.sleep(ms)`, `droidx.time.now()`.
- **HTTP Client (`droidx.http.*`):** `HttpURLConnection`-backed `request`, `fetch`, `get`, `post`, `put`, `delete` with `512 KiB` body caps, `response.json()` helper, and hardened redirect validation (blocking HTTPS → HTTP downgrade, non-HTTP schemes, remote → loopback redirects, and cross-origin credential leaks).
- **Sandboxed Filesystem (`droidx.fs.*`):** `WorkspaceFileStore` with canonical path containment (`readText`, `writeText`, `appendText`, `readBase64`, `writeBase64`, `exists`, `stat`, `list`, `mkdir`, `remove`, `copy`, `move`).
- **Clipboard, UI & Crypto:** `droidx.clipboard.*`, `droidx.ui.{toast, alert, confirm, prompt}` (Material 3 dialogs via `UiCoordinator`), and `droidx.crypto.{sha256, hmacSha256, randomUUID, randomBytes, base64Encode, base64Decode}`.
- **Web Utilities & Scoped Cleanup:** Pure-JS `atob`, `btoa`, `TextEncoder`, `TextDecoder`, `URLSearchParams`, and `droidx.android.using(async (scope) => ...)`.

---

## Phase 4 — Module System, SAF Import/Export & Top-Level `await`
- **CommonJS Modules:** Synchronous `require(...)`, `require.resolve`, `require.cache`, async `await droidx.require(...)`, and `droidx.modules.{list, resolve, clearCache}` (`ModuleBridgeModule`, `JsBootstrapModules`).
- **SAF Import/Export:** Android Storage Access Framework `.js` import/export without broad storage permissions.
- **Top-Level `await`:** Execution planner (`prepareExecution`) supporting top-level `await` while keeping sync `let`/`const` REPL persistence intact.
- **Live Reflection Mode Toggle:** Header badge toggling `FULL_HOST_ACCESS` ↔ `STRICT` + `droidx.android.getAccessMode()`.

---

## Phase 5 (Part 1 & Part 2) — Independent Projects, Multi-Isolate Core, REPL & Background Engine
- **Part 1 — Independent Projects & Multi-Isolate Runtime:**
  - Per-project directory layout (`filesDir/projects/<id>/`: `project.json`, `policy.json`, `src/`, `data/`, `logs/`), automatic legacy migration into protected `Default` project.
  - Shared `SandboxProvider` + per-project `IsolateSession` + `ProjectRuntimeManager` + dedicated **REPL** section with command history.
  - Per-project `ProjectPolicy` (per-capability toggles + customizable `STRICT` allowlist UI).
  - Arbitrary file import/export, `.droidx.zip` full-project archive export/import/sharing (`ProjectArchiveManager`), and `ModalNavigationDrawer` navigation (`Projects`, `REPL`, `Background & Jobs`, `Permissions`, `Settings`).
- **Part 2 — Resilient Background Execution, JobScheduler & Maximal Permissions:**
  - `BackgroundExecutionManager` running concurrent background isolates (`maxConcurrentBackgroundIsolates`, default `4`) inside `DroidXForegroundService` (`specialUse`, `START_STICKY`) with `ActiveBackgroundRegistry` recovery, `PARTIAL_WAKE_LOCK`, and `BootReceiver`.
  - Native Android `JobScheduler` (`ScriptJobService`, `JobSchedulerGateway`, `ScheduledJobStore`) with `setPersisted(true)` and `droidx.scheduler.*`.
  - `droidx.notifications.*` and `droidx.lifecycle.{getState, isBackground, keepAlive, onStop}` (1.5s graceful stop hook).
  - Persistent per-project run logs (`ExecutionLogStore`) and maximal `PermissionCatalog` UI with Battery/Doze exemption controls.

---

## Phase 6 — Developer Experience, Local HTTP Server, Watchdog, System Integration & Legacy Cleanup
- **Local HTTP Server (`droidx.server.*`):** `LocalHttpServerManager` + Express-style `droidx.server.create()` (`use`, `get`/`post`/`put`/`patch`/`delete`/`all`, `:param`/`*`), localhost/LAN binding, and deterministic socket cleanup.
- **Mobile Code Editor & Live Diagnostics:** Zero-dependency `JsSyntaxHighlighter`, `CodeEditorView` (line numbers, error-line highlight, auto-indent, 50-step Undo/Redo, Find & Replace, Quick Symbol bar), `ConsoleViewer` (level filter, search, Copy/Share, `IsolateDiagnosticsStrip`), and live **API Docs & Class Inspector** (`ApiDocsScreen`, `droidx.android.inspect`).
- **Per-Project Env/Secrets & Starter Templates:** `ProjectEnvStore` (`droidx.env.*`), `ProjectTemplates`, `ProjectPolicy` schema v3 (`ENV`, `SERVER`, `INTENTS`, `EVENTS` + `restartOnCrash`).
- **Watchdog, Event Bus & System Integration:** Exponential-backoff crash Watchdog (`5s → 15s → 60s`, max 3), cross-project `droidx.events.*` + `SystemEventMonitor`, Quick Settings Tile (`DroidXTileService`), Pinned Shortcuts, `ACTION_SEND`/`ACTION_PROCESS_TEXT` (`droidx.intents.*`), HTTP `multipart/form-data`, and `AbortController` / `http.abort`.
- **Legacy Cleanup:** Deprecated `RuntimeManager` delegates to `IsolateSession`; `ScriptRepository` decoupled from `projects/` and `RuntimeState`; legacy singletons lazily initialized.

---

## Post-Phase 6 Hardening Pass
- **Module Handling Overhaul:** Safe POSIX `../` traversal inside project root, `.js`/`.cjs`/`.mjs`/`.json` & `index.*` resolution, active executing `__filename`/`__dirname`, `//# sourceURL=` stack traces, `require.async`, separate `src/` vs `data/` registries/caches, `MODULES` policy enforcement on sync `require()`, and 4 MB preload budget with explicit warnings.
- **Concurrency & Reliability:** Non-blocking `DroidXBridge` dispatch on `Dispatchers.Default`, session-scoped `HttpBridgeModule` abort keys + `shutdown()`, 24h `TimerManager` delay support, `ProjectRuntimeManager` idle session LRU eviction, `BackgroundExecutionManager` unified `activeRuns` locking, `pendingRecoveryCount` keeping `DroidXForegroundService` alive across Watchdog backoff, 45-minute WakeLock renewal, `ScriptJobService` concurrency cap, and `BootReceiver` `JobScheduler` fallback.
- **Reflection & Data Security:** `STRICT` mode enforcement + `Context` sanitization on `BroadcastReceiver`/`NetworkCallback`/`ContentObserver`, `getActivity()` `STRICT` check, automatic OS unregister cleanup hooks in `InvocationEngine`, JS `FinalizationRegistry` auto-release for non-callback handles, Android Keystore AES-256-GCM encryption for `ProjectEnvStore`, `ProjectArchiveManager` secret import support, RFC 3986 path decoding + `queryAll` + startup race queue + throttled StateFlow updates in `LocalHttpServerManager`, and single-`Text` `AnnotatedString` `LineNumberGutter` + cached syntax highlighting + file-scoped `extractErrorLine`.
