package com.inkslate.core

import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

sealed interface CircuitTool {
    data object Wire : CircuitTool
    /** Direct manipulation. Contact on a pin starts a connection. */
    data object Build : CircuitTool
    data class Place(val kind: CircuitComponentKind) : CircuitTool
}

data class CircuitSelection(val page: Int, val id: String, val component: Boolean)
data class CircuitSnap(val point: CircuitPoint, val label: String)

/** Page-local circuit gestures. Only a completed gesture replaces the committed diagram. */
class CircuitInput {
    private sealed interface Action {
        data class Place(val kind: CircuitComponentKind) : Action
        data object Wire : Action
        data object FinishRoute : Action
        data class Move(val id: String) : Action
        data class MoveLabel(val id: String) : Action
        data class MoveWireLabel(val id: String) : Action
        data class Reconnect(val id: String, val start: Boolean) : Action
        data class Slide(val id: String, val segment: Int) : Action
        data class MoveBend(val id: String, val vertex: Int) : Action
        data class MoveJunction(val id: String) : Action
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
    private data class WireDraft(
        val page: Int,
        val original: CircuitDiagram,
        val diagram: CircuitDiagram,
        val id: String,
        val wire: CircuitWire,
        val waypoints: List<CircuitPoint> = emptyList()
    )
    private var gesture: Gesture? = null
    private var draft: WireDraft? = null
    val page: Int? get() = gesture?.page ?: draft?.page
    val isPressed: Boolean get() = gesture != null
    val routingWire: Boolean get() = draft != null
    val canFinishWire: Boolean get() = draft?.waypoints?.isNotEmpty() == true
    val lastWaypoint: CircuitPoint? get() = draft?.let { it.waypoints.lastOrNull() ?: it.diagram.position(it.wire.start) }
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
    var snapTarget: CircuitSnap? = null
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
        if (draft?.let { it.page != page || it.original != diagram } == true) cancel()
        val action = if (draft != null) Action.FinishRoute else when (tool) {
            CircuitTool.Wire -> Action.Wire
            is CircuitTool.Place -> Action.Place(tool.kind)
            CircuitTool.Build -> buildAction(page, diagram, point, radius)
        }
        if (action is Action.Place || action == Action.Wire) selection = null
        gesture = Gesture(page, diagram, point, radius, action, routing)
        snapTarget = null
        if (draft == null) preview = null
        if (action is Action.Place || action == Action.FinishRoute) move(point)
    }

