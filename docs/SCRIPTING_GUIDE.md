# DroidXScript — Scripting Guide

This guide walks through practical patterns for building multi-file JavaScript projects, background services, local HTTP APIs, and native Android integrations in DroidXScript.

For exact method signatures, return schemas, and error codes, see [JS_API_REFERENCE.md](JS_API_REFERENCE.md).

---

## 1. Project Layout

Every project in DroidXScript is isolated under its own workspace:

```text
<Project>/
├── src/          # JavaScript & JSON source files (preloaded for sync require())
│   ├── main.js   # Default entry point (changeable in Files tab)
│   ├── utils/
│   │   └── math.js
│   └── config.json
├── data/         # Runtime data files accessible via droidx.fs.* and await droidx.require(...)
├── storage       # Key-value JSON store (droidx.storage.*)
├── env           # Encrypted secrets & config (droidx.env.*, configured in Policy tab)
└── policy        # Per-project capability toggles & FULL / STRICT reflection mode
```

---

## 2. Writing Multi-File Modules (CommonJS)

DroidXScript uses CommonJS (`exports`, `module.exports`, `require`, `__filename`, `__dirname`).

### Exporting & Importing in `src/`
```javascript
// src/utils/format.js
exports.greeting = (name) => `Hello, ${name} (from ${__filename})`;
```

```javascript
// src/services/worker.js
const { greeting } = require("../utils/format"); // ../ resolves safely inside src/
const config = require("../config.json");        // .json parsed automatically
const lib = require("../lib");                   // resolves lib/index.js

console.log(greeting(config.user), "in dir:", __dirname);
```

### Loading Runtime Files from `data/`
Files written at runtime via `droidx.fs.writeText(...)` live in `data/`. Load them asynchronously with `droidx.require(...)` or `require.async(...)`:

```javascript
await droidx.fs.writeText("plugins/greeter.js", "exports.hi = (n) => 'Hi ' + n;");
const greeter = await droidx.require("plugins/greeter");
console.log(greeter.hi("DroidX"));
```

> **Note:** ES module `import` / `export` syntax is not supported; always use CommonJS `require` / `module.exports`.

---

## 3. Top-Level `await` & REPL Persistence

- You can use top-level `await` directly without wrapping your script in `(async () => { ... })()`.
- **REPL tip:** Synchronous evaluations (`const x = 42;`) persist `let`/`const` bindings across runs. Scripts containing top-level `await` run inside an async function wrapper, so store cross-run state on `globalThis` when using top-level `await`:
  ```javascript
  globalThis.info = await droidx.device.getInfo();
  ```

---

## 4. Networking & `AbortController`

```javascript
// JSON POST with custom header & timeout
const res = await droidx.http.post(
  "https://httpbin.org/post",
  { hello: "world" },
  { headers: { "X-Client": "DroidX" }, timeoutMs: 10000 }
);
if (res.ok) {
  console.log(res.json());
}

// Cancel an in-flight request after 2 seconds
const ctrl = droidx.http.createAbortController();
setTimeout(() => ctrl.abort("timeout"), 2000);
try {
  await droidx.http.get("https://httpbin.org/delay/5", { signal: ctrl.signal });
} catch (err) {
  console.warn("Aborted:", err.code); // "CANCELLED"
}
```

### Multipart File Upload
```javascript
const b64 = await droidx.fs.readBase64("report.txt");
await droidx.http.request({
  url: "https://httpbin.org/post",
  method: "POST",
  multipart: [
    { name: "title", value: "Daily Report" },
    { name: "file", filename: "report.txt", contentType: "text/plain", base64: b64 }
  ]
});
```

---

## 5. Hosting a Local / LAN HTTP Server

```javascript
const app = droidx.server.create();

app.use((req, res, next) => {
  res.header("X-Powered-By", "DroidXScript");
  next();
});

app.get("/health", (_req, res) => {
  res.json({ ok: true, ts: Date.now() });
});

app.get("/items/:id", (req, res) => {
  res.json({ id: req.params.id, tags: req.queryAll.tag || [] });
});

// Bind to localhost (127.0.0.1) or LAN (0.0.0.0)
const info = await app.listen({ host: "127.0.0.1", port: 8080 });
console.log("Listening at:", info.url);

// Keep alive in background & close cleanly on stop
await droidx.lifecycle.keepAlive(true);
await droidx.lifecycle.onStop(async () => {
  await app.close();
  console.log("Server stopped cleanly");
});
```

---

## 6. Calling Native Android APIs (`droidx.android.*`)

