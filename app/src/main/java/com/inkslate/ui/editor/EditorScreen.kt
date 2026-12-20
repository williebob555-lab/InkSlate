package com.inkslate.ui.editor

import com.inkslate.editor.NavigatorTab
import com.inkslate.editor.BookmarkDialog
import com.inkslate.editor.DocumentMenuAction as MenuAction
import com.inkslate.editor.DocumentMenuSection as MenuSection
import androidx.compose.material.icons.filled.*

import com.inkslate.data.InkBookmark
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.inkslate.data.CrashLog
import com.inkslate.data.DeviceId
import com.inkslate.data.DocumentRepo
import com.inkslate.data.AppPeers
import com.inkslate.core.peer.DocumentSync
import com.inkslate.core.peer.FileRevision
import com.inkslate.core.peer.ImageLink
import com.inkslate.core.peer.LinkHub
import com.inkslate.core.peer.PeerMessage
import com.inkslate.data.EventLog
import com.inkslate.data.FileOverride
import com.inkslate.data.FileRepo
import com.inkslate.data.FileWatch
import com.inkslate.data.ImageStore
import com.inkslate.data.PictureImport
import com.inkslate.data.InkDocument
import com.inkslate.data.OpenDocument
import com.inkslate.data.ReadingPosition
import com.inkslate.data.SaveMode
import com.inkslate.data.InkFormat
import com.inkslate.data.SavePrefs
import com.inkslate.data.SaveResult
import com.inkslate.data.StrokeIdGen
import com.inkslate.ink.*
import com.inkslate.ink.DrawingView
import com.inkslate.core.CircuitSelection
import com.inkslate.core.CircuitTool
import com.inkslate.editor.CircuitComponentDialog
import com.inkslate.editor.CircuitControls
import com.inkslate.editor.CircuitWireDialog
import com.inkslate.ink.PageFilter
import com.inkslate.ink.PageLayout
import com.inkslate.ink.RenderStats
import com.inkslate.ink.Stroke
import com.inkslate.ink.StrokeRasteriser
import androidx.compose.ui.graphics.nativeCanvas
import com.inkslate.editor.ClipboardTray
import com.inkslate.editor.clearOfToolTabs
import com.inkslate.editor.withToolTabs
import com.inkslate.editor.InkClip
import com.inkslate.pdf.OutlineEntry
import com.inkslate.pdf.PageDim
import com.inkslate.pdf.PageSources
import com.inkslate.pdf.PdfOutline
import com.inkslate.pdf.PdfText
import com.inkslate.pdf.SearchHit
import com.inkslate.editor.withLook
import com.inkslate.ui.ColorPickerDialog
import com.inkslate.ui.rememberImmersive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.inkslate.core.StylusButtonAction
import com.inkslate.core.InputMode
import com.inkslate.core.CircuitRouting
import androidx.compose.ui.graphics.toArgb

import com.inkslate.core.Tool
import com.inkslate.core.AnnotationLayers

/** Whole-page music never needs more pixels across than the screen's shorter side can show. */
internal fun musicRenderWidthPx(screenWidthPx:Float,screenHeightPx:Float):Int =
    (if(screenWidthPx > screenHeightPx) screenHeightPx * .78f else screenWidthPx)
        .toInt().coerceIn(720,1400)

/** Page rasters share the heap with recognition, decoded scores, audio and temporary turn shots. */
internal fun musicBitmapBudgetBytes(maxHeap: Long): Long =
    (maxHeap / 16).coerceIn(16L * 1024 * 1024, 48L * 1024 * 1024)

