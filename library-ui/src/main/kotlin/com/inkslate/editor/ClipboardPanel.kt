package com.inkslate.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.inkslate.core.Stroke
import kotlin.math.roundToInt

/** Window pixels are the common coordinate system of the toolbar and the split panes. */
class ClipboardTray(val draw: DrawScope.(Stroke) -> Unit) {
    var open by mutableStateOf(false)
    internal var bounds = Rect.Zero
    var receiving by mutableStateOf(false)
    internal var drag by mutableStateOf<Pair<InkClip, Offset>?>(null)
    internal val targets = mutableSetOf<ClipboardTarget>()

    fun contains(point: Offset) = open && bounds.contains(point)
    internal fun drop(clip: InkClip, at: Offset) {
        val target = targets.firstOrNull { it.bounds.contains(at) } ?: return
        target.paste(clip, at - target.origin)
    }
}

internal class ClipboardTarget(val paste: (InkClip, Offset) -> Unit) {
    var bounds = Rect.Zero
    var origin = Offset.Zero
}

@Composable
private fun Thumbnail(tray: ClipboardTray, clip: InkClip, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(Color.White).padding(6.dp)) {
        val box = clip.bounds
        val padding = clip.strokes.maxOf { it.baseWidth }.coerceAtLeast(1f)
        val fit = minOf(size.width / (box.width + padding), size.height / (box.height + padding), 5f)
        translate(center.x, center.y) {
            scale(fit, fit, Offset.Zero) {
                translate(-box.centerX, -box.centerY) {
                    for (stroke in clip.paintOrder) tray.draw(this, stroke)
                }
            }
        }
    }
}

/** Transparent sibling of the canvas. It does not receive pointer input. */
@Composable
fun ClipboardSurface(tray: ClipboardTray, onDrop: (InkClip, Offset) -> Unit) {
    val paste by rememberUpdatedState(onDrop)
    val target = remember(tray) { ClipboardTarget { clip, local -> paste(clip, local) } }
    DisposableEffect(target) {
        tray.targets.add(target)
        onDispose { tray.targets.remove(target) }
    }
    Box(Modifier.fillMaxSize().clipToBounds().onGloballyPositioned {
        target.bounds = it.boundsInWindow()
        target.origin = it.positionInWindow()
    }) {
        tray.drag?.let { (clip, at) ->
            if (target.bounds.contains(at)) Thumbnail(tray, clip, Modifier.offset {
                val p = at - target.origin
                IntOffset(p.x.roundToInt() - 44.dp.roundToPx(), p.y.roundToInt() - 28.dp.roundToPx())
            }.size(88.dp, 56.dp).border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)))
        }
    }
}

/**
 * The carousel's Clipboard page. While it is in front a selection can be dropped on it to cut, and
 * the last things copied can be tapped to paste or dragged out to where they belong.
 */
@Composable
fun ClipboardPanel(tray: ClipboardTray, paste: (InkClip) -> Unit) {
    DisposableEffect(tray) {
        tray.open = true
        onDispose { tray.open = false; tray.bounds = Rect.Zero; tray.receiving = false; tray.drag = null }
    }
    val entries = ClipboardHistory.entries
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().testTag("clipboard").onGloballyPositioned { tray.bounds = it.boundsInWindow() }
        .background(if (tray.receiving) colors.primaryContainer else Color.Transparent)
        .padding(6.dp)) {
        if (tray.receiving || entries.isEmpty()) {
            Text(if (tray.receiving) "Release to cut to clipboard" else "Copy, cut or drag a selection here",
                Modifier.align(Alignment.Center).padding(horizontal = 12.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = if (tray.receiving) colors.onPrimaryContainer else colors.onSurfaceVariant)
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val rows = fitting(maxHeight.value, 40f, 5f).coerceAtMost(3)
            val tall = ((maxHeight.value - (rows - 1) * 5f) / rows).coerceAtMost(64f)
            // Back to the first page whenever something new is copied, since that is where it is.
            key(entries.first()) {
                PagedStrip(entries.size, 78f, "clipboard items", Modifier.fillMaxSize(), gapDp = 5f, rows = rows, itemHeightDp = tall) { index ->
                    val clip = entries[index]
                    var origin by remember { mutableStateOf(Offset.Zero) }
                    val shape = RoundedCornerShape(8.dp)
                    Thumbnail(tray, clip, Modifier.fillMaxSize()
                        .border(if (index == 0) 2.dp else 1.dp, if (index == 0) colors.primary else colors.outlineVariant, shape)
                        .onGloballyPositioned { origin = it.positionInWindow() }
                        .semantics { contentDescription = "Clipboard item ${index + 1}" }
                        .clickable(onClickLabel = "Paste") { paste(clip) }
                        .pointerInput(clip, tray) {
                            // Pulled any way at all it comes along, without a long press; only a
                            // still touch is a tap.
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var carrying = false
                                try {
                                    while (true) {
                                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            if (carrying) {
                                                change.consume()
                                                tray.drop(clip, origin + change.position)
                                            }
                                            break
                                        }
                                        if (!carrying) {
                                            if (change.isConsumed) break
                                            val delta = change.position - down.position
                                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                                            carrying = true
                                        }
                                        change.consume()
                                        tray.drag = clip to (origin + change.position)
                                    }
                                } finally {
                                    if (carrying) tray.drag = null
                                }
                            }
                        })
                }
            }
        }
    }
}
