package com.inkslate.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class CircuitFamily(val label: String) {
    PASSIVE("Passives"), SOURCE("Power and ground"), DIODE("Diodes"),
    TRANSISTOR("Transistors"), INTEGRATED("Analog and logic"), SWITCH("Switches and protection"),
    OUTPUT("Lamps, meters and outputs"), SENSOR("Sensors"), CONNECTION("Rails and net labels")
}

/** Symbols in local page points. The pin order remains stable when a symbol rotates. */
@Serializable
enum class CircuitComponentKind(
    val label: String,
    val valueLabel: String?,
    val unit: String?,
    val pins: List<CircuitPoint>,
    val paths: List<List<CircuitPoint>>,
    val family: CircuitFamily = CircuitFamily.PASSIVE
) {
    RESISTOR("Resistor", "Resistance", "Ω", twoPins(), listOf(
        path(-24, 0, -14, 0, -12, -6, -8, 6, -4, -6, 0, 6, 4, -6, 8, 6, 12, -6, 14, 0, 24, 0)
    )),
    BATTERY("Battery", "Voltage", "V", twoPins(), listOf(
        path(-24, 0, -9, 0), path(-9, -10, -9, 10), path(-3, -5, -3, 5),
        path(3, -10, 3, 10), path(9, -5, 9, 5), path(9, 0, 24, 0)
    ), CircuitFamily.SOURCE),
    CAPACITOR("Capacitor", "Capacitance", "F", twoPins(), listOf(
        path(-24, 0, -4, 0), path(-4, -10, -4, 10),
        path(4, -10, 4, 10), path(4, 0, 24, 0)
    )),
    INDUCTOR("Inductor", "Inductance", "H", twoPins(), listOf(
        path(-24, 0, -12, 0, -11, -4, -8, -6, -5, -4, -4, 0,
            -3, -4, 0, -6, 3, -4, 4, 0, 5, -4, 8, -6, 11, -4, 12, 0, 24, 0)
    )),
    DIODE("Diode", null, null, twoPins(), diodePaths() + listOf(path(7, -8, 7, 8)), CircuitFamily.DIODE),
    LED("LED", null, null, twoPins(), diodePaths() + listOf(path(7, -8, 7, 8),
        path(1, -11, 8, -18, 4, -18), path(8, -18, 8, -14),
        path(7, -9, 14, -16, 10, -16), path(14, -16, 14, -12)
    ), CircuitFamily.DIODE),
    SWITCH("Switch (open)", null, null, twoPins(), listOf(
        path(-24, 0, -8, 0, 7, -9), path(8, 0, 24, 0)
    ), CircuitFamily.SWITCH),
    GROUND("Ground", null, null, listOf(CircuitPoint(0f, -16f)), listOf(
        path(0, -16, 0, 0), path(-10, 0, 10, 0), path(-7, 4, 7, 4), path(-4, 8, 4, 8)
    ), CircuitFamily.SOURCE),
    POLARIZED_CAPACITOR("Polarized capacitor", "Capacitance", "F", twoPins(), listOf(
        path(-24, 0, -4, 0), path(-4, -10, -4, 10),
        path(6, -10, 4, -5, 3, 0, 4, 5, 6, 10), path(3, 0, 24, 0),
        path(-17, -8, -11, -8), path(-14, -11, -14, -5)
    )),
    POTENTIOMETER("Potentiometer", "Resistance", "Ω", path(-24, 0, 24, 0, 0, 24), listOf(
        path(-24, 0, -14, 0, -12, -6, -8, 6, -4, -6, 0, 6, 4, -6, 8, 6, 12, -6, 14, 0, 24, 0),
        path(0, 24, 0, 9), path(-4, 14, 0, 9, 4, 14)
    )),
    TRANSFORMER("Transformer", "Turns ratio", null, path(-24, -18, -24, 18, 24, -18, 24, 18), listOf(
        path(-24, -18, -10, -18, -6, -16, -6, -12, -10, -9, -6, -7, -6, -3, -10, 0,
            -6, 2, -6, 6, -10, 9, -6, 11, -6, 15, -10, 18, -24, 18),
        path(24, -18, 10, -18, 6, -16, 6, -12, 10, -9, 6, -7, 6, -3, 10, 0,
            6, 2, 6, 6, 10, 9, 6, 11, 6, 15, 10, 18, 24, 18),
        path(-2, -18, -2, 18), path(2, -18, 2, 18)
    )),
    DC_SOURCE("DC voltage source", "Voltage", "V", twoPins(), sourcePaths() + listOf(
        path(-7, 0, -1, 0), path(-4, -3, -4, 3), path(2, 0, 8, 0)
    ), CircuitFamily.SOURCE),
    AC_SOURCE("AC voltage source", "Voltage", "V", twoPins(), sourcePaths() + listOf(path(
        -8, 0, -6, -3, -4, -4, -2, -3, 2, 3, 4, 4, 6, 3, 8, 0
    )), CircuitFamily.SOURCE),
    CURRENT_SOURCE("Current source", "Current", "A", twoPins(), sourcePaths() + listOf(
        path(-7, 0, 7, 0), path(2, -4, 7, 0, 2, 4)
    ), CircuitFamily.SOURCE),
    ZENER_DIODE("Zener diode", "Zener voltage", "V", twoPins(),
        diodePaths() + listOf(path(4, 8, 7, 8, 7, -8, 10, -8)), CircuitFamily.DIODE),
    SCHOTTKY_DIODE("Schottky diode", "Part number", null, twoPins(), diodePaths() + listOf(
        path(10, 5, 10, 8, 7, 8, 7, -8, 4, -8, 4, -5)
    ), CircuitFamily.DIODE),
    NPN("NPN transistor", "Part number", null, transistorPins(), bjtPaths() + listOf(path(6, 8, 12, 12, 11, 5)), CircuitFamily.TRANSISTOR),
    PNP("PNP transistor", "Part number", null, transistorPins(), bjtPaths() + listOf(path(4, 11, -1, 5, 7, 6)), CircuitFamily.TRANSISTOR),
    NMOS("N-channel MOSFET", "Part number", null, transistorPins(),
        mosfetPaths() + listOf(path(2, -3, -2, 0, 2, 3)), CircuitFamily.TRANSISTOR),
    PMOS("P-channel MOSFET", "Part number", null, transistorPins(),
        mosfetPaths() + listOf(path(2, -3, 6, 0, 2, 3)), CircuitFamily.TRANSISTOR),
    OP_AMP("Operational amplifier", "Part number", null, path(-24, -8, -24, 8, 24, 0, -6, -24, -6, 24), listOf(
        path(-13, -16, -13, 16, 17, 0, -13, -16),
        path(-24, -8, -13, -8), path(-24, 8, -13, 8), path(17, 0, 24, 0),
        path(-6, -24, -6, -12), path(-6, 24, -6, 12),
        path(-10, -8, -5, -8), path(-10, 8, -5, 8), path(-7, 6, -7, 10)
    ), CircuitFamily.INTEGRATED),
    AND_GATE("AND gate", "Part number", null, path(-24, -7, -24, 7, 24, 0), andPaths() + listOf(path(13, 0, 24, 0)), CircuitFamily.INTEGRATED),
    NAND_GATE("NAND gate", "Part number", null, path(-24, -7, -24, 7, 24, 0),
        andPaths() + listOf(circle(16, 0, 3), path(19, 0, 24, 0)), CircuitFamily.INTEGRATED),
    OR_GATE("OR gate", "Part number", null, gateInputPins(), orPaths() + listOf(path(13, 0, 24, 0)), CircuitFamily.INTEGRATED),
    NOR_GATE("NOR gate", "Part number", null, gateInputPins(),
        orPaths() + listOf(circle(16, 0, 3), path(19, 0, 24, 0)), CircuitFamily.INTEGRATED),
    XOR_GATE("XOR gate", "Part number", null, gateInputPins(),
        orPaths() + listOf(quad(-16f, -12f, -10f, 0f, -16f, 12f), path(13, 0, 24, 0)), CircuitFamily.INTEGRATED),
    NOT_GATE("NOT gate", "Part number", null, twoPins(), listOf(
        path(-24, 0, -12, 0), path(-12, -10, 8, 0, -12, 10, -12, -10), circle(11, 0, 3), path(14, 0, 24, 0)
    ), CircuitFamily.INTEGRATED),
    FUSE("Fuse", "Rated current", "A", twoPins(), listOf(
        path(-24, 0, 24, 0), path(-10, -4, 10, -4, 10, 4, -10, 4, -10, -4)
    ), CircuitFamily.SWITCH),
    CELL("Cell", "Voltage", "V", twoPins(), listOf(
        path(-24, 0, -3, 0), path(-3, -10, -3, 10), path(3, -5, 3, 5), path(3, 0, 24, 0),
        path(-17, -8, -11, -8), path(-14, -11, -14, -5)
    ), CircuitFamily.SOURCE),
    SWITCH_CLOSED("Switch (closed)", null, null, twoPins(), listOf(
        path(-24, 0, -8, 0, 8, -2), path(8, 0, 24, 0), circle(-8, 0, 1.5f), circle(8, 0, 1.5f)
    ), CircuitFamily.SWITCH),
    PUSH_SWITCH("Push switch", null, null, twoPins(), listOf(
        path(-24, 0, -8, 0), path(8, 0, 24, 0), path(-10, -6, 10, -6), path(0, -6, 0, -14), path(-4, -14, 4, -14)
    ), CircuitFamily.SWITCH),
    LAMP("Lamp", "Rating", null, twoPins(), meterPaths() + listOf(path(-7, -7, 7, 7), path(-7, 7, 7, -7)),
        CircuitFamily.OUTPUT),
    AMMETER("Ammeter", "Reading", "A", twoPins(), meterPaths() + listOf(path(-4, 5, 0, -5, 4, 5), path(-2, 1, 2, 1)),
        CircuitFamily.OUTPUT),
    VOLTMETER("Voltmeter", "Reading", "V", twoPins(), meterPaths() + listOf(path(-4, -5, 0, 5, 4, -5)),
        CircuitFamily.OUTPUT),
    MOTOR("Motor", "Rating", null, twoPins(), meterPaths() + listOf(path(-4, 5, -4, -5, 0, 1, 4, -5, 4, 5)),
        CircuitFamily.OUTPUT),
    BUZZER("Buzzer", "Rating", null, twoPins(), listOf(
        path(-24, 0, -8, 0, -8, -4), path(24, 0, 8, 0, 8, -4), path(-11, -4, 11, -4), arc(0f, -4f, 11f, 180f, 360f)
    ), CircuitFamily.OUTPUT),
    LDR("Light-dependent resistor", "Resistance", "Ω", twoPins(), listOf(zigzag(),
        path(-16, -22, -7, -13), path(-10, -13, -7, -13, -7, -16),
        path(-6, -24, 3, -15), path(0, -15, 3, -15, 3, -18)
    ), CircuitFamily.SENSOR),
    THERMISTOR("Thermistor", "Resistance", "Ω", twoPins(), listOf(zigzag(), path(-12, 12, 12, -12, 18, -12)),
        CircuitFamily.SENSOR),
    SUPPLY("Supply rail", "Voltage", "V", listOf(CircuitPoint(0f, 16f)), listOf(
        path(0, 16, 0, 0), path(-10, 0, 10, 0)
    ), CircuitFamily.CONNECTION),
    NET_LABEL("Net label", "Net name", null, listOf(CircuitPoint(-24f, 0f)), listOf(
        path(-24, 0, -16, 0), path(-16, 0, -10, -6, 14, -6, 14, 6, -10, 6, -16, 0)
    ), CircuitFamily.CONNECTION);

    /** Letters for automatic references (R1, C2...); none for symbols that name themselves. */
    val referencePrefix: String?
        get() = when (this) {
            RESISTOR, LDR -> "R"
            POTENTIOMETER -> "RV"
            THERMISTOR -> "TH"
            CAPACITOR, POLARIZED_CAPACITOR -> "C"
            INDUCTOR -> "L"
            TRANSFORMER -> "T"
            BATTERY, CELL -> "B"
            DC_SOURCE, AC_SOURCE, CURRENT_SOURCE -> "V"
            DIODE, LED, ZENER_DIODE, SCHOTTKY_DIODE -> "D"
            NPN, PNP, NMOS, PMOS -> "Q"
            OP_AMP, AND_GATE, NAND_GATE, OR_GATE, NOR_GATE, XOR_GATE, NOT_GATE -> "U"
            FUSE -> "F"
            SWITCH, SWITCH_CLOSED, PUSH_SWITCH -> "S"
            LAMP -> "LP"
            MOTOR -> "M"
            BUZZER -> "BZ"
            GROUND, AMMETER, VOLTMETER, SUPPLY, NET_LABEL -> null
        }

    /** Paths that are letters, drawn upright however the part is turned: those after the meter circle. */
    val uprightPaths: Set<Int>
        get() = if (this == AMMETER || this == VOLTMETER || this == MOTOR) (3 until paths.size).toSet() else emptySet()

    /** Symbols whose pins are one node wherever they are drawn, keyed by value: grounds, rails, net labels. */
    val joinsByName: Boolean get() = this == GROUND || this == SUPPLY || this == NET_LABEL

    fun pinName(index: Int): String {
        val names = when (this) {
            BATTERY, CELL, DC_SOURCE, POLARIZED_CAPACITOR -> listOf("Positive", "Negative")
            DIODE, LED, ZENER_DIODE, SCHOTTKY_DIODE -> listOf("Anode", "Cathode")
            POTENTIOMETER -> listOf("End 1", "End 2", "Wiper")
            TRANSFORMER -> listOf("Primary 1", "Primary 2", "Secondary 1", "Secondary 2")
            NPN, PNP -> listOf("Base", "Collector", "Emitter")
            NMOS, PMOS -> listOf("Gate", "Drain", "Source")
            OP_AMP -> listOf("Inverting input", "Non-inverting input", "Output", "Positive supply", "Negative supply")
            AND_GATE, NAND_GATE, OR_GATE, NOR_GATE, XOR_GATE -> listOf("Input 1", "Input 2", "Output")
            NOT_GATE -> listOf("Input", "Output")
            GROUND, SUPPLY, NET_LABEL -> listOf("Terminal")
            else -> emptyList()
        }
        return names.getOrNull(index) ?: "Pin ${index + 1}"
    }
}

