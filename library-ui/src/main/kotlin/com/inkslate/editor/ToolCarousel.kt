package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.inkslate.core.AnnotationLayers
import com.inkslate.core.DesignConfig

/** The panels that share the space beside the pen controls. Stored by name, so order is free. */
enum class ToolPanel(val label: String) {
    BRUSH("Brush"), COLORS("Colors"), LAYERS("Layers"), INPUT("Input"),
    /** Desktop only: what the tablet keeps in Settings. */
    VIEW("View"), CLIPBOARD("Clipboard");

    companion object {
        fun named(name: String?): ToolPanel = entries.firstOrNull { it.name == name } ?: BRUSH
    }
}

/** Where the carousel goes: beside the pen controls at [widthDp], or [stacked] under them. */
data class ToolCarouselLayout(val widthDp: Float, val stacked: Boolean)

/**
 * Beside the pen controls while they keep a usable width, otherwise underneath.
 *
 * A short window is the exception: stacking there would leave the tools themselves a sliver, so
 * the panel stays beside them as long as the bare minimum is left.
 */
fun toolCarouselLayout(
    windowWidthDp: Float, windowHeightDp: Float, fontScale: Float = 1f,
    carousel: DesignConfig.Carousel = DesignConfig.current.carousel,
    mixer: DesignConfig.Mixer = DesignConfig.current.mixer,
    includeMixer: Boolean = true
): ToolCarouselLayout {
    val controls = mixer.controlWidthDp * fontScale.coerceAtLeast(1f)
    val extra = controls - mixer.controlWidthDp
    val faders = 3 * (mixer.minimumChannelWidthDp + extra) + 2 * (mixer.channelGapDp + 1f) + 8f
    val desired = (windowWidthDp * carousel.widthFraction)
        .coerceIn(carousel.minimumWidthDp, carousel.maximumWidthDp)
    val width = if (includeMixer) desired.coerceAtLeast(faders + carousel.tabWidthDp + 4f) else desired
    val beside = windowWidthDp - width - 8f
    val short = windowHeightDp < SHORT_WINDOW_DP
    return ToolCarouselLayout(width, stacked = beside < if (short) LEAST_PEN_WIDTH_DP else mixer.minimumPenWidthDp)
}

/** Too short to stack things: a phone on its side. */
const val SHORT_WINDOW_DP = 480f
private const val LEAST_PEN_WIDTH_DP = 220f

/** Height for whichever needs more: a working mixer or the other panels. The tabs take none. */
fun toolCarouselMinimumHeightDp(
    fontScale: Float = 1f,
    carousel: DesignConfig.Carousel = DesignConfig.current.carousel,
    mixer: DesignConfig.Mixer = DesignConfig.current.mixer,
    includeMixer: Boolean = true
): Float {
    val scale = fontScale.coerceAtLeast(1f)
    if (!includeMixer) return carousel.contentHeightDp * scale + 8f
    val faders = maxOf((mixer.visibilityHeightDp + 2 * mixer.actionHeightDp) * scale, mixer.minimumFaderHeightDp) + 8f
    return maxOf(faders, carousel.contentHeightDp * scale) + 8f
}

/** What the Layers tab warns about while another panel is in front. */
data class LayerBadge(val layer: Int, val writingHidden: Boolean, val description: String)

/**
 * A badge when writing would not go where it usually does, or would not be seen.
 *
 * Layers two and three start out hidden, so a hidden layer by itself is the normal state and says
 * nothing; what matters is the layer being written on, and layer one having been put away.
 */
fun layerBadge(visibleMask: Int, recordingMask: Int, opacities: List<Float>): LayerBadge? {
    fun shown(index: Int) = visibleMask and (1 shl index) != 0 && opacities.getOrElse(index) { 1f } > 0f
    val layer = AnnotationLayers.recordingLayer(recordingMask)
    val index = Integer.numberOfTrailingZeros(layer)
    return when {
        !shown(index) -> LayerBadge(layer, true, "Writing on layer ${index + 1}, which is hidden")
        index != 0 -> LayerBadge(layer, false, "Writing on layer ${index + 1}")
        else -> null
    }
}

