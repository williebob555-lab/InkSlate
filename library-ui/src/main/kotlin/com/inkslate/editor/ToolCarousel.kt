package com.inkslate.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.inkslate.core.AnnotationLayers
import com.inkslate.core.DesignConfig

/** The panels that share the space beside the pen controls. Stored by name, so order is free. */
enum class ToolPanel(val label: String) {
    BRUSH("Brush"), COLORS("Colors"), LAYERS("Layers"), INPUT("Input"),
    /** Desktop only: what the tablet keeps in Settings. */
    VIEW("View");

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
    mixer: DesignConfig.Mixer = DesignConfig.current.mixer
): ToolCarouselLayout {
    val controls = mixer.controlWidthDp * fontScale.coerceAtLeast(1f)
    val extra = controls - mixer.controlWidthDp
    val faders = 3 * (mixer.minimumChannelWidthDp + extra) + 2 * (mixer.channelGapDp + 1f) + 8f
    val width = (windowWidthDp * carousel.widthFraction)
        .coerceIn(carousel.minimumWidthDp, carousel.maximumWidthDp).coerceAtLeast(faders + carousel.tabWidthDp + 4f)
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
    mixer: DesignConfig.Mixer = DesignConfig.current.mixer
): Float {
    val scale = fontScale.coerceAtLeast(1f)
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
 * Notebook pages with divider tabs down the right edge, which cost a little width and no height.
 * Tabs are the sure way round; a sideways swipe on the page works too.
 *
 * [selected] is only ever changed by the person, never by picking a tool, so the panel someone
 * left open is the one they come back to.
 */
@OptIn(ExperimentalFoundationApi::class)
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
    val pager = rememberPagerState(initialPage = current) { panels.size }
    val select by rememberUpdatedState(onSelect)
    val now by rememberUpdatedState(current)
    LaunchedEffect(current) { if (pager.currentPage != current || pager.isScrollInProgress) pager.animateScrollToPage(current) }
    LaunchedEffect(pager, panels) {
        snapshotFlow { pager.settledPage }.collect { if (it != now && it in panels.indices) select(panels[it]) }
    }
    // A divider page and its tabs: the open page takes the color of the tab that belongs to it.
    val tints = panels.map { Color(DesignConfig.argb(config.tabColors[it.ordinal])) }
    Row(modifier.testTag("tool-carousel")) {
        Surface(
            Modifier.weight(1f).fillMaxHeight().zIndex(20f), color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 4.dp, bottomEnd = 4.dp),
            border = androidx.compose.foundation.BorderStroke(1.5.dp, tints[current])
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize().padding(1.5.dp).testTag("tool-pager"), beyondViewportPageCount = 0,
                key = { panels[it].name }) { page ->
                Box(Modifier.fillMaxSize().testTag("tool-panel-${panels[page].name.lowercase()}")) { content(panels[page]) }
            }
        }
        Column(Modifier.width(config.tabWidthDp.dp).fillMaxHeight()) {
            panels.forEachIndexed { index, panel ->
                DividerTab(panel, tints[index], index == current, if (panel == ToolPanel.LAYERS) layers else null,
                    Modifier.weight(1f).fillMaxWidth().zIndex(if (index == current) 10f else (panels.size - index).toFloat())) { select(panel) }
            }
        }
    }
}

/**
 * One tab on the page's edge, its name running down it.
 *
 * Tabs reach a little over their neighbors like a stack of dividers, the open one in front and
 * further out. Only the drawing overlaps; each is touched over its own height.
 */
@Composable
private fun DividerTab(panel: ToolPanel, tint: Color, selected: Boolean, badge: LayerBadge?, modifier: Modifier, onClick: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val edge = MaterialTheme.colorScheme.surface
    val fill = if (selected) tint else lerp(tint, edge, .30f)
    val rim = lerp(tint, Color.Black, .35f).copy(alpha = if (selected) .9f else .55f)
    Box(modifier.clickable(onClick = onClick)
        .semantics {
            role = Role.Tab; this.selected = selected
            contentDescription = panel.label + (badge?.let { ". " + it.description } ?: "")
        }
        .drawBehind {
            val over = 2.dp.toPx()
            val out = size.width - if (selected) 0f else 4.dp.toPx()
            val corner = CornerRadius(5.dp.toPx())
            fun tab(inset: Float) = Path().apply {
                addRoundRect(RoundRect(-2.dp.toPx(), -over + inset, out - inset, size.height + over - inset,
                    topRightCornerRadius = corner, bottomRightCornerRadius = corner))
            }
            drawPath(tab(0f), rim)
            drawPath(tab(1.dp.toPx()), fill)
            // The paper label slid into the tab, and the name on it, as large as the tab allows.
            val style = TextStyle(color = Color(0xFF1B1F24), fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
            fun measured(at: TextStyle) = measurer.measure(panel.label, at, softWrap = false, maxLines = 1)
            val natural = measured(style)
            val scale = minOf(1f, (size.height - 3.dp.toPx()) / natural.size.width)
            val text = if (scale < 1f) measured(style.copy(fontSize = style.fontSize * scale)) else natural
            val paper = minOf(text.size.height + 1.dp.toPx(), out - 4.dp.toPx())
            val middle = Offset(out / 2f, size.height / 2f)
            drawRoundRect(Color.White.copy(alpha = if (selected) .75f else .5f), Offset(middle.x - paper / 2f, 1.dp.toPx()),
                Size(paper, size.height - 2.dp.toPx()), CornerRadius(3.dp.toPx()))
            rotate(90f, middle) { drawText(text, topLeft = middle - Offset(text.size.width / 2f, text.size.height / 2f)) }
        }) {
        if (badge != null) Box(Modifier.align(Alignment.TopEnd)) { LayerMark(badge) }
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
