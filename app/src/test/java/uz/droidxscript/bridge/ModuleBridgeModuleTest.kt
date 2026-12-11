package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.WorkspaceFileStore

class ModuleBridgeModuleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun modulesListAndLoad_resolvesWorkspaceScriptsAndWorkspaceFiles() = runTest {
        val baseDir = tempFolder.newFolder("app_files")
        val repo = ScriptRepository(baseDir)
        val helper = repo.createScript("mathHelper", "exports.add = (a, b) => a + b;")
        val fsStore = WorkspaceFileStore(baseDir)
        fsStore.writeText("lib/greet.js", "exports.hello = (n) => 'hi ' + n;")

        val dispatcher = BridgeDispatcher(
            listOf(ModuleBridgeModule(repo, fsStore, maxModuleBytes = 1024))
        )
        val ctx = BridgeContext(scriptId = "main", sessionId = "s1")

        val listResp = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("1", "modules.list", JSONObject()), ctx)
        )
        assertTrue(listResp.getBoolean("success"))
        val listArr = listResp.getJSONObject("result").getJSONArray("scripts")
        val names = List(listArr.length()) { listArr.getString(it) }
        assertTrue("main.js" in names)
        assertTrue(helper.name in names)

        // Exact with ./ prefix, without .js suffix, case-insensitive
        val loadWithDotSlash = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("2", "modules.load", JSONObject().put("specifier", "./mathHelper.js")),
                ctx,
            )
        )
        assertTrue(loadWithDotSlash.getBoolean("success"))
        assertEquals("mathHelper.js", loadWithDotSlash.getJSONObject("result").getString("name"))
        assertEquals("script", loadWithDotSlash.getJSONObject("result").getString("origin"))

        val loadNoExtCase = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("3", "modules.load", JSONObject().put("specifier", "MATHHELPER")),
                ctx,
            )
        )
        assertTrue(loadNoExtCase.getBoolean("success"))
        assertEquals("mathHelper.js", loadNoExtCase.getJSONObject("result").getString("name"))

        // Fallback to WorkspaceFileStore nested path without .js
        val loadWs = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("4", "modules.load", JSONObject().put("specifier", "./lib/greet")),
                ctx,
            )
        )
        assertTrue(loadWs.getBoolean("success"))
        assertEquals("lib/greet.js", loadWs.getJSONObject("result").getString("name"))
        assertEquals("workspace", loadWs.getJSONObject("result").getString("origin"))
        assertTrue(loadWs.getJSONObject("result").getString("source").contains("exports.hello"))
    }

    @Test
    fun modulesLoad_enforcesPathSafetySizeLimitsAndMissingErrors() = runTest {
        val baseDir = tempFolder.newFolder("app_files_sec")
        val repo = ScriptRepository(baseDir)
        repo.createScript("huge", "a".repeat(200))
        val fsStore = WorkspaceFileStore(baseDir)

        val dispatcher = BridgeDispatcher(
            listOf(ModuleBridgeModule(repo, fsStore, maxModuleBytes = 100))
        )
        val ctx = BridgeContext(scriptId = "main")

        suspend fun assertError(specifier: Any?, expectedCode: BridgeErrorCode) {
            val args = JSONObject()
            if (specifier != null) args.put("specifier", specifier)
            val resp = JSONObject(
                dispatcher.dispatch(InboundBridgeMessage.Request("e", "modules.load", args), ctx)
            )
            assertFalse(resp.getBoolean("success"))
            assertEquals(expectedCode.name, resp.getJSONObject("error").getString("code"))
        }

        assertError(null, BridgeErrorCode.INVALID_ARGS)
        assertError("   ", BridgeErrorCode.INVALID_ARGS)
        assertError("../secret.js", BridgeErrorCode.ACCESS_DENIED)
        assertError("/etc/passwd", BridgeErrorCode.ACCESS_DENIED)
        assertError("dir\\file.js", BridgeErrorCode.ACCESS_DENIED)
        assertError("./huge.js", BridgeErrorCode.QUOTA_EXCEEDED)
        assertError("./missing.js", BridgeErrorCode.IO_ERROR)
    }

    @Test
    fun modulesLoad_supportsParentTraversalJsonCjsMjsAndDirectoryIndex() = runTest {
        val baseDir = tempFolder.newFolder("app_files_nested")
        val fsStore = WorkspaceFileStore(baseDir)
        fsStore.writeText("utils/math.cjs", "exports.mul = (a, b) => a * b;")
        fsStore.writeText("utils/config.json", """{"env":"prod"}""")
        fsStore.writeText("lib/index.js", "exports.ok = true;")
        fsStore.writeText("esm/mod.mjs", "exports.v = 7;")

        val provider = object : ModuleSourceProvider {
            override suspend fun listModules(ownerId: String): List<String> = emptyList()
            override suspend fun loadSource(ownerId: String, candidatePath: String): Pair<String, String>? = null
            override fun workspaceFileStore(ownerId: String): WorkspaceFileStore = fsStore
        }
        val dispatcher = BridgeDispatcher(listOf(ModuleBridgeModule(provider)))
        val ctx = BridgeContext(scriptId = "p1", sessionId = "s1")

        // Relative ../ from nested parentFilename resolves cleanly
        val mulResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "1",
                    "modules.load",
                    JSONObject().put("specifier", "../utils/math").put("parentFilename", "services/api.js"),
                ),
                ctx,
            )
        )
        assertTrue(mulResp.getBoolean("success"))
        assertEquals("utils/math.cjs", mulResp.getJSONObject("result").getString("name"))

        // JSON module
        val jsonResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "2",
                    "modules.load",
                    JSONObject().put("specifier", "./config").put("parentFilename", "utils/math.cjs"),
                ),
                ctx,
            )
        )
        assertTrue(jsonResp.getBoolean("success"))
        assertEquals("utils/config.json", jsonResp.getJSONObject("result").getString("name"))

        // Directory index.js
        val idxResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "3",
                    "modules.load",
                    JSONObject().put("specifier", "../lib").put("parentFilename", "services/api.js"),
                ),
                ctx,
            )
        )
        assertTrue(idxResp.getBoolean("success"))
        assertEquals("lib/index.js", idxResp.getJSONObject("result").getString("name"))

        // .mjs extension
        val mjsResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("4", "modules.load", JSONObject().put("specifier", "esm/mod")),
                ctx,
            )
        )
        assertTrue(mjsResp.getBoolean("success"))
        assertEquals("esm/mod.mjs", mjsResp.getJSONObject("result").getString("name"))

        // Escaping above root with ../../ is rejected with ACCESS_DENIED
        val escapeResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "5",
                    "modules.load",
                    JSONObject().put("specifier", "../../etc/passwd").put("parentFilename", "services/api.js"),
                ),
                ctx,
            )
        )
        assertFalse(escapeResp.getBoolean("success"))
        assertEquals(BridgeErrorCode.ACCESS_DENIED.name, escapeResp.getJSONObject("error").getString("code"))
    }
}
