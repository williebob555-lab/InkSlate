package com.inkslate

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.inkslate.core.InkPoint
import com.inkslate.core.Stroke
import com.inkslate.core.Tool
import com.inkslate.ink.DrawingView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Moving, pasting and typing on a document of more than one page, with a pen on the glass. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AcrossPagesTest {
    @org.junit.After fun clearClipboard() = com.inkslate.ink.InkClipboard.clear()

    private val box = Stroke(
        "original", Stroke.Kind.RECT, 0xFF000000.toInt(), 2f,
        listOf(InkPoint(200f, 600f, 2f), InkPoint(400f, 700f, 2f))
    )
    private val words = Stroke(
        "words", Stroke.Kind.TEXT, 0xFF000000.toInt(), 1f, listOf(InkPoint(100f, 100f, 1f)),
        text = "Some words", textSize = 14f, boxWidth = 200f, boxHeight = 60f
    )

    /** Two pages, both in sight at once. */
    private fun view(tool: Tool, vararg strokes: Stroke) = DrawingView(RuntimeEnvironment.getApplication()).apply {
        layout(0, 0, 600, 1800)
        setPages(listOf(600f to 800f, 600f to 800f), resetView = true)
        setStrokes(strokes.toList())
        penConfig.tool = tool
    }

    private fun touch(view: DrawingView, action: Int, p: PointF, at: Long, type: Int = MotionEvent.TOOL_TYPE_STYLUS) {
        val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = type }
        val coordinates = MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = .6f; size = 1f }
        val source = if (type == MotionEvent.TOOL_TYPE_STYLUS) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN
        val event = MotionEvent.obtain(at, at, action, 1, arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0, source, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    private fun drag(view: DrawingView, from: PointF, to: PointF) {
        val at = SystemClock.uptimeMillis()
        touch(view, MotionEvent.ACTION_DOWN, from, at)
        for (i in 1..8) touch(view, MotionEvent.ACTION_MOVE,
            PointF(from.x + (to.x - from.x) * i / 8, from.y + (to.y - from.y) * i / 8), at + i * 10)
        touch(view, MotionEvent.ACTION_UP, to, at + 100)
    }

    @Test fun `dragged onto the next page it belongs to that page and undo brings it back`() {
        val view = view(Tool.SELECT, box)
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 650f), view.pageToScreen(1, 300f, 300f))
        val moved = view.strokesSnapshot().single()
        assertEquals(1, moved.pageIndex)
        assertEquals(200f, moved.points[0].x, 1f)
        assertEquals(250f, moved.points[0].y, 1f)
        assertEquals("still selected, to be nudged", listOf("original"), view.selectedStrokes().map { it.id })
        view.undo()
        assertEquals(box, view.strokesSnapshot().single())
        view.redo()
        assertEquals(1, view.strokesSnapshot().single().pageIndex)
    }

    @Test fun `drag to the clipboard cuts once and undoes to the pre-drag position`() {
        val view = view(Tool.SELECT, box)
        val tray = com.inkslate.editor.ClipboardTray {}.apply {
            open = true
            bounds = androidx.compose.ui.geometry.Rect(0f, 1800f, 600f, 1880f)
        }
        view.clipboardTray = tray
        view.selectAll()
        view.copySelection()
        drag(view, view.pageToScreen(0, 300f, 650f), PointF(300f, 1840f))
        assertTrue(view.strokesSnapshot().isEmpty())
        assertEquals(1, com.inkslate.editor.ClipboardHistory.entries.size)
        assertFalse(tray.receiving)
        view.undo()
        assertEquals(listOf(box), view.strokesSnapshot())
        view.redo()
        assertTrue(view.strokesSnapshot().isEmpty())
    }

    @Test fun `older clip lands at the release point on the second page with a fresh id`() {
        val view = view(Tool.SELECT)
        val history = com.inkslate.editor.ClipboardHistory
        history.put(listOf(box))
        history.put(listOf(words))
        val to = view.pageToScreen(1, 220f, 360f)
        view.paste(history.entries[1], androidx.compose.ui.geometry.Offset(to.x, to.y))
        val pasted = view.selectedStrokes().single()
        assertEquals(1, pasted.pageIndex)
        assertNotEquals(box.id, pasted.id)
        assertEquals(220f, pasted.boundsBox().centerX, 1f)
        assertEquals(360f, pasted.boundsBox().centerY, 1f)
        assertEquals(words, history.latest!!.strokes.single())
        view.undo()
        assertTrue(view.strokesSnapshot().isEmpty())
    }

    @Test fun `dragged past the end of the view it is still on a page and in sight`() {
        val view = view(Tool.SELECT, box)
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 650f), PointF(300f, 4000f))
        val moved = view.strokesSnapshot().single()
        assertEquals(1, moved.pageIndex)
        assertTrue(view.pageToScreen(1, moved.points[0].x, moved.points[0].y).y < view.height)
        assertTrue(moved.points[0].y < 800f)
    }

    @Test fun `moved within its page it stays on it`() {
        val view = view(Tool.SELECT, box)
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 650f), view.pageToScreen(0, 300f, 350f))
        val moved = view.strokesSnapshot().single()
        assertEquals(0, moved.pageIndex)
        assertEquals(300f, moved.points[0].y, 1f)
    }

    @Test fun `pasting puts it on the page being worked on`() {
        val view = view(Tool.SELECT, box)
        view.selectAll()
        assertEquals(1, view.cutSelection())
        assertTrue(view.strokesSnapshot().isEmpty())
        assertTrue(view.canPaste())
        // A touch on the second page makes it the one being worked on.
        val there = view.pageToScreen(1, 500f, 700f)
        val at = SystemClock.uptimeMillis()
        touch(view, MotionEvent.ACTION_DOWN, there, at)
        touch(view, MotionEvent.ACTION_UP, there, at + 10)
        assertEquals(1, view.paste())
        val pasted = view.strokesSnapshot().single()
        assertEquals(1, pasted.pageIndex)
        assertEquals(listOf(pasted.id), view.selectedStrokes().map { it.id })
    }

    @Test fun `repeated paste selects only the latest copy until a blank tap`() {
        val view = view(Tool.SELECT)
        val history = com.inkslate.editor.ClipboardHistory
        history.put(listOf(box, words))
        val clip = history.latest!!
        assertEquals(2, view.paste(clip))
        val first = view.selectedStrokes()
        assertEquals(2, first.size)
        assertEquals(2, view.paste(clip))
        val second = view.selectedStrokes()
        assertEquals(2, second.size)
        assertTrue(second.none { copy -> first.any { it.id == copy.id } })
        assertEquals(4, view.strokesSnapshot().size)
        val at = SystemClock.uptimeMillis()
        val outside = view.pageToScreen(0, 550f, 60f)
        touch(view, MotionEvent.ACTION_DOWN, outside, at)
        touch(view, MotionEvent.ACTION_UP, outside, at + 20)
        assertTrue(view.selectedStrokes().isEmpty())
        assertEquals(4, view.strokesSnapshot().size)
    }

    @Test fun `the text tool asks for words where it is tapped and a box where it is dragged`() {
        val view = view(Tool.TEXT, words)
        val asked = ArrayList<DrawingView.TextRequest>()
        view.onTextRequested = { asked += it }

        val at = SystemClock.uptimeMillis()
        val empty = view.pageToScreen(1, 250f, 400f)
        touch(view, MotionEvent.ACTION_DOWN, empty, at)
        assertTrue("nothing opens until the pen lifts", asked.isEmpty())
        touch(view, MotionEvent.ACTION_UP, empty, at + 20)
        asked.single().let {
            assertEquals(1, it.page); assertNull(it.existing); assertNull(it.width)
            assertEquals(250f, it.x, 1f); assertEquals(400f, it.y, 1f)
        }

        asked.clear()
        drag(view, view.pageToScreen(0, 100f, 300f), view.pageToScreen(0, 400f, 420f))
        asked.single().let {
            assertNull(it.existing)
            assertEquals(300f, it.width!!, 2f); assertEquals(120f, it.height!!, 2f)
        }

        asked.clear()
        val on = view.pageToScreen(0, 130f, 112f)
        touch(view, MotionEvent.ACTION_DOWN, on, at + 1000)
        touch(view, MotionEvent.ACTION_UP, on, at + 1020)
        assertEquals("words", asked.single().existing?.id)
    }

    @Test fun `the text tool drags text that is already there`() {
        val view = view(Tool.TEXT, words)
        var asked = 0
        view.onTextRequested = { asked++ }
        drag(view, view.pageToScreen(0, 130f, 112f), view.pageToScreen(1, 130f, 212f))
        val moved = view.strokesSnapshot().single()
        assertEquals(0, asked)
        assertEquals(1, moved.pageIndex)
        assertEquals(200f, moved.points[0].y, 1f)
        assertTrue(view.selectedStrokes().isEmpty())
    }

    @Test fun `finished text is one undo step and emptied text is gone`() {
        val view = view(Tool.TEXT)
        val typed = view.finishText(null, words.copy(id = ""))!!
        assertTrue(typed.id.isNotEmpty())
        assertEquals("Some words", view.strokesSnapshot().single().text)
        view.finishText(typed, typed.copy(text = "Other words"))
        assertEquals("Other words", view.strokesSnapshot().single().text)
        view.undo()
        assertEquals("Some words", view.strokesSnapshot().single().text)
        assertNull(view.finishText(view.strokesSnapshot().single(), typed.copy(text = "  ")))
        assertTrue(view.strokesSnapshot().isEmpty())
        assertNull("nothing typed leaves nothing behind", view.finishText(null, words.copy(id = "", text = "")))
        assertTrue(view.strokesSnapshot().isEmpty())
    }

    @Test fun `a corner of a text box gives its words more room rather than stretching them`() {
        val view = view(Tool.SELECT, words)
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 160f), view.pageToScreen(0, 400f, 260f))
        val sized = view.strokesSnapshot().single()
        assertEquals(14f, sized.textSize, 0f)
        assertEquals(300f, sized.boxWidth, 3f)
        assertEquals(160f, sized.boxHeight, 3f)
    }

    @Test fun `everything done to one selection is one undo step back to before it was selected`() {
        val view = view(Tool.SELECT, box)
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 650f), view.pageToScreen(0, 300f, 600f))
        drag(view, view.pageToScreen(0, 300f, 600f), view.pageToScreen(0, 380f, 600f))
        val last = view.strokesSnapshot().single()
        assertEquals(280f, last.points[0].x, 1f)
        view.clearSelection()
        view.undo()
        assertEquals(box, view.strokesSnapshot().single())
        assertFalse("nothing older to undo", view.canUndo())
        view.redo()
        assertEquals(last.points[0], view.strokesSnapshot().single().points[0])
    }

    @Test fun `a new selection starts a new undo step`() {
        val view = view(Tool.SELECT, box)
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 650f), view.pageToScreen(0, 300f, 600f))
        val first = view.strokesSnapshot().single()
        view.clearSelection()
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 600f), view.pageToScreen(0, 380f, 600f))
        view.undo()
        assertEquals(first.points[0], view.strokesSnapshot().single().points[0])
        view.undo()
        assertEquals(box, view.strokesSnapshot().single())
    }

    @Test fun `panning between drops keeps the selection one undo step on a note grid canvas`() {
        val view = DrawingView(RuntimeEnvironment.getApplication()).apply {
            canvas = com.inkslate.core.InkCanvas.startingAt(600f, 800f, background = "NOTE_GRID", ownPaper = true)
                .copy(noteGrid = com.inkslate.core.NoteGrid(rows = listOf(com.inkslate.core.NoteGridRow(400f, listOf(300f, 300f)))))
            layout(0, 0, 600, 800)
            setPages(listOf(600f to 800f), resetView = true)
            setStrokes(listOf(box.copy(points = listOf(InkPoint(40f, 60f, 2f), InkPoint(120f, 120f, 2f)))))
            penConfig.tool = Tool.SELECT
        }
        val start = view.strokesSnapshot().single()
        view.selectAll()
        drag(view, view.pageToScreen(0, 80f, 90f), view.pageToScreen(0, 80f, 150f))
        val first = view.strokesSnapshot().single()
        pan(view, -40f, -60f)
        drag(view, view.pageToScreen(0, first.boundsBox().centerX, first.boundsBox().centerY),
            view.pageToScreen(0, first.boundsBox().centerX + 60f, first.boundsBox().centerY))
        assertNotEquals(first.points[0], view.strokesSnapshot().single().points[0])
        view.clearSelection()
        view.undo()
        assertEquals(start.points[0], view.strokesSnapshot().single().points[0])
    }

    @Test fun `dropping a selection on the toolbar deletes it and one undo restores it`() {
        val view = view(Tool.SELECT, box)
        val drop = com.inkslate.ink.ToolbarDrop().apply { boundsInWindow = android.graphics.RectF(0f, 1700f, 600f, 1800f) }
        view.toolbarDrop = drop
        view.selectAll()
        drag(view, view.pageToScreen(0, 300f, 650f), view.pageToScreen(0, 300f, 600f))
        drag(view, view.pageToScreen(0, 300f, 600f), PointF(300f, 1750f))
        assertTrue(view.strokesSnapshot().isEmpty())
        assertFalse(drop.armed)
        view.undo()
        assertEquals(box, view.strokesSnapshot().single())
    }

    private fun twoFingers(view: DrawingView, action: Int, a: PointF, b: PointF, at: Long) {
        val properties = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = arrayOf(a, b).map { p -> MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = 1f; size = 1f } }.toTypedArray()
        val event = MotionEvent.obtain(at, at, action, 2, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    private fun pan(view: DrawingView, dx: Float, dy: Float) {
        val at = SystemClock.uptimeMillis()
        val a = PointF(200f, 300f); val b = PointF(400f, 300f)
        touch(view, MotionEvent.ACTION_DOWN, a, at, MotionEvent.TOOL_TYPE_FINGER)
        twoFingers(view, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), a, b, at + 5)
        for (i in 1..10) twoFingers(view, MotionEvent.ACTION_MOVE,
            PointF(a.x + dx * i / 10, a.y + dy * i / 10), PointF(b.x + dx * i / 10, b.y + dy * i / 10), at + 5 + i * 10)
        twoFingers(view, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            PointF(a.x + dx, a.y + dy), PointF(b.x + dx, b.y + dy), at + 120)
        touch(view, MotionEvent.ACTION_UP, PointF(a.x + dx, a.y + dy), at + 130, MotionEvent.TOOL_TYPE_FINGER)
    }
}
