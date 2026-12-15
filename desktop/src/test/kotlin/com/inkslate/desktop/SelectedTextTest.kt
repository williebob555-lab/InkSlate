package com.inkslate.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import com.inkslate.core.*
import com.inkslate.editor.TextLook
import com.inkslate.editor.withLook
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Text picked up with Select shows how it looks, and changes from there. */
@OptIn(ExperimentalTestApi::class)
class SelectedTextTest {
    @get:Rule val temp = TemporaryFolder()
    @After fun reset() { TextLook.next = TextLook() }

    private fun DesktopComposeUiTest.settle(frames: Int = 15) = repeat(frames) { mainClock.advanceTimeBy(16); Thread.sleep(4) }
    private fun DesktopComposeUiTest.there(m: SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun DesktopComposeUiTest.waitFor(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!check()) { if (System.currentTimeMillis() > until) { shot("timeout"); fail("gave up waiting for $what") }; settle(3) }
    }
    private fun DesktopComposeUiTest.shot(name: String) {
        settle()
        val dir = File("build/selected-text").also { it.mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }
    private fun DesktopComposeUiTest.tool(name: String) { onAllNodes(hasContentDescription(name), useUnmergedTree = true).onLast().performClick(); settle() }

    @Test fun `tapping text with select fills in its options and changes it in place`() {
        val file = BlankDocumentFactory.create(temp.newFolder(), BlankDocumentFactory.Spec(name = "Words", pageCount = 1)).getOrThrow()
        FileRepo().noteOpened(file)
        runDesktopComposeUiTest(width = 1400, height = 900) {
            mainClock.autoAdvance = false
            val shortcuts = Shortcuts()
            setContent { InkSlateTheme { AppRoot(shortcuts, NavigationHooks()) } }
            settle()
            onAllNodes(hasText("Words", substring = true), useUnmergedTree = true).onFirst().performClick()
            waitFor("the document") { there(hasContentDescription("Close Words.pdf")) && shortcuts.save != null }
            settle(30)
            TextLook.next = TextLook(size = 24f, bold = true)
            tool("Text")
            val spot = Offset(640f, 330f)
            onRoot().performMouseInput { click(spot) }; settle()
            onNode(hasSetTextAction()).performTextInput("Velocity"); settle()
            onNodeWithTag("text-done").performClick(); settle()
            // Something else used since, so what appears can only have come from the text.
            TextLook.next = TextLook()
            tool("Select")
            assertFalse(there(hasTestTag("text-options")))
            onRoot().performMouseInput { click(spot + Offset(25f, 4f)) }; settle()
            waitFor("its options") { there(hasTestTag("text-options")) }
            assertTrue("its own size", there(hasText("24 pt")))
            assertTrue("still selected, not being typed in", there(hasText("Duplicate")) && !there(hasTestTag("text-box")))
            for (name in listOf("Copy", "Cut", "Delete", "Draw", "Undo")) assertTrue(name, there(hasContentDescription(name) or hasText(name)))
            shot("selected")
            onNodeWithContentDescription("Larger text").performClick(); settle()
            assertTrue(there(hasText("28 pt")) && there(hasText("Duplicate")))
            tool("Undo")
            assertTrue("undone in one step", there(hasText("24 pt")) || !there(hasTestTag("text-options")))
        }
    }

    @Test fun `a new look keeps the words and the place`() {
        val was = Stroke("t", Stroke.Kind.TEXT, 0xFF000000.toInt(), 1f, listOf(InkPoint(40f, 60f, 1f)), text = "Two words",
            textSize = 14f, boxWidth = 0f, layerMask = AnnotationLayers.TWO, link = "https://example.com")
        val now = was.withLook(TextLook.of(was).copy(size = 20f, color = 0xFFDC2626.toInt(), fit = TextFit.SHRINK), 5L)
        assertEquals(was.id, now.id); assertEquals(was.text, now.text); assertEquals(was.link, now.link)
        assertEquals(was.points.first().x, now.points.first().x, 0f); assertEquals(was.layerMask, now.layerMask)
        assertEquals(20f, now.textSize, 0f); assertEquals(0xFFDC2626.toInt(), now.color)
        assertTrue("shrinking has the box it had to shrink into", now.boxWidth > 30f && now.boxHeight > 10f)
    }
}
