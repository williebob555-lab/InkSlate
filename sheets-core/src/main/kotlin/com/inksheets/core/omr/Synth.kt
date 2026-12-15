package com.inksheets.core.omr

import com.inksheets.core.sampler.SampledInstrument
import com.inksheets.core.sampler.SampledVoice
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * A small instrument of its own, the same on every device: notes played as a sum of harmonics
 * shaped like the instrument's family - brass bright and rising into the note, a clarinet's odd
 * harmonics, a flute's breath, strings' saw, mallets and plucked bass dying away - with an
 * envelope and a little vibrato. Enough to hear what a bar is meant to sound like, not to stand in
 * for the player.
 */
/**
 * How the instrument phrases: the knobs that were taste calls, in one place. A slur on a wind or
 * brass instrument changes pitch almost at once ([pitchBreakMs]) and the sound softens and darkens
 * for a moment ([dipDb] over [dipMs]) as the lips or reed move - then the new note is full. Notes
 * that are not slurred are let go with a short clean release ([releaseMs]) and leave a silence
 * ([gap] of the note, at least [gapMinMs]) before the next is tongued.
 */
object Feel {
    class Setting(val pitchBreakMs: Double, val dipDb: Double, val dipMs: Double, val gap: Double, val releaseMs: Double, val gapMinMs: Double)

    val A = Setting(pitchBreakMs = 6.0, dipDb = 1.0, dipMs = 20.0, gap = 0.10, releaseMs = 25.0, gapMinMs = 40.0)
    val B = Setting(pitchBreakMs = 10.0, dipDb = 2.0, dipMs = 40.0, gap = 0.15, releaseMs = 25.0, gapMinMs = 40.0)
    /** The best judgment of a real euphonium player: a quick change, a soft break, a clear but not long gap. */
    val C = Setting(pitchBreakMs = 8.0, dipDb = 1.5, dipMs = 30.0, gap = 0.12, releaseMs = 25.0, gapMinMs = 40.0)

    @Volatile var now: Setting = C

    /**
     * How a tongued or articulated note begins (a taste call, to listen to):
     * A - a fast raised-cosine attack (marcato 6 ms .. accent 7 ms, staccato 8 ms, plain a quick "da"), bright from the first
     *     millisecond with a strike boost on the upper harmonics settling over 40 ms.
     * B - no strike boost; attacks 12-18 ms (accents), 25 ms plain; harmonic n enters 1.75 ms x (n-1) after the first (at most
     *     20 ms); a +1.5 dB overshoot peaking at 35 ms, settled by 120 ms, on accents and marcatos.
     * C - brass physics: the buzz grows over 30 ms (15 ms for a marcato) and each upper partial n follows the instantaneous
     *     amplitude as amp^(0.35 (n-1)): every note starts dark and blooms; firmness is faster growth and a touch more level.
     * D - C plus an air "t": 10 ms of soft noise, low-passed, 30 dB under the note, on accents, marcatos and staccatos.
     */
    @Volatile var onset: Char = 'D'

    /** How expressive the vibrato is: 1 as measured from the recordings, more for wider swings of depth and rate, 0 for steady. */
    @Volatile var expression: Double = 1.0

    /** A slow drift of the vibrato's depth and rate, as a share (0 none; 0.02 a hair, over seconds). */
    @Volatile var drift: Double = 0.0
}

/**
 * A vibrato as a player plays it, planned over a note or a slurred line of notes: it comes in after a moment and swells, may
 * grow or ease through the note, tapers before it lets go, and is never steady - its depth and its rate wander (smooth random
 * curves from [seed], so a render repeats). Depth in cents (peak), rate in Hz, times in seconds from [origin] (a sample).
 * The statistics are those of recorded euphonium playing: rate 4.8 Hz +/- 11% between notes and 15% within, depth 12 cents
 * +/- 28% between notes and 40% within, a first cycle 0.2 s in, depth growing through a held note.
 */
