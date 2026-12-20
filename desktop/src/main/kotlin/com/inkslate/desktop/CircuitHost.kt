package com.inkslate.desktop

import com.inkslate.core.CircuitDiagram
import com.inkslate.core.CircuitInput
import com.inkslate.core.CircuitPick
import com.inkslate.core.CircuitRouting
import com.inkslate.core.CircuitSelection
import com.inkslate.core.CircuitTool

/**
 * What a page gesture needs to read and change a document's circuits.
 *
 * [set] changes a page's circuit as a gesture goes, with no history; the gesture's [Op] carries
 * the before and after, so the whole gesture is one undo step. [pick] is the circuit side of the
 * select tool's selection, beside the stroke ids.
 */
class CircuitHost(
    val input: CircuitInput,
    val tool: () -> CircuitTool?,
    val routing: () -> CircuitRouting,
    val get: (Int) -> CircuitDiagram,
    val set: (Int, CircuitDiagram) -> Unit,
    val preview: (Int, CircuitDiagram?) -> Unit,
    val onCircuitSelection: (CircuitSelection?) -> Unit,
    val onPartPlaced: () -> Unit = {},
    val pick: () -> Pair<Int, CircuitPick>?,
    val onPick: (Int, CircuitPick?) -> Unit
)
