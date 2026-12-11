package uz.droidxscript.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExecutionLogStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun lifecycleRetentionAndByteCap_workCorrectly() {
        val baseDir = tempFolder.newFolder("files")
        val store = ExecutionLogStore(
            baseDir = baseDir,
            maxRunsPerProject = 3,
            maxLogBytesPerRun = 512,
        )

        // Start 4 runs -> only newest 3 kept
        for (i in 1..4) {
            val runId = "run-$i"
            store.startRun(
                projectId = "proj1",
                projectName = "Demo",
                entryPoint = "main.js",
                runId = runId,
                trigger = ExecutionTrigger.BACKGROUND_SERVICE,
                startedAtMs = i * 1000L,
            )
            store.appendLine("proj1", runId, "LOG", "line for $runId")
            store.finishRun(
                projectId = "proj1",
                runId = runId,
                state = BackgroundRunState.COMPLETED,
                summary = "ok-$i",
                finishedAtMs = i * 1000L + 50L,
            )
        }

        val runs = store.listRuns("proj1")
        assertEquals(3, runs.size)
        assertEquals(listOf("run-4", "run-3", "run-2"), runs.map { it.runId })
        assertTrue(store.readRunLog("proj1", "run-1").isEmpty())
        assertTrue(store.readRunLog("proj1", "run-4").contains("line for run-4"))

        // Truncation at 512 bytes
        store.startRun(
            projectId = "proj2",
            projectName = "BigLog",
            entryPoint = "main.js",
            runId = "big-1",
            trigger = ExecutionTrigger.SCHEDULED_JOB,
        )
        repeat(25) { idx ->
            store.appendLine("proj2", "big-1", "LOG", "payload-$idx-" + "x".repeat(40))
        }
        val bigText = store.readRunLog("proj2", "big-1")
        assertTrue(bigText.contains("Log truncated"))

        // Cross-project listing sorted newest first
        val cross = store.listRecentRunsAcrossProjects(listOf("proj1", "proj2"), limit = 10)
        assertEquals(4, cross.size)
        assertEquals("big-1", cross.first().runId)

        // Clear removes runs and log files
        store.clearProjectLogs("proj1")
        assertTrue(store.listRuns("proj1").isEmpty())
        assertTrue(store.readRunLog("proj1", "run-4").isEmpty())
    }
}
