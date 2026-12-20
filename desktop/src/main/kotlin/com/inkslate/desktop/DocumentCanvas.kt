package com.inkslate.desktop

import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.inkslate.core.Box as InkBox
import com.inkslate.core.PageArranger
import com.inkslate.core.PageExtent
import com.inkslate.core.PageLayout
import com.inkslate.core.InputAction
import com.inkslate.core.InputButton
import com.inkslate.core.InputDevice
import com.inkslate.core.Stroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Where the pages are, as last laid out, for what is drawn over them from outside the canvas. */
class PageMap {
    var slots by mutableStateOf<List<PageSlot>>(emptyList())

    /** A point in ink coordinates on [page], as a place in the window [viewport] looks through. */
    fun toScreen(page: Int, x: Float, y: Float, viewport: Viewport): Offset {
        val slot = slots.firstOrNull { it.index == page } ?: return Offset.Zero
        val doc = slot.fromInk(x, y)
        return viewport.docToScreen(doc.x, doc.y)
    }

    /** The page under the middle of the window, or the nearest to it. */
    fun inView(viewport: Viewport): PageSlot? {
        val at = viewport.centreOfView().let(viewport::screenToDoc)
        return slots.minByOrNull { it.distanceSq(at.x, at.y) }
    }
}

/** One page placed in document space. */
class PageSlot(
    val index: Int,
    val width: Float,
    val height: Float,
    val originX: Float,
    val originY: Float,
    /**
     * Where this slot's top-left sits in the coordinates ink is stored in.
     *
     * Two things move that origin and they must agree, which is why it is one number rather than
     * two ideas. A page with its margins trimmed is laid out at the size of its content while ink
     * stays relative to the whole page, so the trimmed margin is the gap. A canvas is laid out
     * from its own top-left, which moves further negative every time the canvas grows, while ink
     * stays at the coordinates it was written at - so the canvas origin is the gap.
     *
     * Adding this when a point is read and subtracting it when a mark is drawn is what keeps ink
     * where it was put. Getting that pair out of step moves every mark on the page, and by a
     * distance that grows as the canvas does.
     */
    val inkLeft: Float = 0f,
    val inkTop: Float = 0f
) {
    val box: InkBox = InkBox(originX, originY, originX + width, originY + height)

    /** A point in document space, in the coordinates ink on this page is stored in. */
    fun toInk(docX: Float, docY: Float) =
        Offset(docX - originX + inkLeft, docY - originY + inkTop)

    /** And back again - what the drawing side does, which has to undo exactly the above. */
    fun fromInk(inkX: Float, inkY: Float) =
        Offset(inkX + originX - inkLeft, inkY + originY - inkTop)

    fun contains(x: Float, y: Float) =
        x >= originX && x <= originX + width && y >= originY && y <= originY + height

    /** Squared distance from a document point to this page, 0 when inside. */
    fun distanceSq(x: Float, y: Float): Float {
        val dx = when {
            x < originX -> originX - x
            x > originX + width -> x - (originX + width)
            else -> 0f
        }
        val dy = when {
            y < originY -> originY - y
            y > originY + height -> y - (originY + height)
            else -> 0f
        }
        return dx * dx + dy * dy
    }
}

/**
 * The whole document under one camera.
 *
 * This replaced a scrolling list of pages, and had to: the wheel is the zoom here, so the list
 * could not also be having it. Everything is drawn into a single canvas under one translate and
 * one scale, which is also what makes the page arrangements - column, row, grid, spread - fall
 * out of `core/PageArranger` rather than out of a layout container.
 *
 * ## The input model
 *
 * Deliberately a desktop's, not a translation of the tablet's:
 *
 *  - **Wheel** zooms, about the pointer, so what you are looking at stays put.
 *  - **Shift+wheel** and **Ctrl+wheel** pan sideways and vertically, with a throw that carries
 *    and decays rather than moving a fixed step per notch.
 *  - **Middle mouse drag** pans from anywhere, whatever tool is in hand - the one movement that
 *    never has to be selected first.
 *  - **Pen, finger and mouse** all draw. A stylus is preferred over a finger the moment one is
 *    on the glass, which is the tablet's palm rejection and matters just as much on a
 *    touchscreen laptop resting on a wrist.
 */
