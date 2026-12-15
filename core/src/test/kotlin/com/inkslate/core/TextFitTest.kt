package com.inkslate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFitTest {
    /** Every letter ten points wide at twenty points high, so the sums can be done by eye. */
    private val measure: (String) -> Float = { it.length * 10f }

    private fun box(text: String, fit: TextFit, align: TextAlign = TextAlign.LEFT, w: Float = 106f, h: Float = 56f) = Stroke(
        "t", Stroke.Kind.TEXT, 0xFF000000.toInt(), 1f, listOf(InkPoint(50f, 100f, 1f)),
        text = text, textSize = 20f, align = align, boxWidth = w, boxHeight = h, textFit = fit
    )

    private val long = "one two three four five six"

    @Test fun `spilling down wraps to the width, keeps its size and runs past the bottom`() {
        val set = box(long, TextFit.SPILL_DOWN).setText(measure)
        assertEquals(listOf("one two", "three four", "five six"), set.lines)
        assertEquals(20f, set.size, 0f)
        assertEquals("the box is what was drawn, not what the words need", 156f, set.box.bottom, .01f)
        assertTrue(set.lines.size * 25f > 56f)
    }

    @Test fun `a box with no height of its own grows to its words`() {
        assertEquals(100f + 3 * 25f + 6f, box(long, TextFit.SPILL_DOWN, h = 0f).setText(measure).box.bottom, .01f)
    }

    @Test fun `spilling sideways follows the alignment`() {
        // 27 letters, 270 wide, in a box with room for 100.
        assertEquals(listOf(long), box(long, TextFit.SPILL_SIDES).setText(measure).lines)
        assertEquals("left-aligned runs out to the right", 0f, box(long, TextFit.SPILL_SIDES).setText(measure).offsets[0], .01f)
        assertEquals("right-aligned to the left", -170f, box(long, TextFit.SPILL_SIDES, TextAlign.RIGHT).setText(measure).offsets[0], .01f)
        assertEquals("centred both ways alike", -85f, box(long, TextFit.SPILL_SIDES, TextAlign.CENTER).setText(measure).offsets[0], .01f)
        assertEquals("Spill right", TextFit.SPILL_SIDES.label(TextAlign.LEFT))
        assertEquals("Spill both sides", TextFit.SPILL_SIDES.label(TextAlign.CENTER))
        assertEquals("Spill left", TextFit.SPILL_SIDES.label(TextAlign.RIGHT))
    }

    @Test fun `shrinking puts every word inside and breaks none of them`() {
        val set = box(long, TextFit.SHRINK).setText(measure)
        assertTrue(set.size < 20f)
        assertTrue(set.lines.size * set.size * 1.25f <= 50.1f)
        assertTrue(set.widths.all { it <= 100.1f })
        assertEquals(long, set.lines.joinToString(" "))
        val word = box("incomprehensibilities", TextFit.SHRINK).setText(measure)
        assertEquals(listOf("incomprehensibilities"), word.lines)
        assertTrue(word.widths.single() <= 100.1f)
    }

    @Test fun `shrinking never enlarges, and gives up before it is unreadable`() {
        assertEquals(20f, box("hi", TextFit.SHRINK).setText(measure).size, 0f)
        assertEquals(4f, box("word ".repeat(2000), TextFit.SHRINK).setText(measure).size, .05f)
    }

    @Test fun `spilled words still count as being on the page, but the frame is the box`() {
        val s = box(long, TextFit.SPILL_SIDES, TextAlign.RIGHT)
        assertEquals(50f, s.frameBox().left, .01f)
        assertTrue(s.boundsBox().left < 0f)
        assertTrue(s.hitTest(0f, 110f, 1f))
    }

    @Test fun `resizing the frame re-sets the words without scaling them`() {
        val s = box(long, TextFit.SPILL_DOWN)
        val wider = s.withTextFrame(50f, 100f, 350f, 180f)
        assertEquals(300f, wider.boxWidth, 0f); assertEquals(80f, wider.boxHeight, 0f)
        assertEquals(20f, wider.textSize, 0f)
        assertEquals(listOf(long), wider.wrapLines(measure))
        val fromLeft = s.withTextFrame(156f, 156f, 20f, 60f)
        assertEquals(20f, fromLeft.points[0].x, 0f); assertEquals(60f, fromLeft.points[0].y, 0f)
        assertEquals(136f, fromLeft.boxWidth, 0f)
        assertEquals(MIN_TEXT_BOX, s.withTextFrame(50f, 100f, 52f, 101f).boxWidth, 0f)
    }

    @Test fun `text from before any of this reads back unchanged, and the new setting survives saving`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = false }
        val old = box("hello", TextFit.SPILL_DOWN, w = 0f, h = 0f)
        assertTrue("textFit" !in json.encodeToString(Stroke.serializer(), old))
        assertEquals(old, json.decodeFromString(Stroke.serializer(), json.encodeToString(Stroke.serializer(), old)))
        val shrink = box("hello", TextFit.SHRINK)
        assertEquals(shrink, json.decodeFromString(Stroke.serializer(), json.encodeToString(Stroke.serializer(), shrink)))
    }
}
