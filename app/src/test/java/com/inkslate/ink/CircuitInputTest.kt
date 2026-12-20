package com.inkslate.ink

import com.inkslate.core.CircuitComponent
import com.inkslate.core.CircuitComponentKind
import com.inkslate.core.CircuitDiagram
import com.inkslate.core.CircuitEndpoint
import com.inkslate.core.CircuitPoint
import com.inkslate.core.CircuitRouting
import com.inkslate.core.CircuitWire
import com.inkslate.core.CircuitInput
import com.inkslate.core.CircuitSelection
import com.inkslate.core.CircuitTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitInputTest {
    private val controller = CircuitInput()
    private val horizontal = CircuitDiagram(wires = mapOf("main" to CircuitWire(free(0, 0), free(120, 0))))

    @Test
    fun `dropping a resistor on a straight wire inserts it between two independent nodes`() {
        val placement = CircuitTool.Place(CircuitComponentKind.RESISTOR)
        controller.down(0, horizontal, p(58, 1), 8f, placement, CircuitRouting.OCTILINEAR)
        val after = requireNotNull(controller.up(p(60, 1), horizontal))
        val id = after.components.keys.single()
        val part = after.components.getValue(id)
        assertEquals(p(60, 0), part.position)
        assertEquals(CircuitEndpoint.Pin(id, 0), after.wires.getValue("main").end)
        assertEquals(listOf(p(0, 0), p(36, 0)), after.route("main"))
        assertEquals(setOf("main"), after.netOf("main")?.wires)
        assertEquals(CircuitSelection(0, id, true), controller.selection)
    }

    @Test
    fun `dragging from a wire creates a branch while cancel leaves the original untouched`() {
        controller.down(0, horizontal, p(60, 0), 8f, CircuitTool.Wire, CircuitRouting.ORTHOGONAL)
        controller.move(p(60, 50))
        assertEquals(3, controller.preview?.wires?.size)
        controller.cancel()
        assertNull(controller.preview)
        assertNull(controller.up(p(60, 50), horizontal))

        controller.down(0, horizontal, p(60, 0), 8f, CircuitTool.Wire, CircuitRouting.ORTHOGONAL)
        val branch = requireNotNull(controller.up(p(60, 50), horizontal))
        assertEquals(3, branch.netOf("main")?.wires?.size)
        assertEquals(p(60, 0), branch.junctions.values.single())
    }

    @Test
    fun `select drag extends a wire and can slide a free segment`() {
        controller.down(0, horizontal, p(120, 0), 8f, CircuitTool.Select, CircuitRouting.OCTILINEAR)
        val extended = requireNotNull(controller.up(p(150, 0), horizontal))
        assertEquals(listOf(p(0, 0), p(150, 0)), extended.route("main"))

        controller.down(0, extended, p(60, 0), 8f, CircuitTool.Select, CircuitRouting.OCTILINEAR)
        val moved = requireNotNull(controller.up(p(60, 30), extended))
        assertEquals(listOf(p(0, 30), p(150, 30)), moved.route("main"))
    }

    @Test
    fun `on the grid parts and loose wire ends land on grid points and parts are numbered`() {
        controller.grid = 8f
        val placement = CircuitTool.Place(CircuitComponentKind.CAPACITOR)
        controller.down(0, CircuitDiagram(), p(203, 98), 8f, placement, CircuitRouting.OCTILINEAR)
        val placed = requireNotNull(controller.up(p(203, 98), CircuitDiagram()))
        val part = placed.components.values.single()
        assertEquals(p(200, 96), part.position)
        assertEquals("C1", part.reference)

        controller.down(0, placed, p(301, 301), 8f, CircuitTool.Wire, CircuitRouting.ORTHOGONAL)
        val wired = requireNotNull(controller.up(p(349, 333), placed))
        assertEquals(listOf(p(304, 304), p(352, 304), p(352, 336)), wired.route(wired.wires.keys.single()))
    }

    @Test
    fun `touching a part's body or label picks the part, and dragging the label moves only the label`() {
        val resistor = CircuitComponent(CircuitComponentKind.RESISTOR, p(100, 100), reference = "R1")
        val diagram = CircuitDiagram(
            components = mapOf("R" to resistor),
            wires = mapOf("w" to CircuitWire(CircuitEndpoint.Pin("R", 1), free(200, 100)))
        )
        controller.down(0, diagram, p(112, 104), 8f, CircuitTool.Select, CircuitRouting.OCTILINEAR)
        assertEquals(CircuitSelection(0, "R", true), controller.selection)
        controller.cancel()

        val origin = resistor.labelOrigin()
        val onLabel = CircuitPoint(origin.x + 4, origin.y + 6)
        controller.down(0, diagram, onLabel, 8f, CircuitTool.Select, CircuitRouting.OCTILINEAR)
        val moved = requireNotNull(controller.up(CircuitPoint(onLabel.x + 20, onLabel.y + 40), diagram))
        val after = moved.components.getValue("R")
        assertEquals(resistor.position, after.position)
        assertEquals(CircuitPoint(origin.x + 20, origin.y + 40), after.labelOrigin())

        controller.down(0, diagram, p(124, 100), 8f, CircuitTool.Select, CircuitRouting.OCTILINEAR)
        assertEquals(CircuitSelection(0, "w", false), controller.selection)
    }

    @Test
    fun `dragging a two-pin part draws it from start to end with leads stretched to both ends`() {
        val diode = CircuitTool.Place(CircuitComponentKind.DIODE)
        controller.down(0, CircuitDiagram(), p(0, 0), 8f, diode, CircuitRouting.OCTILINEAR)
        val across = requireNotNull(controller.up(p(100, 6), CircuitDiagram()))
        val part = across.components.values.single()
        assertEquals(p(50, 0), part.position)
        assertEquals(0, part.quarterTurns)
        assertEquals(listOf(p(0, 0), p(26, 0)), across.route(across.wires.keys.single { it.endsWith(":lead0") }))
        assertEquals(listOf(p(74, 0), p(100, 0)), across.route(across.wires.keys.single { it.endsWith(":lead1") }))

        // Upward: the part turns so its first pin still faces where the drag began.
        controller.down(0, CircuitDiagram(), p(0, 200), 8f, diode, CircuitRouting.OCTILINEAR)
        val up = requireNotNull(controller.up(p(5, 60), CircuitDiagram()))
        val upright = up.components.values.single()
        assertEquals(3, upright.quarterTurns)
        assertEquals(p(0, 130), upright.position)
        assertEquals(listOf(p(0, 200), p(0, 154)), up.route(up.wires.keys.single { it.endsWith(":lead0") }))

        // Ending on a wire joins it there.
        controller.down(0, horizontal, p(60, -100), 8f, diode, CircuitRouting.OCTILINEAR)
        val joined = requireNotNull(controller.up(p(61, 0), horizontal))
        val lead = joined.wires.values.single { it.start == CircuitEndpoint.Pin(joined.components.keys.single(), 1) }
        assertTrue(lead.end is CircuitEndpoint.Junction)
        assertTrue("main" in joined.netOf("main")!!.wires)

        // Too short to stretch: the part keeps its size, first pin on the start, no leads.
        controller.down(0, CircuitDiagram(), p(0, 0), 8f, diode, CircuitRouting.OCTILINEAR)
        val short = requireNotNull(controller.up(p(20, 0), CircuitDiagram()))
        assertEquals(p(0, 0), short.components.values.single().pin(0))
        assertEquals(0, short.wires.size)
    }

    @Test
    fun `new parts and wires take the pen's colour and width, and the labels switch`() {
        controller.color = 0xff2563eb.toInt()
        controller.width = 2.4f
        controller.labels = false
        controller.down(0, CircuitDiagram(), p(0, 0), 8f, CircuitTool.Place(CircuitComponentKind.LAMP), CircuitRouting.OCTILINEAR)
        val placed = requireNotNull(controller.up(p(0, 0), CircuitDiagram()))
        val lamp = placed.components.values.single()
        assertEquals(0xff2563eb.toInt(), lamp.color)
        assertEquals(2.4f, lamp.width)
        assertEquals("", lamp.label)
        controller.down(0, CircuitDiagram(), p(0, 100), 8f, CircuitTool.Wire, CircuitRouting.OCTILINEAR)
        val wired = requireNotNull(controller.up(p(80, 100), CircuitDiagram()))
        assertEquals(2.4f, wired.wires.values.single().width)
    }

    private fun p(x: Int, y: Int) = CircuitPoint(x.toFloat(), y.toFloat())
    private fun free(x: Int, y: Int) = CircuitEndpoint.Free(p(x, y))
}
