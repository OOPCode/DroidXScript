# DroidXScript — Agent Instructions

## 1. Project Direction

DroidXScript is a general-purpose JavaScript scripting platform for Android.

It is not limited to Android automation. Its core concept is combining **AndroidX JavaScriptEngine** and **Android APIs** to provide a standalone JavaScript execution environment with broad, controlled access to native Android capabilities within the host application's real security, permission, and sandbox boundaries.

## 2. Development Environment

Development is divided between two machines.

### Main PC

The main PC is the authoritative development environment.

Use it for:
- Inspecting, creating, and modifying source code.
- Managing project documentation.
- Managing project files.
- ADB operations and Android device debugging.

Do not compile, build, or execute tests locally.

### Remote Build Server

Connect using:

`ssh bexa@192.168.10.1`

Use the remote server for:
- Gradle builds.
- Compilation.
- Unit tests.
- Other build-related operations.

Use **rsync exclusively** for transferring project files.

Remote environment:
- User: `bexa`
- Host: `192.168.10.1`
- Project directory: `/home/bexa/dev/DroidXScript`
- Android SDK: `/home/bexa/Android/Sdk`
- JDK: `/usr/lib/jvm/java-21-openjdk-amd64`

Keep source code authoritative on the main PC.

Exclude local IDE metadata, local.properties, and generated build directories when syncing source files.

Avoid destructive synchronization options such as `rsync --delete` unless their effect on the exact project directory has been verified.

Transfer generated APK files back to the main PC using rsync.

### Android Device Testing

The Android device is connected to the main PC through ADB.

Use the main PC for all device operations.

Testing workflow:

1. Sync source files to the remote server.
2. Build and run unit tests remotely.
3. Transfer the generated APK to the main PC.
4. Install the APK using ADB.
5. Launch and test the application on the physical device.
6. Inspect logs and crashes using ADB logcat.

Do not assume the Android device is accessible from the remote server.

Useful commands:

```bash
adb devices
adb install -r app-debug.apk
adb logcat
```

## 3. Technology Stack

- Kotlin
- AndroidX JavaScriptEngine
- Jetpack Compose
- Material 3
- Gradle Kotlin DSL
- Minimum Android API 26

## 4. Development Principles

- Prefer simple and efficient implementations.
- Avoid unnecessary abstractions, dependencies, and frameworks.
- Keep the UI minimal during the initial development phase.
- Use modular architecture without premature complexity.
- Verify AndroidX APIs against official documentation.
- Do not invent APIs or assume unsupported functionality.
- Handle asynchronous operations correctly.
- Keep the Android main thread unblocked.
- Prioritize correctness and maintainability over premature optimization.

## 5. Architecture and Security

- Use AndroidX JavaScriptEngine for JavaScript execution.
- Use MessagePort for controlled Kotlin-JavaScript communication.
- Keep Platform Core (`Main`: runtime, bridge transport, workspace, UI) decoupled from Android API invocation subsystems.
- Do not use `addJavascriptInterface`.
- Do not expose raw, unmanaged, or unrestricted Kotlin or Android objects directly to JavaScript.
- Controlled reflection-based Android API access is permitted through a dedicated **Reflection-based Android API Runtime** subsystem governed by an explicit `Access Controller` (allowlist/policy) and `Object Manager` (session-scoped native object handles with deterministic lifecycle cleanup and thread safety).
- Explicit bridge modules (`BridgeModule`) and reflection-based Android API access must both validate bridge messages, enforce access policies, and handle errors cleanly.
- Respect real Android platform boundaries: permission system, application sandbox, hidden API restrictions, and API-level differences.
- Do not assume Node.js, npm, DOM, or browser APIs exist.
- Do not treat JavaScript isolates as complete security boundaries.
- Handle sandbox failures and resource limitations gracefully.

## 6. Agent Autonomy

Work autonomously within the currently requested development phase.

Do not request approval for routine or reversible decisions.

You are authorized to:
- Create, edit, reorganize, and remove project files when required.
- Implement the approved architecture.
- Make reasonable implementation decisions.
- Modify Gradle configuration and add necessary dependencies within the established technology stack.
- Refactor code when it improves correctness or maintainability.
- Execute SSH and rsync operations required by the development workflow.
- Run remote builds and tests.
- Transfer and install debug APKs.
- Debug failures and apply appropriate fixes.

When a minor implementation detail is unspecified, choose the simplest reasonable solution and continue.

Ask for approval only before:
- Changing the project's fundamental direction or core architecture.
- Introducing major technologies or replacing the established runtime.
- Expanding significantly beyond the current phase.
- Adding sensitive Android permissions or substantially changing security boundaries.
- Performing destructive operations outside the project directory.
- Making decisions that could cause irreversible data loss.

Do not repeatedly ask about alternatives when a reasonable implementation can be selected independently.

## 7. Development Workflow

1. Inspect existing project files before making changes.
2. Read README.md and relevant documentation in docs/.
3. Understand the existing implementation.
4. Plan substantial changes, but do not wait for approval when they are already within the approved scope.
5. Implement the requested functionality.
6. Transfer changes to the remote server using rsync.
7. Build and test remotely.
8. Fix errors based on actual build output.
9. Transfer the generated APK to the main PC.
10. Test on the connected Android device.
11. Update documentation when necessary.

## 8. Important Restrictions

- Never claim a build or test succeeded unless it was actually executed.
- Never claim device testing succeeded without actual device verification.
- Never silently remove existing functionality.
- Never modify unrelated files outside the project.
- Do not implement future features prematurely.
- Do not perform compilation or tests on the main PC.
- Do not use Git for file transfer.
- Do not expose credentials or secrets.
- Report unresolved problems explicitly.

## 9. Documentation

Keep these files relevant and up to date:

- README.md — Project overview and current status.
- AGENTS.md — Development environment and agent instructions.
- docs/PHASE1.md — Phase 1 technical specification.
