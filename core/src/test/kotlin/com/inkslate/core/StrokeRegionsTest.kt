package com.inkslate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CancellationException

class StrokeRegionsTest {
    private fun mark(id: String, x: Float, end: Float = x + 10f) = Stroke(
        id = id, kind = Stroke.Kind.FREEHAND, color = 0, baseWidth = 2f,
        points = listOf(InkPoint(x, 10f, 2f), InkPoint(end, 20f, 2f)))

    @Test fun `dense documents return local strokes in paint order without duplicates`() {
        val marks = (0..5000).map { mark("$it", it * 30f) }
        val index = StrokeRegions(marks)
        val region = Box(1000f, 0f, 1500f, 100f)
        val expected = marks.filter { it.boundsBox().expanded(it.baseWidth + 2f).right >= region.left && it.boundsBox().expanded(it.baseWidth + 2f).left <= region.right }
        assertEquals(expected, index.query(region))
        assertSame(index.query(region), index.query(region))
    }

    @Test fun `negative coordinates and cross chunk strokes survive jumps`() {
        val marks = listOf(mark("negative", -300f), mark("long", -5000f, 5000f), mark("near", 0f))
        val index = StrokeRegions(marks)
        assertEquals(listOf(marks[1], marks[2]), index.query(Box(-5f, 0f, 300f, 100f)))
        assertEquals(listOf(marks[0], marks[1]), index.query(Box(-310f, 0f, -280f, 100f)))
    }

    @Test fun `scrolling dense ink matches the refreshed index in paint order`() {
        val marks = List(2000) { i ->
            val x = ((i * 83) % 600).toFloat()
            mark("$i", x, x + 120f)
        }
        val base = StrokeRegions(marks)
        val refreshed = StrokeRegions(marks).apply { refresh(marks) }
        val windows = List(180) { Box(it * 2f, 0f, it * 2f + 300f, 100f) }
        windows.forEach { assertEquals(refreshed.query(it), base.query(it)) }
        fun elapsed(index: StrokeRegions) = kotlin.system.measureNanoTime {
            windows.forEach { index.query(it) }
        } / 1e6
        println("180 ink queries in ms, refreshed ${elapsed(refreshed)}, base ${elapsed(base)}")
    }

    @Test fun `rebuilding after a move or deletion cannot return a cached old view`() {
        val original = mark("moving", 0f)
        val view = Box(-10f, 0f, 100f, 100f)
        assertEquals(listOf(original), StrokeRegions(listOf(original)).query(view))
        val moved = original.copy(points = listOf(InkPoint(2000f, 10f, 2f)))
        assertEquals(emptyList<Stroke>(), StrokeRegions(listOf(moved)).query(view))
        assertEquals(emptyList<Stroke>(), StrokeRegions(emptyList()).query(view))
    }

    @Test fun `refresh overlays one edit without rebuilding or leaking stale cached results`() {
        val marks = (0..5000).map { mark("$it", it * 30f) }
        val index = StrokeRegions(marks)
        val oldView = Box(-10f, 0f, 100f, 100f)
        assertEquals(marks.take(4), index.query(oldView))

        val moved = marks[0].copy(points = listOf(InkPoint(3000f, 10f, 2f)))
        val added = mark("new", 40f)
        val refreshed = listOf(added) + marks.drop(1) + moved
        assertEquals(2, index.refresh(refreshed))
        assertEquals(listOf(added, marks[1], marks[2], marks[3]), index.query(oldView))
        assertEquals(listOf(marks[100], moved), index.query(Box(2990f, 0f, 3020f, 100f)))
    }

    @Test fun `refresh removes a stroke without rebuilding the dense base`() {
        val marks = (0..5000).map { mark("$it", it * 30f) }
        val index = StrokeRegions(marks)
        val withoutFirst = marks.drop(1)
        assertEquals(1, index.refresh(withoutFirst))
        assertEquals(listOf(marks[1], marks[2], marks[3]), index.query(Box(-10f, 0f, 100f, 100f)))
    }

    @Test fun `superseded dense index stops before retaining the whole document`() {
        val marks = (0..5000).map { mark("$it", it * 30f) }
        var checks = 0
        try {
            StrokeRegions(marks) { ++checks > 1 }
            fail("cancelled index should not finish")
        } catch (_: CancellationException) {
            assertTrue(checks > 1)
        }
    }

    @Test fun `editing in place answers exactly as a fresh index after every kind of edit`() {
        val random = java.util.Random(7)
        fun at(id: String) = mark(id, random.nextInt(3000).toFloat(), random.nextInt(3000) + 40f)
        var current = (0 until 1500).map { at("base-$it") }
        val index = StrokeRegions(current)
        val removed = ArrayList<Stroke>()
        var minted = 0
        repeat(600) { step ->
            val next = current.toMutableList()
            when (random.nextInt(6)) {
                0, 1 -> next += at("new-${minted++}")                        // writing
                2 -> if (next.isNotEmpty()) removed += next.removeAt(random.nextInt(next.size)) // erasing
                3 -> if (next.isNotEmpty()) {                                    // moving one
                    val i = random.nextInt(next.size)
                    next[i] = next[i].copy(points = next[i].points.map { it.copy(x = it.x + 400f) }, updatedUtc = step + 1L)
                }
                4 -> if (removed.isNotEmpty()) next.add(random.nextInt(next.size + 1), removed.removeAt(removed.size - 1)) // undo
                5 -> if (next.size > 3) {                                        // splitting one into two
                    val i = random.nextInt(next.size)
                    val old = next.removeAt(i)
                    next.add(i, old.copy(id = old.id + "-a")); next.add(i + 1, old.copy(id = old.id + "-b"))
                }
            }
            index.refresh(next)
            val fresh = StrokeRegions(next)
            repeat(3) {
                val x = random.nextInt(3200) - 100f; val y = random.nextInt(60).toFloat()
                val window = Box(x, y - 50f, x + 400f, y + 50f)
                assertEquals("step $step", fresh.query(window), index.query(window))
            }
            current = next
        }
    }

    @Test fun `a pen-up on a dense page costs the stroke, not the page`() {
        val marks = (0 until 8300).map { mark("$it", (it % 900) * 3f, (it % 900) * 3f + 12f) }
        val index = StrokeRegions(marks)
        var page = marks
        repeat(50) { page = page + mark("warm-$it", 5f) ; index.refresh(page) }
        val started = System.nanoTime()
        repeat(400) { page = page + mark("w-$it", 5f); index.refresh(page) }
        val perStrokeUs = (System.nanoTime() - started) / 1000 / 400
        println("refresh after one stroke on 8,300 marks: ${perStrokeUs}us")
        // The copy of the list is the only whole-page work left; a full rebuild of the maps was
        // several times this on the laptop and 38ms on the tablet.
        assertTrue("refresh took ${perStrokeUs}us per stroke", perStrokeUs < 2_000)
    }
}
