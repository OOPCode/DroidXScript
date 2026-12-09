# DroidXScript

A general-purpose JavaScript scripting platform for Android.

## Vision

Combine AndroidX JavaScriptEngine and Android APIs to provide a standalone, general-purpose JavaScript scripting platform on Android with controlled access to native Android capabilities within the host application's permission and sandbox boundaries.

## Current Status

**Reflection-based Android API Runtime** has been added on top of **Phase 1 — Core Runtime MVP** and **Phase 2 — Script Workspace & Standard Library**.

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
- **Extensible bridge modules**: `BridgeModule`, `BridgeContext`, and `BridgeException` cleanly structure host APIs (`DeviceBridgeModule`, `StorageBridgeModule`, `ReflectionBridgeModule`).
- **Persistent typed storage API (`droidx.storage.*`)**:
  - `droidx.storage.get(key, defaultValue = null)`
  - `droidx.storage.set(key, value)`
  - `droidx.storage.remove(key)`
  - `droidx.storage.clear()`
  - `droidx.storage.keys()`
  - Supports JSON-serializable values (`string`, finite `number`, `boolean`, `null`, plain objects, arrays), isolates storage per `scriptId` under `filesDir/storage/<scriptId>.json`, enforces UTF-8 byte quotas (`128` B keys, `256` keys/script, `64` KiB values, `512` KiB total/script) atomically without corrupting existing data, and tombstones deleted scripts against in-flight bridge writes.

### Reflection-based Android API Runtime (`droidx.android.*`)
- **Decoupled reflection engine (`uz.droidxscript.reflection`)**: Pure Kotlin/Android reflection subsystem isolated from `androidx.javascriptengine.*`, `DroidXBridge`, `RuntimeManager`, `ScriptRepository`, and UI components, connected solely through `ReflectionBridgeModule` (`android.*` namespace).
- **Explicit security policy (`AccessController` / `ReflectionPolicy`)**:
  - Denylist blocks `java.lang.Runtime`, `java.lang.ProcessBuilder`, `java.lang.Process`, `java.lang.ClassLoader` and subclasses, `java.lang.reflect.*`, `dalvik.system.*`, thread/process internals, `java.lang.System` dangerous methods (`exit`, `load`, `loadLibrary`, `setSecurityManager`, `setProperty`, etc.), `java.lang.Class` escape methods (`forName`, `getMethod`, `getDeclaredMethod`, `getField`, `getDeclaredField`, `getClassLoader`, `newInstance`), and sensitive `Context` internal-file/pref/component-launch methods.
  - Allowlist permits safe Android/JVM classes and packages (`android.os.*`, `android.hardware.*`, `android.content.Context`, `Intent`, `ClipboardManager`, `android.content.pm.*`, `android.net.Uri`, `android.media.*`, `android.location.*`, `android.util.*`, `android.text.*`, `android.graphics.*`, `java.lang.Math`, `java.lang.String`, `java.util.*`, `java.time.*`, etc.) and explicit `Context.getSystemService` names (`sensor`, `battery`, `connectivity`, `clipboard`, `audio`, `vibrator`, `window`, `power`, `display`, `notification`, `location`) within the host app's real runtime permission and sandbox boundaries.
- **Session-scoped native object handles (`ObjectManager`)**: Thread-safe handle table (`__droidxHandle` / `className`), capped at `512` handles per session, deterministically released on isolate switch, stop, crash, restart, or shutdown without closing unowned system singletons.
- **Deterministic overload & public-ancestor resolution (`MethodResolver` / `TypeConverter`)**: Resolves public constructors, methods, fields, primitive widening, explicit `{ "__type": "...", "value": ... }` hints, `varargs`, and public supertype/interface methods (without `setAccessible(true)`). Bidirectional conversion caps collections/maps at `512` items to protect the 1 MiB `MessagePort` limit.
- **Async dispatch & bounded callbacks (`AsyncCallbackHandler`)**: Offloads reflection calls off the bridge executor (`Dispatchers.IO` or opt-in `mainThread: true` via `Dispatchers.Main.immediate`), checks session cancellation, and manages bounded session-scoped `Proxy` listener instances.
- **JavaScript `Proxy` ergonomics (`droidx.android.*`)**:
  - `droidx.android.getContext()`, `getSystemService(name, options?)`, `newInstance(className, args?, options?)`, `invokeStatic(...)`, `invoke(...)`, `getStaticField(...)`, `getField(...)`, `release(handle)`, `releaseAll()`, `describe(handle)`, `class(className)`, and `typed(typeName, value)`.
  - Handle and class proxies guard `then`/`catch`/`finally`/`toJSON`/`Symbol` properties against `await` thenable traps, expose `$handle`, `$className`, `$release()`, `$get(field)`, `$invoke(...)`, and `$describe()`, and format in `console.log` as `[NativeObject <className>#<handleId>]`.

