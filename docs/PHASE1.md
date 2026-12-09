# Project: DroidXScript

## Phase 1 — Core Runtime MVP

> **Note:** This document is the historical Phase 1 MVP specification. Scope restrictions below (including deferring reflection-based Android API access) apply specifically to the Phase 1 MVP foundation; see [AGENTS.md](../AGENTS.md) for current platform-level architecture and security rules.

You are an experienced Android/Kotlin engineer.

Your task is to build the first functional version of **DroidXScript**, a general-purpose JavaScript scripting platform for Android.

Do not treat this project as merely an Android automation application.

The long-term goal is to provide a standalone JavaScript platform with its own runtime management, standard library, module system, package ecosystem, and optional Android API integrations.

For this first phase, focus exclusively on establishing a reliable and extensible foundation.

---

## 1. Technology Stack

Use:

- Kotlin
- AndroidX JavaScriptEngine
- Jetpack Compose
- Material 3
- Gradle Kotlin DSL

JavaScript runtime dependency:

`androidx.javascriptengine:javascriptengine:1.1.1`

Use the latest compatible stable versions of other dependencies if required.

Minimum Android version: API 26.

Before implementing anything, inspect the existing project structure and Gradle configuration.

Do not unnecessarily upgrade existing dependencies or rewrite working project configuration.

Refer to official Android documentation for actual API signatures and supported features.

---

## 2. Core Architecture

Keep the architecture modular but simple.

Suggested structure:

app/
├── runtime/
│   ├── RuntimeManager.kt
│   ├── ScriptExecutor.kt
│   └── RuntimeState.kt
│
├── bridge/
│   ├── DroidXBridge.kt
│   ├── BridgeMessage.kt
│   └── BridgeDispatcher.kt
│
├── scripts/
│   └── ScriptRepository.kt
│
├── ui/
│   ├── MainActivity.kt
│   └── MainScreen.kt
│
└── MainApplication.kt

You may adjust the structure when necessary.

Avoid unnecessary abstractions, excessive interfaces, dependency injection frameworks, and multi-module Gradle architecture.

The primary objective is working software, not architectural complexity.

---

## 3. JavaScript Runtime

Implement the runtime using AndroidX JavaScriptEngine.

Requirements:

1. Check runtime availability using `JavaScriptSandbox.isSupported()`.
2. Create the JavaScriptSandbox asynchronously.
3. Maintain a single sandbox instance per application process.
4. Create and maintain a JavaScriptIsolate.
5. Execute JavaScript using `evaluateJavaScriptAsync()`.
6. Handle asynchronous execution without blocking the Android main thread.
7. Preserve the isolate's global JavaScript context between evaluations.
8. Handle runtime initialization failures and JavaScript exceptions.
9. Implement proper resource management and cleanup.

Do not recreate the sandbox for every execution.

The runtime should have a clear lifecycle:

UNINITIALIZED -> INITIALIZING -> READY -> EXECUTING -> READY

Also support FAILED and TERMINATED states.

### Runtime compatibility

The JavaScriptSandbox implementation depends partly on the installed Android WebView provider.

Check supported features before relying on them.

At minimum, detect:

- JavaScript sandbox availability.
- MessagePort support.
- Promise-return support.
- Isolate termination support.

Do not assume every Android device supports every feature.

Display a useful compatibility message when a required feature is unavailable.

---

## 4. Kotlin ↔ JavaScript Bridge

This is one of the most important parts of Phase 1.

Implement a message-based communication layer using AndroidX MessagePort.

Do not use addJavascriptInterface, reflection-based access, or direct exposure of Kotlin/Java objects in Phase 1.

Use a JSON-based RPC protocol.

The JavaScript environment should eventually expose a global object called `droidx`.

Example:

```javascript
const info = await droidx.device.getInfo();

console.log(info);
```

### RPC protocol

Implement:

- Request IDs.
- Method names.
- JSON arguments.
- Success responses.
- Error responses.
- Promise resolution and rejection.
- Unknown-method handling.

Example request:

```json
{
  "id": "request-1",
  "type": "request",
  "method": "device.getInfo",
  "args": {}
}
```

Example response:

```json
{
  "id": "request-1",
  "type": "response",
  "success": true,
  "result": {
    "model": "Android Device"
  }
}
```

The bridge must use an explicit method allowlist.

### Initial Android API

Implement only one functional host API:

`droidx.device.getInfo()`

It should return basic information such as:

- Android version.
- SDK level.
- Device manufacturer.
- Device model.

Keep Android-specific implementation inside Kotlin.

The JavaScript interface must remain independent of its underlying implementation.

---

## 5. JavaScript Standard Environment

Initialize a small JavaScript bootstrap layer.

Expose:

```javascript
console.log()
console.info()
console.warn()
console.error()
```

Forward console messages to the Android application through the bridge.

Also expose:

```javascript
droidx.device.getInfo()
```

Example script:

