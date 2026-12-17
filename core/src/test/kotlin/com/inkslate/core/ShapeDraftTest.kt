package com.inkslate.core

import org.junit.Assert.*
import org.junit.Test

class ShapeDraftTest {
    @Test fun freeformPreviewAndCommitAgreeInEveryDirection() {
        for (kind in listOf(Stamps.Kind.BOX, Stamps.Kind.OVAL)) {
            for (x in listOf(-100f, 100f)) for (y in listOf(-2f, 2f)) {
                val draft = ShapeDraft(kind, 0f, 0f, x, y, false)
                val options = kind.defaults.copy(fill = FillStyle.SOLID, opacity = .6f)
                val preview = draft.build(3, options) { "live" }.single()
                val placed = draft.build(3, options, "group") { "placed" }.single()
                assertEquals(Box.of(0f, 0f, x, y), placed.rectBox())
                assertEquals(preview.points, placed.points)
                assertEquals(FillStyle.SOLID, placed.fill)
                assertEquals(.6f, placed.opacity, .001f)
                assertEquals(kind.name, placed.stamp?.kind)
                assertEquals(3, placed.pageIndex)
            }
        }
    }

    @Test fun snappingAndResizeKeepAnchorAndWeight() {
        val k = Stamps.Kind.OVAL
        val oval = ShapeDraft(k, 50f, 40f, 20f, 90f, true).build(0, k.defaults, "g") { "s" }.single()
        assertEquals(Box(0f, 40f, 50f, 90f), oval.rectBox())
        val next = ShapeDraft.resize(oval, true, false, -50f, 100f, true)
        assertEquals(Box(-50f, 40f, 50f, 140f), next.rectBox())
        assertEquals(oval.baseWidth, next.baseWidth, 0f)
        assertEquals(oval.stamp, next.stamp)
        assertEquals(oval.id, next.id)
    }

    @Test fun linesRetainDirectionAndCollapsedDragsDoNotPlace() {
        val k = Stamps.Kind.LINE
        val line = ShapeDraft(k, 100f, 0f, 0f, 2f, true).build(0, k.defaults) { "l" }.single()
        assertEquals(100f, line.points.first().x, 0f)
        assertEquals(0f, line.points.last().y, .001f)
        assertFalse(ShapeDraft(k, 0f, 0f, 0f, 0f, false).valid)
        assertFalse(ShapeDraft(Stamps.Kind.BOX, 0f, 0f, 100f, 0f, false).valid)
    }

    @Test fun repeatSizeSurvivesShelfReload() {
        val k = Stamps.Kind.BOX
        val shelf = StampShelf().withOptions(k, k.defaults.copy(size = 120f, shapeHeight = 23f))
        val o = StampShelf.decode(shelf.encode()).optionsFor(k)
        assertEquals(23f, ShapeDraft.tapHeight(k, o, o.size, false), 0f)
        assertEquals(120f, ShapeDraft.tapHeight(k, o, o.size, true), 0f)
    }
}
