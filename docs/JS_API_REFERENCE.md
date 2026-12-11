# DroidXScript — JavaScript API Reference

This document is the complete reference for all JavaScript globals, CommonJS module APIs, and the 18 `droidx.*` bridge namespaces available inside a DroidXScript `JavaScriptIsolate`.

All `droidx.*` bridge methods communicate over AndroidX `MessagePort` (`droidx_bridge`) and return `Promise` values unless explicitly marked synchronous.

---

## Table of Contents

1. [Error Model & Error Codes](#1-error-model--error-codes)
2. [Global Built-ins & Web Polyfills](#2-global-built-ins--web-polyfills)
3. [CommonJS Module System (`require`, `droidx.require`, `droidx.modules`)](#3-commonjs-module-system)
4. [`droidx.device` — Device Telemetry](#4-droidxdevice--device-telemetry)
5. [`droidx.storage` — Per-Project Key-Value Storage](#5-droidxstorage--per-project-key-value-storage)
6. [`droidx.fs` — Project Data Filesystem](#6-droidxfs--project-data-filesystem)
7. [`droidx.http` — HTTP/HTTPS Client](#7-droidxhttp--httphttps-client)
8. [`droidx.server` — Embedded Local/LAN HTTP Server](#8-droidxserver--embedded-locallan-http-server)
9. [`droidx.time` — Timers & Clocks](#9-droidxtime--timers--clocks)
10. [`droidx.clipboard` — System Clipboard](#10-droidxclipboard--system-clipboard)
11. [`droidx.ui` — Toasts & Material Dialogs](#11-droidxui--toasts--material-dialogs)
12. [`droidx.crypto` — Hashing, HMAC, Random & Base64](#12-droidxcrypto--hashing-hmac-random--base64)
13. [`droidx.notifications` — Android Notifications](#13-droidxnotifications--android-notifications)
14. [`droidx.lifecycle` — Background Lifecycle & Keep-Alive](#14-droidxlifecycle--background-lifecycle--keep-alive)
15. [`droidx.scheduler` — Android JobScheduler](#15-droidxscheduler--android-jobscheduler)
16. [`droidx.env` — Per-Project Environment Variables & Secrets](#16-droidxenv--per-project-environment-variables--secrets)
17. [`droidx.events` — Cross-Project Event Bus & System Triggers](#17-droidxevents--cross-project-event-bus--system-triggers)
18. [`droidx.intents` — Android Intents & Sharing](#18-droidxintents--android-intents--sharing)
19. [`droidx.permissions` — Runtime Android Permissions](#19-droidxpermissions--runtime-android-permissions)
20. [`droidx.android` — Reflection-based Android API Runtime](#20-droidxandroid--reflection-based-android-api-runtime)

---

## 1. Error Model & Error Codes

Every rejected bridge call or module loader error produces a standard JavaScript `Error` with an attached machine-readable `.code` string:

```javascript
try {
  await droidx.fs.readText("../escape.txt");
} catch (err) {
  console.error(err.code);    // "ACCESS_DENIED"
  console.error(err.message); // "[ACCESS_DENIED] Path escapes workspace directory: ../escape.txt"
}
```

### Complete `BridgeErrorCode` Reference

| Error Code | Meaning |
|---|---|
| `INVALID_MESSAGE` | Malformed bridge JSON envelope or message exceeds `1 MiB` (`1,048,576` bytes). |
| `METHOD_NOT_FOUND` | Unknown RPC method or reflection method/field/constructor does not exist on target class. |
| `INVALID_ARGS` | Missing, blank, wrong-type, out-of-range, or ambiguous overload argument. |
| `QUOTA_EXCEEDED` | Per-file, per-value, total storage/workspace, HTTP body, clipboard, server, or job quota exceeded. |
| `STORAGE_ERROR` | Storage file I/O failure, corrupt JSON, or access to a deleted project's storage. |
| `ACCESS_DENIED` | Capability disabled in Project Policy, `STRICT` allowlist/denylist rejection, final field write, path traversal outside root, or blocked HTTP redirect scheme/downgrade. |
| `PERMISSION_DENIED` | Android OS `SecurityException` or missing manifest/runtime permission (e.g., `POST_NOTIFICATIONS`, `CAMERA`). |
| `CLASS_NOT_FOUND` | JVM/Android class or listener interface could not be resolved by `Class.forName`. |
| `HANDLE_NOT_FOUND` | Native object handle ID is invalid, already released, or belongs to a different isolate session. |
| `INVOCATION_ERROR` | Reflected Java/Android constructor or method threw a runtime exception, or non-finite `Float`/`Double` return value. |
| `RESOURCE_LIMIT_EXCEEDED` | Exceeded session limits: `512` native handles, `64` callbacks, `64` timers, `512` collection items, `64` module require depth, `65536` `byte[]` hint bytes, or `1 MiB` bridge response size. |
| `TIMEOUT` | Network socket connect/read timeout (`droidx.http.*`). |
| `NETWORK_ERROR` | Network I/O failure, DNS/connection error, or redirect loop (`> 5` hops). |
| `IO_ERROR` | Filesystem read/write failure, missing module/file, or local HTTP server bind failure. |
| `UNSUPPORTED` | Feature unavailable in current context (e.g., `droidx.ui.alert` / `permissions.request` without a foreground `Activity`, missing `ClipboardManager`, or no app to handle URL scheme). |
| `CANCELLED` | Operation cancelled because isolate session closed, `AbortController.abort()` fired, or Activity detached. |
| `INTERNAL_ERROR` | Unexpected host-side failure or closed bridge session. |

> **Policy Gating:** Any `droidx.<namespace>.*` call whose capability is disabled in the project's **Policy** tab fails with `ACCESS_DENIED` (`Capability '<namespace>' is disabled by project policy`).

---

## 2. Global Built-ins & Web Polyfills

### `console`
All methods are **synchronous** and forward formatted output over `MessagePort` to the active isolate's console stream (`Circular`-safe JSON formatting; native handles print as `[NativeObject <className>#<handleId>]`).

| Method | Parameters | Description |
|---|---|---|
| `console.log(...args)` | `...args: any[]` | Logs at `LOG` level. |
| `console.info(...args)` | `...args: any[]` | Logs at `INFO` level. |
| `console.warn(...args)` | `...args: any[]` | Logs at `WARN` level. |
| `console.error(...args)` | `...args: any[]` | Logs at `ERROR` level. |
| `console.clear()` | — | Clears the isolate's console buffer. |

### Global Timers
Backed by `TimerManager` (max `64` concurrent timers/session; min interval `10 ms`; max delay `86,400,000 ms` / 24h; all timers auto-cancel on isolate stop/reset/close).

| Function | Parameters | Returns | Errors |
|---|---|---|---|
| `setTimeout(fn, delayMs?, ...args)` | `fn: Function`, `delayMs: number = 0`, `...args: any[]` | `number` (numeric timer ID) | Throws `INVALID_ARGS` if `fn` is not a function; async errors (`RESOURCE_LIMIT_EXCEEDED`, `INVALID_ARGS`) log to console. |
| `clearTimeout(id)` | `id: number` | `void` | — |
| `setInterval(fn, intervalMs?, ...args)` | `fn: Function`, `intervalMs: number = 0` (clamped to `>= 10 ms`), `...args: any[]` | `number` (numeric timer ID) | Same as `setTimeout`. |
| `clearInterval(id)` | `id: number` | `void` | — |

### Web Utility Polyfills (Pure JS, Synchronous)
- `btoa(data: string): string` — Encodes Latin1 string to Base64 (throws `Error` if any char code `> 255`).
- `atob(encoded: string): string` — Decodes Base64 string to Latin1 string (throws `Error` on invalid length/character).
- `new TextEncoder()` — UTF-8 encoder with `.encoding === "utf-8"`, `.encode(input?: string): Uint8Array`, `.encodeInto(source: string, destination: Uint8Array): { read: number, written: number }`.
- `new TextDecoder(label?: string)` — UTF-8 decoder with `.encoding`, `.decode(input?: ArrayBuffer | ArrayBufferView): string`.
- `new URLSearchParams(init?: string | [string, string][] | Record<string, string>)` — Full `append`, `delete`, `get`, `getAll`, `has`, `set`, `toString`, `entries`, `keys`, `values`, `forEach`, and `[Symbol.iterator]`.

### Execution Globals
- `__filename: string` — Relative path of the currently executing file inside `src/` (e.g., `"services/api.js"`, or `""` in REPL).
- `__dirname: string` — Parent directory of `__filename` (e.g., `"services"`, or `""` for root files).

---

## 3. CommonJS Module System

DroidXScript supports CommonJS modules (`exports`, `module.exports`, `require`, `__filename`, `__dirname`) scoped to each project's `src/` and `data/` directories.

### Resolution Order
1. Relative specifiers (`./`, `../`, `.`, `..`) resolve against the calling file's `__dirname`. `..` is permitted **within** the project root; escaping above root throws `ACCESS_DENIED`.
2. Non-relative specifiers resolve from the project root.
3. If the specifier has no explicit `.js`/`.cjs`/`.mjs`/`.json` extension, resolution checks in order:
   - exact path
   - `.js`, `.cjs`, `.mjs`, `.json`
   - `/index.js`, `/index.cjs`, `/index.mjs`, `/index.json`
4. `.json` files are parsed via `JSON.parse` and returned directly as `module.exports`.
5. Compiled JS modules include `//# sourceURL=<relativePath>` so stack traces report exact module file paths.
6. Circular dependencies return the partial `module.exports` object created before evaluation; maximum recursion depth is `64`.

### Synchronous `require`
All project `src/` files (up to `512 KiB` per file, `4 MB` total preload budget) are preloaded into the isolate before execution.

| API | Parameters | Returns | Errors |
|---|---|---|---|
| `require(specifier)` | `specifier: string` | `any` (`module.exports`) | `INVALID_ARGS`, `ACCESS_DENIED` (path escape or `modules` capability disabled), `IO_ERROR` (not found), `RESOURCE_LIMIT_EXCEEDED` (depth > 64) |
| `require.resolve(specifier)` | `specifier: string` | `string` (resolved canonical relative path) | `INVALID_ARGS`, `ACCESS_DENIED`, `IO_ERROR` |
| `require.async(specifier)` | `specifier: string` | `Promise<any>` — async on-demand loader resolved relative to the calling module's `__filename` | Same as `droidx.require` |
| `require.cache` | — | `Record<string, { id, filename, exports, loaded }>` (keyed by `"script:<path>"` or `"workspace:<path>"`) | — |

### `droidx.require` & `droidx.modules`

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.require(specifier)` | `specifier: string` | `Promise<any>` — loads on-demand from `src/` first, then `data/` (`droidx.fs`), caches under separate `"script:"` / `"workspace:"` keys so `data/` never overwrites `src/`. | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED` (`> 512 KiB`), `IO_ERROR` |
| `droidx.modules.list()` | — | `Promise<string[]>` — relative paths of all files in project `src/`. | `ACCESS_DENIED` |
| `droidx.modules.resolve(specifier)` | `specifier: string` | `string` (synchronous) — resolves against current root file. | `INVALID_ARGS`, `ACCESS_DENIED`, `IO_ERROR` |
| `droidx.modules.clearCache(specifier?)` | `specifier?: string \| null` | `boolean` (synchronous) — clears all cached modules if omitted, or matching module entry if specified. | `INVALID_ARGS`, `ACCESS_DENIED` |

---

## 4. `droidx.device` — Device Telemetry

Capability: `device`. All methods take no arguments.

### `droidx.device.getInfo()`
- **Returns:** `Promise<{ androidVersion: string, sdkLevel: number, manufacturer: string, model: string }>`
- **Errors:** `ACCESS_DENIED`

### `droidx.device.getBattery()`
- **Returns:** `Promise<BatteryInfo>`
  ```ts
  {
    level: number,           // 0..100 or -1 if unknown
    isCharging: boolean,
    status: "charging" | "discharging" | "full" | "not_charging" | "unknown",
    plugged: "none" | "ac" | "usb" | "wireless" | "dock" | "unknown",
    temperatureC: number | null,
    voltageMv: number,       // millivolts or -1
    health: "good" | "overheat" | "dead" | "over_voltage" | "cold" | "failure" | "unknown",
    present: boolean
  }
  ```
- **Errors:** `ACCESS_DENIED`

### `droidx.device.getNetwork()`
- **Returns:** `Promise<NetworkInfo>`
  ```ts
  {
    connected: boolean,
    validated: boolean,
    metered: boolean,
    transport: "wifi" | "cellular" | "ethernet" | "vpn" | "bluetooth" | "other" | "none",
    transports: string[]
  }
  ```
- **Errors:** `ACCESS_DENIED`, `PERMISSION_DENIED`

### `droidx.device.getLocale()`
- **Returns:** `Promise<LocaleInfo>`
  ```ts
  {
    languageTag: string,     // e.g. "en-US", "uz-UZ"
    language: string,
    country: string,
    displayName: string,
    timezoneId: string,      // e.g. "Asia/Tashkent"
    timezoneOffsetMs: number
  }
  ```
- **Errors:** `ACCESS_DENIED`

---

## 5. `droidx.storage` — Per-Project Key-Value Storage

Capability: `storage`. Persisted atomically under `filesDir/storage/<projectId>.json`.

**Quotas:** Key `<= 128` UTF-8 bytes; max `256` keys/project; max `64 KiB` per serialized value; max `512 KiB` total/project. Values must be JSON-serializable (`string`, finite `number`, `boolean`, `null`, plain object, non-sparse array).

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.storage.get(key, defaultValue?)` | `key: string` (non-empty), `defaultValue: any = null` | `Promise<any>` — stored value or `defaultValue` if absent. | `INVALID_ARGS`, `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.storage.set(key, value)` | `key: string`, `value: JsonValue` (not `undefined`) | `Promise<void>` | `INVALID_ARGS`, `QUOTA_EXCEEDED`, `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.storage.remove(key)` | `key: string` | `Promise<void>` | `INVALID_ARGS`, `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.storage.clear()` | — | `Promise<void>` | `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.storage.keys()` | — | `Promise<string[]>` (sorted alphabetically) | `STORAGE_ERROR`, `ACCESS_DENIED` |

---

## 6. `droidx.fs` — Project Data Filesystem

Capability: `fs`. Sandboxed to the project's private `data/` directory (`filesDir/projects/<projectId>/data/`, or `filesDir/repl/data/` in REPL). Path traversal escaping `data/` is blocked.

**Quotas:** Max `512 KiB` per file; max `16 MiB` total per project; max `512` entries returned by `list()`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.fs.readText(path)` | `path: string` | `Promise<string>` (UTF-8) | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `IO_ERROR` |
| `droidx.fs.writeText(path, content)` | `path: string`, `content: string` | `Promise<void>` (creates parent dirs, atomic write) | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `IO_ERROR` |
| `droidx.fs.appendText(path, content)` | `path: string`, `content: string` | `Promise<void>` | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `IO_ERROR` |
| `droidx.fs.readBase64(path)` | `path: string` | `Promise<string>` | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `IO_ERROR` |
| `droidx.fs.writeBase64(path, base64)` | `path: string`, `base64: string` | `Promise<void>` | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `IO_ERROR` |
| `droidx.fs.exists(path?)` | `path: string = ""` | `Promise<boolean>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.fs.stat(path?)` | `path: string = ""` | `Promise<{ exists: boolean, isFile: boolean, isDirectory: boolean, sizeBytes: number, lastModifiedMs: number }>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.fs.list(path?)` | `path: string = ""` | `Promise<Array<{ name: string, isDirectory: boolean, sizeBytes: number, lastModifiedMs: number }>>` | `INVALID_ARGS`, `ACCESS_DENIED`, `IO_ERROR` |
| `droidx.fs.mkdir(path)` | `path: string` | `Promise<void>` (recursive) | `INVALID_ARGS`, `ACCESS_DENIED`, `IO_ERROR` |
| `droidx.fs.remove(path, recursive?)` | `path: string`, `recursive: boolean = false` | `Promise<boolean>` (`true` if removed) | `INVALID_ARGS`, `ACCESS_DENIED`, `IO_ERROR` |
| `droidx.fs.copy(from, to)` | `from: string`, `to: string` | `Promise<void>` | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `IO_ERROR` |
| `droidx.fs.move(from, to)` | `from: string`, `to: string` | `Promise<void>` | `INVALID_ARGS`, `ACCESS_DENIED`, `IO_ERROR` |

---

## 7. `droidx.http` — HTTP/HTTPS Client

Capability: `http`. Uses `HttpURLConnection` (`http://` and `https://` only; cleartext HTTP allowed only for `127.0.0.1` / `localhost` by `network_security_config.xml`).

**Quotas & Security:** Max `512 KiB` request/response body; timeout `100..60,000 ms` (default `15,000 ms`); max `5` redirects; blocks `https -> http` downgrade, non-HTTP schemes, and remote-to-loopback redirects; strips `Authorization`, `Proxy-Authorization`, `Cookie` on cross-origin redirects.

### `droidx.http.createAbortController()`
- **Synchronous.** Returns `{ signal, abort(reason?) }`:
  - `signal`: `{ aborted: boolean, reason: any, addEventListener("abort", fn), removeEventListener("abort", fn) }`
  - `abort(reason?)`: cancels all in-flight `http.request` calls attached to `signal` via `http.abort` (scoped per session).

### `droidx.http.request(options)`
- **Parameters (`options` object):**
  - `url: string` *(required)* — `http://` or `https://` URL.
  - `method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE" | "HEAD" | "OPTIONS"` (default `"GET"`).
  - `headers?: Record<string, string>` — Request headers (no `\r`/`\n`).
  - `body?: string | object` — Plain objects are auto-serialized with `JSON.stringify` and set `Content-Type: application/json; charset=utf-8` if absent. Forbidden on `GET`/`HEAD`.
  - `bodyBase64?: string` — Binary request body encoded as Base64.
  - `multipart?: Array<{ name: string, value?: string, base64?: string, filename?: string, contentType?: string }>` — Builds RFC 7578 `multipart/form-data` payload automatically.
  - `timeoutMs?: number` (`100..60000`, default `15000`).
  - `followRedirects?: boolean` (default `true`).
  - `responseType?: "text" | "json" | "base64"` (default `"text"`).
  - `signal?: AbortSignal` — From `droidx.http.createAbortController().signal`.
- **Returns:** `Promise<HttpResponse>`
  ```ts
  {
    status: number,
    statusText: string,
    ok: boolean,                    // status in 200..299
    url: string,                    // final URL after redirects
    headers: Record<string, string>,// lowercase header names
    body?: string,                  // present when responseType !== "base64"
    bodyBase64?: string,            // present when responseType === "base64"
    data?: any,                     // auto-parsed JSON when responseType === "json"
    json(): any                     // non-enumerable helper parsing response.body
  }
  ```
- **Errors:** `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `RESOURCE_LIMIT_EXCEEDED`, `TIMEOUT`, `NETWORK_ERROR`, `PERMISSION_DENIED`, `CANCELLED`

### Convenience Methods
- `droidx.http.fetch(url, options?)`
- `droidx.http.get(url, options?)`
- `droidx.http.post(url, body?, options?)`
- `droidx.http.put(url, body?, options?)`
- `droidx.http.delete(url, options?)`

---

## 8. `droidx.server` — Embedded Local/LAN HTTP Server

Capability: `server`. Pure-Kotlin `ServerSocket` HTTP/1.1 server. Automatically closed when the isolate stops, resets, or crashes.

**Quotas:** Max `4` servers/session, `16` total globally; max `16` concurrent connections/server; max `384 KiB` request/response body; `15s` JS handler response timeout (`504 Gateway Timeout` on expiry); ports `0` (ephemeral) or `1024..65535`.

### `droidx.server.create()` *(Synchronous)*
Returns an Express-style router `app`:
- `app.use(fn)` / `app.use(prefix, fn)` — Registers middleware `(req, res, next) => { ... }`.
- `app.get(pattern, fn)`, `app.post(...)`, `app.put(...)`, `app.patch(...)`, `app.delete(...)`, `app.all(...)`, `app.route(method, pattern, fn)` — Route patterns support `:param` segments and `*` wildcards.
- `app.listen(portOrOptions = 0)` — Calls `droidx.server.start(opts, dispatcher)` and returns `Promise<ServerInfo>`.
- `app.close()` — Stops the bound server (`Promise<boolean>`).

### `droidx.server.start(optionsOrHandler, maybeHandler?)`
- **Parameters:**
  - `options?: { host?: "127.0.0.1" | "localhost" | "0.0.0.0", port?: number }` (default `{ host: "127.0.0.1", port: 0 }`).
  - `handler: (req, res) => void | Promise<void>` *(required)*.
- **Returns:** `Promise<ServerInfo>`
  ```ts
  {
    serverId: string,
    host: "127.0.0.1" | "0.0.0.0",
    port: number,
    url: string,        // "http://127.0.0.1:<port>"
    lanUrls: string[],  // populated when host === "0.0.0.0"
    requestCount: number,
    startedAtMs: number,
    close(): Promise<boolean>
  }
  ```
- **Inbound `req` object:** `{ requestId, serverId, method, path, url, query: Record<string, string>, queryAll: Record<string, string[]>, headers: Record<string, string>, body: string, bodyBase64: string, remoteAddress: string, params: Record<string, string>, json(): any }`.
- **Outbound `res` object:**
  - `res.sent: boolean` (getter)
  - `res.status(code, text?)`, `res.header(name, value)`, `res.set(name, value)` (chainable)
  - `res.text(str)`, `res.html(str)`, `res.json(data)`, `res.binary(base64, contentType?)`, `res.redirect(location, code = 302)`, `res.send(body)` → each returns `Promise<{ delivered: boolean }>`.
- **Errors:** `INVALID_ARGS`, `QUOTA_EXCEEDED`, `PERMISSION_DENIED`, `IO_ERROR`, `ACCESS_DENIED`

### Other Server Methods
- `droidx.server.stop(serverId: string): Promise<boolean>`
- `droidx.server.list(): Promise<ServerInfo[]>`
- `droidx.server.stopAll(): Promise<number>` (count stopped)

---

## 9. `droidx.time` — Timers & Clocks

Capability: `time`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.time.sleep(ms)` | `ms: number` (`0..300,000` ms) | `Promise<void>` | `INVALID_ARGS`, `CANCELLED`, `ACCESS_DENIED` |
| `droidx.time.now()` | — | `Promise<{ epochMs: number, monotonicMs: number }>` | `ACCESS_DENIED` |
| `droidx.time.setTimeout` | Alias for global `setTimeout` | `number` | — |
| `droidx.time.clearTimeout` | Alias for global `clearTimeout` | `void` | — |
| `droidx.time.setInterval` | Alias for global `setInterval` | `number` | — |
| `droidx.time.clearInterval` | Alias for global `clearInterval` | `void` | — |

---

## 10. `droidx.clipboard` — System Clipboard

Capability: `clipboard`. Max `256 KiB` text payload. On Android 10+ (API 29+), `getText()` returns `null` when DroidXScript does not have window focus.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.clipboard.getText()` | — | `Promise<string \| null>` | `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |
| `droidx.clipboard.setText(text, label?)` | `text: string`, `label: string = "DroidXScript"` | `Promise<void>` | `INVALID_ARGS`, `QUOTA_EXCEEDED`, `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |

---

## 11. `droidx.ui` — Toasts & Material Dialogs

Capability: `ui`. Dialog methods (`alert`, `confirm`, `prompt`) serialize one at a time and require an active foreground `Activity` (`MainActivity`).

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.ui.toast(message, long?)` | `message: string`, `long: boolean = false` | `Promise<void>` | `INVALID_ARGS`, `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |
| `droidx.ui.alert(title, message?)` | `title: string = "Alert"`, `message: string = ""` | `Promise<void>` | `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |
| `droidx.ui.confirm(title, message?)` | `title: string = "Confirm"`, `message: string = ""` | `Promise<boolean>` | `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |
| `droidx.ui.prompt(title, message?, defaultValue?)` | `title: string = "Input"`, `message: string = ""`, `defaultValue: string = ""` | `Promise<string \| null>` (`null` if cancelled) | `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |

---

## 12. `droidx.crypto` — Hashing, HMAC, Random & Base64

Capability: `crypto`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.crypto.sha256(input, encoding?)` | `input: string`, `encoding: "utf8" \| "base64" = "utf8"` | `Promise<string>` (64-char lowercase hex) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.crypto.hmacSha256(key, input, encoding?)` | `key: string` (non-empty), `input: string`, `encoding: "utf8" \| "base64" = "utf8"` | `Promise<string>` (64-char lowercase hex) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.crypto.randomUUID()` | — | `Promise<string>` (RFC 4122 v4 UUID) | `ACCESS_DENIED` |
| `droidx.crypto.randomBytes(length)` | `length: number` (integer `1..4096`) | `Promise<string>` (Base64) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.crypto.base64Encode(input)` | `input: string` (UTF-8) | `Promise<string>` (Base64) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.crypto.base64Decode(base64)` | `base64: string` | `Promise<string>` (UTF-8) | `INVALID_ARGS`, `ACCESS_DENIED` |

---

## 13. `droidx.notifications` — Android Notifications

Capability: `notifications`. On Android 13+ (API 33+), requires `POST_NOTIFICATIONS` permission.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.notifications.show(titleOrOptions, body?)` | Either `(title: string, body?: string)` OR `{ id?: string (<=64 chars), title?: string (<=256), body?: string (<=4096), priority?: "default" \| "high" \| "low", ongoing?: boolean, silent?: boolean }` | `Promise<{ id: string, shown: true }>` | `INVALID_ARGS`, `PERMISSION_DENIED`, `ACCESS_DENIED` |
| `droidx.notifications.cancel(id)` | `id: string` (non-empty) | `Promise<boolean>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.notifications.cancelAll()` | — | `Promise<number>` (count cancelled for this project) | `ACCESS_DENIED` |
| `droidx.notifications.areEnabled()` | — | `Promise<boolean>` | `ACCESS_DENIED` |

---

## 14. `droidx.lifecycle` — Background Lifecycle & Keep-Alive

Capability: `lifecycle`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.lifecycle.getState()` | — | `Promise<{ projectId: string, isBackground: boolean, trigger: string, keepAlive: boolean }>` | `ACCESS_DENIED` |
| `droidx.lifecycle.isBackground()` | — | `Promise<boolean>` | `ACCESS_DENIED` |
| `droidx.lifecycle.keepAlive(enabled?)` | `enabled: boolean = true` | `Promise<{ keepAlive: boolean, isBackground: boolean, applied: boolean }>` (passing `false` in background signals graceful completion) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.lifecycle.onStop(handler)` | `handler: (info: { reason?: string }) => void \| Promise<void>` | `Promise<void>` — receives up to `1500 ms` grace period before background isolate termination. | `INVALID_ARGS`, `ACCESS_DENIED` |

---

## 15. `droidx.scheduler` — Android JobScheduler

Capability: `scheduler`. Backed by native `JobScheduler` with `setPersisted(true)` (survives reboot). Max `16` jobs/project. Project scripts can only manage their own jobs (`projectId` override allowed in REPL only).

**Job Record Shape:** `{ jobId, projectId, projectName, kind: "ONCE" | "PERIODIC", delaySeconds, intervalMinutes, requiresNetwork, requiresCharging, workName, createdAtMs, schedulerJobId, lastRunState, state }`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.scheduler.scheduleOnce(options?)` | `{ jobId?: string, projectId?: string, delaySeconds?: number (0..2592000), requiresNetwork?: boolean, requiresCharging?: boolean }` | `Promise<ScheduledJobRecord>` | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `INTERNAL_ERROR` |
| `droidx.scheduler.schedulePeriodic(options)` | `{ intervalMinutes: number (15..43200), jobId?: string, projectId?: string, requiresNetwork?: boolean, requiresCharging?: boolean }` | `Promise<ScheduledJobRecord>` | `INVALID_ARGS`, `ACCESS_DENIED`, `QUOTA_EXCEEDED`, `INTERNAL_ERROR` |
| `droidx.scheduler.list(projectId?)` | `projectId?: string` | `Promise<ScheduledJobRecord[]>` | `ACCESS_DENIED` |
| `droidx.scheduler.cancel(jobId, projectId?)` | `jobId: string` (`[A-Za-z0-9._-]{1,64}`), `projectId?: string` | `Promise<boolean>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.scheduler.cancelAll(projectId?)` | `projectId?: string` | `Promise<number>` | `ACCESS_DENIED` |

---

## 16. `droidx.env` — Per-Project Environment Variables & Secrets

Capability: `env`. Read-only from scripts (managed via Project **Policy** tab; encrypted at rest via Android Keystore AES-256-GCM; excluded from default `.droidx.zip` exports). In REPL, returns empty/not-found.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.env.get(key, defaultValue?)` | `key: string`, `defaultValue: any = null` | `Promise<string \| any>` | `INVALID_ARGS`, `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.env.has(key)` | `key: string` | `Promise<boolean>` | `INVALID_ARGS`, `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.env.keys()` | — | `Promise<string[]>` | `STORAGE_ERROR`, `ACCESS_DENIED` |
| `droidx.env.all()` | — | `Promise<Record<string, string>>` | `STORAGE_ERROR`, `ACCESS_DENIED` |

---

## 17. `droidx.events` — Cross-Project Event Bus & System Triggers

Capability: `events`. In-process pub/sub bus (`64` subscriptions/session, `32` recent events buffer, `64 KiB` max event payload, topic `1..128` chars; `"*"` matches all topics).

**Event Object Shape:** `{ id: number, topic: string, sourceProjectId: string, payload: any, timestampMs: number }`.

**System Event Topics (emitted while `DroidXForegroundService` is running, `sourceProjectId === "system"`):**
`system.power.connected`, `system.power.disconnected`, `system.battery.low`, `system.battery.okay`, `system.screen.on`, `system.screen.off`, `system.user.present`, `system.network.available`, `system.network.lost`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.events.emit(topic, payload?)` | `topic: string`, `payload?: JsonValue` | `Promise<{ id: number, topic: string, timestampMs: number }>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.events.on(topic, handler)` | `topic: string` (or `"*"`), `handler: (event) => void` | `Promise<string>` (`subId`) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.events.once(topic, handler)` | `topic: string`, `handler: (event) => void` | `Promise<string>` (`subId`, auto-unsubscribes after first event) | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.events.off(subId)` | `subId: string` | `Promise<boolean>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.events.recent(topic?, limit?)` | `topic?: string`, `limit?: number` (`1..32`) | `Promise<BusEvent[]>` | `ACCESS_DENIED` |

---

## 18. `droidx.intents` — Android Intents & Sharing

Capability: `intents`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.intents.getLastIntent(consume?)` | `consume: boolean = false` | `Promise<{ action: string, mimeType: string \| null, text: string \| null, subject: string \| null, projectId: string \| null, receivedAtMs: number } \| null>` (intents targeting another `projectId` are hidden) | `ACCESS_DENIED` |
| `droidx.intents.openUrl(url)` | `url: string` (blocks `file:`, `javascript:`, `data:` schemes) | `Promise<true>` | `INVALID_ARGS`, `ACCESS_DENIED`, `UNSUPPORTED` |
| `droidx.intents.shareText(text, title?)` | `text: string` (truncated at `256 KiB`), `title?: string` | `Promise<true>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.intents.launchApp(packageName)` | `packageName: string` | `Promise<boolean>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.intents.sendBroadcast(action, extras?, packageName?)` | `action: string`, `extras?: Record<string, any>`, `packageName?: string` | `Promise<true>` | `INVALID_ARGS`, `PERMISSION_DENIED`, `ACCESS_DENIED` |

---

## 19. `droidx.permissions` — Runtime Android Permissions

Capability: `permissions`. Requests require an active foreground `Activity`.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.permissions.check(permission)` | `permission: string` (e.g. `"android.permission.CAMERA"`) | `Promise<{ permission: string, granted: boolean, status: "granted" \| "denied" }>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.permissions.checkMultiple(permissions)` | `permissions: string[]` | `Promise<Record<string, boolean>>` | `INVALID_ARGS`, `ACCESS_DENIED` |
| `droidx.permissions.request(permission)` | `permission: string` | `Promise<{ permission: string, granted: boolean, status: "granted" \| "denied" }>` | `INVALID_ARGS`, `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |
| `droidx.permissions.requestMultiple(permissions)` | `permissions: string[]` | `Promise<Record<string, boolean>>` | `INVALID_ARGS`, `UNSUPPORTED`, `CANCELLED`, `ACCESS_DENIED` |

---

## 20. `droidx.android` — Reflection-based Android API Runtime

Capability: `android`. Governed by per-session `AccessController` (`FULL_HOST_ACCESS` or `STRICT`). Non-callback native handles are automatically garbage-collected via `FinalizationRegistry` when unreferenced, and can be deterministically released via `$release()`, `release()`, or `using()`.

**Quotas:** Max `512` active handles/session; max `64` callbacks/session; max `512` elements per converted array/collection/map; max `65,536` bytes per `byte[]` array/hint.

### Context, Services & Instantiation
| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.android.getContext()` | — | `Promise<HandleProxy>` (`Application` context in `FULL_HOST_ACCESS`; `ContextWrapper` in `STRICT`) | `INTERNAL_ERROR`, `RESOURCE_LIMIT_EXCEEDED`, `ACCESS_DENIED` |
| `droidx.android.getActivity()` | — | `Promise<HandleProxy>` (foreground `Activity`; blocked in default `STRICT` mode) | `INVOCATION_ERROR`, `ACCESS_DENIED` |
| `droidx.android.getSystemService(name, options?)` | `name: string`, `options?: { mainThread?: boolean }` | `Promise<HandleProxy>` | `INVALID_ARGS`, `ACCESS_DENIED`, `PERMISSION_DENIED`, `INVOCATION_ERROR` |
| `droidx.android.newInstance(className, args?, options?)` | `className: string`, `args: any[] = []`, `options?: { mainThread?: boolean }` | `Promise<HandleProxy>` | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED`, `INVOCATION_ERROR`, `RESOURCE_LIMIT_EXCEEDED` |

### Invocation & Field Access
| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.android.invokeStatic(className, method, args?, options?)` | `className: string`, `method: string`, `args: any[] = []`, `options?: { mainThread?: boolean }` | `Promise<any>` | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED`, `PERMISSION_DENIED`, `INVOCATION_ERROR` |
| `droidx.android.invoke(handleOrId, method, args?, options?)` | `handleOrId: HandleProxy \| string`, `method: string`, `args: any[] = []`, `options?: { mainThread?: boolean }` | `Promise<any>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED`, `PERMISSION_DENIED`, `INVOCATION_ERROR` |
| `droidx.android.getStaticField(className, field)` | `className: string`, `field: string` | `Promise<any>` | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED` |
| `droidx.android.getField(handleOrId, field)` | `handleOrId: HandleProxy \| string`, `field: string` | `Promise<any>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED` |
| `droidx.android.setStaticField(className, field, value, options?)` | `className: string`, `field: string`, `value: any`, `options?: { mainThread?: boolean }` | `Promise<void>` (blocks `final` fields) | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED`, `INVOCATION_ERROR` |
| `droidx.android.setField(handleOrId, field, value, options?)` | `handleOrId: HandleProxy \| string`, `field: string`, `value: any`, `options?: { mainThread?: boolean }` | `Promise<void>` (blocks `final` fields) | `INVALID_ARGS`, `HANDLE_NOT_FOUND`, `METHOD_NOT_FOUND`, `ACCESS_DENIED`, `INVOCATION_ERROR` |

### Handle-Backed JVM Arrays
| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.android.newArray(componentType, spec)` | `componentType: string` (e.g. `"byte"`, `"int"`, `"java.lang.String"`), `spec: number \| any[] \| { length?, values?, base64? }` | `Promise<HandleProxy>` | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `ACCESS_DENIED`, `RESOURCE_LIMIT_EXCEEDED` |
| `droidx.android.arrayLength(handleOrId)` | `handleOrId: HandleProxy \| string` | `Promise<number>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND` |
| `droidx.android.arrayGet(handleOrId, index)` | `handleOrId: HandleProxy \| string`, `index: number` | `Promise<any>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND` |
| `droidx.android.arraySet(handleOrId, index, value)` | `handleOrId: HandleProxy \| string`, `index: number`, `value: any` | `Promise<void>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND` |
| `droidx.android.arrayToBase64(handleOrId)` | `handleOrId: HandleProxy \| string` (`byte[]` handle) | `Promise<string>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND` |

### Host → JS Callbacks & Adapters
Registered `BroadcastReceiver`, `NetworkCallback`, `ContentObserver`, and `SensorEventListener` handles automatically unregister from Android OS on handle release or isolate session close.

| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.android.createCallback(interfaceName, handlers)` | `interfaceName: string`, `handlers: Function \| Record<string, Function>` | `Promise<HandleProxy>` | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `ACCESS_DENIED`, `RESOURCE_LIMIT_EXCEEDED` |
| `droidx.android.createBroadcastReceiver(onReceive)` | `onReceive: (context, intent) => void \| { onReceive }` | `Promise<HandleProxy>` | `INVALID_ARGS`, `ACCESS_DENIED`, `RESOURCE_LIMIT_EXCEEDED` |
| `droidx.android.createNetworkCallback(handlers)` | `handlers: { onAvailable?, onLost?, onCapabilitiesChanged?, onLinkPropertiesChanged?, onUnavailable?, onLosing?, onBlockedStatusChanged? }` | `Promise<HandleProxy>` | `INVALID_ARGS`, `ACCESS_DENIED`, `RESOURCE_LIMIT_EXCEEDED` |
| `droidx.android.createContentObserver(onChange)` | `onChange: (selfChange, uri) => void \| { onChange }` | `Promise<HandleProxy>` | `INVALID_ARGS`, `ACCESS_DENIED`, `RESOURCE_LIMIT_EXCEEDED` |

### Lifecycle, Introspection, Proxies & Type Hints
| Method | Parameters | Returns | Errors |
|---|---|---|---|
| `droidx.android.using(fn)` | `fn: async (scope: { track(h): h }) => T` | `Promise<T>` — releases all tracked handles in reverse order in `finally`. | `INVALID_ARGS` |
| `droidx.android.release(handleOrId)` | `handleOrId: HandleProxy \| string` | `Promise<boolean>` | `INVALID_ARGS` |
| `droidx.android.releaseAll()` | — | `Promise<number>` (count released) | `ACCESS_DENIED` |
| `droidx.android.describe(handleOrId)` | `handleOrId: HandleProxy \| string` | `Promise<{ className: string, handle?: string, methods: string[], fields: string[] }>` | `INVALID_ARGS`, `HANDLE_NOT_FOUND`, `ACCESS_DENIED` |
| `droidx.android.inspect(target)` | `target: string \| HandleProxy \| ClassProxy` | `Promise<{ className, handle?, isInterface, isEnum, constructors: Array<{ parameterTypes, isVarArgs }>, methods: Array<{ name, parameterTypes, returnType, isStatic, isVarArgs }>, fields: Array<{ name, type, isStatic, isFinal }> }>` | `INVALID_ARGS`, `CLASS_NOT_FOUND`, `HANDLE_NOT_FOUND`, `ACCESS_DENIED` |
| `droidx.android.getAccessMode()` | — | `Promise<"FULL_HOST_ACCESS" \| "STRICT">` | `ACCESS_DENIED` |
| `droidx.android.class(className)` | `className: string` *(synchronous)* | `ClassProxy` | Throws `INVALID_ARGS` if blank |
| `droidx.android.typed(typeName, value)` | `typeName: "boolean" \| "byte" \| "short" \| "int" \| "long" \| "float" \| "double" \| "char" \| "string" \| "byte[]" \| "bytes"`, `value: any` *(synchronous)* | `{ __type: typeName, value }` — disambiguates Java overloads. | — |

### `HandleProxy` & `ClassProxy` Shorthands
- **`HandleProxy` properties:** `.$handle`, `.$className`, `.$callbackId`, `.$release()`, `.$get(field)`, `.$set(field, value, opts?)`, `.$invoke(method, args?, opts?)`, `.$describe()`, `.$inspect()`, and any `<methodName>(...args)` which dispatches `android.invoke`.
- **`ClassProxy` properties:** `.$className`, `.$new(...args)`, `.$get(field)`, `.$set(field, value, opts?)`, `.$invoke(method, args?, opts?)`, `.$describe()`, `.$inspect()`, and any `<staticMethodName>(...args)` which dispatches `android.invokeStatic`.
