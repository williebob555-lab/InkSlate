package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.inkslate.core.InkPoint
import com.inkslate.core.Links
import com.inkslate.core.MIN_TEXT_BOX
import com.inkslate.core.MIN_TEXT_BOX_HEIGHT
import com.inkslate.core.Palette
import com.inkslate.core.Stroke
import com.inkslate.core.TextAlign
import com.inkslate.core.TextFit
import com.inkslate.core.TextFont
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * This text with another look, exactly where it is.
 *
 * Text that has never been given a width or height takes the one it has on the page, for a look
 * that needs one.
 */
fun Stroke.withLook(look: TextLook, now: Long): Stroke = TextBox.of(this).let {
    val frame = frameBox()
    it.shownWidth = frame.width
    it.shownHeight = frame.height
    it.restyle(look)
    it.toStroke(now)
}

/** How text looks, apart from what it says and where it is. */
data class TextLook(
    val size: Float = 14f,
    val color: Int = Palette.BLACK,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val font: TextFont = TextFont.SANS,
    val align: TextAlign = TextAlign.LEFT,
    val fill: Int = 0,
    val border: Boolean = false,
    val fit: TextFit = TextFit.SPILL_DOWN
) {
    fun larger() = copy(size = SIZES.firstOrNull { it > size + .01f } ?: SIZES.last())
    fun smaller() = copy(size = SIZES.lastOrNull { it < size - .01f } ?: SIZES.first())

    companion object {
        val SIZES = floatArrayOf(6f, 8f, 10f, 12f, 14f, 16f, 18f, 20f, 24f, 28f, 32f, 40f, 48f, 60f, 72f)

        fun of(s: Stroke) = TextLook(s.textSize, s.color, s.bold, s.italic, s.font, s.align, s.boxFillColor, s.boxBorder, s.textFit)

        /** What the next text box starts as: whatever the last one was. The pen's colour is its own. */
        var next by mutableStateOf(TextLook())
    }
}

/**
 * A text box open on the page, being typed in.
 *
 * Held outside the document until it is finished with, so a paragraph is one undo step rather than
 * one per letter. Positions and sizes are in page points, like everything else on a page.
 */
class TextBox(val page: Int, x: Float, y: Float, width: Float, height: Float, val existing: Stroke?) {
    var x by mutableStateOf(x)
    var y by mutableStateOf(y)

    /** 0 is text from before boxes wrapped, which stays on its lines until a side is dragged. */
    var width by mutableStateOf(width)

    /** 0 is as tall as the words make it, until the bottom is dragged somewhere else. */
    var height by mutableStateOf(height)
    var look by mutableStateOf(existing?.let(TextLook::of) ?: TextLook.next)
    var link by mutableStateOf(existing?.link?.let { Links.shown(it) }.orEmpty())
    var value by mutableStateOf(existing?.text.orEmpty().let { TextFieldValue(it, TextRange(it.length)) })

    /** Bumped to put the caret back after something else has had the keyboard. */
    var refocus by mutableStateOf(0)

    /** What is on screen now, in page points, for a size not settled yet to start from. */
    internal var shownWidth = 0f
    internal var shownHeight = 0f
    internal var wordsHeight = 0f

    val blank: Boolean get() = value.text.isBlank()

    fun moveBy(dx: Float, dy: Float) { x += dx; y += dy }

    fun dragRight(dx: Float) { width = (wide() + dx).coerceAtLeast(MIN_TEXT_BOX) }

    fun dragLeft(dx: Float) {
        val before = wide()
        width = (before - dx).coerceAtLeast(MIN_TEXT_BOX)
        x += before - width
    }

    fun dragBottom(dy: Float) { height = (tall() + dy).coerceAtLeast(MIN_TEXT_BOX_HEIGHT) }

    /** Left about where the words end, the bottom goes back to following them. */
    fun settleBottom() {
        if (look.fit != TextFit.SHRINK && abs(height - wordsHeight) < 6f) height = 0f
    }

    /** Take on a new look. Shrinking needs a box to shrink into, so it gets the one on screen. */
    fun restyle(next: TextLook) {
        if (next.fit == TextFit.SHRINK && height <= 0f) height = if (blank) threeLines(next.size) else tall()
        if (next.fit != TextFit.SPILL_DOWN && width <= 0f) width = wide()
        look = next
    }

    private fun tall() = if (height > 0f) height else shownHeight.coerceAtLeast(MIN_TEXT_BOX_HEIGHT)

    private fun wide() = if (width > 0f) width else shownWidth.coerceAtLeast(MIN_TEXT_BOX)

