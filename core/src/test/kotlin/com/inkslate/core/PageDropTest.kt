package com.inkslate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageDropTest {
    private val pages = listOf(
        0 to Box(0f, 0f, 600f, 800f),
        1 to Box(0f, 826f, 600f, 1626f)
    )

    private fun at(x: Float, y: Float) = Box(x - 20f, y - 10f, x + 20f, y + 10f)

    @Test fun `stays on the page its middle is over`() {
        assertEquals(PageDrop.Landing(0, 0f, 0f), PageDrop.landing(at(300f, 795f), pages))
        assertEquals(PageDrop.Landing(1, 0f, 0f), PageDrop.landing(at(300f, 900f), pages))
    }

    @Test fun `a drop in the gap goes to the nearest page and back onto its paper`() {
        assertEquals(PageDrop.Landing(0, 0f, -5f), PageDrop.landing(at(300f, 805f), pages))
        assertEquals(PageDrop.Landing(1, 0f, 6f), PageDrop.landing(at(300f, 820f), pages))
    }

    @Test fun `a drop off the side is brought back to the edge`() {
        assertEquals(PageDrop.Landing(1, -100f, 0f), PageDrop.landing(at(700f, 1000f), pages))
    }

    @Test fun `no pages is no landing`() = assertNull(PageDrop.landing(at(0f, 0f), emptyList()))

    @Test fun `scrolls only near an end and faster closer to it`() {
        fun v(at: Float) = PageDrop.edgeScroll(at, 1000f, 100f, 20f)
        assertEquals(0f, v(500f), 0f)
        assertEquals(0f, v(101f), 0f)
        assertTrue(v(10f) > v(60f) && v(60f) > 0f)
        assertTrue(v(990f) < v(940f) && v(940f) < 0f)
        assertEquals(20f, v(-50f), 0f)
        assertEquals(-20f, v(1200f), 0f)
        // Too small a window to have a middle: nothing scrolls by itself.
        assertEquals(0f, PageDrop.edgeScroll(10f, 250f, 100f, 20f), 0f)
    }

    @Test fun `what is carried stays in view when the pointer leaves it`() {
        fun v(at: Float, from: Float = 500f) = PageDrop.heldInView(at, from, 1000f, 30f)
        assertEquals(640f, v(640f), 0f)
        assertEquals(970f, v(1300f), 0f)
        assertEquals(30f, v(-200f), 0f)
        // Picked up closer to the end than that: it stays put rather than jumping inwards.
        assertEquals(990f, v(990f, from = 990f), 0f)
        assertEquals(990f, v(1300f, from = 990f), 0f)
    }
}
