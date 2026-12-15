package com.inkslate.core

/**
 * Which page a dragged selection belongs to when it is let go.
 *
 * A mark is stored against one page, in that page's own coordinates, and is drawn clipped to it.
 * So moving something over a neighbouring page is not only a matter of changing its coordinates:
 * unless its page changes as well, it is clipped away the moment it crosses the edge. Both builds
 * ask here, so a drop means the same thing on each.
 */
object PageDrop {

    /** The page to keep it on, and how far to nudge it in document space so it can be seen there. */
    data class Landing(val page: Int, val dx: Float, val dy: Float)

    /**
     * Where [selection] lands among [pages], both in document space.
     *
     * The page under the middle of the selection takes it, because that is the page most of it is
     * over. Dropped in the gap between pages, or off the side of them all, it goes to the nearest
     * one and is brought back just far enough for its middle to rest on the paper - nothing can be
     * let go of somewhere it cannot be seen or picked up again.
     *
     * Returns null when there are no pages to land on.
     */
    fun landing(selection: Box, pages: List<Pair<Int, Box>>): Landing? {
        val x = selection.centerX
        val y = selection.centerY
        val (index, box) = pages.firstOrNull { it.second.contains(x, y) }
            ?: pages.minByOrNull { distanceSq(it.second, x, y) }
            ?: return null
        return Landing(
            index,
            x.coerceIn(box.left, maxOf(box.left, box.right)) - x,
            y.coerceIn(box.top, maxOf(box.top, box.bottom)) - y
        )
    }

    private fun distanceSq(box: Box, x: Float, y: Float): Float {
        val dx = x - x.coerceIn(box.left, maxOf(box.left, box.right))
        val dy = y - y.coerceIn(box.top, maxOf(box.top, box.bottom))
        return dx * dx + dy * dy
    }

    /**
     * Where something picked up at [from] is held when the pointer is at [at], along a window
     * [size] long.
     *
     * The hand can go past the end of the page area, over the toolbar, and what it carries would
     * go with it and be let go of out of sight. It waits [margin] inside the end instead - or
     * where it was picked up, if that was nearer, so that taking hold of it never makes it jump.
     */
    fun heldInView(at: Float, from: Float, size: Float, margin: Float): Float {
        val low = minOf(margin, from)
        val high = maxOf(size - margin, from)
        return if (low >= high) at else at.coerceIn(low, high)
    }

    /**
     * How far to scroll per frame while something is held at [at] along a window [size] long, so
     * a page that is off screen can be reached without letting go.
     *
     * Zero anywhere but within [band] of an end. Positive moves the document towards the end of
     * the window, which brings earlier pages into view.
     */
    fun edgeScroll(at: Float, size: Float, band: Float, fastest: Float): Float {
        if (size <= band * 3f || band <= 0f) return 0f
        return when {
            at < band -> fastest * ((band - at) / band).coerceIn(0f, 1f)
            at > size - band -> -fastest * ((at - (size - band)) / band).coerceIn(0f, 1f)
            else -> 0f
        }
    }
}
