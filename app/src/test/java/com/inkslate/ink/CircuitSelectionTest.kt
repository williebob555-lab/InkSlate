package com.inkslate.ink

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.inkslate.core.CircuitComponent
import com.inkslate.core.CircuitComponentKind
import com.inkslate.core.CircuitDiagram
import com.inkslate.core.CircuitEndpoint
import com.inkslate.core.CircuitPoint
import com.inkslate.core.CircuitWire
import com.inkslate.core.InkPoint
import com.inkslate.core.InputMode
import com.inkslate.core.Stroke
import com.inkslate.core.Tool
import com.inkslate.editor.ClipboardHistory
import org.junit.After
import com.inkslate.core.CircuitTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Circuit parts behave like the rest of the page under the select tool, the clipboard and the toolbar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CircuitSelectionTest {
    private val resistor = CircuitComponent(CircuitComponentKind.RESISTOR, CircuitPoint(200f, 200f), reference = "R1")
    private val diagram = CircuitDiagram(
        components = mapOf("R" to resistor),
        wires = mapOf("w" to CircuitWire(CircuitEndpoint.Pin("R", 1), CircuitEndpoint.Free(CircuitPoint(320f, 200f))))
    )
    private val ink = Stroke(id = "ink", kind = Stroke.Kind.FREEHAND, color = 0xff000000.toInt(), baseWidth = 2f,
        points = listOf(InkPoint(100f, 400f, 2f), InkPoint(160f, 420f, 2f)), pageIndex = 0)

    @After fun reset() = ClipboardHistory.clear()

    private fun view(vararg strokes: Stroke) = DrawingView(RuntimeEnvironment.getApplication()).apply {
        layout(0, 0, 600, 800)
        setPages(listOf(600f to 800f), resetView = true)
        setStrokes(strokes.toList())
        model.setCircuit(0, diagram)
        penConfig.tool = Tool.SELECT
    }

    private fun DrawingView.part(id: String = "R") = model.circuits.getValue(0).diagram.components[id]

    @Test fun `a part is picked and dragged with the select tool and one undo puts it back`() {
        val view = view()
        drag(view, view.pageToScreen(0, 205f, 202f), view.pageToScreen(0, 245f, 262f))
        assertEquals(240f, view.part()!!.position.x, .01f)
        assertEquals(260f, view.part()!!.position.y, .01f)
        assertEquals(1, view.selectionCount())
        // The wire stays attached and stretches.
        assertEquals(CircuitEndpoint.Pin("R", 1), view.model.circuits.getValue(0).diagram.wires.getValue("w").start)
        view.undo()
        assertEquals(resistor.position, view.part()!!.position)
    }

    @Test fun `select all takes ink and circuit together, and they move as one step`() {
        val view = view(ink)
        view.selectAll()
        assertEquals(3, view.selectionCount())
        drag(view, view.pageToScreen(0, 200f, 200f), view.pageToScreen(0, 230f, 200f))
        assertEquals(230f, view.part()!!.position.x, .01f)
        assertEquals(130f, view.strokesSnapshot().single().points[0].x, .5f)
        view.clearSelection()
        view.undo()
        assertEquals(resistor.position, view.part()!!.position)
        assertEquals(100f, view.strokesSnapshot().single().points[0].x, .5f)
    }

    @Test fun `copy, paste, duplicate and delete carry circuit parts`() {
        val view = view()
        view.selectAll()
        assertEquals(2, view.copySelection())
        assertNotNull(ClipboardHistory.latest?.circuit)
        view.paste()
        val pasted = view.model.circuits.getValue(0).diagram
        assertEquals(2, pasted.components.size)
        assertEquals(setOf("R1", "R2"), pasted.components.values.map { it.reference }.toSet())
        assertEquals(2, view.selectionCount())
        view.deleteSelection()
        assertEquals(diagram, view.model.circuits.getValue(0).diagram)
        view.selectAll()
        view.duplicateSelection()
        assertEquals(2, view.model.circuits.getValue(0).diagram.components.size)
        view.undo()
        assertEquals(diagram, view.model.circuits.getValue(0).diagram)
    }

    @Test fun `a circuit dropped on the toolbar is deleted and undo restores it in place`() {
        val view = view()
        val drop = ToolbarDrop().apply { boundsInWindow = android.graphics.RectF(0f, 760f, 600f, 800f) }
        view.toolbarDrop = drop
        drag(view, view.pageToScreen(0, 205f, 202f), PointF(300f, 780f))
        assertTrue(view.model.circuits.getValue(0).diagram.components.isEmpty())
        assertFalse(drop.armed)
        view.undo()
        assertEquals(diagram, view.model.circuits.getValue(0).diagram)
    }

    @Test fun `in circuit mode a part carried onto the toolbar is deleted`() {
        val view = view()
        val drop = ToolbarDrop().apply { boundsInWindow = android.graphics.RectF(0f, 760f, 600f, 800f) }
        view.toolbarDrop = drop
        view.circuitTools = mapOf(InputMode.PEN to CircuitTool.Build)
        drag(view, view.pageToScreen(0, 200f, 200f), PointF(300f, 780f))
        assertEquals(null, view.part())
        assertFalse(drop.armed)
        view.undo()
        assertEquals(resistor, view.part())
    }

    @Test fun `a cancelled circuit selection drag never changes the committed graph or its revision`() {
        val view = view()
        val saved = view.model.circuits
        val at = SystemClock.uptimeMillis()
        val from = view.pageToScreen(0, 200f, 200f)
        val to = view.pageToScreen(0, 290f, 260f)
        touch(view, MotionEvent.ACTION_DOWN, from, at)
        touch(view, MotionEvent.ACTION_MOVE, to, at + 40)
        assertEquals(saved, view.model.circuits)
        touch(view, MotionEvent.ACTION_CANCEL, to, at + 80)
        assertEquals(saved, view.model.circuits)
        assertFalse(view.canUndo())
    }

    @Test fun `the eraser takes circuit parts whole and one undo brings them back`() {
        val view = view()
        view.penConfig.tool = Tool.ERASER
        drag(view, view.pageToScreen(0, 190f, 180f), view.pageToScreen(0, 210f, 220f))
        assertTrue(view.model.circuits.getValue(0).diagram.components.isEmpty())
        view.undo()
        assertEquals(diagram, view.model.circuits.getValue(0).diagram)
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
}
