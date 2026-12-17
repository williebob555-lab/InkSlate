package com.inkslate

import com.inkslate.core.InkCanvas
import com.inkslate.core.InkDocument
import com.inkslate.core.InkFormat
import com.inkslate.core.InkPayload
import com.inkslate.core.InkPoint
import com.inkslate.core.Stroke
import com.inkslate.pdf.CanvasPaper
import com.inkslate.pdf.InkExporter
import com.inkslate.ui.editor.shareNeedsFittedCopy
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * "Sharing the PDF file for an infinite whiteboard doesn't work. Opening it in a PDF viewer cuts
 * off everything outside letter size." Share sent the file as it lies: a whiteboard's original
 * page, with its ink drawn far past the edges.
 */
class WhiteboardShareTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun stroke(id: String, x: Float, y: Float) = Stroke(
        id = id, kind = Stroke.Kind.FREEHAND, color = -0x1000000, baseWidth = 3f,
        points = listOf(InkPoint(x, y, 1f), InkPoint(x + 40f, y + 30f, 1f)),
        pageIndex = 0, updatedUtc = 100L
    )

    @Test fun `whiteboards and canvases whose page lags are shared as a fitted copy`() {
        assertFalse(shareNeedsFittedCopy(null))
        assertFalse(shareNeedsFittedCopy(InkCanvas()))
        assertTrue(shareNeedsFittedCopy(InkCanvas(unbounded = true)))
        assertTrue(shareNeedsFittedCopy(InkCanvas(left = -400f)))
    }

    @Test fun `the fitted copy has a page that holds every mark`() {
        val source = tmp.newFile("board.pdf")
        PDDocument().use { pdf -> pdf.addPage(PDPage(PDRectangle.LETTER)); pdf.save(source) }
        // Ink well outside the letter page in every direction.
        val strokes = listOf(stroke("a", -600f, -350f), stroke("b", 300f, 400f), stroke("c", 2100f, 2700f))
        val ink = InkDocument(
            docId = "board", source = InkDocument.SourceRef("board.pdf", "pdf"),
            pageSizes = listOf(InkDocument.PageSize(612f, 792f)),
            pages = mapOf("0" to strokes),
            canvas = InkCanvas(right = 612f, bottom = 792f, paperRight = 612f, paperBottom = 792f, unbounded = true)
        )
        // The envelope DocumentRepo.exportTo builds: the ink's bounds and 72pt of margin.
        val left = -600f - 72f; val top = -350f - 72f
        val right = 2140f + 72f; val bottom = 2730f + 72f
        val envelope = ink.canvas!!.copy(
            left = left, top = top, right = right, bottom = bottom,
            paperLeft = left, paperTop = top, paperRight = right, paperBottom = bottom, unbounded = false
        )
        val snapshot = tmp.newFile("snapshot.pdf")
        CanvasPaper.writeSnapshot(snapshot, envelope)
        InkExporter.displayOrigin = left to top
        val shared = java.io.File(tmp.root, "shared.pdf")
        InkExporter.exportPdf(snapshot, shared, ink, InkFormat.ANNOTATIONS, embed = InkPayload.encode(ink)).getOrThrow()

        PDDocument.load(shared).use { pdf ->
            assertEquals(1, pdf.numberOfPages)
            val box = pdf.getPage(0).mediaBox
            assertEquals(right - left, box.width, 1f)
            assertEquals(bottom - top, box.height, 1f)
            val annots = pdf.getPage(0).annotations
            assertTrue("no marks were written", annots.isNotEmpty())
            for (a in annots) {
                val r = a.rectangle
                assertTrue(
                    "mark at ${r.lowerLeftX},${r.lowerLeftY}-${r.upperRightX},${r.upperRightY} " +
                        "falls outside the ${box.width}x${box.height} page",
                    r.lowerLeftX >= box.lowerLeftX - 1 && r.lowerLeftY >= box.lowerLeftY - 1 &&
                        r.upperRightX <= box.upperRightX + 1 && r.upperRightY <= box.upperRightY + 1
                )
            }
        }
        InkExporter.displayOrigin = null
    }
}
