package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/*
 * The toolbar never scrolls. Everything in it either fits, shares the width it is given, or turns
 * a page with one tap - so a control is always whole, and always where it was last time.
 */

/** How many fit along [spaceDp], at least one. */
fun fitting(spaceDp: Float, itemDp: Float, gapDp: Float): Int =
    ((spaceDp + gapDp + .01f) / (itemDp + gapDp)).toInt().coerceAtLeast(1)

internal const val TURN_DP = 26f
private const val SWIPE_DP = 28f

/**
 * Items of one size in up to [rows] lines. When they do not all fit, the last place is an arrow
 * that turns to the next lot and comes back round to the first. [reveal] is brought into view.
 */
@Composable
fun PagedStrip(
    count: Int, itemDp: Float, label: String, modifier: Modifier = Modifier,
    gapDp: Float = 3f, rows: Int = 1, reveal: Int = -1, itemHeightDp: Float = itemDp, item: @Composable (Int) -> Unit
) {
    BoxWithConstraints(modifier) {
        val all = fitting(maxWidth.value, itemDp, gapDp)
        val lines = if (count <= all) 1 else rows
        val perRow = if (count <= all * lines) all else fitting(maxWidth.value - TURN_DP - gapDp, itemDp, gapDp)
        val perPage = perRow * lines
        val pages = ((count + perPage - 1) / perPage).coerceAtLeast(1)
        var page by remember { mutableStateOf(0) }
        LaunchedEffect(reveal, perPage) { if (reveal in 0 until count) page = reveal / perPage }
        val shown = page.coerceAtMost(pages - 1)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gapDp.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(gapDp.dp)) {
                (shown * perPage until minOf(count, (shown + 1) * perPage)).chunked(perRow).forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gapDp.dp), verticalAlignment = Alignment.CenterVertically) {
                        line.forEach { i -> key(i) { Box(Modifier.size(itemDp.dp, itemHeightDp.dp), contentAlignment = Alignment.Center) { item(i) } } }
                    }
                }
            }
            if (pages > 1) TurnButton(label, shown, pages, Modifier.size(TURN_DP.dp, itemHeightDp.dp)) { page = (shown + 1) % pages }
        }
    }
}

/**
 * Cells that fill the space they are given, in as many columns and rows as stay usable, with the
 * rest a tap away.
 */
@Composable
fun PagedCells(
    count: Int, minWidthDp: Float, minHeightDp: Float, label: String, modifier: Modifier = Modifier,
    gapDp: Float = 5f,
    cell: @Composable (Int, Modifier) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val rows = fitting(maxHeight.value, minHeightDp, gapDp)
        fun across(width: Float) = fitting(width, minWidthDp, gapDp)
        val side = count > across(maxWidth.value) * rows
        val most = across(if (side) maxWidth.value - TURN_DP - gapDp else maxWidth.value)
        val pages = ((count + most * rows - 1) / (most * rows)).coerceAtLeast(1)
        // With room to spare, the fewest columns that still show everything: wider cells, no gaps.
        val columns = if (pages > 1) most else (1..most).first { it * rows >= count }
        val perPage = columns * rows
        var page by rememberSaveable { mutableStateOf(0) }
        val shown = page.coerceAtMost(pages - 1)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gapDp.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gapDp.dp)) {
                val lines = (shown * perPage until minOf(count, (shown + 1) * perPage)).chunked(columns)
                lines.forEach { line ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapDp.dp)) {
                        line.forEach { i -> key(i) { cell(i, Modifier.weight(1f).fillMaxHeight()) } }
                        repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                // The last page keeps the size of the others.
                if (pages > 1) repeat(rows - lines.size) { Spacer(Modifier.weight(1f)) }
            }
            if (side) TurnButton(label, shown, pages, Modifier.width(TURN_DP.dp).fillMaxHeight()) { page = (shown + 1) % pages }
        }
    }
}

