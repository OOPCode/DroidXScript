package uz.droidxscript.ui

data class ApiDocEntry(
    val category: String,
    val namespace: String,
    val title: String,
    val summary: String,
    val signature: String,
    val exampleSnippet: String,
)

object ApiCatalog {

    val CATEGORIES = listOf(
        "All",
        "Core",
        "Network",
        "Storage & FS",
        "Android API",
        "Background",
        "System",
    )

    val ENTRIES: List<ApiDocEntry> = listOf(
        ApiDocEntry(
            category = "Core",
            namespace = "device",
            title = "Device Info & Telemetry",
            summary = "Inspect hardware, OS SDK level, battery status, active network transport, and device locale.",
            signature = "droidx.device.{getInfo, getBattery, getNetwork, getLocale}()",
            exampleSnippet = """
                const info = await droidx.device.getInfo();
                const battery = await droidx.device.getBattery();
                ({ model: info.model, sdk: info.sdkLevel, battery: battery.level });
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Core",
            namespace = "time",
            title = "Timers & Sleep",
            summary = "Standard JS timers plus async sleep(ms) backed by per-isolate coroutines.",
            signature = "setTimeout(fn, ms), setInterval(fn, ms), clearTimeout(id), clearInterval(id), droidx.time.sleep(ms), droidx.time.now()",
            exampleSnippet = """
                await droidx.time.sleep(250);
                await droidx.time.now();
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Core",
            namespace = "crypto",
            title = "Crypto & Encoding",
            summary = "SHA-256, HMAC-SHA256, UUID v4, secure random bytes, and Base64 helpers.",
            signature = "droidx.crypto.{sha256, hmacSha256, randomUUID, randomBytes, base64Encode, base64Decode}(...)",
            exampleSnippet = """
                const uuid = await droidx.crypto.randomUUID();
                const hash = await droidx.crypto.sha256("hello-droidx");
                ({ uuid, hash });
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Core",
            namespace = "modules",
            title = "Module Loader (require)",
            summary = "Load project src/ modules synchronously with require() or dynamically from data/ with await droidx.require().",
            signature = "require(specifier), await droidx.require(specifier), droidx.modules.{list, resolve, clearCache}(...)",
            exampleSnippet = """await droidx.modules.list();""",
        ),
        ApiDocEntry(
            category = "Network",
            namespace = "http",
            title = "HTTP Client, Multipart & Abort",
            summary = "Outbound HTTP/HTTPS client supporting JSON/text/binary, multipart form-data, and AbortController cancellation.",
            signature = "droidx.http.{fetch, request, get, post, put, delete, createAbortController}(...)",
            exampleSnippet = """
                const ctrl = droidx.http.createAbortController();
                const res = await droidx.http.get("https://httpbin.org/get", { signal: ctrl.signal, timeoutMs: 5000 });
                ({ status: res.status, ok: res.ok });
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Network",
            namespace = "server",
            title = "Local HTTP Server",
            summary = "Host Express-style HTTP endpoints on localhost (127.0.0.1) or LAN (0.0.0.0) backed by Java ServerSocket.",
            signature = "droidx.server.create() -> app.{use, get, post, put, patch, delete, all, listen, close}(), droidx.server.{start, list, stop, stopAll}",
            exampleSnippet = """
                const app = droidx.server.create();
                app.get("/ping", (_req, res) => res.json({ pong: true }));
                const info = await app.listen({ port: 0, host: "127.0.0.1" });
                const reply = await droidx.http.get(info.url + "/ping");
                await app.close();
                reply.json();
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Storage & FS",
            namespace = "storage",
            title = "Key-Value Storage",
            summary = "Per-project persistent JSON key-value store.",
            signature = "droidx.storage.{get, set, remove, clear, keys}(...)",
            exampleSnippet = """
                await droidx.storage.set("demoKey", { ok: true });
                await droidx.storage.get("demoKey");
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Storage & FS",
            namespace = "fs",
            title = "Project Filesystem (data/)",
            summary = "Sandboxed file operations inside the project's data/ folder.",
            signature = "droidx.fs.{readText, writeText, appendText, readBase64, writeBase64, exists, stat, list, mkdir, remove, copy, move}(...)",
            exampleSnippet = """
                await droidx.fs.writeText("hello.txt", "DroidX FS");
                await droidx.fs.readText("hello.txt");
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Storage & FS",
            namespace = "env",
            title = "Environment Variables & Secrets",
            summary = "Read per-project config keys & API secrets excluded from ZIP exports by default.",
            signature = "droidx.env.{get(key, defaultValue?), has(key), keys(), all()}",
            exampleSnippet = """await droidx.env.keys();""",
        ),
        ApiDocEntry(
            category = "Android API",
            namespace = "android",
            title = "Reflection Runtime & Introspection",
            summary = "Call public Android/JVM classes, inspect signatures, wrap callbacks, and auto-release handles with using().",
            signature = "droidx.android.{getContext, getActivity, getSystemService, class, newInstance, invokeStatic, invoke, inspect, describe, using, createCallback, createBroadcastReceiver, createNetworkCallback, createContentObserver, release, releaseAll}",
            exampleSnippet = """
                const desc = await droidx.android.inspect("android.os.Build");
                const brand = await droidx.android.getStaticField("android.os.Build", "BRAND");
                ({ brand, fieldsCount: desc.fields.length });
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "Android API",
            namespace = "permissions",
            title = "Android Permissions",
            summary = "Check and request Android runtime permissions cleanly via Activity.",
            signature = "droidx.permissions.{check, checkMultiple, request, requestMultiple}(...)",
            exampleSnippet = """await droidx.permissions.check("android.permission.INTERNET");""",
        ),
        ApiDocEntry(
            category = "Android API",
            namespace = "ui",
            title = "Material Dialogs & Toasts",
            summary = "Render native Material 3 alert, confirm, and prompt dialogs or Android Toasts.",
            signature = "droidx.ui.{toast, alert, confirm, prompt}(...)",
            exampleSnippet = """await droidx.ui.toast("Hello from DroidXScript!");""",
        ),
        ApiDocEntry(
            category = "Android API",
            namespace = "clipboard",
            title = "System Clipboard",
            summary = "Read and write clipboard text.",
            signature = "droidx.clipboard.{getText, setText}(...)",
            exampleSnippet = """await droidx.clipboard.setText("DroidXScript");""",
        ),
        ApiDocEntry(
            category = "Background",
            namespace = "lifecycle",
            title = "Background Lifecycle",
            summary = "Inspect execution state, enable runtime keep-alive, and register graceful 1.5s onStop hooks.",
            signature = "droidx.lifecycle.{getState, isBackground, keepAlive, onStop}(...)",
            exampleSnippet = """await droidx.lifecycle.getState();""",
        ),
        ApiDocEntry(
            category = "Background",
            namespace = "scheduler",
            title = "Native JobScheduler",
            summary = "Schedule reboot-persisted one-shot and periodic (>= 15 min) background jobs.",
            signature = "droidx.scheduler.{scheduleOnce, schedulePeriodic, list, cancel, cancelAll}(...)",
            exampleSnippet = """await droidx.scheduler.list();""",
        ),
        ApiDocEntry(
            category = "Background",
            namespace = "notifications",
            title = "Android Notifications",
            summary = "Post, update, and cancel Android notifications via configurable channels.",
            signature = "droidx.notifications.{show, cancel, cancelAll, areEnabled}(...)",
            exampleSnippet = """await droidx.notifications.areEnabled();""",
        ),
        ApiDocEntry(
            category = "System",
            namespace = "events",
            title = "Event Bus & System Triggers",
            summary = "Emit and subscribe to cross-project events and live OS triggers (power, battery, screen, network).",
            signature = "droidx.events.{emit(topic, payload), on(topic, fn), once(topic, fn), off(subId), recent(topic?, limit?)}",
            exampleSnippet = """
                await droidx.events.emit("demo.ping", { at: Date.now() });
                await droidx.events.recent("demo.ping", 5);
            """.trimIndent(),
        ),
        ApiDocEntry(
            category = "System",
            namespace = "intents",
            title = "Android Intents & Sharing",
            summary = "Inspect inbound share/launch intents, open URLs, share text, launch apps by package, or send broadcasts.",
            signature = "droidx.intents.{getLastIntent, openUrl, shareText, launchApp, sendBroadcast}(...)",
            exampleSnippet = """await droidx.intents.getLastIntent();""",
        ),
    )
}
