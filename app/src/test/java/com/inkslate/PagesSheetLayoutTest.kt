package com.inkslate

import com.inkslate.ui.editor.PAGES_FIXED_ROWS_DP
import com.inkslate.ui.editor.pagesGridHeightDp
import com.inkslate.ui.editor.pagesOptionsMaxHeightDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pages sheet once left "a tiny sliver at the bottom to actually see the pages": canvas paper
 * options, layout chips and a squeezed action row stacked above the grid with no way past them.
 * The grid must keep most of the sheet at every screen size, with the options shut or open.
 */
class PagesSheetLayoutTest {
    /** Width x height in dp: phones, tablets (the SM-X610 among them) and laptops, both ways up. */
    private val screens = listOf(
        360f to 640f, 640f to 360f,     // small phone
        412f to 915f, 915f to 412f,     // phone
        600f to 960f, 960f to 600f,     // small tablet
        800f to 1280f, 1280f to 800f,   // SM-X610
        1024f to 1366f, 1366f to 1024f, // large tablet
        1280f to 720f, 1920f to 1080f   // laptop, short and full HD
    )

    /** What the navigator leaves its body: 88% of the screen, less its tab row and divider. */
    private fun available(heightDp: Float) = heightDp * .88f - 49f

    @Test fun `the pages get the whole sheet below the two fixed rows when options are shut`() {
        for ((w, h) in screens) {
            val a = available(h)
            assertEquals("$w x $h", a - PAGES_FIXED_ROWS_DP, pagesGridHeightDp(a, null), .001f)
        }
    }

    @Test fun `open options never take more than a third of what the pages could have`() {
        for ((w, h) in screens) {
            val a = available(h)
            // Canvas paper options with every row out are far taller than any of these screens.
            val grid = pagesGridHeightDp(a, 2000f)
            val room = a - PAGES_FIXED_ROWS_DP
            assertTrue("$w x $h: grid $grid of $room", grid >= room * 2f / 3f - .001f)
            assertTrue("$w x $h: options cap", pagesOptionsMaxHeightDp(a) <= room / 3f + .001f)
            // The pages still show at least one whole row of thumbnails (118 dp wide, ~1.3 tall)
            // anywhere taller than a landscape phone.
            if (h >= 600f) assertTrue("$w x $h: grid $grid", grid >= 160f)
        }
    }
}
