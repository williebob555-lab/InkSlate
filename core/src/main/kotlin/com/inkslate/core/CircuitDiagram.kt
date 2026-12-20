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

    /** Connect exact endpoints with horizontal, vertical, and optionally 45° segments. */
    internal fun corner(from: CircuitPoint, to: CircuitPoint): CircuitPoint {
        if (this == ORTHOGONAL) return CircuitPoint(to.x, from.y)
        val dx = to.x - from.x
        val dy = to.y - from.y
        return if (abs(dx) > abs(dy)) CircuitPoint(from.x + sign(dx) * abs(dy), to.y)
        else CircuitPoint(to.x, from.y + sign(dy) * abs(dx))
    }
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
    val labelOffset: CircuitPoint? = null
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

    fun symbolPaths(): List<List<CircuitPoint>> = kind.paths.map { path -> path.map(::toPage) }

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
    val routing: CircuitRouting = CircuitRouting.OCTILINEAR
)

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

    /** Resolves attachments at draw time so moving or rotating a component moves its pins. */
    fun route(wireId: String): List<CircuitPoint> {
        val wire = wires[wireId] ?: return emptyList()
        val start = position(wire.start) ?: return emptyList()
        val end = position(wire.end) ?: return emptyList()
        return buildList {
            add(start)
            val anchors = wire.bends + end
            for (next in anchors) {
                val corner = wire.routing.corner(last(), next)
                if (last() != corner && corner != next) add(corner)
                if (last() != next) add(next)
            }
        }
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
        return copy(
            wires = wires + mapOf(
                wireId to wire.copy(
                    end = junction,
                    bends = points.subList(1, segment + 1).dropLastWhile { it == split }
                ),
                newWireId to wire.copy(
                    start = junction,
                    bends = points.subList(segment + 1, points.lastIndex).dropWhile { it == split }
                )
            ),
            junctions = junctions + (junctionId to split)
        )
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
        val remaining = wires - id
        val inUse = remaining.values.flatMap { listOf(it.start, it.end) }
            .filterIsInstance<CircuitEndpoint.Junction>().mapTo(HashSet()) { it.id }
        return copy(wires = remaining, junctions = junctions.filterKeys { it in inUse })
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
            wires = wires.mapValues { (id, wire) ->
                val routed = route(id)
                val bends = if (routed.size >= 2) routed.subList(1, routed.lastIndex) else wire.bends
                wire.copy(start = turnEnd(wire.start), end = turnEnd(wire.end), bends = bends.map(::turn))
            },
            junctions = junctions.mapValues { (_, point) -> turn(point) }
        )
    }
}
