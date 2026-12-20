package com.inksheets.desktop

import com.inksheets.core.Part
import com.inksheets.core.Song
import com.inksheets.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MissingSetlistEntryTest {
    @get:Rule val tmp = TemporaryFolder()
    private class Platform(override val startFolder: File) : SheetsPlatform {
        val prefs = mutableMapOf("sheets_library" to startFolder.absolutePath)
        var openedSets = 0
        override val deviceId = "missing-set-test"
        override val deviceName = "Test"
        override val localFolder = File(startFolder, ".local")
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) {}
        override fun pageText(file: File, page: Int): String? = null
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun onMain(block: () -> Unit) = block()
        override fun openSet(parts: List<Pair<File, String>>, focus: Int) { openedSets++ }
    }
    @Test fun `temporary order and part assignments stay in their entry`() {
        val folder=tmp.newFolder("set")
        listOf("A","B","Bass").forEach { File(folder,"$it.pdf").writeText("fixture") }
        val state=SheetsState(Platform(folder))
        var id=""
        val bass=Part(file="Bass.pdf",instrument="bass")
        state.change {
            val a=addSong("A",listOf(Part(file="A.pdf"),bass))
            val b=addSong("B",listOf(Part(file="B.pdf")))
            id=addSetlist("Set").id
            addToSetlist(id,a.id)
            addToSetlist(id,b.id)
        }
        val original=state.library!!.setlist(id)!!.entries.map { it.id }
        state.setEntryPage(id,original.first(),3,bass.id)
        state.playSetlist(id,1,once=original.reversed())
        assertEquals("B",state.current?.title)
        assertTrue(state.step(1))
        assertEquals("A",state.current?.title)
        assertFalse(state.step(1))
        assertTrue(state.step(-1))
        val saved=state.library!!.setlist(id)!!.entries
        assertEquals(original,saved.map { it.id })
        assertEquals(bass.id,saved.first().part)
        assertEquals(3,saved.first().page)
        assertNull(saved.last().part)
        state.stopPlaying()
    }

    @Test fun `repeats reverse exactly and invalid jumps release the route`() {
        val platform=Platform(tmp.newFolder("rehearsal"))
        val book=Rehearsal(platform,"a")
        val order=parseOrder("1, 2, 3, 2, 4",1..4)!!
        assertNull(parseOrder("1 2 2",1..4))
        assertNull(parseOrder("1 2 5",1..4))
        assertNull(parseOrder("1 2",2..4))
        book.start(order)
        var page=0
        val previous=com.inkslate.core.Perform.pageRoute
        try {
            com.inkslate.core.Perform.pageRoute={_,p,count,by ->book.turn(p,count,by)}
            for((direction,want) in listOf(1 to 1,1 to 2,1 to 1,1 to 3,1 to 3,-1 to 1,-1 to 2,-1 to 1,-1 to 0)) {
                assertTrue(com.inkslate.core.Perform.turn("a",page,4,direction){page=it})
                assertEquals(want,page)
            }
            assertNull(book.turn(3,4,1))
            assertTrue(book.sequence.isEmpty())
        } finally { com.inkslate.core.Perform.pageRoute=previous }
        book.update("G",Landmark("G",3,42))
        val reopened=Rehearsal(platform,"a")
        assertTrue(reopened.sequence.isEmpty())
        assertEquals(38,barFor("g − 4",reopened.marks))
        assertEquals(45,barFor("G+3",reopened.marks))
        assertNull(barFor("G-45",reopened.marks))
        assertNull(barFor("G-4",Rehearsal(platform,"b").marks))
    }

    @Test fun `missing selection never substitutes another available song or advances the set`() {
        val folder=tmp.newFolder("music")
        File(folder,"Available.pdf").writeText("fixture")
        val platform=Platform(folder)
        val state=SheetsState(platform)
        lateinit var available:Song
        var setId=""
        state.change {
            available=addSong("Available",listOf(Part(file="Available.pdf")))
            val missing=addSong("Missing",listOf(Part(file="Gone.pdf")))
            val set=addSetlist("Rehearsal");setId=set.id
            addToSetlist(set.id,available.id);addToSetlist(set.id,missing.id)
        }
        state.current=available
        state.playSetlist(setId,1)
        assertEquals(0,platform.openedSets)
        assertEquals(available.id,state.current?.id)
        assertTrue(state.edgeNotice.orEmpty().contains("Missing"))
        state.playSetlist(setId,0)
        assertEquals(1,platform.openedSets)
        assertFalse(state.step(1))
        assertEquals(setId to 0,state.playing)
        assertEquals(available.id,state.current?.id)
        assertEquals(1,platform.openedSets)
    }
}