/** The symbols actually placed most recently. The enum names make the preference portable. */
data class CircuitRecents(val parts: List<CircuitComponentKind> = emptyList()) {
    fun used(kind: CircuitComponentKind): CircuitRecents = CircuitRecents((listOf(kind) + parts).distinct().take(6))
    fun encode(): String = parts.joinToString(",") { it.name }

    companion object {
        fun decode(value: String?): CircuitRecents {
            val byName = CircuitComponentKind.entries.associateBy { it.name }
            return CircuitRecents(value.orEmpty().split(',').mapNotNull(byName::get).distinct().take(6))
        }
    }
}

private fun twoPins() = listOf(CircuitPoint(-24f, 0f), CircuitPoint(24f, 0f))

private fun diodePaths() = listOf(
    path(-24, 0, -7, 0), path(-7, -8, 7, 0, -7, 8, -7, -8),
    path(7, 0, 24, 0)
)

private fun gateInputPins() = path(-24, -7, -24, 7, 24, 0)

private fun zigzag() = path(-24, 0, -14, 0, -12, -6, -8, 6, -4, -6, 0, 6, 4, -6, 8, 6, 12, -6, 14, 0, 24, 0)

private fun meterPaths() = listOf(path(-24, 0, -10, 0), circle(0, 0, 10), path(10, 0, 24, 0))

