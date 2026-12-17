package com.inkslate.core

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditorWorkflowTest {
    @get:Rule val folder = TemporaryFolder()

    private val table = Stroke("grid", Stroke.Kind.TABLE, -1, 2f,
        listOf(InkPoint(0f, 0f, 2f), InkPoint(120f, 80f, 2f)),
        rows = 2, cols = 2, cells = listOf("A", "B", "C", "D"))
    private val document = InkDocument.create("hw.pdf", "pdf", 1, 0L, "")

    @Test fun resizingKeepsCellCoordinatesAndProtectsOccupiedEdges() {
        val expanded = TableCells.resize(table, 3, 3)!!
        assertEquals(listOf("A", "B", "", "C", "D", "", "", "", ""), expanded.cells)
        assertEquals(table, TableCells.resize(expanded, 2, 2))
        assertNull(TableCells.resize(table, 2, 1))
        assertNull(TableCells.resize(table, 1, 2))
        val edited = TableCells.set(expanded, 2, 1, "E")
        assertNull(TableCells.resize(edited, 2, 3))
        val lines = mutableListOf<List<Float>>()
        TableCells.lines(table) { x, y, u, v -> lines.add(listOf(x, y, u, v)) }
        assertEquals(listOf(listOf(0f, 40f, 120f, 40f), listOf(60f, 0f, 60f, 80f)), lines)
    }

    @Test fun closestVisibleHandleWinsOnSmallObjects() {
        val box = Box(0f, 0f, 12f, 10f)
        assertEquals(ResizeHandle.BOTTOM_RIGHT, ResizeHandle.nearest(box, 11f, 9f, 20f))
        assertEquals(ResizeHandle.RIGHT, ResizeHandle.nearest(box, 11f, 5f, 20f))
        assertEquals(ResizeHandle.BOTTOM_RIGHT, ResizeHandle.nearest(box, 11f, 6f, 20f, false))
        assertEquals(1, ResizeHandle.lineEnd(9f, 1f, 0f, 0f, 10f, 0f, 20f))
        assertNull(ResizeHandle.nearest(box, 50f, 50f, 5f))
    }

    @Test fun rulerPinchKeepsTheOriginalGripAndThePenCanUseTheEdge() {
        val ruler = Ruler(0f, 0f, 200f, 0f, 2)
        val contacts = Ruler(50f, 10f, 150f, 10f)
        assertEquals(ruler, ruler.adjusted(contacts, contacts))
        assertEquals(ruler.movedBy(5f, 10f), ruler.adjusted(contacts, contacts.movedBy(5f, 10f)))
        assertEquals(Ruler(10f, -50f, 10f, 150f, 2), ruler.adjusted(contacts, Ruler(0f, 0f, 0f, 100f)))
        assertEquals(Ruler.Grab.NONE, ruler.edgeGrab(100f, 10f, 15f, 3f, 30f, true))
        assertEquals(Ruler.Grab.NONE, ruler.edgeGrab(100f, -10f, 15f, 3f, 30f, false))
        assertEquals(Ruler.Grab.BAR, ruler.edgeGrab(100f, 10f, 15f, 3f, 30f, false))
        assertEquals(ruler, ruler.dragged(Ruler.Grab.END_A, 0f, 0f))
    }

    @Test fun recoveryRepairsEachInputButRespectsDeletionOnAnotherDevice() {
        val written = document.withPage(0, listOf(table), "a")
        val broken = written.copy(deleted = mapOf(table.id to 100L))
        assertEquals(1, InkRecovery.merge(broken, null)!!.totalStrokes)
        assertEquals(0, InkRecovery.merge(broken, written.withPage(0, emptyList(), "b"))!!.totalStrokes)
    }

    @Test fun conflictRecoveryRequiresExactNameReadableFileAndMatchingIdentity() {
        val target = File(folder.root, "hw.pdf.inkdoc")
        val valid = File(folder.root, "hw.pdf.sync-conflict-1.inkdoc")
        val foreign = File(folder.root, "hw.pdf.sync-conflict-2.inkdoc")
        val bad = File(folder.root, "hw.pdf.sync-conflict-3.inkdoc")
        val longer = File(folder.root, "hw.pdf.old.sync-conflict-4.inkdoc")
        val written = document.withPage(0, listOf(table), "a")
        InkRecovery.write(valid, written)
        InkRecovery.write(foreign, written.copy(docId = "other"))
        InkRecovery.write(longer, written)
        bad.writeText("{")
        val candidates = InkRecovery.conflicts(target)
        assertEquals(listOf(valid, foreign, bad), candidates)
        val (merged, accepted) = InkRecovery.fold(document, candidates) { InkDocument.parse(it.readText()) }
        assertEquals(listOf(valid), accepted)
        assertEquals(1, merged!!.totalStrokes)
        assertTrue(bad.isFile && foreign.isFile)
        InkRecovery.write(target, document)
        InkRecovery.write(target, merged)
        assertEquals(listOf(table), InkDocument.parse(target.readText())!!.strokesOn(0))
        assertFalse(folder.root.listFiles()!!.any { it.extension == "tmp" })
    }
}
