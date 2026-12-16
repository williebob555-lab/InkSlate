@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.inkslate.desktop

import com.inkslate.editor.aboveToolTabs
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.io.File

/** One open document: a tab in the workspace. Its id is stable for the tab's whole lifetime. */
class DocTab(
    val id: String,
    val file: File,
    val host: DocumentHost,
    fullscreen: Boolean = false,
    /** What the tab says, when that is not the file's name: a setlist's song title. */
    title: String? = null,
    /**
     * Whether the document has been read. A setlist opens all its songs as tabs at once, and a
     * concert's worth of documents read up front would be most of the memory there is; each one
     * is read the first time its tab is shown.
     */
    loaded: Boolean = true
) {
    var title by mutableStateOf(title)
    var loaded by mutableStateOf(loaded)

    /** Flipped by the tab's own close button to ask the document to save-through and close. */
    val closeRequested = mutableStateOf(false)

    /** How this document was last shown. Only the music view goes by it; see FullscreenKeeper. */
    var fullscreen by mutableStateOf(fullscreen)
}

/** Which of the (at most two) visible panes the keyboard currently belongs to. */
enum class Pane { PRIMARY, SECONDARY }

/** What one pane shows: a document, and which of its views. */
data class PaneRef(val tabId: String, val view: Int)

/**
 * One camera onto a document.
 *
 * A document is usually looked at through one of these. Shown in both halves of a split it has
 * two, each with its own place and zoom, over the one set of marks - so writing in either half is
 * writing in the same document, with one undo history between them.
 */
class DocView(val index: Int) {
    val viewport = Viewport()
    var page by mutableStateOf(0)
}

/**
 * Where an open document meets the workspace around it.
 *
 * The document itself - its marks, its history, its link to your other devices - lives in the
 * editor, which stays open for as long as the tab does. What the workspace needs from it is put
 * here: the bar that goes above the pages, the one that goes below, and a way to draw one of its
 * views into a pane. The workspace draws those bars once, for whichever document was touched last,
 * which is what keeps two documents side by side from being two copies of the whole window.
 */
class DocumentHost(val immersiveState: MutableState<Boolean>) {
    val snackbar = SnackbarHostState()

    val views = mutableStateListOf(DocView(0))

    /** The view the bars and the keyboard act on - the one last touched, of this document's. */
    var activeViewIndex by mutableStateOf(0)

    val activeView: DocView
        get() = views.firstOrNull { it.index == activeViewIndex } ?: views[0]

    val activeViewport: Viewport
        get() = activeView.viewport

    var activePage: Int
        get() = activeView.page
        set(value) {
            activeView.page = value
        }

    fun viewOrFirst(index: Int): DocView = views.firstOrNull { it.index == index } ?: views[0]

    /**
     * The view with [index], made if it is not there yet - starting where the first one is, so
     * a second view of a document opens on what you were already looking at.
     */
    fun ensureView(index: Int): DocView {
        views.firstOrNull { it.index == index }?.let { return it }
        val from = views[0]
        return DocView(index).also { fresh ->
            fresh.page = from.page
            fresh.viewport.content = from.viewport.content
            fresh.viewport.restore(from.viewport.scale, from.viewport.offset.x, from.viewport.offset.y)
            views.add(fresh)
        }
    }

    /** The app bar for this document: its name, where it stands, and its own actions. */
    var topBar by mutableStateOf<(@Composable () -> Unit)?>(null)

    /** Page navigation, the shapes tray, the tools and the status line. */
    var bottomBar by mutableStateOf<(@Composable () -> Unit)?>(null)

    /** One view of the document; the flag says whether it is the pane the keyboard is in. */
    var pane by mutableStateOf<(@Composable (DocView, Boolean) -> Unit)?>(null)
}

/**
 * Draws the one of [host]'s bars that [pick] picks, in its own scope.
 *
 * Keyed on the document. Every document's bars are the same code, so without the key moving from
 * one document to another would look to Compose like the same bar recomposing, and whatever it
 * remembers - a menu left open, the tool it last saw - would carry across to the other document.
 */
@Composable
fun HostBar(host: DocumentHost?, pick: (DocumentHost) -> (@Composable () -> Unit)?) {
    host ?: return
    val bar = pick(host) ?: return
    androidx.compose.runtime.key(host) { bar() }
}

/**
 * Draws one of [host]'s views, in its own scope - see [HostBar].
 *
 * Keyed on the document and the view for the same reason, and here it matters a great deal: a
 * pane that goes from one document to another must get a drawing surface of its own, not keep
 * the one showing the document before - with that document's marks in it.
 */
@Composable
fun HostPane(host: DocumentHost, view: DocView, focused: Boolean) {
    androidx.compose.runtime.key(host, view) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            host.pane?.invoke(view, focused)
            // What an app built on this one lays over the page - InkSheets' action buttons.
            if (focused) AppFlavor.paneOverlay?.let { overlay ->
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().aboveToolTabs()) { overlay() }
            }
        }
    }
}

