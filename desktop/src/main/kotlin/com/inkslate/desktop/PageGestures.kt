package com.inkslate.desktop

import com.inkslate.core.boundsOf
import com.inkslate.core.extract
import com.inkslate.core.moved
import com.inkslate.core.pickAt
import com.inkslate.core.pickWhere
import com.inkslate.core.touchedBy
import com.inkslate.core.without

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.PointerType
import com.inkslate.core.Box as InkBox
import com.inkslate.core.Stamps
import com.inkslate.core.ShapeDraft
import com.inkslate.core.DynamicWidth
import com.inkslate.core.EraserMode
import com.inkslate.core.InkPoint
import com.inkslate.core.InputAction
import com.inkslate.core.Stroke
import com.inkslate.core.Tool
import com.inkslate.core.withTextFrame
import kotlin.math.abs

/** How close a click has to be to the ruler's ends and to its bar, in screen pixels. */
private const val RULER_END_TOUCH = 16f

/** How far inside the page area something being dragged stays, in screen pixels. */
private const val HELD_INSIDE = 28f

/**
 * Follow the pointer until it lifts, reporting where it ended.
 *
 * An extension on the gesture scope rather than a local function: [awaitEachGesture] runs in a
 * restricted suspension scope, which by design refuses to suspend anywhere except on its own
 * receiver, so a helper that awaits pointer events has to be one of its extensions.
 */
/**
 * Wait for a press from a button that draws.
 *
 * Not [androidx.compose.foundation.gestures.awaitFirstDown], which returns for the primary button
 * and nothing else: Compose marks a pointer pressed for that one alone, so a right-click never
 * began a gesture here at all. The right mouse button is a pen in its own right, with its own
 * colour and width, and none of it could be reached because the gesture never started.
 *
 * The middle button is passed over rather than handled - it pans, on a handler of its own, and it
 * consumes what it uses.
 */
/** How often a mark being drawn offers its extent to the canvas, so it can grow to meet it. */
private const val GROW_EVERY_NS = 120_000_000L

/** The extent of the points collected so far, for a canvas deciding whether to grow. */
private fun boundsOf(points: List<InkPoint>): InkBox {
    var left = Float.MAX_VALUE
    var top = Float.MAX_VALUE
    var right = -Float.MAX_VALUE
    var bottom = -Float.MAX_VALUE
    for (p in points) {
        if (p.x < left) left = p.x
        if (p.x > right) right = p.x
        if (p.y < top) top = p.y
        if (p.y > bottom) bottom = p.y
    }
    return InkBox(left, top, right, bottom)
}

/**
 * A selection in the hand: what it is, which page it came from, and where the pointer has it.
 *
 * [follow] puts it back under the pointer, for when it is the page that moved and not the hand.
 */
class Carry(val page: Int, val ids: Set<String>, private val from: Offset, val follow: () -> Unit) {
    var at: Offset = from

    /** Picking up something near the edge of the window is not asking for the page to scroll. */
    val travelled: Boolean get() = (at - from).getDistance() > 24f
}

suspend fun AwaitPointerEventScope.awaitDrawingDown(): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent()
        if (event.type != PointerEventType.Press) continue

        // Only the two buttons that draw. A pen or a finger presses nothing at all - there are no
        // buttons on the event - so anything without buttons is a contact and draws; anything with
        // only the others is the middle button, which pans, or a thumb button, which was drawing
        // with the left pen from the moment the right one was allowed to draw at all.
        val buttons = event.buttons
        val draws = buttons.isPrimaryPressed || buttons.isSecondaryPressed
        val elsewhere = buttons.isTertiaryPressed ||
            buttons.isBackPressed ||
            buttons.isForwardPressed
        if (elsewhere && !draws) continue
        // Taken whether or not it has been consumed, as the call this replaces did explicitly:
        // something upstream having looked at the press is not a reason to refuse to draw.
        return event.changes.firstOrNull() ?: continue
    }
}

suspend fun AwaitPointerEventScope.dragUntilRelease(
    start: Offset,
    onMove: (PointerInputChange, PointerKeyboardModifiers) -> Unit
): Offset {
    var last = start
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull() ?: break
        if (event.type == PointerEventType.Move) {
            last = change.position
            // The modifiers come off the event, so pressing shift part-way through a drag starts
            // snapping immediately - which is how it gets used: draw the line, then straighten it.
            onMove(change, event.keyboardModifiers)
        }
        // A pointer is "pressed" only for the primary button, so a right-button drag would have
        // ended on its first event - one point, and no stroke. What holds a drag open is any
        // drawing button still being down, or a finger or pen still on the glass.
        val held = change.pressed ||
            event.buttons.isPrimaryPressed ||
            event.buttons.isSecondaryPressed
        if (!held) break
    }
    return last
}

/**
 * Everything a pointer can do to a page, dispatched by the tool in hand.
 *
 * Works in the page's own coordinates - the space strokes are stored in - by taking the viewport
 * and the slot and converting once at each sample. That is what lets the same code serve every
 * page arrangement: a page in a grid and a page in a column differ only by where their origin is.
 */