/**
 * Notebook pages whose tabs stand on the panel's top edge, out over the document, so they take no
 * room in the toolbar and the page shows on either side of them. The open one and the outline round
 * the panel are one shape in its color. Only a tab changes the page.
 *
 * Whoever lays this out puts its top on the toolbar's own top edge, and outside anything that clips.
 *
 * [selected] is only ever changed by the person, never by picking a tool, so the panel someone
 * left open is the one they come back to.
 */
@Composable
fun ToolCarousel(
    panels: List<ToolPanel>,
    selected: ToolPanel,
    onSelect: (ToolPanel) -> Unit,
    modifier: Modifier = Modifier,
    layers: LayerBadge? = null,
    config: DesignConfig.Carousel = DesignConfig.current.carousel,
    content: @Composable (ToolPanel) -> Unit
) {
    val current = panels.indexOf(selected).coerceAtLeast(0)
    // Keeps what a page was showing, such as which palettes, while another is in front.
    val kept = rememberSaveableStateHolder()
    val tints = panels.map { Color(DesignConfig.argb(config.tabColor(it.ordinal))) }
    val panel = panels[current]
    BoxWithConstraints(modifier.testTag("tool-carousel")) {
        val room = maxWidth.value - 2 * TABS_INSET_DP
        Surface(
            Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp),
            border = androidx.compose.foundation.BorderStroke(OUTLINE_DP.dp, tints[current])
        ) {
            Box(Modifier.fillMaxSize().padding(OUTLINE_DP.dp).testTag("tool-panel-${panel.name.lowercase()}")) {
                kept.SaveableStateProvider(panel.name) { content(panel) }
            }
        }
        PanelTabs(panels, current, tints, layers, config, room, onSelect)
    }
}

private const val OUTLINE_DP = 2f
/** Clear of the panel's rounded corner. */
private const val TABS_INSET_DP = 10f
private val TAB_TEXT = TextStyle(color = Color(0xFF1B1F24), fontSize = 12.sp, fontWeight = FontWeight.Medium)

/**
 * How wide each tab is: its name and an even margin, the margin giving way before any name does.
 * Only past that do they all shrink together, and their names with them.
 */
fun toolTabWidths(names: List<Float>, room: Float, least: Float = 0f): List<Float> {
    val margin = ((room - names.sum()) / names.size / 2f).coerceIn(4f, 11f)
    val wide = names.map { maxOf(it + 2 * margin, least) }
    val over = wide.sum() / room
    return if (over > 1f) wide.map { it / over } else wide
}

@Composable
private fun PanelTabs(
    panels: List<ToolPanel>, current: Int, tints: List<Color>, layers: LayerBadge?,
    config: DesignConfig.Carousel, room: Float, onSelect: (ToolPanel) -> Unit
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Measured at the open tab's weight, so opening one moves none of them.
    val names = remember(panels, measurer, density, layers != null) {
        panels.map { with(density) { measurer.measure(it.label, TAB_TEXT.copy(fontWeight = FontWeight.Bold), maxLines = 1).size.width.toDp().value } +
            if (it == ToolPanel.LAYERS && layers != null) 12f else 0f }
    }
    val widths = toolTabWidths(names, room, config.tabWidthDp)
    val tall = config.tabHeightDp * density.fontScale.coerceAtLeast(1f)
    DisposableEffect(Unit) { onDispose { ToolTabs.bounds = Rect.Zero } }
    var corner by remember { mutableStateOf(Offset.Zero) }
    Row(Modifier.onGloballyPositioned { corner = it.positionInWindow() }.padding(start = TABS_INSET_DP.dp)
        // Above its own place and taking none: the toolbar is no taller for it.
        .layout { measurable, limits ->
            val row = measurable.measure(limits.copy(minHeight = 0))
            layout(row.width, 0) {
                // On the left, unless the page island has no room beside them there. It goes above
                // them then, and they go to the right under it, so the two make one corner.
                val inset = TABS_INSET_DP.dp.toPx()
                val left = Rect(corner.x + inset, corner.y - row.height, corner.x + inset + row.width, corner.y)
                val x = if (besideTabs(left, ToolTabs.island, BESIDE_DP.dp.toPx()) == false) room.dp.roundToPx() - row.width else 0
                row.place(x.coerceAtLeast(0), OUTLINE_DP.dp.roundToPx() - row.height)
            }
        }
        .onGloballyPositioned { ToolTabs.bounds = it.boundsInWindow() }
        .testTag("tool-tabs"), verticalAlignment = Alignment.Bottom) {
        panels.forEachIndexed { index, panel ->
            PanelTab(panel, tints[index], index == current, if (panel == ToolPanel.LAYERS) layers else null,
                Modifier.size(widths[index].dp, tall.dp).zIndex(if (index == current) 1f else 0f)) { onSelect(panel) }
        }
    }
}

