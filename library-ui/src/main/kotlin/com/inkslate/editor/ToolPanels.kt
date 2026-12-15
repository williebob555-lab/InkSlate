package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkslate.core.*

/** Brush shape, smoothing and opacity. */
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
    Box(Modifier.fillMaxWidth().weight(1f)) {
        if (instead != null) instead(Modifier.fillMaxSize())
        else PagedCells(BrushType.entries.size, 47f * font, 25f * font, "brushes", gapDp = 3f) { i, m ->
            val brush = BrushType.entries[i]
            val on = cfg.brush == brush
            Column(
                m.clip(RoundedCornerShape(8.dp))
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { onEdit(true) { it.selectBrush(brush) } }.semantics { selected = on }.padding(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
            ) {
                // Clipped: the widest brushes would otherwise paint over their own names.
                sample(brush, Modifier.fillMaxWidth(.85f).weight(1f, fill = false).height(24.dp)
                    // On paper, as it will be: black ink on a dark theme's own tile cannot be seen.
                    .clip(RoundedCornerShape(5.dp)).background(Color(0xFFFDFDFB)))
                Text(brush.label, fontSize = 8.5.sp, lineHeight = 11.sp, maxLines = 1, softWrap = false,
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PanelSlider("Smoothing", cfg.smoothing, 0f..1f, when {
            cfg.smoothing < .05f -> "Off"; cfg.smoothing < .35f -> "Light"
            cfg.smoothing < .7f -> "Medium"; else -> "Heavy"
        }, Modifier.weight(1f)) { v -> onEdit(false) { it.smoothing = v } }
        PanelSlider("Opacity", cfg.opacity, .1f..1f, "${(cfg.opacity * 100).toInt()}%", Modifier.weight(1f)) { v ->
            onEdit(true) { it.opacity = v }
        }
    }
}

/**
 * Curated palettes, with the last few colors taken from them.
 *
 * Nothing here touches the row of colors that is always on screen: trying a palette would
 * otherwise shuffle the colors someone reaches for without looking. A color worth having there is
 * added on purpose, with the pin. The full picker is that row's own + button.
 */
@Composable
fun ColorsPanel(
    selected: Int,
    /** The colors already in the always-visible row. */
    mainColors: List<Int>,
    recent: List<Int>,
    onPick: (Int) -> Unit,
    onKeep: (Int) -> Unit,
    config: DesignConfig = DesignConfig.current
) = PanelBody {
    val sets = (if (recent.isEmpty()) emptyList() else listOf("Recent" to recent)) +
        config.colors.palettes.map { p -> p.name to p.colors.map(DesignConfig::argb) }
    val longest = sets.maxOf { it.second.size }
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val keep = selected !in mainColors
    BoxWithConstraints {
        fun rowWidth(n: Int) = n * (SMALLEST_SWATCH_DP + SWATCH_GAP_DP) - SWATCH_GAP_DP
        val labelHeight = 13f * font + 3f
        // Fold long palettes in half when two full strips would crowd the page controls.
        val lines = if (maxHeight.value >= labelHeight + rowWidth(2) &&
            maxWidth.value < 2 * rowWidth(longest) + TURN_DP + 16f) 2 else 1
        val across = (longest + lines - 1) / lines
        PagedCells(
            sets.size, rowWidth(across), labelHeight + rowWidth(lines),
            "palettes", gapDp = 8f, maxColumns = 3, swipe = true, foot = {
                Box(
                    Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (keep) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable(enabled = keep) { onKeep(selected) }
                        .semantics { contentDescription = if (keep) "Keep this color in the main row" else "This color is in the main row" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.PushPin, null, Modifier.size(16.dp), tint = if (keep) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .35f))
                }
            }
        ) { i, m ->
            val (name, colors) = sets[i]
            Column(m.testTag("palette-$name"), verticalArrangement = Arrangement.Center) {
                PanelLabel(name)
                BoxWithConstraints {
                    val size = minOf(config.carousel.swatchSizeDp,
                        (maxWidth.value + SWATCH_GAP_DP) / across - SWATCH_GAP_DP,
                        (maxHeight.value + SWATCH_GAP_DP) / lines - SWATCH_GAP_DP).coerceAtLeast(0f)
                    Column(verticalArrangement = Arrangement.spacedBy(SWATCH_GAP_DP.dp)) {
                        colors.chunked(across).forEach { line ->
                            Row(horizontalArrangement = Arrangement.spacedBy(SWATCH_GAP_DP.dp)) {
                                line.forEach { c -> PanelSwatch(c, c == selected, size, "$name #%06X".format(c and 0xFFFFFF)) { onPick(c) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val SMALLEST_SWATCH_DP = 22f
private const val SWATCH_GAP_DP = 3f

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

@Composable
fun PanelSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String,
                modifier: Modifier = Modifier, onChange: (Float) -> Unit) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PanelLabel(label); PanelLabel(shown)
        }
        Slider(value.coerceIn(range.start, range.endInclusive), onChange, valueRange = range,
            modifier = Modifier.fillMaxWidth().height(24.dp).semantics { contentDescription = label })
    }
}
