package com.inkslate.core

import kotlinx.serialization.json.Json
import com.inkslate.core.peer.PeerSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitDiagramTest {
    @Test
    fun `branching keeps the original route and the one wire annotation`() {
        val part = CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0))
        val wire = CircuitWire(CircuitEndpoint.Pin("a", 1), CircuitEndpoint.Pin("b", 0),
            routing = CircuitRouting.ORTHOGONAL, value = "Vout")
        val before = CircuitDiagram(components = mapOf("a" to part, "b" to part.copy(position = p(200, 80))),
            wires = mapOf("main" to wire))
        val split = requireNotNull(before.splitWire("main", 0, .5f, "j", "tail"))
        assertEquals(before.route("main"), straightened(split.route("main") + split.route("tail")))
        val labeled = split.wires.entries.single { it.value.hasLabel }
        assertEquals(before.wireLabelOrigin("main"), split.wireLabelOrigin(labeled.key))
    }

    @Test
    fun `a wire going behind a resistor first leaves its pin away from the body`() {
        val part = CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0))
        val wire = CircuitWire(CircuitEndpoint.Pin("a", 1), free(-70, 0), routing = CircuitRouting.ORTHOGONAL)
        val diagram = CircuitDiagram(components = mapOf("a" to part), wires = mapOf("w" to wire))
        val path = diagram.route("w")
        assertEquals(p(24, 0), path.first())
        assertTrue(path[1].x > path.first().x)
        assertEquals(0f, path[1].y, .001f)
        assertEquals(p(-70, 0), path.last())
    }

    @Test
    fun `recent parts survive a restart and move to the front when used again`() {
        val cell = CircuitComponentKind.CELL
        val fuse = CircuitComponentKind.FUSE
        val restored = CircuitRecents.decode(CircuitRecents().used(cell).used(fuse).used(cell).encode())
        assertEquals(listOf(cell, fuse), restored.parts)
        assertEquals(listOf(cell), CircuitRecents.decode("CELL,FUTURE_PART").parts)
    }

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
        // The wire leaves the turned pin along its lead, and the bend it still passes through stays.
        assertEquals(listOf(p(60, 74), p(60, 90), p(120, 90)), moved.route("wire"))
        assertTrue(p(100, 90).let { b -> moved.route("wire").zipWithNext().any { (a, c) -> a.y == b.y && b.x in a.x..c.x } })
        val removed = moved.withoutComponent("R1")
        assertEquals(free(60, 74), removed.wires.getValue("wire").start)
        // Loose now, its end no longer has a lead to follow; it still starts where the pin was.
        assertEquals(p(60, 74), removed.route("wire").first())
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
        assertEquals(listOf(p(200, 74), p(200, 100), p(150, 100)), turned.route("wire"))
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

    @Test
    fun `wires and symbols draw as straight segments so corners stay sharp`() {
        val diagram = CircuitDiagram(
            components = mapOf("R" to CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 100))),
            wires = mapOf("w:1" to CircuitWire(free(0, 0), free(40, 20), routing = CircuitRouting.ORTHOGONAL))
        )
        val ink = diagram.asInk(0)
        assertTrue(ink.filter { it.kind != Stroke.Kind.TEXT }.all { it.kind == Stroke.Kind.LINE && it.points.size == 2 })
        val wire = ink.filter { it.id.startsWith("circuit:wire:") }
        assertEquals(listOf("circuit:wire:0:w:1", "circuit:wire:1:w:1"), wire.map { it.id })
        assertEquals(listOf(0f to 0f, 40f to 0f, 40f to 0f, 40f to 20f),
            wire.flatMap { it.points }.map { it.x to it.y })
    }

    @Test
    fun `a wire takes the shortest way between its bends and never doubles back`() {
        val left = CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0))
        val right = CircuitComponent(CircuitComponentKind.RESISTOR, p(200, 80))
        val wire = CircuitWire(CircuitEndpoint.Pin("a", 1), CircuitEndpoint.Pin("b", 0), routing = CircuitRouting.ORTHOGONAL)
        val diagram = CircuitDiagram(components = mapOf("a" to left, "b" to right), wires = mapOf("w" to wire))
        // Both pins are horizontal leads: out along one, across, and in along the other.
        assertEquals(listOf(p(24, 0), p(100, 0), p(100, 80), p(176, 80)), diagram.route("w"))
        // A bend the wire already runs through adds no kink.
        val inLine = diagram.copy(wires = mapOf("w" to wire.copy(bends = listOf(p(100, 0)))))
        assertEquals(diagram.route("w"), inLine.route("w"))
        // A bend of the user's is honoured: the wire passes through it, by the shortest way each side.
        val bent = diagram.copy(wires = mapOf("w" to wire.copy(bends = listOf(p(60, 40)))))
        assertEquals(listOf(p(24, 0), p(60, 0), p(60, 40), p(60, 80), p(176, 80)).let(::straightened), bent.route("w"))
        assertTrue(bent.route("w").zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun `a wire hops over one it crosses but not over one it joins`() {
        val crossing = CircuitDiagram(wires = mapOf(
            "a" to CircuitWire(free(0, 50), free(100, 50)),
            "b" to CircuitWire(free(50, 0), free(50, 100))
        ))
        val hopped = crossing.asInk(0).filter { it.id.endsWith(":b") }
        assertTrue("the later wire arcs over", hopped.size > 2)
        assertTrue(hopped.flatMap { it.points }.any { it.x < 50f })
        assertEquals(1, crossing.asInk(0).count { it.id.endsWith(":a") })
        val joined = requireNotNull(CircuitDiagram(wires = mapOf("a" to CircuitWire(free(0, 50), free(100, 50))))
            .splitWire("a", 0, .5f, "J", "a2"))
        val tee = joined.copy(wires = joined.wires + ("b" to CircuitWire(CircuitEndpoint.Junction("J"), free(50, 100))))
        assertEquals(1, tee.asInk(0).count { it.id.endsWith(":b") })
        assertEquals(1, tee.asInk(0).count { it.id == "circuit:junction:J" })
    }

    @Test
    fun `parts and wires keep the pen's colour and width, and wires can carry a value`() {
        val red = 0xffdc2626.toInt()
        val diagram = CircuitDiagram(
            components = mapOf("R" to CircuitComponent(CircuitComponentKind.RESISTOR, p(0, 0), reference = "R1", color = red, width = 3f)),
            wires = mapOf("w" to CircuitWire(free(0, 50), free(100, 50), color = red, width = 3f, value = "I = 2 A"))
        )
        val ink = diagram.asInk(0)
        assertTrue(ink.all { it.color == red })
        assertTrue(ink.filter { it.kind == Stroke.Kind.LINE }.all { it.baseWidth == 3f })
        assertEquals("I = 2 A", ink.single { it.id == "circuit:label:wire:w" }.text)
        assertEquals(1.6f, circuitWidthFor(Palette.WIDTHS[Palette.WIDTHS.size / 2]), .001f)
        assertEquals(.4f, circuitWidthFor(.05f), .001f)
    }

    @Test
    fun `picks move, copy, paste and delete with their wires`() {
        val r = CircuitComponent(CircuitComponentKind.RESISTOR, p(100, 100), reference = "R1")
        val diagram = CircuitDiagram(
            components = mapOf("R" to r),
            wires = mapOf("w" to CircuitWire(CircuitEndpoint.Pin("R", 1), free(200, 100)))
        )
        assertEquals(CircuitPick(setOf("R")), diagram.pickAt(p(110, 103), 4f))
        assertEquals(CircuitPick(wires = setOf("w")), diagram.pickAt(p(170, 102), 4f))
        assertEquals(CircuitPick(setOf("R"), setOf("w")), diagram.pickWhere { true })
        val moved = diagram.moved(CircuitPick(setOf("R")), 10f, 0f)
        assertEquals(p(134, 100), moved.route("w").first())
        val clip = diagram.extract(CircuitPick(setOf("R")))
        assertTrue(clip.wires.isEmpty())
        val (pasted, added) = diagram.withPasted(diagram.extract(diagram.pickWhere { true }), 0f, 60f) { java.util.UUID.randomUUID().toString() }
        assertEquals(2, pasted.components.size)
        assertEquals("R2", pasted.components.getValue(added.components.single()).reference)
        assertEquals(diagram, pasted.without(added))
        assertTrue(diagram.touchedBy(p(150, 100), 3f).wires.contains("w"))
    }

    private fun p(x: Int, y: Int) = CircuitPoint(x.toFloat(), y.toFloat())
    private fun free(x: Int, y: Int) = CircuitEndpoint.Free(p(x, y))
}
