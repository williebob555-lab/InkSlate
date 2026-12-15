package com.inkslate.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import com.inkslate.core.InkDocument
import com.inkslate.core.InkPoint
import com.inkslate.core.Stroke
import com.inkslate.core.TextAlign
import com.inkslate.core.TextFit
import com.inkslate.core.Tool
import com.inkslate.editor.TextBox
import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Dragging marks from page to page, and text in its box. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class TextAndPagesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val mark = Stroke(
        "mark", Stroke.Kind.RECT, 0xFF000000.toInt(), 2f,
        listOf(InkPoint(200f, 600f, 2f), InkPoint(400f, 700f, 2f))
    )

    /** A document on a canvas, with the mark selected and the Select tool in hand. */
    private inner class Pages : AutoCloseable {
        private val source = DesktopSources.open(
            BlankDocumentFactory.create(temp.root, BlankDocumentFactory.Spec(name = "Pages", pageCount = 3)).getOrThrow()
        )!!
        private val viewport = Viewport()
        private val tools = ToolState().apply { active.tool = Tool.SELECT }
        val strokes = mutableStateListOf(mark)
        val committed = ArrayList<Op>()
        private var clock = 0L
        private val scene = ImageComposeScene(900, 700, Density(1f)) {
            DocumentCanvas(
                source = source, viewport = viewport, layout = com.inkslate.core.PageLayout.VERTICAL,
                currentPage = 0, onPageChanged = {}, strokes = strokes, selection = setOf("mark"), onSelection = {},
                tools = tools, textMeasurer = rememberTextMeasurer(), pageFilter = PageFilter.NONE, newId = { "new" },
                onCommitted = { committed += it }, onEditText = {}, onPlaceText = { _, _, _, _ -> },
                modifier = Modifier.fillMaxSize()
            )
        }

        fun frames(n: Int) = repeat(n) { clock += 16_000_000; scene.render(clock) }

        private fun send(type: PointerEventType, at: Offset, held: Boolean) {
            scene.sendPointerEvent(
                type, at, timeMillis = clock / 1_000_000,
                buttons = if (held) PointerButtons(isPrimaryPressed = true) else PointerButtons(),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary
            )
            frames(1)
        }

        /** Pick the mark up by its middle, carry it to [to] on screen, wait there, let go. */
        fun carry(to: Offset, wait: Int = 0) {
            frames(10)
            val from = Offset((300f - viewport.offset.x) * viewport.scale, (650f - viewport.offset.y) * viewport.scale)
            assertTrue("the mark is in view to be picked up: $from", from.y in 0f..700f)
            send(PointerEventType.Move, from, false)
            send(PointerEventType.Press, from, true)
            for (i in 1..12) send(PointerEventType.Move, from + (to - from) * (i / 12f), true)
            frames(wait)
            send(PointerEventType.Release, to, false)
            frames(5)
        }

        override fun close() { scene.close(); source.close() }
    }

    @Test fun `held at the bottom edge the pages scroll and the drop stays on the page it reached`() = Pages().use { p ->
        // Past the edge altogether, over where the toolbar would be.
        p.carry(Offset(450f, 760f), wait = 90)
        val landed = p.strokes.single()
        assertTrue("it was carried on to a later page", landed.pageIndex > 0)
        // The scrolling gets one more frame after the drop, and used to put it back.
        assertEquals(listOf(landed), p.committed.single().after)
        assertEquals(listOf(mark), p.committed.single().before)
        assertTrue(landed.points[0].y in -60f..850f)
        // And undoing puts it where it came from.
        p.strokes.apply(p.committed.single(), forward = false)
        assertEquals(mark, p.strokes.single())
    }

    @Test fun `moved about on one page it stays there`() = Pages().use { p ->
        p.carry(Offset(450f, 300f))
        assertEquals(0, p.strokes.single().pageIndex)
        assertEquals(0, p.committed.single().after.single().pageIndex)
    }

    @Test fun `a tap makes a box on the paper and a drag makes it the size drawn`() {
        val tapped = TextBox.at(0, 580f, 100f, 0f, 612f)
        assertTrue(tapped.x + tapped.width <= 612f)
        assertTrue(tapped.width >= 120f)
        val drawn = TextBox.at(0, 100f, 100f, 0f, 612f, 240f, 90f)
        assertEquals(240f, drawn.width, 0f); assertEquals(90f, drawn.height, 0f)
        drawn.dragLeft(40f)
        assertEquals(140f, drawn.x, 0f); assertEquals(200f, drawn.width, 0f)
        drawn.value = TextFieldValue("Words ")
        val stroke = drawn.toStroke(5L)
        assertEquals("Words", stroke.text); assertEquals(200f, stroke.boxWidth, 0f)
        val again = TextBox.of(stroke)
        assertSame("opened and closed untouched is not an edit", stroke, again.toStroke(9L))
    }

    @Test fun `every way of fitting is the same in the saved PDF`() {
        val words = "These words are a good deal longer than the box they were put in"
        fun exported(fit: TextFit, align: TextAlign): List<TextPosition> {
            val source = BlankDocumentFactory.create(temp.newFolder(), BlankDocumentFactory.Spec(name = "Fit")).getOrThrow()
            val text = Stroke(
                "t", Stroke.Kind.TEXT, 0xFF000000.toInt(), 1f, listOf(InkPoint(250f, 200f, 1f)),
                text = words, textSize = 14f, boxWidth = 100f, boxHeight = 40f, textFit = fit, align = align
            )
            val doc = InkDocument.create("Fit.pdf", "pdf", 1, 0L, "").withPage(0, listOf(text), "test")
            val found = ArrayList<TextPosition>()
            Loader.loadPDF(DocumentIO.exportFlattened(source, doc).getOrThrow()).use {
                object : PDFTextStripper() {
                    override fun processTextPosition(p: TextPosition) { found += p; super.processTextPosition(p) }
                }.getText(it)
            }
            return found
        }
        fun List<TextPosition>.left() = minOf { it.xDirAdj }
        fun List<TextPosition>.right() = maxOf { it.xDirAdj + it.widthDirAdj }
        fun List<TextPosition>.bottom() = maxOf { it.yDirAdj }

        exported(TextFit.SPILL_DOWN, TextAlign.LEFT).let { assertTrue(it.right() <= 351f); assertTrue(it.bottom() > 240f) }
        exported(TextFit.SHRINK, TextAlign.LEFT).let { assertTrue(it.right() <= 351f); assertTrue(it.bottom() <= 241f) }
        exported(TextFit.SPILL_SIDES, TextAlign.LEFT).let { assertTrue(it.left() >= 250f); assertTrue(it.right() > 400f) }
        exported(TextFit.SPILL_SIDES, TextAlign.RIGHT).let { assertTrue(it.right() <= 351f); assertTrue(it.left() < 200f) }
        exported(TextFit.SPILL_SIDES, TextAlign.CENTER).let { assertTrue(it.right() > 370f); assertTrue(it.left() < 230f) }
    }
}
