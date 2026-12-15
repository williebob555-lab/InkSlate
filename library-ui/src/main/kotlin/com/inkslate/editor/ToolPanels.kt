package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkslate.core.*
import kotlin.math.roundToInt

/**
 * Brushes two high on the left, with smoothing and opacity as faders on the right.
 *
 * Standing the sliders up, like the layer mixer's, gives the brushes the whole height: a sample has
 * to be big enough to judge and its name big enough to read.
 */
@Composable
fun BrushPanel(
    cfg: ToolSnapshot,
    onEdit: (forgetPreset: Boolean, (ToolConfig) -> Unit) -> Unit,
    /** Stands in for the brushes while a tool that uses none of them is in hand. */
    instead: (@Composable (Modifier) -> Unit)? = null,
    /** Draws a sample with the platform's own renderer, so it cannot promise what the page won't. */
    sample: @Composable (BrushType, Modifier) -> Unit
) = PanelBody {
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            // Two high in the ordinary toolbar. One tall enough for a third row shows them all at
            // once instead of over several pages.
            val rows = if (maxHeight.value >= 150f * font) 3 else 2
            if (instead != null) instead(Modifier.fillMaxSize())
            else PagedCells(
                BrushType.entries.size, 52f * font, (maxHeight.value - 4f * (rows - 1)) / rows, "brushes", gapDp = 4f
            ) { i, m -> BrushTile(BrushType.entries[i], cfg.brush, m, sample) { b -> onEdit(true) { it.selectBrush(b) } } }
        }
        PanelFader("Smooth", "Smoothing", cfg.smoothing, 0f..1f, when {
            cfg.smoothing < .05f -> "Off"; cfg.smoothing < .35f -> "Light"
            cfg.smoothing < .7f -> "Medium"; else -> "Heavy"
        }) { v -> onEdit(false) { it.smoothing = v } }
        PanelFader("Opacity", "Opacity", cfg.opacity, .1f..1f, "${(cfg.opacity * 100).roundToInt()}%") { v ->
            onEdit(true) { it.opacity = v }
        }
    }
}

@Composable
private fun BrushTile(
    brush: BrushType, current: BrushType, modifier: Modifier,
    sample: @Composable (BrushType, Modifier) -> Unit, onClick: (BrushType) -> Unit
) {
    val on = current == brush
    BoxWithConstraints(
        modifier.clip(RoundedCornerShape(8.dp))
            .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onClick(brush) }.semantics { selected = on }
    ) {
        // As large as the longest name allows, and the same on every tile.
        val longest = BrushType.entries.maxOf { it.label.length }
        val size = (maxWidth.value / (longest * .56f) / LocalDensity.current.fontScale).coerceIn(8.5f, 11.5f)
        Column(Modifier.fillMaxSize().padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // On paper, as it will be: black ink on a dark theme's own tile cannot be seen. Clipped,
            // because the widest brushes would otherwise paint over their own names.
            sample(brush, Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(6.dp)).background(Color(0xFFFDFDFB)))
            Text(brush.label, fontSize = size.sp, lineHeight = (size + 2.5f).sp, maxLines = 1, softWrap = false,
                color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A setting as a fader: its name above, where it stands below. */
@Composable
private fun PanelFader(label: String, description: String, value: Float, range: ClosedFloatingPointRange<Float>,
                       shown: String, onChange: (Float) -> Unit) {
    val span = range.endInclusive - range.start
    Column(Modifier.width(48.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        FaderLabel(label)
        Fader((value - range.start) / span, MaterialTheme.colorScheme.primary, description,
            { onChange(range.start + it * span) }, {}, Modifier.fillMaxWidth().weight(1f))
        FaderLabel(shown)
    }
}

/** Always whole: the words here are short and few, and half of "Medium" is no help. */
@Composable
private fun FaderLabel(text: String) = Text(text, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, softWrap = false,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

/** One setting as a button: a switch that says On or Off, a choice that says which, or an action. */
class PanelCell(val label: String, val value: String, val on: Boolean = false, val onClick: () -> Unit)

/** How the pen, finger and selection behave, with the ruler's actions first while it is out. */
@Composable
fun InputPanel(
    lasso: Boolean, onLasso: (Boolean) -> Unit,
    autoSwitch: Boolean, onAutoSwitch: () -> Unit,
    pressure: Boolean, onPressure: () -> Unit, onPressureCurve: () -> Unit,
    snapText: Boolean, onSnapText: () -> Unit,
    snapShapes: Boolean, onSnapShapes: () -> Unit,
    rulerVisible: Boolean, onSnapRuler: () -> Unit, onRotateRuler: (Float) -> Unit, onResetRuler: () -> Unit
) {
    fun onOff(on: Boolean) = if (on) "On" else "Off"
    CellPanel("input settings", buildList {
        if (rulerVisible) {
            add(PanelCell("Ruler", "Snap to 15°", onClick = onSnapRuler))
            add(PanelCell("Ruler", "Turn 15°") { onRotateRuler(15f) })
            add(PanelCell("Ruler", "Turn 90°") { onRotateRuler(90f) })
            add(PanelCell("Ruler", "Recenter", onClick = onResetRuler))
        }
        add(PanelCell("Select by", if (lasso) "Lasso" else "Box", lasso) { onLasso(!lasso) })
        add(PanelCell("Auto pen/finger", onOff(autoSwitch), autoSwitch, onAutoSwitch))
        add(PanelCell("Pressure", onOff(pressure), pressure, onPressure))
        add(PanelCell("Pressure curve", "Edit…", onClick = onPressureCurve))
        add(PanelCell("Marker to text", onOff(snapText), snapText, onSnapText))
        add(PanelCell("Snap shapes", onOff(snapShapes), snapShapes, onSnapShapes))
    })
}

@Composable
fun CellPanel(label: String, cells: List<PanelCell>) = PanelBody {
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    PagedCells(cells.size, 84f * font, 28f * font, label) { i, m ->
        val cell = cells[i]
        val ink = if (cell.on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        Column(
            m.clip(RoundedCornerShape(9.dp))
                .background(if (cell.on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = cell.onClick).padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Text(cell.label, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ink)
            Text(cell.value, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, color = ink.copy(alpha = .8f))
        }
    }
}

// ---- pieces ------------------------------------------------------------------

@Composable
fun PanelLabel(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontSize = 10.5.sp, lineHeight = 13.sp,
    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The slot keeps one size whether or not it is chosen, so choosing never moves its neighbors. */
@Composable
fun PanelSwatch(color: Int, selected: Boolean, sizeDp: Float, description: String, onClick: () -> Unit) {
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).clickable(onClick = onClick)
        .semantics { contentDescription = description; this.selected = selected }
        .border(if (selected) 2.5.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
        .padding(if (selected) 4.5.dp else 1.dp)
        .clip(CircleShape).background(Color(color))
        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .6f), CircleShape))
}
