package com.inkslate.core

/** Where lists of a document's places open: at the page being read, not back at the beginning. */
object PageLists {

    /**
     * The entry to have at the top of a contents or bookmark list whose entries are on [pages].
     *
     * That is the one before the entry [current] falls under, so it is plain there is more above.
     * Entries with no page, below zero, are passed over.
     */
    fun startAt(pages: List<Int>, current: Int): Int {
        val under = pages.filter { it in 0..current }.maxOrNull() ?: return 0
        return (pages.indexOf(under) - 1).coerceAtLeast(0)
    }

    /** Every page of [count], nearest to [current] first: what is on screen is drawn first. */
    fun outwardFrom(current: Int, count: Int): List<Int> = (0 until count).sortedBy { kotlin.math.abs(it - current) }
}

/**
 * Where a view was looking, held to a page rather than to the document: the zoom, and how far the
 * corner of the view was from the corner of [page]. It survives the pages being put in another order.
 */
data class PagePlace(val page: Int, val scale: Float, val dx: Float, val dy: Float) {
    /** The same place once [plan] is carried out. A page that is gone leaves the one that closed up on it. */
    fun after(plan: List<PlannedPage>): PagePlace {
        val at = plan.indexOfFirst { !it.isNew && it.source == page }
        if (at >= 0) return copy(page = at)
        val next = plan.withIndex().filter { !it.value.isNew && it.value.source > page }.minByOrNull { it.value.source }?.index
        val before = plan.withIndex().filter { !it.value.isNew && it.value.source < page }.maxByOrNull { it.value.source }?.index
        return copy(page = next ?: before ?: 0)
    }
}
