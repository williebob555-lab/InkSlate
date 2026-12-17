package com.inkslate.core

import kotlin.math.floor
import java.util.concurrent.CancellationException

/** Spatial metadata only: querying a region never builds drawing geometry. */
class StrokeRegions(
    strokes: List<Stroke>,
    private val cellSize: Float = 256f,
    private val cancelled: () -> Boolean = { false }
) {
    private val marks = strokes.toList()
    private val bounds = ArrayList<Box>(marks.size)
    private val baseIndexById = marks.mapIndexed { index, stroke -> stroke.id to index }.toMap()
    private var currentMarks: List<Stroke> = marks
    // Built on the first refresh and then kept up to date edit by edit, never rebuilt whole.
    private var currentById: HashMap<String, Stroke>? = null
    private var currentOrder: HashMap<String, Int> = HashMap()
    /** Ids that differ from the base index: replaced, new, or gone. */
    private val overriddenIds = HashSet<String>()
    /** Bounds of the strokes now present that the base index does not hold as they are. */
    private val overrideBoundsById = LinkedHashMap<String, Box>()
    private val cells = HashMap<Pair<Int, Int>, MutableList<Int>>()
    private val oversized = ArrayList<Int>()
    // The unedited index already stores cell entries in paint order. Deduplicate by
    // position, avoiding a string hash set, map lookups and a sort on each pan frame.
    private val candidates = java.util.BitSet()
    // Pen samples normally reuse the same viewport. Retain a few recent views for quick jumps.
    private val views = object : LinkedHashMap<Box, List<Stroke>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Box, List<Stroke>>) = size > 128
    }

    init {
        require(cellSize > 0f && cellSize.isFinite())
        marks.forEachIndexed { index, mark ->
            if (index and 63 == 0 && cancelled()) throw CancellationException("spatial index superseded")
            bounds.add(mark.boundsBox().expanded(mark.baseWidth + 2f + mark.brush.edgeSoftness * 3f))
        }
        bounds.forEachIndexed { i, b ->
            if (i and 63 == 0 && cancelled()) throw CancellationException("spatial index superseded")
            val x0 = cell(b.left); val x1 = cell(b.right)
            val y0 = cell(b.top); val y1 = cell(b.bottom)
            if (marks[i].kind == Stroke.Kind.TEXT || !finite(b) || (x1.toLong() - x0 + 1) * (y1.toLong() - y0 + 1) !in 1..1024) {
                oversized.add(i)
            } else {
                for (x in x0..x1) for (y in y0..y1) cells.getOrPut(x to y) { ArrayList() }.add(i)
            }
        }
    }

    private fun cell(v: Float) = floor(v / cellSize).toInt()
    private fun finite(b: Box) = b.left.isFinite() && b.top.isFinite() && b.right.isFinite() && b.bottom.isFinite()

    /**
     * Update a mostly unchanged page without recalculating bounds for every old stroke.
     *
     * A dense notebook normally changes by one stroke at a time. Rebuilding the complete spatial
     * index after each pen-up made editing cost grow with the whole notebook. The immutable base
     * index remains useful; only new, replaced, and removed ids are kept as an overlay.
     *
     * Returns the number of objects that differ from the base index. A caller may use that to
     * compact a very old overlay in the background, but ordinary writing needs no rebuild.
     */
    @Synchronized
    fun refresh(strokes: List<Stroke>): Int {
        val next = strokes.toList()
        val byId = currentById ?: HashMap<String, Stroke>(currentMarks.size * 4 / 3 + 1).also { map ->
            currentMarks.forEachIndexed { index, stroke ->
                map[stroke.id] = stroke
                currentOrder[stroke.id] = index
            }
            currentById = map
        }
        val previous = currentMarks
        // What changed is almost always a short stretch - a stroke written at the end, one erased
        // near it. Everything before and after that stretch is the very same objects in the same
        // places, so only the stretch is looked at. This was a full pass building two maps of the
        // whole page after every pen-up: 38ms on the tablet for an 8,000-mark page.
        var head = 0
        val shortest = minOf(previous.size, next.size)
        while (head < shortest && previous[head] === next[head]) head++
        var tail = 0
        while (tail < shortest - head &&
            previous[previous.size - 1 - tail] === next[next.size - 1 - tail]
        ) tail++

        val touched = HashSet<String>()
        for (i in head until previous.size - tail) {
            val stroke = previous[i]
            touched += stroke.id
            if (byId[stroke.id] === stroke) {
                byId.remove(stroke.id)
                currentOrder.remove(stroke.id)
                overrideBoundsById.remove(stroke.id)
            }
        }
        for (i in head until next.size - tail) {
            val stroke = next[i]
            touched += stroke.id
            byId[stroke.id] = stroke
            currentOrder[stroke.id] = i
            if (baseIndexById[stroke.id]?.let { marks[it] } !== stroke) {
                overrideBoundsById[stroke.id] = stroke.boundsBox()
                    .expanded(stroke.baseWidth + 2f + stroke.brush.edgeSoftness * 3f)
            } else {
                overrideBoundsById.remove(stroke.id)
            }
        }
        // The stretch changed length, so everything after it moved along.
        if (previous.size != next.size) {
            for (i in next.size - tail until next.size) currentOrder[next[i].id] = i
        }
        for (id in touched) {
            val differs = overrideBoundsById.containsKey(id) ||
                (baseIndexById.containsKey(id) && !byId.containsKey(id))
            if (differs) overriddenIds += id else overriddenIds -= id
        }

        currentMarks = next
        if (touched.isNotEmpty()) views.clear()
        return overriddenIds.size
    }

    /** Original order is preserved for alpha blending, with cross-cell marks returned once. */
    @Synchronized
    fun query(region: Box): List<Stroke> {
        views[region]?.let { return it }
        val x0 = cell(region.left); val x1 = cell(region.right)
        val y0 = cell(region.top); val y1 = cell(region.bottom)
        val count = (x1.toLong() - x0 + 1) * (y1.toLong() - y0 + 1)
        if (!finite(region) || count !in 1..4096) return currentMarks
        if (currentById == null && baseIndexById.size == marks.size) {
            candidates.clear()
            oversized.forEach { candidates.set(it) }
            for (x in x0..x1) for (y in y0..y1) cells[x to y]?.forEach { candidates.set(it) }
            val result = ArrayList<Stroke>()
            var i = candidates.nextSetBit(0)
            while (i >= 0) {
                val b = bounds[i]
                if (marks[i].kind == Stroke.Kind.TEXT || !finite(b) ||
                    (b.right >= region.left && b.left <= region.right &&
                        b.bottom >= region.top && b.top <= region.bottom)
                ) result.add(marks[i])
                i = candidates.nextSetBit(i + 1)
            }
            views[region] = result
            return result
        }
        val candidateIds = HashSet<String>()
        fun addBase(index: Int) {
            val stroke = marks[index]
            if (stroke.id !in overriddenIds) candidateIds += stroke.id
        }
        oversized.forEach(::addBase)
        for (x in x0..x1) for (y in y0..y1) cells[x to y]?.forEach(::addBase)
        for ((id, b) in overrideBoundsById) {
            val stroke = currentById?.get(id) ?: continue
            if (stroke.kind == Stroke.Kind.TEXT || !finite(b) ||
                (b.right >= region.left && b.left <= region.right &&
                    b.bottom >= region.top && b.top <= region.bottom)
            ) candidateIds += id
        }
        return candidateIds.mapNotNull { id ->
            currentById?.get(id) ?: baseIndexById[id]?.let { marks[it] }
        }
            .sortedBy { currentOrder[it.id] ?: Int.MAX_VALUE }
            .filter { stroke ->
                val b = overrideBoundsById[stroke.id]
                    ?: baseIndexById[stroke.id]?.let { bounds[it] }
                    ?: return@filter true
                stroke.kind == Stroke.Kind.TEXT || !finite(b) ||
                    (b.right >= region.left && b.left <= region.right &&
                        b.bottom >= region.top && b.top <= region.bottom)
            }
            .also { views[region] = it }
    }
}
