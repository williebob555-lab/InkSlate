package com.inkslate.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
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
    @Composable private fun AtFoot(bar: @Composable () -> Unit) = Column(Modifier.fillMaxSize()) { Spacer(Modifier.weight(1f)); bar() }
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
            for (panel in listOf(ToolPanel.BRUSH, ToolPanel.COLORS, ToolPanel.INPUT, ToolPanel.VIEW, ToolPanel.CLIPBOARD)) {
                onNodeWithContentDescription(panel.label).performClick()
                waitForIdle()
                assertEquals(panel, state.toolPanel)
                val box = onNodeWithTag("tool-panel-${panel.name.lowercase()}").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue("$panel inside $w x $h: $box", box.left >= 0 && box.right <= w + 1 && box.bottom <= h + 1)
                assertTrue("$panel keeps a usable height in $w x $h: $box", box.height >= 60f)
                // Every tab whole, on the page above the toolbar, and the open one on the panel itself.
                var edge = -1f
                for (each in listOf("Brush", "Colors", "Input", "View", "Clipboard")) {
                    val tab = onNodeWithContentDescription(each).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    assertTrue("$each tab in $w x $h: $tab", tab.left >= edge && tab.right <= w && tab.top >= 0f)
                    assertTrue("$each tab is a fingertip's size in $w x $h: $tab", tab.height >= 31f && tab.width >= 32f)
                    assertTrue("$each tab meets the panel in $w x $h: $tab $box", tab.bottom in box.top - 1f..box.top + 3f)
                    edge = tab.right
                }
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
            if (h >= 480) onNodeWithContentDescription("More everyday colors", substring = true).assertDoesNotExist()
        }
    }

    @Test fun `browse geometry and reuse a named stamp without opening a dialog`() =
        runDesktopComposeUiTest(width = 1080, height = 240) {
            val kind = com.inkslate.core.Stamps.Kind.TRIANGLE
            val shelf = StampShelf().savePreset("Right triangle", kind, kind.defaults.copy(variant = 1))
            var picked: StampShelf.Preset? = null
            setContent { InkSlateTheme {
                ShapeWorkspace(shelf, null, null, false, {}, {}, {}, {}, {}, {}, {}, {}, {},
                    false, {}, false, { picked = it }) { k, o, m -> StampPreview(k, o, m) }
            } }
            onNodeWithText("Geometry").performClick()
            onNodeWithTag("shape-TRIANGLE").assertIsDisplayed()
            shot("shape-geometry")
            onNodeWithText("My Shapes").performClick()
            onNodeWithText("Right triangle").performClick()
            assertEquals(1, picked?.options?.variant)
        }

    @Test fun `settings are contextual and opening them does not rewrite a stamp`() =
        runDesktopComposeUiTest(width = 420, height = 640) {
            val kind = com.inkslate.core.Stamps.Kind.COORD_GRID
            var edits = 0
            setContent { InkSlateTheme {
                StampSettingsPanel(shelf = StampShelf(), update = {}, kind = kind, options = kind.defaults,
                    subtitle = "Selected stamp", editKey = "test", preview = false, recentColours = emptyList(),
                    onChange = { edits++ }, onDone = {})
            } }
            onNodeWithText("Axes").assertIsDisplayed()
            onNodeWithText("Function").assertDoesNotExist()
            onNodeWithText("Labels").performClick()
            onNodeWithText("Axis names").assertIsDisplayed()
            shot("shape-labels")
            onNodeWithText("Presets").performClick()
            onNodeWithText("Preset name").assertIsDisplayed()
            assertEquals(0, edits)
        }

    @Test fun `narrow tray keeps whole tiles and page arrows beside fixed actions`() {
        for (w in listOf(320, 360, 390)) runDesktopComposeUiTest(width = w, height = 180) {
            var symbols by mutableStateOf(false)
            setContent { InkSlateTheme {
                com.inkslate.editor.ShapeWorkspace(
                    StampShelf(), null, "1234567890".repeat(5), symbols, {}, {}, {}, {}, {},
                    { symbols = it }, {}, {}, {}, false, {}, false, {},
                    preview = { k, o, m -> StampPreview(k, o, m) }
                )
            } }
            for (kind in listOf("LINE", "BOX", "OVAL")) {
                val tile = onNodeWithTag("shape-$kind").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals(94f, tile.width, 1f)
                assertEquals(82f, tile.height, 1f)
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
        setContent { InkSlateTheme { AtFoot { ToolBar(state, 0, actions = ToolBarActions()) } } }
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
        seen("color pages", DesignConfig.current.colors.palettes.map { it.name }) { hasTestTag("palette-$it") }
        onNodeWithContentDescription("Input").performClick(); waitForIdle()
        seen("input settings", listOf("Recenter", "Select by", "Pressure curve", "Snap shapes")) { hasText(it) }
        onNodeWithContentDescription("Brush").performClick(); waitForIdle()
        seen("brushes", com.inkslate.core.BrushType.entries.map { it.label }) { hasText(it) }
    }

    @Test fun `the color bar never changes and custom colors are added and deleted on their own pages`() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val state = ToolState()
        state.customColors.forEach(state::removeCustomColor)
        var asked = 0
        setContent { InkSlateTheme { AtFoot { ToolBar(state, 0, actions = ToolBarActions(onPickCustomColour = { asked++ })) } } }
        fun bar() = onNodeWithTag("main-colors").captureToImage().toAwtImage().let { i -> i.getRGB(0, 0, i.width, i.height, null, 0, i.width).toList() }
        onNodeWithContentDescription("Colors").performClick(); waitForIdle()
        val palette = DesignConfig.current.colors.palettes[0]
        fun next() { onNodeWithContentDescription("More color pages", substring = true).performClick(); waitForIdle() }
        // First page: recent beside the palette in use; then Custom; then the palettes.
        onNodeWithTag("palette-Recent").assertIsDisplayed()
        next(); onNodeWithTag("custom-colors").assertIsDisplayed()
        onNodeWithContentDescription("Delete custom colors").assertDoesNotExist()
        onNodeWithContentDescription("Add a custom color").performClick()
        assertEquals(1, asked)
        next()
        val hex = palette.colors[1]; val color = DesignConfig.argb(hex)
        onNodeWithContentDescription("${palette.name} $hex").performClick(); waitForIdle()
        assertEquals(color, state.active.color)
        val before = bar()
        assertTrue("trying a color does not keep it", state.customColors.isEmpty())
        onNodeWithContentDescription("Add this color to Custom").performClick(); waitForIdle()
        assertEquals(listOf(color), state.customColors)
        onNodeWithContentDescription("Remove this color from Custom").performClick(); waitForIdle()
        assertTrue("unpinning only takes it out of Custom", state.customColors.isEmpty())
        assertEquals("the bar is exactly as it was", before, bar())

        // Any number of them, over as many pages as it takes, without moving the bar.
        val many = (1..150).map { 0xFF000000.toInt() or (it * 70001) }
        many.forEach(state::rememberColor); waitForIdle()
        assertEquals(150, state.customColors.size)
        assertEquals("kept across a restart", state.customColors, ToolState().customColors)
        assertEquals(before, bar())
        onNodeWithContentDescription("Brush").performClick(); waitForIdle()
        onNodeWithContentDescription("Colors").performClick(); waitForIdle()
        val found = HashSet<String>()
        // Larger swatches put fewer on a page: turn through every page there is.
        repeat(40) {
            onAllNodes(hasContentDescription("Custom #", substring = true)).fetchSemanticsNodes()
                .forEach { n -> found += n.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first() }
            next()
        }
        assertEquals("every custom color is on some page", 150, found.size)

        // Deleting is a mode of its own, so an ordinary tap can never do it.
        while (onAllNodes(hasTestTag("custom-colors")).fetchSemanticsNodes().isEmpty()) next()
        val first = onAllNodes(hasContentDescription("Custom #", substring = true)).onFirst()
        first.performClick(); waitForIdle()
        assertEquals(150, state.customColors.size)
        onNodeWithContentDescription("Delete custom colors").performClick(); waitForIdle()
        onAllNodes(hasContentDescription("Delete custom #", substring = true)).onFirst().performClick(); waitForIdle()
        assertEquals(149, state.customColors.size)
        shot("custom-deleting")
        onNodeWithContentDescription("Finish deleting").performClick(); waitForIdle()
        shot("custom")
        state.customColors.forEach(state::removeCustomColor)
    }

    @Test fun `the first page shows the palette the current color came from`() {
        val all = DesignConfig().colors.palettes
        val vivid = all.first { it.name == "Vivid" }
        assertEquals(vivid, paletteFor(DesignConfig.argb(vivid.colors[3]), null, all))
        assertEquals("a color from the bar leaves it alone", vivid, paletteFor(0xFF123456.toInt(), "Vivid", all))
        assertEquals("a palette that is gone is no trouble", all.first(), paletteFor(0xFF123456.toInt(), "Gone", all))
    }

    @Test fun `the open panel is remembered and tools do not change it`() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val state = ToolState()
        setContent { InkSlateTheme { AtFoot { ToolBar(state, 0, actions = ToolBarActions()) } } }
        onNodeWithContentDescription("Input").performClick()
        waitForIdle()
        onNodeWithContentDescription("Erase", useUnmergedTree = true).performClick()
        onNodeWithContentDescription("Select", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(Tool.SELECT, state.active.tool)
        assertEquals(ToolPanel.INPUT, state.toolPanel)
        assertEquals(ToolPanel.INPUT, ToolState().toolPanel)
    }

    @Test fun `only a tab changes the panel, and sliders and faders keep their drags`() = runDesktopComposeUiTest(width = 480, height = 170) {
        var panel by mutableStateOf(ToolPanel.BRUSH)
        val levels = mutableStateListOf(1f, 1f, 1f)
        val state = ToolState().apply { edit { it.smoothing = .2f } }
        val panels = listOf(ToolPanel.BRUSH, ToolPanel.LAYERS, ToolPanel.INPUT)
        setContent { InkSlateTheme { ToolCarousel(panels, panel, { panel = it }, Modifier.fillMaxSize().padding(top = 40.dp)) {
            when (it) {
                ToolPanel.BRUSH -> BrushPanel(androidx.compose.runtime.remember(state.revision) { state.snapshot() }, { _, b -> state.edit(b) }) { _, _ -> }
                ToolPanel.LAYERS -> LayerMixerPanel(7, 1, levels, 0, DesignConfig.Mixer(), {}, {},
                    { l, v -> levels[Integer.numberOfTrailingZeros(l)] = v }, {}, {}, Modifier.fillMaxSize())
                else -> Text("Input here")
            }
        } } }
        onNodeWithContentDescription("Smoothing").performTouchInput { swipe(center.copy(y = height * .8f), center.copy(y = 0f), 200) }
        waitForIdle()
        assertEquals(ToolPanel.BRUSH, panel)
        assertTrue("the slider moved to ${state.active.smoothing}", state.active.smoothing > .8f)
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
        setContent { InkSlateTheme { AtFoot { ToolBar(state, 0, actions = ToolBarActions()) } } }
        onNodeWithContentDescription("Colors").performClick()
        waitForIdle()
        val before = state.active.color
        fun at(page: Int) = onNodeWithContentDescription("More color pages, $page of", substring = true).assertExists()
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

    /**
     * Fonts differ from one device to the next, and a label that just fits this one's is cut short
     * on another. Monospace is wider than any of them, so what is whole in it is whole everywhere.
     */
    @Test fun `every label is whole in a much wider font at all twelve sizes`() {
        val cut = ArrayList<String>()
        for ((w, h) in sizes) runDesktopComposeUiTest(width = w, height = h) {
            val state = ToolState()
            setContent { InkSlateTheme {
                CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides
                    androidx.compose.material3.LocalTextStyle.current.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)) {
                    AtFoot { ToolBar(state, 0, actions = ToolBarActions()) }
                }
            } }
            for (panel in listOf(ToolPanel.BRUSH, ToolPanel.COLORS, ToolPanel.INPUT, ToolPanel.VIEW, ToolPanel.CLIPBOARD)) {
                onNodeWithContentDescription(panel.label).performClick(); waitForIdle()
                for (node in onAllNodes(hasAnyAncestor(hasTestTag("tool-carousel")) or hasText("Capture") or hasText("Marker"), useUnmergedTree = true).fetchSemanticsNodes()) {
                    val results = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
                    node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { null }?.action?.invoke(results)
                    val r = results.firstOrNull() ?: continue
                    val text = r.layoutInput.text.text
                    // The line's real extent: didOverflowWidth also reports rounding of less than a pixel.
                    val wide = r.getLineRight(0) - r.getLineLeft(0)
                    if (wide > node.size.width + 1f || r.getLineEnd(0, visibleEnd = true) < text.trimEnd().length || r.isLineEllipsized(0)) cut += "$text in $panel at ${w}x$h"
                }
                if (w == 1280 && h == 800) shot("wide-font-${panel.name.lowercase()}")
            }
        }
        assertTrue("${cut.size} cut short: $cut", cut.isEmpty())
    }

    @Test fun `tab names are never squeezed to make room for one another`() {
        val names = listOf(32f, 36f, 36f, 30f, 54f)
        for (room in listOf(228f, 276f, 320f, 480f)) {
            val wide = toolTabWidths(names, room, 24f)
            assertTrue("$room: $wide", wide.sum() <= room + .01f)
            names.zip(wide).forEach { (name, tab) -> assertTrue("$name in $tab of $room", tab >= name + 7.9f) }
        }
        assertTrue("not spread over a wide panel", toolTabWidths(names, 480f).sum() < 310f)
        assertEquals("past the end they share the shortage", 150f, toolTabWidths(names, 150f).sum(), .01f)
    }

    @Test fun `floating controls move up only where a tab would cover them`() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val state = ToolState().apply { toolPanel = ToolPanel.BRUSH }
        setContent { InkSlateTheme { Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.align(androidx.compose.ui.Alignment.BottomStart).clearOfToolTabs().size(100.dp, 40.dp).testTag("beside"))
                Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).clearOfToolTabs().size(700.dp, 40.dp).testTag("under"))
                Box(Modifier.fillMaxSize().aboveToolTabs()) { Box(Modifier.fillMaxSize().testTag("layer")) }
            }
            ToolBar(state, 0, actions = ToolBarActions())
        } } }
        waitForIdle()
        fun at(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val tabs = at("tool-tabs")
        val panel = at("tool-panel-brush")
        assertTrue("clear of the tabs: ${at("under")} $tabs", at("under").bottom <= tabs.top)
        assertTrue("$tabs", at("layer").bottom <= tabs.top + 1f)
        assertTrue("one beside them stays down: ${at("beside")}", at("beside").bottom >= panel.top - 4f)
    }

    @Test fun `with no height to spare a layer of controls keeps beside the tabs`() = runDesktopComposeUiTest(width = 640, height = 240) {
        setContent { InkSlateTheme { Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().aboveToolTabs()) { Box(Modifier.fillMaxSize().testTag("layer")) }
            ToolBar(ToolState(), 0, actions = ToolBarActions())
        } } }
        waitForIdle()
        val tabs = onNodeWithTag("tool-tabs").fetchSemanticsNode().boundsInRoot
        val layer = onNodeWithTag("layer").fetchSemanticsNode().boundsInRoot
        assertTrue("$layer $tabs", layer.height > 20f && layer.width > 200f && layer.right <= tabs.left + 1f)
    }

    /** The tablet's page island, which desktop has in its toolbar instead. */
    @Test fun `the page island is level with the tabs or the tabs stand under it at the right`() {
        var level = 0; var above = 0
        for ((w, h) in sizes) for (wide in listOf(120, 178)) runDesktopComposeUiTest(width = w, height = h) {
            var island by mutableStateOf(true)
            setContent { InkSlateTheme { Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (island) Box(Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 10.dp, bottom = 8.dp).withToolTabs()
                        .size(wide.dp, 34.dp).background(MaterialTheme.colorScheme.primary).testTag("island"))
                }
                ToolBar(ToolState(), 0, actions = ToolBarActions())
            } } }
            waitForIdle()
            fun at(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val pill = at("island"); val tabs = at("tool-tabs"); val carousel = at("tool-carousel")
            assertTrue("apart in $w x $h: $pill $tabs", pill.right <= tabs.left - 7f || pill.left >= tabs.right + 7f || pill.bottom <= tabs.top)
            if (pill.bottom <= tabs.top) {
                above++
                assertEquals("tabs at the right in $w x $h", carousel.right - 10f, tabs.right, 3f)
            } else {
                level++
                assertEquals("tabs at the left in $w x $h", carousel.left + 10f, tabs.left, 1.5f)
                assertEquals("level in $w x $h", tabs.center.y, pill.center.y, 3.5f)
                assertTrue("not over the toolbar", pill.bottom <= carousel.top + .5f)
            }
            onNodeWithContentDescription("Clipboard").performMouseInput { click() }; waitForIdle()
            onNodeWithTag("tool-panel-clipboard").assertIsDisplayed()
            if (w == 1280 && h == 800 || w == 800 || w == 600) shot("island-$w-$wide")
            island = false; waitForIdle()
            assertEquals("back to the left without one in $w x $h", carousel.left + 10f, at("tool-tabs").left, 1.5f)
        }
        assertTrue("both happen: $level level, $above above", level > 0 && above > 0)
        println("island level $level, above $above")
    }
}