    /** The box as a mark on the page. A new one has no id yet; the document gives it one. */
    fun toStroke(now: Long): Stroke {
        val base = existing ?: Stroke(
            id = "", kind = Stroke.Kind.TEXT, color = look.color, baseWidth = 1f,
            points = listOf(InkPoint(x, y, 1f)), pageIndex = page
        )
        val next = base.copy(
            points = listOf(InkPoint(x, y, base.points.firstOrNull()?.width ?: 1f)),
            text = value.text.trimEnd(), textSize = look.size, color = look.color,
            bold = look.bold, italic = look.italic, font = look.font, align = look.align,
            boxWidth = width, boxHeight = height, textFit = look.fit,
            boxFillColor = look.fill, boxBorder = look.border,
            link = Links.normalise(link)
        )
        // Opened and closed again without a change is not an edit, and must not look like one
        // to the undo history or to the other devices this document is on.
        return if (next == existing) existing else next.copy(updatedUtc = now)
    }

    companion object {
        internal fun threeLines(size: Float) = size * LINE_SPACING * 3f + PADDING * 2f

        fun of(s: Stroke): TextBox {
            val at = s.points.firstOrNull() ?: InkPoint(0f, 0f, 1f)
            return TextBox(s.pageIndex, at.x, at.y, s.boxWidth, s.boxHeight, s)
        }

        /**
         * A new box for a tap at [x], [y] on paper from [left] to [right]: wide enough to write
         * in, and all of it on the page. One dragged out is the size it was dragged.
         */
        fun at(page: Int, x: Float, y: Float, left: Float, right: Float, width: Float? = null, height: Float? = null): TextBox {
            val look = TextLook.next
            val room = (right - left).coerceAtLeast(MIN_TEXT_BOX)
            val line = look.size * LINE_SPACING + PADDING * 2f
            // A drag along a line sets only the width; one with some depth to it means a box.
            val deep = height?.takeIf { it > line * 1.4f } ?: if (look.fit == TextFit.SHRINK) threeLines(look.size) else 0f
            if (width != null) return TextBox(page, x, y, width.coerceIn(MIN_TEXT_BOX, room), deep, null)
            val wanted = (room * .45f).coerceIn(minOf(120f, room), 320f.coerceAtLeast(minOf(120f, room)))
            val least = minOf(120f, room)
            // A tap near the right edge moves the box in rather than squeezing it to a sliver.
            val start = x.coerceAtMost(right - least).coerceAtLeast(left)
            return TextBox(page, start, y, minOf(wanted, right - start), deep, null)
        }
    }
}

/** The fonts as this platform provides them - the same families the page is drawn with. */
private fun TextFont.family(): FontFamily = when (this) {
    TextFont.SANS -> FontFamily.SansSerif
    TextFont.SERIF -> FontFamily.Serif
    TextFont.MONO -> FontFamily.Monospace
    TextFont.CASUAL -> FontFamily.Cursive
}

/** With Ctrl, these are the text's own even when it has nothing to do with them: not the page's. */
private val TYPING_KEYS = setOf(Key.A, Key.C, Key.V, Key.X, Key.Y, Key.Z)

/** As [Stroke.lineSpacing] and [Stroke.padding], which no text box changes. */
private const val LINE_SPACING = 1.25f
private const val PADDING = 3f

/**
 * The open text box, over the page where it will stay: typed into at its real size, font and
 * colour, with handles on its sides and bottom to size it and a grip to move it by.
 *
 * Everything but the box itself lets touches through to the page underneath.
 */