@Composable
fun DocumentCanvas(
    source: DesktopSource,
    viewport: Viewport,
    layout: PageLayout,
    currentPage: Int,
    onPageChanged: (Int) -> Unit,
    strokes: MutableList<Stroke>,
    selection: Set<String>,
    onSelection: (Set<String>) -> Unit,
    tools: ToolState,
    textMeasurer: TextMeasurer,
    pageFilter: PageFilter,
    newId: () -> String,
    onCommitted: (Op) -> Unit,
    onEditText: (Stroke) -> Unit,
    onPlaceText: (Float, Float, Int, InkBox?) -> Unit,
    onStampPlaced: () -> Unit = {},
    onBeginHandleEdit: () -> Unit = {},
    onDrew: (InkBox) -> Unit = {},
    /** For inputs bound to undo and redo - a thumb button, by default. See InputBindings. */
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onCaptureRegion: (InkBox, Int) -> Unit = { _, _ -> },
    /** Pictures pasted into this document, looked up by the id a stroke carries. */
    images: (String) -> ImageBitmap? = { null },
    /** Trim each page to its printed area, hiding the margins a textbook gives up. */
    cropMargins: Boolean = false,
    pageCrops: Map<String, com.inkslate.core.PageCrop> = emptyMap(),
    /** The words a highlighter path crossed, when this document has a text layer at all. */
    wordsUnder: ((Int, List<Pair<Float, Float>>) -> List<InkBox>)? = null,
    /** Set when this document is a canvas that grows to fit what is written on it. */
    canvas: com.inkslate.core.InkCanvas? = null,
    /** Which document this is, so the workspace's one ruler shows only on the one it lies on. */
    rulerOwner: Any? = null,
    /**
     * Set when a sideways swipe turns the page rather than moving it: +1 for the next page, -1 for
     * the one before. A quick finger swipe, or two fingers across a trackpad.
     */
    onSwipe: ((Int) -> Unit)? = null,
    /** True while a finger should turn pages rather than move them: a fitted page of music. */
    atRest: () -> Boolean = { false },
    /** Put a fitted page of music back where it belongs after a drag that did not turn it. */
    recentre: () -> Unit = {},
    /** The file shown, for the music tools' marks and gestures (InkSheets); null for none. */
    musicPath: String? = null,
    /** Told where the pages are, for what is laid over them: the text box being typed in. */
    map: PageMap? = null,
    /** The mark whose text is open in that box, which is not drawn under it. */
    hiddenId: String? = null,
    clipboard: com.inkslate.editor.ClipboardTray? = null,
    circuitInk: Map<Int, List<Stroke>> = emptyMap(),
    /** The document's circuits, for circuit mode and the select tool and eraser. */
    circuits: CircuitHost? = null,
    modifier: Modifier = Modifier
) {
    // Drawn again when the music tools change what they lay on the pages.
    var marksVersion by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val stop = com.inkslate.core.Perform.onMarksChanged { marksVersion++ }
        onDispose { stop() }
    }
    val swipe by rememberUpdatedState(onSwipe)
    val resting by rememberUpdatedState(atRest)
    val settle by rememberUpdatedState(recentre)
    val extents = remember(source, source.pageCount) {
        (0 until source.pageCount).map {
            val d = source.pageDim(it)
            PageExtent(d.width, d.height)
        }
    }
    // A canvas is one page placed at its own origin - which may be negative - and sized to the
    // room it has grown into rather than to the paper. Everything below then works unchanged,
    // because a grown canvas is still just a slot in document space.
    // The printed area of each page, worked out once from whatever raster arrives first and kept.
    // Re-measuring at every zoom would move the page under the reader's hand for no gain.
    val contentBoxes = remember(source) { mutableStateMapOf<Int, InkBox>() }

    // Grouped by page and ordered highlighter-first once per edit rather than once per frame.
    // Highlighter under the ink it marks is the order the exporter writes, so the two agree.
    //
    // Derived rather than remembered against the list. The list is the same object for the life of
    // the document and changes by being mutated, so remembering against it computes the grouping
    // when the document opens and never again: every mark drawn afterwards stayed out of it and
    // went invisible the moment it stopped being the live one, while sitting in the list the whole
    // time and reappearing on reopening. A derived value watches the contents instead, which is
    // the same thing the frame was watching when the work was done inside it.
    val byPage by remember(strokes) {
        derivedStateOf {
            strokes.groupBy { it.pageIndex }
                .mapValues { (_, marks) -> marks.sortedBy { if (it.isHighlighter) 0 else 1 } }
        }
    }

    // Keep each page's spatial index across edits to the other pages of a book.
    val regions = byPage.mapValues { (index, marks) ->
        androidx.compose.runtime.key(index) {
            remember(marks) { com.inkslate.core.StrokeRegions(marks) }
        }
    }

    // The shapes belong to this document and nothing else; holding them past it is just memory.
    DisposableEffect(source) { onDispose { InkGeometry.clear() } }

    val visibleBoxes = extents.mapIndexed { i, e ->
        pageCrops[i.toString()]?.box(e.width, e.height) ?: if (cropMargins) contentBoxes[i] else null
    }
    val layoutPage = if (layout == PageLayout.SINGLE) currentPage else 0
    val slots = remember(extents, layout, layoutPage, canvas, visibleBoxes) {
        val effective = when {
            canvas != null -> listOf(PageExtent(canvas.width, canvas.height))
            else -> extents.mapIndexed { i, e ->
                visibleBoxes[i]?.let { PageExtent(it.width, it.height) } ?: e
            }
        }
        val origins = PageArranger.arrange(effective, layout, currentPage, canvas?.box)
        effective.mapIndexed { i, e ->
            val (x, y) = origins[i]
            val box = if (canvas == null) visibleBoxes[i] else null
            PageSlot(
                i, e.width, e.height, x, y,
                inkLeft = canvas?.left ?: box?.left ?: 0f,
                inkTop = canvas?.top ?: box?.top ?: 0f
            )
        }
    }
    val bounds = remember(slots, layout, layoutPage, canvas) {
        PageArranger.bounds(
            slots.map { PageExtent(it.width, it.height) },
            slots.map { it.originX to it.originY },
            layout,
            currentPage,
            canvas?.box
        )
    }
    viewport.content = bounds
    viewport.growable = canvas != null

    // The piece of each page that has been rendered, and how big a picture it was rendered into.
    val rasters = remember(source) { mutableStateMapOf<Int, PageTile>() }

    // A small picture of each whole page, made once and kept.
    //
    // The sharp piece above covers the window and a margin, and a pan that outruns the margin
    // would otherwise show bare paper at the leading edge until a new piece had been rendered.
    // This sits underneath and is never missing, so an outrun pan goes momentarily soft instead
    // of blank. A few megabytes a page, which a graphics card keeps without complaint.
    val overviews = remember(source) { mutableStateMapOf<Int, PageTile>() }
    if(musicPath!=null) androidx.compose.runtime.DisposableEffect(musicPath,slots,layout,source) {
        val ready:(String,Int)->Boolean = { path,index ->
            val here=slots.getOrNull(index-1)
            val next=slots.getOrNull(index)
            path==musicPath && layout==PageLayout.SINGLE && here!=null && next!=null &&
                abs(next.width-here.width)<1f && abs(next.height-here.height)<1f &&
                index in overviews && com.inkslate.core.Perform.viewportIsDefault?.invoke()==true
        }
        com.inkslate.core.Perform.previewReady=ready
        onDispose {
            if(com.inkslate.core.Perform.previewReady===ready) com.inkslate.core.Perform.previewReady=null
        }
    }

    // The clock a sharp page fades in by: ticking only while one is fading.
    var fadeNow by remember { mutableStateOf(System.nanoTime()) }
    val newestFade = rasters.values.maxOfOrNull { it.fadeFrom } ?: 0L
    LaunchedEffect(newestFade) {
        if (newestFade == 0L) return@LaunchedEffect
        while (System.nanoTime() - newestFade < TILE_FADE_NS) {
            androidx.compose.runtime.withFrameNanos { }
            fadeNow = System.nanoTime()
        }
        fadeNow = System.nanoTime()
    }

    // A live gesture, kept out of the committed list so that is not rewritten on every move.
    var live by remember { mutableStateOf<List<com.inkslate.core.InkPoint>>(emptyList()) }
    var livePage by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<Stroke?>(null) }
    var marquee by remember { mutableStateOf<InkBox?>(null) }
    /** The ring being drawn for a lasso selection, in the live page's own coordinates. */
    var lasso by remember { mutableStateOf<List<Float>?>(null) }
    /** A stamp being dragged out to its size, drawn where it will land. */
    var pendingStamp by remember { mutableStateOf<List<Stroke>>(emptyList()) }

    /**
     * Where the pointer is hovering, while something is in hand to be placed.
     *
     * Only written while an item is in hand, so an ordinary mouse move over the page costs no
     * redraw at all; with one in hand, a faint copy of it follows the pointer, which is the one
     * thing a mouse can offer that a pen on glass cannot: seeing where it will land before it does.
     */
    var hover by remember { mutableStateOf<Offset?>(null) }

    /**
     * The pages as they are now, readable from inside a gesture that is already running.
     *
     * The drawing gesture used to be keyed on the pages, so it was torn down and rebuilt whenever
     * they changed - and a canvas growing under the pen changes them. That is why a whiteboard
     * could only grow once the pen was lifted: growing it mid-stroke would have destroyed the
     * stroke doing the growing.
     */
    val pages = rememberUpdatedState(slots)
    androidx.compose.runtime.SideEffect { map?.slots = slots }
    val hidden by rememberUpdatedState(hiddenId)
    val onCanvas by rememberUpdatedState(canvas != null)
    var carried by remember { mutableStateOf<Carry?>(null) }
    val canvasOrigin = remember { mutableStateOf(Offset.Zero) }
    // Something held near the edge of the window scrolls the pages under it, so one that is out
    // of sight can be reached without letting go.
    LaunchedEffect(carried) {
        val held = carried ?: return@LaunchedEffect
        while (true) {
            androidx.compose.runtime.withFrameNanos { }
            if (!held.travelled || pages.value.size < 2 || !layout.isContinuous || clipboard?.receiving == true) continue
            val x = com.inkslate.core.PageDrop.edgeScroll(held.at.x, viewport.viewSize.width, 48f, 14f)
            val y = com.inkslate.core.PageDrop.edgeScroll(held.at.y, viewport.viewSize.height, 48f, 14f)
            if (x != 0f || y != 0f) {
                viewport.panBy(x, y)
                held.follow()
            }
        }
    }

    /** And what is selected, for the same reason: the gesture outlives any change to it. */
    val chosen = rememberUpdatedState(selection)
    val beginHandleEdit = rememberUpdatedState(onBeginHandleEdit)

    /** Which page a document point belongs to: the one under it, or the nearest. */
    fun slotAt(x: Float, y: Float): PageSlot? = pages.value.let { current ->
        current.firstOrNull { it.contains(x, y) } ?: current.minByOrNull { it.distanceSq(x, y) }
    }

    /** The item in hand as a click at the hover point would place it, if that is on [slot]. */
    fun ghostFor(slot: PageSlot): List<Stroke> {
        val at = hover ?: return emptyList()
        val (kind, o) = tools.armedStamp ?: return emptyList()
        val doc = viewport.screenToDoc(at)
        if (slotAt(doc.x, doc.y)?.index != slot.index) return emptyList()
        val p = slot.toInk(doc.x, doc.y)
        var n = 0
        return com.inkslate.core.Stamps.build(
            kind, placementBox(kind, o, p.x, p.y, slot.width, slot.height, tools.snapShapes), slot.index, o
        ) { "ghost-${n++}" }.map { it.copy(opacity = 0.35f) }
    }

    // ---- rendering the pages -------------------------------------------------

    // Keep previews moving even during a continuous throw. snapshotFlow coalesces changes
    // while PDFBox is busy. Finish one picture, then check the latest window before doing more.
    LaunchedEffect(source, slots, viewport, cropMargins) {
        if (canvas?.paperIsOurs == true) return@LaunchedEffect
        val attempted = mutableStateMapOf<Int, Boolean>()
        snapshotFlow {
            val regular = previewOrder(slots, viewport, layout, currentPage)
            val order=if(musicPath!=null && layout==PageLayout.SINGLE && currentPage+1 in slots.indices &&
                com.inkslate.core.Perform.previewFraction?.invoke(musicPath,currentPage)!=null)
                (regular+(currentPage+1)).distinct() else regular
            order to order.firstOrNull { it !in attempted }
        }.collect { (order, index) ->
            if (order.isEmpty()) return@collect
            attempted.keys.filter { it !in order }.forEach { attempted.remove(it) }
            overviews.keys.filter { old -> order.none { abs(it - old) <= 4 } }
                .forEach { overviews.remove(it) }
            if (index == null) return@collect
            attempted[index] = true
            val e = extents.getOrNull(index) ?: return@collect
            if (e.width <= 0f || e.height <= 0f) return@collect
            val sharp = rasters[index]
            if (!cropMargins && sharp != null && sharp.covers(InkBox(0f, 0f, e.width, e.height))) {
                overviews.putIfAbsent(index, sharp)
                return@collect
            }
            val small = overviews[index]?.bitmap ?: withContext(Dispatchers.IO) {
                runCatching { source.render(index, OVERVIEW_PX) }.getOrNull()
            } ?: return@collect
            if (index !in overviews) {
                overviews[index] = PageTile(InkBox(0f, 0f, e.width, e.height), small)
            }
            if (cropMargins && index !in contentBoxes) {
                withContext(Dispatchers.Default) {
                    val pixels = small.toPixelMap()
                    com.inkslate.core.MarginCrop.detect(
                        small.width, small.height, e.width, e.height
                    ) { x, y -> pixels[x, y].toArgb() }
                }?.let { contentBoxes[index] = it }
            }
        }
    }

    // A fitted page turn can leave both scale and offset identical. Include the layout
    // itself so a jump beyond the preloaded pages always schedules a new sharp picture.
    suspend fun sharpen() {
        val scale = viewport.scale
        if (scale <= 0f || viewport.viewSize == Size.Zero) return
        val window = viewport.pageWindow()
        for (i in PageArranger.drawRange(slots.size, layout, currentPage)) {
            val slot = slots[i]
            if (!slot.box.intersects(window)) continue
            // The page itself, in the coordinates ink is stored in. On a canvas the page is a
            // rectangle somewhere inside it; everywhere else the page is the whole of it.
            val printed = extents.getOrNull(slot.index)
            val originX = canvas?.paperLeft ?: 0f
            val originY = canvas?.paperTop ?: 0f
            // Sized by the page that was actually read, not by the paper the canvas says it has.
            // The two part company whenever the page on disk grows after it was read - a save
            // here that enlarged it, or another device's copy merged in - and a picture of the
            // old page laid across the new paper was stretched to fit, everything on it included.
            val pageWidth = printed?.width ?: canvas?.paperWidth ?: slot.width
            val pageHeight = printed?.height ?: canvas?.paperHeight ?: slot.height
            if (pageWidth <= 0f || pageHeight <= 0f) continue

            // Nothing to render for paper this program ruled: it is painted, not photographed.
            if (canvas?.paperIsOurs == true) continue

            val wholePage = InkBox(0f, 0f, pageWidth, pageHeight)
            // What of the page is inside the window, in the page's own points.
            val corner = slot.toInk(viewport.offset.x, viewport.offset.y)
            val far = slot.toInk(
                viewport.offset.x + viewport.viewSize.width / scale,
                viewport.offset.y + viewport.viewSize.height / scale
            )
            val seen = InkBox(
                (corner.x - originX).coerceIn(0f, pageWidth),
                (corner.y - originY).coerceIn(0f, pageHeight),
                (far.x - originX).coerceIn(0f, pageWidth),
                (far.y - originY).coerceIn(0f, pageHeight)
            )
            if (seen.width <= 0f || seen.height <= 0f) continue

            // Rendered with a margin around it, so that moving the page a little does not mean
            // rendering it again - and so a throw has somewhere to land before it catches up.
            val marginX = seen.width * TILE_MARGIN
            val marginY = seen.height * TILE_MARGIN
            val want = InkBox(
                (seen.left - marginX).coerceAtLeast(0f),
                (seen.top - marginY).coerceAtLeast(0f),
                (seen.right + marginX).coerceAtMost(pageWidth),
                (seen.bottom + marginY).coerceAtMost(pageHeight)
            )

            // Sharp enough for the window and no sharper. A picture bigger than the graphics card
            // will keep is sent across again on every frame, which is what this is all about.
            val needed = (seen.width * scale).roundToInt()
            val held = rasters[slot.index]
            val enough = held != null &&
                held.covers(seen) &&
                !RasterLadder.shouldRemake(held.acrossPx(seen.width), needed)
            if (enough) continue

            val across = RasterLadder.rungFor((want.width * scale).roundToInt())
                .coerceAtMost(MAX_TILE_PX)
            // The width a whole page of music is drawn at here, for drawing the next songs' pages
            // at the same width before they are turned to.
            if (want.left <= 0.5f && want.top <= 0.5f && want.right >= pageWidth - 0.5f && want.bottom >= pageHeight - 0.5f) PageWarm.across = across
            // A source without region support returns a whole page. Keep its true bounds
            // so a zoomed image or rotated PDF cannot shift underneath its annotations.
            val (bmp, region) = withContext(Dispatchers.IO) {
                val piece = runCatching { source.renderRegion(slot.index, want, across) }.getOrNull()
                if (piece != null) {
                    piece to want
                } else {
                    val width = (pageWidth * scale).roundToInt().coerceIn(1, MAX_TILE_PX)
                    runCatching { source.render(slot.index, width) }.getOrNull() to wholePage
                }
            }
            val soft = overviews[slot.index]
            val trustworthy = bmp != null && (soft == null || withContext(Dispatchers.Default) {
                looksLike(bmp, soft, region, pageWidth, pageHeight)
            })
            if (bmp != null && !trustworthy) {
                EventLog.warn(
                    "render",
                    "A rendered piece of page ${slot.index + 1} did not match the page; " +
                        "falling back to the whole page"
                )
            }
            if (trustworthy) {
                // The first sharp picture of a page whose soft one has been showing a while fades
                // in over it; one that came at once (kept from before) just appears.
                val late = held == null && soft != null && System.nanoTime() - soft.arrived > TILE_SNAP_NS
                rasters[slot.index] = PageTile(region, bmp!!, fadeFrom = if (late) System.nanoTime() else 0L)
            }
        }

        // Pictures of pages nowhere near the window are memory and nothing else. A document read
        // end to end would otherwise hold a picture of every page it had passed through.
        val near = previewOrder(slots, viewport, layout, currentPage)
        if (near.isNotEmpty()) {
            val first = near.min()
            val last = near.max()
            rasters.keys.filter { it < first - 1 || it > last + AHEAD }
                .forEach { rasters.remove(it) }
        }

        // A page at a time, the next pages are drawn before they are asked for - whole, at the
        // sharpness this one is shown at - so a turn, however quick, lands on a finished page
        // rather than on blank paper waiting for it.
        if (layout == PageLayout.SINGLE && canvas == null && !cropMargins && pageCrops.isEmpty()) {
            for (i in listOf(currentPage + 1, currentPage - 1) + (2..AHEAD).map { currentPage + it }) {
                if (i !in extents.indices || i in rasters) continue
                val e = extents[i]
                if (e.width <= 0f || e.height <= 0f) continue
                val across = RasterLadder.rungFor((e.width * scale).roundToInt()).coerceAtMost(MAX_TILE_PX)
                val bmp = withContext(Dispatchers.IO) {
                    runCatching { source.render(i, across) }.getOrNull()
                } ?: continue
                rasters[i] = PageTile(InkBox(0f, 0f, e.width, e.height), bmp)
            }
        }
    }

    LaunchedEffect(source, slots, viewport, cropMargins) {
        snapshotFlow { Triple(viewport.scale, viewport.offset, viewport.viewSize) }
            .collectLatest {
                kotlinx.coroutines.delay(90)
                sharpen()
            }
    }

    // The page in view is the one the toolbar and the page counter mean.
    //
    // Watched from inside the effect rather than keyed on. The camera's position and zoom are
    // state, and reading them out here read them while composing - so every frame of a pan or a
    // zoom invalidated this whole composable and rebuilt it, which is what made moving the camera
    // stutter while drawing on it stayed smooth. Drawing only ever changes what the frame reads.
    val page = rememberUpdatedState(currentPage)
    LaunchedEffect(slots) {
        snapshotFlow { viewport.offset to viewport.scale }
            .debounce(120)
            .collect {
                // A fitted page of music is the page it was turned to. Reading it back off the
                // camera mid-turn could name the one beside it, and the next turn would skip one.
                if (resting()) return@collect
                val centre = viewport.screenToDoc(
                    Offset(viewport.viewSize.width / 2f, viewport.viewSize.height / 3f)
                )
                slotAt(centre.x, centre.y)?.let {
                    if (it.index != page.value) onPageChanged(it.index)
                }
            }
    }

    // Two fingers on the glass pan and zoom, which Windows reports to nobody but the window's own
    // message loop - so it arrives here rather than as a gesture. Positions come in screen pixels
    // and the canvas works in its own, which is the one conversion needed.
    DisposableEffect(viewport) {
        PenInput.onGesture = { centreX, centreY, dx, dy, zoom ->
            val origin = PointerDiagnostics.canvasOriginOnScreen()
            if (origin != null) {
                val about = Offset(centreX - origin.x, centreY - origin.y)
                viewport.stop()
                viewport.panBy(dx, dy, freely = true)
                viewport.zoomBy(zoom, about)
            }
        }
        onDispose { PenInput.onGesture = null }
    }

    // Request frames only for an active throw. Idle tabs otherwise keep the render loop awake.
    LaunchedEffect(viewport) {
        while (true) {
            snapshotFlow { viewport.velocity }.first { it != Offset.Zero }
            var last = androidx.compose.runtime.withFrameNanos { it }
            while (viewport.velocity != Offset.Zero) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                if (!viewport.advanceMomentum(dt)) break
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            // Nothing drawn outside the canvas's own rectangle. Filling the whole window, the
            // window's edge did this; in one half of a split, a page panned towards the divider
            // was drawn straight on over the other document, and over the bars above it.
            .clipToBounds()
            .background(androidx.compose.material3.MaterialTheme.colorScheme.background)
            .onSizeChanged { viewport.viewSize = Size(it.width.toFloat(), it.height.toFloat()) }
            // Where the drawing surface sits in the window, which is what lets a pointer reading
            // be carried out to the screen and compared with the cursor. See PointerDiagnostics.
            .onGloballyPositioned {
                canvasOrigin.value = it.positionInWindow()
                PointerDiagnostics.canvasAt(canvasOrigin.value)
            }
            .pointerInput(Unit) { awaitPointerEventScope { wheelLoop(viewport, { swipe }, { resting() }) } }
            // A finger flicked sideways turns the page. Only watched, never consumed: the finger
            // still moves the page as it goes, and the turn fits the new page afterwards.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var start: Offset? = null
                    // Which contact began it, and where the page was then: a flick that moved the page
                    // (a zoomed page panned by the finger) is a pan, not a turn.
                    var startId: androidx.compose.ui.input.pointer.PointerId? = null
                    var startOffset = Offset.Zero
                    var startedAt = 0L
                    var fingers = 0
                    var fitted = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // A music tool in hand takes presses for itself: no page turns under it.
                        if (com.inkslate.core.Perform.musicTool && musicPath != null) { start = null; continue }
                        // A finger, or - on music with its tools away - the mouse, which then turns
                        // pages rather than writing: click a half, or drag across. A pen still writes.
                        // Not a hand the strip has given a pen or eraser to: that one writes.
                        val fingerTurns = tools.configFor(com.inkslate.core.InputMode.TOUCH).tool == com.inkslate.core.Tool.PAN
                        val mouseTurns = resting() && swipe != null && fingerTurns
                        // A finger, however it arrives: Windows hands a desktop program every finger as
                        // a mouse, and only the pointer reader knows it was one. Taken as a finger, it
                        // turns pages whether or not the tools are out, as on the tablet.
                        fun isFinger(c: PointerInputChange) = c.type == PointerType.Touch ||
                            (c.type == PointerType.Mouse && event.type != PointerEventType.Scroll && InputSignal.deviceOf(c) == InputDevice.FINGER)
                        val touches = event.changes.filter { c ->
                            // Windows hands a pen over as a mouse too: asked what it really is, so the
                            // pen never turns a page - it writes with whatever tool it last had.
                            (isFinger(c) && fingerTurns) || (mouseTurns && c.type == PointerType.Mouse && event.type != PointerEventType.Scroll &&
                                InputSignal.deviceOf(c) != InputDevice.PEN)
                        }
                        // The contact that began it gone up without being taken for a finger (the pen
                        // come near and claimed the device meanwhile): the gesture is over, and did nothing.
                        if(musicPath!=null && (touches.count { it.pressed }>1 ||
                            event.changes.any { it.pressed && !it.previousPressed && it !in touches }))
                            com.inkslate.core.Perform.dismissPreview()
                        val tracked = startId?.let { id -> event.changes.firstOrNull { it.id == id } }
                        if (start != null && tracked != null && !tracked.pressed && touches.none { it.id == tracked.id }) { start = null; startId = null; continue }
                        if (touches.isEmpty()) continue
                        // A real mouse turning pages is kept from moving them; a finger still moves the
                        // page as it goes (when there is room to), like a finger on the tablet.
                        touches.filter { it.type == PointerType.Mouse && !isFinger(it) }.forEach { it.consume() }
                        val down = touches.count { it.pressed }
                        if (start == null && down == 1 && touches.any { it.pressed && !it.previousPressed }) {
                            start = touches.first { it.pressed }.position
                            startId = touches.first { it.pressed }.id
                            startOffset = viewport.offset
                            startedAt = System.currentTimeMillis()
                            fingers = 1
                            fitted = resting()
                        }
                        // Windows hands only the first finger over as a mouse: the reader counts the rest.
                        // Two on the glass are a pinch or a pan, never a turn or a tap.
                        fingers = maxOf(fingers, down, if (PenInput.gesturing) 2 else PenInput.contacts)
                        if (down == 0 && start != null) {
                            val end = touches.first().position
                            val dx = end.x - start.x
                            val dy = end.y - start.y
                            val quick = System.currentTimeMillis() - startedAt < SWIPE_MS
                            val turn = swipe
                            val w = viewport.viewSize.width
                            // A quick flick, or on a fitted page any drag a good way across.
                            // Not when the finger moved the page with it (a zoomed page, panned): that was a pan.
                            val panned = abs(viewport.offset.x - startOffset.x) > abs(dx) * 0.3f
                            // Music follows the tablet's rules (DrawingView): a flick more across
                            // than down turns, a press up to 450 ms is still a tap, and with the
                            // tools out a finger moves the page rather than turning it.
                            val music = musicPath != null
                            val swiped = abs(dx) > (if (music) 1f else 1.5f) * abs(dy) && !panned && (!music || fitted) &&
                                ((quick && abs(dx) > SWIPE_MIN_DP.dp.toPx()) || (fitted && abs(dx) > w * FITTED_SWIPE_SHARE))
                            // A fingertip wobbles as it taps, the more pixels the denser the screen.
                            val slop = TAP_SLOP_DP.dp.toPx()
                            val tapped = System.currentTimeMillis() - startedAt < (if (music) MUSIC_TAP_MS else TAP_MS) && abs(dx) < slop && abs(dy) < slop
                            if (turn != null && fingers == 1 && swiped) {
                                turn(if (dx < 0) 1 else -1)
                            } else if (turn != null && fingers == 1 && tapped) {
                                // A tap turns the page like a pedal would: at the sides - on a
                                // fitted page the left third back, the right third on - and the
                                // middle brings up or puts away the buttons over the page.
                                val share = if (fitted) com.inkslate.core.Perform.TAP_SIDE_SHARE else EDGE_SHARE
                                val h = viewport.viewSize.height
                                when {
                                    end.x < w * share -> if (AppFlavor.edgeTaps) turn(-1)
                                    end.x >= w * (1 - share) -> if (AppFlavor.edgeTaps) turn(1)
                                    else -> com.inkslate.core.Perform.centreTap?.invoke(h > 0 && end.y > h * (1 - com.inkslate.core.Perform.CENTRE_TAP_BOTTOM))
                                }
                            }
                            start = null; startId = null
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        val wanted = when {
                            !tools.hasArmed -> null
                            event.type == PointerEventType.Exit -> null
                            change.pressed -> null
                            else -> change.position
                        }
                        if (wanted != hover) hover = wanted
                    }
                }
            }
            .pointerInput(tools.bindings) { middleDragPan(viewport, tools) }
            // Deliberately not keyed on the zoom. Changing a key tears the gesture detector down
            // and builds it again, which at one key per frame of a zoom is most of the work of
            // zooming; the gesture reads the camera as it runs rather than being rebuilt for it.
            // Not keyed on the pages: see [pages]. A canvas that grows while it is being drawn
            // on changes them, and rebuilding the gesture at that moment drops the stroke.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitDrawingDown()

                    // A finger while a stylus is on the glass is a palm. The tablet ignores it
                    // and so does this, which matters just as much on a laptop resting on a wrist.
                    val stylusDown = currentEvent.changes.any {
                        it.pressed && it.type == PointerType.Stylus
                    }
                    if (down.type == PointerType.Touch && stylusDown) return@awaitEachGesture

                    // A music tool in hand: the press is its - which bars to select, which to clean -
                    // not a mark and not a page turn. Two fingers still move the page.
                    if (com.inkslate.core.Perform.musicTool && musicPath != null && !PenInput.gesturing) {
                        val mode = if (down.type == PointerType.Stylus) com.inkslate.core.InputMode.PEN else if (down.type == PointerType.Mouse) com.inkslate.core.InputMode.MOUSE else com.inkslate.core.InputMode.TOUCH
                        val requested = tools.configFor(mode)
                        com.inkslate.core.Perform.musicBrush = if (requested.tool == com.inkslate.core.Tool.PAN) tools.configFor(com.inkslate.core.InputMode.PEN) else requested
                        val start = viewport.screenToDoc(down.position)
                        val page = slotAt(start.x, start.y) ?: return@awaitEachGesture
                        val pts = ArrayList<Float>()
                        fun add(p: Offset) { val d = viewport.screenToDoc(p); val i = page.toInk(d.x, d.y); pts += i.x; pts += i.y }
                        add(down.position)
                        down.consume()
                        com.inkslate.core.Perform.musicGesture?.invoke(musicPath, page.index, pts.toFloatArray(), false)
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (e.changes.count { it.pressed } > 1) break
                            add(c.position); c.consume()
                            if (!c.pressed) break
                            com.inkslate.core.Perform.musicGesture?.invoke(musicPath, page.index, pts.toFloatArray(), false)
                        }
                        com.inkslate.core.Perform.musicGesture?.invoke(musicPath, page.index, pts.toFloatArray(), true)
                        return@awaitEachGesture
                    }

                    // Music with its tools away: the mouse turns pages (see above), it does not write.
                    if (down.type == PointerType.Mouse && resting() && swipe != null && InputSignal.deviceOf(down) != InputDevice.PEN &&
                        tools.configFor(com.inkslate.core.InputMode.TOUCH).tool == com.inkslate.core.Tool.PAN) return@awaitEachGesture

                    // Name what touched the screen, then ask the table what that does. Naming
                    // and deciding are separate on purpose: everything uncertain about a device
                    // is in the naming, and what follows from it is a row anybody can change.
                    val device = InputSignal.deviceOf(down)
                    val button = InputSignal.buttonOf(device, currentEvent.buttons)
                    val action = tools.bindings.actionFor(device, button)

                    // Two fingers are a pinch, not a stroke, so nothing starts under them.
                    if (PenInput.gesturing) return@awaitEachGesture

                    // The three that are not gestures at all: they happen once, on the press.
                    when (action) {
                        InputAction.NOTHING -> return@awaitEachGesture
                        InputAction.UNDO -> {
                            onUndo()
                            return@awaitEachGesture
                        }

                        InputAction.REDO -> {
                            onRedo()
                            return@awaitEachGesture
                        }

                        else -> Unit
                    }

                    val doc = viewport.screenToDoc(down.position)
                    val slot = slotAt(doc.x, doc.y) ?: return@awaitEachGesture
                    livePage = slot.index

                    // A click on a link opens it - text given a web address, or a link the PDF
                    // already had. The mouse and a finger only: the pen always writes. Not with
                    // the text or select tool, where a click means those.
                    val handTool = action.mode?.let { tools.configFor(it).tool }
                    if (device != InputDevice.PEN && handTool != com.inkslate.core.Tool.TEXT && handTool != com.inkslate.core.Tool.SELECT) {
                        val at = slot.toInk(doc.x, doc.y)
                        val link = strokes.lastOrNull {
                            it.pageIndex == slot.index && it.kind == Stroke.Kind.TEXT && it.link != null &&
                                it.rawBoundsBox().let { b -> at.x in b.left..b.right && at.y in b.top..b.bottom }
                        }?.link ?: runCatching { source.links(slot.index) }.getOrNull()?.firstOrNull { it.contains(at.x, at.y) }?.uri
                        if (link != null) {
                            val up = waitForUpOrCancellation()
                            if (up != null && (up.position - down.position).getDistance() < 12f) {
                                if (com.inkslate.core.Links.safe(link)) runCatching { SystemShell.openUrl(link) }
                                    .onFailure { EventLog.warn("link", "Could not open $link: ${it.message}") }
                                else EventLog.warn("link", "Not opened, not a web link: $link")
                            }
                            return@awaitEachGesture
                        }
                    }

                    handlePageGesture(
                        down = down,
                        slot = slot,
                        viewport = viewport,
                        strokes = strokes,
                        selection = chosen.value,
                        onSelection = onSelection,
                        tools = tools,
                        newId = newId,
                        onCommitted = onCommitted,
                        onEditText = onEditText,
                        onPlaceText = onPlaceText,
                        onLive = { live = it },
                        onPending = { pending = it },
                        onMarquee = { marquee = it },
                        onLasso = { lasso = it },
                        onPendingStamp = { pendingStamp = it },
                        onStampPlaced = onStampPlaced,
                        onBeginHandleEdit = beginHandleEdit.value,
                        onDrew = onDrew,
                        onCaptureRegion = onCaptureRegion,
                        wordsUnder = wordsUnder,
                        action = action,
                        rulerOwner = rulerOwner,
                        pages = { if (onCanvas) emptyList() else pages.value },
                        onCarry = { carried = it },
                        overClipboard = { point ->
                            val over = point != null && clipboard?.contains(canvasOrigin.value + point) == true
                            clipboard?.receiving = over
                            over
                        },
                        hiddenId = hidden,
                        circuits = circuits
                    )
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val vp = viewport
            // Measured around the whole frame rather than sampled, because a stutter is one slow
            // frame among fast ones and sampling is exactly what misses it.
            val startedNs = System.nanoTime()
            RenderStats.startFrame()
            var drawnStrokes = 0
            var pagesVisible = 0
            translate(-vp.offset.x * vp.scale, -vp.offset.y * vp.scale) {
                scale(vp.scale, vp.scale, pivot = Offset.Zero) {
                    val window = vp.pageWindow()
                    for (i in PageArranger.drawRange(slots.size, layout, currentPage)) {
                        val slot = slots[i]
                        if (!slot.box.intersects(window)) continue
                        pagesVisible++
                        // What of this page is on screen, in the coordinates its marks are
                        // stored in - so a mark can be skipped by comparing two rectangles
                        // rather than by drawing it and letting the clip decide.
                        val topLeft = slot.toInk(vp.offset.x, vp.offset.y)
                        val bottomRight = slot.toInk(
                            vp.offset.x + vp.viewSize.width / vp.scale,
                            vp.offset.y + vp.viewSize.height / vp.scale
                        )
                        val onScreen =
                            InkBox(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
                        val tile = rasters[slot.index]
                        val alpha = tile?.shown(fadeNow) ?: 1f
                        translate(slot.originX, slot.originY) {
                            drawnStrokes += drawPage(
                                canvas = canvas,
                                slot = slot,
                                visibleInPage = onScreen,
                                tile = tile,
                                tileAlpha = alpha,
                                overview = overviews[slot.index]?.takeUnless {
                                    alpha >= 1f && tile != null && tile.covers(it.region)
                                },
                                strokes = byPage[slot.index].orEmpty(),
                                visibleStrokes = regions[slot.index]?.query(onScreen).orEmpty()
                                    .let { all -> if (hiddenId == null) all else all.filter { it.id != hiddenId } },
                                selection = selection,
                                live = if (livePage == slot.index) live else emptyList(),
                                pending = pending?.takeIf { it.pageIndex == slot.index },
                                marquee = marquee?.takeIf { livePage == slot.index },
                                lasso = lasso?.takeIf { livePage == slot.index },
                                pendingStamp = pendingStamp.filter { it.pageIndex == slot.index },
                                ghost = ghostFor(slot),
                                tools = tools,
                                textMeasurer = textMeasurer,
                                pageFilter = pageFilter,
                                crop = visibleBoxes[slot.index],
                                scale = vp.scale,
                                ruler = tools.ruler?.takeIf {
                                    tools.rulerVisible && tools.rulerOwner === rulerOwner &&
                                        it.page == slot.index
                                },
                                images = images,
                                circuitInk = circuitInk[slot.index].orEmpty(),
                                marks = musicPath?.let { path -> marksVersion.let { com.inkslate.core.Perform.pageMarks?.invoke(path, slot.index, extents.getOrNull(slot.index)?.width ?: slot.width, extents.getOrNull(slot.index)?.height ?: slot.height) } }
                            )
                        }
                    }
                    if(musicPath!=null && layout==PageLayout.SINGLE) {
                        marksVersion
                        val turn=com.inkslate.core.Perform.preview
                        val here=slots.getOrNull(currentPage)
                        val next=slots.getOrNull(currentPage+1)
                        if(turn!=null && turn.path==musicPath && turn.page==currentPage && here!=null &&
                            next!=null && next.index in overviews) {
                            val ink=byPage[next.index].orEmpty()
                            translate(here.originX,here.originY) {
                                val cut=here.height*turn.fraction
                                clipRect(0f,0f,here.width,cut) {
                                    drawPage(canvas=null,slot=next,visibleInPage=null,tile=rasters[next.index],
                                        overview=overviews[next.index],strokes=ink,visibleStrokes=ink,
                                        selection=emptySet(),live=emptyList(),pending=null,ghost=emptyList(),
                                        marquee=null,lasso=null,pendingStamp=emptyList(),tools=tools,
                                        textMeasurer=textMeasurer,pageFilter=pageFilter,crop=visibleBoxes[next.index],
                                        scale=vp.scale,ruler=null,images=images,circuitInk=circuitInk[next.index].orEmpty())
                                }
                                drawLine(Color(0xff497ac5),Offset(0f,cut),Offset(here.width,cut),2.dp.toPx()/vp.scale)
                            }
                        }
                    }
                    // What is in the hand, where it hangs over the edge of the page it came from.
                    // Only that part: the rest was drawn with its page, and translucent ink laid
                    // down twice is a different colour.
                    carried?.takeIf { canvas == null }?.let { held ->
                        slots.firstOrNull { it.index == held.page }?.let { from ->
                            clipRect(
                                from.originX, from.originY, from.originX + from.width, from.originY + from.height,
                                clipOp = androidx.compose.ui.graphics.ClipOp.Difference
                            ) {
                                translate(from.originX - from.inkLeft, from.originY - from.inkTop) {
                                    for (s in byPage[held.page].orEmpty()) if (s.id in held.ids) when (s.kind) {
                                        Stroke.Kind.TABLE -> drawTableStroke(s, textMeasurer)
                                        Stroke.Kind.TEXT -> drawTextStroke(s, textMeasurer)
                                        Stroke.Kind.IMAGE -> drawImageStroke(s, images)
                                        else -> drawStroke(s)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            RenderStats.totalStrokes = strokes.size
            RenderStats.livePoints = live.size
            RenderStats.pageCount = slots.size
            RenderStats.pagesResident = rasters.size
            RenderStats.pagesVisible = pagesVisible
            RenderStats.recordFrame((System.nanoTime() - startedNs) / 1_000_000f, drawnStrokes)
            RenderStats.noteIfSlow(vp.scale)
        }
    }
}

/**
 * A pasted picture, drawn into the rectangle its stroke describes.
 *
 * The crop is applied here rather than to the stored file, so the picture stays whole on disk: it
 * is shared between devices and referenced by id, and trimming the bytes would change what every
 * other copy shows - and would throw the trimmed edges away for good.
 */
internal fun DrawScope.drawImageStroke(s: Stroke, images: (String) -> ImageBitmap?) {
    val box = s.rectBox()
    if (box.isEmpty) return
    val id = s.imageId
    val picture = id?.let(images)
    if (picture == null) {
        // A placeholder rather than nothing: a picture whose file has not synced yet should look
        // like a picture that is missing, not like a gap where nothing was ever put.
        drawRect(
            Color(0x22FFFFFF),
            topLeft = Offset(box.left, box.top),
            size = Size(box.width, box.height)
        )
        return
    }

    val crop = s.cropPixels(picture.width, picture.height)
    drawImage(
        image = picture,
        srcOffset = IntOffset(crop?.get(0) ?: 0, crop?.get(1) ?: 0),
        srcSize = IntSize(
            (crop?.let { it[2] - it[0] }) ?: picture.width,
            (crop?.let { it[3] - it[1] }) ?: picture.height
        ),
        dstOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt()),
        dstSize = IntSize(box.width.roundToInt(), box.height.roundToInt()),
        alpha = s.opacity.coerceIn(0f, 1f)
    )
}

/**
 * A rendered piece of a page: which part of it, and the picture of that part.
 *
 * Kept as a piece rather than the whole page because the whole page, at the size it is shown when
 * the view is magnified, is a bitmap of tens of megabytes - far more than a graphics card will
 * hold on to between frames, so it was being sent across again for every frame at around forty
 * milliseconds a page. What is on screen is never bigger than the window.
 */
class PageTile(
    val region: InkBox,
    val bitmap: ImageBitmap,
    /**
     * When it began fading in over the soft picture under it (System.nanoTime), or 0 to show at
     * once. A sharp page arriving after its soft picture fades in, rather than snapping sharp.
     */
    val fadeFrom: Long = 0L,
    /** When it arrived, for telling whether a later, sharper picture came too late to snap in. */
    val arrived: Long = System.nanoTime()
) {
    /** How far faded in it is at [now], 0 to 1. */
    fun shown(now: Long): Float = if (fadeFrom == 0L) 1f else ((now - fadeFrom) / TILE_FADE_NS.toFloat()).coerceIn(0f, 1f)


    /** Whether this piece covers everything now being looked at. */
    fun covers(seen: InkBox): Boolean =
        region.left <= seen.left + 0.5f && region.top <= seen.top + 0.5f &&
            region.right >= seen.right - 0.5f && region.bottom >= seen.bottom - 0.5f

    /** How many pixels this holds across [pageSpan] page points, for comparing sharpness. */
    fun acrossPx(pageSpan: Float): Int =
        if (region.width <= 0f) 0 else (bitmap.width * pageSpan / region.width).roundToInt()
}

/** Put a rendered piece of page where it belongs, in the page's own coordinates. */
private fun DrawScope.drawTile(
    tile: PageTile,
    offsetX: Float,
    offsetY: Float,
    pageFilter: PageFilter,
    alpha: Float = 1f
) {
    if (alpha <= 0f) return
    if (tile.bitmap.width <= 0 || tile.bitmap.height <= 0) return
    translate(offsetX + tile.region.left, offsetY + tile.region.top) {
        scale(
            tile.region.width / tile.bitmap.width,
            tile.region.height / tile.bitmap.height,
            pivot = Offset.Zero
        ) {
            drawImage(tile.bitmap, alpha = alpha, colorFilter = pageFilter.colorFilter)
        }
    }
}

/**
 * How much beyond the window is rendered, as a fraction of it.
 *
 * Enough that an ordinary nudge of the page does not mean rendering it again; little enough that
 * the picture stays small. Rendering exactly the window would re-render on every frame of a pan.
 */
private const val TILE_MARGIN = 0.15f

/** The widest a rendered piece may be: comfortably inside what a graphics card will keep. */
private const val MAX_TILE_PX = 3_000

/** How wide the small picture of a whole page is. Soft, but never missing. */
internal const val OVERVIEW_PX = 1_100

/** How long a sharp page takes to fade in over its soft picture. */
private const val TILE_FADE_NS = 180_000_000L

/** A sharp picture arriving within this of its soft one is shown straight away: no fade. */
private const val TILE_SNAP_NS = 90_000_000L

/** The width whole pages of music were last drawn at, to draw coming songs' pages at ahead. */
object PageWarm {
    @Volatile var across: Int? = null
}

/**
 * Whether a rendered piece of a page resembles the same part of the whole page.
 *
 * Only how light it is, sampled from a handful of patches. That is enough to catch the failure
 * this exists for - a piece that came back blank or black - without being so fussy that a piece
 * rendered sharper than the picture it is compared against counts as wrong.
 */
private fun looksLike(
    piece: ImageBitmap,
    overview: PageTile?,
    region: InkBox,
    pageWidth: Float,
    pageHeight: Float
): Boolean {
    val whole = overview ?: return true
    if (pageWidth <= 0f || pageHeight <= 0f) return true
    return runCatching {
        val mine = brightnessOf(piece, 0f, 0f, 1f, 1f)
        val theirs = brightnessOf(
            whole.bitmap,
            region.left / pageWidth,
            region.top / pageHeight,
            region.width / pageWidth,
            region.height / pageHeight
        )
        if (mine < 0f || theirs < 0f) true else kotlin.math.abs(mine - theirs) < 0.35f
    }.getOrDefault(true)
}

/** Mean brightness of a fraction of a picture, from sampled patches. -1 when it cannot be read. */
private fun brightnessOf(
    image: ImageBitmap,
    fromX: Float,
    fromY: Float,
    spanX: Float,
    spanY: Float
): Float {
    val left = (image.width * fromX).roundToInt().coerceIn(0, image.width - 1)
    val top = (image.height * fromY).roundToInt().coerceIn(0, image.height - 1)
    val width = (image.width * spanX).roundToInt().coerceIn(1, image.width - left)
    val height = (image.height * spanY).roundToInt().coerceIn(1, image.height - top)
    var total = 0f
    var seen = 0
    for (row in 0 until 4) {
        for (column in 0 until 4) {
            val x = (left + width * column / 4).coerceIn(left, left + width - 1)
            val y = (top + height * row / 4).coerceIn(top, top + height - 1)
            val patchW = minOf(6, left + width - x)
            val patchH = minOf(6, top + height - y)
            if (patchW <= 0 || patchH <= 0) continue
            val pixels = image.toPixelMap(x, y, patchW, patchH)
            for (py in 0 until patchH) {
                for (px in 0 until patchW) {
                    val colour = pixels[px, py]
                    total += (colour.red + colour.green + colour.blue) / 3f
                    seen++
                }
            }
        }
    }
    return if (seen == 0) -1f else total / seen
}

internal fun Viewport.pageWindow(): InkBox {
    val p = offset
    return InkBox(p.x, p.y, p.x + viewSize.width / scale, p.y + viewSize.height / scale)
}

/** Pages in the window first, then a screen of insurance on either side. */
internal fun previewOrder(
    slots: List<PageSlot>, viewport: Viewport, layout: PageLayout, currentPage: Int
): List<Int> {
    if (viewport.viewSize == Size.Zero || viewport.scale <= 0f) return emptyList()
    val window = viewport.pageWindow()
    val near = InkBox(window.left - window.width, window.top - window.height,
        window.right + window.width, window.bottom + window.height)
    val x = (window.left + window.right) / 2
    val y = (window.top + window.bottom) / 2
    return PageArranger.drawRange(slots.size, layout, currentPage)
        .filter { slots[it].box.intersects(near) }
        .sortedWith(compareBy({ !slots[it].box.intersects(window) }, { slots[it].distanceSq(x, y) }))
}

/**
 * One page: its paper, its raster, its ink, and whatever is being drawn on it right now.
 *
 * Called inside a translate to the page's own origin, so everything below is in page
 * coordinates - which is exactly the space strokes are stored in.
 */
/** Draws one page and returns how many marks it actually put on the screen. */
private fun DrawScope.drawPage(
    canvas: com.inkslate.core.InkCanvas?,
    slot: PageSlot,
    /** The part of this page inside the window, in the coordinates marks are stored in. */
    visibleInPage: InkBox?,
    tile: PageTile?,
    /** The whole page, small, drawn under [tile] so there is never bare paper. */
    overview: PageTile?,
    /** How far [tile] has faded in over [overview]. */
    tileAlpha: Float = 1f,
    /** This page's marks, already ordered - see the caller. */
    strokes: List<Stroke>,
    visibleStrokes: List<Stroke>,
    selection: Set<String>,
    live: List<com.inkslate.core.InkPoint>,
    pending: Stroke?,
    /** A faint copy of the item in hand, where a click would put it. */
    ghost: List<Stroke>,
    marquee: InkBox?,
    /** The ring being drawn for a lasso selection, in this page's own coordinates. */
    lasso: List<Float>?,
    /** A stamp being dragged out to its size. */
    pendingStamp: List<Stroke>,
    tools: ToolState,
    textMeasurer: TextMeasurer,
    pageFilter: PageFilter,
    crop: InkBox?,
    scale: Float,
    ruler: com.inkslate.core.Ruler?,
    images: (String) -> ImageBitmap?,
    circuitInk: List<Stroke> = emptyList(),
    /** What the music tools lay on this page, in its ink coordinates: over the print, under the ink. */
    marks: List<com.inkslate.core.PageMark>? = null
): Int {
    var drawn = 0
    if (canvas != null) {
        // The canvas is drawn in its own coordinates, which start where it starts - and that may
        // be negative. Everything on it, including the page's raster, is placed against that.
        translate(-canvas.left, -canvas.top) {
            val paperAt = System.nanoTime()
            with(CanvasPaper) { drawCanvasPaper(canvas, scale, visibleInPage) }
            RenderStats.addPaper(System.nanoTime() - paperAt)
            val pageAt = System.nanoTime()
            // Paper this program ruled is already drawn, across the whole canvas and without a
            // seam, by the paint above. Drawing the page's picture over the middle of it would
            // put a photograph of the same lines on top of the lines themselves - the same ruling
            // twice, agreeing everywhere except in sharpness, which is what made the old page
            // edge visible at close zoom. A page somebody brought with them is drawn as it is.
            if (!canvas.paperIsOurs) {
                overview?.let { drawTile(it, canvas.paperLeft, canvas.paperTop, pageFilter) }
                tile?.let { drawTile(it, canvas.paperLeft, canvas.paperTop, pageFilter, tileAlpha) }
            }
            RenderStats.addRaster(System.nanoTime() - pageAt)
        }
    } else {
        val pageAt = System.nanoTime()
        drawRect(Color.White, topLeft = Offset.Zero, size = Size(slot.width, slot.height))
        // A cropped page is laid out at its content's size while the picture is still of the whole
        // page, so it is drawn shifted by the trimmed margin. Stroke coordinates stay relative to
        // the whole page, which is what makes turning the crop on and off unable to move ink.
        clipRect(0f, 0f, slot.width, slot.height) {
            overview?.let { drawTile(it, -(crop?.left ?: 0f), -(crop?.top ?: 0f), pageFilter) }
            tile?.let { drawTile(it, -(crop?.left ?: 0f), -(crop?.top ?: 0f), pageFilter, tileAlpha) }
        }
        RenderStats.addRaster(System.nanoTime() - pageAt)
    }
    if (!marks.isNullOrEmpty()) clipRect(0f, 0f, slot.width, slot.height) { translate(-slot.inkLeft, -slot.inkTop) { drawPageMarks(marks) } }

    // Ink is stored in page coordinates, which for a canvas are the canvas's own - so the whole
    // layer shifts by the canvas origin and nothing else changes. Taken from the slot rather than
    // worked out again here, because the reading side works it out from the slot and the two
    // being the same number is the whole point.
    translate(-slot.inkLeft, -slot.inkTop) {
    clipRect(
        if (canvas != null) canvas.left else slot.inkLeft,
        if (canvas != null) canvas.top else slot.inkTop,
        if (canvas != null) canvas.right else slot.inkLeft + slot.width,
        if (canvas != null) canvas.bottom else slot.inkTop + slot.height
    ) {
        // Already grouped per page and ordered highlighter-first by the caller. Doing it here
        // meant filtering and sorting every mark in the document on every frame, and a frame
        // happens for every point of the mark being drawn.
        val inkAt = System.nanoTime()
        for (s in visibleStrokes) {
            when (s.kind) {
                Stroke.Kind.TABLE -> drawTableStroke(s, textMeasurer)
                Stroke.Kind.TEXT -> drawTextStroke(s, textMeasurer)
                Stroke.Kind.IMAGE -> drawImageStroke(s, images)
                else -> drawStroke(s)
            }
            drawn++
        }
        for (stroke in circuitInk) {
            if (stroke.kind == Stroke.Kind.TEXT) drawTextStroke(stroke, textMeasurer)
            else drawStroke(stroke)
            drawn++
        }

        if (live.size >= 2) {
            val cfg = tools.active
            drawStroke(
                Stroke(
                    id = "live",
                    kind = Stroke.Kind.FREEHAND,
                    color = cfg.color,
                    baseWidth = if (cfg.brush.isHighlighter) live.first().width else cfg.strokeWidth,
                    points = live,
                    brush = cfg.brush.stored,
                    roundMarker = cfg.brush.isHighlighter,
                    dash = cfg.dash,
                    opacity = cfg.opacity,
                    pageIndex = slot.index
                ),
                cached = false
            )
        }
        pending?.let { drawStroke(it, cached = false) }
        ghost.forEach { if (it.kind != Stroke.Kind.TEXT) drawStroke(it, cached = false) }
        pendingStamp.forEach {
            if (it.kind == Stroke.Kind.TEXT) drawTextStroke(it, textMeasurer)
            else drawStroke(it, cached = false)
        }

        lasso?.let { ring ->
            if (ring.size >= 4) {
                val path = androidx.compose.ui.graphics.Path()
                path.moveTo(ring[0], ring[1])
                for (i in 2 until ring.size step 2) path.lineTo(ring[i], ring[i + 1])
                // Closed as it is drawn, because that is what it will mean when it is let go.
                path.close()
                drawPath(
                    path,
                    color = Color(0xFF3B82F6),
                    style = DrawStroke(
                        width = 1.4f / scale,
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(6f / scale, 4f / scale), 0f
                        )
                    )
                )
            }
        }

        marquee?.let { m ->
            drawRect(
                color = Color(0xFF3B82F6),
                topLeft = Offset(m.left, m.top),
                size = Size(m.width, m.height),
                style = DrawStroke(
                    width = 1f / scale,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6f / scale, 4f / scale), 0f
                    )
                )
            )
        }

        val selected = if (selection.isEmpty()) emptyList() else strokes.filter { it.id in selection }
        val line = com.inkslate.core.Stamps.endsOf(selected)
        if (line != null) {
            // A lone line gets a handle on each end, not a frame.
            val r = HANDLE_DRAW / scale
            for (p in line.points) {
                drawCircle(Color.White, r, Offset(p.x, p.y))
                drawCircle(Color(0xFF3B82F6), r, Offset(p.x, p.y), style = DrawStroke(1.4f / scale))
            }
        } else {
            selected.unionBounds()?.let { drawSelection(it, scale) }
            com.inkslate.core.StampHandles.of(selected)?.points?.forEach {
                val centre = Offset(it.x, it.y)
                drawCircle(Color.White, HANDLE_DRAW / scale, centre)
                drawCircle(Color(0xFF3B82F6), HANDLE_DRAW / scale, centre, style = DrawStroke(1.4f / scale))
                drawCircle(Color(0xFF3B82F6), HANDLE_DRAW * .48f / scale, centre)
            }
        }
        RenderStats.addInk(System.nanoTime() - inkAt)
    }
    }

    // Outside the clip: a straightedge lies on top of the page and may hang over its edge, the
    // way a real one does.
    ruler?.let { drawRuler(it, scale, textMeasurer) }
    return drawn
}

/**
 * The straightedge, its grab handles, and what angle it is at.
 *
 * The angle is the point of drawing it at all rather than just snapping silently - a protractor
 * readout is what turns "a straight line" into "a line at 30 degrees", which is most of what a
 * ruler gets used for in a maths exercise.
 */
private fun DrawScope.drawRuler(
    ruler: com.inkslate.core.Ruler,
    scale: Float,
    textMeasurer: TextMeasurer
) {
    val body = Color(0x33_3B82F6)
    val edge = Color(0xBE_3C82F6)
    val a = Offset(ruler.ax, ruler.ay)
    val b = Offset(ruler.bx, ruler.by)

    // A band with a solid edge, so it reads as an object resting on the paper rather than as
    // another line drawn on it.
    val dx = ruler.bx - ruler.ax
    val dy = ruler.by - ruler.ay
    val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
    val nx = -dy / len
    val ny = dx / len
    val depth = RULER_BAND * 2f / scale

    val band = androidx.compose.ui.graphics.Path().apply {
        moveTo(ruler.ax + nx * depth, ruler.ay + ny * depth)
        lineTo(ruler.bx + nx * depth, ruler.by + ny * depth)
        lineTo(ruler.bx, ruler.by)
        lineTo(ruler.ax, ruler.ay)
        close()
    }
    drawPath(band, body)
    drawLine(edge, a, b, strokeWidth = 2f / scale)

    val handle = RULER_HANDLE / scale
    for (end in listOf(a, b)) {
        drawCircle(Color.White, handle, end)
        drawCircle(edge, handle, end, style = DrawStroke(1.6f / scale))
    }

    val label = "%.0f\u00B0".format(ruler.angleDegrees)
    val measured = textMeasurer.measure(
        label,
        androidx.compose.ui.text.TextStyle(
            color = Color.White,
            fontSize = androidx.compose.ui.unit.TextUnit(
                13f / scale, androidx.compose.ui.unit.TextUnitType.Sp
            )
        )
    )
    val cx = ruler.centerX - measured.size.width / 2f
    val cy = ruler.centerY - depth / 2f - measured.size.height - 4f / scale
    drawRect(
        Color(0xCC_1B1F24),
        topLeft = Offset(cx - 4f / scale, cy - 2f / scale),
        size = Size(
            measured.size.width + 8f / scale,
            measured.size.height + 4f / scale
        )
    )
    drawText(measured, topLeft = Offset(cx, cy))
}

/**
 * Middle-button drag: pan, whatever tool is in hand.
 *
 * On its own handler rather than inside the drawing gesture, because the drawing gesture begins
 * with [awaitFirstDown] and a middle button is not a "down" - only the primary button makes a
 * pointer pressed. Waiting for one meant this code never ran at all, and the middle button did
 * nothing.
 *
 * Watched on the initial pass and consumed while it is panning, so the pen underneath never sees
 * the drag and no mark is left behind by moving the page.
 */
private suspend fun PointerInputScope.middleDragPan(viewport: Viewport, tools: ToolState) {
    // Only while the middle button is still the one that moves the page. Bound to something else
    // it falls through to the ordinary gesture like any other button, which is the point of a
    // table rather than a handler per button.
    val pans = tools.bindings.actionFor(InputDevice.MOUSE, InputButton.MIDDLE) == InputAction.PAN
    if (!pans) return
    awaitPointerEventScope {
        var last: Offset? = null
        val throwing = PanThrow()
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull()
            val held = event.buttons.isTertiaryPressed
            when {
                held && change != null -> {
                    val previous = last
                    if (previous == null) {
                        viewport.stop()
                        throwing.begin()
                    } else {
                        val moved = change.position - previous
                        viewport.panBy(moved.x, moved.y)
                        throwing.sample(moved.x, moved.y)
                    }
                    last = change.position
                    event.changes.forEach { it.consume() }
                }

                last != null -> {
                    // Nothing at all if the hand had stopped before it let go. See PanThrow.
                    val thrown = throwing.release()
                    viewport.throwBy(thrown.x, thrown.y)
                    last = null
                }
            }
        }
    }
}

