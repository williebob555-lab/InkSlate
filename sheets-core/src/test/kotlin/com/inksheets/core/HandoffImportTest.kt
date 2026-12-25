package com.inksheets.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** R3, R4 and R5 of the 2026-12-25 handoff, where the library decides them. */
class HandoffImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun library(name: String): Pair<File, Library> = tmp.newFolder(name).let { it to Library(LibraryLog(it, name)) }

    @Test fun `same title by different arrangers is not joined by the folder scan`() {
        val (root, lib) = library("scan")
        File(root, "Air - Flute.pdf").writeText("a"); File(root, "Air - Tuba.pdf").writeText("b")
        lib.addSong("Air", listOf(Part(file = "Air - Flute.pdf", instrument = "flute", placed = true))) { arrangers = listOf("Hall") }
        lib.addSong("Air", listOf(Part(file = "Air - Tuba.pdf", instrument = "tuba", placed = true))) { arrangers = listOf("Reed") }
        val scan = LibraryScan(root, lib, File(tmp.newFolder(), "seen.json"))
        scan.run(); scan.run()
        assertEquals(listOf(listOf("Hall"), listOf("Reed")), lib.songs.map { it.arrangers }.sortedBy { it.single() })
    }

    @Test fun `a download beside two arrangements makes its own song, once`() {
        val (root, lib) = library("bulk")
        lib.addSong("Air") { arrangers = listOf("Hall"); apart = true }
        lib.addSong("Air") { arrangers = listOf("Reed") }
        val folder = File(tmp.newFolder(), "Pack").apply { mkdirs() }
        File(folder, "Air - Tuba.pdf").writeText("tuba"); File(folder, "Air - Demo.mp3").writeText("sound")
        val source = BulkImport.FolderSource(folder)
        repeat(3) { BulkImport.apply(BulkImport.plan("Pack", source.list()), source, lib, root, makeSetlists = false) }
        assertEquals(3, lib.songs.size)
        val mine = lib.songs.single { it.arrangers.isEmpty() }
        assertEquals(1, mine.parts.size); assertEquals(1, mine.audio.size)
    }

    @Test fun `a marked copy survives the same download unless it is told otherwise`() {
        for (choice in BulkImport.Changed.entries) {
            val (root, lib) = library("changed-$choice")
            val folder = File(tmp.newFolder(), "Pack").apply { mkdirs() }
            File(folder, "Air - Tuba.pdf").writeText("printed")
            val source = BulkImport.FolderSource(folder)
            val plan = BulkImport.plan("Pack", source.list())
            BulkImport.apply(plan, source, lib, root, makeSetlists = false)
            val here = File(root, "Imported/Pack/Air - Tuba.pdf")
            assertEquals(emptyList<String>(), BulkImport.changed(plan, source, root))
            here.writeText("printed, with my marks")
            assertEquals(listOf("Imported/Pack/Air - Tuba.pdf"), BulkImport.changed(plan, source, root))
            assertEquals("looking changes nothing", "printed, with my marks", here.readText())
            repeat(2) { BulkImport.apply(plan, source, lib, root, makeSetlists = false, onChanged = choice) }
            val song = lib.songs.single()
            if (choice == BulkImport.Changed.REPLACE) assertEquals("printed", here.readText())
            else assertEquals("printed, with my marks", here.readText())
            assertEquals(if (choice == BulkImport.Changed.KEEP_BOTH) 2 else 1, song.parts.size)
            assertEquals("Imported/Pack/Air - Tuba.pdf", PartChoice.partFor(song, InstrumentProfile("t", "Tuba", listOf("tuba")))!!.file)
        }
    }

    @Test fun `every kind of gap is named and nothing is written`() {
        val (root, lib) = library("share")
        File(root, "ok.pdf").writeText("ok")
        val whole = lib.addSong("Whole", listOf(Part(file = "ok.pdf")))
        val noPart = lib.addSong("No part", listOf(Part(file = "gone.pdf", instrument = "tuba")))
        val noSound = lib.addSong("No sound", listOf(Part(file = "ok.pdf"))) { audio = listOf(AudioTrack(file = "gone.mp3")) }
        val empty = lib.addSong("Empty")
        val removed = lib.addSong("Removed", listOf(Part(file = "ok.pdf")))
        val set = lib.addSetlist("Concert")
        lib.addToSetlist(set.id, whole.id, part = "a part it no longer has")
        listOf(noPart, noSound, empty, removed).forEach { lib.addToSetlist(set.id, it.id) }
        lib.deleteSong(removed.id)
        val out = File(tmp.newFolder(), "Concert.zip")
        val message = runCatching { SetlistBundle.export(lib, root, set.id, out) }.exceptionOrNull()!!.message!!
        for (want in listOf("1. Whole: the part chosen", "2. No part: gone.pdf (part missing: Tuba)", "3. No sound: gone.mp3 (recording missing)", "4. Empty: no music", "5. Removed song"))
            assertTrue("$want in $message", message.contains(want))
        assertEquals(0, out.parentFile.list()!!.size)
    }
}
