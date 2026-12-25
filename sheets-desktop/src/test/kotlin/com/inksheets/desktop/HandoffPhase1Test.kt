package com.inksheets.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import com.inksheets.core.*
import com.inksheets.desktop.review.T4
import com.inksheets.ui.*
import com.inkslate.core.InkDocument
import com.inkslate.core.InkPoint
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction
import com.inkslate.core.Stroke
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Phase 1 of the 2026-12-25 handoff: R1 to R6, in temporary libraries of made-up music. */
@OptIn(ExperimentalTestApi::class)
class HandoffPhase1Test {
    @get:Rule val tmp = TemporaryFolder()

    @After fun reset() { Perform.jumpTo = null; Perform.app = null; Perform.pageRoute = null }

    private fun pdf(file: File, pages: Int = 1, shift: Float = 0f): File {
        file.parentFile.mkdirs()
        PDDocument().use { doc ->
            repeat(pages) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { c -> repeat(12) { i -> c.addRect(40f, 90f + i * 40 + shift, 400f, 5f) }; c.fill() }
            }
            doc.save(file)
        }
        return file
    }

    /** The real desktop platform for files and marks; everything on screen only noted down. */
    private inner class Stand(val root: File, name: String = "Stand", private val real: SheetsPlatform = DesktopSheetsPlatform {}) : SheetsPlatform by real {
        val prefs = hashMapOf<String, String?>("sheets_library" to root.absolutePath)
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        val sets = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        val shared = java.util.concurrent.CopyOnWriteArrayList<File>()
        override val deviceId = "test-" + java.util.UUID.randomUUID()
        override val deviceName = name
        override val startFolder = root
        override val localFolder = tmp.newFolder()
        private val cache = tmp.newFolder()
        /** Packing waits here until the screen that started it is drawn, as the app's own UI thread makes it. */
        val packing = java.util.concurrent.CountDownLatch(1)
        override val cacheFolder get() = cache.also { if (Thread.currentThread().name.startsWith("DefaultDispatcher")) packing.await(10, java.util.concurrent.TimeUnit.SECONDS) }
        override val downloadsFolder = root
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun onMain(block: () -> Unit) { if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeAndWait(block) }
        override fun openPart(song: Song, part: Part, file: File) { opened += file.name }
        override fun openSet(parts: List<Pair<File, String>>, focus: Int) { sets += parts.map { it.first.name }; opened += parts[focus].first.name }
        override fun focusSetTab(file: File): Boolean = (sets.lastOrNull()?.contains(file.name) == true).also { if (it) opened += file.name }
        override fun recognise(file: File, page: Int): String? = null
        override fun share(file: File) { shared += file }
        override fun holdNetwork(on: Boolean) {}
        override fun log(message: String) {}
        override fun meshRadio(): MeshRadio? = null
    }

    private fun ComposeUiTest.shot(name: String) {
        val out = File("build/handoff").apply { mkdirs() }
        onAllNodes(isRoot()).fetchSemanticsNodes().indices.forEach { i ->
            val image = org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot())[i].captureToImage().asSkiaBitmap())
            File(out, name + (if (i == 0) "" else "-$i") + ".png").writeBytes(image.encodeToData()!!.bytes)
        }
    }

    private fun ui(block: () -> Unit) = javax.swing.SwingUtilities.invokeAndWait(block)

    // ---- R1 -----------------------------------------------------------------------------

    @Test fun `R1 a different part keeps its own page and the same part follows`() {
        fun stand(name: String, wanted: String): Pair<SheetsState, Stand> {
            val root = tmp.newFolder()
            pdf(File(root, "March - Score.pdf"), 6); pdf(File(root, "March - Euphonium.pdf"), 4)
            val p = Stand(root, name)
            val s = SheetsState(p)
            s.change { addSong("March", listOf(Part(file = "March - Score.pdf", instrument = "score"), Part(file = "March - Euphonium.pdf", instrument = "euphonium"))) }
            s.pickPart(s.library!!.songs.single(), s.library!!.songs.single().parts.first { it.instrument == wanted })
            return s to p
        }
        fun view(s: SheetsState, page: Int) = ui {
            val song = s.library!!.songs.single()
            s.current = song
            s.currentPath = s.fileOf(s.partFor(song)!!.file)!!.absolutePath
            s.homeInFront = false
            s.pageShown = page to 6
            s.companion.pageTurned(page)
        }
        for ((leaderPart, expected) in listOf("score" to null, "euphonium" to 2)) {
            val (a, _) = stand("Leader", leaderPart)
            val (b, _) = stand("Follower", "euphonium")
            val jumps = java.util.concurrent.CopyOnWriteArrayList<Int>()
            Perform.jumpTo = { _, page -> jumps += page }
            a.companion.leadPort = T4.freePort()
            ui { assertTrue(a.companion.lead()) }
            val reached = java.util.concurrent.CountDownLatch(1)
            ui { b.companion.followLeader(CompanionLink.Leader("Leader", listOf("127.0.0.1"), a.companion.leadPort)) { reached.countDown() } }
            assertTrue(reached.await(12, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(CompanionLink.Follow.AUTO, b.companion.follow)
            view(b, 0); view(a, 0)
            Thread.sleep(400)
            jumps.clear()
            view(a, 2)
            T4.waitFor(if (expected == null) 1200 else 5000) { jumps.isNotEmpty() }
            assertEquals("leader on $leaderPart", listOfNotNull(expected), jumps.distinct())
            if (expected == null) {
                assertFalse("no offer to go to a page of another part", b.companion.offLeader)
                // A follow choice made by hand still stands.
                b.companion.follow = CompanionLink.Follow.SAME_PAGE
                view(a, 3)
                assertTrue(T4.waitFor(5000) { jumps.lastOrNull() == 3 })
            }
            ui { b.companion.stopFollowing(); a.companion.stopLeading() }
        }
    }

    // ---- R2 -----------------------------------------------------------------------------

    private fun abc(): Triple<SheetsState, Stand, String> {
        val root = tmp.newFolder()
        pdf(File(root, "A.pdf")); pdf(File(root, "C.pdf")); pdf(File(root, "B alternate.pdf"))
        val p = Stand(root)
        val s = SheetsState(p)
        var set = ""
        s.change {
            val gone = Part(file = "Parts/B - Euphonium.pdf", instrument = "euphonium")
            val songs = listOf(addSong("A", listOf(Part(file = "A.pdf", instrument = "euphonium"))), addSong("B", listOf(gone, Part(file = "B alternate.pdf", instrument = "tuba"))), addSong("C", listOf(Part(file = "C.pdf", instrument = "euphonium"))))
            set = addSetlist("Concert").id
            songs.forEach { addToSetlist(set, it.id) }
            // B is in this set for its euphonium part.
            editSetlist(set) { entries = library().entries.map { e -> if (e.songId == songs[1].id) e.copy(part = songs[1].parts.first().id) else e } }
        }
        s.homeInFront = false
        return Triple(s, p, set)
    }
    private fun Library.library() = setlists.single()

    @Test fun `R2 a missing song is named with its file, never replaced or passed`() {
        val (s, p, set) = abc()
        // Opened directly.
        s.playSetlist(set, 1)
        assertEquals("B", s.setProblem?.title)
        assertTrue(s.setProblem!!.reason.contains("Parts/B - Euphonium.pdf"))
        assertTrue("nothing opened instead", p.opened.isEmpty())
        s.setProblem = null
        // Reached from A: by the button and by a pedal.
        s.playSetlist(set, 0)
        assertEquals(listOf("A.pdf"), p.opened.toList())
        for (advance in listOf({ s.step(1) }, { Perform.run(PerformAction.NEXT_SONG) })) {
            s.setProblem = null
            advance()
            assertEquals("A", s.current?.title)
            assertEquals(set to 0, s.playing)
            assertEquals("B", s.setProblem?.title)
            assertTrue(s.edgeNotice!!.contains("Parts/B - Euphonium.pdf"))
            assertEquals("A stays up", listOf("A.pdf"), p.opened.toList())
        }
        // Again and again: still not C.
        repeat(3) { Perform.run(PerformAction.NEXT_SONG) }
        assertEquals(listOf("A.pdf"), p.opened.toList())
        s.skipProblem()
        assertEquals("C", s.current?.title)
        assertNull(s.setProblem)
        // And going back meets it from the other side, skipping to A.
        s.step(-1)
        assertEquals("B", s.setProblem?.title); assertEquals("C", s.current?.title)
        s.skipProblem()
        assertEquals("A", s.current?.title)
    }

    @Test fun `R2 a found file repairs the entry and opens it`() {
        val (s, _, set) = abc()
        s.playSetlist(set, 0); s.step(1)
        val song = s.library!!.songs.first { it.title == "B" }
        val found = pdf(File(tmp.newFolder(), "some download.pdf"))
        assertNull(s.restoreFile(song, song.parts.first(), found))
        assertTrue(File(s.root, "Parts/B - Euphonium.pdf").isFile)
        assertTrue("the file chosen is left where it was", found.isFile)
        s.retryProblem()
        assertEquals("B", s.current?.title)
        assertNull(s.setProblem)
    }

    @Test fun `R2 a part that left the song is not swapped for another`() {
        val (s, p, set) = abc()
        s.change { editSong(songs.first { it.title == "B" }.id) { parts = parts().drop(1) } }
        s.playSetlist(set, 1)
        assertTrue(s.setProblem!!.reason.contains("no longer in the song"))
        assertTrue(p.opened.isEmpty())
    }
    private fun Library.parts() = songs.first { it.title == "B" }.parts

    @Test fun `R2 check set names the file and repairs, and the dialog offers skip and repair`() {
        val (s, _, set) = abc()
        s.homeInFront = true
        s.homeTab = 1; s.setlistShown = set
        runDesktopComposeUiTest(width = 1000, height = 800) {
            setContent { MaterialTheme { Surface { SheetsHome(s, {}) } } }
            waitForIdle()
            onNodeWithText("Check set").performClick()
            waitForIdle()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Parts/B - Euphonium.pdf", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("3 entries · 1 need attention").assertExists()
            shot("r2-check")
            onNodeWithText("Repair").performClick()
            onNodeWithText("Find the file").assertExists()
            onNodeWithText("Tuba", substring = true).performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("3 entries · 0 need attention").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Done").performClick()
            // Undo that choice, and open B straight from the list.
            runOnIdle { s.setEntryPage(set, s.library!!.setlist(set)!!.entries[1].id, null, s.library!!.songs.first { it.title == "B" }.parts.first().id); s.playSetlist(set, 1) }
            waitForIdle()
            onNodeWithText("Cannot open B").assertIsDisplayed()
            shot("r2-problem")
            onNodeWithText("Stay here").assertIsDisplayed()
            onNodeWithText("Repair").assertIsDisplayed()
            onNodeWithText("Skip B").performClick()
            runOnIdle { assertEquals("C", s.current?.title) }
        }
    }

    // ---- R3, R4 ---------------------------------------------------------------------------

    private fun marked(p: SheetsPlatform, file: File) {
        val stroke = Stroke("test:1", Stroke.Kind.LINE, -1, 1f, listOf(InkPoint(1f, 1f, 1f), InkPoint(5f, 8f, 1f)))
        p.embedMarks(file, InkDocument.create(file.name, "pdf", 1, file.length(), "").copy(pages = mapOf("0" to listOf(stroke))))
    }

    @Test fun `R3 a file named only by title joins neither of two arrangements`() {
        val root = tmp.newFolder()
        val s = SheetsState(Stand(root))
        s.change {
            addSong("Greensleeves", listOf(Part(file = pdf(File(root, "one.pdf")).name, instrument = "flute"))) { arrangers = listOf("Hall"); apart = true }
            addSong("Greensleeves", listOf(Part(file = pdf(File(root, "two.pdf"), shift = 9f).name, instrument = "oboe"))) { arrangers = listOf("Reed") }
        }
        assertNull(existingFor(s, "Greensleeves"))
        val file = pdf(File(tmp.newFolder(), "Greensleeves - Tuba.pdf"), shift = 3f)
        s.takeIn(listOf(file), listOf(Fate.NewSong("Greensleeves")))
        s.scanFolder(); s.scanFolder()
        assertEquals(3, s.library!!.songs.size)
        assertEquals(listOf(1, 1, 1), s.library!!.songs.map { it.parts.size })
        // The same file handed over again is known for what it is.
        val again = s.library!!.songs.single { it.parts.single().instrument == "tuba" }
        assertTrue(s.holds(again, file))
    }

    @Test fun `R4 importing the original again asks first, and every answer keeps the marks open`() {
        for (answer in listOf("Cancel", "Keep mine", "Keep both", "Replace")) {
            val root = tmp.newFolder()
            val p = Stand(root)
            val s = SheetsState(p)
            val original = pdf(File(tmp.newFolder(), "Nocturne - Euphonium.pdf"))
            s.takeIn(listOf(original), listOf(Fate.NewSong("Nocturne")))
            val mine = s.library!!.songs.single().parts.single()
            val file = s.fileOf(mine.file)!!
            marked(p, file)
            val bytes = file.readBytes()
            runDesktopComposeUiTest(width = 1000, height = 800) {
                setContent { MaterialTheme { Surface { SheetsHome(s, {}) } } }
                runOnIdle { s.offer(listOf(original)) }
                waitForIdle()
                onNodeWithText("Keep mine").assertExists(); onNodeWithText("Keep both").assertExists(); onNodeWithText("Replace").assertExists()
                onNodeWithText("Add").assertIsNotEnabled()
                assertArrayEquals("nothing changed by asking", bytes, file.readBytes())
                when (answer) {
                    "Cancel" -> onNodeWithText("Cancel").performClick()
                    "Replace" -> {
                        onNodeWithText("Replace").performClick()
                        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("marks to carry over", substring = true).fetchSemanticsNodes().isNotEmpty() }
                        assertArrayEquals(bytes, file.readBytes())
                        onAllNodesWithText("Replace").onLast().performClick()
                        onNodeWithText("Add").performClick()
                    }
                    else -> { onNodeWithText(answer).performClick(); onNodeWithText("Add").performClick() }
                }
                waitUntil(timeoutMillis = 15_000) { s.incoming == null }
                waitForIdle()
            }
            s.scanFolder(); s.scanFolder()
            // Reopened from the files, as after a restart.
            val again = SheetsState(Stand(root).also { it.prefs.putAll(p.prefs) })
            val song = again.library!!.songs.single()
            val opens = again.fileOf(again.partFor(song)!!.file)!!
            assertEquals("$answer: marks", 1, p.embeddedMarks(opens)?.totalStrokes)
            assertEquals("$answer: the part that opens", mine.id, again.partFor(song)!!.id)
            assertEquals("$answer: copies", if (answer == "Keep both") 2 else 1, song.parts.size)
            if (answer != "Replace") assertArrayEquals("$answer: my file", bytes, opens.readBytes())
        }
    }

    // ---- R5 -----------------------------------------------------------------------------

    @Test fun `R5 an incomplete set is listed and never handed over`() {
        val (s, p, set) = abc()
        runDesktopComposeUiTest(width = 800, height = 700) {
            setContent { MaterialTheme { Surface { ShareSetlistDialog(s, set) {} } } }
            onNodeWithText("Packing the parts...").assertExists()
            p.packing.countDown()
            waitUntil(timeoutMillis = 20_000) { onAllNodesWithText("Nothing was shared.").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Parts/B - Euphonium.pdf", substring = true).assertExists()
        }
        assertTrue(p.shared.isEmpty())
        assertTrue(p.cacheFolder.walkTopDown().none { it.isFile })
    }

    // ---- R6 -----------------------------------------------------------------------------

    @Test fun `R6 removing one of two places in a book is undone exactly`() {
        val root = tmp.newFolder()
        pdf(File(root, "Book.pdf"), 9); pdf(File(root, "Other.pdf"))
        val s = SheetsState(Stand(root))
        var set = ""
        s.change {
            val book = addSong("Book", listOf(Part(file = "Book.pdf", instrument = "euphonium"), Part(file = pdf(File(root, "Book - Tuba.pdf"), 3, 5f).name, instrument = "tuba")))
            val other = addSong("Other", listOf(Part(file = "Other.pdf", instrument = "euphonium")))
            set = addSetlist("Concert").id
            addToSetlist(set, book.id, part = book.parts[0].id, page = 2)
            addToSetlist(set, other.id)
            addToSetlist(set, book.id, part = book.parts[0].id, page = 7, label = "Finale")
        }
        val before = s.library!!.setlist(set)!!.entries
        val files = s.library!!.songs.flatMap { it.parts }.map { it.file }
        s.homeTab = 1; s.setlistShown = set
        runDesktopComposeUiTest(width = 1000, height = 800) {
            setContent { MaterialTheme { Surface { SheetsHome(s, {}) } } }
            waitForIdle()
            shot("r6-set")
            onAllNodesWithContentDescription("Song options")[2].performClick()
            onNodeWithText("Remove from setlist").performClick()
            waitForIdle()
            assertEquals(before.dropLast(1), s.library!!.setlist(set)!!.entries)
            onNodeWithText("Undo").performClick()
            waitForIdle()
        }
        assertEquals(before, s.library!!.setlist(set)!!.entries)
        assertEquals(files, s.library!!.songs.flatMap { it.parts }.map { it.file })
        assertTrue(files.all { File(root, it).isFile })
    }
}
