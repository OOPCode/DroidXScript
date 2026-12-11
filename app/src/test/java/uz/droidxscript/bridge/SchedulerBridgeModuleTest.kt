package uz.droidxscript.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uz.droidxscript.background.ScheduledJobKind
import uz.droidxscript.background.ScheduledJobRecord
import uz.droidxscript.background.ScheduledJobStore

class SchedulerBridgeModuleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeSchedulerGateway(
        private val store: ScheduledJobStore,
    ) : SchedulerGateway {
        override suspend fun scheduleOnce(
            projectId: String,
            jobId: String,
            delaySeconds: Long,
            requiresNetwork: Boolean,
            requiresCharging: Boolean,
        ): ScheduledJobRecord {
            val rec = ScheduledJobRecord(
                jobId = jobId,
                projectId = projectId,
                projectName = projectId,
                kind = ScheduledJobKind.ONCE,
                delaySeconds = delaySeconds,
                requiresNetwork = requiresNetwork,
                requiresCharging = requiresCharging,
                workName = "droidx_job_${projectId}_$jobId",
                createdAtMs = System.currentTimeMillis(),
                liveState = "ENQUEUED",
            )
            store.put(rec)
            return rec
        }

        override suspend fun schedulePeriodic(
            projectId: String,
            jobId: String,
            intervalMinutes: Long,
            requiresNetwork: Boolean,
            requiresCharging: Boolean,
        ): ScheduledJobRecord {
            val rec = ScheduledJobRecord(
                jobId = jobId,
                projectId = projectId,
                projectName = projectId,
                kind = ScheduledJobKind.PERIODIC,
                intervalMinutes = intervalMinutes,
                requiresNetwork = requiresNetwork,
                requiresCharging = requiresCharging,
                workName = "droidx_job_${projectId}_$jobId",
                createdAtMs = System.currentTimeMillis(),
                liveState = "ENQUEUED",
            )
            store.put(rec)
            return rec
        }

        override suspend fun listJobs(projectId: String?): List<ScheduledJobRecord> {
            return if (projectId == null) store.listAll() else store.listForProject(projectId)
        }

        override suspend fun cancelJob(projectId: String, jobId: String): Boolean {
            return store.remove(projectId, jobId) != null
        }

        override suspend fun cancelAllForProject(projectId: String): Int {
            return store.removeAllForProject(projectId).size
        }
    }

    @Test
    fun schedulerModule_validatesOwnershipIntervalsPersistenceAndCancel() = runTest {
        val store = ScheduledJobStore(tempFolder.newFolder("files"))
        val dispatcher = BridgeDispatcher(listOf(SchedulerBridgeModule(FakeSchedulerGateway(store))))
        val projCtx = BridgeContext(scriptId = "proj-1")
        val replCtx = BridgeContext(scriptId = "repl")

        // Periodic interval < 15 -> INVALID_ARGS
        val badPeriodic = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "s1",
                    "scheduler.schedulePeriodic",
                    JSONObject().put("jobId", "tooFast").put("intervalMinutes", 5),
                ),
                projCtx,
            )
        )
        assertFalse(badPeriodic.getBoolean("success"))
        assertEquals(BridgeErrorCode.INVALID_ARGS.name, badPeriodic.getJSONObject("error").getString("code"))

        // Schedule valid once and periodic jobs
        val onceResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "s2",
                    "scheduler.scheduleOnce",
                    JSONObject().put("jobId", "syncOnce").put("delaySeconds", 15).put("requiresNetwork", true),
                ),
                projCtx,
            )
        )
        assertTrue(onceResp.getBoolean("success"))
        assertEquals("ONCE", onceResp.getJSONObject("result").getString("kind"))

        val periodicResp = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "s3",
                    "scheduler.schedulePeriodic",
                    JSONObject().put("jobId", "hourly").put("intervalMinutes", 60),
                ),
                projCtx,
            )
        )
        assertTrue(periodicResp.getBoolean("success"))
        assertEquals(60L, periodicResp.getJSONObject("result").getLong("intervalMinutes"))

        // Cross-project schedule attempt from project isolate -> ACCESS_DENIED
        val crossDenied = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "s4",
                    "scheduler.list",
                    JSONObject().put("projectId", "other-proj"),
                ),
                projCtx,
            )
        )
        assertFalse(crossDenied.getBoolean("success"))
        assertEquals(BridgeErrorCode.ACCESS_DENIED.name, crossDenied.getJSONObject("error").getString("code"))

        // REPL can query explicit projectId
        val replList = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request(
                    "s5",
                    "scheduler.list",
                    JSONObject().put("projectId", "proj-1"),
                ),
                replCtx,
            )
        )
        assertTrue(replList.getBoolean("success"))
        assertEquals(2, replList.getJSONObject("result").getJSONArray("jobs").length())

        // Cancel one, then cancelAll
        val cancelOne = JSONObject(
            dispatcher.dispatch(
                InboundBridgeMessage.Request("s6", "scheduler.cancel", JSONObject().put("jobId", "syncOnce")),
                projCtx,
            )
        )
        assertTrue(cancelOne.getJSONObject("result").getBoolean("cancelled"))

        val cancelAll = JSONObject(
            dispatcher.dispatch(InboundBridgeMessage.Request("s7", "scheduler.cancelAll", JSONObject()), projCtx)
        )
        assertEquals(1, cancelAll.getJSONObject("result").getInt("cancelledCount"))
        assertTrue(store.listForProject("proj-1").isEmpty())
    }
}
