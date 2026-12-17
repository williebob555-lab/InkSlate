package com.inkslate.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Page-space geometry. Keep line direction for asymmetric ends and normalise only closed shapes. */
class ShapeDraft(
    val kind: Stamps.Kind, val ax: Float, val ay: Float,
    x: Float, y: Float, snap: Boolean
) {
    private val line = kind == Stamps.Kind.LINE
    init { require(kind.isShape) }
    private val end = if (snap) Stroke.snapShape(
        if (line) Stroke.Kind.LINE else Stroke.Kind.RECT, ax, ay, x, y
    ) else x to y
    val bounds = Box(min(ax, end.first), min(ay, end.second), max(ax, end.first), max(ay, end.second))
    val size = if (line) hypot(bounds.width, bounds.height) else bounds.width
    val height = if (line) 0f else bounds.height
    // The input layer already applied screen-space touch slop. Never turn a collapsed drag into a tap.
    val valid = size.isFinite() && height.isFinite() && size > 0f && (line || height > 0f)

    fun build(page: Int, options: Stamps.StampOptions, group: String? = null, nextId: () -> String): List<Stroke> =
        when {
            !valid -> emptyList()
            line -> Stamps.buildLine(kind, ax, ay, end.first, end.second, page, options, group, nextId)
            else -> Stamps.build(kind, bounds, page, options, group, nextId)
        }

    companion object {
        /** Resize the geometry alone. Transforming the entire stroke also scales its pen weight. */
        fun resize(shape: Stroke, left: Boolean, top: Boolean, x: Float?, y: Float?, snap: Boolean): Stroke {
            val b = shape.rectBox()
            val draft = ShapeDraft(
                if (shape.kind == Stroke.Kind.RECT) Stamps.Kind.BOX else Stamps.Kind.OVAL,
                if (left) b.right else b.left, if (top) b.bottom else b.top,
                x ?: if (left) b.left else b.right, y ?: if (top) b.top else b.bottom,
                snap && x != null && y != null
            )
            if (!draft.valid) return shape
            val box = draft.bounds
            return shape.copy(points = listOf(
                shape.points.first().copy(x = box.left, y = box.top),
                shape.points.last().copy(x = box.right, y = box.bottom)
            ), updatedUtc = System.currentTimeMillis())
        }

        fun tapHeight(kind: Stamps.Kind, options: Stamps.StampOptions, width: Float, snap: Boolean): Float =
            when {
                snap && (kind == Stamps.Kind.BOX || kind == Stamps.Kind.OVAL) -> width
                options.size > 0f && options.shapeHeight > 0f -> options.shapeHeight
                else -> width / Stamps.aspectFor(kind, options)
            }
    }
}
