package com.inkslate.core

import com.inkslate.core.Stamps.Kind
import com.inkslate.core.Stamps.StampOptions
import kotlin.math.*

/** Each gesture works from its original box, so repeated samples cannot accumulate rounding drift. */
class StampHandles private constructor(
    private val tag: StampTag, private val kind: Kind, private val box: Box,
    private val page: Int, private val layers: Int
) {
    data class Point(val x: Float, val y: Float)
    private val o = Stamps.sanitise(kind, tag.options)
    private val side = min(box.width, box.height)
    private fun point(x: Float, y: Float) = Point(box.left + x * box.width, box.top + y * box.height)
    private val pivot = point(.15f, .85f)
    private fun arm(degrees: Float): Point {
        val a = Math.toRadians(-degrees.toDouble())
        return Point(pivot.x + cos(a).toFloat() * side * .82f, pivot.y + sin(a).toFloat() * side * .82f)
    }
    val points: List<Point> = when (kind) {
        Kind.TRIANGLE -> if (o.vertices.isEmpty()) listOf(
            point(if (o.variant == 0) .5f else 0f, 0f), point(0f, 1f), point(1f, 1f)
        ) else o.vertices.chunked(2).map { point(it[0], it[1]) }
        Kind.CUBE -> listOf(Point(box.right - side * o.cubeDepth, box.top + side * o.cubeDepth))
        Kind.ANGLE -> listOf(pivot, arm(o.baseDegrees), arm(o.baseDegrees + degrees(o)))
        else -> listOf(point(
            (-o.rangeFrom / (o.rangeTo - o.rangeFrom)).coerceIn(0f, 1f),
            (o.yTo / (o.yTo - o.yFrom)).coerceIn(0f, 1f)
        ))
    }

    fun hit(x: Float, y: Float, radius: Float): Int? =
        points.indices.minByOrNull { hypot(points[it].x - x, points[it].y - y) }
            ?.takeIf { hypot(points[it].x - x, points[it].y - y) <= radius }

    fun drag(index: Int, x: Float, y: Float, nextId: () -> String): List<Stroke>? {
        if (index !in points.indices || !x.isFinite() || !y.isFinite()) return null
        var target = box
        val options = when (kind) {
            Kind.CUBE -> o.copy(cubeDepth = ((box.right - x + y - box.top) / (2 * side)).coerceIn(.05f, .75f))
            Kind.TRIANGLE -> {
                val pts = points.toMutableList().apply { set(index, Point(x, y)) }
                target = Box(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })
                if (target.width < .01f || target.height < .01f) return null
                o.copy(vertices = pts.flatMap { listOf((it.x - target.left) / target.width, (it.y - target.top) / target.height) })
            }
            Kind.ANGLE -> if (index == 0) {
                target = box.offset(x - pivot.x, y - pivot.y)
                o
            } else {
                val a = Math.toDegrees(atan2((pivot.y - y).toDouble(), (x - pivot.x).toDouble())).toFloat()
                val base = if (index == 1) a else o.baseDegrees
                val end = if (index == 1) o.baseDegrees + degrees(o) else a
                o.copy(baseDegrees = base, angleDegrees = ((end - base + 720f) % 360f).roundToInt().toFloat())
            }
            else -> {
                val dx = o.rangeTo - o.rangeFrom
                val dy = o.yTo - o.yFrom
                val from = -dx * ((x - box.left) / box.width).coerceIn(0f, 1f)
                val low = -dy * ((box.bottom - y) / box.height).coerceIn(0f, 1f)
                o.copy(rangeFrom = from, rangeTo = from + dx, yFrom = low, yTo = low + dy)
            }
        }
        return Stamps.build(kind, target, page, options, tag.group, nextId)
            .map { it.copy(layerMask = layers) }.ifEmpty { null }
    }

    companion object {
        fun degrees(o: StampOptions) = o.angleDegrees ?: when (o.variant) {
            0 -> 45f
            1 -> 90f
            2 -> 130f
            else -> 290f
        }

        fun of(selection: Collection<Stroke>): StampHandles? {
            val tag = Stamps.stampOf(selection) ?: return null
            val kind = Stamps.kindOf(tag) ?: return null
            when (kind) {
                Kind.TRIANGLE, Kind.CUBE, Kind.ANGLE, Kind.AXES, Kind.COORD_GRID -> Unit
                Kind.PLOT, Kind.SINE, Kind.PROJECTILE -> if (tag.options.fitAxes || !tag.options.showAxes) return null
                else -> return null
            }
            val first = selection.first()
            if (selection.any { it.rotation != 0f || it.layerMask != first.layerMask }) return null
            val b = Stamps.currentBox(tag, selection) ?: return null
            if (b.width <= 0f || b.height <= 0f) return null
            return StampHandles(tag, kind, b, first.pageIndex, first.layerMask)
        }
    }
}
