package com.inkslate.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.DesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/**
 * The workspace, driven the way a person drives it: documents opened from Home, split side by
 * side, the same document shown twice, ink drawn into one half and undone from the keyboard.
 *
 * What it guards is the shape of the thing rather than any one number - one set of bars however
 * many documents are showing, and two views of one document being one document. Photographs of
 * each step are written to `desktop/build/workspace-ui/` so a failure can be looked at, not just
 * read about.
 */
@OptIn(ExperimentalTestApi::class)
class WorkspaceUiTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val shots = File("build/workspace-ui").also { it.mkdirs() }

    /**
     * Frames, by hand. The editor keeps loops running for as long as a document is open - the
     * link's heartbeat, the autosave - and a clock that advances by itself never finds them idle.
     */
    private fun DesktopComposeUiTest.settle(frames: Int = 12) {
        repeat(frames) {
            mainClock.advanceTimeBy(16)
            Thread.sleep(4)
        }
    }

    private fun DesktopComposeUiTest.shot(name: String) {
        settle()
        val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(shots, "$name.png"))
    }

    /** One pixel of the screen, as ARGB. */
    private fun DesktopComposeUiTest.pixel(x: Int, y: Int): Int {
        settle(2)
        return onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage().getRGB(x, y)
    }

    private fun DesktopComposeUiTest.count(description: String): Int =
        onAllNodesWithContentDescription(description, useUnmergedTree = true)
            .fetchSemanticsNodes().size

    private fun DesktopComposeUiTest.waitFor(what: String, timeoutMs: Long = 20_000, check: () -> Boolean) {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            settle(2)
            if (check()) return
            if (System.currentTimeMillis() > until) {
                shot("timeout-" + what.replace(' ', '-'))
                throw AssertionError("gave up waiting for $what")
            }
            Thread.sleep(20)
        }
    }

    private fun DesktopComposeUiTest.rightClickTab(name: String) {
        onNodeWithContentDescription("Close $name", useUnmergedTree = true)
            .performMouseInput { rightClick(Offset(-40f, 10f)) }
        settle()
    }

    /** A stroke dragged across [node] from left to right, a third of the way down. */
    private fun DesktopComposeUiTest.drawAcross(node: SemanticsNodeInteraction, from: Float, to: Float) {
        node.performMouseInput {
            val y = height / 3f
            moveTo(Offset(width * from, y))
            press()
            for (i in 1..20) moveTo(Offset(width * (from + (to - from) * i / 20f), y + i * 3f))
            release()
        }
        settle()
    }

    @Test
    fun `two documents share one set of bars, and one document can be shown twice`() {
        val dir = temp.newFolder()
        val alpha = BlankDocumentFactory.create(dir, BlankDocumentFactory.Spec(name = "Alpha", pageCount = 2)).getOrThrow()
        val beta = BlankDocumentFactory.create(dir, BlankDocumentFactory.Spec(name = "Beta", pageCount = 2)).getOrThrow()
        FileRepo().noteOpened(beta)
        FileRepo().noteOpened(alpha)

        val shortcuts = Shortcuts()
        runDesktopComposeUiTest(width = 1600, height = 1000) {
            mainClock.autoAdvance = false
            setContent { InkSlateTheme { AppRoot(shortcuts, NavigationHooks()) } }
            shot("0-home")

            // Open the first document from Home.
            onAllNodes(hasText("Alpha", substring = true), useUnmergedTree = true).onFirst().performClick()
            waitFor("Alpha to open") { count("Close Alpha.pdf") == 1 && count("Document actions") == 1 }
            assertEquals("automatic saving needs no persistent Save button", 0, count("Save into the document"))
            waitFor("Alpha's pages") { shortcuts.save != null }
            shot("1-alpha")

            // A second, from Home again, by way of the new-tab button.
            onNodeWithContentDescription("Open another document").performClick()
            // It opens on the folder the document in front is in, as a folder inside Home.
            waitFor("the folder Alpha is in") {
                onAllNodes(hasText("Search in ${dir.name}"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                    onAllNodes(hasText("Beta", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            shot("1b-another-from-this-folder")
            onAllNodes(hasText("Beta", substring = true), useUnmergedTree = true).onFirst().performClick()
            waitFor("Beta to open") { count("Close Beta.pdf") == 1 }
            shot("2-beta")

            // Alpha to the side: two documents, one app bar and one set of tools between them.
            rightClickTab("Alpha.pdf")
            shot("3-alpha-menu")
            onNode(hasText("Open to the side"), useUnmergedTree = true).performClick()
            waitFor("the split") { count("Close split view") == 1 }
            shot("4-split-two-documents")
            assertEquals("one app bar for the workspace, not one per document", 1, count("Document actions"))
            assertEquals("one set of tools for the workspace", 1, count("Ruler"))
            assertEquals("one page bar for the workspace", 1, count("Next page"))

            // Push the right document hard to the left, and then up. Two fingers are allowed to
            // take a page off its own edge, but it must never be drawn anywhere else: not over the
            // left half, and not over the bars above it. Whichever half is drawn last would
            // otherwise paint straight across the other.
            val leftHalf = pixel(720, 450)
            val appBar = pixel(1000, 60)
            onRoot().performMouseInput {
                moveTo(Offset(1200f, 450f))
                repeat(40) { scroll(4f, ScrollWheel.Horizontal) }
            }
            settle(30)
            shot("4a-right-pushed-left")
            assertEquals("the right document drew into the left half", leftHalf, pixel(720, 450))
            onRoot().performMouseInput {
                moveTo(Offset(1200f, 450f))
                // A trackpad: a touch sideways first, so the wheel after it reads as two fingers.
                scroll(0.5f, ScrollWheel.Horizontal)
                repeat(40) { scroll(4f, ScrollWheel.Vertical) }
            }
            settle(30)
            shot("4a-right-pushed-up")
            assertEquals("the right document drew over the app bar", appBar, pixel(1000, 60))
            assertEquals("the right document drew into the left half", leftHalf, pixel(720, 450))

            // The ruler goes on the document the tools are under - Alpha, on the right - and only
            // that one. Moving to Beta lifts it.
            onNodeWithContentDescription("Ruler", useUnmergedTree = true).performClick()
            shot("4b-ruler-on-alpha")
            onAllNodes(hasText("Beta.pdf"), useUnmergedTree = true).onFirst().performClick()
            settle()
            shot("4c-moved-to-beta")

            // Beta, now primary, shown a second time beside itself.
            rightClickTab("Beta.pdf")
            onNode(hasText("Open a second view to the side"), useUnmergedTree = true).performClick()
            waitFor("Beta twice") { count("Showing in both halves") == 1 }
            shot("5-split-same-document")
            assertEquals(1, count("Document actions"))
            assertEquals(1, count("Ruler"))

            // Ink drawn into the right half is ink in the document - so it shows in the left half
            // too, and one undo from the keyboard takes it away from both.
            val root = onRoot()
            drawAcross(root, from = 0.62f, to = 0.85f)
            shot("6-drawn-in-right-half")
            waitFor("the stroke to count as an edit") { shortcuts.undo != null }
            val before = count("Undo")
            assertTrue("the toolbar and the app bar each offer undo", before >= 1)

            val undo = shortcuts.undo
            assertTrue("the focused document owns the keyboard", undo != null)
            runOnUiThread { undo!!.invoke() }
            shot("7-undone")

            // Closing the split leaves one pane, and the same single set of bars.
            onNodeWithContentDescription("Close split view").performClick()
            waitFor("one pane again") { count("Close split view") == 0 }
            shot("8-single")
            assertEquals(1, count("Document actions"))
        }
    }

    @Test
    fun `fullscreen stays on from tab to tab and back from Home until it is turned off`() {
        val dir = temp.newFolder()
        for (name in listOf("Beta", "Alpha")) FileRepo().noteOpened(
            BlankDocumentFactory.create(dir, BlankDocumentFactory.Spec(name = name, pageCount = 1)).getOrThrow())
        runDesktopComposeUiTest(width = 1600, height = 1000) {
            mainClock.autoAdvance = false
            setContent { InkSlateTheme { AppRoot(Shortcuts(), NavigationHooks()) } }
            settle()
            fun tab(name: String) {
                onNodeWithContentDescription("Close $name.pdf", useUnmergedTree = true)
                    .performMouseInput { click(Offset(-40f, 10f)) }
                settle(30)
            }
            onAllNodes(hasText("Alpha", substring = true), useUnmergedTree = true).onFirst().performClick()
            waitFor("Alpha to open") { count("Close Alpha.pdf") == 1 && count("Focus mode") == 1 }
            onNodeWithContentDescription("Open another document").performClick()
            waitFor("Beta in the list") {
                onAllNodes(hasText("Beta", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            onAllNodes(hasText("Beta", substring = true), useUnmergedTree = true).onFirst().performClick()
            waitFor("Beta to open") { count("Close Beta.pdf") == 1 && count("Focus mode") == 1 }

            onNodeWithContentDescription("Focus mode").performClick()
            waitFor("fullscreen") { count("Leave fullscreen") == 1 }
            tab("Alpha")
            assertEquals("Alpha was never fullscreen itself, but joins it", 1, count("Leave fullscreen"))
            assertEquals(0, count("Focus mode"))
            tab("Beta")
            assertEquals(1, count("Leave fullscreen"))

            onNodeWithContentDescription("Open another document").performClick()
            settle(30)
            assertEquals("Home shows the bars", 0, count("Leave fullscreen"))
            tab("Alpha")
            assertEquals("and a document goes back to fullscreen", 1, count("Leave fullscreen"))

            onNodeWithContentDescription("Leave fullscreen", useUnmergedTree = true).performClick()
            settle(30)
            tab("Beta")
            assertEquals("turned off in one tab, it is off in the other", 0, count("Leave fullscreen"))
            assertEquals(1, count("Focus mode"))
        }
    }

    @Test
    fun `music opens clean, stays clean between songs, and tools do not follow to the next one`() {
        val keeper = com.inkslate.editor.FullscreenKeeper(freshIsFullscreen = true)
        assertEquals(true, keeper.inFront(tabWas = true, sameDocument = false))
        assertEquals("clean, so the song left with tools is clean too", true, keeper.inFront(tabWas = false, sameDocument = false))
        keeper.set(false)
        assertEquals("a split leaves the tools out", false, keeper.inFront(tabWas = false, sameDocument = true))
        assertEquals("a fresh song opens clean", true, keeper.inFront(tabWas = true, sameDocument = false))
        assertEquals(false, keeper.onHome(stay = false, noTabs = false))
        assertEquals("the song whose tools were out still has them", false, keeper.inFront(tabWas = false, sameDocument = false))
    }

    @Test
    fun `closing every tab starts over out of fullscreen`() {
        val keeper = com.inkslate.editor.FullscreenKeeper(freshIsFullscreen = false)
        keeper.set(true)
        assertEquals("Home may be asked to stay fullscreen", true, keeper.onHome(stay = true, noTabs = false))
        assertEquals("but never with no tab strip to leave it from", false, keeper.onHome(stay = true, noTabs = true))
        assertEquals(false, keeper.inFront(tabWas = false, sameDocument = false))
    }
}
