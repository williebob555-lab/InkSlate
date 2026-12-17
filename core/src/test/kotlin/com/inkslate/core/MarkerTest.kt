package com.inkslate.core

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class MarkerTest {
    private fun mark(vararg xs: Float) = Stroke(
        "test", Stroke.Kind.FREEHAND, 0xff000000.toInt(), 12f, xs.map { InkPoint(it, 20f, 12f) },
        brush = BrushType.HIGHLIGHTER, roundMarker = true
    )

    @Test fun swipeSnapsInEitherDirectionButLoopsAndRetracingStayInk() {
        assertTrue(TextSearch.isHighlightSwipe(mark(0f, 20f, 60f)))
        assertTrue(TextSearch.isHighlightSwipe(mark(60f, 20f, 0f)))
        assertFalse(TextSearch.isHighlightSwipe(mark(0f, 60f, 10f, 80f)))
        val loop = mark(0f, 20f, 40f).copy(points = listOf(
            InkPoint(0f, 20f, 12f), InkPoint(20f, 60f, 12f), InkPoint(40f, 20f, 12f)))
        assertFalse(TextSearch.isHighlightSwipe(loop))
    }

    @Test fun freehandMarkerSurvivesReloadAndOlderBarsStayFlat() {
        val round = mark(0f, 20f, 60f)
        val restored = Json.decodeFromString(Stroke.serializer(), Json.encodeToString(Stroke.serializer(), round))
        assertFalse(restored.usesFlatTip)
        assertFalse(restored.usesOutlineRender)
        assertEquals(.38f, restored.effectiveAlpha, .001f)
        val old = Json.encodeToString(Stroke.serializer(), round.copy(roundMarker = false))
        assertFalse(old.contains("roundMarker"))
        assertTrue(Json.decodeFromString(Stroke.serializer(), old).usesFlatTip)
        assertTrue(round.copy(brush = BrushType.MARKER).usesFlatTip)
    }
}
