package com.inkslate.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Render/export geometry. Circuit objects are edited through [CircuitDiagram].
 *
 * Freehand ink is smoothed through its points, which rounds every corner, so wires and symbols are
 * straight LINE segments: corners stay sharp on screen, on the desktop and in the PDF. Where a wire
 * crosses an earlier one without joining it, it hops over in a small arc; a joint gets a dot.
 */
fun CircuitDiagram.asInk(page: Int, style: DesignConfig.Circuit = DesignConfig.current.circuit): List<Stroke> = buildList {
    fun segment(id: String, a: CircuitPoint, b: CircuitPoint, color: Int, width: Float) {
        if (a == b) return
        add(Stroke(
            id = "circuit:$id",
            kind = Stroke.Kind.LINE,
            color = color,
            baseWidth = width,
            points = listOf(InkPoint(a.x, a.y, width), InkPoint(b.x, b.y, width)),
            pageIndex = page
        ))
    }
    fun dot(id: String, point: CircuitPoint, color: Int, width: Float) {
        val size = maxOf(style.junctionDotPt, width * 3f)
        add(Stroke(
            id = "circuit:$id", kind = Stroke.Kind.FREEHAND, color = color, baseWidth = size,
            points = listOf(InkPoint(point.x, point.y, size)), pageIndex = page
        ))
    }
    fun text(id: String, at: CircuitPoint, label: String, color: Int) = add(Stroke(
        id = "circuit:label:$id", kind = Stroke.Kind.TEXT, color = color, baseWidth = 1f,
        points = listOf(InkPoint(at.x, at.y, 0f)), text = label, textSize = style.labelSizePt,
        padding = 0f, pageIndex = page
    ))

    val order = wires.keys.sorted()
    val routes = order.associateWith { route(it) }
    for ((rank, id) in order.withIndex()) {
        val wire = wires.getValue(id)
        val color = wire.color ?: Stamps.INK
        val width = wire.width ?: style.lineWidthPt
        val route = routes.getValue(id)
        val earlier = order.subList(0, rank).map { routes.getValue(it) }
        for (i in 0 until route.lastIndex) {
            val a = route[i]
            val b = route[i + 1]
            val length = hypot(b.x - a.x, b.y - a.y)
            if (length == 0f) continue
            val radius = style.hopRadiusPt
            val hops = earlier.flatMap { other -> (0 until other.lastIndex).mapNotNull { j -> crossing(a, b, other[j], other[j + 1]) } }
                .filter { t -> t * length > radius + .5f && (1 - t) * length > radius + .5f }
                .sorted()
                .fold(emptyList<Float>()) { kept, t -> if (kept.isNotEmpty() && (t - kept.last()) * length < radius * 2.5f) kept else kept + t }
            // Segment ids carry no colon of their own, so the wire's id is everything after the first one.
            if (hops.isEmpty()) { segment("wire:$i:$id", a, b, color, width); continue }
            val ux = (b.x - a.x) / length
            val uy = (b.y - a.y) / length
            // The hop bulges up, or left on an upright wire.
            var nx = -uy
            var ny = ux
            if (ny > 0f || (ny == 0f && nx > 0f)) { nx = -nx; ny = -ny }
            var from = a
            var piece = 0
            for (t in hops) {
                val cx = a.x + (b.x - a.x) * t
                val cy = a.y + (b.y - a.y) * t
                val before = CircuitPoint(cx - ux * radius, cy - uy * radius)
                segment("wire:$i.${piece++}:$id", from, before, color, width)
                var last = before
                for (step in 1..8) {
                    val angle = PI - PI * step / 8
                    val next = CircuitPoint(
                        (cx + ux * radius * cos(angle) + nx * radius * sin(angle)).toFloat(),
                        (cy + uy * radius * cos(angle) + ny * radius * sin(angle)).toFloat()
                    )
                    segment("wire:$i.${piece++}:$id", last, next, color, width)
                    last = next
                }
                from = last
            }
            segment("wire:$i.${piece}:$id", from, b, color, width)
        }
        if (wire.hasLabel) wireLabelOrigin(id)?.let { text("wire:$id", it, wire.value.trim(), color) }
    }
    // A dot marks a branch: three or more wire ends at a junction, or two at a pin that already has its part.
    fun endColor(endpoint: CircuitEndpoint) = wires.values.firstOrNull { it.start == endpoint || it.end == endpoint }
    for ((id, point) in junctions.toSortedMap()) {
        val endpoint = CircuitEndpoint.Junction(id)
        if (wireEndsAt(endpoint) >= 3) {
            val wire = endColor(endpoint)
            dot("junction:$id", point, wire?.color ?: Stamps.INK, wire?.width ?: style.lineWidthPt)
        }
    }
    for ((id, component) in components.toSortedMap()) {
        for (index in component.kind.pins.indices) {
            val endpoint = CircuitEndpoint.Pin(id, index)
            if (wireEndsAt(endpoint) >= 2) {
                val wire = endColor(endpoint)
                component.pin(index)?.let { dot("junction:$id:$index", it, wire?.color ?: Stamps.INK, wire?.width ?: style.lineWidthPt) }
            }
        }
    }
    for ((id, component) in components.toSortedMap()) {
        val color = component.color ?: Stamps.INK
        val width = component.width ?: style.lineWidthPt
        component.symbolPaths().forEachIndexed { index, path ->
            for (i in 0 until path.lastIndex) segment("symbol:$id:$index:$i", path[i], path[i + 1], color, width)
        }
        val label = component.label
        if (label.isNotEmpty()) text(id, component.labelOrigin(), label, color)
    }
}

/** Where segment a-b properly crosses segment c-d, as a fraction along a-b; null if it does not. */
private fun crossing(a: CircuitPoint, b: CircuitPoint, c: CircuitPoint, d: CircuitPoint): Float? {
    val rx = b.x - a.x; val ry = b.y - a.y
    val sx = d.x - c.x; val sy = d.y - c.y
    val denominator = rx * sy - ry * sx
    if (abs(denominator) < 1e-4f) return null
    val qx = c.x - a.x; val qy = c.y - a.y
    val t = (qx * sy - qy * sx) / denominator
    val u = (qx * ry - qy * rx) / denominator
    val margin = .001f
    return if (t > margin && t < 1 - margin && u > margin && u < 1 - margin) t else null
}

/**
 * The circuit line width for a pen width: the middle stop of the pen's width ladder draws the
 * design's [DesignConfig.Circuit.lineWidthPt], and other stops scale from it, kept between a
 * quarter and four times that so symbols stay readable.
 */
fun circuitWidthFor(penWidth: Float, style: DesignConfig.Circuit = DesignConfig.current.circuit): Float {
    val middle = Palette.WIDTHS[Palette.WIDTHS.size / 2]
    return (style.lineWidthPt * penWidth / middle).coerceIn(style.lineWidthPt / 4f, style.lineWidthPt * 4f)
}
