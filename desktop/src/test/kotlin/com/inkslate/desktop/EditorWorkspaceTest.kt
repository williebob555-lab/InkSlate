package com.inkslate.desktop

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import com.inkslate.core.InkPoint
import com.inkslate.core.OutlineEntry
import com.inkslate.core.Stroke
import com.inkslate.editor.*
import com.inkslate.library.FolderContents
import com.inkslate.library.SettingsWorkspace
import com.inkslate.library.settingsCategories
import org.junit.Assert.*
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class EditorWorkspaceTest {
    @Test fun tableEditsSeveralCellsInOneCommit() = runDesktopComposeUiTest(width = 720, height = 600) {
        val original = Stroke("grid", Stroke.Kind.TABLE, -1, 2f,
            listOf(InkPoint(0f, 0f, 2f), InkPoint(130f, 60f, 2f)), rows = 2, cols = 2)
        val edits = mutableListOf<Stroke>()
        setContent { InkSlateTheme { TableEditor(original, dismiss = {}, apply = { edits += it }) } }
        onAllNodes(hasSetTextAction())[0].performTextInput("First")
        onAllNodes(hasSetTextAction())[3].performTextInput("Last")
        onAllNodesWithText("+")[1].performClick()
        assertTrue(edits.isEmpty())
        onNodeWithText("Apply").performClick()
        assertEquals(listOf("First", "", "", "", "Last", ""), edits.single().cells)
    }

    @Test fun oneSheetGuardsPageChangesAndJumpsToAnOutlineEntry() =
        runDesktopComposeUiTest(width = 800, height = 700) {
            var section by mutableStateOf<NavigatorTab?>(NavigatorTab.PAGES)
            var jumped = -1
            setContent { InkSlateTheme {
                section?.let { tab ->
                    DocumentNavigator(tab, { section = it }) { active, pending ->
                        if (active == NavigatorTab.PAGES) {
                            SideEffect { pending(true) }
                            Text("Draft")
                        } else NavigationList(12, 0, listOf(OutlineEntry("Chapter", 4, 0)),
                            emptyList(), { jumped = it }, {}, active == NavigatorTab.CONTENTS)
                    }
                }
            } }
            onNodeWithText("Contents").performClick()
            onNodeWithText("Keep editing").performClick()
            onNodeWithText("Draft").assertIsDisplayed()
            onNodeWithText("Contents").performClick()
            onNodeWithText("Discard").performClick()
            onNodeWithText("Chapter").performClick()
            assertEquals(4, jumped)
            onNodeWithText("Bookmarks").performClick()
            onNodeWithText("No bookmarks yet").assertIsDisplayed()
        }

    @Test fun searchCanNavigateToAResultAndWaitsForSubmissionBeforeReportingNoMatches() =
        runDesktopComposeUiTest(width = 390, height = 640) {
            var query by mutableStateOf("")
            var hits by mutableStateOf(emptyList<Int>())
            var submitted by mutableStateOf(false)
            var jumped = -1
            setContent { InkSlateTheme {
                FindInDocument(query, { query = it }, { submitted = true; hits = listOf(4) },
                    hits, false, 0, 10, { jumped = it }, { it }, { "Matched text" }, submitted)
            } }
            onNode(hasSetTextAction()).performTextInput("text")
            onNodeWithText("No matches").assertDoesNotExist()
            onNodeWithText("Find").performClick()
            onNodeWithText("Matched text").performClick()
            assertEquals(4, jumped)
        }

    @Test fun folderSearchFiltersOnlyTheCurrentListingAndCanBeCleared() =
        runDesktopComposeUiTest(width = 450, height = 640) {
            setContent { InkSlateTheme {
                FolderContents(File("."), emptyList(), emptyList(),
                    listOf(File("Notes.pdf"), File("Homework.pdf")), false, { it }, {}, {}) { file, _ ->
                    Text(file.name)
                }
            } }
            onNode(hasSetTextAction()).performTextInput("home")
            onNodeWithText("Homework.pdf").assertIsDisplayed()
            onNodeWithText("Notes.pdf").assertDoesNotExist()
            onNodeWithContentDescription("Clear search").performClick()
            onNodeWithText("Notes.pdf").assertIsDisplayed()
        }

    @Test fun inkSlateSettingsUseTheSameChoicesAtBothWidths() {
        for (width in listOf(390, 900)) runDesktopComposeUiTest(width = width, height = 640) {
            val categories = settingsCategories(false)
            var category by mutableStateOf(categories.first())
            setContent { InkSlateTheme {
                SettingsWorkspace(categories, category, { category = it }) { Text("Editing " + category) }
            } }
            onNodeWithText("Saving").performClick()
            onNodeWithText("Editing Saving").assertIsDisplayed()
            onNodeWithText("Music & library").assertDoesNotExist()
        }
    }
}