@Composable
private fun PanelTab(panel: ToolPanel, tint: Color, selected: Boolean, badge: LayerBadge?, modifier: Modifier, onClick: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val rim = lerp(tint, Color.Black, .4f)
    Box(modifier.padding(horizontal = 1.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).clickable(onClick = onClick)
        .semantics {
            role = Role.Tab; this.selected = selected
            contentDescription = panel.label + (badge?.let { ". " + it.description } ?: "")
        }
        .drawBehind {
            // The open one is full height and runs down into the panel's outline; the others stand
            // a little lower, on top of it.
            val top = if (selected) 0f else 4.dp.toPx()
            val foot = size.height - if (selected) 0f else OUTLINE_DP.dp.toPx()
            val corner = CornerRadius(8.dp.toPx())
            fun shape(inset: Float) = Path().apply {
                addRoundRect(RoundRect(inset, top + inset, size.width - inset, foot,
                    topLeftCornerRadius = corner, topRightCornerRadius = corner))
            }
            if (!selected) drawPath(shape(0f), rim)
            drawPath(shape(if (selected) 0f else 1.dp.toPx()), if (selected) tint else lerp(tint, Color.White, .25f))
            val style = if (selected) TAB_TEXT.copy(fontWeight = FontWeight.Bold) else TAB_TEXT
            val space = size.width - 6.dp.toPx() - if (badge != null) 12.dp.toPx() else 0f
            val natural = measurer.measure(panel.label, style, softWrap = false, maxLines = 1)
            val text = if (natural.size.width <= space) natural
                else measurer.measure(panel.label, style.copy(fontSize = style.fontSize * (space / natural.size.width)), softWrap = false, maxLines = 1)
            drawText(text, topLeft = Offset((size.width - text.size.width - if (badge != null) 12.dp.toPx() else 0f) / 2f,
                (top + foot - text.size.height) / 2f))
        }) {
        if (badge != null) Box(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { LayerMark(badge) }
    }
}

/** Where the tabs stand over the document just now, for whatever else floats there to keep clear of. */
object ToolTabs {
    var bounds by mutableStateOf(Rect.Zero)
        internal set
    /** Where the page island would be with no tabs, or empty when there is none. */
    internal var island by mutableStateOf(Rect.Zero)
    /** How much [aboveToolTabs] has taken off the bottom of its layer, in pixels. */
    internal var lifted by mutableStateOf(0f)
}

private const val BESIDE_DP = 8f

/** Whether [island] fits beside [tabs] with [gap] between; null when it is nowhere near their height. */
internal fun besideTabs(tabs: Rect, island: Rect, gap: Float): Boolean? = when {
    tabs.isEmpty || island.isEmpty || island.bottom <= tabs.top || island.top >= tabs.bottom -> null
    else -> island.left >= tabs.right + gap || island.right <= tabs.left - gap
}

/**
 * The page island, which shares the tabs' edge of the document: level with them where it fits beside
 * them, otherwise above them, with the tabs moved over to stand under it.
 */
@Composable
fun Modifier.withToolTabs(): Modifier {
    DisposableEffect(Unit) { onDispose { ToolTabs.island = Rect.Zero } }
    return onGloballyPositioned { ToolTabs.island = it.boundsInWindow() }.offset {
        val tabs = ToolTabs.bounds
        val own = ToolTabs.island
        IntOffset(0, when (besideTabs(tabs, own, BESIDE_DP.dp.toPx())) {
            null -> 0
            // Middle to middle, but never down over the toolbar.
            true -> minOf(tabs.center.y - own.center.y, tabs.bottom - OUTLINE_DP.dp.toPx() - own.bottom).toInt()
            false -> (tabs.top - own.bottom).toInt() - 4.dp.roundToPx()
        })
    }
}

/** Lifts a small floating control above the tabs, only where it would otherwise be under them. */
@Composable
fun Modifier.clearOfToolTabs(): Modifier {
    var own by remember { mutableStateOf(Rect.Zero) }
    return onGloballyPositioned { own = it.boundsInWindow() }.offset {
        val tabs = ToolTabs.bounds
        IntOffset(0, if (!tabs.isEmpty && tabs.overlaps(own)) (tabs.top - own.bottom).toInt() - 4.dp.roundToPx() else 0)
    }
}

/**
 * Ends a layer of floating controls where the tabs begin, if they stand over it. Where that would
 * leave it next to no height, a phone on its side, the layer keeps to the left of them instead.
 */
@Composable
fun Modifier.aboveToolTabs(): Modifier {
    var own by remember { mutableStateOf(Rect.Zero) }
    val tabs = ToolTabs.bounds
    val density = LocalDensity.current
    val under = !tabs.isEmpty && tabs.overlaps(own)
    val aside = under && tabs.top - own.top < with(density) { LEAST_LAYER_DP.dp.toPx() }
    val lost = (if (under && !aside) own.bottom - tabs.top else 0f).coerceAtLeast(0f)
    SideEffect { ToolTabs.lifted = lost }
    return onGloballyPositioned { own = it.boundsInWindow() }.padding(
        bottom = with(density) { lost.toDp() },
        end = with(density) { (if (aside) own.right - tabs.left else 0f).coerceAtLeast(0f).toDp() })
}

private const val LEAST_LAYER_DP = 160f

/** For something in an [aboveToolTabs] layer: down to the toolbar after all, where no tab is in its way. */
@Composable
fun Modifier.pastToolTabs(): Modifier {
    var own by remember { mutableStateOf(Rect.Zero) }
    val clear = !own.isEmpty && (own.right <= ToolTabs.bounds.left || own.left >= ToolTabs.bounds.right)
    val more = if (clear) ToolTabs.lifted.toInt() else 0
    return onGloballyPositioned { own = it.boundsInWindow() }.layout { measurable, limits ->
        val placed = measurable.measure(limits.copy(minHeight = limits.minHeight + more, maxHeight = limits.maxHeight + more))
        layout(placed.width, placed.height - more) { placed.place(0, 0) }
    }
}

/** The layer's own number and color; red when what is written there would not be seen. */
@Composable
private fun LayerMark(badge: LayerBadge) {
    val fill = if (badge.writingHidden) MaterialTheme.colorScheme.error else Color(AnnotationLayers.colour(badge.layer))
    Box(Modifier.defaultMinSize(minWidth = 11.dp).clip(RoundedCornerShape(5.dp)).background(fill).padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center) {
        Text((Integer.numberOfTrailingZeros(badge.layer) + 1).toString() + if (badge.writingHidden) "!" else "",
            fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold,
            color = if (badge.writingHidden) MaterialTheme.colorScheme.onError else readableOn(fill))
    }
}

internal fun readableOn(color: Color): Color =
    if (.299f * color.red + .587f * color.green + .114f * color.blue > .58f) Color.Black else Color.White

/** The space inside a page. Nothing in it scrolls: what does not fit goes on a further page. */
@Composable
fun PanelBody(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
}
