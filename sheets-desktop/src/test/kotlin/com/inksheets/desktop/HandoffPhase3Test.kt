package com.inksheets.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import com.inksheets.core.*
import com.inksheets.ui.*
import com.inkslate.core.Perform
import com.inkslate.library.SettingsWorkspace
import com.inkslate.library.settingsCategories
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Phase 3 of the 2026-12-25 handoff: the library, its menus, and editing beside it. */
@OptIn(ExperimentalTestApi::class)
class HandoffPhase3Test {
    @get:Rule val tmp = TemporaryFolder()
    @After fun reset() { Perform.jumpTo = null; Perform.app = null; Perform.isOn = null }

    private class Platform(val root: File, val prefs: HashMap<String, String?> = hashMapOf("sheets_library" to root.absolutePath)) : SheetsPlatform {
        val opened = mutableListOf<String>(); val shared = mutableListOf<String>()
        override val deviceId = "home-test"
        override val deviceName = "Test stand"
        override val startFolder = root
        override val localFolder = File(root.parentFile, root.name + "-local").apply { mkdirs() }
        override val cacheFolder = File(root.parentFile, root.name + "-cache").apply { mkdirs() }
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) { opened += file.name }
        override fun openSet(parts: List<Pair<File, String>>, focus: Int) { opened += parts[focus].first.name }
        override fun pageText(file: File, page: Int): String? = null
        override fun share(file: File) { shared += file.name }
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun onMain(block: () -> Unit) = block()
    }
    private fun setup(songs: Int = 30): Pair<SheetsState, Platform> {
        val p = Platform(tmp.newFolder())
        fun file(name: String) = name.also { File(p.root, it).writeText("fixture $it") }
        val s = SheetsState(p)
        s.change {
            for (i in 1..songs) { val n = "Piece %02d".format(i); addSong(n, listOf(Part(file = file("$n - Euphonium.pdf"), instrument = "euphonium"))) }
            addSong("Songbook", listOf(Part(file = file("Songbook - Euphonium.pdf"), instrument = "euphonium"), Part(file = file("Songbook - Tuba.pdf"), instrument = "tuba")))
            val f = addFolder("Wind Ensemble", null)
            addSetlist("Spring concert", f.id)
            addSetlist("Gig", null)
        }
        return s to p
    }
    private fun ComposeUiTest.home(s: SheetsState) { setContent { MaterialTheme { Surface { SheetsHome(s, {}) } } }; waitForIdle() }
    private fun ComposeUiTest.shot(name: String) = onAllNodes(isRoot()).fetchSemanticsNodes().indices.forEach { i ->
        ImageIO.write(onAllNodes(isRoot())[i].captureToImage().toAwtImage(), "png", File(File("build/handoff").apply { mkdirs() }, name + (if (i == 0) "" else "-$i") + ".png")) }
    private fun ComposeUiTest.y(m: SemanticsMatcher) = onAllNodes(m).onFirst().fetchSemanticsNode().positionInRoot.y
    private fun ComposeUiTest.menuOf(title: String) {
        onAllNodesWithText(title).onFirst().performMouseInput { rightClick() }; waitForIdle()
    }

    @Test fun `H1 search and instrument then resume then ensembles then standalone sets`() {
        for ((w, h) in listOf(360 to 640, 800 to 1280, 1280 to 800)) {
            val (s, _) = setup()
            val song = s.library!!.songs.first { it.title == "Piece 03" }
            s.current = song; s.noteOpened(song); s.currentPath = s.fileOf(song.parts[0].file)!!.absolutePath; s.pageShown = 1 to 3
            runDesktopComposeUiTest(width = w, height = h) {
                home(s); shot("home-$w")
                val search = y(hasSetTextAction()); val resume = y(hasText("Continue reading"))
                onNodeWithText("All instruments").assertIsDisplayed()
                onNodeWithText("Piece 03").let { onAllNodesWithText("Piece 03").onFirst().assertIsDisplayed() }
                onNodeWithText("Euphonium · page 2 of 3").assertIsDisplayed()
                assertTrue(search < resume)
                if (w < 760) {
                    assertTrue("sets after Resume", resume < y(hasText("Wind Ensemble")))
                    assertTrue("ensembles first", onNodeWithText("Wind Ensemble").fetchSemanticsNode().positionInRoot.x < onNodeWithText("Gig").fetchSemanticsNode().positionInRoot.x)
                    onNodeWithText("Gig").performClick()
                } else onNodeWithContentDescription("Open setlist Gig").performClick()
                runOnIdle { assertEquals(1, s.homeTab); assertEquals("Gig", s.library!!.setlist(s.setlistShown!!)!!.name) }
            }
        }
    }

    @Test fun `H1 an empty library offers Add music and a missing recent file says which and how to find it`() {
        val p = Platform(tmp.newFolder()); val empty = SheetsState(p).also { it.change { addSetlist("x", null) } }
        runDesktopComposeUiTest(width = 360, height = 640) {
            home(empty); shot("home-empty")
            onNodeWithText("Add music").assertIsDisplayed().performClick(); waitForIdle()
            assertTrue(onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty())
        }
        val (s, sp) = setup(2)
        val song = s.library!!.songs.first { it.title == "Piece 01" }
        s.current = song; s.noteOpened(song)
        runDesktopComposeUiTest(width = 360, height = 640) {
            home(s)
            File(sp.root, "Piece 01 - Euphonium.pdf").delete()
            s.change { addSetlist("another", null) }; waitForIdle()
            // The folder scan may take the lost part out by itself; then there is nothing to resume.
            if (s.library!!.song(song.id)?.parts?.isNotEmpty() == true) {
                onNodeWithText("Piece 01 - Euphonium.pdf is not on this device").assertIsDisplayed(); shot("home-missing")
                onNodeWithText("Find file").performClick(); waitForIdle()
                onNodeWithText("Cannot open Piece 01").assertIsDisplayed(); onNodeWithText("Find the file").assertIsDisplayed(); shot("home-missing-ways")
                assertTrue(sp.opened.isEmpty())
            } else fail("the scan took it out first")
        }
    }

    @Test fun `H2 two places of one book keep their own part and page when the set is opened again and the song is not relabelled`() {
        val (s, p) = setup(3)
        val book = s.library!!.songs.first { it.title == "Songbook" }
        val (euph, tuba) = book.parts
        s.change { val g = setlists.first { it.name == "Gig" }; addToSetlist(g.id, book.id); addToSetlist(g.id, titled("Piece 01")); addToSetlist(g.id, book.id) }
        fun gig(x: SheetsState) = x.library!!.setlists.first { it.name == "Gig" }
        s.setEntryPage(gig(s).id, gig(s).entries[0].id, 2, euph.id)
        s.setEntryPage(gig(s).id, gig(s).entries[2].id, 5, tuba.id)
        s.homeTab = 1; s.setlistShown = gig(s).id
        val before = gig(s).entries.map { it.id }
        runDesktopComposeUiTest(width = 800, height = 1280) {
            home(s); shot("set-two-places")
            onNodeWithText("Opens at page 2 · Euphonium").assertIsDisplayed(); onNodeWithText("Opens at page 5 · Tuba").assertIsDisplayed()
            // Closed, and opened again.
            onNodeWithContentDescription("Back").performClick(); waitForIdle(); onNodeWithText("Set order").assertDoesNotExist()
            onAllNodesWithText("Gig").onLast().performClick(); waitForIdle()
            onNodeWithText("Opens at page 2 · Euphonium").assertIsDisplayed(); onNodeWithText("Opens at page 5 · Tuba").assertIsDisplayed()
            // Sorted another way for now: the set is as it was until Save this order.
            onNodeWithText("Set order").performClick(); onNodeWithText("A to Z").performClick(); waitForIdle()
            onNodeWithText("Play once").assertIsDisplayed(); onNodeWithText("Check set").assertIsDisplayed()
            assertEquals(before, gig(s).entries.map { it.id })
            onNodeWithText("A to Z").performClick(); onNodeWithText("Save this order").performClick(); waitForIdle()
            assertNotEquals(before, gig(s).entries.map { it.id })
        }
        // And by the library as written, on opening the app again.
        val again = SheetsState(Platform(p.root, HashMap(p.prefs)))
        val places = gig(again).entries.filter { it.songId == book.id }.associate { it.page to it.part }
        assertEquals(mapOf(2 to euph.id, 5 to tuba.id), places)
        again.chooseOneOff("tuba")
        assertEquals(listOf("euphonium", "tuba"), again.library!!.song(book.id)!!.parts.map { it.instrument })
    }
    private fun Library.titled(title: String) = songs.first { it.title == title }.id

    @Test fun `H2 the instrument is chosen from Home and a part from its row`() {
        val (s, p) = setup(2)
        runDesktopComposeUiTest(width = 360, height = 640) {
            home(s)
            onNodeWithText("All instruments").performClick(); onNodeWithText("Select instrument...").assertIsDisplayed(); onAllNodesWithText("All instruments").onLast().performClick(); waitForIdle()
            onNodeWithText("2 parts", substring = true).performScrollTo().performClick(); waitForIdle(); shot("home-parts")
            onAllNodesWithText("Tuba").onLast().performClick(); waitForIdle()
            assertEquals(listOf("Songbook - Tuba.pdf"), p.opened)
        }
    }

    @Test fun `H3 menus open first then edit then share then apart from them delete`() {
        val (s, _) = setup(2)
        runDesktopComposeUiTest(width = 800, height = 1280) {
            home(s); menuOf("Piece 01"); shot("menu-song")
            val order = listOf("Open", "Look at it", "Details and parts", "Add to setlist...", "Recordings...", "Share...", "Delete from library").map { y(hasText(it) and hasClickAction()) }
            assertEquals(order.sorted(), order); assertEquals(order.size, order.toSet().size)
            onAllNodesWithText("Remove from library").assertCountEquals(0)
        }
        s.change { val g = setlists.first { it.name == "Gig" }; addToSetlist(g.id, titled("Piece 01")) }
        s.homeTab = 1; s.setlistShown = s.library!!.setlists.first { it.name == "Gig" }.id
        runDesktopComposeUiTest(width = 800, height = 1280) {
            home(s); menuOf("Piece 01"); shot("menu-entry")
            val order = listOf("Open", "Part and start page…", "Share...", "Remove from setlist", "Delete from library").map { y(hasText(it) and hasClickAction()) }
            assertEquals(order.sorted(), order)
        }
        s.setlistShown = null
        runDesktopComposeUiTest(width = 800, height = 1280) {
            home(s); onAllNodesWithContentDescription("Options").onLast().performClick(); waitForIdle(); shot("menu-set")
            val order = listOf("Open", "Rename", "Share with bandmates...", "Delete").map { y(hasText(it) and hasClickAction()) }
            assertEquals(order.sorted(), order)
        }
    }

    @Test fun `H4 a song is edited beside the library and another's unsaved changes are asked about`() {
        val (s, p) = setup()
        val id = s.library!!.songs.first { it.title == "Songbook" }.id
        fun now() = s.library!!.song(id)!!
        runDesktopComposeUiTest(width = 1280, height = 800) {
            home(s); s.openEditor(now(), SongSection.PARTS); waitForIdle(); shot("edit-wide")
            val panel = onNodeWithTag("home-panel").fetchSemanticsNode().boundsInRoot
            assertTrue("the library stays in sight", panel.left > 600f && onAllNodesWithText("Piece 01").fetchSemanticsNodes().isNotEmpty())
            assertEquals("no window over it", 0, onAllNodes(isDialog()).fetchSemanticsNodes().size)
            onNodeWithTag("part-assignments-body").assertIsDisplayed()
            // A page range that cannot be.
            val fields = onAllNodes(hasSetTextAction() and hasAnyAncestor(hasTestTag("part-assignments-body")))
            fields[0].performTextReplacement("5"); fields[1].performTextReplacement("2"); waitForIdle()
            onNodeWithText("Save").assertIsNotEnabled(); shot("edit-invalid")
            fields[1].performTextReplacement("8"); waitForIdle(); onNodeWithText("Save").assertIsEnabled()
            // Another song's details asked for with that unsaved: not lost, and not written to the other.
            s.openEditor(s.library!!.songs.first { it.title == "Piece 02" }); waitForIdle()
            onNodeWithText("Unsaved changes to Songbook").assertIsDisplayed(); shot("edit-unsaved")
            onNodeWithText("Keep editing").performClick(); waitForIdle()
            assertEquals(id, s.songEditor!!.songId)
            s.openEditor(s.library!!.songs.first { it.title == "Piece 02" }); waitForIdle()
            onNodeWithText("Save changes").performClick(); waitForIdle()
            assertEquals(5 to 8, now().parts[0].let { it.firstPage to it.lastPage })
            assertEquals("Piece 02", s.library!!.song(s.songEditor!!.songId)!!.title)
            onNode(hasSetTextAction() and hasText("Piece 02")).performTextReplacement("Lost name"); waitForIdle()
            onNodeWithText("Cancel").performClick(); waitForIdle()
            assertTrue(s.library!!.songs.none { it.title == "Lost name" }); onNodeWithTag("home-panel").assertDoesNotExist()
            // In and out of sets, and sharing, from the same panel.
            s.openEditor(now(), SongSection.SETLISTS); waitForIdle()
            onNodeWithContentDescription("Add to Gig").performScrollTo().performClick(); waitForIdle(); shot("edit-setlists")
            assertEquals(listOf(id), s.library!!.setlists.first { it.name == "Gig" }.entries.map { it.songId })
            onNodeWithContentDescription("Remove from setlist Gig, number 1").performScrollTo().performClick(); waitForIdle()
            assertTrue(s.library!!.setlists.first { it.name == "Gig" }.entries.isEmpty())
            onNodeWithText("Share").performClick(); waitForIdle(); shot("edit-share")
            onNodeWithContentDescription("Share Tuba").performScrollTo().performClick()
            assertEquals(listOf("Songbook - Tuba.pdf"), p.shared)
        }
    }

    @Test fun `H4 on a phone the panel covers the list and gives it back at the same place in the same search`() {
        val (s, _) = setup()
        runDesktopComposeUiTest(width = 360, height = 640) {
            home(s)
            onNode(hasSetTextAction()).performTextInput("Piece"); waitForIdle()
            onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Piece 01"))).performScrollToIndex(20); waitForIdle()
            val seen = (1..30).map { "Piece %02d".format(it) }.first { onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            val was = onNodeWithText(seen).fetchSemanticsNode().positionInRoot
            s.openEditor(s.library!!.songs.first { it.title == "Piece 22" }); waitForIdle(); shot("edit-phone")
            assertEquals(360f, onNodeWithTag("home-panel").fetchSemanticsNode().boundsInRoot.width, 1f)
            val problems = UiAudit.check(this, "phone-small", "handoff-song-editor", 360, 640)
            assertTrue("$problems", problems.isEmpty())
            onNode(hasSetTextAction() and hasText("Piece 22")).performTextReplacement("Renamed"); waitForIdle()
            onNodeWithContentDescription("Back to library").performClick(); waitForIdle()
            onNodeWithText("Discard").assertIsDisplayed().performClick(); waitForIdle()
            assertTrue(s.library!!.songs.none { it.title == "Renamed" })
            onNode(hasSetTextAction()).assertTextContains("Piece")
            assertEquals(was, onNodeWithText(seen).fetchSemanticsNode().positionInRoot)
        }
    }

    @Test fun `H4 settings are named categories beside their controls or one at a time with Back`() {
        val names = settingsCategories(true)
        for ((w, h) in listOf(360 to 640, 1280 to 800)) runDesktopComposeUiTest(width = w, height = h) {
            var at by androidx.compose.runtime.mutableStateOf(names.first())
            setContent { MaterialTheme { Surface { SettingsWorkspace(names, at, { at = it }) { androidx.compose.material3.Text("Controls of $at") } } } }
            names.forEach { onAllNodesWithText(it).onFirst().assertExists() }
            shot("settings-$w")
            onNodeWithText("Saving").performClick(); waitForIdle(); shot("settings-$w-saving")
            onNodeWithText("Controls of Saving").assertIsDisplayed()
            if (w < 720) { onNodeWithText("Appearance").assertDoesNotExist(); onNodeWithContentDescription("Back to settings").performClick(); waitForIdle() }
            onNodeWithText("Appearance").assertIsDisplayed()
        }
    }
}
