package uz.droidxscript.storage

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WorkspaceFileStoreTest {

    @Test
    fun crudBase64PathContainmentAndQuotas_workCorrectly() = runTest {
        val tempRoot = Files.createTempDirectory("ws_store_test").toFile()
        try {
            val store = WorkspaceFileStore(
                baseDir = tempRoot,
                maxFileBytes = 64L,
                maxTotalBytes = 100L,
            )

            store.mkdir("notes")
            store.writeText("notes/hello.txt", "Hello")
            store.appendText("notes/hello.txt", " World")
            assertEquals("Hello World", store.readText("notes/hello.txt"))
            assertTrue(store.exists("notes/hello.txt"))

            val stat = store.stat("notes/hello.txt")
            assertTrue(stat.exists)
            assertTrue(stat.isFile)
            assertEquals(11L, stat.sizeBytes)

            store.copy("notes/hello.txt", "notes/copy.txt")
            store.move("notes/copy.txt", "notes/moved.txt")
            assertFalse(store.exists("notes/copy.txt"))
            assertEquals("Hello World", store.readText("notes/moved.txt"))

            val entries = store.list("notes")
            assertEquals(listOf("hello.txt", "moved.txt"), entries.map { it.name })

            // Base64 roundtrip
            store.writeBase64("bin.dat", "AQID")
            assertEquals("AQID", store.readBase64("bin.dat"))

            // Path traversal blocked
            val escapeErr = runCatching { store.readText("../scripts/main.js") }.exceptionOrNull()
            assertTrue(escapeErr is WorkspaceAccessDeniedException)

            // Per-file quota blocked
            val fileQuotaErr = runCatching { store.writeText("big.txt", "x".repeat(65)) }.exceptionOrNull()
            assertTrue(fileQuotaErr is WorkspaceQuotaExceededException)

            // Total workspace quota blocked (11 + 11 + 3 = 25 used; 64 + 64 would exceed 100)
            store.writeText("a.txt", "a".repeat(60))
            val totalQuotaErr = runCatching { store.writeText("b.txt", "b".repeat(30)) }.exceptionOrNull()
            assertTrue(totalQuotaErr is WorkspaceQuotaExceededException)

            assertTrue(store.remove("notes", recursive = true))
            assertFalse(store.exists("notes"))

            // User files ending with .tmp are listed and counted toward workspace quota
            store.writeText("cache.tmp", "hello-tmp")
            val rootNames = store.list("").map { it.name }
            assertTrue("Expected cache.tmp to appear in list(), got $rootNames", "cache.tmp" in rootNames)

            // Moving a directory into its own subdirectory is rejected
            store.mkdir("parent")
            val moveSelfErr = runCatching { store.move("parent", "parent/child") }.exceptionOrNull()
            assertTrue(moveSelfErr is WorkspaceInvalidArgumentException)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
