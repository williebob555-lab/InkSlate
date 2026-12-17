package com.inkslate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import com.inkslate.core.InkPoint
import com.inkslate.core.Stroke
import com.inkslate.ink.DrawingView
import com.inkslate.ink.RenderStats
import com.inkslate.ink.StrokeRasteriser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * Arriving at a view whose marks have no outlines yet - just opened, or just zoomed in from a
 * view drawn from tiles - must not build them all in one frame. That froze the screen for
 * 100-180ms on an 8,000-mark notebook. The outlines are built in the background instead, and
 * the view says when everything in it is ready, which is what the opening progress bar waits on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class OutlineHandoffTest {
    private fun mark(i: Int) = Stroke(
        "m-$i", Stroke.Kind.FREEHAND, 0xFF202020.toInt(), 1.5f,
        (0 until 40).map { k -> InkPoint((i * 37 % 560) + 20f + k * 0.8f, (i * 53 % 740) + 20f + (k % 5), 0.6f) }
    )

    @Test fun `a view full of marks without outlines is not built in one frame, and reports when ready`() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val view = DrawingView(activity)
        activity.setContentView(view, android.view.ViewGroup.LayoutParams(600, 800))
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(600, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(800, android.view.View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 600, 800)
        val looper = shadowOf(Looper.getMainLooper())
        val progress = ArrayList<Float>()
        view.onInkProgress = { progress += it }
        view.setPages(listOf(612f to 792f), resetView = true)
        val marks = (0 until 1500).map(::mark)
        view.setStrokes(marks)
        view.setPageBitmap(0, Bitmap.createBitmap(612, 792, Bitmap.Config.ARGB_8888))
        StrokeRasteriser.clearCache()
        looper.idle()

        val frame = Canvas(Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888))
        val missesBefore = RenderStats.cacheMisses
        view.draw(frame)
        looper.idle()
        view.draw(frame)
        // Built here at most a frame's allowance - never the whole view's worth.
        assertTrue("built ${RenderStats.cacheMisses - missesBefore} outlines on the drawing thread",
            RenderStats.cacheMisses - missesBefore <= 2 * 96)

        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until && progress.lastOrNull() != 1f) {
            Thread.sleep(20); looper.idle(); view.invalidate(); view.draw(frame); looper.idle()
        }
        assertEquals("progress went $progress", 1f, progress.lastOrNull())
        assertTrue(marks.none { StrokeRasteriser.needsGeometry(it) })
    }
}