private data class OneShotSelection(
    val mode: InputMode,
    val previousTool: Tool,
    val view: DrawingView
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    file: File,
    onClose: () -> Unit,
    /**
     * Where this document meets the workspace. The editor lays nothing out itself: it hands its
     * bars and its views to the host, and the workspace puts them where they go - once, for the
     * document last touched, rather than a whole screen's worth per document.
     */
    host: com.inkslate.ui.DocumentHost,
    /**
     * Whether this is the document the back gesture belongs to right now.
     *
     * Split view can show two documents at once, and Android's back dispatcher runs whichever
     * [BackHandler] was composed most recently - without this, that would always be whichever
     * document happened to be composed last, regardless of where the last touch landed.
     */
    focused: Boolean,
    /** Flipped from outside - a tab's own close button - to ask this document to close itself. */
    closeRequested: State<Boolean>
) {
    val context = LocalContext.current
    val repo = remember { DocumentRepo(context) }
    val fileRepo = remember { FileRepo(context) }
    val prefs = remember { SavePrefs(context) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val snackbar = host.snackbar

    var doc by remember { mutableStateOf<OpenDocument?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    // The page is the view's, not the document's: a document shown in both halves of a split has
    // two. Everything here that asks which page this is means the view last touched.
    var page: Int by host::activePage
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewDim by remember { mutableStateOf<PageDim?>(null) }
    var previewPage by remember { mutableStateOf(0) }
    var openGeneration by remember { mutableStateOf(0L) }
    var pageDims by remember { mutableStateOf<List<PageDim?>>(emptyList()) }
    var renderFailed by remember { mutableStateOf(false) }
    // The file opened with fewer pages than it is meant to have - none, for a damaged one.
    var damaged by remember(doc) { mutableStateOf(false) }
    var layout by remember { mutableStateOf(if (com.inkslate.AppFlavor.musicView) PageLayout.SINGLE else PageLayout.VERTICAL) }
    var strokesLoaded by remember { mutableStateOf(false) }
    val toolbarDrop = remember { com.inkslate.ink.ToolbarDrop() }
    // A dense document opens behind a progress bar and appears whole, rather than freezing or
    // arriving patch by patch. Only on opening: a reload because another device wrote the file
    // must not blank the page someone is working on.
    var inkProgress by remember { mutableStateOf(0f) }
    var inkRevealed by remember(file.absolutePath) { mutableStateOf(false) }
    LaunchedEffect(file.absolutePath) {
        // Never a trap: whatever is still being prepared, the page is handed over after this.
        kotlinx.coroutines.delay(OPENING_COVER_LIMIT_MS)
        inkRevealed = true
    }
    var positionRestored by remember { mutableStateOf(false) }
    /**
     * The camera to put back once the pages exist, and the page to fall back to.
     *
     * Held rather than applied on the spot because declaring the pages resets the view - it has
     * to, since it is what frames a document that has just been opened. Restoring before that
     * happens is restoring into something about to be thrown away.
     */
    var pendingCamera by remember { mutableStateOf<FloatArray?>(null) }
    var pendingPage by remember { mutableStateOf(-1) }
    var dirty by remember { mutableStateOf(false) }
    var selectionCount by remember { mutableStateOf(0) }
    var canCrop by remember { mutableStateOf(false) }
    var cropping by remember { mutableStateOf(false) }
    var circuitTools by remember { mutableStateOf<Map<InputMode, CircuitTool>>(emptyMap()) }
    var circuitRoute by remember { mutableStateOf<Pair<DrawingView, Boolean>?>(null) }
    var circuitRouting by remember { mutableStateOf(CircuitRouting.OCTILINEAR) }
    var circuitGrid by remember { mutableStateOf(true) }
    var circuitLabels by remember { mutableStateOf(true) }
    var circuitSelection by remember { mutableStateOf<Pair<DrawingView, CircuitSelection>?>(null) }
    var editingCircuitComponent by remember { mutableStateOf<Pair<DrawingView, CircuitSelection>?>(null) }
    val circuitAvailable by androidx.compose.runtime.rememberUpdatedState(
        !com.inkslate.AppFlavor.musicView && strokesLoaded && !cropping
    )
    val circuitAccent = MaterialTheme.colorScheme.primary.toArgb()
    // DrawingView owns the undo stacks, which are not Compose state; this counter is bumped on
    // every edit so the buttons re-evaluate whether they should be enabled.
    var undoTick by remember { mutableStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    // Timings from "Measure save speed", shown so they can be read without a cable.
    var leaving by remember { mutableStateOf(false) }
    // When the pen last touched the page, and whether the document on disk has caught up.
    var lastEditAt by remember { mutableStateOf(0L) }
    var pendingWrite by remember { mutableStateOf(false) }
    /**
     * This document's end of the link to your other devices. See [DocumentSync]: every decision
     * about what to send, what to take in and when to write while another device has the document
     * open is made there, not here.
     */
    var link by remember { mutableStateOf<DocumentSync?>(null) }
    var linkStatus by remember { mutableStateOf(DocumentSync.Status.ALONE) }
    // What the document on disk is doing, so the bar can say "saved" rather than say nothing.
    var writeState by remember { mutableStateOf(WriteState.UNSAVED) }
    var benchRunning by remember { mutableStateOf(false) }
    var benchReport by remember { mutableStateOf<String?>(null) }
    var showFileRules by remember { mutableStateOf(false) }
    var cellPrompt by remember { mutableStateOf<CellPromptRequest?>(null) }
    var navigatorTab by remember { mutableStateOf<NavigatorTab?>(null) }
    var submittedSearch by remember { mutableStateOf<String?>(null) }
    // Bumped to force a full reopen after the document's own structure changes underneath us.
    var reloadNonce by remember { mutableStateOf(0) }
    var restructuring by remember { mutableStateOf(false) }
    /**
     * What the document looked like the last time *we* wrote it.
     *
     * Every save rewrites the file, so a change notification means nothing on its own. Comparing
     * against this is what tells our own writing apart from somebody else's.
     */
    var ourStamp by remember { mutableStateOf("") }
    var externalTick by remember { mutableStateOf(0) }
    var externalChange by remember { mutableStateOf(false) }
    // How many of our own writes to the document are in flight. See [writingDocument].
    var selfWrites by remember { mutableStateOf(0) }
    /** A change the user chose to leave alone, so it is not raised again. */
    var ignoredStamp by remember { mutableStateOf("") }
    // Music shares one page colour across songs (AppFlavor.readingMode); a document has its own.
    val pageFilterState = if (com.inkslate.AppFlavor.musicView) com.inkslate.AppFlavor.readingMode else remember { mutableStateOf(PageFilter.NONE) }
    var pageFilter by pageFilterState
    var searchQuery by remember { mutableStateOf("") }
    var searchHits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchProgress by remember { mutableStateOf(0) }
    var pressureCurveOpen by remember { mutableStateOf(false) }
    // A snapshot holding markedly more handwriting than the file does, found on open.
    var inkRecovery by remember { mutableStateOf<Pair<java.io.File, Int>?>(null) }
    // Legacy-whiteboard migration must wait until the recovery guard has inspected the original
    // state. Otherwise even a harmless metadata write could rotate out the evidence of missing ink.
    var recoveryChecked by remember { mutableStateOf(false) }
    /**
     * Stop writing this document on our own.
     *
     * Set the moment a recovery candidate is found, and left set until the recovery is taken -
     * "Not now" dismisses the dialog, not the danger. Announcing that handwriting appears to be
     * missing while simultaneously saving that state over the document is the worst thing the app
     * could do, and it is what it did: the write-through timer, the trip to the background and
     * the close on the way out all committed the emptier version, so the offer to restore was
     * racing the thing that made restoring necessary.
     *
     * Only automatic writes are frozen. Save, in the toolbar, always works - the user asking for
     * it is exactly the signal this flag exists to wait for.
     */
    var writesFrozen by remember { mutableStateOf(false) }
    // True when handwriting has been autosaved but not yet written into the document itself.
    // `dirty` cannot answer this: autosave clears it, and the document is only written on an
    // explicit save or on the way out.
    var unbaked by remember { mutableStateOf(false) }
    // The workspace's one set of tools; see LocalToolState. Declared ahead of everything that
    // delegates to it.
    val tools = rememberToolState(context)
    val circuitMode by remember(tools) { androidx.compose.runtime.derivedStateOf { tools.activeMode in circuitTools } }
    // The shapes tray, and what is open off it. See ShapeTray and DrawingView.Placement. The
    // workspace's, not this document's: it belongs to the one bar of tools under every document.
    var trayOpen by tools::trayOpen
    var traySymbols by tools::traySymbols
    /** The kind whose settings are open for the next one placed, or null. */
    var armedSettings by tools::armedSettings
    /** The stamp on the page whose settings are open, or null. */
    var placedSettings by remember { mutableStateOf<com.inkslate.core.StampTag?>(null) }
    var selectedStamp by remember { mutableStateOf<com.inkslate.core.StampTag?>(null) }
    var tableSelected by remember { mutableStateOf(false) }
    var selectedText by remember { mutableStateOf<Stroke?>(null) }
    // Set just before the tray itself puts an item down, so that is not mistaken for a stroke
    // putting it away - which folds the tray.
    var trayDisarming by remember { mutableStateOf(false) }
    // A symbol tapped after the last string was placed starts a new string.
    var symbolPlaced by tools::symbolPlaced
    // Whatever is currently waiting to be placed, mirrored out of the drawing surface so the
    // banner and the toolbar can react to it.
    var armedItem by remember { mutableStateOf<DrawingView.Placement?>(null) }
    // The last thing in hand, kept when leaving a pane puts it down, so arriving in another pane
    // picks up the same thing rather than whatever the tray last had.
    var heldPlacement by remember { mutableStateOf<DrawingView.Placement?>(null) }
    var colourPickerOpen by remember { mutableStateOf(false) }
    var conflictNotice by remember { mutableStateOf<String?>(null) }
    var exportOpen by remember { mutableStateOf(false) }
    /** Set when the file's rules say to ask what pressing Save should produce. */
    var askMode by remember { mutableStateOf(false) }
    // Pages chosen in the page manager, waiting for the export dialog to ask what to do with them.
    var exportPreset by remember { mutableStateOf<List<Int>?>(null) }
    // A finished export waiting for the system picker to say where it goes. Held rather than
    // written twice: the document has already been built, and building it again to a second
    // destination would double the wait on a long file for no reason.
    var pendingExport by remember { mutableStateOf<java.io.File?>(null) }
    var exporting by remember { mutableStateOf(false) }
    // Where the camera has been told to write, kept across the trip out to the camera app.
    var cameraFile by remember { mutableStateOf<java.io.File?>(null) }
    var versionsOpen by remember { mutableStateOf(false) }
    val imageStore = remember(file.absolutePath) {
        ImageStore.linkedDir = File(context.filesDir, "linked-images")
        ImageStore(file)
    }
    val clipboard = remember(imageStore) {
        val renderer = com.inkslate.ink.StrokeRenderer(false).apply { imageResolver = imageStore::load }
        ClipboardTray { stroke -> renderer.draw(drawContext.canvas.nativeCanvas, stroke) }
    }
    var bookmarkPrompt by remember { mutableStateOf<Int?>(null) }
    var outline by remember { mutableStateOf<List<OutlineEntry>?>(null) }
    var bookmarks by remember { mutableStateOf<List<InkBookmark>>(emptyList()) }
    val readingPosition = remember { ReadingPosition(context) }

    /**
     * The document's marks and their history, shared by every view of it. Held here rather than
     * in a drawing surface because a surface only exists while its view is on screen, and a mark
     * arriving from another device for a document in a background tab still has to land.
     */
    val model = remember { com.inkslate.ink.InkModel(StrokeIdGen(DeviceId.get(context))) }
    // The surface of the view last touched. See ActiveSurface.
    val drawingView = remember(host) { com.inkslate.ui.ActiveSurface(host) }
    var layerFiltersMask by remember { mutableStateOf(0) }
    var oneShotSelection by remember { mutableStateOf<OneShotSelection?>(null) }
    fun finishOneShotSelection() {
        val session = oneShotSelection ?: return
        oneShotSelection = null
        tools.editMode(session.mode) { it.tool = session.previousTool }
        tools.applyTo(session.view)
        drawingView.value?.takeIf { it !== session.view }?.let(tools::applyTo)
    }

    // ---- text ----------------------------------------------------------------

    // The text box open on the page and the surface it lies over. It joins the document when it
    // is finished with, so it is one undo step and not one for every letter.
    var textBox by remember { mutableStateOf<com.inkslate.editor.TextBox?>(null) }
    var textSurface by remember { mutableStateOf<DrawingView?>(null) }
    // Bumped when the page moves under the box, which is drawn by Compose and has to follow.
    var textCamera by remember { mutableStateOf(0) }
    // What was in hand before text, to go back to.
    var beforeText by remember { mutableStateOf<Tool?>(null) }
    // Set while a colour is being picked: true for the box's background, false for the words.
    var pickingTextColour by remember { mutableStateOf<Boolean?>(null) }

    fun finishTextBox() {
        val box = textBox ?: return
        val surface = textSurface
        textBox = null
        textSurface = null
        surface?.finishText(box.existing, box.toStroke(System.currentTimeMillis()))
    }

    fun openTextBox(view: DrawingView, wanted: DrawingView.TextRequest) {
        finishTextBox()
        if (tools.active.tool != Tool.TEXT) {
            // Come to from Select, by a double tap or the Edit button: the text bar goes with the
            // box, and Done leads back.
            finishOneShotSelection()
            beforeText = tools.active.tool
            tools.edit { it.tool = Tool.TEXT }
            tools.applyTo(view)
        }
        view.clearSelection()
        val look = com.inkslate.editor.TextLook.next
        textBox = wanted.existing?.let { com.inkslate.editor.TextBox.of(it) } ?: run {
            val paper = view.paperOf(wanted.page) ?: com.inkslate.core.Box(0f, 0f, 612f, 792f)
            com.inkslate.editor.TextBox.at(
                wanted.page, wanted.x,
                // A tap is where the first line goes, not where its top edge does.
                if (wanted.width != null) wanted.y else wanted.y - look.size * .7f,
                left = paper.left + 8f, right = paper.right - 8f,
                width = wanted.width, height = wanted.height
            )
        }
        textSurface = view
        view.editingTextId = wanted.existing?.id
    }

    /** Another look for the selected text, which stays selected. One undo step. */
    fun restyleSelectedText(look: com.inkslate.editor.TextLook) {
        val view = drawingView.value ?: return
        val was = view.selectedText() ?: return
        com.inkslate.editor.TextLook.next = look
        view.replaceStroke(was, was.withLook(look, System.currentTimeMillis()))
        selectedText = view.selectedText()
        dirty = true; undoTick++
    }

    /** Done with text altogether: the pen tools come back, with whatever was in hand before. */
    fun leaveText() {
        finishTextBox()
        tools.edit { it.tool = beforeText ?: Tool.DRAW }
        tools.applyTo(drawingView.value)
    }

    /** Something has just been put on the page and wants placing: Select until it is let go of. */
    fun selectForPlacing(view: DrawingView) {
        if (tools.active.tool != Tool.SELECT) {
            oneShotSelection = OneShotSelection(tools.activeMode, tools.active.tool, view)
            tools.edit { it.tool = Tool.SELECT }
        }
        tools.applyTo(view)
    }

    fun pasteClip(view: DrawingView?, clip: InkClip?, drop: androidx.compose.ui.geometry.Offset? = null) {
        if (view != null && view.paste(clip, drop) > 0) {
            selectForPlacing(view)
        } else if (clip == null) scope.launch { snackbar.showSnackbar("Nothing copied yet") }
    }

    // Focus mode hides the system bars, which belong to the whole screen - so it is the
    // workspace's, like the bars above and below the pages that it also puts away.
    val immersive = host.immersive
    val canUndo = remember(undoTick) { model.canUndo() }
    val canRedo = remember(undoTick) { model.canRedo() }
    // Compose state, like any other: copying is not an edit, so the undo count never noticed it.
    val canPaste = !com.inkslate.ink.InkClipboard.isEmpty

    // Render roughly two device-widths across: sharp at normal zoom without allocating a bitmap
    // proportional to how far someone might pinch in.
    val config = LocalConfiguration.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val windowWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp().value }
    val renderWidthPx = remember(config.screenWidthDp, config.screenHeightDp, doc) {
        // Music is shown a whole page at a time, so a page is never wider on screen than the
        // screen's shorter side. The old longer-side estimate made one portrait page 15-22 MB on
        // common tablets even though those pixels could never be shown at once.
        if (com.inkslate.AppFlavor.musicView) {
            val width = with(density) { config.screenWidthDp.dp.toPx() }
            val height = with(density) { config.screenHeightDp.dp.toPx() }
            return@remember musicRenderWidthPx(width, height)
        }
        val base = with(density) { (config.screenWidthDp.dp.toPx() * 2f).toInt() }
        val pages = doc?.pageCount ?: 1
        // A thousand-page textbook is read, not written on at high zoom. Rendering every page at
        // full detail is what exhausts memory and starts the cascade of blank pages.
        val cap = when {
            pages > 400 -> 1500
            pages > 120 -> 1900
            else -> 2600
        }
        base.coerceIn(800, cap)
    }

    // Music also keeps recognition and mask data beside the page. A quarter-heap page cache plus
    // the independent image/thumbnail caches could exceed a tablet heap before a tool allocated
    // its working bitmap. Keep music's resident pages to an eighth and never impose a large fixed
    // floor on a small heap.
    val bitmapBudgetBytes = remember {
        val heap=Runtime.getRuntime().maxMemory()
        if(com.inkslate.AppFlavor.musicView)
            musicBitmapBudgetBytes(heap)
        else (heap/4).coerceIn(32L*1024*1024,160L*1024*1024)
    }

    // ---- load ----------------------------------------------------------------

    LaunchedEffect(file.absolutePath, reloadNonce) {
        val generation = ++openGeneration
        recoveryChecked = false
        // Everything cached about the old page tree has to go, or a rearranged document is drawn
        // with the previous document's page rasters. Clearing `doc` first is what stops the
        // render loop reaching a source that is about to be closed underneath it.
        val previous = doc
        if (previous != null) {
            doc = null
            strokesLoaded = false
            positionRestored = true          // a reopen keeps the page it is on, not the saved one
            pageBitmap = null
            previewDim = null
            pageDims = emptyList()
            // Deliberately *not* clearing the view's strokes here. It reads as tidying up, but
            // an empty view is indistinguishable from a document with nothing in it, and
            // everything downstream that writes the view back treats it as the truth.
            withContext(Dispatchers.IO) { runCatching { previous.close() } }
        }

        // Decide where this open is going before rasterising its preview. Previously every song
        // previewed page 1 and only afterwards loaded the remembered page. A part left on page 4
        // therefore showed a quick, wrong preview, threw it away, and made the player wait for a
        // second full render of page 4. That is the 571 ms render in the Cowboys field trace.
        // SharedPreferences is memory-backed; doing this here costs no document I/O.
        if (previous == null && tools.rememberView) {
            readingPosition.load(file.absolutePath)?.let { saved ->
                if (!com.inkslate.AppFlavor.musicView) saved.layout?.let { if (it != layout) layout = it }
                pendingCamera = if (com.inkslate.AppFlavor.musicView) null else saved.camera
                pendingPage = saved.page
            }
        }
        // A page explicitly requested by a setlist/companion wins over remembered position and
        // must also be the page whose pixels are made first.
        com.inkslate.core.Perform.takePage(file.absolutePath)?.let { asked ->
            pendingCamera = null
            pendingPage = asked
        }
        val firstPage = pendingPage.takeIf { it >= 0 } ?: page
        val openStarted = android.os.SystemClock.elapsedRealtime()
        val opened = withContext(Dispatchers.IO) {
            // A page-sized preview is the first contract. Fine zoom detail remains demand-rendered
            // by DrawingView, so opening should not allocate pixels the whole-page view cannot use.
            repo.open(file, firstPage, minOf(renderWidthPx, 1024)) { bitmap, dim, p ->
                scope.launch {
                    if (openGeneration == generation && doc == null) {
                        pageBitmap = bitmap
                        previewDim = dim
                        previewPage = p
                        if (focused) com.inkslate.ui.TurnClock.shown("printed page preview")
                    } else bitmap.takeIf { !it.isRecycled }?.recycle()
                }
            }
        }
        val openMs = android.os.SystemClock.elapsedRealtime() - openStarted
        RenderStats.recordDocumentOpen(openMs)
        EventLog.info(
            "open",
            "Opened ${file.name} in ${openMs}ms" + (opened?.let { "; ${it.pageCount} page(s)" } ?: "; failed")
        )
        if (opened == null) {
            loadError = "Could not open ${file.name}. It may be corrupt, password protected, or " +
                "an unsupported format."
        } else {
            doc = opened
            restructuring = false
            // Not a default of "saved". Until the file is known to match, the honest answer is
            // that it does not.
            writeState =
                if (opened.savedInk != null) WriteState.SAVED else WriteState.UNSAVED
            pendingWrite = opened.savedInk == null
            ourStamp = PageSources.fingerprint(file)
            externalChange = false
            fileRepo.noteOpened(file)

            conflictNotice = when {
                // Music: merged quietly, and said only in the event log - a pop-up on opening a
                // part mid-rehearsal is in the way, and there is nothing to decide.
                com.inkslate.AppFlavor.musicView -> {
                    if (opened.mergedConflicts > 0 || opened.sourceChanged) {
                        EventLog.info("sync", "${file.name}: merged ${opened.mergedConflicts} edit sets from other devices" +
                            if (opened.sourceChanged) "; the PDF itself changed since" else "")
                    }
                    null
                }
                opened.mergedConflicts > 0 -> {
                    val who = opened.mergedFrom.distinct().joinToString(", ")
                    "Merged " + opened.mergedConflicts + " edit set" +
                        (if (opened.mergedConflicts == 1) "" else "s") +
                        " that arrived from another device" +
                        (if (who.isNotEmpty()) " (" + who + ")" else "") +
                        ". Nothing was discarded."
                }
                opened.sourceChanged ->
                    "The PDF itself has changed since these annotations were made, so they may " +
                        "no longer line up with the page."
                else -> null
            }
        }
    }

    /**
     * Watch the document for changes made outside this app.
     *
     * See [FileWatch]. The notification only says "something touched it"; whether that something
     * was us is settled by comparing fingerprints below.
     */
    DisposableEffect(file.absolutePath) {
        val watch = FileWatch(file) { externalTick++ }
        watch.start()
        onDispose { watch.stop() }
    }

    // A canvas is one page by definition, so the arrangement options do not apply to it.
    LaunchedEffect(doc) {
        val d = doc ?: return@LaunchedEffect
        if (d.ink.canvas != null && layout != PageLayout.SINGLE) layout = PageLayout.SINGLE
    }

    // The marks go into the document's model as soon as the document is read, whether or not
    // any view of it is on screen yet.
    LaunchedEffect(doc) {
        val d = doc ?: return@LaunchedEffect
        if (!strokesLoaded) {
            // Flattening a large legacy notebook walks every page and can allocate a sizeable
            // reference list. It has no UI dependency, so doing it on the composition thread is
            // exactly the kind of invisible preparation that made menus stop scrolling.
            val flattenStarted = android.os.SystemClock.elapsedRealtime()
            val loaded = withContext(Dispatchers.Default) { d.allStrokes() }
            val flattenMs = android.os.SystemClock.elapsedRealtime() - flattenStarted
            if (doc === d && !strokesLoaded) {
                val installStarted = android.os.SystemClock.elapsedRealtime()
                model.setStrokes(loaded, d.ink.circuits)
                val installMs = android.os.SystemClock.elapsedRealtime() - installStarted
                strokesLoaded = true
                EventLog.info(
                    "ink-load",
                    "${d.file.name}: ${loaded.size} marks flattened ${flattenMs}ms, " +
                        "installed on interface ${installMs}ms"
                )
            }
        }
    }

    LaunchedEffect(doc) {
        val d = doc ?: return@LaunchedEffect
        bookmarks = d.ink.bookmarks
        outline = null
    }

    /**
     * The table of contents, read only when someone goes looking for it.
     *
     * Reading it means opening the document again: on a nine-hundred-page textbook that measured
     * 8824ms, spent on every open, for a list most opens never show. It is wanted at the moment
     * the navigation sheet appears and not before.
     */
    LaunchedEffect(navigatorTab, doc) {
        val d = doc ?: return@LaunchedEffect
        if (navigatorTab != NavigatorTab.CONTENTS || outline != null) return@LaunchedEffect
        outline = if (PageSources.isPdf(d.file)) {
            withContext(Dispatchers.IO) { PdfOutline.read(d.file) }
        } else {
            emptyList()
        }
    }

    /**
     * Notice when a document has come back emptier than it was.
     *
     * Silence here would be the wrong default. Missing handwriting is not obvious - a page can
     * look plausibly blank - and by the time it is noticed the snapshots may have rotated out.
     */
    LaunchedEffect(doc, strokesLoaded) {
        val d = doc ?: return@LaunchedEffect
        if (!strokesLoaded || inkRecovery != null) return@LaunchedEffect
        val (found, truncated) = withContext(Dispatchers.IO) {
            // The count on screen is passed in rather than re-read from disk: the editor is
            // already holding the document, and reading it back cost a full parse on every open.
            repo.inkRecoveryCandidate(d.file, d.ink) to repo.looksTruncated(d.file, d.ink)
        }
        // Two independent signals, and either one is enough to stop writing. The recovery
        // candidate needs a history snapshot to point at; this one only needs the store's own
        // note, so it still speaks up when the history has rotated away or a document loads
        // with nothing on it at all.
        if (truncated && found == null) {
            EventLog.warn(
                "sidecar",
                "${d.file.name} opened with ${d.ink.totalStrokes} strokes but the store " +
                    "recorded more - automatic writes frozen"
            )
            writesFrozen = true
        }
        if (found != null) {
            EventLog.warn(
                "sidecar",
                "${d.file.name} opened with ${d.ink.totalStrokes} strokes; a snapshot has " +
                    "${found.second} - automatic writes frozen until this is resolved"
            )
            inkRecovery = found
            writesFrozen = true
        }
        recoveryChecked = true
    }

    DisposableEffect(doc, page, layout) {
        val atDoc = doc
        val atPage = page
        val atLayout = layout
        val view = drawingView.value
        onDispose {
            atDoc?.let {
                // Read the camera at dispose time, not now: this effect is recreated whenever the
                // page changes, and the position that matters is the one when the document is
                // actually being left.
                readingPosition.save(
                    it.file.absolutePath, atPage, atLayout, view?.cameraState()
                )
            }
        }
    }

    /**
     * Hold the screen awake while a document is open.
     *
     * Scoped to the editor rather than the whole app: reading a page for two minutes without
     * touching it is ordinary, and having the screen go out mid-sentence is not something a
     * timeout setting elsewhere on the device should be deciding. Cleared on the way out, so it
     * cannot leak into the rest of the system.
     */
    val hostView = androidx.compose.ui.platform.LocalView.current
    // Held by the document being worked in only. The flag is the whole window's, and with every
    // open tab setting it, closing any one of them cleared it for the rest.
    DisposableEffect(tools.keepScreenOn, focused) {
        if (focused) hostView.keepScreenOn = tools.keepScreenOn
        onDispose { if (focused) hostView.keepScreenOn = false }
    }

    DisposableEffect(Unit) {
        // Document replacements are closed explicitly in the load coroutine above. This effect
        // exists only for the editor itself leaving composition. PdfRenderer.close can spend
        // hundreds of milliseconds in PdfProcessor.ensurePdfDestroyed, so never run it from
        // Compose disposal on the UI thread.
        onDispose {
            val opened = doc
            opened?.closeLater()
        }
    }

    // ---- render the current page --------------------------------------------

    // Page geometry is read once, off the main thread. PdfRenderer serialises every call on one
    // lock, so asking for it during composition would block the UI behind an in-flight render.
    LaunchedEffect(doc) {
        val d = doc ?: return@LaunchedEffect

        // Show something immediately. Measuring a thousand pages means a thousand openPage calls,
        // and making the document wait on all of them before anything appears is the wrong
        // trade: assume the first page's geometry, then correct it in the background.
        val first = previewDim ?: withContext(Dispatchers.IO) {
            runCatching { d.source.pageDim(0) }.getOrNull()
        } ?: PageDim(612f, 792f)
        pageDims = List(d.pageCount) { first }

        // A music book is single-page mode and overwhelmingly uses one page size. Scanning every
        // page here opens every PDF page serially, delaying instrument switches and competing with
        // audio/background reading for no visible gain. Non-music documents still need exact
        // mixed-size geometry for continuous layouts.
        if (d.pageCount > 1 && !com.inkslate.AppFlavor.musicView) {
            val started = System.currentTimeMillis()
            val measured = withContext(Dispatchers.IO) {
                (0 until d.pageCount).map { runCatching { d.source.pageDim(it) }.getOrNull() ?: first }
            }
            if (measured != pageDims) pageDims = measured
            EventLog.info(
                "open",
                "Measured ${d.pageCount} pages in ${System.currentTimeMillis() - started}ms"
            )
        }
    }

    /**
     * Whiteboards made before the unbounded flag still carry enough metadata to prove that their
     * paper belongs to InkSlate. Upgrade them only after the saved camera has been restored and
     * the recovery guard has inspected their original sidecar. This removes their artificial page
     * edge without making a large notebook prepare its entire coordinate space during frame one.
     */
    LaunchedEffect(doc, strokesLoaded, positionRestored, recoveryChecked) {
        val d = doc ?: return@LaunchedEffect
        val old = d.ink.canvas ?: return@LaunchedEffect
        if (!strokesLoaded || !positionRestored || !recoveryChecked || writesFrozen) return@LaunchedEffect
        if (!old.paperIsOurs || old.isUnbounded) return@LaunchedEffect
        val upgraded = old.copy(unbounded = true)
        d.ink = d.ink.copy(canvas = upgraded)
        host.views.forEach { it.view?.canvas = upgraded }
        pendingWrite = true
        writeState = WriteState.UNSAVED
        val saved = withContext(Dispatchers.IO) { repo.saveWorking(d) }
        if (saved) {
            dirty = false
            unbaked = true
            EventLog.info("canvas", "${d.file.name}: removed legacy whiteboard edges")
        } else {
            dirty = true
            EventLog.warn("canvas", "${d.file.name}: could not persist unbounded whiteboard upgrade")
        }
    }

    // Declare the pages to each surface as soon as their geometry is known, and render what each
    // one shows. Per view, because two views of one document look at different pages - and each
    // surface holds pictures of only the pages it is showing.
    for (slot in host.views) {
        androidx.compose.runtime.key(slot.index) {
            // Keyed on the surface as well as the data. Without that, an effect that ran before the
            // surface existed simply did nothing and was never retried, leaving a document with no
            // pages at all - a permanently blank white screen that no amount of scrolling recovers.
            // A surface is made again each time its view comes back on screen, so this is also
            // where it picks up where it was looking.
            LaunchedEffect(doc, pageDims, layout, slot.view) {
                val d = doc ?: return@LaunchedEffect
                if (pageDims.isEmpty()) return@LaunchedEffect
                val view = slot.view ?: return@LaunchedEffect
                view.canvas = d.ink.canvas
                view.setLayout(layout)
                view.setPages(
                    pageDims.map { (it ?: PageDim(612f, 792f)).let { p -> p.width to p.height } },
                    resetView = true
                )
                pageBitmap?.takeIf { !it.isRecycled }?.let { preview ->
                    view.setPageBitmap(previewPage.coerceIn(0, d.pageCount - 1), preview, minOf(renderWidthPx, 1024))
                    pageBitmap = null
                }

                // Put the camera back, now that there is something to put it back onto. The camera
                // restores zoom and scroll together and knows nothing about pages, which is what
                // makes it work on a canvas as well as on a chapter; the page is the fallback for
                // documents saved before the camera was recorded.
                if (slot.index == 0 && !positionRestored) {
                    positionRestored = true
                    // A page asked for from outside - a band-pack part, another tablet - wins
                    // over the remembered view.
                    val restored = pendingCamera?.let { view.restoreCamera(it) } == true
                    if (!restored && pendingPage in 1 until d.pageCount) view.goToPage(pendingPage)
                    if (restored || pendingPage > 0) {
                        EventLog.info(
                            "open",
                            "Resumed ${d.file.name} at " +
                                (if (restored) "the saved view" else "page ${pendingPage + 1}")
                        )
                    }
                    pendingCamera = null
                    pendingPage = -1
                } else {
                    val place = slot.savedPlace
                    if (place == null || !view.restorePlace(place)) slot.savedCamera?.let { view.restoreCamera(it) }
                    slot.savedPlace = null
                    slot.savedCamera = null
                }
                EventLog.info(
                    "open",
                    "Declared ${pageDims.size} page(s) for ${d.file.name}, layout ${layout.name}"
                )
                slot.visiblePages = listOf(view.currentPage)
                slot.wantedPages = listOf(view.currentPage)
                slot.renderNonce++
            }

            // Render what is visible, and keep doing so.
            //
            // The previous version remembered which pages it had *asked* for and never asked
            // twice. A render that failed - which on a long textbook eventually happens under
            // memory pressure - left that page marked as requested with no bitmap, so it could
            // never be retried and stayed blank forever. Whether a page has a bitmap is now the
            // only state consulted, which makes this self-healing: anything missing, for any
            // reason, is simply rendered again.
            LaunchedEffect(doc, renderWidthPx, slot, layout) {
                val d = doc ?: return@LaunchedEffect
                EventLog.info("open", "Render loop started for ${d.file.name} at ${renderWidthPx}px")
                // The surface is part of what this observes. Reading it inside the collector would
                // not re-trigger anything, so an emission that arrived before the surface was
                // ready used to be lost.
                // PdfRenderer cannot be interrupted mid-page. A retry tick must not cancel
                // delivery of its result. Recheck the window between jobs instead.
                snapshotFlow { Triple(slot.view, slot.wantedPages, slot.renderNonce) }
                    .collect { (view, pages, _) ->
                        if (view == null || view.pageCount == 0) return@collect
                        // Two views on screen share the memory one used to have to itself.
                        val budget = bitmapBudgetBytes / host.views.count { it.view != null }.coerceAtLeast(1)

                        val visible = slot.visiblePages.ifEmpty { listOf(view.currentPage) }
                        val pdf = d.source is com.inkslate.pdf.PdfPageSource
                        val requests = pageRenderPlan(pages, visible, view.currentPage, layout,
                            renderWidthPx, pdf, view::bitmapQuality)
                        var settling = layout.isContinuous && pdf
                        for ((index, widthPx, preview) in requests) {
                            // Let a fast throw pass before spending time on sharp upgrades.
                            if (settling && !preview && index in visible && view.hasBitmap(index)) {
                                settling = false
                                delay(64)
                            }
                            if (slot.view !== view || pages != slot.wantedPages || visible != slot.visiblePages) break
                            if (index !in 0 until d.pageCount) continue
                            if (view.bitmapQuality(index) >= widthPx) continue

                            val renderStarted = android.os.SystemClock.elapsedRealtime()
                            val result = withContext(Dispatchers.IO) {
                                runCatching { d.source.renderPage(index, widthPx) }
                            }
                            if (slot.view !== view || index !in slot.wantedPages) {
                                result.getOrNull()?.recycle()
                                return@collect
                            }
                            val renderMs = android.os.SystemClock.elapsedRealtime() - renderStarted
                            RenderStats.recordPageRender(renderMs)
                            if (index == view.currentPage || renderMs >= 250) {
                                val rt = Runtime.getRuntime()
                                val used = (rt.totalMemory() - rt.freeMemory()) / 1048576
                                EventLog.info(
                                    "render",
                                    "${d.file.name} page ${index + 1} rendered in ${renderMs}ms at ${widthPx}px; " +
                                        "heap ${used}/${rt.maxMemory() / 1048576}MB, ${view.residentPageCount()} page(s) resident"
                                )
                            }
                            val bmp = result.getOrNull()
                            if (bmp == null) {
                                // The normal request follows a failed preview. Never discard
                                // a working preview just because the upgrade ran out of memory.
                                if (preview || view.hasBitmap(index)) continue
                                result.exceptionOrNull()?.let {
                                    CrashLog.note(context, "renderPage($index)", it)
                                    EventLog.error("render", "Page ${index + 1} failed: ${it.message}")
                                }
                                // Free everything that is not on screen and try this page once
                                // more. Running out of memory is the usual cause, and it is
                                // recoverable.
                                view.retainBitmaps(visible, 0L)
                                val retry = withContext(Dispatchers.IO) {
                                    runCatching { d.source.renderPage(index, renderWidthPx / 2) }.getOrNull()
                                }
                                if (slot.view !== view || index !in slot.wantedPages) {
                                    retry?.recycle()
                                    return@collect
                                }
                                view.setPageBitmap(index, retry, widthPx)
                                if (retry == null) {
                                    EventLog.error("render", "Page ${index + 1} still blank after retry")
                                    if (index == view.currentPage) renderFailed = true
                                } else {
                                    EventLog.warn("render", "Page ${index + 1} rendered at reduced resolution")
                                }
                            } else {
                                view.setPageBitmap(index, bmp, widthPx)
                                if (focused && index == view.currentPage) com.inkslate.ui.TurnClock.shown("drawn on arrival")
                                if (index == view.currentPage) renderFailed = false
                            }
                            // Evict between pages. Waiting until every read-ahead page had been
                            // rendered allowed several full ARGB pages to coexist and OOM first.
                            view.retainBitmaps(slot.visiblePages, budget)
                        }

                        // Hold a margin of pages around the viewport, bounded by memory rather than
                        // by a page count, so scrolling back a page does not force a re-render.
                        view.retainBitmaps(slot.visiblePages, budget)
                        RenderStats.pagesResident = host.views.sumOf { it.view?.residentPageCount() ?: 0 }
                    }
            }
        }
    }

    // ---- autosave ------------------------------------------------------------

    val settings = remember(doc) {
        doc?.let { prefs.effectiveFor(it.file.absolutePath) } ?: prefs.global()
    }

    LaunchedEffect(doc, settings.autosave, settings.autosaveSeconds) {
        if (!settings.autosave) return@LaunchedEffect
        while (true) {
            delay(settings.autosaveSeconds * 1000L)
            val d = doc ?: continue
            if (!dirty) continue
            if (!strokesLoaded) continue
            d.updateAll(model.snapshot(), callerHoldsWholeDocument = true)
            val ok = withContext(Dispatchers.IO) { repo.saveWorking(d) }
            if (ok) { dirty = false; unbaked = true }
        }
    }

    /**
     * Push the marks into the document. Cheap; safe to call often.
     *
     * Never before the document's marks have been handed to the model. Until then it is empty for
     * a perfectly ordinary reason, and writing that back deletes the document.
     */
    fun syncPage() {
        val d = doc ?: return
        if (!strokesLoaded) return
        // While the pages are being rearranged, the view still holds the old pages' strokes and
        // the document is about to hold the new ones. Pushing one into the other would put every
        // mark on the page it used to be on.
        if (restructuring) return
        val before = d.ink
        d.updateAll(model.snapshot(), callerHoldsWholeDocument = true)
        if (d.ink.circuits !== model.circuits && d.ink.circuits != model.circuits) {
            d.ink = d.ink.copy(
                circuits = model.circuits,
                modifiedUtc = maxOf(d.ink.modifiedUtc, model.circuits.values.maxOfOrNull { it.updatedUtc } ?: 0),
                modifiedBy = d.deviceTag
            )
        }
        // Whatever this turned up is the same thing closing asks about, so the indicator has to
        // hear about it too. Otherwise the bar can read "saved" while leaving still has work to
        // do - which is exactly the state that makes the label worth nothing.
        if (d.ink !== before && d.ink !== d.savedInk) {
            pendingWrite = true
            writeState = WriteState.UNSAVED
        }
    }

    /**
     * Run something that writes the document, without the watcher taking it for someone else.
     *
     * Every save renames a rewritten file into place, and the folder watch reports that exactly
     * as it reports a copy syncing in. The two used to be told apart by comparing fingerprints
     * afterwards, which only works if our write finishes before the watcher gets round to
     * looking - and an overwrite writes the file twice, seconds apart, because the pages and the
     * embedded handwriting are written separately. The watcher fingerprinted the file in the gap,
     * found it changed, and announced that another device had touched it. That is why saving
     * reliably accused itself.
     *
     * Holding a marker for the whole operation, and taking the new fingerprint at the end of it,
     * is what actually separates our writes from everyone else's.
     */
    suspend fun <T> writingDocument(block: suspend () -> T): T {
        selfWrites++
        try {
            return block()
        } finally {
            ourStamp = withContext(Dispatchers.IO) { PageSources.fingerprint(file) }
            selfWrites--
        }
    }

    /**
     * Write the handwriting to the app's own store. Cheap, invisible, and safe to call often.
     *
     * This does not touch the document. That happens in [bakeDocument].
     */
    fun persistWorking(onDone: (Boolean) -> Unit = {}) {
        val d = doc ?: return
        // Nothing loaded means nothing to write, and writing anyway is how an untouched
        // document emptied itself simply by being opened and closed again.
        if (!strokesLoaded) { onDone(true); return }
        // The working copy is where the recovery snapshots come from. Replacing it with a state
        // we have just flagged as incomplete is how the evidence gets rotated out of history.
        if (writesFrozen) { onDone(false); return }
        syncPage()
        scope.launch {
            val ok = withContext(Dispatchers.IO) { repo.saveWorking(d) }
            if (ok) { dirty = false; unbaked = true }
            onDone(ok)
        }
    }

    /**
     * Tell the link that a write of this document has just finished, and what went into it.
     *
     * What the write held is what the save recorded as saved - the snapshot the write was built
     * from - not whatever is on screen now, which may already hold the next stroke.
     */
    suspend fun linkWritten(d: OpenDocument, tookMs: Long = 0L) {
        val written = d.savedInk ?: return
        d.diskInk = written
        val session = link ?: return
        val now = System.currentTimeMillis()
        val rev = withContext(Dispatchers.IO) { FileRevision.of(d.file) }
        if (rev == null) {
            session.writeFailed(now)
            return
        }
        session.written(rev, written, now)
        AppPeers.hub.wrote(written.docId, session.lastWrite)
        linkStatus = session.status(now)
    }

    /**
     * Bring the document on disk up to date, quietly.
     *
     * Same path as the Save button, minus the parts that only make sense when a person asked:
     * no backup - twenty rolling copies of a file that is written every time the pen pauses is
     * not a version history, it is a disk leak - and no message, because nothing happened that
     * the user needs told about.
     *
     * Cheap because of what came before it: only the pages whose ink moved are rebuilt, and the
     * result is appended rather than the whole document written out again. Called while the
     * document is open, so that closing it, or losing the app, finds the file already finished.
     */
    suspend fun writeThrough(): WriteOutcome {
        val d = doc ?: return WriteOutcome.FAILED
        if (!strokesLoaded) return WriteOutcome.FAILED
        if (writesFrozen) return WriteOutcome.FAILED
        val rules = prefs.effectiveFor(d.file.absolutePath).copy(mode = SaveMode.OVERWRITE)
        syncPage()
        if (d.ink === d.savedInk) {
            pendingWrite = false
            writeState = WriteState.SAVED
            link?.diskAlreadyHolds(d.ink)
            return WriteOutcome.NOTHING
        }
        writeState = WriteState.SAVING
        // Timed, so the link knows what writing this document costs and can leave a gap to match.
        val startedAt = System.currentTimeMillis()
        val ok = writingDocument {
            withContext(Dispatchers.IO) {
                repo.saveWorkingQuietly(d)
                repo.export(d, rules.copy(backupOnOverwrite = false), recordHistory = false)
            }
        }
        val tookMs = System.currentTimeMillis() - startedAt
        if (ok is SaveResult.Written) {
            linkWritten(d, tookMs)
            // Only settled if nothing arrived while it was being written. The write covered the
            // document as it was when it started, not as it is now.
            if (d.ink === d.savedInk) {
                pendingWrite = false
                dirty = false
                unbaked = false
                writeState = WriteState.SAVED
            }
            fileRepo.invalidateThumb(d.file)
            return WriteOutcome.WRITTEN
        }
        writeState = WriteState.UNSAVED
        return if (ok == SaveResult.NothingToDo) WriteOutcome.NOTHING else WriteOutcome.FAILED
    }

    /**
     * The link's heartbeat, and the document written out once the hand comes off the page.
     *
     * Not on a fixed interval: a write while someone is mid-sentence is the one moment it could
     * be felt. Whether to write at all is the link's answer - alone, it is whenever there is
     * something new; with another device holding the document open, only when this device is the
     * one agreed to write it and its disk has the other device's latest write.
     */
    LaunchedEffect(doc, strokesLoaded) {
        if (doc == null || !strokesLoaded) return@LaunchedEffect
        while (true) {
            delay(400)
            val d = doc ?: continue
            val session = link ?: continue
            syncPage()
            val now = System.currentTimeMillis()
            val free = !writesFrozen && selfWrites == 0 && !leaving
            // How long a pause counts as one depends on what a write of this document costs.
            val idle = free && now - lastEditAt >= session.idleNeededMs()
            if (session.tick(now, d.ink, idle)) {
                if (!free || writeThrough() != WriteOutcome.WRITTEN) {
                    session.writeFailed(System.currentTimeMillis())
                }
            }
            linkStatus = session.status(System.currentTimeMillis())
        }
    }

    /**
     * Write on the way to the background, which is the last moment anything of ours runs.
     *
     * A process killed for memory while the app is behind another one gets no further warning
     * than this. It does not cover a hard crash - nothing does - but the handwriting is in the
     * journal either way, and this is what makes the *document* current rather than only
     * recoverable.
     */
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, doc) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            // Words typed but not yet on the page would be lost with the app; put them there.
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) finishTextBox()
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && pendingWrite &&
                link?.mayWriteNow(System.currentTimeMillis()) != false
            ) {
                scope.launch { writeThrough() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    /**
     * Put what arrived from another device - over the link, or in the file - on the page.
     *
     * The strokes on screen are pushed into the document first by the caller ([syncPage]), so this
     * replaces nothing that has not already been folded in.
     */
    fun takeIn(next: InkDocument) {
        val d = doc ?: return
        if (next === d.ink) return
        val canvasBefore = d.ink.canvas
        d.ink = next
        host.views.forEach { it.view?.pageCrops = next.pageCrops }
        model.setStrokes(d.allStrokes(), next.circuits)
        if (next.canvas != canvasBefore) host.views.forEach { it.view?.canvas = next.canvas }
        bookmarks = next.bookmarks
        dirty = true
        pendingWrite = true
        writeState = WriteState.UNSAVED
    }

    // Markings brought across from another app (InkSheets' MobileSheets import), put on the pages
    // the first time the document is open here. Nothing happens when they are already on.
    LaunchedEffect(doc, strokesLoaded) {
        val d = doc ?: return@LaunchedEffect
        if (!strokesLoaded || restructuring) return@LaunchedEffect
        syncPage()
        val imported = withContext(Dispatchers.IO) {
            com.inkslate.core.Perform.withImported(d.ink, file.absolutePath) { p ->
                runCatching { d.source.pageDim(p) }.getOrNull()?.let { it.width to it.height }
            }
        }
        imported?.let {
            EventLog.info("open", "${file.name}: brought in markings from another app")
            takeIn(it)
        }
    }

    LaunchedEffect(externalTick) {
        if (externalTick == 0 || doc == null) return@LaunchedEffect
        // Sync writes arrive as a burst - a temporary file, a rename, a timestamp touch - so let
        // it settle rather than asking three times about one arrival.
        delay(1200)
        // Our own saves land here too, and saving a marked-up document is not instantaneous.
        // Judging the file while we are still part-way through writing it is how a save came to
        // report itself as an arrival from another device.
        while (selfWrites > 0) delay(250)
        if (!file.isFile) return@LaunchedEffect          // mid-rename; the next event will tell us
        val stamp = withContext(Dispatchers.IO) { PageSources.fingerprint(file) }
        if (stamp == ourStamp || stamp == ignoredStamp) return@LaunchedEffect

        // Every save of ours changes the length and the timestamp. The handwriting still being
        // the handwriting we put there is what says this was ours.
        val stillOurs = withContext(Dispatchers.IO) { repo.documentStillOurs(file) }
        if (stillOurs) {
            ourStamp = stamp
            return@LaunchedEffect
        }
        val rev = withContext(Dispatchers.IO) { FileRevision.of(file) }
        val arrived = withContext(Dispatchers.IO) { repo.inkInFile(file) }
        val d = doc ?: return@LaunchedEffect
        val session = link ?: return@LaunchedEffect
        ourStamp = stamp

        // Pages rearranged in InkSlate on another device carry a record of how, which is what lets
        // the handwriting here follow them - see [DocumentSync.Arrival.pagesChanged] below.
        val rearrangedHere = arrived != null && arrived.docId == d.ink.docId &&
            arrived.layout != d.ink.layout
        // Pages added, removed or resized by anything else. Marks cannot be laid onto pages that
        // are not the pages they were drawn on, so that is still a question for the user.
        val sameShape = arrived == null || rearrangedHere || (
            arrived.source.pageCount == d.ink.source.pageCount &&
                arrived.pageSizes.size == d.ink.pageSizes.size
            )
        if (!sameShape) {
            EventLog.warn("sync", "${file.name} changed shape on disk while it was open")
            persistWorking()
            // Music reloads and merges without asking: the answer is always the same.
            if (com.inkslate.AppFlavor.musicView) reloadNonce++ else externalChange = true
            return@LaunchedEffect
        }

        syncPage()
        val arrival = session.diskChanged(rev, { arrived }, d.ink, System.currentTimeMillis())
        if (arrival.pagesChanged) {
            // The file has the new pages; the handwriting here is still laid out for the old ones.
            // The working copy is kept as it is and the document opened again, and opening folds
            // the two together - bringing every mark made here onto the page it was made on,
            // wherever that page went.
            EventLog.info("sync", "${file.name}: pages were rearranged on another device; reloading")
            restructuring = true
            withContext(Dispatchers.IO) { repo.saveWorkingQuietly(d) }
            reloadNonce++
            snackbar.showSnackbar("Pages were rearranged on your other device")
            return@LaunchedEffect
        }
        if (arrival.merged) {
            takeIn(arrival.ink)
            EventLog.info("sync", "${file.name}: folded in changes that arrived while it was open")
            // Worth saying only when nothing came over the link: then it is news. When the other
            // device is linked, what the file brings was already on the page.
            if (session.openPeers().isEmpty() && !com.inkslate.AppFlavor.musicView) {
                snackbar.showSnackbar("Folded in handwriting from another device")
            }
        }
        if (arrived != null) d.diskInk = arrived
        // The file now holds everything on screen, so it is this document: nothing left to write.
        if (arrival.holdsEverything && d.ink === arrival.ink && d.ink !== d.savedInk) {
            d.savedSignatures = com.inkslate.data.pageSignatures(d.ink, d.pageCount)
            d.savedInk = d.ink
            pendingWrite = false
            unbaked = false
            writeState = WriteState.SAVED
        }
        linkStatus = session.status(System.currentTimeMillis())
    }

    /**
     * Write the handwriting into the document itself, so it travels with the file.
     *
     * Called on an explicit save and on the way out - the two moments the user named. The working
     * copy is written first and kept afterwards, so a document that cannot be written to (read
     * only, a format that cannot carry a payload, a storage provider having a bad day) costs
     * nothing beyond a warning.
     */
    fun bakeDocument(onDone: (Boolean) -> Unit = {}) {
        // Whoever is waiting on this hears back even when there is nothing to bake.
        val d = doc ?: run { onDone(true); return }
        if (!strokesLoaded) { onDone(true); return }
        syncPage()
        scope.launch {
            val ok = writingDocument {
                withContext(Dispatchers.IO) {
                    repo.saveWorking(d)
                    repo.bakeInto(d)
                }
            }
            ok.fold(
                onSuccess = {
                    dirty = false
                    unbaked = false
                    onDone(true)
                },
                onFailure = {
                    // Deliberately loud. The handwriting is safe in the working store, but the
                    // user needs to know it is not in the file they are about to sync or hand in.
                    dirty = false
                    snackbar.showSnackbar(
                        "Kept your handwriting, but could not write it into " +
                            "${d.file.name}: ${it.message}"
                    )
                    onDone(false)
                }
            )
        }
    }

    /**
     * Hand a finished export to whatever the user picked.
     *
     * Sharing needs a URI the other app is allowed to read, which is why the file is built into
     * this app's cache and served through the file provider rather than shared from wherever it
     * happens to live - a path on shared storage is not something another app can be granted.
     */
    fun sendExported(target: java.io.File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", target
            )
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = if (target.extension.equals("pdf", true)) "application/pdf" else "image/*"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, target.name)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                android.content.Intent.createChooser(send, "Send " + target.name)
            )
        }.onFailure {
            scope.launch { snackbar.showSnackbar("Could not send it: " + it.message) }
        }
    }

    // A picture on the page, saved as a PNG of its own wherever the person picks - the only time
    // a capture becomes a file. Cropped the way it shows on the page.
    var pendingPicture by remember { mutableStateOf<com.inkslate.core.Stroke?>(null) }
    val savePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val picture = pendingPicture
        pendingPicture = null
        val id = picture?.imageId
        if (uri == null || picture == null || id == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val whole = imageStore.bytes(id) ?: error("That picture is not on this device yet")
                    val bytes = if (!picture.isCropped) whole else {
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(whole, 0, whole.size)
                            ?: error("Could not read the picture")
                        val c = picture.cropPixels(bmp.width, bmp.height)
                        val cut = if (c == null) bmp else android.graphics.Bitmap.createBitmap(bmp, c[0], c[1], c[2] - c[0], c[3] - c[1])
                        java.io.ByteArrayOutputStream().also { cut.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                    }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Could not write there")
                }
            }
            ok.fold(
                onSuccess = { snackbar.showSnackbar("Picture saved") },
                onFailure = { snackbar.showSnackbar(it.message ?: "Could not save the picture") }
            )
        }
    }

    // Writes a finished export to wherever the system picker landed. The document itself is
    // already built by this point; all that is left is to copy the bytes across.
    val saveToLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(
            // A concrete type, not a wildcard: some document providers refuse "image/*" and
            // create a file with no extension, which then will not open anywhere.
            when (file.extension.lowercase()) {
                "pdf" -> "application/pdf"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "jpg", "jpeg" -> "image/jpeg"
                else -> "application/pdf"
            }
        )
    ) { uri ->
        val source = pendingExport
        pendingExport = null
        if (uri == null || source == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        source.inputStream().use { it.copyTo(out) }
                    } ?: error("Could not write there")
                }
            }
            ok.fold(
                onSuccess = { snackbar.showSnackbar("Saved " + source.name) },
                onFailure = { snackbar.showSnackbar(it.message ?: "Could not save it") }
            )
        }
    }

    // A single picture, to wherever the person picks. The document's own launcher above asks the
    // provider for the document's type, which would hand a PNG a .pdf name.
    val savePngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val source = pendingExport
        pendingExport = null
        if (uri == null || source == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        source.inputStream().use { it.copyTo(out) }
                    } ?: error("Could not write there")
                }
            }
            ok.fold(
                onSuccess = { snackbar.showSnackbar("Saved " + source.name) },
                onFailure = { snackbar.showSnackbar(it.message ?: "Could not save it") }
            )
        }
    }

    // Several pictures at once go into a folder the person picks, rather than one picker each.
    var pendingExports by remember { mutableStateOf<List<java.io.File>?>(null) }
    val saveToFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { tree ->
        val files = pendingExports
        pendingExports = null
        if (tree == null || files.isNullOrEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                        tree, android.provider.DocumentsContract.getTreeDocumentId(tree)
                    )
                    files.forEach { f ->
                        val made = android.provider.DocumentsContract.createDocument(
                            context.contentResolver, parent, "image/png", f.nameWithoutExtension
                        ) ?: error("Could not write " + f.name + " there")
                        context.contentResolver.openOutputStream(made)?.use { out ->
                            f.inputStream().use { it.copyTo(out) }
                        } ?: error("Could not write " + f.name + " there")
                    }
                }
            }
            ok.fold(
                onSuccess = { snackbar.showSnackbar("Saved ${files.size} pictures") },
                onFailure = { snackbar.showSnackbar(it.message ?: "Could not save them") }
            )
        }
    }

    fun sendExportedAll(targets: List<java.io.File>) {
        runCatching {
            val uris = ArrayList(targets.map {
                androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", it)
            })
            val send = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/png"
                putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(send, "Send ${targets.size} pictures"))
        }.onFailure {
            scope.launch { snackbar.showSnackbar("Could not send them: " + it.message) }
        }
    }

    /**
     * Build the export the dialog asked for, then do the thing it asked for with it.
     *
     * Always written into the cache first, whatever the destination. That is required for
     * sharing, it is what the system picker copies from, and for "keep it here" it costs one
     * extra copy of a file that has just been written anyway - which is a fair price for one code
     * path instead of three.
     */
    /** Put a shape or stamp in hand, with its own settings, and move it to the front of the tray. */
    fun armKind(kind: com.inkslate.core.Stamps.Kind) {
        tools.editStampShelf { it.used(kind) }
        drawingView.value?.armStamp(kind, tools.stampOptionsFor(kind))
        traySymbols = false
    }

    /** Opening the tray puts the last shape back in hand, so "another one of those" is one tap. */
    fun openTray() {
        finishOneShotSelection()
        drawingView.value?.clearSelection()
        trayOpen = true
        traySymbols = false
        if (armedItem == null) tools.stampShelf.lastKind?.let(::armKind)
    }

    fun closeTray() {
        trayDisarming = true
        if (armedItem !is DrawingView.Placement.ImageItem) drawingView.value?.disarmPlacement()
        trayDisarming = false
        trayOpen = false
        traySymbols = false
        armedSettings = null
    }

    /** Close the settings of a stamp on the page, recording everything changed as one undo. */
    fun endPlacedSettings() {
        if (placedSettings == null) return
        placedSettings = null
        drawingView.value?.endStampEdit()
        dirty = true; undoTick++
    }

    fun leaveCircuit(mode: InputMode = tools.activeMode) {
        if (mode !in circuitTools) return
        circuitTools = circuitTools - mode
        circuitSelection = null
        editingCircuitComponent = null
        host.views.forEach { it.view?.circuitTools = circuitTools }
    }

    fun chooseCircuitTool(mode: InputMode, tool: CircuitTool) {
        circuitTools = circuitTools + (mode to tool)
        host.views.forEach { it.view?.circuitTools = circuitTools }
    }

    fun toggleCircuit(mode: InputMode = tools.activeMode) {
        if (mode in circuitTools) { leaveCircuit(mode); return }
        if (!circuitAvailable || restructuring || writesFrozen || mode.isStylusButton) return
        finishTextBox()
        finishOneShotSelection()
        endPlacedSettings()
        closeTray()
        host.views.forEach {
            it.view?.clearSelection()
            it.view?.disarmPlacement()
        }
        chooseCircuitTool(mode, CircuitTool.Build)
    }

    fun runExport(request: ExportRequest) {
        val d = doc ?: return
        syncPage()
        scope.launch {
            exporting = true
            val extension =
                if (PageSources.isPdf(d.file)) "pdf"
                else d.file.extension.ifBlank { "png" }
            val staging = java.io.File(context.cacheDir, "exports").also { it.mkdirs() }
            // Anything still here is a previous export that has already been sent or saved.
            withContext(Dispatchers.IO) {
                staging.listFiles()?.forEach { f ->
                    if (f.lastModified() < System.currentTimeMillis() - 3600_000L) f.delete()
                }
            }
            val staged = java.io.File(staging, request.baseName + "." + extension)
            if (d.ink !== d.savedInk) withContext(Dispatchers.IO) { repo.saveWorking(d) }
            val built = withContext(Dispatchers.IO) {
                repo.exportTo(
                    d, staged, request.pages, request.flatten,
                    request.visibleLayers, request.layerOpacities
                )
            }
            // Pictures are drawn from the flattened PDF just built, then it goes: what is sent
            // is the pictures alone.
            val outputs: Result<List<java.io.File>> = if (request.asPng) built.mapCatching { pdf ->
                withContext(Dispatchers.IO) {
                    val numbers = (request.pages?.filter { it in 0 until d.pageCount }?.distinct()?.sorted()
                        ?: (0 until d.pageCount).toList()).map { it + 1 }
                    val dir = java.io.File(staging, "png-" + System.currentTimeMillis())
                    com.inkslate.pdf.PngPages.write(pdf, dir, request.baseName, numbers).also { pdf.delete() }
                }
            } else built.map { listOf(it) }
            exporting = false
            outputs.fold(
                onSuccess = { produced ->
                    when (request.destination) {
                        ExportDestination.SHARE ->
                            if (produced.size == 1) sendExported(produced.first()) else sendExportedAll(produced)
                        ExportDestination.PICK_FOLDER -> {
                            val one = produced.singleOrNull()
                            runCatching {
                                if (one != null) {
                                    pendingExport = one
                                    if (request.asPng) savePngLauncher.launch(one.name) else saveToLauncher.launch(one.name)
                                } else {
                                    pendingExports = produced
                                    saveToFolderLauncher.launch(null)
                                }
                            }.onFailure {
                                pendingExport = null
                                pendingExports = null
                                snackbar.showSnackbar("No file picker on this device")
                            }
                        }
                        ExportDestination.BESIDE -> {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val dir = d.file.parentFile!!
                                    produced.map { made ->
                                        var out = java.io.File(dir, made.name)
                                        var n = 2
                                        while (out.exists()) {
                                            out = java.io.File(dir, made.nameWithoutExtension + " (" + n + ")." + made.extension)
                                            n++
                                        }
                                        made.copyTo(out)
                                        out
                                    }
                                }
                            }
                            result.fold(
                                onSuccess = { written ->
                                    written.forEach { fileRepo.invalidateThumb(it) }
                                    snackbar.showSnackbar(
                                        if (written.size == 1) "Saved " + written.first().name + " here"
                                        else "Saved ${written.size} pictures here"
                                    )
                                },
                                onFailure = {
                                    snackbar.showSnackbar(it.message ?: "Could not save it")
                                }
                            )
                        }
                    }
                },
                onFailure = { snackbar.showSnackbar(it.message ?: "Export failed") }
            )
        }
    }

    /**
     * Put a picture on the page.
     *
     * Armed rather than dropped in the middle: the space a photograph of your working belongs in
     * is a space you left for it, and only you know where that is.
     */
    fun placePicture(uri: android.net.Uri, label: String) {
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { PictureImport.decode(context, uri) }
            if (bmp == null) {
                snackbar.showSnackbar("Could not read that picture")
                return@launch
            }
            val aspect = bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f)
            val id = withContext(Dispatchers.IO) { imageStore.put(bmp) }
            bmp.recycle()
            if (id == null) {
                snackbar.showSnackbar("Could not store that picture")
                return@launch
            }
            drawingView.value?.armImage(id, aspect, label)
            dirty = true
        }
    }

    val picturePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) placePicture(uri, "Picture") }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { taken ->
        val f = cameraFile
        cameraFile = null
        if (taken && f != null) placePicture(android.net.Uri.fromFile(f), "Photo")
    }

    fun takePhoto() {
        val prepared = PictureImport.cameraTarget(context)
        if (prepared == null) {
            scope.launch { snackbar.showSnackbar("Could not prepare the camera") }
            return
        }
        cameraFile = prepared.first
        runCatching { cameraLauncher.launch(prepared.second) }.onFailure {
            cameraFile = null
            scope.launch { snackbar.showSnackbar("No camera app on this device") }
        }
    }

    /**
     * Write the document because the user asked.
     *
     * Deliberately not subject to [writesFrozen]. The freeze exists to stop the app committing a
     * state it has itself flagged as suspect without anyone deciding to; a person pressing Save
     * is that decision, and refusing them would leave no way to keep what is on the page.
     */
    fun doExport(mode: SaveMode, onDone: () -> Unit = {}) {
        val d = doc ?: return
        syncPage()
        // Another device writes this document while it has it open. Overwriting it from here as
        // well would be a rival file; asking the link hands the writing over first, and the next
        // write - which carries everything on this page - happens here.
        val session = link
        if (mode == SaveMode.OVERWRITE && session != null &&
            !session.mayWriteNow(System.currentTimeMillis())
        ) {
            session.requestSave()
            scope.launch {
                snackbar.showSnackbar("Saving once your other device hands the document over")
            }
            // The working copy first, whatever happens next - this may be the way out.
            scope.launch {
                withContext(Dispatchers.IO) { repo.saveWorkingQuietly(d) }
                onDone()
            }
            return
        }
        // Saving on purpose settles the question the freeze was holding open.
        writesFrozen = false
        scope.launch {
            val pressedAt = System.currentTimeMillis()
            val effective = prefs.effectiveFor(d.file.absolutePath).copy(mode = mode)
            // The working copy is a full serialisation of every stroke. Skipped when the document
            // has not moved since it was last written, which after the background write-through
            // is most of the time - it was the remaining wait on a close that had nothing to do.
            if (d.ink !== d.savedInk) withContext(Dispatchers.IO) { repo.saveWorking(d) }
            val workingAt = System.currentTimeMillis()
            var exportedAt = workingAt
            val result = writingDocument {
                withContext(Dispatchers.IO) { repo.export(d, effective) }
                    .also { exportedAt = System.currentTimeMillis() }
            }
            // Every part of a save from the moment it was asked for, so a slow one says where the
            // time went - the export's own line only covers the export.
            val doneAt = System.currentTimeMillis()
            EventLog.info(
                "save",
                "${d.file.name}: ${result::class.simpleName} in ${doneAt - pressedAt}ms " +
                    "[working copy ${workingAt - pressedAt}ms, export ${exportedAt - workingAt}ms, " +
                    "after ${doneAt - exportedAt}ms]"
            )
            dirty = false
            // Overwriting writes the handwriting into the document as part of the export, so
            // there is nothing left for the exit-time bake to do.
            if (result is SaveResult.Written && !result.wasCopy) {
                unbaked = false
                linkWritten(d)
                // Without this the write on the way to the background sees work still pending
                // and does the whole thing again - which is most of what made leaving feel slow,
                // because the two are serialised and you wait for both.
                if (d.ink === d.savedInk) {
                    pendingWrite = false
                    writeState = WriteState.SAVED
                }
            }
            fileRepo.invalidateThumb(d.file)
            // The write is finished here. Showing the message waits until it times out, and
            // leaving used to wait for that too - four seconds of "Saving" over a save that had
            // taken a few milliseconds. A failure still waits: leaving would take the only word
            // of it off the screen.
            if (result !is SaveResult.Failed) onDone()
            when (result) {
                is SaveResult.Written -> snackbar.showSnackbar(
                    if (result.wasCopy) "Saved a copy: ${result.target.name}"
                    else "Overwrote ${result.target.name}" +
                        (result.backup?.let { " (backup kept)" } ?: "")
                )
                is SaveResult.Failed ->
                    snackbar.showSnackbar(result.error.message ?: "Save failed")
                SaveResult.NothingToDo ->
                    snackbar.showSnackbar("Nothing drawn yet, so nothing was exported")
            }
            if (result is SaveResult.Failed) onDone()
        }
    }

    /**
     * Leaving the document writes it out.
     *
     * Only when something actually changed: writing an unmodified document gains nothing, and
     * when the load had not finished it once cost everything.
     */
    /**
     * Write the finished document on the way out, not just the editable copy.
     *
     * Leaving used to embed the handwriting and stop there, which left the pages themselves
     * looking blank to anything that is not this app until the next explicit save. When the file
     * rules say to overwrite, closing now produces the same document the Save button does - the
     * marks on the page and the editable copy inside it - because that is what the file is for.
     *
     * Only for overwrite. A rule that says "always write a copy" means a new file per save, and
     * quietly making one every time the document is closed is not what anyone asked for.
     */
    fun finishAndClose() {
        finishTextBox()
        val d = doc
        // Frozen means the document on disk is the better copy of the two. Leaving writes
        // nothing at all, so closing and reopening is a way out rather than the thing that makes
        // the loss permanent.
        if (writesFrozen) { onClose(); return }
        if (d != null) {
            // The background write-through has usually already done this. Ask before waiting:
            // making someone watch a progress dialog for a file that is already finished is the
            // whole of what they notice.
            syncPage()
            if (d.ink === d.savedInk) { onClose(); return }
            // With the link, whether to write on the way out is its answer: a device that does not
            // write this document, or has not yet received the other device's latest write, leaves
            // the file alone - the working copy holds everything, and the next open writes it.
            val session = link
            if (session != null && !session.closing(d.ink, System.currentTimeMillis())) {
                leaving = true
                scope.launch {
                    withContext(Dispatchers.IO) { repo.saveWorkingQuietly(d) }
                    leaving = false
                    onClose()
                }
                return
            }
            leaving = true
            doExport(SaveMode.OVERWRITE) { leaving = false; onClose() }
        } else {
            // Nothing loaded - it could not be opened, or has not finished opening - so there is
            // nothing to write. This used to go through bakeDocument, which returns at once
            // without a document, so the tab's X did nothing and that tab could never be closed.
            EventLog.info("close", "Closed ${file.name} before it had loaded")
            onClose()
        }
    }

    /**
     * Leaving writes the document, and there is nothing to ask about.
     *
     * There used to be a prompt here, and a save button, and a rule deciding whether saving meant
     * overwriting or copying. All of it existed because the file could be behind what was on
     * screen. It cannot any more: the document is written as you work, so closing is either a
     * no-op or the last few hundred milliseconds of it. Handing someone a dialog about a decision
     * the app has already made for them is worse than making it silently.
     */
    /**
     * What pressing Save produces.
     *
     * The document itself is already being kept up to date as you work - that is what carries the
     * handwriting to the other devices - so this is not "write it down at last". It is the
     * deliberate act: overwrite, or lay down the copy to hand in, whichever this file's rules say.
     */
    fun saveByRule() {
        when (prefs.effectiveFor(file.absolutePath).mode) {
            SaveMode.ASK -> askMode = true
            SaveMode.COPY -> doExport(SaveMode.COPY)
            SaveMode.OVERWRITE -> doExport(SaveMode.OVERWRITE)
        }
    }

    fun leave() = finishAndClose()

    /**
     * Hand the finished document to whatever the assignment gets submitted through.
     *
     * The other half of arriving here from Canvas or Gmail, which the app has always handled and
     * never answered: the annotated PDF is a file on disk and there was no way out of the app
     * except a file manager. Written first, because sharing a document that is a stroke behind is
     * the one way this can be wrong.
     */
    fun shareDocument() {
        scope.launch {
            // Written first when this device may write it; otherwise the device that writes it
            // already has everything on this page, and writes it when its pen pauses.
            if (link?.mayWriteNow(System.currentTimeMillis()) != false) writeThrough()
            val d = doc ?: return@launch
            // A whiteboard's file is still its first page with the ink around it; what goes out
            // is a copy whose page holds all of it.
            val outgoing = if (PageSources.isPdf(d.file) && shareNeedsFittedCopy(d.ink.canvas)) {
                val staged = java.io.File(java.io.File(context.cacheDir, "exports").also { it.mkdirs() }, d.file.name)
                exporting = true
                val built = withContext(Dispatchers.IO) { repo.exportTo(d, staged, null, flatten = false) }
                exporting = false
                built.getOrElse {
                    snackbar.showSnackbar("Could not share ${d.file.name}: ${it.message}")
                    return@launch
                }
            } else d.file
            runCatching {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context, context.packageName + ".fileprovider", outgoing
                )
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = if (PageSources.isPdf(d.file)) "application/pdf" else "image/*"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    putExtra(android.content.Intent.EXTRA_SUBJECT, d.file.name)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    android.content.Intent.createChooser(send, "Send ${d.file.name}")
                )
            }.onFailure {
                snackbar.showSnackbar("Could not share ${d.file.name}: ${it.message}")
            }
        }
    }

    /**
     * Mark this version as one worth being able to come back to.
     *
     * Version history fills itself from explicit save points, and there are no explicit saves any
     * more. Without something like this the history would only ever hold the automatic writes,
     * which is a record of the last few minutes rather than of the decisions worth undoing.
     */
    fun checkpoint() {
        scope.launch {
            val d = doc ?: return@launch
            if (link?.mayWriteNow(System.currentTimeMillis()) != false) writeThrough()
            withContext(Dispatchers.IO) { repo.checkpoint(d) }
            snackbar.showSnackbar("Checkpointed ${d.file.name}")
        }
    }

    /**
     * The link to your other devices, while this document is open.
     *
     * One [DocumentSync] per opened document, plugged into the app's [LinkHub], which tells it
     * about every device already on the link and everything they say afterwards - on this thread.
     */
    DisposableEffect(doc, strokesLoaded) {
        val d = doc
        if (d == null || !strokesLoaded) return@DisposableEffect onDispose { }
        val session = DocumentSync(
            me = DeviceId.get(context),
            docId = d.ink.docId,
            fileName = d.file.name,
            disk = FileRevision.of(d.file),
            diskInk = d.diskInk,
            lastKnownWrite = AppPeers.hub.lastWrite(d.ink.docId),
            send = { peer, message -> AppPeers.send(peer, message) },
            log = { EventLog.info("link", it) },
            images = ImageLink(
                docId = d.ink.docId,
                have = { imageStore.exists(it) },
                serve = { peer, ids ->
                    scope.launch(Dispatchers.IO) {
                        for (id in ids) {
                            val bytes = imageStore.bytes(id) ?: continue
                            ImageLink.dataFor(d.ink.docId, id, bytes)?.let { AppPeers.send(peer, it) }
                        }
                    }
                },
                keep = { id, png ->
                    scope.launch {
                        val kept = withContext(Dispatchers.IO) { ImageStore.keepLinked(id, png) }
                        if (kept) {
                            EventLog.info("image", "Picture $id arrived over the link")
                            drawingView.value?.invalidate()
                        }
                    }
                },
                send = { peer, message -> AppPeers.send(peer, message) },
                log = { EventLog.info("link", it) }
            )
        )
        link = session
        val attached = object : LinkHub.Document {
            override val docId = d.ink.docId

            override fun onConnected(peer: String) {
                syncPage()
                session.connected(peer, d.ink, System.currentTimeMillis())
                linkStatus = session.status(System.currentTimeMillis())
            }

            override fun onDisconnected(peer: String) {
                session.disconnected(peer, System.currentTimeMillis())
                linkStatus = session.status(System.currentTimeMillis())
            }

            override fun onMessage(peer: String, message: PeerMessage) {
                // Mid-rearrangement nothing can be put on the page. Whatever this was is exchanged
                // again once the rearranged document is open.
                if (doc !== d || restructuring) return
                syncPage()
                takeIn(session.received(peer, message, d.ink, System.currentTimeMillis()))
                linkStatus = session.status(System.currentTimeMillis())
            }
        }
        AppPeers.hub.attach(attached)
        onDispose {
            AppPeers.hub.detach(attached)
            session.closed(System.currentTimeMillis())
            AppPeers.hub.wrote(d.ink.docId, session.lastWrite)
            if (link === session) link = null
            linkStatus = DocumentSync.Status.ALONE
        }
    }

    BackHandler(enabled = focused) { leave() }
    BackHandler(enabled = focused && textBox != null) { finishTextBox() }
    BackHandler(enabled = focused && (circuitMode || circuitRoute != null)) {
        if (circuitRoute?.first?.cancelCircuitRoute() != true) leaveCircuit()
    }

    // Nothing else reads the page while a box is still open over it: another tab, the document's
    // menu, the page list and search all see the words in the document.
    LaunchedEffect(focused, menuOpen, navigatorTab) {
        if (!focused || menuOpen || navigatorTab != null) finishTextBox()
    }

    // Where the reader is, for another tablet following this one.
    LaunchedEffect(focused, page, doc?.pageCount) {
        if (focused) {
            com.inkslate.core.Perform.onPage?.invoke(file.absolutePath, page)
            com.inkslate.core.Perform.onPosition?.invoke(page, doc?.pageCount ?: 0)
        }
    }

    // Pedals and page keys reach the document in front. A turn it cannot make (past its last
    // page) returns false, and InkSheets takes that as a turn to the next song in the setlist.
    if (focused) {
        if (positionRestored) {
            drawingView.value?.let { view ->
                com.inkslate.core.Perform.takePage(file.absolutePath)?.let { asked -> view.goToPage(asked) }
            }
        }
        com.inkslate.core.Perform.jumpTo = { path, target ->
            if (path == file.absolutePath) drawingView.value?.goToPage(target)
        }
        com.inkslate.core.Perform.viewBy = { dx, dy, zoom, fx, fy -> drawingView.value?.moveBy(dx, dy, zoom, fx, fy) }
        // A leading tablet's marks, for a player on the same part - see Perform.mergeInk.
        com.inkslate.core.Perform.inkOf = { path ->
            if (path != file.absolutePath || restructuring) null else { syncPage(); doc?.ink }
        }
        com.inkslate.core.Perform.mergeInk = { path, incoming ->
            val d = doc
            if (path != file.absolutePath || d == null || !strokesLoaded || restructuring) false else {
                syncPage()
                if (d.ink.layout != incoming.layout) false else {
                    com.inkslate.core.Perform.mergedInk(d.ink, incoming)?.let { takeIn(it) }
                    true
                }
            }
        }
        com.inkslate.core.Perform.openPages = { navigatorTab = NavigatorTab.PAGES }
        com.inkslate.core.Perform.clearInk = { path ->
            val d = doc
            if (path != file.absolutePath || d == null || !strokesLoaded || restructuring) false else {
                // Erased like any erasing: every mark gets a tombstone, so it stays gone on every
                // device, and nothing brought across from MobileSheets comes back either.
                model.setStrokes(emptyList(), model.circuits)
                syncPage()
                host.views.forEach { it.view?.invalidate() }
                dirty = true
                true
            }
        }
        com.inkslate.core.Perform.recentre = { drawingView.value?.fitToScreen() }
        com.inkslate.core.Perform.viewportIsDefault = { drawingView.value?.isAtFittedView() == true }
        com.inkslate.core.Perform.document = { action ->
            val view = drawingView.value
            val count = view?.pageCount ?: 0
            if (view == null) false else when (action) {
                // The view's own page, never a copy of it that may be a turn behind: two quick
                // turns must be two pages, not one twice or three.
                com.inkslate.core.PerformAction.NEXT_PAGE, com.inkslate.core.PerformAction.PREVIOUS_PAGE ->
                    com.inkslate.core.Perform.turn(file.absolutePath,view.currentPage,count,
                        if(action==com.inkslate.core.PerformAction.NEXT_PAGE) 1 else -1,
                        available=view::canPreviewTurn) { view.goToPage(it) }
                com.inkslate.core.PerformAction.FIRST_PAGE -> { view.goToPage(0); true }
                com.inkslate.core.PerformAction.LAST_PAGE -> { view.goToPage(count - 1); true }
                com.inkslate.core.PerformAction.UNDO -> { view.undo(); dirty = true; true }
                com.inkslate.core.PerformAction.REDO -> { view.redo(); dirty = true; true }
                com.inkslate.core.PerformAction.HALF_PAGE_FORWARD -> view.scrollByViewFraction(0.5f)
                com.inkslate.core.PerformAction.HALF_PAGE_BACK -> view.scrollByViewFraction(-0.5f)
                else -> false
            }
        }
    }

    // The ruler is lifted off a document when you move to another one, so the toolbar's ruler
    // button always describes the document it is sitting under.
    LaunchedEffect(focused) {
        if (focused && tools.rulerVisible && tools.rulerOwner !== host) tools.rulerVisible = false
    }

    // A tab's close button reaches in from outside exactly the way the back gesture does from
    // inside.
    LaunchedEffect(closeRequested.value) {
        if (closeRequested.value) leave()
    }

    // ---- UI ------------------------------------------------------------------
    //
    // Nothing is laid out here. The bars and the views are handed to the host, and the workspace
    // puts them where they go: the bars once, across the screen, for the document last touched;
    // the views into whichever panes are showing this document.

    val linkSummary = com.inkslate.ui.rememberLinkSummary()

    val documentMenu: @Composable () -> Unit = {
        com.inkslate.editor.DocumentActionsMenu(
            expanded = menuOpen, onDismiss = { menuOpen = false }, fileName = file.name,
            status = if (linkStatus == DocumentSync.Status.WRITTEN_ELSEWHERE) "Saved by linked device" else when (writeState) {
                WriteState.SAVING -> "Saving changes…"
                WriteState.SAVED -> "All changes saved"
                WriteState.UNSAVED -> "Changes waiting to save"
            },
            primary = listOf(
                MenuAction("Share", Icons.Default.Share, { menuOpen = false; shareDocument() }),
                MenuAction("Export", Icons.Default.FileDownload, { menuOpen = false; exportOpen = true })
            ),
            quick = listOf(
                MenuAction("Find in document", Icons.Default.Search, { menuOpen = false; navigatorTab = NavigatorTab.FIND }),
                MenuAction("Pages", Icons.Default.ViewModule, { menuOpen = false; navigatorTab = NavigatorTab.PAGES })
            ),
            sections = listOf(
                MenuSection("View & appearance", Icons.Default.ColorLens, listOf(
                    MenuAction("Fit page", Icons.Default.AspectRatio, { menuOpen = false; drawingView.value?.fitToScreen() }),
                    MenuAction("Fit width", Icons.Default.ZoomIn, { menuOpen = false; drawingView.value?.fitWidth() }),
                    MenuAction("Reset view", Icons.Default.Refresh, { menuOpen = false; drawingView.value?.resetView() })
                ) + PageFilter.entries.map { option ->
                    MenuAction(option.label, Icons.Default.ColorLens, {
                        menuOpen = false; pageFilter = option; drawingView.value?.pageFilter = option
                    }, selected = pageFilter == option)
                }),
                MenuSection("History", Icons.Default.History, listOf(
                    MenuAction("Create checkpoint", Icons.Default.BookmarkAdd, { menuOpen = false; checkpoint() }),
                    MenuAction("Version history", Icons.Default.History, { menuOpen = false; versionsOpen = true })
                )),
                MenuSection("File options", Icons.Default.Settings, listOf(
                    MenuAction("Rules for this file", Icons.Default.Tune, { menuOpen = false; showFileRules = true }),
                    MenuAction("Measure save speed", Icons.Default.Speed, {
                        menuOpen = false
                        syncPage()
                        benchRunning = true
                        scope.launch {
                            val report = withContext(Dispatchers.IO) {
                                com.inkslate.pdf.SaveBenchmark.run(context, file, doc!!.ink,
                                    prefs.effectiveFor(file.absolutePath).inkFormat)
                            }
                            benchRunning = false; benchReport = report
                        }
                    })
                ))
            ),
            clear = MenuAction("Clear active layer on this page", Icons.Default.DeleteOutline, {
                menuOpen = false; drawingView.value?.clearPage(); dirty = true
            })
        )
    }
    val topBar: @Composable () -> Unit = {
        // In focus mode the app bar goes too, leaving only the drawing tools.
        if (!immersive.isFullscreen) {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            file.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleSmall
                        )
                        doc?.let {
                            Text(
                                "Page ${page + 1} of ${it.pageCount}  ·  " + when {
                                    // The other device writes it; "unsaved" here would only
                                    // be saying that its write is still on the way.
                                    linkStatus == DocumentSync.Status.WRITTEN_ELSEWHERE ->
                                        "linked, saved by your other device"
                                    else -> when (writeState) {
                                        WriteState.SAVING -> "saving..."
                                        WriteState.SAVED -> "saved"
                                        WriteState.UNSAVED -> "unsaved"
                                    } + when (linkStatus) {
                                        DocumentSync.Status.WRITING_HERE -> "  ·  linked, saved here"
                                        DocumentSync.Status.AGREEING -> "  ·  linking..."
                                        DocumentSync.Status.WAITING_FOR_FILE ->
                                            "  ·  waiting for sync"
                                        // The other device does not have this open, or is not
                                        // connected at all - which one is worth knowing.
                                        else -> linkSummary?.takeIf { it.linked }?.let {
                                            "  ·  " + it.label.replaceFirstChar { c -> c.lowercase() }
                                        }.orEmpty()
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    // Only there while linked, so a glance says whether marks are travelling.
                    com.inkslate.ui.LinkIndicator(
                        short = true,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                    IconButton(
                        onClick = { drawingView.value?.undo(); dirty = true },
                        enabled = drawingView.value?.canUndo() == true
                    ) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                    IconButton(
                        onClick = { drawingView.value?.redo(); dirty = true },
                        enabled = drawingView.value?.canRedo() == true
                    ) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                    IconButton(onClick = { navigatorTab = NavigatorTab.FIND }) {
                    Icon(Icons.Default.Search, "Find in document")
                }
                IconButton(onClick = { immersive.toggle() }) {
                        Icon(Icons.Default.Fullscreen, "Fullscreen")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, "Document actions")
                        }
                        documentMenu()
                    }
                }
            )
        }
    }

    // InkSlate's document actions share the top edge with the tab island. Only the document actions
    // that are not already in the drawing toolbar live here; the title is already the selected
    // tab, and undo/redo are already below. The transparent full-width box positions the island
    // but does not paint a bar across the page.
    val compactTopBar: @Composable () -> Unit = {
        val chrome = com.inkslate.data.LocalDesignConfig.current.chrome
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = if (immersive.isFullscreen) 0.dp else chrome.floatingTopGapDp.dp)
                .height(chrome.tabHeightDp.dp)
                .padding(end = 47.dp)
                .zIndex(21f),
            contentAlignment = Alignment.CenterEnd
        ) {
            Surface(
                modifier = Modifier.height(chrome.tabHeightDp.dp),
                shape = if (immersive.isFullscreen) com.inkslate.ui.TopConnectedIslandShape
                    else RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 1.dp,
                shadowElevation = 2.dp
            ) {
                Row(
                    Modifier.fillMaxHeight().padding(horizontal = if (immersive.isFullscreen) 14.dp else 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (windowWidthDp >= 360f) {
                        IconButton(onClick = { navigatorTab = NavigatorTab.FIND }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.Search, "Find in document")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.MoreVert, "Document actions")
                        }
                        documentMenu()
                    }
                }
            }
        }
    }

    val bottomBar: @Composable () -> Unit = {
        doc?.let { d ->
            // navigationBarsPadding keeps the toolbar clear of the gesture bar, which
            // otherwise sits directly on top of the tool buttons
            val toolNow = remember(tools.revision, tools.activeMode) { tools.active.tool }
            val typing = toolNow == Tool.TEXT && !cropping && !circuitMode
            androidx.compose.runtime.SideEffect {
                if (toolNow != Tool.TEXT && oneShotSelection == null) beforeText = toolNow
            }
            // Another tool, however it was picked, is the end of the text box.
            LaunchedEffect(toolNow) { if (toolNow != Tool.TEXT) finishTextBox() }
            // The text bar rides on top of the keyboard; the pen tools have no business there.
            Column((if (typing) Modifier.imePadding() else Modifier).navigationBarsPadding()) {
                val above: @Composable () -> Unit = {
                if (circuitMode && circuitAvailable) {
                    val selection = circuitSelection
                    val component = remember(selection, undoTick) {
                        selection?.let { (view, picked) -> view.circuitComponent(picked) }
                    }
                    CircuitControls(
                        tool = circuitTools[tools.activeMode] ?: CircuitTool.Build,
                        routing = circuitRouting,
                        grid = circuitGrid,
                        labels = circuitLabels,
                        selected = selection != null,
                        component = component,
                        recentParts = tools.circuitRecents.parts,
                        routeActive = circuitRoute != null,
                        routeCanFinish = circuitRoute?.second == true,
                        onFinishWire = { circuitRoute?.first?.finishCircuitRoute() },
                        onCancelWire = { circuitRoute?.first?.cancelCircuitRoute() },
                        onTool = { chooseCircuitTool(tools.activeMode, it) },
                        onRouting = { circuitRouting = it },
                        onGrid = { circuitGrid = it },
                        onLabels = { circuitLabels = it },
                        onEdit = { editingCircuitComponent = selection },
                        onRotate = { selection?.let { (view, picked) ->
                            view.editCircuitComponent(picked) { part ->
                                part.copy(quarterTurns = (part.quarterTurns + 1) % 4)
                            }
                        } },
                        onFlip = { selection?.let { (view, picked) ->
                            view.editCircuitComponent(picked) { part -> part.copy(mirrored = !part.mirrored) }
                        } },
                        onDuplicate = { selection?.let { (view, picked) -> view.duplicateCircuitComponent(picked) } },
                        onDelete = { selection?.let { (view, picked) -> view.deleteCircuitSelection(picked) } }
                    )
                }
                if (selectionCount == 0 && !trayOpen && armedSettings == null) (armedItem as? DrawingView.Placement.StampItem)?.let { stamp ->
                    com.inkslate.editor.ContextActionBar(
                        properties = com.inkslate.core.SelectionProperties(stamp.kind.label, 1,
                            stamp.options.color, stamp.options.weight, true, true, null),
                        placing = true,
                        actions = com.inkslate.editor.ContextActions(
                            restyle = { color, weight ->
                                val options = tools.stampOptionsFor(stamp.kind).let {
                                    it.copy(color = color ?: it.color, weight = weight ?: it.weight)
                                }
                                tools.editStampShelf { it.withOptions(stamp.kind, options) }
                                drawingView.value?.armStamp(stamp.kind, options)
                            },
                            done = ::closeTray,
                            edit = { endPlacedSettings(); armedSettings = stamp.kind }
                        )
                    )
                }
                if (trayOpen && selectionCount == 0) {
                    val placement = armedItem
                    com.inkslate.editor.ShapeWorkspace(
                        snap = tools.snapShapes,
                        onSnap = { tools.snapShapes = !tools.snapShapes; tools.persistNow() },
                        shelf = tools.stampShelf,
                        armed = (placement as? DrawingView.Placement.StampItem)?.kind,
                        armedText = (placement as? DrawingView.Placement.TextItem)?.text,
                        symbols = traySymbols,
                        onArm = { kind -> armKind(kind); trayOpen = false },
                        onDisarm = {
                            trayDisarming = true
                            drawingView.value?.disarmPlacement()
                            trayDisarming = false
                        },
                        music = com.inkslate.AppFlavor.musicView,
                        preview = { k, o, m -> StampPreview(k, o, m) },
                        onPreset = { preset ->
                            val kind = com.inkslate.core.Stamps.Kind.valueOf(preset.kind)
                            tools.editStampShelf { it.withOptions(kind, preset.options) }
                            armKind(kind)
                            trayOpen = false
                        },
                        onTable = {
                            closeTray()
                            drawingView.value?.let { view ->
                                view.insertTable(tools.tableRows, tools.tableCols)
                                selectForPlacing(view)
                                dirty = true; undoTick++
                            }
                        },
                        onSettingsFor = { kind ->
                            endPlacedSettings()
                            armKind(kind)
                            trayOpen = false
                            armedSettings = kind
                        },
                        onOpenSettings = {
                            trayOpen = false
                            (placement as? DrawingView.Placement.StampItem)?.let {
                                endPlacedSettings()
                                armedSettings = it.kind
                            }
                        },
                        onShowSymbols = { traySymbols = it },
                        onSymbol = { sym ->
                            val held = (armedItem as? DrawingView.Placement.TextItem)?.text
                            val text = if (held == null || symbolPlaced) sym else held + sym
                            symbolPlaced = false
                            drawingView.value?.armText(text)
                        },
                        onBackspace = {
                            val held = (armedItem as? DrawingView.Placement.TextItem)?.text
                            if (held != null) {
                                val cut = if (held.codePointCount(0, held.length) <= 1) ""
                                else held.substring(0, held.offsetByCodePoints(held.length, -1))
                                trayDisarming = true
                                if (cut.isEmpty()) drawingView.value?.disarmPlacement()
                                else drawingView.value?.armText(cut)
                                trayDisarming = false
                            }
                        },
                        onClose = ::closeTray
                    )
                }
                }
                // On a narrow screen the panel needs the room more than the pen does; it is
                // one tap to close, and the tray above it still switches shape.
                val panelOpen = armedSettings != null || placedSettings != null
                val toolsShown = !typing && (!panelOpen || LocalConfiguration.current.screenWidthDp >= 840)
                if (!toolsShown) above()
                if (typing) {
                    com.inkslate.editor.TextBar(
                        box = textBox,
                        swatches = tools.customColors,
                        canUndo = canUndo || textBox?.blank == false,
                        canRedo = canRedo && textBox == null,
                        onUndo = {
                            finishTextBox()
                            drawingView.value?.undo(); dirty = true; undoTick++
                        },
                        onRedo = { drawingView.value?.redo(); dirty = true; undoTick++ },
                        onDelete = {
                            textBox?.let { it.value = androidx.compose.ui.text.input.TextFieldValue("") }
                            finishTextBox()
                        },
                        onDone = ::leaveText,
                        onPickColour = { pickingTextColour = it }
                    )
                } else if (toolsShown) {
                // Asked for afresh after every change: undo alters it without selecting anything.
                val chosenText = remember(selectedText, selectionCount, undoTick) { drawingView.value?.selectedText() }
                // Dropping a selection anywhere on the bar deletes it (the clipboard inside it
                // still copies); the bar says so while something is held over it.
                Box(Modifier.onGloballyPositioned { c ->
                    val b = c.boundsInWindow()
                    toolbarDrop.boundsInWindow = android.graphics.RectF(b.left, b.top, b.right, b.bottom)
                }) {
                    ToolBar(
                        state = tools,
                        clipboard = clipboard,
                        onPasteClip = {
                            if (circuitMode) leaveCircuit()
                            pasteClip(drawingView.value, it)
                        },
                        above = above,
                        selectionCount = selectionCount,
                        canCrop = canCrop,
                        cropping = cropping,
                        shapesOpen = trayOpen,
                        circuitOpen = circuitMode,
                        textOptions = chosenText?.let { text -> {
                            com.inkslate.editor.TextOptions(
                                com.inkslate.editor.TextLook.of(text), tools.customColors, ::restyleSelectedText, { pickingTextColour = it }
                            )
                        } },
                        actions = ToolBarActions(
                            onChanged = {
                                val before = drawingView.value?.tool
                                // Choosing a toolbar tool deliberately supersedes temporary Select.
                                oneShotSelection = null
                                // A ruler turned on from here is laid on this document.
                                if (tools.rulerVisible) tools.rulerOwner = host
                                tools.applyTo(drawingView.value)
                                // Picking another tool puts a shape away; changing the pen's
                                // colour or width does not.
                                if (before != null && before != drawingView.value?.tool) {
                                    drawingView.value?.disarmPlacement()
                                }
                            },
                            onUndo = { drawingView.value?.undo(); dirty = true; undoTick++ },
                            onRedo = { drawingView.value?.redo(); dirty = true; undoTick++ },
                            canUndo = canUndo || (circuitMode && circuitRoute != null),
                            canRedo = canRedo,
                            page = page,
                            pageCount = d.pageCount,
                            pageBookmarked = bookmarks.any { it.page == page },
                            onPreviousPage = { drawingView.value?.goToPage(page - 1) },
                            onNextPage = { drawingView.value?.goToPage(page + 1) },
                            onOpenPageNavigation = { navigatorTab = if (outline?.isEmpty() == true || bookmarks.isNotEmpty()) NavigatorTab.BOOKMARKS else NavigatorTab.CONTENTS },
                            onTogglePageBookmark = {
                                if (bookmarks.any { it.page == page }) {
                                    d.ink = d.ink.withBookmarkRemoved(page)
                                    bookmarks = d.ink.bookmarks
                                    persistWorking()
                                } else {
                                    bookmarkPrompt = page
                                }
                            },
                            selectionEditing = placedSettings != null,
                            selectionProperties = com.inkslate.core.SelectionProperties.of(
                                drawingView.value?.selectedStrokes().orEmpty()),
                            onTransferSelectionLayer = { layer, copy ->
                                endPlacedSettings()
                                drawingView.value?.transferSelectionLayer(layer, copy)
                                if (tools.visibleLayerMask and layer == 0) tools.toggleLayerVisibility(layer)
                                val index = Integer.numberOfTrailingZeros(layer)
                                if (tools.layerOpacities[index] == 0f) tools.setLayerOpacity(layer, 1f)
                                tools.applyTo(drawingView.value)
                                dirty = true; undoTick++
                            },
                            onRestyleSelection = { color, width ->
                                endPlacedSettings()
                                drawingView.value?.restyleSelectedAppearance(color, width)
                                dirty = true; undoTick++
                            },
                            onDeleteSelection = {
                                drawingView.value?.deleteSelection(); dirty = true; undoTick++
                                finishOneShotSelection()
                            },
                            onDuplicateSelection = {
                                drawingView.value?.duplicateSelection(); dirty = true; undoTick++
                            },
                            onCopySelection = {
                                val n = drawingView.value?.copySelection() ?: 0
                                scope.launch {
                                    snackbar.showSnackbar("Copied $n object${if (n == 1) "" else "s"} - Paste is next to Undo")
                                }
                            },
                            onCutSelection = {
                                val n = drawingView.value?.cutSelection() ?: 0
                                dirty = true; undoTick++
                                finishOneShotSelection()
                                scope.launch {
                                    snackbar.showSnackbar("Cut $n object${if (n == 1) "" else "s"} - Paste is next to Undo")
                                }
                            },
                            onClearSelection = {
                                drawingView.value?.clearSelection()
                                finishOneShotSelection()
                            },
                            onPaste = {
                                if (circuitMode) leaveCircuit()
                                pasteClip(drawingView.value, com.inkslate.editor.ClipboardHistory.latest)
                            },
                            canPaste = canPaste,
                            onCycleMode = { held ->
                                tools.advanceMode(drawingView.value, held)
                            },
                            onSetButtonAction = { action ->
                                tools.setActionFor(tools.activeMode, action)
                                tools.applyTo(drawingView.value)
                            },
                            onEditPressureCurve = { pressureCurveOpen = true },
                            onToggleShapes = { if (trayOpen && selectionCount == 0) closeTray() else openTray() },
                            onToggleCircuit = if (circuitAvailable && !tools.activeMode.isStylusButton) {
                                { toggleCircuit() }
                            } else null,
                            onLeaveCircuit = { leaveCircuit() },
                            // Text selected: Edit opens it in the text editor, where its words, look
                            // and link are changed.
                            onEditText = selectedText?.let {
                                {
                                    // Asked for afresh: it may have been moved or restyled since.
                                    val view = drawingView.value
                                    val t = view?.selectedText()
                                    if (view != null && t != null) {
                                        openTextBox(view, DrawingView.TextRequest(t.pageIndex, 0f, 0f, t))
                                    }
                                }
                            },
                            onEditTable = if (tableSelected) ({
                                drawingView.value?.selectedStrokes()?.singleOrNull()?.takeIf { it.kind == com.inkslate.core.Stroke.Kind.TABLE }
                                    ?.let { cellPrompt = CellPromptRequest(it, 0, 0) }
                            }) else null,
                            onEditStamp = selectedStamp?.let { tag ->
                                {
                                    armedSettings = null
                                    drawingView.value?.beginStampEdit()
                                    placedSettings = drawingView.value?.selectedStamp() ?: tag
                                }
                            },
                            onInsertPicture = {
                                runCatching { picturePicker.launch("image/*") }.onFailure {
                                    scope.launch {
                                        snackbar.showSnackbar("No picture picker on this device")
                                    }
                                }
                            },
                            onTakePhoto = { takePhoto() },
                            onSnapRuler = { drawingView.value?.snapRulerAngle() },
                            onRotateRuler = { d -> drawingView.value?.rotateRuler(d) },
                            onResetRuler = { drawingView.value?.placeRulerAcrossView() },
                            layerFiltersMask = layerFiltersMask,
                            onToggleLayerFilter = { layer ->
                                drawingView.value?.toggleLayerFilter(layer)
                                layerFiltersMask = drawingView.value?.layerFiltersMask() ?: 0
                                scope.launch {
                                    val number = when (layer) {
                                        AnnotationLayers.ONE -> 1
                                        AnnotationLayers.TWO -> 2
                                        else -> 3
                                    }
                                    val shown = (layerFiltersMask and layer) != 0
                                    snackbar.showSnackbar("Layer $number filter ${if (shown) "added" else "removed"}")
                                }
                            },
                            onPickCustomColour = { colourPickerOpen = true },
                            onMessage = { scope.launch { snackbar.showSnackbar(it) } },
                            onBeginCrop = {
                                if (drawingView.value?.beginCrop() != true) {
                                    scope.launch {
                                        snackbar.showSnackbar("Select one picture to crop it")
                                    }
                                }
                            },
                            onApplyCrop = {
                                drawingView.value?.applyCrop()
                                dirty = true; undoTick++
                            },
                            onResetCrop = { drawingView.value?.resetCrop() },
                            onCancelCrop = { drawingView.value?.cancelCrop() },
                            onSavePicture = {
                                val picture = drawingView.value?.selectedStrokes()?.singleOrNull()
                                    ?.takeIf { it.kind == com.inkslate.core.Stroke.Kind.IMAGE && it.imageId != null }
                                if (picture == null) {
                                    scope.launch { snackbar.showSnackbar("Select one picture to save it") }
                                } else {
                                    pendingPicture = picture
                                    runCatching { savePictureLauncher.launch("${file.nameWithoutExtension} picture.png") }
                                        .onFailure { scope.launch { snackbar.showSnackbar("No way to pick a folder on this device") } }
                                }
                            }
                        )
                    )
                    if (toolbarDrop.armed) {
                        Box(
                            Modifier.matchParentSize()
                                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Delete, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer)
                                Text("  Let go to delete", style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }
                }
            }
        }
    }

    val pane: @Composable (com.inkslate.ui.DocView, Boolean) -> Unit = { slot, inFocus ->
        var quickWheel by remember(slot) { mutableStateOf<QuickWheelGesture?>(null) }
        // A stamp in hand belongs to the pane being worked in. Leaving it puts the item down in
        // the pane left behind, and arriving picks it up again in this one - so the tray, which is
        // the workspace's, keeps meaning the same thing wherever the pen goes next.
        LaunchedEffect(inFocus, slot.view) {
            val v = slot.view ?: return@LaunchedEffect
            if (!inFocus) {
                if (v.armedPlacement() != null) {
                    trayDisarming = true
                    v.disarmPlacement()
                    trayDisarming = false
                }
            } else if (trayOpen && v.armedPlacement() == null) {
                when (val held = heldPlacement) {
                    is DrawingView.Placement.StampItem -> v.armStamp(held.kind, held.options)
                    is DrawingView.Placement.TextItem -> v.armText(held.text)
                    is DrawingView.Placement.ImageItem -> v.armImage(held.imageId, held.aspect, held.label)
                    null -> tools.stampShelf.lastKind?.let { kind ->
                        v.armStamp(kind, tools.stampOptionsFor(kind))
                    }
                }
            }
        }

        Column(Modifier.fillMaxSize()) {

        // Said plainly and kept on screen, because the app is now deliberately not doing the
        // thing it normally does, and silence about that would read as saving being broken.
        if (writesFrozen) {
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Some handwriting may be missing, so this document is not being saved " +
                            "automatically. Restore it from Version history, or press Save to " +
                            "keep the page as it is.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { versionsOpen = true }) { Text("Versions") }
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            when {
                loadError != null -> LoadFailure(loadError!!, onClose)
                doc == null -> pageBitmap?.let { preview ->
                    // A plain platform ImageView avoids constructing and clipping a temporary
                    // Compose graphics layer for the preview. The field trace caught 152-241 ms
                    // in GraphicsLayer/ContentScale while that layer existed for barely one
                    // frame before the real DrawingView replaced it.
                    AndroidView(
                        factory = { ctx -> android.widget.ImageView(ctx).apply {
                            setBackgroundColor(android.graphics.Color.WHITE)
                            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
                            contentDescription = "Printed sheet music"
                        } },
                        update = { it.setImageBitmap(preview) },
                        onRelease = { it.setImageDrawable(null) },
                        modifier = Modifier.fillMaxSize()
                    )
                } ?: if (DrawingView.fitWholePage) {
                    Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                } else Unit
                else -> AndroidView(
                    factory = { ctx ->
                        DrawingView(ctx).also { view ->
                            // Music (InkSheets): the music tools may lay marks on its pages and
                            // take presses.
                            if (DrawingView.fitWholePage) view.musicPath = file.absolutePath
                            // The document's marks and their ids, shared with any other view of it.
                            view.model = model
                            view.onCircuitSelectionChanged = { picked ->
                                if (picked != null) {
                                    host.activeViewIndex = slot.index
                                    circuitSelection = view to picked
                                } else if (circuitSelection?.first === view) circuitSelection = null
                            }
                            view.onCircuitRouteChanged = { active, canFinish ->
                                if (active) {
                                    host.activeViewIndex = slot.index
                                    circuitRoute = view to canFinish
                                } else if (circuitRoute?.first === view) circuitRoute = null
                            }
                            view.onCircuitPartPlaced = { mode ->
                                (circuitTools[mode] as? CircuitTool.Place)?.let { tools.noteCircuitPart(it.kind) }
                                chooseCircuitTool(mode, CircuitTool.Build)
                            }
                            view.onContentChanged = {
                                dirty = true
                                undoTick++
                                lastEditAt = System.currentTimeMillis()
                                pendingWrite = true
                                writeState = WriteState.UNSAVED
                            }
                            view.onInputModeChanged = { mode -> tools.onModeChanged(mode) }
                            view.onInkProgress = { p ->
                                inkProgress = p
                                if (p >= 1f && strokesLoaded) inkRevealed = true
                            }
                            view.onCanvasGrew = { grown ->
                                // Held in memory and autosaved; the document's page is only
                                // actually resized when the document is written.
                                doc?.let { d -> d.ink = d.ink.copy(canvas = grown) }
                                // The other view of this document grows with it.
                                host.views.forEach { if (it.view !== view) it.view?.canvas = grown }
                                dirty = true
                            }
                            // Records only that the hardware exists. Revealing the profile is
                            // the deliberate gesture on the toolbar switch, not this.
                            view.onStylusButtonSeen = { index -> tools.noteButtonHardware(index) }
                            view.onStylusButtonPressed = { action ->
                                when (action) {
                                    StylusButtonAction.UNDO -> {
                                        view.undo(); dirty = true; undoTick++
                                    }
                                    StylusButtonAction.REDO -> {
                                        view.redo(); dirty = true; undoTick++
                                    }
                                    StylusButtonAction.NEXT_PRESET -> {
                                        tools.cyclePreset(); tools.applyTo(view)
                                    }
                                    StylusButtonAction.HIGHLIGHTER -> {
                                        tools.edit { it.toggleHighlighter() }
                                        tools.applyTo(view)
                                    }
                                    else -> Unit          // held actions are handled in the view
                                }
                            }
                            view.onQuickActionWheelRequested = { x, y ->
                                tools.switchMode(InputMode.PEN, view)
                                val point = androidx.compose.ui.geometry.Offset(x, y)
                                quickWheel = QuickWheelGesture(anchor = point)
                            }
                            view.onQuickActionWheelMoved = moved@{ x, y ->
                                val gesture = quickWheel ?: return@moved
                                val current = tools.active.snapshot()
                                val ladder = if (current.tool == Tool.ERASER) {
                                    ToolState.ERASER_SIZES
                                } else ToolState.WIDTHS
                                quickWheel = advanceQuickWheelGesture(
                                    gesture = gesture,
                                    pointer = androidx.compose.ui.geometry.Offset(x, y),
                                    actions = visibleActions(tools.quickWheelActions, current, circuitAvailable),
                                    current = current,
                                    activationRadiusPx = com.inkslate.core.DesignConfig.current.wheel.activationRadiusDp * density.density,
                                    sizeTrackStartPx = com.inkslate.core.DesignConfig.current.wheel.sizeTrackStartDp * density.density,
                                    sizeTrackLengthPx = com.inkslate.core.DesignConfig.current.wheel.sizeTrackLengthDp * density.density,
                                    sizeLadder = ladder
                                )
                            }
                            view.onQuickActionWheelReleased = released@{ x, y, cancelled ->
                                val started = quickWheel ?: return@released
                                val current = tools.active.snapshot()
                                val actions = visibleActions(tools.quickWheelActions, current, circuitAvailable)
                                val ladder = if (current.tool == Tool.ERASER) {
                                    ToolState.ERASER_SIZES
                                } else ToolState.WIDTHS
                                val gesture = advanceQuickWheelGesture(
                                    gesture = started,
                                    pointer = androidx.compose.ui.geometry.Offset(x, y),
                                    actions = actions,
                                    current = current,
                                    activationRadiusPx = com.inkslate.core.DesignConfig.current.wheel.activationRadiusDp * density.density,
                                    sizeTrackStartPx = com.inkslate.core.DesignConfig.current.wheel.sizeTrackStartDp * density.density,
                                    sizeTrackLengthPx = com.inkslate.core.DesignConfig.current.wheel.sizeTrackLengthDp * density.density,
                                    sizeLadder = ladder
                                )
                                quickWheel = null
                                if (cancelled) return@released
                                if (circuitMode && (gesture.pointer - gesture.anchor).getDistance() < 8f) {
                                    leaveCircuit()
                                    return@released
                                }

                                when (gesture.submenu) {
                                    QuickWheelAction.COLOR -> {
                                        val palette = quickWheelPalette()
                                        val picked = palette.getOrNull(
                                            quickWheelColorIndex(actions, gesture.anchor, gesture.pointer, palette.size)
                                        ) ?: return@released
                                        tools.edit { config ->
                                            if (config.tool == Tool.ERASER) config.tool = Tool.DRAW
                                            config.color = picked
                                        }
                                    }
                                    QuickWheelAction.SIZE -> {
                                        val picked = gesture.previewSize ?: gesture.initialSize
                                        tools.edit { config ->
                                            if (config.tool == Tool.ERASER) config.eraserRadius = picked
                                            else config.strokeWidth = picked
                                        }
                                    }
                                    QuickWheelAction.LAYER_DRAW -> {
                                        leaveCircuit()
                                        tools.selectDrawLayer(gesture.previewLayer ?: com.inkslate.core.AnnotationLayers.ONE)
                                    }
                                    else -> when (
                                        quickWheelMainAction(actions, current, gesture.anchor, gesture.pointer)
                                    ) {
                                        QuickWheelAction.PEN -> tools.edit { config ->
                                            leaveCircuit()
                                            if (config.brush == BrushType.HIGHLIGHTER) config.toggleHighlighter()
                                            config.tool = Tool.DRAW
                                        }
                                        QuickWheelAction.HIGHLIGHTER -> tools.edit { config ->
                                            leaveCircuit()
                                            if (config.brush != BrushType.HIGHLIGHTER) config.toggleHighlighter()
                                            config.tool = Tool.DRAW
                                        }
                                        QuickWheelAction.ERASER -> {
                                            leaveCircuit()
                                            tools.edit { it.tool = Tool.ERASER }
                                        }
                                        QuickWheelAction.LAYER_DRAW -> {
                                            leaveCircuit()
                                            if ((gesture.pointer - gesture.anchor).getDistance() >=
                                                com.inkslate.core.DesignConfig.current.wheel.activationRadiusDp * density.density
                                            ) tools.selectDrawLayer(com.inkslate.core.AnnotationLayers.ONE)
                                        }
                                        QuickWheelAction.SELECT_ONCE -> {
                                            leaveCircuit()
                                            val mode = tools.activeMode
                                            val previous = tools.configFor(mode).tool
                                                .takeUnless { it == Tool.SELECT } ?: Tool.DRAW
                                            oneShotSelection = OneShotSelection(mode, previous, view)
                                            tools.editMode(mode) { it.tool = Tool.SELECT }
                                        }
                                        QuickWheelAction.UNDO -> {
                                            view.undo(); dirty = true; undoTick++
                                            finishOneShotSelection()
                                        }
                                        QuickWheelAction.REDO -> {
                                            view.redo(); dirty = true; undoTick++
                                            finishOneShotSelection()
                                        }
                                        QuickWheelAction.CIRCUIT -> toggleCircuit()
                                        QuickWheelAction.COLOR, QuickWheelAction.SIZE, null -> Unit
                                    }
                                }
                                tools.applyTo(view)
                                if (tools.active.tool != Tool.SELECT) oneShotSelection = null
                            }
                            view.onLayerFiltersChanged = { mask ->
                                if (slot.index == host.activeViewIndex) layerFiltersMask = mask
                            }
                            view.onLayerOneAutoArmed = { tools.autoArmLayerOne() }
                            view.onDetailNeeded = { detailPage, rect, widthPx ->
                                scope.launch {
                                    val d = doc ?: return@launch
                                    val bmp = withContext(Dispatchers.IO) {
                                        runCatching {
                                            d.source.renderRegion(detailPage, rect, widthPx)
                                        }.getOrNull()
                                    }
                                    if (bmp != null) view.setDetail(detailPage, rect, bmp)
                                }
                            }
                            view.onPagesNeedRender = { missing ->
                                if (missing.isNotEmpty()) {
                                    slot.wantedPages = (slot.wantedPages + missing).distinct().sorted()
                                    slot.renderNonce++
                                }
                            }
                            view.onVisiblePagesChanged = { visible ->
                                slot.visiblePages = visible.ifEmpty { listOf(view.currentPage) }
                                // pad by one page either side so scrolling does not reveal blanks;
                                // music, turned a page at a time and often quickly, two ahead
                                val lo = (visible.minOrNull() ?: 0) - 1
                                val hi = (visible.maxOrNull() ?: 0) + if (com.inkslate.AppFlavor.musicView) 2 else 1
                                slot.wantedPages = (lo..hi).filter { it in 0 until (doc?.pageCount ?: 1) }
                                slot.renderNonce++
                            }
                            view.onCurrentPageChanged = {
                                val moved = slot.page != it
                                slot.page = it
                                if (moved && com.inkslate.AppFlavor.musicView &&
                                    com.inkslate.ui.TurnClock.startPage(file.name, it) && view.hasBitmap(it)
                                ) {
                                    com.inkslate.ui.TurnClock.shown("drawn ahead")
                                }
                            }
                            view.imageResolver = { id -> imageStore.load(id) }
                            view.textSnapper = { p, pts ->
                                PdfText.wordsUnderPath(file, p, pts, 4f)
                            }
                            view.onRegionCaptured = { capturedPage, rect ->
                                // Capture what is on screen, store it, and drop it back on
                                // the page as a movable object.
                                val bmp = view.captureRegion(capturedPage, rect)
                                val id = bmp?.let { imageStore.put(it) }
                                if (id != null) {
                                    val target = android.graphics.RectF(rect)
                                    target.offset(rect.width() * 0.06f, rect.height() * 0.06f)
                                    view.addImage(capturedPage, target, id)
                                    dirty = true; undoTick++
                                    scope.launch {
                                        snackbar.showSnackbar("Captured. Drag to move it.")
                                    }
                                } else {
                                    scope.launch { snackbar.showSnackbar("Could not capture that area") }
                                }
                            }
                            view.onSelectionChanged = sel@{
                                // Only the view being worked in speaks for the document's
                                // selection; the other one hearing about an erase is not news.
                                if (slot.index != host.activeViewIndex) return@sel
                                selectionCount = it
                                canCrop = view.croppableSelection()
                                val stamp = view.selectedStamp()
                                selectedStamp = stamp
                                tableSelected = view.selectedStrokes().singleOrNull()?.kind == com.inkslate.core.Stroke.Kind.TABLE
                                selectedText = view.selectedText()
                                // Selecting something else closes the settings of the stamp
                                // that was being changed, as one undo step.
                                if (placedSettings != null && stamp?.group != placedSettings?.group) {
                                    endPlacedSettings()
                                }
                                if (armedItem != null) symbolPlaced = true
                            }
                            view.onSelectionOutsideDown = {
                                if (oneShotSelection?.view === view) {
                                    finishOneShotSelection()
                                    true
                                } else false
                            }
                            view.onBeginHandleEdit = ::endPlacedSettings
                            view.onStampSized = { kind, width, height ->
                                tools.editStampShelf {
                                    it.withOptions(kind, it.optionsFor(kind).copy(size = width, shapeHeight = height))
                                }
                                val held = armedItem as? DrawingView.Placement.StampItem
                                if (held?.kind == kind) view.armStamp(kind, tools.stampOptionsFor(kind))
                            }
                            view.onCropModeChanged = { cropping = it }
                            view.onPlacementChanged = placed@{
                                // Put down by leaving the pane, not by using it: nothing to report.
                                if (slot.index != host.activeViewIndex) return@placed
                                armedItem = it
                                if (it != null) heldPlacement = it
                                // Put away by a stroke rather than by the tray: the tray has done
                                // its job, and folds out of the way of the writing.
                                if (it == null && !trayDisarming && trayOpen) {
                                    trayOpen = false
                                    traySymbols = false
                                    armedSettings = null
                                }
                            }
                            view.onTextRequested = { wanted ->
                                // A tap away from an open box is only ever the end of it. A box
                                // dragged out, or other text tapped, is plainly the next one.
                                val wasOpen = textBox != null
                                finishTextBox()
                                if (!wasOpen || wanted.existing != null || wanted.width != null) {
                                    openTextBox(view, wanted)
                                }
                            }
                            view.onTransformChanged = { if (textBox != null) textCamera++ }
                            // Links: a web address on text, or one the PDF already had.
                            view.pageLinks = { index -> doc?.source?.links(index).orEmpty() }
                            view.onLinkTapped = { link ->
                                if (com.inkslate.core.Links.safe(link)) {
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link))
                                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }.onFailure { scope.launch { snackbar.showSnackbar("Nothing on this device opens $link") } }
                                } else {
                                    scope.launch { snackbar.showSnackbar("Not opened: $link is not a web link") }
                                }
                            }
                            view.onCellRequested = { table, r, c ->
                                cellPrompt = CellPromptRequest(table, r, c)
                            }
                            tools.applyTo(view)
                            slot.view = view
                            // pages are declared by the effect above once geometry is known
                        }
                    },
                    // Off screen, the surface goes and takes its page pictures with it. Where it was
                    // looking is kept, and put back when the view is shown again.
                    onRelease = { view ->
                        view.cameraState()?.let { slot.savedCamera = it }
                        view.releaseBitmaps()
                        if (circuitSelection?.first === view) circuitSelection = null
                        if (editingCircuitComponent?.first === view) editingCircuitComponent = null
                        if (circuitRoute?.first === view) circuitRoute = null
                        if (slot.view === view) slot.view = null
                    },
                    // The workspace's one set of tools, applied to every surface whenever it
                    // changes - not only to the one whose bar changed it.
                    update = { view ->
                        @Suppress("UNUSED_VARIABLE") val rev = tools.revision
                        view.clipboardTray = clipboard
                        view.toolbarDrop = toolbarDrop
                        tools.applyTo(view)
                        view.circuitTools = if (circuitAvailable && !restructuring && !writesFrozen) circuitTools else emptyMap()
                        view.circuitChromeVisible = circuitMode
                        view.circuitRouting = circuitRouting
                        view.circuitLabels = circuitLabels
                        view.circuitGrid = if (circuitGrid) com.inkslate.core.DesignConfig.current.circuit.gridPitchPt else null
                        view.circuitAccent = circuitAccent
                        view.rulerVisible = tools.rulerVisible && tools.rulerOwner === host
                        view.pageFilter = pageFilter
                        view.pageCrops = doc?.ink?.pageCrops.orEmpty()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (loadError == null && !inkRevealed && !DrawingView.fitWholePage) {
                val stage = when {
                    doc == null -> 0.1f
                    !strokesLoaded -> 0.3f
                    else -> 0.35f + 0.65f * inkProgress
                }
                OpeningCover(file.name, stage)
            }

            val surface = slot.view
            if (surface != null) com.inkslate.editor.ClipboardSurface(clipboard) { clip, local ->
                host.activeViewIndex = slot.index
                pasteClip(surface, clip, local)
            }
            textBox?.takeIf { surface != null && surface === textSurface }?.let { box ->
                // Read here for the scale, and again in the lambda for the place.
                @Suppress("UNUSED_VARIABLE") val moved = textCamera
                com.inkslate.editor.TextBoxOverlay(
                    box = box,
                    toView = { x, y ->
                        textCamera
                        surface!!.pageToScreen(box.page, x, y).let { androidx.compose.ui.geometry.Offset(it.x, it.y) }
                    },
                    scale = surface!!.screenScale(),
                    onReveal = surface::reveal,
                    onFinish = ::finishTextBox
                )
            }

            if (inFocus) quickWheel?.let { gesture ->
                QuickActionWheel(state = tools, gesture = gesture, includeCircuit = circuitAvailable, circuitActive = circuitMode)
            }

            // Page transport belongs over the page, not inside the bottom bar. Mounting the
            // island in a full-width toolbar row reserved a conspicuous empty strip all the way
            // to the left and defeated the reason for making it an island in the first place.
            if (inFocus && !com.inkslate.AppFlavor.musicView &&
                doc?.let { PageSources.isPdf(it.file) } == true
            ) {
                val d = doc!!
                PageControlIsland(
                    page = page,
                    pageCount = d.pageCount,
                    pageBookmarked = bookmarks.any { it.page == page },
                    onPreviousPage = { drawingView.value?.goToPage(page - 1) },
                    onNextPage = { drawingView.value?.goToPage(page + 1) },
                    onOpenPageNavigation = { navigatorTab = if (outline?.isEmpty() == true || bookmarks.isNotEmpty()) NavigatorTab.BOOKMARKS else NavigatorTab.CONTENTS },
                    onOpenPages = { navigatorTab = NavigatorTab.PAGES },
                    onTogglePageBookmark = {
                        if (bookmarks.any { it.page == page }) {
                            d.ink = d.ink.withBookmarkRemoved(page)
                            bookmarks = d.ink.bookmarks
                            persistWorking()
                        } else {
                            bookmarkPrompt = page
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 8.dp).withToolTabs()
                )
            }

            // A page that will not rasterise used to look identical to a genuinely blank one.
            // Say so, and record why, rather than leaving the user staring at white.
            if (damaged && doc != null) {
                Card(
                    modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("This file is damaged", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(
                            "It opens with no pages to show. Another copy of the part, if there is one, " +
                                "is used in its place once the library has been sorted.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            } else if (renderFailed && doc != null) {
                Card(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "This page did not render",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            "You can still draw on it, and anything you draw will save normally. " +
                                "Details are in Settings, Diagnostics.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (inFocus) {
                // Anything waiting to be put on the page says so, and says how. Stamps and symbols
                // both land here, because from the user's side they are the same action.
                (armedItem as? DrawingView.Placement.ImageItem)?.let { item ->
                    Card(
                        modifier = Modifier.align(Alignment.TopCenter).padding(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Row(
                            Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Tap to place, or drag to size  ·  ${item.label}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            TextButton(onClick = {
                                drawingView.value?.disarmPlacement()
                            }) { Text("Done") }
                        }
                    }
                }

                // Down the side where there is room for it. A settings panel across the foot of the
                // page was squeezed between the tray, the selection bar and the toolbar, all of which
                // kept their space while the panel - the thing actually being worked in - lost its.
                val sidePanel = LocalConfiguration.current.screenWidthDp >= 840
                armedSettings?.let { kind ->
                    StampSettingsPanel(
                        shelf = tools.stampShelf, update = tools::editStampShelf,
                        kind = kind,
                        options = tools.stampOptionsFor(kind),
                        subtitle = "For the next one you place",
                        editKey = "armed:" + kind.name,
                        preview = true,
                        recentColours = tools.customColors,
                        onChange = { o ->
                            tools.editStampShelf { it.withOptions(kind, o) }
                            if ((armedItem as? DrawingView.Placement.StampItem)?.kind == kind) {
                                drawingView.value?.armStamp(kind, tools.stampOptionsFor(kind))
                            }
                        },
                        onDone = { armedSettings = null },
                        side = sidePanel,
                        modifier = Modifier.align(
                            if (sidePanel) Alignment.CenterEnd else Alignment.BottomCenter
                        )
                    )
                }
                placedSettings?.let { tag ->
                    val kind = com.inkslate.core.Stamps.kindOf(tag)
                    if (kind != null) {
                        StampSettingsPanel(
                            shelf = tools.stampShelf, update = tools::editStampShelf,
                            kind = kind,
                            options = tag.options,
                            placedSize = com.inkslate.core.Stamps.placementSize(drawingView.value?.selectedStrokes().orEmpty()),
                            subtitle = "Selected stamp and future placements",
                            editKey = "placed:" + tag.group,
                            preview = false,
                            recentColours = tools.customColors,
                            onChange = { o ->
                                drawingView.value?.previewStampEdit(o)
                                // Keep its size: this is the look being set, not where it stands.
                                tools.editStampShelf {
                                    it.withOptions(kind, o.copy(size = it.optionsFor(kind).size, shapeHeight = it.optionsFor(kind).shapeHeight))
                                }
                                dirty = true
                            },
                            onDone = ::endPlacedSettings,
                            side = sidePanel,
                            modifier = Modifier.align(
                                if (sidePanel) Alignment.CenterEnd else Alignment.BottomCenter
                            )
                        )
                    }
                }
            }

            // Messages about this document, over the view its bars are showing.
            if (slot.index == host.activeViewIndex) {
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).clearOfToolTabs())
            }
        }
        }
    }

    androidx.compose.runtime.SideEffect {
        host.prepareDesignReload = {
            check(!restructuring && selfWrites == 0) { "A document is being saved or rearranged. Try again in a moment." }
            check(strokesLoaded && recoveryChecked && !writesFrozen) { "A document has not finished loading safely." }
            finishTextBox()
            syncPage()
            doc?.let { document ->
                check(withContext(Dispatchers.IO) { repo.saveWorkingQuietly(document) }) { "Could not save a working copy. Design was not changed." }
            }
        }
        host.topBar = if (com.inkslate.AppFlavor.musicView) topBar else compactTopBar
        host.bottomBar = bottomBar
        host.pane = pane
    }

    // Keeps this document's messages moving while none of its views is on screen. A message
    // nobody draws never times out, and neither does whatever is waiting for it to go: a save
    // that ends by saying so would never finish, as far as the rest of the editor could tell.
    SnackbarHost(snackbar, Modifier.size(0.dp))


    // ---- dialogs -------------------------------------------------------------

    pickingTextColour?.let { background ->
        val look = textBox?.look ?: drawingView.value?.selectedText()?.let(com.inkslate.editor.TextLook::of)
            ?: com.inkslate.editor.TextLook.next
        com.inkslate.ui.ColorPickerDialog(
            initial = if (background) look.fill.takeIf { it != 0 } ?: android.graphics.Color.WHITE else look.color,
            title = if (background) "Box background" else "Text colour",
            presets = ToolState.PALETTE,
            recents = tools.customColors,
            allowAlpha = background,
            onDismiss = { pickingTextColour = null; textBox?.let { it.refocus++ } },
            onPick = { picked ->
                val next = if (background) look.copy(fill = picked) else look.copy(color = picked)
                com.inkslate.editor.TextLook.next = next
                if (textBox == null) restyleSelectedText(next)
                textBox?.let { it.restyle(next); it.refocus++ }
                tools.rememberColor(picked)
                pickingTextColour = null
            }
        )
    }

    cellPrompt?.let { req ->
        com.inkslate.editor.TableEditor(req.table, req.row, req.col, dismiss = { cellPrompt = null }) { edited ->
            drawingView.value?.replaceStroke(req.table, edited)
            dirty = true
            undoTick++
            cellPrompt = null
        }
    }


    navigatorTab?.let { active ->
        com.inkslate.editor.DocumentNavigator(active, { navigatorTab = it }) { section, reportChanges ->
            when (section) {
                NavigatorTab.CONTENTS, NavigatorTab.BOOKMARKS -> {
                    doc?.let { d ->
                        com.inkslate.editor.NavigationList(
                            pageCount = d.pageCount,
                            currentPage = page,
                            outline = outline,
                            bookmarks = bookmarks,
                            onGoToPage = { target ->
                                navigatorTab = null
                                drawingView.value?.goToPage(target)
                            },
                            onRemoveBookmark = { p ->
                                d.ink = d.ink.withBookmarkRemoved(p)
                                bookmarks = d.ink.bookmarks
                                persistWorking()
                            },
                            showContents = section == NavigatorTab.CONTENTS
                        )
                    }
                }
                NavigatorTab.FIND -> {
                    doc?.let { d ->
                        com.inkslate.editor.FindInDocument(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it; searchHits = emptyList(); submittedSearch = null },
                            searching = searching,
                            progressPage = searchProgress,
                            pageCount = d.pageCount,
                            hits = searchHits,
                            onSearch = {
                                submittedSearch = searchQuery
                                searchHits = emptyList()
                                searching = true
                                searchProgress = 0
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        PdfText.search(
                                            d.file, searchQuery, d.pageCount,
                                            onProgress = { p -> searchProgress = p },
                                            onHit = { hit -> searchHits = searchHits + hit }
                                        )
                                    }
                                    searching = false
                                    EventLog.info(
                                        "search",
                                        "\"" + searchQuery + "\" matched " + searchHits.size + " time(s)"
                                    )
                                }
                            },
                            onGoToHit = { hit ->
                                navigatorTab = null
                                drawingView.value?.goToPage(hit.page)
                                drawingView.value?.flashHighlight(hit.page, hit.rects)
                            },
                            pageOf = { it.page }, snippetOf = { it.snippet }, submitted = submittedSearch == searchQuery
                        )
                    }
                }
                NavigatorTab.PAGES -> {
                    doc?.let { d ->
                        val dim = pageDims.firstOrNull() ?: PageDim(612f, 792f)
                        PagesSheet(
                            onPendingChanges = reportChanges,
                            pageCount = d.pageCount,
                            currentPage = page,
                            layout = layout,
                            canEditPages = PageSources.isPdf(d.file),
                            defaultPageWidth = dim.width,
                            defaultPageHeight = dim.height,
                            pageSizeAt = { index ->
                                val d2 = pageDims.getOrNull(index) ?: dim
                                d2.width to d2.height
                            },
                            thumbnailFor = { index ->
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        d.source.renderPage(index, 240)
                                    }.getOrNull()
                                }
                            },
                            paperOf = { index ->
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val wide = (pageDims.getOrNull(index) ?: dim).width
                                        d.source.renderPage(index, com.inkslate.core.PaperRecognizer.widthFor(wide))?.let { b ->
                                            val pixels = IntArray(b.width * b.height)
                                            b.getPixels(pixels, 0, b.width, 0, 0, b.width, b.height)
                                            com.inkslate.core.PaperRecognizer.recognize(
                                                pixels, b.width, b.height, wide, com.inkslate.pdf.BlankDocumentFactory.LINE_COLORS
                                            )
                                        }
                                    }.getOrNull()
                                }
                            },
                            importThumbnailFor = { path, index ->
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        // Opened and closed per thumbnail. Holding a renderer per imported
                                        // file open across the whole sheet would mean a file handle for
                                        // every file the user browsed past and changed their mind about.
                                        PageSources.open(java.io.File(path))?.use { it.renderPage(index, 240) }
                                    }.getOrNull()
                                }
                            },
                            canvasPaper = d.ink.canvas?.let { c ->
                                com.inkslate.ui.PaperStyle(
                                    background = runCatching {
                                        com.inkslate.pdf.BlankDocumentFactory.Background.valueOf(c.background)
                                    }.getOrDefault(com.inkslate.pdf.BlankDocumentFactory.Background.PLAIN),
                                    paperColor = c.paperColor,
                                    lineColor = c.lineColor,
                                    spacing = c.spacing
                                )
                            },
                            onCanvasChange = { style ->
                                repo.setCanvasEnabled(
                                    doc = d,
                                    enabled = style != null,
                                    background = (style?.background
                                        ?: com.inkslate.pdf.BlankDocumentFactory.Background.PLAIN).name,
                                    paperColor = style?.paperColor ?: android.graphics.Color.WHITE,
                                    lineColor = style?.lineColor
                                        ?: android.graphics.Color.parseColor("#8FA8C8"),
                                    spacing = style?.spacing ?: 24f
                                )
                                host.views.forEach { it.view?.canvas = d.ink.canvas }
                                dirty = true
                            },
                            onLayoutChange = { option ->
                                layout = option
                                drawingView.value?.setLayout(option)
                            },
                            onGoToPage = { target -> drawingView.value?.goToPage(target) },
                            onExport = { pages ->
                                // Through the same prompt as everything else. Picking three pages out of the
                                // page manager and having them silently appear as a file beside the original
                                // was the same missing question as exporting the whole document was.
                                navigatorTab = null
                                exportPreset = pages
                                exportOpen = true
                            },
                            onDismiss = { navigatorTab = null },
                            pageCrops = d.ink.pageCrops,
                            onCrop = if (d.ink.canvas == null) { pages, crop ->
                                syncPage()
                                takeIn(d.ink.withPageCrop(pages, crop))
                                host.views.forEach { it.view?.pageCrops = d.ink.pageCrops }
                            } else null,
                            extraActions = com.inkslate.AppFlavor.pagesActions?.let { actions ->
                                { pages, close -> actions(d.file.absolutePath, pages, close) }
                            },
                            onApply = { plan ->
                                navigatorTab = null
                                scope.launch {
                                    // Rearranging writes the document, and while another device has it open
                                    // only one of the two writes. This one takes that over first; the other
                                    // carries on drawing, and its marks follow the pages to where they went.
                                    val session = link
                                    if (session != null && !session.mayRestructureNow(System.currentTimeMillis())) {
                                        session.requestSave()
                                        // Merely being paired is not a page conflict. Only explain a wait when
                                        // the other device actually has this document open.
                                        val waiting = if (session.openPeers().isNotEmpty()) launch {
                                            snackbar.showSnackbar(
                                                "Finishing the page change with your other device...",
                                                duration = SnackbarDuration.Indefinite
                                            )
                                        } else null
                                        val giveUpAt = System.currentTimeMillis() + REARRANGE_WAIT_MS
                                        while (link === session && System.currentTimeMillis() < giveUpAt &&
                                            !session.mayRestructureNow(System.currentTimeMillis())
                                        ) delay(250)
                                        waiting?.cancel()
                                        if (link !== session || !session.mayRestructureNow(System.currentTimeMillis())) {
                                            snackbar.showSnackbar(
                                                "Your other device did not answer, so the pages were left " +
                                                    "as they were. Try again in a moment."
                                            )
                                            return@launch
                                        }
                                    }
                                    // The strokes on screen are the truth; get them into the document before
                                    // anything reorders the pages under them.
                                    syncPage()
                                    restructuring = true
                                    val result = writingDocument {
                                        withContext(Dispatchers.IO) {
                                            repo.saveWorking(d)
                                            repo.rearrangePages(d, plan)
                                        }
                                    }
                                    result.fold(
                                        onSuccess = {
                                            dirty = false
                                            unbaked = false
                                            // Announced like any other write, so a device with this open waits
                                            // for these bytes, and takes the new pages from them.
                                            link?.let { s ->
                                                val rev = withContext(Dispatchers.IO) { FileRevision.of(d.file) }
                                                val now = System.currentTimeMillis()
                                                if (rev != null) {
                                                    s.written(rev, d.ink, now)
                                                    AppPeers.hub.wrote(d.ink.docId, s.lastWrite)
                                                }
                                            }
                                            fileRepo.invalidateThumb(d.file)
                                            // The same page at the same zoom, wherever it has gone to.
                                            host.views.forEach { v ->
                                                v.savedPlace = v.view?.placeOnPage()?.after(plan)
                                                v.savedPlace?.let { v.page = it.page }
                                            }
                                            // Nothing the editor is holding survives this: page count, page
                                            // sizes and every stroke id have changed. Reopen rather than
                                            // patch.
                                            reloadNonce++
                                            snackbar.showSnackbar("Rearranged ${d.file.name}")
                                        },
                                        onFailure = {
                                            restructuring = false
                                            snackbar.showSnackbar(
                                                it.message ?: "Could not rearrange the pages"
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (leaving) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Saving") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        "  Writing ${file.name}.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {}
        )
    }

    if (benchRunning) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Measuring") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        "  Timing each part of a save against this document.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {}
        )
    }

    benchReport?.let { report ->
        AlertDialog(
            onDismissRequest = { benchReport = null },
            title = { Text("Save timings") },
            text = {
                Text(
                    report,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontSize = androidx.compose.ui.unit.TextUnit(
                            10f, androidx.compose.ui.unit.TextUnitType.Sp
                        )
                    ),
                    modifier = Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState()
                    ).heightIn(max = 420.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = { benchReport = null }) { Text("Done") }
            }
        )
    }

    if (restructuring) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Rearranging pages") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        "  Rewriting the document. This can take a moment on a large one.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {}
        )
    }

    bookmarkPrompt?.let { p ->
        BookmarkDialog(
            page = p,
            onDismiss = { bookmarkPrompt = null },
            onConfirm = { label ->
                doc?.let { d ->
                    d.ink = d.ink.withBookmarkAdded(p, label)
                    bookmarks = d.ink.bookmarks
                    persistWorking()
                }
                bookmarkPrompt = null
            }
        )
    }

    if (externalChange) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("This file changed elsewhere") },
            text = {
                Text(
                    "${file.name} was replaced on disk while you had it open - usually another " +
                        "device syncing over.\n\n" +
                        "Reloading folds both sets of handwriting together; nothing you have " +
                        "written here is lost, because it is already saved to this device. " +
                        "Carrying on regardless means the next save writes over what arrived."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    externalChange = false
                    reloadNonce++
                }) { Text("Reload and merge") }
            },
            dismissButton = {
                TextButton(onClick = {
                    externalChange = false
                    // Do not raise this exact arrival again; a later one still counts.
                    ignoredStamp = PageSources.fingerprint(file)
                }) { Text("Carry on") }
            }
        )
    }

    conflictNotice?.let { message ->
        AlertDialog(
            onDismissRequest = { conflictNotice = null },
            title = { Text("Synced changes") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { conflictNotice = null }) { Text("OK") } }
        )
    }

    if (colourPickerOpen) {
        ColorPickerDialog(
            initial = tools.active.color,
            title = "Pen colour",
            presets = ToolState.PALETTE,
            recents = tools.customColors,
            onDismiss = { colourPickerOpen = false },
            onPick = { picked ->
                tools.edit { it.color = picked }
                tools.rememberColor(picked)
                tools.activePreset = -1
                tools.applyTo(drawingView.value)
                colourPickerOpen = false
            }
        )
    }


    if (pressureCurveOpen) {
        PressureCurveDialog(
            initialGamma = tools.active.pressureGamma,
            initialMin = tools.active.pressureMin,
            initialDynamics = tools.active.dynamics,
            onDismiss = { pressureCurveOpen = false },
            onReset = {
                tools.edit {
                    it.pressureGamma = 1f; it.pressureMin = 0.35f; it.dynamics = 1f
                }
                tools.applyTo(drawingView.value)
                pressureCurveOpen = false
            },
            onApply = { g, m, d ->
                tools.edit { it.pressureGamma = g; it.pressureMin = m; it.dynamics = d }
                tools.applyTo(drawingView.value)
                pressureCurveOpen = false
            }
        )
    }

    if (askMode) {
        AlertDialog(
            onDismissRequest = { askMode = false },
            title = { Text("Save ${file.name}") },
            text = {
                Text(
                    "Your handwriting is already in the document - it is written there as you " +
                        "work. This is about what to leave behind now: write over the file you " +
                        "opened, keeping a backup first, or lay down a separate copy."
                )
            },
            confirmButton = {
                TextButton(onClick = { askMode = false; doExport(SaveMode.OVERWRITE) }) {
                    Text("Overwrite")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { askMode = false }) { Text("Cancel") }
                    TextButton(onClick = { askMode = false; doExport(SaveMode.COPY) }) {
                        Text("Save a copy")
                    }
                }
            }
        )
    }

    if (exportOpen) {
        doc?.let { d ->
            ExportDialog(
                documentName = d.file.name,
                pageCount = d.pageCount,
                currentPage = page,
                isPdf = PageSources.isPdf(d.file),
                initialVisibleLayers = tools.visibleLayerMask,
                initialLayerOpacities = tools.layerOpacities,
                presetPages = exportPreset,
                onDismiss = { exportOpen = false; exportPreset = null },
                onExport = { request ->
                    exportOpen = false
                    exportPreset = null
                    runExport(request)
                }
            )
        }
    }

    // Building a long document can take a moment, and an export that gives no sign of having
    // started is one the user taps again.
    if (exporting) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Exporting") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp))
                    Text(
                        "Writing the file...",
                        modifier = Modifier.padding(start = 14.dp)
                    )
                }
            }
        )
    }

    inkRecovery?.let { (backup, count) ->
        AlertDialog(
            onDismissRequest = { inkRecovery = null },
            icon = { Icon(Icons.Default.Restore, null) },
            title = { Text("Missing handwriting?") },
            text = {
                Text(
                    "This document has ${doc?.ink?.totalStrokes ?: 0} marks, but a saved " +
                        "version from " + android.text.format.DateFormat
                        .format("d MMM, HH:mm", backup.lastModified()) +
                        " has $count. Restoring only adds back what is missing."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val f = backup
                    inkRecovery = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { repo.restoreInk(file, f) }
                        r.fold(
                            onSuccess = { n ->
                                val fresh = withContext(Dispatchers.IO) { repo.open(file) }
                                if (fresh != null) {
                                    model.setStrokes(fresh.allStrokes(), fresh.ink.circuits)
                                    doc?.ink = fresh.ink
                                    fresh.close()
                                }
                                dirty = false
                                writesFrozen = false
                                snackbar.showSnackbar("Recovered $n mark(s)")
                            },
                            onFailure = {
                                snackbar.showSnackbar(it.message ?: "Recovery failed")
                            }
                        )
                    }
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { inkRecovery = null }) { Text("Not now") }
            }
        )
    }


    editingCircuitComponent?.takeIf { !it.second.component }?.let { (view, picked) ->
        val wire = view.circuitWire(picked)
        if (wire != null) androidx.compose.runtime.key(picked) {
            CircuitWireDialog(
                value = wire.value,
                onApply = { value ->
                    view.editCircuitWire(picked) { it.copy(value = value) }
                    editingCircuitComponent = null
                },
                onDismiss = { editingCircuitComponent = null }
            )
        }
    }
    editingCircuitComponent?.takeIf { it.second.component }?.let { (view, picked) ->
        val component = view.circuitComponent(picked)
        if (component != null) androidx.compose.runtime.key(picked) {
            CircuitComponentDialog(
                component = component,
                onApply = { reference, value, showLabel ->
                    view.editCircuitComponent(picked) {
                        it.copy(reference = reference, value = value, showLabel = showLabel)
                    }
                    editingCircuitComponent = null
                },
                onDismiss = { editingCircuitComponent = null }
            )
        }
    }

    if (versionsOpen) {
        VersionHistoryDialog(
            backups = remember(versionsOpen) { repo.backupsFor(file) },
            inkVersions = remember(versionsOpen) {
                repo.inkBackupsFor(file).map {
                    InkVersion(it, repo.peekInk(it)?.totalStrokes ?: 0)
                }
            },
            onDismiss = { versionsOpen = false },
            onRestoreInk = { backup ->
                versionsOpen = false
                scope.launch {
                    val r = withContext(Dispatchers.IO) { repo.restoreInk(file, backup) }
                    r.fold(
                        onSuccess = { n ->
                            // reload rather than merge into the live view: the view's snapshot
                            // is about to be written back, and it must not be the stale one
                            doc?.let { d ->
                                val fresh = withContext(Dispatchers.IO) { repo.open(file) }
                                if (fresh != null) {
                                    model.setStrokes(fresh.allStrokes(), fresh.ink.circuits)
                                    d.ink = fresh.ink
                                    fresh.close()
                                }
                            }
                            dirty = false
                            snackbar.showSnackbar(
                                if (n == 0) "That version had nothing extra to restore"
                                else "Recovered $n mark(s)"
                            )
                        },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Recovery failed") }
                    )
                }
            },
            onRestore = { backup ->
                versionsOpen = false
                scope.launch {
                    val r = withContext(Dispatchers.IO) { repo.restoreBackup(backup, file) }
                    r.fold(
                        onSuccess = {
                            snackbar.showSnackbar("Restored ${backup.name}. Reopen to see it.")
                        },
                        onFailure = { snackbar.showSnackbar(it.message ?: "Restore failed") }
                    )
                }
            }
        )
    }




    if (showFileRules) {
        doc?.let { d ->
            FileRulesDialog(
                fileName = d.file.name,
                global = prefs.global(),
                current = prefs.overrideFor(d.file.absolutePath) ?: FileOverride(),
                onDismiss = { showFileRules = false },
                onApply = {
                    prefs.setOverride(d.file.absolutePath, it)
                    showFileRules = false
                }
            )
        }
    }
}