class Vibrato(
    val origin: Long, val seed: Long,
    val depth: Double, val rate: Double,
    val delay: Double, val swell: Double,
    /** From the origin to the end of the line (s). */
    val span: Double,
    /** Depth is x(1 + growth (u - 0.5)) through the line (u 0-1); rate x(1 + rateTrend u). */
    val growth: Double, val rateTrend: Double,
    /** The last [taperSecs] ease depth down to [taperTo] of itself. */
    val taperSecs: Double, val taperTo: Double,
    val depthNoise: Double, val rateNoise: Double,
    /** Seconds over which the wandering of depth and rate is correlated (a slow drift of a couple of percent at most). */
    val corr: Double = 0.3,
    /**
     * The intensity line the music draws, at [knotTimes] (s from the origin): depth and rate multipliers there ([knotDepth],
     * [knotRate]), joined smoothly - the vibrato follows the phrase (louder, higher, nearer its high point: wider and quicker;
     * its end: narrower and slower), carried through a slur rather than starting again on each note.
     */
    val knotTimes: DoubleArray = DoubleArray(0), val knotDepth: DoubleArray = DoubleArray(0), val knotRate: DoubleArray = DoubleArray(0),
    /** The rate quickens by [rateTrend] over this many seconds from the line's start, then holds. */
    val accelSecs: Double = 2.0
) {
    private fun line(vs: DoubleArray, t: Double): Double {
        val ts = knotTimes
        if (ts.isEmpty() || vs.size != ts.size) return 1.0
        if (t <= ts[0]) return vs[0]
        if (t >= ts[ts.size - 1]) return vs[vs.size - 1]
        var k = 0
        while (k < ts.size - 2 && t > ts[k + 1]) k++
        val f = ((t - ts[k]) / (ts[k + 1] - ts[k]).coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
        val u = f * f * (3 - 2 * f)
        return vs[k] + (vs[k + 1] - vs[k]) * u
    }

    private fun smooth(x: Double): Double { val u = x.coerceIn(0.0, 1.0); return u * u * (3 - 2 * u) }

    /** Smooth random curve in about -1..1 (sd about 0.9), [x] in units of the correlation time. */
    private fun noise(salt: Long, x: Double): Double {
        val k = Math.floor(x).toLong(); val f = x - k
        fun at(i: Long): Double {
            var z = (seed + salt) * -0x61c8864680b583ebL + i * 0x2545F4914F6CDD1DL
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            z = z xor (z ushr 31)
            return ((z ushr 11).toDouble() / (1L shl 53).toDouble()) * 2 - 1
        }
        val u = f * f * (3 - 2 * f)
        return (at(k) + (at(k + 1) - at(k)) * u) * 1.9
    }

    /** Depth (cents) [t] seconds in. */
    fun depthAt(t: Double): Double {
        val u = (t / span.coerceAtLeast(0.05)).coerceIn(0.0, 1.0)
        val taper = if (taperSecs > 0) 1 + (taperTo - 1) * smooth((t - (span - taperSecs)) / taperSecs) else 1.0
        return depth * smooth((t - delay) / swell) * (1 + growth * (u - 0.5)).coerceAtLeast(0.2) * line(knotDepth, t) * taper * (1 + depthNoise * noise(1L, t / corr)).coerceAtLeast(0.15)
    }

    /** Rate (Hz) [t] seconds in. */
    fun rateAt(t: Double): Double {
        val u = (t / span.coerceAtLeast(0.05)).coerceIn(0.0, 1.0)
        // Slows a little as it tapers away, and quickens through a long note.
        val slow = if (taperSecs > 0) 1 - 0.06 * (1 - taperTo).coerceIn(0.0, 1.0) * smooth((t - (span - taperSecs)) / taperSecs) else 1.0
        return (rate * (1 + rateTrend * smooth(t / accelSecs.coerceAtLeast(0.1))) * line(knotRate, t) * slow * (1 + rateNoise * noise(2L, t / (corr * 0.9) + 7.0))).coerceAtLeast(2.0)
    }
}

class Synth(val sampleRate: Int) {

    /**
     * Realtime detail can fall without changing notes, timing, dynamics or instrument patches.
     * Upper partials are the expensive, least audible part of a dense ensemble.
     */
    @Volatile var harmonicLimit: Int = MAX_HARMONICS
    @Volatile var roomEnabled: Boolean = true

    /** Reduce one step without taking the synth lock; safe for a UI health watcher to call. */
    fun reduceRealtimeCost(): String? = when {
        harmonicLimit > 12 -> { harmonicLimit = 12; "12 harmonics" }
        harmonicLimit > 8 -> { harmonicLimit = 8; "8 harmonics" }
        harmonicLimit > 6 -> { harmonicLimit = 6; "6 harmonics" }
        harmonicLimit > 4 -> { harmonicLimit = 4; "4 harmonics" }
        roomEnabled -> { roomEnabled = false; "room effect off" }
        else -> null
    }

    /** How an instrument family sounds. */
    class Patch(
        /** Each harmonic's strength, the fundamental first. */
        val harmonics: FloatArray,
        val attack: Double, val decay: Double, val sustain: Float, val release: Double,
        /** A note that dies away however long it is held (a mallet, a plucked string): its half-life, s. */
        val fade: Double = 0.0,
        val vibratoHz: Double = 0.0, val vibratoCents: Double = 0.0,
        /** Breath noise, as a share of the note. */
        val breath: Float = 0f,
        /** How much duller the upper harmonics start, brightening over the attack (brass). */
        val bloom: Float = 0f,
        val gain: Float = 0.22f,
        /** Drums: each tone's number a General MIDI drum (see [DrumKind]), struck and left to ring; tuned by [tune]. */
        val drum: Boolean = false,
        val tune: Double = 1.0,
        /**
         * A wind or brass voice made the way the instrument makes its tone: every harmonic up to
         * [SPECTRAL_TOP] Hz, falling away [slopeSoft] (played softly) to [slopeLoud] (loud) per
         * harmonic - so a loud note is brighter, not only louder - and lifted where the
         * instrument's body resonates ([formantHz], by [formantGain]), whatever note is played.
         * [harmonics] is then not used.
         */
        val spectral: Boolean = false,
        val slopeSoft: Double = 2.0,
        val slopeLoud: Double = 1.0,
        val formantHz: Double = 1000.0,
        val formantGain: Double = 1.0,
        /** Below this frequency the even harmonics are faint (a clarinet's low register). */
        val oddBelow: Double = 0.0,
        /** How far under the note a brass player's lips start it, cents, falling in over 30 ms. */
        val scoop: Double = 0.0,
        /** The buzz (or chiff) of a note's start, as a share of the note. */
        val chiff: Float = 0f,
        /** Recordings in place of the synthesised voice (see [SampledInstrument]); everything above is then unused but [gain]. */
        val sampled: SampledInstrument? = null,
        /**
         * A brass voice (see [Spectra.brass]): every harmonic present, each falling away from the one
         * below by a ratio that grows with loudness ([slopeSoft] and [slopeLoud] are then that rate, per harmonic,
         * as e^-k), the whole rolling off above a cutoff that rises with loudness ([cutoffSoft] to [cutoffLoud] Hz).
         */
        val brass: Boolean = false,
        val cutoffSoft: Double = 1000.0,
        val cutoffLoud: Double = 3000.0,
        /** Seconds before vibrato comes in on a held note. */
        val vibDelay: Double = 0.28,
        /** How a slur sounds on this family of instrument. */
        val slur: Slur = Slur.LIP,
        /** Harmonic levels measured from recordings, by register and loudness (see [Voicing]); then the brass law above is not used. */
        val voicing: Voicing? = null,
        /** Between the two recordings [voicing] holds: 0 the dark, lyrical one, 1 the sweet-spot one (the default). */
        val toneBlend: Double = 1.0,
        val tonguedSlurredRepeats:Boolean = spectral || brass,
        /** Optional recorded muted voice, selected by score instructions rather than dynamics. */
        val mutedVariant: Patch? = null
    )

    /**
     * An instrument's tone as measured: harmonic 1-10 levels (dB re the fundamental) of two recordings of a euphonium
     * played through the same range - [dark] ("Song for Ina", accompanied, lyrical) and [bright] (a dry solo take, the sweet
     * spot) - by register (low, mid, high at [REGISTERS] MIDI) and loudness (soft, mid, loud). Harmonics above the tenth go on
     * falling at 6 dB each. Loudness changes the spectrum very little, as in both recordings.
     */
    class Voicing(val dark: Array<Array<DoubleArray>>, val bright: Array<Array<DoubleArray>>) {
        /** Harmonic [h] (0 = the fundamental) in dB re the fundamental, for a note at [midi], loudness [level] (0-1.5), tone [blend]. */
        fun db(h: Int, midi: Double, level: Double, blend: Double): Double {
            val r = when { midi <= REGISTERS[0] -> 0.0; midi >= REGISTERS[2] -> 2.0; midi <= REGISTERS[1] -> (midi - REGISTERS[0]) / (REGISTERS[1] - REGISTERS[0]); else -> 1 + (midi - REGISTERS[1]) / (REGISTERS[2] - REGISTERS[1]) }
            val l = when { level <= 0.45 -> 0.0; level <= 0.75 -> (level - 0.45) / 0.30; else -> 1.0 + (level - 0.75) / 0.25 }.coerceIn(0.0, 2.5)
            fun at(t: Array<Array<DoubleArray>>): Double {
                fun lev(reg: Int): Double {
                    val rows = t[reg]
                    fun v(i: Int) = if (h < 10) rows[i][h] else rows[i][9] - 6.0 * (h - 9)
                    return if (l <= 2.0) { val i = l.toInt().coerceAtMost(1); v(i) + (v(i + 1) - v(i)) * (l - i) } else v(2) + (v(2) - v(1)) * 0.5 * (l - 2.0)
                }
                val i = r.toInt().coerceAtMost(1)
                return lev(i) + (lev(i + 1) - lev(i)) * (r - i)
            }
            val d = at(dark); val b = at(bright)
            return d + (b - d) * blend
        }

        companion object {
            val REGISTERS = doubleArrayOf(48.0, 56.0, 63.0)
            private fun t(vararg rows: DoubleArray) = arrayOf(*rows)
            private fun r(vararg v: Double) = v
            val EUPHONIUM = Voicing(
                dark = arrayOf(
                    // low (no clean recording: the mid register's shape), mid, high
                    t(r(0.0, -0.3, -3.8, -16.5, -24.0, -37.6, -47.9, -57.8, -63.0, -64.6), r(0.0, 1.7, -2.5, -12.8, -20.5, -28.3, -40.7, -44.8, -53.6, -56.8), r(0.0, 6.6, -0.2, -5.5, -16.1, -12.9, -31.3, -25.9, -37.5, -36.6)),
                    t(r(0.0, -0.3, -3.8, -16.5, -24.0, -37.6, -47.9, -57.8, -63.0, -64.6), r(0.0, 1.7, -2.5, -12.8, -20.5, -28.3, -40.7, -44.8, -53.6, -56.8), r(0.0, 6.6, -0.2, -5.5, -16.1, -12.9, -31.3, -25.9, -37.5, -36.6)),
                    t(r(0.0, 6.7, -3.0, -11.5, -28.9, -40.1, -48.1, -51.5, -61.7, -65.5), r(0.0, 6.3, -3.9, -8.4, -22.3, -32.7, -46.1, -47.1, -53.5, -64.3), r(0.0, 5.0, -4.0, -6.0, -17.0, -26.0, -38.0, -40.0, -47.0, -55.0))),
                bright = arrayOf(
                    t(r(0.0, 4.4, 3.9, -4.0, -10.9, -17.1, -27.7, -36.2, -40.1, -42.6), r(0.0, 3.9, 4.5, -6.3, -9.5, -16.8, -29.6, -36.4, -37.7, -38.8), r(0.0, 3.6, 4.1, -6.6, -9.9, -20.3, -23.1, -34.3, -36.3, -36.3)),
                    t(r(0.0, -1.6, -5.6, -16.3, -27.8, -41.8, -48.1, -54.9, -56.1, -58.6), r(0.0, -0.3, -5.3, -14.0, -27.0, -39.0, -45.6, -47.3, -49.3, -55.1), r(0.0, -2.6, -10.1, -16.0, -30.3, -39.0, -43.1, -47.8, -55.0, -53.6)),
                    t(r(0.0, -1.9, -12.7, -27.2, -41.7, -51.9, -54.0, -59.2, -64.8, -64.9), r(0.0, -1.9, -12.7, -27.2, -41.7, -51.9, -54.0, -59.2, -64.8, -64.9), r(0.0, -0.1, -10.9, -24.5, -35.9, -46.2, -49.5, -55.3, -62.3, -65.5))))
        }
    }

    /**
     * How a slur is made on a family of instrument: the old note fades as the new speaks, over [minOverlapMs]
     * (a step) to [maxOverlapMs] (a leap), with a small dip of [dipDb] and a darkening; the new note
     * starts [flatCents] flat and settles in [settleMs]; [roughDb] more dip and a longer overlap across a leap (a
     * clarinet's register break). Brass slurs by the lips between partials: slow and soft. Reeds and flutes by the
     * fingers: quick and clean.
     */
    class Slur(val minOverlapMs: Double, val maxOverlapMs: Double, val dipDb: Double, val flatCents: Double, val settleMs: Double, val roughDb: Double = 0.0) {
        companion object {
            val LIP = Slur(25.0, 50.0, 1.2, 10.0, 60.0)
            val TRUMPET = Slur(20.0, 45.0, 1.0, 8.0, 50.0)
            val HORN = Slur(30.0, 55.0, 1.3, 12.0, 70.0)
            val CLARINET = Slur(30.0, 42.0, 0.4, 0.0, 15.0, roughDb = 0.9)
            val SAX = Slur(28.0, 40.0, 0.5, 0.0, 15.0, roughDb = 0.6)
            val OBOE = Slur(28.0, 40.0, 0.4, 0.0, 15.0, roughDb = 0.6)
            val FLUTE = Slur(30.0, 42.0, 0.5, 0.0, 20.0, roughDb = 0.4)
            val BOWED = Slur(25.0, 45.0, 0.3, 0.0, 0.0)
        }
    }

    companion object {
        // Winds and brass by how each makes its tone (see Patch.spectral): body resonance, how
        // fast the upper harmonics fall away soft and loud, the start of the note.
        // Brass: the nonlinear law of a lip-buzzed tone (Beauchamp 1975, Fletcher & Rossing "Physics of Musical
        // Instruments" ch. 13-14, Meyer "Acoustics and the Performance of Music"): every harmonic is there, each
        // falling away from the last by a ratio that approaches 1 as the player blows harder - so a soft note is
        // dark and round (strong fundamental, a few partials) and a loud one bright (many partials, rolling off
        // only above a few kHz). The body's resonance ("formant", Meyer): trumpet 1.2-1.5 kHz, horn ~340 Hz,
        // trombone ~500 Hz, euphonium/baritone ~400-500 Hz, tuba ~200-400 Hz - broad, about an octave wide.
        // Vibrato after Fletcher & Rossing: brass slight (3-5 cents, 4-5 Hz) and late.
        val BRASS = Patch(FloatArray(1), 0.035, 0.12, 0.88f, 0.11, vibratoHz = 5.0, vibratoCents = 4.0, bloom = 0.55f, gain = 0.2f, breath = 0.004f,
            spectral = true, slopeSoft = 0.62, slopeLoud = 0.1, formantHz = 1250.0, formantGain = 1.9, scoop = 14.0, brass = true,
            cutoffSoft = 1600.0, cutoffLoud = 5500.0, vibDelay = 0.4, slur = Slur.TRUMPET)
        /** Euphonium, baritone, tuba (and trombone) - a conical bore: dark, round, strong fundamental and second partial. */
        /**
         * The euphonium, as recorded: [toneBlend] 1 the dry solo take's tone (the default), 0 the darker, lyrical one. Vibrato of
         * the dry take: 4.2 Hz, about 13 cents, coming in after about half a second.
         */
        fun euphonium(toneBlend: Double = 1.0, vibratoCents: Double = 10.3) = Patch(FloatArray(1), 0.06, 0.14, 0.88f, 0.14, vibratoHz = 4.3, vibratoCents = vibratoCents, bloom = 0.5f, gain = 0.24f, breath = 0.004f,
            spectral = true, slopeSoft = 0.6, slopeLoud = 0.13, formantHz = 430.0, formantGain = 1.8, scoop = 12.0, brass = true,
            cutoffSoft = 900.0, cutoffLoud = 3200.0, vibDelay = 0.5, slur = Slur.LIP, voicing = Voicing.EUPHONIUM, toneBlend = toneBlend)
        val LOW_BRASS = euphonium(1.0)
        /** The euphonium toward the dark, lyrical end. */
        val LOW_BRASS_DARK = euphonium(0.0)
        /** Trombone: a cylindrical bore, brighter than the euphonium. */
        val TROMBONE = Patch(FloatArray(1), 0.045, 0.13, 0.88f, 0.12, vibratoHz = 4.8, vibratoCents = 4.0, bloom = 0.5f, gain = 0.23f, breath = 0.004f,
            spectral = true, slopeSoft = 0.62, slopeLoud = 0.16, formantHz = 620.0, formantGain = 1.3, scoop = 9.0, brass = true,
            cutoffSoft = 1200.0, cutoffLoud = 4200.0, vibDelay = 0.45, slur = Slur.LIP)
        val HORN = Patch(FloatArray(1), 0.06, 0.12, 0.9f, 0.15, vibratoHz = 4.2, vibratoCents = 2.5, bloom = 0.35f, gain = 0.22f, breath = 0.006f,
            spectral = true, slopeSoft = 0.7, slopeLoud = 0.2, formantHz = 340.0, formantGain = 1.8, scoop = 10.0, brass = true,
            cutoffSoft = 700.0, cutoffLoud = 2300.0, vibDelay = 0.5, slur = Slur.HORN)
        // Woodwinds, spectra after Meyer / Fletcher & Rossing: clarinet - a cylindrical closed pipe, odd harmonics
        // dominant in the low (chalumeau) register and even ones faint, bright above the break; sax - conical,
        // all harmonics, strong low partials; oboe/bassoon - double reeds, a nasal formant near 1-1.5 kHz; flute - nearly
        // sine at p, a few partials at f, and breath.
        val CLARINET = Patch(FloatArray(1), 0.03, 0.08, 0.92f, 0.08, vibratoHz = 0.0, vibratoCents = 0.0, breath = 0.012f, gain = 0.21f,
            spectral = true, slopeSoft = 2.3, slopeLoud = 1.4, formantHz = 1500.0, formantGain = 1.4, oddBelow = 1700.0, chiff = 0.03f, slur = Slur.CLARINET)
        val SAX = Patch(FloatArray(1), 0.03, 0.08, 0.88f, 0.09, vibratoHz = 5.3, vibratoCents = 9.0, breath = 0.02f, gain = 0.2f,
            spectral = true, slopeSoft = 1.9, slopeLoud = 0.9, formantHz = 1700.0, formantGain = 1.8, chiff = 0.04f, vibDelay = 0.25, slur = Slur.SAX)
        val DOUBLE_REED = Patch(FloatArray(1), 0.025, 0.06, 0.88f, 0.07, vibratoHz = 5.5, vibratoCents = 6.0, gain = 0.2f,
            spectral = true, slopeSoft = 1.8, slopeLoud = 1.1, formantHz = 1100.0, formantGain = 2.6, chiff = 0.03f, slur = Slur.OBOE)
        val FLUTE = Patch(FloatArray(1), 0.06, 0.08, 0.92f, 0.1, vibratoHz = 5.2, vibratoCents = 9.0, breath = 0.035f, gain = 0.24f,
            spectral = true, slopeSoft = 3.6, slopeLoud = 2.4, formantHz = 800.0, formantGain = 1.2, chiff = 0.08f, vibDelay = 0.3, slur = Slur.FLUTE)

        /** A tone's articulation, for a sampled instrument's articulation groups. */
        const val ART_STACCATO = 1
        const val ART_ACCENT = 2
        const val ART_TENUTO = 4
        const val ART_MARCATO = 8

        /** A patch playing [inst]'s recordings. */
        fun sampledPatch(inst: SampledInstrument, gain: Float = 0.3f, tonguedSlurredRepeats:Boolean=false, mutedVariant:Patch?=null) = Patch(FloatArray(1), 0.0, 0.0, 1f, 0.1, gain = gain, sampled = inst,tonguedSlurredRepeats=tonguedSlurredRepeats,mutedVariant=mutedVariant)

        /**
         * The patch for instrument id [instrument] (see [Midi.program]): the recordings assigned to it in
         * [com.inksheets.core.sampler.SamplerLibrary.active] where there are any, else the synthesised voice.
         */
        fun patchFor(instrument: String?, bank: com.inksheets.core.sampler.SamplerLibrary? = com.inksheets.core.sampler.SamplerLibrary.active): Patch =
            bank?.patchFor(instrument) ?: BuiltInVoices.forId(instrument) ?: patchFor(Midi.program(instrument))

        /** How high a spectral voice's harmonics go: above this a wind instrument has little to say. */
        const val SPECTRAL_TOP = 9000.0
        private const val MAX_HARMONICS = 32
        private val LN2 = ln(2.0)
        private const val TWO_PI = 2 * PI
        /** Samples between the points loudness and pitch are worked out at (the sound runs straight between them). */
        private const val CONTROL = 16

        /**
         * Loudness to amplitude, as ears hear it: a step in dynamic is a step in decibels, not a
         * share - pianissimo to fortissimo about fifteen of them, as a band plays it.
         */
        fun amplitude(level: Float): Float = (0.68 * kotlin.math.exp(2.8 * (level - 0.68))).toFloat()
        val STRINGS = Patch(FloatArray(12) { 1f / (it + 1) }, 0.08, 0.1, 0.9f, 0.12, vibratoHz = 5.5, vibratoCents = 12.0, slur = Slur.BOWED)
        /** The metronome's click inside playback: short and bright, a wood block's tick. */
        val CLICK = Patch(floatArrayOf(1f, 0.0f, 0.5f, 0.0f, 0.25f), 0.0008, 0.025, 0.0f, 0.015, fade = 0.02, gain = 0.3f)
        val MALLET = Patch(floatArrayOf(1f, 0.1f, 0.35f, 0.05f, 0.12f), 0.004, 0.2, 0.0f, 0.25, fade = 0.35)
        val PIANO = Patch(floatArrayOf(1f, 0.55f, 0.3f, 0.2f, 0.12f, 0.08f, 0.05f), 0.004, 0.3, 0.2f, 0.2, fade = 0.8)
        val BASS = Patch(floatArrayOf(1f, 0.6f, 0.3f, 0.15f, 0.08f), 0.006, 0.25, 0.3f, 0.08, fade = 0.9, gain = 0.3f)
        val VOICE = Patch(floatArrayOf(1f, 0.5f, 0.25f, 0.1f, 0.05f), 0.08, 0.1, 0.85f, 0.12, vibratoHz = 5.5, vibratoCents = 15.0)
        val DRUMS = Patch(floatArrayOf(1f), 0.001, 0.0, 0f, 0.0, gain = 0.32f, drum = true)
        /** A drum line's bass drums: toms' sound tuned well down. */
        val BASS_DRUMS = Patch(floatArrayOf(1f), 0.001, 0.0, 0f, 0.0, gain = 0.4f, drum = true, tune = 0.5)
        /** Tenors: toms' sound tuned up, tight. */
        val TENORS = Patch(floatArrayOf(1f), 0.001, 0.0, 0f, 0.0, gain = 0.3f, drum = true, tune = 1.45)

        /** The patch for a General MIDI program (see [Midi.program]). */
        fun patchFor(program: Int): Patch = when (program) {
            in 0..7 -> PIANO
            in 8..15 -> MALLET
            in 24..31 -> BuiltInVoices.guitar
            in 32..39 -> BASS
            40 -> BuiltInVoices.violin
            41 -> BuiltInVoices.viola
            42 -> BuiltInVoices.cello
            43 -> BuiltInVoices.doubleBass
            in 44..51 -> STRINGS
            in 52..55 -> VOICE
            56, 59 -> BRASS
            57 -> TROMBONE
            58 -> LOW_BRASS
            60 -> HORN
            61, 62, 63 -> BRASS
            64 -> BuiltInVoices.sopranoSax
            65 -> BuiltInVoices.altoSax
            66 -> BuiltInVoices.tenorSax
            67 -> BuiltInVoices.bariSax
            68 -> DOUBLE_REED
            69 -> BuiltInVoices.englishHorn
            70 -> BuiltInVoices.bassoon
            71 -> CLARINET
            72 -> BuiltInVoices.piccolo
            in 73..79 -> FLUTE
            else -> PIANO
        }

        fun frequency(midi: Double) = 440.0 * 2.0.pow((midi - 69) / 12.0)

        /** A sine wave looked up rather than worked out: every harmonic of every voice wants one a sample. */
        private const val TABLE = 4096
        private val SINE = FloatArray(TABLE + 1) { kotlin.math.sin(2 * PI * it / TABLE).toFloat() }
        private const val PER_RADIAN = TABLE / (2 * PI)

        /** sin([phase]) for a phase in 0..2π (a little past either way is fine), to a part in ten thousand. */
        fun sine(phase: Double): Double {
            var p = phase * PER_RADIAN
            if (p < 0) p += TABLE
            val i = p.toInt().coerceIn(0, TABLE - 1)
            val f = p - i
            return SINE[i] + (SINE[i + 1] - SINE[i]) * f
        }
    }

    /**
     * One note to play: from sample [start] for [length] samples. [accent] (0-1): struck harder - a
     * quicker, brighter start that stands out from the notes round it and falls back at once.
     */
    enum class Attack { AUTO, SOFT, NORMAL, FIRM }

    class Tone(
        val midi: Int, val start: Long, val length: Long, val velocity: Float, val patch: Patch, val accent: Float = 0f,
        /** How loud it has become by its end: a swell into a high point, a taper away from it. */
        val endVelocity: Float = velocity,
        /** Joined to the note before it (a slur): no new attack - the sound moves on to it. */
        val legato: Boolean = false,
        /** Slurred from this note (MIDI): the pitch changes over from it, as a slurred line does. */
        val from: Int? = null,
        /** Where its loudness comes from and how long it takes to get to [velocity] (a new dynamic): [ramp] samples, 0 for none. */
        val fromVelocity: Float = velocity,
        val ramp: Long = 0L,
        /** Which articulations the note carries ([ART_STACCATO] ...), for sampled instruments. */
        val art: Int = 0,
        /** The loudness the player meant, before the band's balance (picks a sampled instrument's velocity layer); -1: as [velocity]. */
        val layer: Float = -1f,
        /** The planned vibrato this note takes part in (see [Vibrato]); null: the patch's own steady one. */
        val vib: Vibrato? = null,
        /** Note-specific tongue intent; AUTO preserves direct callers' established envelope. */
        val attack: Attack = Attack.AUTO
    ) {
        /** The loudness [t] samples into the tone: along its line from start to end, arriving from the note before over [ramp] when a new dynamic. */
        fun velocityAt(t: Double): Float {
            val prog = (t / max(1L, length)).coerceIn(0.0, 1.0).toFloat()
            val base = velocity + (endVelocity - velocity) * prog
            if (ramp > 0 && t < ramp) {
                val x = (t / ramp).coerceIn(0.0, 1.0)
                return fromVelocity + (base - fromVelocity) * (x * x * (3 - 2 * x)).toFloat()
            }
            return base
        }
    }

    private class Voice(var tone: Tone) {
        var freq = frequency(tone.midi.toDouble())
        /** A spectral voice's harmonics at the note's start and end loudness; how many are worth making. */
        var amp0: DoubleArray? = null
        var amp1: DoubleArray? = null
        var count = 1
        /** How many harmonics are being made now: more than [count] while a joined note's last ones fade out. */
        var active = 1
        /** Tones joined on to this voice (a slur): it carries on from one to the next, never stops and starts. */
        val queue = ArrayList<Tone>()
        /** Where the tone being played began, and whether it was joined on (so: no attack). */
        var segStart = tone.start
        var continued = false
        /** The voice's own start, for vibrato and drift: they go on across joined notes. */
        var born = tone.start
        /** A slur's overlap with the note before: this voice fades in over [xfade] samples; the one before fades out over [fadeLen] from [fadeAt]. */
        var xfade = 0L
        var fadeAt = Long.MAX_VALUE
        var fadeLen = 0L
        /** The slur's brief softening, centred on [dipCenter], [dipHalf] each side, [dipDb] deep; and the new note's start flat. */
        var dipCenter = 0L
        var dipHalf = 0L
        var dipDb = 0.0
        var flat = 0.0
        var settle = 0.0
        /** The planned vibrato's phase (radians) and the sample it was worked out at: its rate varies, so it is added up. */
        var vibPhase = 0.0
        var vibLast = Long.MIN_VALUE
        var vibOk = tone.length > 0
        /** How far (octaves) the pitch started from the note's, closing over a few tens of ms. */
        var glideOct = 0.0
        /** The loudness the voice had when the tone being played took over from the one before. */
        var gainFrom = 0.0
        var lastGain = 0.0
        /** A slow drift of a couple of cents, each voice its own: a held note never stands quite still. */
        val drift = ((tone.start * 2654435761L + tone.midi * 40503L) and 0xFFFF) / 65536.0 * 2 * PI
        val phase = DoubleArray(MAX_HARMONICS)
        /** Each harmonic's strength now: worked out every few dozen samples, not every sample. */
        val now = DoubleArray(MAX_HARMONICS)
        var nowAt = -1_000_000L
        /** Loudness and pitch are worked out every [CONTROL] samples and run straight between. */
        var ctlAt = Long.MIN_VALUE
        var gA = 0.0; var gB = 0.0; var fA = 1.0; var fB = 1.0
        /** Breath and chiff: noise with the highs taken out. */
        var lo1 = 0.0; var lo2 = 0.0
        /** A drum's own sound, where the tone is one. */
        var drum: DrumVoice? = null

        init { setup(tone) }

        fun last(): Tone = queue.lastOrNull() ?: tone

        fun setup(t: Tone) {
            val p = t.patch
            freq = frequency(t.midi.toDouble())
            val most = if (p.spectral) max(1, kotlin.math.floor(SPECTRAL_TOP / freq).toInt().coerceAtMost(MAX_HARMONICS)) else p.harmonics.size
            amp0 = if (p.spectral) Spectra.spectrum(p, freq, t.velocity, most) else null
            amp1 = if (p.spectral) Spectra.spectrum(p, freq, t.endVelocity, most) else null
            val a0 = amp0; val a1 = amp1
            count = if (a0 == null || a1 == null) most else (most - 1 downTo 0).firstOrNull { maxOf(a0[it], a1[it]) > (if (p.voicing != null) 0.0006 else 0.004) }?.plus(1) ?: 1
            active = max(active, count)
        }
    }

    private val pending = ArrayList<Tone>()
    /** First unread entry in [pending]. Keeping a cursor avoids shifting every later note on each
     * note-on (which made dense ensemble playback quadratic in the number of scheduled notes).
     */
    private var pendingAt = 0
    private val voices = ArrayList<Voice>()
    private val sampled = ArrayList<SampledVoice>()
    private var noise = 12345L

    /** Where the music is: samples played since the start. */
    @Volatile var position: Long = 0L
        private set
    /** Regression visibility: tempo gestures should coalesce before the render thread retimes. */
    @Volatile internal var retimeCount: Long = 0
        private set
    /** Score clicks can be enabled/disabled while notes continue uninterrupted. */
    @Volatile var clickEnabled: Boolean = true
    @Volatile var clickSound: com.inksheets.core.ClickSound = com.inksheets.core.ClickSound.TONE

    @Synchronized
    fun add(tones: List<Tone>) {
        if (pendingAt > 0) {
            pending.subList(0, pendingAt).clear()
            pendingAt = 0
        }
        pending += tones
        pending.sortBy { it.start }
    }

    /**
     * The tempo changed while playing: everything still to sound - and the rest of what is
     * sounding - [ratio] times as long from now (2: half as fast). Nothing stops or starts again;
     * the music carries straight on at the new pace, at the same pitch.
     */
    @Synchronized
    fun retime(ratio: Double) {
        if (ratio <= 0.0 || kotlin.math.abs(ratio - 1.0) < 1e-6) return
        retimeCount++
        val now = position
        fun at(t: Long) = if (t <= now) t else now + ((t - now) * ratio).toLong()
        fun moved(t: Tone) = Tone(t.midi, at(t.start), (at(t.start + t.length) - at(t.start)).coerceAtLeast(1L), t.velocity, t.patch, t.accent, t.endVelocity, t.legato, t.from, t.fromVelocity, t.ramp, t.art, t.layer, t.vib, t.attack)
        val shifted = pending.subList(pendingAt, pending.size).map { moved(it) }
        pending.clear(); pending += shifted; pendingAt = 0
        for (v in voices) {
            val t = v.tone
            val end = t.start + t.length
            if (end > now) {
                v.tone = moved(t)
                if (t.start > now) { v.segStart = v.tone.start; if (v.born == t.start) v.born = v.tone.start }
            }
            if (v.fadeLen > 0) { v.fadeAt = at(v.fadeAt); v.dipCenter = at(v.dipCenter) }
            for (k in v.queue.indices) v.queue[k] = moved(v.queue[k])
        }
        for (v in sampled) v.retime(::moved, ::moved)
    }

    /** Everything stopped at once, and the clock back to [to]. */
    @Synchronized
    fun reset(to: Long = 0L) {
        pending.clear(); pendingAt = 0; voices.clear(); sampled.clear(); position = to
    }

    /**
     * The room: a small hall's reverberation under everything, so notes bloom and decay into a
     * space rather than stopping dead in a box - what most makes a synthesised band sound played.
     */
    private val room = Room(sampleRate)

    /** What the voices make, before it is levelled and added in. */
    private var mix = FloatArray(0)
    /** The level the whole is turned down to now (1: as it is). */
    private var level = 1f
    /** Field diagnostics: whether the mix is leaning continuously on the safety limiter. */
    @Volatile var renderedBlocks: Long = 0
        private set
    @Volatile var limitedBlocks: Long = 0
        private set
    @Volatile var lastInputPeak: Float = 0f
        private set

    /**
     * The next [buf].size samples, added into [buf] - levelled: where many voices together would
     * go past full scale (a whole band, a big chord), the whole is turned down smoothly across
     * the block (never in one step, which is a click), and back up slowly after.
     */
    @Synchronized
    fun fill(buf: FloatArray) {
        val n = buf.size
        if (mix.size != n) mix = FloatArray(n)
        java.util.Arrays.fill(mix, 0f)
        render(mix)
        if (roomEnabled) room.process(mix)
        var peak = 0f
        for (v in mix) peak = max(peak, kotlin.math.abs(v))
        renderedBlocks++
        lastInputPeak = peak
        // Headroom: the loudest sample at nine tenths of full scale at most. Turned down over the
        // block when it would go over; back up towards as it is over about a second.
        val want = if (peak * level > 0.9f) 0.9f / peak else 1f
        if (want < 0.999f) limitedBlocks++
        val to = if (want < level) want else level + (want - level) * min(1f, n / sampleRate.toFloat())
        // The change of level is spread over a few milliseconds at most (a long block is no excuse for a slow one).
        val ramp = min(n, sampleRate / 200)
        for (i in 0 until n) {
            val g = if (i >= ramp) to else level + (to - level) * (i + 1) / ramp
            buf[i] += softClip(mix[i] * g)
        }
        level = to
    }

    /** Smooth past 0.9 and never past 0.97, however loud the mix: no hard edge on a peak, no clipping at the output. */
    private fun softClip(x: Float): Float {
        val a = kotlin.math.abs(x)
        if (a <= 0.9f) return x
        val y = 0.9f + 0.07f * kotlin.math.tanh((a - 0.9f) / 0.07f)
        return if (x < 0) -y else y
    }

    private fun render(buf: FloatArray) {
        val n = buf.size
        val end = position + n
        // Notes starting in this block begin at their own sample.
        // (A slurred note is taken a little ahead: its voice starts fading in before its own start.)
        val lead = (sampleRate * 0.07).toLong()
        while (pendingAt < pending.size && pending[pendingAt].start - lead < end) {
            val t = pending[pendingAt++]
            val bank = t.patch.sampled
            if (bank != null) {
                if (t.legato) {
                    val tol = (sampleRate * 0.06).toLong()
                    val want = (t.from ?: t.midi).toDouble()
                    val carrier = sampled.filter { v ->
                        v.last().patch.sampled === bank && v.last().start < t.start && kotlin.math.abs(v.last().start + v.last().length - t.start) <= tol && v.queue.none { it.start == t.start }
                    }.minByOrNull { kotlin.math.abs(it.last().midi - want) * 1000.0 + kotlin.math.abs(it.last().start + it.last().length - t.start) / sampleRate }
                    if (carrier != null) { carrier.queue += t; continue }
                }
                sampled += SampledVoice(bank, sampleRate, t, t.patch.gain)
                continue
            }
            if (t.legato && !t.patch.drum && t.patch.fade <= 0.0) {
                // Joined to the note before: the old note fades as the new one speaks - two tones overlapping
                // for a few tens of milliseconds (by the family's slur), not a pitch slide.
                val want = (t.from ?: t.midi).toDouble()
                val tol = (sampleRate * 0.06).toLong()
                val carrier = voices.filter { v ->
                    v.drum == null && v.tone.patch === t.patch && v.fadeLen == 0L && v.queue.isEmpty() && v.tone.start < t.start &&
                        kotlin.math.abs(v.tone.start + v.tone.length - t.start) <= tol
                }.minByOrNull { kotlin.math.abs(it.tone.midi - want) * 1000.0 + kotlin.math.abs(it.tone.start + it.tone.length - t.start) / sampleRate }
                if (carrier != null) {
                    val sl = t.patch.slur
                    val interval = kotlin.math.abs(t.midi - (t.from ?: t.midi))
                    val rough = sl.roughDb > 0 && interval >= 5
                    val ms = (sl.minOverlapMs + (sl.maxOverlapMs - sl.minOverlapMs) * ((interval - 1) / 6.0).coerceIn(0.0, 1.0)) * (if (rough) 1.3 else 1.0)
                    val ov = max(8L, (ms * 0.001 * sampleRate).toLong())
                    val h = ov / 2
                    carrier.fadeAt = t.start - h; carrier.fadeLen = ov
                    val shifted = Tone(t.midi, t.start - h, t.length + h, t.velocity, t.patch, t.accent, t.endVelocity, true, t.from, t.fromVelocity, t.ramp, t.art, t.layer, t.vib, t.attack)
                    val nv = Voice(shifted)
                    // The two tones meet in quadrature at the join's centre, so that their blend keeps its power (two
                    // sounds of near pitch would otherwise beat through the overlap).
                    val dt = (t.start - position).toDouble()
                    val srd = sampleRate.toDouble()
                    for (hh in nv.phase.indices) {
                        val phc = carrier.phase[hh] + 2 * PI * carrier.freq * (hh + 1) / srd * dt
                        val ph = phc + PI / 2 - 2 * PI * nv.freq * (hh + 1) / srd * (ov / 2.0)
                        nv.phase[hh] = ((ph % (2 * PI)) + 2 * PI) % (2 * PI)
                    }
                    if (shifted.vib != null && carrier.tone.vib != null) {
                        // The vibrato goes straight on across the slur: the new voice takes up the old one's phase.
                        val ahead = max(0L, shifted.start - (if (carrier.vibLast == Long.MIN_VALUE) shifted.start else carrier.vibLast))
                        nv.vibPhase = carrier.vibPhase + 2 * PI * carrier.tone.vib!!.rateAt((shifted.start - carrier.tone.vib!!.origin) / sampleRate.toDouble()) * ahead / sampleRate
                        nv.vibLast = Long.MIN_VALUE
                    }
                    nv.xfade = ov; nv.born = carrier.born; nv.vibOk = carrier.vibOk || t.length > sampleRate * 0.45
                    nv.flat = sl.flatCents; nv.settle = sl.settleMs
                    // A slur carries the breath/bow straight through. The equal-power overlap
                    // supplies the pitch transition without an artificial loudness notch.
                    voices += nv
                    continue
                }
            }
            voices += Voice(t).apply {
                if (t.patch.drum) drum = DrumVoice(t.midi, t.start, t.velocity, t.accent, t.patch.gain, t.patch.tune, t.start * 31 + t.midi)
            }
        }
        // Long pieces can schedule tens of thousands of notes. Reclaim consumed references in
        // coarse chunks off the note-on hot path, without copying the tail for every note.
        if (pendingAt >= 4096 && pendingAt * 2 >= pending.size) {
            pending.subList(0, pendingAt).clear()
            pendingAt = 0
        }
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            if (render(v, buf, position)) it.remove()
        }
        val sv = sampled.iterator()
        while (sv.hasNext()) if (sv.next().render(buf, position)) sv.remove()
        position = end
    }

    private fun smooth(u: Double): Double { val x = u.coerceIn(0.0, 1.0); return x * x * (3 - 2 * x) }

    private fun noiseSample(): Double {
        noise = noise * 6364136223846793005L + 1442695040888963407L
        return (noise ushr 33).toDouble() / (1L shl 31) - 1.0
    }

    /**
     * One voice into [buf] from [from]; true when it has finished. A voice is one sound that goes
     * on from note to note under a slur: the next note of the slur takes it over - its pitch
     * gliding, its loudness moving, its phase carrying straight on, no new attack.
     */
    private fun render(v: Voice, buf: FloatArray, from: Long): Boolean {
        if(v.tone.patch===CLICK) {
            val tone=v.tone
            val accent=if(tone.midi>=88) com.inksheets.core.Metronome.Accent.STRONG else com.inksheets.core.Metronome.Accent.NORMAL
            val wave=com.inksheets.core.ClickSounds.samples(clickSound,accent,sampleRate)
            for(i in buf.indices) {
                val at=from+i-tone.start
                if(at>=wave.size) return true
                if(at>=0 && clickEnabled) buf[i]+=wave[at.toInt()]*tone.velocity*.4f
            }
            return from+buf.size>=tone.start+wave.size
        }
        v.drum?.let { return it.render(buf, from, sampleRate) }
        val sr = sampleRate.toDouble()
        val feel = Feel.now
        val glideTime = max(1.0, feel.pitchBreakMs * 0.001 * sr)
        val dipTime = max(1.0, feel.dipMs * 0.001 * sr)
        val nyquist = sr / 2 * 0.9
        val twoPiOverSr = 2 * PI / sr
        for (i in buf.indices) {
            val s = from + i
            if (s < v.tone.start) continue
            // Joined on: the next tone takes over at its own sample.
            while (v.queue.isNotEmpty() && s >= v.queue[0].start) {
                val next = v.queue.removeAt(0)
                val oldLog = ln(v.freq) / LN2 + v.glideOct * (1 - smooth((s - v.segStart) / glideTime))
                v.gainFrom = v.lastGain
                v.tone = next
                v.setup(next)
                v.glideOct = oldLog - ln(v.freq) / LN2
                v.segStart = next.start
                v.continued = true
                v.ctlAt = Long.MIN_VALUE
                if (next.length > sr * 0.45) v.vibOk = true
            }
            val tone = v.tone
            val p = tone.patch
            val release = p.release * sr
            val length = max(1L, tone.length)
            val stop = tone.start + length
            val last = v.queue.isEmpty() && v.fadeLen == 0L
            if (v.fadeLen > 0 && s >= v.fadeAt + v.fadeLen) return true
            // Letting go: a natural decay of the family's own release (a brass note's 80-150 ms), shorter on a
            // staccato - an exponential fall into the room, not a cut.
            val staccato = tone.art and ART_STACCATO != 0
            val relLen = if (p.fade > 0) max(0.015 * sr, min(release * 0.8, 0.25 * length)) else (if (staccato) 0.05 else max(0.04, p.release)) * sr
            if (last && s >= stop + relLen) return true

            // Loudness and pitch, worked out every few samples and run straight between.
            if (v.ctlAt == Long.MIN_VALUE) {
                v.ctlAt = s
                v.gA = if (v.continued) v.gainFrom else gainAt(v, s, stop, relLen, last, sr, feel, dipTime)
                v.fA = pitchAt(v, s, sr, glideTime)
                v.gB = gainAt(v, s + CONTROL, stop, relLen, last, sr, feel, dipTime)
                v.fB = pitchAt(v, s + CONTROL, sr, glideTime)
            } else if (s >= v.ctlAt + CONTROL) {
                v.ctlAt += CONTROL
                if (v.ctlAt < s) v.ctlAt = s
                v.gA = v.gB; v.fA = v.fB
                v.gB = gainAt(v, v.ctlAt + CONTROL, stop, relLen, last, sr, feel, dipTime)
                v.fB = pitchAt(v, v.ctlAt + CONTROL, sr, glideTime)
            }
            val u = ((s - v.ctlAt).toDouble() / CONTROL).coerceIn(0.0, 1.0)
            val g = v.gA + (v.gB - v.gA) * u
            v.lastGain = g
            val fMul = v.fA + (v.fB - v.fA) * u
            val t = (s - v.segStart).toDouble()
            val f = v.freq * fMul

            // The harmonics' strengths change slowly (a swell, a bloom): every 32 samples is enough.
            if (s - v.nowAt >= 32) {
                val slew = if (v.nowAt < 0) 1.0 else if (v.continued) 1 - exp(-32.0 / (0.006 * sr)) else 1.0
                v.nowAt = s
                if (v.active > v.count && t > 0.2 * sr) v.active = v.count
                // Where its loudness has got to: a swell or a taper across the note.
                val prog = (t / length).coerceIn(0.0, 1.0)
                val soft = v.continued || tone.legato
                // Brass blooms: its upper harmonics come in over the attack - the same for an accent as for any note.
                val attack = max(0.004 * sr, p.attack * sr)
                val hard = hardness(tone)
                // Brass blooms over a plain note's start; a struck note is bright from the very first ms and settles a little.
                val onset = Feel.onset
                val bloom = if (p.bloom > 0f && !soft) (if (hard > 0 || onset != 'A') 1.0 else min(1.0, 0.55 + t / (attack * 2 + 1))) else 1.0
                val strike = if (onset == 'A' && hard > 0 && !soft && t < 0.15 * sr) 1.0 + 0.4 * hard * exp(-t / (0.04 * sr)) else 1.0
                // C, D: the upper partials follow the buzz's own amplitude, so a note starts dark and blooms as it speaks.
                val ampNow = if ((onset == 'C' || onset == 'D') && !soft && p.fade <= 0) {
                    val att = attackSamples(v, sr, hard, onset)
                    if (t >= att) 1.0 else 0.5 * (1 - kotlin.math.cos(PI * t / att))
                } else 1.0
                val vel = velAt(tone, t)
                // The brief softening of a slur's change: the upper harmonics dip a little with the loudness.
                val dark = if (v.xfade > 0 && t < 2 * v.xfade) hump(t / (2.0 * v.xfade)) * min(0.5, v.dipDb * 0.25)
                    else if (v.continued && t < dipTime) hump(t / dipTime) * 0.35 else 0.0
                val loud = (0.45 + 0.55 * min(1.2, vel.toDouble())).coerceIn(0.3, 1.15)
                val a0 = v.amp0; val a1 = v.amp1
                for (h in 0 until min(v.active, harmonicLimit)) {
                    val target = if (h >= v.count) 0.0 else if (a0 != null && a1 != null) (a0[h] + (a1[h] - a0[h]) * prog) * (if (h == 0 || bloom >= 1.0) 1.0 else bloom.pow(1.0 + h * p.bloom))
                        else p.harmonics[h] * (if (h == 0) 1.0 else bloom.pow(1.0 + h * p.bloom) * loud.pow(h * 0.45))
                    // B: the upper harmonics enter a little after the lower ones.
                    val enter = if (onset == 'B' && !soft && p.fade <= 0 && h > 0) smooth((t - min(0.020, 0.00175 * h) * sr) / (0.004 * sr)) else 1.0
                    val follow = if (ampNow < 1.0 && h > 0) ampNow.pow(0.35 * h) else 1.0
                    v.now[h] += (target * (1 - dark * min(1.0, h / 5.0)) * (if (h > 0) strike else 1.0) * enter * follow - v.now[h]) * slew
                }
            }
            var x = 0.0
            val w0 = twoPiOverSr * f
            val top = min(min(v.active, harmonicLimit), (nyquist / f).toInt())
            val phase = v.phase; val now = v.now
            var w = w0
            for (h in 0 until top) {
                var ph = phase[h] + w
                if (ph > TWO_PI) ph -= TWO_PI
                phase[h] = ph
                x += now[h] * sine(ph)
                w += w0
            }
            // The start of the note: a reed's or a flute's chiff, and breath - faint soft noise
            // with the highs taken out, nothing like a click or a hiss.
            if (p.chiff > 0f || p.breath > 0f) {
                v.lo1 += (noiseSample() - v.lo1) * 0.12
                v.lo2 += (v.lo1 - v.lo2) * 0.12
                val nz = v.lo2 * 5
                if (p.chiff > 0f && !v.continued && !tone.legato && t < 0.1 * sr)
                    x += p.chiff * tone.velocity * exp(-t / (0.03 * sr)) * nz * 2
                if (p.breath > 0f) {
                    // A little more at the start of a note (the tongue and the air), a little under it after.
                    val b = p.breath * (if (v.continued || tone.legato) 0.6 else 1.0 + 1.0 * exp(-t / (0.06 * sr)))
                    x += b * nz * 0.6
                }
            }
            // D: an air "t" under the start of a struck note - soft, low-passed, 30 dB below the note, 10 ms.
            var air = 0.0
            if (Feel.onset == 'D' && hardness(tone) > 0 && !v.continued && !tone.legato && v.xfade == 0L && t < 0.010 * sr) {
                if (!(p.chiff > 0f || p.breath > 0f)) { v.lo1 += (noiseSample() - v.lo1) * 0.12; v.lo2 += (v.lo1 - v.lo2) * 0.12 }
                val vv = velAt(tone, t)
                val nominal = p.gain * (if (p.spectral) amplitude(vv) else vv)
                val win = sin(PI * t / (0.010 * sr)).let { it * it }
                air = v.lo2 * 5 * 0.07 * nominal * win
            }
            buf[i] += (x * g + air).toFloat()
        }
        return false
    }

    /**
     * How long the start of the note takes: a slurred note has none; otherwise by the [Feel.onset] model - see there.
     */
    private fun attackSamples(v: Voice, sr: Double, hard: Double, onset: Char): Double {
        val tone = v.tone
        val p = tone.patch
        return if (v.xfade > 0) v.xfade.toDouble() else if (tone.legato && !v.continued) 0.012 * sr
        else if (tone.attack == Attack.SOFT && p.fade <= 0) min(0.045 * sr, max(0.012 * sr, tone.length * 0.3))
        else if (p.fade > 0) max(0.004 * sr, p.attack * sr)
        else when (onset) {
            'B' -> (if (hard > 0) 0.018 - 0.006 * hard else 0.025) * sr
            // (a plain note after a rest grows as slowly as the instrument does; a struck one is quicker)
            'C', 'D' -> max(0.030, p.attack) * (1.0 - 0.5 * hard) * sr
            else -> if (hard > 0) (0.012 - 0.006 * hard) * sr else max(0.012 * sr, p.attack * sr * 0.55)
        }
    }

    /** How firmly a note is struck, 0-1. Short articulation alone does not imply an accent. */
    private fun hardness(t: Tone): Double {
        if(t.attack==Attack.SOFT)return 0.0
        var h = t.accent.toDouble()
        if(t.attack==Attack.FIRM)h=max(h,.8)
        if (t.art and ART_MARCATO != 0) h = max(h, 1.0)
        if (t.art and ART_ACCENT != 0) h = max(h, 0.8)
        return h
    }

    private fun hump(x: Double): Double { if (x <= 0.0 || x >= 1.0) return 0.0; val h = sin(PI * x); return h * h }

    /** The loudness (0-1.5) of [tone] [t] samples in: along its line from start to end, arriving from the one before when a new dynamic. */
    private fun velAt(tone: Tone, t: Double): Float = tone.velocityAt(t)

    /** What a voice's output is multiplied by at sample [s]: the note's envelope, its loudness, its accent. */
    private fun gainAt(v: Voice, s: Long, stop: Long, relLen: Double, last: Boolean, sr: Double, feel: Feel.Setting, dipTime: Double): Double {
        val tone = v.tone
        if(tone.patch===CLICK && !clickEnabled)return 0.0
        val p = tone.patch
        val accent = tone.accent.toDouble()
        val t = (s - v.segStart).toDouble()
        val soft = v.continued || tone.legato
        val hard = hardness(tone)
        val onset = Feel.onset
        val att = attackSamples(v, sr, hard, onset)
        val decay = p.decay * sr
        // A wind's note settles only a hair after its start; a struck or plucked one dies away.
        val sustain = if (p.spectral) 1.0 - (1.0 - p.sustain.toDouble()) * (0.4 + 0.6 * hard) else p.sustain.toDouble()
        val env = when {
            v.continued -> sustain
            t < 0 -> 0.0
            t < att -> if (v.xfade > 0) sin(PI / 2 * t / att) else 0.5 * (1 - kotlin.math.cos(PI * t / att))
            p.fade > 0 -> exp(-(t - att) / (p.fade * sr) * 0.693)
            soft -> sustain
            t < att + decay -> 1.0 - (1.0 - sustain) * (t - att) / decay
            else -> sustain
        }
        // An accent: a gentle weight on the note - up to 2 dB, rising and falling back over about a tenth of a second.
        val boost = when (onset) {
            // B: a small overshoot, +1.5 dB at most, peaking at 35 ms and settled by 120 ms (accent and marcato only).
            'B' -> { val x = t / (0.035 * sr); 1.0 + (if (accent > 0 || tone.art and (ART_ACCENT or ART_MARCATO) != 0) 0.13 * hard else 0.0) * (if (x > 0) x * x * exp(2 * (1 - x)) else 0.0) }
            // C, D: firmness is a touch more level for a moment - never a separate transient.
            'C', 'D' -> (1.0 + 0.12 * hard * exp(-t / (0.08 * sr))) * (1.0 + accent * 0.24 * hump(t / (0.11 * sr)))
            else -> 1.0 + accent * 0.24 * hump(t / (0.11 * sr))
        }
        val vel = velAt(tone, t)
        var g = env * boost * p.gain * (if (p.spectral) amplitude(vel) else vel)
        if (v.continued) {
            // Taken over from the note before: the loudness it had is the loudness it has (a few ms to settle), then
            // the slur's brief softening, and the new note full.
            val w = smooth(t / (0.008 * sr))
            g = v.gainFrom * (1 - w) + g * w
        }
        // The slur's overlap: the old note fades out as the new fades in (equal power), both a little softer.
        if (v.fadeLen > 0 && s >= v.fadeAt) {
            val x = (s - v.fadeAt).toDouble() / v.fadeLen
            g *= if (x >= 1.0) 0.0 else kotlin.math.cos(PI / 2 * x)
        }
        if (v.dipHalf > 0) {
            val x = (s - (v.dipCenter - v.dipHalf)).toDouble() / (2.0 * v.dipHalf)
            if (x > 0 && x < 1) g *= 1 - (1 - Math.pow(10.0, -v.dipDb / 20)) * hump(x)
        }
        if (last && s >= stop) {
            // A natural release: an exponential fall (-40 dB over the release), tapered to nothing at its very end.
            val x = (s - stop).toDouble() / relLen
            g *= if (x >= 1.0) 0.0 else exp(-4.6 * x) * (if (x > 0.9) 1 - smooth((x - 0.9) / 0.1) else 1.0)
        }
        return g
    }

    /** What the voice's pitch is multiplied by at sample [s]: vibrato, the lips settling, a glide from the note before, a drift. */
    private fun pitchAt(v: Voice, s: Long, sr: Double, glideTime: Double): Double {
        val tone = v.tone
        val p = tone.patch
        val t = (s - v.segStart).toDouble()
        val age = (s - v.born).toDouble()
        val vibDelay = p.vibDelay * sr
        val plan = tone.vib
        val vib = if (plan != null) {
            // The planned vibrato: depth and rate wander, the phase added up so it never jumps.
            val ts = (s - plan.origin) / sr
            if (v.vibLast == Long.MIN_VALUE) v.vibLast = s
            v.vibPhase += 2 * PI * plan.rateAt(ts) * max(0L, s - v.vibLast) / sr
            v.vibLast = max(v.vibLast, s)
            plan.depthAt(ts) / 1200.0 * sin(v.vibPhase)
        } else if (p.vibratoHz > 0 && v.vibOk && age > vibDelay)
            p.vibratoCents / 1200.0 * sin(2 * PI * p.vibratoHz * age / sr) * min(1.0, (age - vibDelay) / (0.4 * sr)) else 0.0
        // Lips settling onto the note (brass): only on a note that is struck.
        val scoop = if (p.scoop > 0 && !v.continued && v.xfade == 0L && !tone.legato) -p.scoop * (if (hardness(tone) > 0) 0.3 else 0.6) / 1200.0 * exp(-t / (0.03 * sr)) else 0.0
        val drift = 2.0 / 1200.0 * sin(2 * PI * 0.31 * age / sr + v.drift)
        // A slurred note starts a few cents flat and settles (the lips finding the partial).
        val flat = if (v.xfade > 0 && v.settle > 0) -v.flat / 1200.0 * exp(-t / (v.settle * 0.001 * sr / 3)) else 0.0
        val glide = if (v.glideOct != 0.0) v.glideOct * (1 - smooth(t / glideTime)) else 0.0
        val m = 1.0 + (vib + scoop + drift + flat) * 0.693
        return if (glide != 0.0) m * 2.0.pow(glide) else m
    }

    /**
     * A spectral voice's harmonics at [level] loudness: falling away the faster the softer it is
     * played, lifted near the body's resonance, the even ones faint low in a clarinet's range -
     * normalised so the whole is as loud however bright.
     */
    private object Spectra {
        /**
         * A brass tone's harmonics: n-th = e^(-k (n-1)), k from [Patch.slopeSoft] (soft) to [Patch.slopeLoud] (loud);
         * lifted by the body's resonance, rolled off above a cutoff that rises with loudness. Smooth and monotonic
         * apart from the resonance: no hollow (clarinet-like) odd/even pattern.
         */
        fun voiced(v: Voicing, p: Patch, f0: Double, level: Float, count: Int): DoubleArray {
            val midi = 69 + 12 * ln(f0 / 440.0) / ln(2.0)
            val a = DoubleArray(count)
            var sum = 0.0
            for (h in 0 until count) {
                val x = Math.pow(10.0, v.db(h, midi, level.toDouble(), p.toneBlend) / 20)
                a[h] = x; sum += x * x
            }
            val norm = 1.0 / kotlin.math.sqrt(sum.coerceAtLeast(1e-9))
            for (h in 0 until count) a[h] *= norm * 1.6
            return a
        }

        fun brass(p: Patch, f0: Double, loud: Double, count: Int): DoubleArray {
            val k = p.slopeSoft + (p.slopeLoud - p.slopeSoft) * loud
            val fc = p.cutoffSoft * (p.cutoffLoud / p.cutoffSoft).pow(loud)
            val a = DoubleArray(count)
            var sum = 0.0
            for (h in 0 until count) {
                val fh = f0 * (h + 1)
                var v = exp(-h * k)
                val oct = ln(fh / p.formantHz) / 0.693
                v *= 1.0 + (p.formantGain - 1.0) * exp(-oct * oct * 1.0)
                val r = fh / fc
                v /= kotlin.math.sqrt(1.0 + r * r * r * r)
                a[h] = v; sum += v * v
            }
            val norm = 1.0 / kotlin.math.sqrt(sum.coerceAtLeast(1e-9))
            for (h in 0 until count) a[h] *= norm * 1.6
            return a
        }

        fun spectrum(p: Patch, f0: Double, level: Float, count: Int): DoubleArray {
            val loud = ((level - 0.25) / 0.85).coerceIn(0.0, 1.0)
            p.voicing?.let { return voiced(it, p, f0, level, count) }
            if (p.brass) return brass(p, f0, loud, count)
            val slope = p.slopeSoft + (p.slopeLoud - p.slopeSoft) * loud
            val a = DoubleArray(count)
            var sum = 0.0
            for (h in 0 until count) {
                val n = h + 1
                val fh = f0 * n
                var v = 1.0 / n.toDouble().pow(slope)
                // The body's resonance: about an octave wide, on a log scale.
                val oct = ln(fh / p.formantHz) / 0.693
                v *= 1.0 + (p.formantGain - 1.0) * exp(-oct * oct * 2.0)
                if (p.oddBelow > 0 && n % 2 == 0 && fh < p.oddBelow) v *= 0.12
                a[h] = v; sum += v * v
            }
            val norm = 1.0 / kotlin.math.sqrt(sum.coerceAtLeast(1e-9))
            for (h in 0 until count) a[h] *= norm * 1.6
            return a
        }
    }

    /**
     * A small hall (Schroeder's reverberator: four combs in parallel, two all-passes after): mono,
     * the same on every device; about a second and a half to die away, mixed under the dry sound.
     */
    private class Room(rate: Int) {
        private val k = rate / 44100.0
        private val combs = intArrayOf(1557, 1617, 1491, 1422).map { FloatArray((it * k).toInt().coerceAtLeast(1)) }
        private val combAt = IntArray(4)
        private val combLow = FloatArray(4)
        private val passes = intArrayOf(556, 225).map { FloatArray((it * k).toInt().coerceAtLeast(1)) }
        private val passAt = IntArray(2)
        private val feedback = 0.76f
        private val damp = 0.3f
        private val wet = 0.015f

        fun process(buf: FloatArray) {
            for (i in buf.indices) {
                val input = buf[i] * 0.25f
                var out = 0f
                for (c in combs.indices) {
                    val line = combs[c]; val j = combAt[c]
                    val y = line[j]
                    combLow[c] = y * (1 - damp) + combLow[c] * damp
                    line[j] = input + combLow[c] * feedback
                    combAt[c] = if (j + 1 >= line.size) 0 else j + 1
                    out += y
                }
                for (a in passes.indices) {
                    val line = passes[a]; val j = passAt[a]
                    val y = line[j]
                    line[j] = out + y * 0.5f
                    out = y - out * 0.5f
                    passAt[a] = if (j + 1 >= line.size) 0 else j + 1
                }
                buf[i] = buf[i] + out * wet
            }
        }
    }
}

