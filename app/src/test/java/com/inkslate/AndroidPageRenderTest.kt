package com.inkslate

import android.graphics.Bitmap
import android.graphics.Color
import com.inkslate.ink.DrawingView
import com.inkslate.ink.PageLayout
import com.inkslate.pdf.PageCache
import com.inkslate.ui.editor.PageRequest
import com.inkslate.ui.editor.pageRenderPlan
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidPageRenderTest {
    @Test fun scrollingPreviewsEveryVisiblePageBeforeUpgrading() {
        val jobs = pageRenderPlan(listOf(255, 256, 257, 258), listOf(256, 257), 257,
            PageLayout.VERTICAL, 1500, true) { 0 }
        assertEquals(listOf(257, 256, 257, 256, 255, 258), jobs.map { it.page })
        assertEquals(listOf(576, 576, 1500, 1500, 576, 576), jobs.map { it.widthPx })
        val moved = pageRenderPlan(listOf(257, 258, 259), listOf(258), 258,
            PageLayout.VERTICAL, 1500, true) { if (it == 259) 0 else 576 }
        assertEquals(listOf(PageRequest(258, 1500, false), PageRequest(259, 576, true)), moved)
    }

    @Test fun singlePageMusicUpgradesOpeningPreviewAndPreparesFullNeighbours() {
        val jobs = pageRenderPlan(listOf(7, 8, 9, 10), listOf(8), 8, PageLayout.SINGLE, 1248, true) {
            when (it) { 7 -> 1248; 8 -> 1024; else -> 0 }
        }
        assertEquals(listOf(8, 9, 10), jobs.map { it.page })
        assertTrue(jobs.all { it.widthPx == 1248 && !it.preview })
        assertEquals(listOf(PageRequest(0, 800, false)),
            pageRenderPlan(listOf(0), listOf(0), 0, PageLayout.SINGLE, 800, false) { 0 })
    }

    @Test fun previewOwnershipSurvivesRelayoutAndEvictionResetsQuality() {
        val view = DrawingView(RuntimeEnvironment.getApplication())
        view.layout(0, 0, 600, 800)
        val pages = List(2) { 600f to 800f }
        view.setPages(pages, true)
        val small = Bitmap.createBitmap(100, 150, Bitmap.Config.ARGB_8888)
        view.setPageBitmap(0, small, 576)
        view.setPages(pages, false)
        assertEquals(576, view.bitmapQuality(0))
        val large = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        view.setPageBitmap(0, large, 1500)
        assertTrue(small.isRecycled)
        assertEquals(1500, view.bitmapQuality(0))
        view.retainBitmaps(listOf(1), 0)
        assertTrue(large.isRecycled)
        assertEquals(0, view.bitmapQuality(0))
    }

    @Test fun cachedPixelsSurviveImmediateRecycleAndSmallerBufferReuse() {
        val context = RuntimeEnvironment.getApplication()
        PageCache.init(context)
        for (size in listOf(512, 81)) {
            val key = java.util.UUID.randomUUID().toString()
            val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.WHITE)
            image.setPixel(7, size - 1, Color.BLUE)
            val deadline = System.nanoTime() + 15_000_000_000L
            // A page can be read back a moment before the writer is free for the next one.
            while (PageCache.busy && System.nanoTime() < deadline) Thread.sleep(5)
            PageCache.put(key, image)
            image.recycle()
            var cached = PageCache.get(key)
            while (cached == null && System.nanoTime() < deadline) {
                Thread.sleep(10)
                cached = PageCache.get(key)
            }
            val restored = requireNotNull(cached)
            assertEquals(size, restored.width)
            assertEquals(Color.WHITE, restored.getPixel(0, 0))
            assertEquals(Color.BLUE, restored.getPixel(7, size - 1))
            restored.recycle()
        }
    }
}
