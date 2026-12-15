package com.inkslate.desktop

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.rememberTextMeasurer
import com.inkslate.core.Box
import com.inkslate.core.PageLayout
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentLinkedQueue

@OptIn(ExperimentalTestApi::class)
class PageMotionTest {
    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @Test fun `a distant scanned page renders and reuses its dimensions and pixels`() {
        val file = temp.newFile("long-book.pdf")
        PDDocument().use { pdf ->
            repeat(300) { pdf.addPage(PDPage()) }
            val sheet = BufferedImage(2448, 3168, BufferedImage.TYPE_INT_RGB)
            val g = sheet.createGraphics()
            try {
                g.color = java.awt.Color.WHITE
                g.fillRect(0, 0, sheet.width, sheet.height)
                g.color = java.awt.Color.BLACK
                g.fillRect(612, 792, 1224, 1584)
            } finally {
                g.dispose()
            }
            PDPageContentStream(pdf, pdf.getPage(257)).use {
                it.drawImage(JPEGFactory.createFromImage(pdf, sheet), 0f, 0f, 612f, 792f)
            }
            pdf.save(file)
        }
        PdfSource(file, detached = true).use { source ->
            val dims = List(source.pageCount) { source.pageDim(it) }
            val start = System.nanoTime()
            val preview = requireNotNull(source.render(257, OVERVIEW_PX))
            val elapsed = (System.nanoTime() - start) / 1e6
            println("Page 258 cold preview in ms $elapsed")
            assertTrue(preview === source.render(257, OVERVIEW_PX))
            assertTrue(dims[257] === source.pageDim(257))
            val pixels = preview.toPixelMap()
            assertTrue(pixels[10, 10].red > .9f)
            assertTrue(pixels[preview.width / 2, preview.height / 2].red < .1f)
        }
    }

    @Test fun `a distant turn needs no camera change to start loading`() {
        val requests = ConcurrentLinkedQueue<Pair<Int, Int>>()
        val source = object : DesktopSource {
            override val pageCount = 300
            override val kind = "pdf"
            override fun pageDim(index: Int) = PageDim(400f, 600f)
            override fun render(index: Int, targetWidthPx: Int): ImageBitmap {
                requests.add(index to targetWidthPx)
                return ImageBitmap(40, 60).frozen()
            }
            override fun close() = Unit
        }
        val page = mutableIntStateOf(0)
        val layout = androidx.compose.runtime.mutableStateOf(PageLayout.SINGLE)
        val camera = Viewport()
        val tools = ToolState()
        runDesktopComposeUiTest(width = 400, height = 600) {
            // Move the camera on successive frames before the sharpening delay expires.
            mainClock.autoAdvance = false
            setContent {
                DocumentCanvas(
                    source, camera, layout.value, page.intValue, {}, mutableListOf(),
                    emptySet(), {}, tools, rememberTextMeasurer(), PageFilter.NONE,
                    { "id" }, {}, {}, { _, _, _, _ -> }
                )
            }
            fun awaitSharp(index: Int) {
                repeat(100) {
                    mainClock.advanceTimeBy(16)
                    if (requests.any { it.first == index && it.second != OVERVIEW_PX }) return
                    Thread.sleep(3)
                }
                error("No sharp request for $index in $requests")
            }
            awaitSharp(0)
            page.intValue = 257
            awaitSharp(257)
            assertTrue(requests.contains(257 to OVERVIEW_PX))
            layout.value = PageLayout.VERTICAL
            mainClock.advanceTimeBy(32)
            // Keep moving every frame. A trailing debounce would show nothing here.
            repeat(20) {
                camera.panTo(0f, 626f * 150 + it)
                mainClock.advanceTimeBy(16)
                Thread.sleep(3)
            }
            assertTrue(requests.contains(150 to OVERVIEW_PX))
        }
    }

    @Test fun `during a throw the visible page always precedes either neighbour`() {
        val slots = List(300) { PageSlot(it, 400f, 600f, 0f, 626f * it) }
        val camera = Viewport().apply {
            content = Box(0f, 0f, 400f, 626f * slots.size)
            viewSize = Size(400f, 600f)
        }
        for (index in listOf(2, 57, 200, 291, 120)) {
            camera.panTo(0f, index * 626f)
            val order = previewOrder(slots, camera, PageLayout.VERTICAL, 0)
            assertEquals(index, order.first())
            assertEquals(setOf(index - 1, index, index + 1), order.toSet())
            assertEquals(listOf(index), order.filter { slots[it].box.intersects(camera.pageWindow()) })
        }
    }

    @Test fun `cache retains scan colours after background compression and readback`() {
        PageCache.forgetMemory()
        val key = java.util.UUID.randomUUID().toString()
        val image = BufferedImage(30, 40, BufferedImage.TYPE_INT_RGB)
        image.setRGB(7, 25, 0x1256ef)
        val bitmap = image.toComposeImageBitmap().frozen()
        PageCache.remember(key, bitmap)
        PageCache.persist(key, image)
        assertTrue(bitmap === PageCache.get(key))
        PageCache.forgetMemory()
        assertEquals(bitmap.toPixelMap()[7, 25], PageCache.get(key)!!.toPixelMap()[7, 25])
    }
}
