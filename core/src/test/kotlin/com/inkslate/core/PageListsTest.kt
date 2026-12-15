package com.inkslate.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PageListsTest {
    @Test fun `a list opens just above the entry the page falls under`() {
        val chapters = listOf(0, 10, 10, 25, -1, 40)
        assertEquals(0, PageLists.startAt(chapters, 0))
        assertEquals("the first of those sharing a page", 0, PageLists.startAt(chapters, 12))
        assertEquals(2, PageLists.startAt(chapters, 39))
        assertEquals(4, PageLists.startAt(chapters, 900))
        assertEquals("nothing before it", 0, PageLists.startAt(listOf(30, 40), 5))
        assertEquals(0, PageLists.startAt(emptyList(), 5))
    }

    @Test fun `thumbnails are drawn outward from the page`() {
        assertEquals(listOf(3, 2, 4, 1, 5, 0), PageLists.outwardFrom(3, 6))
        assertEquals(listOf(0, 1, 2), PageLists.outwardFrom(0, 3))
    }

    @Test fun `a view stays on its page wherever the page goes`() {
        val was = PagePlace(2, 1.5f, 30f, 400f)
        val plan = PagePlan.identity(5)
        assertEquals(was, was.after(plan))
        assertEquals(was.copy(page = 4), was.after(PagePlan.moved(plan, 2, 4)))
        val blank = PlannedPage(source = -1, uid = 99, blankWidth = 612f, blankHeight = 792f)
        assertEquals("pushed along by a page put in before it", was.copy(page = 3), was.after(PagePlan.inserted(plan, 0, listOf(blank))))
        assertEquals("the page after it closes up", was.copy(page = 2), was.after(plan.filter { it.source != 2 }))
        assertEquals("or the one before, at the end", PagePlace(1, 1.5f, 30f, 400f), was.after(plan.filter { it.source < 2 }))
    }
}
