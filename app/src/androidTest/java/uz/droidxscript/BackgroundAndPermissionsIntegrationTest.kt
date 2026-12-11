package uz.droidxscript

import android.Manifest
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uz.droidxscript.background.BackgroundRunState
import uz.droidxscript.background.ExecutionTrigger
import uz.droidxscript.projects.ProjectRepository
import uz.droidxscript.runtime.ExecutionResult
import uz.droidxscript.settings.AppSettings
import uz.droidxscript.storage.StorageGetResult

/**
 * Physical-device instrumentation tests for Phase 5 Part 2:
 * - Parallel Editor + REPL + ForegroundService Keep-Alive Background Engine + `onStop` hook
 * - Configurable maxConcurrentBackgroundIsolates enforcement
 * - `droidx.notifications.*` posting and cancellation
 * - `droidx.scheduler.*` + Android `JobScheduler` `ScriptJobService` + persistent `ExecutionLogStore`
 */
@RunWith(AndroidJUnit4::class)
class BackgroundAndPermissionsIntegrationTest {

    private lateinit var app: MainApplication
    private val createdProjectIds = mutableListOf<String>()

    @Before
    fun setUp() = runBlocking {
        app = InstrumentationRegistry.getInstrumentation()
            .targetContext
            .applicationContext as MainApplication
        app.appSettingsStore.setMaxConcurrentBackgroundIsolates(
            AppSettings.DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES
        )
        app.backgroundExecutionManager.stopAll("test_setup")
        val testNames = setOf("KeepAliveWorker", "BgOne", "BgTwo", "BgThree", "WorkerJobProj")
        for (existing in app.projectRepository.listProjects()) {
            if (existing.name in testNames && !existing.isDefault) {
                runCatching { app.schedulerGateway.cancelAllForProject(existing.id) }
                runCatching { app.executionLogStore.clearProjectLogs(existing.id) }
                runCatching { app.scriptStorageStore.deleteStorage(existing.id) }
                app.projectRuntimeManager.closeProjectSession(existing.id)
                runCatching { app.projectRepository.deleteProject(existing.id) }
            }
        }
        Unit
    }

    @After
    fun tearDown() = runBlocking {
        app.backgroundExecutionManager.stopAll("test_teardown")
        for (id in createdProjectIds.reversed()) {
            runCatching { app.schedulerGateway.cancelAllForProject(id) }
            runCatching { app.executionLogStore.clearProjectLogs(id) }
            runCatching { app.scriptStorageStore.deleteStorage(id) }
            app.projectRuntimeManager.closeProjectSession(id)
            runCatching { app.projectRepository.deleteProject(id) }
        }
        createdProjectIds.clear()
        app.appSettingsStore.setMaxConcurrentBackgroundIsolates(
            AppSettings.DEFAULT_MAX_CONCURRENT_BACKGROUND_ISOLATES
        )
        Unit
    }