suspend fun AwaitPointerEventScope.handlePageGesture(
    down: PointerInputChange,
    slot: PageSlot,
    viewport: Viewport,
    strokes: MutableList<Stroke>,
    selection: Set<String>,
    onSelection: (Set<String>) -> Unit,
    tools: ToolState,
    newId: () -> String,
    onCommitted: (Op) -> Unit,
    onEditText: (Stroke) -> Unit,
    /** Words wanted at a point on a page, or in a box dragged out on it. */
    onPlaceText: (Float, Float, Int, InkBox?) -> Unit,
    onLive: (List<InkPoint>) -> Unit,
    onPending: (Stroke?) -> Unit,
    onMarquee: (InkBox?) -> Unit,
    /** The ring being drawn, in the page's own coordinates, or null when there is none. */
    onLasso: (List<Float>?) -> Unit = {},
    /** The stamp being dragged out, drawn where it will land. */
    onPendingStamp: (List<Stroke>) -> Unit = {},
    onStampPlaced: () -> Unit,
    onBeginHandleEdit: () -> Unit = {},
    /** Told the bounds of whatever was just drawn, so a canvas can grow to fit it. */
    onDrew: (InkBox) -> Unit = {},
    /** A region of the page has been boxed, to be captured as a movable picture. */
    onCaptureRegion: (InkBox, Int) -> Unit = { _, _ -> },
    /**
     * The words a highlighter path crossed, when the document has a text layer.
     *
     * Passed in rather than looked up here because the gesture has no idea which file it is on -
     * and because a scanned page has no text at all, which is exactly the case that must fall back
     * to the freehand mark rather than snapping to nothing.
     */
    wordsUnder: ((Int, List<Pair<Float, Float>>) -> List<InkBox>)? = null,
    /**
     * What this input does, looked up in the table rather than worked out from the device.
     *
     * See InputBindings. This no longer asks what pressed it; it is told what that means. Every
     * device that turned up used to be another branch here, written against the one before it,
     * and each new branch broke a neighbour.
     */
    action: InputAction = InputAction.DRAW_MOUSE,
    /** Which document this page belongs to; the ruler only acts on the one it lies on. */
    rulerOwner: Any? = null,
    /** Every page, for something dragged off this one to be given to another. Empty on a canvas. */
    pages: () -> List<PageSlot> = { emptyList() },
    /** What is being dragged about, drawn over the edges of its page; null once it is put down. */
    onCarry: (Carry?) -> Unit = {},
    overClipboard: (Offset?) -> Boolean = { false },
    /** Text open in a box over the page, which a press beside the box must not find again. */
    hiddenId: String? = null,
    /** The document's circuits, for circuit mode and for the select tool and eraser to act on. */
    circuits: CircuitHost? = null
) {
    // The pen the action names, if it names one. Moving the page or erasing keeps whatever pen is
    // in hand, so an erase is the width of the pen doing it.
    if (tools.autoSwitchInput) action.mode?.let { tools.adoptMode(it) }

    // Panning and erasing are tools this build already has, so an input bound to either runs as
    // that tool for the length of one gesture without disturbing what the pen is set to.
    val forced = when (action) {
        InputAction.PAN -> Tool.PAN
        InputAction.ERASE -> Tool.ERASER
        else -> null
    }

    // Read synchronously: the config is deliberately not Compose state so the tool in hand the
    // instant the pointer lands is the one that acts.
    val cfg = tools.active
    val inHand = forced ?: cfg.tool
    val index = slot.index
    val scale = viewport.scale

    /**
     * Screen pixels to the coordinates ink is stored in.
     *
     * The slot's own origin comes off, and the gap between the slot and those coordinates goes
     * back on - see PageSlot.inkLeft. On a canvas that gap is the canvas origin, which is
     * negative and moves further negative every time the canvas grows to meet a mark near its
     * edge. Leaving it out put every mark on a canvas that far from the pen, and further with
     * each growth, while the drawing side subtracted it faithfully.
     */
    fun toPage(p: Offset): Offset {
        val doc = viewport.screenToDoc(p)
        return slot.toInk(doc.x, doc.y)
    }

    val start = toPage(down.position)
    val px = start.x
    val py = start.y

    // Where the app thinks the pointer is, against where the machine says it is. Rate-limited to
    // one line every few seconds; it exists because ink landing away from the pen can only be a
    // disagreement about coordinates, and the numbers say which one.
    PointerDiagnostics.note(down.type, down.position, viewport, start)

    // The straightedge is taken hold of before any tool gets the pointer: it is a physical thing
    // resting on the page, and reaching for it should not depend on which pen is in hand.
    val ruler = tools.ruler?.takeIf { tools.rulerOwner === rulerOwner }
    if (tools.rulerVisible && ruler != null && ruler.page == index) {
        val grab = ruler.edgeGrab(px, py, RULER_END_TOUCH / scale, 3f / scale, 2f * RULER_BAND / scale,
            down.type == PointerType.Stylus || PenInput.active && PenInput.device == PenInput.Device.PEN)
        if (grab != com.inkslate.core.Ruler.Grab.NONE) {
            var last = start
            dragUntilRelease(down.position) { change, _ ->
                val n = toPage(change.position)
                val current = tools.ruler ?: return@dragUntilRelease
                tools.ruler = current.dragged(grab, n.x - last.x, n.y - last.y)
                last = n
            }
            return
        }
    }

    // Circuit mode: the press places, wires or edits circuit parts, with the shared circuit input.
    val circuitTool = circuits?.tool()
    if (circuitTool != null && forced == null) {
        val input = circuits.input
        val before = circuits.get(index)
        input.color = cfg.color
        input.width = com.inkslate.core.circuitWidthFor(cfg.strokeWidth)
        input.down(index, before, com.inkslate.core.CircuitPoint(px, py), TAP_SLOP / scale, circuitTool, circuits.routing())
        circuits.onCircuitSelection(input.selection)
        circuits.preview(index, input.preview)
        val end = dragUntilRelease(down.position) { change, _ ->
            val n = toPage(change.position)
            input.move(com.inkslate.core.CircuitPoint(n.x, n.y))
            circuits.preview(index, input.preview)
        }
        val n = toPage(end)
        val placing = input.placing
        val result = input.up(com.inkslate.core.CircuitPoint(n.x, n.y), circuits.get(index))
        circuits.preview(index, input.preview)
        if (result != null && result != before) {
            circuits.set(index, result)
            onCommitted(Op(emptyList(), emptyList(), com.inkslate.core.CircuitEdit(index, before, result)))
            if (placing) circuits.onPartPlaced()
        }
        circuits.onCircuitSelection(input.selection)
        return
    }

    /** The circuit parts and wires picked with the select tool on this page, if any. */
    val circuitPick = circuits?.pick()?.takeIf { it.first == index }?.second

    /**
     * Drag one of the selection's handles, and build a stamp again at its new size when let go.
     *
     * A stamp rebuilt rather than stretched keeps its type and its lines their weight, and can be
     * made wider without being made taller. The size it ends at becomes the size the next one of
     * that stamp is placed at.
     */
    suspend fun AwaitPointerEventScope.dragHandle(frame: InkBox, handle: Handle, chosen: List<Stroke>) {
        onBeginHandleEdit()
        var current = chosen
        val text = chosen.singleOrNull()?.takeIf { it.kind == Stroke.Kind.TEXT && it.rotation == 0f }
        val shape = chosen.singleOrNull()?.takeIf { (it.isClosedShape || it.kind == Stroke.Kind.TABLE) && it.rotation == 0f }
        dragUntilRelease(down.position) { change, modifiers ->
            val n = toPage(change.position)
            if (shape != null) {
                current = listOf(ShapeDraft.resize(shape, handle.fx == 0f, handle.fy == 0f,
                    n.x.takeIf { handle.scalesX }, n.y.takeIf { handle.scalesY },
                    shape.isClosedShape && (tools.snapShapes || modifiers.isShiftPressed)))
                strokes.applyEdit(chosen, current)
                return@dragUntilRelease
            }
            if (text != null) {
                // A text box is made wider or taller; its words are set again, not stretched.
                val next = text.withTextFrame(
                    if (handle.scalesX) handle.anchorX(frame) else frame.left,
                    if (handle.scalesY) handle.anchorY(frame) else frame.top,
                    if (handle.scalesX) n.x else frame.right,
                    if (handle.scalesY) n.y else frame.bottom
                )
                current = listOf(next.copy(
                    boxHeight = if (handle.scalesY) next.boxHeight else text.boxHeight,
                    updatedUtc = System.currentTimeMillis()
                ))
                strokes.applyEdit(chosen, current)
                return@dragUntilRelease
            }
            val ax = handle.anchorX(frame)
            val ay = handle.anchorY(frame)
            val sx = if (handle.scalesX && abs(frame.width) > 0.01f) {
                ((n.x - ax) / (handle.x(frame) - ax)).coerceIn(-20f, 20f)
            } else 1f
            val sy = if (handle.scalesY && abs(frame.height) > 0.01f) {
                ((n.y - ay) / (handle.y(frame) - ay)).coerceIn(-20f, 20f)
            } else 1f
            if (abs(sx) < 0.02f || abs(sy) < 0.02f) return@dragUntilRelease
            val now = System.currentTimeMillis()
            val kind = Stamps.stampOf(chosen)?.let(Stamps::kindOf)
            val (horizontal, vertical) = Stamps.resizeFactors(kind, sx, sy)
            current = chosen.map { it.scaledAbout(ax, ay, horizontal, vertical, now) }
            strokes.applyEdit(chosen, current)
        }
        if (current === chosen) return
        val tag = com.inkslate.core.Stamps.stampOf(current)
        val kind = tag?.let { com.inkslate.core.Stamps.kindOf(it) }
        if (shape != null && kind != null && kind.isShape) {
            val box = current.single().rectBox()
            tools.editStampShelf { it.withOptions(kind, it.optionsFor(kind).copy(size = box.width, shapeHeight = box.height)) }
            if (tools.armedStamp?.first == kind) tools.arm(kind, tools.stampShelf.optionsFor(kind))
        }
        if (tag != null && kind != null && !kind.isShape && current.all { it.rotation == 0f }) {
            val rebuilt = com.inkslate.core.Stamps.rebuild(current, tag.options, newId)
            strokes.applyEdit(current, rebuilt)
            current = rebuilt
            onSelection(rebuilt.map { it.id }.toSet())
            com.inkslate.core.Stamps.stampOf(rebuilt)
                ?.let { com.inkslate.core.Stamps.currentBox(it, rebuilt) }
                ?.let { box ->
                    tools.editStampShelf { it.withOptions(kind, it.optionsFor(kind).copy(size = box.width, shapeHeight = box.height)) }
                    if (tools.armedStamp?.first == kind) tools.arm(kind, tools.stampShelf.optionsFor(kind))
                }
        }
        onCommitted(Op(chosen, current))
    }

    /**
     * Drag one end of a lone line to a new spot; Shift keeps it to fifteen degrees from the other.
     *
     * A frame around a diagonal line is mostly empty space, and aiming a line is moving its ends.
     */
    suspend fun AwaitPointerEventScope.dragEnd(line: Stroke, index: Int) {
        onBeginHandleEdit()
        var current = line
        val fixed = line.points[1 - index]
        dragUntilRelease(down.position) { change, modifiers ->
            val n = toPage(change.position)
            val (x, y) = if (modifiers.isShiftPressed || tools.snapShapes) {
                Stroke.snapShape(Stroke.Kind.LINE, fixed.x, fixed.y, n.x, n.y)
            } else {
                n.x to n.y
            }
            val next = com.inkslate.core.Stamps.withEnd(line, index, x, y)
            strokes.applyEdit(listOf(current), listOf(next))
            current = next
        }
        if (current !== line) onCommitted(Op(listOf(line), listOf(current)))
    }

    /**
     * Move [chosen] with the pointer until it is let go, and give it to the page it is then over.
     *
     * Ink is stored against a page and clipped to it, so without the second half anything dragged
     * across to a neighbour disappeared at the edge and stayed disappeared.
     */
    suspend fun AwaitPointerEventScope.carry(chosen: List<Stroke>, picked: com.inkslate.core.CircuitPick? = null) {
        var current = chosen
        var at = down.position
        val circuitBefore = picked?.let { circuits?.get(index) }
        var circuitNow = circuitBefore
        // The scrolling that asks for this runs on the frame clock, and gets one more turn after
        // the drop. Following then would put everything back on the page it was just taken off.
        var holding = true
        fun follow() {
            if (!holding) return
            val n = toPage(Offset(
                com.inkslate.core.PageDrop.heldInView(at.x, down.position.x, viewport.viewSize.width, HELD_INSIDE),
                com.inkslate.core.PageDrop.heldInView(at.y, down.position.y, viewport.viewSize.height, HELD_INSIDE)
            ))
            val now = System.currentTimeMillis()
            current = chosen.map { it.movedBy(n.x - px, n.y - py, now) }
            strokes.applyEdit(chosen, current)
            if (circuitBefore != null && picked != null) {
                circuitNow = circuitBefore.moved(picked, n.x - px, n.y - py)
                circuits?.set(index, circuitNow!!)
            }
        }
        var held: Carry? = null
        val cut: Boolean
        try {
            dragUntilRelease(down.position) { change, _ ->
                at = change.position
                val c = held ?: Carry(index, chosen.map { it.id }.toSet(), down.position, ::follow).also { held = it; onCarry(it) }
                c.at = at
                if (!overClipboard(at)) follow()
            }
            // Crossing the canvas boundary may produce an Exit instead of a Move.
            // Only the release point decides whether this is a cut.
            val up = currentEvent.changes.firstOrNull { it.id == down.id }
            cut = up != null && currentEvent.type == PointerEventType.Release &&
                (up.position - down.position).getDistance() > PLACE_SLOP && overClipboard(up.position)
        } finally {
            holding = false
            overClipboard(null)
            onCarry(null)
        }
        if (cut) {
            com.inkslate.editor.ClipboardHistory.put(chosen, picked?.let { circuitBefore?.extract(it) })
            strokes.applyEdit(current, emptyList())
            val circuitCut = if (circuitBefore != null && picked != null) {
                val after = circuitBefore.without(picked)
                circuits?.set(index, after)
                com.inkslate.core.CircuitEdit(index, circuitBefore, after)
            } else null
            onCommitted(Op(chosen, emptyList(), circuitCut))
            onSelection(emptySet())
            return
        }
        val circuitMove = if (circuitBefore != null && circuitNow != null && circuitNow != circuitBefore)
            com.inkslate.core.CircuitEdit(index, circuitBefore, circuitNow!!) else null
        if (current === chosen) {
            circuitMove?.let { onCommitted(Op(emptyList(), emptyList(), it)) }
            return
        }
        val frame = current.unionBounds()
        if (frame != null) {
            val from = slot.fromInk(0f, 0f)
            com.inkslate.core.PageDrop.landing(frame.offset(from.x, from.y), pages().map { it.index to it.box })?.let { landing ->
                val to = pages().first { it.index == landing.page }.fromInk(0f, 0f)
                val dx = from.x - to.x + landing.dx
                val dy = from.y - to.y + landing.dy
                if (landing.page != index || dx != 0f || dy != 0f) {
                    val now = System.currentTimeMillis()
                    current = current.map { it.movedBy(dx, dy, now).copy(pageIndex = landing.page) }
                    strokes.applyEdit(chosen, current)
                }
            }
        }
        onCommitted(Op(chosen, current, circuitMove))
    }

    /** True once the press has moved far enough to be a drag; false if it was let go first. */
    suspend fun AwaitPointerEventScope.becomesDrag(): Boolean {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: return false
            if ((change.position - down.position).getDistance() > PLACE_SLOP) return true
            if (!(change.pressed || event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed)) return false
        }
    }

    /** Which end of a lone selected line is under the press, if one is. */
    fun endUnderPress(chosen: List<Stroke>): Pair<Stroke, Int>? {
        val line = com.inkslate.core.Stamps.endsOf(chosen) ?: return null
        val reach = HANDLE_TOUCH * 1.4f / scale
        val a = line.points.first()
        val b = line.points.last()
        return com.inkslate.core.ResizeHandle.lineEnd(px, py, a.x, a.y, b.x, b.y, reach)?.let { line to it }
    }

    // Parameter handles take priority over frame corners, including a first-quadrant origin.
    if ((tools.hasArmed || inHand == Tool.SELECT) && inHand != Tool.PAN && inHand != Tool.ERASER) {
        val original = strokes.filter { it.id in selection && it.pageIndex == index }
        val handles = com.inkslate.core.StampHandles.of(original)
        val control = handles?.hit(px, py, HANDLE_TOUCH / scale)
        if (handles != null && control != null && original.size == selection.size) {
            onBeginHandleEdit()
            var current = original
            var committed = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: return
                    val held = change.pressed || event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed
                    if (current !== original || (change.position - down.position).getDistance() > PLACE_SLOP) {
                        val n = toPage(change.position)
                        handles.drag(control, n.x, n.y, newId)?.let { next ->
                            strokes.applyEdit(current, next)
                            current = next
                            onSelection(next.map { it.id }.toSet())
                        }
                    }
                    if (!held) break
                }
                if (current !== original) {
                    onCommitted(Op(original, current))
                    committed = true
                    current.unionBounds()?.let(onDrew)
                }
            } finally {
                if (!committed && current !== original) {
                    strokes.applyEdit(current, original)
                    onSelection(selection)
                }
            }
            return
        }
    }

    // Keep the previous placement editable while the next one is armed.
    if (tools.hasArmed) {
        val chosen = strokes.filter { it.id in selection }
        endUnderPress(chosen)?.let { (line, i) ->
            dragEnd(line, i)
            return
        }
        val frame = chosen.unionBounds()
        val handle = frame?.let { handleAt(it, px, py, HANDLE_TOUCH / scale) }
        if (frame != null && handle != null) {
            dragHandle(frame, handle, chosen)
            return
        }

        val shape = tools.armedStamp?.takeIf { it.first.isShape && inHand != Tool.PAN && inHand != Tool.ERASER }
        var moved = false
        var tapSnap = tools.snapShapes
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: return
            val held = change.pressed || event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed
            tapSnap = tools.snapShapes || event.keyboardModifiers.isShiftPressed
            if ((change.position - down.position).getDistance() > PLACE_SLOP) moved = true
            if (moved && shape != null) {
                val (kind, options) = shape
                val n = toPage(change.position)
                val draft = ShapeDraft(kind, px, py, n.x, n.y, tapSnap)
                if (held) {
                    onPending(draft.build(index, options) { "live" }.firstOrNull())
                    continue
                }
                onPending(null)
                if (!draft.valid) return
                val built = draft.build(index, options, newId(), newId)
                strokes.addAll(built)
                onCommitted(Op.added(built))
                onSelection(built.map { it.id }.toSet())
                onDrew(built.single().boundsBox())
                tools.editStampShelf {
                    it.withOptions(kind, it.optionsFor(kind).copy(size = draft.size, shapeHeight = draft.height))
                }
                tools.arm(kind, tools.stampShelf.optionsFor(kind))
                return
            }
            if (moved || !held) break
        }

        // Anything else in hand is dragged out to the size it should be, which is the thing a
        // click cannot say. It stays in hand either way; writing means putting it down first.
        val draggedStamp = tools.armedStamp
        if (moved && draggedStamp != null &&
            inHand != Tool.PAN && inHand != Tool.ERASER
        ) {
            val (kind, o) = draggedStamp
            val aspect = com.inkslate.core.Stamps.aspectFor(kind, o)
            fun boxTo(n: Offset): InkBox {
                val across = kotlin.math.abs(n.x - px).coerceAtLeast(8f)
                val down = (across / aspect).coerceAtLeast(6f)
                val left = if (n.x >= px) px else px - across
                val top = if (n.y >= py) py else py - down
                return InkBox(left, top, left + across, top + down)
            }
            var box = boxTo(Offset(px, py))
            val end = dragUntilRelease(down.position) { change, _ ->
                box = boxTo(toPage(change.position))
                var n = 0
                onPendingStamp(
                    com.inkslate.core.Stamps.build(kind, box, index, o) { "pending-${n++}" }
                )
            }
            onPendingStamp(emptyList())
            box = boxTo(toPage(end))
            if (box.width > 8f) {
                val placed = com.inkslate.core.Stamps.build(
                    kind, box, index, o, group = newId(), nextId = newId
                )
                strokes.addAll(placed)
                onCommitted(Op.added(placed))
                onSelection(placed.map { it.id }.toSet())
                box.let(onDrew)
                // A size dragged out is the size that stamp is wanted at from now on.
                tools.editStampShelf { it.withOptions(kind, it.optionsFor(kind).copy(size = box.width, shapeHeight = box.height)) }
                tools.arm(kind, tools.stampShelf.optionsFor(kind))
            }
            return
        }

        if (!moved) {
            val stamp = tools.armedStamp
            val text = tools.armedText
            val placed: List<Stroke> = when {
                stamp != null -> {
                    val (kind, o) = stamp
                    com.inkslate.core.Stamps.build(
                        kind, placementBox(kind, o, px, py, slot.width, slot.height, tapSnap),
                        index, o, group = newId(), nextId = newId
                    )
                }
                text != null -> {
                    val size = cfg.textSize.coerceAtLeast(16f) * 1.25f
                    listOf(
                        Stroke(
                            id = newId(), kind = Stroke.Kind.TEXT, color = cfg.color, baseWidth = 1f,
                            points = listOf(InkPoint(px, py - size / 2f, 1f)),
                            text = text, textSize = size, pageIndex = index,
                            updatedUtc = System.currentTimeMillis()
                        )
                    )
                }
                else -> emptyList()
            }
            if (placed.isNotEmpty()) {
                strokes.addAll(placed)
                onCommitted(Op.added(placed))
                onSelection(placed.map { it.id }.toSet())
                placed.map { it.boundsBox() }.reduce { acc, b -> acc.union(b) }.let(onDrew)
                onStampPlaced()
            }
            return
        }

        if (inHand != Tool.PAN && inHand != Tool.ERASER) {
            tools.disarm()
            tools.onPutAway?.invoke()
            onSelection(emptySet())
        }
    }

    when {
        inHand == Tool.PAN -> {
            viewport.stop()
            var last = down.position
            val throwing = PanThrow()
            throwing.begin()
            // Music with its tools put away: a finger sideways is a page turn (see DocumentCanvas),
            // never a pan. Up and down still move a page read up close.
            val upDownOnly = down.type == androidx.compose.ui.input.pointer.PointerType.Touch && AppFlavor.musicView &&
                com.inkslate.core.Perform.on(com.inkslate.core.PerformAction.FULLSCREEN)
            dragUntilRelease(down.position) { change, _ ->
                val moved = change.position - last
                val dx = if (upDownOnly) 0f else moved.x
                viewport.panBy(dx, moved.y)
                throwing.sample(dx, moved.y)
                last = change.position
            }
            // Nothing at all if the hand had stopped before it let go. See PanThrow.
            val thrown = throwing.release()
            viewport.throwBy(thrown.x, thrown.y)
        }

        inHand == Tool.ERASER -> {
            // One rub can touch the same stroke repeatedly, and a partial erase replaces it with
            // pieces the next moment can erase again. So the undo record is built from the two
            // ends only: the strokes as they were when the gesture began, and whatever is left
            // when it finishes. Recording each intermediate step instead put pieces into the
            // "before" list that had never been on the page, and undoing brought them into
            // existence.
            val originals = LinkedHashMap<String, Stroke>()
            val minted = LinkedHashSet<String>()
            val circuitBefore = circuits?.get(index)?.takeUnless { it.isEmpty }

            fun eraseAt(p: Offset) {
                val r = cfg.eraserRadius
                // Circuit parts and wires the eraser touches go whole.
                if (circuitBefore != null) {
                    val current = circuits.get(index)
                    val touched = current.touchedBy(com.inkslate.core.CircuitPoint(p.x, p.y), r)
                    if (!touched.isEmpty) circuits.set(index, current.without(touched))
                }
                val hits = strokes.filter { it.pageIndex == index && it.hitTest(p.x, p.y, r) }
                for (hit in hits) {
                    val replacement =
                        if (cfg.eraserMode == EraserMode.STROKE) emptyList()
                        else hit.erasedAt(p.x, p.y, r, newId)
                    if (replacement.size == 1 && replacement[0] === hit) continue
                    if (hit.id !in minted) originals.putIfAbsent(hit.id, hit)
                    replacement.forEach { minted.add(it.id) }
                    strokes.applyEdit(listOf(hit), replacement)
                }
            }

            eraseAt(start)
            dragUntilRelease(down.position) { change, _ -> eraseAt(toPage(change.position)) }
            val circuitAfter = circuitBefore?.let { circuits?.get(index) }
            val circuitErased = if (circuitBefore != null && circuitAfter != null && circuitAfter != circuitBefore)
                com.inkslate.core.CircuitEdit(index, circuitBefore, circuitAfter) else null
            if (originals.isNotEmpty() || circuitErased != null) {
                onCommitted(Op(originals.values.toList(), strokes.filter { it.id in minted }, circuitErased))
            }
        }

        inHand == Tool.SELECT -> {
            val chosen = strokes.filter { it.id in selection }
            val circuitBox = circuitPick?.let { pick -> circuits?.get(index)?.boundsOf(pick) }
                ?.let { InkBox(it[0], it[1], it[2], it[3]) }
            val box = chosen.unionBounds().let { b -> if (b == null) circuitBox else if (circuitBox == null) b else b.union(circuitBox) }
            val end = endUnderPress(chosen)
            // The frame and the handle being dragged travel together, so having one is having both.
            // A lone line has ends instead of a frame, so it has no frame handles.
            val grabbed = box?.takeIf { circuitPick == null && com.inkslate.core.Stamps.endsOf(chosen) == null }?.let { b ->
                handleAt(b, px, py, HANDLE_TOUCH / scale)?.let { b to it }
            }
            when {
                end != null -> dragEnd(end.first, end.second)

                grabbed != null -> {
                    val (frame, handle) = grabbed
                    dragHandle(frame, handle, chosen)
                }

                box != null && box.expanded(4f / scale).contains(px, py) -> carry(chosen, circuitPick)

                else -> {
                    // A tap picks the topmost thing under it; a drag boxes, or draws a ring.
                    var dragged = false
                    val ring = ArrayList<Float>()
                    if (tools.lassoSelect) { ring.add(px); ring.add(py) }
                    val end = dragUntilRelease(down.position) { change, _ ->
                        dragged = dragged || (change.position - down.position).getDistance() > 6f
                        if (!dragged) return@dragUntilRelease
                        val n = toPage(change.position)
                        if (tools.lassoSelect) {
                            // Only where it has moved: a ring is a path, and a hundred points on
                            // one spot is a hundred to test everything against for nothing.
                            val lastX = ring[ring.size - 2]
                            val lastY = ring[ring.size - 1]
                            if (kotlin.math.hypot(n.x - lastX, n.y - lastY) > 2f / scale) {
                                ring.add(n.x); ring.add(n.y)
                                onLasso(ring.toList())
                            }
                        } else {
                            onMarquee(InkBox.of(px, py, n.x, n.y))
                        }
                    }
                    val diagram = circuits?.get(index)
                    if (dragged && tools.lassoSelect) {
                        onSelection(
                            if (ring.size >= 6) {
                                Stamps.selectionIds(strokes, strokes.filter {
                                    it.pageIndex == index && com.inkslate.core.Lasso.catches(it, ring)
                                })
                            } else {
                                emptySet()
                            }
                        )
                        if (ring.size >= 6) circuits?.onPick(index, diagram?.pickWhere { ringHolds(ring, it.x, it.y) })
                    } else if (dragged) {
                        val n = toPage(end)
                        val area = InkBox.of(px, py, n.x, n.y)
                        onSelection(
                            Stamps.selectionIds(strokes, strokes.filter { it.pageIndex == index && it.insideBox(area) })
                        )
                        circuits?.onPick(index, diagram?.pickWhere { it.x in area.left..area.right && it.y in area.top..area.bottom })
                    } else {
                        val hit = strokes.lastOrNull {
                            it.pageIndex == index && it.hitTest(px, py, TAP_SLOP / scale)
                        }
                        onSelection(Stamps.selectionIds(strokes, listOfNotNull(hit)))
                        if (hit == null) circuits?.onPick(index, diagram?.pickAt(com.inkslate.core.CircuitPoint(px, py), TAP_SLOP / scale))
                    }
                    onMarquee(null)
                    onLasso(null)
                }
            }
        }

        inHand == Tool.REGION -> {
            // Box a figure on the page and it becomes a movable object. The rectangle is reported
            // in page coordinates; the editor renders that region and stores the picture, because
            // rendering needs the document and this does not have it.
            var boxed = InkBox.of(px, py, px, py)
            dragUntilRelease(down.position) { change, _ ->
                val n = toPage(change.position)
                boxed = InkBox.of(px, py, n.x, n.y)
                onMarquee(boxed)
            }
            onMarquee(null)
            if (boxed.width > 8f && boxed.height > 8f) onCaptureRegion(boxed, index)
        }

        inHand == Tool.TEXT -> {
            // Land on an existing text box and you are editing it - or, dragging, moving it -
            // not stacking a second one on top.
            val existing = strokes.lastOrNull {
                it.pageIndex == index && it.kind == Stroke.Kind.TEXT && it.id != hiddenId &&
                    it.hitTest(px, py, TAP_SLOP / scale)
            }
            val dragged = becomesDrag()
            when {
                existing != null && dragged -> carry(listOf(existing))
                existing != null -> onEditText(existing)
                !dragged -> onPlaceText(px, py, index, null)
                else -> {
                    var box = InkBox.of(px, py, px, py)
                    dragUntilRelease(down.position) { change, _ ->
                        val n = toPage(change.position)
                        box = InkBox.of(px, py, n.x, n.y)
                        onMarquee(box)
                    }
                    onMarquee(null)
                    onPlaceText(px, py, index, box.takeIf { it.width >= com.inkslate.core.MIN_TEXT_BOX })
                }
            }
        }

        inHand.isShape || inHand == Tool.TABLE -> {
            val kind = when (inHand) {
                Tool.LINE -> Stroke.Kind.LINE
                Tool.ARROW -> Stroke.Kind.ARROW
                Tool.RECT -> Stroke.Kind.RECT
                Tool.ELLIPSE -> Stroke.Kind.ELLIPSE
                else -> Stroke.Kind.TABLE
            }
            fun build(id: String, bx: Float, by: Float) = shapeStroke(
                id = id, kind = kind, ax = px, ay = py, bx = bx, by = by,
                color = cfg.color, width = cfg.strokeWidth, dash = cfg.dash,
                fill = cfg.fillStyle, fillColor = cfg.fillColor, opacity = cfg.opacity,
                page = index, rows = tools.tableRows, cols = tools.tableCols
            )

            var endX = px
            var endY = py
            dragUntilRelease(down.position) { change, modifiers ->
                val n = toPage(change.position)
                // Shift snaps: squares and circles, and lines to fifteen degrees.
                val (sx, sy) =
                    if (modifiers.isShiftPressed || tools.snapShapes) {
                        Stroke.snapShape(kind, px, py, n.x, n.y)
                    } else {
                        n.x to n.y
                    }
                endX = sx
                endY = sy
                onPending(build("live", sx, sy))
            }
            onPending(null)
            // A click with no drag is not a shape; it is a misplaced click.
            if (abs(endX - px) > 2f || abs(endY - py) > 2f) {
                val s = build(newId(), endX, endY)
                strokes.add(s)
                onCommitted(Op.added(s))
                onDrew(s.boundsBox())
            }
        }

        else -> {
            // Freehand.
            val brush = cfg.brush
            val nominal = DynamicWidth.resolve(
                nominal = cfg.strokeWidth,
                referenceScale = 1f,
                currentScale = scale,
                enabled = cfg.dynamicWidth
            )
            val collected = ArrayList<InkPoint>()
            var lastAt = System.nanoTime()
            var lastPos = down.position
            var smooth = start
            val alpha = 1f - cfg.smoothing.coerceIn(0f, 0.92f)

            // Once a stroke is being ruled it stays ruled to the end, the same way the pen stays
            // against the edge rather than wandering off when the hand drifts.
            val liveRuler = tools.ruler?.takeIf {
                tools.rulerVisible && tools.rulerOwner === rulerOwner && it.page == index
            }
            var ruled = false

            fun sample(screen: Offset, pressure: Float, type: PointerType) {
                val now = System.nanoTime()
                // Speed stands in for pressure when the device does not report it. A dead
                // constant width reads as a machine drawing; this at least thins on fast strokes
                // the way a pen does, and it is what the tablet does for finger input.
                val dt = ((now - lastAt) / 1_000_000f).coerceAtLeast(0.5f)
                val speed = (screen - lastPos).getDistance() / dt
                val fromSpeed = (1f - (speed / 3.2f)).coerceIn(0.25f, 1f)
                // A mouse always reports 1.0, which is not pressure data - it is the absence of
                // it wearing the same value, so speed has to stand in there too. On Windows the
                // pen reports 1.0 as well for the same reason, and the real figure is the one read
                // off the contact message rather than anything in the event.
                val fromPen = PenInput.pressure
                    ?.takeIf { PenInput.active && PenInput.device == PenInput.Device.PEN }
                val reported = when {
                    !tools.pressureEnabled -> 1f
                    fromPen != null -> fromPen
                    type == PointerType.Mouse -> 1f
                    else -> pressure
                }
                val hasPressure = reported in 0.02f..0.98f
                // The user's own curve applies to real pressure and to nothing else. Shaping the
                // speed fallback with it as well would make the pressure settings quietly change
                // how a mouse draws, which is the one device that has no pressure to tune.
                val p = if (hasPressure) {
                    (
                        cfg.pressureMin +
                            (1f - cfg.pressureMin) *
                            Math.pow(reported.toDouble(), cfg.pressureGamma.toDouble()).toFloat()
                        ).coerceIn(0f, 1f)
                } else {
                    fromSpeed
                }
                lastAt = now
                lastPos = screen
                val page = toPage(screen)
                smooth = Offset(
                    smooth.x + (page.x - smooth.x) * alpha,
                    smooth.y + (page.y - smooth.y) * alpha
                )
                var x = smooth.x
                var y = smooth.y
                if (liveRuler != null) {
                    val tolerance =
                        if (ruled) -1f
                        else com.inkslate.core.Ruler.SNAP_POINTS / scale.coerceAtLeast(0.05f)
                    liveRuler.project(x, y, tolerance)?.let { (rx, ry) ->
                        x = rx
                        y = ry
                        ruled = true
                    }
                }
                collected.add(InkPoint(x, y, brush.widthFor(nominal, p, cfg.dynamics)))
            }

            sample(down.position, down.pressure, down.type)
            onLive(ArrayList(collected))
            // A second finger turns what was a stroke into a pinch. The line drawn up to that
            // point has to be dropped rather than committed, or every two-finger zoom leaves a
            // mark across the page from wherever the first finger landed.
            var abandoned = false
            // A canvas grows under the pen, not when it is lifted. Writing past the edge of a
            // whiteboard and having the paper appear only on release means writing into the dark
            // for the length of a word - and on a long stroke, wondering whether it is working.
            var grownAt = 0L
            dragUntilRelease(down.position) { change, _ ->
                if (PenInput.gesturing) {
                    abandoned = true
                    collected.clear()
                    onLive(emptyList())
                } else if (!abandoned) {
                    sample(change.position, change.pressure, change.type)
                    onLive(ArrayList(collected))

                    // Offered a few times a second rather than per sample: growing is free when
                    // there is nothing to grow - the canvas hands back the same one - but the
                    // bounds of the mark so far are not, and a stroke can carry thousands of
                    // points.
                    val now = System.nanoTime()
                    if (now - grownAt > GROW_EVERY_NS && collected.size >= 2) {
                        grownAt = now
                        onDrew(boundsOf(collected))
                    }
                }
            }
            onLive(emptyList())

            if (!abandoned && collected.size >= 2) {
                val drawn = Stroke(
                    id = newId(),
                    kind = Stroke.Kind.FREEHAND,
                    color = cfg.color,
                    baseWidth = nominal,
                    points = collected,
                    brush = brush.stored,
                    roundMarker = brush.isHighlighter,
                    dash = cfg.dash,
                    opacity = cfg.opacity,
                    pageIndex = index,
                    updatedUtc = System.currentTimeMillis()
                )
                // What was drawn is what is kept. Tidying rough shapes into lines and circles was an
                // option once; it rewrote handwriting on its own, and it is gone.
                val s = drawn

                // A highlighter dragged across a line becomes clean bars over the words it
                // crossed. Falls back to the freehand mark when there is no text layer, which is
                // what a scanned page is - snapping to nothing would silently erase the mark.
                val bars =
                    if (tools.snapHighlighterToText && com.inkslate.core.TextSearch.isHighlightSwipe(s)) {
                        wordsUnder?.invoke(index, s.points.map { it.x to it.y }).orEmpty()
                    } else {
                        emptyList()
                    }
                if (bars.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    val replacements = bars.map { r ->
                        Stroke(
                            id = newId(),
                            kind = Stroke.Kind.FREEHAND,
                            color = s.color,
                            baseWidth = r.height.coerceAtLeast(4f),
                            points = listOf(
                                InkPoint(r.left, r.centerY, r.height),
                                InkPoint(r.right, r.centerY, r.height)
                            ),
                            brush = com.inkslate.core.BrushType.HIGHLIGHTER,
                            opacity = s.opacity,
                            pageIndex = index,
                            updatedUtc = now
                        )
                    }
                    strokes.addAll(replacements)
                    onCommitted(Op.added(replacements))
                    replacements.forEach { onDrew(it.boundsBox()) }
                    return
                }

                strokes.add(s)
                onCommitted(Op.added(s))
                onDrew(s.boundsBox())
            }
        }
    }
}

