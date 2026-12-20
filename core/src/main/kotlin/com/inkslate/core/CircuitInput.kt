package com.inkslate.core

import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

sealed interface CircuitTool {
    data object Wire : CircuitTool
    data object Select : CircuitTool
    data class Place(val kind: CircuitComponentKind) : CircuitTool
}

data class CircuitSelection(val page: Int, val id: String, val component: Boolean)

/** Page-local circuit gestures. Only a completed gesture replaces the committed diagram. */
class CircuitInput {
    private sealed interface Action {
        data class Place(val kind: CircuitComponentKind) : Action
        data object Wire : Action
        data class Move(val id: String) : Action
        data class MoveLabel(val id: String) : Action
        data class MoveWireLabel(val id: String) : Action
        data class Reconnect(val id: String, val start: Boolean) : Action
        data class Slide(val id: String, val segment: Int) : Action
        data object Empty : Action
    }

    private data class Gesture(
        val page: Int,
        val original: CircuitDiagram,
        val origin: CircuitPoint,
        val radius: Float,
        val action: Action,
        val routing: CircuitRouting,
        val id: String = UUID.randomUUID().toString()
    )

    private data class Hit(val id: String, val segment: Int, val fraction: Float, val distance: Float)
    private var gesture: Gesture? = null
    val page: Int? get() = gesture?.page
    /** The part being dragged with the edit tool, or being put down, which a drop on the toolbar discards. */
    val carriedPart: String? get() = gesture?.let { g ->
        when (val action = g.action) {
            is Action.Move -> action.id
            is Action.Place -> g.id
            else -> null
        }
    }
    val placing: Boolean get() = gesture?.action is Action.Place
    var preview: CircuitDiagram? = null
        private set
    var selection: CircuitSelection? = null
        private set
    /** Snap spacing in page points, or null to place freely. */
    var grid: Float? = null
    /** The pen's colour and circuit line width, given to everything drawn from now on. */
    var color: Int? = null
    var width: Float? = null
    /** Whether new parts show their reference and value. */
    var labels: Boolean = true

    private fun styled(part: CircuitComponent) = part.copy(color = color, width = width, showLabel = labels)
    private fun styled(wire: CircuitWire) = wire.copy(color = color, width = width)

    private fun snap(point: CircuitPoint): CircuitPoint {
        val pitch = grid?.takeIf { it > 0f } ?: return point
        return CircuitPoint(Math.round(point.x / pitch) * pitch, Math.round(point.y / pitch) * pitch)
    }

    fun down(page: Int, diagram: CircuitDiagram, point: CircuitPoint, radius: Float,
             tool: CircuitTool, routing: CircuitRouting) {
        val action = when (tool) {
            CircuitTool.Wire -> Action.Wire
            is CircuitTool.Place -> Action.Place(tool.kind)
            CircuitTool.Select -> select(page, diagram, point, radius)
        }
        if (tool != CircuitTool.Select) selection = null
        gesture = Gesture(page, diagram, point, radius, action, routing)
        preview = null
        if (tool is CircuitTool.Place) move(point)
    }