```javascript
console.log("DroidXScript initialized");

const info = await droidx.device.getInfo();

console.log("Device:", info);
console.log("SDK:", info.sdkLevel);
```

Support asynchronous host API calls.

Do not attempt to implement Node.js compatibility, npm, or a complete standard library in this phase.

Do not assume that browser globals such as `window` or `document` exist.

---

## 6. Basic Script Execution

The application must allow users to:

1. Enter JavaScript code.
2. Execute it.
3. See execution results.
4. See console output.
5. See JavaScript errors.
6. Save the current script locally.

Implement a simple execution wrapper to capture:

- Successful completion.
- Returned values.
- Unhandled errors.
- Execution status.

Use a consistent output format.

Do not silently discard execution errors.

For long-running scripts:

- Avoid blocking the UI.
- Provide execution state feedback.
- Support stopping execution where the runtime capabilities allow it.
- If necessary, close and recreate the sandbox to terminate execution.

Do not claim that per-isolate cancellation works on devices where the feature is unavailable.

---

## 7. Basic Script Storage

Implement a minimal local ScriptRepository.

Use the application's private internal storage.

For this phase, support:

- A default `main.js` script.
- Saving code.
- Loading saved code.

Keep the storage implementation simple.

Do not introduce Room or a complex database unless genuinely necessary.

---

## 8. Minimal UI

UI development is NOT a priority in Phase 1.

Use Jetpack Compose and Material 3.

Do not spend time building a polished interface.

Create a single-screen application with:

### Header

- DroidXScript name.
- Runtime status.

### Editor

- Multiline JavaScript input.
- Basic text editing.
- No syntax highlighting required.

### Controls

- Run.
- Save.
- Stop (only where supported).

### Console

- Execution output.
- Console logs.
- Errors.
- Clear output.

Use existing Material 3 components.

Do not implement:

- Complex navigation.
- Custom animations.
- Advanced editor.
- Package browser.
- Plugin marketplace.
- Dashboard.
- Custom design system.

A functional, clean, minimal UI is sufficient.

---

## 9. Security Requirements

Even in the MVP:

- Never expose arbitrary Android objects to JavaScript.
- Use explicit bridge methods.
- Do not expose reflection in Phase 1.
- Do not grant unrestricted filesystem access.
- Do not execute JavaScript on the Android main thread.
- Handle sandbox crashes.
- Handle unexpected bridge messages.
- Validate incoming JSON requests.
- Do not trust third-party scripts.

The Android API layer must remain controlled by the host application.

---

## 10. Testing

Verify the following cases:

### Test 1 — Basic JavaScript

```javascript
console.log("Hello DroidXScript");
1 + 2;
```

Expected: successful execution and result `3`.

### Test 2 — JavaScript State

First execution:

```javascript
let counter = 10;
```

Second execution:

```javascript
counter += 5;
console.log(counter);
```

Expected: `15`.

### Test 3 — Kotlin Bridge

```javascript
const info = await droidx.device.getInfo();
console.log(info);
```

Expected: actual Android device information.

### Test 4 — Error Handling

```javascript
throw new Error("Test error");
```

Expected: visible JavaScript error.

### Test 5 — Syntax Error

```javascript
const x = ;
```

Expected: execution failure reported in console.

### Test 6 — Script Persistence

Save the script, restart the application, and verify that the code remains available.

### Test 7 — Runtime Compatibility

Verify that unsupported runtime features produce clear error messages instead of crashing the application.

---

## 11. Explicitly Out of Scope

Do NOT implement these features in Phase 1:

- npm compatibility.
- Package manager.
- ES Module package resolution.
- Third-party plugin system.
- Advanced code editor.
- Script marketplace.
- Background execution.
- Scheduler.
- Networking API.
- Filesystem API.
- Bluetooth API.
- UI scripting API.
- Advanced debugger.

These belong to future development phases.

Do not prematurely implement them.

However, keep the architecture extensible enough to accommodate them later.

---

## 12. Definition of Done

Phase 1 is complete when:

1. The Android application builds successfully.
2. AndroidX JavaScriptEngine initializes successfully on a supported device.
3. JavaScript executes correctly.
4. Multiple evaluations share the same isolate state.
5. JavaScript can communicate with Kotlin through MessagePort.
6. `droidx.device.getInfo()` works.
7. Console messages appear in the application.
8. JavaScript exceptions are handled.
9. Scripts can be saved locally.
10. Unsupported devices receive meaningful compatibility feedback.

Provide:

- Complete source code.
- Updated Gradle configuration.
- README with build and installation instructions.
- A brief explanation of the architecture.
- Known limitations.

Run the available build and tests before declaring completion.

Do not report successful builds or tests unless they were actually executed.

---

## Final Development Principle

Prioritize correctness, simplicity, and extensibility.

Build only what is necessary for this milestone.

DroidXScript is intended to become a general-purpose JavaScript platform for Android, not just an Android automation tool.

**Make the runtime work first. Everything else can come later.**