/** How far, in screen pixels, a press may travel over an item in hand and still place it. */
private const val PLACE_SLOP = 6f

/**
 * Where a click at [x], [y] puts a stamp: centred on it, at the size it was last used at, or at a
 * size that suits a page [pageWidth] by [pageHeight] when it has not been used yet.
 */
/** Whether ([x], [y]) is inside a ring given as x, y pairs. */
internal fun ringHolds(ring: List<Float>, x: Float, y: Float): Boolean {
    var inside = false
    var j = ring.size - 2
    for (i in ring.indices step 2) {
        val xi = ring[i]; val yi = ring[i + 1]; val xj = ring[j]; val yj = ring[j + 1]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

internal fun placementBox(
    kind: com.inkslate.core.Stamps.Kind,
    o: com.inkslate.core.Stamps.StampOptions,
    x: Float,
    y: Float,
    pageWidth: Float,
    pageHeight: Float,
    snap: Boolean = false
): InkBox {
    var w = if (o.size > 0f) o.size else when (kind) {
        com.inkslate.core.Stamps.Kind.LINE -> pageWidth * 0.2f
        com.inkslate.core.Stamps.Kind.BOX, com.inkslate.core.Stamps.Kind.OVAL -> pageWidth * 0.16f
        com.inkslate.core.Stamps.Kind.CHECK, com.inkslate.core.Stamps.Kind.CROSS,
        com.inkslate.core.Stamps.Kind.STAR -> pageWidth * 0.05f
        else -> pageWidth * 0.42f
    }
    var h = ShapeDraft.tapHeight(kind, o, w, snap)
    if (o.size <= 0f && h > pageHeight * 0.3f) { w *= pageHeight * 0.3f / h; h = pageHeight * 0.3f }
    return InkBox(x - w / 2f, y - h / 2f, x + w / 2f, y + h / 2f)
}