/**
 * The wheel: zoom, or a throw sideways or down while a modifier is held.
 *
 * Its own pointer handler so it cannot be swallowed by whichever tool is drawing. Compose reports
 * a scroll as a change with a delta rather than as a gesture, so this reads events directly and
 * turns each notch into either a zoom ratio or a velocity.
 */
private suspend fun AwaitPointerEventScope.wheelLoop(
    viewport: Viewport,
    swipe: () -> ((Int) -> Unit)? = { null },
    resting: () -> Boolean = { false }
) {
    // A mouse wheel on music with its tools away turns pages: a notch down on, up back - and a
    // quick spin turns one page, not five.
    var wheelTurnedAt = 0L
    // A trackpad that has just spoken is still a trackpad a moment later, even on an event that
    // happens to look like a wheel's. Without this a two-finger drag zooms every so often, which
    // is worse than it never working.
    var glassSeenAt = 0L
    // Two fingers sideways across a trackpad, while swipes turn pages: how far they have gone
    // this gesture, and whether this gesture has already turned one. One swipe, one page.
    var across = 0f
    var down = 0f
    // The way the last turn went (+1/-1), 0 for none yet this gesture, and when it was made. After
    // a turn, more of the same way is the same swipe - or the trackpad's own coasting after the
    // fingers lift - and turns nothing more; the other way is a new swipe straight away.
    var turned = 0
    var turnedAt = 0L
    var lastScrollAt = 0L

    while (true) {
        val event = awaitPointerEvent()
        if (event.type != PointerEventType.Scroll) continue
        val change = event.changes.firstOrNull() ?: continue
        val sideways = change.scrollDelta.x
        val notches = change.scrollDelta.y
        if (notches == 0f && sideways == 0f) continue

        val now = System.currentTimeMillis()
        if (twoFingered(event, sideways)) glassSeenAt = now
        val trackpad = now - glassSeenAt < GLASS_MEMORY_MS
        if (now - lastScrollAt > SWIPE_PAUSE_MS) { across = 0f; down = 0f; turned = 0 }
        lastScrollAt = now
        val turn = swipe()

        val shift = event.keyboardModifiers.isShiftPressed
        val ctrl = event.keyboardModifiers.isCtrlPressed
        when {
            // A pinch on a trackpad reaches a program as the wheel with control held, which is
            // also how every other program is asked to zoom.
            trackpad && ctrl -> {
                viewport.stop()
                viewport.zoomBy(zoomFor(notches), change.position)
            }

            // Two fingers on a trackpad move the page the way two fingers on the glass do: both
            // directions at once, following the fingers, with no throw of their own - the fingers
            // are still there to keep moving it.
            trackpad && turn != null -> {
                val way = if (sideways > 0f) 1 else if (sideways < 0f) -1 else 0
                if (turned != 0 && way == -turned && now - turnedAt > REVERSE_AFTER_MS) {
                    // Back the other way: a new swipe, counted from here.
                    across = 0f; down = 0f; turned = 0
                }
                if (turned == 0) { across += sideways; down += notches }
                if (turned == 0 && abs(across) > TRACKPAD_SWIPE_NOTCHES && abs(across) > 1.5f * abs(down)) {
                    turned = if (across > 0) 1 else -1
                    turnedAt = now
                    turn(turned)
                } else if (turned == 0 && abs(down) > abs(across)) {
                    viewport.stop()
                    viewport.panBy(0f, -notches * Viewport.PAN_PER_NOTCH, freely = true)
                }
            }

            trackpad -> {
                viewport.stop()
                viewport.panBy(
                    -sideways * Viewport.PAN_PER_NOTCH,
                    -notches * Viewport.PAN_PER_NOTCH,
                    freely = true
                )
            }

            // Sideways, with the throw carrying on after the wheel stops. Whichever axis the
            // hardware used to say so: a trackpad reports sideways movement on its own axis and
            // nothing on the wheel's, so reading only the wheel's meant shift did nothing there.
            shift -> {
                val amount = if (notches != 0f) notches else sideways
                viewport.throwBy(
                    -amount * Viewport.PAN_VELOCITY_PER_NOTCH + viewport.velocity.x * 0.4f,
                    viewport.velocity.y * 0.4f
                )
            }

            // Music, where the wheel turns pages: with Ctrl held it zooms, around the pointer.
            !trackpad && ctrl && turn != null && notches != 0f -> {
                viewport.stop()
                viewport.zoomBy(zoomFor(notches), change.position)
            }

            !trackpad && !ctrl && !shift && turn != null && resting() && notches != 0f -> {
                if (now - wheelTurnedAt > WHEEL_TURN_GAP_MS) {
                    wheelTurnedAt = now
                    turn(if (notches > 0) 1 else -1)
                }
            }

            // Down the page, the direction a wheel usually means when it is not zooming.
            ctrl -> viewport.throwBy(
                viewport.velocity.x * 0.4f,
                -notches * Viewport.PAN_VELOCITY_PER_NOTCH + viewport.velocity.y * 0.4f
            )

            else -> {
                viewport.stop()
                viewport.zoomBy(zoomFor(notches), change.position)
            }
        }
        change.consume()
    }
}