    fun move(point: CircuitPoint) {
        val g = gesture ?: return
        val source = g.original
        val moved = point.distance(g.origin) >= g.radius / 2
        snapTarget = null
        preview = when (val action = g.action) {
            is Action.Place -> place(source, g.id, styled(CircuitComponent(action.kind, snap(point),
                reference = source.nextReference(action.kind))), g.radius / 2, point)
            Action.Wire -> if (moved) {
                previewWire(beginWire(g), point, g.radius)
            } else null
            Action.FinishRoute -> draft?.let { previewWire(it, point, g.radius) ?: stagedPreview(it) }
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
                snapTarget = targetOf(diagram, endpoint)
                val opposite = if (action.start) wire.end else wire.start
                if (endpoint == opposite || diagram.position(endpoint) == diagram.position(opposite)) null
                else diagram.copy(wires = diagram.wires + (action.id to if (action.start) {
                    wire.copy(start = endpoint)
                } else wire.copy(end = endpoint))).withoutUnusedJunctions()
            } else null
            is Action.Slide -> if (moved) slide(source, action, g.origin, point) else null
            is Action.MoveBend -> if (moved) {
                val path = source.route(action.id)
                val bends = path.subList(1, path.lastIndex).toMutableList()
                bends[action.vertex - 1] = snap(point)
                val wire = source.wires.getValue(action.id)
                source.copy(wires = source.wires + (action.id to wire.copy(bends = bends)))
            } else null
            is Action.MoveJunction -> if (moved) {
                val at = source.junctions.getValue(action.id)
                source.copy(junctions = source.junctions + (action.id to snap(CircuitPoint(
                    at.x + point.x - g.origin.x, at.y + point.y - g.origin.y
                ))))
            } else null
            Action.Empty -> null
        }
    }

    fun up(point: CircuitPoint, current: CircuitDiagram): CircuitDiagram? {
        val g = gesture ?: return null
        if (current != g.original) { cancel(); return null }
        val dragged = point.distance(g.origin) >= g.radius / 2
        if (g.action == Action.Wire && !dragged) {
            draft = beginWire(g)
            gesture = null
            preview = stagedPreview(draft!!)
            return null
        }
        if (g.action == Action.FinishRoute) {
            val active = draft ?: return null
            val (diagram, end) = attach(active.diagram, point, g.radius, "${active.id}:end")
            if (!dragged && end is CircuitEndpoint.Free) {
                if (end.point != lastWaypoint) draft = active.copy(waypoints = active.waypoints + end.point)
                gesture = null
                preview = stagedPreview(draft!!)
                return null
            }
            val completed = connect(active, diagram, end)
            if (completed == null) {
                cancelPress()
                return null
            }
            cancel()
            return completed
        }
        move(point)
        val result = preview
        if (result != null && g.action is Action.Place) selection = CircuitSelection(g.page, g.id, true)
        cancel()
        return result
    }

    fun cancel() {
        draft = null
        cancelPress()
    }

    /** A pinch can interrupt a pointer without throwing away the corners already placed. */
    fun cancelPress() {
        gesture = null
        snapTarget = null
        preview = draft?.let(::stagedPreview)
    }

    fun hover(page: Int, point: CircuitPoint, radius: Float) {
        val active = draft?.takeIf { it.page == page && gesture == null } ?: return
        preview = previewWire(active, point, radius) ?: stagedPreview(active)
    }

    fun finishWire(current: CircuitDiagram): CircuitDiagram? {
        val active = draft ?: return null
        val result = if (active.original == current && active.waypoints.isNotEmpty()) stagedPreview(active) else null
        cancel()
        return result
    }

    fun undoWireCorner(): Boolean {
        val active = draft ?: return false
        draft = active.takeIf { it.waypoints.isNotEmpty() }?.copy(waypoints = active.waypoints.dropLast(1))
        cancelPress()
        return true
    }

    fun changeWireRouting(routing: CircuitRouting) {
        val active = draft ?: return
        draft = active.copy(wire = active.wire.copy(routing = routing))
        cancelPress()
    }
    private fun beginWire(gesture: Gesture): WireDraft {
        val (diagram, start) = attach(gesture.original, gesture.origin, gesture.radius, "${gesture.id}:start")
        return WireDraft(gesture.page, gesture.original, diagram, gesture.id,
            styled(CircuitWire(start, start, routing = gesture.routing)))
    }

    private fun stagedPreview(staged: WireDraft): CircuitDiagram? {
        val end = staged.waypoints.lastOrNull() ?: return null
        return connect(staged.copy(waypoints = staged.waypoints.dropLast(1)), staged.diagram, CircuitEndpoint.Free(end))
    }

    private fun previewWire(staged: WireDraft, point: CircuitPoint, radius: Float): CircuitDiagram? {
        val (diagram, end) = attach(staged.diagram, point, radius, "${staged.id}:end")
        snapTarget = targetOf(diagram, end)
        return connect(staged, diagram, end)
    }

    private fun targetOf(diagram: CircuitDiagram, endpoint: CircuitEndpoint): CircuitSnap? {
        val label = when (endpoint) {
            is CircuitEndpoint.Pin -> diagram.components[endpoint.componentId]?.let { part ->
                "${part.reference.ifBlank { part.kind.label }} · ${part.kind.pinName(endpoint.index)}"
            } ?: return null
            is CircuitEndpoint.Junction -> "Junction"
            is CircuitEndpoint.Free -> return null
        }
        return diagram.position(endpoint)?.let { CircuitSnap(it, label) }
    }

    private fun connect(staged: WireDraft, diagram: CircuitDiagram, end: CircuitEndpoint): CircuitDiagram? {
        val start = staged.wire.start
        if (start == end || diagram.position(start) == diagram.position(end)) return null
        return diagram.copy(wires = diagram.wires + (staged.id to staged.wire.copy(end = end, bends = staged.waypoints)))
    }

    private fun buildAction(page: Int, diagram: CircuitDiagram, point: CircuitPoint, radius: Float): Action {
        val picked = selection?.takeIf { it.page == page && !it.component }
        if (picked != null) {
            val wire = diagram.wires[picked.id]
            if (wire != null) {
                val handle = listOf(wire.start, wire.end).withIndex().mapNotNull { (i, endpoint) ->
                    diagram.position(endpoint)?.distance(point)?.let { i to it }
                }.minByOrNull { it.second }?.takeIf { it.second <= radius }
                if (handle != null) {
                    val start = handle.first == 0
                    val endpoint = if (start) wire.start else wire.end
                    return if (endpoint is CircuitEndpoint.Junction) Action.MoveJunction(endpoint.id)
                        else Action.Reconnect(picked.id, start)
                }
                val path = diagram.route(picked.id)
                val vertex = (1 until path.lastIndex).minByOrNull { path[it].distance(point) }
                    ?.takeIf { path[it].distance(point) <= radius * .7f }
                if (vertex != null) return Action.MoveBend(picked.id, vertex)
            }
        }
        return if (terminalAt(diagram, point, radius) != null) Action.Wire
        else select(page, diagram, point, radius)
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
        snapTarget = CircuitSnap(inline.position, "Insert in wire")
        val before = route.subList(1, hit.segment + 1)
        val after = route.subList(hit.segment + 1, route.lastIndex)
        return placed.copy(
            components = placed.components + (id to inline),
            wires = diagram.wires + mapOf(
                hit.id to wire.copy(end = CircuitEndpoint.Pin(id, 0), bends = before),
                "$id:series" to wire.copy(start = CircuitEndpoint.Pin(id, 1), bends = after)
            )
        ).placeSplitLabel(diagram, hit.id, "$id:series")
    }

    /** Middle of a part, then its label, then a wire's end, then the rest of the part, then a wire. */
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

    private fun terminalAt(diagram: CircuitDiagram, point: CircuitPoint, radius: Float): CircuitEndpoint? {
        val terminals = sequence {
            for ((partId, part) in diagram.components) {
                for (index in part.kind.pins.indices) yield(CircuitEndpoint.Pin(partId, index))
            }
            for (junctionId in diagram.junctions.keys) yield(CircuitEndpoint.Junction(junctionId))
        }
        return terminals.mapNotNull { endpoint ->
            diagram.position(endpoint)?.let { endpoint to it.distance(point) }
        }.filter { it.second <= radius }.minByOrNull { it.second }?.first
    }

    private fun attach(diagram: CircuitDiagram, point: CircuitPoint, radius: Float, id: String,
                       except: String? = null): Pair<CircuitDiagram, CircuitEndpoint> {
        terminalAt(diagram, point, radius)?.let { return diagram to it }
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
