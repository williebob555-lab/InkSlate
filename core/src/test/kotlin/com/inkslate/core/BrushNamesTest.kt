package com.inkslate.core

import org.junit.Assert.*
import org.junit.Test

class BrushNamesTest {
    private fun line(brush: BrushType) = Stroke("a", Stroke.Kind.FREEHAND, 0xFF000000.toInt(), 1.2f,
        listOf(InkPoint(0f, 0f, 1.2f), InkPoint(9f, 9f, 1.2f)), brush = brush)

    @Test fun `there are ten brushes and the fineliner never varies`() {
        assertEquals(10, BrushType.entries.size)
        for (pressure in listOf(0f, .3f, 1f)) for (dynamics in listOf(0f, 1f, 3f))
            assertEquals(1.2f, BrushType.FINELINER.widthFor(1.2f, pressure, dynamics), .0001f)
    }

    @Test fun `a document never names a brush older builds cannot read`() {
        val text = InkDocument.JSON.encodeToString(Stroke.serializer(), line(BrushType.FINELINER))
        assertFalse(text, text.contains("FINELINER"))
        val older = setOf("BALLPOINT", "GEL", "FOUNTAIN", "PENCIL", "MARKER", "BRUSH", "INK_BRUSH", "HIGHLIGHTER", "CALLIGRAPHY")
        BrushType.entries.forEach { assertTrue("${it.name} is kept as ${it.stored}", it.stored.name in older) }
    }

    @Test fun `known brushes are read back and an unknown one costs only its character`() {
        BrushType.entries.filter { it.stored == it }.forEach {
            val text = InkDocument.JSON.encodeToString(Stroke.serializer(), line(it))
            assertEquals(line(it), InkDocument.JSON.decodeFromString(Stroke.serializer(), text))
        }
        val text = InkDocument.JSON.encodeToString(Stroke.serializer(), line(BrushType.GEL)).replace("GEL", "QUILL_OF_2030")
        assertEquals(line(BrushType.BALLPOINT), InkDocument.JSON.decodeFromString(Stroke.serializer(), text))
    }
}
