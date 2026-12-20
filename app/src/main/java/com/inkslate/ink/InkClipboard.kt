package com.inkslate.ink

import android.graphics.RectF
import com.inkslate.editor.ClipboardHistory
import com.inkslate.editor.InkClip

/**
 * Process-wide clipboard for drawn objects.
 *
 * Lives outside any one document so a diagram can be lifted from one assignment and dropped into
 * another, which is most of the point: redrawing the same axes or the same circuit symbol every
 * week is exactly the busywork this app is supposed to remove.
 *
 * Contents survive page changes and document changes, but not app restarts - a persistent
 * clipboard would be surprising, and stale content is worse than none.
 */
object InkClipboard {

    val isEmpty: Boolean get() = ClipboardHistory.latest == null
    val count: Int get() = ClipboardHistory.latest?.let {
        it.strokes.size + (it.circuit?.let { c -> c.components.size + c.wires.size } ?: 0)
    } ?: 0

    fun put(strokes: List<Stroke>, pageWidth: Float, pageHeight: Float,
            circuit: com.inkslate.core.CircuitDiagram? = null) {
        ClipboardHistory.put(strokes, circuit)
    }

    fun clear() {
        ClipboardHistory.clear()
    }

    /** Bounding box of the clipboard contents, in their original page coordinates. */
    fun bounds(): RectF? = ClipboardHistory.latest?.bounds?.toRectF()

    /**
     * Objects ready to drop onto a page of the given size, centred on ([atX], [atY]).
     *
     * If the copied material is wider or taller than the destination page it is scaled down to
     * fit, rather than pasting something partly off the paper where it cannot be saved.
     */
    fun paste(
        ids: com.inkslate.data.StrokeIdGen,
        atX: Float,
        atY: Float,
        pageWidth: Float,
        pageHeight: Float,
        clip: InkClip? = ClipboardHistory.latest
    ): List<Stroke> {
        val src = clip?.bounds?.toRectF() ?: return emptyList()
        val now = System.currentTimeMillis()

        val fitScale = minOf(
            1f,
            (pageWidth * 0.9f) / src.width().coerceAtLeast(0.01f),
            (pageHeight * 0.9f) / src.height().coerceAtLeast(0.01f)
        )

        val m = android.graphics.Matrix().apply {
            postTranslate(-src.centerX(), -src.centerY())
            if (fitScale < 1f) postScale(fitScale, fitScale)
            postTranslate(atX, atY)
        }

        return clip.strokes.map { it.transformed(m, ids.next()).copy(updatedUtc = now) }
    }
}
