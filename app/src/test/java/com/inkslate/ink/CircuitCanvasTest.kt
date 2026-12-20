package com.inkslate.ink

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.inkslate.core.CircuitComponentKind
import com.inkslate.core.CircuitComponent
import com.inkslate.core.CircuitDiagram
import com.inkslate.core.CircuitEndpoint
import com.inkslate.core.CircuitPoint
import com.inkslate.core.InkDocument
import com.inkslate.core.InputMode
import com.inkslate.core.Tool
import com.inkslate.pdf.InkExporter
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.inkslate.core.CircuitSelection
import com.inkslate.core.CircuitTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CircuitCanvasTest {
    @Test
    fun placingAndWiringAComponentUsesTheDocumentModelAndUndo() {
        val view = DrawingView(RuntimeEnvironment.getApplication()).apply {
            setPages(listOf(600f to 800f), resetView = true)
            layout(0, 0, 600, 800)
        }
        var selection: CircuitSelection? = null
        view.onCircuitSelectionChanged = { selection = it }
        view.circuitTools = mapOf(InputMode.PEN to CircuitTool.Place(CircuitComponentKind.RESISTOR))
        val now = SystemClock.uptimeMillis()
        pen(view, MotionEvent.ACTION_DOWN, 200f, 220f, now)
        pen(view, MotionEvent.ACTION_UP, 200f, 220f, now + 20)
        val resistor = requireNotNull(selection)
        view.editCircuitComponent(resistor) { it.copy(reference = "R1", value = "4.7k") }
        val part = requireNotNull(view.circuitComponent(resistor))
        val pin = requireNotNull(part.pin(1))
        assertEquals("R1 4.7 kΩ", part.label)

        view.circuitTools = mapOf(InputMode.PEN to CircuitTool.Build)
        pen(view, MotionEvent.ACTION_DOWN, pin.x, pin.y, now + 200)
        pen(view, MotionEvent.ACTION_MOVE, 315f, pin.y, now + 225)
        pen(view, MotionEvent.ACTION_UP, 365f, pin.y, now + 260)
        val connected = view.model.circuits.getValue(0).diagram
        assertEquals(CircuitEndpoint.Pin(resistor.id, 1), connected.wires.values.single().start)
        assertTrue(view.strokesSnapshot().isEmpty())

        view.undo()
        assertTrue(view.model.circuits.getValue(0).diagram.wires.isEmpty())
        assertEquals(part, view.circuitComponent(resistor))
        view.redo()
        assertEquals(connected, view.model.circuits.getValue(0).diagram)

        val saved = InkDocument.create("class.pdf", "pdf", 1, 0, "").copy(circuits = view.model.circuits)
        val restored = requireNotNull(InkDocument.parse(saved.serialize()))
        assertEquals(connected, restored.circuits.getValue(0).diagram)

        val before = restored.visualStrokesOn(0)
        view.editCircuitComponent(resistor) { it.copy(value = "10k") }
        val after = saved.copy(circuits = view.model.circuits).visualStrokesOn(0)
        assertNotEquals(InkExporter.chunkSignature(before), InkExporter.chunkSignature(after))

        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
        PDDocument().use { pdf ->
            val page = PDPage().also(pdf::addPage)
            InkExporter.annotatePageGrouped(pdf, page, after, signature = 123)
            assertTrue(InkExporter.carriesCurrentInk(page, hasInk = true, signature = 123))
        }
    }

    @Test fun `the pen builds while the finger keeps its independent tool`() {
        val view = DrawingView(RuntimeEnvironment.getApplication()).apply {
            setPages(listOf(600f to 800f), resetView = true)
            layout(0, 0, 600, 800)
            circuitTools = mapOf(InputMode.PEN to CircuitTool.Place(CircuitComponentKind.RESISTOR))
            touchConfig.tool = Tool.DRAW
        }
        val at = SystemClock.uptimeMillis()
        pen(view, MotionEvent.ACTION_DOWN, 125f, 250f, at, finger = true)
        pen(view, MotionEvent.ACTION_MOVE, 160f, 280f, at + 20, finger = true)
        pen(view, MotionEvent.ACTION_UP, 175f, 300f, at + 40, finger = true)
        assertEquals(1, view.strokesSnapshot().size)
        assertTrue(view.model.circuits.isEmpty())
        pen(view, MotionEvent.ACTION_DOWN, 200f, 350f, at + 200)
        pen(view, MotionEvent.ACTION_UP, 200f, 350f, at + 220)
        assertEquals(1, view.model.circuits.getValue(0).diagram.components.size)
        assertEquals(1, view.strokesSnapshot().size)
        view.undo()
        assertEquals(1, view.strokesSnapshot().size)
        assertTrue(view.model.circuits.getValue(0).diagram.isEmpty)
    }

    @Test fun `finger panning does not consume or finish the pen's staged connection`() {
        val first = CircuitComponent(CircuitComponentKind.RESISTOR, CircuitPoint(200f, 250f))
        val diagram = CircuitDiagram(components = mapOf(
            "a" to first, "b" to first.copy(position = CircuitPoint(380f, 310f))
        ))
        val view = DrawingView(RuntimeEnvironment.getApplication()).apply {
            setPages(listOf(600f to 800f), resetView = true)
            layout(0, 0, 600, 800)
            model.setCircuit(0, diagram)
            circuitTools = mapOf(InputMode.PEN to CircuitTool.Build)
            touchConfig.tool = Tool.PAN
        }
        val time = SystemClock.uptimeMillis()
        var routing = false
        view.onCircuitRouteChanged = { active, _ -> routing = active }
        pen(view, MotionEvent.ACTION_DOWN, 224f, 250f, time)
        pen(view, MotionEvent.ACTION_UP, 224f, 250f, time + 20)
        assertTrue(routing)
        pen(view, MotionEvent.ACTION_DOWN, 285f, 340f, time + 200, finger = true)
        pen(view, MotionEvent.ACTION_MOVE, 300f, 365f, time + 220, finger = true)
        pen(view, MotionEvent.ACTION_UP, 310f, 380f, time + 240, finger = true)
        assertTrue(routing)
        assertEquals(diagram, view.model.circuits.getValue(0).diagram)
        pen(view, MotionEvent.ACTION_DOWN, 356f, 310f, time + 420)
        pen(view, MotionEvent.ACTION_UP, 356f, 310f, time + 440)
        val wire = view.model.circuits.getValue(0).diagram.wires.values.single()
        assertEquals(CircuitEndpoint.Pin("a", 1), wire.start)
        assertEquals(CircuitEndpoint.Pin("b", 0), wire.end)
        assertTrue(!routing)
    }

    private fun pen(view: DrawingView, action: Int, x: Float, y: Float, at: Long, finger: Boolean = false) {
        val position = view.pageToScreen(0, x, y)
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = if (finger) MotionEvent.TOOL_TYPE_FINGER else MotionEvent.TOOL_TYPE_STYLUS
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = position.x
            this.y = position.y
            pressure = .5f
        }
        val event = MotionEvent.obtain(at, at, action, 1, arrayOf(properties), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, if (finger) InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_STYLUS, 0)
        try {
            assertTrue(view.onTouchEvent(event))
        } finally {
            event.recycle()
        }
    }
}