/**
 * The row of tabs across the top of the window: a pinned Home tab, one chip per open document, and
 * a button to open another.
 *
 * Clicking a document shows it in the pane the keyboard is in, or moves the keyboard to it if it is
 * already on screen. The other half of a split is set from a tab's own right-click menu, the same
 * way any other per-item action reaches its menu on this build - including a second view of the
 * document already showing, for two places in the same document at once.
 */
@Composable
fun TabStrip(
    tabs: List<DocTab>,
    homeShown: Boolean,
    /** Every document on screen, in either pane. */
    shownIds: Set<String>,
    /** The document the bars and the keyboard belong to. */
    focusedId: String?,
    /** The document in the primary pane, which "open to the side" gives a second view of. */
    primaryId: String?,
    /** The document in the other half of the split, if there is one. */
    secondaryId: String?,
    onHome: () -> Unit,
    onSelect: (String) -> Unit,
    onOpenInSplit: (String) -> Unit,
    onCloseSplit: () -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseOthers: (String) -> Unit,
    onCloseAll: () -> Unit,
    onNewTab: () -> Unit,
    /** Set while the page has the screen to itself; the tabs stay, and this is the way back out. */
    onLeaveFullscreen: (() -> Unit)? = null,
    /** Move the document tab at the first index to the second. Home is not in [tabs] and stays put. */
    onMoveTab: (Int, Int) -> Unit = { _, _ -> }
) {
    // A tab being dragged along the strip, and how far it sits from its own slot. It changes places
    // with a neighbour once it is more than halfway over it, so the pointer and the tab stay together.
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val widths = remember { mutableMapOf<String, Int>() }
    val move by rememberUpdatedState(onMoveTab)
    fun dragBy(id: String, dx: Float) {
        dragOffset += dx
        while (true) {
            val i = tabs.indexOfFirst { it.id == id }
            if (i < 0) return
            val next = tabs.getOrNull(i + 1)?.let { widths[it.id] }
            val prev = tabs.getOrNull(i - 1)?.let { widths[it.id] }
            if (dragOffset > 0 && next != null && dragOffset > next / 2f) {
                move(i, i + 1); dragOffset -= next
            } else if (dragOffset < 0 && prev != null && -dragOffset > prev / 2f) {
                move(i, i - 1); dragOffset += prev
            } else return
        }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 1.dp) {
        Row(
            Modifier.fillMaxWidth().height(44.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TabChip(
                selected = homeShown,
                focused = homeShown,
                onClick = onHome,
                leading = { Icon(Icons.Default.Home, null, modifier = Modifier.size(18.dp)) },
                label = "Home"
            )
            // Opening another document sits beside Home, where it is found, not after the last tab.
            IconButton(onClick = onNewTab) {
                Icon(Icons.Default.Add, "Open another document")
            }
            // The songs open now, kept as a setlist in the order of their tabs.
            AppFlavor.onSaveTabs?.let { save ->
                if (tabs.isNotEmpty()) {
                    IconButton(onClick = { save(tabs.filter { !it.closeRequested.value }.map { it.file }) }) {
                        Icon(Icons.Default.PlaylistAdd, "Save as setlist", modifier = Modifier.size(18.dp))
                    }
                }
            }
            val scroll = rememberScrollState()
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    // The mouse wheel scrolls the tabs sideways, either way it is turned.
                    .onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll) { event ->
                        val d = event.changes.firstOrNull()?.scrollDelta ?: return@onPointerEvent
                        scroll.dispatchRawDelta((d.y + d.x) * 48f)
                        event.changes.forEach { it.consume() }
                    }
                    // Clicked and dragged, by mouse or pen as well as by finger: the row follows.
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, dx ->
                            change.consume()
                            scroll.dispatchRawDelta(-dx)
                        }
                    }
                    .horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (tab in tabs) key(tab.id) {
                    DocumentTabChip(
                        tab = tab,
                        dragOffset = if (draggingId == tab.id) dragOffset else null,
                        onWidth = { widths[tab.id] = it },
                        onDragStart = { draggingId = tab.id; dragOffset = 0f },
                        onDragBy = { dragBy(tab.id, it) },
                        onDragEnd = { draggingId = null; dragOffset = 0f },
                        shown = !homeShown && tab.id in shownIds,
                        focused = !homeShown && tab.id == focusedId,
                        twice = tab.id == primaryId && tab.id == secondaryId,
                        splitLabel = when {
                            tab.id == secondaryId -> null
                            tab.id == primaryId -> "Open a second view to the side"
                            else -> "Open to the side"
                        },
                        splitActive = secondaryId != null,
                        onSelect = { onSelect(tab.id) },
                        onOpenInSplit = { onOpenInSplit(tab.id) },
                        onCloseSplit = onCloseSplit,
                        onClose = { onCloseTab(tab.id) },
                        onCloseOthers = { onCloseOthers(tab.id) },
                        onCloseAll = onCloseAll
                    )
                }
            }
            if (onLeaveFullscreen != null) {
                IconButton(onClick = onLeaveFullscreen) {
                    Icon(Icons.Default.FullscreenExit, "Leave fullscreen")
                }
            }
        }
    }
}

