package com.inkslate.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.sign

/** All positions are in page points, with y increasing downward. */
@Serializable
data class CircuitPoint(val x: Float, val y: Float)

@Serializable
enum class CircuitRouting {
    ORTHOGONAL,
    OCTILINEAR;

    /**
     * The corners, then [to], of the shortest path from [from] made of horizontal, vertical and
     * (octilinear) 45° legs. [leave] and [arrive] ask for the first or last leg to run along an axis,
     * so a wire leaves a pin along its lead instead of cutting back across the part.
     */
    internal fun legs(from: CircuitPoint, to: CircuitPoint, leave: Axis?, arrive: Axis?): List<CircuitPoint> {
        val dx = to.x - from.x
        val dy = to.y - from.y
        if (dx == 0f || dy == 0f) return listOf(to)
        // A pure diagonal leaves no pin along its lead: with a pin to respect, square corners instead.
        if (this == OCTILINEAR && abs(abs(dx) - abs(dy)) < .001f && leave == null && arrive == null) return listOf(to)
        if (this == OCTILINEAR) {
            // One straight leg along the longer axis and one diagonal: the straight leg goes where it
            // satisfies a pin; a pin on the other axis falls back to square corners.
            val straight = if (abs(dx) > abs(dy)) Axis.HORIZONTAL else Axis.VERTICAL
            val wants = listOfNotNull(leave, arrive)
            if (abs(abs(dx) - abs(dy)) >= .001f && wants.all { it == straight }) {
                val run = if (straight == Axis.HORIZONTAL) abs(dx) - abs(dy) else abs(dy) - abs(dx)
                fun along(at: CircuitPoint, distance: Float) = if (straight == Axis.HORIZONTAL)
                    CircuitPoint(at.x + sign(dx) * distance, at.y) else CircuitPoint(at.x, at.y + sign(dy) * distance)
                return when {
                    leave != null && arrive != null -> {
                        val first = along(from, run / 2)
                        val diagonalEnd = if (straight == Axis.HORIZONTAL)
                            CircuitPoint(first.x + sign(dx) * abs(dy), to.y) else CircuitPoint(to.x, first.y + sign(dy) * abs(dx))
                        listOf(first, diagonalEnd, to)
                    }
                    leave != null -> listOf(along(from, run), to)
                    else -> listOf(if (straight == Axis.HORIZONTAL) CircuitPoint(from.x + sign(dx) * abs(dy), to.y)
                        else CircuitPoint(to.x, from.y + sign(dy) * abs(dx)), to)
                }
            }
        }
        val horizontalFirst = listOf(CircuitPoint(to.x, from.y), to)
        val verticalFirst = listOf(CircuitPoint(from.x, to.y), to)
        return when {
            leave == Axis.HORIZONTAL && arrive == Axis.HORIZONTAL ->
                listOf(CircuitPoint((from.x + to.x) / 2, from.y), CircuitPoint((from.x + to.x) / 2, to.y), to)
            leave == Axis.VERTICAL && arrive == Axis.VERTICAL ->
                listOf(CircuitPoint(from.x, (from.y + to.y) / 2), CircuitPoint(to.x, (from.y + to.y) / 2), to)
            leave == Axis.VERTICAL || arrive == Axis.HORIZONTAL -> verticalFirst
            else -> horizontalFirst
        }
    }
}

enum class Axis { HORIZONTAL, VERTICAL }

/**
 * Drops repeated points and any point in line with its neighbours, including one the path runs
 * past and comes back from, so a wire never doubles back on itself.
 */
internal fun straightened(points: List<CircuitPoint>): List<CircuitPoint> {
    val out = ArrayList<CircuitPoint>(points.size)
    for (point in points) {
        if (out.lastOrNull() == point) continue
        out.add(point)
        while (out.size >= 3) {
            val (a, b, c) = out.takeLast(3)
            val cross = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
            if (abs(cross) > .01f) break
            out.removeAt(out.size - 2)
            if (out.size >= 2 && out[out.size - 1] == out[out.size - 2]) out.removeAt(out.size - 1)
        }
    }
    return out
}

