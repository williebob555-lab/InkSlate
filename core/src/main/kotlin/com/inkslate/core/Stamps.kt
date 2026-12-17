package com.inkslate.core

import com.inkslate.core.Stroke.Kind as StrokeKind
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ready-made drawings you would otherwise redraw every week.
 *
 * Lives in `:core` because a stamp is geometry: it produces ordinary strokes, and a number line
 * built one way on the tablet and another way on the laptop would be two different drawings
 * wearing one name. Both builds call this and only the picker around it is written twice.
 *
 * Produced as ordinary strokes rather than images, so a stamp can be moved, resized, recoloured
 * and partly erased like anything else you drew - and so it exports as vectors.
 *
 * Every stamp is *parameterised* rather than fixed. A number line that always runs -5 to 5 is
 * wrong for most of the questions that need one; a pie divided into eighths cannot show thirds;
 * a polygon that is always a triangle is not a polygon. The parameters live in [StampOptions],
 * and each [Kind] declares which of them it actually responds to, so the picker can show the two
 * or three controls that matter for the stamp in hand rather than a wall of settings that mostly
 * do nothing.
 *
 * Every stamp also has its own colour and line weight. They used to come from the pen in hand,
 * which meant a graph drawn after a red correction came out red, and changing the pen to fix it
 * changed the handwriting as well.
 *
 * Each stroke a stamp makes carries a [StampTag] naming the stamp and its settings, so a stamp
 * already on the page can be changed - a range widened, a colour fixed - by building it again in
 * the same place rather than by deleting it and starting over.
 */
object Stamps {

    /** Sections in the picker. Thirty-odd stamps in one undifferentiated grid is a search. */
    enum class Group(val label: String) {
        SHAPES("Shapes"),
        PLOTS("Graphs of equations"),
        MATHS("Maths"),
        GRAPHS("Graphs & grids"),
        MARKING("Marking"),
        WRITING("Writing & music"),
        DIAGRAMS("Diagrams")
    }

    /** Which controls a stamp responds to. Anything not listed is left out of its options panel. */
    enum class Knob {
        DIVISIONS, LABELS, RANGE, FILLED, VARIANT,
        /** Where the horizontal axis starts and ends, and the value between ticks. */
        X_AXIS,
        /** The same for the vertical axis. */
        Y_AXIS,
        /** Tick marks on or off. */
        TICKS,
        /** Numbers at the ticks on or off. */
        TICK_VALUES,
        /** What the axes are called: x and y, or t and d, or nothing. */
        AXIS_NAMES,
        DASH,
        FILL,
        /** What each end of a line looks like. */
        ENDS,
        /** An equation, typed. */
        EQUATION,
        /** A sine's amplitude, period, phase and offset, as numbers rather than as an equation. */
        WAVE,
        /** A continuous signal turned into samples in time, and rounded to a bit depth. */
        SAMPLING,
        /** Which angles a circle is marked at, and which one is called out. */
        ANGLES,
        /** How hard and at what angle something was thrown. */
        THROW,
        /** Which points on the curve are marked, and how. */
        POI
    }

    /** Near-black rather than black, so a stamp sits with handwriting instead of shouting over it. */
    const val INK = 0xFF1F1F1F.toInt()

    /** The most ticks one axis will draw; beyond this a step is widened rather than obeyed. */
    const val MAX_TICKS = 100

    /**
     * The most samples a discrete signal will draw.
     *
     * A sampling interval is a typed number, and one typed a thousand times too small should draw
     * a crowded graph rather than a hundred thousand strokes.
     */
    const val MAX_SAMPLES = 400

    /** The bit depths a quantised signal is drawn at. */
    val QUANT_BITS: IntRange = 1..12

    /**
     * The adjustable part of a stamp.
     *
     * One shared shape rather than a class per stamp: the *meaning* of [divisions] differs - it
     * is sides on a polygon, bars in a staff - but the control is the same stepper every time,
     * and [Kind.divisionsLabel] is what tells the user which it is here.
     *
     * Serializable because it travels inside the document, on every stroke a stamp makes, and
     * every field has a default so a build that predates a field reads the rest.
     */
    @Serializable
    data class StampOptions(
        val divisions: Int = 8,
        val labels: Boolean = true,
        /** The horizontal range: from, to and the value between ticks. */
        val rangeFrom: Float = -5f,
        val rangeTo: Float = 5f,
        val step: Float = 1f,
        /** How many parts are shaded, for the fraction stamps. */
        val filled: Int = 0,
        val variant: Int = 0,
        val color: Int = INK,
        /** Line weight in page points. */
        val weight: Float = 1.5f,
        /** Width it was last placed at, in page points; 0 until it has been placed. */
        val size: Float = 0f,
        /** Last freeform height for tap placement of boxes and ovals. */
        val shapeHeight: Float = 0f,
        /** Custom vertex pairs in the stamp's local unit square, in A, B, C order. */
        val vertices: List<Float> = emptyList(),
        val cubeDepth: Float = 0.28f,
        val angleDegrees: Float? = null,
        val baseDegrees: Float = 0f,
        val yFrom: Float = -5f,
        val yTo: Float = 5f,
        val yStep: Float = 1f,
        val ticks: Boolean = true,
        val tickValues: Boolean = true,
        val xName: String = "x",
        val yName: String = "y",
        val dash: DashStyle = DashStyle.SOLID,
        val fill: FillStyle = FillStyle.NONE,
        val startEnd: LineEnd = LineEnd.NONE,
        val finishEnd: LineEnd = LineEnd.ARROW,

        // ---- the parts of a stamp, each on its own -------------------------------------
        // Every one of these defaults to drawing exactly what the stamp drew before it existed.
        // A colour of 0 means "the stamp's own colour", so a stamp recoloured in one go still
        // recolours everywhere nobody has chosen otherwise.

        /** Line ends, and the arrowheads a stamp draws: their size against the weight's. */
        val endScale: Float = 1f,
        /** The heads on a stamp's own arrows - axes, number lines, flow arrows. */
        val arrowEnds: LineEnd = LineEnd.ARROW,
        /** Tick marks, dividers and other secondary lines. */
        val detailColor: Int = 0,
        val detailWeight: Float = 1f,
        val tickLength: Float = 1f,
        /** Gridlines, hatching and the finest lines. */
        val gridColor: Int = 0,
        val gridWeight: Float = 1f,
        val gridDash: DashStyle = DashStyle.SOLID,
        /** Shaded parts, and the fill of a box or oval. */
        val fillColor: Int = 0,
        /** Labels and axis names. */
        val textColor: Int = 0,
        val textScale: Float = 1f,
        val textFont: TextFont = TextFont.SANS,
        val textBold: Boolean = false,
        /** Numbers at ticks: their size against the labels', and anything written after them. */
        val valueScale: Float = 1f,
        val valueSuffix: String = "",
        /** The whole stamp. */
        val opacity: Float = 1f,

        // ---- graphs of equations -------------------------------------------------------
        /** What to draw, in the notation homework is written in. See [Expr]. */
        val expression: String = "sin(x)",
        val degrees: Boolean = false,
        /**
         * A sinusoid in the terms a signals course uses.
         *
         * Held as angular frequency, because that is the one the maths is written in; the panel
         * lets it be typed as omega, as a frequency or as a period, and the other two follow.
         */
        val amplitude: Float = 1f,
        /** Angular frequency in radians per second. */
        val omega: Float = 6.2832f,
        /** Which of omega, frequency and period the panel is editing. */
        val waveIn: WaveIn = WaveIn.OMEGA,
        /** Phase, in radians unless [phaseInDegrees]. A lead is positive. */
        val phase: Float = 0f,
        val phaseInDegrees: Boolean = false,
        /** The DC term the wave sits on. */
        val offset: Float = 0f,
        /** Cosine rather than sine, which is the same wave a quarter turn along. */
        val cosine: Boolean = false,
        /** Decay of an e^(-at) envelope, in per-second. Zero for a wave that does not decay. */
        val damping: Float = 0f,
        val showEnvelope: Boolean = true,

        // ---- the same signal, in discrete time -----------------------------------------
        /**
         * The sampling interval Ts, in the graph's own units across. Zero draws it continuous.
         *
         * Given as an interval rather than a rate because that is what a question gives - "sampled
         * every 0.1 s" - and the rate, the Nyquist frequency and whether it aliases all follow from
         * it and are reported rather than typed.
         */
        val sampleEvery: Float = 0f,
        val discreteStyle: DiscreteStyle = DiscreteStyle.STEMS,
        /** The underlying signal behind its samples, which is the picture that shows aliasing. */
        val showContinuous: Boolean = true,
        /** Rounding each sample to a finite number of levels. Off is infinite bit depth. */
        val quantize: Boolean = false,
        val quantBits: Int = 3,
        /** The levels themselves, drawn across, so what the rounding did is visible. */
        val showLevels: Boolean = true,
        /**
         * A thrown object, in the mix a question gives: a position, a velocity and an
         * acceleration. The velocity can be typed as a speed and an angle or as its components,
         * because both turn up, and the two are the same numbers either way round.
         */
        val startX: Float = 0f,
        val startHeight: Float = 0f,
        val velocityIn: VelocityIn = VelocityIn.SPEED_ANGLE,
        val speed: Float = 20f,
        val launchAngle: Float = 45f,
        val velocityX: Float = 14.14f,
        val velocityY: Float = 14.14f,
        /** Gravity, as a positive number pulling down. */
        val gravity: Float = 9.81f,
        /** Any acceleration along the ground - a thrust, a slope, a drag term a question gives. */
        val accelX: Float = 0f,
        /** Stop after this many seconds rather than at the ground. 0 means "until it lands". */
        val stopAfter: Float = 0f,
        /** Velocity arrows along the path, and whether each is split into its components. */
        val velocityArrows: Int = 0,
        val componentArrows: Boolean = false,
        val vectorColor: Int = 0,
        val vectorScale: Float = 1f,
        /** Dots along the arc at equal times, which is what shows it speeding up. 0 for none. */
        val timeMarks: Int = 0,
        /** Axes with the curve, or the curve on its own to lay over a graph already drawn. */
        val showAxes: Boolean = true,
        /** Let the curve decide the axes, rather than the axes cropping the curve. */
        val fitAxes: Boolean = true,
        /** The plotted line itself. */
        val curveColor: Int = 0,
        val curveWeight: Float = 1.6f,
        val curveDash: DashStyle = DashStyle.SOLID,
        val smoothness: Int = 240,
        /** Which points are marked. */
        val markMax: Boolean = true,
        val markMin: Boolean = true,
        val markZeros: Boolean = true,
        val markIntercept: Boolean = false,
        val markerShape: MarkerShape = MarkerShape.RING,
        val markerScale: Float = 1f,
        val markerColor: Int = 0,
        val markerLabels: PoiLabel = PoiLabel.COORDINATES,
        /** How many decimals a number is written to, here and on the axes. */
        val decimals: Int = 2,

        // ---- a circle's angles -----------------------------------------------------------
        /**
         * Angles every pi over this: 6 marks every 30 degrees, 4 every 45.
         *
         * It is the denominator rather than a count of spokes because that is how the angles are
         * named - the chart is there to say pi/6, not "spoke 1 of 12".
         */
        val angleStep: Int = 6,
        val angleLabels: AngleLabel = AngleLabel.RADIANS,
        /** One angle called out in degrees, with its legs and its exact values. Below 0: none. */
        val markAngle: Float = -1f,
        /** The right triangle under the called-out angle: cos along the axis, sin up to the point. */
        val angleLegs: Boolean = true,
        /** A mark where each angle meets the circle. */
        val angleDots: Boolean = false,

        // ---- units -----------------------------------------------------------------------
        /** The unit each axis is in - "s", "V", "Hz", "m". Blank for a plain number. */
        val xUnit: String = "",
        val yUnit: String = "",
        /** How large the numbers on each axis are written; automatic reads it off the range. */
        val xPrefix: SiPrefix = SiPrefix.AUTO,
        val yPrefix: SiPrefix = SiPrefix.AUTO
    )

    /** Which way round a velocity is given. */
    @Serializable
    enum class VelocityIn(val label: String) {
        SPEED_ANGLE("Speed and angle"),
        COMPONENTS("Components")
    }

    /** Which way round a sinusoid's frequency is given. */
    @Serializable
    enum class WaveIn(val label: String) {
        OMEGA("Angular frequency \u03c9"),
        FREQUENCY("Frequency f"),
        PERIOD("Period T")
    }

    /**
     * A range rounded out to numbers somebody would choose, and the step between its ticks.
     *
     * Fitted axes otherwise come out reading 0.7183 to 2.9962 in steps of 0.2779, which is
     * arithmetically correct and unreadable.
     */
    fun niceRange(low: Float, high: Float, keepZero: Boolean): Triple<Float, Float, Float> {
        var lo = min(low, high)
        var hi = max(low, high)
        if (keepZero) { lo = min(lo, 0f); hi = max(hi, 0f) }
        if (hi - lo < 1e-9f) { lo -= 1f; hi += 1f }
        val pad = (hi - lo) * 0.08f
        lo -= pad; hi += pad
        val step = niceStep((hi - lo) / 6f)
        val start = kotlin.math.floor(lo / step) * step
        val end = kotlin.math.ceil(hi / step) * step
        return Triple(start, end, step)
    }

