package com.inkslate

import com.inkslate.core.InkCanvas
import com.inkslate.core.InkPoint
import com.inkslate.core.NoteGrid
import com.inkslate.core.NoteGridRow
import com.inkslate.core.Stroke
import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.inkslate.ink.DrawingView
import com.inkslate.core.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Sections moved whole with the select tool carry their ink, as one undo step. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoteGridSectionMoveTest {
    private fun cell(r: Int, c: Int) = NoteGrid.Cell(r, c)

    // Topic A: header + one section.  Topic B: header only.
    private fun view() = DrawingView(RuntimeEnvironment.getApplication()).apply {
        canvas = InkCanvas.startingAt(800f, 800f, background = "NOTE_GRID", ownPaper = true)
            .copy(noteGrid = NoteGrid(
                rows = listOf(NoteGridRow(220f, listOf(360f, 360f)), NoteGridRow(220f, listOf(360f))),
                manualSections = true
            ))
        setStrokes(listOf(
            mark("a-header", 20f, 20f),
            mark("a-section", 400f, 30f),
            mark("b-header", 20f, 250f)
        ))
    }

    private fun mark(id: String, x: Float, y: Float) = Stroke(
        id, Stroke.Kind.FREEHAND, 0xFF000000.toInt(), 2f,
        listOf(InkPoint(x, y, 2f), InkPoint(x + 100f, y + 20f, 2f))
    )

    private fun DrawingView.at(id: String) = strokesSnapshot().first { it.id == id }.points.first()

    /** Where a mark sits inside its section, and which section that is. */
    private fun DrawingView.placed(id: String): Pair<NoteGrid.Cell, Pair<Float, Float>> {
        val grid = canvas!!.noteGrid!!
        val p = at(id)
        val c = grid.cellAt(p.x, p.y)
        val o = grid.originOf(c)
        return c to (p.x - o.first to p.y - o.second)
    }

    @Test fun `a section pulled out becomes its own topic, ink and all, and undo puts it back`() {
        val view = view()
        val strokesBefore = view.strokesSnapshot()
        val gridBefore = view.canvas!!.noteGrid
        assertEquals(cell(0, 1) to (40f to 30f), view.placed("a-section"))

        assertTrue(view.moveNoteGridSections(listOf(cell(0, 1)), NoteGrid.Drop.NewRow(2)))

        val grid = view.canvas!!.noteGrid!!
        assertEquals(3, grid.rows.size)
        assertEquals(1, grid.rows[0].columns.size)
        assertEquals(cell(2, 0) to (40f to 30f), view.placed("a-section"))
        assertEquals(cell(0, 0) to (20f to 20f), view.placed("a-header"))
        assertEquals(cell(1, 0) to (20f to 30f), view.placed("b-header"))

        view.undo()
        assertEquals(strokesBefore.toSet(), view.strokesSnapshot().toSet())
        assertEquals(gridBefore!!.rows, view.canvas!!.noteGrid!!.rows)
        assertFalse(view.model.canUndo())
    }

    @Test fun `a whole topic moves above another`() {
        val view = view()
        assertTrue(view.moveNoteGridSections(listOf(cell(1, 0)), NoteGrid.Drop.NewRow(0)))
        assertEquals(cell(0, 0) to (20f to 30f), view.placed("b-header"))
        assertEquals(cell(1, 0) to (20f to 20f), view.placed("a-header"))
        assertEquals(cell(1, 1) to (40f to 30f), view.placed("a-section"))
    }

    @Test fun `a section joins another topic after its header`() {
        val view = view()
        assertTrue(view.moveNoteGridSections(listOf(cell(0, 1)), NoteGrid.Drop.InRow(1, 1)))
        assertEquals(cell(1, 1) to (40f to 30f), view.placed("a-section"))
        assertEquals(listOf(1, 2), view.canvas!!.noteGrid!!.rows.map { it.columns.size })
    }

    @Test fun `dropping a section where it already is records nothing`() {
        val view = view()
        assertFalse(view.moveNoteGridSections(listOf(cell(0, 1)), NoteGrid.Drop.InRow(0, 2)))
        assertFalse(view.model.canUndo())
    }

    // ---- by hand, through the select tool's grips --------------------------

    private fun laidOut() = view().apply {
        layout(0, 0, 800, 1000)
        setPages(listOf(800f to 800f), resetView = true)
        penConfig.tool = Tool.SELECT
    }

    private fun touch(view: DrawingView, action: Int, p: PointF, at: Long) {
        val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }
        val coordinates = MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = .6f; size = 1f }
        val event = MotionEvent.obtain(at, at, action, 1, arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    private fun drag(view: DrawingView, from: PointF, to: PointF) {
        val at = SystemClock.uptimeMillis()
        touch(view, MotionEvent.ACTION_DOWN, from, at)
        for (i in 1..8) touch(view, MotionEvent.ACTION_MOVE,
            PointF(from.x + (to.x - from.x) * i / 8, from.y + (to.y - from.y) * i / 8), at + i * 10)
        touch(view, MotionEvent.ACTION_UP, to, at + 100)
    }

    private fun tap(view: DrawingView, p: PointF) {
        val at = SystemClock.uptimeMillis()
        touch(view, MotionEvent.ACTION_DOWN, p, at)
        touch(view, MotionEvent.ACTION_UP, p, at + 40)
    }

    /** A section's grip sits just inside its top-left corner; a topic's just left of the row. */
    private fun boxGrip(view: DrawingView, x: Float, y: Float): PointF {
        val d = 20f * view.resources.displayMetrics.density
        return view.pageToScreen(0, x, y).let { PointF(it.x + d, it.y + d) }
    }

    private fun rowGrip(view: DrawingView, top: Float, height: Float): PointF {
        val d = 20f * view.resources.displayMetrics.density
        return view.pageToScreen(0, 0f, top + height / 2f).let { PointF(it.x - d, it.y) }
    }

    @Test fun `dragging a section's grip to the bottom edge of the last topic makes it a topic`() {
        val view = laidOut()
        drag(view, boxGrip(view, 360f, 0f), view.pageToScreen(0, 100f, 436f))
        assertEquals(3, view.canvas!!.noteGrid!!.rows.size)
        assertEquals(cell(2, 0) to (40f to 30f), view.placed("a-section"))
    }

    @Test fun `tapping a topic's grip chooses it and dragging inside carries the whole row`() {
        val view = view().apply {
            canvas = canvas!!.copy(noteGrid = canvas!!.noteGrid!!.copy(rows = listOf(
                NoteGridRow(220f, listOf(360f, 360f)), NoteGridRow(220f, listOf(360f, 360f)))))
            setStrokes(strokesSnapshot() + mark("b-section", 400f, 260f))
            layout(0, 0, 800, 1000)
            setPages(listOf(800f to 800f), resetView = true)
            penConfig.tool = Tool.SELECT
        }
        tap(view, rowGrip(view, 220f, 220f))
        drag(view, view.pageToScreen(0, 200f, 330f), view.pageToScreen(0, 200f, 4f))
        assertEquals(cell(0, 0) to (20f to 30f), view.placed("b-header"))
        assertEquals(cell(0, 1) to (40f to 40f), view.placed("b-section"))
        assertEquals(cell(1, 1) to (40f to 30f), view.placed("a-section"))
        view.undo()
        assertEquals(cell(0, 1) to (40f to 30f), view.placed("a-section"))
    }
}
