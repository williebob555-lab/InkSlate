package com.inkslate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sections carried whole to a new place: layout, membership and the ink's translation. */
class NoteGridMoveTest {
    private fun cell(r: Int, col: Int) = NoteGrid.Cell(r, col)

    // Topic A: header 100 wide, sections 200 and 300.  Topic B: header 100, section 150.
    private val grid = NoteGrid(rows = listOf(
        NoteGridRow(120f, listOf(100f, 200f, 300f)),
        NoteGridRow(180f, listOf(100f, 150f))
    ))

    @Test
    fun `reorder a section within its topic`() {
        val moved = grid.moveCells(listOf(cell(0, 2)), NoteGrid.Drop.InRow(0, 1))!!
        assertEquals(listOf(100f, 300f, 200f), moved.grid.rows[0].columns)
        assertEquals(cell(0, 1), moved.cells[cell(0, 2)])
        assertEquals(cell(0, 2), moved.cells[cell(0, 1)])
        // The 300-wide section starts at 100 instead of 300; the 200-wide one at 400 instead of 100.
        assertEquals(-200f to 0f, moved.shiftFor(cell(0, 2)))
        assertEquals(300f to 0f, moved.shiftFor(cell(0, 1)))
        assertEquals(0f to 0f, moved.shiftFor(cell(1, 1)))
    }

    @Test
    fun `move a section into another topic`() {
        val moved = grid.moveCells(listOf(cell(0, 1)), NoteGrid.Drop.InRow(1, 2))!!
        assertEquals(listOf(100f, 300f), moved.grid.rows[0].columns)
        assertEquals(listOf(100f, 150f, 200f), moved.grid.rows[1].columns)
        // Row B is made tall enough for the section that came from the taller... here A is shorter.
        assertEquals(180f, moved.grid.rows[1].height)
        assertEquals(cell(1, 2), moved.cells[cell(0, 1)])
        assertEquals(150f to 120f, moved.shiftFor(cell(0, 1)))
        assertEquals(-200f to 0f, moved.shiftFor(cell(0, 2)))
    }

    @Test
    fun `whole topic moves above another`() {
        val moved = grid.moveCells(listOf(cell(1, 0), cell(1, 1)), NoteGrid.Drop.NewRow(0))!!
        assertEquals(listOf(100f, 150f), moved.grid.rows[0].columns)
        assertEquals(180f, moved.grid.rows[0].height)
        assertEquals(listOf(100f, 200f, 300f), moved.grid.rows[1].columns)
        assertEquals(0f to -120f, moved.shiftFor(cell(1, 1)))
        assertEquals(0f to 180f, moved.shiftFor(cell(0, 2)))
    }

    @Test
    fun `a section pulled out becomes its own topic and the empty row closes`() {
        val out = grid.moveCells(listOf(cell(0, 2)), NoteGrid.Drop.NewRow(2))!!
        assertEquals(3, out.grid.rows.size)
        assertEquals(listOf(300f), out.grid.rows[2].columns)
        assertEquals(-300f to 300f, out.shiftFor(cell(0, 2)))
        val back = out.grid.moveCells(listOf(cell(2, 0)), NoteGrid.Drop.InRow(1, 0))!!
        assertEquals(2, back.grid.rows.size)
        assertEquals(listOf(300f, 100f, 150f), back.grid.rows[1].columns)
    }

    @Test
    fun `putting a section back where it was changes nothing`() {
        assertNull(grid.moveCells(listOf(cell(0, 1)), NoteGrid.Drop.InRow(0, 1)))
        assertNull(grid.moveCells(listOf(cell(0, 1)), NoteGrid.Drop.InRow(0, 2)))
    }

    @Test
    fun `drop position reads rows, edges and column middles`() {
        assertEquals(NoteGrid.Drop.NewRow(0), grid.dropAt(50f, -5f, 20f))
        assertEquals(NoteGrid.Drop.NewRow(0), grid.dropAt(50f, 10f, 20f))
        assertEquals(NoteGrid.Drop.InRow(0, 0), grid.dropAt(40f, 60f, 20f))
        assertEquals(NoteGrid.Drop.InRow(0, 1), grid.dropAt(60f, 60f, 20f))
        assertEquals(NoteGrid.Drop.InRow(0, 3), grid.dropAt(900f, 60f, 20f))
        assertEquals(NoteGrid.Drop.NewRow(1), grid.dropAt(50f, 110f, 20f))
        assertEquals(NoteGrid.Drop.InRow(1, 2), grid.dropAt(240f, 200f, 20f))
        assertEquals(NoteGrid.Drop.NewRow(2), grid.dropAt(50f, 500f, 20f))
    }
}
