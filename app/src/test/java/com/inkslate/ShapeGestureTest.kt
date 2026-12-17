package com.inkslate

import android.graphics.Matrix
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.inkslate.core.Stamps
import com.inkslate.core.Tool
import com.inkslate.ink.DrawingView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShapeGestureTest {
    private fun view() = DrawingView(RuntimeEnvironment.getApplication()).apply {
        setPages(listOf(600f to 800f), resetView = true)
        layout(0, 0, 600, 800)
        setStrokes(emptyList())
        penConfig.tool = Tool.DRAW
    }

    private fun pen(view: DrawingView, action: Int, x: Float, y: Float, at: Long) {
        val position = floatArrayOf(x, y)
        (DrawingView::class.java.getDeclaredField("pageToView").apply { isAccessible = true }
            .get(view) as Matrix).mapPoints(position)
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_STYLUS
        }
        val coordinates = MotionEvent.PointerCoords().apply {
            this.x = position[0]
            this.y = position[1]
            pressure = .6f
            size = 1f
        }
        val event = MotionEvent.obtain(at, at, action, 1, arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
        try { assertTrue(view.onTouchEvent(event)) } finally { event.recycle() }
    }

    @Test fun selectingOneEdgeAndDraggingTheApexEditsOneWholeTriangle() {
        val v = view()
        var id = 0
        val triangle = Stamps.build(Stamps.Kind.TRIANGLE, com.inkslate.core.Box(100f, 100f, 300f, 300f),
            0, group = "triangle") { "edge" + id++ }
        v.setStrokes(triangle)
        v.penConfig.tool = Tool.SELECT
        val at = SystemClock.uptimeMillis()
        pen(v, MotionEvent.ACTION_DOWN, 200f, 300f, at)
        pen(v, MotionEvent.ACTION_UP, 200f, 300f, at + 20)
        assertEquals(3, v.selectionCount())
        pen(v, MotionEvent.ACTION_DOWN, 200f, 100f, at + 500)
        pen(v, MotionEvent.ACTION_MOVE, 160f, 110f, at + 540)
        pen(v, MotionEvent.ACTION_UP, 150f, 120f, at + 560)
        assertEquals(.25f, v.selectedStamp()!!.options.vertices.first(), .01f)
        assertEquals(3, v.strokesSnapshot().size)
        v.undo()
        assertEquals(triangle, v.strokesSnapshot())
    }

    @Test fun resizeTableFromOneSidePreservesItsContentsAndLineWeight() {
        val v = view()
        val table = com.inkslate.core.Stroke("grid", com.inkslate.core.Stroke.Kind.TABLE, -1, 2f,
            listOf(com.inkslate.core.InkPoint(100f, 100f, 2f), com.inkslate.core.InkPoint(300f, 300f, 2f)),
            rows = 2, cols = 2, cells = listOf("First", "", "", "Last"))
        v.setStrokes(listOf(table))
        v.penConfig.tool = Tool.SELECT
        v.selectAll()
        val at = SystemClock.uptimeMillis()
        pen(v, MotionEvent.ACTION_DOWN, 300f, 200f, at)
        pen(v, MotionEvent.ACTION_MOVE, 390f, 240f, at + 30)
        pen(v, MotionEvent.ACTION_UP, 390f, 240f, at + 55)
        val changed = v.strokesSnapshot().single()
        assertEquals(290f, changed.rectBox().width, .1f)
        assertEquals(200f, changed.rectBox().height, .1f)
        assertEquals(table.baseWidth, changed.baseWidth, 0f)
        assertEquals(table.cells, changed.cells)
        v.undo()
        assertEquals(table, v.strokesSnapshot().single())
    }

    @Test fun thinReverseDragUsesReleasePositionAndOneUndo() {
        val v = view()
        v.armStamp(Stamps.Kind.BOX)
        val at = SystemClock.uptimeMillis()
        pen(v, MotionEvent.ACTION_DOWN, 350f, 250f, at)
        pen(v, MotionEvent.ACTION_MOVE, 250f, 210f, at + 30)
        assertTrue(v.isEmpty())
        pen(v, MotionEvent.ACTION_UP, 100f, 247f, at + 60)
        val box = v.selectedStrokes().single().rectBox()
        assertEquals(250f, box.width, .1f)
        assertEquals(3f, box.height, .1f)
        v.undo()
        assertTrue(v.isEmpty())
        v.redo()
        assertEquals(box, v.strokesSnapshot().single().rectBox())
    }

    @Test fun cancelledOvalLeavesNoInkAndNextDragSnaps() {
        val v = view()
        v.armStamp(Stamps.Kind.OVAL)
        v.snapShapes = true
        val at = SystemClock.uptimeMillis()
        pen(v, MotionEvent.ACTION_DOWN, 100f, 100f, at)
        pen(v, MotionEvent.ACTION_MOVE, 300f, 150f, at + 30)
        pen(v, MotionEvent.ACTION_CANCEL, 300f, 150f, at + 40)
        assertFalse(v.canUndo())
        pen(v, MotionEvent.ACTION_DOWN, 200f, 200f, at + 500)
        pen(v, MotionEvent.ACTION_UP, 350f, 250f, at + 550)
        val box = v.strokesSnapshot().single().rectBox()
        assertEquals(150f, box.width, .1f)
        assertEquals(box.width, box.height, .1f)
    }
}