    fun move(point: CircuitPoint) {
        val g = gesture ?: return
        val source = g.original
        val moved = point.distance(g.origin) >= g.radius / 2
        preview = when (val action = g.action) {
            is Action.Place -> if (action.kind.pins.size == 2 && point.distance(g.origin) >= maxOf(g.radius * 1.5f, 12f)) {
                drawn(source, g, action.kind, point)
            } else place(source, g.id, styled(CircuitComponent(action.kind, snap(point),
                reference = source.nextReference(action.kind))), g.radius, point)
            Action.Wire -> if (moved) {
                val (withStart, start) = attach(source, g.origin, g.radius, "${g.id}:start")
                val (withEnd, end) = attach(withStart, point, g.radius, "${g.id}:end")
                if (start == end || withEnd.position(start) == withEnd.position(end)) null
                else withEnd.copy(wires = withEnd.wires + (g.id to styled(CircuitWire(start, end, routing = g.routing))))
            } else null
            is Action.Move -> if (moved) {
                val part = source.components.getValue(action.id)
                val position = snap(CircuitPoint(
                    part.position.x + point.x - g.origin.x, part.position.y + point.y - g.origin.y
                ))
                source.copy(components = source.components + (action.id to part.copy(position = position)))
            } else null
            is Action.MoveLabel -> if (moved) {
                val part = source.components.getValue(action.id)
                val origin = part.labelOrigin()
                val offset = CircuitPoint(
                    origin.x + point.x - g.origin.x - part.position.x, origin.y + point.y - g.origin.y - part.position.y
                )
                source.copy(components = source.components + (action.id to part.copy(labelOffset = offset)))
            } else null
            is Action.MoveWireLabel -> if (moved) {
                val wire = source.wires.getValue(action.id)
                val origin = source.wireLabelOrigin(action.id)
                val anchor = source.wireLabelAnchor(action.id)
                if (origin == null || anchor == null) null
                else source.copy(wires = source.wires + (action.id to wire.copy(labelOffset = CircuitPoint(
                    origin.x + point.x - g.origin.x - anchor.x, origin.y + point.y - g.origin.y - anchor.y))))
            } else null
            is Action.Reconnect -> if (moved) {
                val wire = source.wires.getValue(action.id)
                val (diagram, endpoint) = attach(source, point, g.radius, g.id, except = action.id)
                val opposite = if (action.start) wire.end else wire.start
                if (endpoint == opposite || diagram.position(endpoint) == diagram.position(opposite)) null
                else diagram.copy(wires = diagram.wires + (action.id to if (action.start) {
                    wire.copy(start = endpoint)
                } else wire.copy(end = endpoint)))
            } else null
            is Action.Slide -> if (moved) slide(source, action, g.origin, point) else null
            Action.Empty -> null
        }
    }

    fun up(point: CircuitPoint, current: CircuitDiagram): CircuitDiagram? {
        val g = gesture ?: return null
        move(point)
        val result = preview?.takeIf { current == g.original }
        if (result != null && g.action is Action.Place) selection = CircuitSelection(g.page, g.id, true)
        cancel()
        return result
    }

    fun cancel() {
        gesture = null
        preview = null
    }

    fun clearSelection() { selection = null }

    fun select(picked: CircuitSelection?) { selection = picked }

    /** A two-pin symbol laid onto a long, straight wire takes the place of its middle section. */
    private fun place(diagram: CircuitDiagram, id: String, component: CircuitComponent, radius: Float,
                      at: CircuitPoint): CircuitDiagram {
        val placed = diagram.copy(components = diagram.components + (id to component))
        if (component.kind.pins.size != 2) return placed
        val hit = hitWire(diagram, at, radius) ?: return placed
        val wire = diagram.wires.getValue(hit.id)
        val route = diagram.route(hit.id)
        val (x, y) = route[hit.segment]
        val (endX, endY) = route[hit.segment + 1]
        val dx = endX - x
        val dy = endY - y
        val turns = when {
            dy == 0f -> if (dx > 0f) 0 else 2
            dx == 0f -> if (dy > 0f) 1 else 3
            else -> return placed
        }
        val length = abs(dx) + abs(dy)
        val clearance = component.kind.pins.maxOf { abs(it.x) }
        if (minOf(hit.fraction, 1f - hit.fraction) * length <= clearance) return placed
        val inline = component.copy(position = CircuitPoint(x + dx * hit.fraction, y + dy * hit.fraction), quarterTurns = turns)
        val (before, after) = diagram.bendsAround(hit.id, hit.segment)
        return placed.copy(
            components = placed.components + (id to inline),
            wires = diagram.wires + mapOf(
                hit.id to wire.copy(end = CircuitEndpoint.Pin(id, 0), bends = before),
                "$id:series" to wire.copy(start = CircuitEndpoint.Pin(id, 1), bends = after)
            )
        )
    }

