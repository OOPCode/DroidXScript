package uz.droidxscript.projects

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ProjectEnvStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun envStore_crudAndValidation_andArchiveExcludesSecretsByDefault() = runTest {
        val baseDir = tempFolder.newFolder("env_root")
        val repo = ProjectRepository(baseDir)
        val envStore = ProjectEnvStore(repo)
        val archiveMgr = ProjectArchiveManager(repo)

        val proj = repo.createProject("SecretProject")
        envStore.set(proj.id, "API_KEY", "super-secret-123", isSecret = true)
        envStore.set(proj.id, "BASE_URL", "https://example.org", isSecret = false)

        assertEquals("super-secret-123", envStore.get(proj.id, "API_KEY")?.value)
        assertEquals(listOf("API_KEY", "BASE_URL"), envStore.listEntries(proj.id).map { it.key })
        assertEquals(mapOf("API_KEY" to "super-secret-123", "BASE_URL" to "https://example.org"), envStore.getAllMap(proj.id))

        assertTrue(runCatching { envStore.set(proj.id, "1BAD KEY", "val") }.isFailure)
        assertTrue(runCatching { envStore.set(proj.id, "", "val") }.isFailure)

        // Default archive export omits env.json completely
        val baos = ByteArrayOutputStream()
        archiveMgr.exportProjectToZip(proj.id, baos)
        val exportedNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                exportedNames.add(entry.name)
                zip.closeEntry()
            }
        }
        assertFalse(ProjectRepository.ENV_FILE in exportedNames)

        val imported = archiveMgr.importProjectFromZip(ByteArrayInputStream(baos.toByteArray()), "imp")
        assertTrue(envStore.listEntries(imported.id).isEmpty())

        assertTrue(envStore.remove(proj.id, "API_KEY"))
        assertNull(envStore.get(proj.id, "API_KEY"))
        envStore.clear(proj.id)
        assertTrue(envStore.listEntries(proj.id).isEmpty())
    }
}
