package com.inkslate

import com.inkslate.pdf.PngPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PngPagesTest {
    @Test fun `a letter page comes out print sharp`() {
        assertEquals(1700, PngPages.widthPx(612f, 792f))
    }

    @Test fun `a sprawling whiteboard is held to the longest side`() {
        val w = PngPages.widthPx(3000f, 9000f)
        assertTrue(w * 3 <= PngPages.MAX_SIDE_PX)
        assertEquals(PngPages.MAX_SIDE_PX, PngPages.widthPx(20000f, 4000f))
    }

    @Test fun `one page keeps the plain name and several carry their page numbers`() {
        assertEquals("Lab 3.png", PngPages.nameFor("Lab 3", 1, 7))
        assertEquals("Lab 3 p7.png", PngPages.nameFor("Lab 3", 2, 7))
    }
}