    @Test
    fun test1_parallelEditorReplAndKeepAliveBackgroundWithGracefulOnStopAndLogs() = runBlocking {
        val bgProj = app.projectRepository.createProject(
            name = "KeepAliveWorker",
            initialMainCode = """
                const state = await droidx.lifecycle.getState();
                console.log("BG_STARTED trigger=" + state.trigger);
                await droidx.lifecycle.onStop(async (info) => {
                  console.log("BG_ON_STOP reason=" + info.reason);
                  await droidx.storage.set("stopped_cleanly", true);
                });
                await droidx.storage.set("bg_ready", state.isBackground);
                ({ isBg: state.isBackground, keepAlive: state.keepAlive });
            """.trimIndent(),
        ).also { createdProjectIds += it.id }

        app.projectRepository.updateBackgroundConfig(bgProj.id, keepAlive = true)
        app.backgroundExecutionManager.startProject(
            projectId = bgProj.id,
            trigger = ExecutionTrigger.BACKGROUND_SERVICE,
            ensureForegroundService = true,
        )

        withTimeout(20_000) {
            while (true) {
                val active = app.backgroundExecutionManager.state.value.activeProjects
                    .firstOrNull { it.projectId == bgProj.id }
                val readyVal = app.scriptStorageStore.get(bgProj.id, "bg_ready")
                if (active?.state == BackgroundRunState.KEEP_ALIVE && readyVal is StorageGetResult.Found) {
                    break
                }
                delay(150)
            }
        }
        assertTrue(app.backgroundExecutionManager.isProjectRunning(bgProj.id))

        // While Keep-Alive background isolate runs, run interactive default project & REPL concurrently
        val defaultSession = app.projectRuntimeManager.ensureProjectLoaded(
            ProjectRepository.DEFAULT_PROJECT_ID,
            ProjectRepository.DEFAULT_PROJECT_NAME,
        )
        val edRes = defaultSession.execute("({ editorAlive: true, bgCheck: await droidx.lifecycle.isBackground() });")
        assertTrue("Expected interactive Success, got $edRes", edRes is ExecutionResult.Success)
        val edJson = JSONObject(requireNotNull((edRes as ExecutionResult.Success).value))
        assertTrue(edJson.getBoolean("editorAlive"))
        assertFalse(edJson.getBoolean("bgCheck"))

        val replRes = app.projectRuntimeManager.replSession.execute("6 * 7;")
        assertEquals("42", (replRes as ExecutionResult.Success).value)

        // Gracefully stop background project -> onStop runs within 1.5s grace window
        app.backgroundExecutionManager.stopProject(bgProj.id, reason = "test_graceful_stop")
        assertFalse(app.backgroundExecutionManager.isProjectRunning(bgProj.id))

        val stoppedVal = app.scriptStorageStore.get(bgProj.id, "stopped_cleanly")
        assertTrue("Expected onStop to persist stopped_cleanly", stoppedVal is StorageGetResult.Found)
        assertEquals(true, (stoppedVal as StorageGetResult.Found).value)

        val runs = app.executionLogStore.listRuns(bgProj.id)
        assertTrue(runs.isNotEmpty())
        assertEquals(BackgroundRunState.STOPPED, runs.first().state)
        val fullLog = app.executionLogStore.readRunLog(bgProj.id, runs.first().runId)
        assertTrue(fullLog.contains("BG_STARTED"))
        assertTrue(fullLog.contains("BG_ON_STOP"))
    }

    @Test
    fun test2_concurrentBackgroundIsolateLimitEnforcedFromSettings() = runBlocking {
        app.appSettingsStore.setMaxConcurrentBackgroundIsolates(2)

        val p1 = app.projectRepository.createProject("BgOne", initialMainCode = "console.log('1');")
            .also { createdProjectIds += it.id }
        val p2 = app.projectRepository.createProject("BgTwo", initialMainCode = "console.log('2');")
            .also { createdProjectIds += it.id }
        val p3 = app.projectRepository.createProject("BgThree", initialMainCode = "console.log('3');")
            .also { createdProjectIds += it.id }

        app.projectRepository.updateBackgroundConfig(p1.id, keepAlive = true)
        app.projectRepository.updateBackgroundConfig(p2.id, keepAlive = true)
        app.projectRepository.updateBackgroundConfig(p3.id, keepAlive = true)

        app.backgroundExecutionManager.startProject(p1.id, ensureForegroundService = false)
        app.backgroundExecutionManager.startProject(p2.id, ensureForegroundService = false)

        val thirdAttempt = runCatching {
            app.backgroundExecutionManager.startProject(p3.id, ensureForegroundService = false)
        }
        assertTrue(thirdAttempt.isFailure)
        assertTrue(thirdAttempt.exceptionOrNull()?.message?.contains("limit", ignoreCase = true) == true)

        app.backgroundExecutionManager.stopAll("limit_test_done")
        assertEquals(0, app.backgroundExecutionManager.state.value.activeProjects.size)
    }

