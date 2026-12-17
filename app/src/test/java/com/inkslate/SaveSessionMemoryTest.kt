package com.inkslate

import com.inkslate.core.InkDocument
import com.inkslate.core.InkFormat
import com.inkslate.core.InkPayload
import com.inkslate.core.InkPoint
import com.inkslate.core.Stroke
import com.inkslate.pdf.InkExporter
import com.inkslate.pdf.PdfEditSession
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.After
import org.junit.Test
import java.io.File

/**
 * A document left open and written after every pause, for a long session.
 *
 * The editor keeps one parsed copy of the PDF for as long as the document is open and saves into
 * it again and again. Anything each save leaves behind in that copy is memory the app only gets
 * back by closing the document - which is exactly "it slowly gets laggy, and reopening fixes it".
 * This saves the same open document a few hundred times and logs the heap after each batch.
 */
class SaveSessionMemoryTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "inkslate-save-session").apply { mkdirs() }

    @After fun release() { PdfEditSession.release() }

    private fun heapMb(): Long {
        repeat(3) { System.gc(); Thread.sleep(30) }
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) shr 20
    }

    private fun stroke(i: Int) = Stroke(
        "s-$i", Stroke.Kind.FREEHAND, 0xFF202020.toInt(), 1.5f,
        (0 until 120).map { k -> InkPoint(40f + (i * 13 % 500) + k * 0.8f, 40f + (i * 29 % 700) + (k % 9), 0.6f) }
    )

    @Test fun `saving one open document many times does not hold on to every save`() {
        val file = File(dir, "session.pdf")
        PDDocument().use { pdf ->
            repeat(3) { pdf.addPage(PDPage(PDRectangle.LETTER)) }
            pdf.save(file)
        }
        val strokes = ArrayList<Stroke>()
        // A page that already carries a semester of notes, as Final 2.0 does.
        repeat(600) { strokes += stroke(it) }
        val base = InkDocument(
            docId = "session", source = InkDocument.SourceRef("session.pdf", "pdf"),
            pageSizes = List(3) { InkDocument.PageSize(612f, 792f) }
        )
        val saves = 60
        val timeline = ArrayList<String>()
        val start = heapMb()
        timeline += "before: heap=${start}MB"
        var spentMs = 0L
        for (save in 1..saves) {
            strokes += stroke(10_000 + save)
            val doc = base.copy(pages = mapOf("0" to strokes.toList()))
            val began = System.currentTimeMillis()
            InkExporter.exportPdf(
                file, file, doc, InkFormat.ANNOTATIONS,
                embed = InkPayload.encode(doc), rebuild = setOf(0), appendOnly = true
            ).getOrThrow()
            spentMs += System.currentTimeMillis() - began
            if (save % 20 == 0) {
                val line = "saves=$save heap=${heapMb()}MB file=${file.length() / 1024}KB " +
                    "avgSave=${spentMs / 20}ms"
                spentMs = 0
                timeline += line
                println(line)
            }
        }
        File(dir, "timeline.txt").writeText(timeline.joinToString("\n"))
        // Before the fix this page leaked about a megabyte a save: ~60MB here.
        val grown = heapMb() - start
        org.junit.Assert.assertTrue("heap grew ${grown}MB over $saves saves:\n" + timeline.joinToString("\n"), grown < 20)
        // Releasing the old streams must not cost the file its handwriting.
        PdfEditSession.release()
        org.junit.Assert.assertEquals(strokes.size, com.inkslate.data.InkEmbedder.read(file)?.totalStrokes)
    }
}
