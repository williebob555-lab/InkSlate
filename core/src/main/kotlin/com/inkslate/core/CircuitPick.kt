package com.inkslate.core

import kotlin.math.hypot

/** Circuit parts and wires chosen with the select tool, beside the ink in the same selection. */
data class CircuitPick(val components: Set<String> = emptySet(), val wires: Set<String> = emptySet()) {
    val isEmpty: Boolean get() = components.isEmpty() && wires.isEmpty()
    val size: Int get() = components.size + wires.size
    operator fun plus(other: CircuitPick) = CircuitPick(components + other.components, wires + other.wires)
}

/** Parts whose middle, and wires whose whole route, satisfy [inside]: what a marquee or lasso catches. */
fun CircuitDiagram.pickWhere(inside: (CircuitPoint) -> Boolean): CircuitPick = CircuitPick(
    components.filterValues { inside(it.position) }.keys,
    wires.keys.filterTo(HashSet()) { id -> route(id).let { it.isNotEmpty() && it.all(inside) } }
)

/** The part drawn under [point] (its symbol or label), else the wire passing within [margin]. */
fun CircuitDiagram.pickAt(point: CircuitPoint, margin: Float, labelSize: Float = DesignConfig.current.circuit.labelSizePt): CircuitPick? {
    fun FloatArray.holds(m: Float) =
        point.x >= this[0] - m && point.y >= this[1] - m && point.x <= this[2] + m && point.y <= this[3] + m
    components.entries.filter { (_, part) -> part.bounds().holds(margin) || part.labelBounds(labelSize)?.holds(0f) == true }
        .minByOrNull { hypot(it.value.position.x - point.x, it.value.position.y - point.y) }
        ?.let { return CircuitPick(components = setOf(it.key)) }
    wires.keys.firstOrNull { wireLabelBounds(it, labelSize)?.holds(0f) == true }?.let { return CircuitPick(wires = setOf(it)) }
    var best: String? = null
    var bestDistance = margin
    for (id in wires.keys) {
        val route = route(id)
        for (i in 0 until route.lastIndex) {
            val distance = segmentDistance(point, route[i], route[i + 1])
            if (distance <= bestDistance) { bestDistance = distance; best = id }
        }
    }
    return best?.let { CircuitPick(wires = setOf(it)) }
}