data class CellPromptRequest(val table: Stroke, val row: Int, val col: Int)

@Composable
private fun PageBar(
    page: Int,
    pageCount: Int,
    bookmarked: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenNavigation: () -> Unit,
    onOpenPages: () -> Unit,
    onToggleBookmark: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onPrev, enabled = page > 0) {
            Icon(Icons.Default.ChevronLeft, "Previous page")
        }
        IconButton(onClick = onOpenPages) {
            Icon(Icons.Default.GridView, "Pages")
        }
        // The page indicator opens contents, bookmarks and page jump: it is already where you
        // look when you want to know where you are in a long document.
        TextButton(onClick = onOpenNavigation, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.MenuBook, null, Modifier.size(16.dp))
            Text("  ${page + 1} / $pageCount", style = MaterialTheme.typography.labelLarge)
        }
        IconButton(onClick = onToggleBookmark) {
            Icon(
                if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                if (bookmarked) "Remove bookmark" else "Bookmark this page",
                tint = if (bookmarked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onNext, enabled = page < pageCount - 1) {
            Icon(Icons.Default.ChevronRight, "Next page")
        }
    }
}

@Composable
private fun LoadFailure(message: String, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp)
        ) {
            Text("Cannot open this file", style = MaterialTheme.typography.titleMedium)
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            TextButton(onClick = onClose, modifier = Modifier.padding(top = 12.dp)) {
                Text("Go back")
            }
        }
    }
}

