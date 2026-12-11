package uz.droidxscript

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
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
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionRuntime
import uz.droidxscript.runtime.ConsoleEntry
import uz.droidxscript.runtime.ConsoleLevel
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.runtime.RuntimeManager
import uz.droidxscript.runtime.RuntimeStatus
import uz.droidxscript.scripts.ScriptRepository
import uz.droidxscript.storage.ScriptStorageStore
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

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
    private lateinit var reflectionRuntime: ReflectionRuntime

    @Before
    fun setUp() = runBlocking {
        app = InstrumentationRegistry.getInstrumentation()
            .targetContext
            .applicationContext as MainApplication
        runtimeManager = app.runtimeManager
        scriptRepository = app.scriptRepository
        scriptStorageStore = app.scriptStorageStore
        reflectionRuntime = app.reflectionRuntime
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

    @Test
    fun test12_reflectionSystemServiceSensorListAndProxyLifecycle() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const manager = await droidx.android.getSystemService("sensor");
              console.log(manager);
              const resolvedSelf = await manager;
              const sensors = await manager.getSensorList(-1);
              const desc = await manager.${'$'}describe();
              const firstSensorName = sensors.length > 0 ? await sensors[0].getName() : null;
              const released = await manager.${'$'}release();
              let postReleaseCode = null;
              try {
                await manager.getSensorList(-1);
              } catch (err) {
                postReleaseCode = err.code;
              }
              return {
                sameAfterAwait: resolvedSelf === manager,
                handle: manager.${'$'}handle,
                className: manager.${'$'}className,
                tag: Object.prototype.toString.call(manager),
                sensorCount: sensors.length,
                firstSensorName: firstSensorName,
                hasSensorListMethod: Array.isArray(desc.methods) && desc.methods.includes("getSensorList"),
                released: released,
                postReleaseCode: postReleaseCode
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertTrue(json.getBoolean("sameAfterAwait"))
        val handleId = json.getString("handle")
        val className = json.getString("className")
        assertTrue(handleId.startsWith("h-"))
        assertEquals("[object [DroidXHandle $className]]", json.getString("tag"))
        assertTrue(json.getBoolean("hasSensorListMethod"))
        assertTrue(json.getInt("sensorCount") >= 0)
        if (json.getInt("sensorCount") > 0) {
            assertTrue(json.getString("firstSensorName").isNotBlank())
        }
        assertTrue(json.getBoolean("released"))
        assertEquals("HANDLE_NOT_FOUND", json.getString("postReleaseCode"))

        val logged = awaitConsoleEntry { entry ->
            entry.level == ConsoleLevel.LOG && entry.message == "[NativeObject $className#$handleId]"
        }
        assertEquals("[NativeObject $className#$handleId]", logged.message)
    }

    @Test
    fun test13_reflectionStaticClassUriBuildAndHandleArgumentChaining() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const Build = droidx.android.class("android.os.Build");
              const model = await Build.${'$'}get("MODEL");
              const Version = droidx.android.class("android.os.Build${'$'}VERSION");
              const sdk = await Version.${'$'}get("SDK_INT");

              const Uri = droidx.android.class("android.net.Uri");
              const uri = await Uri.parse("https://droidx.uz/scripts?mode=test");
              const host = await uri.getHost();
              const mode = await uri.getQueryParameter("mode");

              const Intent = droidx.android.class("android.content.Intent");
              const intent = await Intent.${'$'}new("android.intent.action.VIEW");
              await intent.setData(uri);
              const dataString = await intent.getDataString();

              return { model, sdk, host, mode, dataString };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertEquals(Build.MODEL, json.getString("model"))
        assertEquals(Build.VERSION.SDK_INT, json.getInt("sdk"))
        assertEquals("droidx.uz", json.getString("host"))
        assertEquals("test", json.getString("mode"))
        assertEquals("https://droidx.uz/scripts?mode=test", json.getString("dataString"))
    }

    @Test
    fun test14_fullHostAccessAllowsBroadApis_whileHostSurvivalCallsFailCleanly() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              async function captureErrorCode(fn) {
                try {
                  await fn();
                  return "UNEXPECTED_OK";
                } catch (err) {
                  return err.code || err.message;
                }
              }

              const ctx = await droidx.android.getContext();
              const pkg = await ctx.getPackageName();
              const conn = await droidx.android.getSystemService("connectivity");
              const vib = await droidx.android.getSystemService("vibrator");
              const filesDir = await ctx.getFilesDir();
              const filesPath = await filesDir.getAbsolutePath();

              const FileClass = droidx.android.class("java.io.File");
              const fileObj = await FileClass.${'$'}new(filesPath);
              const fileExists = await fileObj.exists();

              const SystemClass = droidx.android.class("java.lang.System");
              const RuntimeClass = droidx.android.class("java.lang.Runtime");
              const rt = await RuntimeClass.getRuntime();
              const ProcessClass = droidx.android.class("android.os.Process");
              const myPid = await ProcessClass.myPid();

              return {
                pkg,
                hasConn: !!conn.${'$'}handle,
                hasVib: !!vib.${'$'}handle,
                fileExists,
                hasPid: typeof myPid === "number" && myPid > 0,
                systemExitCode: await captureErrorCode(() => SystemClass.exit(1)),
                runtimeExitCode: await captureErrorCode(() => rt.exit(1)),
                killProcessCode: await captureErrorCode(() => ProcessClass.killProcess(0))
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertEquals("uz.droidxscript", json.getString("pkg"))
        assertTrue(json.getBoolean("hasConn"))
        assertTrue(json.getBoolean("hasVib"))
        assertTrue(json.getBoolean("fileExists"))
        assertTrue(json.getBoolean("hasPid"))
        assertEquals("ACCESS_DENIED", json.getString("systemExitCode"))
        assertEquals("ACCESS_DENIED", json.getString("runtimeExitCode"))
        assertEquals("ACCESS_DENIED", json.getString("killProcessCode"))

        assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
        val recovery = runtimeManager.executeScript("2 + 3;")
        assertEquals("5", (recovery as ExecutionResult.Success).value)
    }

    @Test
    fun test15_reflectionSessionCleanupOnRestartAndScriptSwitch() = runBlocking {
        val suffix = System.currentTimeMillis()
        val scriptA = scriptRepository.createScript("refl_a_$suffix")
        val scriptB = scriptRepository.createScript("refl_b_$suffix")
        try {
            assertTrue(runtimeManager.selectScript(scriptA.id, scriptA.name))
            val createA = runtimeManager.executeScript(
                """
                (async () => {
                  const Uri = droidx.android.class("android.net.Uri");
                  const u = await Uri.parse("https://example.org/a");
                  return u.${'$'}handle;
                })();
                """.trimIndent()
            )
            assertTrue("Expected Success, got $createA", createA is ExecutionResult.Success)
            val oldHandleA = requireNotNull((createA as ExecutionResult.Success).value)
            assertTrue(oldHandleA.startsWith("h-"))

            // Restart isolate cleanly invalidates old handle ID
            runtimeManager.restart()
            val afterRestart = runtimeManager.executeScript(
                """
                (async () => {
                  try {
                    await droidx.android.invoke(${JSONObject.quote(oldHandleA)}, "getHost", []);
                    return "UNEXPECTED_OK";
                  } catch (err) {
                    return err.code;
                  }
                })();
                """.trimIndent()
            )
            assertEquals("HANDLE_NOT_FOUND", (afterRestart as ExecutionResult.Success).value)

            // Create new handle in scriptA, switch to scriptB, verify scriptA handle cannot be accessed
            val createA2 = runtimeManager.executeScript(
                """
                (async () => {
                  const Uri = droidx.android.class("android.net.Uri");
                  const u = await Uri.parse("https://example.org/b");
                  return u.${'$'}handle;
                })();
                """.trimIndent()
            )
            val handleBeforeSwitch = requireNotNull((createA2 as ExecutionResult.Success).value)

            assertTrue(runtimeManager.selectScript(scriptB.id, scriptB.name))
            val accessFromB = runtimeManager.executeScript(
                """
                (async () => {
                  try {
                    await droidx.android.invoke(${JSONObject.quote(handleBeforeSwitch)}, "getHost", []);
                    return "UNEXPECTED_OK";
                  } catch (err) {
                    return err.code;
                  }
                })();
                """.trimIndent()
            )
            assertEquals("HANDLE_NOT_FOUND", (accessFromB as ExecutionResult.Success).value)
        } finally {
            runtimeManager.selectScript(ScriptRepository.MAIN_SCRIPT_ID, ScriptRepository.MAIN_SCRIPT_FILE_NAME)
            scriptStorageStore.deleteStorage(scriptA.id)
            scriptStorageStore.deleteStorage(scriptB.id)
            scriptRepository.deleteScript(scriptA.id)
            scriptRepository.deleteScript(scriptB.id)
        }
    }

    @Test
    fun test16_reflectionFieldWriteAndTypedArrays() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const Rect = droidx.android.class("android.graphics.Rect");
              const rect = await Rect.${'$'}new(1, 2, 10, 20);
              await rect.${'$'}set("left", 15);
              await rect.${'$'}set("bottom", 45);
              const left = await rect.${'$'}get("left");
              const width = await rect.width();
              const height = await rect.height();

              const bytes = await droidx.android.newArray("byte", { base64: "AQIDBA==" });
              const byteLen = await droidx.android.arrayLength(bytes);
              await droidx.android.arraySet(bytes, 1, 99);
              const secondByte = await droidx.android.arrayGet(bytes, 1);
              const updatedB64 = await droidx.android.arrayToBase64(bytes);

              const strArr = await droidx.android.newArray("java.lang.String", ["hello", "droidx"]);
              const firstStr = await droidx.android.arrayGet(strArr, 0);
              const secondStr = await droidx.android.arrayGet(strArr, 1);

              return { left, width, height, byteLen, secondByte, updatedB64, firstStr, secondStr };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertEquals(15, json.getInt("left"))
        assertEquals(-5, json.getInt("width")) // 10 - 15
        assertEquals(43, json.getInt("height")) // 45 - 2
        assertEquals(4, json.getInt("byteLen"))
        assertEquals(99, json.getInt("secondByte"))
        assertEquals("AWMDBA==", json.getString("updatedB64"))
        assertEquals("hello", json.getString("firstStr"))
        assertEquals("droidx", json.getString("secondStr"))
    }

    @Test
    fun test17_reflectionCallbacksInterfaceAndBroadcastReceiverAndNetworkCallback() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              let runnableCount = 0;
              const runnable = await droidx.android.createCallback("java.lang.Runnable", () => {
                runnableCount++;
              });
              await runnable.run();

              let receivedAction = null;
              let receivedExtra = null;
              let callbackError = null;
              const receiver = await droidx.android.createBroadcastReceiver((_ctx, intent) => {
                Promise.all([
                  intent.getAction(),
                  intent.getStringExtra("msg")
                ]).then(([action, extra]) => {
                  receivedAction = action;
                  receivedExtra = extra;
                }).catch((err) => {
                  callbackError = err.message || String(err);
                });
              });

              const ctx = await droidx.android.getContext();
              const pkg = await ctx.getPackageName();
              const actionName = pkg + ".TEST_BROADCAST";
              const IntentFilter = droidx.android.class("android.content.IntentFilter");
              const filter = await IntentFilter.${'$'}new(actionName);

              const Version = droidx.android.class("android.os.Build${'$'}VERSION");
              const sdk = await Version.${'$'}get("SDK_INT");
              if (sdk >= 33) {
                const Context = droidx.android.class("android.content.Context");
                const notExported = await Context.${'$'}get("RECEIVER_NOT_EXPORTED");
                await ctx.registerReceiver(receiver, filter, notExported);
              } else {
                await ctx.registerReceiver(receiver, filter);
              }

              const Intent = droidx.android.class("android.content.Intent");
              const broadcastIntent = await Intent.${'$'}new(actionName);
              await broadcastIntent.setPackage(pkg);
              await broadcastIntent.putExtra("msg", "hello-broadcast");
              await ctx.sendBroadcast(broadcastIntent);

              const netCb = await droidx.android.createNetworkCallback({
                onAvailable: () => {}
              });
              const netCbClass = netCb.${'$'}className;
              const hasCallbackId = typeof netCb.${'$'}callbackId === "string" && netCb.${'$'}callbackId.startsWith("cb-");

              for (let i = 0; i < 60 && receivedExtra === null && callbackError === null; i++) {
                await droidx.device.getInfo();
              }

              await ctx.unregisterReceiver(receiver);
              await receiver.${'$'}release();
              await netCb.${'$'}release();
              await runnable.${'$'}release();

              return {
                runnableCount,
                receivedAction,
                receivedExtra,
                callbackError,
                hasCallbackId,
                netCbClass
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertEquals(1, json.getInt("runnableCount"))
        assertEquals("uz.droidxscript.TEST_BROADCAST", json.getString("receivedAction"))
        assertEquals("hello-broadcast", json.getString("receivedExtra"))
        assertTrue(json.getBoolean("hasCallbackId"))
        assertTrue(json.getString("netCbClass").isNotBlank())
    }

    @Test
    fun test18_permissionsCheckAndNormalPermissionsGranted() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const internet = await droidx.permissions.check("android.permission.INTERNET");
              const multi = await droidx.permissions.checkMultiple([
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.VIBRATE",
                "android.permission.CAMERA",
                "android.permission.READ_PRIVILEGED_PHONE_STATE"
              ]);
              const reqInternet = await droidx.permissions.request("android.permission.INTERNET");
              return { internet, multi, reqInternet };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertTrue(json.getJSONObject("internet").getBoolean("granted"))
        assertEquals("granted", json.getJSONObject("internet").getString("status"))
        val multi = json.getJSONObject("multi")
        assertTrue(multi.getBoolean("android.permission.INTERNET"))
        assertTrue(multi.getBoolean("android.permission.ACCESS_NETWORK_STATE"))
        assertTrue(multi.getBoolean("android.permission.VIBRATE"))
        assertFalse(multi.getBoolean("android.permission.READ_PRIVILEGED_PHONE_STATE"))
        val expectedCameraGranted = ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        assertEquals(expectedCameraGranted, multi.getBoolean("android.permission.CAMERA"))
        assertTrue(json.getJSONObject("reqInternet").getBoolean("granted"))
    }

    @Test
    fun test19_largeByteArrayReturnsNativeHandle_andStringHandleReleaseCleansCallback() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const bigText = "A".repeat(700);
              const Str = droidx.android.class("java.lang.String");
              const jStr = await Str.${'$'}new(bigText);
              const bytesHandle = await jStr.getBytes("UTF-8");
              const len = await droidx.android.arrayLength(bytesHandle);
              const firstByte = await droidx.android.arrayGet(bytesHandle, 0);

              let cbCalls = 0;
              const cb = await droidx.android.createCallback("java.lang.Runnable", () => {
                cbCalls++;
              });
              await cb.run();
              const releasedByStringId = await droidx.android.release(cb.${'$'}handle);

              await bytesHandle.${'$'}release();
              await jStr.${'$'}release();

              return {
                isHandle: typeof bytesHandle.${'$'}handle === "string",
                className: bytesHandle.${'$'}className,
                len,
                firstByte,
                cbCalls,
                releasedByStringId
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertTrue(json.getBoolean("isHandle"))
        assertEquals("[B", json.getString("className"))
        assertEquals(700, json.getInt("len"))
        assertEquals(65, json.getInt("firstByte")) // 'A'
        assertEquals(1, json.getInt("cbCalls"))
        assertTrue(json.getBoolean("releasedByStringId"))
    }

    @Test
    fun test20_timersSleepSetTimeoutSetIntervalAndStopCancellation() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const t0 = (await droidx.time.now()).monotonicMs;
              await droidx.time.sleep(25);
              const t1 = (await droidx.time.now()).monotonicMs;

              let timeoutFired = 0;
              await new Promise((resolve) => {
                setTimeout((a, b) => {
                  timeoutFired = a + b;
                  resolve();
                }, 20, 4, 5);
              });

              let cancelledFired = false;
              const cancelledId = setTimeout(() => {
                cancelledFired = true;
              }, 30);
              clearTimeout(cancelledId);

              let ticks = 0;
              await new Promise((resolve) => {
                const iv = setInterval(() => {
                  ticks++;
                  if (ticks >= 2) {
                    clearInterval(iv);
                    resolve();
                  }
                }, 15);
              });

              await droidx.time.sleep(45);
              return {
                sleptMs: t1 - t0,
                timeoutFired,
                cancelledFired,
                ticks
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertTrue(json.getLong("sleptMs") >= 15L)
        assertEquals(9, json.getInt("timeoutFired"))
        assertFalse(json.getBoolean("cancelledFired"))
        assertEquals(2, json.getInt("ticks"))

        // Verify stopExecution() cancels an in-flight droidx.time.sleep(30000) cleanly
        val caps = runtimeManager.snapshot.value.capabilities
        if (caps.isolateTermination) {
            val job = launch {
                runtimeManager.executeScript("droidx.time.sleep(30000);")
            }
            var waited = 0L
            while (runtimeManager.snapshot.value.status != RuntimeStatus.EXECUTING && waited < 2000L) {
                delay(20)
                waited += 20
            }
            assertEquals(RuntimeStatus.EXECUTING, runtimeManager.snapshot.value.status)
            runtimeManager.stopExecution()
            job.join()
            assertEquals(RuntimeStatus.READY, runtimeManager.snapshot.value.status)
        }
    }

    @Test
    fun test21_httpFetchAgainstLocalLoopbackServer() = runBlocking {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader(Charsets.UTF_8)
                        val requestLine = reader.readLine() ?: return@use
                        var contentLength = 0
                        while (true) {
                            val hdr = reader.readLine() ?: break
                            if (hdr.isEmpty()) break
                            if (hdr.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = hdr.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                        }
                        val reqBody = if (contentLength > 0) {
                            val buf = CharArray(contentLength)
                            var read = 0
                            while (read < contentLength) {
                                val r = reader.read(buf, read, contentLength - read)
                                if (r < 0) break
                                read += r
                            }
                            String(buf, 0, read)
                        } else {
                            ""
                        }
                        val jsonResp = JSONObject()
                            .put("method", requestLine.substringBefore(" "))
                            .put("echo", reqBody)
                            .toString()
                        val bytes = jsonResp.toByteArray(Charsets.UTF_8)
                        val out = s.getOutputStream()
                        out.write(
                            ("HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                        )
                        out.write(bytes)
                        out.flush()
                    }
                }
            } catch (_: Throwable) {
                // Server closed
            }
        }

        try {
            val result = runtimeManager.executeScript(
                """
                (async () => {
                  const getRes = await droidx.http.get("http://127.0.0.1:$port/ping");
                  const getData = getRes.json();

                  const postRes = await droidx.http.post("http://127.0.0.1:$port/submit", { msg: "ok", n: 7 });
                  const postData = postRes.json();

                  let fileErrCode = null;
                  try {
                    await droidx.http.get("file:///etc/hosts");
                  } catch (err) {
                    fileErrCode = err.code;
                  }

                  return {
                    getStatus: getRes.status,
                    getOk: getRes.ok,
                    getMethod: getData.method,
                    postMethod: postData.method,
                    postEcho: JSON.parse(postData.echo),
                    fileErrCode
                  };
                })();
                """.trimIndent()
            )

            assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
            val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
            assertEquals(200, json.getInt("getStatus"))
            assertTrue(json.getBoolean("getOk"))
            assertEquals("GET", json.getString("getMethod"))
            assertEquals("POST", json.getString("postMethod"))
            assertEquals("ok", json.getJSONObject("postEcho").getString("msg"))
            assertEquals(7, json.getJSONObject("postEcho").getInt("n"))
            assertEquals("INVALID_ARGS", json.getString("fileErrCode"))
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun test22_fsWorkspaceCrudBase64AndPathTraversalGuard() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              await droidx.fs.mkdir("it_dir");
              await droidx.fs.writeText("it_dir/note.txt", "Alpha");
              await droidx.fs.appendText("it_dir/note.txt", "-Beta");
              const text = await droidx.fs.readText("it_dir/note.txt");
              await droidx.fs.copy("it_dir/note.txt", "it_dir/copy.txt");
              await droidx.fs.move("it_dir/copy.txt", "it_dir/moved.txt");
              const list = await droidx.fs.list("it_dir");
              const st = await droidx.fs.stat("it_dir/moved.txt");

              await droidx.fs.writeBase64("it_dir/bin.dat", "AQID");
              const b64 = await droidx.fs.readBase64("it_dir/bin.dat");

              let escapeCode = null;
              try {
                await droidx.fs.readText("../scripts/main.js");
              } catch (err) {
                escapeCode = err.code;
              }

              const removed = await droidx.fs.remove("it_dir", true);
              const existsAfter = await droidx.fs.exists("it_dir");

              return {
                text,
                names: list.map((e) => e.name),
                isFile: st.isFile,
                sizeBytes: st.sizeBytes,
                b64,
                escapeCode,
                removed,
                existsAfter
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertEquals("Alpha-Beta", json.getString("text"))
        assertTrue(json.getBoolean("isFile"))
        assertEquals(10, json.getInt("sizeBytes"))
        assertEquals("AQID", json.getString("b64"))
        assertEquals("ACCESS_DENIED", json.getString("escapeCode"))
        assertTrue(json.getBoolean("removed"))
        assertFalse(json.getBoolean("existsAfter"))
    }

    @Test
    fun test23_cryptoWebUtilitiesClipboardAndAndroidUsing() = runBlocking {
        val result = runtimeManager.executeScript(
            """
            (async () => {
              const sha = await droidx.crypto.sha256("abc");
              const hmac = await droidx.crypto.hmacSha256("Jefe", "what do ya want for nothing?");
              const uuid = await droidx.crypto.randomUUID();
              const enc = new TextEncoder().encode("DroidX!");
              const dec = new TextDecoder().decode(enc);
              const b64 = btoa("DroidX");
              const unb64 = atob(b64);
              const params = new URLSearchParams({ a: "1", b: "two words" });

              await droidx.clipboard.setText("droidx-clip-ok");

              let trackedHandle = null;
              const uriHost = await droidx.android.using(async (scope) => {
                const Uri = droidx.android.class("android.net.Uri");
                const uri = scope.track(await Uri.parse("https://droidx.uz/test"));
                trackedHandle = uri.${'$'}handle;
                return await uri.getHost();
              });

              let postUsingCode = null;
              try {
                await droidx.android.invoke(trackedHandle, "getHost", []);
              } catch (err) {
                postUsingCode = err.code;
              }

              return {
                sha,
                hmac,
                uuidLen: uuid.length,
                dec,
                b64,
                unb64,
                queryStr: params.toString(),
                uriHost,
                postUsingCode
              };
            })();
            """.trimIndent()
        )

        assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", json.getString("sha"))
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", json.getString("hmac"))
        assertEquals(36, json.getInt("uuidLen"))
        assertEquals("DroidX!", json.getString("dec"))
        assertEquals("RHJvaWRY", json.getString("b64"))
        assertEquals("DroidX", json.getString("unb64"))
        assertEquals("a=1&b=two%20words", json.getString("queryStr"))
        assertEquals("droidx.uz", json.getString("uriHost"))
        assertEquals("HANDLE_NOT_FOUND", json.getString("postUsingCode"))
    }

    @Test
    fun test24_phase3EdgeCasesHttpEmpty404JsonFsTmpAndWebUtilities() = runBlocking {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader(Charsets.UTF_8)
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(" ").getOrElse(1) { "/" }
                        while (true) {
                            val hdr = reader.readLine() ?: break
                            if (hdr.isEmpty()) break
                        }
                        val (statusLine, bytes) = when (path) {
                            "/empty404" -> "404 Not Found" to ByteArray(0)
                            "/json" -> "200 OK" to """{"ok":true,"n":42}""".toByteArray(Charsets.UTF_8)
                            else -> "200 OK" to ByteArray(0)
                        }
                        val out = s.getOutputStream()
                        out.write(
                            ("HTTP/1.1 $statusLine\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                        )
                        out.write(bytes)
                        out.flush()
                    }
                }
            } catch (_: Throwable) {
                // Server closed
            }
        }

        try {
            val result = runtimeManager.executeScript(
                """
                (async () => {
                  const empty404 = await droidx.http.get("http://127.0.0.1:$port/empty404");
                  const jsonRes = await droidx.http.get("http://127.0.0.1:$port/json", { responseType: "json" });

                  await droidx.fs.writeText("cache.tmp", "tmp-ok");
                  const rootExists = await droidx.fs.exists("");
                  const rootStat = await droidx.fs.stat("");
                  const listed = await droidx.fs.list("");
                  const hasTmp = listed.some((e) => e.name === "cache.tmp");
                  await droidx.fs.remove("cache.tmp");

                  // UTF-8 boundary safe encodeInto ("A" = 1B, "🚀" = 4B -> buf[4] fits only "A")
                  const buf = new Uint8Array(4);
                  const encRes = new TextEncoder().encodeInto("A\uD83D\uDE80B", buf);

                  // Malformed percent encoding in URLSearchParams does not crash
                  const badParams = new URLSearchParams("a=%ZZ&b=ok");

                  // Zero-delay burst timers
                  let zeroCount = 0;
                  for (let i = 0; i < 6; i++) {
                    await new Promise((r) => setTimeout(() => { zeroCount++; r(); }, 0));
                  }

                  return {
                    empty404Status: empty404.status,
                    empty404Body: empty404.body,
                    jsonDataN: jsonRes.data ? jsonRes.data.n : null,
                    rootExists,
                    rootIsDir: rootStat.isDirectory,
                    hasTmp,
                    encRead: encRes.read,
                    encWritten: encRes.written,
                    badParamA: badParams.get("a"),
                    badParamB: badParams.get("b"),
                    zeroCount
                  };
                })();
                """.trimIndent()
            )

            assertTrue("Expected Success, got $result", result is ExecutionResult.Success)
            val json = JSONObject(requireNotNull((result as ExecutionResult.Success).value))
            assertEquals(404, json.getInt("empty404Status"))
            assertEquals("", json.getString("empty404Body"))
            assertEquals(42, json.getInt("jsonDataN"))
            assertTrue(json.getBoolean("rootExists"))
            assertTrue(json.getBoolean("rootIsDir"))
            assertTrue(json.getBoolean("hasTmp"))
            assertEquals(1, json.getInt("encRead"))
            assertEquals(1, json.getInt("encWritten"))
            assertEquals("%ZZ", json.getString("badParamA"))
            assertEquals("ok", json.getString("badParamB"))
            assertEquals(6, json.getInt("zeroCount"))
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun test24_topLevelAwaitAndReplPersistence() = runBlocking {
        // 1. Native REPL let/const persistence stays intact for non-await scripts
        val decl = runtimeManager.executeScript("let replCount = 10;")
        assertTrue("Expected Success, got $decl", decl is ExecutionResult.Success)

        // 2. Single top-level await expression without IIFE wrapper
        val exprRes = runtimeManager.executeScript("await droidx.device.getInfo();")
        assertTrue("Expected Success, got $exprRes", exprRes is ExecutionResult.Success)
        val exprJson = JSONObject(requireNotNull((exprRes as ExecutionResult.Success).value))
        assertEquals(Build.MODEL, exprJson.getString("model"))

        // 3. Multi-statement top-level await with trailing expression reading/mutating REPL state
        val splitRes = runtimeManager.executeScript(
            """
            const info = await droidx.device.getInfo();
            await droidx.time.sleep(15);
            replCount += 5;
            ({ model: info.model, count: replCount });
            """.trimIndent()
        )
        assertTrue("Expected Success, got $splitRes", splitRes is ExecutionResult.Success)
        val splitJson = JSONObject(requireNotNull((splitRes as ExecutionResult.Success).value))
        assertEquals(Build.MODEL, splitJson.getString("model"))
        assertEquals(15, splitJson.getInt("count"))

        // 4. Multi-statement top-level await with explicit return
        val returnRes = runtimeManager.executeScript(
            """
            const uuid = await droidx.crypto.randomUUID();
            return { uuidLen: uuid.length, countNow: replCount };
            """.trimIndent()
        )
        assertTrue("Expected Success, got $returnRes", returnRes is ExecutionResult.Success)
        val retJson = JSONObject(requireNotNull((returnRes as ExecutionResult.Success).value))
        assertEquals(36, retJson.getInt("uuidLen"))
        assertEquals(15, retJson.getInt("countNow"))

        // 5. Rejected top-level await propagates error cleanly
        val errRes = runtimeManager.executeScript(
            """
            await Promise.reject(new Error("top-level-boom"));
            """.trimIndent()
        )
        assertTrue("Expected Failure, got $errRes", errRes is ExecutionResult.Failure)
        assertTrue((errRes as ExecutionResult.Failure).message.contains("top-level-boom"))
    }

    @Test
    fun test25_moduleSystemRequireAndCacheInvalidation() = runBlocking {
        val helper = scriptRepository.createScript(
            "modHelper",
            """
            let loadCount = 0;
            loadCount++;
            exports.version = 1;
            exports.loadCount = () => loadCount;
            exports.greet = (n) => "Hello " + n;
            """.trimIndent()
        )
        val circA = scriptRepository.createScript(
            "circA",
            """
            exports.loaded = false;
            const b = require("./circB.js");
            exports.loaded = true;
            exports.fromB = b.value;
            """.trimIndent()
        )
        val circB = scriptRepository.createScript(
            "circB",
            """
            const a = require("./circA");
            exports.sawAInitialLoaded = a.loaded;
            exports.value = 99;
            """.trimIndent()
        )

        try {
            val first = runtimeManager.executeScript(
                """
                const h1 = require("./modHelper.js");
                const h2 = require("modHelper");
                const a = require("./circA");
                const b = require("./circB.js");
                const list = await droidx.modules.list();

                await droidx.fs.mkdir("moddir");
                await droidx.fs.writeText("moddir/dyn.js", "module.exports = { tag: 'v1' };");
                const dyn1 = await droidx.require("./moddir/dyn");

                ({
                  sameInstance: h1 === h2,
                  version: h1.version,
                  greeting: h1.greet("DroidX"),
                  aFromB: a.fromB,
                  aLoaded: a.loaded,
                  bSawInitial: b.sawAInitialLoaded,
                  hasHelperInList: list.includes("modHelper.js"),
                  dynTag: dyn1.tag
                });
                """.trimIndent()
            )
            assertTrue("Expected Success, got $first", first is ExecutionResult.Success)
            val json1 = JSONObject(requireNotNull((first as ExecutionResult.Success).value))
            assertTrue(json1.getBoolean("sameInstance"))
            assertEquals(1, json1.getInt("version"))
            assertEquals("Hello DroidX", json1.getString("greeting"))
            assertEquals(99, json1.getInt("aFromB"))
            assertTrue(json1.getBoolean("aLoaded"))
            assertFalse(json1.getBoolean("bSawInitial"))
            assertTrue(json1.getBoolean("hasHelperInList"))
            assertEquals("v1", json1.getString("dynTag"))

            // Editing modHelper.js must invalidate JS cache automatically on next execution
            scriptRepository.saveScript(
                helper.id,
                """
                exports.version = 2;
                exports.greet = (n) => "Updated " + n;
                """.trimIndent()
            )
            val second = runtimeManager.executeScript(
                """
                const hUpdated = require("./modHelper.js");
                await droidx.fs.writeText("moddir/dyn.js", "module.exports = { tag: 'v2' };");
                const dyn2 = await droidx.require("./moddir/dyn.js");
                ({ version: hUpdated.version, greeting: hUpdated.greet("DroidX"), dynTag: dyn2.tag });
                """.trimIndent()
            )
            assertTrue("Expected Success, got $second", second is ExecutionResult.Success)
            val json2 = JSONObject(requireNotNull((second as ExecutionResult.Success).value))
            assertEquals(2, json2.getInt("version"))
            assertEquals("Updated DroidX", json2.getString("greeting"))
            assertEquals("v2", json2.getString("dynTag"))
        } finally {
            runCatching { scriptRepository.deleteScript(helper.id) }
            runCatching { scriptRepository.deleteScript(circA.id) }
            runCatching { scriptRepository.deleteScript(circB.id) }
            runCatching {
                app.workspaceFileStore.remove("moddir", recursive = true)
            }
        }
    }

    @Test
    fun test26_deviceBatteryNetworkLocaleAndAccessMode() = runBlocking {
        try {
            val res = runtimeManager.executeScript(
                """
                const battery = await droidx.device.getBattery();
                const network = await droidx.device.getNetwork();
                const locale = await droidx.device.getLocale();
                const initialMode = await droidx.android.getAccessMode();
                ({ battery, network, locale, initialMode });
                """.trimIndent()
            )
            assertTrue("Expected Success, got $res", res is ExecutionResult.Success)
            val json = JSONObject(requireNotNull((res as ExecutionResult.Success).value))

            val battery = json.getJSONObject("battery")
            assertTrue(battery.getInt("level") in -1..100)
            assertTrue(battery.has("isCharging"))
            assertTrue(battery.getString("status").isNotBlank())

            val network = json.getJSONObject("network")
            assertTrue(network.has("connected"))
            assertTrue(network.has("metered"))
            assertTrue(network.getString("transport").isNotBlank())

            val locale = json.getJSONObject("locale")
            assertTrue(locale.getString("languageTag").isNotBlank())
            assertTrue(locale.getString("timezoneId").isNotBlank())
            assertEquals("FULL_HOST_ACCESS", json.getString("initialMode"))

            // Switch reflection mode dynamically to STRICT
            reflectionRuntime.setAccessMode(ReflectionAccessMode.STRICT)
            val strictRes = runtimeManager.executeScript(
                """
                const mode = await droidx.android.getAccessMode();
                let blockedCode = null;
                try {
                  await droidx.android.invokeStatic("java.lang.Runtime", "getRuntime", []);
                } catch (e) {
                  blockedCode = e.code;
                }
                const allowedBuild = await droidx.android.getStaticField("android.os.Build", "MODEL");
                ({ mode, blockedCode, allowedBuild });
                """.trimIndent()
            )
            assertTrue("Expected Success, got $strictRes", strictRes is ExecutionResult.Success)
            val strictJson = JSONObject(requireNotNull((strictRes as ExecutionResult.Success).value))
            assertEquals("STRICT", strictJson.getString("mode"))
            assertEquals("ACCESS_DENIED", strictJson.getString("blockedCode"))
            assertEquals(Build.MODEL, strictJson.getString("allowedBuild"))

            // Switch back to FULL_HOST_ACCESS
            reflectionRuntime.setAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
            val fullRes = runtimeManager.executeScript(
                """
                const mode = await droidx.android.getAccessMode();
                const rt = await droidx.android.invokeStatic("java.lang.Runtime", "getRuntime", []);
                const cpus = await rt.availableProcessors();
                ({ mode, cpus });
                """.trimIndent()
            )
            assertTrue("Expected Success, got $fullRes", fullRes is ExecutionResult.Success)
            val fullJson = JSONObject(requireNotNull((fullRes as ExecutionResult.Success).value))
            assertEquals("FULL_HOST_ACCESS", fullJson.getString("mode"))
            assertTrue(fullJson.getInt("cpus") >= 1)
        } finally {
            reflectionRuntime.setAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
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