private fun orPaths() = listOf(
    path(-24, -7, -10, -7), path(-24, 7, -10, 7),
    quad(-12f, -12f, -6f, 0f, -12f, 12f), quad(-12f, -12f, 6f, -12f, 13f, 0f), quad(-12f, 12f, 6f, 12f, 13f, 0f)
)

private fun transistorPins() = path(-24, 0, 13, -24, 13, 24)

private fun bjtPaths() = listOf(
    path(-24, 0, -5, 0), path(-5, -12, -5, 12),
    path(-5, -3, 13, -15, 13, -24), path(-5, 3, 13, 15, 13, 24)
)

private fun mosfetPaths() = listOf(
    path(-24, 0, -8, 0), path(-8, -12, -8, 12),
    path(-3, -14, -3, -7), path(-3, -4, -3, 4), path(-3, 7, -3, 14),
    path(-3, -10, 13, -10, 13, -24), path(-3, 10, 13, 10, 13, 24), path(-3, 0, 13, 0, 13, 10)
)

private fun andPaths() = listOf(
    path(-24, -7, -12, -7), path(-24, 7, -12, 7),
    path(-12, -12, 0, -12, 5, -11, 10, -7, 13, 0, 10, 7, 5, 11, 0, 12, -12, 12, -12, -12)
)