@Composable
fun TextBoxOverlay(
    box: TextBox,
    /** Page points on this box's page to pixels here. Read as it is drawn, so it follows the camera. */
    toView: (Float, Float) -> Offset,
    scale: Float,
    /** The caret's top and bottom in pixels, when typing or the keyboard may have put it out of sight. */
    onReveal: (Float, Float) -> Unit,
    /** Escape, on a keyboard that has one. */
    onFinish: () -> Unit,
    /** Keep keys the box has no use for from turning pages or deleting ink. For a desktop window. */
    keepKeys: Boolean = false,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val focus = remember(box) { FocusRequester() }
    val px by rememberUpdatedState(scale.coerceAtLeast(.01f))
    var room by remember { mutableStateOf(IntSize.Zero) }
    var size by remember(box) { mutableStateOf(IntSize.Zero) }
    var layout by remember(box) { mutableStateOf<TextLayoutResult?>(null) }
    val accent = MaterialTheme.colorScheme.primary

    val look = box.look
    val sides = look.fit == TextFit.SPILL_SIDES
    fun styleAt(points: Float) = with(density) {
        TextStyle(
            color = Color(look.color),
            fontSize = (points * px).toSp(),
            lineHeight = (points * LINE_SPACING * px).toSp(),
            // The page puts a line's spare height under it, so the first line starts at the top.
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Top, LineHeightStyle.Trim.None),
            fontFamily = look.font.family(),
            fontWeight = if (look.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (look.italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = if (box.link.isNotBlank()) TextDecoration.Underline else null,
            textAlign = when (look.align) {
                TextAlign.LEFT -> androidx.compose.ui.text.style.TextAlign.Left
                TextAlign.CENTER -> androidx.compose.ui.text.style.TextAlign.Center
                TextAlign.RIGHT -> androidx.compose.ui.text.style.TextAlign.Right
            }
        )
    }
    val pad = PADDING * px
    val measurer = rememberTextMeasurer()
    // Set by the same rules as the finished page, so shrinking here is the shrinking there.
    val typed = box.value.text
    val setAt = if (look.fit != TextFit.SHRINK || box.height <= 0f || typed.isEmpty()) look.size else {
        val full = styleAt(look.size)
        box.toStroke(0L).copy(text = typed).setText { measurer.measure(it, full, softWrap = false).size.width / px }.size
    }
    val style = styleAt(setAt)
    // Lines that are not to wrap take the room they need, and a little more for the caret.
    val natural = if (box.width > 0f && !sides) 0f
    else measurer.measure(typed.ifEmpty { "Type here" }, style, softWrap = false).size.width + setAt * px * .6f
    val innerWidth = (if (box.width > 0f) (box.width - PADDING * 2f) * px else natural).coerceAtLeast(8f)
    val fieldWidth = if (sides) maxOf(innerWidth, natural) else innerWidth
    // Which side they run out of is the alignment's doing, here as on the page.
    val fieldLeft = when (look.align) {
        TextAlign.LEFT -> 0f
        TextAlign.CENTER -> (innerWidth - fieldWidth) / 2f
        TextAlign.RIGHT -> innerWidth - fieldWidth
    }

    LaunchedEffect(box, box.refocus) { runCatching { focus.requestFocus() } }

    // Where the caret is within the box. Not where it is on screen: that changes when the page is
    // panned, and a page being moved on purpose must not be pulled back.
    val caret = layout?.let { l -> runCatching { l.getCursorRect(box.value.selection.end.coerceIn(0, l.layoutInput.text.length)) }.getOrNull() }
    LaunchedEffect(box, room, caret?.top, caret?.bottom) {
        val c = caret ?: return@LaunchedEffect
        if (room.height <= 0) return@LaunchedEffect
        val at = toView(box.x, box.y)
        onReveal(at.y + pad + c.top, at.y + pad + c.bottom)
    }

    Box(modifier.fillMaxSize().onSizeChanged { room = it }.clipToBounds()) {
        fun at(): Offset = toView(box.x, box.y)

        Box(
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset { at().let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .onSizeChanged {
                    size = it
                    box.shownWidth = it.width / px
                    box.shownHeight = it.height / px
                }
                .width(with(density) { (innerWidth + pad * 2f).toDp() })
                .then(if (box.height > 0f) Modifier.height(with(density) { (box.height * px).toDp() }) else Modifier)
                .background(Color(look.fill), RoundedCornerShape(3.dp))
                .then(if (look.border) Modifier.border(1.dp, Color(look.color), RoundedCornerShape(3.dp)) else Modifier)
                .border(1.5.dp, accent.copy(alpha = if (look.border) .55f else 1f), RoundedCornerShape(3.dp))
                // Anywhere in the box is the box: a click below the last line carries on typing.
                .clickable(remember { MutableInteractionSource() }, indication = null) { box.refocus++ }
                .testTag("text-box")
        ) {
            BasicTextField(
                value = box.value,
                onValueChange = { box.value = it },
                textStyle = style,
                cursorBrush = SolidColor(accent),
                onTextLayout = { layout = it },
                // Measured without the box's limits, because spilling out of it is allowed.
                modifier = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset { IntOffset(fieldLeft.roundToInt(), 0) }
                    .padding(with(density) { pad.toDp() })
                    .width(with(density) { fieldWidth.toDp() })
                    .onSizeChanged { box.wordsHeight = it.height / px + PADDING * 2f }
                    .focusRequester(focus)
                    .onPreviewKeyEvent {
                        if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onFinish(); true } else false
                    }
                    .onKeyEvent { keepKeys && (!it.isCtrlPressed || it.key in TYPING_KEYS) }
                    .semantics { contentDescription = "Text on the page" },
                decorationBox = { field ->
                    if (typed.isEmpty()) Text("Type here", style = style.copy(color = Color(look.color).copy(alpha = .4f)), maxLines = 1)
                    field()
                }
            )
        }

        val half = with(density) { 22.dp.roundToPx() }
        // Just outside the frame, so the first and last letters of a line are not under them.
        val clear = with(density) { 8.dp.roundToPx() }
        for (right in listOf(false, true)) Box(
            Modifier.offset {
                val a = at()
                IntOffset((a.x + if (right) size.width + clear else -clear).roundToInt() - half, (a.y + size.height / 2f).roundToInt() - half)
            }.size(44.dp).pointerInput(box, right) {
                detectDragGestures(onDragEnd = { box.refocus++ }) { change, drag ->
                    change.consume()
                    if (right) box.dragRight(drag.x / px) else box.dragLeft(drag.x / px)
                }
            }.semantics { contentDescription = if (right) "Drag to change the box's width" else "Drag to change the box's left side" },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(width = 10.dp, height = 26.dp).clip(CircleShape).background(Color.White).border(2.dp, accent, CircleShape))
        }

        Box(
            Modifier.offset {
                val a = at()
                IntOffset((a.x + size.width / 2f).roundToInt() - half, (a.y + size.height + clear).roundToInt() - half)
            }.size(44.dp).pointerInput(box) {
                detectDragGestures(onDragEnd = { box.settleBottom(); box.refocus++ }) { change, drag ->
                    change.consume()
                    box.dragBottom(drag.y / px)
                }
            }.semantics { contentDescription = "Drag to change the box's height" },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(width = 26.dp, height = 10.dp).clip(CircleShape).background(Color.White).border(2.dp, accent, CircleShape))
        }

        Surface(
            modifier = Modifier.offset {
                val a = at()
                val w = 56.dp.roundToPx()
                val h = 30.dp.roundToPx()
                val gap = 8.dp.roundToPx()
                // Above the box, unless that is off the top of the page view.
                val y = if (a.y - h - gap >= 0) a.y - h - gap else a.y + size.height + half
                IntOffset((a.x + size.width / 2f - w / 2f).roundToInt(), y.roundToInt())
            }.size(width = 56.dp, height = 30.dp).pointerInput(box) {
                detectDragGestures(onDragEnd = { box.refocus++ }) { change, drag ->
                    change.consume()
                    box.moveBy(drag.x / px, drag.y / px)
                }
            }.semantics { contentDescription = "Drag to move the box" },
            shape = CircleShape, color = accent, shadowElevation = 3.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.OpenWith, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/**
 * The bar that stands in for the pen tools while text is in hand.
 *
 * Two rows: what is happening and the way out, then how the text looks. It changes the open box
 * if there is one, and otherwise what the next one will be.
 */
@Composable
fun TextBar(
    box: TextBox?,
    swatches: List<Int>,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
    /** Open the full colour picker; true for the box's background. */
    onPickColour: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val look = box?.look ?: TextLook.next
    fun change(next: TextLook) {
        TextLook.next = next
        box?.let { it.restyle(next); it.refocus++ }
    }

    Surface(modifier.fillMaxWidth().testTag("text-bar"), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.TextFields, null, Modifier.padding(start = 6.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    when {
                        box == null -> "Tap the page to add text, or drag out a box"
                        box.existing != null -> "Editing text"
                        else -> "New text"
                    },
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                if (box != null) BarIcon("Delete this text", Icons.Default.DeleteOutline, tint = MaterialTheme.colorScheme.error, onClick = onDelete)
                BarIcon("Undo", Icons.AutoMirrored.Filled.Undo, enabled = canUndo, onClick = onUndo)
                BarIcon("Redo", Icons.AutoMirrored.Filled.Redo, enabled = canRedo, onClick = onRedo)
                Spacer(Modifier.width(4.dp))
                Button(onClick = onDone, contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.testTag("text-done")) {
                    Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                    Text("Done", Modifier.padding(start = 6.dp), maxLines = 1)
                }
            }
            TextOptions(look, swatches, ::change, onPickColour, box?.let { b -> b.link to { it: String -> b.link = it } })
        }
    }
}

/**
 * How text looks, shown and changed: for the box being typed in, and for text that is only selected.
 *
 * [link] is its web address and the way to change it, offered while typing.
 */
@Composable
fun TextOptions(
    look: TextLook, swatches: List<Int>, change: (TextLook) -> Unit, onPickColour: (Boolean) -> Unit,
    link: Pair<String, (String) -> Unit>? = null
) {
    var more by remember { mutableStateOf(false) }
    Column(Modifier.testTag("text-options")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FlowRow(
                Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                BarIcon("Smaller text", Icons.Default.Remove) { change(look.smaller()) }
                Text("${look.size.roundToInt()} pt", style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    modifier = Modifier.widthIn(min = 40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                BarIcon("Larger text", Icons.Default.Add) { change(look.larger()) }
                BarGap()
                BarIcon("Bold", Icons.Default.FormatBold, on = look.bold) { change(look.copy(bold = !look.bold)) }
                BarIcon("Italic", Icons.Default.FormatItalic, on = look.italic) { change(look.copy(italic = !look.italic)) }
                BarGap()
                BarIcon("Align left", Icons.Default.FormatAlignLeft, on = look.align == TextAlign.LEFT) { change(look.copy(align = TextAlign.LEFT)) }
                BarIcon("Align centre", Icons.Default.FormatAlignCenter, on = look.align == TextAlign.CENTER) { change(look.copy(align = TextAlign.CENTER)) }
                BarIcon("Align right", Icons.Default.FormatAlignRight, on = look.align == TextAlign.RIGHT) { change(look.copy(align = TextAlign.RIGHT)) }
                BarGap()
                // Beside the alignment, because it decides which side "sideways" is.
                TextFit.entries.forEach { f -> BarChip(f.label(look.align), look.fit == f) { change(look.copy(fit = f)) } }
                BarGap()
                BarDots(swatches, look.color, "Text colour", { onPickColour(false) }) { change(look.copy(color = it)) }
            }
            BarChip(if (more) "Less" else "More", more) { more = !more }
        }
        if (more) FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically
        ) {
            TextFont.entries.forEach { f -> BarChip(f.label, look.font == f, f.family()) { change(look.copy(font = f)) } }
            BarGap()
            BarChip("Border", look.border) { change(look.copy(border = !look.border)) }
            BarGap()
            Text("Background", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BarChip("None", look.fill == 0) { change(look.copy(fill = 0)) }
            BarDots(swatches, look.fill, "Background colour", { onPickColour(true) }) { change(look.copy(fill = it)) }
            if (link != null) {
                BarGap()
                // A web address makes the text a link: underlined, opened with a tap, and a
                // real link in the saved PDF.
                OutlinedTextField(
                    value = link.first, onValueChange = link.second, singleLine = true,
                    placeholder = { Text("Link (web address)") }, modifier = Modifier.width(260.dp)
                )
            }
        }
    }
}

@Composable
private fun BarGap() = Box(
    Modifier.padding(horizontal = 6.dp).size(width = 1.dp, height = 24.dp).background(MaterialTheme.colorScheme.outlineVariant)
)

@Composable
private fun BarIcon(label: String, icon: ImageVector, on: Boolean = false, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .35f)
            tint != null -> tint
            on -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        })
    }
}