/** Whether the file on disk has caught up with what is on screen. */
private enum class WriteState { SAVED, SAVING, UNSAVED }

/** What a write-through came to - the link needs to know whether a write actually happened. */
enum class WriteOutcome { NOTHING, WRITTEN, FAILED }

/** How long the pen has to be still before the document is written out behind the scenes. */
private const val IDLE_BEFORE_WRITE_MS = 1200L

/**
 * How long rearranging pages waits for another device with the document open to hand over writing
 * it. Longer than the link's own patience with a silent device, which then carries on without it.
 */
private const val REARRANGE_WAIT_MS = 40_000L

/** How long a document may stay behind the opening cover, whatever is still being prepared. */
private const val OPENING_COVER_LIMIT_MS = 20_000L

/**
 * A blank page and a bar while a document's ink is prepared, so it appears whole.
 *
 * It takes touches, so nothing is written on a page that is not shown yet.
 */
@Composable
private fun OpeningCover(name: String, progress: Float) {
    val shown by androidx.compose.animation.core.animateFloatAsState(progress, label = "opening")
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { change -> change.consume() }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Opening $name",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            androidx.compose.material3.LinearProgressIndicator(
                progress = { shown },
                modifier = Modifier.padding(top = 16.dp).width(280.dp)
            )
        }
    }
}
