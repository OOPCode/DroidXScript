package uz.droidxscript

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uz.droidxscript.projects.BridgeCapability
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.ProjectRuntimeManager

@RunWith(AndroidJUnit4::class)
class HardeningIntegrationTest {

    private lateinit var app: MainApplication
    private lateinit var projectRepository: ProjectRepository
    private lateinit var projectRuntimeManager: ProjectRuntimeManager

    private val createdProjectIds = mutableListOf<String>()

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation()
            .targetContext
            .applicationContext as MainApplication
        projectRepository = app.projectRepository
        projectRuntimeManager = app.projectRuntimeManager
    }

    @After
    fun tearDown() = runBlocking {
        app.backgroundExecutionManager.stopAll("test_teardown")
        for (id in createdProjectIds.reversed()) {
            projectRuntimeManager.closeProjectSession(id)
            runCatching { app.scriptStorageStore.deleteStorage(id) }
            runCatching { projectRepository.deleteProject(id) }
        }
        createdProjectIds.clear()
        Unit
    }

    @Test
    fun test1_nestedModulesParentTraversalJsonIndexSourceUrlAndPolicyEnforcement() = runBlocking {
        val proj = projectRepository.createProject("ModuleHardeningProj").also { createdProjectIds += it.id }
        projectRepository.writeFileText(proj.id, ProjectFileArea.SRC, "utils/math.js", "exports.add = (a, b) => a + b;\nexports.fail = () => { throw new Error('boom-in-math'); };")
        projectRepository.writeFileText(proj.id, ProjectFileArea.SRC, "services/config.json", """{"port":8080}""")
        projectRepository.writeFileText(proj.id, ProjectFileArea.SRC, "lib/index.js", "exports.tag = 'idx';")
        projectRepository.writeFileText(proj.id, ProjectFileArea.SRC, "shared.js", "exports.origin = 'src';")

        projectRepository.writeFileText(proj.id, ProjectFileArea.DATA, "data_mod.js", "exports.origin = 'data';")
        projectRepository.writeFileText(proj.id, ProjectFileArea.DATA, "plugins/entry.js", "exports.loadSub = async () => await require.async('./sub.js');")
        projectRepository.writeFileText(proj.id, ProjectFileArea.DATA, "plugins/sub.js", "exports.ok = 'sub-ok';")

        val session = projectRuntimeManager.ensureProjectLoaded(proj.id, proj.name)

        // 1. Nested execution with filename="services/api.js"
        val res = session.execute(
            """
            const m = require("../utils/math");
            const cfg = require("./config.json");
            const lib = require("../lib");
            const srcShared = require("../shared");
            const dataMod = await droidx.require("data_mod.js");
            const srcSharedAfter = require("../shared");
            const plugin = await droidx.require("plugins/entry.js");
            const sub = await plugin.loadSub();
            let errStack = "";
            try { m.fail(); } catch (e) { errStack = String(e.stack || ""); };
            ({
              sum: m.add(2, 3),
              cfgPort: cfg.port,
              libTag: lib.tag,
              file: __filename,
              dir: __dirname,
              srcOrigin: srcShared.origin,
              dataOrigin: dataMod.origin,
              srcOriginAfter: srcSharedAfter.origin,
              subOk: sub.ok,
              hasSourceUrl: errStack.includes("utils/math.js")
            });
            """.trimIndent(),
            filename = "services/api.js",
        )
        assertTrue("Expected module success, got $res", res is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((res as ExecutionResult.Success).value))
        assertEquals(5, json.getInt("sum"))
        assertEquals(8080, json.getInt("cfgPort"))
        assertEquals("idx", json.getString("libTag"))
        assertEquals("services/api.js", json.getString("file"))
        assertEquals("services", json.getString("dir"))
        assertEquals("src", json.getString("srcOrigin"))
        assertEquals("data", json.getString("dataOrigin"))
        assertEquals("src", json.getString("srcOriginAfter"))
        assertEquals("sub-ok", json.getString("subOk"))
        assertTrue("Expected stack to contain utils/math.js", json.getBoolean("hasSourceUrl"))

        // 2. Disabling MODULES capability blocks sync require()
        val restrictedPolicy = projectRepository.loadPolicy(proj.id).withCapability(BridgeCapability.MODULES, false)
        projectRepository.savePolicy(proj.id, restrictedPolicy)
        projectRuntimeManager.applyProjectPolicy(proj.id, restrictedPolicy)

        val blockedRes = session.execute(
            """
            let code = null;
            try { require("../utils/math"); } catch (e) { code = e.code; }
            code;
            """.trimIndent(),
            filename = "services/api.js",
        )
        assertTrue(blockedRes is ExecutionResult.Success)
        assertEquals("ACCESS_DENIED", (blockedRes as ExecutionResult.Success).value)
    }

    @Test
    fun test2_bridgeNonBlockingDispatchAndServerPlusPath() = runBlocking {
        val proj = projectRepository.createProject("BridgeAndServerProj").also { createdProjectIds += it.id }
        val session = projectRuntimeManager.ensureProjectLoaded(proj.id, proj.name)

        // Concurrent sleep(250) must not block device.getInfo() on the bridge
        val bridgeRes = session.execute(
            """
            const t0 = Date.now();
            const sleepPromise = droidx.time.sleep(250);
            const infoPromise = droidx.device.getInfo();
            const info = await infoPromise;
            const infoElapsed = Date.now() - t0;
            await sleepPromise;
            ({ hasModel: typeof info.model === "string", infoElapsed });
            """.trimIndent()
        )
        assertTrue("Expected bridge success, got $bridgeRes", bridgeRes is ExecutionResult.Success)
        val bridgeJson = JSONObject(requireNotNull((bridgeRes as ExecutionResult.Success).value))
        assertTrue(bridgeJson.getBoolean("hasModel"))
        assertTrue("Expected info before sleep finished (was ${bridgeJson.getLong("infoElapsed")}ms)", bridgeJson.getLong("infoElapsed") < 240L)

        // LocalHttpServer with '+' in path and route parameter (no double-decode URIError)
        val srvRes = session.execute(
            """
            const app = droidx.server.create();
            app.get("/api/c++/:item", (req, res) => {
              res.json({ path: req.path, item: req.params.item });
            });
            const started = await app.listen({ host: "127.0.0.1", port: 0 });
            const r = await droidx.http.get(started.url + "/api/c++/100%25");
            await app.close();
            ({ status: r.status, body: r.json() });
            """.trimIndent()
        )
        assertTrue("Expected server success, got $srvRes", srvRes is ExecutionResult.Success)
        val srvJson = JSONObject(requireNotNull((srvRes as ExecutionResult.Success).value))
        assertEquals(200, srvJson.getInt("status"))
        assertEquals("/api/c++/100%", srvJson.getJSONObject("body").getString("path"))
        assertEquals("100%", srvJson.getJSONObject("body").getString("item"))
    }

    @Test
    fun test3_watchdogPendingRecoveryCountTrackedWhileRestarting() = runBlocking {
        val proj = projectRepository.createProject(
            "WatchdogProj",
            initialMainCode = "throw new Error('crash-for-watchdog');",
        ).also { createdProjectIds += it.id }
        projectRepository.updateBackgroundConfig(
            projectId = proj.id,
            keepAlive = true,
            restartOnCrash = true,
        )

        app.backgroundExecutionManager.startProject(proj.id, ensureForegroundService = false)
        withTimeout(5_000) {
            while (app.backgroundExecutionManager.state.value.pendingRecoveryCount == 0) {
                delay(50)
            }
        }
        assertTrue(app.backgroundExecutionManager.state.value.pendingRecoveryCount >= 1)
        app.backgroundExecutionManager.stopAll("test_done")
        assertEquals(0, app.backgroundExecutionManager.state.value.pendingRecoveryCount)
    }
}