@Composable
private fun BarChip(label: String, on: Boolean, font: FontFamily? = null, onClick: () -> Unit) {
    Box(
        Modifier.padding(horizontal = 2.dp).heightIn(min = 36.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, fontFamily = font,
            color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The palette, then the way to any other colour. One in use that is in neither comes first. */
@Composable
private fun BarDots(swatches: List<Int>, current: Int, label: String, onAny: () -> Unit, onPick: (Int) -> Unit) {
    val palette = remember(swatches) { (Palette.COLORS + swatches).distinct() }
    val shown = if (current == 0 || current in palette) palette else listOf(current) + palette
    // As many as fit on the line, and the rest a tap further on.
    PagedStrip(shown.size, 34f, label.lowercase() + "s", Modifier.widthIn(max = minOf(shown.size * 34 + 2, 304).dp),
        gapDp = 0f, reveal = shown.indexOf(current)) { i ->
        val c = shown[i]
        val on = c == current
        Box(
            Modifier.size(34.dp).clip(CircleShape).clickable { onPick(c) }
                .semantics { contentDescription = "$label #%06X".format(c and 0xFFFFFF) },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(Color(c)).border(
                    if (on) 3.dp else 1.dp,
                    if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape
                )
            )
        }
    }
    Box(
        Modifier.size(34.dp).clip(CircleShape).border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
            .clickable(onClick = onAny).semantics { contentDescription = "$label: any" },
        contentAlignment = Alignment.Center
    ) { Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
}
