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
    fun `build mode routes pin to pin with explicit corners and commits only the completed wire`() {
        val part = CircuitComponent(CircuitComponentKind.RESISTOR, p(24, 0))
        val diagram = CircuitDiagram(components = mapOf("left" to part, "right" to part.copy(position = p(224, 80))))
        fun tap(at: CircuitPoint): CircuitDiagram? {
            controller.down(0, diagram, at, 8f, CircuitTool.Build, CircuitRouting.ORTHOGONAL)
            return controller.up(at, diagram)
        }
        assertNull(tap(p(48, 0)))
        assertTrue(controller.routingWire)
        assertNull(tap(p(96, 0)))
        assertNull(tap(p(96, 80)))
        assertTrue(controller.canFinishWire)
        val after = requireNotNull(tap(p(200, 80)))
        val (id, wire) = after.wires.entries.single()
        assertEquals(CircuitEndpoint.Pin("left", 1), wire.start)
        assertEquals(CircuitEndpoint.Pin("right", 0), wire.end)
        assertEquals(listOf(p(48, 0), p(96, 0), p(96, 80), p(200, 80)), after.route(id))
        assertTrue(!controller.routingWire)
    }

    @Test
    fun `cancelling a draft off a wire leaves no junction or extra wire`() {
        controller.down(0, horizontal, p(60, 0), 8f, CircuitTool.Wire, CircuitRouting.ORTHOGONAL)
        assertNull(controller.up(p(60, 0), horizontal))
        controller.down(0, horizontal, p(60, 50), 8f, CircuitTool.Wire, CircuitRouting.ORTHOGONAL)
        assertNull(controller.up(p(60, 50), horizontal))
        assertTrue(controller.preview!!.junctions.isNotEmpty())
        controller.cancel()
        assertNull(controller.preview)
        assertTrue(horizontal.junctions.isEmpty())
    }

    @Test
    fun `moving a selected junction keeps every branch attached`() {
        val trunk = requireNotNull(horizontal.splitWire("main", 0, .5f, "j", "right"))
        val join = CircuitEndpoint.Junction("j")
        val diagram = trunk.copy(wires = trunk.wires + ("branch" to CircuitWire(join, free(60, 70))))
        controller.down(0, diagram, p(30, 0), 8f, CircuitTool.Build, CircuitRouting.ORTHOGONAL)
        assertNull(controller.up(p(30, 0), diagram))
        controller.down(0, diagram, p(60, 0), 8f, CircuitTool.Build, CircuitRouting.ORTHOGONAL)
        val moved = requireNotNull(controller.up(p(72, 22), diagram))
        assertEquals(p(72, 22), moved.position(join))
        assertEquals(setOf("main", "right", "branch"), requireNotNull(moved.netOf("main")).wires)
        assertEquals(p(72, 22), moved.route("branch").first())
    }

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
        controller.down(0, horizontal, p(120, 0), 8f, CircuitTool.Build, CircuitRouting.OCTILINEAR)
        val extended = requireNotNull(controller.up(p(150, 0), horizontal))
        assertEquals(listOf(p(0, 0), p(150, 0)), extended.route("main"))

        controller.down(0, extended, p(60, 0), 8f, CircuitTool.Build, CircuitRouting.OCTILINEAR)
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
        controller.down(0, diagram, p(112, 104), 8f, CircuitTool.Build, CircuitRouting.OCTILINEAR)
        assertEquals(CircuitSelection(0, "R", true), controller.selection)
        controller.cancel()

        val origin = resistor.labelOrigin()
        val onLabel = CircuitPoint(origin.x + 4, origin.y + 6)
        controller.down(0, diagram, onLabel, 8f, CircuitTool.Build, CircuitRouting.OCTILINEAR)
        val moved = requireNotNull(controller.up(CircuitPoint(onLabel.x + 20, onLabel.y + 40), diagram))
        val after = moved.components.getValue("R")
        assertEquals(resistor.position, after.position)
        assertEquals(CircuitPoint(origin.x + 20, origin.y + 40), after.labelOrigin())

        controller.down(0, diagram, p(160, 100), 8f, CircuitTool.Build, CircuitRouting.OCTILINEAR)
        assertEquals(CircuitSelection(0, "w", false), controller.selection)
    }

    @Test
    fun `placing a part positions a fixed symbol without adding wires from the gesture`() {
        val diode = CircuitTool.Place(CircuitComponentKind.DIODE)
        controller.down(0, CircuitDiagram(), p(0, 0), 8f, diode, CircuitRouting.OCTILINEAR)
        val across = requireNotNull(controller.up(p(100, 6), CircuitDiagram()))
        val part = across.components.values.single()
        assertEquals(p(100, 6), part.position)
        assertEquals(0, part.quarterTurns)
        assertEquals(p(76, 6), part.pin(0))
        assertTrue(across.wires.isEmpty())

        // Starting on a wire and placing the part elsewhere does not touch the wire.
        controller.down(0, horizontal, p(60, 0), 8f, diode, CircuitRouting.OCTILINEAR)
        val placed = requireNotNull(controller.up(p(60, 60), horizontal))
        assertEquals(horizontal.wires, placed.wires)
        assertEquals(p(60, 60), placed.components.values.single().position)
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
