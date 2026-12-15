package com.inkslate.desktop

import com.inkslate.core.PaperSpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MatchPaperTest {
    @get:Rule val temp = TemporaryFolder()

    private fun seen(b: BlankDocumentFactory.Background, spacing: Float, paper: Int, line: Int, size: BlankDocumentFactory.PageSize = BlankDocumentFactory.PageSize.LETTER): PaperSpec {
        val file = BlankDocumentFactory.create(temp.newFolder(), BlankDocumentFactory.Spec(name = "P", pageSize = size, background = b,
            pageCount = 1, paperColor = paper, lineColor = line, spacing = spacing)).getOrThrow()
        return DesktopSources.open(file)!!.let { s -> try { paperOn(s, 0)!! } finally { s.close() } }
    }

    @Test fun `every paper this app makes is recognised from the page alone`() {
        val white = BlankDocumentFactory.WHITE
        val wrong = ArrayList<String>()
        for (b in BlankDocumentFactory.Background.entries) for (spacing in listOf(14f, 20f, 24f, 31f, 48f))
            for ((paper, line) in listOf(white to PaperSpec.RULING, white to BlankDocumentFactory.LINE_COLORS[2],
                BlankDocumentFactory.PAPER_COLORS[1] to BlankDocumentFactory.LINE_COLORS[0], 0xFF14171B.toInt() to 0xFF8C8C8C.toInt())) {
                val got = seen(b, spacing, paper, line)
                // Fine graph and a grid of half the spacing are the same lines.
                fun cell(name: String, s: Float) = if (name == "GRAPH") "GRID" to s / 2 else name to s
                val want = cell(b.name, spacing); val have = cell(got.background, got.spacing)
                val off = maxOf(Math.abs((got.lineColor shr 16 and 255) - (line shr 16 and 255)), Math.abs((got.lineColor and 255) - (line and 255)))
                val ok = have.first == want.first && got.paperColor == paper &&
                    (b == BlankDocumentFactory.Background.PLAIN || Math.abs(have.second - want.second) < .2f && off <= 30)
                if (!ok) wrong += "${b.name} $spacing paper=%06X line=%06X -> ${got.background} ${got.spacing} paper=%06X line=%06X".format(paper and 0xFFFFFF, line and 0xFFFFFF, got.paperColor and 0xFFFFFF, got.lineColor and 0xFFFFFF)
            }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `a printed worksheet is plain paper, whatever is on it`() {
        val file = java.io.File(temp.newFolder(), "sheet.pdf")
        org.apache.pdfbox.pdmodel.PDDocument().use { doc ->
            val page = org.apache.pdfbox.pdmodel.PDPage(); doc.addPage(page)
            org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page).use { c ->
                val font = org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA)
                for (i in 0 until 40) { c.beginText(); c.setFont(font, 11f); c.newLineAtOffset(60f, 730f - i * 16f); c.showText("A cart of mass 2.0 kg rolls down a ramp of height 0.45 m and then across the floor."); c.endText() }
                // A table, which is even lines but not of the paper.
                for (i in 0..5) { c.moveTo(60f, 90f - i * 12f); c.lineTo(550f, 90f - i * 12f) }; c.stroke()
            }
            doc.save(file)
        }
        val got = DesktopSources.open(file)!!.let { s -> try { paperOn(s, 0)!! } finally { s.close() } }
        assertEquals("PLAIN", got.background); assertEquals(BlankDocumentFactory.WHITE, got.paperColor)
    }

    @Test fun `the preview shows the real number of lines, and says how big they are`() {
        val papers = listOf(
            PaperSpec("RULED", spacing = 20f), PaperSpec("GRID", spacing = 14f), PaperSpec("DOTS", spacing = 18f),
            PaperSpec("CORNELL", spacing = 24f), PaperSpec("MUSIC", spacing = 32f),
            PaperSpec("RULED", paperColor = 0xFF14171B.toInt(), lineColor = 0xFF8C8C8C.toInt(), spacing = 40f)
        )
        val scene = androidx.compose.ui.ImageComposeScene(900, 480, androidx.compose.ui.unit.Density(1f)) {
            InkSlateTheme(false) {
                androidx.compose.foundation.layout.Column {
                    papers.chunked(2).forEach { pair ->
                        androidx.compose.foundation.layout.Row {
                            pair.forEach { com.inkslate.editor.PaperScale(it, 612f, 792f, 96f / 72f, androidx.compose.ui.Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        try {
            java.io.File("build/paper-preview.png").writeBytes(scene.render().encodeToData()!!.bytes)
        } finally { scene.close() }
        assertEquals("20 pt \u00B7 7.1 mm, like college ruled", com.inkslate.editor.spacingInWords(papers[0]))
        assertTrue(com.inkslate.editor.spacingInWords(papers[5]).endsWith("wider than wide ruled"))
    }
}