private fun zoomFor(notches: Float): Float =
    Math.pow(Viewport.ZOOM_PER_NOTCH.toDouble(), -notches.toDouble()).toFloat()

/** How many pages ahead are drawn in advance, a page at a time. */
private const val AHEAD = 2

/** How long a trackpad is still assumed to be the thing scrolling. */
private const val GLASS_MEMORY_MS = 600L

/** A finger swipe that turns a page: this far sideways (in dp: the same on any screen), this quickly. */
private const val SWIPE_MIN_DP = 50f
private const val SWIPE_MS = 600L

/** A tap that turns a page: this short, this still (dp), and in this share of the width at a side. */
private const val TAP_MS = 300L
private const val MUSIC_TAP_MS = 450L
private const val TAP_SLOP_DP = 12f
private const val EDGE_SHARE = 0.18f

/** On a fitted page of music, a drag this share of the width across turns it, however slow. */
private const val FITTED_SWIPE_SHARE = 0.15f

/** Two fingers on a trackpad: this many notches sideways turn a page; this long still ends it. */
private const val TRACKPAD_SWIPE_NOTCHES = 2.5f
private const val SWIPE_PAUSE_MS = 250L

/** Wheel notches this close together are one turn. */
private const val WHEEL_TURN_GAP_MS = 350L

