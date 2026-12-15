package com.inksheets.core.omr

import com.inksheets.core.InstrumentReader
import kotlin.math.abs
import kotlin.math.roundToInt

/** A playback view only. Corrections, selections and the cursor keep the original file bar IDs. */
class StaffPlayback private constructor(
    val guide: Score,
    val lanes: List<Lane>,
    private val guideNumbers: Map<Int, Int>
) {
    class Lane(val instrument: String?, val bars: Map<Int, Measure>)
    fun guideNumber(source: Int) = guideNumbers[source] ?: source

    companion object {
        /** Use the same page raster as recognition. The joining bar at the left edge is the
         * strongest evidence that closely spaced lines run together, even on scans. */
        fun annotate(read: Recognizer.PageReading, ink: Ink, printed: Printed?): List<Measure> {
            if (read.staves.size < 2) return read.measures
            val seen = hashSetOf<Int>()
            return read.measures.map { m ->
                val staff = read.staves.getOrNull(m.staff)
                if (staff == null || !seen.add(m.staff)) return@map m
                val above = read.staves.getOrNull(m.staff - 1)
                val joined = above != null && connected(ink, above, staff)
                val label = printed?.let { labelAt(it, ink.width, staff) }
                m.copy(staffInstrument = label, joinedAbove = joined)
            }
        }

        private fun connected(ink: Ink, a: Recognizer.Staff, b: Recognizer.Staff): Boolean {
            val space = maxOf(a.space, b.space)
            if (abs(a.left - b.left) > space * 2) return false
            val top = a.lineY(4, a.left).roundToInt()
            val bottom = b.lineY(0, b.left).roundToInt()
            if (bottom - top !in 2..(space * 20).roundToInt()) return false
            val radius = space.roundToInt().coerceAtLeast(1)
            return (a.left - radius..a.left + radius).any { x ->
                (top..bottom).count { y ->
                    val at = x + (b.left - a.left) * (y - top) / (bottom - top)
                    ink[at, y] || ink[at - 1, y] || ink[at + 1, y]
                } >= .88 * (bottom - top + 1)
            }
        }

        private fun labelAt(page: Printed, width: Int, staff: Recognizer.Staff): String? {
            val scale = width / page.width
            val middle = (staff.top + staff.bottom) / 2f
            val text = page.marginText.filter {
                (it.x + it.width) * scale <= staff.left + staff.space * .25f &&
                    abs((it.y - it.size * .3f) * scale - middle) <= staff.space * 3.5f
            }.sortedWith(compareBy({ it.y.roundToInt() }, { it.x }))
            if (text.isEmpty()) return null
            val name = buildString {
                var right = 0f
                for (glyph in text) {
                    if (glyph.x - right > glyph.size * .15f || glyph.x < right - glyph.size) append(' ')
                    append(glyph.name)
                    right = glyph.x + glyph.width
                }
            }
            return InstrumentReader.read(name)?.instrument?.id
        }

        /** Older cache entries have no joining-line evidence. Demand matching *internal*
         * barlines, not just equal page margins or the same number of bars. */
        private fun together(a: List<Measure>, b: List<Measure>, hint: String?): Boolean {
            val first = a.first()
            val next = b.first()
            if (first.page != next.page || next.staff != first.staff + 1) return false
            if (next.joinedAbove == true) return true
            val space = maxOf(first.space, next.space)
            val gap = next.box.top - first.box.bottom
            if (gap < 0 || gap > space * 10 || a.size != b.size) return false
            val pair = first.clef == Clef.TREBLE && next.clef == Clef.BASS
            val labelled = first.staffInstrument != null && next.staffInstrument != null
            if (next.joinedAbove == false && !labelled && hint != "score" && hint != "piano") return false
            if (a.size == 1 && !labelled && hint != "score" && hint != "piano") return false
            if (!pair && !labelled && hint != "score" && (a.size < 3 || gap > space * 6)) return false
            return a.indices.all { abs(a[it].box.right - b[it].box.right) <= space * .6f }
        }

        fun detect(score: Score, hint: String? = null): StaffPlayback? {
            val rows = score.measures.groupBy { it.page to it.staff }.values
            val systems = mutableListOf<MutableList<List<Measure>>>()
            for (row in rows) {
                val prev = systems.lastOrNull()?.last()
                if (prev == null || !together(prev, row, hint)) systems.add(mutableListOf())
                systems.last().add(row)
            }
            if (systems.none { it.size > 1 }) return null

            val guide = mutableListOf<Measure>()
            val numbers = mutableMapOf<Int, Int>()
            val tracks = linkedMapOf<Pair<Int, String?>, MutableMap<Int, Measure>>()
            val known = mutableMapOf<Pair<Int, Int>, String>()
            for (system in systems) {
                // A mismatched bar count can be a missed barline or a collapsed rest. Never
                // discard source bars or shift all later systems to cover an uncertain match.
                if (system.any { row -> row.size != system.first().size ||
                        row.indices.any { row[it].bars != system.first()[it].bars } }) {
                    for (row in system) {
                        guide += row
                        for (m in row) tracks.getOrPut(0 to (row.first().staffInstrument ?: hint)) { linkedMapOf() }[m.number] = m
                    }
                    continue
                }
                val n = system.size
                val labels = system.mapIndexed { i, row ->
                    val key = n to i
                    row.first().staffInstrument?.also { known[key] = it } ?: known[key]
                }.toMutableList()
                if (n in 2..3 && labels.takeLast(2).all { it == null || it == "piano" } &&
                    (hint == "piano" || "piano" in labels ||
                        (hint != "score" && system[n-2].first().clef == Clef.TREBLE && system.last().first().clef == Clef.BASS))) {
                    labels[n-2] = "piano"
                    labels[n-1] = "piano"
                }
                if (labels[0] == null && hint != "score" && (n == 1 || hint != "piano")) labels[0] = hint
                guide += system.first()
                for ((i, row) in system.withIndex()) {
                    val track = tracks.getOrPut(i to labels[i]) { linkedMapOf() }
                    for ((j, m) in row.withIndex()) {
                        val start = system.first()[j].number
                        track[start] = m
                        for (k in 0 until m.bars) numbers[m.number + k] = start + k
                    }
                }
            }
            if (guide.size == score.measures.size) return null
            return StaffPlayback(score.copy(measures = guide), tracks.map { Lane(it.key.second, it.value) }, numbers)
        }
    }
}