### Basic Calls & Scoped Resource Cleanup
Always prefer `droidx.android.using(...)` for temporary native handles so resources (including `AutoCloseable` streams) are deterministically released:

```javascript
const summary = await droidx.android.using(async (scope) => {
  const sensorMgr = scope.track(await droidx.android.getSystemService("sensor"));
  const sensors = await sensorMgr.getSensorList(-1); // List<Sensor> -> array of handles
  sensors.forEach((s) => scope.track(s));
  const firstName = sensors.length > 0 ? await sensors[0].getName() : "none";
  return { count: sensors.length, firstName };
});
console.log(summary);
```

### Disambiguating Overloads & Running on Main Thread
```javascript
const MathCls = droidx.android.class("java.lang.Math");
const maxLong = await MathCls.max(
  droidx.android.typed("long", 10),
  droidx.android.typed("long", 25)
);

// Inspect any Android class or handle to discover signatures
const meta = await droidx.android.inspect("android.os.Build");
console.log(meta.fields.map((f) => f.name));
```

### Host → JS Callbacks (Auto-Unregistered on Stop)
```javascript
const cm = await droidx.android.getSystemService("connectivity");
const cb = await droidx.android.createNetworkCallback({
  onAvailable: (net) => console.log("Network up:", net.$handle),
  onLost: () => console.log("Network lost")
});
await cm.registerDefaultNetworkCallback(cb);
// Automatically unregistered when cb.$release() is called or isolate stops
```

### Checking & Requesting Runtime Permissions
```javascript
const status = await droidx.permissions.check("android.permission.CAMERA");
if (!status.granted) {
  const req = await droidx.permissions.request("android.permission.CAMERA");
  console.log("Camera granted:", req.granted);
}
```

---

## 7. Long-Running Background Services, Watchdog & Scheduling

1. In the project's **Policy** tab, enable:
   - **Keep Alive in Background** (keeps the isolate alive inside `DroidXForegroundService`)
   - **Auto-Restart on Crash (Watchdog)** (automatic `5s → 15s → 60s` recovery)
   - Optionally **Acquire Partial Wake Lock** (auto-renewed every 45 min) and **Auto-Start on Device Boot**.
2. In **Permissions**, grant **Ignore Battery Optimizations (Doze Exempt)** for reliable background survival.
3. Use `droidx.lifecycle.onStop(...)` to flush state (up to `1500 ms` grace period) before shutdown:

```javascript
await droidx.lifecycle.keepAlive(true);

const timer = setInterval(async () => {
  const battery = await droidx.device.getBattery();
  if (battery.level <= 15 && !battery.isCharging) {
    await droidx.notifications.show({
      id: "low-bat",
      title: "Low Battery Alert",
      body: `Battery at ${battery.level}%`,
      priority: "high"
    });
  }
}, 60_000);

await droidx.lifecycle.onStop(async ({ reason }) => {
  clearInterval(timer);
  await droidx.storage.set("lastStop", { reason, at: Date.now() });
});
```

### Periodic Background Jobs (Survives Reboot)
```javascript
await droidx.scheduler.schedulePeriodic({
  jobId: "hourly-sync",
  intervalMinutes: 60, // Android JobScheduler minimum is 15 minutes
  requiresNetwork: true
});
```

---

## 8. Cross-Project Event Bus & Secrets

```javascript
// Read secret configured in Project Policy tab (excluded from ZIP exports by default)
const token = await droidx.env.get("API_TOKEN");

// Listen to OS system events (active while ForegroundService is running)
await droidx.events.on("system.power.connected", (ev) => {
  console.log("Charger connected at", ev.timestampMs);
});

// Publish custom event to other projects
await droidx.events.emit("sync.completed", { items: 12 });
```

---

## 9. Handling Share Intents & Debugging Tips

- **Share-to-DroidX / Process Text:** Share text from any Android app to DroidXScript, then read it in your script:
  ```javascript
  const intent = await droidx.intents.getLastIntent(true); // consume = true
  if (intent && intent.text) {
    console.log("Shared text:", intent.text);
  }
  ```
- **Error Handling:** Always inspect `err.code` (e.g., `ACCESS_DENIED`, `PERMISSION_DENIED`, `TIMEOUT`, `QUOTA_EXCEEDED`) for deterministic error handling.
- **Diagnostics:** Open the project's **Console** tab (or **Background & Jobs → Live**) to monitor isolate uptime, heap limit, active timers, reflection handle/callback counts, and filter/search logs.
