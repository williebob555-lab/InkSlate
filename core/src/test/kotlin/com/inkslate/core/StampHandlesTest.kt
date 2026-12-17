package com.inkslate.core

import com.inkslate.core.Stamps.Kind
import org.junit.Assert.*
import org.junit.Test

class StampHandlesTest {
    private var id = 0
    private fun next() = "stroke" + id++
    private fun sample(kind: Kind) = Stamps.build(kind, Box(0f, 0f, 200f, 200f),
        2, kind.defaults, "group", ::next).map { it.copy(layerMask = AnnotationLayers.TWO) }

    @Test fun vertexMovesWithoutMovingOtherCornersAndSurvivesShelfReload() {
        val handles = StampHandles.of(sample(Kind.TRIANGLE))!!
        val moved = handles.drag(0, -50f, -20f, ::next)!!
        val points = StampHandles.of(moved)!!.points
        assertEquals(StampHandles.Point(-50f, -20f), points[0])
        assertEquals(handles.points.drop(1), points.drop(1))
        assertTrue(moved.all { it.layerMask == 2 && it.stamp?.group == "group" && it.pageIndex == 2 })
        val options = moved.first().stamp!!.options
        val saved = StampShelf().savePreset("Triangle", Kind.TRIANGLE, options)
        val restored = StampShelf.decode(saved.encode())
        assertEquals(options, restored.presets.single().options)
        assertTrue(restored.removePreset(restored.presets.single()).presets.isEmpty())
        assertTrue(StampShelf.decode("{}").presets.isEmpty())
    }

    @Test fun cubeDepthAndBothAngleArmsAreIndependent() {
        val cube = StampHandles.of(sample(Kind.CUBE))!!
        val deep = cube.drag(0, 120f, 80f, ::next)!!
        assertEquals(.4f, deep.first().stamp!!.options.cubeDepth, .001f)
        val angle = StampHandles.of(sample(Kind.ANGLE))!!
        val right = angle.drag(2, 30f, 6f, ::next)!!
        assertEquals(90f, right.first().stamp!!.options.angleDegrees!!, .001f)
        val shifted = StampHandles.of(right)!!.drag(1, 180f, 20f, ::next)!!
        assertEquals(45f, shifted.first().stamp!!.options.angleDegrees!!, .001f)
    }

    @Test fun gridOriginMovesWithoutChangingItsSpan() {
        val original = sample(Kind.COORD_GRID)
        val before = original.first().stamp!!.options
        val next = StampHandles.of(original)!!.drag(0, 50f, 150f, ::next)!!
        val after = next.first().stamp!!.options
        assertEquals(before.rangeTo - before.rangeFrom, after.rangeTo - after.rangeFrom, .001f)
        assertEquals(before.yTo - before.yFrom, after.yTo - after.yFrom, .001f)
        assertEquals(50f, StampHandles.of(next)!!.points.single().x, .01f)
        assertEquals(150f, StampHandles.of(next)!!.points.single().y, .01f)
        assertEquals(2f to 2f, Stamps.resizeFactors(Kind.COORD_GRID, 2f, 1f))
    }

    @Test fun selectingOneComponentStaysOnItsOwnLayerAndPage() {
        val original = sample(Kind.CUBE)
        val all = original + original.map { it.copy(id = next(), layerMask = 1) } +
            original.map { it.copy(id = next(), pageIndex = 3) }
        assertEquals(original.map { it.id }.toSet(), Stamps.selectionIds(all, original.take(1)))
    }
}
