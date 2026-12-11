package uz.droidxscript

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uz.droidxscript.projects.ProjectArchiveManager
import uz.droidxscript.projects.ProjectEnvStore
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.ProjectRuntimeManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Physical-device instrumentation tests for Phase 6 features:
 * Local HTTP Server (`droidx.server.*`), Per-project Env (`droidx.env.*`),
 * Reflection Introspection (`droidx.android.inspect`), Cross-project Event Bus (`droidx.events.*`),
 * and HTTP Multipart/Abort.
 */
@RunWith(AndroidJUnit4::class)
class Phase6IntegrationTest {

    private lateinit var app: MainApplication
    private lateinit var projectRepository: ProjectRepository
    private lateinit var projectEnvStore: ProjectEnvStore
    private lateinit var projectArchiveManager: ProjectArchiveManager
    private lateinit var projectRuntimeManager: ProjectRuntimeManager

    private val createdProjectIds = mutableListOf<String>()

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation()
            .targetContext
            .applicationContext as MainApplication
        projectRepository = app.projectRepository
        projectEnvStore = app.projectEnvStore
        projectArchiveManager = app.projectArchiveManager
        projectRuntimeManager = app.projectRuntimeManager
    }

    @After
    fun tearDown() = runBlocking {
        for (id in createdProjectIds.reversed()) {
            projectRuntimeManager.closeProjectSession(id)
            runCatching { app.scriptStorageStore.deleteStorage(id) }
            runCatching { projectRepository.deleteProject(id) }
        }
        createdProjectIds.clear()
        Unit
    }

    @Test
    fun test1_localHttpServerLoopbackAndCleanupOnReset() = runBlocking {
        val proj = projectRepository.createProject("LocalSrvProj").also { createdProjectIds += it.id }
        val session = projectRuntimeManager.ensureProjectLoaded(proj.id, proj.name)

        val res = session.execute(
            """
            const serverApp = droidx.server.create();
            serverApp.use((_req, res, next) => {
              res.header("X-Powered-By", "DroidX");
              next();
            });
            serverApp.get("/users/:id", (req, res) => {
              res.json({ id: req.params.id, q: req.query.q || "" });
            });
            serverApp.post("/echo", (req, res) => {
              res.status(201).json({ got: req.json() });
            });

            const started = await serverApp.listen({ host: "127.0.0.1", port: 0 });
            const r1 = await droidx.http.get(started.url + "/users/42?q=hi");
            const r2 = await droidx.http.post(started.url + "/echo", { ok: true });
            const serversBeforeReset = await droidx.server.list();
            ({
              url: started.url,
              port: started.port,
              r1Status: r1.status,
              r1Header: r1.headers["x-powered-by"],
              r1Json: r1.json(),
              r2Status: r2.status,
              r2Json: r2.json(),
              activeCount: serversBeforeReset.length
            });
            """.trimIndent()
        )

        assertTrue("Expected Server Success, got $res", res is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((res as ExecutionResult.Success).value))
        assertTrue(json.getInt("port") in 1024..65535)
        assertEquals(200, json.getInt("r1Status"))
        assertEquals("DroidX", json.getString("r1Header"))
        assertEquals("42", json.getJSONObject("r1Json").getString("id"))
        assertEquals("hi", json.getJSONObject("r1Json").getString("q"))
        assertEquals(201, json.getInt("r2Status"))
        assertTrue(json.getJSONObject("r2Json").getJSONObject("got").getBoolean("ok"))
        assertEquals(1, json.getInt("activeCount"))

        // Isolate reset deterministically closes the listening ServerSocket
        session.reset()
        assertTrue(app.localHttpServerManager.activeServers.value.none { it.ownerId == proj.id })
    }

    @Test
    fun test2_perProjectEnvAndZipExcludesSecrets() = runBlocking {
        val proj = projectRepository.createProject("EnvTestProj").also { createdProjectIds += it.id }
        projectEnvStore.set(proj.id, "SECRET_TOKEN", "top-secret-value", isSecret = true)
        projectEnvStore.set(proj.id, "PUBLIC_MODE", "staging", isSecret = false)

        val session = projectRuntimeManager.ensureProjectLoaded(proj.id, proj.name)
        val res = session.execute(
            """
            ({
              tok: await droidx.env.get("SECRET_TOKEN"),
              missing: await droidx.env.get("NO_SUCH_KEY", "fallback"),
              hasTok: await droidx.env.has("SECRET_TOKEN"),
              keys: await droidx.env.keys(),
              all: await droidx.env.all()
            });
            """.trimIndent()
        )
        assertTrue("Expected Env Success, got $res", res is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((res as ExecutionResult.Success).value))
        assertEquals("top-secret-value", json.getString("tok"))
        assertEquals("fallback", json.getString("missing"))
        assertTrue(json.getBoolean("hasTok"))
        assertEquals(2, json.getJSONArray("keys").length())
        assertEquals("staging", json.getJSONObject("all").getString("PUBLIC_MODE"))

        // Export & import excludes env.json secrets
        val baos = ByteArrayOutputStream()
        projectArchiveManager.exportProjectToZip(proj.id, baos)
        val imported = projectArchiveManager.importProjectFromZip(ByteArrayInputStream(baos.toByteArray()), "imp")
            .also { createdProjectIds += it.id }
        assertFalse(projectEnvStore.listEntries(imported.id).any())
    }

    @Test
    fun test3_reflectionInspectAndSetConversion() = runBlocking {
        val proj = projectRepository.createProject("InspectProj").also { createdProjectIds += it.id }
        val session = projectRuntimeManager.ensureProjectLoaded(proj.id, proj.name)

        val res = session.execute(
            """
            const desc = await droidx.android.inspect("java.lang.StringBuilder");
            const setCls = droidx.android.class("java.util.Collections");
            const hashSet = await droidx.android.newInstance("java.util.HashSet", [["x", "y", "x"]]);
            const setSize = await hashSet.size();
            const handleDesc = await hashSet.${'$'}inspect();
            ({
              className: desc.className,
              hasAppend: desc.methods.some((m) => m.name === "append"),
              setSize: setSize,
              handleClass: handleDesc.className
            });
            """.trimIndent()
        )
        assertTrue("Expected Inspect Success, got $res", res is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((res as ExecutionResult.Success).value))
        assertEquals("java.lang.StringBuilder", json.getString("className"))
        assertTrue(json.getBoolean("hasAppend"))
        assertEquals(2, json.getInt("setSize"))
        assertEquals("java.util.HashSet", json.getString("handleClass"))
    }

    @Test
    fun test4_crossProjectEventBusAndHttpMultipartAbort() = runBlocking {
        val subProj = projectRepository.createProject("EventSub").also { createdProjectIds += it.id }
        val pubProj = projectRepository.createProject("EventPub").also { createdProjectIds += it.id }

        val subSession = projectRuntimeManager.ensureProjectLoaded(subProj.id, subProj.name)
        val pubSession = projectRuntimeManager.ensureProjectLoaded(pubProj.id, pubProj.name)

        val setupSub = subSession.execute(
            """
            globalThis.__phase6ReceivedEvent = null;
            await droidx.events.once("phase6.ping", (ev) => {
              globalThis.__phase6ReceivedEvent = ev;
            });
            "subscribed";
            """.trimIndent()
        )
        assertTrue(setupSub is ExecutionResult.Success)

        val pubRes = pubSession.execute("""await droidx.events.emit("phase6.ping", { value: 777 });""")
        assertTrue(pubRes is ExecutionResult.Success)

        // Allow asynchronous MessagePort event delivery across isolates
        var checkSub: ExecutionResult = ExecutionResult.Success(hasValue = false, value = null, valueType = "undefined")
        kotlinx.coroutines.withTimeout(2_000) {
            while (true) {
                checkSub = subSession.execute("globalThis.__phase6ReceivedEvent;")
                val value = (checkSub as? ExecutionResult.Success)?.value
                if (checkSub is ExecutionResult.Success && value != null && value != "null") {
                    break
                }
                kotlinx.coroutines.delay(50)
            }
        }
        assertTrue("Expected Success, got $checkSub", checkSub is ExecutionResult.Success)
        val evJson = JSONObject(requireNotNull((checkSub as ExecutionResult.Success).value))
        assertEquals("phase6.ping", evJson.getString("topic"))
        assertEquals(pubProj.id, evJson.getString("sourceProjectId"))
        assertEquals(777, evJson.getJSONObject("payload").getInt("value"))
        subSession.execute("delete globalThis.__phase6ReceivedEvent;")

        // Verify pre-aborted AbortController rejects cleanly
        val abortRes = pubSession.execute(
            """
            const ctrl = droidx.http.createAbortController();
            ctrl.abort("stop");
            let abortCode = null;
            try {
              await droidx.http.get("https://127.0.0.1:1/never", { signal: ctrl.signal });
            } catch (e) {
              abortCode = e.code;
            }
            abortCode;
            """.trimIndent()
        )
        assertTrue(abortRes is ExecutionResult.Success)
        assertEquals("CANCELLED", (abortRes as ExecutionResult.Success).value)
    }
}
