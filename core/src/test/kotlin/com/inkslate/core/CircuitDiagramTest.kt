package com.inkslate.core

import kotlinx.serialization.json.Json
import com.inkslate.core.peer.PeerSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitDiagramTest {
    @Test
    fun `each library pin terminates a visible lead and keeps its index on rotation`() {
        for (kind in CircuitComponentKind.entries) {
            val original = CircuitComponent(kind, p(0, 0))
            val rotated = original.copy(position = p(100, 100), quarterTurns = 1)
            assertEquals(kind.label, kind.pins.size, kind.pins.distinct().size)
            for ((index, pin) in kind.pins.withIndex()) {
                assertTrue(kind.label, kind.paths.any { path -> path.first() == pin || path.last() == pin })
                assertEquals(kind.label, CircuitPoint(100f - pin.y, 100f + pin.x), rotated.pin(index))
            }
        }
    }

    @Test
    fun `wire routes preserve exact endpoints and respect the angle lock`() {
        val wire = CircuitWire(free(0, 0), free(40, 20))
        val diagram = CircuitDiagram(wires = mapOf("wire" to wire))
        assertEquals(listOf(p(0, 0), p(20, 20), p(40, 20)), diagram.route("wire"))
        val orthogonal = diagram.copy(wires = mapOf("wire" to wire.copy(routing = CircuitRouting.ORTHOGONAL)))
        assertEquals(listOf(p(0, 0), p(40, 0), p(40, 20)), orthogonal.route("wire"))
        val shortened = diagram.copy(wires = mapOf("wire" to wire.copy(end = free(10, 0))))
        assertEquals(listOf(p(0, 0), p(10, 0)), shortened.route("wire"))
    }

    @Test
    fun `rotating and moving a component moves its attached wire while preserving its bends`() {
        val resistor = CircuitComponent(CircuitComponentKind.RESISTOR, p(50, 50))
        val wire = CircuitWire(CircuitEndpoint.Pin("R1", 1), free(120, 90), bends = listOf(p(100, 90)))
        val diagram = CircuitDiagram(components = mapOf("R1" to resistor), wires = mapOf("wire" to wire))
        assertEquals(p(74, 50), diagram.route("wire").first())
        val moved = diagram.copy(components = mapOf("R1" to resistor.copy(position = p(60, 50), quarterTurns = 1)))
        assertEquals(listOf(p(60, 74), p(76, 90), p(100, 90), p(120, 90)), moved.route("wire"))
        val removed = moved.withoutComponent("R1")
        assertEquals(free(60, 74), removed.wires.getValue("wire").start)
        assertEquals(moved.route("wire"), removed.route("wire"))
    }

    @Test
    fun `a branch connects only at an explicit junction even if other wires cross there`() {
        val diagram = CircuitDiagram(wires = mapOf(
            "main" to CircuitWire(free(0, 0), free(40, 0)),
            "crossing" to CircuitWire(free(20, -10), free(20, 10)),
            "touching" to CircuitWire(free(0, 0), free(0, -10))
        ))
        assertEquals(setOf("main"), diagram.netOf("main")?.wires)
        assertNull(diagram.splitWire("main", 0, 0f, "J1", "right"))
        val split = requireNotNull(diagram.splitWire("main", 0, 0.5f, "J1", "right"))
        val junction = CircuitEndpoint.Junction("J1")
        val branched = split.copy(wires = split.wires + ("branch" to CircuitWire(junction, free(20, 40))))
        assertEquals(listOf(p(0, 0), p(20, 0)), branched.route("main"))
        assertEquals(listOf(p(20, 0), p(40, 0)), branched.route("right"))
        assertEquals(CircuitNet(setOf("main", "right", "branch"), setOf(junction)), branched.netOf("main"))
    }

    @Test
    fun `component values and typed endpoints survive serialization without joining separate pins`() {
        val resistor = CircuitComponent(CircuitComponentKind.RESISTOR, p(40, 40), reference = "R1", value = "4.7 kΩ")
        val first = CircuitEndpoint.Pin("resistor", 0)
        val second = CircuitEndpoint.Pin("resistor", 1)
        val original = CircuitDiagram(
            components = mapOf("resistor" to resistor),
            wires = mapOf("left" to CircuitWire(free(0, 40), first), "right" to CircuitWire(second, free(80, 40)))
        )
        val restored = Json.decodeFromString<CircuitDiagram>(Json.encodeToString(original))
        assertEquals(original, restored)
        assertEquals("R1 4.7 kΩ", restored.components.getValue("resistor").label)
        assertEquals(CircuitNet(setOf("left"), setOf(first)), restored.netOf("left"))
        assertEquals("R1 4.7 kΩ", resistor.copy(value = "4.7k").label)
        assertEquals("R1 Rₓ", resistor.copy(value = "Rₓ").label)
        assertEquals("", resistor.copy(showLabel = false).label)
    }

    @Test
    fun `circuit-only edits affect page signatures and survive save and peer delivery`() {
        val empty = InkDocument.create("notes.pdf", "pdf", 1, 0L, "")
        val diagram = CircuitDiagram(components = mapOf("battery" to
            CircuitComponent(CircuitComponentKind.BATTERY, p(40, 40), value = "9 V")))
        val circuit = CircuitPage(diagram, 20, "tablet")
        val written = empty.copy(circuits = mapOf(0 to circuit))
        val loaded = requireNotNull(InkDocument.parse(written.serialize()))
        assertEquals(written.pageSignature(0), loaded.pageSignature(0))
        assertEquals("9 V", loaded.visualStrokesOn(0).last().text)
        val marks = PeerSync.answerFor(written, PeerSync.digestOf(empty))
        assertEquals(written.circuits, PeerSync.applied(empty, marks).circuits)

        val cleared = written.copy(circuits = mapOf(0 to CircuitPage(CircuitDiagram(), 30, "tablet")))
        assertEquals(cleared.circuits, loaded.mergeWith(cleared).circuits)
        assertEquals(cleared.circuits, cleared.mergeWith(loaded).circuits)
        assertEquals(empty.pageSignature(0), cleared.pageSignature(0))
    }

    @Test
    fun `a page turn rotates the chosen wire path and its component pins together`() {
        val part = CircuitComponent(CircuitComponentKind.CAPACITOR, p(50, 50))
        val wire = CircuitWire(CircuitEndpoint.Pin("part", 1), free(100, 100))
        val diagram = CircuitDiagram(components = mapOf("part" to part), wires = mapOf("wire" to wire))
        val turned = diagram.turnedWithPage(1, 200f, 250f)
        assertEquals(listOf(p(200, 74), p(174, 100), p(150, 100)), turned.route("wire"))
        assertEquals(p(200, 74), turned.components.getValue("part").pin(1))
    }

    @Test
    fun `flipping mirrors the pins before the turn and keeps their indices`() {
        val transistor = CircuitComponent(CircuitComponentKind.NPN, p(100, 100))
        val flipped = transistor.copy(mirrored = true)
        assertEquals(p(124, 100), flipped.pin(0))
        assertEquals(p(87, 76), flipped.pin(1))
        assertEquals(p(100, 124), flipped.copy(quarterTurns = 1).pin(0))
        assertEquals(flipped, Json.decodeFromString<CircuitComponent>(Json.encodeToString(flipped)))
    }

    @Test
    fun `a dot marks only a branch, never a wire that simply continues`() {
        val junction = CircuitEndpoint.Junction("J")
        val bend = CircuitDiagram(
            junctions = mapOf("J" to p(20, 0)),
            wires = mapOf("a" to CircuitWire(free(0, 0), junction), "b" to CircuitWire(junction, free(20, 20)))
        )
        assertTrue(bend.asInk(0).none { it.id.startsWith("circuit:junction:") })
        val tee = bend.copy(wires = bend.wires + ("c" to CircuitWire(junction, free(40, 0))))
        assertEquals(listOf("circuit:junction:J"), tee.asInk(0).map { it.id }.filter { it.startsWith("circuit:junction:") })

        val pin = CircuitEndpoint.Pin("R", 1)
        val resistor = CircuitDiagram(components = mapOf("R" to CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0))),
            wires = mapOf("x" to CircuitWire(pin, free(60, 0))))
        assertTrue(resistor.asInk(0).none { it.id.startsWith("circuit:junction:") })
        val branched = resistor.copy(wires = resistor.wires + ("y" to CircuitWire(pin, free(24, 30))))
        assertEquals(1, branched.asInk(0).count { it.id == "circuit:junction:R:1" })
    }

    @Test
    fun `grounds and same-named net labels are one node without a wire between them`() {
        fun part(kind: CircuitComponentKind, x: Int, value: String = "") = CircuitComponent(kind, p(x, 0), value = value)
        val diagram = CircuitDiagram(
            components = mapOf(
                "g1" to part(CircuitComponentKind.GROUND, 0), "g2" to part(CircuitComponentKind.GROUND, 100),
                "n1" to part(CircuitComponentKind.NET_LABEL, 200, "CLK"), "n2" to part(CircuitComponentKind.NET_LABEL, 300, "CLK"),
                "n3" to part(CircuitComponentKind.NET_LABEL, 400, "DATA")
            ),
            wires = mapOf(
                "a" to CircuitWire(CircuitEndpoint.Pin("g1", 0), free(0, -50)),
                "b" to CircuitWire(CircuitEndpoint.Pin("g2", 0), free(100, -50)),
                "c" to CircuitWire(CircuitEndpoint.Pin("n1", 0), free(150, 0)),
                "d" to CircuitWire(CircuitEndpoint.Pin("n2", 0), free(250, 0)),
                "e" to CircuitWire(CircuitEndpoint.Pin("n3", 0), free(350, 0))
            )
        )
        assertEquals(setOf("a", "b"), diagram.netOf("a")?.wires)
        assertEquals(setOf("c", "d"), diagram.netOf("c")?.wires)
        assertEquals(setOf("e"), diagram.netOf("e")?.wires)
    }

    @Test
    fun `new parts take the next free reference for their kind`() {
        val diagram = CircuitDiagram(components = mapOf(
            "a" to CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0), reference = "R1"),
            "b" to CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0), reference = "R3"),
            "c" to CircuitComponent(CircuitComponentKind.POTENTIOMETER, p(0, 0), reference = "RV1")
        ))
        assertEquals("R2", diagram.nextReference(CircuitComponentKind.RESISTOR))
        assertEquals("RV2", diagram.nextReference(CircuitComponentKind.POTENTIOMETER))
        assertEquals("C1", diagram.nextReference(CircuitComponentKind.CAPACITOR))
        assertEquals("", diagram.nextReference(CircuitComponentKind.GROUND))
    }

    @Test
    fun `a dragged label keeps its place relative to the part as the part moves`() {
        val part = CircuitComponent(CircuitComponentKind.LAMP, p(100, 100), reference = "LP1", labelOffset = p(30, 10))
        val label = CircuitDiagram(components = mapOf("L" to part)).asInk(0).single { it.kind == Stroke.Kind.TEXT }
        assertEquals(130f, label.points.single().x)
        assertEquals(110f, label.points.single().y)
        assertEquals(p(160, 110), part.copy(position = p(130, 100)).labelOrigin())
    }

    private fun p(x: Int, y: Int) = CircuitPoint(x.toFloat(), y.toFloat())
    private fun free(x: Int, y: Int) = CircuitEndpoint.Free(p(x, y))
}
