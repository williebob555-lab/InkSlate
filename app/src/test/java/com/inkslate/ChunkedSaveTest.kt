package com.inkslate

import com.inkslate.core.InkDocument
import com.inkslate.core.InkFormat
import com.inkslate.core.InkPayload
import com.inkslate.core.InkPoint
import com.inkslate.core.Stroke
import com.inkslate.pdf.InkExporter
import com.inkslate.pdf.PdfEditSession
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A one-page notebook of thousands of marks, saved the way the tablet saves it while you write.
 *
 * Every save used to rebuild every mark on the page; now a page is drawn as regions and only the
 * regions with new or changed marks are rebuilt. What has to hold besides speed: the file read
 * cold afterwards has a readable picture for every region, those regions hold exactly the page's
 * marks, and the page still counts as current.
 */
class ChunkedSaveTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "inkslate-chunked-save").apply { mkdirs() }

    @After fun release() { PdfEditSession.release() }

    private fun stroke(id: String, x: Float, y: Float, updated: Long = 1L) = Stroke(
        id, Stroke.Kind.FREEHAND, 0xFF202020.toInt(), 1.5f,
        (0 until 80).map { k -> InkPoint(x + k * 0.9f, y + (k % 9), 0.6f) }, updatedUtc = updated
    )

    private fun doc(strokes: List<Stroke>) = InkDocument(
        docId = "chunked", source = InkDocument.SourceRef("chunked.pdf", "pdf"),
        pageSizes = listOf(InkDocument.PageSize(2400f, 3200f)),
        pages = mapOf("0" to strokes)
    )

    private fun save(file: File, d: InkDocument): Long {
        val began = System.nanoTime()
        InkExporter.exportPdf(
            file, file, d, InkFormat.ANNOTATIONS,
            embed = InkPayload.encode(d), rebuild = setOf(0), appendOnly = true
        ).getOrThrow()
        return (System.nanoTime() - began) / 1_000_000
    }

    private fun ours(page: PDPage): List<COSDictionary> {
        val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return emptyList()
        return (0 until annots.size()).mapNotNull { annots.getObject(it) as? COSDictionary }
            .filter { (it.getDictionaryObject(COSName.T) as? COSString)?.string == "InkSlate" }
    }

    @Test fun `writing in one corner of a dense page rebuilds that corner and the file stays whole`() {
        val file = File(dir, "chunked.pdf")
        PDDocument().use { pdf -> pdf.addPage(PDPage(PDRectangle(2400f, 3200f))); pdf.save(file) }

        // About eight thousand marks spread over the page, as Final 2.0 has.
        val strokes = ArrayList<Stroke>()
        for (i in 0 until 8000) strokes += stroke("s-$i", (i * 37 % 2300).toFloat(), (i * 53 % 3100).toFloat())
        val first = save(file, doc(strokes))

        // Then writing in one corner, with one older mark moved and one erased along the way.
        val later = ArrayList<Long>()
        for (n in 0 until 12) {
            strokes += stroke("w-$n", 60f + n * 20f, 80f + n * 7f)
            if (n == 4) strokes[10] = strokes[10].copy(points = strokes[10].points.map { it.copy(x = it.x + 5f) }, updatedUtc = 99L)
            if (n == 8) strokes.removeAt(20)
            later += save(file, doc(strokes.toList()))
        }
        println("first save ${first}ms, later saves $later ms")
        // The corner's region, plus the payload: a fraction of rebuilding the whole page.
        assertTrue("later saves $later against a first save of ${first}ms", later.drop(2).average() < first / 3.0)

        // Read cold, as the next open or the laptop would.
        PdfEditSession.release()
        PDDocument.load(file).use { pdf ->
            val page = pdf.getPage(0)
            val regions = ours(page)
            val expected = InkExporter.chunksOf(strokes)
            assertEquals(expected.size, regions.size)
            val keys = regions.map { (it.getDictionaryObject(COSName.getPDFName("InkSlateChunk")) as COSString).string }
            assertEquals(expected.map { it.first }, keys)
            for (region in regions) {
                val ap = region.getDictionaryObject(COSName.AP) as COSDictionary
                val picture = ap.getDictionaryObject(COSName.N) as COSStream
                val bytes = picture.createInputStream().use { it.readBytes() }
                assertTrue("an empty picture for ${keys[regions.indexOf(region)]}", bytes.isNotEmpty())
            }
            assertTrue(InkExporter.carriesCurrentInk(page, true, doc(strokes).pageSignature(0)))
        }
        assertEquals(strokes.size, com.inkslate.data.InkEmbedder.read(file)?.totalStrokes)
    }

    @Test fun `a page written by the one-annotation format is redrawn as regions once`() {
        val file = File(dir, "legacy.pdf")
        val strokes = (0 until 600).map { stroke("l-$it", (it * 37 % 2300).toFloat(), (it * 53 % 3100).toFloat()) }
        PDDocument().use { pdf ->
            val page = PDPage(PDRectangle(2400f, 3200f))
            pdf.addPage(page)
            // What an older build left: one annotation of ours, without regions.
            page.cosObject.setItem(COSName.ANNOTS, COSArray().apply {
                add(COSDictionary().apply {
                    setItem(COSName.TYPE, COSName.getPDFName("Annot"))
                    setItem(COSName.SUBTYPE, COSName.getPDFName("Stamp"))
                    setItem(COSName.T, COSString("InkSlate"))
                })
            })
            pdf.save(file)
        }
        save(file, doc(strokes))
        PdfEditSession.release()
        PDDocument.load(file).use { pdf ->
            val regions = ours(pdf.getPage(0))
            assertEquals(InkExporter.chunksOf(strokes).size, regions.size)
            assertTrue(regions.all { it.getDictionaryObject(COSName.getPDFName("InkSlateChunk")) != null })
        }
    }
}
