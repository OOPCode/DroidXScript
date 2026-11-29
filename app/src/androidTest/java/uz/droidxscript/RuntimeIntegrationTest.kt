package uz.droidxscript

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.ConsoleLevel
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.runtime.RuntimeStatus
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.ScriptStorageStore
import java.io.File

/**
 * End-to-end instrumentation tests running against the real AndroidX JavaScriptEngine sandbox
 * on a physical Android device.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeIntegrationTest {

    private lateinit var app: MainApplication
    private lateinit var runtimeManager: RuntimeManager
    private lateinit var scriptRepository: ScriptRepository
    private lateinit var scriptStorageStore: ScriptStorageStore

    @Before
    fun setUp() = runBlocking {
        app = InstrumentationRegistry.getInstrumentation()
            .targetContext
            .applicationContext as MainApplication
        runtimeManager = app.runtimeManager
        scriptRepository = app.scriptRepository
        scriptStorageStore = app.scriptStorageStore
        runtimeManager.clearConsole()
        runtimeManager.selectScript(
            scriptId = ScriptRepository.MAIN_SCRIPT_ID,
            scriptName = ScriptRepository.MAIN_SCRIPT_FILE_NAME,
        )
        runtimeManager.restart()
        assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
    }

    @Test
    fun test1_basicJavaScriptAndConsoleLog() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            console.log("Hello DroidXScript");
            1 + 2;
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val success = result as ExecutionResult.Success
        assertTrue(success.hasValue)
        assertEquals("3", success.value)

        val logEntry = awaitConsoleEntry { entry ->
            entry.level == ConsoleLevel.LOG && entry.message == "Hello DroidXScript"
        }
        assertEquals("Hello DroidXScript", logEntry.message)
    }

    @Test
    fun test2_persistentStatePreservesNativeLetAndConst() = runBlocking {
        val first = runtimeManager.executeScript("let counter = 10;")
        assertTrue("Expected Success, got $first", first is ExecutionResult.Success)
        assertFalse((first as ExecutionResult.Success).hasValue)

        val second = runtimeManager.executeScript(
            """
            counter += 5;
            console.log(counter);
            """.trimIndent()
        )
        assertTrue("Expected Success, got $second", second is ExecutionResult.Success)

        val logEntry = awaitConsoleEntry { entry ->
            entry.level == ConsoleLevel.LOG && entry.message == "15"
        }
        assertEquals("15", logEntry.message)

        val third = runtimeManager.executeScript("counter;")
        assertTrue(third is ExecutionResult.Success)
        assertEquals("15", (third as ExecutionResult.Success).value)

        // Verify native JS `let` redeclaration fails instead of being rewritten to `var`
        val redeclare = runtimeManager.executeScript("let counter = 99;")
        assertTrue("Expected SyntaxError on let redeclaration, got $redeclare", redeclare is ExecutionResult.Failure)
        assertTrue((redeclare as ExecutionResult.Failure).message.contains("already been declared"))

        // Verify `const` persists across evaluations too
        val constDecl = runtimeManager.executeScript("const baseValue = 42;")
        assertTrue(constDecl is ExecutionResult.Success)
        val constRead = runtimeManager.executeScript("baseValue;")
        assertTrue(constRead is ExecutionResult.Success)
        assertEquals("42", (constRead as ExecutionResult.Success).value)
    }

    @Test
    fun test3_kotlinMessagePortBridgeDeviceGetInfo() = runBlocking {
        val caps = runtimeManager.snapshot.value.capabilities
        assertTrue("Device must support JS_FEATURE_MESSAGE_PORTS for bridge test", caps.messagePorts)
        assertTrue("Device must support JS_FEATURE_PROMISE_RETURN for bridge test", caps.promiseReturn)

        val asyncIifeResult = runtimeManager.executeScript(
            """
            (async () => {
              const info = await droidx.device.getInfo();
              console.log(info);
              return info;
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $asyncIifeResult", asyncIifeResult is ExecutionResult.Success)
        val success = asyncIifeResult as ExecutionResult.Success
        assertTrue(success.hasValue)

        val infoJson = JSONObject(requireNotNull(success.value))
        assertEquals(Build.VERSION.RELEASE, infoJson.getString("androidVersion"))
        assertEquals(Build.VERSION.SDK_INT, infoJson.getInt("sdkLevel"))
        assertEquals(Build.MANUFACTURER, infoJson.getString("manufacturer"))
        assertEquals(Build.MODEL, infoJson.getString("model"))

        val loggedInfo = awaitConsoleEntry { entry ->
            entry.level == ConsoleLevel.LOG && entry.message.contains(Build.MODEL)
        }
        assertTrue(loggedInfo.message.contains(Build.MANUFACTURER))

        // Verify bare Promise expression without async IIFE wrapper also works
        val promiseExprResult = runtimeManager.executeScript("droidx.device.getInfo();")
        assertTrue("Expected Success, got $promiseExprResult", promiseExprResult is ExecutionResult.Success)
        val promiseJson = JSONObject(requireNotNull((promiseExprResult as ExecutionResult.Success).value))
        assertEquals(Build.MODEL, promiseJson.getString("model"))
    }

    @Test
    fun test4_errorHandlingSyncAndAsync() = runBlocking {
        val syncError = runtimeManager.executeScript("""throw new Error("Test error");""")
        assertTrue("Expected Failure, got $syncError", syncError is ExecutionResult.Failure)
        assertTrue((syncError as ExecutionResult.Failure).message.contains("Test error"))

        val asyncError = runtimeManager.executeScript("""Promise.reject(new Error("Async test error"));""")
        assertTrue("Expected Failure, got $asyncError", asyncError is ExecutionResult.Failure)
        assertEquals("Error", (asyncError as ExecutionResult.Failure).errorName)
        assertTrue(asyncError.message.contains("Async test error"))

        // Runtime must still remain READY and usable after user errors
        assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
        val recovery = runtimeManager.executeScript("2 + 3;")
        assertEquals("5", (recovery as ExecutionResult.Success).value)
    }

    @Test
    fun test5_syntaxError() = runBlocking {
        val result = runtimeManager.executeScript("const x = ;")

        assertTrue("Expected Failure, got $result", result is ExecutionResult.Failure)
        val failure = result as ExecutionResult.Failure
        assertTrue(
            "Expected SyntaxError in message '${failure.message}'",
            failure.message.contains("SyntaxError"),
        )
        assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
    }

    @Test
    fun test6_scriptRepositoryPersistence() = runBlocking {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val testDir = File(targetContext.filesDir, "test_repo_${System.currentTimeMillis()}")
        try {
            val repo1 = ScriptRepository(testDir)
            val initial = repo1.loadScript()
            assertEquals(ScriptRepository.DEFAULT_SCRIPT, initial)

            val updated = """console.log("persisted"); 7 * 6;"""
            repo1.saveScript(updated)

            val repo2 = ScriptRepository(testDir)
            assertEquals(updated, repo2.loadScript())
        } finally {
            testDir.deleteRecursively()
        }
    }

    @Test
    fun test7_stopExecutionWhenSupportedRecoversCleanly() = runBlocking {
        val caps = runtimeManager.snapshot.value.capabilities
        if (!caps.isolateTermination) {
            return@runBlocking
        }

        val job = launch {
            runtimeManager.executeScript("while (true) {}")
        }

        // Wait until runtime enters EXECUTING
        var waitedMs = 0L
        while (runtimeManager.snapshot.value.status != RuntimeStatus.EXECUTING && waitedMs < 2000L) {
            delay(25)
            waitedMs += 25
        }
        assertEquals(RuntimeStatus.EXECUTING, runtimeManager.snapshot.value.status)

        runtimeManager.stopExecution()
        job.join()

        assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
        val afterStop = runtimeManager.executeScript("10 + 20;")
        assertTrue(afterStop is ExecutionResult.Success)
        assertEquals("30", (afterStop as ExecutionResult.Success).value)
    }

    @Test
    fun test8_scriptSwitchingIsolatesGlobalStateAndPreservesSameScriptState() = runBlocking {
        val suffix = System.currentTimeMillis()
        val scriptA = scriptRepository.createScript("alpha_$suffix")
        val scriptB = scriptRepository.createScript("beta_$suffix")
        try {
            assertTrue(runtimeManager.selectScript(scriptA.id, scriptA.name))
            assertEquals(scriptA.id, runtimeManager.snapshot.value.activeScriptId)

            val declareA = runtimeManager.executeScript("""let secretValue = 100; const scriptTag = "ALPHA";""")
            assertTrue(declareA is ExecutionResult.Success)

            // Switching to same script preserves isolate global state
            assertTrue(runtimeManager.selectScript(scriptA.id, scriptA.name))
            val sameScriptRead = runtimeManager.executeScript("""({ secretValue, scriptTag });""")
            assertEquals(100, JSONObject(requireNotNull((sameScriptRead as ExecutionResult.Success).value)).getInt("secretValue"))

            // Switching to scriptB creates a fresh isolate without scriptA's globals
            assertTrue(runtimeManager.selectScript(scriptB.id, scriptB.name))
            assertEquals(scriptB.id, runtimeManager.snapshot.value.activeScriptId)

            val checkIsolated = runtimeManager.executeScript("""typeof secretValue;""")
            assertEquals("undefined", (checkIsolated as ExecutionResult.Success).value)

            val declareB = runtimeManager.executeScript("let secretValue = 200;\nsecretValue;")
            assertEquals("200", (declareB as ExecutionResult.Success).value)

            // Switching back to scriptA recreates the isolate with clean global scope
            assertTrue(runtimeManager.selectScript(scriptA.id, scriptA.name))
            val checkIsolatedBack = runtimeManager.executeScript("""typeof secretValue;""")
            assertEquals("undefined", (checkIsolatedBack as ExecutionResult.Success).value)
        } finally {
            runtimeManager.selectScript(ScriptRepository.MAIN_SCRIPT_ID, ScriptRepository.MAIN_SCRIPT_FILE_NAME)
            scriptStorageStore.deleteStorage(scriptA.id)
            scriptStorageStore.deleteStorage(scriptB.id)
            scriptRepository.deleteScript(scriptA.id)
            scriptRepository.deleteScript(scriptB.id)
        }
    }

    @Test
    fun test9_storageApiTypedValuesPersistenceAndSpecialKeys() = runBlocking {
        val script = scriptRepository.createScript("storage_test_${System.currentTimeMillis()}")
        try {
            assertTrue(runtimeManager.selectScript(script.id, script.name))

            val writeAndCheck = runtimeManager.executeScript(
                """
                (async () => {
                  await droidx.storage.set("num", 42);
                  await droidx.storage.set("bool", true);
                  await droidx.storage.set("nil", null);
                  await droidx.storage.set("obj", { a: 1, nested: ["x", 2] });
                  await droidx.storage.set("__proto__", { safeProto: true });
                  await droidx.storage.set("constructor", "ctor-ok");

                  const out = {
                    num: await droidx.storage.get("num"),
                    bool: await droidx.storage.get("bool"),
                    nilWithFallback: await droidx.storage.get("nil", "fallback"),
                    missingDefault: await droidx.storage.get("missing"),
                    missingFallback: await droidx.storage.get("missing", "fallback"),
                    obj: await droidx.storage.get("obj"),
                    protoVal: await droidx.storage.get("__proto__"),
                    ctorVal: await droidx.storage.get("constructor"),
                    keys: await droidx.storage.keys(),
                    polluted: ({}).safeProto === true
                  };
                  await droidx.storage.remove("num");
                  out.afterRemove = await droidx.storage.get("num", "gone");
                  return out;
                })();
                """.trimIndent()
            )
            assertTrue("Expected Success, got $writeAndCheck", writeAndCheck is ExecutionResult.Success)
            val json = JSONObject(requireNotNull((writeAndCheck as ExecutionResult.Success).value))
            assertEquals(42, json.getInt("num"))
            assertTrue(json.getBoolean("bool"))
            assertTrue(json.isNull("nilWithFallback"))
            assertTrue(json.isNull("missingDefault"))
            assertEquals("fallback", json.getString("missingFallback"))
            assertEquals(1, json.getJSONObject("obj").getInt("a"))
            assertTrue(json.getJSONObject("protoVal").getBoolean("safeProto"))
            assertEquals("ctor-ok", json.getString("ctorVal"))
            assertFalse(json.getBoolean("polluted"))
            assertEquals("gone", json.getString("afterRemove"))

            // Restart isolate and verify persistence
            runtimeManager.restart()
            assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
            assertEquals(script.id, runtimeManager.snapshot.value.activeScriptId)

            val afterRestart = runtimeManager.executeScript(
                """
                (async () => ({
                  bool: await droidx.storage.get("bool"),
                  obj: await droidx.storage.get("obj"),
                  ctorVal: await droidx.storage.get("constructor")
                }))();
                """.trimIndent()
            )
            assertTrue("Expected Success after restart, got $afterRestart", afterRestart is ExecutionResult.Success)
            val persisted = JSONObject(requireNotNull((afterRestart as ExecutionResult.Success).value))
            assertTrue(persisted.getBoolean("bool"))
            assertEquals(1, persisted.getJSONObject("obj").getInt("a"))
            assertEquals("ctor-ok", persisted.getString("ctorVal"))
        } finally {
            runtimeManager.selectScript(ScriptRepository.MAIN_SCRIPT_ID, ScriptRepository.MAIN_SCRIPT_FILE_NAME)
            scriptStorageStore.deleteStorage(script.id)
            scriptRepository.deleteScript(script.id)
        }
    }

    @Test
    fun test10_storageIsolationAcrossScriptsAndUtf8QuotaSafety() = runBlocking {
        val suffix = System.currentTimeMillis()
        val scriptA = scriptRepository.createScript("iso_a_$suffix")
        val scriptB = scriptRepository.createScript("iso_b_$suffix")
        try {
            assertTrue(runtimeManager.selectScript(scriptA.id, scriptA.name))
            val setA = runtimeManager.executeScript("""droidx.storage.set("shared", "alpha");""")
            assertTrue(setA is ExecutionResult.Success)

            // Reject invalid value cleanly
            val badVal = runtimeManager.executeScript("""droidx.storage.set("bad", undefined);""")
            assertTrue(badVal is ExecutionResult.Failure)
            assertTrue((badVal as ExecutionResult.Failure).message.contains("INVALID_ARGS"))

            // UTF-8 multi-byte quota check (> 64 KiB in UTF-8 bytes even with 33,000 chars)
            val quotaErr = runtimeManager.executeScript(
                """droidx.storage.set("shared", "é".repeat(33000));"""
            )
            assertTrue("Expected QUOTA_EXCEEDED Failure, got $quotaErr", quotaErr is ExecutionResult.Failure)
            assertTrue((quotaErr as ExecutionResult.Failure).message.contains("QUOTA_EXCEEDED"))

            // Original key must remain uncorrupted
            val readA = runtimeManager.executeScript("""droidx.storage.get("shared");""")
            assertEquals("alpha", (readA as ExecutionResult.Success).value)

            // Switch to scriptB: isolated storage + clear() only affects scriptB
            assertTrue(runtimeManager.selectScript(scriptB.id, scriptB.name))
            val readBInitial = runtimeManager.executeScript("""droidx.storage.get("shared");""")
            assertEquals("null", (readBInitial as ExecutionResult.Success).value)

            runtimeManager.executeScript("""droidx.storage.set("shared", "beta");""")
            runtimeManager.executeScript("""droidx.storage.clear();""")

            assertTrue(runtimeManager.selectScript(scriptA.id, scriptA.name))
            val readAFinal = runtimeManager.executeScript("""droidx.storage.get("shared");""")
            assertEquals("alpha", (readAFinal as ExecutionResult.Success).value)
        } finally {
            runtimeManager.selectScript(ScriptRepository.MAIN_SCRIPT_ID, ScriptRepository.MAIN_SCRIPT_FILE_NAME)
            scriptStorageStore.deleteStorage(scriptA.id)
            scriptStorageStore.deleteStorage(scriptB.id)
            scriptRepository.deleteScript(scriptA.id)
            scriptRepository.deleteScript(scriptB.id)
        }
    }

    @Test
    fun test11_renamePreservesStorageAndDeletePreventsRecreation() = runBlocking {
        val suffix = System.currentTimeMillis()
        val tempScript = scriptRepository.createScript("rename_src_$suffix")
        val scriptsDir = File(app.filesDir, ScriptRepository.SCRIPTS_DIR_NAME)
        val storageDir = File(app.filesDir, ScriptStorageStore.STORAGE_DIR_NAME)
        try {
            assertTrue(runtimeManager.selectScript(tempScript.id, tempScript.name))
            val writeRes = runtimeManager.executeScript(
                """droidx.storage.set("persist", { ok: true, count: 5 });"""
            )
            assertTrue(writeRes is ExecutionResult.Success)

            val renamed = scriptRepository.renameScript(tempScript.id, "renamed_$suffix")
            assertEquals(tempScript.id, renamed.id)

            // Verify storage stays intact after rename
            val readAfterRename = runtimeManager.executeScript("""droidx.storage.get("persist");""")
            val parsed = JSONObject(requireNotNull((readAfterRename as ExecutionResult.Success).value))
            assertTrue(parsed.getBoolean("ok"))
            assertEquals(5, parsed.getInt("count"))

            // Switch runtime to main BEFORE deleting script & storage
            assertTrue(
                runtimeManager.selectScript(
                    ScriptRepository.MAIN_SCRIPT_ID,
                    ScriptRepository.MAIN_SCRIPT_FILE_NAME,
                )
            )
            scriptStorageStore.deleteStorage(tempScript.id)
            scriptRepository.deleteScript(tempScript.id)

            assertFalse(File(scriptsDir, tempScript.fileName).exists())
            assertFalse(File(storageDir, "${tempScript.id}.json").exists())

            // Stale autosave must return false and not recreate the deleted script file
            assertFalse(scriptRepository.saveScript(tempScript.id, "stale"))
            assertFalse(File(scriptsDir, tempScript.fileName).exists())

            // main.js remains protected
            assertTrue(
                runCatching {
                    scriptRepository.deleteScript(ScriptRepository.MAIN_SCRIPT_ID)
                }.exceptionOrNull() is IllegalArgumentException
            )
        } finally {
            runtimeManager.selectScript(ScriptRepository.MAIN_SCRIPT_ID, ScriptRepository.MAIN_SCRIPT_FILE_NAME)
            runCatching { scriptStorageStore.deleteStorage(tempScript.id) }
            runCatching { scriptRepository.deleteScript(tempScript.id) }
        }
    }

    private suspend fun awaitConsoleEntry(
        timeoutMs: Long = 2000L,
        predicate: (ConsoleEntry) -> Boolean,
    ): ConsoleEntry {
        var elapsed = 0L
        while (elapsed <= timeoutMs) {
            val match = runtimeManager.consoleEntries.value.firstOrNull(predicate)
            if (match != null) return match
            delay(25)
            elapsed += 25
        }
        throw AssertionError(
            "Timed out waiting for console entry. Current entries: ${runtimeManager.consoleEntries.value}"
        )
    }
}
