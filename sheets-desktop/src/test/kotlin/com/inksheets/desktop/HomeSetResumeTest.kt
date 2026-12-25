package com.inksheets.desktop

import com.inksheets.core.Part
import com.inksheets.core.Song
import com.inksheets.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HomeSetResumeTest {
    @get:Rule val tmp = TemporaryFolder()
    private class Platform(override val startFolder: File) : SheetsPlatform {
        val prefs = mutableMapOf("sheets_library" to startFolder.absolutePath)
        var opens = 0
        override val deviceId = "resume-test"
        override val deviceName = "Test"
        override val localFolder = File(startFolder, ".local")
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) {}
        override fun pageText(file: File, page: Int): String? = null
        override fun pageCount(file: File) = 10
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun onMain(block: () -> Unit) = block()
        override fun openSet(parts: List<Pair<File, String>>, focus: Int) { opens++ }
    }

    @Test fun `last set resumes stable entry and page after reorder and app restart`() {
        val folder = tmp.newFolder("music")
        File(folder, "Score.pdf").writeText("fixture")
        val p = Platform(folder)
        val s = SheetsState(p)
        var setId = ""
        s.change {
            val song = addSong("Score", listOf(Part(file = "Score.pdf")))
            val set = addSetlist("Rehearsal"); setId = set.id
            addToSetlist(set.id, song.id); addToSetlist(set.id, song.id)
        }
        s.playSetlist(setId, 1)
        val original = s.library!!.setlist(setId)!!.entries
        s.rememberSetlistPosition(original[1].id, 4, File(folder, "Score.pdf").absolutePath)
        s.change { editSetlist(setId) { entries = original.reversed() } }
        val reopened = SheetsState(p)
        val place = reopened.homeSetResume()!!
        assertEquals(0, place.index)
        assertEquals(4, place.page)
        reopened.resumeHomeSetlist()
        assertEquals(setId to 0, reopened.playing)
        assertEquals(4, reopened.homeSetResume()!!.page)
    }

    @Test fun `missing part never resumes a different entry and deleted entry clears continue`() {
        val folder = tmp.newFolder("missing")
        val file = File(folder, "Score.pdf").apply { writeText("fixture") }
        val p = Platform(folder); val s = SheetsState(p)
        var setId = ""
        s.change {
            val song = addSong("Score", listOf(Part(file = "Score.pdf")))
            val set = addSetlist("Rehearsal"); setId = set.id; addToSetlist(set.id, song.id)
        }
        s.playSetlist(setId, 0)
        val before = p.opens
        file.delete()
        s.resumeHomeSetlist()
        assertEquals(before, p.opens)
        assertTrue(s.edgeNotice.orEmpty(), s.edgeNotice.orEmpty().contains("File missing: Score.pdf"))
        s.change { editSetlist(setId) { entries = emptyList() } }
        assertNull(s.homeSetResume())
    }

    @Test fun `a page put in a setlist opens there, each place in a book its own`() {
        val folder = tmp.newFolder("book"); File(folder, "Arban.pdf").writeText("fixture"); File(folder, "March.pdf").writeText("fixture")
        val p = Platform(folder); val s = SheetsState(p); val path = File(folder, "Arban.pdf").absolutePath
        var setId = ""; var book = ""
        s.change {
            val b = addSong("Arban", listOf(Part(file = "Arban.pdf"))); book = b.id
            val m = addSong("March", listOf(Part(file = "March.pdf")))
            val set = addSetlist("Lesson"); setId = set.id
            addToSetlist(set.id, m.id)
        }
        fun song() = s.library!!.song(book)!!
        fun set() = s.library!!.setlist(setId)!!
        val part = song().parts.single().id
        s.addPageToSetlist(set(), song(), part, 4, "Slurs")
        s.addPageToSetlist(set(), song(), part, 9)
        assertEquals(listOf(null, 4, 9), set().entries.map { it.page })
        fun asked() = com.inkslate.core.Perform.takePage(path)
        s.playSetlist(setId, 1); assertEquals("opens on the bookmarked page", 3, asked())
        s.playSetlist(setId, 2); assertEquals("the second place in the same book", 8, asked())
        s.playSetlist(setId, 1); asked()
        assertTrue(s.step(1)); assertEquals("and stepping from one to the other", 8, asked())
        // The very same file saved and read again, as another device would.
        val again = SheetsState(Platform(folder))
        assertEquals(listOf(null, 4, 9), again.library!!.setlist(setId)!!.entries.map { it.page })
        assertEquals("Slurs", again.library!!.setlist(setId)!!.entries[1].label)
        s.setEntryPage(setId, set().entries[1].id, null)
        assertEquals(listOf(null, null, 9), set().entries.map { it.page })
        s.playSetlist(setId, 1); assertEquals("back to the start", 0, asked())
        s.setEntryPage(setId, set().entries[0].id, 2)
        s.playSetlist(setId, 0); assertEquals(1, com.inkslate.core.Perform.takePage(File(folder, "March.pdf").absolutePath))
    }
}