    /** Middle of a part, then its label, then a wire's end, then the rest of the part, then a wire. */
    /**
     * A two-pin part drawn from the press to [point]: it faces the drag's main direction, its first
     * pin sits at the start, and straight leads stretch from its pins out to the two ends. A press or
     * a release on a pin, junction or wire connects there.
     */
    private fun drawn(source: CircuitDiagram, g: Gesture, kind: CircuitComponentKind, point: CircuitPoint): CircuitDiagram? {
        val (withStart, start) = attach(source, g.origin, g.radius, "${g.id}:a")
        val a = withStart.position(start) ?: return null
        val target = snap(point)
        val dx = target.x - a.x
        val dy = target.y - a.y
        val horizontal = abs(dx) >= abs(dy)
        val turns = if (horizontal) (if (dx >= 0f) 0 else 2) else (if (dy >= 0f) 1 else 3)
        val unitX = if (horizontal) (if (dx >= 0f) 1f else -1f) else 0f
        val unitY = if (horizontal) 0f else (if (dy >= 0f) 1f else -1f)
        val length = if (horizontal) abs(dx) else abs(dy)
        val half = kind.pins.maxOf { abs(it.x) }
        val reference = source.nextReference(kind)
        if (length <= 2 * half) {
            // Too short to stretch: the part keeps its size with its first pin on the start.
            val part = styled(CircuitComponent(kind, CircuitPoint(a.x + unitX * half, a.y + unitY * half), turns, reference))
            val placed = withStart.copy(components = withStart.components + (g.id to part))
            return if (start is CircuitEndpoint.Free) placed
            else placed.copy(wires = placed.wires + ("${g.id}:lead0" to styled(CircuitWire(start, CircuitEndpoint.Pin(g.id, 0)))))
        }
        val b = CircuitPoint(a.x + unitX * length, a.y + unitY * length)
        val (withEnd, end) = attach(withStart, b, g.radius, "${g.id}:b")
        val part = styled(CircuitComponent(kind, CircuitPoint((a.x + b.x) / 2, (a.y + b.y) / 2), turns, reference))
        return withEnd.copy(
            components = withEnd.components + (g.id to part),
            wires = withEnd.wires + mapOf(
                "${g.id}:lead0" to styled(CircuitWire(start, CircuitEndpoint.Pin(g.id, 0), routing = g.routing)),
                "${g.id}:lead1" to styled(CircuitWire(CircuitEndpoint.Pin(g.id, 1), end, routing = g.routing))
            )
        )
    }

    private fun select(page: Int, diagram: CircuitDiagram, point: CircuitPoint, radius: Float): Action {
        fun pickPart(id: String, action: Action): Action {
            selection = CircuitSelection(page, id, true)
            return action
        }
        val centre = diagram.components.entries.minByOrNull { it.value.position.distance(point) }
            ?.takeIf { it.value.position.distance(point) <= radius.coerceIn(8f, 16f) }
        if (centre != null) return pickPart(centre.key, Action.Move(centre.key))
        val textSize = DesignConfig.current.circuit.labelSizePt
        diagram.components.entries.firstOrNull { (_, part) -> part.labelBounds(textSize)?.contains(point, radius / 2) == true }
            ?.let { return pickPart(it.key, Action.MoveLabel(it.key)) }
        diagram.wires.keys.firstOrNull { diagram.wireLabelBounds(it, textSize)?.contains(point, radius / 2) == true }?.let {
            selection = CircuitSelection(page, it, false)
            return Action.MoveWireLabel(it)
        }
        val hit = hitWire(diagram, point, radius)
        val wire = hit?.let { diagram.wires[it.id] }
        val startDistance = wire?.let { diagram.position(it.start)?.distance(point) } ?: Float.POSITIVE_INFINITY
        val endDistance = wire?.let { diagram.position(it.end)?.distance(point) } ?: Float.POSITIVE_INFINITY
        if (hit != null && minOf(startDistance, endDistance) <= radius) {
            selection = CircuitSelection(page, hit.id, false)
            return Action.Reconnect(hit.id, startDistance <= endDistance)
        }
        diagram.components.entries.filter { (_, part) -> part.bounds().contains(point, radius / 2) }
            .minByOrNull { it.value.position.distance(point) }
            ?.let { return pickPart(it.key, Action.Move(it.key)) }
        if (hit == null || wire == null) {
            selection = null
            return Action.Empty
        }
        selection = CircuitSelection(page, hit.id, false)
        return Action.Slide(hit.id, hit.segment)
    }

    private fun FloatArray.contains(point: CircuitPoint, margin: Float) =
        point.x >= this[0] - margin && point.y >= this[1] - margin && point.x <= this[2] + margin && point.y <= this[3] + margin

