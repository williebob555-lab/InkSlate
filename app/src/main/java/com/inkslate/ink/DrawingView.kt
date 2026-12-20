package com.inkslate.ink

import com.inkslate.core.Lasso
import com.inkslate.core.StampHandles
import com.inkslate.core.ResizeHandle
import com.inkslate.core.Ruler
import com.inkslate.core.ShapeDraft
import com.inkslate.core.Stamps
import com.inkslate.core.Stroke.Kind as StrokeKind
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.inkslate.data.StrokeIdGen

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min
import com.inkslate.core.Tool
import com.inkslate.core.Box
import com.inkslate.core.EraserMode
import com.inkslate.core.InkCanvas
import com.inkslate.core.NoteGrid
import com.inkslate.core.AnnotationLayers
import com.inkslate.core.LayerFilter
import com.inkslate.core.ScribbleErase
import com.inkslate.core.StylusButtonAction
import com.inkslate.core.InputMode
import com.inkslate.core.ToolConfig
import com.inkslate.core.withTextFrame
import com.inkslate.core.CircuitComponent
import com.inkslate.core.CircuitDiagram
import com.inkslate.core.CircuitPoint
import com.inkslate.core.CircuitRouting
import com.inkslate.core.asInk
import com.inkslate.core.CircuitBlock
import com.inkslate.core.blocks
import com.inkslate.core.reflowBlocks
import com.inkslate.core.CircuitInput
import com.inkslate.core.CircuitSelection
import com.inkslate.core.CircuitTool
import com.inkslate.core.boundsOf
import com.inkslate.core.extract
import com.inkslate.core.moved
import com.inkslate.core.pickAt
import com.inkslate.core.pickWhere
import com.inkslate.core.withPasted
import com.inkslate.core.without
import com.inkslate.core.touchedBy

private typealias Op = InkModel.Op

/**
 * The inking surface.
 *
 * All content lives in page space (PDF points). [pageToView] maps page space onto the screen and
 * its inverse maps touch events back, so zooming in to write small algebra still lands the saved
 * annotation in exactly the right spot.
 *
 * Input priority:
 *  1. Two or more pointers -> pan/zoom, never draws. A stroke in progress is cancelled.
 *  2. A stylus is on the glass -> only the stylus draws; finger and palm contacts are ignored.
 *  3. Otherwise -> the single finger draws.
 */
class DrawingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    // ---- page ----------------------------------------------------------------

    private val slots = ArrayList<PageSlot>()
    /** The only slot positioned in SINGLE mode; lets a page turn rearrange two slots, not a book. */
    private var arrangedSinglePage = -1

    var layout: PageLayout = PageLayout.VERTICAL
        private set

    /** Page the viewport is centred on. Drives SINGLE mode and the page indicator. */
    var currentPage: Int = 0
        private set

    /** Dimensions of [currentPage], for callers that place things relative to "the" page. */
    var pageWidthPt: Float = 612f; private set
    var pageHeightPt: Float = 792f; private set

    /** Which page a stroke in progress belongs to. */
    private var livePage: Int = 0

    var onCurrentPageChanged: ((Int) -> Unit)? = null

    // ---- detail tile -----------------------------------------------------------

    /**
     * A sharp render of the region currently on screen.
     *
     * Page bitmaps are rendered once at a fixed width, so zooming past that magnifies pixels and
     * fine detail - staff lines, grid rules, small type - goes soft. Re-rendering the whole page
     * at zoom resolution would not fit in memory on a large page, so only the visible rectangle
     * is re-rendered, at screen resolution, and drawn over the top.
     *
     * The previous tile is kept until its replacement arrives, so zooming never flashes back to
     * the blurry version.
     */
    private var detailPage: Int = -1
    private var detailRect: RectF? = null
    private var detailBitmap: Bitmap? = null

    /** Asks the host for a sharp render of [rect] on [page], sized to [widthPx]. */
    var onDetailNeeded: ((page: Int, rect: RectF, widthPx: Int) -> Unit)? = null

    private var detailRequestedFor: String? = null

    private val detailRequest = Runnable { requestDetailIfNeeded() }

    fun setDetail(page: Int, rect: RectF, bitmap: Bitmap?) {
        if (bitmap == null) return
        detailBitmap?.takeIf { it !== bitmap }?.recycle()
        detailPage = page
        detailRect = RectF(rect)
        detailBitmap = bitmap
        invalidate()
    }

    private fun clearDetail() {
        detailBitmap?.recycle()
        detailBitmap = null
        detailRect = null
        detailPage = -1
        detailRequestedFor = null
    }

    /** Schedule a detail render once the view stops moving. */
    private fun scheduleDetail() {
        removeCallbacks(detailRequest)
        postDelayed(detailRequest, DETAIL_SETTLE_MS)
    }

    private fun requestDetailIfNeeded() {
        if (slots.isEmpty() || width == 0 || height == 0) return
        val scale = currentScale()

        val page = currentPage.coerceIn(0, slots.size - 1)
        val slot = slots.getOrNull(page) ?: return
        val base = slot.bitmap

        // How many pixels the page is currently occupying across its own width.
        val onScreenWidthPx = slot.width * scale
        val baseWidthPx = (base?.width ?: 0).toFloat()

        // Only worth doing once the base raster is being stretched appreciably.
        if (baseWidthPx > 0f && onScreenWidthPx <= baseWidthPx * DETAIL_TRIGGER) {
            if (detailBitmap != null) { clearDetail(); invalidate() }
            return
        }

        // The visible slice of that page, in its own coordinates, with a little overscan so
        // small movements do not immediately invalidate it.
        val viewport = RectF(0f, 0f, width.toFloat(), height.toFloat())
        viewToPage.mapRect(viewport)
        val o = originOf(page)
        val region = RectF(
            viewport.left - o[0], viewport.top - o[1],
            viewport.right - o[0], viewport.bottom - o[1]
        )
        region.inset(-region.width() * 0.08f, -region.height() * 0.08f)
        if (!region.intersect(0f, 0f, slot.width, slot.height)) return
        if (region.width() < 1f || region.height() < 1f) return

        val targetPx = (region.width() * scale).toInt().coerceIn(400, DETAIL_MAX_PX)

        val key = "$page|${region.left.toInt()}|${region.top.toInt()}|" +
            "${region.width().toInt()}|${region.height().toInt()}|$targetPx"
        if (key == detailRequestedFor) return
        detailRequestedFor = key
        onDetailNeeded?.invoke(page, RectF(region), targetPx)
    }

    /** Pages currently on screen, so the host can render just those and free the rest. */
    var onVisiblePagesChanged: ((List<Int>) -> Unit)? = null
    private var lastVisible: List<Int> = emptyList()

    /**
     * Raised while a visible page still has no bitmap.
     *
     * The visible-page list alone is not enough to drive loading: if it does not change - because
     * the page never moved - a render that failed once is never retried, and the page stays blank
     * until something incidental happens to shift the viewport. Repeating the request while the
     * page is genuinely still empty closes that hole, and it stops of its own accord the moment a
     * bitmap arrives.
     */
    var onPagesNeedRender: ((List<Int>) -> Unit)? = null
    private var lastRetryAt = 0L

    // ---- content -------------------------------------------------------------

    /**
     * The document's marks, shared with every other view of the same document. See [InkModel].
     *
     * Everything below reads and edits the marks through it, so a second view of a document is a
     * second window onto one set of marks rather than a copy that drifts.
     */
    /**
     * Where this document's pictures come from.
     *
     * Each document keeps its own, beside it. The rasteriser has one slot for this, so every view
     * hands it its own just before drawing - with two documents on screen, a single shared one
     * meant the pictures of whichever opened first were looked for among the other's.
     */
    var imageResolver: ((String) -> Bitmap?)? = null

    var model: InkModel = InkModel()
        set(value) {
            if (field === value) return
            if (isAttachedToWindow) {
                field.detach(this)
                value.attach(this)
            }
            field = value
            pageIndexDirty = true
            invalidate()
        }

    private val strokes: ArrayList<Stroke> get() = model.strokes

    /**
     * Strokes grouped by page, rebuilt only when content changes.
     *
     * Filtering the full list per page on every frame allocated a new list for each page each
     * time the view invalidated, which on a busy document is a lot of garbage during the one
     * activity that most needs to stay smooth.
     */
    private var pageIndexDirty = true
    private val strokesByPage = HashMap<Int, MutableList<Stroke>>()
    private var renderedInk: RenderedInk? = null
    private var inkFocusX = 0f
    private var inkFocusY = 0f
    private val strokeRegions = HashMap<Int, com.inkslate.core.StrokeRegions>()
    private val regionBuildVersions = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    @Volatile private var indexWorkEnabled = false

    /** The model's version this view's page index was built from. */
    private var indexedVersion = -1L

    private fun rebuildPageIndex() {
        if (!pageIndexDirty && indexedVersion == model.version) return
        val started = android.os.SystemClock.elapsedRealtime()
        val version = model.version
        indexedVersion = version
        val pages = HashMap<Int, MutableList<Stroke>>()
        for (st in strokes) {
            pages.getOrPut(st.pageIndex) { ArrayList() }.add(st)
        }

        strokesByPage.clear()
        strokesByPage.putAll(pages)
        strokeRegions.keys.retainAll(pages.keys)
        regionBuildVersions.keys.retainAll(pages.keys)

        // Keep a useful index alive while the document changes. A pen-up usually changes one
        // object; refreshing the small overlay is cheap and means neither the old annotations nor
        // the tile cache disappear while a complete index is rebuilt. Very old overlays are
        // compacted in the background without blocking drawing.
        pages.entries.sortedBy { if (it.key == currentPage) 0 else 1 }.forEach { (page, marks) ->
            val existing = strokeRegions[page]
            if (existing != null) {
                val changed = existing.refresh(marks)
                if (changed >= REGION_COMPACT_CHANGES) requestRegionBuild(page, marks, version)
                else regionBuildVersions.remove(page)
            } else if (marks.size < ASYNC_REGION_STROKES) {
                strokeRegions[page] = com.inkslate.core.StrokeRegions(marks)
            } else {
                requestRegionBuild(page, marks, version)
            }
        }
        pageIndexDirty = false
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        RenderStats.recordIndexRefresh(elapsed)
        if (elapsed >= 32L) {
            com.inkslate.data.EventLog.warn(
                "ink-index", "Interface refresh took ${elapsed}ms for ${strokes.size} marks"
            )
        }
    }

    /**
     * Builds the expensive spatial lookup after the printed page has had a chance to draw.
     * Superseded jobs notice the newer model version before doing work, so writing several strokes
     * quickly cannot leave a queue of obsolete full-document scans behind it.
     */
    private fun requestRegionBuild(page: Int, marks: List<Stroke>, version: Long) {
        regionBuildVersions[page] = version
        val snapshot = marks.toList()
        REGION_EXECUTOR.execute {
            if (!indexWorkEnabled || regionBuildVersions[page] != version) return@execute
            val started = android.os.SystemClock.elapsedRealtime()
            val built = try {
                com.inkslate.core.StrokeRegions(snapshot) {
                    !indexWorkEnabled || regionBuildVersions[page] != version
                }
            } catch (_: java.util.concurrent.CancellationException) {
                return@execute
            }
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            RenderStats.recordIndexBuild(elapsed)
            post {
                if (indexWorkEnabled && regionBuildVersions[page] == version &&
                    indexedVersion == version && model.version == version
                ) {
                    strokeRegions[page] = built
                    regionBuildVersions.remove(page, version)
                    if (elapsed >= 250L) {
                        com.inkslate.data.EventLog.info(
                            "ink-index",
                            "Prepared ${marks.size} marks on page ${page + 1} in ${elapsed}ms"
                        )
                    }
                    postInvalidateOnAnimation()
                }
            }
        }
    }
    private val undoStack: ArrayList<Op> get() = model.undoStack
    private val redoStack: ArrayList<Op> get() = model.redoStack
    private val selection = LinkedHashSet<String>()

    /**
     * Mints stroke ids. Injected by the host so ids carry this device tag, which is what keeps
     * two devices editing the same synced document from colliding.
     */
    var ids: StrokeIdGen
        get() = model.ids
        set(value) {
            model.ids = value
        }

    /**
     * Which page index this view currently holds strokes for, or -1 for none.
     * Lets the host tell "the page changed" apart from "the page finished rendering", so a slow
     * render completing can never overwrite strokes drawn while it was still loading.
     */
    var loadedPageIndex: Int = -1


    // ---- active tool settings ------------------------------------------------

    /** Settings used when the stylus is drawing. */
    val penConfig = ToolConfig()

    /** Settings used when a finger is drawing. Defaults to the highlighter, which is what a
     *  finger is actually good for on a worksheet. */
    val touchConfig = ToolConfig(
        brush = BrushType.HIGHLIGHTER,
        strokeWidth = BrushType.HIGHLIGHTER.defaultWidth,
        color = Color.parseColor("#FDE047")
    )

    /**
     * Settings used while a pen button is held down.
     *
     * A held button is a whole second pen rather than a single verb - see [StylusButtonAction] -
     * so it gets a config of its own, and the width, colour and brush in it are what the stroke
     * comes out as for exactly as long as the button is down.
     */
    /** A mouse, when one is attached: its own two pens rather than borrowing the stylus's. */
    val mouseConfig = ToolConfig()
    val mouseRightConfig = ToolConfig(tool = Tool.ERASER, eraserRadius = 8f)

    val button1Config = ToolConfig(tool = Tool.ERASER, eraserRadius = 8f)
    val button2Config = ToolConfig(color = Color.parseColor("#DC2626"), strokeWidth = 2f)

    /** Which config the last pointer selected. */
    var activeMode: InputMode = InputMode.PEN
        private set

    /** When on, touching with a finger or pen swaps configs automatically. */
    var autoSwitchInput: Boolean = true

    /**
     * The button profile in force for the stroke being drawn.
     *
     * Latched at the moment the pen lands rather than read per sample: a button released halfway
     * through a stroke would otherwise change the pen halfway through the stroke, which is not
     * something anyone has ever meant to do.
     */
    private var gestureConfig: ToolConfig? = null

    /** The button profile for the button held right now, if any. */
    private var heldButtonConfig: ToolConfig? = null

    private val config: ToolConfig
        get() = gestureConfig ?: heldButtonConfig ?: configFor(activeMode)

    /** Delegating accessors so the rest of the view and the host talk to the active config. */
    var tool: Tool
        get() = config.tool
        set(v) { config.tool = v }
    var brush: BrushType
        get() = config.brush
        set(v) { config.brush = v }
    var color: Int
        get() = config.color
        set(v) { config.color = v }
    var strokeWidth: Float
        get() = config.strokeWidth
        set(v) { config.strokeWidth = v }
    var opacity: Float
        get() = config.opacity
        set(v) { config.opacity = v }
    var dash: DashStyle
        get() = config.dash
        set(v) { config.dash = v }
    var fillStyle: FillStyle
        get() = config.fillStyle
        set(v) { config.fillStyle = v }
    var fillColor: Int
        get() = config.fillColor
        set(v) { config.fillColor = v }
    var eraserRadius: Float
        get() = config.eraserRadius
        set(v) { config.eraserRadius = v }
    var textSize: Float
        get() = config.textSize
        set(v) { config.textSize = v }
    var smoothing: Float
        get() = config.smoothing
        set(v) { config.smoothing = v.coerceIn(0f, 1f) }
    var pressureGamma: Float
        get() = config.pressureGamma
        set(v) { config.pressureGamma = v.coerceIn(0.2f, 3f) }
    var pressureMin: Float
        get() = config.pressureMin
        set(v) { config.pressureMin = v.coerceIn(0.02f, 0.95f) }

    var pressureEnabled: Boolean = true
    var snapShapes: Boolean = false

    /**
     * Select by drawing a ring round things rather than by boxing them.
     *
     * A box is the wrong shape for most of what gets selected on a marked-up page - one line of
     * working among five, an answer written at an angle - so the same drag can draw a ring
     * instead. Which it does is a setting rather than a second tool, because it is the same
     * gesture doing the same job.
     */
    var lassoSelect: Boolean = false

    /**
     * Something waiting to be put on the page.
     *
     * Tap to repeat a placement or drag to draw it. Pan and eraser gestures keep the tool armed.
     * The handles of what was just placed still work while it is in hand, so it can be sized
     * before the next tap. A picture is the exception on both counts: it goes down once, and it is
     * dragged out, because a photograph fills a space you point at rather than a size you reuse.
     */
    sealed interface Placement {
        val label: String
        data class StampItem(
            val kind: Stamps.Kind,
            val options: Stamps.StampOptions = kind.defaults
        ) : Placement {
            override val label get() = kind.label
        }
        data class TextItem(val text: String) : Placement {
            override val label get() = text
        }
        /**
         * A picture waiting to go on the page.
         *
         * Armed rather than dropped in the middle of the viewport, for the same reason stamps are:
         * a photograph of a worked answer belongs in the gap you left for it, and the gap is
         * something you point at, not something the app can guess.
         */
        data class ImageItem(
            val imageId: String,
            val aspect: Float,
            override val label: String
        ) : Placement
    }

    private var armedPlacement: Placement? = null

    /** The touch that began over an armed item, held until it is known to be a tap or a stroke. */
    private var placeDown: MotionEvent? = null
    private var placeDownIdx = 0
    private var placeDownStylus = false

    /** A handle of the just-placed item is being dragged while something is still in hand. */
    private var placementGrab = false

    private var shapeDraft: ShapeDraft? = null

    /** How far a touch may travel and still be a tap that places, rather than a stroke. */
    private val placeTapSlopPx = 8f * resources.displayMetrics.density

    /** Told the width a stamp was resized to, so the next one comes out at that size. */
    var onStampSized: ((Stamps.Kind, Float, Float) -> Unit)? = null

    /** Rectangle being dragged out for the armed item, in page coordinates. */
    private var placing: RectF? = null
    private var placeStart: FloatArray? = null

    /** Told when an armed item is placed or cleared, so the toolbar can reflect it. */
    var onPlacementChanged: ((Placement?) -> Unit)? = null

    fun armStamp(kind: Stamps.Kind, options: Stamps.StampOptions = kind.defaults) {
        armedPlacement = Placement.StampItem(kind, Stamps.sanitise(kind, options))
        onPlacementChanged?.invoke(armedPlacement)
        invalidate()
    }

    /** Arm a stored picture for placement. [aspect] is its width over its height. */
    fun armImage(imageId: String, aspect: Float, label: String) {
        armedPlacement = Placement.ImageItem(
            imageId, if (aspect.isFinite() && aspect > 0f) aspect else 1f, label
        )
        onPlacementChanged?.invoke(armedPlacement)
        invalidate()
    }

    fun armText(text: String) {
        armedPlacement = if (text.isBlank()) null else Placement.TextItem(text)
        onPlacementChanged?.invoke(armedPlacement)
        invalidate()
    }

    fun disarmPlacement() {
        if (armedPlacement == null) return
        armedPlacement = null
        shapeDraft = null
        placing = null
        placeStart = null
        placeDown?.recycle()
        placeDown = null
        onPlacementChanged?.invoke(null)
        invalidate()
    }

    // ---- stamps already on the page -------------------------------------------

    /** The stamp the selection is, when it is exactly one stamp. */
    fun selectedStamp(): com.inkslate.core.StampTag? = Stamps.stampOf(selectedStrokes())

    private var stampEditBefore: List<Stroke> = emptyList()

    /** Start changing the selected stamp's settings; [endStampEdit] makes it one undo step. */
    fun beginStampEdit() {
        stampEditBefore = selectedStrokes()
    }

    /** The stamp being changed as it is now, found by its group rather than by the selection. */
    private fun stampBeingEdited(): List<Stroke> {
        val first = stampEditBefore.firstOrNull() ?: return emptyList()
        val group = first.stamp?.group ?: return emptyList()
        return strokes.filter { it.stamp?.group == group && it.pageIndex == first.pageIndex }
    }

    /** Build the selected stamp again with [options], where it stands. */
    fun previewStampEdit(options: Stamps.StampOptions) {
        val current = selectedStrokes()
        if (Stamps.stampOf(current) == null) return
        val rebuilt = Stamps.rebuild(current, options) { ids.next() }
        if (rebuilt === current) return
        replaceStrokes(current, rebuilt)
        selection.clear(); rebuilt.forEach { selection.add(it.id) }
        growCanvasForAll(rebuilt)
        contentMoved()
        invalidate()
    }

    /**
     * Record the change as one undo step.
     *
     * The stamp is looked up by its group, not taken from the selection: this runs when the
     * selection has just moved to something else, and the selection would be the wrong strokes.
     */
    fun endStampEdit() {
        val after = stampBeingEdited()
        val before = stampEditBefore
        stampEditBefore = emptyList()
        if (before.isEmpty() || before == after) return
        pushOp(Op(after, before))
        changed()
    }

    /** Swap [old] for [new] in place in the drawing order, so a rebuilt stamp keeps its layer. */
    private fun replaceStrokes(old: List<Stroke>, new: List<Stroke>) {
        val gone = old.mapTo(HashSet()) { it.id }
        val at = strokes.indexOfFirst { it.id in gone }.let { if (it < 0) strokes.size else it }
        strokes.removeAll { it.id in gone }
        strokes.addAll(at.coerceAtMost(strokes.size), new)
    }

    fun armedPlacement(): Placement? = armedPlacement

    /**
     * Make the highlighter follow the document's text lines.
     *
     * Supplied by the host because only it can read the PDF. Given the points of a highlighter
     * stroke, it returns the rectangles of the words crossed; a null result means "no text layer
     * here", and the freehand stroke is kept as drawn.
     */
    var textSnapper: ((page: Int, points: List<Pair<Float, Float>>) -> List<RectF>)? = null
    var snapHighlighterToText: Boolean = false
    var scribbleErase: Boolean = false
    var scribbleSensitivity: Float = ScribbleErase.DEFAULT_SENSITIVITY
    var scribbleMinimumSpeedDpPerSecond: Float = com.inkslate.core.DesignConfig.current.scribble.minimumSpeedDpPerSecond

    // ---- annotation layers ---------------------------------------------------

    /** Mixer channels currently visible. Zero shows the untouched source page. */
    var visibleLayerMask: Int = AnnotationLayers.ONE
        set(value) {
            val next = AnnotationLayers.mixerMask(value)
            if (field == next) return
            field = next
            renderedInk?.close(); renderedInk = null
            invalidate()
        }

    /** Exactly one channel receives new ink; legacy combinations resolve to one channel. */
    var recordLayerMask: Int = AnnotationLayers.ONE
        set(value) {
            val next = AnnotationLayers.recordingLayer(value)
            if (field == next) return
            field = next
            clearSelection()
        }

    /** Three independent mixer faders. */
    var layerOpacities: FloatArray = floatArrayOf(1f, 1f, 1f)
        set(value) {
            val next = FloatArray(3) { value.getOrElse(it) { 1f }.coerceIn(0f, 1f) }
            if (field.contentEquals(next)) return
            field = next
            renderedInk?.close(); renderedInk = null
            invalidate()
        }

    private val layerFilters = ArrayList<LayerFilter>(3)
    private var liveLayerMask = AnnotationLayers.ONE
    private var filterGrabIndex = -1
    private var filterGrabHandle = 0
    private var filterGrabAt = floatArrayOf(0f, 0f)
    private var filterTransformIndex = -1
    private var filterTransformStart: LayerFilter? = null
    private var filterTransformFocus = floatArrayOf(0f, 0f)
    private var filterTransformSpan = 1f
    var onLayerFiltersChanged: ((Int) -> Unit)? = null
    var onLayerOneAutoArmed: (() -> Unit)? = null

    fun layerFiltersMask(page: Int = currentPage): Int = layerFilters
        .filter { it.pageIndex == page }
        .fold(0) { mask, filter -> mask or filter.layerMask }

    /** One temporary filter per layer on a page, like laying down or lifting the ruler. */
    fun toggleLayerFilter(layerMask: Int) {
        val normalised = AnnotationLayers.normalise(layerMask)
        val layer = normalised and -normalised
        val existing = layerFilters.indexOfFirst { it.pageIndex == currentPage && it.layerMask == layer }
        if (existing >= 0) {
            layerFilters.removeAt(existing)
        } else {
            val infinite = canvas?.isUnbounded == true
            val scale = currentScale().coerceAtLeast(.001f)
            val centre = if (infinite) viewCenterInPage() else floatArrayOf(pageWidthPt / 2f, pageHeightPt / 2f)
            val w = (if (infinite) width / scale else pageWidthPt) * .58f
            val h = (if (infinite) height / scale else pageHeightPt) * .34f
            val cx = centre[0]
            val cy = centre[1]
            layerFilters.add(LayerFilter(currentPage, layer, cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f))
        }
        onLayerFiltersChanged?.invoke(layerFiltersMask())
        renderedInk?.close(); renderedInk = null
        invalidate()
    }

    private fun writeLayerMask(page: Int, x: Float, y: Float): Int =
        AnnotationLayers.writeMask(recordLayerMask, layerFilters, page, x, y)

    private fun eraseLayerAt(page: Int, x: Float, y: Float): Int =
        AnnotationLayers.writeMask(liveLayerMask, layerFilters, page, x, y)

    // ---- ruler ---------------------------------------------------------------

    /**
     * A straightedge that ink snaps to.
     *
     * Held in the coordinates of the page it sits on, so it stays put relative to the work rather
     * than to the screen when you scroll or zoom. Strokes starting within [RULER_SNAP_PT] of the
     * line are projected onto it, which is how a physical ruler behaves: it guides the pen
     * without needing the pen to be exactly on the edge.
     */
    var rulerVisible: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value && rulerA == null) placeRulerAcrossView()
            invalidate()
        }

    private var rulerPage: Int = 0
    private var rulerA: FloatArray? = null
    private var rulerB: FloatArray? = null
    private var rulerGrab = Ruler.Grab.NONE
    private var rulerBeforePinch: Ruler? = null
    private var rulerContacts: Ruler? = null

    /** Pointer ids driving each end during a two-finger ruler adjustment, or -1. */
    private var rulerPointerA = -1
    private var rulerPointerB = -1
    private val rulerTwoFinger: Boolean get() = rulerPointerA >= 0 && rulerPointerB >= 0
    private var rulerGrabOffset = floatArrayOf(0f, 0f)

    /** Paper and ruling for the part of a growing canvas the document's page does not cover. */
    private val canvasPaperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val canvasRulingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.5f
    }

    private val rulerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(48, 60, 130, 246)
    }
    private val rulerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(190, 60, 130, 246)
    }
    private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 30f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }

    /** Drop the ruler horizontally across the middle of what is on screen. */
    fun placeRulerAcrossView() {
        val c = viewCenterInPage()
        rulerPage = livePage
        val halfLength = (pageWidthPt * 0.35f).coerceAtLeast(60f)
        rulerA = floatArrayOf(c[0] - halfLength, c[1])
        rulerB = floatArrayOf(c[0] + halfLength, c[1])
        invalidate()
    }

    /**
     * The straightedge as the shared model sees it.
     *
     * The arithmetic that decides where ruled ink actually lands - the angle, the rotation, the
     * projection - is `core/Ruler`, shared with the Windows build, because a stroke drawn against
     * the ruler is *stored* projected onto it. A ruler that snapped differently on the two builds
     * would put visibly different ink in the same document from the same movement. What stays
     * here is the part that is genuinely this view's: hit-testing in view coordinates, and drawing.
     */
    private fun rulerModel(): com.inkslate.core.Ruler? {
        val a = rulerA ?: return null
        val b = rulerB ?: return null
        return com.inkslate.core.Ruler(a[0], a[1], b[0], b[1], rulerPage)
    }

    private fun setRulerModel(r: com.inkslate.core.Ruler) {
        rulerA = floatArrayOf(r.ax, r.ay)
        rulerB = floatArrayOf(r.bx, r.by)
        invalidate()
    }

    /** Angle of the ruler in degrees, for the protractor readout. */
    private fun rulerAngle(): Float = rulerModel()?.angleDegrees ?: 0f

    fun rotateRuler(byDegrees: Float) {
        setRulerModel(rulerModel()?.rotatedBy(byDegrees) ?: return)
    }

    /** Snap the ruler to the nearest 15 degrees, for clean angles. */
    fun snapRulerAngle() {
        setRulerModel(rulerModel()?.snappedToAngle(15f) ?: return)
    }

    /**
     * Project a page-space point onto the ruler line, if it is close enough to count.
     *
     * [unbounded] skips the distance test, for the samples after the first: once a stroke is
     * being ruled it stays ruled to the end, the same way the pen stays against the edge.
     */
    private fun projectOntoRuler(x: Float, y: Float, unbounded: Boolean = false): FloatArray? {
        if (!rulerVisible || livePage != rulerPage) return null
        val ruler = rulerModel() ?: return null
        val tolerance =
            if (unbounded) -1f else RULER_SNAP_PT / currentScale().coerceAtLeast(0.05f)
        val hit = ruler.project(x, y, tolerance) ?: return null
        return floatArrayOf(hit.first, hit.second)
    }

    /**
     * Is this view point within reach of the ruler for a two-finger adjustment?
     *
     * More generous than the single-finger grab region: taking hold of a straightedge with two
     * hands is a coarse gesture, and demanding precision from both fingers at once would make it
     * fail more often than it worked.
     */
    private fun screenRuler(): Ruler? {
        if (!rulerVisible || livePage != rulerPage) return null
        val r = rulerModel() ?: return null
        val o = originOf(rulerPage)
        val points = floatArrayOf(r.ax + o[0], r.ay + o[1], r.bx + o[0], r.by + o[1])
        pageToView.mapPoints(points)
        return Ruler(points[0], points[1], points[2], points[3], rulerPage)
    }

    private fun contacts(e: MotionEvent, i: Int, j: Int): Ruler {
        val o = originOf(rulerPage)
        toDoc(e.getX(i), e.getY(i))
        val x = tmpPts[0] - o[0]
        val y = tmpPts[1] - o[1]
        toDoc(e.getX(j), e.getY(j))
        return Ruler(x, y, tmpPts[0] - o[0], tmpPts[1] - o[1], rulerPage)
    }

    private fun tryBeginRulerTwoFinger(e: MotionEvent): Boolean {
        if (e.pointerCount != 2) return false
        val ruler = screenRuler() ?: return false
        for (i in 0..1) {
            if (e.getToolType(i) != MotionEvent.TOOL_TYPE_FINGER ||
                !ruler.nearSegment(e.getX(i), e.getY(i), RULER_HALF_THICKNESS_PX * 2.6f)) return false
        }
        rulerPointerA = e.getPointerId(0)
        rulerPointerB = e.getPointerId(1)
        rulerBeforePinch = rulerModel()
        rulerContacts = contacts(e, 0, 1)
        rulerGrab = Ruler.Grab.NONE
        return true
    }

    private fun updateRulerTwoFinger(e: MotionEvent) {
        val i = e.findPointerIndex(rulerPointerA)
        val j = e.findPointerIndex(rulerPointerB)
        if (i < 0 || j < 0) return
        val original = rulerBeforePinch ?: return
        setRulerModel(original.adjusted(rulerContacts ?: return, contacts(e, i, j)))
    }

    private fun endRulerTwoFinger() {
        rulerPointerA = -1
        rulerPointerB = -1
        rulerBeforePinch = null
        rulerContacts = null
    }

    /**
     * Which part of the ruler a view point is over, if any.
     *
     * The body lies entirely on one side of the A-B line, and that line *is* the drawing edge.
     * Testing plain distance to the line therefore claimed a band of screen on the drawing side
     * where there is no ruler at all - which is exactly where the pen has to be able to land, and
     * is why every attempt to rule a line dragged the ruler instead. The test is signed: only the
     * side the body is actually drawn on counts.
     *
     * A stylus is held to a stricter version still. You move a real straightedge with your other
     * hand and draw along it with the pen, so the pen may take the end handles - which are small
     * and unambiguous - but never the bar. There is then no position at all where a pen touch is
     * ambiguous between drawing and dragging.
     */
    private fun rulerHandleAt(vx: Float, vy: Float, isStylus: Boolean): Ruler.Grab =
        screenRuler()?.edgeGrab(vx, vy, handleRadiusPx * 1.6f, 3f,
            RULER_HALF_THICKNESS_PX * 2f, isStylus) ?: Ruler.Grab.NONE

    /**
     * Draw the straightedge.
     *
     * Modelled on a real ruler rather than a generic overlay: one long edge is the drawing edge
     * and carries graduations, the body is translucent so the page stays readable underneath, and
     * the angle sits in a pill sized to its own text so it can never spill outside its background.
     */
    private fun drawRuler(canvas: Canvas) {
        if (!rulerVisible) return
        val a = rulerA ?: return
        val b = rulerB ?: return
        val o = originOf(rulerPage)
        val pa = floatArrayOf(a[0] + o[0], a[1] + o[1])
        val pb = floatArrayOf(b[0] + o[0], b[1] + o[1])
        pageToView.mapPoints(pa)
        pageToView.mapPoints(pb)

        val dx = pb[0] - pa[0]
        val dy = pb[1] - pa[1]
        val len = hypot(dx, dy)
        if (len < 2f) return

        val ux = dx / len
        val uy = dy / len
        // unit normal, pointing to the side the body sits on
        val nx = -uy
        val ny = ux
        val thickness = RULER_HALF_THICKNESS_PX * 2f

        canvas.save()
        // work in the ruler's own frame: origin at end A, x along the bar, y across it
        canvas.translate(pa[0], pa[1])
        canvas.rotate(Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat())

        val body = RectF(0f, 0f, len, thickness)

        rulerFill.color = Color.argb(38, 210, 228, 255)
        canvas.drawRoundRect(body, 10f, 10f, rulerFill)
        rulerEdge.color = Color.argb(110, 150, 190, 245)
        rulerEdge.strokeWidth = 1.5f
        canvas.drawRoundRect(body, 10f, 10f, rulerEdge)

        // The drawing edge, drawn solid so it is obvious which side the ink will land on.
        rulerEdge.color = Color.argb(225, 96, 165, 250)
        rulerEdge.strokeWidth = 2.5f
        canvas.drawLine(0f, 0f, len, 0f, rulerEdge)

        // Graduations along the drawing edge, in page units so they mean something. Spacing is
        // chosen so ticks never crowd together at low zoom.
        val scale = currentScale()
        var unit = 10f                               // page points between minor ticks
        while (unit * scale < 7f) unit *= 2f
        val minor = unit * scale
        rulerEdge.strokeWidth = 1f
        rulerEdge.color = Color.argb(150, 150, 195, 250)
        rulerText.textSize = 22f
        var i = 0
        var x = 0f
        while (x <= len) {
            val major = i % 5 == 0
            val h = if (major) thickness * 0.42f else thickness * 0.22f
            canvas.drawLine(x, 0f, x, h, rulerEdge)
            if (major && minor > 14f) {
                val label = (i * unit).toInt().toString()
                rulerText.color = Color.argb(170, 225, 238, 255)
                canvas.drawText(label, x + 3f, thickness * 0.86f, rulerText)
            }
            x += minor
            i++
        }
        canvas.restore()

        // ---- end handles ----
        listOf(pa, pb).forEach {
            canvas.drawCircle(it[0], it[1], handleRadiusPx + 1f, handleFill)
            canvas.drawCircle(it[0], it[1], handleRadiusPx + 1f, handleEdge)
            canvas.drawCircle(it[0], it[1], handleRadiusPx * 0.34f, handleEdge)
        }

        // ---- angle badge ----
        // Sized from the measured text, so the number cannot overflow its background - which it
        // did when the pill was a fixed-radius circle.
        val label = String.format("%.0f", rulerAngle()) + "\u00B0"
        rulerText.textSize = 30f
        val textWidth = rulerText.measureText(label)
        val padH = 14f
        val padV = 9f
        val badgeW = textWidth + padH * 2f
        val badgeH = rulerText.textSize + padV * 2f

        // sit it clear of the bar, on the opposite side from the drawing edge
        val midX = (pa[0] + pb[0]) / 2f + nx * (thickness + badgeH * 0.75f)
        val midY = (pa[1] + pb[1]) / 2f + ny * (thickness + badgeH * 0.75f)
        val badge = RectF(
            midX - badgeW / 2f, midY - badgeH / 2f,
            midX + badgeW / 2f, midY + badgeH / 2f
        )
        rulerFill.color = Color.argb(232, 24, 30, 40)
        canvas.drawRoundRect(badge, badgeH / 2f, badgeH / 2f, rulerFill)
        rulerEdge.color = Color.argb(190, 96, 165, 250)
        rulerEdge.strokeWidth = 1.5f
        canvas.drawRoundRect(badge, badgeH / 2f, badgeH / 2f, rulerEdge)

        rulerText.color = Color.WHITE
        // baseline from font metrics, so the text is optically centred rather than guessed
        val fm = rulerText.fontMetrics
        val baseline = midY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, midX - textWidth / 2f, baseline, rulerText)
    }

    private val filterFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val filterEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val filterLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    /** Finger hit testing for filter corners, edges and centre; a stylus always writes through. */
    private fun beginLayerFilterGesture(vx: Float, vy: Float, isStylus: Boolean): Boolean {
        if (isStylus) return false
        toPage(vx, vy)
        val x = tmpPts[0]
        val y = tmpPts[1]
        val tolerance = 18f / currentScale().coerceAtLeast(.25f)
        for (i in layerFilters.lastIndex downTo 0) {
            val f = layerFilters[i]
            if (f.pageIndex != livePage) continue
            if (x < f.left - tolerance || x > f.right + tolerance ||
                y < f.top - tolerance || y > f.bottom + tolerance
            ) continue
            val left = abs(x - f.left) <= tolerance
            val right = abs(x - f.right) <= tolerance
            val top = abs(y - f.top) <= tolerance
            val bottom = abs(y - f.bottom) <= tolerance
            val handle = when {
                left && top -> FILTER_TOP_LEFT
                right && top -> FILTER_TOP_RIGHT
                left && bottom -> FILTER_BOTTOM_LEFT
                right && bottom -> FILTER_BOTTOM_RIGHT
                left -> FILTER_LEFT
                right -> FILTER_RIGHT
                top -> FILTER_TOP
                bottom -> FILTER_BOTTOM
                f.contains(x, y) -> FILTER_MOVE
                else -> 0
            }
            if (handle != 0) {
                filterGrabIndex = i
                filterGrabHandle = handle
                filterGrabAt[0] = x
                filterGrabAt[1] = y
                invalidate()
                return true
            }
        }
        return false
    }

    private fun dragLayerFilter(vx: Float, vy: Float) {
        val index = filterGrabIndex
        val old = layerFilters.getOrNull(index) ?: return
        toPage(vx, vy)
        val x = tmpPts[0]
        val y = tmpPts[1]
        val dx = x - filterGrabAt[0]
        val dy = y - filterGrabAt[1]
        val infinite = canvas?.isUnbounded == true
        val next = if (filterGrabHandle == FILTER_MOVE) {
            val moved = old.moved(dx, dy)
            if (infinite) moved else {
            val shiftX = when {
                moved.left < 0f -> -moved.left
                moved.right > pageWidthPt -> pageWidthPt - moved.right
                else -> 0f
            }
            val shiftY = when {
                moved.top < 0f -> -moved.top
                moved.bottom > pageHeightPt -> pageHeightPt - moved.bottom
                else -> 0f
            }
            moved.moved(shiftX, shiftY)
            }
        } else {
            var l = old.left
            var t = old.top
            var r = old.right
            var b = old.bottom
            when (filterGrabHandle) {
                FILTER_LEFT, FILTER_TOP_LEFT, FILTER_BOTTOM_LEFT -> l = x
                FILTER_RIGHT, FILTER_TOP_RIGHT, FILTER_BOTTOM_RIGHT -> r = x
            }
            when (filterGrabHandle) {
                FILTER_TOP, FILTER_TOP_LEFT, FILTER_TOP_RIGHT -> t = y
                FILTER_BOTTOM, FILTER_BOTTOM_LEFT, FILTER_BOTTOM_RIGHT -> b = y
            }
            if (infinite) old.withBounds(l, t, r, b) else old.withBounds(
                l.coerceIn(0f, pageWidthPt), t.coerceIn(0f, pageHeightPt),
                r.coerceIn(0f, pageWidthPt), b.coerceIn(0f, pageHeightPt)
            )
        }
        layerFilters[index] = next
        filterGrabAt[0] = x
        filterGrabAt[1] = y
        renderedInk?.close(); renderedInk = null
        invalidate()
    }

    /** Two fingers that both begin in one filter own that gesture instead of zooming the page. */
    private fun tryBeginLayerFilterTransform(event: MotionEvent): Boolean {
        if (event.pointerCount < 2) return false
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
            event.getToolType(1) != MotionEvent.TOOL_TYPE_FINGER
        ) return false
        toDoc(event.getX(0), event.getY(0))
        val docX = tmpPts[0]
        val docY = tmpPts[1]
        val page = pageAtDoc(docX, docY)
        val origin = originOf(page)
        val x0 = docX - origin[0]
        val y0 = docY - origin[1]
        toDoc(event.getX(1), event.getY(1))
        val x1 = tmpPts[0] - origin[0]
        val y1 = tmpPts[1] - origin[1]
        val index = layerFilters.indexOfLast {
            it.pageIndex == page && it.contains(x0, y0) && it.contains(x1, y1)
        }
        if (index < 0) return false

        discardPending()
        livePage = page
        filterGrabIndex = -1
        filterGrabHandle = 0
        drawingPointerId = -1
        drawingIsStylus = false
        filterTransformIndex = index
        filterTransformStart = layerFilters[index]
        filterTransformFocus[0] = (x0 + x1) / 2f
        filterTransformFocus[1] = (y0 + y1) / 2f
        filterTransformSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
        return true
    }

    /** Move and scale the claimed filter around the two-finger midpoint. */
    private fun updateLayerFilterTransform(event: MotionEvent) {
        val index = filterTransformIndex
        val start = filterTransformStart ?: return
        if (index !in layerFilters.indices || event.pointerCount < 2) return
        val origin = originOf(start.pageIndex)
        toDoc(event.getX(0), event.getY(0))
        val x0 = tmpPts[0] - origin[0]
        val y0 = tmpPts[1] - origin[1]
        toDoc(event.getX(1), event.getY(1))
        val x1 = tmpPts[0] - origin[0]
        val y1 = tmpPts[1] - origin[1]
        val focusX = (x0 + x1) / 2f
        val focusY = (y0 + y1) / 2f
        val scale = (hypot(x1 - x0, y1 - y0) / filterTransformSpan).coerceIn(.2f, 5f)
        val slot = slots.getOrNull(start.pageIndex)
        val pageW = slot?.width ?: pageWidthPt
        val pageH = slot?.height ?: pageHeightPt
        layerFilters[index] = start.pinched(
            focusX - filterTransformFocus[0],
            focusY - filterTransformFocus[1],
            scale,
            pageW,
            pageH,
            bounded = canvas?.isUnbounded != true
        )
        renderedInk?.close(); renderedInk = null
        invalidate()
    }

    private fun endLayerFilterTransform() {
        filterTransformIndex = -1
        filterTransformStart = null
        filterTransformSpan = 1f
        parent?.requestDisallowInterceptTouchEvent(false)
        suppressDrawUntil = System.currentTimeMillis() + MULTITOUCH_GUARD_MS
        invalidate()
    }

    private fun drawLayerFilters(canvas: Canvas, page: Int) {
        val filters = layerFilters.filter { it.pageIndex == page }
        if (filters.isEmpty()) return
        val scale = currentScale().coerceAtLeast(.25f)
        fun tint(rect: RectF, mask: Int, alpha: Int) {
            filterFill.color = AnnotationLayers.colour(mask)
            filterFill.alpha = alpha
            canvas.drawRoundRect(rect, 9f / scale, 9f / scale, filterFill)
        }
        filters.forEach { tint(RectF(it.left, it.top, it.right, it.bottom), it.layerMask, 14) }
        // Explicit set colours make overlap meaning stable instead of depending on alpha order.
        for (a in filters.indices) for (b in a + 1 until filters.size) {
            val overlap = intersection(filters[a], filters[b]) ?: continue
            tint(overlap, filters[a].layerMask or filters[b].layerMask, 20)
        }
        if (filters.size == 3) {
            val ab = intersection(filters[0], filters[1])
            val triple = ab?.let { intersection(it, filters[2]) }
            if (triple != null) tint(triple, AnnotationLayers.ALL, 24)
        }
        filters.forEachIndexed { index, f ->
            val colour = AnnotationLayers.colour(f.layerMask)
            filterEdge.color = colour
            filterEdge.alpha = if (index == filterGrabIndex) 245 else 185
            filterEdge.strokeWidth = (if (index == filterGrabIndex) 3f else 2f) / scale
            val rect = RectF(f.left, f.top, f.right, f.bottom)
            canvas.drawRoundRect(rect, 9f / scale, 9f / scale, filterEdge)
            val radius = 4.5f / scale
            listOf(f.left to f.top, f.right to f.top, f.left to f.bottom, f.right to f.bottom)
                .forEach { (x, y) ->
                    filterFill.color = colour; filterFill.alpha = 220
                    canvas.drawCircle(x, y, radius, filterFill)
                }
            filterLabel.color = colour
            filterLabel.alpha = 235
            filterLabel.textSize = 18f / scale
            val number = when (f.layerMask) {
                AnnotationLayers.ONE -> "1"
                AnnotationLayers.TWO -> "2"
                else -> "3"
            }
            canvas.drawText(number, f.left + 13f / scale, f.top + 20f / scale, filterLabel)
        }
    }

    private fun intersection(a: LayerFilter, b: LayerFilter): RectF? = intersection(
        RectF(a.left, a.top, a.right, a.bottom), b
    )

    private fun intersection(a: RectF, b: LayerFilter): RectF? {
        val out = RectF(a)
        return if (out.intersect(b.left, b.top, b.right, b.bottom)) out else null
    }

    /** Rectangles to flash, for showing where a search hit is. Cleared on the next touch. */
    private var highlightRects: List<RectF> = emptyList()
    private var highlightPage: Int = -1

    var pageCrops: Map<String, com.inkslate.core.PageCrop> = emptyMap()
        set(value) {
            if (field == value) return
            field = value
            applyPageCrops()
            relayout()
            fitToScreen()
            invalidate()
        }

    private fun applyPageCrops() {
        slots.forEach { slot ->
            slot.manualCrop = pageCrops[slot.index.toString()]?.box(slot.width, slot.height)?.let {
                RectF(it.left, it.top, it.right, it.bottom)
            }
        }
    }

    /** Trim each page to its content, hiding print margins. */
    var cropMargins: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) slots.forEach { slot ->
                val bmp = slot.bitmap?.takeIf { !it.isRecycled }
                if (slot.cropRect == null && bmp != null) {
                    slot.cropRect = runCatching { detectContentBox(bmp, slot.width, slot.height) }.getOrNull()
                }
            }
            slots.forEach { it.cropEnabled = value }
            relayout()
            fitWidth()
            invalidate()
        }

    /**
     * Find the printed area of a page by looking at the rendered raster.
     *
     * The rule - what counts as content, how much padding, and when a crop is worth making - is
     * `core/MarginCrop`, shared with the Windows build. Cropping changes the page's visible size,
     * which is what the arrangement lays out and what ink is hit-tested against, so two builds
     * trimming the same scan to two different boxes would lay the same document out two
     * different ways. Only reading the pixels is this platform's.
     */
    private fun detectContentBox(bmp: Bitmap, pageW: Float, pageH: Float): RectF? {
        val box = com.inkslate.core.MarginCrop.detect(
            bmp.width, bmp.height, pageW, pageH
        ) { x, y -> bmp.getPixel(x, y) } ?: return null
        return RectF(box.left, box.top, box.right, box.bottom)
    }

    /** Reading treatment for the page and its ink. */
    var pageFilter: PageFilter = PageFilter.NONE
        set(value) {
            if (field == value) return
            field = value
            bitmapPaint.colorFilter = value.filter
            invalidate()
        }
    var eraseWholeStroke: Boolean = true
    var newTableRows: Int = 3
    var newTableCols: Int = 3

    fun configFor(mode: InputMode): ToolConfig = when (mode) {
        InputMode.PEN -> penConfig
        InputMode.TOUCH -> touchConfig
        InputMode.MOUSE -> mouseConfig
        InputMode.MOUSE_RIGHT -> mouseRightConfig
        InputMode.BUTTON_1 -> button1Config
        InputMode.BUTTON_2 -> button2Config
    }

    /** Force a mode, for the toolbar's manual pen/finger switch. */
    fun setActiveMode(mode: InputMode) {
        if (activeMode == mode) return
        // the new profile may not even be the eraser, so its cursor must not linger
        eraserCursor = null
        activeMode = mode
        onInputModeChanged?.invoke(mode)
        invalidate()
    }

    // ---- callbacks -----------------------------------------------------------

    var onContentChanged: (() -> Unit)? = null
    var onTransformChanged: (() -> Unit)? = null
    var onSelectionChanged: ((Int) -> Unit)? = null
    /** A selected object was moved/resized/rotated once; temporary Select may now be put away. */
    var onSelectionActionFinished: (() -> Unit)? = null
    /** Return true after restoring the previous tool when a temporary selection is left. */
    var onSelectionOutsideDown: (() -> Boolean)? = null

    /** A link was tapped - on text given one, or one already in the PDF. Opens it. */
    var onLinkTapped: ((String) -> Unit)? = null

    /** The links already in a page of the PDF, in page points; asked for only when a tap lands. */
    var pageLinks: ((Int) -> List<com.inkslate.core.PageLink>)? = null

    /**
     * The link under a point on screen, if any: text given a web address first (it is on top),
     * then a link the PDF already had.
     */
    fun linkAt(vx: Float, vy: Float): String? {
        toDoc(vx, vy)
        val page = pageAtDoc(tmpPts[0], tmpPts[1])
        val o = originOf(page)
        val px = tmpPts[0] - o[0]
        val py = tmpPts[1] - o[1]
        strokes.lastOrNull { it.pageIndex == page && it.kind == StrokeKind.TEXT && it.link != null && it.rawBounds().contains(px, py) }
            ?.link?.let { return it }
        return runCatching { pageLinks?.invoke(page) }.getOrNull()?.firstOrNull { it.contains(px, py) }?.uri
    }

    /** The one text object selected, for opening it in the text editor. */
    fun selectedText(): Stroke? = selectedStrokes().singleOrNull()?.takeIf { it.kind == StrokeKind.TEXT }

    /** Raised when the pen/finger switch changes which settings are live, so the toolbar follows. */
    var onInputModeChanged: ((InputMode) -> Unit)? = null

    // ---- the stylus barrel button --------------------------------------------

    /** What the pen's barrel button does. Set by the host from the user's settings. */
    var stylusButton: StylusButtonAction = StylusButtonAction.ERASE

    /** The same, for a second button on the pens that have one. */
    var stylusButton2: StylusButtonAction = StylusButtonAction.PROFILE

    /**
     * Fired once per press, for the actions that are an instant rather than a state.
     *
     * Undo and "next pen" are things the button *does*; erase and pan are things it *is*. Only the
     * first kind needs to leave the view, because the second is handled by standing in for the
     * current tool while the button is down.
     */
    var onStylusButtonPressed: ((StylusButtonAction) -> Unit)? = null

    /** Opens the compact wheel at the last reported pen-tip position, in this view's pixels. */
    var onQuickActionWheelRequested: ((x: Float, y: Float) -> Unit)? = null

    /** Tracks the same held pen gesture after the wheel has appeared. */
    var onQuickActionWheelMoved: ((x: Float, y: Float) -> Unit)? = null

    /** Pen-up commits the highlighted direction; cancellation only dismisses it. */
    var onQuickActionWheelReleased: ((x: Float, y: Float, cancelled: Boolean) -> Unit)? = null

    private var quickWheelGestureActive = false

    /**
     * Raised the first time each pen button reports itself, with 1 or 2.
     *
     * This is what tells the host that a button exists at all. The button profiles stay out of
     * the toolbar until it fires, so a device whose stylus has no buttons never shows a control
     * for one - and a pen with two ends up with both without anyone configuring anything.
     */
    var onStylusButtonSeen: ((Int) -> Unit)? = null

    /** Which button is currently down: 0, 1 or 2. */
    private var stylusButtonDown = 0

    /**
     * Which of the pen's buttons a button state means.
     *
     * Devices disagree about which bit a barrel is: some report the stylus-specific bits, some
     * reuse the plain secondary and tertiary mouse buttons. Both spellings of each button are
     * accepted, and the second wins when a device sets both.
     */
    private fun buttonIndexOf(state: Int): Int = when {
        (state and (MotionEvent.BUTTON_STYLUS_SECONDARY or MotionEvent.BUTTON_TERTIARY)) != 0 -> 2
        (state and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY)) != 0 -> 1
        else -> 0
    }

    fun actionForButton(index: Int): StylusButtonAction = when (index) {
        1 -> stylusButton
        2 -> stylusButton2
        else -> StylusButtonAction.NONE
    }

    fun configForButton(index: Int): ToolConfig =
        if (index == 2) button2Config else button1Config

    /** Edge-detect the buttons, so a one-shot action fires once and not on every sample. */
    private var lastStylusX = 0f
    private var lastStylusY = 0f

    private fun noteStylusButton(index: Int, x: Float = lastStylusX, y: Float = lastStylusY) {
        lastStylusX = x
        lastStylusY = y
        if (index == stylusButtonDown) return
        stylusButtonDown = index
        if (index == 0) return
        onStylusButtonSeen?.invoke(index)
        val action = actionForButton(index)
        // QUICK_WHEEL deliberately does nothing in hover. It opens only on a real pen-down below.
        if (action != StylusButtonAction.QUICK_WHEEL && !action.isHeld && action != StylusButtonAction.NONE) {
            onStylusButtonPressed?.invoke(action)
        }
    }

    /**
     * Button presses while the pen is hovering rather than touching.
     *
     * A stylus reports its button through hover events when it is off the glass, and that is
     * exactly when you would press it to undo - reaching down to touch the screen first would
     * defeat the point of having the button at all.
     */
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val ty = event.getToolType(0)
        if (ty != MotionEvent.TOOL_TYPE_STYLUS && ty != MotionEvent.TOOL_TYPE_ERASER) {
            return super.onGenericMotionEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                noteStylusButton(buttonIndexOf(event.buttonState), event.x, event.y); return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                noteStylusButton(buttonIndexOf(event.buttonState), event.x, event.y); return true
            }
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER ->
                noteStylusButton(buttonIndexOf(event.buttonState), event.x, event.y)
            MotionEvent.ACTION_HOVER_EXIT -> noteStylusButton(0)
        }
        return super.onGenericMotionEvent(event)
    }

    /** Raised when the TEXT tool is tapped, or an existing text object is double-tapped. */
    var onTextRequested: ((TextRequest) -> Unit)? = null

    /** Text wanted at a point - [existing] if there is some there - or in a box dragged out. */
    class TextRequest(val page: Int, val x: Float, val y: Float, val existing: Stroke?, val width: Float? = null, val height: Float? = null)

    /** Raised when a table cell is double-tapped, so the host can prompt for its contents. */
    var onCellRequested: ((table: Stroke, row: Int, col: Int) -> Unit)? = null

    /**
     * Raised when a region has been marked for capture, with the rectangle in page coordinates.
     * The host renders that area and hands back an image id.
     */
    var onRegionCaptured: ((page: Int, rect: RectF) -> Unit)? = null

    // ---- transform -----------------------------------------------------------

    private val pageToView = Matrix()
    private val viewToPage = Matrix()
    private val tmpPts = FloatArray(2)
    private var minScale = 0.2f
    private val maxScale = 16f

    // ---- gesture state -------------------------------------------------------

    private var drawingPointerId = -1
    private var drawingIsStylus = false
    private var live: MutableList<InkPoint>? = null
    private val scribbleMotion = ArrayList<ScribbleErase.MotionSample>()
    private var liveKind: StrokeKind = StrokeKind.FREEHAND
    private var lastVelWidth = 0f
    private var smoothedX = Float.NaN
    private var smoothedY = Float.NaN
    private var lastWidth = Float.NaN
    private var lastX = 0f

    // ---- turning pages with a finger, and showing the turn ------------------------------

    /** The scale the page was last fitted at; a page nearer than this is being read up close. */
    private var fittedScale = 0f

    /** A finger drag on a fitted page of music: it turns the page rather than moving it. */
    private var turnDrag = false
    private var turnDragX = 0f

    /** How far the page had been dragged when a swipe turned it, so the turn carries on from there. */
    private var swipeCarry: Float? = null

    private class TurnAnim(
        val from: Bitmap, val dir: Int, val carry: Float, var startNs: Long,
        /** Shown as a fade whatever the setting - a song arriving with no direction to it. */
        val fade: Boolean = false,
        /** The picture is this turn's own, let go when it ends. */
        val owned: Boolean = false,
        /** Another song arriving: the last one fades out, then this one fades in. */
        val song: Boolean = false
    ) {
        /** When the turn was asked for, for how long it may wait for the new page. */
        val heldSince: Long = System.nanoTime()
    }

    /** A finger on a page of music with its tools away: a tap or a swipe, still to be told apart. */
    private class FingerTurn(val downX: Float, val downY: Float, val at: Long) {
        var moved = false
        var sideways = false
        var lastY = downY
    }
    private var fingerTurn: FingerTurn? = null

    /** What one song leaves on screen for the next to turn away from. */
    private class Handoff(val shot: Bitmap, val dir: Int, val at: Long)

    /** How far the page has followed a finger sideways, before the swipe is decided. */
    private var dragOffset = 0f
    private var settle: android.animation.ValueAnimator? = null

    /** What the song before this one left on screen, shown until this one's page is drawn. */
    private var arriving: Handoff? = null

    /** This view has just handed its picture on to the next song. */
    private var handedOff = false
    private var turnAnim: TurnAnim? = null
    private var turnShot: Bitmap? = null

    /**
     * Whether a finger on the page turns pages rather than moving it: music, one page at a time,
     * fitted to the screen. Zoomed in to read something small, the finger moves the page as usual.
     */
    private fun turnsWithFinger(): Boolean =
        swipeTurns && fitWholePage && layout == PageLayout.SINGLE && toolsPutAway() &&
            // Unless the strip has handed the finger a pen or eraser for a quick fix.
            configFor(InputMode.TOUCH).tool == Tool.PAN

    /** Music with its tools put away: a finger turns pages and never moves the page sideways. */
    private fun toolsPutAway(): Boolean =
        com.inkslate.core.Perform.on(com.inkslate.core.PerformAction.FULLSCREEN)

    /** Read up close: the page is bigger than it fits at, so up and down still scrolls it. */
    private fun zoomedIn(): Boolean = fittedScale > 0f && currentScale() > fittedScale * 1.05f

    /** What is on screen now, kept to animate away from. Reuses one bitmap the size of the view. */
    private fun snapshot(): Bitmap? = runCatching {
        if (width <= 0 || height <= 0) return null
        val shot = turnShot?.takeIf { it.width == width && it.height == height && !it.isRecycled }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).also { turnShot?.recycle(); turnShot = it }
        turnAnim = null
        draw(android.graphics.Canvas(shot))
        shot
    }.getOrNull()

    override fun draw(canvas: android.graphics.Canvas) {
        arriving?.let { arr ->
            val ready = hasBitmap(currentPage)
            val fresh = android.os.SystemClock.uptimeMillis() - arr.at < HANDOFF_MS
            val fits = arr.shot.width == width && arr.shot.height == height
            if (!ready && fresh && fits && turnAnim == null) {
                // The last song stays on screen until this one can be shown - never a blank flash.
                canvas.drawBitmap(arr.shot, 0f, 0f, null)
                postInvalidateDelayed(50)
                return
            }
            arriving = null
            if (ready && fits && turnAnimation != TURN_NONE) {
                // Another song: a fade out and in, whichever way it was turned to. Pages within a
                // song still turn the way the setting says.
                turnAnim = TurnAnim(arr.shot, if (arr.dir == 0) 1 else arr.dir, 0f, System.nanoTime(), fade = true, owned = true, song = true)
            } else {
                arr.shot.recycle()
            }
        }
        val anim = turnAnim
        if (anim == null) {
            if (dragOffset != 0f) {
                canvas.save(); canvas.translate(dragOffset, 0f); super.draw(canvas); canvas.restore()
                if (dragOffset < 0f) drawNeighbour(canvas, currentPage + 1, dragOffset + width)
                else drawNeighbour(canvas, currentPage - 1, dragOffset - width)
            } else {
                super.draw(canvas)
                drawSplitTurn(canvas)
            }
            return
        }
        // A page turn waits, with the page it is leaving still whole on screen, until the page it
        // is going to has been drawn - then the whole turn plays. Starting at once meant the turn
        // ran out part way across onto a page not there yet, and the page popped in after it.
        if (!anim.song && !hasBitmap(currentPage)) {
            val waited = (System.nanoTime() - anim.heldSince) / 1_000_000
            if (waited < TURN_WAIT_MS) {
                anim.startNs = System.nanoTime()
                canvas.drawColor(pageFilter.backdropColor)
                turnPaint.alpha = 255
                canvas.drawBitmap(anim.from, anim.carry, 0f, turnPaint)
                postInvalidateOnAnimation()
                return
            }
        }
        val raw = ((System.nanoTime() - anim.startNs) / 1_000_000f) / (if (anim.song) SONG_FADE_MS else TURN_MS)
        val t = raw.coerceIn(0f, 1f)
        if (anim.song) {
            // Out to the backdrop, then the new song up from it.
            if (t < 0.5f) {
                canvas.drawColor(pageFilter.backdropColor)
                turnPaint.alpha = ((1f - t * 2f) * 255).toInt().coerceIn(0, 255)
                canvas.drawBitmap(anim.from, 0f, 0f, turnPaint)
            } else {
                canvas.drawColor(pageFilter.backdropColor)
                val a = (((t - 0.5f) * 2f) * 255).toInt().coerceIn(0, 255)
                canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), a)
                super.draw(canvas)
                canvas.restore()
            }
            if (t < 1f) postInvalidateOnAnimation() else {
                turnAnim = null
                if (anim.owned) anim.from.recycle()
                reportVisiblePages(); scheduleDetail(); postInvalidateOnAnimation()
            }
            return
        }
        val eased = 1f - (1f - t) * (1f - t) * (1f - t)
        val w = width.toFloat()
        when (if (anim.fade) TURN_FADE else turnAnimation) {
            TURN_FADE -> {
                super.draw(canvas)
                turnPaint.alpha = ((1f - eased) * 255).toInt()
                canvas.drawBitmap(anim.from, 0f, 0f, turnPaint)
            }
            else -> {
                // The new page comes in from the side being turned to; the old one leaves by the
                // other, the two moving together as one strip - from wherever a swipe left them.
                val start = anim.dir * w + anim.carry
                val newAt = start * (1f - eased)
                val oldAt = newAt - anim.dir * w - anim.carry
                canvas.save(); canvas.translate(newAt, 0f); super.draw(canvas); canvas.restore()
                turnPaint.alpha = 255
                canvas.drawBitmap(anim.from, oldAt, 0f, turnPaint)
            }
        }
        if (t < 1f) postInvalidateOnAnimation() else {
            turnAnim = null
            if (anim.owned) anim.from.recycle()
            reportVisiblePages(); scheduleDetail(); postInvalidateOnAnimation()
        }
    }

    private val turnPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val neighbourMatrix = Matrix()
    private val neighbourFill = Paint()
    private val turnDivider = Paint().apply { color=0xff497ac5.toInt(); strokeWidth=2*resources.displayMetrics.density }

    fun canPreviewTurn(path:String,index:Int):Boolean {
        if(musicPath!=path || layout!=PageLayout.SINGLE || !isAtFittedView() || !hasBitmap(index)) return false
        val here=slots.getOrNull(currentPage) ?: return false
        val next=slots.getOrNull(index) ?: return false
        return kotlin.math.abs(next.visibleWidth-here.visibleWidth)<1f &&
            kotlin.math.abs(next.visibleHeight-here.visibleHeight)<1f
    }

    private fun drawSplitTurn(canvas:Canvas) {
        val turn=com.inkslate.core.Perform.preview ?: return
        if(turn.path!=musicPath || turn.page!=currentPage || !hasBitmap(currentPage+1)) return
        val slot=slots[currentPage]
        val bounds=RectF(slot.rect)
        pageToView.mapRect(bounds)
        val y=bounds.top+bounds.height()*turn.fraction
        canvas.save()
        canvas.clipRect(bounds.left,bounds.top,bounds.right,y)
        drawNeighbour(canvas,currentPage+1,0f)
        canvas.restore()
        canvas.drawLine(bounds.left,y,bounds.right,y,turnDivider)
    }

    /**
     * Page [index] as it will look once turned to - fitted the same way, with its markings -
     * drawn [x] across, while a finger drags the page beside it. Past either end, the bare
     * backdrop.
     */
    private fun drawNeighbour(canvas: android.graphics.Canvas, index: Int, x: Float) {
        canvas.save()
        canvas.translate(x, 0f)
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawColor(pageFilter.backdropColor)
        val slot = slots.getOrNull(index)
        if (slot != null && slot.visibleWidth > 0f && slot.visibleHeight > 0f) {
            fitInto(RectF(0f, 0f, slot.visibleWidth, slot.visibleHeight), neighbourMatrix)
            canvas.concat(neighbourMatrix)
            canvas.translate(-slot.cropLeft, -slot.cropTop)
            val pageRect = RectF(0f, 0f, slot.width, slot.height)
            canvas.clipRect(slot.cropLeft, slot.cropTop, slot.cropLeft + slot.visibleWidth, slot.cropTop + slot.visibleHeight)
            neighbourFill.color = Color.WHITE
            neighbourFill.colorFilter = pageFilter.filter
            canvas.drawRect(pageRect, neighbourFill)
            slot.bitmap?.takeIf { !it.isRecycled }?.let { canvas.drawBitmap(it, null, pageRect, bitmapPaint) }
            canvas.drawRect(pageRect, pageEdge)
            val onPage = strokesByPage[index].orEmpty()
            StrokeRasteriser.colorFilter = pageFilter.filter
            val opacities = layerOpacities.asList()
            fun visible(st: Stroke) = AnnotationLayers.mixedOpacity(st.layerMask, visibleLayerMask, opacities)
            for (highlight in listOf(true,false)) for (st in onPage) if(st.isHighlighter==highlight) {
                val level=visible(st) ?: continue
                StrokeRasteriser.draw(canvas,if(level>=.999f)st else st.copy(opacity=st.opacity*level))
            }
            drawCircuit(canvas, index)
        }
        canvas.restore()
    }
    private var lastY = 0f
    private var gesturing = false

    /**
     * Wall-clock time until which new strokes are ignored.
     *
     * Fingers never leave the glass together. After a pinch, the surviving finger would otherwise
     * begin a stroke in the moment before it lifts, leaving a stray mark across the page.
     */
    private var suppressDrawUntil = 0L

    /**
     * A first touch that has landed but has not been acted on yet.
     *
     * Two fingers never reach the glass at the same instant. The first one arrives as an ordinary
     * ACTION_DOWN some tens of milliseconds before the second, and acting on it immediately is
     * what produced a blip of drawing at the start of every pinch - and, worse, silently cleared
     * an active selection, because a tap on empty space is how you deselect.
     *
     * So the first touch is *buffered* rather than delayed. Every sample is kept; nothing is
     * dropped and nothing is approximated. If a second finger turns up, the whole thing is
     * discarded having never existed. If it does not, the buffered samples are replayed in order
     * and the stroke is exactly the stroke the user drew, starting where they put their finger
     * down. The only thing deferred is when it appears, by at most [COMMIT_HOLD_MS] - and any
     * real movement commits it sooner, so ordinary drawing never waits.
     *
     * A stylus skips all of this. It cannot be half of a two-finger gesture, and pen latency is
     * the one thing worth protecting absolutely.
     */
    private class PendingTouch(
        val down: MotionEvent,
        val pointerIndex: Int,
        val isStylus: Boolean,
        /** Eraser tip or barrel button; the tool itself is resolved at commit time. */
        val forceErase: Boolean,
        val at: Long
    ) {
        val startX = down.x
        val startY = down.y
        val moves = ArrayList<MotionEvent>(8)

        fun recycle() {
            down.recycle()
            moves.forEach { it.recycle() }
            moves.clear()
        }
    }

    private var pending: PendingTouch? = null
    private val commitSlopPx = 3f * resources.displayMetrics.density

    /** Below this, a placement drag counts as a tap. In page points, so it is zoom-independent. */
    private val placeSlopPt = 6f

    // ---- panning and momentum -------------------------------------------------

    /**
     * Momentum scrolling.
     *
     * [OverScroller] is used rather than hand-rolled decay so the deceleration curve matches
     * every other scrollable surface on the device; a bespoke curve is immediately noticeable as
     * wrong even when nobody can say why.
     */
    private val scroller = android.widget.OverScroller(context)
    private var velocityTracker: android.view.VelocityTracker? = null
    /** Whether the current pan came from a two-finger gesture rather than the Pan tool. */

    /** Whether the fling in flight was thrown by the Pan tool rather than by two fingers. */
    private var flingFromPanTool = false

    private var lastFlingX = 0
    private var lastFlingY = 0

    /** Whether releasing a pan carries on scrolling. */
    var flingEnabled: Boolean = true

    /**
     * How far a flick travels, as a multiplier on the release velocity.
     * Above 1 makes long documents quicker to cross.
     */
    var flingScale: Float = 1.35f

    private val minFlingVelocity =
        android.view.ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
    private val maxFlingVelocity =
        android.view.ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private var lastFocusX = 0f
    private var lastFocusY = 0f
    private var lastSpan = 0f
    private var erasedThisGesture = ArrayList<Stroke>()

    /**
     * Fragments the partial eraser produced during the current gesture.
     *
     * A whole-stroke erase only ever takes things away, so one list was enough. Rubbing out part
     * of a stroke also *creates* the pieces that survive, and undo has to put the original back
     * and take those away in the same step.
     */
    private var addedThisGesture = ArrayList<Stroke>()
    private val eraseOriginals = LinkedHashMap<String, Stroke?>()
    private var noteGridEraseCells = mutableMapOf<String, NoteGrid.Cell>()
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    // selection interaction
    private var stampControl = -1
    var onBeginHandleEdit: (() -> Unit)? = null
    private var resizeHandle = ResizeHandle.TOP_LEFT
    private enum class Grab { PARAMETER, NONE, MOVE, RESIZE, ROTATE, MARQUEE, END0, END1 }
    private var grab = Grab.NONE
    private var marquee: RectF? = null

    /** The ring being drawn, as x, y pairs in the page's own coordinates. */
    private var lasso: ArrayList<Float>? = null
    private var grabStartPage = floatArrayOf(0f, 0f)
    private var selectionAtGrab: List<Stroke> = emptyList()

    /** Index of each entry of [selectionAtGrab] within [strokes], captured when the drag begins. */
    private var grabIndices: List<Int> = emptyList()
    private var selBoundsAtGrab = RectF()

    // ---- paint ---------------------------------------------------------------

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val pageEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(40, 0, 0, 0)
    }
    private val eraserRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.argb(160, 220, 60, 60)
    }
    /** Dashed outline showing where an armed stamp or symbol will be placed. */
    private val placeFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = Color.parseColor("#4C7DF0")
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }

    private val placeLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4C7DF0")
        textSize = 12f * resources.displayMetrics.density
    }

    // ---- cropping a picture ------------------------------------------------------
    //
    // The crop is a view of the picture, not a change to it: the stored bytes are shared between
    // devices and by other copies of the same image, so trimming them would alter every one of
    // them at once and could never be undone. While cropping, the whole source is shown in the
    // place it would occupy uncropped, which is what lets a crop be widened again later rather
    // than only ever tightened.
    private var cropTargetId: String? = null
    /** Where the entire source picture sits while cropping, in page points. */
    private val cropFull = RectF()
    /** The part being kept, in the same coordinates. */
    private val cropRect = RectF()
    /** 0 none, 1..4 the corners clockwise from top-left, 5 the whole rectangle. */
    private var cropGrab = 0
    private val cropGrabAt = floatArrayOf(0f, 0f)
    var onCropModeChanged: ((Boolean) -> Unit)? = null

    private val cropShade = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    /** Deliberately untinted: a crop is judged against the real picture, not the reading tint. */
    private val imageOverlayPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val cropFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = Color.WHITE
    }

    private val selFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f
        color = Color.parseColor("#3B82F6")
        pathEffect = DashPathEffect(floatArrayOf(10f, 7f), 0f)
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.WHITE
    }
    private val handleEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.parseColor("#3B82F6")
    }
    private var eraserCursor: FloatArray? = null

    private val handleRadiusPx = 11f * resources.displayMetrics.density
    private val rotateOffsetPx = 34f * resources.displayMetrics.density

    init {
        // No explicit layer type: Views are already GPU accelerated, and forcing a hardware
        // layer allocates an extra full-screen texture for no benefit here.
        isFocusable = true
    }

    // ---- a canvas that grows -------------------------------------------------

    /**
     * When set, the document is one page that enlarges itself to fit what is drawn on it.
     *
     * See [InkCanvas]. The view holds the current extent and reports growth back through
     * [onCanvasGrew]; it does not write anything, because a canvas that rewrote the document
     * every time somebody wrote near an edge would be unusable on a large file.
     */
    var canvas: InkCanvas? = null
        set(value) {
            field = value
            applyCanvasToSlots()
            relayout()
            // Deliberately no clamp here: growing the canvas must not move the camera.
            //
            // This was the whole bug. The clamp centres a document smaller than the viewport and
            // pins one that is larger, so the moment a growing canvas crossed the viewport's size
            // the view jumped - and a view that moves when the page grows puts the edge of the
            // page back under the pen, which grows it again. A flick along an edge became a page
            // hundreds of feet long in under a second.
            //
            // Nothing needs clamping anyway. Growth only ever adds area, and it adds it without
            // moving a single existing coordinate, so the document cannot end up off screen by
            // getting bigger. Where the user was looking is still exactly where they were looking.
            syncInverse()
            invalidate()
        }

    /** Called when the canvas has had to grow, so the host can record the new extent. */
    var onCanvasGrew: ((InkCanvas) -> Unit)? = null

    /** How many times the canvas has stepped outwards during the gesture in progress. */
    private var canvasGrowthThisGesture = 0

    private fun applyCanvasToSlots() {
        val c = canvas
        val slot = slots.firstOrNull() ?: return
        if (c == null) {
            slot.canvasRect = null
            slot.paperRect = null
            return
        }
        slot.canvasRect = RectF(c.left, c.top, c.right, c.bottom)
        slot.paperRect = RectF(c.paperLeft, c.paperTop, c.paperRight, c.paperBottom)
        docBoundsCache = null
    }

    /**
     * Make room for something that has just been drawn.
     *
     * Called with the bounds of each new object rather than by rescanning the page: on a canvas
     * with a term's worth of work on it, walking every stroke to find the extent after every
     * stroke is quadratic in the size of the document, and the answer only ever gets bigger.
     *
     * ## Two guards, both learned the hard way
     *
     * **A request far outside the canvas is refused.** A pen cannot travel thousands of points
     * beyond the paper between one sample and the next; a coordinate that says it did is a bad
     * coordinate, not a gesture, and growing to meet it produces a page the size of a building in
     * a fraction of a second. Refusing costs nothing when the request was genuine, because the
     * next sample asks again from a sane position.
     *
     * **The canvas has a maximum.** Unbounded is a description of how it feels to use, not a
     * promise about the numbers: past a certain size the page stops being a document and starts
     * being a way to lose your work inside a scroll bar.
     */
    private fun growCanvasFor(bounds: RectF) {
        val current = canvas ?: return
        if (current.isUnbounded) return

        val reach = MAX_GROWTH_STEP_PT
        if (bounds.left < current.left - reach || bounds.top < current.top - reach ||
            bounds.right > current.right + reach || bounds.bottom > current.bottom + reach
        ) {
            com.inkslate.data.EventLog.warn(
                "canvas",
                "Ignored a growth request ${bounds.left.toInt()},${bounds.top.toInt()} far " +
                    "outside the canvas ${current.left.toInt()},${current.top.toInt()}-" +
                    "${current.right.toInt()},${current.bottom.toInt()}"
            )
            return
        }

        val grown = current.grownTo(
            Box(bounds.left, bounds.top, bounds.right, bounds.bottom),
            margin = CANVAS_MARGIN_PT,
            chunk = CANVAS_CHUNK_PT,
            maxSpan = MAX_CANVAS_SPAN_PT
        )
        if (grown == current) return
        canvas = grown
        onCanvasGrew?.invoke(grown)
    }

    /**
     * Paint the part of a canvas the document's own page does not cover.
     *
     * Only the region outside [paperRect] is drawn, so on a page that has not grown yet this
     * costs nothing and the raster is left to speak for itself. The ruling is laid out from the
     * page's own corner rather than the canvas's, which is what keeps the lines drawn here in
     * step with the ones already printed on the page - the seam between them has to be invisible
     * or the whole illusion falls apart.
     */
    private fun drawCanvasPaper(target: Canvas, canvasRect: RectF, paperRect: RectF) {
        val c = canvas ?: return

        val background = com.inkslate.core.PaperPattern.patternOf(c.background)

        canvasPaperPaint.color = c.paperColor
        canvasPaperPaint.colorFilter = pageFilter.filter
        canvasRulingPaint.color = c.lineColor
        canvasRulingPaint.colorFilter = pageFilter.filter

        val sink = object : com.inkslate.core.PaperPattern.Sink {
            override fun paper(left: Float, top: Float, right: Float, bottom: Float) {
                target.drawRect(left, top, right, bottom, canvasPaperPaint)
            }

            override fun lineWidth(width: Float) {
                canvasRulingPaint.strokeWidth = width
            }

            override fun line(x0: Float, y0: Float, x1: Float, y1: Float) {
                target.drawLine(x0, y0, x1, y1, canvasRulingPaint)
            }

            override fun dot(x: Float, y: Float, r: Float) {
                target.drawCircle(x, y, r, canvasPaperPaint.also { it.color = c.lineColor })
                canvasPaperPaint.color = c.paperColor
            }
        }

        // Everything outside the page, in up to four bands. Painting the whole canvas and letting
        // the raster cover the middle would be simpler and would also repaint a full page of
        // ruling behind an opaque bitmap on every frame.
        target.save()
        target.clipRect(canvasRect)
        // Paper this program ruled is ruled all the way across, page included. Keeping the page
        // out of it and letting its picture cover the middle draws the same lines twice - once as
        // lines and once as a photograph of lines - and they agree everywhere except in sharpness,
        // which is what made the old page edge show up as the view came in.
        if (!c.paperIsOurs) target.clipOutRect(paperRect)
        com.inkslate.core.PaperPattern.emit(
            background,
            canvasRect.left, canvasRect.top, canvasRect.right, canvasRect.bottom,
            c.spacing,
            anchorX = paperRect.left,
            anchorY = paperRect.top,
            pageWidth = paperRect.width(),
            pageHeight = paperRect.height(),
            sink = sink
        )
        displayedNoteGrid()?.segments(
            Box(canvasRect.left, canvasRect.top, canvasRect.right, canvasRect.bottom)
        )?.forEach { segment ->
            canvasRulingPaint.strokeWidth = 1.15f
            target.drawLine(segment.x0, segment.y0, segment.x1, segment.y1, canvasRulingPaint)
        }
        target.restore()
        canvasPaperPaint.colorFilter = null
        canvasRulingPaint.colorFilter = null
    }

    /** Make room for objects that have just appeared. Cheap and safe to call for any change. */
    private fun growCanvasForAll(added: Collection<Stroke>) {
        if (canvas == null || added.isEmpty()) return
        var box: RectF? = null
        for (st in added) {
            if (st.pageIndex != (slots.firstOrNull()?.index ?: 0)) continue
            val b = st.bounds()
            if (box == null) box = RectF(b) else box.union(b)
        }
        box?.let { growCanvasFor(it) }
    }

    // Live grid reflow is view-only. Autosave and another pane continue to see committed strokes
    // and canvas metadata until pen-up. Cancelling, or recognising an erase scratch, drops this
    // preview without ever having to reverse changes to the document.
    private var noteGridPreview: NoteGrid.Fit? = null
    private var noteGridPreviewStrokes: List<Stroke>? = null
    private var noteGridPreviewCircuit: List<Stroke>? = null
    /** Bounds of [noteGridPreviewStrokes], index for index, so a frame need not measure them. */
    private var noteGridPreviewBoxes: List<Box>? = null
    private var liveNoteGridCell: NoteGrid.Cell? = null
    private var noteGridPreviewDirty = false

    private fun bySection(contents: List<NoteGrid.Content>) = NoteGrid.sections(contents)

    /**
     * The page as the grid sees it - one box per section - kept up to date as marks are added.
     *
     * Rebuilt from every mark only when something other than new marks at the end changed (an
     * erase, a move, the grid's layout). Writing adds to the end, so a stroke on a ten-thousand
     * mark page extends one section's box instead of measuring the page again.
     */
    private class SectionSummary(val layout: NoteGrid, val page: Int) {
        val marks = ArrayList<Stroke>()
        val union = LinkedHashMap<NoteGrid.Cell, FloatArray>()
        fun add(cell: NoteGrid.Cell, b: Box) {
            val u = union.getOrPut(cell) {
                floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
            }
            if (b.left < u[0]) u[0] = b.left
            if (b.top < u[1]) u[1] = b.top
            if (b.right > u[2]) u[2] = b.right
            if (b.bottom > u[3]) u[3] = b.bottom
        }
        fun sections(): List<NoteGrid.Content> =
            union.map { (cell, u) -> NoteGrid.Content(cell, Box(u[0], u[1], u[2], u[3])) }
    }

    private var sectionSummary: SectionSummary? = null
    private var blockSummary: Pair<CircuitDiagram, List<CircuitBlock>>? = null

    private fun circuitBlocks(diagram: CircuitDiagram): List<CircuitBlock> {
        blockSummary?.takeIf { it.first === diagram }?.let { return it.second }
        return diagram.blocks().also { blockSummary = diagram to it }
    }

    private fun inkSectionsOf(grid: NoteGrid, page: Int): List<NoteGrid.Content> {
        val layout = grid.copy(modifiedAt = 0L)
        val current = strokes.filter { it.pageIndex == page }
        val held = sectionSummary?.takeIf { it.layout == layout && it.page == page && it.marks.size <= current.size }
        val stillPrefix = held != null && held.marks.indices.all { held.marks[it] === current[it] }
        val s = if (held != null && stillPrefix) held else SectionSummary(layout, page).also { sectionSummary = it }
        if (s.marks.size < current.size) {
            val cellOf = cellsIn(grid)
            for (i in s.marks.size until current.size) {
                val mark = current[i]
                s.add(cellOf(mark), noteBounds(mark))
                s.marks += mark
            }
        }
        return s.sections()
    }

    private fun circuitGridContents(grid: NoteGrid, diagram: CircuitDiagram?): List<NoteGrid.Content> {
        if (diagram == null || diagram.isEmpty) return emptyList()
        val locate = grid.locator()
        return circuitBlocks(diagram).map { block ->
            NoteGrid.Content(locate.cellAt(block.anchor.x, block.anchor.y), block.bounds)
        }
    }

    /** A grid edit moves a circuit block and all of its real connections by one translation. */
    private fun shiftCircuitWithGrid(
        page: Int, grid: NoteGrid, shift: (NoteGrid.Cell) -> Pair<Float, Float>
    ): InkModel.CircuitEdit? {
        val before = model.circuits[page]?.diagram ?: return null
        val locate = grid.locator()
        val after = before.reflowBlocks(circuitBlocks(before)) { shift(locate.cellAt(it.x, it.y)) }
        if (after == before) return null
        model.setCircuit(page, after)
        return InkModel.CircuitEdit(page, before, after)
    }
    private enum class GridControlKind {
        ADD_COLUMN, ADD_ROW, REMOVE, BOX, ROW;
        val isGrip: Boolean get() = this == BOX || this == ROW
    }
    private data class GridControl(val kind: GridControlKind, val cell: NoteGrid.Cell, val x: Float, val y: Float)
    private var pressedGridControl: GridControl? = null
    private val gridControlPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Controls are screen-sized and view-only; PDFs contain just the section separators. */
    private fun noteGridControls(): List<GridControl> {
        if (live != null || canvas?.noteGrid == null || cropTargetId != null) return emptyList()
        val grid = displayedNoteGrid() ?: return emptyList()
        val density = resources.displayMetrics.density
        val design = com.inkslate.core.DesignConfig.current.noteGrid
        val offset = design.edgeOffsetDp * density
        val radius = design.controlSizeDp * density / 2f
        val page = slots.firstOrNull()?.index ?: 0
        val origin = originOf(page)
        val result = ArrayList<GridControl>()
        fun control(kind: GridControlKind, cell: NoteGrid.Cell, x: Float, y: Float, dx: Float, dy: Float) {
            val p = floatArrayOf(x + origin[0], y + origin[1])
            pageToView.mapPoints(p)
            val sx = p[0] + dx; val sy = p[1] + dy
            if (sx >= -radius && sx <= width + radius && sy >= -radius && sy <= height + radius) {
                result += GridControl(kind, cell, sx, sy)
            }
        }
        val removable = grid.rows.size > 1 || grid.rows.any { it.columns.size > 1 }
        // With the select tool every section has a grip at its top-left, and every topic row one
        // at its left edge: tap to choose the section or the whole topic, drag to move it.
        val grips = gridHasSelectProfile()
        var top = 0f
        grid.rows.forEachIndexed { rowIndex, row ->
            if (grips) {
                control(GridControlKind.ROW, NoteGrid.Cell(rowIndex, 0), 0f, top + row.height / 2f, -offset, 0f)
                if (row.height * currentScale() >= radius * 3f) {
                    var left = 0f
                    row.columns.forEachIndexed { column, w ->
                        if (w * currentScale() >= radius * 3f) {
                            control(GridControlKind.BOX, NoteGrid.Cell(rowIndex, column), left, top, offset, offset)
                        }
                        left += w
                    }
                }
            }
            val rowWidth = row.columns.sum()
            control(GridControlKind.ADD_COLUMN, NoteGrid.Cell(rowIndex, row.columns.lastIndex),
                rowWidth, top + row.height / 2f, offset, 0f)
            control(GridControlKind.ADD_ROW, NoteGrid.Cell(rowIndex, 0),
                rowWidth / 2f, top + row.height, 0f, if (rowIndex == grid.rows.lastIndex) offset else 0f)
            if (removable && row.height * currentScale() >= radius * 3f) {
                var left = 0f
                row.columns.forEachIndexed { column, w ->
                    if (w * currentScale() >= radius * 3f) {
                        control(GridControlKind.REMOVE, NoteGrid.Cell(rowIndex, column),
                            left + w, top, -offset, offset)
                    }
                    left += w
                }
            }
            top += row.height
        }
        return result
    }

    private fun gridCanSelect(mode: InputMode): Boolean =
        mode !in circuitTools && configFor(if (autoSwitchInput) mode else activeMode).tool == Tool.SELECT

    private fun gridHasSelectProfile(): Boolean =
        gridCanSelect(activeMode) || autoSwitchInput && (gridCanSelect(InputMode.PEN) || gridCanSelect(InputMode.TOUCH))

    private fun gridControlAt(x: Float, y: Float, grips: Boolean): GridControl? {
        val radius = com.inkslate.core.DesignConfig.current.noteGrid.touchTargetSizeDp * resources.displayMetrics.density / 2f
        return noteGridControls().filter { grips || !it.kind.isGrip }.minByOrNull { hypot(x - it.x, y - it.y) }
            ?.takeIf { hypot(x - it.x, y - it.y) <= radius }
    }

    private fun drawNoteGridControls(target: Canvas) {
        val controls = noteGridControls()
        if (controls.isEmpty()) return
        val radius = com.inkslate.core.DesignConfig.current.noteGrid.controlSizeDp * resources.displayMetrics.density / 2f
        val accent = com.inkslate.core.DesignConfig.argb(com.inkslate.core.DesignConfig.current.theme.lightAccent)
        val chosen = liveBoxSelection()
        controls.forEach { control ->
            if (control.kind == GridControlKind.BOX || control.kind == GridControlKind.ROW) {
                val on = if (control.kind == GridControlKind.BOX) control.cell in chosen
                    else displayedNoteGrid()?.rows?.getOrNull(control.cell.row)?.columns?.indices
                        ?.all { NoteGrid.Cell(control.cell.row, it) in chosen } == true
                drawGrip(target, control.x, control.y, radius, accent, on)
                return@forEach
            }
            gridControlPaint.style = Paint.Style.FILL
            gridControlPaint.color = Color.WHITE
            target.drawCircle(control.x, control.y, radius, gridControlPaint)
            gridControlPaint.style = Paint.Style.STROKE
            gridControlPaint.strokeWidth = resources.displayMetrics.density
            gridControlPaint.color = if (control.kind == GridControlKind.REMOVE) Color.rgb(180, 55, 55) else accent
            target.drawCircle(control.x, control.y, radius, gridControlPaint)
            gridControlPaint.style = Paint.Style.FILL
            gridControlPaint.textAlign = Paint.Align.CENTER
            gridControlPaint.textSize = radius * 1.5f
            val metrics = gridControlPaint.fontMetrics
            target.drawText(if (control.kind == GridControlKind.REMOVE) "−" else "+",
                control.x, control.y - (metrics.ascent + metrics.descent) / 2f, gridControlPaint)
        }
    }

    internal fun addNoteGridColumn(row: Int) {
        val grid = displayedNoteGrid() ?: return
        editNoteGrid(grid.addColumn(row))
    }

    internal fun addNoteGridRow(afterRow: Int) {
        val grid = displayedNoteGrid() ?: return
        editNoteGrid(grid.addRow(afterRow), insertedRow = afterRow + 1)
    }

    internal fun removeNoteGridSection(cell: NoteGrid.Cell) {
        val grid = displayedNoteGrid() ?: return
        editNoteGrid(grid.removeCell(cell))
    }

    // ---- moving whole sections -----------------------------------------------

    /**
     * Sections of the Note Grid chosen with the select tool, as cells of the layout they were
     * chosen in. Any change to that layout - an edit, an undo, another device - lets them go, so
     * a cell can never come to mean a different section than the one that was picked.
     */
    private val selectedBoxes = LinkedHashSet<NoteGrid.Cell>()
    private var selectedBoxesLayout: NoteGrid? = null

    private class BoxPress(val startX: Float, val startY: Float, val grip: GridControl?) {
        var x = startX; var y = startY
        var dragging = false
        /** The ink inside the carried sections, page-local, drawn under the hand while dragging. */
        var carried: List<Stroke> = emptyList()
        var circuit: List<Stroke> = emptyList()
    }
    private var boxPress: BoxPress? = null
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun liveBoxSelection(): Set<NoteGrid.Cell> {
        if (selectedBoxes.isEmpty()) return selectedBoxes
        val grid = displayedNoteGrid()
        if (grid == null || !gridHasSelectProfile() || grid.copy(modifiedAt = 0L) != selectedBoxesLayout) {
            selectedBoxes.clear(); selectedBoxesLayout = null
        }
        return selectedBoxes
    }

    private fun clearBoxSelection() {
        if (selectedBoxes.isEmpty()) return
        selectedBoxes.clear(); selectedBoxesLayout = null
        invalidate()
    }

    private fun gripCells(grip: GridControl): List<NoteGrid.Cell> {
        if (grip.kind == GridControlKind.BOX) return listOf(grip.cell)
        val row = displayedNoteGrid()?.rows?.getOrNull(grip.cell.row) ?: return emptyList()
        return row.columns.indices.map { NoteGrid.Cell(grip.cell.row, it) }
    }

    /** View point to the grid's page coordinates. */
    private fun gridPoint(vx: Float, vy: Float): FloatArray {
        toDoc(vx, vy)
        val o = originOf(slots.firstOrNull()?.index ?: 0)
        return floatArrayOf(tmpPts[0] - o[0], tmpPts[1] - o[1])
    }

    /** The section under a view point, only when the point is really inside the grid. */
    private fun boxAt(vx: Float, vy: Float): NoteGrid.Cell? {
        val grid = displayedNoteGrid() ?: return null
        val p = gridPoint(vx, vy)
        val cell = grid.cellAt(p[0], p[1])
        return cell.takeIf { cellRect(grid, it).contains(p[0], p[1]) }
    }

    private fun cellRect(grid: NoteGrid, cell: NoteGrid.Cell): RectF {
        val (x, y) = grid.originOf(cell)
        val row = grid.rows[cell.row]
        return RectF(x, y, x + row.columns[cell.column], y + row.height)
    }

    private fun handleBoxPress(event: MotionEvent, press: BoxPress) {
        if (event.pointerCount >= 2 || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            boxPress = null; invalidate(); return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                press.x = event.x; press.y = event.y
                if (!press.dragging && hypot(press.x - press.startX, press.y - press.startY) >
                    android.view.ViewConfiguration.get(context).scaledTouchSlop
                ) {
                    press.grip?.let { grip ->
                        val cells = gripCells(grip)
                        if (!liveBoxSelection().containsAll(cells)) chooseBoxes(cells, add = false)
                    }
                    press.dragging = liveBoxSelection().isNotEmpty()
                    if (press.dragging) {
                        val grid = displayedNoteGrid()!!
                        val page = slots.firstOrNull()?.index ?: 0
                        val cellOf = cellsIn(grid)
                        press.carried = strokes.filter {
                            it.pageIndex == page && cellOf(it) in selectedBoxes &&
                                (AnnotationLayers.normalise(it.layerMask) and liveLayerMask) != 0
                        }
                        model.circuits[page]?.diagram?.let { diagram ->
                            val locate = grid.locator()
                            val pick = circuitBlocks(diagram)
                                .filter { locate.cellAt(it.anchor.x, it.anchor.y) in selectedBoxes }
                                .fold(com.inkslate.core.CircuitPick()) { group, block -> group + block.pick }
                            press.circuit = diagram.extract(pick).asInk(page)
                        }
                    }
                }
                if (press.dragging) invalidate()
            }
            MotionEvent.ACTION_UP -> {
                boxPress = null
                if (press.dragging) moveSelectedBoxes(press.x, press.y)
                else press.grip?.let { grip ->
                    val cells = gripCells(grip)
                    val chosen = liveBoxSelection()
                    if (chosen.containsAll(cells)) {
                        selectedBoxes.removeAll(cells.toSet())
                        if (selectedBoxes.isEmpty()) selectedBoxesLayout = null
                    } else chooseBoxes(cells, add = true)
                }
                invalidate()
            }
        }
    }

    private fun chooseBoxes(cells: List<NoteGrid.Cell>, add: Boolean) {
        val grid = displayedNoteGrid() ?: return
        // Sections and ink are chosen one way or the other, never both at once.
        clearSelection()
        clearCircuitSelection()
        if (!add) selectedBoxes.clear()
        selectedBoxes.addAll(cells)
        selectedBoxesLayout = grid.copy(modifiedAt = 0L)
        invalidate()
    }

    /** Where a drag let go at view ([vx], [vy]) would put the chosen sections. */
    private fun boxDropAt(grid: NoteGrid, vx: Float, vy: Float): NoteGrid.Drop {
        val p = gridPoint(vx, vy)
        val edge = com.inkslate.core.DesignConfig.current.noteGrid.newTopicEdgeDp *
            resources.displayMetrics.density / currentScale().coerceAtLeast(0.01f)
        return grid.dropAt(p[0], p[1], edge)
    }

    /**
     * Carry the chosen sections, ink and all, to where they were let go: one undo step that only
     * translates marks, and the sections stay chosen in their new places.
     */
    private fun moveSelectedBoxes(vx: Float, vy: Float) {
        val grid = displayedNoteGrid() ?: return
        val chosen = liveBoxSelection().toList()
        if (chosen.isEmpty()) return
        moveNoteGridSections(chosen, boxDropAt(grid, vx, vy))
    }

    /** Move [chosen] sections to [drop]; false when that changes nothing. They end up chosen. */
    internal fun moveNoteGridSections(chosen: Collection<NoteGrid.Cell>, drop: NoteGrid.Drop): Boolean {
        val before = canvas ?: return false
        val grid = displayedNoteGrid() ?: return false
        val moved = grid.moveCells(chosen, drop) ?: return false
        abandonGridPreview()
        if (circuitInput.routingWire) cancelCircuitRoute()
        endSelectionSession()
        val stamp = maxOf(now(), (before.noteGrid?.modifiedAt ?: 0L) + 1L)
        val page = slots.firstOrNull()?.index ?: 0
        val cellOf = cellsIn(grid)
        val removed = ArrayList<Stroke>(); val added = ArrayList<Stroke>()
        for (index in strokes.indices) {
            val stroke = strokes[index]
            if (stroke.pageIndex != page) continue
            val (dx, dy) = moved.shiftFor(cellOf(stroke))
            if (dx == 0f && dy == 0f) continue
            val shifted = stroke.transformed(Matrix().apply { setTranslate(dx, dy) }, stroke.id)
                .copy(updatedUtc = stamp)
            removed += stroke; added += shifted; strokes[index] = shifted
        }
        val placed = before.copy(noteGrid = moved.grid.copy(modifiedAt = stamp))
        canvas = placed
        contentMoved()
        // Rows were made tall enough for what came into them; fitting then tidies every size,
        // in the same undo step.
        val circuit = shiftCircuitWithGrid(page, grid, moved::shiftFor)
        val fitted = fitNoteGridOp(Op(added, removed, circuit = circuit), emptyMap())
        val after = canvas ?: placed
        recordOp(fitted.copy(canvasBefore = before, canvasAfter = after))
        selectedBoxes.clear()
        chosen.mapNotNullTo(selectedBoxes) { moved.cells[it] }
        selectedBoxesLayout = displayedNoteGrid()?.copy(modifiedAt = 0L)
        onCanvasGrew?.invoke(after)
        changed()
        return true
    }

    private fun drawGrip(target: Canvas, x: Float, y: Float, radius: Float, accent: Int, on: Boolean) {
        boxPaint.style = Paint.Style.FILL
        boxPaint.color = if (on) accent else Color.WHITE
        target.drawCircle(x, y, radius, boxPaint)
        boxPaint.style = Paint.Style.STROKE
        boxPaint.strokeWidth = resources.displayMetrics.density
        boxPaint.color = accent
        target.drawCircle(x, y, radius, boxPaint)
        // Six dots, the usual sign for "drag me".
        boxPaint.style = Paint.Style.FILL
        boxPaint.color = if (on) Color.WHITE else accent
        val dot = radius * .13f
        for (i in -1..1) for (j in 0..1) {
            target.drawCircle(x + (j - .5f) * radius * .5f, y + i * radius * .42f, dot, boxPaint)
        }
    }

    private fun drawBoxSelection(target: Canvas) {
        val chosen = liveBoxSelection()
        if (chosen.isEmpty()) return
        val grid = displayedNoteGrid() ?: return
        val density = resources.displayMetrics.density
        val accent = com.inkslate.core.DesignConfig.argb(com.inkslate.core.DesignConfig.current.theme.lightAccent)
        val page = slots.firstOrNull()?.index ?: 0
        val o = originOf(page)
        fun toView(r: RectF): RectF = RectF(r).also { it.offset(o[0], o[1]); pageToView.mapRect(it) }
        boxPaint.strokeWidth = 2f * density
        for (cell in chosen) {
            val v = toView(cellRect(grid, cell))
            boxPaint.style = Paint.Style.FILL
            boxPaint.color = (accent and 0x00FFFFFF) or 0x22000000
            target.drawRect(v, boxPaint)
            boxPaint.style = Paint.Style.STROKE
            boxPaint.color = accent
            target.drawRect(v, boxPaint)
        }
        val press = boxPress?.takeIf { it.dragging } ?: return
        // Where they will land: a line between sections, or across the page between topics.
        val line = when (val drop = boxDropAt(grid, press.x, press.y)) {
            is NoteGrid.Drop.InRow -> {
                val row = grid.rows[drop.row]
                val x = row.columns.take(drop.before).sum()
                val y = grid.rows.take(drop.row).sumOf { it.height.toDouble() }.toFloat()
                floatArrayOf(x, y, x, y + row.height)
            }
            is NoteGrid.Drop.NewRow -> {
                val y = grid.rows.take(drop.before).sumOf { it.height.toDouble() }.toFloat()
                val w = listOfNotNull(grid.rows.getOrNull(drop.before - 1), grid.rows.getOrNull(drop.before))
                    .maxOfOrNull { it.columns.sum() } ?: grid.newColumnWidth
                floatArrayOf(0f, y, w, y)
            }
        }
        line[0] += o[0]; line[2] += o[0]; line[1] += o[1]; line[3] += o[1]
        pageToView.mapPoints(line)
        boxPaint.style = Paint.Style.STROKE
        boxPaint.strokeWidth = 4f * density
        boxPaint.color = accent
        target.drawLine(line[0], line[1], line[2], line[3], boxPaint)
        // The sections themselves, under the hand.
        val dx = press.x - press.startX; val dy = press.y - press.startY
        val save = target.saveLayerAlpha(null, 150)
        target.translate(dx, dy)
        boxPaint.strokeWidth = 2f * density
        for (cell in chosen) {
            val v = toView(cellRect(grid, cell))
            boxPaint.style = Paint.Style.FILL
            boxPaint.color = Color.WHITE
            target.drawRect(v, boxPaint)
            boxPaint.style = Paint.Style.STROKE
            boxPaint.color = accent
            target.drawRect(v, boxPaint)
        }
        target.concat(pageToView)
        target.translate(o[0], o[1])
        drawLayeredStrokes(target, press.carried, emptyList())
        StrokeRasteriser.drawAll(target, press.circuit)
        target.restoreToCount(save)
    }

    /** A structural edit never erases ink; insertion carries later rows down as one undo step. */
    private fun editNoteGrid(next: NoteGrid, insertedRow: Int? = null) {
        val before = canvas ?: return
        val grid = displayedNoteGrid() ?: return
        if (next == grid) return
        abandonGridPreview()
        if (circuitInput.routingWire) cancelCircuitRoute()
        val stamp = maxOf(now(), (before.noteGrid?.modifiedAt ?: 0L) + 1L)
        val removed = ArrayList<Stroke>(); val added = ArrayList<Stroke>()
        val page = slots.firstOrNull()?.index ?: 0
        var circuit: InkModel.CircuitEdit? = null
        if (insertedRow != null) {
            val dy = next.rows[insertedRow].height
            for (index in strokes.indices) {
                val stroke = strokes[index]
                if (stroke.pageIndex != page || gridCell(grid, stroke).row < insertedRow) continue
                val moved = stroke.transformed(Matrix().apply { setTranslate(0f, dy) }, stroke.id)
                    .copy(updatedUtc = stamp)
                removed += stroke; added += moved; strokes[index] = moved
            }
            circuit = shiftCircuitWithGrid(page, grid) { 0f to if (it.row >= insertedRow) dy else 0f }
        }
        val after = before.copy(noteGrid = next.copy(modifiedAt = stamp))
        canvas = after
        recordOp(Op(added, removed, canvasBefore = before, canvasAfter = after, circuit = circuit))
        onCanvasGrew?.invoke(after)
        changed()
    }

    /** Old empty notebooks can still contain the structural layout left by earlier builds. */
    private fun displayedNoteGrid(): NoteGrid? = noteGridPreview?.grid ?: canvas?.noteGrid?.let { grid ->
        val page = slots.firstOrNull()?.index ?: 0
        if (grid.manualSections || strokes.any { it.pageIndex == page } ||
            model.circuits[page]?.diagram?.isEmpty == false) grid else grid.cleared()
    }

    private fun clearNoteGridPreview() {
        noteGridPreview = null
        noteGridPreviewStrokes = null
        noteGridPreviewCircuit = null
        noteGridPreviewBoxes = null
        noteGridPreviewDirty = false
    }

    /**
     * How much of what is in view is ready to be shown as it will finally look, 0 to 1.
     *
     * The editor covers a dense document with a progress bar until this reaches 1, so opening
     * shows a blank page filling up a bar rather than marks arriving patch by patch - and the
     * pieces that get it there (the page picture, the index of where marks are, tiles and
     * outlines) are all prepared off the drawing thread, so the bar keeps moving.
     */
    var onInkProgress: ((Float) -> Unit)? = null
    private var reportedInkProgress = -1f

    /** Bumped when the marks are replaced, so a report about the marks before is never delivered. */
    private var inkGeneration = 0

    private fun reportInkProgress(progress: Float) {
        if (progress == reportedInkProgress) return
        reportedInkProgress = progress
        val listener = onInkProgress ?: return
        val generation = inkGeneration
        post { if (generation == inkGeneration) listener(progress) }
    }

    private fun marksReplaced() {
        inkGeneration++
        reportedInkProgress = -1f
    }

    /** More visible marks lack an outline than one frame can afford to build. */
    private fun outlinesMissing(marks: List<Stroke>): Boolean {
        var missing = 0
        for (s in marks) {
            if (StrokeRasteriser.needsGeometry(s) && ++missing > OUTLINES_PER_FRAME) return true
        }
        return false
    }

    @Volatile private var outlineRequest: List<Stroke>? = null

    private fun prepareOutlines(marks: List<Stroke>) {
        if (outlineRequest != null) {
            // One at a time; a newer view simply replaces what the running one will check next.
            outlineRequest = marks.toList()
            return
        }
        outlineRequest = marks.toList()
        OUTLINE_EXECUTOR.execute {
            while (true) {
                val wanted = outlineRequest ?: break
                StrokeRasteriser.prepare(wanted) { outlineRequest === wanted && indexWorkEnabled }
                if (outlineRequest === wanted) { outlineRequest = null; break }
            }
            postInvalidateOnAnimation()
        }
    }

    private fun gridCell(grid: NoteGrid, stroke: Stroke): NoteGrid.Cell = cellsIn(grid)(stroke)

    /**
     * Which section each mark belongs to under [grid], remembered per mark object for as long as
     * the grid's layout is the same. Working it out for every mark of the page after each pen-up
     * held the pen for 150-200ms on a ten-thousand-mark notebook.
     */
    private var cellCacheGrid: NoteGrid? = null
    private var cellLocator: NoteGrid.Locator? = null
    private val cellCache = HashMap<String, Pair<Stroke, NoteGrid.Cell>>()

    private fun cellsIn(grid: NoteGrid): (Stroke) -> NoteGrid.Cell {
        val layout = grid.copy(modifiedAt = 0L)
        if (cellCacheGrid != layout) {
            cellCache.clear()
            cellCacheGrid = layout
            cellLocator = grid.locator()
        }
        val locate = cellLocator!!
        return { stroke ->
            cellCache[stroke.id]?.takeIf { it.first === stroke }?.second ?: run {
                val anchor = stroke.points.firstOrNull()
                val cell = if (anchor != null) locate.cellAt(anchor.x, anchor.y) else {
                    val b = noteBounds(stroke)
                    locate.cellAt(b.centerX, b.centerY)
                }
                if (stroke.id != LIVE_ID) {
                    if (cellCache.size > strokes.size * 2 + 256) {
                        val present = strokes.mapTo(HashSet(strokes.size * 2)) { it.id }
                        cellCache.keys.retainAll(present)
                    }
                    cellCache[stroke.id] = stroke to cell
                }
                cell
            }
        }
    }

    private fun gridContent(stroke: Stroke, cell: NoteGrid.Cell): NoteGrid.Content =
        NoteGrid.Content(cell, noteBounds(stroke))

    /**
     * Bounds of a finished mark, worked out once.
     *
     * The note grid is laid out from every mark on the page, after every pen-up and again for
     * the preview as the next stroke starts. Measuring each mark meant walking all of its points
     * each time: on an 8,000-mark notebook that held the pen for 150-180ms per stroke. Marks are
     * immutable and an edit makes a new object, so one answer per object stays right; the object
     * itself is checked, not only its id.
     */
    private val noteBoundsCache = HashMap<String, Pair<Stroke, Box>>()

    private fun noteBounds(stroke: Stroke): Box {
        if (stroke.id == LIVE_ID) return stroke.boundsBox()
        noteBoundsCache[stroke.id]?.let { (held, box) -> if (held === stroke) return box }
        val box = stroke.boundsBox()
        if (noteBoundsCache.size > strokes.size * 2 + 256) {
            val present = strokes.mapTo(HashSet(strokes.size * 2)) { it.id }
            noteBoundsCache.keys.retainAll(present)
        }
        noteBoundsCache[stroke.id] = stroke to box
        return box
    }

    private fun updateNoteGridPreview() {
        if (canvas?.noteGrid == null || tool == Tool.REGION) return
        noteGridPreviewDirty = true
        // Several batched historical samples coalesce into one preview calculation per frame.
        invalidate()
    }

    private var noteGridPreviewVersion = -1L

    private fun refreshNoteGridPreview() {
        if (!noteGridPreviewDirty) return
        noteGridPreviewDirty = false
        val savedGrid = canvas?.noteGrid ?: return
        val circuit = model.circuits[livePage]?.diagram
        val grid = if (savedGrid.manualSections || strokes.any { it.pageIndex == livePage } ||
            circuit?.isEmpty == false) savedGrid else savedGrid.cleared()
        val points = live?.takeIf { it.isNotEmpty() } ?: return
        if (livePage != (slots.firstOrNull()?.index ?: 0)) return
        val cell = liveNoteGridCell ?: grid.cellAt(points.first().x, points.first().y).also { liveNoteGridCell = it }
        val contents = inkSectionsOf(grid, livePage) + circuitGridContents(grid, circuit) + gridContent(liveStroke(points), cell)
        val fit = grid.fitContents(contents, pinnedCell = cell)
        if (fit.grid == grid) {
            noteGridPreview = null
            noteGridPreviewStrokes = null
            noteGridPreviewCircuit = null
            noteGridPreviewBoxes = null
            return
        }
        if (noteGridPreview?.grid == fit.grid && noteGridPreviewVersion == model.version) return
        noteGridPreview = fit
        noteGridPreviewVersion = model.version
        // Only now, with the grid actually moving, is each mark looked at.
        val pageStrokes = strokes.filter { it.pageIndex == livePage }
        val cellOf = cellsIn(grid)
        val shiftedBoxes = ArrayList<Box>(pageStrokes.size)
        noteGridPreviewStrokes = pageStrokes.map { stroke ->
            val (dx, dy) = fit.shiftFor(cellOf(stroke))
            val b = noteBounds(stroke)
            if (dx == 0f && dy == 0f) { shiftedBoxes += b; stroke } else {
                shiftedBoxes += Box(b.left + dx, b.top + dy, b.right + dx, b.bottom + dy)
                stroke.transformed(Matrix().apply { setTranslate(dx, dy) }, stroke.id)
            }
        }
        noteGridPreviewBoxes = shiftedBoxes
        noteGridPreviewCircuit = circuit?.let {
            val locate = grid.locator()
            it.reflowBlocks(circuitBlocks(it)) { anchor -> fit.shiftFor(locate.cellAt(anchor.x, anchor.y)) }
                .takeIf { shifted -> shifted !== it }?.asInk(livePage)
        }
    }

    /** Room to pan into: a canvas can be scrolled past its edge, which is where it grows next. */
    private fun reachBounds(): RectF {
        val b = RectF(docBounds())
        if (slots.getOrNull(currentPage)?.canvasRect != null) {
            val s = currentScale().coerceAtLeast(0.01f)
            b.inset(-(width / s) * CANVAS_REACH_FRACTION, -(height / s) * CANVAS_REACH_FRACTION)
        }
        return b
    }

    // ---- content API ---------------------------------------------------------

    /** Declare the document's pages. Bitmaps arrive later via [setPageBitmap]. */
    fun setPages(dims: List<Pair<Float, Float>>, resetView: Boolean) {
        val keep = slots.toList()
        slots.clear()
        arrangedSinglePage = -1
        dims.forEachIndexed { i, (w, h) ->
            slots.add(PageSlot(i, w, h).also { next ->
                keep.getOrNull(i)?.let { old ->
                    next.bitmap = old.bitmap
                    next.requestedWidthPx = old.requestedWidthPx
                    next.bitmapPresented = old.bitmapPresented
                    if (old.width == w && old.height == h) next.cropRect = old.cropRect
                }
                next.cropEnabled = cropMargins
            })
        }
        applyCanvasToSlots()
        applyPageCrops()
        if (currentPage >= slots.size) currentPage = maxOf(0, slots.size - 1)
        relayout()
        if (resetView) {
            // Music opens on the whole page, centred - never a first frame at its width that then
            // jumps into place.
            if (fitWholePage && layout == PageLayout.SINGLE) fitToScreen() else fitWidth()
        } else { clampTranslation(); syncInverse(); invalidate() }
        reportVisiblePages()
    }

    fun setPageBitmap(index: Int, bitmap: Bitmap?, requestedWidthPx: Int = bitmap?.width ?: 0) {
        if (index == detailPage) detailRequestedFor = null
        val slot=slots.getOrNull(index)
        if(slot==null) {
            bitmap?.takeIf { !it.isRecycled }?.recycle()
            return
        }
        slot.let {
            // A sharper replacement must not make annotations vanish for a frame.
            val presented = slot.bitmapPresented && hasBitmap(index)
            if (slot.bitmap !== bitmap) slot.bitmap?.recycle()
            slot.bitmap = bitmap
            slot.requestedWidthPx = requestedWidthPx
            slot.bitmapPresented = presented && bitmap != null
            // Looking for the margins reads the picture, on the main thread: only when cropping.
            if (bitmap != null && slot.cropRect == null && cropMargins) {
                slot.cropRect = runCatching {
                    detectContentBox(bitmap, slot.width, slot.height)
                }.getOrNull()
                slot.cropEnabled = cropMargins
                if (cropMargins && slot.cropRect != null) relayout()
            }
            invalidate()
        }
    }

    /** Release every large raster owned by a surface that is leaving composition. */
    fun releaseBitmaps() {
        clearDetail()
        slots.forEach { slot -> slot.bitmap?.takeIf { !it.isRecycled }?.recycle();slot.bitmap=null }
        arriving?.shot?.takeIf { !it.isRecycled }?.recycle();arriving=null
        turnAnim?.takeIf { it.owned }?.from?.takeIf { !it.isRecycled }?.recycle();turnAnim=null
        turnShot?.takeIf { !it.isRecycled }?.recycle();turnShot=null
        musicMarkRasters.clear()
        musicMarkPictures.clear()
    }

    fun hasBitmap(index: Int) = slots.getOrNull(index)?.bitmap?.takeIf { !it.isRecycled } != null

    fun bitmapQuality(index: Int): Int = if (hasBitmap(index)) slots[index].requestedWidthPx else 0

    fun releasePageBitmap(index: Int) {
        slots.getOrNull(index)?.let { it.bitmap?.recycle(); it.bitmap = null }
    }

    /** How many pages currently hold a bitmap. */
    fun residentPageCount(): Int = slots.count { it.bitmap != null }

    /** Bytes currently held by rasterised pages. */
    fun residentBitmapBytes(): Long =
        slots.sumOf { (it.bitmap?.byteCount ?: 0).toLong() }

    /**
     * Keep [keep] plus whatever nearby pages fit in [budgetBytes]; free the rest.
     *
     * Retention is by memory rather than by a page count, because page sizes vary enormously and
     * a fixed count either wastes memory on small pages or blows the heap on large ones. Keeping
     * a margin around the viewport is what stops scrolling back one page from re-rendering it.
     */
    fun retainBitmaps(keep: List<Int>, budgetBytes: Long) {
        if (slots.isEmpty()) return
        val keepSet = keep.toHashSet()
        val anchor = keep.minOrNull() ?: currentPage

        // nearest-to-the-viewport first, so distant pages are the ones dropped
        val ordered = slots
            .filter { it.bitmap != null }
            .sortedBy { slot ->
                if (slot.index in keepSet) -1 else kotlin.math.abs(slot.index - anchor)
            }

        var used = 0L
        for (slot in ordered) {
            val size = (slot.bitmap?.byteCount ?: 0).toLong()
            // visible pages are never evicted, whatever the budget says
            if (slot.index in keepSet || used + size <= budgetBytes) {
                used += size
            } else {
                slot.bitmap?.recycle()
                slot.bitmap = null
            }
        }
    }

    fun setLayout(newLayout: PageLayout) {
        if (layout == newLayout) return
        layout = newLayout
        relayout()
        if (fitWholePage && layout == PageLayout.SINGLE) fitToScreen() else fitWidth()
        reportVisiblePages()
    }

    fun goToPage(index: Int) {
        val target = index.coerceIn(0, maxOf(0, slots.size - 1))
        // Show the turn, where the app asks for it: the page on screen now is kept, and slides or
        // fades away as the new one arrives - so which way the music went is never in doubt.
        val carry = swipeCarry ?: 0f
        swipeCarry = null
        if (turnAnimation != TURN_NONE && layout == PageLayout.SINGLE && target != currentPage && isLaidOut && slots.isNotEmpty()) {
            snapshot()?.let { shot ->
                turnAnim = TurnAnim(shot, if (target > currentPage) 1 else -1, carry, System.nanoTime())
            }
        }
        settle?.cancel()
        dragOffset = 0f
        currentPage = target
        syncCurrentDims()
        if (layout == PageLayout.SINGLE) {
            relayout(); if (fitWholePage) fitToScreen() else fitWidth()
        } else {
            // scroll the page into view without changing zoom
            val slot = slots.getOrNull(target) ?: return
            val v = RectF(slot.rect)
            pageToView.mapRect(v)
            pageToView.postTranslate(-(v.left - 8f), -(v.top - 8f))
            clampTranslation(); syncInverse(); invalidate()
        }
        onCurrentPageChanged?.invoke(target)
        reportVisiblePages()
        // The sharp rendering of the page belongs to where it now is, not where the old one was.
        clearDetail()
        scheduleDetail()
    }

    val pageCount: Int get() = slots.size

    /**
     * Scroll by [fraction] of the view's height - positive goes on through the document. For a
     * half-page turn: the lower half of what was showing moves to the top, so the next lines are
     * there before the last ones have gone. Returns false when it could not move (at the end).
     */
    fun scrollByViewFraction(fraction: Float): Boolean {
        val before = FloatArray(9).also { pageToView.getValues(it) }
        pageToView.postTranslate(0f, -height * fraction)
        clampTranslation(); syncInverse(); invalidate()
        reportVisiblePages()
        val after = FloatArray(9).also { pageToView.getValues(it) }
        return kotlin.math.abs(after[5] - before[5]) > 1f
    }

    private var docBoundsCache: RectF? = null

    private fun relayout() {
        if (layout == PageLayout.SINGLE) {
            // A long method book used to rebuild two full lists of page geometry on every turn.
            // Park everything once, then move only the page left and the page arrived at.
            if (arrangedSinglePage !in slots.indices) {
                for (slot in slots) {
                    slot.originX = PageArranger.FAR_AWAY
                    slot.originY = PageArranger.FAR_AWAY
                }
            } else if (arrangedSinglePage != currentPage) {
                slots[arrangedSinglePage].originX = PageArranger.FAR_AWAY
                slots[arrangedSinglePage].originY = PageArranger.FAR_AWAY
            }
            slots.getOrNull(currentPage)?.let {
                it.originX = 0f
                it.originY = 0f
            }
            arrangedSinglePage = currentPage
        } else {
            PageArranger.arrange(slots, layout, currentPage)
            arrangedSinglePage = -1
        }
        docBoundsCache = null
        syncCurrentDims()
    }

    /** RectF.intersects without allocating a RectF for every page on every animation frame. */
    private fun intersects(slot: PageSlot, rect: RectF): Boolean =
        slot.originX < rect.right && slot.originX + slot.visibleWidth > rect.left &&
            slot.originY < rect.bottom && slot.originY + slot.visibleHeight > rect.top

    private fun syncCurrentDims() {
        slots.getOrNull(currentPage)?.let {
            pageWidthPt = it.width
            pageHeightPt = it.height
        }
    }

    /**
     * Overall document extent, cached.
     *
     * This is read during panning and clamping, so on a thousand-page book recomputing it meant
     * unioning a thousand rectangles on every single frame.
     */
    private fun docBounds(): RectF =
        docBoundsCache ?: PageArranger.bounds(slots, layout, currentPage).also { docBoundsCache = it }

    /** Origin of a page in document space. */
    private fun originOf(pageIndex: Int): FloatArray {
        val slot = slots.getOrNull(pageIndex) ?: return floatArrayOf(0f, 0f)
        // subtract the crop so page-local coordinates stay relative to the whole page
        return floatArrayOf(slot.originX - slot.cropLeft, slot.originY - slot.cropTop)
    }

    /** Page under a document-space point, or the nearest one when between pages. */
    private fun pageAtDoc(dx: Float, dy: Float): Int {
        if (slots.isEmpty()) return 0
        slots.firstOrNull { it.contains(dx, dy) }?.let { return it.index }
        return slots.minByOrNull { it.distanceSq(dx, dy) }?.index ?: 0
    }


    /**
     * Track which page the viewport is centred on.
     *
     * This no longer decides what to load - [onDraw] does, from the pages it actually painted.
     * Keeping the page indicator here is fine because being briefly wrong about the page number
     * is cosmetic, whereas being wrong about what to load leaves the screen blank.
     */
    private fun reportVisiblePages() {
        if (slots.isEmpty()) return

        // the page occupying the middle of the screen is "current" for the indicator
        if (layout.isContinuous) {
            val centre = floatArrayOf(width / 2f, height / 2f)
            viewToPage.mapPoints(centre)
            val centred = pageAtDoc(centre[0], centre[1])
            if (centred != currentPage) {
                currentPage = centred
                syncCurrentDims()
                onCurrentPageChanged?.invoke(centred)
            }
        }
    }

    fun setStrokes(list: List<Stroke>) {
        model.setStrokes(list)
        marksReplaced()
        pageIndexDirty = true
        selection.clear()
        invalidate(); onSelectionChanged?.invoke(0)
    }

    /** Another view of the same document changed its marks. */
    internal fun peerMoved() {
        pageIndexDirty = true
        marksReplaced()
        circuitInput.selection?.let { picked ->
            val diagram = model.circuits[picked.page]?.diagram
            val exists = if (picked.component) diagram?.components?.containsKey(picked.id)
                else diagram?.wires?.containsKey(picked.id)
            if (exists != true) clearCircuitSelection()
        }
        if (live != null) updateNoteGridPreview()
        // A selection can name a mark the other view has since erased; it is only ever ids, so
        // it quietly selects nothing rather than anything wrong, but the count on the toolbar
        // should not claim otherwise.
        if (selection.removeAll { id -> strokes.none { it.id == id } }) {
            onSelectionChanged?.invoke(selectionCount())
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        indexWorkEnabled = true
        if (strokes.isNotEmpty() && strokeRegions.isEmpty()) pageIndexDirty = true
        model.attach(this)
        marksStop = com.inkslate.core.Perform.onMarksChanged { postInvalidate() }
        // The song turned to: take over what the last one left on screen.
        handoff?.let { h ->
            handoff = null
            if (android.os.SystemClock.uptimeMillis() - h.at < HANDOFF_MS) { arriving?.shot?.recycle(); arriving = h } else h.shot.recycle()
        }
        handedOff = false
    }

    /**
     * Another song is taking this one's place ([dir] +1 the next, -1 the one before, 0 neither):
     * what is on screen now is kept for it to show until its own page is drawn, then turned away
     * from - so moving through a set looks like turning a page, never a blank flash.
     */
    fun handOff(dir: Int) {
        if (!fitWholePage || width <= 0 || height <= 0 || turnAnimation == TURN_NONE && !hasBitmap(currentPage)) return
        val started = android.os.SystemClock.elapsedRealtime()
        val shot = runCatching {
            // The handoff is an opaque, short-lived screen image. RGB_565 halves its heap cost;
            // allocating another full ARGB screen while the next PDF opens caused avoidable OOMs.
            Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).also { draw(android.graphics.Canvas(it)) }
        }.getOrNull() ?: return
        val took = android.os.SystemClock.elapsedRealtime() - started
        if (took >= 50) com.inkslate.data.EventLog.info(
            "turn", "Captured outgoing song in ${took}ms (${shot.byteCount / 1048576}MB)"
        )
        handoff?.shot?.recycle()
        handoff = Handoff(shot, dir, android.os.SystemClock.uptimeMillis())
        handedOff = true
    }

    /**
     * A finger on a page of music with its tools away. Anywhere on the right half a tap turns on,
     * on the left half back; a swipe drags the page with the finger and, far or quick enough,
     * turns it the way it was pushed. Up and down still moves a page read up close.
     */
    private fun onFingerTurn(e: MotionEvent, action: Int): Boolean {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                settle?.cancel()
                fingerTurn = FingerTurn(e.x, e.y, System.currentTimeMillis())
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val f = fingerTurn ?: return true
                val dx = e.x - f.downX
                val dy = e.y - f.downY
                if (!f.moved && hypot(dx, dy) > tapSlopPx) {
                    f.moved = true
                    f.sideways = abs(dx) > abs(dy)
                    f.lastY = e.y
                }
                if (!f.moved) return true
                if (f.sideways) {
                    dragOffset = dx
                    invalidate()
                } else if (zoomedIn()) {
                    pageToView.postTranslate(0f, e.y - f.lastY)
                    clampTranslation(); syncInverse(); scheduleDetail(); reportVisiblePages(); invalidate()
                }
                f.lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                val f = fingerTurn ?: return true
                fingerTurn = null
                parent?.requestDisallowInterceptTouchEvent(false)
                val (vx, _) = releaseVelocity()
                if (!f.moved) {
                    if (width > 0 && System.currentTimeMillis() - f.at < TAP_TURN_MS) {
                        // The left third back, the right third on, the middle the buttons.
                        val at = e.x / width
                        val side = com.inkslate.core.Perform.TAP_SIDE_SHARE
                        when {
                            at < side -> if (edgeTapTurns) turnBy(-1)
                            at >= 1f - side -> if (edgeTapTurns) turnBy(1)
                            else -> centreTapped(e.y)
                        }
                    }
                    return true
                }
                if (!f.sideways) return true
                val dx = e.x - f.downX
                val far = width * SWIPE_TURN_SHARE
                val dir = when {
                    dx < -far || (vx < -SWIPE_TURN_SPEED && dx < -tapSlopPx) -> 1
                    dx > far || (vx > SWIPE_TURN_SPEED && dx > tapSlopPx) -> -1
                    else -> 0
                }
                if (dir == 0) settleBack() else turnBy(dir)
            }
            MotionEvent.ACTION_CANCEL -> { fingerTurn = null; settleBack() }
        }
        return true
    }

    /** A tap on the middle of the page, passed to the app; false when nothing took it. */
    private fun centreTapped(y: Float): Boolean =
        com.inkslate.core.Perform.centreTap?.invoke(height > 0 && y > height * (1f - com.inkslate.core.Perform.CENTRE_TAP_BOTTOM)) == true

    /** Turn a page (or on to the next song) from a tap or a swipe, carrying on from a drag. */
    private fun turnBy(dir: Int) {
        swipeCarry = dragOffset
        handedOff = false
        com.inkslate.core.Perform.run(
            if (dir > 0) com.inkslate.core.PerformAction.NEXT_PAGE else com.inkslate.core.PerformAction.PREVIOUS_PAGE
        )
        if (swipeCarry != null) {
            // Not a page of this song. Another song has taken over, or there was nowhere to go -
            // then the page goes back to where it belongs.
            swipeCarry = null
            if (handedOff) dragOffset = 0f else postDelayed({ if (!handedOff && fingerTurn == null) settleBack() }, 150)
        }
    }

    /** A page dragged part way and let go goes back where it was. */
    private fun settleBack() {
        settle?.cancel()
        if (dragOffset == 0f) return
        settle = android.animation.ValueAnimator.ofFloat(dragOffset, 0f).apply {
            duration = 180
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { dragOffset = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private val tapSlopPx = 12f * resources.displayMetrics.density

    private val circuitInput = CircuitInput()
    private val circuitInk = mutableMapOf<Int, Pair<CircuitDiagram, List<Stroke>>>()
    private val circuitChrome = Paint(Paint.ANTI_ALIAS_FLAG)
    private val circuitTargetPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var circuitInGutter = false
    private var circuitGestureMode: InputMode? = null
    var circuitTools: Map<InputMode, CircuitTool> = emptyMap()
        set(value) {
            if (value == field) return
            val owner = circuitGestureMode
            val ownerChanged = owner != null && (field[owner] != value[owner] || owner !in value)
            field = value
            if (ownerChanged || value.isEmpty()) cancelCircuitRoute()
            if (value.isEmpty()) clearCircuitSelection()
            invalidate()
        }
    var circuitRouting = CircuitRouting.OCTILINEAR
        set(value) {
            if (field == value) return
            field = value
            circuitInput.changeWireRouting(value)
            invalidate()
        }
    var circuitAccent = Color.BLUE
    var circuitChromeVisible = true
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }
    /** Snap spacing in page points while editing circuits, or null to place freely. */
    var circuitGrid: Float?
        get() = circuitInput.grid
        set(value) {
            if (value == circuitInput.grid) return
            circuitInput.grid = value
            invalidate()
        }
    private val circuitGridDots = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val circuitClip = android.graphics.Rect()
    var onCircuitSelectionChanged: ((CircuitSelection?) -> Unit)? = null
    var onCircuitRouteChanged: ((active: Boolean, canFinish: Boolean) -> Unit)? = null
    var onCircuitPartPlaced: ((InputMode) -> Unit)? = null

    private fun reportCircuitRoute() {
        onCircuitRouteChanged?.invoke(circuitInput.routingWire, circuitInput.canFinishWire)
    }

    fun cancelCircuitRoute(): Boolean {
        val routing = circuitInput.routingWire
        circuitInput.cancel()
        reportCircuitRoute()
        invalidate()
        return routing
    }

    fun finishCircuitRoute() {
        val page = circuitInput.page ?: return
        val current = model.circuits[page]?.diagram ?: CircuitDiagram()
        circuitInput.finishWire(current)?.let { applyCircuitEdit(page, it) }
        reportCircuitRoute()
        invalidate()
    }
    /** Whether parts put down from now on show their reference and value. */
    var circuitLabels: Boolean
        get() = circuitInput.labels
        set(value) { circuitInput.labels = value }

    fun circuitWire(selection: CircuitSelection): com.inkslate.core.CircuitWire? =
        model.circuits[selection.page]?.diagram?.wires?.get(selection.id)

    fun editCircuitWire(selection: CircuitSelection, edit: (com.inkslate.core.CircuitWire) -> com.inkslate.core.CircuitWire) {
        val circuit = model.circuits[selection.page]?.diagram ?: return
        val before = circuit.wires[selection.id] ?: return
        applyCircuitEdit(selection.page, circuit.copy(wires = circuit.wires + (selection.id to edit(before))))
    }

    fun circuitComponent(selection: CircuitSelection): CircuitComponent? =
        model.circuits[selection.page]?.diagram?.components?.get(selection.id)

    fun editCircuitComponent(selection: CircuitSelection, edit: (CircuitComponent) -> CircuitComponent) {
        val circuit = model.circuits[selection.page]?.diagram ?: return
        val before = circuit.components[selection.id] ?: return
        applyCircuitEdit(selection.page, circuit.copy(components = circuit.components + (selection.id to edit(before))))
    }

    /** A copy of the selected part beside it, unwired and with the next free reference; the copy is selected. */
    fun duplicateCircuitComponent(selection: CircuitSelection) {
        val circuit = model.circuits[selection.page]?.diagram ?: return
        val part = circuit.components[selection.id] ?: return
        val step = 2 * (circuitGrid ?: 8f)
        val id = java.util.UUID.randomUUID().toString()
        val copy = part.copy(
            position = CircuitPoint(part.position.x + step, part.position.y + step),
            reference = if (part.kind.referencePrefix != null && part.reference.isNotBlank())
                circuit.nextReference(part.kind) else part.reference
        )
        applyCircuitEdit(selection.page, circuit.copy(components = circuit.components + (id to copy)))
        val picked = CircuitSelection(selection.page, id, true)
        circuitInput.select(picked)
        onCircuitSelectionChanged?.invoke(picked)
        invalidate()
    }

    fun deleteCircuitSelection(selection: CircuitSelection) {
        val circuit = model.circuits[selection.page]?.diagram ?: return
        val edited = if (selection.component) circuit.withoutComponent(selection.id)
            else circuit.withoutWire(selection.id)
        clearCircuitSelection()
        applyCircuitEdit(selection.page, edited)
    }

    private fun clearCircuitSelection() {
        circuitInput.clearSelection()
        onCircuitSelectionChanged?.invoke(null)
        invalidate()
    }

    private fun applyCircuitEdit(page: Int, after: CircuitDiagram) {
        val before = model.circuits[page]?.diagram ?: CircuitDiagram()
        if (before == after) return
        model.setCircuit(page, after)
        growCanvasForAll(circuitInkOn(page))
        pushOp(Op(emptyList(), emptyList(), circuit = InkModel.CircuitEdit(page, before, after)))
        changed()
    }

    private fun circuitInkOn(page: Int): List<Stroke> {
        val diagram = model.circuits[page]?.diagram ?: run { circuitInk.remove(page); return emptyList() }
        circuitInk[page]?.takeIf { it.first === diagram }?.let { return it.second }
        return diagram.asInk(page).also { circuitInk[page] = diagram to it }
    }

    /** Faint dots on the snap grid, over the part of the page in view, thinned out when zoomed far out. */
    private fun drawCircuitGrid(canvas: Canvas, page: Int) {
        val pitch = circuitGrid ?: return
        val paper = paperOf(page) ?: return
        if (!canvas.getClipBounds(circuitClip)) return
        val scale = currentScale().coerceAtLeast(.01f)
        var step = pitch
        while (step * scale < 10f * resources.displayMetrics.density) step *= 2
        val left = maxOf(paper.left, circuitClip.left.toFloat())
        val top = maxOf(paper.top, circuitClip.top.toFloat())
        val right = minOf(paper.right, circuitClip.right.toFloat())
        val bottom = minOf(paper.bottom, circuitClip.bottom.toFloat())
        if (left >= right || top >= bottom) return
        val firstX = kotlin.math.ceil(left / step) * step
        val firstY = kotlin.math.ceil(top / step) * step
        val columns = ((right - firstX) / step).toInt() + 1
        val rows = ((bottom - firstY) / step).toInt() + 1
        if (columns <= 0 || rows <= 0 || columns.toLong() * rows > 40_000) return
        val points = FloatArray(columns * rows * 2)
        var i = 0
        for (row in 0 until rows) for (column in 0 until columns) {
            points[i++] = firstX + column * step
            points[i++] = firstY + row * step
        }
        circuitGridDots.color = (circuitAccent and 0x00ffffff) or 0x55000000
        circuitGridDots.strokeWidth = 2f * resources.displayMetrics.density / scale
        canvas.drawPoints(points, circuitGridDots)
    }

    /** The part a circuit symbol or label stroke belongs to. Part ids never hold colons. */
    private fun symbolOwner(id: String): String? = when {
        id.startsWith("circuit:symbol:") -> id.removePrefix("circuit:symbol:").substringBefore(':')
        id.startsWith("circuit:label:") -> id.removePrefix("circuit:label:")
        else -> null
    }

    private fun drawCircuit(canvas: Canvas, page: Int) {
        val building = circuitTools.isNotEmpty() && (circuitChromeVisible || circuitInput.routingWire)
        if (building) drawCircuitGrid(canvas, page)
        val preview = circuitInput.preview?.takeIf { circuitInput.page == page }
            ?: circuitPickPreview?.takeIf { circuitPickPage == page }
        val diagram = preview ?: model.circuits[page]?.diagram ?: CircuitDiagram().takeIf { circuitInput.page == page } ?: return
        val selection = circuitInput.selection?.takeIf { building && it.page == page }
        val net = selection?.takeUnless { it.component }?.let { diagram.netOf(it.id) }
        val picked = circuitPick?.takeIf { circuitPickPage == page }
        val selectedWires = net?.wires.orEmpty() + picked?.wires.orEmpty()
        val selectedSymbols = setOfNotNull(selection?.takeIf { it.component }?.id) + picked?.components.orEmpty()
        val ink = preview?.asInk(page) ?: noteGridPreviewCircuit?.takeIf { livePage == page } ?: circuitInkOn(page)
        for (stroke in ink) {
            val selected = (stroke.id.startsWith("circuit:wire:") &&
                stroke.id.removePrefix("circuit:wire:").substringAfter(':') in selectedWires) ||
                (stroke.id.startsWith("circuit:label:wire:") && stroke.id.removePrefix("circuit:label:wire:") in selectedWires) ||
                (selectedSymbols.isNotEmpty() && symbolOwner(stroke.id) in selectedSymbols)
            StrokeRasteriser.draw(canvas, if (selected) stroke.copy(color = circuitAccent) else stroke)
        }
        if (!building) return
        val radius = 3f * resources.displayMetrics.density / currentScale().coerceAtLeast(.01f)
        circuitChrome.color = circuitAccent
        circuitChrome.style = Paint.Style.STROKE
        circuitChrome.strokeWidth = radius / 2f
        if (circuitTools.values.any { it == CircuitTool.Wire || it == CircuitTool.Build }) {
            for (component in diagram.components.values) {
                for (index in component.kind.pins.indices) {
                    component.pin(index)?.let { canvas.drawCircle(it.x, it.y, radius, circuitChrome) }
                }
            }
        }
        if (circuitInput.page == page) circuitInput.lastWaypoint?.let {
            canvas.drawCircle(it.x, it.y, radius * 1.8f, circuitChrome)
        }
        circuitChrome.style = Paint.Style.FILL
        for (terminal in net?.terminals.orEmpty()) {
            diagram.position(terminal)?.let { canvas.drawCircle(it.x, it.y, radius, circuitChrome) }
        }
        circuitChrome.style = Paint.Style.STROKE
        val wireId = selection?.takeUnless { it.component }?.id
        if (wireId != null) {
            val path = diagram.route(wireId)
            for ((index, at) in path.withIndex()) {
                if (index == 0 || index == path.lastIndex) canvas.drawCircle(at.x, at.y, radius * 1.5f, circuitChrome)
                else canvas.drawRect(at.x - radius, at.y - radius, at.x + radius, at.y + radius, circuitChrome)
            }
        }
        circuitInput.snapTarget?.takeIf { circuitInput.page == page }?.let { target ->
            val point = target.point
            canvas.drawCircle(point.x, point.y, radius * 2f, circuitChrome)
            circuitTargetPaint.textSize = radius * 3.8f
            val textWidth = circuitTargetPaint.measureText(target.label)
            val left = point.x + radius * 3f
            val baseline = point.y - radius * 2f
            circuitTargetPaint.color = circuitAccent
            canvas.drawRoundRect(left - radius, baseline + circuitTargetPaint.ascent() - radius,
                left + textWidth + radius, baseline + circuitTargetPaint.descent() + radius,
                radius, radius, circuitTargetPaint)
            circuitTargetPaint.color = if (Color.luminance(circuitAccent) < .36f) Color.WHITE else Color.BLACK
            canvas.drawText(target.label, left, baseline, circuitTargetPaint)
        }
    }

    private fun circuitTouch(event: MotionEvent, mode: InputMode?): Boolean {
        val action = event.actionMasked
        if (event.pointerCount > 1 || action == MotionEvent.ACTION_CANCEL) {
            val owned = circuitInput.isPressed || circuitInGutter
            circuitInGutter = false
            if (owned) {
                circuitInput.cancelPress()
                setDropToDelete(false)
            }
            if (owned) invalidate()
            return owned && action == MotionEvent.ACTION_CANCEL
        }
        if (action == MotionEvent.ACTION_DOWN) {
            val profile = mode ?: return false
            val chosen = circuitTools[profile] ?: return false
            if (slots.isEmpty() || gridControlAt(event.x, event.y, grips = false) != null) return false
            if (circuitGestureMode != profile) cancelCircuitRoute()
            circuitGestureMode = profile
            toDoc(event.x, event.y)
            val page = pageAtDoc(tmpPts[0], tmpPts[1])
            val point = circuitPoint(page, event.x, event.y)
            circuitInGutter = paperOf(page)?.contains(point.x, point.y) != true
            if (circuitInGutter) return true
            val radius = circuitTouchRadius()
            // Only a circuit contact changes the active profile. A non-circuit finger can still pan.
            if (autoSwitchInput) {
                if (profile == InputMode.TOUCH && touchConfig.tool == Tool.PAN) {
                    activeMode = profile
                    onInputModeChanged?.invoke(profile)
                } else switchInputMode(profile)
            }
            clearSelection()
            clearBoxSelection()
            val pen = configFor(profile)
            circuitInput.color = pen.color
            circuitInput.width = com.inkslate.core.circuitWidthFor(pen.strokeWidth)
            circuitInput.down(page, model.circuits[page]?.diagram ?: CircuitDiagram(), point, radius, chosen, circuitRouting)
            onCircuitSelectionChanged?.invoke(circuitInput.selection)
            reportCircuitRoute()
            parent?.requestDisallowInterceptTouchEvent(true)
        } else {
            if (circuitInGutter) {
                if (action == MotionEvent.ACTION_UP) circuitInGutter = false
                return true
            }
            if (!circuitInput.isPressed) return false
            val page = circuitInput.page ?: return false
            val point = circuitPoint(page, event.x, event.y)
            // A part carried over the toolbar is deleted when let go there, like a dropped selection.
            val carried = circuitInput.carriedPart
            val overBar = carried != null && overToolbar(event.x, event.y)
            if (action == MotionEvent.ACTION_MOVE) {
                setDropToDelete(overBar)
                if (!overBar) circuitInput.move(point)
            }
            if (action == MotionEvent.ACTION_UP) {
                setDropToDelete(false)
                val current = model.circuits[page]?.diagram ?: CircuitDiagram()
                if (overBar && carried != null) {
                    val placing = circuitInput.placing
                    circuitInput.cancel()
                    circuitInput.clearSelection()
                    if (!placing) applyCircuitEdit(page, current.withoutComponent(carried))
                } else {
                    val placing = circuitInput.placing
                    val result = circuitInput.up(point, current)
                    if (result != null) {
                        applyCircuitEdit(page, result)
                        if (placing) circuitGestureMode?.let { onCircuitPartPlaced?.invoke(it) }
                    }
                }
                onCircuitSelectionChanged?.invoke(circuitInput.selection)
                reportCircuitRoute()
            }
        }
        invalidate()
        return true
    }

    private fun circuitTouchRadius(): Float = (tapSlopPx / currentScale().coerceAtLeast(.01f))
        .coerceAtMost(maxOf(12f, (circuitGrid ?: 0f) * 1.5f))

    private fun circuitPoint(page: Int, x: Float, y: Float): CircuitPoint {
        toDoc(x, y)
        val origin = originOf(page)
        return CircuitPoint(tmpPts[0] - origin[0], tmpPts[1] - origin[1])
    }

    fun strokesSnapshot(): List<Stroke> = ArrayList(strokes)
    fun isEmpty(): Boolean = model.isEmpty()
    fun canUndo() = undoStack.isNotEmpty()
    fun canRedo() = redoStack.isNotEmpty()
    fun selectionCount() = selection.size + (circuitPick?.size ?: 0)

    // ---- circuit parts in the selection ----------------------------------------

    /** Circuit parts and wires selected with the select tool, all on [circuitPickPage]. */
    private var circuitPick: com.inkslate.core.CircuitPick? = null
    private var circuitPickPage = -1
    /** The picked page's circuit as a drag found it, so the drag can be undone or put back. */
    private var circuitAtGrab: CircuitDiagram? = null
    /** A drag is view-only until release, so another pane or autosave never sees half a move. */
    private var circuitPickPreview: CircuitDiagram? = null

    private fun hasSelection() = selection.isNotEmpty() || circuitPick != null

    private fun pickCircuit(page: Int, pick: com.inkslate.core.CircuitPick?) {
        circuitPick = pick?.takeUnless { it.isEmpty }
        circuitPickPage = if (circuitPick == null) -1 else page
    }

    private fun pickedDiagram(): CircuitDiagram? =
        circuitPick?.let { model.circuits[circuitPickPage]?.diagram }

    /** Change the picked page's circuit as one undo step, or as part of the step just recorded. */
    private fun commitCircuit(page: Int, before: CircuitDiagram, after: CircuitDiagram, joinLast: Boolean) {
        if (before == after) return
        if (model.circuits[page]?.diagram != after) model.setCircuit(page, after)
        growCanvasForAll(circuitInkOn(page))
        mergingSelectionEdit = joinLast
        try { pushOp(Op(emptyList(), emptyList(), circuit = InkModel.CircuitEdit(page, before, after))) }
        finally { mergingSelectionEdit = false }
    }

    /** Removes the picked circuit objects; [joinLast] folds it into the step just recorded. */
    private fun deletePickedCircuit(joinLast: Boolean) {
        val pick = circuitPick ?: return
        val page = circuitPickPage
        val before = model.circuits[page]?.diagram ?: return
        pickCircuit(-1, null)
        commitCircuit(page, before, before.without(pick), joinLast)
    }

    /** Where a press lands on a circuit object, for the select tool. */
    private fun circuitAt(page: Int, x: Float, y: Float): com.inkslate.core.CircuitPick? =
        model.circuits[page]?.diagram?.pickAt(CircuitPoint(x, y), tapSlopPx / currentScale().coerceAtLeast(.01f))

    private fun ringHolds(ring: List<Float>, x: Float, y: Float): Boolean {
        var inside = false
        var j = ring.size - 2
        for (i in ring.indices step 2) {
            val xi = ring[i]; val yi = ring[i + 1]; val xj = ring[j]; val yj = ring[j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
    fun selectedStrokes(): List<Stroke> = strokes.filter { it.id in selection }

    /** A transferred selection keeps its channel even when the next pen contact resolves a filter. */
    private fun selectedLayer(): Int {
        val masks = selectedStrokes().map { AnnotationLayers.normalise(it.layerMask) }.distinct()
        val only = masks.singleOrNull()
        return if (only != null && Integer.bitCount(only) == 1) only
            else AnnotationLayers.recordingLayer(liveLayerMask)
    }

    private fun now() = System.currentTimeMillis()

    /**
     * The very objects an edit added or removed. A value set hashed every point of every mark on
     * the page to find them; the history holds the objects themselves.
     */
    private fun removeMarks(marks: List<Stroke>) {
        if (marks.isEmpty()) return
        val wanted = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Stroke, Boolean>(marks.size * 2))
            .apply { addAll(marks) }
        val before = strokes.size
        strokes.removeAll(wanted)
        // A mark another device sent back as an equal copy is not the same object; those few
        // are found the old way.
        if (before - strokes.size < wanted.size) {
            val ids = marks.mapTo(HashSet()) { it.id }
            val leftover = marks.toSet()
            strokes.removeAll { it.id in ids && it in leftover }
        }
    }

    fun undo() {
        if (circuitInput.undoWireCorner()) {
            reportCircuitRoute()
            invalidate()
            return
        }
        abandonGridPreview()
        val op = undoStack.removeLastOrNull() ?: return
        removeMarks(op.added); strokes.addAll(op.removed)
        op.circuit?.let { model.setCircuit(it.page, it.before); clearCircuitSelection() }
        op.canvasBefore?.let(::restoreGridCanvas)
        redoStack.add(op); clearSelection(); changed()
    }

    fun redo() {
        abandonGridPreview()
        val op = redoStack.removeLastOrNull() ?: return
        removeMarks(op.removed); strokes.addAll(op.added)
        op.circuit?.let { model.setCircuit(it.page, it.after); clearCircuitSelection() }
        op.canvasAfter?.let(::restoreGridCanvas)
        undoStack.add(op); clearSelection(); changed()
    }

    fun clearPage() {
        removeFromLayer(strokes.filter { it.pageIndex == currentPage }, recordLayerMask)
        clearSelection(); changed()
    }

    fun clearSelection() {
        endSelectionSession()
        if (selection.isEmpty() && circuitPick == null) return
        selection.clear(); pickCircuit(-1, null); onSelectionChanged?.invoke(0); invalidate()
    }

    fun selectAll() {
        liveLayerMask = AnnotationLayers.recordingLayer(recordLayerMask)
        selection.clear()
        strokes.filter { (AnnotationLayers.normalise(it.layerMask) and liveLayerMask) != 0 }
            .forEach { selection.add(it.id) }
        pickCircuit(currentPage, model.circuits[currentPage]?.diagram?.pickWhere { true })
        onSelectionChanged?.invoke(selectionCount()); invalidate()
    }

    /**
     * Delete the selection as part of the step its moves already made, so one Undo brings it
     * back to where it was before it was selected - not to wherever it was dropped last.
     */
    private fun deleteSelectionInSession(grabbed: List<Stroke>) {
        if (!hasSelection()) return
        val ids = grabbed.mapTo(HashSet()) { it.id }
        val joinSession = selectionSessionOp != null && undoStack.lastOrNull() === selectionSessionOp &&
            selectionSessionIds == ids
        val depth = undoStack.size
        mergingSelectionEdit = joinSession
        try { if (selection.isNotEmpty()) removeFromLayer(selectedStrokes(), selectedLayer()) } finally { mergingSelectionEdit = false }
        deletePickedCircuit(joinLast = joinSession || (undoStack.size > depth))
        clearSelection(); changed()
    }

    fun deleteSelection() {
        if (!hasSelection()) return
        val depth = undoStack.size
        if (selection.isNotEmpty()) removeFromLayer(selectedStrokes(), selectedLayer())
        deletePickedCircuit(joinLast = undoStack.size > depth)
        clearSelection(); changed()
    }

    /** Shared legacy objects keep their id and geometry in the untouched layers. */
    private fun removeFromLayer(targets: List<Stroke>, layer: Int) {
        val targetIds = targets.mapTo(HashSet()) { it.id }
        val channel = AnnotationLayers.recordingLayer(layer)
        val removed = ArrayList<Stroke>(); val added = ArrayList<Stroke>()
        for (index in strokes.indices.reversed()) {
            val stroke = strokes[index]
            if (stroke.id !in targetIds || (AnnotationLayers.normalise(stroke.layerMask) and channel) == 0) continue
            removed += stroke
            val remaining = AnnotationLayers.withoutLayer(stroke.layerMask, channel)
            if (remaining == 0) strokes.removeAt(index) else {
                val retained = stroke.copy(layerMask = remaining, updatedUtc = maxOf(now(), stroke.updatedUtc + 1L))
                strokes[index] = retained
                added += retained
            }
        }
        if (removed.isNotEmpty()) pushOp(Op(added, removed))
    }

    fun duplicateSelection() {
        if (!hasSelection()) return
        if (selection.isEmpty()) {
            val page = circuitPickPage
            val before = pickedDiagram() ?: return
            val (after, copied) = before.withPasted(before.extract(circuitPick!!), 14f, 14f) { java.util.UUID.randomUUID().toString() }
            commitCircuit(page, before, after, joinLast = false)
            pickCircuit(page, copied)
            onSelectionChanged?.invoke(selectionCount()); changed()
            return
        }
        val m = Matrix().apply { setTranslate(14f, 14f) }
        val targetLayer = selectedLayer()
        val copies = Stamps.regroup(
            selectedStrokes().map { it.transformed(m, ids.next()).copy(
                layerMask = targetLayer, updatedUtc = now()) }
        ) { ids.next() }
        strokes.addAll(copies)
        growCanvasForAll(copies)
        pushOp(Op(copies, emptyList()))
        selection.clear(); copies.forEach { selection.add(it.id) }
        circuitPick?.let { pick ->
            val page = circuitPickPage
            val before = pickedDiagram() ?: return@let
            val (after, copied) = before.withPasted(before.extract(pick), 14f, 14f) { java.util.UUID.randomUUID().toString() }
            commitCircuit(page, before, after, joinLast = true)
            pickCircuit(page, copied)
        }
        onSelectionChanged?.invoke(selectionCount()); changed()
    }

    fun transferSelectionLayer(target: Int, copy: Boolean) {
        val edit = com.inkslate.core.SelectionLayers.transfer(selectedStrokes(), selectedLayer(), target,
            copy, now()) { ids.next() }
        if (edit.added.isEmpty() && edit.removed.isEmpty()) return
        replaceStrokes(edit.removed, edit.added)
        selection.clear(); edit.selected.forEach { selection.add(it.id) }
        liveLayerMask = AnnotationLayers.recordingLayer(target)
        pushOp(Op(edit.added, edit.removed))
        onSelectionChanged?.invoke(selectionCount()); changed()
    }

    /** Direct properties belong to the selected object, including a stamp's stored settings. */
    fun restyleSelectedAppearance(color: Int?, width: Float?) {
        val before = selectedStrokes()
        if (before.isEmpty()) return
        val channel = selectedLayer()
        val untouched = before.mapNotNull { s ->
            val remaining = AnnotationLayers.withoutLayer(s.layerMask, channel)
            if (remaining == 0) null else s.copy(layerMask = remaining, updatedUtc = maxOf(now(), s.updatedUtc + 1))
        }
        val editable = before.map { s ->
            s.copy(id = if (AnnotationLayers.withoutLayer(s.layerMask, channel) != 0) ids.next() else s.id,
                layerMask = channel)
        }.let { if (untouched.isEmpty()) it else Stamps.regroup(it) { ids.next() } }
        val after = com.inkslate.core.SelectionAppearance.restyle(editable, color, width, now()) { ids.next() }
        replaceStrokes(before, untouched + after)
        selection.clear(); after.forEach { selection.add(it.id) }
        growCanvasForAll(after)
        pushOp(Op(untouched + after, before))
        onSelectionChanged?.invoke(selectionCount()); changed()
    }

    /** Restyle everything currently selected, as one undo step. */
    fun restyleSelection(
        newColor: Int? = null, newWidth: Float? = null, newOpacity: Float? = null,
        newDash: DashStyle? = null, newFill: FillStyle? = null, newFillColor: Int? = null,
        newBrush: BrushType? = null
    ) {
        if (selection.isEmpty()) return
        val before = selectedStrokes()
        val after = before.map {
            it.copy(
                color = newColor ?: it.color,
                baseWidth = newWidth ?: it.baseWidth,
                opacity = newOpacity ?: it.opacity,
                dash = newDash ?: it.dash,
                fill = newFill ?: it.fill,
                fillColor = newFillColor ?: it.fillColor,
                brush = if (it.isFreehand) (newBrush?.stored ?: it.brush) else it.brush,
                roundMarker = if (it.isFreehand && newBrush != null) newBrush.isHighlighter else it.roundMarker,
                updatedUtc = now()
            )
        }
        strokes.removeAll(before.toSet()); strokes.addAll(after)
        growCanvasForAll(after)
        pushOp(Op(after, before)); changed()
    }

    /** True when the selection is exactly one picture, which is the only thing worth cropping. */
    fun croppableSelection(): Boolean {
        val sel = selectedStrokes()
        return sel.size == 1 && sel[0].kind == StrokeKind.IMAGE && sel[0].imageId != null
    }

    fun isCropping(): Boolean = cropTargetId != null

    /**
     * Enters crop mode on the selected picture. Returns false when there is nothing to crop.
     */
    fun beginCrop(): Boolean {
        val s = selectedStrokes().singleOrNull() ?: return false
        if (s.kind != StrokeKind.IMAGE || s.imageId == null) return false

        val shown = s.rectOf()
        // Work back from the visible rectangle to where the whole picture would sit. The stroke
        // shows the sub-rect [cropLeft..cropRight] of it, so the full frame is that much larger.
        val fw = (s.cropRight - s.cropLeft).coerceAtLeast(0.001f)
        val fh = (s.cropBottom - s.cropTop).coerceAtLeast(0.001f)
        val fullW = shown.width() / fw
        val fullH = shown.height() / fh
        val left = shown.left - s.cropLeft * fullW
        val top = shown.top - s.cropTop * fullH
        cropFull.set(left, top, left + fullW, top + fullH)
        cropRect.set(shown)
        cropTargetId = s.id
        cropGrab = 0
        onCropModeChanged?.invoke(true)
        invalidate()
        return true
    }

    fun cancelCrop() {
        if (cropTargetId == null) return
        cropTargetId = null
        cropGrab = 0
        onCropModeChanged?.invoke(false)
        invalidate()
    }

    /** Widens the crop back out to the whole picture, without leaving crop mode. */
    fun resetCrop() {
        if (cropTargetId == null) return
        cropRect.set(cropFull)
        invalidate()
    }

    /**
     * Commits the crop as one undo step. The stroke keeps the position and scale it has on
     * screen: the kept rectangle becomes its new frame, so the picture does not jump or resize.
     */
    fun applyCrop() {
        val id = cropTargetId ?: return
        val before = strokes.firstOrNull { it.id == id }
        if (before == null) { cancelCrop(); return }

        val w = cropFull.width()
        val h = cropFull.height()
        if (w <= 0f || h <= 0f) { cancelCrop(); return }

        // The kept rectangle as fractions of the whole picture. Clamped, because a handle can be
        // dragged past the edge and a crop outside the source is meaningless.
        val l = ((cropRect.left - cropFull.left) / w).coerceIn(0f, 1f)
        val t = ((cropRect.top - cropFull.top) / h).coerceIn(0f, 1f)
        val r = ((cropRect.right - cropFull.left) / w).coerceIn(0f, 1f)
        val b = ((cropRect.bottom - cropFull.top) / h).coerceIn(0f, 1f)
        if (r - l < 0.01f || b - t < 0.01f) { cancelCrop(); return }

        val after = before.copy(
            points = listOf(
                InkPoint(cropRect.left, cropRect.top, 1f),
                InkPoint(cropRect.right, cropRect.bottom, 1f)
            ),
            cropLeft = l, cropTop = t, cropRight = r, cropBottom = b,
            updatedUtc = now()
        )
        strokes.remove(before); strokes.add(after)
        growCanvasForAll(listOf(after))
        pushOp(Op(listOf(after), listOf(before)))
        cropTargetId = null
        cropGrab = 0
        onCropModeChanged?.invoke(false)
        changed()
    }

    /** Handle radius on screen. Comfortable for a fingertip without hiding the corner. */
    private val cropHandleRadius get() = 9f * resources.displayMetrics.density

    /** The four corners of [r], clockwise from top-left. */
    private fun cropCornersOf(r: RectF): List<FloatArray> = listOf(
        floatArrayOf(r.left, r.top), floatArrayOf(r.right, r.top),
        floatArrayOf(r.right, r.bottom), floatArrayOf(r.left, r.bottom)
    )

    /**
     * What is under a touch at page point [px], [py]: a corner (1..4), the rectangle itself (5),
     * or nothing (0). The tolerance is converted from screen to page points, so a handle stays
     * the same size under the finger however far the page is zoomed.
     */
    private fun cropHandleAt(px: Float, py: Float): Int {
        val tol = cropHandleRadius * 1.6f / currentScale().coerceAtLeast(0.01f)
        cropCornersOf(cropRect).forEachIndexed { i, c ->
            if (abs(px - c[0]) <= tol && abs(py - c[1]) <= tol) return i + 1
        }
        return if (cropRect.contains(px, py)) 5 else 0
    }

    /** Moves whatever [cropGrab] took hold of to the page point [px], [py]. */
    private fun dragCrop(px: Float, py: Float) {
        // A crop narrower than this is almost certainly a slip, and one of zero width would
        // render as nothing at all.
        val min = 8f
        when (cropGrab) {
            1 -> { cropRect.left = px.coerceIn(cropFull.left, cropRect.right - min)
                   cropRect.top = py.coerceIn(cropFull.top, cropRect.bottom - min) }
            2 -> { cropRect.right = px.coerceIn(cropRect.left + min, cropFull.right)
                   cropRect.top = py.coerceIn(cropFull.top, cropRect.bottom - min) }
            3 -> { cropRect.right = px.coerceIn(cropRect.left + min, cropFull.right)
                   cropRect.bottom = py.coerceIn(cropRect.top + min, cropFull.bottom) }
            4 -> { cropRect.left = px.coerceIn(cropFull.left, cropRect.right - min)
                   cropRect.bottom = py.coerceIn(cropRect.top + min, cropFull.bottom) }
            5 -> {
                // Moving the whole rectangle: it slides within the picture and stops at the
                // edges rather than being allowed to leave it and crop nothing.
                var dx = px - cropGrabAt[0]
                var dy = py - cropGrabAt[1]
                dx = dx.coerceIn(cropFull.left - cropRect.left, cropFull.right - cropRect.right)
                dy = dy.coerceIn(cropFull.top - cropRect.top, cropFull.bottom - cropRect.bottom)
                cropRect.offset(dx, dy)
                cropGrabAt[0] = px; cropGrabAt[1] = py
            }
        }
    }

    fun bringSelectionToFront() {
        if (selection.isEmpty()) return
        val sel = selectedStrokes()
        strokes.removeAll(sel.toSet()); strokes.addAll(sel); changed()
    }

    fun sendSelectionToBack() {
        if (selection.isEmpty()) return
        val sel = selectedStrokes()
        strokes.removeAll(sel.toSet()); strokes.addAll(0, sel); changed()
    }

    // ---- text being typed ----------------------------------------------------

    /**
     * The mark whose text is open in a box over the page, which is not drawn while it is.
     *
     * The words are shown live in the box itself; drawing the old ones underneath would put two
     * versions of the same sentence on top of each other.
     */
    var editingTextId: String? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** The part of [page] that shows, in its own points: where a new text box may go. */
    fun paperOf(page: Int): Box? {
        val slot = slots.getOrNull(page) ?: return null
        if (canvas?.isUnbounded == true) {
            val o = originOf(page)
            val seen = RectF(0f, 0f, width.toFloat(), height.toFloat()).also { viewToPage.mapRect(it) }
            return Box(seen.left - o[0], seen.top - o[1], seen.right - o[0], seen.bottom - o[1])
        }
        return Box(slot.cropLeft, slot.cropTop, slot.cropLeft + slot.visibleWidth, slot.cropTop + slot.visibleHeight)
    }

    /** A point on [page] as a place in this view. */
    fun pageToScreen(page: Int, x: Float, y: Float): PointF {
        val o = originOf(page)
        val at = floatArrayOf(x + o[0], y + o[1])
        pageToView.mapPoints(at)
        return PointF(at[0], at[1])
    }

    fun screenScale(): Float = currentScale()

    /** Slide the page up or down, if need be, until a line from [top] to [bottom] can be seen. */
    fun reveal(top: Float, bottom: Float) {
        val margin = 20f * resources.displayMetrics.density
        // Tabs and the document's buttons lie over the top of the page.
        val head = 64f * resources.displayMetrics.density
        val dy = when {
            bottom > height - margin -> height - margin - bottom
            top < head -> (head - top).coerceAtMost((height - margin - bottom).coerceAtLeast(0f))
            else -> 0f
        }
        if (abs(dy) < 1f) return
        pageToView.postTranslate(0f, dy)
        syncInverse(); invalidate()
        onTransformChanged?.invoke(); reportVisiblePages(); scheduleDetail()
    }

    /**
     * Put finished text on the page as one undo step: new, changed, or gone if it was emptied.
     *
     * [next] is on the page it was typed on, and is moved to another if that is where its box was
     * dragged. Returns what was placed, or null if there is nothing to show for it.
     */
    fun finishText(existing: Stroke?, next: Stroke): Stroke? {
        editingTextId = null
        if (next.text.isNullOrBlank()) {
            if (existing != null) deleteStroke(existing)
            return null
        }
        if (next === existing) return existing
        val placed = settledText(next)
        if (existing != null) {
            // Rubbed out meanwhile, here or on another device: typing in it is wanting it back.
            val i = strokes.indexOfFirst { it.id == existing.id }
            val was = strokes.getOrNull(i)
            if (i >= 0) strokes[i] = placed else strokes.add(placed)
            growCanvasForAll(listOf(placed))
            pushOp(Op(listOf(placed), listOfNotNull(was)))
            changed()
            return placed
        }
        val at = placed.points.first()
        val added = placed.copy(
            id = ids.next(), opacity = opacity, layerMask = writeLayerMask(placed.pageIndex, at.x, at.y)
        )
        strokes.add(added)
        growCanvasForAll(listOf(added))
        pushOp(Op(listOf(added), emptyList()))
        changed()
        return added
    }

    private fun settledText(s: Stroke): Stroke {
        if (canvas != null || slots.isEmpty()) return s
        val from = originOf(s.pageIndex)
        val landing = com.inkslate.core.PageDrop.landing(s.frameBox().offset(from[0], from[1]), landingPages()) ?: return s
        val to = originOf(landing.page)
        val dx = from[0] - to[0] + landing.dx
        val dy = from[1] - to[1] + landing.dy
        if (landing.page == s.pageIndex && dx == 0f && dy == 0f) return s
        return s.copy(points = s.points.map { it.copy(x = it.x + dx, y = it.y + dy) }, pageIndex = landing.page)
    }

    private fun landingPages(): List<Pair<Int, Box>> =
        com.inkslate.core.PageArranger.drawRange(slots.size, layout, currentPage)
            .map { slots[it] }
            .map { it.index to Box(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom) }

    /** Flash a set of rectangles on a page, to show where a search result sits. */
    fun flashHighlight(page: Int, rects: List<RectF>) {
        highlightPage = page
        highlightRects = rects
        invalidate()
        // fades on its own: a marker that stays put becomes indistinguishable from real ink
        postDelayed({ clearHighlight() }, 4000L)
    }

    fun clearHighlight() {
        if (highlightRects.isEmpty()) return
        highlightRects = emptyList()
        highlightPage = -1
        invalidate()
    }

    /** Place a captured image on [page], at [rect] in that page's coordinates. */
    fun addImage(page: Int, rect: RectF, imageId: String) {
        val s = Stroke(
            id = ids.next(), kind = StrokeKind.IMAGE, color = Color.BLACK, baseWidth = 1f,
            points = listOf(
                InkPoint(rect.left, rect.top, 1f),
                InkPoint(rect.right, rect.bottom, 1f)
            ),
            imageId = imageId, pageIndex = page, opacity = 1f,
            layerMask = writeLayerMask(page, rect.centerX(), rect.centerY()),
            updatedUtc = System.currentTimeMillis()
        )
        strokes.add(s)
        pushOp(Op(listOf(s), emptyList()))
        selection.clear(); selection.add(s.id)
        tool = Tool.SELECT
        onSelectionChanged?.invoke(1)
        changed()
    }

    /**
     * Render an area of the document exactly as it appears, for region capture.
     * Uses the same draw path as the screen, so what is captured is what was seen.
     */
    fun captureRegion(page: Int, rect: RectF, maxPx: Int = 1600): Bitmap? {
        val slot = slots.getOrNull(page) ?: return null
        if (rect.width() <= 0f || rect.height() <= 0f) return null
        val scale = (maxPx / max(rect.width(), rect.height())).coerceIn(0.5f, 4f)
        val w = (rect.width() * scale).toInt().coerceIn(8, 4096)
        val h = (rect.height() * scale).toInt().coerceIn(8, 4096)

        return runCatching {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(Color.WHITE)
            c.scale(scale, scale)
            c.translate(-rect.left, -rect.top)

            slot.bitmap?.takeIf { !it.isRecycled }?.let {
                c.drawBitmap(it, null, RectF(0f, 0f, slot.width, slot.height), bitmapPaint)
            }
            val previousFilter = StrokeRasteriser.colorFilter
            StrokeRasteriser.colorFilter = null    // capture true colours, not the reading tint
            StrokeRasteriser.imageResolver = imageResolver
            strokesByPage[page].orEmpty()
                .filter { it.kind != StrokeKind.IMAGE || it.imageId != null }
                .forEach { StrokeRasteriser.draw(c, it) }
            StrokeRasteriser.drawAll(c, circuitInkOn(page))
            StrokeRasteriser.colorFilter = previousFilter
            out
        }.getOrNull()
    }

    /**
     * Arm a stamp for placement rather than dropping it somewhere and hoping.
     *
     * The old behaviour put it in the middle of the viewport at a size the app picked, which
     * meant every single use was followed by a drag and a resize.
     */
    fun insertStamp(kind: Stamps.Kind, options: Stamps.StampOptions = kind.defaults) =
        armStamp(kind, options)

    // ---- clipboard -----------------------------------------------------------

    var clipboardTray: com.inkslate.editor.ClipboardTray? = null
    /** Dropping a selection on the toolbar deletes it; see [ToolbarDrop]. */
    var toolbarDrop: ToolbarDrop? = null

    private fun overToolbar(x: Float, y: Float): Boolean {
        val bounds = toolbarDrop?.boundsInWindow ?: return false
        getLocationInWindow(windowLocation)
        return bounds.contains(windowLocation[0] + x, windowLocation[1] + y)
    }

    private fun setDropToDelete(armed: Boolean) {
        val drop = toolbarDrop ?: return
        if (drop.armed != armed) drop.armed = armed
    }
    private val windowLocation = IntArray(2)

    private fun overClipboard(x: Float, y: Float): Boolean {
        val tray = clipboardTray?.takeIf { it.open } ?: return false
        getLocationInWindow(windowLocation)
        return tray.contains(androidx.compose.ui.geometry.Offset(windowLocation[0] + x, windowLocation[1] + y))
    }

    fun copySelection(): Int {
        val sel = selectedStrokes()
        val circuit = circuitPick?.let { pick -> pickedDiagram()?.extract(pick) }
        if (sel.isEmpty() && circuit == null) return 0
        val targetLayer = selectedLayer()
        InkClipboard.put(sel.map { it.copy(layerMask = targetLayer) }, pageWidthPt, pageHeightPt, circuit)
        return sel.size + (circuitPick?.size ?: 0)
    }

    fun cutSelection(): Int {
        val n = copySelection()
        if (n > 0) deleteSelection()
        return n
    }

    fun canPaste(): Boolean = !InkClipboard.isEmpty

    /**
     * Paste at the centre of what is currently on screen, so the result lands where the user is
     * looking rather than wherever it happened to be copied from.
     */
    fun paste(clip: com.inkslate.editor.InkClip? = com.inkslate.editor.ClipboardHistory.latest,
              drop: androidx.compose.ui.geometry.Offset? = null): Int {
        if (clip == null || (drop != null && slots.isEmpty())) return 0
        disarmPlacement()
        val c = if (drop == null) viewCenterInPage() else {
            toDoc(drop.x, drop.y)
            livePage = pageAtDoc(tmpPts[0], tmpPts[1])
            toPage(drop.x, drop.y)
            tmpPts.copyOf()
        }
        val slot = slots.getOrNull(livePage)
        if (canvas == null && slot != null) {
            c[0] = c[0].coerceIn(slot.cropLeft, slot.cropLeft + slot.visibleWidth)
            c[1] = c[1].coerceIn(slot.cropTop, slot.cropTop + slot.visibleHeight)
        }
        val target = writeLayerMask(livePage, c[0], c[1])
        val pasted = Stamps.regroup(InkClipboard.paste(ids, c[0], c[1],
            slot?.width ?: pageWidthPt, slot?.height ?: pageHeightPt, clip)) { ids.next() }
            // The page it was copied from means nothing here: it goes on the one being looked at.
            .map { it.copy(layerMask = target, pageIndex = livePage) }
        val circuitClip = clip.circuit
        if (pasted.isEmpty() && circuitClip == null) return 0
        val depth = undoStack.size
        if (pasted.isNotEmpty()) {
            strokes.addAll(pasted)
            growCanvasForAll(pasted)
            pushOp(Op(pasted, emptyList()))
        }
        selection.clear(); pasted.forEach { selection.add(it.id) }
        pickCircuit(-1, null)
        if (circuitClip != null) {
            // Parts keep their size: they are moved to where the clip is dropped, never scaled.
            val from = clip.bounds
            val before = model.circuits[livePage]?.diagram ?: CircuitDiagram()
            val (after, added) = before.withPasted(circuitClip, c[0] - (from.left + from.right) / 2,
                c[1] - (from.top + from.bottom) / 2) { java.util.UUID.randomUUID().toString() }
            commitCircuit(livePage, before, after, joinLast = undoStack.size > depth)
            pickCircuit(livePage, added)
        }
        liveLayerMask = target
        tool = Tool.SELECT
        onSelectionChanged?.invoke(selectionCount())
        changed()
        return selectionCount()
    }

    /** Nudge the selection by whole page points, for keyboard arrows and fine positioning. */
    fun nudgeSelection(dx: Float, dy: Float) {
        if (!hasSelection()) return
        circuitPick?.let { pick ->
            val before = pickedDiagram() ?: return@let
            commitCircuit(circuitPickPage, before, before.moved(pick, dx, dy), joinLast = false)
        }
        if (selection.isEmpty()) { changed(); return }
        val joinCircuit = circuitPick != null
        val before = selectedStrokes()
        val m = Matrix().apply { setTranslate(dx, dy) }
        val after = before.map { it.transformed(m).copy(updatedUtc = now()) }
        strokes.removeAll(before.toSet()); strokes.addAll(after)
        growCanvasForAll(after)
        selection.clear(); after.forEach { selection.add(it.id) }
        mergingSelectionEdit = joinCircuit
        try { pushOp(Op(after, before)) } finally { mergingSelectionEdit = false }
        changed()
    }

    fun deleteStroke(target: Stroke) {
        val i = strokes.indexOfFirst { it.id == target.id }
        if (i < 0) return
        val bounds = target.bounds()
        removeFromLayer(listOf(strokes[i]), writeLayerMask(target.pageIndex, bounds.centerX(), bounds.centerY()))
        selection.remove(target.id)
        onSelectionChanged?.invoke(selectionCount())
        changed()
    }

    fun replaceStroke(old: Stroke, new: Stroke) {
        val i = strokes.indexOfFirst { it.id == old.id }
        if (i < 0) return
        strokes[i] = new
        pushOp(Op(listOf(new), listOf(old)))
        changed()
    }

    /** Drop a table centred in the current viewport, sized to fit comfortably. */
    fun insertTable(rows: Int, cols: Int) {
        val c = viewCenterInPage()
        val w = min(pageWidthPt * 0.72f, cols * 74f)
        val h = min(pageHeightPt * 0.55f, rows * 30f)
        val s = Stroke(
            id = ids.next(), kind = StrokeKind.TABLE, color = color,
            baseWidth = max(0.8f, resolveDrawWidth() * 0.6f),
            points = listOf(
                InkPoint(c[0] - w / 2f, c[1] - h / 2f, 0f),
                InkPoint(c[0] + w / 2f, c[1] + h / 2f, 0f)
            ),
            rows = rows, cols = cols, cells = List(rows * cols) { "" }, pageIndex = livePage,
            dash = dash, opacity = opacity, textSize = textSize,
            layerMask = writeLayerMask(livePage, c[0], c[1]), updatedUtc = now()
        )
        strokes.add(s); pushOp(Op(listOf(s), emptyList()))
        selection.clear(); selection.add(s.id)
        tool = Tool.SELECT
        onSelectionChanged?.invoke(1); changed()
    }

    // ---- viewport ------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        when {
            // Music with its tools put away: the whole page, centred, whatever the screen did.
            // With the tools out the view stays where it was - opening them to write must not
            // throw away the zoom - kept centred on the same spot.
            fitWholePage && layout == PageLayout.SINGLE && (ow == 0 || oh == 0 || toolsPutAway()) -> fitToScreen()
            fitWholePage && layout == PageLayout.SINGLE -> {
                pageToView.postTranslate((w - ow) / 2f, (h - oh) / 2f)
                syncInverse(); invalidate()
            }
            ow == 0 || oh == 0 -> fitWidth()
            else -> { clampTranslation(); syncInverse() }
        }
        onTransformChanged?.invoke()
        // A camera asked for before the view had been measured is applied here, the moment it
        // can be. Without this, reopening a document was a race the restore usually lost on a
        // cold start, and the position was silently dropped rather than visibly wrong - which is
        // the harder kind of bug to notice.
        pendingCamera?.let { pendingCamera = null; restoreCamera(it) }
        reportVisiblePages()
    }

    // ---- remembering where you were ------------------------------------------

    /**
     * The camera, as scale and offset in document space.
     *
     * Deliberately not the raw matrix. The view only ever pans and zooms, so three numbers say
     * everything, and they survive the document being reopened at a different window size - which
     * a matrix full of view pixels would not.
     */
    /** A camera asked for before the view had a size, waiting for one. */
    private var pendingCamera: FloatArray? = null

    fun cameraState(): FloatArray? {
        if (slots.isEmpty() || width == 0) return null
        val s = currentScale()
        if (s <= 0f || !s.isFinite()) return null
        // The document point currently under the top-left corner of the viewport.
        toDoc(0f, 0f)
        val x = tmpPts[0]
        val y = tmpPts[1]
        if (!x.isFinite() || !y.isFinite()) return null
        return floatArrayOf(s, x, y)
    }

    /**
     * Put the camera back where [state] says, as far as the document allows.
     *
     * Clamped afterwards, so a position saved against a document that has since been rearranged
     * or grown lands somewhere sensible rather than off in empty space.
     */
    fun restoreCamera(state: FloatArray): Boolean {
        if (state.size < 3) return false
        // Music is always shown whole: a zoom left from last time would cut the page off.
        if (fitWholePage && layout == PageLayout.SINGLE) {
            if (slots.isNotEmpty() && width > 0 && height > 0) fitToScreen()
            return true
        }
        if (slots.isEmpty() || width == 0 || height == 0) {
            // Not measured yet. Hold on to it rather than refusing: the caller has no better
            // moment to try, and onSizeChanged does.
            pendingCamera = state
            return true
        }
        val s = state[0]
        if (!s.isFinite() || s <= 0f) return false
        val scale = s.coerceIn(minScale.coerceAtMost(s), maxScale)
        pageToView.reset()
        pageToView.postScale(scale, scale)
        pageToView.postTranslate(-state[1] * scale, -state[2] * scale)
        clampTranslation()
        syncInverse()
        invalidate()
        onTransformChanged?.invoke()
        reportVisiblePages()
        return true
    }

    /** Where this is looking, held to the page in view. See [com.inkslate.core.PagePlace]. */
    fun placeOnPage(): com.inkslate.core.PagePlace? {
        val (scale, x, y) = cameraState() ?: return null
        val paper = slots.getOrNull(currentPage)?.rect ?: return null
        return com.inkslate.core.PagePlace(currentPage, scale, x - paper.left, y - paper.top)
    }

    /** Look at the same place on the same page, wherever in the document the page now is. */
    fun restorePlace(place: com.inkslate.core.PagePlace): Boolean {
        if (slots.isEmpty()) return false
        val page = place.page.coerceIn(0, slots.size - 1)
        currentPage = page
        syncCurrentDims()
        if (layout == PageLayout.SINGLE) relayout()
        val paper = slots[page].rect
        val done = restoreCamera(floatArrayOf(place.scale, paper.left + place.dx, paper.top + place.dy))
        onCurrentPageChanged?.invoke(page)
        return done
    }

    /** Back to how the document opens by default: the start of it, at a readable width. */
    fun resetView() {
        if (slots.isEmpty()) return
        // Asking for the default view outranks a restore that has not landed yet.
        pendingCamera = null
        if (currentPage != 0 && layout == PageLayout.SINGLE) {
            currentPage = 0
            syncCurrentDims()
            relayout()
            onCurrentPageChanged?.invoke(0)
        }
        fitWidth()
        // fitWidth frames the document's width; for a continuous layout that leaves the scroll
        // wherever it was, which is not what "reset" means to anyone.
        val b = docBounds()
        val corner = floatArrayOf(b.left, b.top)
        pageToView.mapPoints(corner)
        pageToView.postTranslate(8f - corner[0], 8f - corner[1])
        clampTranslation()
        syncInverse()
        invalidate()
        onTransformChanged?.invoke()
        reportVisiblePages()
    }

    /**
     * The whole of [b] fitted to the view, centred, into [out]; the scale is returned. Music keeps
     * a lane clear for the strip down its side - always the same room whatever the page's shape,
     * so every page of every song sits in the same place and flipping through never jumps.
     */
    private fun fitInto(b: RectF, out: Matrix): Float {
        var w = width.toFloat()
        val h = if (fitWholePage) (height.toFloat() - musicShelfDp * resources.displayMetrics.density).coerceAtLeast(48f) else height.toFloat()
        val lane = stripLaneDp * resources.displayMetrics.density
        val music = musicLaneDp * resources.displayMetrics.density
        val studio = studioRailDp * resources.displayMetrics.density
        var laneShift = 0f
        if (fitWholePage && (lane > 0f || music > 0f || studio > 0f)) {
            w -= lane + music + studio
            // The strip's lane on its side, the music tools' on the other.
            laneShift = (if (stripOnLeft) lane else music) + if(studioRailOnRight)0f else studio
        }
        val s = min((w - 24f) / b.width(), (h - 24f) / b.height())
        out.reset(); out.postScale(s, s)
        out.postTranslate(
            laneShift + (w - b.width() * s) / 2f - b.left * s,
            (h - b.height() * s) / 2f - b.top * s
        )
        return s
    }

    fun fitToScreen() {
        if (width == 0 || height == 0 || slots.isEmpty()) return
        val s = fitInto(docBounds(), pageToView)
        minScale = s * 0.35f
        fittedScale = s
        // no clamp here: fitting is an explicit request to centre
        syncInverse(); invalidate(); onTransformChanged?.invoke(); reportVisiblePages()
    }

    /** True only while the page still matches the current fitted tool lanes. */
    fun isAtFittedView(): Boolean {
        if (width == 0 || height == 0 || slots.isEmpty()) return false
        val expected = Matrix()
        fitInto(docBounds(), expected)
        val here = FloatArray(9)
        val there = FloatArray(9)
        pageToView.getValues(here)
        expected.getValues(there)
        return here.indices.all { i -> kotlin.math.abs(here[i] - there[i]) <= if (i == Matrix.MSCALE_X || i == Matrix.MSCALE_Y) .001f else .75f }
    }

    fun fitWidth() {
        if (width == 0 || height == 0 || slots.isEmpty()) return
        val b = docBounds()
        minScale = min((width - 24f) / b.width(), (height - 24f) / b.height()) * 0.35f
        val s = (width - 16f) / b.width()
        pageToView.reset(); pageToView.postScale(s, s)
        pageToView.postTranslate(8f - b.left * s, 8f - b.top * s)
        clampTranslation(); syncInverse(); invalidate()
        onTransformChanged?.invoke(); reportVisiblePages()
    }

    fun currentScale(): Float {
        val v = FloatArray(9); pageToView.getValues(v)
        return hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y])
    }

    // ---- width that follows the zoom -----------------------------------------

    /**
     * The zoom at which the width slider means literal page points.
     *
     * The document filling the viewport's width - the same framing "Fit width" gives you - is the
     * anchor, for two reasons. It is a property of the document rather than of what the user
     * happened to be doing when they last touched the slider, so a stroke is the same thickness
     * today as it was yesterday; and it makes the dynamic and fixed settings agree exactly at the
     * zoom most reading is done at, so turning the switch on is not a jump.
     */
    private fun widthReferenceScale(): Float {
        if (width == 0 || slots.isEmpty()) return currentScale()
        val b = docBounds()
        if (b.width() <= 0f) return currentScale()
        return ((width - 16f) / b.width()).coerceAtLeast(0.001f)
    }

    /**
     * The page-space width a stroke started right now should be built at.
     *
     * With [ToolConfig.dynamicWidth] off this is simply the slider. With it on, the zoom is
     * divided back out, so what stays constant is the thickness on the glass - which is the thing
     * the hand is actually judging when it decides a line is too fat for the gap it is going in.
     * The slider itself is never touched: it goes on meaning "this thick, as seen".
     */
    private fun resolveDrawWidth(): Float = com.inkslate.core.DynamicWidth.resolve(
        nominal = strokeWidth,
        referenceScale = widthReferenceScale(),
        currentScale = currentScale(),
        enabled = config.dynamicWidth
    )

    /** Same idea for the rubber, so one switch does not leave the two disagreeing. */
    private fun resolveEraserRadius(): Float = com.inkslate.core.DynamicWidth.resolve(
        nominal = eraserRadius,
        referenceScale = widthReferenceScale(),
        currentScale = currentScale(),
        enabled = config.dynamicWidth,
        min = 0.2f,
        max = 900f
    )

    /**
     * The width in force for the stroke being drawn.
     *
     * Latched when the pen lands rather than recomputed per sample: the canvas can grow mid-stroke
     * when you write off the edge of the page, which moves the reference, and a stroke that
     * changes thickness because the page got bigger underneath it is not what anyone drew.
     */
    private var liveWidth: Float = 2f

    /** The eraser's reach for the gesture in progress, on the same terms. */
    private var liveEraser: Float = 8f

    /**
     * Moved and zoomed from outside, as two fingers would move it - a remote's touchpad. Moves are
     * fractions of the view's shorter side (so a square pad maps the same both ways); [factor]
     * zooms about ([fx], [fy]), fractions of the view.
     */
    fun moveBy(dx: Float, dy: Float, factor: Float, fx: Float, fy: Float) {
        val side = minOf(width, height).toFloat()
        pageToView.postTranslate(dx * side, dy * side)
        if (factor != 1f) {
            val cur = currentScale()
            val f = (cur * factor).coerceIn(minScale, maxScale) / cur
            pageToView.postScale(f, f, fx * width, fy * height)
        }
        scheduleDetail()
        clampTranslation(); syncInverse(); invalidate()
        onTransformChanged?.invoke(); reportVisiblePages()
    }

    fun zoomBy(factor: Float) {
        val s = currentScale()
        val f = (s * factor).coerceIn(minScale, maxScale) / s
        pageToView.postScale(f, f, width / 2f, height / 2f)
        clampTranslation(); syncInverse(); invalidate()
        onTransformChanged?.invoke(); reportVisiblePages()
    }

    /**
     * Centre of the viewport, in the coordinates of the page beneath it, as [x, y].
     * Also sets the live page, so anything placed here lands on the page being looked at.
     */
    fun viewCentreOnPage(): FloatArray = viewCenterInPage()

    private fun viewCenterInPage(): FloatArray {
        toDoc(width / 2f, height / 2f)
        livePage = pageAtDoc(tmpPts[0], tmpPts[1])
        val o = originOf(livePage)
        return floatArrayOf(tmpPts[0] - o[0], tmpPts[1] - o[1])
    }

    // ---- rendering -----------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        refreshNoteGridPreview()
        super.onDraw(canvas)
        val frameStart = System.nanoTime()
        val frameCpuStart = android.os.Debug.threadCpuTimeNanos()
        var queryNs = 0L
        var tileNs = 0L
        var vectorNs = 0L
        var drawnCount = 0
        val drawnPages = ArrayList<Int>(8)
        // Whether this frame showed everything in view as it will finally look; see [onInkProgress].
        var inkIncomplete = false
        var tilesCold = 0
        var tilesDrawn = 0
        canvas.drawColor(pageFilter.backdropColor)
        if (slots.isEmpty()) return

        val indexStarted = System.nanoTime()
        rebuildPageIndex()
        val indexNs = System.nanoTime() - indexStarted

        // Read the damaged region BEFORE the canvas is transformed, so it is in view space and
        // can be mapped to document space exactly once. Reading it afterwards yields document
        // coordinates already, and mapping those a second time produces a rectangle unrelated to
        // the screen - which silently culls content that is plainly visible.
        val clip = canvas.clipBounds
        val viewportDoc = RectF(
            clip.left.toFloat(), clip.top.toFloat(),
            clip.right.toFloat(), clip.bottom.toFloat()
        )
        viewToPage.mapRect(viewportDoc)

        // What is on screen, independent of what is being repainted this frame.
        //
        // Culling uses the damaged region, which during a stroke is a small rectangle. Deciding
        // which pages are "visible" from that would under-report them, and the retention pass
        // would then free a page that is plainly on screen - part of the document going white
        // while you draw on the page next to it.
        val fullViewportDoc = RectF(0f, 0f, width.toFloat(), height.toFloat())
        viewToPage.mapRect(fullViewportDoc)
        // Generous margin: stroke outlines extend past their centreline, and a culling test is
        // only ever worth doing if it cannot remove something that should be on screen.
        viewportDoc.inset(-CULL_MARGIN_PT, -CULL_MARGIN_PT)

        // Safety net. Culling is an optimisation, and an optimisation that hides real content is
        // strictly worse than no optimisation. If the computed viewport looks implausible -
        // empty, non-finite, or nowhere near the document - draw everything and say so in the
        // diagnostics rather than quietly dropping what the user can plainly see.
        val unboundedCanvas = this.canvas?.isUnbounded == true
        val coordinatesSane = viewportDoc.width() > 0f && viewportDoc.height() > 0f &&
            viewportDoc.left.isFinite() && viewportDoc.top.isFinite() &&
            viewportDoc.right.isFinite() && viewportDoc.bottom.isFinite()
        val cullingSane = coordinatesSane &&
            (unboundedCanvas || RectF.intersects(viewportDoc, docBounds()))
        if (!coordinatesSane) {
            RenderStats.cullingFallbacks++
            viewportDoc.set(docBounds())
            viewportDoc.inset(-CULL_MARGIN_PT, -CULL_MARGIN_PT)
        }

        StrokeRasteriser.colorFilter = pageFilter.filter
        StrokeRasteriser.imageResolver = imageResolver

        canvas.save()
        canvas.concat(pageToView)

        for (slotIndex in com.inkslate.core.PageArranger.drawRange(slots.size, layout, currentPage)) {
            val slot = slots[slotIndex]
            val infiniteSlot = unboundedCanvas && slot.index == slots.firstOrNull()?.index
            if (infiniteSlot || intersects(slot, fullViewportDoc)) drawnPages.add(slot.index)
            if (!infiniteSlot && cullingSane && !intersects(slot, viewportDoc)) continue

            canvas.save()
            canvas.translate(slot.originX, slot.originY)
            // Shift so the content box starts at the slot origin. Ink keeps full-page
            // coordinates, so cropping never moves a stroke relative to the text it annotates.
            canvas.translate(-slot.cropLeft, -slot.cropTop)

            // An infinite whiteboard has no saved paper bounds. Paint exactly the area in view
            // (plus overscan) using stable world coordinates; panning farther merely asks for a
            // different window of the same plane and never mutates the document.
            val canvasRect = if (infiniteSlot) {
                RectF(
                    fullViewportDoc.left - slot.originX + slot.cropLeft,
                    fullViewportDoc.top - slot.originY + slot.cropTop,
                    fullViewportDoc.right - slot.originX + slot.cropLeft,
                    fullViewportDoc.bottom - slot.originY + slot.cropTop
                ).also { it.inset(-CULL_MARGIN_PT * 2f, -CULL_MARGIN_PT * 2f) }
            } else slot.canvasRect
            if (canvasRect == null) canvas.clipRect(
                slot.cropLeft, slot.cropTop,
                slot.cropLeft + slot.visibleWidth, slot.cropTop + slot.visibleHeight
            )
            // Where the document's own page actually is. For an ordinary page that is the page;
            // for a canvas that has grown it is the part the raster covers, and everything
            // outside it is paper this view draws itself.
            //
            // Placed where the canvas says the page starts, but sized by the page that was actually
            // read. The canvas's paper is a merge of what every device believes, and when two of
            // them grew the page different ways it claims more page than exists in the file here;
            // sized by that claim, the page's picture was stretched across it.
            val pageRect = slot.paperRect?.let {
                RectF(it.left, it.top, it.left + slot.width, it.top + slot.height)
            } ?: RectF(0f, 0f, slot.width, slot.height)

            if (canvasRect != null) drawCanvasPaper(canvas, canvasRect, pageRect)

            // A page whose paper this program ruled is already drawn, seamlessly, by the paint
            // above; its picture is the same ruling again and only differs by being a picture.
            val ownPaper = this.canvas?.paperIsOurs == true && canvasRect != null
            if (!ownPaper) {
                fillPaint.color = Color.WHITE
                fillPaint.alpha = 255
                fillPaint.colorFilter = pageFilter.filter
                canvas.drawRect(pageRect, fillPaint)
                fillPaint.colorFilter = null
                slot.bitmap?.takeIf { !it.isRecycled }
                    ?.let { canvas.drawBitmap(it, null, pageRect, bitmapPaint) }
            }
            // The printed sheet always gets a frame of its own before annotations, recognition
            // colours or other overlays. Besides making the priority visible, this prevents a
            // slow overlay build from holding a newly turned page blank.
            val enhancementsReady = slot.bitmapPresented
            if (slot.bitmap != null && !slot.bitmapPresented) {
                slot.bitmapPresented = true
                postInvalidateOnAnimation()
            }
            // The edge belongs to the whole surface, so on a canvas it goes round the canvas.
            if (!infiniteSlot) canvas.drawRect(canvasRect ?: pageRect, pageEdge)
            // The music tools' marks: over the print, under the ink (InkSheets).
            musicPath?.takeIf { enhancementsReady }?.let { path ->
                val overlayStarted = System.nanoTime()
                com.inkslate.core.Perform.pageMarks?.invoke(path, slot.index, slot.width, slot.height)
                    ?.let { drawPageMarks(canvas, it, slot.width, slot.height) }
                RenderStats.recordMusicMarks(System.nanoTime() - overlayStarted)
            }

            // Clip so ink cannot bleed from one page onto its neighbour - except on a canvas,
            // which has no neighbour and where the clip would instead hide the end of a stroke
            // that has run past the edge in the moment before the canvas catches up with it.
            canvas.save()
            if (canvasRect == null) {
                canvas.clipRect(
                    slot.cropLeft, slot.cropTop,
                    slot.cropLeft + slot.visibleWidth, slot.cropTop + slot.visibleHeight
                )
            }

            // Cull to what is actually on screen. Zoomed in on a dense page this is the
            // difference between drawing a handful of strokes and drawing all of them.
            val localViewport = RectF(
                viewportDoc.left - slot.originX + slot.cropLeft,
                viewportDoc.top - slot.originY + slot.cropTop,
                viewportDoc.right - slot.originX + slot.cropLeft,
                viewportDoc.bottom - slot.originY + slot.cropTop
            )
            val queryStarted = System.nanoTime()
            val preview = noteGridPreviewStrokes?.takeIf { slot.index == livePage }
            val hidden = editingTextId
            val previewBoxes = noteGridPreviewBoxes
            val onPage = (preview?.let { marks ->
                if (previewBoxes == null || previewBoxes.size != marks.size) marks.filter { RectF.intersects(it.bounds(), localViewport) }
                else marks.filterIndexed { i, _ ->
                    val b = previewBoxes[i]
                    b.right >= localViewport.left && b.left <= localViewport.right &&
                        b.bottom >= localViewport.top && b.top <= localViewport.bottom
                }
            } ?: if (enhancementsReady) strokeRegions[slot.index]?.query(
                com.inkslate.core.Box(
                    localViewport.left, localViewport.top,
                    localViewport.right, localViewport.bottom
                )
            ).orEmpty() else emptyList()).let { all -> if (hidden == null) all else all.filter { it.id != hidden } }
            queryNs += System.nanoTime() - queryStarted
            val focus = floatArrayOf(inkFocusX, inkFocusY)
            viewToPage.mapPoints(focus)
            val regionIndex = strokeRegions[slot.index]
            if (!enhancementsReady || (regionIndex == null && strokesByPage[slot.index]?.isNotEmpty() == true)) {
                inkIncomplete = true
            }
            val pageFilters = layerFilters.filter { it.pageIndex == slot.index }
            val visibleOpacityIsFull = (0..2).all { index ->
                val bit = 1 shl index
                visibleLayerMask and bit == 0 || layerOpacities[index] >= .999f
            }
            val nonDefaultMembership = onPage.any {
                AnnotationLayers.normalise(it.layerMask) != AnnotationLayers.ONE
            }
            val layered = pageFilters.isNotEmpty() || visibleLayerMask != AnnotationLayers.ONE ||
                !visibleOpacityIsFull || nonDefaultMembership
            val cacheEligible = preview == null && hidden == null && pageFilters.isEmpty() && visibleLayerMask != 0 && visibleOpacityIsFull
            val cameraMoving = gesturing || !scroller.isFinished
            // Raster chunks are a pressure valve, not the normal renderer. Direct vectors stay
            // sharper and update immediately while every visible path fits in the geometry cache.
            // Zooming far enough out on a dense notebook pushes the visible set beyond that
            // capacity; only then do background tiles take over and prevent cache churn.
            val exceedsVectorCache = onPage.size > StrokeRenderer.GEOMETRY_CACHE_CAPACITY
            // Drawing directly needs every visible mark's outline. When many are missing - just
            // zoomed in from a view that was on tiles - building them all here froze the frame
            // for 100-180ms. Tiles keep showing (scaled until sharper ones arrive) while the
            // outlines are built in the background, then the view moves to vectors.
            val outlinesPending = !exceedsVectorCache && outlinesMissing(onPage)
            if (outlinesPending) prepareOutlines(onPage)
            val cached = cacheEligible && enhancementsReady && regionIndex != null &&
                (exceedsVectorCache || outlinesPending) &&
                run {
                    val tiles = renderedInk ?: RenderedInk({ callback -> post { callback() } }, { postInvalidateOnAnimation() }).also { renderedInk = it }
                    val wholeView = Box(
                        fullViewportDoc.left - slot.originX + slot.cropLeft,
                        fullViewportDoc.top - slot.originY + slot.cropTop,
                        fullViewportDoc.right - slot.originX + slot.cropLeft,
                        fullViewportDoc.bottom - slot.originY + slot.cropTop)
                    val tileStarted = System.nanoTime()
                    val coldBefore = RenderStats.tileColdMisses
                    val hitsBefore = RenderStats.tileExactHits + RenderStats.tileRetainedHits
                    val result = tiles.draw(canvas, slot.index, wholeView, currentScale(), regionIndex,
                        pageFilter.filter, focus[0] - slot.originX + slot.cropLeft,
                        focus[1] - slot.originY + slot.cropTop, cameraMoving, visibleLayerMask)
                    tileNs += System.nanoTime() - tileStarted
                    tilesCold += (RenderStats.tileColdMisses - coldBefore).toInt()
                    tilesDrawn += (RenderStats.tileExactHits + RenderStats.tileRetainedHits - hitsBefore).toInt()
                    result
                }
            if (!cached) {
                val vectorStarted = System.nanoTime()
                if (layered) drawLayeredStrokes(canvas, onPage, pageFilters)
                else StrokeRasteriser.drawAll(canvas, onPage)
                vectorNs += System.nanoTime() - vectorStarted
            }
            drawnCount += onPage.size
            drawCircuit(canvas, slot.index)
            live?.let { pts ->
                if (pts.isNotEmpty() && livePage == slot.index) {
                    StrokeRasteriser.drawLive(canvas, liveStroke(pts))
                }
            }
            drawLayerFilters(canvas, slot.index)
            if (highlightPage == slot.index && highlightRects.isNotEmpty()) {
                fillPaint.reset(); fillPaint.isAntiAlias = true
                fillPaint.color = Color.argb(90, 255, 196, 0)
                highlightRects.forEach { canvas.drawRect(it, fillPaint) }
            }
            canvas.restore()
            canvas.restore()
        }
        canvas.restore()
        if (tilesCold > 0) inkIncomplete = true
        // Only a frame that repainted the whole view can say the whole view is ready.
        if (clip.left <= 0 && clip.top <= 0 && clip.right >= width && clip.bottom >= height) {
            val progress = when {
                !inkIncomplete -> 1f
                tilesCold > 0 -> 0.4f + 0.6f * tilesDrawn / (tilesDrawn + tilesCold).coerceAtLeast(1)
                else -> 0.2f
            }
            reportInkProgress(progress)
        }

        drawCarried(canvas)

        drawSelectionChrome(canvas)

        drawBoxSelection(canvas)

        drawNoteGridControls(canvas)

        drawRuler(canvas)

        eraserCursor?.let { c ->
            canvas.drawCircle(c[0], c[1], liveEraser * currentScale(), eraserRing)
        }
        marquee?.let { r ->
            val o = originOf(livePage)
            val v = RectF(r); v.offset(o[0], o[1]); pageToView.mapRect(v)
            canvas.drawRect(v, selFrame)
        }
        lasso?.let { ring ->
            if (ring.size >= 4) {
                val o = originOf(livePage)
                val path = android.graphics.Path()
                val point = FloatArray(2)
                for (i in ring.indices step 2) {
                    point[0] = ring[i] + o[0]
                    point[1] = ring[i + 1] + o[1]
                    pageToView.mapPoints(point)
                    if (i == 0) path.moveTo(point[0], point[1]) else path.lineTo(point[0], point[1])
                }
                // Closed as it is drawn, because that is what it will mean when it is let go.
                path.close()
                canvas.drawPath(path, selFrame)
            }
        }

        // Where the armed stamp or symbol will land, shown while it is being dragged out. Seeing
        // the space it will occupy before letting go is the whole point of dragging to place.
        shapeDraft?.let { draft ->
            (armedPlacement as? Placement.StampItem)?.let { item ->
                val live = draft.build(livePage, item.options) { LIVE_ID }
                val o = originOf(livePage)
                val save = canvas.save()
                canvas.concat(pageToView)
                canvas.translate(o[0], o[1])
                live.forEach { StrokeRasteriser.draw(canvas, it) }
                canvas.restoreToCount(save)
            }
        }

        // What is in hand, and the space it will fill, while it is being dragged out.
        placing?.takeIf { it.width() > placeSlopPt || it.height() > placeSlopPt }?.let { r ->
            val item = armedPlacement
            val previewAspect = when (item) {
                is Placement.StampItem -> Stamps.aspectFor(item.kind, item.options)
                is Placement.ImageItem -> item.aspect
                else -> 0f
            }
            val box = if (previewAspect > 0f && r.width() > placeSlopPt &&
                r.height() > placeSlopPt
            ) {
                val anchor = placeStart
                if (anchor != null) fitAspect(r, previewAspect, anchor[0], anchor[1])
                else fitAspect(r, previewAspect, r.left, r.top)
            } else RectF(r)

            val o = originOf(livePage)
            if (item is Placement.StampItem && r.width() > placeSlopPt && r.height() > placeSlopPt) {
                val save = canvas.save()
                canvas.concat(pageToView)
                canvas.translate(o[0], o[1])
                buildStamp(item.kind, box, livePage, item.options) { LIVE_ID }.forEach { StrokeRasteriser.draw(canvas, it) }
                canvas.restoreToCount(save)
                return@let
            }
            val v = RectF(box); v.offset(o[0], o[1]); pageToView.mapRect(v)
            canvas.drawRect(v, placeFrame)
            if (item != null && v.width() > 40f && v.height() > 24f) {
                canvas.drawText(item.label, v.left + 8f, v.top + placeLabel.textSize + 6f, placeLabel)
            }
        }

        // The crop overlay: the whole picture, with everything outside the kept rectangle
        // dimmed. Drawn last so it sits over the page and over any selection frame.
        cropTargetId?.let { id ->
            val target = strokes.firstOrNull { it.id == id }
            if (target != null) {
                val o = originOf(target.pageIndex)
                val full = RectF(cropFull); full.offset(o[0], o[1]); pageToView.mapRect(full)
                val keep = RectF(cropRect); keep.offset(o[0], o[1]); pageToView.mapRect(keep)

                // The source at full extent, so a crop can be widened as well as tightened.
                val bmp = target.imageId?.let { imageResolver?.invoke(it) }
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, full, imageOverlayPaint)
                }

                // Dimmed in four bands rather than with a clip, which keeps this to plain
                // rectangles and avoids saveLayer on every frame of a drag.
                canvas.drawRect(full.left, full.top, full.right, keep.top, cropShade)
                canvas.drawRect(full.left, keep.bottom, full.right, full.bottom, cropShade)
                canvas.drawRect(full.left, keep.top, keep.left, keep.bottom, cropShade)
                canvas.drawRect(keep.right, keep.top, full.right, keep.bottom, cropShade)

                canvas.drawRect(keep, cropFrame)
                val hr = cropHandleRadius
                for (p in cropCornersOf(keep)) {
                    canvas.drawCircle(p[0], p[1], hr, handleFill)
                    canvas.drawCircle(p[0], p[1], hr, cropFrame)
                }
            }
        }

        // The pages we just drew are, by definition, the pages that need bitmaps. Deriving the
        // request from the draw itself means the two can never disagree - previously the viewport
        // was computed twice by separate code, and when those disagreed a page would render as
        // blank paper while nothing ever asked for its content.
        if (drawnPages.isNotEmpty() && drawnPages != lastVisible) {
            lastVisible = drawnPages
            val callback = onVisiblePagesChanged
            if (callback != null) post { callback(drawnPages) }
        }

        // Anything on screen without a bitmap gets asked for again, at a gentle interval so a
        // page that genuinely cannot render does not spin.
        val missing = drawnPages.filter { slots.getOrNull(it)?.bitmap == null }
        if (missing.isNotEmpty()) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastRetryAt > RENDER_RETRY_MS) {
                lastRetryAt = nowMs
                val callback = onPagesNeedRender
                if (callback != null) post { callback(missing) }
            }
            // keep frames coming while something is still outstanding
            postInvalidateDelayed(RENDER_RETRY_MS)
        }

        RenderStats.totalStrokes = strokes.size
        RenderStats.livePoints = live?.size ?: 0
        RenderStats.pageCount = slots.size
        RenderStats.pagesResident = slots.count { it.bitmap != null }
        val frameMs = (System.nanoTime() - frameStart) / 1_000_000f
        val cpuMs = (android.os.Debug.threadCpuTimeNanos() - frameCpuStart) / 1_000_000f
        RenderStats.recordFrame(
            frameMs,
            drawnCount,
            fullRedraw = clip.width() >= width && clip.height() >= height,
            cpuMs = cpuMs,
            indexMs = indexNs / 1_000_000f,
            queryMs = queryNs / 1_000_000f,
            tileMs = tileNs / 1_000_000f,
            vectorMs = vectorNs / 1_000_000f
        )
        RenderStats.pagesVisible = drawnPages.size
    }

    /**
     * Is this stroke worth drawing for the current damaged region?
     *
     * Degenerate bounds (a single point, or anything non-finite) always draw: a cheap extra draw
     * costs a fraction of a millisecond, whereas wrongly skipping one loses the user's work off
     * the screen.
     */
    private fun visible(st: Stroke, localViewport: RectF): Boolean {
        val b = StrokeRasteriser.boundsOf(st)
        if (!b.left.isFinite() || !b.top.isFinite() || !b.right.isFinite() || !b.bottom.isFinite()) {
            return true
        }
        if (b.width() <= 0f && b.height() <= 0f) return true
        return RectF.intersects(b, localViewport) ||
            localViewport.contains(b.centerX(), b.centerY())
    }

    /**
     * Repaint just the region a stroke segment touched.
     *
     * Invalidating the whole view for every input sample forces every visible stroke through the
     * renderer at the pen's report rate, which is precisely when the device has least headroom.
     */
    private fun invalidateSegment(x0: Float, y0: Float, x1: Float, y1: Float) {
        val pad = (liveWidth * brush.maxFactor * currentScale()) / 2f + 24f
        invalidate(
            (min(x0, x1) - pad).toInt(),
            (min(y0, y1) - pad).toInt(),
            (max(x0, x1) + pad).toInt(),
            (max(y0, y1) + pad).toInt()
        )
    }

    private fun liveStroke(pts: MutableList<InkPoint>) = Stroke(
        id = LIVE_ID, kind = liveKind, color = color,
        baseWidth = liveWidth, points = pts, brush = brush.stored, dash = dash,
        roundMarker = liveKind == StrokeKind.FREEHAND && brush.isHighlighter,
        fill = fillStyle, fillColor = fillColor, opacity = opacity,
        rows = newTableRows, cols = newTableCols, pageIndex = livePage,
        layerMask = liveLayerMask
    )

    /**
     * All object rendering goes through [StrokeRasteriser], the same code the exporter and the
     * thumbnail generator use. Keeping one renderer is what guarantees the page you drew on and
     * the file you hand in look identical.
     */
    private fun drawStroke(canvas: Canvas, s: Stroke) = StrokeRasteriser.draw(canvas, s)

    /** Draw the mixer without duplicating the PDF bitmap or drawing multi-layer ink twice. */
    private fun drawLayeredStrokes(
        canvas: Canvas,
        strokes: List<Stroke>,
        filters: List<LayerFilter>
    ) {
        // Partition once per frame. Re-filtering the entire page for every channel and filter made
        // the mixer cost grow with both annotation count and filter count.
        val groups = arrayOfNulls<MutableList<Stroke>>(AnnotationLayers.ALL + 1)
        strokes.forEach { stroke ->
            val membership = AnnotationLayers.normalise(stroke.layerMask)
            val group = groups[membership] ?: ArrayList<Stroke>().also { groups[membership] = it }
            group += stroke
        }
        fun opacityFor(membership: Int, target: Int): Float {
            var value = 0f
            if ((membership and target and AnnotationLayers.ONE) != 0) value = max(value, layerOpacities[0])
            if ((membership and target and AnnotationLayers.TWO) != 0) value = max(value, layerOpacities[1])
            if ((membership and target and AnnotationLayers.THREE) != 0) value = max(value, layerOpacities[2])
            return value
        }
        fun drawTarget(target: Int, clip: (() -> Unit)? = null) {
            if (target == 0) return
            for (membership in 1..AnnotationLayers.ALL) {
                val alpha = opacityFor(membership, target)
                if (alpha <= .001f) continue
                val group = groups[membership] ?: continue
                val clipped = canvas.save()
                clip?.invoke()
                val faded = if (alpha < .999f) {
                    canvas.saveLayerAlpha(null, (alpha * 255f).roundToInt())
                } else -1
                StrokeRasteriser.drawAll(canvas, group)
                if (faded >= 0) canvas.restoreToCount(faded)
                canvas.restoreToCount(clipped)
            }
        }

        drawTarget(visibleLayerMask) {
            filters.forEach { canvas.clipOutRect(it.left, it.top, it.right, it.bottom) }
        }
        filters.forEach { filter ->
            drawTarget(filter.layerMask) {
                canvas.clipRect(filter.left, filter.top, filter.right, filter.bottom)
            }
        }
    }


    /** Selection frame and handles are drawn in view space so they stay a constant size. */
    /** The ends of a lone selected line, in view coordinates, or null when that is not the selection. */
    private fun controlsInView(): List<FloatArray> {
        val chosen = selectedStrokes()
        val handles = StampHandles.of(chosen) ?: return emptyList()
        val origin = originOf(chosen.first().pageIndex)
        return handles.points.map {
            floatArrayOf(it.x + origin[0], it.y + origin[1]).also { p -> pageToView.mapPoints(p) }
        }
    }

    private fun lineEndsInView(): FloatArray? {
        val line = Stamps.endsOf(selectedStrokes()) ?: return null
        val o = originOf(line.pageIndex)
        val pts = floatArrayOf(
            line.points[0].x + o[0], line.points[0].y + o[1],
            line.points[1].x + o[0], line.points[1].y + o[1]
        )
        pageToView.mapPoints(pts)
        return pts
    }

    /**
     * The part of a selection being dragged that hangs over the edge of its page.
     *
     * Each page clips its own ink, which is right for ink at rest and wrong for something in the
     * hand: it vanished at the edge of the page it came from. Only what is outside that page is
     * drawn here, so translucent ink is never laid down twice.
     */
    private fun drawCarried(canvas: Canvas) {
        if (grab != Grab.MOVE || selectionAtGrab.isEmpty() || this.canvas != null) return
        val carried = selectedStrokes()
        val slot = slots.getOrNull(carried.firstOrNull()?.pageIndex ?: return) ?: return
        val o = originOf(slot.index)
        val save = canvas.save()
        canvas.concat(pageToView)
        canvas.clipOutRect(slot.rect)
        canvas.translate(o[0], o[1])
        drawLayeredStrokes(canvas, carried, emptyList())
        canvas.restoreToCount(save)
    }

    private fun drawSelectionChrome(canvas: Canvas) {
        if (circuitPick != null) {
            // Circuit parts turn and size by their own controls, so the frame offers moving only.
            val b = selectionBounds() ?: return
            val v = RectF(b); pageToView.mapRect(v)
            canvas.drawRect(v, selFrame)
            return
        }
        if (selection.isEmpty()) return
        // A lone line gets a handle on each end and no frame: a frame around a diagonal line is
        // mostly empty space, and aiming a line is moving its ends.
        lineEndsInView()?.let { ends ->
            for (i in 0..1) {
                canvas.drawCircle(ends[i * 2], ends[i * 2 + 1], handleRadiusPx, handleFill)
                canvas.drawCircle(ends[i * 2], ends[i * 2 + 1], handleRadiusPx, handleEdge)
            }
            return
        }
        val b = selectionBounds() ?: return
        val v = RectF(b); pageToView.mapRect(v)
        canvas.drawRect(v, selFrame)

        val cx = v.centerX()
        val frame = com.inkslate.core.Box(v.left, v.top, v.right, v.bottom)
        val handles = if (showSideHandles()) ResizeHandle.entries else ResizeHandle.corners
        for (handle in handles) {
            val x = handle.x(frame)
            val y = handle.y(frame)
            canvas.drawCircle(x, y, handleRadiusPx, handleFill)
            canvas.drawCircle(x, y, handleRadiusPx, handleEdge)
        }
        for (point in controlsInView()) {
            canvas.drawCircle(point[0], point[1], handleRadiusPx, handleFill)
            canvas.drawCircle(point[0], point[1], handleRadiusPx, handleEdge)
            canvas.drawCircle(point[0], point[1], handleRadiusPx * .45f, handleEdge)
        }
        // rotate handle above the top edge
        canvas.drawLine(cx, v.top, cx, v.top - rotateOffsetPx, handleEdge)
        canvas.drawCircle(cx, v.top - rotateOffsetPx, handleRadiusPx, handleFill)
        canvas.drawCircle(cx, v.top - rotateOffsetPx, handleRadiusPx, handleEdge)
    }

    /** Selection bounds in DOCUMENT space, so the frame lands correctly on any page. */
    private fun selectionBounds(): RectF? {
        val sel = selectedStrokes()
        val circuitBox = circuitPick?.let { pick -> (circuitPickPreview ?: pickedDiagram())?.boundsOf(pick) }?.let { b ->
            val o = originOf(circuitPickPage)
            RectF(b[0] + o[0], b[1] + o[1], b[2] + o[0], b[3] + o[1])
        }
        if (sel.isEmpty()) return circuitBox
        if (circuitBox == null) sel.singleOrNull()?.takeIf { it.kind == StrokeKind.TEXT }?.let { st ->
            val o = originOf(st.pageIndex)
            return st.frameBox().toRectF().also { it.offset(o[0], o[1]) }
        }
        var out: RectF? = null
        for (st in sel) {
            val o = originOf(st.pageIndex)
            val r = RectF(st.bounds())
            r.offset(o[0], o[1])
            if (out == null) out = r else out.union(r)
        }
        circuitBox?.let { out?.union(it) }
        return out
    }

    /** Selection bounds in the coordinates of [livePage], for transform maths. */
    private fun selectionBoundsLocal(): RectF? {
        val b = selectionBounds() ?: return null
        val o = originOf(livePage)
        return RectF(b.left - o[0], b.top - o[1], b.right - o[0], b.bottom - o[1])
    }

    // ---- input ---------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        RenderStats.recordDrawingTouch(event.actionMasked)
        RenderStats.recordInputDelay(
            (android.os.SystemClock.uptimeMillis() - event.eventTime).coerceAtLeast(0L)
        )
        inkFocusX = event.x; inkFocusY = event.y
        if(event.actionMasked==MotionEvent.ACTION_DOWN || event.actionMasked==MotionEvent.ACTION_MOVE)com.inkslate.core.RenderGate.touch(1800)
        val action = event.actionMasked

        if (action == MotionEvent.ACTION_DOWN) { stopFling(); clearHighlight() }
        trackVelocity(event)

        // The quick wheel is one uninterrupted stylus gesture. It must be claimed before music
        // tools, page turning or drawing inspect the event; the overlay that appears above this
        // view is only visual and this view remains owner of the pointer stream through pen-up.
        val quickIndex = event.actionIndex.coerceIn(0, event.pointerCount - 1)
        val quickTool = event.getToolType(quickIndex)
        val quickStylus = quickTool == MotionEvent.TOOL_TYPE_STYLUS ||
            quickTool == MotionEvent.TOOL_TYPE_ERASER
        if(action==MotionEvent.ACTION_POINTER_DOWN || action==MotionEvent.ACTION_DOWN &&
            (quickStylus || configFor(InputMode.TOUCH).tool!=Tool.PAN)) com.inkslate.core.Perform.dismissPreview()
        val quickButton = if (quickStylus) buttonIndexOf(event.buttonState) else 0
        if (action == MotionEvent.ACTION_DOWN && quickButton > 0 &&
            actionForButton(quickButton) == StylusButtonAction.QUICK_WHEEL
        ) {
            noteStylusButton(quickButton, event.getX(quickIndex), event.getY(quickIndex))
            quickWheelGestureActive = true
            onQuickActionWheelRequested?.invoke(event.getX(quickIndex), event.getY(quickIndex))
            return true
        }
        if (quickWheelGestureActive) {
            when (action) {
                MotionEvent.ACTION_MOVE -> onQuickActionWheelMoved?.invoke(event.x, event.y)
                MotionEvent.ACTION_UP -> {
                    quickWheelGestureActive = false
                    noteStylusButton(0, event.x, event.y)
                    onQuickActionWheelReleased?.invoke(event.x, event.y, false)
                }
                MotionEvent.ACTION_CANCEL -> {
                    quickWheelGestureActive = false
                    noteStylusButton(0, event.x, event.y)
                    onQuickActionWheelReleased?.invoke(event.x, event.y, true)
                }
            }
            return true
        }
        val circuitMode = when {
            quickButton != 0 -> null
            quickTool == MotionEvent.TOOL_TYPE_STYLUS -> InputMode.PEN
            quickTool == MotionEvent.TOOL_TYPE_FINGER -> InputMode.TOUCH
            quickTool == MotionEvent.TOOL_TYPE_MOUSE -> if (event.isButtonPressed(MotionEvent.BUTTON_SECONDARY))
                InputMode.MOUSE_RIGHT else InputMode.MOUSE
            else -> null
        }
        if (circuitTouch(event, circuitMode)) return true

        boxPress?.let { press -> handleBoxPress(event, press); return true }
        pressedGridControl?.let { control ->
            if (event.pointerCount >= 2) {
                pressedGridControl = null
            } else {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    pressedGridControl = null
                    val radius = com.inkslate.core.DesignConfig.current.noteGrid.touchTargetSizeDp * resources.displayMetrics.density / 2f
                    if (action == MotionEvent.ACTION_UP && hypot(event.x - control.x, event.y - control.y) <= radius) {
                        when (control.kind) {
                            GridControlKind.ADD_COLUMN -> addNoteGridColumn(control.cell.row)
                            GridControlKind.ADD_ROW -> addNoteGridRow(control.cell.row)
                            GridControlKind.REMOVE -> removeNoteGridSection(control.cell)
                            GridControlKind.BOX, GridControlKind.ROW -> Unit
                        }
                    }
                }
                return true
            }
        }
        if (action == MotionEvent.ACTION_DOWN && quickTool != MotionEvent.TOOL_TYPE_ERASER && quickButton == 0) {
            val mayMoveSections = circuitMode?.let(::gridCanSelect) ?: false
            val control = gridControlAt(event.x, event.y, grips = mayMoveSections)
            if (control != null && control.kind.isGrip) {
                boxPress = BoxPress(event.x, event.y, control)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            control?.let {
                pressedGridControl = it
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            if (mayMoveSections && liveBoxSelection().isNotEmpty()) {
                if (boxAt(event.x, event.y)?.let { it in selectedBoxes } == true) {
                    boxPress = BoxPress(event.x, event.y, null)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                // Touching anywhere else lets the chosen sections go, as a selection of ink does.
                clearBoxSelection()
            }
        }

        // A music tool in hand: one finger or the pen selects bars, cleans them up - it neither
        // writes nor turns the page. A second finger lets it go, and moves the page as ever.
        if (musicTouch(event)) return true

        // A filter is a movable viewport, so a two-finger gesture that begins inside one belongs
        // to that viewport. Claim it before the document transform recogniser can turn the same
        // touch into page zoom. Outside a filter, the ordinary page gesture remains unchanged.
        if (filterTransformIndex >= 0) {
            when (action) {
                MotionEvent.ACTION_MOVE -> updateLayerFilterTransform(event)
                MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> endLayerFilterTransform()
            }
            return true
        }
        if (event.pointerCount >= 2 &&
            (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_DOWN) &&
            tryBeginLayerFilterTransform(event)
        ) return true

        // Two fingers on the ruler adjust the ruler rather than the page. Without this
        // exception, the most natural way to grab a straightedge instead zooms the document.
        if (rulerTwoFinger) {
            when (action) {
                MotionEvent.ACTION_MOVE -> updateRulerTwoFinger(event)
                MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (action == MotionEvent.ACTION_CANCEL) rulerBeforePinch?.let(::setRulerModel)
                    endRulerTwoFinger()
                    gesturing = false
                    suppressDrawUntil = System.currentTimeMillis() + MULTITOUCH_GUARD_MS
                }
            }
            return true
        }

        if (event.pointerCount >= 2) {
            if ((action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_DOWN) &&
                tryBeginRulerTwoFinger(event)
            ) {
                abandonGesture()
                return true
            }
            abandonGesture()
            suppressDrawUntil = System.currentTimeMillis() + MULTITOUCH_GUARD_MS
            handleTransformGesture(event)
            return true
        }
        if (gesturing) {
            // any multi-touch sequence arms the guard, including while it is still running
            suppressDrawUntil = System.currentTimeMillis() + MULTITOUCH_GUARD_MS
            when (action) {
                // Only transform while two fingers remain. With one left the gesture is winding
                // down: swallow the events so the surviving finger cannot start drawing a stroke
                // halfway through a zoom.
                MotionEvent.ACTION_MOVE -> if (event.pointerCount >= 2) handleTransformGesture(event)
                MotionEvent.ACTION_POINTER_UP -> lastSpan = 0f
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    gesturing = false
                    if (action == MotionEvent.ACTION_UP) {
                        val (vx, vy) = releaseVelocity()
                        startFling(vx, vy, fromPanTool = false)
                    }
                    // This branch is how a pinch ends, and it bypasses onUp entirely. Without
                    // clearing here, the eraser ring stays on screen with nothing touching the
                    // glass, because nothing else ever runs to take it down.
                    abandonGesture()
                }
            }
            return true
        }

        val idx = event.actionIndex
        val toolType = event.getToolType(idx)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        val isFinger = toolType == MotionEvent.TOOL_TYPE_FINGER

        // Palm rejection: once a stylus is on the glass, skin contacts do nothing. Panning is
        // exempt - resting a hand while scrolling is not the problem palm rejection solves, and
        // blocking it makes a finger-pan profile unusable whenever the pen is nearby.
        val touchWantsToPan = touchConfig.tool == Tool.PAN
        if ((drawingIsStylus || hasStylusPointer(event)) && isFinger && !touchWantsToPan) {
            return true
        }

        // Music with its tools away: a finger only ever turns pages, whatever it is set to do
        // with the tools out. The pen still writes.
        if (!isStylus && toolType != MotionEvent.TOOL_TYPE_MOUSE &&
            (fingerTurn != null || (action == MotionEvent.ACTION_DOWN && turnsWithFinger()))
        ) {
            return onFingerTurn(event, action)
        }

        // Swap configs before anything reads them, so the very first sample of a stroke already
        // uses the right pen. Doing this after ACTION_DOWN would draw one frame with the wrong
        // tool every time you switched hands.
        //
        // A stylus switches the instant it lands, because it cannot be half of a two-finger
        // gesture. A finger does not: the first finger of a pinch arrives as an ordinary
        // ACTION_DOWN, and switching on it is what made scrolling or zooming silently change the
        // toolbar from Pen to Finger. The switch happens in commitPending() instead - the point
        // at which the touch is known to be a stroke rather than the start of a gesture.
        if (autoSwitchInput && action == MotionEvent.ACTION_DOWN && isStylus) {
            switchInputMode(InputMode.PEN)
        }

        // A mouse, when one is attached - a keyboard case, a desk setup - draws with its own two
        // pens rather than borrowing the stylus's, and its right button is a pen of its own
        // rather than a modifier on the left one. Same rule as the laptop, where it is the only
        // rule there is.
        if (autoSwitchInput && action == MotionEvent.ACTION_DOWN &&
            toolType == MotionEvent.TOOL_TYPE_MOUSE
        ) {
            val secondary = (event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0
            switchInputMode(if (secondary) InputMode.MOUSE_RIGHT else InputMode.MOUSE)
        }

        // The eraser tip always erases - that is what the far end of a pencil is. A pen button
        // does whatever the user has assigned to it, which for a held action stands in for the
        // current tool and for a one-shot action is handled on the press itself.
        //
        // Only the pen's own events say anything about the pen's buttons. A finger landing while
        // a button is held reports no buttons at all, and reading that as a release then a fresh
        // press would fire a one-shot action twice.
        val heldButton = if (isStylus) buttonIndexOf(event.buttonState) else 0
        if (isStylus) noteStylusButton(heldButton, event.getX(idx), event.getY(idx))
        val buttonAction = actionForButton(heldButton)
        // A held button brings its whole profile with it, so the stroke it draws is that profile's
        // colour, brush and width rather than the current pen's at a different tool.
        heldButtonConfig =
            if (heldButton > 0 && buttonAction.isHeld) configForButton(heldButton) else null
        val forceErase = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            buttonAction == StylusButtonAction.ERASE
        var t = when {
            forceErase -> Tool.ERASER
            isFinger && fingerServesText() -> Tool.PAN
            buttonAction == StylusButtonAction.PROFILE -> configForButton(heldButton).tool
            buttonAction.heldTool != null -> buttonAction.heldTool!!
            else -> tool
        }

        // A one-shot selection remains editable until the next contact outside its frame.
        // Restore before dispatch so that very contact starts the previous tool's gesture.
        if (action == MotionEvent.ACTION_DOWN && isStylus && t == Tool.SELECT &&
            leaveTemporarySelection(event.getX(idx), event.getY(idx))
        ) t = tool

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                // A finger arriving right after a pinch is almost always the tail of that
                // gesture. A stylus is deliberate, so it is never suppressed.
                if (!isStylus && System.currentTimeMillis() < suppressDrawUntil) return true
                gestureConfig = heldButtonConfig
                if (isStylus) {
                    onDown(event, idx, isStylus, t)
                } else {
                    // Hold the first finger until we know whether a second one is joining it.
                    discardPending()
                    pending = PendingTouch(
                        MotionEvent.obtain(event), idx, isStylus, forceErase,
                        System.currentTimeMillis()
                    )
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val p = pending
                if (p != null) {
                    p.moves.add(MotionEvent.obtain(event))
                    val movedFar = hypot(event.x - p.startX, event.y - p.startY) >= commitSlopPx
                    val heldLong = System.currentTimeMillis() - p.at >= COMMIT_HOLD_MS
                    if (movedFar || heldLong) commitPending()
                } else {
                    onMove(event, isStylus, t)
                }
            }
            MotionEvent.ACTION_UP -> {
                // A finger tapped near the left or right edge turns the page, where the app asks
                // for that (InkSheets does). Only a tap that never became a stroke - a finger
                // that landed and lifted without moving - so writing near the edge still writes,
                // and the pen never turns pages at all.
                val tapped = pending
                // The text tool is picked for the pen, but words are as often placed with a
                // finger. A finger has its own tool, so its tap used to pan or leave a dot.
                if (tapped != null && !tapped.isStylus && fingerServesText()) {
                    val x = tapped.startX
                    val y = tapped.startY
                    discardPending()
                    toDoc(x, y)
                    livePage = pageAtDoc(tmpPts[0], tmpPts[1])
                    toPage(x, y)
                    liveLayerMask = writeLayerMask(livePage, tmpPts[0], tmpPts[1])
                    onTextRequested?.invoke(TextRequest(livePage, tmpPts[0], tmpPts[1], textAt(tmpPts[0], tmpPts[1])))
                    return true
                }
                // A tap on a link opens it - text given a web address, or a link the PDF already
                // had - rather than making a dot. Not while placing text or selecting, where a tap
                // means those.
                if (tapped != null && tool != Tool.TEXT && tool != Tool.SELECT && onLinkTapped != null) {
                    linkAt(event.x, event.y)?.let { link ->
                        discardPending()
                        onLinkTapped?.invoke(link)
                        return true
                    }
                }
                // Not while the finger has been given a pen or eraser from the strip: then a tap is
                // a mark, a quick fix, and turning the page under it would lose the place.
                if (tapped != null && !tapped.isStylus && width > 0 && configFor(InputMode.TOUCH).tool == Tool.PAN) {
                    val at = event.x / width
                    // On a fitted page of music the left third turns back, the right third on,
                    // and the middle brings up or puts away the buttons; zoomed in, only the edges turn.
                    val fitted = fitWholePage && layout == PageLayout.SINGLE && !zoomedIn()
                    val share = if (fitted) com.inkslate.core.Perform.TAP_SIDE_SHARE else EDGE_TAP_SHARE
                    if (edgeTapTurns && (at < share || at >= 1f - share)) {
                        discardPending()
                        com.inkslate.core.Perform.run(
                            if (at > 0.5f) com.inkslate.core.PerformAction.NEXT_PAGE
                            else com.inkslate.core.PerformAction.PREVIOUS_PAGE
                        )
                        return true
                    }
                    if (fitWholePage && at >= share && at < 1f - share && centreTapped(event.y)) {
                        discardPending()
                        return true
                    }
                }
                // A tap has to keep working: placing a stamp, selecting an object, deselecting.
                // Committing can change hands, and so the tool; the gesture ends as it began.
                val ending = commitPending() ?: t
                if (live != null && liveKind == StrokeKind.FREEHAND && ending == Tool.DRAW) {
                    for (h in 0 until event.historySize) {
                        recordScribbleMotion(event.getHistoricalX(h), event.getHistoricalY(h), event.getHistoricalEventTime(h))
                    }
                    recordScribbleMotion(event.x, event.y, event.eventTime)
                }
                // A quick flick may cross the drag threshold only on the release sample.
                if (placeStart != null && (armedPlacement as? Placement.StampItem)?.kind?.isShape == true &&
                    ending != Tool.PAN && ending != Tool.ERASER
                ) onMove(event, drawingIsStylus, ending)
                if (grab == Grab.PARAMETER && hypot(event.x - grabStartView[0], event.y - grabStartView[1]) > 1f)
                    updateSelectGesture(event)
                if (grab == Grab.MOVE) {
                    clipboardTray?.receiving = overClipboard(event.x, event.y)
                    setDropToDelete(clipboardTray?.receiving != true && overToolbar(event.x, event.y))
                }
                onUp(cancelled = false, t = ending)
                clipboardTray?.receiving = false
                setDropToDelete(false)
                gestureConfig = null
            }
            MotionEvent.ACTION_CANCEL -> { abandonGesture(); gestureConfig = null }
        }
        armIndicatorWatchdog()
        return true
    }

    private fun onDown(e: MotionEvent, idx: Int, isStylus: Boolean, t: Tool) {
        // Resolve the page first: everything below works in that page's local coordinates.
        // Confining a gesture to one page keeps erasing and selecting predictable when several
        // pages are on screen at once.
        toDoc(e.x, e.y)
        livePage = pageAtDoc(tmpPts[0], tmpPts[1])
        if (layout.isContinuous && livePage != currentPage) {
            currentPage = livePage
            syncCurrentDims()
            onCurrentPageChanged?.invoke(livePage)
        }
        drawingPointerId = e.getPointerId(idx)
        drawingIsStylus = isStylus
        // Both widths are resolved once here; see [resolveDrawWidth].
        liveWidth = resolveDrawWidth()
        liveEraser = resolveEraserRadius()
        canvasGrowthThisGesture = 0
        lastX = e.x; lastY = e.y
        parent?.requestDisallowInterceptTouchEvent(true)

        toPage(e.x, e.y)
        if (recordLayerMask == 0) {
            recordLayerMask = AnnotationLayers.ONE
            visibleLayerMask = visibleLayerMask or AnnotationLayers.ONE
            onLayerOneAutoArmed?.invoke()
        }
        liveLayerMask = writeLayerMask(livePage, tmpPts[0], tmpPts[1])
        if (beginLayerFilterGesture(e.x, e.y, isStylus)) return

        rulerGrab = rulerHandleAt(e.x, e.y, isStylus)
        if (rulerGrab != Ruler.Grab.NONE) {
            toDoc(e.x, e.y)
            val o = originOf(rulerPage)
            rulerGrabOffset = floatArrayOf(tmpPts[0] - o[0], tmpPts[1] - o[1])
            return
        }

        val isDoubleTap = System.currentTimeMillis() - lastTapTime < 320 &&
            hypot(e.x - lastTapX, e.y - lastTapY) < 40f
        lastTapTime = System.currentTimeMillis(); lastTapX = e.x; lastTapY = e.y

        // Cropping owns every touch while it is on: the handles and the rectangle are the only
        // things a touch can mean, and letting a stray drag draw on the page underneath would
        // be a mark you then have to find and undo.
        if (cropTargetId != null) {
            toPage(e.x, e.y)
            val px = tmpPts[0]; val py = tmpPts[1]
            cropGrab = cropHandleAt(px, py)
            cropGrabAt[0] = px; cropGrabAt[1] = py
            invalidate()
            return
        }

        // An armed item gets first say over the touch, but only first say: see [Placement].
        if (armedPlacement != null) {
            toPage(e.x, e.y)
            if (armedPlacement is Placement.ImageItem) {
                placeStart = floatArrayOf(tmpPts[0], tmpPts[1])
                placing = RectF(tmpPts[0], tmpPts[1], tmpPts[0], tmpPts[1])
                invalidate()
                return
            }
            // A handle of what was just put down: size it without putting the item away.
            if (selection.isNotEmpty() && handleAt(e.x, e.y) != Grab.NONE) {
                placementGrab = true
                beginSelectGesture(e, doubleTap = false)
                invalidate()
                return
            }
            placeStart = floatArrayOf(tmpPts[0], tmpPts[1])
            placing = RectF(tmpPts[0], tmpPts[1], tmpPts[0], tmpPts[1])
            placeDown?.recycle()
            placeDown = MotionEvent.obtain(e)
            placeDownIdx = idx
            placeDownStylus = isStylus
            return
        }

        when (t) {
            Tool.ERASER -> {
                erasedThisGesture = ArrayList()
                addedThisGesture = ArrayList()
                rememberEraseGridCells()
                eraserCursor = floatArrayOf(e.x, e.y)
                eraseAt(e.x, e.y)
            }
            Tool.TEXT -> {
                // Nothing opens until the pen lifts: a press that moves is carrying the text under
                // it, and a window opened mid-press took the rest of the gesture with it.
                toPage(e.x, e.y)
                textPress = floatArrayOf(tmpPts[0], tmpPts[1], e.x, e.y)
                textPressed = textAt(tmpPts[0], tmpPts[1])
            }
            Tool.PAN -> {
                // nothing to set up: the drag itself is the gesture
                stopFling()
                turnDrag = !isStylus && turnsWithFinger()
                turnDragX = 0f
            }
            Tool.REGION -> {
                liveKind = StrokeKind.RECT
                live = ArrayList()
                resetStrokeFilters()
                rulerEngaged = false
                appendLive(e.x, e.y, e.pressure, isStylus, Tool.RECT, e.eventTime)
            }
            Tool.SELECT -> beginSelectGesture(e, isDoubleTap)
            Tool.TABLE -> {
                liveKind = StrokeKind.TABLE
                live = ArrayList()
                resetStrokeFilters()
                rulerEngaged = false
                appendLive(e.x, e.y, e.pressure, isStylus, t, e.eventTime)
            }
            else -> {
                liveKind = kindFor(t)
                live = ArrayList()
                resetStrokeFilters()
                toPage(e.x, e.y)
                rulerEngaged = t == Tool.DRAW && projectOntoRuler(tmpPts[0], tmpPts[1]) != null
                appendLive(e.x, e.y, e.pressure, isStylus, t, e.eventTime)
            }
        }
        invalidate()
    }

    private fun onMove(e: MotionEvent, isStylus: Boolean, t: Tool) {
        if (e.getPointerId(0) != drawingPointerId) return

        if (filterGrabIndex >= 0) {
            dragLayerFilter(e.x, e.y)
            return
        }

        if (cropTargetId != null) {
            if (cropGrab != 0) {
                toPage(e.x, e.y)
                dragCrop(tmpPts[0], tmpPts[1])
                invalidate()
            }
            return
        }

        if (placementGrab) {
            updateSelectGesture(e)
            invalidate()
            return
        }

        val down = placeDown
        if (down != null) {
            if (hypot(e.x - down.x, e.y - down.y) < placeTapSlopPx) return
            placeDown = null
            val held = armedPlacement
            val drags = t != Tool.PAN && t != Tool.ERASER
            // Anything else in hand is dragged out to the size it should be, which is the thing
            // a tap cannot say. It stays in hand either way; writing means putting it down first.
            if (held != null && drags) {
                down.recycle()
                onMove(e, isStylus, t)
                return
            }
            placeStart = null
            if (t == Tool.PAN || (held != null && t == Tool.ERASER)) {
                armedPlacement = null
                onDown(down, placeDownIdx, placeDownStylus, t)
                armedPlacement = held
            } else {
                disarmPlacement()
                clearSelection()
                onDown(down, placeDownIdx, placeDownStylus, t)
            }
            down.recycle()
        }

        placeStart?.let { start ->
            toPage(e.x, e.y)
            val stamp = armedPlacement as? Placement.StampItem
            if (stamp != null && stamp.kind.isShape) {
                shapeDraft = ShapeDraft(stamp.kind, start[0], start[1], tmpPts[0], tmpPts[1], snapShapes)
                invalidate()
                return
            }
            placing = RectF(
                min(start[0], tmpPts[0]), min(start[1], tmpPts[1]),
                max(start[0], tmpPts[0]), max(start[1], tmpPts[1])
            )
            invalidate()
            return
        }


        if (rulerGrab != Ruler.Grab.NONE) {
            toDoc(e.x, e.y)
            val o = originOf(rulerPage)
            val px = tmpPts[0] - o[0]
            val py = tmpPts[1] - o[1]
            rulerModel()?.let { ruler ->
                setRulerModel(ruler.dragged(rulerGrab, px - rulerGrabOffset[0], py - rulerGrabOffset[1]))
            }
            rulerGrabOffset = floatArrayOf(px, py)
            return
        }

        when {
            t == Tool.PAN && turnDrag -> {
                // Sideways is only ever a page turn, decided when the finger lifts: the page itself
                // never slides left or right. Up and down still scroll a page read up close.
                val dx = e.x - lastX
                val dy = e.y - lastY
                turnDragX += dx
                if (zoomedIn() && dy != 0f) {
                    pageToView.postTranslate(0f, dy)
                    clampTranslation(); syncInverse(); scheduleDetail(); invalidate()
                }
                lastX = e.x; lastY = e.y
                return
            }
            t == Tool.PAN -> {
                val before = reachOnScreen()
                pageToView.postTranslate(e.x - lastX, e.y - lastY)
                lastX = e.x; lastY = e.y
                scheduleDetail()
                clampTranslation(heldFrom = before); syncInverse(); reportVisiblePages()
                onTransformChanged?.invoke()
                invalidate()
                return
            }
            t == Tool.ERASER -> {
                // Walk the interpolated path so a fast swipe cannot skip strokes, but gather the
                // points first and erase along all of them in a single pass over the page.
                val steps = max(1, (hypot(e.x - lastX, e.y - lastY) / 6f).toInt())
                eraseScratch.clear()
                for (i in 1..steps) {
                    val f = i.toFloat() / steps
                    toPage(lastX + (e.x - lastX) * f, lastY + (e.y - lastY) * f)
                    eraseScratch.add(tmpPts[0]); eraseScratch.add(tmpPts[1])
                }
                eraseAlong(eraseScratch)
                eraserCursor = floatArrayOf(e.x, e.y)
                lastX = e.x; lastY = e.y
            }
            t == Tool.SELECT -> updateSelectGesture(e)
            t == Tool.REGION -> {
                appendLive(e.x, e.y, e.pressure, isStylus, Tool.RECT)
            }
            t == Tool.TEXT -> moveTextPress(e)
            else -> {
                // Stylus digitisers report far faster than the display refreshes; consuming the
                // historical samples is most of the smoothness win on handwriting.
                for (h in 0 until e.historySize) {
                    appendLive(e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalPressure(h), isStylus, t, e.getHistoricalEventTime(h))
                }
                appendLive(e.x, e.y, e.pressure, isStylus, t, e.eventTime)
                invalidateSegment(lastX, lastY, e.x, e.y)
                lastX = e.x; lastY = e.y
                return
            }
        }
        invalidate()
    }

    /**
     * Put the armed item down.
     *
     * A drag defines the space it fills; a tap gets a sensible default centred where you tapped.
     * Stamps keep their natural proportions inside whatever was drawn, because a number line
     * squashed to a square is not a number line.
     */
    private fun finishPlacement() {
        val item = armedPlacement
        val start = placeStart
        placeStart = null
        val box = placing
        placing = null
        if (item == null || start == null || box == null) { invalidate(); return }

        val draft = shapeDraft
        shapeDraft = null
        val dragged = box.width() > placeSlopPt && box.height() > placeSlopPt

        val rawBuilt: List<Stroke> = when (item) {
            is Placement.StampItem -> if (draft != null) {
                if (!draft.valid || draft.kind != item.kind) { invalidate(); return }
                val result = draft.build(livePage, item.options, ids.next()) { ids.next() }
                onStampSized?.invoke(item.kind, draft.size, draft.height)
                result
            } else {
                val aspect = Stamps.aspectFor(item.kind, item.options)
                // The size it was last used at, or a size that suits the page it is going on.
                var w = if (item.options.size > 0f) item.options.size else when (item.kind) {
                    Stamps.Kind.LINE -> pageWidthPt * 0.2f
                    Stamps.Kind.BOX, Stamps.Kind.OVAL -> pageWidthPt * 0.16f
                    Stamps.Kind.CHECK, Stamps.Kind.CROSS, Stamps.Kind.STAR -> pageWidthPt * 0.05f
                    else -> pageWidthPt * 0.42f
                }
                var h = ShapeDraft.tapHeight(item.kind, item.options, w, snapShapes)
                val maxH = pageHeightPt * 0.30f
                if (item.options.size <= 0f && h > maxH) { w *= maxH / h; h = maxH }
                val bounds =
                    if (dragged) fitAspect(box, aspect, start[0], start[1])
                    else RectF(start[0] - w / 2f, start[1] - h / 2f, start[0] + w / 2f, start[1] + h / 2f)
                // A size dragged out is the size that stamp is wanted at from now on.
                if (dragged) onStampSized?.invoke(item.kind, bounds.width(), bounds.height())
                buildStamp(item.kind, bounds, livePage, item.options, ids.next()) { ids.next() }
            }
            is Placement.ImageItem -> {
                val bounds = if (dragged) fitAspect(box, item.aspect, start[0], start[1]) else {
                    // a tap gets something big enough to see, in the picture's own proportions
                    var w = pageWidthPt * 0.45f
                    var h = w / item.aspect
                    val maxH = pageHeightPt * 0.45f
                    if (h > maxH) { h = maxH; w = h * item.aspect }
                    RectF(start[0] - w / 2f, start[1] - h / 2f, start[0] + w / 2f, start[1] + h / 2f)
                }
                listOf(
                    Stroke(
                        id = ids.next(), kind = StrokeKind.IMAGE, color = Color.BLACK,
                        baseWidth = 1f,
                        points = listOf(
                            InkPoint(bounds.left, bounds.top, 1f),
                            InkPoint(bounds.right, bounds.bottom, 1f)
                        ),
                        imageId = item.imageId, pageIndex = livePage, opacity = 1f,
                        updatedUtc = now()
                    )
                )
            }
            is Placement.TextItem -> {
                // Height drives the type size, which is the intuitive mapping: drag a tall box and
                // you get a big symbol. A plain tap gets the current pen's size, scaled up enough
                // to read as a symbol rather than a stroke.
                val size = if (dragged) box.height().coerceIn(6f, 400f)
                else (liveWidth * 8f).coerceIn(14f, 72f)
                val x = if (dragged) box.left else start[0]
                val y = if (dragged) box.top else start[1] - size / 2f
                listOf(
                    Stroke(
                        id = ids.next(), kind = StrokeKind.TEXT, color = color, baseWidth = 1f,
                        points = listOf(InkPoint(x, y, 1f)),
                        text = item.text, textSize = size,
                        pageIndex = livePage, opacity = opacity, updatedUtc = now()
                    )
                )
            }
        }

        val targetMask = writeLayerMask(livePage, start[0], start[1])
        val built = rawBuilt.map { it.copy(layerMask = targetMask) }
        if (built.isEmpty()) { invalidate(); return }
        // A picture goes down once. Stamps and symbols stay armed, because a page of them is a
        // series of taps; there is only ever one of a given photograph.
        if (item is Placement.ImageItem) {
            armedPlacement = null
            onPlacementChanged?.invoke(null)
        }
        strokes.addAll(built)
        growCanvasForAll(built)
        pushOp(Op(built, emptyList()))
        selection.clear(); built.forEach { selection.add(it.id) }
        onSelectionChanged?.invoke(selectionCount())
        changed()
    }

    /** Largest rectangle of the given aspect that fits inside [box], centred in it. */
    /**
     * Shrinks [box] to [aspect], keeping the corner the drag started from exactly where it was
     * put and moving only the opposite one.
     *
     * The anchor matters more than it looks. Fitting the aspect and then re-centring on the box
     * makes the first point you placed drift as you drag the second, because the correction is
     * shared between both corners - so the stamp never lands where you started it, and placement
     * feels wobbly. Pinning [anchorX], [anchorY] makes the first touch a commitment: it is the
     * corner, and the drag only ever decides the size.
     */
    private fun fitAspect(box: RectF, aspect: Float, anchorX: Float, anchorY: Float): RectF {
        if (aspect <= 0f) return RectF(box)
        var w = box.width()
        var h = w / aspect
        if (h > box.height()) { h = box.height(); w = h * aspect }
        // The box is the normalised span of the two points, so the anchor is whichever corner it
        // started from - left or right, top or bottom.
        val left = if (anchorX <= box.centerX()) anchorX else anchorX - w
        val top = if (anchorY <= box.centerY()) anchorY else anchorY - h
        return RectF(left, top, left + w, top + h)
    }

    private fun onUp(cancelled: Boolean, t: Tool) {
        if (filterGrabIndex >= 0) {
            filterGrabIndex = -1
            filterGrabHandle = 0
            drawingPointerId = -1
            drawingIsStylus = false
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
            return
        }
        if (cropTargetId != null) {
            // The crop is not committed here. It is committed from the toolbar, so the rectangle
            // can be adjusted over several drags before anything is decided.
            cropGrab = 0
            drawingPointerId = -1
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
            return
        }

        if (placementGrab) {
            placementGrab = false
            endSelectGesture(cancelled)
            drawingPointerId = -1
            drawingIsStylus = false
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
            return
        }

        if (placeStart != null) {
            placeDown?.recycle()
            placeDown = null
            if (cancelled) { placeStart = null; placing = null; invalidate() }
            else finishPlacement()
            drawingPointerId = -1
            drawingIsStylus = false
            // Release the parent as every other exit from this method does. Leaving it held means
            // the next gesture that should have scrolled the surrounding UI does nothing instead.
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
            return
        }

        if (rulerGrab != Ruler.Grab.NONE) {
            rulerGrab = Ruler.Grab.NONE
            drawingPointerId = -1
            parent?.requestDisallowInterceptTouchEvent(false)
            return
        }
        if (t == Tool.PAN && turnDrag) {
            turnDrag = false
            val (vx, _) = releaseVelocity()
            val far = width * SWIPE_TURN_SHARE
            val dir = when {
                cancelled -> 0
                turnDragX < -far || (vx < -SWIPE_TURN_SPEED && turnDragX < -24f) -> 1
                turnDragX > far || (vx > SWIPE_TURN_SPEED && turnDragX > 24f) -> -1
                else -> 0
            }
            turnDragX = 0f
            if (dir != 0) {
                com.inkslate.core.Perform.run(
                    if (dir > 0) com.inkslate.core.PerformAction.NEXT_PAGE else com.inkslate.core.PerformAction.PREVIOUS_PAGE
                )
            }
            drawingPointerId = -1
            drawingIsStylus = false
            parent?.requestDisallowInterceptTouchEvent(false)
            return
        }
        if (t == Tool.PAN) {
            if (!cancelled) {
                val (vx, vy) = releaseVelocity()
                startFling(vx, vy, fromPanTool = true)
            }
            drawingPointerId = -1
            drawingIsStylus = false
            parent?.requestDisallowInterceptTouchEvent(false)
            return
        }
        when (t) {
            Tool.ERASER -> {
                if (erasedThisGesture.isNotEmpty() || circuitBeforeErase != null) {
                    pushEraseOp(); changed()
                }
                eraserCursor = null
            }
            Tool.REGION -> {
                val pts = live
                live = null
                if (!cancelled && pts != null && pts.size >= 2) {
                    val r = RectF(
                        min(pts[0].x, pts[1].x), min(pts[0].y, pts[1].y),
                        max(pts[0].x, pts[1].x), max(pts[0].y, pts[1].y)
                    )
                    // ignore an accidental tap, which would capture a sliver of nothing
                    if (r.width() > 8f && r.height() > 8f) onRegionCaptured?.invoke(livePage, r)
                }
                invalidate()
            }
            Tool.SELECT -> endSelectGesture(cancelled)
            Tool.TEXT -> endTextPress(cancelled)
            else -> commitLive(cancelled)
        }
        drawingPointerId = -1
        drawingIsStylus = false
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun kindFor(t: Tool) = when (t) {
        Tool.LINE -> StrokeKind.LINE
        Tool.ARROW -> StrokeKind.ARROW
        Tool.RECT -> StrokeKind.RECT
        Tool.ELLIPSE -> StrokeKind.ELLIPSE
        Tool.TABLE -> StrokeKind.TABLE
        else -> StrokeKind.FREEHAND
    }

    /**
     * Clear the eraser ring and any half-built stroke.
     *
     * Hover events stop arriving when the pen is lifted away, and a cancelled gesture never
     * reaches ACTION_UP, so without this the indicator can sit on screen indefinitely with
     * nothing near the glass.
     */
    /**
     * Last-resort sweep for indicators left behind.
     *
     * Hover-exit is not reliably delivered by every OEM pen implementation, and a gesture can end
     * in ways the touch stream does not describe. Rather than enumerate those cases, this simply
     * notices that nothing has been on the glass for a while and takes the indicator down.
     */
    private val indicatorWatchdog = Runnable {
        if (drawingPointerId == -1 && !gesturing) clearTransientIndicators()
    }

    private fun armIndicatorWatchdog() {
        removeCallbacks(indicatorWatchdog)
        if (eraserCursor != null || live != null) {
            postDelayed(indicatorWatchdog, INDICATOR_TIMEOUT_MS)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pressedGridControl = null
        // Home, Settings and another tab should not compete with an invisible document. The
        // index is derived state, so dropping an unfinished request is safe; it is rebuilt after
        // this view is attached again.
        indexWorkEnabled = false
        regionBuildVersions.clear()
        pageIndexDirty = true
        renderedInk?.close(); renderedInk = null
        model.detach(this)
        marksStop?.invoke(); marksStop = null
        stopFling()
        velocityTracker?.recycle()
        velocityTracker = null
        endRulerTwoFinger()
        removeCallbacks(detailRequest)
        clearDetail()
        musicMarkRasters.clear()
        musicMarkPictures.clear()
        removeCallbacks(indicatorWatchdog)
        eraserCursor = null
        live = null
        clearNoteGridPreview()
    }

    private fun clearTransientIndicators() {
        clearNoteGridPreview()
        if (eraserCursor != null || live != null) {
            eraserCursor = null
            live = null
            invalidate()
        }
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        inkFocusX = event.x; inkFocusY = event.y
        if (circuitInput.routingWire && !circuitInput.isPressed &&
            (circuitGestureMode == InputMode.PEN && event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                circuitGestureMode?.isMouse == true && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
        ) {
            if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) circuitInput.cancelPress()
            else circuitInput.page?.let { page ->
                circuitInput.hover(page, circuitPoint(page, event.x, event.y), circuitTouchRadius())
            }
            invalidate()
        }
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) clearTransientIndicators()
        armIndicatorWatchdog()
        return super.onHoverEvent(event)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) clearTransientIndicators()
    }

    /**
     * Abandon whatever the pointer was doing and clear every transient indicator.
     *
     * Called when a gesture is superseded (a second finger arrives) or cancelled, neither of
     * which reaches [onUp]. Any strokes already erased in this gesture are still committed to the
     * undo stack: they are gone from the page either way, and silently dropping the undo entry
     * would make them unrecoverable.
     */
    /**
     * Act on a held first touch, replaying everything that happened while it was held.
     *
     * Order matters: the down is delivered first so the stroke starts at the right point and on
     * the right page, then each buffered move in the order it arrived.
     */
    private fun commitPending(): Tool? {
        val p = pending ?: return null
        pending = null
        // This is the moment the touch is known to be a stroke and not the first finger of a
        // pinch, so it is the moment the profile may switch. Resolving the tool afterwards
        // matters: it has to come from the profile the stroke will actually be drawn with.
        val forText = !p.isStylus && fingerServesText()
        if (autoSwitchInput && !p.isStylus && !forText) switchInputMode(InputMode.TOUCH)
        var t = if (p.forceErase) Tool.ERASER else if (forText) Tool.PAN else tool
        // A finger leaves a temporary selection the same way the pen does: by touching elsewhere.
        if (t == Tool.SELECT && leaveTemporarySelection(p.startX, p.startY)) t = tool
        onDown(p.down, p.pointerIndex, p.isStylus, t)
        for (m in p.moves) onMove(m, p.isStylus, t)
        p.recycle()
        return t
    }

    private fun switchInputMode(wanted: InputMode) {
        if (wanted == activeMode) return
        activeMode = wanted
        // Finger panning is an interaction, not a request to edit the finger profile. Keep the
        // pen's controls visible while the other hand moves the paper. Touch drawing and erasing
        // still select the touch profile as before.
        if (wanted != InputMode.TOUCH || touchConfig.tool != Tool.PAN) {
            onInputModeChanged?.invoke(wanted)
        }
    }

    /** Throw away a held touch. Nothing was drawn, so there is nothing to undo. */
    private fun discardPending() {
        pending?.recycle()
        pending = null
    }

    private fun abandonGesture() {
        rulerGrab = Ruler.Grab.NONE
        clipboardTray?.receiving = false
        setDropToDelete(false)
        clearNoteGridPreview()
        liveNoteGridCell = null
        // A held touch never happened, so a second finger arriving costs nothing at all: no mark
        // on the page, and no cleared selection to get back.
        discardPending()
        if (fingerTurn != null) { fingerTurn = null; settleBack() }
        gestureConfig = null

        // A part-drawn placement box is discarded, but the item stays armed: a pinch in the
        // middle of positioning something is a change of view, not a change of mind.
        placeStart = null
        placing = null
        placeDown?.recycle()
        placeDown = null
        placementGrab = false
        shapeDraft = null
        filterGrabIndex = -1
        filterGrabHandle = 0
        filterTransformIndex = -1
        filterTransformStart = null

        // An interrupted drag is a different matter. The strokes have already been moved, and
        // clearing the gesture without putting them back would leave the selection somewhere the
        // user did not choose, with no undo entry to recover from.
        if (grab == Grab.PARAMETER && selectionAtGrab.isNotEmpty()) {
            replaceStrokes(selectedStrokes(), selectionAtGrab)
            selection.clear()
            selectionAtGrab.forEach { selection.add(it.id) }
            contentMoved()
        } else if (grab != Grab.NONE && selectionAtGrab.isNotEmpty()) {
            selectionAtGrab.forEach { orig ->
                val i = strokes.indexOfFirst { it.id == orig.id }
                if (i >= 0) strokes[i] = orig
            }
            contentMoved()
        }
        circuitAtGrab = null
        circuitPickPreview = null

        if (erasedThisGesture.isNotEmpty() || circuitBeforeErase != null) {
            pushEraseOp()
            onContentChanged?.invoke()
        }
        live = null
        eraserCursor = null
        marquee = null
        if (textPress != null) {
            textPress = null
            textPressed = null
            if (grab == Grab.MOVE) { selection.clear(); onSelectionChanged?.invoke(0) }
        }
        grab = Grab.NONE
        selectionAtGrab = emptyList()
        velocityTracker?.recycle()
        velocityTracker = null
        drawingPointerId = -1
        drawingIsStylus = false
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun hasStylusPointer(e: MotionEvent): Boolean {
        for (i in 0 until e.pointerCount) {
            val ty = e.getToolType(i)
            if (ty == MotionEvent.TOOL_TYPE_STYLUS || ty == MotionEvent.TOOL_TYPE_ERASER) return true
        }
        return false
    }

    // ---- freehand and shape building ----------------------------------------

    /**
     * Clear the input filters so a new stroke starts clean.
     *
     * Leaving these set carries the previous stroke's position and width into the next one. It is
     * most obvious when switching between pen and finger, whose widths differ a lot: the new
     * stroke opens at the old width and tapers down, producing a blob with a tail.
     */
    /**
     * Whether the stroke in progress is being ruled.
     *
     * Latched at the first sample rather than tested per point. Without the latch a stroke that
     * merely passes near the ruler snaps straight halfway along, which is not something a
     * physical straightedge can do to you.
     */
    private var rulerEngaged = false

    private fun resetStrokeFilters() {
        clearNoteGridPreview()
        liveNoteGridCell = null
        scribbleMotion.clear()
        lastVelWidth = 0f
        smoothedX = Float.NaN
        smoothedY = Float.NaN
        lastWidth = Float.NaN
    }

    private fun recordScribbleMotion(vx: Float, vy: Float, timeMillis: Long) {
        val density = resources.displayMetrics.density
        scribbleMotion.add(ScribbleErase.MotionSample(vx / density, vy / density, timeMillis))
    }

    private fun appendLive(vx: Float, vy: Float, pressure: Float, isStylus: Boolean, t: Tool, timeMillis: Long? = null) {
        val l = live ?: return
        // Record before filtering, simplification, ruler snapping or page-coordinate conversion.
        if (t == Tool.DRAW && timeMillis != null) recordScribbleMotion(vx, vy, timeMillis)
        toPage(vx, vy)
        var px = tmpPts[0]; var py = tmpPts[1]

        if (t != Tool.DRAW) {
            // shapes and tables keep only origin plus current corner
            if (l.isEmpty()) { l.add(InkPoint(px, py, liveWidth)); updateNoteGridPreview(); return }
            if (snapShapes) {
                val snapped = Stroke.snapShape(liveKind, l[0].x, l[0].y, px, py)
                px = snapped.first; py = snapped.second
            }
            if (l.size == 1) l.add(InkPoint(px, py, liveWidth))
            else l[1] = InkPoint(px, py, liveWidth)
            updateNoteGridPreview()
            return
        }

        // A ruler guides the pen the way a physical one does: near enough counts, and the
        // line comes out straight regardless of the wobble in the hand holding it. Only for a
        // stroke that started against the edge - see [rulerEngaged].
        if (rulerEngaged) {
            projectOntoRuler(px, py, unbounded = true)?.let { snapped ->
                px = snapped[0]; py = snapped[1]
            }
        }

        // ---- position filtering ----
        // Exponential filter over the incoming samples. Raw digitiser output is noisy enough to
        // look shaky; over-filtering makes ink lag the nib and rounds off corners, which is
        // precisely why the amount is a user setting rather than a constant.
        //
        // The response is a power curve rather than a straight line, so that the ends of the
        // slider are worth having. At 0 the ink is the digitiser's own samples, untouched; at 1
        // it trails the nib heavily and comes out glassy. The middle stays close to where it was,
        // because that is where the sensible settings live.
        val alpha = (1f - smoothing).coerceIn(0f, 1f).pow(0.7f).coerceAtLeast(0.02f)
        if (smoothedX.isNaN()) { smoothedX = px; smoothedY = py }
        smoothedX += (px - smoothedX) * alpha
        smoothedY += (py - smoothedY) * alpha
        px = smoothedX; py = smoothedY

        // ---- width ----
        // The brush's range, stretched by the user's expressiveness setting.
        val dyn = config.dynamics.coerceIn(0f, 3f)
        val brushMin = brush.minFactorAt(dyn)
        val brushMax = brush.maxFactorAt(dyn)
        val raw = when {
            !brush.isVariableWidth -> liveWidth
            isStylus && pressureEnabled && pressure > 0f -> {
                // The user's own curve replaces the brush's default response, but the brush still
                // decides how far the width can travel - a highlighter stays flat whatever the
                // curve says.
                val p = pressure.coerceIn(0f, 1f)
                val shaped = Math.pow(p.toDouble(), config.pressureGamma.toDouble()).toFloat()
                val lo = minOf(maxOf(brushMin, config.pressureMin), brushMax)
                val byPressure = liveWidth * (lo + (brushMax - lo) * shaped)
                // Speed thins the line on top of pressure, for the brushes that ask for it.
                // Pressure alone draws evenly and deliberately; handwriting is fast down the
                // long strokes and slow through the turns, and this is what puts that back.
                byPressure * speedFactor(px, py, l, brush.speedTaper)
            }
            else -> velocityWidth(liveWidth, px, py, l, brushMin, brushMax)
        }
        // Widths get their own gentler filter: pressure data is steppy on most digitisers, and
        // unfiltered it shows up as visible banding along the stroke.
        val w = if (lastWidth.isNaN()) raw else lastWidth + (raw - lastWidth) * 0.35f
        lastWidth = w

        // A canvas makes room while the stroke is still being drawn, so writing off the edge of
        // the page simply works rather than ending in a jump.
        //
        // Strictly bounded, because this is a feedback loop by nature: growing puts more page
        // under the pen, which is exactly where the pen already is. One stroke may add at most
        // [MAX_GROWTH_PER_GESTURE] steps; past that the room appears when the stroke is finished
        // and its real extent is known, which is bounded by how far the hand actually moved.
        // Without the cap, a single flick across a zoomed-out canvas made a page hundreds of feet
        // long in half a second.
        canvas?.let { c ->
            if (canvasGrowthThisGesture < MAX_GROWTH_PER_GESTURE &&
                (px < c.left + CANVAS_EDGE_PT || py < c.top + CANVAS_EDGE_PT ||
                    px > c.right - CANVAS_EDGE_PT || py > c.bottom - CANVAS_EDGE_PT)
            ) {
                val before = canvas
                growCanvasFor(RectF(px, py, px, py))
                if (canvas != before) canvasGrowthThisGesture++
            }
        }

        // Sample spacing scales with zoom, so detail survives when zoomed in and files stay
        // small when zoomed out.
        val minStep = (0.7f / currentScale().coerceAtLeast(0.05f)).coerceIn(0.12f, 2.5f)
        val last = l.lastOrNull()
        if (last != null && hypot(px - last.x, py - last.y) < minStep) return
        l.add(InkPoint(px, py, w))
        updateNoteGridPreview()
    }

    /**
     * Fallback for finger and non-pressure styluses: fast movement thins the line, slow movement
     * thickens it. Damped hard, or handwriting looks like a seismograph.
     */
    private fun velocityWidth(
        base: Float, px: Float, py: Float, l: List<InkPoint>,
        brushMin: Float, brushMax: Float
    ): Float {
        val resp = brush.velocityResponse
        if (resp < 0.02f) return base
        val last = l.lastOrNull() ?: return base
        val speed = hypot(px - last.x, py - last.y) * currentScale()
        val fast = (speed / 26f).coerceIn(0f, 1f)
        val factor = brushMax - (brushMax - brushMin) * fast * resp
        return base * factor.coerceAtLeast(brushMin)
    }

    /**
     * Width multiplier from how fast the nib is moving, 0 to 1 of [amount].
     *
     * Damped hard and clamped: an undamped speed sensor turns handwriting into a seismograph,
     * which is the trap the velocity fallback already had to be pulled out of once.
     */
    private fun speedFactor(px: Float, py: Float, l: List<InkPoint>, amount: Float): Float {
        if (amount < 0.02f) return 1f
        val last = l.lastOrNull() ?: return 1f
        val speed = hypot(px - last.x, py - last.y) * currentScale()
        val fast = (speed / 30f).coerceIn(0f, 1f)
        return 1f - amount * 0.55f * fast
    }

    private fun commitLive(cancelled: Boolean) {
        val l = live
        val gridCell = liveNoteGridCell
        liveNoteGridCell = null
        clearNoteGridPreview()
        val motion = scribbleMotion.toList()
        scribbleMotion.clear()
        live = null
        if (cancelled || l.isNullOrEmpty()) return
        if (liveKind != StrokeKind.FREEHAND && l.size < 2) return
        if (liveKind != StrokeKind.FREEHAND) {
            val r = RectF(min(l[0].x, l[1].x), min(l[0].y, l[1].y), max(l[0].x, l[1].x), max(l[0].y, l[1].y))
            if (r.width() < 2f && r.height() < 2f) return    // stray tap, not a shape
        }
        val isTable = liveKind == StrokeKind.TABLE
        val s = Stroke(
            id = ids.next(), kind = liveKind, color = color,
            baseWidth = if (isTable) max(0.8f, liveWidth * 0.6f) else liveWidth,
            pageIndex = livePage,
            points = l, brush = brush.stored, dash = dash,
            roundMarker = liveKind == StrokeKind.FREEHAND && brush.isHighlighter,
            fill = fillStyle, fillColor = fillColor, opacity = opacity,
            textSize = textSize,
            rows = if (isTable) newTableRows else 0,
            cols = if (isTable) newTableCols else 0,
            cells = if (isTable) List(newTableRows * newTableCols) { "" } else emptyList(),
            layerMask = liveLayerMask,
            updatedUtc = now()
        )
        // What was drawn is what is kept. Tidying rough shapes into lines and circles was an
        // option once; it rewrote handwriting on its own, and it is gone.
        val finished = s

        // A scratch is only consumed when it actually crosses existing ink. That second check is
        // important: a fast zig-zag written in empty space remains exactly what the user drew.
        if (scribbleErase && liveKind == StrokeKind.FREEHAND && !finished.isHighlighter &&
            ScribbleErase.isScribble(l, motion, scribbleSensitivity, scribbleMinimumSpeedDpPerSecond)
        ) {
            erasedThisGesture = ArrayList()
            addedThisGesture = ArrayList()
            rememberEraseGridCells()
            val path = ArrayList<Float>(l.size * 2)
            l.forEach { p -> path.add(p.x); path.add(p.y) }
            val previousReach = liveEraser
            // Unlike the eraser tool, a scratch has no visible radius cursor. Its reach must
            // match the drawn line, otherwise empty space beside ink can silently delete it.
            liveEraser = finished.baseWidth / 2f
            try {
                // A table is never scratched out: writing in its cells crosses its lines all the
                // time, and only the eraser itself takes one away.
                eraseAlong(path) { it.kind == StrokeKind.TABLE }
            } finally {
                liveEraser = previousReach
            }
            if (erasedThisGesture.isNotEmpty()) {
                pushEraseOp()
                invalidate()
                return
            }
        }

        // A highlighter dragged across a line becomes clean bars over the words it crossed.
        // Falls back to the freehand stroke when there is no text layer, which is what a scanned
        // page will be - snapping to nothing would silently erase the mark.
        if (snapHighlighterToText && com.inkslate.core.TextSearch.isHighlightSwipe(finished)) {
            val bars = textSnapper?.invoke(
                livePage, finished.points.map { it.x to it.y }
            ).orEmpty()
            if (bars.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val replacements = bars.map { r ->
                    Stroke(
                        id = ids.next(), kind = StrokeKind.FREEHAND, color = finished.color,
                        baseWidth = r.height().coerceAtLeast(4f),
                        points = listOf(
                            InkPoint(r.left, r.centerY(), r.height()),
                            InkPoint(r.right, r.centerY(), r.height())
                        ),
                        brush = BrushType.HIGHLIGHTER, opacity = finished.opacity,
                        pageIndex = livePage, layerMask = finished.layerMask, updatedUtc = now
                    )
                }
                strokes.addAll(replacements)
                pushOp(Op(replacements, emptyList()))
                changed()
                return
            }
        }
        strokes.add(finished)
        pushOp(Op(listOf(finished), emptyList()), gridCell?.let { mapOf(finished.id to it) }.orEmpty())
        growCanvasForAll(listOf(finished)); changed()
    }

    private fun eraseAt(vx: Float, vy: Float) {
        eraseScratch.clear()
        toPage(vx, vy)
        eraseScratch.add(tmpPts[0]); eraseScratch.add(tmpPts[1])
        eraseAlong(eraseScratch)
    }

    /**
     * Erase everything touched by a run of sample points, in one pass.
     *
     * A fast swipe covers a lot of ground between two touch events, so the gap is walked in small
     * steps to make sure nothing is skipped. Doing that as one full scan of the document *per
     * step* meant a quick flick across a busy page cost tens of passes over every stroke in the
     * document, most of them on other pages entirely. This looks only at the page being erased,
     * and looks at it once however many steps there are.
     *
     * [pagePoints] is a flat list of x, y pairs in page coordinates.
     */
    /** The eraser tool also takes circuit parts and wires; a scratch-out (the two-argument pass) never does. */
    private fun eraseAlong(pagePoints: List<Float>) {
        eraseCircuitAlong(pagePoints)
        eraseAlong(pagePoints) { false }
    }

    /** The page's circuit before this eraser gesture first touched it; the gesture is one undo step. */
    private var circuitBeforeErase: Pair<Int, CircuitDiagram>? = null

    private fun eraseCircuitAlong(pagePoints: List<Float>) {
        val page = livePage
        val diagram = model.circuits[page]?.diagram?.takeUnless { it.isEmpty } ?: return
        var hit = com.inkslate.core.CircuitPick()
        for (i in 0 until pagePoints.size - 1 step 2) {
            hit += diagram.touchedBy(CircuitPoint(pagePoints[i], pagePoints[i + 1]), liveEraser)
        }
        if (hit.isEmpty) return
        if (circuitBeforeErase?.first != page) circuitBeforeErase = page to diagram
        model.setCircuit(page, diagram.without(hit))
        contentMoved()
        invalidate()
    }

    /** [spare] marks what this pass leaves alone whatever it crosses. */
    private fun eraseAlong(pagePoints: List<Float>, spare: (Stroke) -> Boolean) {
        if (pagePoints.size < 2) return
        rebuildPageIndex()
        val swath = swathBounds(pagePoints, liveEraser)
        val candidates = strokeRegions[livePage]?.query(Box(swath.left, swath.top, swath.right, swath.bottom)).orEmpty()
        if (candidates.isEmpty()) return

        var hits: HashSet<String>? = null
        var replacements: ArrayList<Stroke>? = null
        val partial = config.eraserMode == EraserMode.PARTIAL
        // The base target is latched, but filters still override it locally along the path.

        // The area the eraser covered this frame. Testing a stroke's bounds against it first
        // turns "is this stroke anywhere near the eraser" from one test per interpolated step
        // into one test per stroke, which matters because a fast swipe interpolates hundreds of
        // steps and a marked-up page has hundreds of strokes.
        val swathPath = if (partial) compactPath(pagePoints) else null

        for (s in candidates) {
            if (spare(s) || !RectF.intersects(StrokeRasteriser.boundsOf(s), swath)) continue

            var touchedLayers = 0
            var i = 0
            while (i + 1 < pagePoints.size) {
                val x = pagePoints[i]
                val y = pagePoints[i + 1]
                val targetLayer = eraseLayerAt(livePage, x, y)
                if ((AnnotationLayers.normalise(s.layerMask) and targetLayer) != 0 &&
                    s.hitTest(x, y, liveEraser)
                ) touchedLayers = touchedLayers or targetLayer
                i += 2
            }
            if (touchedLayers == 0) continue

            val split = partial && s.kind == StrokeKind.FREEHAND && s.points.size > 1
            val pieces = ArrayList<Stroke>()
            var editedLayers = 0
            for (targetLayer in intArrayOf(AnnotationLayers.ONE, AnnotationLayers.TWO, AnnotationLayers.THREE)) {
                if ((touchedLayers and targetLayer) == 0) continue
                val targetStroke = s.copy(layerMask = targetLayer)
                val fragments = if (split) splitAroundEraser(targetStroke, swathPath!!, swath) else emptyList()
                if (split && fragments.size == 1 && fragments[0] == targetStroke) continue
                editedLayers = editedLayers or targetLayer
                pieces.addAll(fragments)
            }
            if (editedLayers == 0) continue
            val remaining = AnnotationLayers.normalise(s.layerMask) and editedLayers.inv() and AnnotationLayers.ALL
            val fresh = buildList {
                if (remaining != 0) add(s.copy(layerMask = remaining, updatedUtc = maxOf(now(), s.updatedUtc + 1L)))
                addAll(pieces)
            }
            if (!eraseOriginals.containsKey(s.id)) eraseOriginals[s.id] = s
            fresh.forEach { if (!eraseOriginals.containsKey(it.id)) eraseOriginals[it.id] = null }
            val set = hits ?: HashSet<String>().also { hits = it }
            set.add(s.id)
            erasedThisGesture.add(s)

            // Keep other memberships intact; partial fragments belong only to the erased layer.
            if (fresh.isNotEmpty()) {
                noteGridEraseCells[s.id]?.let { cell -> fresh.forEach { noteGridEraseCells[it.id] = cell } }
                val into = replacements ?: ArrayList<Stroke>().also { replacements = it }
                into.addAll(fresh)
            }
        }

        val removeIds = hits ?: return
        strokes.removeAll { it.id in removeIds }
        replacements?.let { fresh ->
            strokes.addAll(fresh)
            // The fragments are new objects, so they are part of what this gesture did and have to
            // be undone with it - otherwise undo restores the original *and* leaves the pieces.
            addedThisGesture.addAll(fresh)
        }
        contentMoved()
        selection.clear()
        onContentChanged?.invoke()
    }

    /**
     * The parts of [s] the eraser did not touch, as separate strokes.
     *
     * ## Keeping this cheap
     *
     * The obvious version - every sample of the stroke against every interpolated step of the
     * eraser - is quadratic in exactly the situation that matters, because a fast swipe is
     * interpolated into hundreds of steps and the strokes it crosses have hundreds of samples.
     * Two things stop that. The eraser's path is reduced to a handful of *segments* first, which
     * is both faster and more accurate than testing against its samples (a segment has no gaps
     * between it and the next one). And a sample outside the swath's bounding box is rejected
     * with four comparisons, which is nearly all of them for a stroke the eraser merely clips.
     *
     * ## What survives
     *
     * Fragments below [MIN_FRAGMENT_POINTS] samples are dropped rather than kept: a two-sample
     * crumb is invisible, and letting a scrub produce hundreds of them is how this turns into a
     * performance problem instead of a feature. For the same reason a stroke that would shatter
     * into more than [MAX_FRAGMENTS] pieces is simply taken away whole - at that point the user
     * is scrubbing it out, not trimming it.
     */
    private fun splitAroundEraser(s: Stroke, path: FloatArray, swath: RectF): List<Stroke> {
        val reach = liveEraser + s.baseWidth / 2f
        val reach2 = reach * reach
        val pts = s.points

        val kept = ArrayList<MutableList<InkPoint>>(4)
        var run: MutableList<InkPoint>? = null

        for (p in pts) {
            var inside = false
            if (p.x >= swath.left && p.x <= swath.right &&
                p.y >= swath.top && p.y <= swath.bottom &&
                (layerFilters.isEmpty() || eraseLayerAt(s.pageIndex, p.x, p.y) == s.layerMask)
            ) {
                var i = 0
                while (i + 3 < path.size) {
                    if (distanceSqToSegment(
                            p.x, p.y, path[i], path[i + 1], path[i + 2], path[i + 3]
                        ) <= reach2 && eraseSegmentTargets(s.layerMask, s.pageIndex, p.x, p.y,
                            path[i], path[i + 1], path[i + 2], path[i + 3])
                    ) { inside = true; break }
                    i += 2
                }
                // a single tap leaves one point and no segment at all
                if (!inside && path.size == 2) {
                    val dx = p.x - path[0]
                    val dy = p.y - path[1]
                    inside = dx * dx + dy * dy <= reach2 &&
                        eraseLayerAt(s.pageIndex, path[0], path[1]) == s.layerMask
                }
            }
            if (inside) {
                run = null
            } else {
                val r = run ?: ArrayList<InkPoint>(16).also { kept.add(it); run = it }
                r.add(p)
            }
        }

        val survivors = kept.filter { it.size >= MIN_FRAGMENT_POINTS }
        if (survivors.isEmpty()) return emptyList()
        if (survivors.size > MAX_FRAGMENTS) return emptyList()
        // Nothing was actually removed - the eraser clipped the stroke's fat outline without
        // reaching a single sample. Rebuilding it identically would churn ids for no reason.
        if (survivors.size == 1 && survivors[0].size == pts.size) return listOf(s)

        val now = now()
        return survivors.map { run ->
            s.copy(id = ids.next(), points = run, updatedUtc = now)
        }
    }

    /** Do not connect eraser samples across a filter into the wrong recording layer. */
    private fun eraseSegmentTargets(layer: Int, page: Int, px: Float, py: Float,
        ax: Float, ay: Float, bx: Float, by: Float): Boolean {
        if (layerFilters.isEmpty()) return true
        val dx = bx - ax; val dy = by - ay
        val length2 = dx * dx + dy * dy
        val t = if (length2 < 1e-6f) 0f else (((px - ax) * dx + (py - ay) * dy) / length2).coerceIn(0f, 1f)
        return eraseLayerAt(page, ax + t * dx, ay + t * dy) == layer
    }

    /** Everything the eraser could possibly have touched this frame, in page coordinates. */
    private fun swathBounds(pagePoints: List<Float>, radius: Float): RectF {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var i = 0
        while (i + 1 < pagePoints.size) {
            val x = pagePoints[i]
            val y = pagePoints[i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            i += 2
        }
        // widest any stroke's own half-width can push the reach out past the eraser itself
        val pad = radius + MAX_ERASE_REACH_PAD
        return RectF(minX - pad, minY - pad, maxX + pad, maxY + pad)
    }

    /**
     * The eraser's path, thinned to a few segments.
     *
     * The samples handed in are a straight run interpolated every few pixels, so most of them say
     * nothing a segment between their neighbours does not. Keeping a bounded number means the
     * per-point cost of a split does not grow with how fast the hand moved.
     */
    private fun compactPath(pagePoints: List<Float>): FloatArray {
        val count = pagePoints.size / 2
        if (count <= 2) return pagePoints.toFloatArray()
        val stride = maxOf(1, (count - 1) / MAX_ERASE_SEGMENTS)
        val out = ArrayList<Float>(MAX_ERASE_SEGMENTS * 2 + 2)
        var i = 0
        while (i < count) {
            out.add(pagePoints[i * 2]); out.add(pagePoints[i * 2 + 1])
            i += stride
        }
        // the end of the swipe is the one sample that must never be dropped
        val lastX = pagePoints[(count - 1) * 2]
        val lastY = pagePoints[(count - 1) * 2 + 1]
        if (out[out.size - 2] != lastX || out[out.size - 1] != lastY) {
            out.add(lastX); out.add(lastY)
        }
        return out.toFloatArray()
    }

    private fun distanceSqToSegment(
        px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float
    ): Float {
        val vx = bx - ax
        val vy = by - ay
        val len2 = vx * vx + vy * vy
        val t = if (len2 < 1e-6f) 0f else
            (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0f, 1f)
        val dx = px - (ax + vx * t)
        val dy = py - (ay + vy * t)
        return dx * dx + dy * dy
    }

    /** The strokes on one page, via the index rather than by filtering the whole document. */
    private fun strokesOnPage(page: Int): List<Stroke> {
        rebuildPageIndex()
        return strokesByPage[page].orEmpty()
    }

    /** Reused between erase samples so a drag does not allocate a list per frame. */
    private val eraseScratch = ArrayList<Float>(64)

    private fun topmostAt(px: Float, py: Float): Stroke? =
        strokes.lastOrNull {
            it.pageIndex == livePage &&
                (AnnotationLayers.normalise(it.layerMask) and liveLayerMask) != 0 &&
                it.hitTest(px, py, 4f)
        }

    // ---- the text tool -------------------------------------------------------

    /** Where the text tool went down: page x, page y, view x, view y. */
    private var textPress: FloatArray? = null
    private var textPressed: Stroke? = null
    private val textDragSlopPx = 8f * resources.displayMetrics.density

    /**
     * While the pen has the text tool, the finger works for it: a tap places or opens text, and a
     * drag moves the page - whatever the finger is set to draw with the rest of the time.
     */
    private fun fingerServesText(): Boolean =
        activeMode == InputMode.PEN && penConfig.tool == Tool.TEXT && touchConfig.tool != Tool.TEXT &&
            !fitWholePage && armedPlacement == null && cropTargetId == null

    /** Text under a point, even where ink has since been drawn over it. */
    private fun textAt(px: Float, py: Float): Stroke? = strokes.lastOrNull {
        it.kind == StrokeKind.TEXT && it.pageIndex == livePage && it.id != editingTextId &&
            (AnnotationLayers.normalise(it.layerMask) and liveLayerMask) != 0 && it.hitTest(px, py, 6f)
    }

    /** With the text tool, dragging text moves it - no trip to Select and back for a nudge. */
    private fun moveTextPress(e: MotionEvent) {
        val press = textPress ?: return
        if (grab != Grab.MOVE) {
            if (marquee == null && hypot(e.x - press[2], e.y - press[3]) < textDragSlopPx) return
            val text = textPressed
            if (text == null) {
                // Nothing under the press: the drag is the box the words are to go in.
                toPage(e.x, e.y)
                marquee = RectF(
                    min(press[0], tmpPts[0]), min(press[1], tmpPts[1]),
                    max(press[0], tmpPts[0]), max(press[1], tmpPts[1])
                )
                return
            }
            selection.clear(); selection.add(text.id)
            grabStartPage = floatArrayOf(press[0], press[1])
            grabStartView = floatArrayOf(press[2], press[3])
            selBoundsAtGrab = selectionBoundsLocal() ?: RectF()
            selectionAtGrab = selectedStrokes()
            rememberGrabIndices()
            grabIsStamp = false
            grab = Grab.MOVE
        }
        updateSelectGesture(e)
    }

    private fun endTextPress(cancelled: Boolean) {
        val press = textPress
        val text = textPressed
        textPress = null
        textPressed = null
        if (grab == Grab.MOVE) {
            endSelectGesture(cancelled)
            selection.clear()
            onSelectionChanged?.invoke(0)
        } else if (!cancelled && press != null) {
            val drawn = marquee
            onTextRequested?.invoke(
                if (drawn != null && drawn.width() >= com.inkslate.core.MIN_TEXT_BOX)
                    TextRequest(livePage, drawn.left, drawn.top, null, drawn.width(), drawn.height())
                else TextRequest(livePage, press[0], press[1], text)
            )
        }
        marquee = null
    }

    // ---- selection gestures --------------------------------------------------

    private fun leaveTemporarySelection(vx: Float, vy: Float): Boolean {
        val finish = onSelectionOutsideDown ?: return false
        if (!hasSelection() || handleAt(vx, vy) != Grab.NONE) return false
        val bounds = selectionBounds() ?: return false
        toDoc(vx, vy)
        if (bounds.contains(tmpPts[0], tmpPts[1])) return false
        if (!finish()) return false
        clearSelection()
        return true
    }

    private fun beginSelectGesture(e: MotionEvent, doubleTap: Boolean) {
        toPage(e.x, e.y)
        grabStartPage = floatArrayOf(tmpPts[0], tmpPts[1])
        grabStartView = floatArrayOf(e.x, e.y)
        selBoundsAtGrab = selectionBoundsLocal() ?: RectF()
        selectionAtGrab = selectedStrokes()
        circuitAtGrab = pickedDiagram()
        rememberGrabIndices()
        grabIsStamp = Stamps.stampOf(selectionAtGrab) != null &&
            selectionAtGrab.all { it.rotation == 0f }

        // a handle grab wins over everything else
        val handle = handleAt(e.x, e.y)
        if (handle != Grab.NONE) {
            onBeginHandleEdit?.invoke()
            if (handle == Grab.RESIZE) resizeHandle = resizeAt(e.x, e.y) ?: return
            if (handle == Grab.PARAMETER) stampControl = controlAt(e.x, e.y)
            grab = handle
            return
        }

        // Anywhere inside the selection frame moves the whole selection, not just the pixels of
        // a drawn object. Requiring a hit on ink itself makes moving sparse handwriting fiddly.
        if (hasSelection() &&
            selBoundsAtGrab.contains(grabStartPage[0], grabStartPage[1])
        ) {
            grab = Grab.MOVE
            return
        }

        val hit = topmostAt(grabStartPage[0], grabStartPage[1])
        val circuitHit = if (hit == null) circuitAt(livePage, grabStartPage[0], grabStartPage[1]) else null
        if (circuitHit != null) {
            clearSelection()
            pickCircuit(livePage, circuitHit)
            onSelectionChanged?.invoke(selectionCount())
            selectionAtGrab = emptyList()
            circuitAtGrab = pickedDiagram()
            selBoundsAtGrab = selectionBoundsLocal() ?: RectF()
            rememberGrabIndices()
            grab = Grab.MOVE
            return
        }
        if (hit == null) {
            clearSelection()
            grab = Grab.MARQUEE
            if (lassoSelect) {
                lasso = arrayListOf(grabStartPage[0], grabStartPage[1])
                marquee = null
            } else {
                marquee = RectF(grabStartPage[0], grabStartPage[1], grabStartPage[0], grabStartPage[1])
            }
            return
        }

        if (doubleTap && hit.stamp == null) {
            when (hit.kind) {
                StrokeKind.TEXT -> {
                    grab = Grab.NONE
                    onTextRequested?.invoke(TextRequest(hit.pageIndex, hit.points[0].x, hit.points[0].y, hit)); return
                }
                StrokeKind.TABLE -> {
                    val cell = cellAt(hit, grabStartPage[0], grabStartPage[1])
                    if (cell != null) {
                        onCellRequested?.invoke(hit, cell.first, cell.second); grab = Grab.NONE; return
                    }
                }
                else -> Unit
            }
        }

        if (hit.id !in selection) {
            selection.clear()
            pickCircuit(-1, null)
            circuitAtGrab = null
            selection.addAll(Stamps.selectionIds(strokes, listOf(hit)))
            onSelectionChanged?.invoke(selectionCount())
            selectionAtGrab = selectedStrokes()
            selBoundsAtGrab = selectionBoundsLocal() ?: RectF()
            rememberGrabIndices()
        }
        grab = Grab.MOVE
    }

    /** Where each grabbed object sits in [strokes], so a drag does not have to go looking. */
    /** The selection being dragged is one unrotated stamp; see [updateSelectGesture]. */
    private var grabIsStamp = false

    private fun rememberGrabIndices() {
        val where = HashMap<String, Int>(selectionAtGrab.size * 2)
        strokes.forEachIndexed { i, st -> if (st.id in selection) where[st.id] = i }
        grabIndices = selectionAtGrab.map { where[it.id] ?: -1 }
    }

    private fun updateSelectGesture(e: MotionEvent) {
        toPage(e.x, e.y)
        val px = tmpPts[0]; val py = tmpPts[1]
        when (grab) {
            Grab.PARAMETER -> {
                val handles = StampHandles.of(selectionAtGrab) ?: return
                val next = handles.drag(stampControl, px, py) { ids.next() } ?: return
                replaceStrokes(selectedStrokes(), next)
                selection.clear()
                next.forEach { selection.add(it.id) }
                contentMoved()
            }
            Grab.MARQUEE -> if (lasso != null) {
                val ring = lasso!!
                // Only when it has moved: a ring is a path, and a hundred points on one spot is
                // a hundred points to test everything against for nothing.
                val lastX = ring[ring.size - 2]
                val lastY = ring[ring.size - 1]
                if (hypot(px - lastX, py - lastY) > 2f) { ring.add(px); ring.add(py) }
            } else marquee = RectF(
                min(grabStartPage[0], px), min(grabStartPage[1], py),
                max(grabStartPage[0], px), max(grabStartPage[1], py)
            )
            Grab.MOVE -> {
                carriedTo[0] = e.x; carriedTo[1] = e.y
                clipboardTray?.receiving = overClipboard(e.x, e.y)
                if (clipboardTray?.receiving == true) { setDropToDelete(false); return }
                // Held over the toolbar the selection stays where it was last put down, and the
                // bar says that letting go deletes it.
                setDropToDelete(overToolbar(e.x, e.y))
                if (toolbarDrop?.armed == true) return
                followCarried()
                startEdgeScroll()
            }
            Grab.RESIZE -> {
                val b = selBoundsAtGrab
                if (b.width() < 0.5f || b.height() < 0.5f) return
                val anchorX = if (resizeHandle.fx == 0f) b.right else b.left
                val anchorY = if (resizeHandle.fy == 0f) b.bottom else b.top
                selectionAtGrab.singleOrNull()?.takeIf { it.kind == StrokeKind.TEXT && it.rotation == 0f }?.let { text ->
                    val i = grabIndices.getOrElse(0) { -1 }
                    if (i in strokes.indices && strokes[i].id == text.id) {
                        strokes[i] = text.withTextFrame(anchorX, anchorY, px, py).copy(updatedUtc = now())
                        contentMoved()
                    }
                    return
                }
                selectionAtGrab.singleOrNull()?.takeIf { (it.isClosedShape || it.kind == StrokeKind.TABLE) && it.rotation == 0f }?.let { shape ->
                    val i = grabIndices.getOrElse(0) { -1 }
                    if (strokes.getOrNull(i)?.id == shape.id) {
                        strokes[i] = ShapeDraft.resize(shape, resizeHandle.fx == 0f, resizeHandle.fy == 0f,
                            px.takeIf { resizeHandle.scalesX }, py.takeIf { resizeHandle.scalesY },
                            shape.isClosedShape && snapShapes)
                        contentMoved()
                    }
                    return
                }
                var sx = (px - anchorX) / (grabStartPage[0] - anchorX)
                var sy = (py - anchorY) / (grabStartPage[1] - anchorY)
                if (!sx.isFinite() || abs(sx) < 0.04f) sx = 0.04f
                if (!sy.isFinite() || abs(sy) < 0.04f) sy = 0.04f
                if (grabIsStamp) {
                    // A stamp is rebuilt at its new size when it is let go, so it can be made
                    // wider without being made taller - and its type and lines stay their weight.
                    val kind = selectionAtGrab.first().stamp?.let(Stamps::kindOf)
                    val (horizontal, vertical) = Stamps.resizeFactors(kind, abs(sx), abs(sy))
                    applyLiveTransform(Matrix().apply { setScale(horizontal, vertical, anchorX, anchorY) })
                } else {
                    // uniform scale keeps handwriting from being squashed into unreadable shapes
                    val u = (abs(sx) + abs(sy)) / 2f
                    applyLiveTransform(Matrix().apply { setScale(u, u, anchorX, anchorY) })
                }
            }
            Grab.END0, Grab.END1 -> {
                val orig = selectionAtGrab.singleOrNull() ?: return
                val i = grabIndices.getOrElse(0) { -1 }
                if (i !in strokes.indices || strokes[i].id != orig.id) return
                val moving = if (grab == Grab.END0) 0 else 1
                val fixed = orig.points[1 - moving]
                var x = px
                var y = py
                if (snapShapes) {
                    val snapped = com.inkslate.core.Stroke.snapShape(StrokeKind.LINE, fixed.x, fixed.y, x, y)
                    x = snapped.first; y = snapped.second
                }
                strokes[i] = Stamps.withEnd(orig, moving, x, y)
                contentMoved()
            }
            Grab.ROTATE -> {
                val cx = selBoundsAtGrab.centerX(); val cy = selBoundsAtGrab.centerY()
                val a0 = atan2(grabStartPage[1] - cy, grabStartPage[0] - cx)
                val a1 = atan2(py - cy, px - cx)
                var deg = Math.toDegrees((a1 - a0).toDouble()).toFloat()
                if (snapShapes) deg = (Math.round(deg / 15f) * 15).toFloat()
                applyLiveTransform(Matrix().apply { setRotate(deg, cx, cy) }, deg)
            }
            Grab.NONE -> Unit
        }
    }

    // ---- carrying a selection to another page --------------------------------

    /** Where the press that began the drag landed, and where the pointer is now, in view pixels. */
    private var grabStartView = floatArrayOf(0f, 0f)
    private val carriedTo = floatArrayOf(0f, 0f)
    private var edgeScrolling = false

    /**
     * Pages scroll under a selection held near the edge of the screen, so one that is out of
     * sight can be reached in a single drag.
     */
    private val edgeScroll = object : Runnable {
        override fun run() {
            edgeScrolling = false
            val step = edgeScrollStep() ?: return
            val before = reachOnScreen()
            pageToView.postTranslate(step[0], step[1])
            clampTranslation(heldFrom = before)
            syncInverse()
            // The page moved and the hand did not, so what it holds is now over somewhere new.
            followCarried()
            invalidate()
            onTransformChanged?.invoke(); reportVisiblePages(); scheduleDetail()
            startEdgeScroll()
        }
    }

    /** Put what is being dragged under the pointer, or just inside the view if that has left it. */
    private fun followCarried() {
        val margin = 28f * resources.displayMetrics.density
        toPage(
            com.inkslate.core.PageDrop.heldInView(carriedTo[0], grabStartView[0], width.toFloat(), margin),
            com.inkslate.core.PageDrop.heldInView(carriedTo[1], grabStartView[1], height.toFloat(), margin)
        )
        applyLiveTransform(
            Matrix().apply { setTranslate(tmpPts[0] - grabStartPage[0], tmpPts[1] - grabStartPage[1]) }
        )
    }

    private fun startEdgeScroll() {
        if (edgeScrolling || edgeScrollStep() == null) return
        edgeScrolling = true
        postOnAnimation(edgeScroll)
    }

    private fun edgeScrollStep(): FloatArray? {
        if (clipboardTray?.receiving == true || toolbarDrop?.armed == true) return null
        if (grab != Grab.MOVE || drawingPointerId == -1 || slots.size < 2 || !layout.isContinuous) return null
        val density = resources.displayMetrics.density
        // Picking up something that happens to lie near the edge is not asking to scroll.
        if (hypot(carriedTo[0] - grabStartView[0], carriedTo[1] - grabStartView[1]) < 24f * density) return null
        val x = com.inkslate.core.PageDrop.edgeScroll(carriedTo[0], width.toFloat(), 56f * density, 12f * density)
        val y = com.inkslate.core.PageDrop.edgeScroll(carriedTo[1], height.toFloat(), 72f * density, 12f * density)
        return if (x == 0f && y == 0f) null else floatArrayOf(x, y)
    }

    /**
     * Give a selection that has just been let go to the page it is now over.
     *
     * Coordinates are local to a page, so changing page changes them too; nothing moves on screen
     * unless it was dropped off the paper altogether.
     */
    private fun settleOnPage(moved: List<Stroke>): List<Stroke> {
        if (canvas != null || moved.isEmpty()) return moved
        val source = moved.first().pageIndex
        if (moved.any { it.pageIndex != source }) return moved
        val b = selectionBounds() ?: return moved
        val landing = com.inkslate.core.PageDrop.landing(Box(b.left, b.top, b.right, b.bottom), landingPages())
            ?: return moved
        if (landing.page == source && landing.dx == 0f && landing.dy == 0f) return moved
        val from = originOf(source)
        val to = originOf(landing.page)
        val shift = Matrix().apply { setTranslate(from[0] - to[0] + landing.dx, from[1] - to[1] + landing.dy) }
        val settled = moved.map { it.transformed(shift).copy(pageIndex = landing.page, updatedUtc = now()) }
        val byId = settled.associateBy { it.id }
        for (i in strokes.indices) byId[strokes[i].id]?.let { strokes[i] = it }
        livePage = landing.page
        contentMoved()
        return settled
    }

    private fun applyLiveTransform(m: Matrix, addRotation: Float = 0f) {
        val grabbedCircuit = circuitAtGrab
        val pick = circuitPick
        if (grabbedCircuit != null && pick != null && grab == Grab.MOVE) {
            val v = FloatArray(9).also(m::getValues)
            circuitPickPreview = grabbedCircuit.moved(pick, v[Matrix.MTRANS_X], v[Matrix.MTRANS_Y])
            invalidate()
        }
        if (selectionAtGrab.isEmpty()) return
        contentMoved()
        val at = grabIndices
        selectionAtGrab.forEachIndexed { n, orig ->
            // Positions are worked out once when the drag starts. Searching the whole document
            // for each selected object on every frame made dragging a large selection across a
            // marked-up page progressively slower the more was on it.
            val i = at.getOrElse(n) { -1 }
            if (i in strokes.indices && strokes[i].id == orig.id) {
                var t = orig.transformed(m).copy(updatedUtc = now())
                if (addRotation != 0f) t = t.copy(rotation = orig.rotation + addRotation)
                strokes[i] = t
            }
        }
    }

    private fun endSelectGesture(cancelled: Boolean) {
        val toClipboard = clipboardTray?.receiving == true
        val toDelete = !toClipboard && toolbarDrop?.armed == true
        if (!cancelled && grab == Grab.MOVE && (selectionAtGrab.isNotEmpty() || circuitAtGrab != null) &&
            (toClipboard || toDelete)) {
            circuitAtGrab = null
            circuitPickPreview = null
            // Remove the pre-drag selection so a single Undo returns it to its starting
            // position, including any copies still visible on other annotation layers.
            selectionAtGrab.forEachIndexed { n, original ->
                val i = grabIndices.getOrNull(n) ?: return@forEachIndexed
                if (strokes.getOrNull(i)?.id == original.id) strokes[i] = original
            }
            val grabbed = selectionAtGrab
            grab = Grab.NONE
            selectionAtGrab = emptyList()
            if (toClipboard) copySelection()
            deleteSelectionInSession(grabbed)
            setDropToDelete(false)
            onSelectionActionFinished?.invoke()
            return
        }
        var completedAction = cancelled && grab != Grab.MARQUEE && grab != Grab.NONE &&
            (selectionAtGrab.isNotEmpty() || circuitAtGrab != null)
        val circuitMove = if (!cancelled && grab == Grab.MOVE) circuitAtGrab?.let { before ->
            circuitPickPreview?.takeIf { it != before && model.circuits[circuitPickPage]?.diagram == before }
                ?.let { InkModel.CircuitEdit(circuitPickPage, before, it) }
        } else null
        circuitAtGrab = null
        circuitPickPreview = null
        when (grab) {
            Grab.MARQUEE -> {
                marquee?.takeUnless { cancelled }?.let { r ->
                    selection.clear()
                    selection.addAll(Stamps.selectionIds(strokes, strokes.filter {
                        it.pageIndex == livePage &&
                            (AnnotationLayers.normalise(it.layerMask) and liveLayerMask) != 0 &&
                            it.insideRect(r)
                    }))
                    pickCircuit(livePage, model.circuits[livePage]?.diagram?.pickWhere { r.contains(it.x, it.y) })
                    onSelectionChanged?.invoke(selectionCount())
                }
                lasso?.let { ring ->
                    if (!cancelled && ring.size >= 6) {
                        selection.clear()
                        // Only marks that reach into the ring's box can be mostly inside it, and
                        // the spatial index finds those without sampling every mark on the page:
                        // testing all eight thousand of a notebook held the pen for a third of a
                        // second.
                        rebuildPageIndex()
                        var rx0 = Float.MAX_VALUE; var ry0 = Float.MAX_VALUE
                        var rx1 = -Float.MAX_VALUE; var ry1 = -Float.MAX_VALUE
                        for (i in ring.indices step 2) {
                            rx0 = minOf(rx0, ring[i]); rx1 = maxOf(rx1, ring[i])
                            ry0 = minOf(ry0, ring[i + 1]); ry1 = maxOf(ry1, ring[i + 1])
                        }
                        val pool = strokeRegions[livePage]?.query(com.inkslate.core.Box(rx0, ry0, rx1, ry1)) ?: strokes
                        selection.addAll(Stamps.selectionIds(strokes, pool.filter {
                            it.pageIndex == livePage &&
                                (AnnotationLayers.normalise(it.layerMask) and liveLayerMask) != 0 &&
                                Lasso.catches(it, ring)
                        }))
                        pickCircuit(livePage, model.circuits[livePage]?.diagram?.pickWhere { ringHolds(ring, it.x, it.y) })
                        onSelectionChanged?.invoke(selectionCount())
                    }
                }
                marquee = null
                lasso = null
            }
            Grab.PARAMETER -> {
                val after = selectedStrokes()
                if (after != selectionAtGrab && !cancelled) {
                    growCanvasForAll(after)
                    pushSelectionOp(Op(after, selectionAtGrab), selectionAtGrab)
                    onSelectionChanged?.invoke(after.size)
                    changed()
                    completedAction = true
                }
            }
            Grab.MOVE, Grab.RESIZE, Grab.ROTATE, Grab.END0, Grab.END1 -> {
                if (!cancelled && (selectionAtGrab.isNotEmpty() || circuitMove != null)) {
                    var after = selectedStrokes()
                    val moved = after.zip(selectionAtGrab).any { (a, b) -> a != b }
                    if (moved && grab == Grab.MOVE && circuitPick == null) after = settleOnPage(after)
                    val resized = grab == Grab.RESIZE
                    val tag = if (moved && resized && grabIsStamp) Stamps.stampOf(after) else null
                    val kind = tag?.let { Stamps.kindOf(it) }
                    if (tag != null && kind != null && !kind.isShape) {
                        val rebuilt = Stamps.rebuild(after, tag.options) { ids.next() }
                        replaceStrokes(after, rebuilt)
                        selection.clear(); rebuilt.forEach { selection.add(it.id) }
                        after = rebuilt
                        contentMoved()
                    }
                    if (moved || circuitMove != null) {
                        completedAction = true
                        circuitMove?.let {
                            model.setCircuit(it.page, it.after)
                            growCanvasForAll(circuitInkOn(it.page))
                        }
                        val op = if (moved) Op(after, selectionAtGrab, circuit = circuitMove)
                            else Op(emptyList(), emptyList(), circuit = circuitMove)
                        pushSelectionOp(op, selectionAtGrab)
                        changed()
                        if (kind == Stamps.Kind.BOX || kind == Stamps.Kind.OVAL) {
                            after.singleOrNull()?.rectBox()?.let { onStampSized?.invoke(kind, it.width, it.height) }
                        } else if (resized && kind != null) {
                            Stamps.placementSize(after)?.let { onStampSized?.invoke(kind, it.first, it.second) }
                        }
                    }
                }
            }
            Grab.NONE -> Unit
        }
        grab = Grab.NONE
        selectionAtGrab = emptyList()
        if (completedAction) onSelectionActionFinished?.invoke()
    }

    private fun controlAt(x: Float, y: Float): Int {
        val points = controlsInView()
        fun distance(i: Int) = hypot(points[i][0] - x, points[i][1] - y)
        return points.indices.minByOrNull(::distance)?.takeIf { distance(it) <= handleRadiusPx * 1.8f } ?: -1
    }

    private fun showSideHandles(): Boolean = selection.size == 1 && selectedStrokes().singleOrNull()?.let {
        it.rotation == 0f && (it.isClosedShape || it.kind == StrokeKind.TABLE)
    } == true

    private fun resizeAt(x: Float, y: Float): ResizeHandle? {
        val frame = selectionBounds() ?: return null
        val v = RectF(frame)
        pageToView.mapRect(v)
        return ResizeHandle.nearest(com.inkslate.core.Box(v.left, v.top, v.right, v.bottom),
            x, y, handleRadiusPx * 1.5f, showSideHandles())
    }

    private fun handleAt(vx: Float, vy: Float): Grab {
        if (circuitPick != null) return Grab.NONE
        if (controlAt(vx, vy) >= 0) return Grab.PARAMETER
        lineEndsInView()?.let { ends ->
            val r = handleRadiusPx * 1.8f
            return when (ResizeHandle.lineEnd(vx, vy, ends[0], ends[1], ends[2], ends[3], r)) {
                0 -> Grab.END0
                1 -> Grab.END1
                else -> Grab.NONE
            }
        }
        val b = selectionBounds() ?: return Grab.NONE
        val v = RectF(b); pageToView.mapRect(v)
        val r = handleRadiusPx * 1.5f
        fun near(hx: Float, hy: Float) = hypot(vx - hx, vy - hy) <= r
        if (near(v.centerX(), v.top - rotateOffsetPx)) return Grab.ROTATE
        return if (resizeAt(vx, vy) != null) Grab.RESIZE else Grab.NONE
    }

    private fun cellAt(table: Stroke, px: Float, py: Float): Pair<Int, Int>? {
        val r = table.rectOf()
        if (!r.contains(px, py)) return null
        val col = (((px - r.left) / (r.width() / table.cols)).toInt()).coerceIn(0, table.cols - 1)
        val row = (((py - r.top) / (r.height() / table.rows)).toInt()).coerceIn(0, table.rows - 1)
        return row to col
    }

    // ---- pan and zoom --------------------------------------------------------

    private fun handleTransformGesture(e: MotionEvent) {
        // A pointer can lift in the middle of a pinch, and Android keeps delivering MOVE events
        // for the remaining finger. Reading index 1 then throws IllegalArgumentException, which
        // is a hard crash during ordinary two-finger zooming - so bail out instead.
        if (e.pointerCount < 2) {
            lastSpan = 0f
            return
        }
        val fx = (e.getX(0) + e.getX(1)) / 2f
        val fy = (e.getY(0) + e.getY(1)) / 2f
        val span = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))

        when (e.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_DOWN -> {
                gesturing = true; lastFocusX = fx; lastFocusY = fy; lastSpan = span
            }
            MotionEvent.ACTION_MOVE -> {
                if (!gesturing) {
                    gesturing = true; lastFocusX = fx; lastFocusY = fy; lastSpan = span; return
                }
                pageToView.postTranslate(fx - lastFocusX, fy - lastFocusY)
                if (lastSpan > 8f && span > 8f) {
                    val cur = currentScale()
                    val next = (cur * (span / lastSpan)).coerceIn(minScale, maxScale)
                    val factor = next / cur
                    pageToView.postScale(factor, factor, fx, fy)
                }
                lastFocusX = fx; lastFocusY = fy; lastSpan = span
                scheduleDetail()
                clampTranslation(); syncInverse(); invalidate()
                onTransformChanged?.invoke(); reportVisiblePages()
        scheduleDetail()
            }
            MotionEvent.ACTION_POINTER_UP -> lastSpan = 0f
        }
    }

    /**
     * Keep the page where it can be worked on.
     *
     * Two fingers move it freely: it can go off any edge, so the margin of a page can be brought
     * to wherever the hand is, and all that is kept is a strip of it on screen so it can never be
     * lost. Nothing springs back and nothing is re-centred.
     *
     * The Pan tool, given [heldFrom] (where the document was before this move), goes no further
     * off the page than it already is: the edge of the document stops it, unless two fingers had
     * already taken it past the edge, in which case it stays out there and can only come back.
     * A canvas keeps a margin past its content either way - that room is where it grows.
     */
    private fun clampTranslation(heldFrom: RectF? = null) {
        if (slots.isEmpty()) return
        if (canvas?.isUnbounded == true) return
        val r = reachOnScreen()
        val w = width.toFloat()
        val h = height.toFloat()

        val dx: Float
        val dy: Float
        if (heldFrom == null) {
            val keep = min(width, height) * KEEP_VISIBLE_FRACTION
            fun loose(lo: Float, hi: Float, size: Float): Float {
                val strip = min(hi - lo, keep)
                return when {
                    hi < strip -> strip - hi
                    lo > size - strip -> (size - strip) - lo
                    else -> 0f
                }
            }
            dx = loose(r.left, r.right, w)
            dy = loose(r.top, r.bottom, h)
        } else {
            val margin = if (canvas != null) min(width, height) * CANVAS_MARGIN_FRACTION else 0f
            // How far the document would have to move to stop at its edge; zero when it is in.
            fun edge(lo: Float, hi: Float, size: Float): Float =
                if (hi - lo > size) when {
                    lo > margin -> margin - lo
                    hi < size - margin -> (size - margin) - hi
                    else -> 0f
                } else when {
                    lo < -margin -> -margin - lo
                    hi > size + margin -> size + margin - hi
                    else -> 0f
                }
            // Past the edge before as well: hold it there, or let it come back, never further.
            fun held(was: Float, now: Float): Float = when {
                abs(now) < 0.01f -> 0f
                abs(was) >= 0.01f && sign(was) == sign(now) ->
                    if (abs(now) > abs(was)) now - was else 0f
                else -> now
            }
            dx = held(edge(heldFrom.left, heldFrom.right, w), edge(r.left, r.right, w))
            dy = held(edge(heldFrom.top, heldFrom.bottom, h), edge(r.top, r.bottom, h))
        }
        if (abs(dx) > 0.01f || abs(dy) > 0.01f) pageToView.postTranslate(dx, dy)
    }

    /** Everything that can be reached, in screen pixels. */
    private fun reachOnScreen(): RectF = RectF(reachBounds()).also { pageToView.mapRect(it) }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        val dx = (scroller.currX - lastFlingX).toFloat()
        val dy = (scroller.currY - lastFlingY).toFloat()
        lastFlingX = scroller.currX
        lastFlingY = scroller.currY
        if (dx == 0f && dy == 0f) {
            postInvalidateOnAnimation()
            return
        }

        val before = FloatArray(9).also { pageToView.getValues(it) }
        val reachBefore = if (flingFromPanTool) reachOnScreen() else null
        pageToView.postTranslate(dx, dy)
        clampTranslation(heldFrom = reachBefore)
        val after = FloatArray(9).also { pageToView.getValues(it) }

        // Clamping brings the fling to a hard stop at the edge of the document. Without this the
        // scroller keeps ticking against a wall, burning frames and delaying the settle.
        if (after[Matrix.MTRANS_X] == before[Matrix.MTRANS_X] &&
            after[Matrix.MTRANS_Y] == before[Matrix.MTRANS_Y]
        ) {
            scroller.abortAnimation()
        }

        syncInverse()
        reportVisiblePages()
        onTransformChanged?.invoke()
        scheduleDetail()
        postInvalidateOnAnimation()
    }

    /** A page let go part-way through a swipe slides back into place. */
    private fun settleBack(dragged: Float) {
        var moved = 0f
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                val want = -dragged * (it.animatedValue as Float)
                pageToView.postTranslate(want - moved, 0f)
                moved = want
                syncInverse(); invalidate()
            }
            start()
        }
    }

    private fun stopFling() {
        if (!scroller.isFinished) scroller.abortAnimation()
    }

    /** Launch momentum from a release velocity, in pixels per second. */
    private fun startFling(vx: Float, vy: Float, fromPanTool: Boolean) {
        if (!flingEnabled) return
        val speed = hypot(vx, vy)
        if (speed < minFlingVelocity) return
        // A throw carries on under the rule of the gesture that threw it.
        flingFromPanTool = fromPanTool
        lastFlingX = 0
        lastFlingY = 0
        val span = 1_000_000
        scroller.fling(
            0, 0,
            (vx * flingScale).toInt().coerceIn(-maxFlingVelocity.toInt(), maxFlingVelocity.toInt()),
            (vy * flingScale).toInt().coerceIn(-maxFlingVelocity.toInt(), maxFlingVelocity.toInt()),
            -span, span, -span, span
        )
        postInvalidateOnAnimation()
    }

    private fun trackVelocity(e: MotionEvent) {
        val tracker = velocityTracker ?: android.view.VelocityTracker.obtain().also {
            velocityTracker = it
        }
        tracker.addMovement(e)
    }

    private fun releaseVelocity(): Pair<Float, Float> {
        val tracker = velocityTracker ?: return 0f to 0f
        tracker.computeCurrentVelocity(1000, maxFlingVelocity)
        val v = tracker.xVelocity to tracker.yVelocity
        tracker.recycle()
        velocityTracker = null
        return v
    }

    /** The file shown, for the music tools' marks and gestures (InkSheets); null for none. */
    var musicPath: String? = null

    private var marksStop: (() -> Unit)? = null

    private var musicPts: ArrayList<Float>? = null
    private var musicPage = 0

    /** A press taken by a music tool; true when it was. */
    private fun musicTouch(event: MotionEvent): Boolean {
        val path = musicPath
        val tool = com.inkslate.core.Perform.musicTool && path != null
        val pts = musicPts
        if (event.pointerCount > 1 || !tool || path == null) {
            // A second finger, or the tool put down, mid-press: the press ends where it was.
            if (pts != null && path != null) com.inkslate.core.Perform.musicGesture?.invoke(path, musicPage, pts.toFloatArray(), true)
            musicPts = null
            return false
        }
        fun add(vx: Float, vy: Float, into: ArrayList<Float>) {
            toDoc(vx, vy)
            val o = originOf(musicPage)
            into += tmpPts[0] - o[0]; into += tmpPts[1] - o[1]
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                toDoc(event.x, event.y)
                musicPage = pageAtDoc(tmpPts[0], tmpPts[1])
                com.inkslate.core.Perform.musicBrush = if (config.tool == com.inkslate.core.Tool.PAN) penConfig else config
                val started = ArrayList<Float>()
                add(event.x, event.y, started)
                musicPts = started
                com.inkslate.core.Perform.musicGesture?.invoke(path, musicPage, started.toFloatArray(), false)
            }
            MotionEvent.ACTION_MOVE -> {
                val live = pts ?: return true
                for (h in 0 until event.historySize) add(event.getHistoricalX(h), event.getHistoricalY(h), live)
                add(event.x, event.y, live)
                com.inkslate.core.Perform.musicGesture?.invoke(path, musicPage, live.toFloatArray(), false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val live = pts ?: return true
                add(event.x, event.y, live)
                com.inkslate.core.Perform.musicGesture?.invoke(path, musicPage, live.toFloatArray(), true)
                musicPts = null
            }
        }
        return true
    }

    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPaths = java.util.WeakHashMap<List<FloatArray>, android.graphics.Path>()

    /** The music tools' marks, in the page's own coordinates. */
    private fun drawPageMarks(
        canvas: Canvas,
        marks: List<com.inkslate.core.PageMark>,
        pageWidth: Float,
        pageHeight: Float
    ) {
        val layered = marks as? com.inkslate.core.LayeredPageMarks
        if (layered != null && layered.staticMarks.none { it.mask != null }) {
            val stable = layered.staticMarks
            if (stable.isNotEmpty()) {
                var picture = musicMarkPictures[stable]
                if (picture == null) {
                    if (musicMarkPictures.size >= 6) musicMarkPictures.clear()
                    picture = android.graphics.Picture()
                    val recording = picture.beginRecording(
                        pageWidth.toInt().coerceAtLeast(1), pageHeight.toInt().coerceAtLeast(1)
                    )
                    drawPageMarksPrimitive(recording, stable)
                    picture.endRecording()
                    musicMarkPictures[stable] = picture
                }
                canvas.drawPicture(picture)
            }
            drawPageMarksPrimitive(canvas, layered.transientMarks)
            return
        }
        var i=0
        while(i<marks.size) {
            val mask = marks[i].mask
            var end=i+1
            while(end<marks.size && marks[end].mask===mask)end++
            val group=marks.subList(i,end)
            if (mask == null) drawPageMarksPrimitive(canvas, group) else {
                val path = musicMaskPaths.getOrPut(mask) { incrementalMusicMasks.path(mask) }
                val saved = canvas.save()
                canvas.clipPath(path)
                canvas.getMatrix(musicRasterMatrix)
                musicRasterMatrix.getValues(musicRasterTransform)
                val deviceScale=maxOf(kotlin.math.hypot(musicRasterTransform[0],musicRasterTransform[3]),
                    kotlin.math.hypot(musicRasterTransform[1],musicRasterTransform[4]))
                val raster=try {
                    musicMarkRasters.get(group,mask.width,mask.height,deviceScale) { w,h,resolution ->
                        Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also { image ->
                            val layer=Canvas(image);layer.scale(resolution,resolution)
                            drawPageMarksPrimitive(layer,group)
                        }
                    }
                } catch (_:OutOfMemoryError) {
                    // A mask is an optional acceleration. Under pressure, keep drawing correctly
                    // with vectors instead of letting one cache allocation kill the performance app.
                    musicMarkRasters.clear()
                    null
                }
                if(raster==null)drawPageMarksPrimitive(canvas,group)
                else {
                    canvas.scale(1f/raster.scale,1f/raster.scale)
                    canvas.drawBitmap(raster.image,0f,0f,musicRasterPaint)
                }
                canvas.restoreToCount(saved)
            }
            i=end
        }
    }
    // At most about 8 MB of ARGB pixels. Page rasters, thumbnails and the reader all share the
    // same Android heap, so the desktop-sized default is unsafe on a tablet.
    private val musicMarkRasters=com.inkslate.core.MusicMarkRasterCache<Bitmap>(
        maxPixels=1_500_000L,totalPixels=2_000_000L,dispose={ if(!it.isRecycled)it.recycle() })
    private val musicMarkPictures = java.util.IdentityHashMap<List<com.inkslate.core.PageMark>, android.graphics.Picture>()
    private val musicRasterMatrix=android.graphics.Matrix()
    private val musicRasterTransform=FloatArray(9)
    private val musicRasterPaint=Paint(Paint.FILTER_BITMAP_FLAG)
    private val incrementalMusicMasks = com.inkslate.core.MusicMaskCache<android.graphics.Path>(
        empty={ mask -> android.graphics.Path().apply {if(mask.baseFull)addRect(0f,0f,mask.width,mask.height,android.graphics.Path.Direction.CW)} },
        copy={ old -> android.graphics.Path(old) },
        apply={ before,stroke ->
            val shape=android.graphics.Path().apply {
                fillType=android.graphics.Path.FillType.WINDING
                for(c in stroke.contours)if(c.size>=6){moveTo(c[0],c[1]);var i=2;while(i+1<c.size){lineTo(c[i],c[i+1]);i+=2};close()}
            }
            before.apply {op(shape,if(stroke.erase)android.graphics.Path.Op.DIFFERENCE else android.graphics.Path.Op.UNION)}
        }
    )
    private val musicMaskPaths = java.util.WeakHashMap<com.inkslate.core.PageMark.Mask, android.graphics.Path>()
    private fun drawPageMarksPrimitive(canvas: Canvas, marks: List<com.inkslate.core.PageMark>) {
        for (m in marks) {
            markPaint.color = m.color
            when (m.kind) {
                com.inkslate.core.PageMark.Kind.FILL -> {
                    markPaint.style = Paint.Style.FILL
                    val path = markPaths.getOrPut(m.contours) {
                        android.graphics.Path().apply {
                            fillType = android.graphics.Path.FillType.EVEN_ODD
                            for (c in m.contours) {
                                if (c.size < 6) continue
                                moveTo(c[0], c[1])
                                var i = 2
                                while (i + 1 < c.size) { lineTo(c[i], c[i + 1]); i += 2 }
                                close()
                            }
                        }
                    }
                    canvas.drawPath(path, markPaint)
                }
                com.inkslate.core.PageMark.Kind.LINE -> {
                    markPaint.style = Paint.Style.STROKE
                    markPaint.strokeWidth = m.width
                    for (c in m.contours) {
                        var i = 2
                        while (i + 1 < c.size) { canvas.drawLine(c[i - 2], c[i - 1], c[i], c[i + 1], markPaint); i += 2 }
                    }
                }
            }
        }
    }

    private fun syncInverse() = pageToView.invert(viewToPage)

    /** Document-space coordinates of a view point, left in [tmpPts]. */
    private fun toDoc(vx: Float, vy: Float) {
        tmpPts[0] = vx; tmpPts[1] = vy
        viewToPage.mapPoints(tmpPts)
    }

    /**
     * View point in the coordinates of [livePage]. Strokes are stored page-local, so every
     * interaction converts through the owning page's origin rather than working in document
     * space - that is what keeps saving and export identical however pages are arranged.
     */
    private fun toPage(vx: Float, vy: Float) {
        toDoc(vx, vy)
        val o = originOf(livePage)
        tmpPts[0] -= o[0]; tmpPts[1] -= o[1]
    }

    /**
     * Turn one eraser gesture into a single undo step.
     *
     * A drag can rub a stroke into pieces and then rub a piece away again, so the raw lists
     * overlap: a fragment can appear in both. Cancelling those out leaves the net effect of the
     * gesture, which is what undo has to reverse - replaying the intermediate states would put
     * back half-erased pieces the user never saw stay.
     */
    private fun pushEraseOp() {
        val circuitErase = circuitBeforeErase
        circuitBeforeErase = null
        val depth = undoStack.size
        try { pushStrokeEraseOp() } finally {
            circuitErase?.let { (page, before) ->
                val after = model.circuits[page]?.diagram ?: CircuitDiagram()
                model.setCircuit(page, before)
                commitCircuit(page, before, after, joinLast = undoStack.size > depth)
            }
        }
    }

    private fun pushStrokeEraseOp() {
        val final = strokes.filter { it.id in eraseOriginals }.associateBy { it.id }
        val netAdded = final.values.filter { it != eraseOriginals[it.id] }
        val netRemoved = eraseOriginals.values.filterNotNull().filter { it != final[it.id] }
        erasedThisGesture.clear()
        addedThisGesture.clear()
        eraseOriginals.clear()
        if (netAdded.isNotEmpty() || netRemoved.isNotEmpty()) {
            pushOp(Op(netAdded, netRemoved), noteGridEraseCells)
        }
        noteGridEraseCells.clear()
    }

    private fun rememberEraseGridCells() {
        eraseOriginals.clear()
        val grid = canvas?.noteGrid
        noteGridEraseCells = if (grid == null) mutableMapOf() else strokes.associateTo(LinkedHashMap()) {
            it.id to gridCell(grid, it)
        }
    }

    /** The marks changed here: rebuild this view's index, and tell every other view of them. */
    private fun contentMoved() {
        pageIndexDirty = true
        model.moved(this)
    }

    private fun restoreGridCanvas(snapshot: InkCanvas) {
        val restored = snapshot.noteGrid?.let { grid ->
            snapshot.copy(noteGrid = grid.copy(modifiedAt = maxOf(now(), (canvas?.noteGrid?.modifiedAt ?: 0L) + 1L)))
        } ?: snapshot
        canvas = restored
        onCanvasGrew?.invoke(restored)
    }

    private fun abandonGridPreview() {
        clearNoteGridPreview()
        liveNoteGridCell = null
        if (canvas?.noteGrid != null) live = null
    }

    /** Fit final contents once per edit and include all neighbour movement in that same undo. */
    private fun fitNoteGridOp(op: Op, overrides: Map<String, NoteGrid.Cell>): Op {
        val current = canvas ?: return op
        val savedGrid = current.noteGrid ?: return op
        val page = slots.firstOrNull()?.index ?: 0
        // Whether the page held anything before this edit, without rebuilding the page as it was.
        val addedIds = op.added.mapTo(HashSet()) { it.id }
        val circuit = model.circuits[page]?.diagram
        val hadBefore = op.removed.any { it.pageIndex == page } || circuit?.isEmpty == false ||
            strokes.any { it.pageIndex == page && it.id !in addedIds }
        val grid = if (savedGrid.manualSections || hadBefore) savedGrid else savedGrid.cleared()
        // A new stroke is pinned to the section it was started in, which is nearly always the
        // section it would be placed in anyway; only a disagreement needs every mark looked at.
        val overridesAgree = overrides.all { (id, cell) ->
            op.added.firstOrNull { it.id == id }?.let { cellsIn(grid)(it) == cell } == true
        }
        val circuitContents = circuitGridContents(grid, circuit)
        if (overridesAgree) {
            // Usually nothing moves: the grid is the same size and no section's content has to
            // be nudged in. Seen from one box per section, that is known without the marks.
            val sections = inkSectionsOf(grid, page) + circuitContents
            val quick = grid.fitContents(sections)
            if (quick.grid == savedGrid && sections.all { quick.shiftFor(it.cell) == (0f to 0f) }) return op
        }
        val cellOf = cellsIn(grid)
        val indices = ArrayList<Int>(strokes.size)
        val contents = ArrayList<NoteGrid.Content>(strokes.size)
        val cells = ArrayList<NoteGrid.Cell>(strokes.size)
        for (index in strokes.indices) {
            val stroke = strokes[index]
            if (stroke.pageIndex != page) continue
            val cell = overrides[stroke.id] ?: cellOf(stroke)
            indices += index; cells += cell
            contents += NoteGrid.Content(cell, noteBounds(stroke))
        }
        val fit = grid.fitContents(bySection(contents + circuitContents))
        val stamp = maxOf(now(), grid.modifiedAt + 1L)
        // Only marks that actually move join the undo step beside the edit itself.
        val movedBefore = ArrayList<Stroke>()
        val movedAfter = HashMap<String, Stroke>()
        for (k in indices.indices) {
            val (dx, dy) = fit.shiftFor(cells[k])
            if (dx == 0f && dy == 0f) continue
            val index = indices[k]
            val stroke = strokes[index]
            val shifted = stroke.transformed(Matrix().apply { setTranslate(dx, dy) }, stroke.id)
                .copy(updatedUtc = stamp)
            strokes[index] = shifted
            movedAfter[stroke.id] = shifted
            if (stroke.id !in addedIds) movedBefore += stroke
        }
        val added = if (movedAfter.isEmpty()) op.added else
            op.added.map { movedAfter[it.id] ?: it } +
                movedBefore.map { movedAfter.getValue(it.id) }
        val removed = if (movedBefore.isEmpty()) op.removed else op.removed + movedBefore
        val circuitShift = shiftCircuitWithGrid(page, grid, fit::shiftFor)
        val circuitEdit = if (circuitShift == null) op.circuit else
            circuitShift.copy(before = op.circuit?.takeIf { it.page == page }?.before ?: circuitShift.before)
        val updated = op.copy(added = added, removed = removed, circuit = circuitEdit)
        val structuralChange = fit.grid != savedGrid
        if (!structuralChange) return updated
        val afterCanvas = current.copy(noteGrid = fit.grid.copy(modifiedAt = stamp))
        canvas = afterCanvas
        onCanvasGrew?.invoke(afterCanvas)
        return updated.copy(canvasBefore = op.canvasBefore ?: current, canvasAfter = afterCanvas)
    }

    private fun pushOp(op: Op, cellOverrides: Map<String, NoteGrid.Cell> = emptyMap()) {
        recordOp(fitNoteGridOp(op, cellOverrides))
    }

    /**
     * The undo step the current selection's edits are gathered into.
     *
     * Everything done to one selection - moved, dropped, the view panned, moved again - is one
     * step, and Undo puts it back where it was before it was selected. Each drop used to be a step
     * of its own, so Undo walked the selection back through every place it had been set down.
     * It ends when the selection does, or when anything else is recorded.
     */
    private var selectionSessionOp: Op? = null
    private var selectionSessionIds: Set<String> = emptySet()
    private var mergingSelectionEdit = false

    /** Record an edit to the selection, joining the step this selection already started. */
    private fun pushSelectionOp(op: Op, selectedBefore: Collection<Stroke> = selectedStrokes()) {
        // The selection as the gesture found it: a reshaped stamp is rebuilt under new ids
        // before this is recorded.
        val ids = selectedBefore.mapTo(HashSet()) { it.id }
        mergingSelectionEdit = selectionSessionOp != null && undoStack.lastOrNull() === selectionSessionOp &&
            selectionSessionIds == ids
        try { pushOp(op) } finally { mergingSelectionEdit = false }
        selectionSessionOp = undoStack.lastOrNull()
        selectionSessionIds = HashSet(selection)
    }

    private fun endSelectionSession() {
        selectionSessionOp = null
        selectionSessionIds = emptySet()
    }

    /** [first] then [then], as one step. Marks are matched as objects, as undo applies them. */
    private fun combined(first: Op, then: Op): Op {
        fun identity(list: List<Stroke>) =
            java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Stroke, Boolean>(list.size * 2)).apply { addAll(list) }
        val firstAdded = identity(first.added)
        val thenRemoved = identity(then.removed)
        return Op(
            added = first.added.filter { it !in thenRemoved } + then.added,
            removed = first.removed + then.removed.filter { it !in firstAdded },
            canvasBefore = first.canvasBefore ?: then.canvasBefore,
            canvasAfter = then.canvasAfter ?: first.canvasAfter,
            circuit = when {
                first.circuit == null -> then.circuit
                then.circuit == null -> first.circuit
                first.circuit.page == then.circuit.page ->
                    InkModel.CircuitEdit(first.circuit.page, first.circuit.before, then.circuit.after)
                else -> then.circuit
            }
        )
    }

    private fun recordOp(op: Op) {
        if (mergingSelectionEdit) {
            val top = undoStack.removeLastOrNull()
            if (top != null) {
                undoStack.add(combined(top, op))
                redoStack.clear()
                return
            }
        }
        undoStack.add(op)
        if (undoStack.size > 200) undoStack.removeAt(0)
        redoStack.clear()
    }

    private fun changed() {
        contentMoved()
        invalidate()
        onContentChanged?.invoke()
    }

    companion object {
        /** One deliberately low-priority worker keeps large-document preparation bounded. */
        private const val ASYNC_REGION_STROKES = 240
        private const val REGION_COMPACT_CHANGES = 384
        /** Outlines a frame may build itself; past this the tiles stay up while they are prepared. */
        private const val OUTLINES_PER_FRAME = 96
        private val OUTLINE_EXECUTOR = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "ink-outlines").apply {
                priority = Thread.NORM_PRIORITY - 1
                isDaemon = true
            }
        }
        private val REGION_EXECUTOR = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "ink-spatial-index").apply {
                priority = Thread.MIN_PRIORITY
                isDaemon = true
            }
        }

        private const val FILTER_LEFT = 1
        private const val FILTER_RIGHT = 2
        private const val FILTER_TOP = 3
        private const val FILTER_BOTTOM = 4
        private const val FILTER_TOP_LEFT = 5
        private const val FILTER_TOP_RIGHT = 6
        private const val FILTER_BOTTOM_LEFT = 7
        private const val FILTER_BOTTOM_RIGHT = 8
        private const val FILTER_MOVE = 9

        /** Set by an app that turns pages with a finger tap at the sides (InkSheets). */
        @JvmStatic
        @Volatile
        var edgeTapTurns: Boolean = false

        /** Fit the whole page, centred, in the one-page layout (InkSheets), rather than its width. */
        @JvmStatic
        @Volatile
        var fitWholePage: Boolean = false

        /** Room kept clear beside a fitted page for buttons laid over it, in dp. */
        var stripLaneDp: Float = 0f

        /** The music tools' lane, down the side away from the strip, while they are out; 0 when not. */
        @JvmStatic
        @Volatile
        var musicLaneDp: Float = 0f

        var musicShelfDp: Float = 0f
        var studioRailDp: Float = 0f
        var studioRailOnRight: Boolean = false

        /** That room is on the left rather than the right. */
        @JvmStatic
        @Volatile
        var stripOnLeft: Boolean = false

        /** How much of the width at each side counts as "the side". */
        const val EDGE_TAP_SHARE = 0.18f

        /**
         * A finger swiped across a fitted page turns it instead of moving it (InkSheets). The pen
         * still writes; zoomed in, the finger still moves the page.
         */
        @JvmStatic
        @Volatile
        var swipeTurns: Boolean = false

        /** How a page turn is shown: [TURN_NONE], [TURN_SLIDE] or [TURN_FADE]. */
        @JvmStatic
        @Volatile
        var turnAnimation: Int = 0
        const val TURN_NONE = 0
        const val TURN_SLIDE = 1
        const val TURN_FADE = 2
        private const val TURN_MS = 260f

        /** A song changing: half fading the last one out, half fading this one in. */
        private const val SONG_FADE_MS = 420f

        /** The longest a page turn waits for the next page to be drawn before turning anyway. */
        private const val TURN_WAIT_MS = 700L

        /** A swipe this far across the view, or this quick, turns the page. */
        private const val SWIPE_TURN_SHARE = 0.18f
        private const val SWIPE_TURN_SPEED = 900f

        /** A tap that turns the page is shorter than this. */
        private const val TAP_TURN_MS = 450L

        @Volatile private var handoff: Handoff? = null
        private const val HANDOFF_MS = 1500L

        /** Placeholder id for the stroke being drawn right now; never persisted. */
        const val LIVE_ID = "live"

        /** How long finger drawing stays blocked after a multi-touch gesture. */
        const val MULTITOUCH_GUARD_MS = 220L

        /**
         * How long a first finger is held before it is acted on.
         *
         * Long enough to cover the gap between two fingers landing, short enough to be invisible
         * - and irrelevant to anyone actually drawing, since real movement commits immediately.
         */
        const val COMMIT_HOLD_MS = 60L

        /** How close ink must be to the ruler, in view pixels, to snap onto it. */
        /** Below this many samples a surviving fragment is a crumb, not ink. */
        const val MIN_FRAGMENT_POINTS = 3

        /** More pieces than this from one pass means the stroke is being scrubbed out, not trimmed. */
        const val MAX_FRAGMENTS = 12

        /** Segments the eraser's path is reduced to before splitting strokes against it. */
        const val MAX_ERASE_SEGMENTS = 12

        /**
         * Slack in the swath's bounding box for half of a thick stroke's own width.
         *
         * The box decides which strokes are worth looking at, so it has to be generous enough
         * that a fat highlighter clipped only at its edge is still considered.
         */
        const val MAX_ERASE_REACH_PAD = 40f

        /** How far past its own edge a canvas can be scrolled, as a fraction of the viewport. */
        const val CANVAS_REACH_FRACTION = 0.9f

        /** Ink this close to the edge of a canvas makes it grow, in page points. */
        const val CANVAS_EDGE_PT = 24f

        /** Clear space left beyond ink when the canvas grows. */
        const val CANVAS_MARGIN_PT = 96f

        /** Growth is quantised to this, so writing along an edge does not re-lay-out constantly. */
        const val CANVAS_CHUNK_PT = 256f

        /**
         * Steps a single stroke may add.
         *
         * Generous, because with the camera held still growth is bounded by how far the hand
         * actually moved, and a long deliberate stroke should get its room as it is drawn. This
         * is a backstop against a runaway, not a working limit - anything the cap holds back is
         * added anyway when the stroke is finished and its real extent is known.
         */
        const val MAX_GROWTH_PER_GESTURE = 24

        /**
         * How far outside the canvas a growth request may reach before it is refused.
         *
         * A pen does not travel this far between two samples. A coordinate that says it did is a
         * bad coordinate, and growing to meet it is how a page ends up the size of a building.
         */
        const val MAX_GROWTH_STEP_PT = 2000f

        /** The largest a canvas may get in either direction, in points - about 55 feet. */
        const val MAX_CANVAS_SPAN_PT = 48000f

        const val RULER_SNAP_PT = 46f

        /** Half the drawn thickness of the ruler bar, in view pixels. */
        const val RULER_HALF_THICKNESS_PX = 34f

        /** Slack added to the culling rectangle, in page points. */
        const val CULL_MARGIN_PT = 96f

        /**
         * Fraction of the smaller viewport dimension that must stay covered by the document
         * while panning with two fingers. Low enough to push the page well off any edge, high
         * enough that it cannot be lost off screen altogether.
         */
        const val KEEP_VISIBLE_FRACTION = 0.22f

        /** How far past a canvas's own content it can be panned, so it has room to grow. */
        const val CANVAS_MARGIN_FRACTION = 0.35f

        /** Wait after the view stops moving before rendering a sharp tile. */
        const val DETAIL_SETTLE_MS = 220L

        /** How far the base raster may be stretched before a sharp tile is worth rendering. */
        const val DETAIL_TRIGGER = 1.25f

        /** Upper bound on the sharp tile, across its longest side. */
        const val DETAIL_MAX_PX = 3000

        /** Interval between re-requests for a visible page that has no bitmap yet. */
        const val RENDER_RETRY_MS = 700L

        /** How long an indicator may persist with nothing touching the screen. */
        const val INDICATOR_TIMEOUT_MS = 900L
    }
}
