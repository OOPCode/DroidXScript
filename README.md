# DroidXScript

A general-purpose JavaScript scripting platform for Android.

## Vision

Provide a standalone JavaScript execution environment on Android with optional access to native Android capabilities through a controlled API.

## Current Status

**Phase 2 — Script Workspace & Standard Library** is implemented on top of the Phase 1 Core Runtime MVP.

See [docs/PHASE1.md](docs/PHASE1.md) for the Phase 1 specification and [AGENTS.md](AGENTS.md) for development environment rules.

## Implemented Capabilities

### Phase 1 — Core Runtime MVP
- Single process-scoped `JavaScriptSandbox` and persistent active `JavaScriptIsolate` with native `let`/`const` semantics (no custom JS parser or lexical rewriting).
- Bidirectional AndroidX `MessagePort` bridge (`droidx_bridge`) with JSON-RPC request/response routing, explicit allowlists, and `console.log` / `info` / `warn` / `error` / `clear` forwarding.
- Capability probing (`JS_FEATURE_*`), isolate termination handling, and `droidx.device.getInfo()`.

### Phase 2 — Script Workspace & Standard Library
- **Multi-script workspace**: Create, open, rename, delete, and save multiple locally stored scripts in app-private storage (`filesDir/scripts/index.json`), adopting and protecting `main.js` from deletion.
- **Debounced editor autosave**: Saves pending edits after a short debounce window, flushes before script switches or activity backgrounding, and ignores deleted script IDs.
- **Isolated per-script runtime state**: Switching scripts closes and recreates the active `JavaScriptIsolate` and `MessagePort` bridge while preserving isolate global state across repeated runs of the same script.
- **Extensible bridge modules**: `BridgeModule`, `BridgeContext`, and `BridgeException` cleanly structure host APIs (`DeviceBridgeModule`, `StorageBridgeModule`).
- **Persistent typed storage API (`droidx.storage.*`)**:
  - `droidx.storage.get(key, defaultValue = null)`
  - `droidx.storage.set(key, value)`
  - `droidx.storage.remove(key)`
  - `droidx.storage.clear()`
  - `droidx.storage.keys()`
  - Supports JSON-serializable values (`string`, finite `number`, `boolean`, `null`, plain objects, arrays), isolates storage per `scriptId` under `filesDir/storage/<scriptId>.json`, enforces UTF-8 byte quotas (`128` B keys, `256` keys/script, `64` KiB values, `512` KiB total/script) atomically without corrupting existing data, and tombstones deleted scripts against in-flight bridge writes.

## Technology Stack

- Kotlin (`2.0.21`)
- AndroidX JavaScriptEngine (`1.1.1`)
- Jetpack Compose & Material 3 (Compose BOM `2024.12.01`)
- Gradle Kotlin DSL (`8.11.1`, AGP `8.9.1`)
- `minSdk = 26`, `targetSdk = 34`, `compileSdk = 36`, Java 11 bytecode target

## Architecture Overview

- **`uz.droidxscript.MainApplication`**: Owns the process-scoped `ScriptRepository`, `ScriptStorageStore`, and `RuntimeManager` singletons.
- **`uz.droidxscript.runtime`**:
  - `RuntimeManager`: Manages the process-wide `JavaScriptSandbox`, active script-bound `JavaScriptIsolate`, `JS_FEATURE_*` probing, script switching (`selectScript`), and lifecycle state machine (`UNINITIALIZED`, `INITIALIZING`, `READY`, `EXECUTING`, `FAILED`, `TERMINATED`).
  - `JsBootstrap`: Injects `console.*`, `droidx.device.getInfo()`, `droidx.storage.*`, `adaptResult`, and `prepareExecution`.
  - `ScriptExecutor`: Evaluates scripts asynchronously via `evaluateJavaScriptAsync` and normalizes return values and exceptions into `ExecutionResult`.
- **`uz.droidxscript.bridge`**:
  - `DroidXBridge`: Bidirectional `MessagePort` channel (`droidx_bridge`) bound immutably to the active `scriptId`.
  - `BridgeModule` / `BridgeDispatcher`: Explicit method allowlist router parameterized by `BridgeContext` (`DeviceBridgeModule`, `StorageBridgeModule`).
  - `BridgeMessage` (`BridgeProtocol`): Strict JSON-RPC request/response and console-event validator.