/** A trackpad swipe back the other way this soon after a turn is the fingers settling, not a swipe. */
private const val REVERSE_AFTER_MS = 120L

/**
 * Whether this scroll came from two fingers rather than a wheel.
 *
 * Two tells, and either is enough. A wheel has no sideways axis at all, so anything arriving on it
 * came from a surface. And a wheel turns in whole notches while a trackpad reports the fraction of
 * one the fingers have moved - so a rotation that is not a whole number was not a wheel.
 */
private fun twoFingered(event: PointerEvent, sideways: Float): Boolean {
    if (sideways != 0f) return true
    val awt = event.nativeEvent as? java.awt.event.MouseWheelEvent ?: return false
    val turned = awt.preciseWheelRotation
    return kotlin.math.abs(turned - Math.round(turned)) > 0.01
}

/** How close a click has to be to a handle, and how big one is drawn, in screen pixels. */
internal const val HANDLE_TOUCH = 11f
internal const val HANDLE_DRAW = 4.5f

/** How far a click may miss a stroke and still select it, in screen pixels. */
internal const val TAP_SLOP = 9f

/** Half the width of the ruler's band, and the size of its end handles, in screen pixels. */
internal const val RULER_BAND = 17f
private const val RULER_HANDLE = 6f

/**
 * The selection frame and its handles.
 *
 * Sizes are divided by the zoom: a handle has to stay the same size under the pointer however far
 * in the page is, or it becomes either unhittable or an obstruction.
 */