private fun segmentDistance(p: CircuitPoint, a: CircuitPoint, b: CircuitPoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lengthSquared = dx * dx + dy * dy
    val t = if (lengthSquared == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
    return hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
}

/** Page-space box around what [pick] draws, labels included, as left, top, right, bottom. */
fun CircuitDiagram.boundsOf(pick: CircuitPick, labelSize: Float = DesignConfig.current.circuit.labelSizePt): FloatArray? {
    val boxes = buildList {
        for (id in pick.components) {
            val part = components[id] ?: continue
            add(part.bounds())
            part.labelBounds(labelSize)?.let(::add)
        }
        for (id in pick.wires) {
            val route = route(id).ifEmpty { continue }
            add(floatArrayOf(route.minOf { it.x }, route.minOf { it.y }, route.maxOf { it.x }, route.maxOf { it.y }))
            wireLabelBounds(id, labelSize)?.let(::add)
        }
    }
    if (boxes.isEmpty()) return null
    return floatArrayOf(boxes.minOf { it[0] }, boxes.minOf { it[1] }, boxes.maxOf { it[2] }, boxes.maxOf { it[3] })
}

/**
 * [pick] shifted by ([dx], [dy]). Wires not in it stay put and stretch to any moved part they are
 * attached to; a junction moves when a chosen wire uses it.
 */
fun CircuitDiagram.moved(pick: CircuitPick, dx: Float, dy: Float): CircuitDiagram {
    if (pick.isEmpty || (dx == 0f && dy == 0f)) return this
    fun shift(p: CircuitPoint) = CircuitPoint(p.x + dx, p.y + dy)
    fun shiftEnd(e: CircuitEndpoint) = if (e is CircuitEndpoint.Free) CircuitEndpoint.Free(shift(e.point)) else e
    val movedJunctions = pick.wires.mapNotNull { wires[it] }.flatMap { listOf(it.start, it.end) }
        .filterIsInstance<CircuitEndpoint.Junction>().mapTo(HashSet()) { it.id }
    return copy(
        components = components.mapValues { (id, part) -> if (id in pick.components) part.copy(position = shift(part.position)) else part },
        wires = wires.mapValues { (id, wire) ->
            if (id in pick.wires) wire.copy(start = shiftEnd(wire.start), end = shiftEnd(wire.end), bends = wire.bends.map(::shift))
            else wire
        },
        junctions = junctions.mapValues { (id, point) -> if (id in movedJunctions) shift(point) else point }
    )
}

/** Everything except [pick]. Wires left attached to a removed part keep their ends where they were. */
fun CircuitDiagram.without(pick: CircuitPick): CircuitDiagram {
    var out = this
    for (id in pick.wires) out = out.withoutWire(id)
    for (id in pick.components) out = out.withoutComponent(id)
    return out
}

/**
 * [pick] on its own, for the clipboard: a chosen wire attached to a part that was not chosen keeps
 * that end as a loose point where it was.
 */
fun CircuitDiagram.extract(pick: CircuitPick): CircuitDiagram {
    fun keep(e: CircuitEndpoint): CircuitEndpoint = when (e) {
        is CircuitEndpoint.Pin -> if (e.componentId in pick.components) e else position(e)?.let { CircuitEndpoint.Free(it) } ?: e
        else -> e
    }
    val chosen = pick.wires.mapNotNull { id -> wires[id]?.let { id to it.copy(start = keep(it.start), end = keep(it.end)) } }.toMap()
    val used = chosen.values.flatMap { listOf(it.start, it.end) }.filterIsInstance<CircuitEndpoint.Junction>().mapTo(HashSet()) { it.id }
    return CircuitDiagram(
        components = components.filterKeys { it in pick.components },
        wires = chosen,
        junctions = junctions.filterKeys { it in used }
    )
}

/**
 * [fragment] added under fresh ids and shifted by ([dx], [dy]), with references renumbered where
 * they would repeat one already here. Returns the result and what was added.
 */
fun CircuitDiagram.withPasted(fragment: CircuitDiagram, dx: Float, dy: Float, newId: () -> String): Pair<CircuitDiagram, CircuitPick> {
    if (fragment.isEmpty) return this to CircuitPick()
    val partIds = fragment.components.keys.associateWith { newId() }
    val junctionIds = fragment.junctions.keys.associateWith { newId() }
    val wireIds = fragment.wires.keys.associateWith { newId() }
    fun shift(p: CircuitPoint) = CircuitPoint(p.x + dx, p.y + dy)
    fun remap(e: CircuitEndpoint): CircuitEndpoint = when (e) {
        is CircuitEndpoint.Free -> CircuitEndpoint.Free(shift(e.point))
        is CircuitEndpoint.Pin -> partIds[e.componentId]?.let { CircuitEndpoint.Pin(it, e.index) } ?: e
        is CircuitEndpoint.Junction -> junctionIds[e.id]?.let { CircuitEndpoint.Junction(it) } ?: e
    }
    var out = this
    for ((oldId, part) in fragment.components) {
        val taken = out.components.values.any { it.reference.isNotBlank() && it.reference == part.reference }
        val reference = if (taken && part.kind.referencePrefix != null) out.nextReference(part.kind) else part.reference
        out = out.copy(components = out.components +
            (partIds.getValue(oldId) to part.copy(position = shift(part.position), reference = reference)))
    }
    out = out.copy(
        junctions = out.junctions + fragment.junctions.map { (id, p) -> junctionIds.getValue(id) to shift(p) },
        wires = out.wires + fragment.wires.map { (id, wire) ->
            wireIds.getValue(id) to wire.copy(start = remap(wire.start), end = remap(wire.end), bends = wire.bends.map(::shift))
        }
    )
    return out to CircuitPick(partIds.values.toSet(), wireIds.values.toSet())
}

/** Everything a circle of [radius] around [point] touches: the parts it reaches and the wires it crosses. */
fun CircuitDiagram.touchedBy(point: CircuitPoint, radius: Float): CircuitPick {
    fun FloatArray.reaches() = point.x >= this[0] - radius && point.y >= this[1] - radius &&
        point.x <= this[2] + radius && point.y <= this[3] + radius
    return CircuitPick(
        components.filterValues { it.bounds().reaches() }.keys,
        wires.keys.filterTo(HashSet()) { id ->
            val route = route(id)
            (0 until route.lastIndex).any { i -> segmentDistance(point, route[i], route[i + 1]) <= radius }
        }
    )
}

/** One page's circuit before and after an edit, for an undo stack. */
data class CircuitEdit(val page: Int, val before: CircuitDiagram, val after: CircuitDiagram)
