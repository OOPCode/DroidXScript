package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uz.droidxscript.projects.ProjectEnvStore
import uz.droidxscript.projects.ProjectRepository

class EnvBridgeModuleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun envBridge_readsKeysValuesAndHandlesReplSafely() = runTest {
        val repo = ProjectRepository(tempFolder.newFolder("env_bridge"))
        val envStore = ProjectEnvStore(repo)
        val proj = repo.createProject("EnvApp")
        envStore.set(proj.id, "TOKEN", "tok-999")
        envStore.set(proj.id, "MODE", "prod", isSecret = false)

        val dispatcher = BridgeDispatcher(listOf(EnvBridgeModule(envStore, replOwnerId = "repl")))
        val ctx = BridgeContext(proj.id, "s1")

        val getHit = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("1", "env.get", JSONObject().put("key", "TOKEN")), ctx))
        assertTrue(getHit.getBoolean("success"))
        assertTrue(getHit.getJSONObject("result").getBoolean("found"))
        assertEquals("tok-999", getHit.getJSONObject("result").getString("value"))

        val hasMiss = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("2", "env.has", JSONObject().put("key", "MISSING")), ctx))
        assertFalse(hasMiss.getJSONObject("result").getBoolean("exists"))

        val allRes = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("3", "env.all", JSONObject()), ctx))
        assertEquals("prod", allRes.getJSONObject("result").getJSONObject("values").getString("MODE"))

        val keysRes = JSONObject(dispatcher.dispatch(InboundBridgeMessage.Request("4", "env.keys", JSONObject()), ctx))
        assertEquals(2, keysRes.getJSONObject("result").getJSONArray("keys").length())

        // REPL returns empty/not found cleanly
        val replRes = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("5", "env.get", JSONObject().put("key", "TOKEN")),
                BridgeContext("repl", "repl#1"),
            )
        )
        assertTrue(replRes.getBoolean("success"))
        assertFalse(replRes.getJSONObject("result").getBoolean("found"))
    }
}