private fun sourcePaths() = listOf(path(-24, 0, -12, 0), circle(0, 0, 12), path(12, 0, 24, 0))

private fun circle(centerX: Number, centerY: Number, radius: Number) =
    arc(centerX.toFloat(), centerY.toFloat(), radius.toFloat(), 0f, 360f)

/** Degrees run clockwise on the page (y down), from the positive x axis. */
private fun arc(centerX: Float, centerY: Float, radius: Float, from: Float, to: Float): List<CircuitPoint> {
    val steps = maxOf(4, ((to - from) / 15f).toInt())
    return List(steps + 1) { i ->
        val angle = (from + (to - from) * i / steps) * PI / 180
        CircuitPoint(round(centerX + radius * cos(angle)), round(centerY + radius * sin(angle)))
    }
}

private fun quad(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float): List<CircuitPoint> = List(9) { i ->
    val t = i / 8f
    val a = (1 - t) * (1 - t)
    val b = 2 * t * (1 - t)
    val c = t * t
    CircuitPoint(round(a * x0 + b * cx + c * x1), round(a * y0 + b * cy + c * y1))
}

/** Thousandths keep the symbol exact enough while making its ends compare equal. */
private fun round(value: Number): Float = kotlin.math.round(value.toDouble() * 1000).toFloat() / 1000f

private fun path(vararg coordinates: Int): List<CircuitPoint> =
    List(coordinates.size / 2) { i ->
        CircuitPoint(coordinates[i * 2].toFloat(), coordinates[i * 2 + 1].toFloat())
    }
