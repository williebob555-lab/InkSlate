package com.inkslate

import com.inkslate.ui.tabIslandMaxWidthDp
import com.inkslate.ui.compactActionIslandWidthDp
import com.inkslate.core.DesignConfig
import com.inkslate.editor.toolCarouselLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceLayoutBudgetTest {
    @Test fun `portrait top islands do not overlap`() {
        val width = 320f
        val actions = compactActionIslandWidthDp(width)
        val tabs = tabIslandMaxWidthDp(width, actions, fullscreenControl = true)
        val occupied = 38f + 5f + tabs + 8f + actions + 43f
        assertTrue("top islands must fit within the viewport", occupied <= width)
        // Automatic saving frees the former Save button's 40 dp for tabs.
        assertEquals(180f, tabs, .001f)
    }

    @Test fun `very narrow layout preserves controls and scrolls tab contents`() {
        val width = 280f
        val actions = compactActionIslandWidthDp(width)
        val tabs = tabIslandMaxWidthDp(width, actions, fullscreenControl = true)
        val occupied = 38f + 5f + tabs + 8f + actions + 43f
        assertEquals(140f, tabs, .001f)
        assertTrue(occupied <= width)
    }

    @Test fun `tablet carousel takes about a third and leaves the colour strip most of the toolbar`() {
        val layout = toolCarouselLayout(1460f, 900f, 1f, DesignConfig.Carousel(), DesignConfig.Mixer())
        assertTrue(!layout.stacked)
        assertTrue(layout.widthDp in 1460f * .35f..1460f * .40f)
    }

    @Test fun `portrait carousel stays beside the pens with fingertip sized channels`() {
        val layout = toolCarouselLayout(800f, 1280f, 1f, DesignConfig.Carousel(), DesignConfig.Mixer())
        assertTrue(!layout.stacked)
        assertTrue(layout.widthDp / 3f >= 70f)
        assertTrue(layout.widthDp < 800f * .40f)
    }
}