@Composable
private fun TabChip(
    selected: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
    label: String,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
    onSecondaryClick: (() -> Unit)? = null
) {
    val background = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent
    val content = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier
            .fillMaxHeight()
            .widthIn(min = 96.dp, max = 220.dp)
            .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
            .background(background)
            // The document the bars belong to, marked the way a focused field is: a line under it.
            .drawBehind {
                if (focused) {
                    val h = 3.dp.toPx()
                    drawRect(accent, topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
                }
            }
            .clickable(onClick = onClick)
            .then(
                if (onSecondaryClick != null) Modifier.secondaryClick(onSecondaryClick) else Modifier
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        leading()
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        trailing()
    }
}

@Composable
private fun DocumentTabChip(
    tab: DocTab,
    /** How far the tab has been dragged from its slot, or null when it is not being dragged. */
    dragOffset: Float?,
    onWidth: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDragBy: (Float) -> Unit,
    onDragEnd: () -> Unit,
    shown: Boolean,
    focused: Boolean,
    /** Showing in both halves at once. */
    twice: Boolean,
    /** What "open to the side" says for this tab, or null when it is already there. */
    splitLabel: String?,
    splitActive: Boolean,
    onSelect: () -> Unit,
    onOpenInSplit: () -> Unit,
    onCloseSplit: () -> Unit,
    onClose: () -> Unit,
    onCloseOthers: () -> Unit,
    onCloseAll: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val icon = when (tab.file.extension.lowercase()) {
        "pdf" -> Icons.Default.PictureAsPdf
        "png", "jpg", "jpeg", "webp" -> Icons.Default.Image
        else -> Icons.Default.Description
    }
    // Dragged sideways, a tab moves along the strip; a click without moving still just selects it.
    Box(
        Modifier
            .onSizeChanged { onWidth(it.width) }
            .zIndex(if (dragOffset != null) 1f else 0f)
            .graphicsLayer {
                translationX = dragOffset ?: 0f
                if (dragOffset != null) shadowElevation = 6.dp.toPx()
            }
            // Held a moment, then dragged: the tab moves along the row. Dragged straight away, it is
            // the row that moves - scrolled like any list.
            .pointerInput(tab.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onDragStart() },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() }
                ) { change, amount ->
                    change.consume()
                    onDragBy(amount.x)
                }
            }
    ) {
        TabChip(
            selected = shown || dragOffset != null,
            focused = focused,
            onClick = onSelect,
            label = tab.title ?: tab.file.name,
            leading = { if(!AppFlavor.musicView) Icon(icon, null, modifier = Modifier.size(16.dp)) },
            trailing = {
                if (twice) {
                    Icon(
                        Icons.Default.VerticalSplit, "Showing in both halves",
                        modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary
                    )
                }
                // A setlist's songs close together, from Home; a song opened on its own has its X.
                if (!AppFlavor.musicView || tab.title == null) {
                    IconButton(onClick = onClose, modifier = Modifier.size(20.dp)) {
                        Icon(Icons.Default.Close, "Close ${tab.file.name}", modifier = Modifier.size(14.dp))
                    }
                }
            },
            onSecondaryClick = { menuOpen = true }
        )
        DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
            if (splitLabel != null) {
                DropdownMenuItem(
                    text = { Text(splitLabel) },
                    onClick = { menuOpen = false; onOpenInSplit() }
                )
            }
            if (splitActive) {
                DropdownMenuItem(
                    text = { Text("Close split view") },
                    onClick = { menuOpen = false; onCloseSplit() }
                )
            }
            // A setlist's songs have no X of their own and close together, from Home: one taken
            // out of the row would leave a hole in the set.
            val inSet = AppFlavor.musicView && tab.title != null
            if (!inSet) {
                DropdownMenuItem(text = { Text("Close") }, onClick = { menuOpen = false; onClose() })
                DropdownMenuItem(text = { Text("Close other tabs") }, onClick = { menuOpen = false; onCloseOthers() })
            }
            DropdownMenuItem(text = { Text("Close all tabs") }, onClick = { menuOpen = false; onCloseAll() })
        }
    }
}

/**
 * The bar between two documents shown side by side. Dragged to resize, clicked to fold the split
 * away again - the same document that was primary keeps the whole width.
 */
/** How wide the bar between the two halves of a split is. */
val SPLIT_DIVIDER = 10.dp

@Composable
fun SplitDivider(onDrag: (Float) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxHeight()
            .width(SPLIT_DIVIDER)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(20.dp)) {
            Icon(Icons.Default.Close, "Close split view", modifier = Modifier.size(12.dp))
        }
    }
}

/**
 * Notices a press landing anywhere in [this] without taking it from whatever is underneath -
 * split-view drawing has to keep working in both panes, so this only watches.
 */
fun Modifier.observeFocus(onFocused: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.any { it.changedToDown() }) onFocused()
        }
    }
}
