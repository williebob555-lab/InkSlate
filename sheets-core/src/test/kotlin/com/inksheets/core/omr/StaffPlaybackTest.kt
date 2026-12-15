package com.inksheets.core.omr

import org.junit.Assert.*
import org.junit.Test

class StaffPlaybackTest {
    private fun row(staff: Int, clef: Clef, instrument: String? = null, joined: Boolean? = null,
                    top: Int = 20 + staff * 95, count: Int = 3) = List(count) { i ->
        Measure(staff * 3 + i + 1, 0, staff, Box(100 + i * 200, top, 300 + i * 200, top + 40),
            10f, clef, Key(0), TimeSig(4, 4), emptyList(),
            staffInstrument = instrument, joinedAbove = joined)
    }

    @Test fun pianoSystemsRetainOriginalBarIds() {
        val bars = row(0, Clef.TREBLE) + row(1, Clef.BASS) +
            row(2, Clef.TREBLE, top = 300) + row(3, Clef.BASS, top = 395)
        val layout = StaffPlayback.detect(Score(bars, 1))!!
        assertEquals(listOf("piano", "piano"), layout.lanes.map { it.instrument })
        assertEquals(listOf(1, 2, 3, 7, 8, 9), layout.guide.measures.map { it.number })
        assertEquals(8, layout.guideNumber(11))
        assertSame(bars[10], layout.lanes.last().bars[8])
    }

    @Test fun separatePartsAndMisalignedLinesStaySequential() {
        val a = row(0, Clef.TREBLE, joined = false)
        assertNull(StaffPlayback.detect(Score(a + row(1, Clef.TREBLE, joined = false), 1)))
        val b = row(1, Clef.BASS).toMutableList()
        b[1] = b[1].copy(box = b[1].box.copy(right = 450))
        assertNull(StaffPlayback.detect(Score(a + b, 1)))
        assertNull(StaffPlayback.detect(Score(a + row(1, Clef.BASS, joined = true, count = 2), 1)))
        assertNull(StaffPlayback.detect(Score(a + row(1, Clef.BASS).map { it.copy(page = 1) }, 2)))
    }

    @Test fun euphoniumAndPianoAreTwoInstrumentsOnOneClock() {
        val rows = row(0, Clef.BASS) + row(1, Clef.TREBLE) + row(2, Clef.BASS)
        val ink = Ink(750, 380)
        for (y in 20..250) ink[100, y] = true
        val staves = List(3) { i ->
            Recognizer.Staff(100, 700, Array(5) { j -> FloatArray(601) { 20f + i * 95 + j * 10 } }, 10f)
        }
        val printed = Printed(750f, 380f, emptyList(), emptyList(), emptyList(),
            marginText = "Euph.".mapIndexed { i, c -> Printed.Symbol(Printed.Kind.OTHER,
                25f + i * 8, 44f, 8f, 12f, name = c.toString()) })
        val read = Recognizer.PageReading(staves, emptyList(), rows, 1, 10f)
        val score = Score(StaffPlayback.annotate(read, ink, printed), 1)
        val restored = Scores.decode(Scores.encode(score))!!
        assertEquals(listOf(false, true, true), restored.measures.chunked(3).map { it.first().joinedAbove })
        val layout = StaffPlayback.detect(restored)!!
        assertEquals(listOf("euphonium", "piano", "piano"), layout.lanes.map { it.instrument })
        assertEquals(3, layout.guide.measures.size)
        assertEquals(listOf(2, 5, 8), layout.lanes.map { it.bars.getValue(2).number })
    }

    @Test fun bandMaintainsIndividualLanesAcrossPages() {
        val ids = listOf("flute", "clarinet", "trumpet", "euphonium", "tuba")
        val rows = ids.flatMapIndexed { i, id -> row(i, if (i < 3) Clef.TREBLE else Clef.BASS, id, i > 0) }
        val next = rows.map { it.copy(page = 1, number = it.number + rows.size, staffInstrument = null) }
        val layout = StaffPlayback.detect(Score(rows + next, 2), "score")!!
        assertEquals(ids, layout.lanes.map { it.instrument })
        assertEquals(listOf(1, 2, 3, 16, 17, 18), layout.guide.measures.map { it.number })
        assertEquals(17, layout.guideNumber(29))
    }
}
