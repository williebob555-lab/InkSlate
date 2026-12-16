package com.inkslate.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.text.rememberTextMeasurer
import com.inkslate.core.InkPoint
import com.inkslate.core.PageLayout
import com.inkslate.core.Stroke
import com.inkslate.core.Tool
import com.inkslate.editor.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class ClipboardPanelTest {
    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()
    private val box = Stroke("box", Stroke.Kind.RECT, 0xff215dda.toInt(), 6f,
        listOf(InkPoint(100f, 100f, 6f), InkPoint(300f, 200f, 6f)))
    @After fun reset() = ClipboardHistory.clear()

    @Test fun historyIsBoundedAndDuplicateContentReturnsToFront() {
        repeat(18) { ClipboardHistory.put(listOf(box.copy(color = it))) }
        val moved = box.copy(id = "pasted", color = 10, pageIndex = 3).movedBy(35f, 70f, 42L)
        ClipboardHistory.put(listOf(moved))
        assertEquals(12, ClipboardHistory.entries.size)
        assertEquals(moved, ClipboardHistory.latest!!.strokes.single())
        assertEquals(1, ClipboardHistory.entries.count { it.strokes.first().color == 10 })
        assertEquals(17, ClipboardHistory.entries[1].strokes.single().color)
    }

    @Test fun repeatedTapReplacesTheSelectionAndBlankTapClearsIt() {
        val file = BlankDocumentFactory.create(temp.newFolder(),
            BlankDocumentFactory.Spec(name = "Clipboard sample", pageCount = 1)).getOrThrow()
        FileRepo().noteOpened(file)
        ClipboardHistory.put(listOf(box))
        ClipboardHistory.put(listOf(Stroke("words", Stroke.Kind.TEXT, 0xff243a62.toInt(), 1f,
            listOf(InkPoint(40f, 60f, 1f)), text = "Project notes", textSize = 24f)))
        runDesktopComposeUiTest(width = 1400, height = 900) {
            mainClock.autoAdvance = false
            val shortcuts = Shortcuts()
            setContent { InkSlateTheme { AppRoot(shortcuts, NavigationHooks()) } }
            fun settle() = repeat(24) { mainClock.advanceTimeBy(16); Thread.sleep(4) }
            settle()
            onAllNodes(hasText("Clipboard sample", substring = true), useUnmergedTree = true).onFirst().performClick()
            repeat(60) { if (shortcuts.save == null) settle() }
            settle()
            onNodeWithContentDescription("Clipboard").performMouseInput { click() }
            settle()
            fun tap(index: Int) {
                onNodeWithContentDescription("Clipboard item $index").performMouseInput { click() }
                settle()
            }
            tap(1)
            onNodeWithTag("text-options").assertExists()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File("build/clipboard-app.png"))
            tap(2)
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File("build/clipboard-app-2.png"))
            onNodeWithTag("text-options").assertDoesNotExist()
            onNodeWithTag("context-bar").assertExists()
            tap(1)
            onNodeWithTag("text-options").assertExists()
            onRoot().performMouseInput { click(Offset(550f, 180f)) }
            settle()
            onNodeWithTag("context-bar").assertDoesNotExist()
            onNodeWithContentDescription("Clipboard item 1").assertIsDisplayed()
        }
    }

    @Test fun tapDragAndCutUseTheVisibleShelf() = runDesktopComposeUiTest(width = 1000, height = 800) {
        val source = object : DesktopSource {
            override val pageCount = 1
            override val kind = "pdf"
            override fun pageDim(index: Int) = PageDim(1000f, 800f)
            override fun render(index: Int, targetWidthPx: Int): ImageBitmap? = null
            override fun close() = Unit
        }
        val tools = ToolState().apply { edit { it.tool = Tool.SELECT } }
        val tray = ClipboardTray { drawStroke(it) }
        val marks = mutableStateListOf(box)
        val camera = Viewport()
        var selected by mutableStateOf(setOf(box.id))
        var edits = emptyList<Op>()
        val taps = mutableListOf<InkClip>()
        val drops = mutableListOf<Offset>()
        ClipboardHistory.put(listOf(box))
        ClipboardHistory.put(listOf(box.copy(id = "circle", kind = Stroke.Kind.ELLIPSE, color = 0xffc44535.toInt())))
        setContent {
            InkSlateTheme {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        DocumentCanvas(source, camera, PageLayout.SINGLE, 0, {}, marks, selected,
                            { selected = it }, tools, rememberTextMeasurer(), PageFilter.NONE,
                            { "new" }, { edits = edits + it }, {}, { _, _, _, _ -> }, clipboard = tray)
                        ClipboardSurface(tray) { _, point -> drops += point }
                    }
                    ToolBar(tools, selected.size, clipboard = tray, onPasteClip = { taps += it },
                        actions = ToolBarActions(canPaste = true))
                }
            }
        }
        onNodeWithContentDescription("Clipboard").performMouseInput { click() }
        waitForIdle()
        val item = onNodeWithContentDescription("Clipboard item 2")
        item.performMouseInput { click() }
        assertEquals(box, taps.single().strokes.single())
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File("build/clipboard.png"))
        val start = item.fetchSemanticsNode().boundsInRoot.center
        val end = Offset(340f, 216f)
        onRoot().performMouseInput {
            moveTo(start); press(); moveTo(start - Offset(0f, 32f)); moveTo(end); release()
        }
        waitForIdle()
        assertEquals(listOf(end), drops)
        assertEquals(1, taps.size)
        onRoot().performMouseInput {
            moveTo(Offset(200f, 150f)); press(); moveTo(Offset(240f, 230f)); moveTo(start); release()
        }
        waitForIdle()
        assertTrue("selection=$selected edits=$edits bounds=${tray.bounds} at=$start", marks.isEmpty())
        assertEquals(Op.removed(listOf(box)), edits.single())
        assertEquals(2, ClipboardHistory.entries.size)
        assertEquals(box, ClipboardHistory.latest!!.strokes.single())
        assertTrue(selected.isEmpty())
    }

    @Test fun everyItemIsReachedWithoutScrollingAtAnyWidth() {
        for ((w, h) in listOf(360 to 640, 640 to 360, 800 to 1280, 1280 to 800)) runDesktopComposeUiTest(width = w, height = h) {
            ClipboardHistory.clear()
            repeat(12) { ClipboardHistory.put(listOf(box.copy(color = 0xff000000.toInt() or it * 4000))) }
            val tray = ClipboardTray { drawStroke(it) }
            val state = ToolState().apply { toolPanel = ToolPanel.CLIPBOARD }
            var pasted = 0
            setContent { InkSlateTheme { Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.weight(1f))
                ToolBar(state, 0, clipboard = tray, onPasteClip = { pasted++ }, actions = ToolBarActions(canPaste = true))
            } } }
            waitForIdle()
            assertTrue(tray.open)
            onAllNodes(hasScrollAction(), useUnmergedTree = true).assertCountEquals(0)
            val panel = onNodeWithTag("clipboard").fetchSemanticsNode().boundsInRoot
            val seen = HashSet<String>()
            repeat(8) {
                onAllNodes(hasContentDescription("Clipboard item", substring = true)).fetchSemanticsNodes().forEach { n ->
                    val at = n.boundsInRoot
                    assertTrue("whole at ${w}x$h: $at in $panel", at.left >= panel.left && at.right <= panel.right && at.top >= panel.top && at.bottom <= panel.bottom)
                    seen += n.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first()
                }
                val turn = onAllNodes(hasContentDescription("More clipboard items", substring = true))
                if (turn.fetchSemanticsNodes().isNotEmpty()) turn.onFirst().performClick()
                waitForIdle()
            }
            assertEquals("all twelve at ${w}x$h", 12, seen.size)
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File("build/clipboard-$w-$h.png"))
            runOnIdle { ClipboardHistory.put(listOf(box.copy(color = 1))) }
            onNodeWithContentDescription("Clipboard item 1").assertIsDisplayed().performClick()
            assertEquals("something new shows at once", 1, pasted)
            onNodeWithContentDescription("Brush").performClick()
            waitForIdle()
            assertFalse("put away, nothing can be dropped on it", tray.open)
            assertFalse(tray.contains(panel.center))
        }
    }
}
