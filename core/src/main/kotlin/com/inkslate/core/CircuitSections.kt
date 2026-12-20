package com.inkslate.core

/** A circuit and its leads take up space together when a Note Grid section moves or grows. */
data class CircuitBlock(val pick: CircuitPick, val anchor: CircuitPoint, val bounds: Box)

/**
 * Group by actual attachments. A part links its pins for spatial grouping only, and equal
 * positions or named power nets on opposite sides of the page never join two blocks.
 */
fun CircuitDiagram.blocks(): List<CircuitBlock> {
    val untouchedParts = components.keys.toMutableSet()
    val untouchedWires = wires.keys.toMutableSet()
    fun terminal(endpoint: CircuitEndpoint): CircuitEndpoint? = when (endpoint) {
        is CircuitEndpoint.Pin -> endpoint.copy(index = 0).takeIf { endpoint.componentId in components }
        is CircuitEndpoint.Junction -> endpoint
        is CircuitEndpoint.Free -> null
    }
    val incident = HashMap<CircuitEndpoint, MutableList<String>>()
    for ((id, wire) in wires) {
        for (end in listOfNotNull(terminal(wire.start), terminal(wire.end))) {
            incident.getOrPut(end) { ArrayList() }.add(id)
        }
    }
    return buildList {
        while (untouchedParts.isNotEmpty() || untouchedWires.isNotEmpty()) {
            val parts = LinkedHashSet<String>()
            val lines = LinkedHashSet<String>()
            val pending = ArrayDeque<String>()
            val seenJunctions = HashSet<String>()
            fun enqueue(end: CircuitEndpoint) {
                val first = when (end) {
                    is CircuitEndpoint.Pin -> untouchedParts.remove(end.componentId).also {
                        if (it) parts.add(end.componentId)
                    }
                    is CircuitEndpoint.Junction -> seenJunctions.add(end.id)
                    is CircuitEndpoint.Free -> false
                }
                if (first) incident[end]?.forEach { if (untouchedWires.remove(it)) pending.addLast(it) }
            }
            val part = untouchedParts.firstOrNull()
            if (part != null) enqueue(CircuitEndpoint.Pin(part, 0))
            else untouchedWires.first().let { untouchedWires.remove(it); pending.addLast(it) }
            while (pending.isNotEmpty()) {
                val id = pending.removeFirst()
                lines.add(id)
                val wire = wires.getValue(id)
                terminal(wire.start)?.let(::enqueue)
                terminal(wire.end)?.let(::enqueue)
            }
            val pick = CircuitPick(parts, lines)
            val bounds = boundsOf(pick) ?: continue
            val anchor = parts.map { components.getValue(it).position }
                .minWithOrNull(compareBy(CircuitPoint::y, CircuitPoint::x))
                ?: lines.asSequence().flatMap { route(it).asSequence() }
                    .minWithOrNull(compareBy(CircuitPoint::y, CircuitPoint::x))
                ?: continue
            add(CircuitBlock(pick, anchor, Box(bounds[0], bounds[1], bounds[2], bounds[3])))
        }
    }
}

/** Translate distinct blocks in one pass so reflow stays cheap on pages with many diagrams. */
fun CircuitDiagram.reflowBlocks(
    blocks: List<CircuitBlock>,
    displacement: (CircuitPoint) -> Pair<Float, Float>
): CircuitDiagram {
    val parts = HashMap<String, Pair<Float, Float>>()
    val lines = HashMap<String, Pair<Float, Float>>()
    for (block in blocks) {
        val delta = displacement(block.anchor)
        if (delta.first == 0f && delta.second == 0f) continue
        block.pick.components.forEach { parts[it] = delta }
        block.pick.wires.forEach { lines[it] = delta }
    }
    if (parts.isEmpty() && lines.isEmpty()) return this
    fun CircuitPoint.shift(by: Pair<Float, Float>) = CircuitPoint(x + by.first, y + by.second)
    fun CircuitEndpoint.shift(by: Pair<Float, Float>) =
        if (this is CircuitEndpoint.Free) CircuitEndpoint.Free(point.shift(by)) else this
    val nodes = HashMap<String, Pair<Float, Float>>()
    return copy(
        components = components.mapValues { (id, part) ->
            parts[id]?.let { part.copy(position = part.position.shift(it)) } ?: part
        },
        wires = wires.mapValues { (id, wire) ->
            val delta = lines[id] ?: return@mapValues wire
            for (end in listOf(wire.start, wire.end)) {
                if (end is CircuitEndpoint.Junction) nodes[end.id] = delta
            }
            wire.copy(start = wire.start.shift(delta), end = wire.end.shift(delta), bends = wire.bends.map { it.shift(delta) })
        },
        junctions = junctions.mapValues { (id, point) -> nodes[id]?.let { point.shift(it) } ?: point }
    )
}
