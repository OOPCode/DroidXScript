package uz.droidxscript.scripts

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScriptRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loadScript_createsDefaultMainJsWhenMissing() = runTest {
        val baseDir = tempFolder.newFolder("app_files")
        val repo = ScriptRepository(baseDir)

        val loaded = repo.loadScript()

        assertEquals(ScriptRepository.DEFAULT_SCRIPT, loaded)
        val savedFile = File(baseDir, "${ScriptRepository.SCRIPTS_DIR_NAME}/${ScriptRepository.MAIN_SCRIPT_FILE_NAME}")
        assertTrue(savedFile.exists())
    }

    @Test
    fun saveScript_persistsAcrossRepositoryInstances() = runTest {
        val baseDir = tempFolder.newFolder("app_files")
        val firstRepo = ScriptRepository(baseDir)
        firstRepo.loadScript()

        val customCode = "let counter = 10;\ncounter + 5;"
        firstRepo.saveScript(customCode)

        val secondRepo = ScriptRepository(baseDir)
        assertEquals(customCode, secondRepo.loadScript())
    }

    @Test
    fun phase1ExistingMainJs_isAdoptedWithoutOverwritingContent() = runTest {
        val baseDir = tempFolder.newFolder("app_files")
        val scriptsDir = File(baseDir, ScriptRepository.SCRIPTS_DIR_NAME).apply { mkdirs() }
        val existingCode = "let phase1 = true; phase1;"
        File(scriptsDir, ScriptRepository.MAIN_SCRIPT_FILE_NAME).writeText(existingCode, Charsets.UTF_8)

        val repo = ScriptRepository(baseDir)
        val scripts = repo.listScripts()
        assertEquals(1, scripts.size)
        assertEquals(ScriptRepository.MAIN_SCRIPT_ID, scripts.first().id)
        assertTrue(scripts.first().isDefault)
        assertEquals(existingCode, repo.loadScript(ScriptRepository.MAIN_SCRIPT_ID))
    }

    @Test
    fun multiScriptCrud_validatesNamesProtectsMainAndPreventsDeletedAutosave() = runTest {
        val baseDir = tempFolder.newFolder("app_files")
        val repo = ScriptRepository(baseDir)

        val helper = repo.createScript("helper")
        assertEquals("helper.js", helper.name)
        assertFalse(helper.isDefault)
        assertTrue(repo.listScripts().map { it.id }.containsAll(listOf(ScriptRepository.MAIN_SCRIPT_ID, helper.id)))

        assertTrue(repo.saveScript(helper.id, "let v = 7;\nv * 2;"))
        assertEquals("let v = 7;\nv * 2;", repo.loadScript(helper.id))

        val renamed = repo.renameScript(helper.id, "renamed_helper")
        assertEquals(helper.id, renamed.id)
        assertEquals("renamed_helper.js", renamed.name)
        assertEquals("let v = 7;\nv * 2;", repo.loadScript(helper.id))

        // Invalid & duplicate names rejected
        assertTrue(runCatching { repo.createScript("  ") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { repo.createScript("../evil") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { repo.createScript("MAIN.js") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { repo.createScript("renamed_helper.js") }.exceptionOrNull() is IllegalArgumentException)

        // Default main.js cannot be deleted
        assertTrue(
            runCatching {
                repo.deleteScript(ScriptRepository.MAIN_SCRIPT_ID)
            }.exceptionOrNull() is IllegalArgumentException
        )

        // Delete non-default script and ensure stale autosave returns false without recreating file
        repo.deleteScript(helper.id)
        val deletedFile = File(baseDir, "${ScriptRepository.SCRIPTS_DIR_NAME}/${helper.fileName}")
        assertFalse(deletedFile.exists())
        assertFalse(repo.saveScript(helper.id, "stale autosave"))
        assertFalse(deletedFile.exists())
        assertEquals(1, repo.listScripts().size)
    }

    @Test
    fun loadAllAndLoadByNameAndImportScript_handleSanitizationAndCollisions() = runTest {
        val baseDir = tempFolder.newFolder("app_files_import")
        val repo = ScriptRepository(baseDir)

        repo.createScript("util", "exports.v = 1;")
        val all = repo.loadAllScripts()
        assertEquals(2, all.size)
        assertEquals("exports.v = 1;", all["util.js"])

        val byName = repo.loadScriptByName("UTIL.JS")
        assertTrue(byName != null)
        assertEquals("util.js", byName!!.first.name)
        assertEquals("exports.v = 1;", byName.second)

        val imported1 = repo.importScript("util.js", "// imported 1")
        assertEquals("util_2.js", imported1.name)
        assertEquals("// imported 1", repo.loadScript(imported1.id))

        val imported2 = repo.importScript("/some/dir/../util", "// imported 2")
        assertEquals("util_3.js", imported2.name)

        val importedBlank = repo.importScript("...", "// blank")
        assertEquals("imported.js", importedBlank.name)

        val longName = "a".repeat(80) + ".js"
        val importedLong = repo.importScript(longName, "// long 1")
        assertTrue(importedLong.name.length <= ScriptRepository.MAX_SCRIPT_NAME_LENGTH)
        val importedLongDup = repo.importScript(importedLong.name, "// long 2")
        assertTrue(importedLongDup.name.length <= ScriptRepository.MAX_SCRIPT_NAME_LENGTH)
        assertTrue(importedLongDup.name != importedLong.name)
    }
}
