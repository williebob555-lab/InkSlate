package com.inkslate.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkslate.core.Stroke
import kotlin.math.abs

/** One immutable selection. Page location, edit IDs and stamp group IDs change on paste. */
class InkClip internal constructor(val strokes: List<Stroke>) {
    val bounds = strokes.map { it.boundsBox() }.reduce { a, b -> a.union(b) }
    val paintOrder = strokes.sortedBy { !it.isHighlighter }

    internal fun matches(other: InkClip): Boolean {
        if (strokes.size != other.strokes.size) return false
        val dx = bounds.left - other.bounds.left
        val dy = bounds.top - other.bounds.top
        val groups = mutableMapOf<String, String>()
        for (i in strokes.indices) {
            val a = strokes[i]
            val b = other.strokes[i]
            if (a.points.size != b.points.size) return false
            val stamp = b.stamp?.let {
                val group = a.stamp?.group ?: return false
                if (groups.getOrPut(it.group) { group } != group) return false
                it.copy(group = group)
            }
            if (a != b.copy(id = a.id, pageIndex = a.pageIndex, updatedUtc = a.updatedUtc,
                    layerMask = a.layerMask, points = a.points, stamp = stamp)) return false
            for (j in a.points.indices) {
                val p = a.points[j]
                val q = b.points[j]
                if (abs(p.x - q.x - dx) > .001f || abs(p.y - q.y - dy) > .001f ||
                    abs(p.width - q.width) > .001f) return false
            }
        }
        return groups.values.toSet().size == groups.size
    }
}

/** Like Paste, this history belongs to the running app and is shared across documents. */
object ClipboardHistory {
    private const val LIMIT = 12
    var entries by mutableStateOf<List<InkClip>>(emptyList())
        private set
    val latest get() = entries.firstOrNull()

    fun put(strokes: List<Stroke>) {
        if (strokes.isEmpty()) return
        val next = InkClip(strokes.toList())
        entries = (listOf(next) + entries.filterNot { it.matches(next) }).take(LIMIT)
    }

    fun clear() { entries = emptyList() }
}
