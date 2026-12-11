package uz.droidxscript.projects

/**
 * Starter template definition used when creating a new DroidXScript project.
 */
data class ProjectTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
    val mainCode: String,
    val extraSrcFiles: Map<String, String> = emptyMap(),
    val extraDataFiles: Map<String, String> = emptyMap(),
    val keepAlive: Boolean = false,
    val restartOnCrash: Boolean = false,
)

object ProjectTemplates {

    val DEFAULT_STARTER_SCRIPT: String = """
        const info = await droidx.device.getInfo();
        console.log("DroidXScript initialized");
        console.log("Device:", info.manufacturer, info.model, "SDK", info.sdkLevel);
        info;
    """.trimIndent() + "\n"

    val BLANK = ProjectTemplate(
        id = "blank",
        title = "Blank",
        subtitle = "Minimal starter script",
        mainCode = "console.log(\"Hello from DroidXScript!\");\n",
    )

    val HTTP_MONITOR = ProjectTemplate(
        id = "http_monitor",
        title = "HTTP Monitor",
        subtitle = "Fetch JSON, read env secret, notify",
        mainCode = """
            const apiUrl = await droidx.env.get("API_URL", "https://httpbin.org/json");
            console.log("Checking endpoint:", apiUrl);
            const res = await droidx.http.get(apiUrl, { timeoutMs: 10000 });
            console.log("HTTP status:", res.status);
            if (res.ok) {
              console.log("Body preview:", res.body.slice(0, 200));
            }
            ({ status: res.status, ok: res.ok });
        """.trimIndent() + "\n",
    )

    val LOCAL_HTTP_SERVER = ProjectTemplate(
        id = "local_http_server",
        title = "Local HTTP Server",
        subtitle = "Express-style API server on device",
        keepAlive = true,
        restartOnCrash = true,
        mainCode = """
            const app = droidx.server.create();

            app.get("/", (_req, res) => {
              res.html("<h1>DroidXScript Server</h1><p>Routes: /health, /device, /echo</p>");
            });

            app.get("/health", (_req, res) => {
              res.json({ ok: true, timeMs: Date.now() });
            });

            app.get("/device", async (_req, res) => {
              const info = await droidx.device.getInfo();
              const battery = await droidx.device.getBattery();
              res.json({ device: info, battery });
            });

            app.post("/echo", (req, res) => {
              res.json({ method: req.method, query: req.query, body: req.body });
            });

            const started = await app.listen({ port: 8080, host: "127.0.0.1" });
            console.log("Server listening on:", started.url);

            await droidx.lifecycle.keepAlive(true);
            await droidx.lifecycle.onStop(async () => {
              console.log("Closing local HTTP server...");
              await app.close();
            });

            started;
        """.trimIndent() + "\n",
    )

    val BACKGROUND_DAEMON = ProjectTemplate(
        id = "background_daemon",
        title = "BG Daemon",
        subtitle = "Keep-alive loop with event bus & stop hook",
        keepAlive = true,
        restartOnCrash = true,
        mainCode = """
            await droidx.lifecycle.keepAlive(true);
            let tick = 0;

            const timerId = setInterval(async () => {
              tick++;
              console.log("Daemon tick:", tick);
              await droidx.events.emit("daemon.heartbeat", { tick, at: Date.now() });
            }, 5000);

            await droidx.events.on("system.network.available", () => {
              console.log("System network became available");
            });

            await droidx.lifecycle.onStop(() => {
              clearInterval(timerId);
              console.log("Daemon stopped cleanly after", tick, "ticks");
            });

            "daemon-started";
        """.trimIndent() + "\n",
    )

    val ANDROID_REFLECTION = ProjectTemplate(
        id = "android_reflection",
        title = "Android API",
        subtitle = "Inspect classes & read hardware sensors",
        mainCode = """
            const Build = droidx.android.class("android.os.Build");
            const brand = await Build.${'$'}get("BRAND");
            const desc = await droidx.android.inspect("android.hardware.SensorManager");
            console.log("Build brand:", brand, "SensorManager methods:", desc.methods.length);

            await droidx.android.using(async (scope) => {
              const sm = scope.track(await droidx.android.getSystemService("sensor"));
              const sensors = await sm.getSensorList(-1);
              console.log("Detected sensors:", sensors.length);
              return sensors.length;
            });
        """.trimIndent() + "\n",
    )

    val SCHEDULED_JOB = ProjectTemplate(
        id = "scheduled_job",
        title = "Scheduled Task",
        subtitle = "Store run count & notify on JobScheduler run",
        mainCode = """
            const count = (await droidx.storage.get("runCount", 0)) + 1;
            await droidx.storage.set("runCount", count);
            const state = await droidx.lifecycle.getState();
            console.log("Scheduled/Interactive run #", count, "trigger:", state.trigger);
            ({ runCount: count, isBackground: state.isBackground });
        """.trimIndent() + "\n",
    )

    val ALL: List<ProjectTemplate> = listOf(
        BLANK,
        HTTP_MONITOR,
        LOCAL_HTTP_SERVER,
        BACKGROUND_DAEMON,
        ANDROID_REFLECTION,
        SCHEDULED_JOB,
    )

    fun findById(id: String?): ProjectTemplate = ALL.firstOrNull { it.id == id } ?: BLANK
}
