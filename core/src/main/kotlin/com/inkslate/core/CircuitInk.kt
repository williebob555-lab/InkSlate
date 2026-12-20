package com.inkslate.core

/** Render/export geometry. Circuit objects are edited through [CircuitDiagram]. */
fun CircuitDiagram.asInk(page: Int, style: DesignConfig.Circuit = DesignConfig.current.circuit): List<Stroke> = buildList {
    fun addPath(id: String, path: List<CircuitPoint>, width: Float = style.lineWidthPt) {
        if (path.isEmpty()) return
        add(Stroke(
            id = "circuit:$id",
            kind = Stroke.Kind.FREEHAND,
            color = Stamps.INK,
            baseWidth = width,
            points = path.map { InkPoint(it.x, it.y, width) },
            pageIndex = page
        ))
    }
    for (id in wires.keys.sorted()) addPath("wire:$id", route(id))
    // A dot marks a branch: three or more wire ends at a junction, or two at a pin that already has its part.
    for ((id, point) in junctions.toSortedMap()) {
        if (wireEndsAt(CircuitEndpoint.Junction(id)) >= 3) addPath("junction:$id", listOf(point), style.junctionDotPt)
    }
    for ((id, component) in components.toSortedMap()) {
        for (index in component.kind.pins.indices) {
            if (wireEndsAt(CircuitEndpoint.Pin(id, index)) >= 2) {
                component.pin(index)?.let { addPath("junction:$id:$index", listOf(it), style.junctionDotPt) }
            }
        }
    }
    for ((id, component) in components.toSortedMap()) {
        component.symbolPaths().forEachIndexed { index, path -> addPath("symbol:$id:$index", path) }
        val label = component.label
        if (label.isNotEmpty()) {
            val (x, y) = component.labelOrigin()
            add(Stroke(
                id = "circuit:label:$id",
                kind = Stroke.Kind.TEXT,
                color = Stamps.INK,
                baseWidth = 1f,
                points = listOf(InkPoint(x, y, 0f)),
                text = label,
                textSize = style.labelSizePt,
                padding = 0f,
                pageIndex = page
            ))
        }
    }
}