    private fun slide(diagram: CircuitDiagram, action: Action.Slide, origin: CircuitPoint, point: CircuitPoint): CircuitDiagram {
        val wire = diagram.wires.getValue(action.id)
        val path = diagram.route(action.id)
        val first = path[action.segment]
        val second = path[action.segment + 1]
        val x = second.x - first.x
        val y = second.y - first.y
        val length = hypot(x, y)
        val nx = -y / length
        val ny = x / length
        val raw = (point.x - origin.x) * nx + (point.y - origin.y) * ny
        // On the grid, the moved segment lands on a grid line rather than keeping its old offset.
        val target = snap(CircuitPoint(first.x + raw * nx, first.y + raw * ny))
        val delta = if (grid == null) raw else (target.x - first.x) * nx + (target.y - first.y) * ny
        fun shifted(at: CircuitPoint) = CircuitPoint(at.x + delta * nx, at.y + delta * ny)
        val movedFirst = shifted(first)
        val movedSecond = shifted(second)
        val moveStart = action.segment == 0 && wire.start is CircuitEndpoint.Free
        val moveEnd = action.segment + 1 == path.lastIndex && wire.end is CircuitEndpoint.Free
        // The dragged segment becomes two bends of the user's; the router's corners elsewhere stay automatic.
        val (before, after) = diagram.bendsAround(action.id, action.segment)
        val bends = buildList {
            addAll(before.filter { it != first })
            if (!moveStart) add(movedFirst)
            if (!moveEnd) add(movedSecond)
            addAll(after.filter { it != second })
        }
        return diagram.copy(wires = diagram.wires + (action.id to wire.copy(
            start = if (moveStart) CircuitEndpoint.Free(movedFirst) else wire.start,
            end = if (moveEnd) CircuitEndpoint.Free(movedSecond) else wire.end,
            bends = bends
        )))
    }

    private fun attach(diagram: CircuitDiagram, point: CircuitPoint, radius: Float, id: String,
                       except: String? = null): Pair<CircuitDiagram, CircuitEndpoint> {
        val terminals = sequence {
            for ((partId, part) in diagram.components) {
                for (index in part.kind.pins.indices) yield(CircuitEndpoint.Pin(partId, index))
            }
            for (junctionId in diagram.junctions.keys) yield(CircuitEndpoint.Junction(junctionId))
        }
        val terminal = terminals.mapNotNull { endpoint ->
            diagram.position(endpoint)?.let { endpoint to it.distance(point) }
        }.filter { it.second <= radius }.minByOrNull { it.second }?.first
        if (terminal != null) return diagram to terminal
        val hit = hitWire(diagram, point, radius, except) ?: return diagram to CircuitEndpoint.Free(snap(point))
        val wire = diagram.wires.getValue(hit.id)
        val start = diagram.position(wire.start)!!
        val end = diagram.position(wire.end)!!
        val chooseStart = start.distance(point) <= end.distance(point)
        val endPoint = if (chooseStart) start else end
        val junction = CircuitEndpoint.Junction(id)
        if (endPoint.distance(point) <= radius) {
            val endpoint = if (chooseStart) wire.start else wire.end
            if (endpoint !is CircuitEndpoint.Free) return diagram to endpoint
            val joined = if (chooseStart) wire.copy(start = junction) else wire.copy(end = junction)
            return diagram.copy(
                junctions = diagram.junctions + (id to endPoint),
                wires = diagram.wires + (hit.id to joined)
            ) to junction
        }
        val split = diagram.splitWire(hit.id, hit.segment, hit.fraction, id, "$id:wire")
        return if (split != null) split to junction else diagram to CircuitEndpoint.Free(snap(point))
    }

    private fun hitWire(diagram: CircuitDiagram, point: CircuitPoint, radius: Float, except: String? = null): Hit? {
        var closest: Hit? = null
        for (id in diagram.wires.keys) {
            if (id == except) continue
            val route = diagram.route(id)
            for (i in 0 until route.lastIndex) {
                val (x, y) = route[i]
                val dx = route[i + 1].x - x
                val dy = route[i + 1].y - y
                val lengthSquared = dx * dx + dy * dy
                if (lengthSquared == 0f) continue
                val fraction = (((point.x - x) * dx + (point.y - y) * dy) / lengthSquared).coerceIn(0f, 1f)
                val distance = hypot(point.x - x - fraction * dx, point.y - y - fraction * dy)
                if (distance <= radius && distance < (closest?.distance ?: Float.POSITIVE_INFINITY)) {
                    closest = Hit(id, i, fraction, distance)
                }
            }
        }
        return closest
    }

    private fun CircuitPoint.distance(other: CircuitPoint) = hypot(x - other.x, y - other.y)
}
