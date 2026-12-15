package com.inkslate.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkslate.core.PaperPattern
import com.inkslate.core.PaperSpec
import com.inkslate.core.PlannedPage
import kotlin.math.abs

/** Points in a millimetre, for sizes people can picture. */
private const val MM = 72f / 25.4f

/** The spacing in points and millimetres, with the everyday paper it is closest to. */
fun spacingInWords(paper: PaperSpec): String {
    val points = if (paper.background == "GRAPH") paper.spacing / 2f else paper.spacing
    val mm = points / MM
    val like = when (paper.background) {
        "RULED", "CORNELL" -> listOf(6.35f to "narrow ruled", 7.1f to "college ruled", 8.7f to "wide ruled")
        "GRID", "GRAPH", "DOTS", "ISOMETRIC" -> listOf(5f to "5 mm graph paper", 6.35f to "quarter-inch graph paper")
        else -> emptyList()
    }.minByOrNull { abs(it.first - mm) }
    val size = "${"%.0f".format(points)} pt · ${"%.1f".format(mm)} mm"
    return when {
        like == null -> size
        abs(like.first - mm) < .4f -> "$size, like ${like.second}"
        else -> "$size, ${if (mm < like.first) "closer" else "wider"} than ${like.second}"
    }
}

/** [paper] exactly as it will be ruled, [scale] pixels to the point. */
fun DrawScope.drawPaper(paper: PaperSpec, pageWidth: Float, pageHeight: Float, scale: Float) {
    val ink = Color(paper.lineColor)
    var stroke = 1f
    clipRect {
        PaperPattern.emit(
            PaperPattern.patternOf(paper.background), 0f, 0f, size.width / scale, size.height / scale, paper.spacing,
            pageWidth = pageWidth, pageHeight = pageHeight, sink = object : PaperPattern.Sink {
                override fun paper(left: Float, top: Float, right: Float, bottom: Float) = drawRect(Color(paper.paperColor))
                // Never thinner than can be seen, but fainter instead, as a real page looks from afar.
                override fun lineWidth(width: Float) { stroke = width * scale }
                override fun line(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(
                    ink.copy(alpha = (stroke / .8f).coerceIn(.45f, 1f)), Offset(x0 * scale, y0 * scale), Offset(x1 * scale, y1 * scale), stroke.coerceAtLeast(.8f)
                )
                override fun dot(x: Float, y: Float, r: Float) = drawCircle(ink, (r * scale).coerceAtLeast(.8f), Offset(x * scale, y * scale))
            }
        )
    }
}

/** The whole page, small but in proportion: as many lines as the page will really have. */
@Composable
fun PaperPage(paper: PaperSpec, pageWidth: Float, pageHeight: Float, modifier: Modifier = Modifier) =
    Canvas(modifier) { drawPaper(paper, pageWidth, pageHeight, size.width / pageWidth) }

/**
 * How big the ruling will be, two ways: the whole page in proportion, and a piece of it at about
 * actual size with writing on the lines and a centimetre to measure against.
 *
 * [pointDp] is how many dp a point takes at actual size, which is the platform's to know.
 */
@Composable
fun PaperScale(paper: PaperSpec, pageWidth: Float, pageHeight: Float, pointDp: Float, modifier: Modifier = Modifier, whole: Boolean = true) {
    val edge = MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(4.dp)
    val measurer = rememberTextMeasurer()
    Column(modifier.testTag("paper-scale")) {
        Row(Modifier.fillMaxWidth().height(112.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (whole) PaperPage(paper, pageWidth, pageHeight,
                Modifier.widthIn(max = 130.dp).aspectRatio(pageWidth / pageHeight, matchHeightConstraintsFirst = pageHeight >= pageWidth).clip(shape).border(1.dp, edge, shape))
            Canvas(Modifier.weight(1f).fillMaxHeight().clip(shape).border(1.dp, edge, shape)) {
                val px = pointDp.dp.toPx()
                drawPaper(paper, pageWidth, pageHeight, px)
                val light = Color(paper.paperColor).let { .299f * it.red + .587f * it.green + .114f * it.blue } > .5f
                val ink = if (light) Color(0xFF1E3A8A) else Color.White
                // Ordinary handwriting sits about as tall as 12 pt type; on the second line, as it would be.
                val text = measurer.measure("Handwriting", TextStyle(color = ink, fontSize = (12f * px).toSp(), fontFamily = FontFamily.Cursive), maxLines = 1, softWrap = false)
                val line = when (paper.background) {
                    "PLAIN", "MUSIC", "NOTE_GRID" -> 24f
                    "GRAPH" -> paper.spacing
                    else -> paper.spacing * kotlin.math.ceil(16f / paper.spacing).coerceAtLeast(1f)
                } * px
                drawText(text, topLeft = Offset(8.dp.toPx(), line - text.firstBaseline))
                val cm = 10f * MM * px
                val y = size.height - 8.dp.toPx(); val x = size.width - 10.dp.toPx() - cm
                drawRect(Color(paper.paperColor).copy(alpha = .85f), Offset(x - 5.dp.toPx(), y - 18.dp.toPx()), Size(cm + 10.dp.toPx(), 24.dp.toPx()))
                for ((a, b) in listOf(Offset(x, y) to Offset(x + cm, y), Offset(x, y - 4.dp.toPx()) to Offset(x, y + 4.dp.toPx()), Offset(x + cm, y - 4.dp.toPx()) to Offset(x + cm, y + 4.dp.toPx())))
                    drawLine(ink, a, b, 1.5.dp.toPx())
                val one = measurer.measure("1 cm", TextStyle(color = ink, fontSize = 9.sp), maxLines = 1)
                drawText(one, topLeft = Offset(x + (cm - one.size.width) / 2f, y - one.size.height - 2.dp.toPx()))
            }
        }
        Text((if (paper.background in setOf("PLAIN", "NOTE_GRID")) "" else spacingInWords(paper) + ". ") +
            if (whole) "Right: about actual size" else "About actual size",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Keeps [preview] in sight while the options under it scroll, unless the window is too short for both. */
@Composable
fun PreviewAbove(preview: @Composable () -> Unit, options: @Composable ColumnScope.() -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val tall = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } >= 560.dp
    val scroll = androidx.compose.foundation.rememberScrollState()
    if (tall) Column(Modifier.heightIn(max = 500.dp)) {
        preview()
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), content = options)
    } else Column(Modifier.verticalScroll(scroll)) { preview(); options() }
}

/**
 * The paper a page put beside [neighbour] should have, or null while that is being worked out.
 *
 * A canvas knows its own paper, and so does a blank page still only planned. Anything else is
 * looked at; beside a page borrowed from another file, the nearest of the document's own is.
 */
@Composable
fun neighbourPaper(canvas: PaperSpec?, neighbour: PlannedPage?, plan: List<PlannedPage>, paperOf: suspend (Int) -> PaperSpec?): PaperSpec? {
    val known = canvas ?: neighbour?.takeIf { it.isNew && !it.isImported }?.paper
    val at = plan.indexOf(neighbour).coerceAtLeast(0)
    val page = neighbour?.takeIf { !it.isNew }?.source
        ?: plan.withIndex().filter { !it.value.isNew }.minByOrNull { abs(it.index - at) }?.value?.source
    val seen by produceState<PaperSpec?>(null, page, known) {
        value = known ?: page?.let { paperOf(it) } ?: PaperSpec()
    }
    return known ?: seen
}
