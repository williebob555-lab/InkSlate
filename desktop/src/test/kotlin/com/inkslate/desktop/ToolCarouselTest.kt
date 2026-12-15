package com.inkslate.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.inkslate.core.DesignConfig
import com.inkslate.core.Tool
import com.inkslate.core.StampShelf
import com.inkslate.editor.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class ToolCarouselTest {
    private val shots = File("build/tool-carousel-review").also { it.mkdirs() }
    private fun DesktopComposeUiTest.shot(name: String) {
        waitForIdle()
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(shots, "$name.png"))
    }
    private val sizes = listOf(360 to 640, 640 to 360, 390 to 844, 844 to 390, 600 to 960, 960 to 600,
        800 to 1280, 1280 to 800, 1024 to 1366, 1366 to 1024, 1280 to 720, 1600 to 1000)

    @Test fun `every panel fits the real toolbar at all twelve sizes in both themes`() {
        for ((w, h) in sizes) for (dark in listOf(false, true)) runDesktopComposeUiTest(width = w, height = h) {
            val state = ToolState()
            setContent { InkSlateTheme(dark) {
                CompositionLocalProvider(LocalDensity provides Density(1f, if (w == 600 || w == 1024) 1.3f else 1f)) {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        Spacer(Modifier.weight(1f))
                        ToolBar(state, 0, actions = ToolBarActions(canPaste = true, canUndo = true))
                    }
                }
            } }
            onNodeWithText("More").assertDoesNotExist()
            for (panel in listOf(ToolPanel.BRUSH, ToolPanel.COLORS, ToolPanel.INPUT, ToolPanel.VIEW)) {
                onNodeWithContentDescription(panel.label).performClick()
                waitForIdle()
                assertEquals(panel, state.toolPanel)
                val box = onNodeWithTag("tool-panel-${panel.name.lowercase()}").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue("$panel inside $w x $h: $box", box.left >= 0 && box.right <= w + 1 && box.bottom <= h + 1)
                assertTrue("$panel keeps a usable height in $w x $h: $box", box.height >= 60f)
                if (panel == ToolPanel.COLORS && w >= 600 && h >= 600) {
                    val cells = onAllNodes(SemanticsMatcher("palette") {
                        it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "" }.startsWith("palette-")
                    }, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
                    assertTrue("side by side at $w: $cells", cells.any { a -> cells.any { b -> a.right <= b.left && a.top == b.top } })
                }
                shot("${panel.name.lowercase()}-$w-$h-${if (dark) "dark" else "light"}")
            }
            // Every tool, whole and on screen, with nothing in the toolbar left to scroll.
            for (tool in listOf("Draw", "Marker", "Erase", "Select", "Pan", "Text", "Shapes", "Capture", "Ruler", "Picture", "Paste", "Undo", "Redo")) {
                val at = onNodeWithContentDescription(tool, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue("$tool is whole in $w x $h: $at", at.left >= 0 && at.right <= w && at.bottom <= h && at.width >= 20f)
            }
            onAllNodes(hasScrollAction(), useUnmergedTree = true).assertCountEquals(0)
            val colors = onNodeWithTag("main-colors").fetchSemanticsNode().boundsInRoot
            val pens = onNodeWithTag("saved-pens").fetchSemanticsNode().boundsInRoot
            assertTrue("the saved pens clear the colors in $w x $h: $pens and $colors",
                pens.top >= colors.bottom + 4f || colors.top >= pens.bottom + 4f)
            assertTrue("colors stay inside $w x $h: $colors", colors.right <= w + 1)
            if (h >= 480) onNodeWithContentDescription("More colors", substring = true).assertDoesNotExist()
        }
    }

    @Test fun `narrow tray keeps whole tiles and page arrows beside fixed actions`() {
        for (w in listOf(320, 360, 390)) runDesktopComposeUiTest(width = w, height = 180) {
            var symbols by mutableStateOf(false)
            setContent { InkSlateTheme {
                ShapeTray(StampShelf(), null, "1234567890".repeat(5), symbols, {}, {}, {}, {}, {}, {},
                    { symbols = it }, {}, {}, {})
            } }
            for (kind in listOf("LINE", "BOX", "OVAL")) {
                val tile = onNodeWithTag("shape-$kind").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(48f, tile.width, 1f)
                assertEquals(48f, tile.height, 1f)
                if (kind != "OVAL" && onAllNodesWithTag("shape-" + if (kind == "LINE") "BOX" else "OVAL").fetchSemanticsNodes().isEmpty())
                    onNodeWithContentDescription("More shapes", substring = true).performClick()
            }
            onNodeWithContentDescription("Symbols").performClick()
            onNodeWithContentDescription("Remove the last symbol").assertIsDisplayed()
            onNodeWithContentDescription("More symbols", substring = true).assertIsDisplayed().performClick()
            onNodeWithContentDescription("Close the tray").assertIsDisplayed()
        }
    }

    @Test fun `every palette and setting is reached by turning pages, at the narrowest size`() = runDesktopComposeUiTest(width = 360, height = 640) {
        val state = ToolState().apply { rulerVisible = true }
        setContent { InkSlateTheme { ToolBar(state, 0, actions = ToolBarActions()) } }
        fun seen(prefix: String, names: List<String>, find: (String) -> SemanticsMatcher) {
            val left = names.toMutableSet()
            repeat(12) {
                left.removeAll { onAllNodes(find(it)).fetchSemanticsNodes().isNotEmpty() }
                val turn = onAllNodes(hasContentDescription("More $prefix", substring = true))
                if (turn.fetchSemanticsNodes().isNotEmpty()) turn.onFirst().performClick()
                waitForIdle()
            }
            assertTrue("never shown: $left", left.isEmpty())
        }
        onNodeWithContentDescription("Colors").performClick(); waitForIdle()
        seen("palettes", DesignConfig.current.colors.palettes.map { it.name }) { hasTestTag("palette-$it") }
        onNodeWithContentDescription("Input").performClick(); waitForIdle()
        seen("input settings", listOf("Recenter", "Select by", "Pressure curve", "Snap shapes")) { hasText(it) }
        onNodeWithContentDescription("Brush").performClick(); waitForIdle()
        seen("brushes", com.inkslate.core.BrushType.entries.map { it.label }) { hasText(it) }
    }

    @Test fun `a palette color sets the pen without touching the main row until it is kept`() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val state = ToolState()
        val row = state.swatches()
        setContent { InkSlateTheme { ToolBar(state, 0, actions = ToolBarActions()) } }
        onNodeWithContentDescription("Colors").performClick()
        val palette = DesignConfig.current.colors.palettes.first()
        val hex = palette.colors[1]
        onNodeWithContentDescription("${palette.name} $hex").performClick()
        waitForIdle()
        val color = DesignConfig.argb(hex)
        assertEquals(color, state.active.color)
        assertEquals("the everyday colors stay put", row, state.swatches())
        assertTrue(color in state.paletteColors)
        onNodeWithContentDescription("Keep this color in the main row").performClick()
        waitForIdle()
        assertTrue(color in state.swatches())
        onNodeWithContentDescription("Keep this color in the main row").assertDoesNotExist()
        assertEquals("kept across a restart", listOf(color), ToolState().paletteColors.take(1))
    }

    @Test fun `the open panel is remembered and tools do not change it`() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val state = ToolState()
        setContent { InkSlateTheme { ToolBar(state, 0, actions = ToolBarActions()) } }
        onNodeWithContentDescription("Input").performClick()
        waitForIdle()
        onNodeWithContentDescription("Erase", useUnmergedTree = true).performClick()
        onNodeWithContentDescription("Select", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(Tool.SELECT, state.active.tool)
        assertEquals(ToolPanel.INPUT, state.toolPanel)
        assertEquals(ToolPanel.INPUT, ToolState().toolPanel)
    }

    @Test fun `only a tab changes the panel, and sliders and faders keep their drags`() = runDesktopComposeUiTest(width = 480, height = 130) {
        var panel by mutableStateOf(ToolPanel.BRUSH)
        val levels = mutableStateListOf(1f, 1f, 1f)
        var smooth by mutableStateOf(.2f)
        val panels = listOf(ToolPanel.BRUSH, ToolPanel.LAYERS, ToolPanel.INPUT)
        setContent { InkSlateTheme { ToolCarousel(panels, panel, { panel = it }, Modifier.fillMaxSize()) {
            when (it) {
                ToolPanel.BRUSH -> PanelBody { PanelSlider("Smoothing", smooth, 0f..1f, "") { v -> smooth = v } }
                ToolPanel.LAYERS -> LayerMixerPanel(7, 1, levels, 0, DesignConfig.Mixer(), {}, {},
                    { l, v -> levels[Integer.numberOfTrailingZeros(l)] = v }, {}, {}, Modifier.fillMaxSize())
                else -> Text("Input here")
            }
        } } }
        onNodeWithContentDescription("Smoothing").performTouchInput { swipe(center.copy(x = width * .2f), center.copy(x = width * .95f), 200) }
        waitForIdle()
        assertEquals(ToolPanel.BRUSH, panel)
        assertTrue("the slider moved to $smooth", smooth > .8f)
        onNodeWithTag("tool-panel-brush").performTouchInput { swipe(bottomRight.copy(x = right * .9f, y = bottom - 8), bottomLeft.copy(x = right * .1f, y = bottom - 8), 150) }
        waitForIdle()
        assertEquals("a swipe leaves the tab alone", ToolPanel.BRUSH, panel)
        onNodeWithContentDescription("Layers").performClick()
        waitForIdle()
        assertEquals(ToolPanel.LAYERS, panel)
        onNodeWithTag("layer-2-fader").performTouchInput { swipe(topCenter, bottomCenter, 200) }
        onNodeWithTag("layer-2-fader").performTouchInput { swipe(centerRight, centerLeft.copy(x = -200f), 200) }
        waitForIdle()
        assertEquals("a fader drag never turns the panel", ToolPanel.LAYERS, panel)
        assertTrue(levels[1] < .7f)
    }

    @Test fun `swiping in colors turns its pages both ways and the page is kept`() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val state = ToolState()
        setContent { InkSlateTheme { ToolBar(state, 0, actions = ToolBarActions()) } }
        onNodeWithContentDescription("Colors").performClick()
        waitForIdle()
        val before = state.active.color
        fun at(page: Int) = onNodeWithContentDescription("More palettes, $page of", substring = true).assertExists()
        // Across the swatches themselves: a swipe that starts on one must not choose it.
        fun swipe(left: Boolean) {
            onNodeWithTag("tool-panel-colors").performTouchInput {
                val y = height * .45f
                val a = androidx.compose.ui.geometry.Offset(width * .7f, y); val b = androidx.compose.ui.geometry.Offset(width * .15f, y)
                if (left) swipe(a, b, 180) else swipe(b, a, 180)
            }
            waitForIdle()
        }
        at(1)
        swipe(left = false); at(1)
        swipe(left = true); at(2)
        swipe(left = true); at(3)
        swipe(left = false); at(2)
        assertEquals(before, state.active.color)
        assertEquals(ToolPanel.COLORS, state.toolPanel)
        onNodeWithContentDescription("Input").performClick(); waitForIdle()
        onNodeWithContentDescription("Colors").performClick(); waitForIdle()
        at(2)
    }
}