- **`uz.droidxscript.storage.ScriptStorageStore`**: App-private per-script JSON key-value store with per-script mutexes, deletion tombstones, UTF-8 byte quotas, and atomic file replacement.
- **`uz.droidxscript.scripts.ScriptRepository`**: Manages `filesDir/scripts/index.json` metadata and script files with path-safety validation and `main.js` protection.
- **`uz.droidxscript.ui`**: Single-screen Material 3 Compose workspace selector bar, CRUD dialogs, code editor with debounced autosave, Run/Save/Stop/Reset/Restart controls, runtime status header, and console viewer (`MainActivity`, `MainViewModel`, `MainScreen`, `ScriptDialogs`).

## Remote Build and Device Testing

Source code is edited on the Main PC and built on the remote Linux build server defined in [AGENTS.md](AGENTS.md) (do not compile or run tests locally on the Main PC).

### 1. Sync Project to Remote Build Server

```bash
rsync -avz --delete \
  --exclude='.git/' \
  --exclude='.gradle/' \
  --exclude='.idea/' \
  --exclude='build/' \
  --exclude='app/build/' \
  --exclude='local.properties' \
  --exclude='*.iml' \
  <LOCAL_PROJECT_DIR>/ \
  <REMOTE_USER>@<REMOTE_HOST>:<REMOTE_PROJECT_DIR>/
```

### 2. Run Unit Tests and Build APKs Remotely

```bash
ssh <REMOTE_USER>@<REMOTE_HOST> '
  export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
  export ANDROID_HOME=<REMOTE_ANDROID_SDK>
  export ANDROID_SDK_ROOT=<REMOTE_ANDROID_SDK>
  cd <REMOTE_PROJECT_DIR>
  ./gradlew testDebugUnitTest assembleDebug assembleDebugAndroidTest
'
```

### 3. Transfer APKs Back to Main PC

```bash
mkdir -p app/build/outputs/apk/debug app/build/outputs/apk/androidTest/debug
rsync -avz \
  <REMOTE_USER>@<REMOTE_HOST>:<REMOTE_PROJECT_DIR>/app/build/outputs/apk/debug/app-debug.apk \
  app/build/outputs/apk/debug/app-debug.apk
rsync -avz \
  <REMOTE_USER>@<REMOTE_HOST>:<REMOTE_PROJECT_DIR>/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk \
  app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

### 4. Install and Test on Physical Device (Main PC)

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w uz.droidxscript.test/androidx.test.runner.AndroidJUnitRunner
adb shell am start -n uz.droidxscript/.MainActivity
```

## Known Limitations

- **No top-level `await`**: Deferred. Asynchronous host calls work via Promise expressions (e.g., `droidx.device.getInfo()`, `droidx.storage.get("k")`) or async IIFEs (`(async () => { ... })()`).
- **WebView provider dependency**: `JavaScriptSandbox` availability and features (`JS_FEATURE_MESSAGE_PORTS`, `JS_FEATURE_PROMISE_RETURN`, `JS_FEATURE_ISOLATE_TERMINATION`, etc.) depend on the installed Android System WebView version. Devices missing required features degrade cleanly with compatibility messages.
- **Per-isolate cancellation**: Stopping a running script via `isolate.close()` requires `JS_FEATURE_ISOLATE_TERMINATION`; on older WebView providers without it, the Stop button is hidden and cancellation requires restarting the entire sandbox.
- **Result adaptation on single-line multi-statement scripts**: Putting a declaration and trailing expression on a single line (e.g., `let a = 1; a + 2;`) falls back to raw evaluation so native `let`/`const` semantics remain intact, which yields no return value; placing the final expression on its own line returns the value.
- **No Node.js, DOM, or module imports**: Browser globals (`window`, `document`), Node APIs (`require`, `fs`, `process`), `import`/`export` across workspace scripts, timers, and networking remain out of scope for Phase 2.