internal fun DrawScope.drawSelection(box: InkBox, scale: Float) {
    val accent = Color(0xFF3B82F6)
    drawRect(
        color = accent,
        topLeft = Offset(box.left, box.top),
        size = Size(box.width, box.height),
        style = DrawStroke(
            width = 1.2f / scale,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f / scale, 4f / scale), 0f)
        )
    )
    val r = HANDLE_DRAW / scale
    for (h in Handle.entries) {
        val c = Offset(h.x(box), h.y(box))
        drawCircle(Color.White, r, c)
        drawCircle(accent, r, c, style = DrawStroke(1.4f / scale))
    }
}

/** Outlines made once per mark: a page of clean music is a few thousand of them, drawn every frame. */
private val markPaths = java.util.WeakHashMap<List<FloatArray>, androidx.compose.ui.graphics.Path>()

/** The music tools' marks, in the page's own coordinates. */
private fun DrawScope.drawPageMarks(marks: List<com.inkslate.core.PageMark>) {
    var i=0
    while(i<marks.size) {
        val mask = marks[i].mask
        var end=i+1
        while(end<marks.size && marks[end].mask===mask)end++
        val group=marks.subList(i,end)
        if (mask == null) drawPageMarksPrimitive(group) else {
            val path = musicMaskPaths.getOrPut(mask) { musicMaskPath(mask) }
            // The notation is unchanged while the brush moves. Rasterize it at the current
            // device resolution once; clipping one image avoids a complex clip per glyph.
            val matrix=drawContext.canvas.nativeCanvas.localToDeviceAsMatrix33.mat
            val deviceScale=maxOf(kotlin.math.hypot(matrix[0],matrix[3]),kotlin.math.hypot(matrix[1],matrix[4]))
            val raster=musicMarkRasters.get(group,mask.width,mask.height,deviceScale) { w,h,resolution ->
                ImageBitmap(w,h).also { image ->
                    CanvasDrawScope().draw(this,layoutDirection,Canvas(image),Size(w.toFloat(),h.toFloat())) {
                        scale(resolution,resolution,pivot=Offset.Zero) {drawPageMarksPrimitive(group)}
                    }
                }.frozen()
            }
            clipPath(path) {
                if(raster==null)drawPageMarksPrimitive(group)
                else scale(1f/raster.scale,1f/raster.scale,pivot=Offset.Zero){drawImage(raster.image)}
            }
        }
        i=end
    }
}

