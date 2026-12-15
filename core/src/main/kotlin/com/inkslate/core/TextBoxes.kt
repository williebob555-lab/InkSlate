package com.inkslate.core

/** How small a text box may be dragged: room for a word or so, and for a line. */
const val MIN_TEXT_BOX = 36f
const val MIN_TEXT_BOX_HEIGHT = 14f

/**
 * A text box with one corner dragged to [toX], [toY] while the opposite one, at [anchorX] and
 * [anchorY], stays put.
 *
 * The words keep their size and are set again in the new box, by its [TextFit]. Scaling them,
 * which is what resizing does to a drawing, made a text box the one kind of box that could not
 * simply be made wider.
 */
fun Stroke.withTextFrame(anchorX: Float, anchorY: Float, toX: Float, toY: Float): Stroke {
    val corner = points.firstOrNull() ?: return this
    val w = kotlin.math.abs(toX - anchorX).coerceAtLeast(MIN_TEXT_BOX)
    val h = kotlin.math.abs(toY - anchorY).coerceAtLeast(MIN_TEXT_BOX_HEIGHT)
    return copy(
        points = listOf(corner.copy(
            x = if (toX < anchorX) anchorX - w else anchorX,
            y = if (toY < anchorY) anchorY - h else anchorY
        )),
        boxWidth = w, boxHeight = h
    )
}

/**
 * Text already set, kept so a page of text boxes is not measured again for every frame.
 *
 * By id, and only while the stroke is the very same object: strokes are never changed in place,
 * so a different object is an edit and a fresh measurement. One of these belongs to one font
 * engine - the widths in it are that engine's.
 */
class TextSettings(private val limit: Int = 128) {
    private val kept = object : LinkedHashMap<String, Pair<Stroke, TextSetting>>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Stroke, TextSetting>>) = size > limit
    }

    @Synchronized
    fun of(stroke: Stroke, measure: (String) -> Float): TextSetting {
        kept[stroke.id]?.let { (was, set) -> if (was === stroke) return set }
        return stroke.setText(measure).also { kept[stroke.id] = stroke to it }
    }
}