/**
 * Bars of a score played on a [Synth]: from bar [from] to bar [to] (numbers as read), at [bpm]
 * quarter notes a minute, as they sound ([transpose] semitones written above sounding), round
 * again if [loop] - each time a little faster, by [rampStep] bpm up to [rampTo], for working a
 * passage up to tempo.
 */
class ScorePlayer(
    val synth: Synth,
    private val score: Score,
    val from: Int,
    val to: Int,
    bpm: Double,
    private val transpose: Int,
    private val patch: Synth.Patch,
    val loop: Boolean = false,
    private val rampTo: Double? = null,
    private val rampStep: Double = 0.0,
    /** A drum part: played on the drums (see [DrumKind]). */
    private val drums: DrumKind? = null,
    /** The metronome's click with the music, on its beats. */
    private val click: Boolean = false,
    /** The bars to play, in order, where given (from a bar on, repeats and all: [PlayOrder.from]) - else those numbered [from] to [to]. */
    order: List<Measure>? = null,
    private val staves: List<Performance.Staff> = emptyList()
) {
    /** Position within the sounding bar, for a quiet progress rail rather than a note-covering tint. */
    val barProgress: Float get() {
        val position = synth.position - passStart
        val at = starts.indexOfLast { it <= position }
        if (at < 0) return 0f
        val end = starts.getOrNull(at + 1) ?: passLength
        return ((position - starts[at]).toDouble() / (end - starts[at]).coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
    }
    /** The tempo now: goes up round each loop when ramping. */
    @Volatile var bpm: Double = bpm
        private set
    /** Tempo whose timeline is actually in [synth]; only the render thread changes it. */
    private var appliedBpm: Double = bpm

    /** The bar being played now, and how many times round; for showing where it is. */
    @Volatile var bar: Int = from
        private set
    @Volatile var round: Int = 0
        private set
    @Volatile var finished: Boolean = false
        private set

    /** Where each bar of the pass starts, in samples from the pass's start, and how long the pass is. */
    private var starts = LongArray(0)
    private var numbers = IntArray(0)
    private var passStart = 0L
    private var passLength = 0L

    private val bars = order ?: score.measures.filter { it.number + it.bars - 1 >= from && it.number <= to }

    init { synth.clickEnabled=click;schedule(0L) }

    /** One pass through the bars, from sample [at]: played as a player would ([Performance]). */
    private fun schedule(at: Long) {
        passStart = at
        val played = if (staves.isEmpty()) Performance.play(bars, bpm, synth.sampleRate, transpose, patch, at, drums, true)
            else Performance.playStaves(bars, staves, bpm, synth.sampleRate, at)
        starts = played.barStarts; numbers = played.barNumbers
        passLength = played.length
        synth.add(played.tones)
    }

    /**
     * Request a tempo while playing. The caller is often the UI thread, so this only publishes
     * the newest value. The render thread applies (and therefore coalesces) the expensive retime.
     */
    fun setTempo(to: Double) {
        if (to <= 0 || kotlin.math.abs(to - bpm) < 1e-6) return
        bpm = to
    }

    private fun applyRequestedTempo() {
        val to = bpm
        if (to <= 0 || kotlin.math.abs(to - appliedBpm) < 1e-6) return
        val ratio = appliedBpm / to
        val into = synth.position - passStart
        synth.retime(ratio)
        for (i in starts.indices) if (starts[i] > into) starts[i] = into + ((starts[i] - into) * ratio).toLong()
        if (passLength > into) passLength = into + ((passLength - into) * ratio).toLong()
        appliedBpm = to
    }

    /** The next samples into [buf]; keeps [bar] up to date and goes round again when looping. */
    fun fill(buf: FloatArray) {
        if (finished) return
        applyRequestedTempo()
        synth.fill(buf)
        val into = synth.position - passStart
        val i = starts.indexOfLast { it <= into }
        if (i >= 0) bar = numbers[i]
        if (into >= passLength) {
            if (loop && passLength > 0) {
                rampTo?.let { top -> bpm = min(top, bpm + rampStep) }
                appliedBpm = bpm
                schedule(synth.position)
                bar = numbers.firstOrNull() ?: from
                round++
            } else if (into >= passLength + synth.sampleRate / 2) finished = true
        }
    }
}

/**
 * The band without you: every other part's bars played together on a [Synth], each on its own
 * instrument, laid on [mine]'s timeline bar by bar - by bar number, so repeats and time changes
 * follow the part being played from. From bar [from] to [to] of [mine] (in playing order), at [bpm].
 */
class EnsemblePlayer(
    val synth: Synth,
    mine: Score,
    others: List<Voice>,
    val from: Int,
    val to: Int,
    val bpm: Double,
    /** Your own part, quietly, to play along with: its loudness (0 for none). */
    guide: Pair<Voice, Float>? = null,
    /** [mine]'s bars to play, in order, where given (see [PlayOrder.from]) - else those numbered [from] to [to]. */
    order: List<Measure>? = null,
    /** The metronome's click with the band, on the beats of [mine]. */
    click: Boolean = false
) {
    val barProgress: Float get() {
        val at = starts.indexOfLast { it <= synth.position }
        if (at < 0) return 0f
        // A printed multi-measure rest is one visible box. Its cursor must cross that box once,
        // not reset at every hidden canonical bar and look as if the rest is looping.
        val start = starts[spanFirst[at]]
        val end = starts.getOrNull(spanEnd[at]) ?: length
        return ((synth.position - start).toDouble() / (end - start).coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
    }
    /** One part: its notes, how far it is written above where it sounds, how it sounds. */
    class Voice(val score: Score, val transpose: Int, val patch: Synth.Patch,
                /** Drums: the drums each note is (see [DrumKind]), in place of its pitches. */
                val drums: DrumKind? = null,
                /** Section balance before the shared headroom budget (for example low brass). */
                val balance: Float = 1f)

    @Volatile var bar: Int = from
        private set
    @Volatile var finished = false
        private set

    private val starts: LongArray
    private val numbers: IntArray
    private val spanFirst: IntArray
    private val spanEnd: IntArray
    private var length: Long
    /** The tempo now: changed while playing by [setTempo]. */
    @Volatile var tempo: Double = bpm
        private set
    /** Tempo whose pending tones/timeline have been retimed; owned by the render thread. */
    private var appliedTempo: Double = bpm
    var pitchedGain: Float = 0f
        private set
    var percussionGain: Float = 0f
        private set

    /** Publish the newest requested tempo; the render thread performs the expensive retime. */
    fun setTempo(to: Double) {
        if (to <= 0 || kotlin.math.abs(to - tempo) < 1e-6) return
        tempo = to
    }

    private fun applyRequestedTempo() {
        val to = tempo
        if (to <= 0 || kotlin.math.abs(to - appliedTempo) < 1e-6) return
        val ratio = appliedTempo / to
        val now = synth.position
        synth.retime(ratio)
        for (i in starts.indices) if (starts[i] > now) starts[i] = now + ((starts[i] - now) * ratio).toLong()
        if (length > now) length = now + ((length - now) * ratio).toLong()
        appliedTempo = to
    }

    init {
        val order = order ?: PlayOrder.unrolled(mine).measures.filter { it.number + it.bars - 1 >= from && it.number <= to }
        // The timeline: every bar of the part played from, in playing order (a rest of many bars
        // as that many bars), each as long as it is played.
        val numbers = ArrayList<Int>(); val lengths = ArrayList<Double>(); val mineBars = ArrayList<Measure?>()
        val spanFirst = ArrayList<Int>(); val spanEnd = ArrayList<Int>()
        for (mm in order) for (k in 0 until mm.bars) {
            val first = numbers.size - k
            numbers += mm.number + k
            lengths += if (mm.bars > 1) mm.time.quarters else mm.playedQuarters
            mineBars += if (mm.bars > 1) null else mm
            spanFirst += first
            spanEnd += first + mm.bars
        }
        val len = lengths.toDoubleArray()
        fun along(v: Voice): List<Measure?> = EnsembleBarAlignment.align(mine, order, v.score)
        // Every part planned on the one timeline; one tempo for all, led by the part played from.
        val plans = others.map { v -> Interpretation.analyse(along(v), len, v.drums) }
        val lead = Interpretation.analyse(mineBars, len)
        val map = Interpretation.tempoMap(listOf(lead) + plans, bpm, ensemble = true)
        // Balance pitched and unpitched sections independently. Counting three percussion parts in
        // the old all-voice square-root divisor made the winds quieter, while the drums' naturally
        // larger patch gain still reached the limiter first. The result was quiet harmony under
        // full-scale clicks. Percussion now gets its own lower transient budget and cannot turn
        // down the pitched band merely by being present.
        val means = plans.map { p -> p.notes.flatMap { it.keys.toList() }.takeIf { it.isNotEmpty() }?.average() }
        val pitched = others.indices.filter { others[it].drums == null && means[it] != null }
        // Give the section a fixed energy budget rather than relying on the limiter to turn down
        // every tutti. Per-instrument balance is included in the divisor, so lifting low brass
        // changes the balance without silently increasing the band's total peak budget.
        val balanceEnergy = pitched.sumOf { i ->
            val b = others[i].balance.coerceIn(0f, 6f).toDouble(); b * b
        }.coerceAtLeast(1.0)
        val pitchedBase = 0.68f / kotlin.math.sqrt(balanceEnergy).toFloat()
        val drums = others.indices.filter { others[it].drums != null }
        val drumEnergy = drums.sumOf { i ->
            val b = others[i].balance.coerceIn(0f, 6f).toDouble(); b * b
        }.coerceAtLeast(1.0)
        // DrumVoice has a much higher crest factor than a sustained wind (the same RMS produces a
        // far larger instantaneous peak), so its numerical base is intentionally much lower.
        val drumBase = 0.02f / kotlin.math.sqrt(drumEnergy).toFloat()
        pitchedGain = pitchedBase
        percussionGain = drumBase
        val tones = ArrayList<Synth.Tone>()
        for ((i, v) in others.withIndex()) {
            val gain = if (v.drums != null) drumBase * v.balance.coerceIn(0f, 6f)
                else pitchedBase * v.balance.coerceIn(0f, 6f)
            tones += Interpretation.tones(plans[i], map, synth.sampleRate, v.transpose, v.patch, 0L, gain, v.drums)
        }
        // Your own part as well, where wanted - at the loudness asked for.
        guide?.let { (v, g) -> if (g > 0f) tones += Interpretation.tones(lead, map, synth.sampleRate, v.transpose,
            v.patch, 0L, pitchedBase * g * v.balance.coerceIn(0f, 6f), v.drums) }
        synth.clickEnabled=click
        tones += Performance.clicks(mineBars, lead.barQ, map, synth.sampleRate)
        starts = LongArray(numbers.size) { (map.seconds(lead.barQ[it]) * synth.sampleRate).toLong() }
        this.numbers = numbers.toIntArray()
        this.spanFirst = spanFirst.toIntArray()
        this.spanEnd = spanEnd.toIntArray()
        length = (map.seconds(lead.totalQ) * synth.sampleRate).toLong()
        synth.add(tones)
    }

    fun fill(buf: FloatArray) {
        if (finished) return
        applyRequestedTempo()
        synth.fill(buf)
        val i = starts.indexOfLast { it <= synth.position }
        if (i >= 0) bar = numbers[i]
        if (synth.position >= length + synth.sampleRate / 2) finished = true
    }
}
