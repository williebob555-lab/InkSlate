package com.inkslate.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import com.inkslate.core.Stroke
import com.inkslate.core.TextFont
import kotlin.math.max

/** The font a [TextFont] names, as this platform provides it. */
fun TextFont.toFontFamily(): FontFamily = when (this) {
    TextFont.SANS -> FontFamily.SansSerif
    TextFont.SERIF -> FontFamily.Serif
    TextFont.MONO -> FontFamily.Monospace
    TextFont.CASUAL -> FontFamily.Cursive
}

/** The style a text stroke is drawn in, in page points. */
fun Stroke.textStyle(): TextStyle = TextStyle(
    color = color.toComposeColor(),
    // Page points, not scaled pixels: the canvas is already scaled into page space, so asking
    // for sp here would apply the system's font scale on top of the document's own geometry and
    // the same document would lay out differently on two machines.
    fontSize = TextUnit(textSize, TextUnitType.Sp),
    fontFamily = font.toFontFamily(),
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
    // A link reads as one: underlined.
    textDecoration = if (link != null) androidx.compose.ui.text.style.TextDecoration.Underline else null
)

private val textSettings = com.inkslate.core.TextSettings()

/**
 * Draw a text box: its background, its border, then its lines.
 *
 * Line breaking comes from [Stroke.setText], the model's own, measured with the font actually
 * drawing. Letting Compose wrap instead would be less code and would put the screen out of step
 * with the PDF exporter, which has no Compose to ask - and a paragraph that breaks in different
 * places on screen and on the page is the sort of thing nobody notices until it is printed.
 */
fun DrawScope.drawTextStroke(s: Stroke, measurer: TextMeasurer) {
    val p = s.points.firstOrNull() ?: return
    val style = s.textStyle()
    val measure: (String) -> Float = { line ->
        if (line.isEmpty()) 0f
        else measurer.measure(line, style).size.width.toFloat()
    }

    val set = textSettings.of(s, measure)
    val boxW = set.box.width
    val boxH = set.box.height
    // Shrunk words are set in the size they came out at.
    val drawn = if (set.size == s.textSize) style else style.copy(fontSize = TextUnit(set.size, TextUnitType.Sp))

    if (s.boxFillColor != 0) {
        drawRect(
            s.boxFillColor.toComposeColor(),
            topLeft = Offset(p.x, p.y),
            size = Size(boxW, boxH)
        )
    }
    if (s.boxBorder) {
        drawRect(
            s.color.toComposeColor(),
            topLeft = Offset(p.x, p.y),
            size = Size(boxW, boxH),
            style = DrawStroke(width = max(0.4f, s.baseWidth))
        )
    }

    var y = p.y + s.padding
    set.lines.forEachIndexed { i, line ->
        if (line.isNotEmpty()) {
            drawText(
                textMeasurer = measurer,
                text = line,
                topLeft = Offset(p.x + s.padding + set.offsets[i], y),
                style = drawn,
                // Sized to the line rather than left to default. Unsized, the room is taken to be
                // from the text to the far edge of the drawing area - negative for text that starts
                // past that edge, which throws rather than drawing nothing.
                size = Size(set.widths[i] + 4f, max(1f, set.size * s.lineSpacing * 1.6f))
            )
        }
        y += set.size * s.lineSpacing
    }
}

fun DrawScope.drawTableStroke(s: Stroke, measurer: TextMeasurer) {
    drawStroke(s)
    com.inkslate.core.TableCells.labels(s) { text, cell, size ->
        val style = s.textStyle().copy(fontSize = TextUnit(size, TextUnitType.Sp))
        val layout = measurer.measure(text, style, softWrap = false)
        drawText(layout, topLeft = Offset(cell.left + 3f, cell.centerY + size * .34f - layout.firstBaseline))
    }
}
