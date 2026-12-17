package com.inkslate.core

import kotlin.math.hypot

/** The eight resize handles, clockwise from the top-left. */
enum class ResizeHandle(val fx: Float, val fy: Float) {
    TOP_LEFT(0f, 0f), TOP(0.5f, 0f), TOP_RIGHT(1f, 0f), RIGHT(1f, 0.5f),
    BOTTOM_RIGHT(1f, 1f), BOTTOM(0.5f, 1f), BOTTOM_LEFT(0f, 1f), LEFT(0f, 0.5f);

    fun x(b: Box) = b.left + b.width * fx
    fun y(b: Box) = b.top + b.height * fy

    /** The point that stays put while this handle is dragged. */
    fun anchorX(b: Box) = b.left + b.width * (1f - fx)
    fun anchorY(b: Box) = b.top + b.height * (1f - fy)

    val scalesX: Boolean get() = fx != 0.5f
    val scalesY: Boolean get() = fy != 0.5f

    companion object {
        val corners = entries.filter { it.scalesX && it.scalesY }

        /** Small selections have overlapping touch targets. Choose the closest visible handle. */
        fun nearest(b: Box, x: Float, y: Float, radius: Float, edges: Boolean = true): ResizeHandle? {
            fun distance(h: ResizeHandle) = hypot(h.x(b) - x, h.y(b) - y)
            return (if (edges) entries else corners).minByOrNull(::distance)?.takeIf { distance(it) <= radius }
        }

        fun lineEnd(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float, radius: Float): Int? {
            val first = hypot(x - ax, y - ay)
            val last = hypot(x - bx, y - by)
            if (minOf(first, last) > radius) return null
            return if (first <= last) 0 else 1
        }
    }
}
