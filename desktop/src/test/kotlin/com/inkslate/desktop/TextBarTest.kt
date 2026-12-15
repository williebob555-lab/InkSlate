package com.inkslate.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.inkslate.core.SelectionProperties
import com.inkslate.core.TextAlign
import com.inkslate.core.TextFit
import com.inkslate.editor.ContextActionBar
import com.inkslate.editor.ContextActions
import com.inkslate.editor.TextBar
import com.inkslate.editor.TextBox
import com.inkslate.editor.TextLook
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bar that stands in for the tools while text is being written, and Paste on a selection. */
@OptIn(ExperimentalTestApi::class)
class TextBarTest {
    @After fun reset() { TextLook.next = TextLook() }

    @Test fun `pasting is offered with a selection`() = runDesktopComposeUiTest {
        var pasted = false
        setContent {
            MaterialTheme {
                Box(Modifier.width(700.dp)) {
                    ContextActionBar(
                        SelectionProperties("Box", 1, 0xFF000000.toInt(), 2f, true, true, 1),
                        ContextActions(restyle = { _, _ -> }, duplicate = {}, delete = {}, done = {}, copy = {}, cut = {}, paste = { pasted = true })
                    )
                }
            }
        }
        onNodeWithContentDescription("More selection actions").performClick()
        onNodeWithText("Paste").performClick()
        assertTrue(pasted)
    }

    @Test fun `the bar sets the open box and names the sides its words spill from`() = runDesktopComposeUiTest {
        val box = TextBox(0, 100f, 100f, 200f, 60f, null)
        var done = false
        setContent {
            MaterialTheme {
                Box(Modifier.width(1200.dp)) {
                    TextBar(box, listOf(0xFF000000.toInt()), false, false, {}, {}, {}, { done = true }, {})
                }
            }
        }
        onNodeWithText("Spill right").assertIsDisplayed()
        onNodeWithContentDescription("Align right").performClick()
        onNodeWithText("Spill left").performClick()
        assertEquals(TextFit.SPILL_SIDES, box.look.fit)
        assertEquals(TextAlign.RIGHT, box.look.align)
        onNodeWithContentDescription("Align centre").performClick()
        onNodeWithText("Spill both sides").assertIsDisplayed()
        onNodeWithText("Shrink to fit").performClick()
        assertEquals(TextFit.SHRINK, box.look.fit)
        assertEquals("the next box starts the same way", TextFit.SHRINK, TextLook.next.fit)
        onNodeWithText("Done").performClick()
        assertTrue(done)
    }
}