    /** 1, 2, 5, 10, 20, 50... the steps people count in. */
    fun niceStep(rough: Float): Float {
        if (!(rough > 0f) || !rough.isFinite()) return 1f
        val power = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(rough.toDouble()))).toFloat()
        val scaled = rough / power
        val nice = when {
            scaled <= 1f -> 1f
            scaled <= 2f -> 2f
            scaled <= 5f -> 5f
            else -> 10f
        }
        return nice * power
    }

    /** How big the numbers on an axis are written, and the prefix that then applies. */
    fun unitScale(prefix: SiPrefix, largest: Float): SiPrefix =
        if (prefix == SiPrefix.AUTO) SiPrefix.forSize(largest.toDouble()) else prefix

    /** An axis title with its unit on it: "t" in seconds shown in thousandths reads "t (ms)". */
    fun axisName(name: String, unit: String, scale: SiPrefix): String = when {
        unit.isBlank() -> name
        name.isBlank() -> "(" + scale.symbol + unit + ")"
        else -> name + " (" + scale.symbol + unit + ")"
    }

    /** The flight [o] describes, whichever way its velocity was typed in. */
    fun flightOf(o: StampOptions): Plots.Flight {
        val stop = o.stopAfter.takeIf { it > 0f }?.toDouble()
        return if (o.velocityIn == VelocityIn.COMPONENTS) {
            Plots.Flight(
                startX = o.startX.toDouble(), startY = o.startHeight.toDouble(),
                vx = o.velocityX.toDouble(), vy = o.velocityY.toDouble(),
                ax = o.accelX.toDouble(), ay = -kotlin.math.abs(o.gravity.toDouble()),
                stopAfter = stop
            )
        } else {
            Plots.Flight.fromSpeedAngle(
                speed = o.speed.toDouble(), angleDegrees = o.launchAngle.toDouble(),
                gravity = o.gravity.toDouble(), startHeight = o.startHeight.toDouble(),
                startX = o.startX.toDouble(), accelX = o.accelX.toDouble(), stopAfter = stop
            )
        }
    }

    /** The value of a sinusoid at [t], from the options as a signals course would give them. */
    fun waveAt(o: StampOptions, t: Double): Double {
        val phase = if (o.phaseInDegrees) o.phase * Math.PI / 180.0 else o.phase.toDouble()
        val angle = o.omega.toDouble() * t + phase
        val wave = if (o.cosine) kotlin.math.cos(angle) else kotlin.math.sin(angle)
        val envelope = if (o.damping != 0f) kotlin.math.exp(-o.damping.toDouble() * t) else 1.0
        return o.offset + o.amplitude * envelope * wave
    }

    /** How often a sampled signal is sampled, in hertz when its axis is in seconds. */
    fun rateOf(o: StampOptions): Float = if (o.sampleEvery > 0f) 1f / o.sampleEvery else 0f

    /**
     * The frequency a sinusoid above the Nyquist limit is *seen* at once it has been sampled.
     *
     * The point of drawing samples at all: a 900 Hz tone sampled at 1 kHz does not look like a
     * 900 Hz tone, it looks like a 100 Hz one, and that is the answer to the question.
     */
    fun aliasOf(o: StampOptions): Float {
        val fs = rateOf(o)
        if (fs <= 0f) return 0f
        val f = frequencyOf(o)
        return kotlin.math.abs(f - fs * kotlin.math.round(f / fs))
    }

    /** Whether the sampling rate is too low for the wave, so the drawn samples fold it down. */
    fun aliases(o: StampOptions): Boolean {
        val fs = rateOf(o)
        return fs > 0f && kotlin.math.abs(frequencyOf(o)) > fs / 2f + 1e-6f
    }

    /** The full scale a quantised signal is rounded within: the wave's own swing about its offset. */
    fun quantFullScale(o: StampOptions): Pair<Float, Float> {
        val a = kotlin.math.abs(o.amplitude)
        return (o.offset - a) to (o.offset + a)
    }

    /** The envelope a damped sinusoid sits inside, above and below its offset. */
    fun envelopeAt(o: StampOptions, t: Double): Double =
        kotlin.math.abs(o.amplitude.toDouble()) *
            (if (o.damping != 0f) kotlin.math.exp(-o.damping.toDouble() * t) else 1.0)

    /** Frequency in hertz, from the angular frequency. */
    fun frequencyOf(o: StampOptions): Float = (o.omega / (2f * Math.PI.toFloat()))

    /** Period in seconds, from the angular frequency. */
    fun periodOf(o: StampOptions): Float =
        if (o.omega != 0f) (2f * Math.PI.toFloat() / o.omega) else Float.POSITIVE_INFINITY

    private val featureCache = HashMap<Pair<Kind, StampOptions>, Set<Feature>>()

    /** The separate parts a stamp is drawn with, each of which has its own settings. */
    enum class Feature { TEXT, VALUES, DETAIL, FINE, FILL, ARROWS, CURVE, MARKERS, VECTORS }

    enum class Kind(
        val label: String,
        val group: Group,
        /** Width-to-height ratio the stamp looks right at, before options adjust it. */
        private val baseAspect: Float,
        val knobs: Set<Knob>,
        val divisionsLabel: String = "Divisions",
        val divisionsRange: IntRange = 2..24,
        val variants: List<String> = emptyList(),
        val defaults: StampOptions = StampOptions()
    ) {
        // ---- shapes ----
        // Line, box and oval are stamps like the rest, carrying their own colour and weight and
        // changed afterwards through the same panel. There is no separate arrow: an arrow is a
        // line with an arrow for an end, and either end can be chosen.
        LINE("Line", Group.SHAPES, 6f, setOf(Knob.ENDS, Knob.DASH)),
        BOX("Box", Group.SHAPES, 1.4f, setOf(Knob.DASH, Knob.FILL)),
        OVAL("Oval", Group.SHAPES, 1.4f, setOf(Knob.DASH, Knob.FILL)),

        // ---- graphs of equations ----
        // Smart in what they work out, ordinary in what they draw: every one of these comes out
        // as the same strokes anything else does, so a curve can be moved, erased in part,
        // restyled, exported and synced like a drawn one - and changed again afterwards.
        PLOT(
            "Equation graph", Group.PLOTS, 1.3f,
            setOf(
                Knob.EQUATION, Knob.SAMPLING, Knob.POI, Knob.X_AXIS, Knob.Y_AXIS,
                Knob.TICKS, Knob.TICK_VALUES, Knob.AXIS_NAMES
            ),
            defaults = StampOptions(rangeFrom = -6.2832f, rangeTo = 6.2832f, step = 1.5708f)
        ),
        SINE(
            "Sine wave", Group.PLOTS, 1.8f,
            setOf(
                Knob.WAVE, Knob.SAMPLING, Knob.POI, Knob.X_AXIS, Knob.Y_AXIS,
                Knob.TICKS, Knob.TICK_VALUES, Knob.AXIS_NAMES
            ),
            defaults = StampOptions(
                // A signals default: one second of a 1 Hz wave, in seconds and volts.
                rangeFrom = 0f, rangeTo = 1f, step = 0.25f, expression = "",
                xName = "t", yName = "x(t)", xUnit = "s", markerLabels = PoiLabel.NONE
            )
        ),
        PROJECTILE(
            "Projectile arc", Group.PLOTS, 1.6f,
            setOf(
                Knob.THROW, Knob.POI, Knob.X_AXIS, Knob.Y_AXIS,
                Knob.TICKS, Knob.TICK_VALUES, Knob.AXIS_NAMES
            ),
            defaults = StampOptions(
                rangeFrom = 0f, rangeTo = 45f, step = 5f, yFrom = 0f, yTo = 12f, yStep = 2f,
                expression = "", xName = "x", yName = "y", xUnit = "m", yUnit = "m",
                markMin = false, markerLabels = PoiLabel.NAME_AND_COORDINATES
            )
        ),

        // ---- maths ----
        AXES(
            "Axes", Group.MATHS, 1f,
            setOf(Knob.X_AXIS, Knob.Y_AXIS, Knob.TICKS, Knob.TICK_VALUES, Knob.AXIS_NAMES)
        ),
        COORD_GRID(
            "Axes on a grid", Group.MATHS, 1f,
            setOf(Knob.X_AXIS, Knob.Y_AXIS, Knob.TICKS, Knob.TICK_VALUES, Knob.AXIS_NAMES)
        ),
        NUMBER_LINE(
            "Number line", Group.MATHS, 4.5f,
            setOf(Knob.X_AXIS, Knob.TICKS, Knob.TICK_VALUES)
        ),
        UNIT_CIRCLE(
            "Unit circle", Group.MATHS, 1f,
            setOf(Knob.ANGLES, Knob.LABELS),
            divisionsLabel = "Spokes", divisionsRange = 0..24,
            defaults = StampOptions(divisions = 12, angleStep = 6)
        ),
        PIE(
            "Fraction circle", Group.MATHS, 1f,
            setOf(Knob.DIVISIONS, Knob.FILLED, Knob.LABELS),
            divisionsLabel = "Slices", divisionsRange = 2..16,
            defaults = StampOptions(divisions = 8, filled = 3)
        ),
        FRACTION_BAR(
            "Fraction bar", Group.MATHS, 5f,
            setOf(Knob.DIVISIONS, Knob.FILLED, Knob.LABELS),
            divisionsLabel = "Parts", divisionsRange = 2..20,
            defaults = StampOptions(divisions = 8, filled = 3)
        ),
        POLYGON(
            "Polygon", Group.MATHS, 1f,
            setOf(Knob.DIVISIONS, Knob.LABELS, Knob.VARIANT),
            divisionsLabel = "Sides", divisionsRange = 3..14,
            variants = listOf("Plain", "With diagonals", "With radii"),
            defaults = StampOptions(divisions = 6, labels = false)
        ),
        TRIANGLE(
            "Triangle", Group.MATHS, 1f,
            setOf(Knob.LABELS, Knob.VARIANT),
            variants = listOf("Isosceles", "Right-angled", "With height"),
            defaults = StampOptions(labels = false)
        ),
        ANGLE(
            "Marked angle", Group.MATHS, 1f,
            setOf(Knob.LABELS, Knob.VARIANT),
            variants = listOf("Acute", "Right", "Obtuse", "Reflex"),
            defaults = StampOptions(labels = true)
        ),
        PROTRACTOR(
            "Protractor", Group.MATHS, 2f,
            setOf(Knob.DIVISIONS, Knob.LABELS),
            divisionsLabel = "Marks", divisionsRange = 4..36,
            defaults = StampOptions(divisions = 18)
        ),
        LONG_DIVISION(
            "Division frame", Group.MATHS, 2.2f, emptySet(),
            defaults = StampOptions(labels = false)
        ),
        BRACE(
            "Brace", Group.MATHS, 0.45f,
            setOf(Knob.VARIANT),
            variants = listOf("Curly", "Square", "Curly, along the top"),
            defaults = StampOptions(labels = false)
        ),

        // ---- graphs and grids ----
        GRID(
            "Grid", Group.GRAPHS, 1f,
            setOf(Knob.DIVISIONS, Knob.VARIANT),
            divisionsLabel = "Squares", divisionsRange = 2..32,
            variants = listOf("Lines", "Dots", "Isometric"),
            defaults = StampOptions(divisions = 8, labels = false)
        ),
        POLAR_GRID(
            "Polar grid", Group.GRAPHS, 1f,
            setOf(Knob.DIVISIONS, Knob.LABELS),
            divisionsLabel = "Rings", divisionsRange = 1..8,
            defaults = StampOptions(divisions = 4)
        ),
        BAR_AXES(
            "Chart frame", Group.GRAPHS, 1.2f,
            setOf(Knob.Y_AXIS, Knob.TICKS, Knob.TICK_VALUES, Knob.AXIS_NAMES),
            defaults = StampOptions(yFrom = 0f, yTo = 10f, yStep = 2f, xName = "", yName = "")
        ),
        TIMELINE(
            "Timeline", Group.GRAPHS, 5f,
            setOf(Knob.X_AXIS, Knob.TICKS, Knob.TICK_VALUES),
            defaults = StampOptions(rangeFrom = 1900f, rangeTo = 2000f, step = 20f)
        ),
        CLOCK(
            "Clock face", Group.GRAPHS, 1f,
            setOf(Knob.LABELS, Knob.VARIANT),
            variants = listOf("Face only", "With hands"),
            defaults = StampOptions()
        ),
        BOX_PLOT(
            "Box plot", Group.GRAPHS, 3f,
            setOf(Knob.LABELS),
            defaults = StampOptions(labels = false)
        ),

        // ---- marking ----
        CHECK(
            "Tick", Group.MARKING, 1f, emptySet(),
            defaults = StampOptions(labels = false, color = 0xFF2E7D32.toInt(), weight = 2f)
        ),
        CROSS(
            "Cross", Group.MARKING, 1f, emptySet(),
            defaults = StampOptions(labels = false, color = 0xFFC62828.toInt(), weight = 2f)
        ),
        STAR(
            "Star", Group.MARKING, 1f,
            setOf(Knob.DIVISIONS),
            divisionsLabel = "Points", divisionsRange = 3..12,
            defaults = StampOptions(divisions = 5, labels = false)
        ),
        GRADE_BOX(
            "Mark box", Group.MARKING, 1.9f,
            setOf(Knob.LABELS, Knob.DIVISIONS),
            divisionsLabel = "Out of", divisionsRange = 1..100,
            defaults = StampOptions(divisions = 10)
        ),
        CHECKLIST(
            "Checklist", Group.MARKING, 1.4f,
            setOf(Knob.DIVISIONS),
            divisionsLabel = "Rows", divisionsRange = 1..12,
            defaults = StampOptions(divisions = 4, labels = false)
        ),
        CALLOUT(
            "Comment box", Group.MARKING, 1.8f,
            setOf(Knob.VARIANT),
            variants = listOf("Box with a tail", "Speech bubble"),
            defaults = StampOptions(labels = false)
        ),

        // ---- writing and music ----
        LINED(
            "Writing lines", Group.WRITING, 1.4f,
            setOf(Knob.DIVISIONS, Knob.VARIANT),
            divisionsLabel = "Lines", divisionsRange = 1..20,
            variants = listOf("Plain", "With a midline", "Four-line"),
            defaults = StampOptions(divisions = 6, labels = false)
        ),
        STAFF(
            "Music staff", Group.WRITING, 3.2f,
            setOf(Knob.DIVISIONS, Knob.VARIANT),
            divisionsLabel = "Bars", divisionsRange = 1..8,
            variants = listOf("Music, five lines", "Guitar tab, six lines"),
            defaults = StampOptions(divisions = 2, labels = false)
        ),
        SIGNATURE(
            "Signature line", Group.WRITING, 6f,
            setOf(Knob.LABELS),
            defaults = StampOptions()
        ),

        // ---- diagrams ----
        VENN(
            "Venn diagram", Group.DIAGRAMS, 1.6f,
            setOf(Knob.LABELS, Knob.VARIANT),
            variants = listOf("Two sets", "Three sets"),
            defaults = StampOptions()
        ),
        TREE(
            "Tree diagram", Group.DIAGRAMS, 1.3f,
            setOf(Knob.DIVISIONS, Knob.LABELS, Knob.VARIANT),
            divisionsLabel = "Branches", divisionsRange = 2..5,
            variants = listOf("One level", "Two levels"),
            defaults = StampOptions(divisions = 2, labels = false)
        ),
        FLOW(
            "Flow boxes", Group.DIAGRAMS, 3.4f,
            setOf(Knob.DIVISIONS),
            divisionsLabel = "Boxes", divisionsRange = 2..6,
            defaults = StampOptions(divisions = 3, labels = false)
        ),
        T_CHART(
            "T-chart", Group.DIAGRAMS, 1.3f,
            setOf(Knob.DIVISIONS, Knob.LABELS),
            divisionsLabel = "Columns", divisionsRange = 2..6,
            defaults = StampOptions(divisions = 2, labels = false)
        ),
        CUBE("Cube", Group.DIAGRAMS, 1.15f, emptySet(), defaults = StampOptions(labels = false));

        /**
         * Width-to-height ratio this stamp looks right at, for these options.
         *
         * A number line squeezed into a square has ten labels fighting for the width of one; a
         * fraction bar in twenty parts needs more width than one in three. The caller sizes the
         * drop area from this.
         */
        fun aspect(o: StampOptions = defaults): Float = when (this) {
            FRACTION_BAR -> (o.divisions * 0.62f).coerceIn(2.5f, 8f)
            FLOW -> (o.divisions * 1.15f).coerceIn(2f, 7f)
            TREE -> if (o.variant == 1) 1.05f else 1.3f
            LINED -> (2.2f - o.divisions * 0.06f).coerceIn(0.9f, 2f)
            CHECKLIST -> (2.6f - o.divisions * 0.12f).coerceIn(0.9f, 2.4f)
            STAFF -> if (o.variant == 1) 2.8f else 3.2f
            // A graph is as wide as its ranges are, relative to each other, when both run in
            // the same units per tick - so -5..5 against 0..10 is square and 0..20 by 0..5 is not.
            AXES, COORD_GRID -> {
                val cols = (o.rangeTo - o.rangeFrom) / o.step.coerceAtLeast(1e-6f)
                val rows = (o.yTo - o.yFrom) / o.yStep.coerceAtLeast(1e-6f)
                if (cols > 0f && rows > 0f && cols.isFinite() && rows.isFinite()) {
                    (cols / rows).coerceIn(0.4f, 2.5f)
                } else {
                    baseAspect
                }
            }
            else -> baseAspect
        }

        val isShape: Boolean get() = group == Group.SHAPES
    }

    /** Kept for callers that only need the natural proportions of a stamp's defaults. */
    fun aspectFor(kind: Kind, options: StampOptions = kind.defaults): Float = kind.aspect(options)

    /**
     * Clamp [o] to what [kind] can actually do.
     *
     * The options are shared, so a value left over from the last stamp - eight slices carried
     * into a triangle, five shaded parts in a three-part bar - is normal rather than exceptional,
     * and every builder below is entitled to assume it has already been dealt with.
     */
    fun sanitise(kind: Kind, o: StampOptions): StampOptions {
        val divisions = o.divisions.coerceIn(kind.divisionsRange.first, kind.divisionsRange.last)
        val variant = if (kind.variants.isEmpty()) 0 else o.variant.coerceIn(0, kind.variants.lastIndex)
        var from = o.rangeFrom
        var to = o.rangeTo
        if (!from.isFinite() || !to.isFinite() || to <= from) {
            from = kind.defaults.rangeFrom
            to = kind.defaults.rangeTo
        }
        var yFrom = o.yFrom
        var yTo = o.yTo
        if (!yFrom.isFinite() || !yTo.isFinite() || yTo <= yFrom) {
            yFrom = kind.defaults.yFrom
            yTo = kind.defaults.yTo
        }
        return o.copy(
            divisions = divisions,
            variant = variant,
            filled = o.filled.coerceIn(0, divisions),
            rangeFrom = from,
            rangeTo = to,
            step = saneStep(o.step, to - from, kind.defaults.step),
            yFrom = yFrom,
            yTo = yTo,
            yStep = saneStep(o.yStep, yTo - yFrom, kind.defaults.yStep),
            weight = if (o.weight.isFinite()) o.weight.coerceIn(0.3f, 12f) else kind.defaults.weight,
            size = if (o.size.isFinite() && o.size > 0f) o.size.coerceIn(if (kind.isShape) 0.01f else 8f, 4000f) else 0f,
            vertices = o.vertices.takeIf { kind == Kind.TRIANGLE && it.size == 6 &&
                it.all { v -> v.isFinite() && v in 0f..1f } } ?: emptyList(),
            cubeDepth = if (o.cubeDepth.isFinite()) o.cubeDepth.coerceIn(.05f, .75f) else .28f,
            angleDegrees = o.angleDegrees?.takeIf { it.isFinite() }?.coerceIn(1f, 359f),
            baseDegrees = if (o.baseDegrees.isFinite()) o.baseDegrees % 360f else 0f,
            shapeHeight = if (kind != Kind.LINE && o.shapeHeight.isFinite())
                o.shapeHeight.coerceIn(0f, 4000f) else 0f,
            // A name is a label, not a paragraph.
            xName = o.xName.take(24),
            yName = o.yName.take(24),
            endScale = scale(o.endScale, 0.2f, 6f),
            detailWeight = scale(o.detailWeight, 0.1f, 6f),
            tickLength = scale(o.tickLength, 0f, 5f),
            gridWeight = scale(o.gridWeight, 0.1f, 6f),
            textScale = scale(o.textScale, 0.3f, 4f),
            valueScale = scale(o.valueScale, 0.3f, 4f),
            valueSuffix = o.valueSuffix.take(8),
            opacity = scale(o.opacity, 0.05f, 1f),
            expression = o.expression.take(120),
            amplitude = if (o.amplitude.isFinite()) o.amplitude.coerceIn(-1000f, 1000f) else 1f,
            phase = if (o.phase.isFinite()) o.phase else 0f,
            offset = if (o.offset.isFinite()) o.offset else 0f,
            speed = if (o.speed.isFinite()) o.speed.coerceIn(0f, 1e5f) else 20f,
            launchAngle = if (o.launchAngle.isFinite()) o.launchAngle.coerceIn(-89f, 89f) else 45f,
            // Earth by default, but the Moon and a physics question that invents one are fair.
            gravity = if (o.gravity.isFinite() && o.gravity > 0f) o.gravity.coerceIn(0.01f, 1000f) else 9.81f,
            startHeight = if (o.startHeight.isFinite()) o.startHeight.coerceIn(0f, 1e5f) else 0f,
            timeMarks = o.timeMarks.coerceIn(0, 60),
            curveWeight = scale(o.curveWeight, 0.2f, 6f),
            smoothness = o.smoothness.coerceIn(20, 2000),
            markerScale = scale(o.markerScale, 0.2f, 5f),
            decimals = o.decimals.coerceIn(0, 6),
            omega = if (o.omega.isFinite() && o.omega != 0f) o.omega.coerceIn(-1e7f, 1e7f) else 6.2832f,
            damping = if (o.damping.isFinite()) o.damping.coerceIn(-100f, 100f) else 0f,
            xUnit = o.xUnit.take(8),
            yUnit = o.yUnit.take(8),
            velocityArrows = o.velocityArrows.coerceIn(0, 40),
            vectorScale = scale(o.vectorScale, 0.2f, 5f),
            stopAfter = if (o.stopAfter.isFinite()) o.stopAfter.coerceIn(0f, 1e4f) else 0f,
            accelX = if (o.accelX.isFinite()) o.accelX.coerceIn(-1e4f, 1e4f) else 0f,
            startX = if (o.startX.isFinite()) o.startX.coerceIn(-1e5f, 1e5f) else 0f,
            velocityX = if (o.velocityX.isFinite()) o.velocityX.coerceIn(-1e5f, 1e5f) else 0f,
            velocityY = if (o.velocityY.isFinite()) o.velocityY.coerceIn(-1e5f, 1e5f) else 0f,
            sampleEvery =
                if (o.sampleEvery.isFinite() && o.sampleEvery > 0f) o.sampleEvery.coerceIn(1e-9f, 1e6f) else 0f,
            quantBits = o.quantBits.coerceIn(QUANT_BITS.first, QUANT_BITS.last),
            angleStep = o.angleStep.coerceIn(1, 36),
            markAngle = if (o.markAngle.isFinite() && o.markAngle >= 0f) o.markAngle % 360f else -1f
        )
    }

    private fun scale(v: Float, lo: Float, hi: Float): Float = if (v.isFinite()) v.coerceIn(lo, hi) else 1f.coerceIn(lo, hi)

    /**
     * Which separate parts [kind] actually draws with [options], so a settings panel shows the
     * controls for those and nothing else. Worked out by building it, which cannot drift from
     * what building it draws.
     */
    fun features(kind: Kind, options: StampOptions = kind.defaults): Set<Feature> {
        // Worked out by drawing the stamp, so it cannot drift from what drawing it produces - and
        // remembered, because a settings panel asks this on every keystroke and every slider step,
        // and drawing a thirty-two square grid to find out that it has gridlines is wasteful.
        val key = kind to options
        featureCache[key]?.let { return it }
        val found = HashSet<Feature>()
        var n = 0
        buildTraced(kind, Box(0f, 0f, 240f, 240f / kind.aspect(sanitise(kind, options))), 0, options, null, found) { "f${n++}" }
        if (featureCache.size > 64) featureCache.clear()
        featureCache[key] = found
        return found
    }

    /**
     * A step that divides [span] into a drawable number of ticks.
     *
     * Zero, negative and non-numbers fall back; a step so fine it would draw thousands of ticks is
     * widened to the most one axis will carry, rather than refused - "0 to 1000 in ones" is a
     * reasonable thing to type, and a solid black bar is a poor answer to it.
     */
    private fun saneStep(step: Float, span: Float, fallback: Float): Float {
        var s = if (step.isFinite() && step > 0f) step else fallback
        if (!(s > 0f)) s = 1f
        if (span / s > MAX_TICKS) s = span / MAX_TICKS
        return s
    }

    /**
     * How wide a label's box is drawn, generously.
     *
     * The box only positions the text - it is centred in it - but a box narrower than the text
     * wraps it, which turned "-4" into a "-" over a "4" and split years in two. Too wide costs
     * nothing, so this errs well on that side of any real font.
     */
    internal fun labelWidth(text: String, size: Float): Float =
        max(size * 1.6f, size * 1.05f * text.length + 14f)

    /**
     * The values ticks fall on between [from] and [to], at multiples of [step].
     *
     * Multiples rather than counted from [from], so an axis from -3.5 still has a tick at 0 and
     * the origin of a graph always lands on one.
     */
    fun tickValues(from: Float, to: Float, step: Float): List<Float> {
        if (!(step > 0f) || !(to > from)) return emptyList()
        val eps = step * 1e-4f
        val first = kotlin.math.ceil(((from - eps) / step).toDouble()).toLong()
        val out = ArrayList<Float>()
        var k = first
        while (out.size <= MAX_TICKS) {
            val v = (k * step.toDouble()).toFloat()
            if (v > to + eps) break
            out.add(if (kotlin.math.abs(v) < eps) 0f else v)
            k++
        }
        return out
    }

    /**
     * Build a stamp inside [bounds], on [page], in its own colour and weight.
     *
     * [nextId] mints ids so the result can be dropped straight into the document. [group] tags
     * every stroke as one stamp so it can be changed later; previews leave it null.
     */
    fun build(
        kind: Kind,
        bounds: Box,
        page: Int,
        options: StampOptions = kind.defaults,
        group: String? = null,
        nextId: () -> String
    ): List<Stroke> = buildTraced(kind, bounds, page, options, group, null, nextId)

    private fun buildTraced(
        kind: Kind,
        bounds: Box,
        page: Int,
        options: StampOptions,
        group: String?,
        trace: MutableSet<Feature>?,
        nextId: () -> String
    ): List<Stroke> {
        val o = sanitise(kind, options)
        val color = o.color
        val width = o.weight
        val now = System.currentTimeMillis()
        val out = ArrayList<Stroke>()

        // The weights secondary and fine lines are drawn at, before their own settings. Call
        // sites pass these, and the helpers below recognise them to give each line its part's
        // colour and weight - the two can never be equal, so a line is never taken for the other.
        val thin = width * 0.6f
        val hair = width * 0.45f
        val detailColor = if (o.detailColor != 0) o.detailColor else color
        val gridColor = if (o.gridColor != 0) o.gridColor else color
        val fillColor = if (o.fillColor != 0) o.fillColor else color
        val textColor = if (o.textColor != 0) o.textColor else color

        /** Colour, weight and dash for a line passed [w], by which part it is. */
        fun part(w: Float, dash: DashStyle = DashStyle.SOLID): Triple<Int, Float, DashStyle> = when (w) {
            hair -> { trace?.add(Feature.FINE); Triple(gridColor, hair * o.gridWeight, if (dash == DashStyle.SOLID) o.gridDash else dash) }
            thin -> { trace?.add(Feature.DETAIL); Triple(detailColor, thin * o.detailWeight, dash) }
            else -> Triple(color, w, dash)
        }

        fun line(x0: Float, y0: Float, x1: Float, y1: Float, w: Float = width, tint: Int? = null) {
            val (c, wt, d) = part(w)
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.LINE, color = tint ?: c, baseWidth = wt,
                    points = listOf(InkPoint(x0, y0, wt), InkPoint(x1, y1, wt)),
                    dash = d, pageIndex = page, updatedUtc = now
                )
            )
        }

        fun dashed(x0: Float, y0: Float, x1: Float, y1: Float, w: Float = width * 0.7f) {
            val (c, wt, _) = part(w)
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.LINE, color = c, baseWidth = wt,
                    points = listOf(InkPoint(x0, y0, wt), InkPoint(x1, y1, wt)),
                    dash = DashStyle.DASHED, pageIndex = page, updatedUtc = now
                )
            )
        }

        fun arrow(x0: Float, y0: Float, x1: Float, y1: Float, w: Float = width) {
            trace?.add(Feature.ARROWS)
            val (c, wt, d) = part(w)
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.LINE, color = c, baseWidth = wt,
                    points = listOf(InkPoint(x0, y0, wt), InkPoint(x1, y1, wt)),
                    dash = d, finishEnd = o.arrowEnds, endScale = o.endScale,
                    pageIndex = page, updatedUtc = now
                )
            )
        }

        fun box(
            l: Float, t: Float, r: Float, b: Float,
            w: Float = width, fill: FillStyle = FillStyle.NONE
        ) {
            if (fill != FillStyle.NONE) trace?.add(Feature.FILL)
            val (c, wt, d) = part(w)
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.RECT,
                    color = if (fill != FillStyle.NONE) fillColor else c, baseWidth = wt,
                    points = listOf(InkPoint(l, t, wt), InkPoint(r, b, wt)),
                    dash = d, fill = fill, fillColor = fillColor, pageIndex = page, updatedUtc = now
                )
            )
        }

        fun oval(
            l: Float, t: Float, r: Float, b: Float,
            w: Float = width, fill: FillStyle = FillStyle.NONE
        ) {
            if (fill != FillStyle.NONE) trace?.add(Feature.FILL)
            val (c, wt, d) = part(w)
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.ELLIPSE, color = c, baseWidth = wt,
                    points = listOf(InkPoint(l, t, wt), InkPoint(r, b, wt)),
                    dash = d, fill = fill, fillColor = fillColor, pageIndex = page, updatedUtc = now
                )
            )
        }

        /** A polyline, as consecutive segments. Curves are sampled into these. */
        fun poly(pts: List<FloatArray>, w: Float = width, closed: Boolean = false) {
            for (i in 1 until pts.size) line(pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1], w)
            if (closed && pts.size > 2) {
                line(pts.last()[0], pts.last()[1], pts[0][0], pts[0][1], w)
            }
        }

        /**
         * A label centred horizontally on [cx], with its top at [top].
         *
         * Centring is done by the renderer through a box and an alignment rather than by guessing
         * at the text width here - guessing is what used to leave the digits of a number line
         * visibly off their ticks.
         */
        /**
         * What has already been written or drawn, so the next label can keep off it.
         *
         * A stamp used to place every label at the position its geometry suggested and hope: the
         * one that says where a ball lands was written straight over the arrowhead and the name of
         * the axis, because nothing knew the other two were there.
         */
        val taken = ArrayList<Box>()

        fun claim(box: Box) { taken.add(box) }

        // The box a label is *drawn* in is deliberately generous so nothing wraps; what it
        // actually covers is narrower, and using the generous one to decide what overlaps what
        // makes a graph look far more crowded than it is.
        fun inkedWidth(text: String, size: Float): Float = size * 0.62f * text.length + size * 0.3f

        fun textBox(text: String, left: Float, top: Float, size: Float): Box =
            Box(left, top, left + inkedWidth(text, size), top + size * 1.3f)

        fun collides(box: Box): Boolean = taken.any { it.intersects(box) }

        /** How much of [b] lands on [a], as an area, for choosing the least bad spot. */
        fun overlapArea(a: Box, b: Box): Float {
            val across = min(a.right, b.right) - max(a.left, b.left)
            val down = min(a.bottom, b.bottom) - max(a.top, b.top)
            return if (across <= 0f || down <= 0f) 0f else across * down
        }

        /** How much of [b] hangs outside the stamp's own box, which is where nobody looks. */
        fun outsideArea(b: Box): Float {
            val inside = overlapArea(bounds, b)
            return (b.width * b.height - inside).coerceAtLeast(0f)
        }

        fun label(text: String, cx: Float, top: Float, size: Float) {
            trace?.add(Feature.TEXT)
            val boxW = labelWidth(text, size)
            val inked = inkedWidth(text, size)
            claim(Box(cx - inked / 2f, top, cx + inked / 2f, top + size * 1.3f))
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.TEXT, color = textColor, baseWidth = 1f,
                    points = listOf(InkPoint(cx - boxW / 2f, top, 1f)),
                    text = text, textSize = size, boxWidth = boxW, font = o.textFont, bold = o.textBold,
                    align = TextAlign.CENTER, pageIndex = page, updatedUtc = now
                )
            )
        }

        /** A label whose right edge is at [right], for numbers up the side of an axis. */
        fun labelRight(text: String, right: Float, top: Float, size: Float) {
            trace?.add(Feature.TEXT)
            val boxW = labelWidth(text, size)
            claim(Box(right - inkedWidth(text, size), top, right, top + size * 1.3f))
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.TEXT, color = textColor, baseWidth = 1f,
                    points = listOf(InkPoint(right - boxW, top, 1f)),
                    text = text, textSize = size, boxWidth = boxW, padding = 1f,
                    font = o.textFont, bold = o.textBold,
                    align = TextAlign.RIGHT, pageIndex = page, updatedUtc = now
                )
            )
        }

        /** A label whose top-left corner is where you put it. */
        fun labelAt(text: String, x: Float, y: Float, size: Float) {
            trace?.add(Feature.TEXT)
            claim(textBox(text, x, y, size))
            out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.TEXT, color = textColor, baseWidth = 1f,
                    points = listOf(InkPoint(x, y, 1f)),
                    text = text, textSize = size, font = o.textFont, bold = o.textBold,
                    pageIndex = page, updatedUtc = now
                )
            )
        }

        val left = bounds.left
        val top = bounds.top
        val right = bounds.right
        val bottom = bounds.bottom
        val w = bounds.width
        val h = bounds.height
        val cx = bounds.centerX
        val cy = bounds.centerY
        /** A type size that stays readable without swamping the drawing it annotates. */
        val textSize = (min(w, h) * 0.09f).coerceIn(5f, 26f) * o.textScale

        /** Points of a regular n-gon inscribed in the box, first vertex at the top. */
        fun ngon(n: Int, rx: Float, ry: Float, phase: Double = -PI / 2): List<FloatArray> =
            (0 until n).map { i ->
                val a = phase + 2.0 * PI * i / n
                floatArrayOf(cx + (cos(a) * rx).toFloat(), cy + (sin(a) * ry).toFloat())
            }

        /** Sampled arc, centre (ax, ay), for building the curves the model has no primitive for. */
        fun arcPoints(
            ax: Float, ay: Float, rx: Float, ry: Float,
            fromDeg: Float, toDeg: Float, steps: Int = 18
        ): List<FloatArray> = (0..steps).map { i ->
            val a = Math.toRadians((fromDeg + (toDeg - fromDeg) * i / steps).toDouble())
            floatArrayOf(ax + (cos(a) * rx).toFloat(), ay + (sin(a) * ry).toFloat())
        }

        /** Shade a sector by fanning close radial lines across it. */
        fun shadeSector(ax: Float, ay: Float, r: Float, fromDeg: Float, toDeg: Float) {
            val span = toDeg - fromDeg
            // Spaced enough to read as hatching rather than as a solid block: the lines meet at
            // the centre whatever the spacing, and too many of them turn the middle into ink.
            val lines = max(4, (span / 4f).roundToInt())
            for (i in 1 until lines) {
                val a = Math.toRadians((fromDeg + span * i / lines).toDouble())
                trace?.add(Feature.FILL)
                line(
                    ax, ay,
                    ax + (cos(a) * r).toFloat(), ay + (sin(a) * r).toFloat(),
                    hair, tint = fillColor
                )
            }
        }

        /** Trim trailing zeros so an axis reads "2" and "2.5" rather than "2.0" and "2.50". */
        fun num(v: Float): String {
            val places = o.decimals
            val factor = Math.pow(10.0, places.toDouble()).toFloat()
            val rounded = (v * factor).roundToInt() / factor
            return if (kotlin.math.abs(rounded - rounded.roundToInt()) < 0.5f / factor) {
                rounded.roundToInt().toString()
            } else {
                ("%.${places}f".format(rounded)).trimEnd('0').trimEnd('.')
            }
        }

        /** A number at a tick, as it is written: trimmed, with whatever follows it. */
        fun value(v: Float): String {
            trace?.add(Feature.VALUES)
            return num(v) + o.valueSuffix
        }

        /**
         * A label near a point, placed where it does not land on anything already drawn.
         *
         * Tried above the point first, because that is where a reader looks for it, then below,
         * then out to either side, then further out. Whatever is drawn first - the axes, their
         * numbers, their names, the labels of earlier points - is what it keeps off; if every
         * position collides it goes above anyway rather than being dropped, because a label in an
         * awkward place is still worth more than a point nobody can identify.
         */
        fun labelNear(text: String, x: Float, y: Float, size: Float, clearance: Float) {
            if (text.isBlank()) return
            val boxW = inkedWidth(text, size)
            val boxH = size * 1.3f
            val gap = clearance + size * 0.35f
            val candidates = listOf(
                (x - boxW / 2f) to (y - gap - boxH),
                (x - boxW / 2f) to (y + gap),
                (x + gap) to (y - boxH / 2f),
                (x - gap - boxW) to (y - boxH / 2f),
                (x + gap * 0.6f) to (y - gap - boxH),
                (x - gap * 0.6f - boxW) to (y - gap - boxH),
                (x + gap * 0.6f) to (y + gap),
                (x - gap * 0.6f - boxW) to (y + gap),
                (x - boxW / 2f) to (y - gap * 2.2f - boxH),
                (x - boxW / 2f) to (y + gap * 2.2f)
            )
            // Scored rather than "the first that fits": a long label on a small graph fits
            // nowhere at all, and taking the first clear position then threw it across the page,
            // away from the point it names. The least covered position that stays nearest the
            // point wins, and an earlier candidate wins a tie - so the reading order above, below,
            // beside is kept whenever it can be.
            var best = candidates.first()
            var bestScore = Float.MAX_VALUE
            candidates.forEachIndexed { index, (left, top) ->
                val box = Box(left, top, left + boxW, top + boxH)
                val covered = taken.sumOf { overlapArea(it, box).toDouble() }.toFloat()
                val outside = outsideArea(box)
                val score = covered * 2f + outside + index * boxH * 0.05f
                if (score < bestScore) { bestScore = score; best = left to top }
            }
            labelAt(text, best.first, best.second, size)
        }

        /**
         * A number as it is written on an axis: in the size the unit is shown at, and with
         * whatever was asked to follow it.
         */
        fun axisValue(v: Float, scale: SiPrefix): String {
            trace?.add(Feature.VALUES)
            val shown = if (scale.factor != 1.0) (v / scale.factor).toFloat() else v
            return num(shown) + o.valueSuffix
        }

        /** The same number for a marked point, with its unit spelled out after it. */
        fun unitValue(v: Float, scale: SiPrefix, unit: String): String {
            val shown = if (scale.factor != 1.0) (v / scale.factor).toFloat() else v
            val tail = if (unit.isBlank()) o.valueSuffix else " " + scale.symbol + unit
            return num(shown) + tail
        }

        /**
         * How many ticks to step over between numbers, so numbers never overlap.
         *
         * Thinned rather than dropped: an axis in ones from -20 to 20 on a small graph reads fine
         * labelled every fifth tick, and reads as nothing at all with every number jammed in.
         */
        fun labelStride(spacing: Float, chars: Int, size: Float): Int {
            val need = size * 0.62f * chars + size * 0.5f
            if (spacing <= 0f) return Int.MAX_VALUE
            val raw = kotlin.math.ceil((need / spacing).toDouble()).toInt().coerceAtLeast(1)
            // Round up to a stride that reads as counting: 1, 2, 5, 10, 20, 50...
            var nice = 1
            val ladder = intArrayOf(1, 2, 5)
            var scale = 1
            while (true) {
                for (m in ladder) {
                    nice = m * scale
                    if (nice >= raw) return nice
                }
                scale *= 10
                if (scale > 100_000) return nice
            }
        }

        /** Whether value [v] is one of the ticks that gets a number, counted from zero. */
        fun multipleOfStride(v: Float, step: Float, stride: Int): Boolean {
            if (stride <= 1) return true
            val k = kotlin.math.round(v / step).toLong()
            return k % stride == 0L
        }

        /**
         * The axes themselves: one piece, drawn for a bare graph and for a plotted curve alike.
         *
         * Returns where a value lands on the page, so whatever is drawn on top of the axes -
         * a curve, a marked point, a velocity arrow - is placed by the same arithmetic that
         * placed the ticks, and cannot drift from them.
         */
        fun drawFrame(
            xs: Float, xe: Float, stepX: Float,
            ys: Float, ye: Float, stepY: Float,
            grid: Boolean,
            axes: Boolean = true
        ): Pair<(Float) -> Float, (Float) -> Float> {
            fun mapX(v: Float) = left + (v - xs) / (xe - xs) * w
            fun mapY(v: Float) = bottom - (v - ys) / (ye - ys) * h
            if (!axes) return ::mapX to ::mapY
            // How big the numbers are written, and what unit they are then in.
            val xScale = unitScale(o.xPrefix, max(kotlin.math.abs(xs), kotlin.math.abs(xe)))
            val yScale = unitScale(o.yPrefix, max(kotlin.math.abs(ys), kotlin.math.abs(ye)))

            // Positions come from values: where 0 falls between from and to is where an axis
            // crosses, so a first-quadrant graph, a four-quadrant one and "x from -2 to 10"
            // are one drawing with different numbers rather than three variants.
            val ox = mapX(0f.coerceIn(xs, xe))
            val oy = mapY(0f.coerceIn(ys, ye))
            val xTicks = tickValues(xs, xe, stepX)
            val yTicks = tickValues(ys, ye, stepY)
            val spacingX = w * stepX / (xe - xs)
            val spacingY = h * stepY / (ye - ys)

            if (grid) {
                // Gridlines first, so the axes sit on top of them rather than under.
                xTicks.forEach { v -> line(mapX(v), top, mapX(v), bottom, hair) }
                yTicks.forEach { v -> line(left, mapY(v), right, mapY(v), hair) }
            }

            arrow(if (xs < 0f) left else ox, oy, right, oy)
            arrow(ox, if (ys < 0f) bottom else oy, ox, top)

            val tick = (min(w, h) * 0.025f).coerceAtMost(min(spacingX, spacingY) * 0.4f) * o.tickLength
            if (o.ticks) {
                xTicks.forEach { v ->
                    if (v != 0f) line(mapX(v), oy - tick, mapX(v), oy + tick, thin)
                }
                yTicks.forEach { v ->
                    if (v != 0f) line(ox - tick, mapY(v), ox + tick, mapY(v), thin)
                }
            }
            val valueSize = textSize * 0.72f * o.valueScale
            val below = if (o.ticks) tick else 0f
            if (o.tickValues) {
                val xChars = xTicks.maxOfOrNull { axisValue(it, xScale).length } ?: 1
                val everyX = labelStride(spacingX, xChars, valueSize)
                val everyY = labelStride(spacingY, 2, valueSize)
                xTicks.forEach { v ->
                    if (v != 0f && multipleOfStride(v, stepX, everyX)) {
                        label(axisValue(v, xScale), mapX(v), oy + below + 1f, valueSize)
                    }
                }
                yTicks.forEach { v ->
                    if (v != 0f && multipleOfStride(v, stepY, everyY)) {
                        labelRight(axisValue(v, yScale), ox - below - 2f, mapY(v) - valueSize * 0.68f, valueSize)
                    }
                }
                if (xs < 0f && 0f < xe && ys < 0f && 0f < ye) {
                    labelAt("0", ox - valueSize * 1.2f, oy + below * 0.6f, valueSize)
                }
            }
            // Beyond the arrowheads, where a textbook puts them: inside the frame they sit on
            // the gridlines and on whatever gets plotted.
            val xTitle = axisName(o.xName, o.xUnit, xScale)
            val yTitle = axisName(o.yName, o.yUnit, yScale)
            if (xTitle.isNotBlank()) {
                labelAt(xTitle, right + textSize * 0.3f, oy - textSize * 0.7f, textSize)
            }
            if (yTitle.isNotBlank()) {
                label(yTitle, ox, top - textSize * 2.1f, textSize)
            }
            
            // The axes, their arrowheads and the band their numbers sit in are all things a
            // label placed later has to keep off.
            val band = max(2f, width * 1.5f)
            claim(Box(left, oy - band, right + textSize * 1.2f, oy + band))
            claim(Box(ox - band, top - textSize * 1.2f, ox + band, bottom))
            return ::mapX to ::mapY
        }

        when (kind) {

            // ---- maths -------------------------------------------------------

            Kind.LINE -> out.add(
                Stroke(
                    id = nextId(), kind = StrokeKind.LINE, color = color, baseWidth = width,
                    points = listOf(InkPoint(left, cy, width), InkPoint(right, cy, width)),
                    dash = o.dash, startEnd = o.startEnd, finishEnd = o.finishEnd,
                    endScale = o.endScale, pageIndex = page, updatedUtc = now
                )
            )

            Kind.BOX, Kind.OVAL -> out.add(
                Stroke(
                    id = nextId(),
                    kind = if (kind == Kind.BOX) StrokeKind.RECT else StrokeKind.ELLIPSE,
                    color = color, baseWidth = width,
                    points = listOf(InkPoint(left, top, width), InkPoint(right, bottom, width)),
                    dash = o.dash, fill = o.fill, fillColor = fillColor,
                    pageIndex = page, updatedUtc = now
                )
            )

            Kind.AXES, Kind.COORD_GRID ->
                drawFrame(
                    o.rangeFrom, o.rangeTo, o.step, o.yFrom, o.yTo, o.yStep,
                    grid = kind == Kind.COORD_GRID
                )

            Kind.PLOT, Kind.SINE, Kind.PROJECTILE -> {
                val flight = flightOf(o)
                val equation = if (kind == Kind.PLOT) Expr.parse(o.expression, o.degrees) else null

                /** What the curve is, in the graph's own units. */
                val fn: (Double) -> Double = when (kind) {
                    Kind.PLOT -> { v -> equation?.at(v) ?: Double.NaN }
                    Kind.SINE -> { v -> waveAt(o, v) }
                    else -> { v -> flight.heightAt(v) }
                }

                // Across: what was asked for, or - for a throw that is allowed to decide - from
                // where it leaves to where it lands.
                var xs = o.rangeFrom
                var xe = o.rangeTo
                if (kind == Kind.PROJECTILE && o.fitAxes) {
                    xs = min(o.startX, flight.landing.x.toFloat())
                    xe = max(o.startX, flight.landing.x.toFloat())
                    val pad = max(1e-6f, (xe - xs) * 0.06f)
                    xs -= pad; xe += pad
                }
                if (!(xe > xs)) { xe = xs + 1f }

                // Up: fitted to what the curve actually does, unless the numbers were given.
                var ys = o.yFrom
                var ye = o.yTo
                var stepX = o.step
                var stepY = o.yStep
                if (o.fitAxes) {
                    val rough = Plots.sample(xs.toDouble(), xe.toDouble(), 160) { fn(it) }
                        .points.map { it.y }.filter { it.isFinite() }.sorted()
                    if (rough.isNotEmpty()) {
                        // The middle of the values rather than the extremes, so one asymptote
                        // does not squash the rest of the curve into a flat line.
                        val low = rough[(rough.size * 0.02f).toInt().coerceIn(0, rough.lastIndex)]
                        val high = rough[(rough.size * 0.98f).toInt().coerceIn(0, rough.lastIndex)]
                        val fitted = niceRange(low.toFloat(), high.toFloat(), keepZero = kind == Kind.PROJECTILE)
                        ys = fitted.first; ye = fitted.second; stepY = fitted.third
                        // Nothing goes below the ground in a throw, so the axis should not
                        // either: an empty band under the arc reads as a hole to fall into.
                        if (kind == Kind.PROJECTILE && low >= -1e-9) ys = 0f
                    }
                    // Only the step across is chosen here. The range across is the question -
                    // "from 0 to 40 ms" - and rounding it outwards answers a different one.
                    stepX = niceStep((xe - xs) / 6f)
                }
                if (!(ye > ys)) { ye = ys + 1f }

                val (mapX, mapY) = drawFrame(xs, xe, stepX, ys, ye, stepY, grid = false, axes = o.showAxes)

                /** A run of samples as one stroke, in the curve's own colour and weight. */
                fun drawRun(points: List<Plots.Point>, tint: Int, weight: Float, style: DashStyle) {
                    if (points.size < 2) return
                    trace?.add(Feature.CURVE)
                    out.add(
                        Stroke(
                            id = nextId(), kind = StrokeKind.FREEHAND, color = tint,
                            baseWidth = weight,
                            brush = BrushType.MARKER,
                            points = points.map {
                                InkPoint(mapX(it.x.toFloat()), mapY(it.y.toFloat()), weight)
                            },
                            dash = style, pageIndex = page, updatedUtc = now
                        )
                    )
                }

                val curveInk = if (o.curveColor != 0) o.curveColor else color
                val curveWidth = width * o.curveWeight
                val clip = ys.toDouble()..ye.toDouble()
                val curve = if (kind == Kind.PROJECTILE) {
                    flight.arc(o.smoothness)
                } else {
                    Plots.sample(xs.toDouble(), xe.toDouble(), o.smoothness, clip) { fn(it) }
                }
                // A sampled signal draws the line behind its samples only if asked: sometimes the
                // wave is the point and sometimes only the samples of it are.
                val sampled = kind != Kind.PROJECTILE && o.sampleEvery > 0f
                if (!sampled || o.showContinuous) {
                    curve.runs.forEach { drawRun(it, curveInk, curveWidth, o.curveDash) }
                }

                // The line itself is something a label should keep off, so a few points along it
                // are claimed - enough to know where it runs, few enough to stay cheap.
                curve.runs.forEach { run ->
                    val stride = (run.size / 40).coerceAtLeast(1)
                    var i = 0
                    while (i < run.size) {
                        val px = mapX(run[i].x.toFloat())
                        val py = mapY(run[i].y.toFloat())
                        val r = curveWidth * 1.5f
                        claim(Box(px - r, py - r, px + r, py + r))
                        i += stride
                    }
                }

                // A decaying wave inside the envelope it decays under, which is the picture a
                // signals course draws on the board.
                if (kind == Kind.SINE && o.damping != 0f && o.showEnvelope) {
                    for (sign in listOf(1f, -1f)) {
                        val run = Plots.sample(xs.toDouble(), xe.toDouble(), 120, clip) { t ->
                            o.offset + sign * envelopeAt(o, t)
                        }
                        run.runs.forEach { drawRun(it, gridColor, hair * o.gridWeight, DashStyle.DASHED) }
                    }
                }

                // ---- the points worth pointing at ----
                val poi = ArrayList<Plots.Poi>()
                if (kind == Kind.PROJECTILE) {
                    if (o.markMax) poi.add(Plots.Poi(Plots.PoiKind.APEX, flight.apex.x, flight.apex.y))
                    if (o.markZeros) poi.add(Plots.Poi(Plots.PoiKind.LANDING, flight.landing.x, flight.landing.y))
                    if (o.markIntercept) poi.add(Plots.Poi(Plots.PoiKind.START, flight.startX, flight.startY))
                } else {
                    poi.addAll(
                        Plots.pointsOfInterest(
                            curve, maxima = o.markMax, minima = o.markMin,
                            zeros = o.markZeros, yIntercept = o.markIntercept, f = fn
                        )
                    )
                }

                val markInk = if (o.markerColor != 0) o.markerColor else curveInk
                val markSize = (min(w, h) * 0.015f).coerceAtLeast(2f) * o.markerScale
                fun marker(px: Float, py: Float) {
                    trace?.add(Feature.MARKERS)
                    val r = markSize
                    when (o.markerShape) {
                        MarkerShape.RING -> oval(px - r, py - r, px + r, py + r, thin, FillStyle.NONE)
                        MarkerShape.DOT -> for (k in 0 until 3) {
                            val rr = r * (1f - k * 0.3f)
                            oval(px - rr, py - rr, px + rr, py + rr, thin)
                        }
                        MarkerShape.SQUARE -> box(px - r, py - r, px + r, py + r, thin)
                        MarkerShape.CROSS -> {
                            line(px - r, py - r, px + r, py + r, thin)
                            line(px - r, py + r, px + r, py - r, thin)
                        }
                        MarkerShape.DIAMOND -> poly(
                            listOf(
                                floatArrayOf(px, py - r), floatArrayOf(px + r, py),
                                floatArrayOf(px, py + r), floatArrayOf(px - r, py)
                            ),
                            thin, closed = true
                        )
                        MarkerShape.TICK -> line(px, py - r * 1.4f, px, py + r * 1.4f, thin)
                    }
                }

                val xScale = unitScale(o.xPrefix, max(kotlin.math.abs(xs), kotlin.math.abs(xe)))
                val yScale = unitScale(o.yPrefix, max(kotlin.math.abs(ys), kotlin.math.abs(ye)))
                // ---- the signal in discrete time ----
                if (sampled) {
                    val ts = o.sampleEvery.toDouble()
                    val levels = 1 shl o.quantBits.coerceIn(QUANT_BITS.first, QUANT_BITS.last)
                    // Rounded within the signal's own full scale rather than within whatever the
                    // axes came out at, so the step size is a property of the depth chosen and not
                    // of how the graph happened to be fitted.
                    val fullScale = if (kind == Kind.SINE) quantFullScale(o) else ys to ye
                    val qLo = fullScale.first.toDouble()
                    val qStep = (fullScale.second - fullScale.first).toDouble() / levels
                    val quantising = o.quantize && qStep > 0.0

                    /** A value rounded to the nearest level a finite depth can hold. */
                    fun held(v: Double): Double {
                        if (!quantising || !v.isFinite()) return v
                        val bin = kotlin.math.floor((v - qLo) / qStep).coerceIn(0.0, (levels - 1).toDouble())
                        return qLo + (bin + 0.5) * qStep
                    }

                    if (quantising && o.showLevels) {
                        for (k in 0..levels) {
                            val at = qLo + qStep * k
                            if (at < ys - 1e-6 || at > ye + 1e-6) continue
                            trace?.add(Feature.FINE)
                            val ly = mapY(at.toFloat())
                            out.add(
                                Stroke(
                                    id = nextId(), kind = StrokeKind.LINE, color = gridColor,
                                    baseWidth = hair * o.gridWeight,
                                    points = listOf(
                                        InkPoint(mapX(xs), ly, hair), InkPoint(mapX(xe), ly, hair)
                                    ),
                                    dash = if (o.gridDash == DashStyle.SOLID) DashStyle.DOTTED else o.gridDash,
                                    pageIndex = page, updatedUtc = now
                                )
                            )
                        }
                    }

                    // Stems stand on zero where zero is on the graph, and on the floor of it
                    // where it is not - a stem hanging off the bottom of the axes is not a stem.
                    val baseline = mapY(0f.coerceIn(ys, ye))
                    val stemInk = if (o.detailColor != 0) o.detailColor else curveInk
                    // The slack is on the index rather than on the value: an interval of 0.1
                    // held as a float divides one second into 9.99999985 of them, and a sample
                    // exactly on the end of the range should not be lost to that.
                    val firstIndex = kotlin.math.ceil(xs.toDouble() / ts - 1e-6).toLong()
                    val lastIndex = kotlin.math.floor(xe.toDouble() / ts + 1e-6).toLong()
                    val count = (lastIndex - firstIndex + 1).coerceIn(0L, MAX_SAMPLES.toLong()).toInt()
                    val points = ArrayList<FloatArray>(count)
                    for (i in 0 until count) {
                        val at = (firstIndex + i) * ts
                        val raw = fn(at)
                        if (!raw.isFinite()) continue
                        val value = held(raw)
                        if (value < ys - 1e-6 || value > ye + 1e-6) continue
                        val px = mapX(at.toFloat())
                        val py = mapY(value.toFloat())
                        if (!px.isFinite() || !py.isFinite()) continue
                        if (o.discreteStyle == DiscreteStyle.STEMS) {
                            trace?.add(Feature.DETAIL)
                            line(px, baseline, px, py, thin * o.detailWeight, stemInk)
                        }
                        points.add(floatArrayOf(px, py))
                        marker(px, py)
                    }
                    // Held between samples: the staircase a reconstruction actually produces.
                    if (o.discreteStyle == DiscreteStyle.STEPS && points.size >= 2) {
                        val stair = ArrayList<FloatArray>(points.size * 4)
                        points.forEachIndexed { i, at ->
                            // Every corner twice: a freehand mark is drawn as a curve through the
                            // midpoints of what it is given, and a staircase drawn that way comes
                            // out as a wobble. Doubled, each control point lands on its own
                            // segment and the curve between them is straight.
                            stair.add(at); stair.add(at)
                            if (i < points.lastIndex) {
                                val corner = floatArrayOf(points[i + 1][0], at[1])
                                stair.add(corner); stair.add(corner)
                            }
                        }
                        trace?.add(Feature.CURVE)
                        out.add(
                            Stroke(
                                id = nextId(), kind = StrokeKind.FREEHAND, color = stemInk,
                                baseWidth = curveWidth * 0.9f, brush = BrushType.MARKER,
                                points = stair.map { InkPoint(it[0], it[1], curveWidth) },
                                pageIndex = page, updatedUtc = now
                            )
                        )
                    }
                }

                val poiSize = textSize * 0.68f * o.valueScale
                for (point in poi) {
                    val px = mapX(point.x.toFloat())
                    val py = mapY(point.y.toFloat())
                    if (!px.isFinite() || !py.isFinite()) continue
                    marker(px, py)
                    val written = when (o.markerLabels) {
                        PoiLabel.NONE -> ""
                        PoiLabel.X_ONLY -> unitValue(point.x.toFloat(), xScale, o.xUnit)
                        PoiLabel.Y_ONLY -> unitValue(point.y.toFloat(), yScale, o.yUnit)
                        PoiLabel.NAME -> point.kind.label
                        PoiLabel.COORDINATES ->
                            "(" + unitValue(point.x.toFloat(), xScale, o.xUnit) + ", " +
                                unitValue(point.y.toFloat(), yScale, o.yUnit) + ")"
                        PoiLabel.NAME_AND_COORDINATES ->
                            point.kind.label + " (" + unitValue(point.x.toFloat(), xScale, o.xUnit) +
                                ", " + unitValue(point.y.toFloat(), yScale, o.yUnit) + ")"
                    }
                    labelNear(written, px, py, poiSize, markSize)
                }

                // ---- velocity, and what it is made of ----
                if (kind == Kind.PROJECTILE && o.velocityArrows > 0) {
                    val vectorInk = if (o.vectorColor != 0) o.vectorColor else detailColor
                    // Scaled so the fastest arrow is a sensible fraction of the graph, whatever
                    // units the question is in - an arrow in metres per second on an axis in
                    // metres has no natural length of its own.
                    val times = listOf(0.0) + flight.marks(o.velocityArrows + 1)
                    val fastest = times.maxOf { flight.speedAt(it) }.coerceAtLeast(1e-6)
                    val reach = min(w, h) * 0.18f * o.vectorScale
                    for (t in times) {
                        trace?.add(Feature.VECTORS)
                        val at = flight.at(t)
                        val v = flight.velocityAt(t)
                        val px = mapX(at.x.toFloat())
                        val py = mapY(at.y.toFloat())
                        val fx = (v.x / fastest).toFloat() * reach
                        val fy = (v.y / fastest).toFloat() * reach
                        out.add(
                            Stroke(
                                id = nextId(), kind = StrokeKind.LINE, color = vectorInk,
                                baseWidth = thin * o.detailWeight,
                                points = listOf(
                                    InkPoint(px, py, thin), InkPoint(px + fx, py - fy, thin)
                                ),
                                finishEnd = LineEnd.ARROW, endScale = o.endScale,
                                pageIndex = page, updatedUtc = now
                            )
                        )
                        if (o.componentArrows) {
                            for (piece in listOf(fx to 0f, 0f to fy)) {
                                out.add(
                                    Stroke(
                                        id = nextId(), kind = StrokeKind.LINE, color = vectorInk,
                                        baseWidth = hair * o.gridWeight,
                                        points = listOf(
                                            InkPoint(px, py, hair),
                                            InkPoint(px + piece.first, py - piece.second, hair)
                                        ),
                                        dash = DashStyle.DASHED, finishEnd = LineEnd.ARROW,
                                        endScale = o.endScale * 0.7f,
                                        pageIndex = page, updatedUtc = now
                                    )
                                )
                            }
                        }
                    }
                }
            }

            Kind.NUMBER_LINE, Kind.TIMELINE -> {
                arrow(left, cy, right, cy)
                if (kind == Kind.NUMBER_LINE) arrow(right, cy, left, cy)
                // Inset so the first and last ticks sit inside the arrowheads rather than on them.
                val inset = if (kind == Kind.NUMBER_LINE) w * 0.04f else 0f
                val l = left + inset
                val span = o.rangeTo - o.rangeFrom
                val usable = w - inset * 2f
                fun mapX(v: Float) = l + (v - o.rangeFrom) / span * usable
                val ticks = tickValues(o.rangeFrom, o.rangeTo, o.step)
                val spacing = usable * o.step / span
                val tick = h * 0.16f * o.tickLength
                val size = (min(h * 0.22f, 22f).coerceAtLeast(4f)) * o.textScale * o.valueScale
                if (o.ticks) ticks.forEach { v -> line(mapX(v), cy - tick, mapX(v), cy + tick, thin) }
                if (o.tickValues) {
                    val chars = ticks.maxOfOrNull { num(it).length + o.valueSuffix.length } ?: 1
                    val every = labelStride(spacing, chars, size)
                    val below = if (o.ticks) tick else 0f
                    ticks.forEach { v ->
                        if (multipleOfStride(v, o.step, every)) {
                            label(value(v), mapX(v), cy + below + size * 0.25f, size)
                        }
                    }
                }
            }

            Kind.UNIT_CIRCLE -> {
                val step = o.angleStep.coerceIn(1, 36)
                val small = textSize * 0.72f
                val marked = Angles.anglesFor(step)

                /** Where an angle, in degrees anticlockwise from the right, lands at radius [rad]. */
                fun onCircle(deg: Double, rad: Float): FloatArray {
                    val a = Math.toRadians(deg)
                    return floatArrayOf(cx + (cos(a) * rad).toFloat(), cy - (sin(a) * rad).toFloat())
                }

                /** The exact pair at an angle where there is one, and the worked-out pair where there is not. */
                fun coordinatesAt(deg: Double): String {
                    val exact = Angles.exactPair(deg)
                    if (exact != null) return "(" + exact.first + ", " + exact.second + ")"
                    val a = Math.toRadians(deg)
                    return "(" + num(cos(a).toFloat()) + ", " + num(sin(a).toFloat()) + ")"
                }

                /** How an angle is written, in whichever of its forms was asked for. */
                fun angleText(deg: Double): String {
                    val radians = Angles.asPi(deg, step)
                    val degrees = num(deg.toFloat()) + "\u00b0"
                    return when (o.angleLabels) {
                        AngleLabel.NONE -> ""
                        AngleLabel.RADIANS -> radians
                        AngleLabel.DEGREES -> degrees
                        AngleLabel.BOTH -> "$radians = $degrees"
                        AngleLabel.COORDINATES -> coordinatesAt(deg)
                        AngleLabel.RADIANS_AND_COORDINATES -> radians + "  " + coordinatesAt(deg)
                    }
                }

                val writing = o.labels && o.angleLabels != AngleLabel.NONE
                // A ring of coordinates is four times the writing a ring of radians is, and at one
                // size the circle it went round would have to shrink to nothing to fit it.
                val ringSize = when (o.angleLabels) {
                    AngleLabel.RADIANS, AngleLabel.DEGREES, AngleLabel.NONE -> small
                    else -> small * 0.82f
                }

                // The circle is made small enough that its ring of labels fits inside the box it
                // was placed in. A stamp whose writing hangs outside itself cannot be put beside
                // anything: it would be dragged to fit, and the writing would land on the margin.
                // The worst case is the label at zero, which reaches 1.16r plus its whole width.
                val span = min(w, h) / 2f
                val widest = if (writing) marked.maxOf { inkedWidth(angleText(it), ringSize) } else 0f
                val r = ((span - widest) / 1.16f).coerceIn(span * 0.5f, span)

                oval(cx - r, cy - r, cx + r, cy + r)
                arrow(cx - r * 1.14f, cy, cx + r * 1.14f, cy, thin)
                arrow(cx, cy + r * 1.14f, cx, cy - r * 1.14f, thin)

                // The circle is drawn, so a label should keep off it rather than sit across it.
                for (i in 0 until 48) {
                    val at = onCircle(i * 360.0 / 48, r)
                    claim(Box(at[0] - thin, at[1] - thin, at[0] + thin, at[1] + thin))
                }

                /**
                 * A label pushed clear of the circle along the angle it belongs to.
                 *
                 * Scoring candidate positions - which is what everything else here does - reads
                 * "outside the stamp's own box" as a cost, and a circle's labels all belong
                 * outside it, so scoring put half of them inside the rim instead. A ring of labels
                 * has an obvious right answer, so it is computed rather than searched for: the box
                 * is slid out along its own angle until its corner clears the circle.
                 */
                fun labelOutside(text: String, deg: Double, size: Float, push: Float = 0f) {
                    if (text.isBlank()) return
                    val a = Math.toRadians(deg)
                    val boxW = inkedWidth(text, size)
                    val boxH = size * 1.3f
                    val clear = r * 1.16f + push +
                        0.5f * (kotlin.math.abs(cos(a)).toFloat() * boxW +
                            kotlin.math.abs(sin(a)).toFloat() * boxH)
                    val px = cx + (cos(a) * clear).toFloat()
                    val py = cy - (sin(a) * clear).toFloat()
                    labelAt(text, px - boxW / 2f, py - boxH / 2f, size)
                }

                for (deg in marked) {
                    val at = onCircle(deg, r)
                    // The spokes that would lie along an axis are left out; the axes are there.
                    if (kotlin.math.abs(deg % 90.0) > 0.001) line(cx, cy, at[0], at[1], hair)
                    if (o.angleDots) {
                        trace?.add(Feature.MARKERS)
                        val d = max(1.2f, thin * 1.4f)
                        oval(at[0] - d, at[1] - d, at[0] + d, at[1] + d, thin, FillStyle.SOLID)
                    }
                    if (writing) labelOutside(angleText(deg), deg, ringSize)
                }

                // Where the circle crosses the axes, but only when the angles are not written
                // there already - otherwise every quarter turn is labelled twice, on top of itself.
                if (o.labels && o.angleLabels == AngleLabel.NONE) {
                    val s = textSize * 0.85f
                    label("1", cx + r, cy + r * 0.06f + s * 0.2f, s)
                    label("-1", cx - r, cy + r * 0.06f + s * 0.2f, s)
                    label("1", cx + r * 0.10f + s, cy - r - s * 1.1f, s)
                    label("-1", cx + r * 0.10f + s, cy + r - s * 0.1f, s)
                }

                // ---- one angle, worked through ----
                if (o.markAngle >= 0f) {
                    val deg = o.markAngle.toDouble()
                    val at = onCircle(deg, r)
                    trace?.add(Feature.DETAIL)
                    line(cx, cy, at[0], at[1], width * o.detailWeight, detailColor)
                    if (o.angleLegs) {
                        trace?.add(Feature.FINE)
                        line(at[0], at[1], at[0], cy, hair * o.gridWeight, gridColor)
                        line(at[0], cy, cx, cy, hair * o.gridWeight, gridColor)
                    }
                    // The angle itself, as an arc swept up from the right-hand axis.
                    val sweep = r * 0.24f
                    poly(arcPoints(cx, cy, sweep, sweep, 0f, -o.markAngle, 24), thin)
                    if (o.labels) {
                        // Beside the point itself rather than out past the ring: pushed out
                        // there it is the widest thing on the stamp, and the circle would have to
                        // shrink by more than the label is worth to make room for it.
                        labelNear(coordinatesAt(deg), at[0], at[1], textSize * 0.8f, thin * 3f)
                        // Named rather than spelled out: the angle is written round the rim
                        // already, and a second copy of it inside the circle reads as a spoke.
                        val mid = onCircle(deg / 2, sweep * 1.45f)
                        labelNear("\u03b8", mid[0], mid[1], small, thin)
                    }
                }
            }

            Kind.PIE -> {
                val r = min(w, h) / 2f
                val sliceDeg = 360f / o.divisions
                for (i in 0 until o.filled) {
                    shadeSector(cx, cy, r, -90f + sliceDeg * i, -90f + sliceDeg * (i + 1))
                }
                oval(cx - r, cy - r, cx + r, cy + r)
                for (i in 0 until o.divisions) {
                    val a = Math.toRadians((-90f + sliceDeg * i).toDouble())
                    line(cx, cy, cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat(), thin)
                }
                if (o.labels) {
                    label("${o.filled}/${o.divisions}", cx, bottom + r * 0.06f, textSize)
                }
            }

            Kind.FRACTION_BAR -> {
                val step = w / o.divisions
                for (i in 0 until o.filled) {
                    box(left + step * i, top, left + step * (i + 1), bottom, hair, FillStyle.TINTED)
                }
                box(left, top, right, bottom)
                for (i in 1 until o.divisions) {
                    line(left + step * i, top, left + step * i, bottom, thin)
                }
                if (o.labels) {
                    label("${o.filled}/${o.divisions}", cx, bottom + h * 0.12f, textSize)
                }
            }

            Kind.POLYGON -> {
                val pts = ngon(o.divisions, w / 2f, h / 2f)
                poly(pts, width, closed = true)
                when (o.variant) {
                    1 -> for (i in pts.indices) {
                        for (j in i + 2 until pts.size) {
                            if (i == 0 && j == pts.lastIndex) continue    // that is an edge
                            line(pts[i][0], pts[i][1], pts[j][0], pts[j][1], hair)
                        }
                    }
                    2 -> pts.forEach { line(cx, cy, it[0], it[1], hair) }
                }
                if (o.labels) {
                    pts.forEachIndexed { i, p ->
                        val letter = ('A' + (i % 26)).toString()
                        // pushed outwards from the centre, so a label never sits on its edge
                        val dx = p[0] - cx
                        val dy = p[1] - cy
                        val len = max(1f, kotlin.math.hypot(dx, dy))
                        label(
                            letter,
                            p[0] + dx / len * textSize * 0.9f,
                            p[1] + dy / len * textSize * 0.9f - textSize * 0.6f,
                            textSize
                        )
                    }
                }
            }

            Kind.TRIANGLE -> {
                if (o.vertices.isNotEmpty()) {
                    val pts = o.vertices.chunked(2).map { (x, y) -> left + x * w to top + y * h }
                    pts.forEachIndexed { i, (x, y) ->
                        val next = pts[(i + 1) % 3]
                        line(x, y, next.first, next.second)
                        if (o.labels) label(('A' + i).toString(), x, y - textSize * 1.1f, textSize)
                    }
                } else {
                    val apexX = if (o.variant == 0) cx else left
                    line(left, bottom, right, bottom)
                    line(right, bottom, apexX, top)
                    line(apexX, top, left, bottom)
                    if (o.variant == 1) {
                        // right-angle marker in the corner it belongs to
                        val m = min(w, h) * 0.12f
                        line(left, bottom - m, left + m, bottom - m, thin)
                        line(left + m, bottom - m, left + m, bottom, thin)
                    }
                    if (o.variant == 2) {
                        dashed(cx, top, cx, bottom)
                        val m = min(w, h) * 0.1f
                        line(cx, bottom - m, cx + m, bottom - m, thin)
                        line(cx + m, bottom - m, cx + m, bottom, thin)
                    }
                    if (o.labels) {
                        label("A", apexX, top - textSize * 1.1f, textSize)
                        label("B", left - textSize * 0.3f, bottom + 1f, textSize)
                        label("C", right + textSize * 0.3f, bottom + 1f, textSize)
                    }
                }
            }

            Kind.ANGLE -> {
                val deg = StampHandles.degrees(o)
                val vx = left + w * 0.15f
                val vy = bottom - h * 0.15f
                val armLength = min(w, h) * 0.82f
                val base = Math.toRadians(-o.baseDegrees.toDouble())
                val a = base - Math.toRadians(deg.toDouble())
                val ux = cos(base).toFloat()
                val uy = sin(base).toFloat()
                line(vx, vy, vx + armLength * ux, vy + armLength * uy)
                line(vx, vy, vx + (cos(a) * armLength).toFloat(), vy + (sin(a) * armLength).toFloat())
                val r = armLength * 0.28f
                if (deg == 90f) {
                    val mx = vx + (ux + uy) * r
                    val my = vy + (uy - ux) * r
                    line(vx + ux * r, vy + uy * r, mx, my, thin)
                    line(mx, my, vx + uy * r, vy - ux * r, thin)
                } else {
                    poly(arcPoints(vx, vy, r, r, -o.baseDegrees, -o.baseDegrees - deg, 20), thin)
                }
                if (o.labels) {
                    val mid = base - Math.toRadians(deg / 2.0)
                    label(
                        "${deg.roundToInt()}°",
                        vx + (cos(mid) * r * 1.55f).toFloat(),
                        vy + (sin(mid) * r * 1.55f).toFloat() - textSize * 0.5f,
                        textSize
                    )
                }
            }

            Kind.PROTRACTOR -> {
                // A semicircle sitting on its baseline, which is where a protractor's zero is.
                val r = min(w / 2f, h)
                val bx = cx
                val by = bottom
                poly(arcPoints(bx, by, r, r, 180f, 360f, 30), width)
                line(bx - r, by, bx + r, by)
                for (i in 0..o.divisions) {
                    val deg = 180f + 180f * i / o.divisions
                    val a = Math.toRadians(deg.toDouble())
                    val longMark = o.divisions <= 12 || i % 3 == 0
                    val inner = r * (if (longMark) 0.82f else 0.90f)
                    line(
                        bx + (cos(a) * inner).toFloat(), by + (sin(a) * inner).toFloat(),
                        bx + (cos(a) * r).toFloat(), by + (sin(a) * r).toFloat(),
                        if (longMark) thin else hair
                    )
                    if (o.labels && longMark) {
                        val degrees = (180f * i / o.divisions).roundToInt()
                        label(
                            degrees.toString(),
                            bx + (cos(a) * r * 0.72f).toFloat(),
                            by + (sin(a) * r * 0.72f).toFloat() - textSize * 0.5f,
                            textSize * 0.75f
                        )
                    }
                }
            }

            Kind.LONG_DIVISION -> {
                // The divisor sits left of the bracket, the dividend under the bar.
                val hookX = left + w * 0.28f
                line(hookX, top + h * 0.22f, right, top + h * 0.22f)
                poly(arcPoints(hookX, cy + h * 0.05f, w * 0.14f, h * 0.28f, -78f, 78f, 14), width)
                line(left, top + h * 0.28f, left, bottom)
            }

            Kind.BRACE -> {
                when (o.variant) {
                    1 -> {
                        val x = left + w * 0.25f
                        line(right, top, x, top)
                        line(x, top, x, bottom)
                        line(x, bottom, right, bottom)
                    }
                    2 -> {
                        // the same curly brace, lying along the top of what it groups
                        val y = top + h * 0.6f
                        poly(
                            listOf(
                                floatArrayOf(left, bottom), floatArrayOf(left + w * 0.06f, y),
                                floatArrayOf(cx - w * 0.03f, y), floatArrayOf(cx, top),
                                floatArrayOf(cx + w * 0.03f, y),
                                floatArrayOf(right - w * 0.06f, y), floatArrayOf(right, bottom)
                            )
                        )
                    }
                    else -> {
                        val x = left
                        poly(
                            listOf(
                                floatArrayOf(x + w * 0.6f, top),
                                floatArrayOf(x + w * 0.25f, top + h * 0.1f),
                                floatArrayOf(x + w * 0.25f, cy - h * 0.08f),
                                floatArrayOf(x, cy),
                                floatArrayOf(x + w * 0.25f, cy + h * 0.08f),
                                floatArrayOf(x + w * 0.25f, bottom - h * 0.1f),
                                floatArrayOf(x + w * 0.6f, bottom)
                            )
                        )
                    }
                }
            }

            // ---- graphs and grids --------------------------------------------

            Kind.GRID -> {
                val cells = o.divisions
                when (o.variant) {
                    1 -> {
                        val dx = w / cells
                        val dy = h / cells
                        val dot = max(0.4f, width * 0.8f)
                        for (i in 0..cells) for (j in 0..cells) {
                            val x = left + dx * i
                            val y = top + dy * j
                            line(x, y, x + 0.01f, y, dot)
                        }
                    }
                    2 -> {
                        // isometric: verticals plus two families of 30-degree lines
                        val dx = w / cells
                        val slope = kotlin.math.tan(Math.toRadians(30.0)).toFloat()
                        val rise = w * slope
                        for (i in 0..cells) line(left + dx * i, top, left + dx * i, bottom, hair)
                        // Enough diagonals to cross the box from corner to corner, counted rather
                        // than stepped, so a flat box cannot turn this into a loop that never ends.
                        val rows = (((h + rise * 2f) / dx).toInt() + 2).coerceIn(2, 400)
                        for (i in 0 until rows) {
                            val y0 = top - rise + dx * i
                            line(left, y0, right, y0 + rise, hair)
                            line(left, y0 + rise, right, y0, hair)
                        }
                    }
                    else -> {
                        val dx = w / cells
                        val dy = h / cells
                        for (i in 0..cells) {
                            line(left + dx * i, top, left + dx * i, bottom, thin)
                            line(left, top + dy * i, right, top + dy * i, thin)
                        }
                    }
                }
            }

            Kind.POLAR_GRID -> {
                val r = min(w, h) / 2f
                for (i in 1..o.divisions) {
                    val rr = r * i / o.divisions
                    oval(cx - rr, cy - rr, cx + rr, cy + rr, hair)
                }
                for (i in 0 until 12) {
                    val a = 2.0 * PI * i / 12
                    line(cx, cy, cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat(), hair)
                }
                if (o.labels) {
                    for (i in 0 until 12) {
                        val deg = i * 30
                        val a = Math.toRadians(-deg.toDouble())
                        label(
                            "$deg°",
                            cx + (cos(a) * r * 1.11f).toFloat(),
                            cy + (sin(a) * r * 1.11f).toFloat() - textSize * 0.5f,
                            textSize * 0.7f
                        )
                    }
                }
            }

            Kind.BAR_AXES -> {
                val ox = left + w * 0.14f
                val oy = bottom - h * 0.12f
                val ys = o.yFrom
                val ye = o.yTo
                fun mapY(v: Float) = oy - (v - ys) / (ye - ys) * (oy - top)
                val values = tickValues(ys, ye, o.yStep)
                val spacing = (oy - top) * o.yStep / (ye - ys)
                val every = labelStride(spacing, 2, textSize * 0.8f * o.valueScale)
                val tick = min(w, h) * 0.02f * o.tickLength
                values.forEach { v ->
                    val y = mapY(v)
                    if (v != ys) line(ox, y, right, y, hair)
                    if (o.ticks) line(ox - tick, y, ox, y, thin)
                    if (o.tickValues && multipleOfStride(v, o.yStep, every)) {
                        val s2 = textSize * 0.8f * o.valueScale
                        labelRight(value(v), ox - tick - 2f, y - s2 * 0.68f, s2)
                    }
                }
                line(ox, top, ox, oy)
                line(ox, oy, right, oy)
                if (o.xName.isNotBlank()) label(o.xName, (ox + right) / 2f, oy + textSize * 0.3f, textSize)
                if (o.yName.isNotBlank()) labelAt(o.yName, ox - tick, top - textSize * 1.5f, textSize)
            }

            Kind.CLOCK -> {
                val r = min(w, h) / 2f
                oval(cx - r, cy - r, cx + r, cy + r)
                for (i in 0 until 60) {
                    val a = Math.toRadians((-90.0 + i * 6.0))
                    val major = i % 5 == 0
                    val inner = r * (if (major) 0.88f else 0.94f)
                    line(
                        cx + (cos(a) * inner).toFloat(), cy + (sin(a) * inner).toFloat(),
                        cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat(),
                        if (major) thin else hair
                    )
                }
                if (o.labels) {
                    for (i in 1..12) {
                        val a = Math.toRadians(-90.0 + i * 30.0)
                        label(
                            i.toString(),
                            cx + (cos(a) * r * 0.76f).toFloat(),
                            cy + (sin(a) * r * 0.76f).toFloat() - textSize * 0.6f,
                            textSize
                        )
                    }
                }
                if (o.variant == 1) {
                    // ten past ten: the position every catalogue photograph uses, because it
                    // leaves the face readable rather than covering it
                    val hourA = Math.toRadians(-90.0 + 305.0)
                    val minuteA = Math.toRadians(-90.0 + 60.0)
                    line(
                        cx, cy,
                        cx + (cos(hourA) * r * 0.5f).toFloat(),
                        cy + (sin(hourA) * r * 0.5f).toFloat(),
                        width * 1.4f
                    )
                    line(
                        cx, cy,
                        cx + (cos(minuteA) * r * 0.72f).toFloat(),
                        cy + (sin(minuteA) * r * 0.72f).toFloat()
                    )
                }
            }

            Kind.BOX_PLOT -> {
                val boxTop = top + h * 0.2f
                val boxBottom = bottom - h * 0.2f
                val q1 = left + w * 0.3f
                val median = left + w * 0.48f
                val q3 = left + w * 0.72f
                box(q1, boxTop, q3, boxBottom)
                line(median, boxTop, median, boxBottom)
                line(left, cy, q1, cy)
                line(q3, cy, right, cy)
                line(left, boxTop, left, boxBottom, thin)
                line(right, boxTop, right, boxBottom, thin)
                if (o.labels) {
                    val s = textSize * 0.8f
                    label("min", left, bottom + 1f, s)
                    label("Q1", q1, bottom + 1f, s)
                    label("med", median, top - s * 1.2f, s)
                    label("Q3", q3, bottom + 1f, s)
                    label("max", right, bottom + 1f, s)
                }
            }

            // ---- marking ------------------------------------------------------

            Kind.CHECK -> {
                val heavy = width * 1.6f
                line(left + w * 0.08f, cy + h * 0.02f, left + w * 0.36f, bottom - h * 0.1f, heavy)
                line(left + w * 0.36f, bottom - h * 0.1f, right - w * 0.05f, top + h * 0.08f, heavy)
            }

            Kind.CROSS -> {
                val heavy = width * 1.6f
                line(left + w * 0.12f, top + h * 0.12f, right - w * 0.12f, bottom - h * 0.12f, heavy)
                line(right - w * 0.12f, top + h * 0.12f, left + w * 0.12f, bottom - h * 0.12f, heavy)
            }

            Kind.STAR -> {
                val points = o.divisions
                val outer = ngon(points, w / 2f, h / 2f)
                val inner = ngon(points, w * 0.21f, h * 0.21f, -PI / 2 + PI / points)
                val path = ArrayList<FloatArray>()
                for (i in 0 until points) { path.add(outer[i]); path.add(inner[i]) }
                poly(path, width, closed = true)
            }

            Kind.GRADE_BOX -> {
                box(left, top, right, bottom, width)
                line(cx + w * 0.02f, bottom - h * 0.15f, cx + w * 0.16f, top + h * 0.15f, thin)
                if (o.labels) {
                    val s = h * 0.5f
                    label(o.divisions.toString(), left + w * 0.74f, cy - s * 0.55f, s)
                }
            }

            Kind.CHECKLIST -> {
                val rowH = h / o.divisions
                val boxSize = min(rowH * 0.62f, w * 0.14f)
                for (i in 0 until o.divisions) {
                    val rowTop = top + rowH * i + (rowH - boxSize) / 2f
                    box(left, rowTop, left + boxSize, rowTop + boxSize, thin)
                    line(
                        left + boxSize * 1.5f, rowTop + boxSize,
                        right, rowTop + boxSize, hair
                    )
                }
            }

            Kind.CALLOUT -> {
                if (o.variant == 1) {
                    val bubbleBottom = bottom - h * 0.22f
                    oval(left, top, right, bubbleBottom)
                    poly(
                        listOf(
                            floatArrayOf(left + w * 0.24f, bubbleBottom - h * 0.03f),
                            floatArrayOf(left + w * 0.16f, bottom),
                            floatArrayOf(left + w * 0.36f, bubbleBottom + h * 0.02f)
                        ),
                        thin
                    )
                } else {
                    val boxBottom = bottom - h * 0.22f
                    box(left, top, right, boxBottom)
                    line(left + w * 0.2f, boxBottom, left + w * 0.12f, bottom, thin)
                    line(left + w * 0.12f, bottom, left + w * 0.34f, boxBottom, thin)
                }
            }

            // ---- writing and music --------------------------------------------

            Kind.LINED -> {
                val rowH = h / o.divisions
                for (i in 0..o.divisions) line(left, top + rowH * i, right, top + rowH * i, thin)
                if (o.variant == 1) {
                    for (i in 0 until o.divisions) {
                        dashed(left, top + rowH * (i + 0.5f), right, top + rowH * (i + 0.5f), hair)
                    }
                }
                if (o.variant == 2) {
                    // ascender, midline and descender guides, the way handwriting paper is ruled
                    for (i in 0 until o.divisions) {
                        val base = top + rowH * i
                        line(left, base + rowH * 0.3f, right, base + rowH * 0.3f, hair)
                        dashed(left, base + rowH * 0.65f, right, base + rowH * 0.65f, hair)
                    }
                }
            }

            Kind.STAFF -> {
                val lines = if (o.variant == 1) 6 else 5
                val gap = h / (lines - 1)
                for (i in 0 until lines) line(left, top + gap * i, right, top + gap * i, thin)
                // bar lines, including the two ends
                for (i in 0..o.divisions) {
                    val x = left + w * i / o.divisions
                    line(x, top, x, top + gap * (lines - 1), if (i == o.divisions) width else thin)
                }
                if (o.variant == 1) {
                    labelAt("T", left + w * 0.012f, top + gap * 0.1f, gap * 1.1f)
                    labelAt("A", left + w * 0.012f, top + gap * 1.6f, gap * 1.1f)
                    labelAt("B", left + w * 0.012f, top + gap * 3.1f, gap * 1.1f)
                }
            }

            Kind.SIGNATURE -> {
                line(left, cy, left + w * 0.62f, cy)
                line(left + w * 0.70f, cy, right, cy)
                if (o.labels) {
                    labelAt("Signed", left, cy + textSize * 0.3f, textSize)
                    labelAt("Date", left + w * 0.70f, cy + textSize * 0.3f, textSize)
                }
            }

            // ---- diagrams -----------------------------------------------------

            Kind.VENN -> {
                if (o.variant == 1) {
                    val r = min(w * 0.34f, h * 0.4f)
                    val centres = listOf(
                        floatArrayOf(cx - r * 0.55f, cy - r * 0.3f),
                        floatArrayOf(cx + r * 0.55f, cy - r * 0.3f),
                        floatArrayOf(cx, cy + r * 0.62f)
                    )
                    centres.forEach { oval(it[0] - r, it[1] - r, it[0] + r, it[1] + r) }
                    if (o.labels) {
                        label("A", centres[0][0] - r * 0.7f, centres[0][1] - r * 0.9f, textSize)
                        label("B", centres[1][0] + r * 0.7f, centres[1][1] - r * 0.9f, textSize)
                        label("C", centres[2][0], centres[2][1] + r * 0.65f, textSize)
                    }
                } else {
                    val r = min(w * 0.3f, h * 0.48f)
                    val ax = cx - r * 0.6f
                    val bx = cx + r * 0.6f
                    oval(ax - r, cy - r, ax + r, cy + r)
                    oval(bx - r, cy - r, bx + r, cy + r)
                    if (o.labels) {
                        label("A", ax - r * 0.55f, cy - textSize * 0.6f, textSize)
                        label("B", bx + r * 0.55f, cy - textSize * 0.6f, textSize)
                    }
                }
            }

            Kind.TREE -> {
                val levels = if (o.variant == 1) 2 else 1
                val branches = o.divisions
                val colWidth = w / (levels + 1)

                fun spread(index: Int, count: Int): Float = top + h * (index + 0.5f) / count

                var previous = listOf(cy)
                for (level in 1..levels) {
                    val count = previous.size * branches
                    val next = ArrayList<Float>(count)
                    var k = 0
                    for (parentY in previous) {
                        for (b in 0 until branches) {
                            val childY = spread(k, count)
                            line(
                                left + colWidth * level - w * 0.02f, parentY,
                                left + colWidth * (level + 1) - w * 0.06f, childY,
                                if (level == levels) width else thin
                            )
                            next.add(childY)
                            k++
                        }
                    }
                    previous = next
                }
                if (o.labels) {
                    previous.forEachIndexed { i, y ->
                        labelAt(
                            ('A' + (i % 26)).toString(),
                            left + colWidth * (levels + 1) - w * 0.03f,
                            y - textSize * 0.6f, textSize
                        )
                    }
                }
            }

            Kind.FLOW -> {
                val gap = w * 0.06f
                val boxW = (w - gap * (o.divisions - 1)) / o.divisions
                for (i in 0 until o.divisions) {
                    val bl = left + (boxW + gap) * i
                    box(bl, top, bl + boxW, bottom)
                    if (i < o.divisions - 1) {
                        arrow(bl + boxW + gap * 0.12f, cy, bl + boxW + gap * 0.88f, cy, thin)
                    }
                }
            }

            Kind.T_CHART -> {
                val headerY = top + h * 0.18f
                box(left, top, right, bottom)
                line(left, headerY, right, headerY)
                for (i in 1 until o.divisions) {
                    val x = left + w * i / o.divisions
                    line(x, top, x, bottom)
                }
                if (o.labels) {
                    for (i in 0 until o.divisions) {
                        label(
                            ('A' + (i % 26)).toString(),
                            left + w * (i + 0.5f) / o.divisions,
                            top + h * 0.03f, textSize
                        )
                    }
                }
            }

            Kind.CUBE -> {
                val d = min(w, h) * o.cubeDepth
                val fl = left
                val ft = top + d
                val fr = right - d
                val fb = bottom
                box(fl, ft, fr, fb)
                line(fl, ft, fl + d, ft - d)
                line(fr, ft, fr + d, ft - d)
                line(fr, fb, fr + d, fb - d)
                line(fl + d, ft - d, fr + d, ft - d)
                line(fr + d, ft - d, fr + d, fb - d)
                // the three hidden edges, dashed the way a textbook draws them
                dashed(fl, fb, fl + d, fb - d)
                dashed(fl + d, fb - d, fr + d, fb - d)
                dashed(fl + d, fb - d, fl + d, ft - d)
            }
        }
        if (o.opacity < 1f) {
            for (i in out.indices) out[i] = out[i].copy(opacity = o.opacity)
        }
        if (group == null || out.isEmpty()) return out
        val extent = reach(out) ?: return out
        val tag = StampTag(
            group = group,
            kind = kind.name,
            options = o,
            box = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom),
            extent = listOf(extent.left, extent.top, extent.right, extent.bottom)
        )
        return out.map { it.copy(stamp = tag) }
    }

    /**
     * A line or arrow from one point to another, dragged out rather than tapped.
     *
     * Tagged like any placed stamp, so it is restyled through the same panel afterwards.
     */
    fun buildLine(
        kind: Kind,
        ax: Float, ay: Float, bx: Float, by: Float,
        page: Int,
        options: StampOptions = kind.defaults,
        group: String? = null,
        nextId: () -> String
    ): List<Stroke> {
        require(kind == Kind.LINE) { "Expected a line" }
        val o = sanitise(kind, options)
        val stroke = Stroke(
            id = nextId(),
            kind = StrokeKind.LINE,
            color = o.color, baseWidth = o.weight,
            points = listOf(InkPoint(ax, ay, o.weight), InkPoint(bx, by, o.weight)),
            dash = o.dash, startEnd = o.startEnd, finishEnd = o.finishEnd, endScale = o.endScale,
            opacity = o.opacity, pageIndex = page, updatedUtc = System.currentTimeMillis()
        )
        if (group == null) return listOf(stroke)
        val reach = stroke.rawBoundsBox()
        val corners = listOf(reach.left, reach.top, reach.right, reach.bottom)
        return listOf(stroke.copy(stamp = StampTag(group, kind.name, o, corners, corners)))
    }

    /** A lone, unrotated line or arrow, which gets a handle on each end instead of a frame. */
    fun endsOf(selection: Collection<Stroke>): Stroke? = selection.singleOrNull()?.takeIf {
        (it.kind == StrokeKind.LINE || it.kind == StrokeKind.ARROW) &&
            it.rotation == 0f && it.points.size == 2
    }

    /** [line] with end [index] (0 or 1) moved to [x], [y]. */
    fun withEnd(line: Stroke, index: Int, x: Float, y: Float): Stroke = line.copy(
        points = line.points.mapIndexed { i, p -> if (i == index) p.copy(x = x, y = y) else p },
        updatedUtc = System.currentTimeMillis()
    )

    /**
     * What the app can say about a plotted stamp: the numbers behind the picture.
     *
     * A graph is worth more when it can also tell you where its maximum is, what its period
     * works out to, or how long the ball is in the air - those are the answers the question
     * actually asks for, and reading them off a drawing is how they get got wrong. Shown as a
     * list beside the settings, in the units the graph is drawn in.
     */
    fun inspect(kind: Kind, options: StampOptions): List<Pair<String, String>> {
        val o = sanitise(kind, options)
        if (kind !in setOf(Kind.PLOT, Kind.SINE, Kind.PROJECTILE, Kind.UNIT_CIRCLE)) return emptyList()
        val rows = ArrayList<Pair<String, String>>()

        fun show(v: Double, unit: String = "", places: Int = o.decimals): String {
            if (!v.isFinite()) return "-"
            val text = "%.${places}f".format(v).trimEnd('0').trimEnd('.')
            // A degree sign goes against its number; every other unit is a space away from it.
            return when {
                unit.isBlank() -> text
                unit == "\u00b0" -> text + unit
                else -> "$text $unit"
            }
        }

        /** What sampling does to this signal: the rate, the limit it implies, and whether it folds. */
        fun samplingRows() {
            if (o.sampleEvery <= 0f) return
            val fs = rateOf(o)
            rows.add("Sampling interval Ts" to show(o.sampleEvery.toDouble(), o.xUnit.ifBlank { "s" }))
            rows.add("Sampling rate fs" to show(fs.toDouble(), "Hz"))
            rows.add("Nyquist limit" to show(fs / 2.0, "Hz"))
            val across = ((o.rangeTo - o.rangeFrom) / o.sampleEvery).toDouble()
            rows.add(
                "Samples drawn" to
                    kotlin.math.floor(across + 1).toInt().coerceIn(0, MAX_SAMPLES).toString()
            )
            if (kind == Kind.SINE) {
                rows.add("Samples per period" to show(periodOf(o) / o.sampleEvery.toDouble(), places = 2))
                // Normalised angular frequency: the one a difference equation is written in.
                rows.add("\u03a9 = \u03c9Ts" to show(o.omega * o.sampleEvery.toDouble(), "rad/sample"))
                rows.add(
                    "Aliasing" to if (aliases(o)) {
                        "yes - it reads as " + show(aliasOf(o).toDouble(), "Hz")
                    } else {
                        "no, fs is above Nyquist"
                    }
                )
            }
            if (o.quantize) {
                val levels = 1 shl o.quantBits
                val scale = if (kind == Kind.SINE) quantFullScale(o) else o.yFrom to o.yTo
                rows.add("Bit depth" to (o.quantBits.toString() + " bit, " + levels + " levels"))
                rows.add(
                    "Full scale" to
                        (show(scale.first.toDouble(), o.yUnit) + " to " + show(scale.second.toDouble(), o.yUnit))
                )
                rows.add("Step \u0394" to show((scale.second - scale.first).toDouble() / levels, o.yUnit))
                // The textbook figure, which is the one a question asks to compare against.
                rows.add("SQNR" to show(6.02 * o.quantBits + 1.76, "dB", places = 1))
            }
        }

        if (kind == Kind.UNIT_CIRCLE) {
            val degreeSign = "\u00b0"
            rows.add(
                "Marked every" to (Angles.asPi(180.0 / o.angleStep, o.angleStep) +
                    "  (" + show(180.0 / o.angleStep, degreeSign, places = 1) + ")")
            )
            rows.add("Angles marked" to Angles.anglesFor(o.angleStep).size.toString())
            if (o.markAngle >= 0f) {
                val deg = o.markAngle.toDouble()
                val radians = Math.toRadians(deg)
                val exact = Angles.exactPair(deg)
                fun both(value: String?, worked: Double): String =
                    if (value != null) value + "  = " + show(worked) else show(worked)
                rows.add(
                    "Angle \u03b8" to (Angles.asPi(deg, o.angleStep) +
                        "  (" + show(deg, degreeSign, places = 1) + ")")
                )
                rows.add("In radians" to show(radians, "rad"))
                rows.add("cos \u03b8" to both(exact?.first, cos(radians)))
                rows.add("sin \u03b8" to both(exact?.second, sin(radians)))
                rows.add(
                    "tan \u03b8" to
                        if (kotlin.math.abs(cos(radians)) < 1e-9) "undefined" else show(kotlin.math.tan(radians))
                )
                val turned = ((deg % 360.0) + 360.0) % 360.0
                rows.add(
                    "Quadrant" to if (kotlin.math.abs(turned % 90.0) < 1e-9) {
                        "on an axis"
                    } else {
                        ((turned / 90.0).toInt() + 1).coerceIn(1, 4).toString()
                    }
                )
                val within = ((deg % 180.0) + 180.0) % 180.0
                val reference = if (within > 90.0) 180.0 - within else within
                rows.add(
                    "Reference angle" to (Angles.asPi(reference, o.angleStep) +
                        "  (" + show(reference, degreeSign, places = 1) + ")")
                )
            }
            return rows
        }

        when (kind) {
            Kind.SINE -> {
                val f = frequencyOf(o)
                val t = periodOf(o)
                rows.add("Amplitude" to show(o.amplitude.toDouble(), o.yUnit))
                rows.add("ω" to show(o.omega.toDouble(), "rad/s"))
                rows.add("f" to show(f.toDouble(), "Hz"))
                rows.add("T" to show(t.toDouble(), "s"))
                val degrees = if (o.phaseInDegrees) o.phase.toDouble() else o.phase * 180.0 / Math.PI
                val radians = if (o.phaseInDegrees) o.phase * Math.PI / 180.0 else o.phase.toDouble()
                rows.add("Phase φ" to show(radians, "rad") + "  (" + show(degrees, "°") + ")")
                if (o.offset != 0f) rows.add("DC offset" to show(o.offset.toDouble(), o.yUnit))
                if (o.damping != 0f) {
                    rows.add("Decay α" to show(o.damping.toDouble(), "1/s"))
                    rows.add("Time constant τ" to show(1.0 / o.damping, "s"))
                }
                rows.add("Form" to (if (o.cosine) "A·cos(ωt + φ) + C" else "A·sin(ωt + φ) + C"))
                samplingRows()
            }

            Kind.PROJECTILE -> {
                val flight = flightOf(o)
                rows.add("Starts at" to "(" + show(flight.startX, o.xUnit) + ", " + show(flight.startY, o.yUnit) + ")")
                rows.add("Launch speed" to show(flight.speed, "m/s"))
                rows.add("Launch angle" to show(flight.angleDegrees, "°"))
                rows.add("Velocity" to "(" + show(flight.vx, "m/s") + ", " + show(flight.vy, "m/s") + ")")
                rows.add("Acceleration" to "(" + show(flight.ax, "m/s²") + ", " + show(flight.ay, "m/s²") + ")")
                rows.add("Time of flight" to show(flight.timeOfFlight, "s"))
                rows.add("Highest point" to "(" + show(flight.apex.x, o.xUnit.ifBlank { "m" }) + ", " + show(flight.apex.y, o.yUnit.ifBlank { "m" }) + ")")
                rows.add("Time to the top" to show(flight.timeToApex, "s"))
                rows.add("Range" to show(flight.range, o.xUnit.ifBlank { "m" }))
                rows.add("Lands at" to show(flight.landing.x, o.xUnit.ifBlank { "m" }))
                rows.add("Speed on landing" to show(flight.impactSpeed, "m/s"))
                rows.add("Angle on landing" to show(flight.impactAngleDegrees, "°"))
            }

            else -> {
                val equation = Expr.parse(o.expression, o.degrees)
                if (!equation.ok) {
                    rows.add("Equation" to (equation.error ?: "That could not be read"))
                    return rows
                }
                val curve = Plots.sample(
                    o.rangeFrom.toDouble(), o.rangeTo.toDouble(), o.smoothness
                ) { equation.at(it) }
                val poi = Plots.pointsOfInterest(
                    curve, maxima = true, minima = true, zeros = true, yIntercept = true
                ) { equation.at(it) }
                if (poi.isEmpty()) rows.add("Between these x values" to "no turning points or zeros")
                for (p in poi.take(12)) {
                    rows.add(p.kind.label to "(" + show(p.x, o.xUnit) + ", " + show(p.y, o.yUnit) + ")")
                }
            }
        }

        if (kind == Kind.PLOT) samplingRows()

        if (kind != Kind.PLOT) {
            // The same points the graph marks, listed with the numbers behind them.
            val fn: (Double) -> Double =
                if (kind == Kind.SINE) { t -> waveAt(o, t) } else { x -> flightOf(o).heightAt(x) }
            val curve = Plots.sample(o.rangeFrom.toDouble(), o.rangeTo.toDouble(), o.smoothness) { fn(it) }
            val poi = Plots.pointsOfInterest(
                curve, maxima = o.markMax, minima = o.markMin, zeros = o.markZeros, f = fn
            )
            for (p in poi.take(10)) {
                rows.add(p.kind.label to "(" + show(p.x, o.xUnit) + ", " + show(p.y, o.yUnit) + ")")
            }
        }
        return rows
    }

    // ---- stamps already on the page -----------------------------------------

    /** Select complete objects, scoped to the hit page and layer membership. */
    fun selectionIds(all: List<Stroke>, hits: Collection<Stroke>): Set<String> {
        val ids = hits.mapTo(linkedSetOf()) { it.id }
        val groups = hits.mapNotNullTo(hashSetOf()) { s ->
            s.stamp?.let { Triple(s.pageIndex, it.group, s.layerMask) }
        }
        if (groups.isNotEmpty()) for (s in all) {
            val tag = s.stamp ?: continue
            if (Triple(s.pageIndex, tag.group, s.layerMask) in groups) ids.add(s.id)
        }
        return ids
    }

    /**
     * The stamp [strokes] make up, when they are exactly one stamp and nothing else.
     *
     * Null for a mixed selection, for strokes from two stamps, and for anything spread over two
     * pages - a pasted copy of a stamp keeps its group only until it is pasted, see [regroup].
     */
    fun stampOf(strokes: Collection<Stroke>): StampTag? {
        val first = strokes.firstOrNull()?.stamp ?: return null
        if (Kind.entries.none { it.name == first.kind }) return null
        val page = strokes.first().pageIndex
        return first.takeIf {
            strokes.all { s -> s.stamp?.group == first.group && s.pageIndex == page }
        }
    }

    /**
     * How far a stamp's drawing reaches, leaving its labels out.
     *
     * Labels are measured by an estimate of their text, and scaling a stamp changes their type size
     * without changing that estimate in step - so a reach that included them would drift a little
     * further from the truth with every resize, and the stamp would creep across the page.
     */
    private fun reach(strokes: Collection<Stroke>): Box? {
        val drawn = strokes.filter { it.kind != StrokeKind.TEXT }.ifEmpty { strokes.toList() }
        return drawn.map { it.rawBoundsBox() }.reduceOrNull { a, b -> a.union(b) }
    }

    /** Scale both axes together for diagrams whose angles or grid cells carry meaning. */
    fun resizeFactors(kind: Kind?, sx: Float, sy: Float): Pair<Float, Float> = when (kind) {
        Kind.GRID, Kind.COORD_GRID, Kind.AXES, Kind.UNIT_CIRCLE, Kind.POLAR_GRID,
        Kind.CLOCK, Kind.PROTRACTOR, Kind.ANGLE -> {
            val factor = if (kotlin.math.abs(sx - 1f) > kotlin.math.abs(sy - 1f)) sx else sy
            factor to factor
        }
        else -> sx to sy
    }

    fun placementSize(strokes: Collection<Stroke>): Pair<Float, Float>? {
        val tag = stampOf(strokes) ?: return null
        endsOf(strokes)?.let {
            val box = it.rectBox()
            return kotlin.math.hypot(box.width, box.height) to 0f
        }
        val box = currentBox(tag, strokes) ?: return null
        return box.width to box.height
    }

    fun kindOf(tag: StampTag): Kind? = Kind.entries.firstOrNull { it.name == tag.kind }

    /**
     * Where the stamp's drawing box is now, after it has been moved or resized as strokes.
     *
     * The tag remembers both the box the stamp was built into and how far its strokes actually
     * reached then (labels hang outside the box). Comparing that reach with the strokes' reach
     * now says how the whole thing has been moved and scaled, and the same change applied to the
     * box says where to build it again - without every move and resize on two platforms having
     * to remember to keep the tag up to date.
     */
    fun currentBox(tag: StampTag, strokes: Collection<Stroke>): Box? {
        if (strokes.isEmpty() || tag.box.size != 4 || tag.extent.size != 4) return null
        val now = reach(strokes) ?: return null
        val then = Box(tag.extent[0], tag.extent[1], tag.extent[2], tag.extent[3])
        if (then.width <= 0f || then.height <= 0f) return null
        val sx = now.width / then.width
        val sy = now.height / then.height
        fun x(v: Float) = now.left + (v - then.left) * sx
        fun y(v: Float) = now.top + (v - then.top) * sy
        return Box(x(tag.box[0]), y(tag.box[1]), x(tag.box[2]), y(tag.box[3]))
    }

    /**
     * The same stamp built again with [options], where it now stands.
     *
     * New ids throughout, so this is an ordinary replace as far as undo and sync are concerned.
     * A line or arrow keeps the direction it was dragged to by restyling its stroke in place
     * rather than rebuilding it, which would lay it flat again.
     */
    fun rebuild(
        strokes: List<Stroke>,
        options: StampOptions,
        nextId: () -> String
    ): List<Stroke> {
        val tag = stampOf(strokes) ?: return strokes
        val kind = kindOf(tag) ?: return strokes
        val o = sanitise(kind, options)
        if (kind.isShape) {
            val now = System.currentTimeMillis()
            return strokes.map {
                it.copy(
                    id = nextId(), color = o.color,
                    fillColor = if (o.fillColor != 0) o.fillColor else o.color, baseWidth = o.weight,
                    endScale = o.endScale, opacity = o.opacity,
                    points = it.points.map { p -> p.copy(width = o.weight) },
                    dash = o.dash,
                    fill = if (kind == Kind.BOX || kind == Kind.OVAL) o.fill else it.fill,
                    // A line's ends are its own now, so an old arrow restyled becomes a line
                    // with the ends that were chosen.
                    kind = if (kind == Kind.LINE) StrokeKind.LINE else it.kind,
                    startEnd = if (kind == Kind.LINE) o.startEnd else it.startEnd,
                    finishEnd = if (kind == Kind.LINE) o.finishEnd else it.finishEnd,
                    stamp = tag.copy(options = o), updatedUtc = now
                )
            }
        }
        val box = currentBox(tag, strokes) ?: return strokes
        // Rebuilding changes geometry, not ownership. In particular, editing a graph moved to
        // another layer must not silently put its replacement strokes back on layer one.
        return build(kind, box, strokes.first().pageIndex, o, tag.group, nextId).map {
            it.copy(layerMask = strokes.first().layerMask)
        }
    }

    /**
     * Give pasted or duplicated stamps groups of their own.
     *
     * Two copies of one stamp sharing a group would be edited as one stamp spread over both.
     */
    fun regroup(strokes: List<Stroke>, newGroup: () -> String): List<Stroke> {
        val fresh = HashMap<String, String>()
        return strokes.map { s ->
            val tag = s.stamp ?: return@map s
            s.copy(stamp = tag.copy(group = fresh.getOrPut(tag.group, newGroup)))
        }
    }
}

/**
 * What a stroke that belongs to a stamp remembers about it.
 *
 * The kind by name rather than as the enum, so a document carrying a stamp a later build added
 * still opens on this one - it is just not editable here.
 */
@Serializable
data class StampTag(
    /** Shared by every stroke of one placed stamp. */
    val group: String,
    val kind: String,
    val options: Stamps.StampOptions,
    /** The box it was built into: left, top, right, bottom. */
    val box: List<Float>,
    /** How far its strokes reached when it was built, which the box is measured against. */
    val extent: List<Float>
)
