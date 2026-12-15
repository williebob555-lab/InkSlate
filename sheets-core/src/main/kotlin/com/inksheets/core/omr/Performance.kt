package com.inksheets.core.omr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Written music as a player would play it, not as a machine: the notes it says, how loud its
 * dynamics and hairpins say (mf until told), accents and marcatos leant on, staccatos short,
 * tenutos and slurred notes held full and joined, tied notes held through - not struck again - a
 * fermata held over, a ritardando slowing to its "a tempo", an accelerando pressing on. What a
 * bar does not say, it plays plainly. Each bar as long as its time (a pickup as its notes - see
 * [Measure.playedQuarters]), stretched where the tempo gives.
 */
object Performance {
    /** The tones, where each bar starts (samples from [at]), its number, and the whole length. */
    class Played(val tones: List<Synth.Tone>, val barStarts: LongArray, val barNumbers: IntArray, val length: Long)

    /** One printed system has one clock. Each lane keeps its own clef, dynamics and ties. */
    class Staff(val lane: StaffPlayback.Lane, val transpose: Int, val patch: Synth.Patch, val drums: DrumKind?)

    internal fun playStaves(bars: List<Measure>, staves: List<Staff>, bpm: Double, rate: Int, at: Long): Played {
        val lengths = barLengths(bars)
        val plans = staves.map { staff ->
            Interpretation.analyse(bars.map { staff.lane.bars[it.number] }, lengths, staff.drums)
        }
        val map = Interpretation.tempoMap(plans, bpm)
        val gain = 1f / kotlin.math.sqrt(staves.size.toFloat())
        val tones = ArrayList<Synth.Tone>()
        for ((i, staff) in staves.withIndex()) {
            tones += Interpretation.tones(plans[i], map, rate, staff.transpose, staff.patch, at, gain, staff.drums)
        }
        val timeline = plans.first()
        tones += clicks(bars, timeline.barQ, map, rate, at)
        return Played(tones, LongArray(bars.size) { Math.round(map.seconds(timeline.barQ[it]) * rate) },
            IntArray(bars.size) { bars[it].number }, Math.round(map.seconds(timeline.totalQ) * rate))
    }

    /** How loud each dynamic is played, 0-1 (mf 0.68). */
    val LEVELS = mapOf("ppp" to 0.2f, "pp" to 0.28f, "p" to 0.38f, "mp" to 0.54f, "mf" to 0.68f, "f" to 0.87f, "ff" to 0.98f, "fff" to 1.06f)

    /**
     * Bar lengths for a performed passage. A clearly read short bar can be a pickup or a final
     * partial bar, but treating every internally under-filled green reading as a pickup makes one
     * missed note collapse the timeline and sends the playback marker racing across the page.
     * Preserve short bars at musical boundaries; hold an isolated internal short read to its time.
     */
    internal fun barLengths(bars: List<Measure>): DoubleArray = DoubleArray(bars.size) { i ->
        val m = bars[i]
        val written = m.time.quarters * m.bars
        val read = m.playedQuarters
        val short = m.bars == 1 && read < written - 1e-6
        val boundary = m.number <= 1 || m.showsTime || i == bars.lastIndex || bars.getOrNull(i + 1)?.showsTime == true
        if (short && !boundary) written else read
    }

    /** A dynamic that strikes one note hard and then returns ("sfz"), or drops at once after ("fp"). */
    private val STRUCK = setOf("sf", "sfz", "sffz", "fz", "rfz", "rf", "sfp", "fp", "sfzp")

    /**
     * [bars] (in the order played) at [bpm] quarter notes a minute, [rate] samples a second, as
     * [patch] sounds them ([transpose] semitones written above sounding), from sample [at]: the
     * whole passage planned first and played as a player would ([Interpretation]).
     */
    fun play(bars: List<Measure>, bpm: Double, rate: Int, transpose: Int, patch: Synth.Patch, at: Long = 0L,
             /** Drums: the drums each note is, in place of its pitches (see [DrumKind]). */
             drums: DrumKind? = null,
             /** The metronome's click with it, on the music's own beats (its ritardandos and fermatas too). */
             click: Boolean = false): Played {
        val lengths = barLengths(bars)
        val plan = Interpretation.analyse(bars, lengths, drums)
        val map = Interpretation.tempoMap(listOf(plan), bpm, ensemble = false)
        val tones = ArrayList(Interpretation.tones(plan, map, rate, transpose, patch, at, 1f, drums))
        if (click) tones += clicks(bars, plan.barQ, map, rate, at)
        val starts = LongArray(bars.size) { Math.round(map.seconds(plan.barQ[it]) * rate) }
        val numbers = IntArray(bars.size) { bars[it].number }
        return Played(tones, starts, numbers, Math.round(map.seconds(plan.totalQ) * rate))
    }

    /** A click on every beat of [bars] (higher on the bar's first), at the times [map] gives them. */
    fun clicks(bars: List<Measure?>, barQ: DoubleArray, map: Interpretation.TempoMap, rate: Int, at: Long = 0L): List<Synth.Tone> {
        val out = ArrayList<Synth.Tone>()
        for (i in bars.indices) {
            val time = bars[i]?.time ?: bars.take(i).lastOrNull { it != null }?.time ?: TimeSig(4, 4)
            // Six-eight and its kind beat in dotted quarters; everything else in its written beat.
            val beat = if (time.beatType == 8 && time.beats % 3 == 0 && time.beats > 3) 1.5 else 4.0 / time.beatType
            var q = barQ[i]; var first = true
            while (q < barQ[i + 1] - 1e-6) {
                out += Synth.Tone(if (first) 88 else 81, at + Math.round(map.seconds(q) * rate), (rate * 0.03).toLong(), if (first) 0.9f else 0.6f, Synth.CLICK)
                q += beat; first = false
            }
        }
        return out
    }
}