## Technology Stack

- Kotlin (`2.0.21`)
- AndroidX JavaScriptEngine (`1.1.1`)
- Jetpack Compose & Material 3 (Compose BOM `2024.12.01`)
- Gradle Kotlin DSL (`8.11.1`, AGP `8.9.1`)
- `minSdk = 26`, `targetSdk = 34`, `compileSdk = 36`, Java 11 bytecode target

## Architecture Overview

- **`uz.droidxscript.MainApplication`**: Owns the process-scoped `ScriptRepository`, `ScriptStorageStore`, `ReflectionRuntime`, and `RuntimeManager` singletons.
- **`uz.droidxscript.reflection`**: Decoupled Reflection-based Android API Runtime (`ReflectionRuntime`, `AccessController`, `ClassResolver`, `MethodResolver`, `InvocationEngine`, `TypeConverter`, `ObjectManager`, `AsyncCallbackHandler`, `ReflectionModels`).
- **`uz.droidxscript.runtime`**:
  - `RuntimeManager`: Manages the process-wide `JavaScriptSandbox`, active script-bound `JavaScriptIsolate`, `JS_FEATURE_*` probing, script switching (`selectScript`), per-isolate reflection session lifecycle cleanup, and state machine (`UNINITIALIZED`, `INITIALIZING`, `READY`, `EXECUTING`, `FAILED`, `TERMINATED`).
  - `JsBootstrap`: Injects `console.*`, `droidx.device.getInfo()`, `droidx.storage.*`, `droidx.android.*` (with `Proxy` handle/class wrappers), `adaptResult`, and `prepareExecution`.
  - `ScriptExecutor`: Evaluates scripts asynchronously via `evaluateJavaScriptAsync` and normalizes return values and exceptions into `ExecutionResult`.
- **`uz.droidxscript.bridge`**:
  - `DroidXBridge`: Bidirectional `MessagePort` channel (`droidx_bridge`) bound immutably to the active `scriptId` and isolate `sessionId`, enforcing `MAX_MESSAGE_BYTES` and releasing session handles on close.
  - `BridgeModule` / `BridgeDispatcher`: Explicit method allowlist router parameterized by `BridgeContext` (`DeviceBridgeModule`, `StorageBridgeModule`, `ReflectionBridgeModule`).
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

- **No top-level `await`**: Deferred. Asynchronous host calls work via Promise expressions (e.g., `droidx.device.getInfo()`, `droidx.storage.get("k")`, `droidx.android.getSystemService("sensor")`) or async IIFEs (`(async () => { ... })()`).
- **WebView provider dependency**: `JavaScriptSandbox` availability and features (`JS_FEATURE_MESSAGE_PORTS`, `JS_FEATURE_PROMISE_RETURN`, `JS_FEATURE_ISOLATE_TERMINATION`, etc.) depend on the installed Android System WebView version. Devices missing required features degrade cleanly with compatibility messages.
- **Per-isolate cancellation**: Stopping a running script via `isolate.close()` requires `JS_FEATURE_ISOLATE_TERMINATION`; on older WebView providers without it, the Stop button is hidden and cancellation requires restarting the entire sandbox.
- **Result adaptation on single-line multi-statement scripts**: Putting a declaration and trailing expression on a single line (e.g., `let a = 1; a + 2;`) falls back to raw evaluation so native `let`/`const` semantics remain intact, which yields no return value; placing the final expression on its own line returns the value.
- **Public Android API & permission boundaries**: Reflection invokes public constructors, methods, and fields only (no `setAccessible(true)` or hidden API bypasses), enforces the host `AccessController` allowlist/denylist, and remains bound by the app's manifest permissions (`SecurityException` maps to `PERMISSION_DENIED`).
- **Handle and collection bounds**: Sessions are capped at `512` active handles, converted collections/maps are capped at `512` items, bridge messages remain bounded at 1 MiB (`MAX_MESSAGE_BYTES`), and long-running background callbacks / host-to-JS event streams across Android components remain limited until background worker phases.
- **No Node.js, DOM, or module imports**: Browser globals (`window`, `document`), Node APIs (`require`, `fs`, `process`), ES module `import`/`export` across workspace scripts, and background services remain out of scope for this phase.