@Serializable
data class CircuitComponent(
    val kind: CircuitComponentKind,
    val position: CircuitPoint,
    val quarterTurns: Int = 0,
    val reference: String = "",
    /** Preserves the user's notation, including SI prefixes, symbols and unknowns. */
    val value: String = "",
    val showLabel: Boolean = true,
    /** Reflected across the symbol's own vertical axis before it turns: swaps a transistor's or op-amp's sides. */
    val mirrored: Boolean = false,
    /** Where the user dragged the label, from [position] in page space; null keeps the automatic place. */
    val labelOffset: CircuitPoint? = null,
    /** The pen's colour and line width when it was drawn; null uses the design's ink and width. */
    val color: Int? = null,
    val width: Float? = null
) {
    val label: String
        get() = if (showLabel) listOf(reference.trim(), displayValue()).filter(String::isNotEmpty)
            .joinToString(" ") else ""

    private fun displayValue(): String {
        val entered = value.trim()
        val unit = kind.unit ?: return entered
        val match = CIRCUIT_VALUE.matchEntire(entered) ?: return entered
        val (number, prefix) = match.destructured
        val displayPrefix = if (prefix == "u" || prefix == "μ") "µ" else prefix
        return "$number $displayPrefix$unit"
    }

    fun pin(index: Int): CircuitPoint? = kind.pins.getOrNull(index)?.let(::toPage)

    /** Lettering (the A of an ammeter) moves with the part but always reads upright. */
    fun symbolPaths(): List<List<CircuitPoint>> = kind.paths.mapIndexed { index, path ->
        if (index in kind.uprightPaths) path.map { CircuitPoint(position.x + it.x, position.y + it.y) }
        else path.map(::toPage)
    }

    /** The axis a pin's lead runs along on the page, which a wire leaving it should follow. */
    fun pinAxis(index: Int): Axis? {
        val local = kind.pins.getOrNull(index) ?: return null
        val horizontal = abs(local.x) >= abs(local.y)
        return if (horizontal == (Math.floorMod(quarterTurns, 2) == 0)) Axis.HORIZONTAL else Axis.VERTICAL
    }

    /** The page-space box around the drawn symbol, as left, top, right, bottom. */
    fun bounds(): FloatArray {
        val points = symbolPaths().flatten()
        return floatArrayOf(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    }

    /** Top-left of the label's text box. */
    fun labelOrigin(): CircuitPoint {
        labelOffset?.let { return CircuitPoint(position.x + it.x, position.y + it.y) }
        val (left, top, right, _) = bounds().toList()
        return if (Math.floorMod(quarterTurns, 2) != 0) CircuitPoint(maxOf(position.x + 13f, right + 4f), position.y - 24f)
        else CircuitPoint(position.x - 15f, minOf(position.y - 24f, top - 13f))
    }

    /** An estimate without a font, wide enough for hit testing the label. */
    fun labelBounds(textSize: Float): FloatArray? {
        val text = label.ifEmpty { return null }
        val origin = labelOrigin()
        return floatArrayOf(origin.x, origin.y, origin.x + text.length * textSize * .6f, origin.y + textSize * 1.3f)
    }

    private fun toPage(local: CircuitPoint): CircuitPoint {
        val flipped = if (mirrored) CircuitPoint(-local.x, local.y) else local
        val (x, y) = when (Math.floorMod(quarterTurns, 4)) {
            1 -> CircuitPoint(-flipped.y, flipped.x)
            2 -> CircuitPoint(-flipped.x, -flipped.y)
            3 -> CircuitPoint(flipped.y, -flipped.x)
            else -> flipped
        }
        return CircuitPoint(position.x + x, position.y + y)
    }
}

/** Only bare numbers and SI shorthand get a unit appended. Symbolic and explicit values pass through. */
private val CIRCUIT_VALUE = Regex("""([+-]?(?:\d+(?:[.,]\d*)?|[.,]\d+)(?:[eE][+-]?\d+)?)\s*([pnumkMGTµμ]?)""")

@Serializable
sealed interface CircuitEndpoint {
    @Serializable
    @SerialName("free")
    data class Free(val point: CircuitPoint) : CircuitEndpoint

    @Serializable
    @SerialName("pin")
    data class Pin(val componentId: String, val index: Int) : CircuitEndpoint

    @Serializable
    @SerialName("junction")
    data class Junction(val id: String) : CircuitEndpoint
}

@Serializable
data class CircuitWire(
    val start: CircuitEndpoint,
    val end: CircuitEndpoint,
    /** User-placed bends stay in page space when an attached component moves. */
    val bends: List<CircuitPoint> = emptyList(),
    val routing: CircuitRouting = CircuitRouting.OCTILINEAR,
    val color: Int? = null,
    val width: Float? = null,
    /** A value or name written beside the wire, such as "I = 2 A" or "VCC". */
    val value: String = "",
    /** Where the user dragged the value, from the middle of the wire's longest segment. */
    val labelOffset: CircuitPoint? = null
) {
    val hasLabel: Boolean get() = value.isNotBlank()
}

/** Top-left of a wire's value: above the middle of its longest segment, or where it was dragged. */
fun CircuitDiagram.wireLabelOrigin(wireId: String): CircuitPoint? {
    val wire = wires[wireId]?.takeIf { it.hasLabel } ?: return null
    val route = route(wireId)
    if (route.size < 2) return null
    val longest = (0 until route.lastIndex).maxBy { i ->
        kotlin.math.hypot(route[i + 1].x - route[i].x, route[i + 1].y - route[i].y)
    }
    val middle = CircuitPoint((route[longest].x + route[longest + 1].x) / 2, (route[longest].y + route[longest + 1].y) / 2)
    wire.labelOffset?.let { return CircuitPoint(middle.x + it.x, middle.y + it.y) }
    val vertical = route[longest].x == route[longest + 1].x
    return if (vertical) CircuitPoint(middle.x + 4f, middle.y - 6f) else CircuitPoint(middle.x - 10f, middle.y - 14f)
}

fun CircuitDiagram.wireLabelBounds(wireId: String, textSize: Float): FloatArray? {
    val origin = wireLabelOrigin(wireId) ?: return null
    val text = wires.getValue(wireId).value.trim()
    return floatArrayOf(origin.x, origin.y, origin.x + text.length * textSize * .6f, origin.y + textSize * 1.3f)
}

/** Middle of the wire's longest segment, the anchor a dragged value is offset from. */
fun CircuitDiagram.wireLabelAnchor(wireId: String): CircuitPoint? {
    val route = route(wireId)
    if (route.size < 2) return null
    val longest = (0 until route.lastIndex).maxBy { i ->
        kotlin.math.hypot(route[i + 1].x - route[i].x, route[i + 1].y - route[i].y)
    }
    return CircuitPoint((route[longest].x + route[longest + 1].x) / 2, (route[longest].y + route[longest + 1].y) / 2)
}

/** The wire and terminal IDs that an editor can highlight as one electrically joined node. */
data class CircuitNet(val wires: Set<String>, val terminals: Set<CircuitEndpoint>)

/** A page's circuit graph is saved and merged as a unit so attachments stay consistent. */
@Serializable
data class CircuitPage(val diagram: CircuitDiagram, val updatedUtc: Long, val writer: String) {
    private val orderedContent: String by lazy {
        Json.encodeToString(diagram.copy(
            components = diagram.components.toSortedMap(),
            wires = diagram.wires.toSortedMap(),
            junctions = diagram.junctions.toSortedMap()
        ))
    }
    val contentSignature: Int by lazy { orderedContent.hashCode() }

    fun newest(other: CircuitPage): CircuitPage = when {
        updatedUtc != other.updatedUtc -> if (updatedUtc > other.updatedUtc) this else other
        writer != other.writer -> if (writer > other.writer) this else other
        diagram == other.diagram || orderedContent >= other.orderedContent -> this
        else -> other
    }
}

/**
 * An editable, page-local circuit. Coordinate overlap never connects objects. A connection
 * requires an endpoint referring to the same junction or component pin.
 */
@Serializable
data class CircuitDiagram(
    val components: Map<String, CircuitComponent> = emptyMap(),
    val wires: Map<String, CircuitWire> = emptyMap(),
    val junctions: Map<String, CircuitPoint> = emptyMap()
) {
    val isEmpty: Boolean get() = components.isEmpty() && wires.isEmpty() && junctions.isEmpty()

    fun position(endpoint: CircuitEndpoint): CircuitPoint? = when (endpoint) {
        is CircuitEndpoint.Free -> endpoint.point
        is CircuitEndpoint.Pin -> components[endpoint.componentId]?.pin(endpoint.index)
        is CircuitEndpoint.Junction -> junctions[endpoint.id]
    }

    /**
     * Resolves attachments at draw time so moving or rotating a component moves its pins. Between
     * the user's own bends the wire takes the shortest path, leaving and reaching pins along their leads.
     */
    fun route(wireId: String): List<CircuitPoint> {
        val wire = wires[wireId] ?: return emptyList()
        val start = position(wire.start) ?: return emptyList()
        val end = position(wire.end) ?: return emptyList()
        val anchors = listOf(start) + wire.bends + end
        val startAxis = axisAt(wire.start)
        val endAxis = axisAt(wire.end)
        fun trace(points: List<CircuitPoint>, startEscape: Int = 0, endEscape: Int = 0) = straightened(buildList {
            add(start)
            for (i in 1 until points.size) {
                val leave = startAxis.takeIf { i == 1 || startEscape > 0 && i == startEscape + 1 }
                val arrive = endAxis.takeIf { i == points.lastIndex || endEscape > 0 && i == points.lastIndex - endEscape }
                addAll(wire.routing.legs(points[i - 1], points[i], leave, arrive))
            }
        })
        val direct = trace(anchors)
        if (direct.size < 2) return direct
        val leave = outwardLead(wire.start, start, direct[1], anchors[1])
        val arrive = outwardLead(wire.end, end, direct[direct.lastIndex - 1], anchors[anchors.lastIndex - 1])
        if (leave.isEmpty() && arrive.isEmpty()) return direct
        return trace(listOf(start) + leave + wire.bends + arrive.asReversed() + end, leave.size, arrive.size)
    }

    private fun axisAt(endpoint: CircuitEndpoint): Axis? =
        (endpoint as? CircuitEndpoint.Pin)?.let { components[it.componentId]?.pinAxis(it.index) }

    /** When a destination is behind a pin, get outside the symbol before turning toward it. */
    private fun outwardLead(
        endpoint: CircuitEndpoint, pin: CircuitPoint, adjacent: CircuitPoint, toward: CircuitPoint
    ): List<CircuitPoint> {
        val attached = endpoint as? CircuitEndpoint.Pin ?: return emptyList()
        val part = components[attached.componentId] ?: return emptyList()
        val horizontal = part.pinAxis(attached.index) == Axis.HORIZONTAL
        val direction = if (horizontal) sign(pin.x - part.position.x) else sign(pin.y - part.position.y)
        if (direction == 0f) return emptyList()
        val alreadyOutward = if (horizontal) adjacent.y == pin.y && (adjacent.x - pin.x) * direction > 0f
            else adjacent.x == pin.x && (adjacent.y - pin.y) * direction > 0f
        if (alreadyOutward) return emptyList()
        val gap = DesignConfig.current.circuit.gridPitchPt
        val bounds = part.bounds()
        val low = (if (horizontal) bounds[1] else bounds[0]) - gap
        val high = (if (horizontal) bounds[3] else bounds[2]) + gap
        val target = if (horizontal) toward.y else toward.x
        val side = if (target <= low || target >= high) target else if (target - low <= high - target) low else high
        return if (horizontal) {
            val x = pin.x + direction * gap
            listOf(CircuitPoint(x, pin.y), CircuitPoint(x, side))
        } else {
            val y = pin.y + direction * gap
            listOf(CircuitPoint(pin.x, y), CircuitPoint(side, y))
        }
    }

    /** The wire's own bends split around rendered segment [segment]: those before it and those after. */
    fun bendsAround(wireId: String, segment: Int): Pair<List<CircuitPoint>, List<CircuitPoint>> {
        val wire = wires[wireId] ?: return emptyList<CircuitPoint>() to emptyList()
        val points = route(wireId)
        // A bend the path no longer turns at (in line with its neighbours) is kept on the near side.
        val placed = wire.bends.map { bend -> bend to points.indexOf(bend).let { if (it < 0) Int.MAX_VALUE else it } }
        return placed.filter { it.second <= segment }.map { it.first } to
            placed.filter { it.second > segment }.map { it.first }
    }

    /** Split an interior point on a rendered segment and return the diagram with an explicit junction. */
    fun splitWire(
        wireId: String,
        segment: Int,
        fraction: Float,
        junctionId: String,
        newWireId: String
    ): CircuitDiagram? {
        val wire = wires[wireId] ?: return null
        if (junctionId in junctions || newWireId in wires || fraction !in 0f..1f) return null
        val points = route(wireId)
        if (segment !in 0 until points.lastIndex) return null
        if ((segment == 0 && fraction == 0f) ||
            (segment == points.lastIndex - 1 && fraction == 1f)) return null
        val from = points[segment]
        val to = points[segment + 1]
        val split = CircuitPoint(from.x + (to.x - from.x) * fraction, from.y + (to.y - from.y) * fraction)
        val junction = CircuitEndpoint.Junction(junctionId)
        // Both halves keep the route the pen actually hit, even when the new junction has no pin axis.
        val before = points.subList(1, segment + 1)
        val after = points.subList(segment + 1, points.lastIndex)
        return copy(
            wires = wires + mapOf(
                wireId to wire.copy(end = junction, bends = before.filter { it != split }),
                newWireId to wire.copy(start = junction, bends = after.filter { it != split })
            ),
            junctions = junctions + (junctionId to split)
        ).placeSplitLabel(this, wireId, newWireId)
    }

    /** Keep one copy of a wire's annotation and leave it where the user put it. */
    internal fun placeSplitLabel(before: CircuitDiagram, first: String, second: String): CircuitDiagram {
        val origin = before.wireLabelOrigin(first) ?: return this
        val a = wireLabelAnchor(first) ?: return this
        val b = wireLabelAnchor(second) ?: return this
        fun distance(point: CircuitPoint) = abs(point.x - origin.x) + abs(point.y - origin.y)
        val (keep, drop, anchor) = if (distance(a) <= distance(b)) Triple(first, second, a) else Triple(second, first, b)
        return copy(wires = wires + mapOf(
            keep to wires.getValue(keep).copy(labelOffset = CircuitPoint(origin.x - anchor.x, origin.y - anchor.y)),
            drop to wires.getValue(drop).copy(value = "", labelOffset = null)
        ))
    }

    /** Leave attached wire ends where they were when the component was removed. */
    fun withoutComponent(id: String): CircuitDiagram {
        if (id !in components) return this
        fun detach(endpoint: CircuitEndpoint): CircuitEndpoint =
            if (endpoint is CircuitEndpoint.Pin && endpoint.componentId == id) {
                position(endpoint)?.let { CircuitEndpoint.Free(it) } ?: endpoint
            } else endpoint
        return copy(
            components = components - id,
            wires = wires.mapValues { (_, wire) -> wire.copy(start = detach(wire.start), end = detach(wire.end)) }
        )
    }

    fun withoutWire(id: String): CircuitDiagram {
        if (id !in wires) return this
        return copy(wires = wires - id).withoutUnusedJunctions()
    }

    internal fun withoutUnusedJunctions(): CircuitDiagram {
        if (junctions.isEmpty()) return this
        val inUse = wires.values.flatMap { listOf(it.start, it.end) }
            .filterIsInstance<CircuitEndpoint.Junction>().mapTo(HashSet()) { it.id }
        return copy(junctions = junctions.filterKeys { it in inUse })
    }

    fun netOf(wireId: String): CircuitNet? {
        if (wireId !in wires) return null
        val incident = mutableMapOf<CircuitEndpoint, MutableList<String>>()
        for ((id, wire) in wires) {
            for (endpoint in listOf(wire.start, wire.end)) {
                if (endpoint !is CircuitEndpoint.Free && position(endpoint) != null) {
                    incident.getOrPut(endpoint) { mutableListOf() }.add(id)
                }
            }
        }
        // Grounds, rails and net labels of the same name are one node without a wire between them.
        val named = components.entries.mapNotNull { (id, part) -> nameOf(part)?.let { it to CircuitEndpoint.Pin(id, 0) } }
            .groupBy({ it.first }, { it.second })
        val visited = mutableSetOf(wireId)
        val terminals = mutableSetOf<CircuitEndpoint>()
        val pending = ArrayDeque(listOf(wireId))
        fun reach(endpoint: CircuitEndpoint) {
            if (!terminals.add(endpoint)) return
            for (id in incident[endpoint].orEmpty()) if (visited.add(id)) pending.addLast(id)
            if (endpoint is CircuitEndpoint.Pin) {
                components[endpoint.componentId]?.let(::nameOf)?.let { name -> named[name]?.forEach(::reach) }
            }
        }
        while (pending.isNotEmpty()) {
            val wire = wires.getValue(pending.removeFirst())
            for (endpoint in listOf(wire.start, wire.end)) if (endpoint in incident) reach(endpoint)
        }
        return CircuitNet(visited, terminals)
    }

    private fun nameOf(part: CircuitComponent): String? = when {
        !part.kind.joinsByName -> null
        part.kind == CircuitComponentKind.GROUND -> "ground"
        part.value.isBlank() -> null
        else -> "${part.kind}:${part.value.trim()}"
    }

    /** The next free automatic reference for [kind] on this page: R1, R2... */
    fun nextReference(kind: CircuitComponentKind): String {
        val prefix = kind.referencePrefix ?: return ""
        val used = components.values.mapNotNullTo(HashSet()) { part ->
            part.reference.trim().takeIf { it.startsWith(prefix) }?.drop(prefix.length)?.toIntOrNull()
        }
        return prefix + generateSequence(1) { it + 1 }.first { it !in used }
    }

    /** How many wire ends meet at [endpoint]. */
    fun wireEndsAt(endpoint: CircuitEndpoint): Int =
        wires.values.sumOf { wire -> listOf(wire.start, wire.end).count { it == endpoint } }

    /** Freeze generated corners before turning the geometry so each wire keeps its shape. */
    fun turnedWithPage(turns: Int, width: Float, height: Float): CircuitDiagram {
        val rotation = PageTurn.normalise(turns)
        if (rotation == 0 || isEmpty) return this
        fun turn(point: CircuitPoint): CircuitPoint {
            val (x, y) = PageTurn.point(point.x, point.y, width, height, rotation)
            return CircuitPoint(x, y)
        }
        fun turnEnd(endpoint: CircuitEndpoint): CircuitEndpoint =
            if (endpoint is CircuitEndpoint.Free) CircuitEndpoint.Free(turn(endpoint.point)) else endpoint
        return copy(
            components = components.mapValues { (_, part) ->
                part.copy(position = turn(part.position), quarterTurns = PageTurn.normalise(part.quarterTurns + rotation))
            },
            // Pins turn with their parts, so the router keeps each wire's shape from the bends alone.
            wires = wires.mapValues { (_, wire) ->
                wire.copy(start = turnEnd(wire.start), end = turnEnd(wire.end), bends = wire.bends.map(::turn))
            },
            junctions = junctions.mapValues { (_, point) -> turn(point) }
        )
    }
}
