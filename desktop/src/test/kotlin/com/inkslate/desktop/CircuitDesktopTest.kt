package com.inkslate.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.rememberTextMeasurer
import com.inkslate.core.CircuitComponentKind
import com.inkslate.core.CircuitDiagram
import com.inkslate.core.CircuitInput
import com.inkslate.core.CircuitPick
import com.inkslate.core.CircuitRouting
import com.inkslate.core.CircuitTool
import com.inkslate.core.PageLayout
import com.inkslate.core.Stroke
import com.inkslate.core.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Circuits are drawn, picked, moved and erased on the desktop canvas with the same input as the tablet. */
@OptIn(ExperimentalTestApi::class)
class CircuitDesktopTest {
    private val source = object : DesktopSource {
        override val pageCount = 1
        override val kind = "pdf"
        override fun pageDim(index: Int) = PageDim(400f, 600f)
        override fun render(index: Int, targetWidthPx: Int): ImageBitmap = ImageBitmap(40, 60)
        override fun close() = Unit
    }

    @Test fun `place, pick, carry and erase a circuit part on the desktop`() {
        val diagram = mutableStateOf(CircuitDiagram())
        val tool = mutableStateOf<CircuitTool?>(CircuitTool.Place(CircuitComponentKind.RESISTOR))
        var pick: Pair<Int, CircuitPick>? = null
        val ops = mutableListOf<Op>()
        val tools = ToolState()
        val camera = Viewport()
        val host = CircuitHost(
            input = CircuitInput(),
            tool = { tool.value },
            routing = { CircuitRouting.OCTILINEAR },
            get = { diagram.value },
            set = { _, d -> diagram.value = d },
            preview = { _, _ -> },
            onCircuitSelection = {},
            pick = { pick },
            onPick = { page, p -> pick = p?.takeUnless { it.isEmpty }?.let { page to it } }
        )
        runDesktopComposeUiTest(width = 400, height = 600) {
            setContent {
                DocumentCanvas(
                    source, camera, PageLayout.SINGLE, 0, {}, mutableListOf<Stroke>(),
                    emptySet(), { pick = null }, tools, rememberTextMeasurer(), PageFilter.NONE,
                    { "id" }, { ops += it }, {}, { _, _, _, _ -> },
                    circuits = host
                )
            }
            waitForIdle()
            val at = Offset(200f, 300f)
            onRoot().performMouseInput { moveTo(at); press(); release() }
            waitForIdle()
            val placed = diagram.value.components.values.single()
            assertEquals(1, ops.size)
            assertNotNull(ops.single().circuit)

            // The select tool picks it with a click and carries it.
            tool.value = null
            tools.edit { it.tool = Tool.SELECT }
            onRoot().performMouseInput { moveTo(at); press(); release() }
            waitForIdle()
            assertEquals(setOf(diagram.value.components.keys.single()), pick?.second?.components)
            onRoot().performMouseInput {
                moveTo(at); press()
                repeat(8) { moveTo(at + Offset(5f * (it + 1), 0f)) }
                release()
            }
            waitForIdle()
            val moved = diagram.value.components.values.single()
            assertTrue("carried right", moved.position.x > placed.position.x + 10f)
            assertEquals(placed.position.y, moved.position.y, .5f)
            assertNotNull(ops.last().circuit)

            // The eraser takes it whole, in one step.
            pick = null
            tools.edit { it.tool = Tool.ERASER }
            val now = at + Offset(40f, 0f)
            onRoot().performMouseInput { moveTo(now - Offset(20f, 0f)); press(); moveTo(now); moveTo(now + Offset(20f, 0f)); release() }
            waitForIdle()
            assertTrue(diagram.value.components.isEmpty())
            assertEquals(moved, ops.last().circuit!!.before.components.values.single())
        }
    }
}
