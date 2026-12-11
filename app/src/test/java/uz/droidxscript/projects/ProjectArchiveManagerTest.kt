package uz.droidxscript.projects

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uz.droidxscript.reflection.ReflectionAccessMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectArchiveManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun exportAndImportZip_roundTripsMetadataPolicyAndFiles() = runTest {
        val baseDir = tempFolder.newFolder("archive_root")
        val repo = ProjectRepository(baseDir)
        val archiveMgr = ProjectArchiveManager(repo)

        val proj = repo.createProject("NetMonitor", initialMainCode = "const h = require('./sub/h.js'); h.val;")
        repo.createSourceFile(proj.id, "sub/h.js", "exports.val = 123;")
        repo.writeFileText(proj.id, ProjectFileArea.DATA, "targets.json", """["a","b"]""")
        repo.savePolicy(
            proj.id,
            ProjectPolicy(
                reflectionMode = ReflectionAccessMode.STRICT,
                enabledCapabilities = setOf(BridgeCapability.DEVICE, BridgeCapability.FS),
                strictAllowlist = CustomStrictAllowlist().addItem(StrictAllowlistCategory.CLASSES, "java.net.URI"),
            ),
        )

        val baos = ByteArrayOutputStream()
        archiveMgr.exportProjectToZip(proj.id, baos)
        val zipBytes = baos.toByteArray()

        val imported = archiveMgr.importProjectFromZip(ByteArrayInputStream(zipBytes), "fallback")
        assertEquals("NetMonitor 2", imported.name)
        assertEquals("main.js", imported.entryPoint)
        assertEquals("exports.val = 123;", repo.readFileText(imported.id, ProjectFileArea.SRC, "sub/h.js"))
        assertEquals("""["a","b"]""", repo.readFileText(imported.id, ProjectFileArea.DATA, "targets.json"))

        val importedPolicy = repo.loadPolicy(imported.id)
        assertEquals(ReflectionAccessMode.STRICT, importedPolicy.reflectionMode)
        assertFalse(importedPolicy.isNamespaceAllowed("http"))
        assertTrue("java.net.URI" in importedPolicy.strictAllowlist.allowedClasses)
    }

    @Test
    fun importZip_rejectsZipSlipAndOversizedEntry() = runTest {
        val baseDir = tempFolder.newFolder("archive_sec")
        val repo = ProjectRepository(baseDir)
        val archiveMgr = ProjectArchiveManager(repo)

        val slipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry("../evil.js"))
                zip.write("boom".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        assertTrue(runCatching { archiveMgr.importProjectFromZip(ByteArrayInputStream(slipBytes)) }.isFailure)

        val bigBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry("src/big.js"))
                zip.write(ByteArray(ProjectRepository.MAX_PROJECT_FILE_BYTES + 16) { 'x'.code.toByte() })
                zip.closeEntry()
            }
        }.toByteArray()
        assertTrue(runCatching { archiveMgr.importProjectFromZip(ByteArrayInputStream(bigBytes)) }.isFailure)
    }

    @Test
    fun exportAndImportZip_roundTripsSecretsOnlyWhenIncludeSecretsIsTrue() = runTest {
        val baseDir = tempFolder.newFolder("archive_secrets")
        val repo = ProjectRepository(baseDir)
        val envStore = ProjectEnvStore(repo)
        val archiveMgr = ProjectArchiveManager(repo, envStore)

        val proj = repo.createProject("SecretRoundTrip")
        envStore.set(proj.id, "API_KEY", "s3cr3t-value", isSecret = true)
        envStore.set(proj.id, "MODE", "prod", isSecret = false)

        val baos = ByteArrayOutputStream()
        archiveMgr.exportProjectToZip(proj.id, baos, includeSecrets = true)

        val imported = archiveMgr.importProjectFromZip(ByteArrayInputStream(baos.toByteArray()), "imp")
        assertEquals("s3cr3t-value", envStore.get(imported.id, "API_KEY")?.value)
        assertEquals("prod", envStore.get(imported.id, "MODE")?.value)
    }
}