/** One page of several, turned by the arrow or a sideways swipe. [foot] sits above the arrow. */
@Composable
internal fun PagedFrame(
    page: Int, pages: Int, label: String, onPage: (Int) -> Unit, foot: @Composable () -> Unit, content: @Composable () -> Unit
) {
    val turn by rememberUpdatedState { by: Int -> onPage((page + by).coerceIn(0, pages - 1)) }
    Row(Modifier.fillMaxSize().pointerInput(Unit) {
        var travelled = 0f
        var turned = false
        detectHorizontalDragGestures(onDragStart = { travelled = 0f; turned = false }) { change, amount ->
            change.consume()
            travelled += amount
            // Once per swipe, as soon as it is clearly meant, rather than when the hand lifts.
            if (!turned && abs(travelled) > SWIPE_DP.dp.toPx()) { turned = true; turn(if (travelled < 0) 1 else -1) }
        }
    }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        Column(Modifier.width(TURN_DP.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            foot()
            TurnButton(label, page, pages, Modifier.fillMaxWidth().weight(1f)) { onPage((page + 1) % pages) }
        }
    }
}

@Composable
private fun TurnButton(label: String, page: Int, pages: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick)
            .semantics { contentDescription = "More $label, ${page + 1} of $pages" },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${page + 1}/$pages", fontSize = 8.sp, lineHeight = 9.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A short label that is always whole: as large as [sp], or as much smaller as its place needs.
 *
 * Measured, not worked out from the number of letters. The same words are a tenth wider in one
 * device's font than another's, and a guess that is right here cuts them short there. Labels that
 * stand in a row are given each other as [among], so all come out one size.
 */
@Composable
internal fun FitText(
    text: String, sp: Float, color: Color, modifier: Modifier = Modifier,
    among: List<String> = listOf(text), alignment: Alignment = Alignment.Center
) {
    BoxWithConstraints(modifier, contentAlignment = alignment) {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current.merge(TextStyle(fontSize = sp.sp, lineHeight = (sp * 1.3f).sp))
        val room = constraints.maxWidth
        val scale = remember(among, style, room) {
            if (!constraints.hasBoundedWidth) 1f else {
                fun widest(at: Float) = among.maxOf {
                    measurer.measure(it, style.copy(fontSize = (sp * at).sp), softWrap = false, maxLines = 1).size.width
                }
                // Letters do not shrink quite in step with their size, so the answer is checked.
                var s = minOf(1f, room.toFloat() / widest(1f).coerceAtLeast(1))
                while (s > .4f && widest(s) > room) s -= .02f
                s
            }
        }
        Text(text, color = color, style = style.copy(fontSize = (sp * scale).sp), maxLines = 1, softWrap = false)
    }
}

class ToolItem(
    val icon: ImageVector, val label: String, val selected: Boolean = false,
    val enabled: Boolean = true, val keepWithPrevious: Boolean = false, val onClick: () -> Unit
)

private const val TOOL_DP = 46f

/** Every tool, always on screen: the buttons share the width, over two lines where one is not enough. */
@Composable
fun ToolButtons(tools: List<ToolItem>, modifier: Modifier = Modifier) {
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val most = fitting(maxWidth.value, TOOL_DP * font, 0f)
        val rows = (tools.size + most - 1) / most
        val perRow = (tools.size + rows - 1) / rows
        Column {
            var start = 0
            while (start < tools.size) {
                var end = minOf(start + perRow, tools.size)
                if (end - start > 1 && tools.getOrNull(end)?.keepWithPrevious == true) end--
                val line = tools.subList(start, end)
                start = end
                Row(Modifier.fillMaxWidth()) {
                    line.forEach { ToolButton(it, Modifier.weight(1f)) }
                    repeat(perRow - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ToolButton(tool: ToolItem, modifier: Modifier) {
    val ink = when {
        !tool.enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .35f)
        tool.selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier.padding(horizontal = 1.dp, vertical = 2.dp).clip(RoundedCornerShape(10.dp))
            .background(if (tool.selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(enabled = tool.enabled, onClick = tool.onClick).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(tool.icon, tool.label, Modifier.size(20.dp), tint = ink)
        // Labels, because an unlabelled glyph in a drawing app is a guessing game.
        FitText(tool.label, 9.5f, ink)
    }
}