private val musicMarkRasters=com.inkslate.core.MusicMarkRasterCache<ImageBitmap>()
private val musicMaskPaths = java.util.WeakHashMap<com.inkslate.core.PageMark.Mask, androidx.compose.ui.graphics.Path>()
private val incrementalMusicMasks = com.inkslate.core.MusicMaskCache<androidx.compose.ui.graphics.Path>(
    empty = { mask -> androidx.compose.ui.graphics.Path().apply {
        if(mask.baseFull)addRect(androidx.compose.ui.geometry.Rect(0f,0f,mask.width,mask.height))
    } },
    copy = { old -> androidx.compose.ui.graphics.Path().apply {fillType=old.fillType;addPath(old)} },
    apply = { before,stroke ->
        val shape=androidx.compose.ui.graphics.Path().apply {
            fillType=androidx.compose.ui.graphics.PathFillType.NonZero
            for(c in stroke.contours)if(c.size>=6){moveTo(c[0],c[1]);var i=2;while(i+1<c.size){lineTo(c[i],c[i+1]);i+=2};close()}
        }
        androidx.compose.ui.graphics.Path.combine(if(stroke.erase)androidx.compose.ui.graphics.PathOperation.Difference else androidx.compose.ui.graphics.PathOperation.Union,before,shape)
    }
)
private fun musicMaskPath(mask:com.inkslate.core.PageMark.Mask)=incrementalMusicMasks.path(mask)
private fun DrawScope.drawPageMarksPrimitive(marks: List<com.inkslate.core.PageMark>) {
    for (m in marks) {
        val color = Color(m.color)
        when (m.kind) {
            com.inkslate.core.PageMark.Kind.FILL -> {
                val path = markPaths.getOrPut(m.contours) {
                    androidx.compose.ui.graphics.Path().apply {
                        fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                        for (c in m.contours) {
                            if (c.size < 6) continue
                            moveTo(c[0], c[1])
                            var i = 2
                            while (i + 1 < c.size) { lineTo(c[i], c[i + 1]); i += 2 }
                            close()
                        }
                    }
                }
                drawPath(path, color)
            }
            com.inkslate.core.PageMark.Kind.LINE -> for (c in m.contours) {
                var i = 2
                while (i + 1 < c.size) {
                    drawLine(color, Offset(c[i - 2], c[i - 1]), Offset(c[i], c[i + 1]), strokeWidth = m.width)
                    i += 2
                }
            }
        }
    }
}
