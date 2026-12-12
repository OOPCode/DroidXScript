package uz.droidxscript

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import uz.droidxscript.projects.ProjectFileArea
import uz.droidxscript.ui.MainViewModel

class WorkspaceSaveTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun withProject(checks: (MainViewModel, String) -> Unit) {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[MainViewModel::class.java] }
        val state = model.workspaceState
        rule.waitUntil(15000) { state.value.projects.isNotEmpty() && !state.value.isSwitching }
        val original = state.value
        val name = "SaveTest${System.nanoTime()}"
        rule.runOnIdle { model.createProject(name) }
        rule.waitUntil(15000) { state.value.activeProjectName == name && !state.value.isSwitching }
        val id = state.value.activeProjectId
        check(original.projects.none { it.id == id })
        try {
            checks(model, id)
        } finally {
            rule.runOnIdle {
                check(state.value.activeProjectId == id)
                model.deleteActiveProject()
            }
            rule.waitUntil(15000) { state.value.projects.none { it.id == id } && !state.value.isSwitching }
            rule.runOnIdle { model.selectProject(original.activeProjectId) }
            rule.waitUntil(15000) { state.value.activeProjectId == original.activeProjectId && !state.value.isSwitching }
            rule.runOnIdle { model.openProjectFile(original.activeFileArea, original.activeFilePath) }
        }
    }

    @Test fun deletingAnotherFilePreservesThePendingEdit() = withProject { model, id ->
        val area = ProjectFileArea.SRC
        val state = model.workspaceState
        val main = state.value.activeFilePath
        rule.runOnIdle { model.createProjectFile(area, "neighbor.js") }
        rule.waitUntil(10000) { state.value.activeFilePath == "neighbor.js" }
        rule.runOnIdle { model.openProjectFile(area, main) }
        rule.waitUntil(10000) { state.value.activeFilePath == main && !state.value.isSwitching }
        val edit = "console.log('unsaved edit 🚀');"
        rule.runOnIdle {
            model.onCodeChanged(edit)
            model.deleteProjectFile(area, "neighbor.js")
        }
        rule.waitUntil(10000) { state.value.srcFiles.none { it.relativePath == "neighbor.js" } }
        assertEquals(edit, model.editorText.value)
        rule.waitUntil(10000) { !state.value.isDirty }
        val repo = (rule.activity.application as MainApplication).projectRepository
        assertEquals(edit, runBlocking { repo.readFileText(id, area, main) })
    }
}
