package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.inkslate.core.DesignConfig

private const val SWATCH_GAP = 3f
private const val SMALLEST_SWATCH = 22f
private const val HEADER_DP = 22f
/** Space between swatches, as a share of one, once they are large enough for it. */
private const val SWATCH_SPACING = .2f

/**
 * The palette to show beside the recent colors: the one [color] belongs to.
 *
 * A color can be in several, so the palette last picked from wins while it fits. One that is in
 * none - a custom color, or one from the everyday bar - leaves the last palette where it was.
 */
fun paletteFor(color: Int, last: String?, palettes: List<DesignConfig.NamedPalette>): DesignConfig.NamedPalette {
    fun DesignConfig.NamedPalette.has() = colors.any { DesignConfig.argb(it) == color }
    val before = palettes.firstOrNull { it.name == last }
    return before?.takeIf { it.has() } ?: palettes.firstOrNull { it.has() } ?: before ?: palettes.first()
}

/**
 * Recent colors with the current palette, then the custom colors, then every curated palette.
 *
 * None of it touches the bar of everyday colors, which never changes. Custom colors take as many
 * pages as they need, and are only ever added or removed on purpose: with the pin, for the color
 * in hand, or with the add and delete buttons on their own pages.
 */
@Composable
fun ColorsPanel(
    selected: Int,
    recent: List<Int>,
    custom: List<Int>,
    lastPalette: String?,
    /** The palette it came from, or null when it did not come from one. */
    onPick: (color: Int, palette: String?) -> Unit,
    onAddCustom: (Int) -> Unit,
    onDeleteCustom: (Int) -> Unit,
    /** Opens the full picker; what is chosen there becomes a custom color. */
    onNewCustom: () -> Unit,
    config: DesignConfig = DesignConfig.current
) = PanelBody {
    val palettes = config.colors.palettes
    val font = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val longest = palettes.maxOf { it.colors.size }
    val label = 13f * font + 3f
    fun wide(n: Int) = n * (SMALLEST_SWATCH + SWATCH_GAP) - SWATCH_GAP

    BoxWithConstraints {
        val space = maxWidth.value - TURN_DP - 8f
        // Long palettes fold in half when two full strips would not fit side by side.
        val lines = if (maxHeight.value >= label + wide(2) && space < 2 * wide(longest) + 8f) 2 else 1
        val across = (longest + lines - 1) / lines
        val columns = fitting(space, wide(across), 8f).coerceIn(1, 3)
        val rows = fitting(maxHeight.value, label + wide(lines), 4f)

        val swatch = config.carousel.swatchSizeDp
        val perLine = fitting(space, swatch, SWATCH_GAP)
        val customPerPage = perLine * fitting(maxHeight.value - HEADER_DP * font - 3f, swatch, SWATCH_GAP)
        val customPages = ((custom.size + customPerPage - 1) / customPerPage).coerceAtLeast(1)
        val palettePages = (palettes.size + columns * rows - 1) / (columns * rows)
        val pages = 1 + customPages + palettePages

        // Held as a section and a page within it, so adding a custom color does not slide the
        // palettes out from under someone looking at them.
        var section by rememberSaveable { mutableStateOf(0) }
        var within by rememberSaveable { mutableStateOf(0) }
        val starts = listOf(0, 1, 1 + customPages)
        val sizes = listOf(1, customPages, palettePages)
        val page = starts[section] + within.coerceIn(0, sizes[section] - 1)
        fun show(target: Int) {
            section = starts.indexOfLast { it <= target }
            within = target - starts[section]
        }

        PagedFrame(page, pages, "color pages", ::show, foot = { PinButton(selected, selected in custom, onAddCustom, onDeleteCustom) }) {
            when (section) {
                0 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val current = paletteFor(selected, lastPalette, palettes)
                    Swatches("Recent", recent, selected, across, lines, swatch, Modifier.weight(1f)) { onPick(it, null) }
                    Swatches(current.name, current.colors.map(DesignConfig::argb), selected, across, lines, swatch, Modifier.weight(1f)) {
                        onPick(it, current.name)
                    }
                }
                1 -> CustomPage(
                    custom.drop((page - 1) * customPerPage).take(customPerPage), custom.isEmpty(), selected, perLine, swatch,
                    { onPick(it, null) }, onDeleteCustom, onNewCustom
                )
                else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val shown = palettes.drop((page - starts[2]) * columns * rows).take(columns * rows).chunked(columns)
                    shown.forEach { line ->
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            line.forEach { p ->
                                Swatches(p.name, p.colors.map(DesignConfig::argb), selected, across, lines, swatch, Modifier.weight(1f)) {
                                    onPick(it, p.name)
                                }
                            }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    repeat(rows - shown.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun Swatches(
    name: String, colors: List<Int>, selected: Int, across: Int, lines: Int, largest: Float,
    modifier: Modifier, onPick: (Int) -> Unit
) {
    // The colors fill their room, as large as it allows up to [largest], and sit in the middle of
    // it with their name just above them, rather than in its top corner.
    val labelDp = 14f * LocalDensity.current.fontScale.coerceAtLeast(1f) + 3f
    BoxWithConstraints(modifier.fillMaxHeight().testTag("palette-$name"), contentAlignment = Alignment.Center) {
        if (colors.isEmpty()) Column(Modifier.fillMaxSize()) {
            PanelLabel(name)
            PanelLabel("None yet", Modifier.padding(top = 6.dp))
        } else {
            val grid = swatchGrid(colors.size, maxWidth.value, maxHeight.value - labelDp, largest)
            val block = grid.across * grid.size + (grid.across - 1) * grid.gap
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                PanelLabel(name, Modifier.width(block.dp).height((labelDp - 3f).dp))
                SwatchLines(colors, selected, grid.across, grid.size, { c -> "$name #%06X".format(c and 0xFFFFFF) }, onPick,
                    gap = grid.gap)
            }
        }
    }
}

/** How a palette's swatches are laid out in the room it has: [across] a line, each [size] apart by [gap]. */
data class SwatchGrid(val across: Int, val lines: Int, val size: Float, val gap: Float)

/**
 * The arrangement of [count] swatches that makes them largest in [width] x [height], up to
 * [largest]. Their spacing grows with them, a fifth of a swatch, never under the old gap. Fewer
 * lines win a tie, so a short palette stays one row.
 */
fun swatchGrid(count: Int, width: Float, height: Float, largest: Float): SwatchGrid {
    var best = SwatchGrid(count.coerceAtLeast(1), 1, 0f, SWATCH_GAP)
    for (lines in 1..minOf(3, count.coerceAtLeast(1))) {
        val across = (count + lines - 1) / lines
        fun fit(room: Float, n: Int): Float {
            val spaced = room / (n + SWATCH_SPACING * (n - 1))
            return if (spaced * SWATCH_SPACING >= SWATCH_GAP) spaced else (room - SWATCH_GAP * (n - 1)) / n
        }
        val size = minOf(largest, fit(width, across), fit(height, lines)).coerceAtLeast(0f)
        if (size > best.size + .5f) best = SwatchGrid(across, lines, size, maxOf(SWATCH_GAP, size * SWATCH_SPACING))
    }
    return best
}

@Composable
private fun SwatchLines(colors: List<Int>, selected: Int, across: Int, size: Float, describe: (Int) -> String,
                        onPick: (Int) -> Unit, mark: (@Composable BoxScope.() -> Unit)? = null, gap: Float = SWATCH_GAP) {
    Column(verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        colors.chunked(across).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                line.forEach { c ->
                    Box {
                        PanelSwatch(c, c == selected, size, describe(c)) { onPick(c) }
                        mark?.invoke(this)
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomPage(
    colors: List<Int>, none: Boolean, selected: Int, perLine: Int, swatch: Float,
    onPick: (Int) -> Unit, onDelete: (Int) -> Unit, onNew: () -> Unit
) {
    // Not kept: coming back to find taps still deleting things would be a nasty surprise.
    var deleting by remember { mutableStateOf(false) }
    if (none) deleting = false
    Column(Modifier.fillMaxSize().testTag("custom-colors"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelLabel(if (deleting) "Tap a color to delete it" else "Custom", Modifier.weight(1f))
            if (!deleting) HeaderButton("Add", "Add a custom color", Icons.Default.Add, onNew)
            if (!none) HeaderButton(if (deleting) "Done" else "Delete", if (deleting) "Finish deleting" else "Delete custom colors",
                if (deleting) Icons.Default.Check else Icons.Default.DeleteOutline) { deleting = !deleting }
        }
        if (none) PanelLabel("Colors you add, or pin, are kept here.", Modifier.padding(top = 6.dp))
        else SwatchLines(
            colors, if (deleting) 0 else selected, perLine, swatch,
            { c -> (if (deleting) "Delete custom #%06X" else "Custom #%06X").format(c and 0xFFFFFF) },
            { if (deleting) onDelete(it) else onPick(it) },
            if (!deleting) null else ({
                Box(Modifier.align(Alignment.TopEnd).size(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, null, Modifier.size(9.dp), tint = MaterialTheme.colorScheme.onError)
                }
            })
        )
    }
}

@Composable
private fun HeaderButton(label: String, description: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick).semantics { contentDescription = description }
            .heightIn(min = HEADER_DP.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        PanelLabel(label)
    }
}

/** Filled while the color in hand is one of the custom ones; tapping puts it in or takes it out. */
@Composable
private fun PinButton(selected: Int, pinned: Boolean, onAdd: (Int) -> Unit, onRemove: (Int) -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(8.dp))
            .background(if (pinned) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (pinned) 0f else .5f), RoundedCornerShape(8.dp))
            .clickable { if (pinned) onRemove(selected) else onAdd(selected) }
            .semantics { contentDescription = if (pinned) "Remove this color from Custom" else "Add this color to Custom" },
        contentAlignment = Alignment.Center
    ) {
        Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, null, Modifier.size(16.dp),
            tint = if (pinned) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
