package com.inkslate

import com.inkslate.core.AnnotationLayers
import com.inkslate.core.EraserMode
import com.inkslate.core.InkPoint
import com.inkslate.core.LayerFilter
import com.inkslate.core.ScribbleErase
import com.inkslate.core.Stroke
import com.inkslate.ink.DrawingView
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
class ScribbleOverlapTest {
    private fun annotation(y: Float, layer: Int = AnnotationLayers.ONE, page: Int = 0) = Stroke(
        "original", Stroke.Kind.FREEHAND, 0xFF000000.toInt(), 2f,
        (0..100).map { InkPoint(it.toFloat(), y, 2f) }, layerMask = layer, pageIndex = page
    )

    private fun view(vararg annotations: Stroke) = DrawingView(RuntimeEnvironment.getApplication()).apply {
        setStrokes(annotations.toList())
        scribbleErase = true
        scribbleSensitivity = 1f
        scribbleMinimumSpeedDpPerSecond = 80f
        recordLayerMask = AnnotationLayers.ONE
        penConfig.eraserMode = EraserMode.STROKE
        set(this, "liveLayerMask", AnnotationLayers.ONE)
    }

    private fun scratch(view: DrawingView, width: Float = 4f) {
        val points = (0..6).map { InkPoint(if (it % 2 == 0) 20f else 80f, 40f, width) }
        val motion = points.mapIndexed { i, p -> ScribbleErase.MotionSample(p.x, p.y, i * 20L) }
        assertTrue("exercise a recognised scratch", ScribbleErase.isScribble(points, motion, 1f, 80f))
        set(view, "live", ArrayList(points))
        set(view, "liveWidth", width)
        @Suppress("UNCHECKED_CAST")
        val recorded = DrawingView::class.java.getDeclaredField("scribbleMotion")
            .apply { isAccessible = true }.get(view) as MutableList<ScribbleErase.MotionSample>
        recorded.addAll(motion)
        DrawingView::class.java.getDeclaredMethod("commitLive", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(view, false)
    }

    private fun set(view: DrawingView, name: String, value: Any) {
        DrawingView::class.java.getDeclaredField(name).apply { isAccessible = true }.set(view, value)
    }

    private fun assertKept(original: Stroke?, width: Float = 4f) {
        val view = view(*listOfNotNull(original).toTypedArray())
        scratch(view, width)
        val result = view.strokesSnapshot()
        assertEquals(if (original == null) 1 else 2, result.size)
        if (original != null) assertTrue(result.contains(original))
        assertEquals(7, result.single { it.id != original?.id }.points.size)
        view.undo()
        assertEquals(listOfNotNull(original), view.strokesSnapshot())
    }

    @Test fun `recognised scribble on empty paper stays ink`() = assertKept(null)

    @Test fun `nearby annotation outside visible scratch width is untouched`() = assertKept(annotation(46f))

    @Test fun `thin scratch has no invisible minimum eraser radius`() = assertKept(annotation(43f), 1f)

    @Test fun `annotation on another page cannot consume scratch`() = assertKept(annotation(40f, page = 1))

    @Test fun `annotation on another layer cannot consume scratch`() = assertKept(annotation(40f, layer = AnnotationLayers.TWO))

    @Test fun `overlapping scratch erases and undo restores the annotation`() {
        val original = annotation(40f)
        val view = view(original)
        scratch(view)
        assertTrue(view.strokesSnapshot().isEmpty())
        view.undo()
        assertEquals(listOf(original), view.strokesSnapshot())
        view.redo()
        assertTrue(view.strokesSnapshot().isEmpty())
    }

    @Test fun `erasing an overlapping annotation leaves its nearby neighbor intact`() {
        val crossed = annotation(40f)
        val neighbor = annotation(46f).copy(id = "neighbor")
        val view = view(crossed, neighbor)
        scratch(view)
        assertEquals(listOf(neighbor), view.strokesSnapshot())
        view.undo()
        assertEquals(setOf(crossed, neighbor), view.strokesSnapshot().toSet())
    }

    @Test fun `filter still overrides recording when scratch overlaps ink`() {
        val original = annotation(40f, layer = AnnotationLayers.TWO)
        val view = view(original)
        @Suppress("UNCHECKED_CAST")
        val filters = DrawingView::class.java.getDeclaredField("layerFilters")
            .apply { isAccessible = true }.get(view) as MutableList<LayerFilter>
        filters.add(LayerFilter(0, AnnotationLayers.TWO, 0f, 20f, 100f, 60f))
        scratch(view)
        assertTrue(view.strokesSnapshot().isEmpty())
        assertEquals(AnnotationLayers.ONE, view.recordLayerMask)
        view.undo()
        assertEquals(listOf(original), view.strokesSnapshot())
    }

    // A 2x2 table whose middle line runs exactly where the scratch goes.
    private val table = Stroke("table", Stroke.Kind.TABLE, -1, 2f,
        listOf(InkPoint(0f, 0f, 2f), InkPoint(100f, 80f, 2f)), rows = 2, cols = 2, cells = listOf("", "", "", ""))

    @Test fun `a table is never scratched out, so the scratch stays ink`() = assertKept(table)

    @Test fun `scratching handwriting in a table erases the writing and keeps the table`() {
        val writing = annotation(40f)
        val view = view(table, writing)
        scratch(view)
        assertEquals(listOf(table), view.strokesSnapshot())
        view.undo()
        assertEquals(setOf(table, writing), view.strokesSnapshot().toSet())
    }
}