    @Test
    fun test3_notificationsBridgePostsAndCancelsWhenPermitted() = runBlocking {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                    app.packageName,
                    Manifest.permission.POST_NOTIFICATIONS,
                )
            }
        }
        val session = app.projectRuntimeManager.ensureProjectLoaded(
            ProjectRepository.DEFAULT_PROJECT_ID,
            ProjectRepository.DEFAULT_PROJECT_NAME,
        )
        val res = session.execute(
            """
            const enabled = await droidx.notifications.areEnabled();
            if (!enabled) {
              return { skipped: true };
            }
            const s1 = await droidx.notifications.show({ id: "t1", title: "DroidX Test", body: "Live notification" });
            const c1 = await droidx.notifications.cancel("t1");
            const s2 = await droidx.notifications.show("DroidX Test 2", "Body 2");
            const cAll = await droidx.notifications.cancelAll();
            ({ skipped: false, shownId: s1.id, cancelled: c1, s2Shown: s2.shown, cancelledCount: cAll });
            """.trimIndent()
        )
        assertTrue("Expected Success, got $res", res is ExecutionResult.Success)
        val json = JSONObject(requireNotNull((res as ExecutionResult.Success).value))
        if (!json.getBoolean("skipped")) {
            assertEquals("t1", json.getString("shownId"))
            assertTrue(json.getBoolean("cancelled"))
            assertTrue(json.getBoolean("s2Shown"))
            assertTrue(json.getInt("cancelledCount") >= 1)
        }
    }

    @Test
    fun test4_jobSchedulerServiceAndSchedulerBridgeEndToEnd() = runBlocking {
        val jobProj = app.projectRepository.createProject(
            name = "WorkerJobProj",
            initialMainCode = """
                console.log("WM_JOB_DONE");
                const st = await droidx.lifecycle.getState();
                await droidx.storage.set("wm_trigger", st.trigger);
                await droidx.storage.set("wm_ok", true);
                st.trigger;
            """.trimIndent(),
        ).also { createdProjectIds += it.id }

        val session = app.projectRuntimeManager.ensureProjectLoaded(jobProj.id, jobProj.name)
        val scheduleRes = session.execute(
            """
            let tooShortErr = null;
            try {
              await droidx.scheduler.schedulePeriodic({ jobId: "bad", intervalMinutes: 5 });
            } catch (e) {
              tooShortErr = e.code;
            }
            const once = await droidx.scheduler.scheduleOnce({ jobId: "once1", delaySeconds: 0 });
            const per = await droidx.scheduler.schedulePeriodic({
              jobId: "per1",
              intervalMinutes: 15,
              requiresCharging: true
            });
            const cancelledPer = await droidx.scheduler.cancel("per1");
            const jobs = await droidx.scheduler.list();
            ({ tooShortErr, workName: once.workName, cancelledPer, jobsCount: jobs.length });
            """.trimIndent()
        )
        assertTrue("Expected schedule Success, got $scheduleRes", scheduleRes is ExecutionResult.Success)
        val sJson = JSONObject(requireNotNull((scheduleRes as ExecutionResult.Success).value))
        assertEquals("INVALID_ARGS", sJson.getString("tooShortErr"))
        assertTrue(sJson.getBoolean("cancelledPer"))
        assertEquals(1, sJson.getInt("jobsCount"))

        withTimeout(30_000) {
            while (true) {
                val jobs = app.schedulerGateway.listJobs(jobProj.id)
                val onceState = jobs.firstOrNull { it.jobId == "once1" }?.liveState
                val runs = app.executionLogStore.listRuns(jobProj.id)
                val hasCompletedRun = runs.any {
                    it.trigger == ExecutionTrigger.SCHEDULED_JOB && it.state == BackgroundRunState.COMPLETED
                }
                if (onceState == "SUCCEEDED" && hasCompletedRun) break
                if (onceState == "FAILED" || onceState == "CANCELLED") {
                    throw AssertionError("Scheduled job ended in unexpected state $onceState")
                }
                delay(250)
            }
        }

        val okStored = app.scriptStorageStore.get(jobProj.id, "wm_ok")
        val trigStored = app.scriptStorageStore.get(jobProj.id, "wm_trigger")
        assertTrue(okStored is StorageGetResult.Found)
        assertEquals(true, (okStored as StorageGetResult.Found).value)
        assertTrue(trigStored is StorageGetResult.Found)
        assertEquals("scheduled_job", (trigStored as StorageGetResult.Found).value)

        val runs = app.executionLogStore.listRuns(jobProj.id)
        val wmRun = runs.firstOrNull {
            it.trigger == ExecutionTrigger.SCHEDULED_JOB &&
                it.state == BackgroundRunState.COMPLETED &&
                it.runId.startsWith("job-once1-")
        }
        assertTrue("Expected completed once1 run in $runs", wmRun != null)
        val runLog = app.executionLogStore.readRunLog(jobProj.id, wmRun!!.runId)
        assertTrue("Expected WM_JOB_DONE in log:\n$runLog", runLog.contains("WM_JOB_DONE"))
    }
}
