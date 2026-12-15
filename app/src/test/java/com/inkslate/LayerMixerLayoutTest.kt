package com.inkslate

import com.inkslate.editor.layerMixerHeights
import com.inkslate.editor.layerBadge
import com.inkslate.editor.toolCarouselLayout
import com.inkslate.core.DesignConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerMixerLayoutTest {
    @Test fun `the carousel never squeezes the pen controls or its own faders`() {
        val mixer = DesignConfig.Mixer()
        for (screen in listOf(320f, 390f, 600f, 800f, 1024f, 1280f, 1600f)) for (font in listOf(1f, 1.3f)) {
            val layout = toolCarouselLayout(screen, 1000f, font, DesignConfig.Carousel(), mixer)
            val beside = screen - layout.widthDp - 8f
            assertEquals(beside < mixer.minimumPenWidthDp, layout.stacked)
            if (screen <= 600f) assertTrue(layout.stacked)
            if (screen >= 800f) assertTrue(!layout.stacked)
            assertTrue(layout.widthDp >= 3 * (mixer.controlWidthDp * font + 28f) + 8f)
        }
    }

    @Test fun `a short window keeps the carousel beside the tools`() {
        val phone = toolCarouselLayout(640f, 360f, 1f, DesignConfig.Carousel(), DesignConfig.Mixer())
        assertTrue(!phone.stacked)
        assertTrue(640f - phone.widthDp - 8f >= 220f)
    }

    @Test fun `the layers tab speaks up only when writing is somewhere unusual or unseen`() {
        val full = listOf(1f, 1f, 1f)
        assertEquals(null, layerBadge(1, 1, full))
        assertEquals(null, layerBadge(7, 1, full))
        assertEquals(2, layerBadge(3, 2, full)!!.layer)
        assertTrue(!layerBadge(3, 2, full)!!.writingHidden)
        assertTrue("hidden", layerBadge(1, 2, full)!!.writingHidden)
        assertTrue("layer one put away", layerBadge(6, 1, full)!!.writingHidden)
        assertTrue("faded out", layerBadge(1, 1, listOf(0f, 1f, 1f))!!.writingHidden)
    }

    @Test fun `landscape fader uses the entire channel height`() {
        // 128 dp toolbar minus the two 4 dp mixer insets.
        val heights = layerMixerHeights(120f, 24f, 28f)
        assertEquals(120f, heights.fader, .001f)
        assertTrue(heights.visibility < 120f / 4f)
        assertTrue(heights.visibility + 2 * heights.actions <= heights.fader)
    }

    @Test fun `minimum toolbar still has a meaningful fader travel`() {
        val heights = layerMixerHeights(100f, 24f, 28f)
        assertEquals(100f, heights.fader, .001f)
        assertTrue(heights.actions > 0f)
        assertTrue(heights.visibility + 2 * heights.actions <= heights.fader)
    }

    @Test fun `short viewport compresses fixed controls before fader and never overflows`() {
        for (available in listOf(0f, 20f, 40f, 60f, 80f)) {
            val heights = layerMixerHeights(available, 24f, 28f)
            assertTrue(heights.visibility >= 0f && heights.actions >= 0f && heights.fader >= 0f)
            assertEquals(available, heights.fader, .001f)
            assertTrue(heights.visibility + 2 * heights.actions <= available + .001f)
        }
    }
}
