package com.inkslate.core

/**
 * Things a pedal, a key or an on-screen action button can do while reading, rehearsing or
 * performing.
 *
 * A Bluetooth page-turn pedal is a keyboard as far as either system is concerned - it sends Page
 * Down, an arrow, or a media key - so pedals, keys and buttons all come down to one of these, and
 * each platform only has to say which key is which.
 *
 * The pen tools are here too, because in a rehearsal a note has to go on the part in a second
 * and the music has to be back before the downbeat: the pen always writes, even in fullscreen,
 * and switching it to the highlighter or the eraser is one tap on the strip over the page (or
 * one pedal) - never a trip out of fullscreen to the toolbar.
 */
enum class PerformAction(val label: String) {
    NEXT_PAGE("Next page"),
    PREVIOUS_PAGE("Previous page"),
    HALF_PAGE_FORWARD("Half a page on"),
    HALF_PAGE_BACK("Half a page back"),
    FIRST_PAGE("First page"),
    LAST_PAGE("Last page"),
    NEXT_SONG("Next song in the setlist"),
    PREVIOUS_SONG("Previous song in the setlist"),
    METRONOME("Start or stop the metronome"),
    TUNER("Open the tuner"),
    PLAY_AUDIO("Play or pause the recording"),
    RECORDINGS("Recordings of the song"),
    PLAY_TOGETHER("Play together (lead or follow)"),
    SWITCH_PART("Switch to another part"),
    BOOKMARK("Bookmark this page"),
    PEN("Pen"),
    HIGHLIGHTER("Highlighter"),
    ERASER("Eraser"),
    UNDO("Undo"),
    REDO("Redo"),
    FULLSCREEN("Show or hide the tools");

    /** Handled by the document in front. */
    val forDocument: Boolean
        get() = this in setOf(NEXT_PAGE, PREVIOUS_PAGE, HALF_PAGE_FORWARD, HALF_PAGE_BACK, FIRST_PAGE, LAST_PAGE, UNDO, REDO)

    /** Handled by the workspace: the tools every document shares, and fullscreen. */
    val forWorkspace: Boolean
        get() = this in setOf(PEN, HIGHLIGHTER, ERASER, FULLSCREEN)
}

/**
 * Where performance actions go.
 *
 * Page turns and undo go to the document in front ([document], set by whichever editor has
 * focus); pen tools and fullscreen to the workspace ([workspace]); song, metronome and tuner
 * actions to the app ([app], set by InkSheets - InkSlate has no setlists). A page turn the document
 * cannot make - the last page going forward, the first going back - is passed on as a song turn,
 * which is what a pedal under a musician's foot should do at the end of a piece.
 */
object Perform {

    /** Returns false when it could not do it (already on the last page, say). */
    @Volatile
    var document: ((PerformAction) -> Boolean)? = null

    /** A reader may supply a non-linear route. Consult the editor's live page on every turn. */
    var pageRoute: ((path:String, page:Int, count:Int, direction:Int) -> Int?)? = null
    /** Two presses for an awkward break. Keep the original page authoritative until the second press. */
    data class PagePreview(val path:String,val page:Int,val fraction:Float)
    var preview:PagePreview?=null
        private set
    var previewFraction:((String,Int)->Float?)?=null
    var previewReady:((String,Int)->Boolean)?=null
    fun dismissPreview() {
        if(preview==null) return
        preview=null
        marksChanged()
    }
    fun turn(path:String, page:Int, count:Int, direction:Int,
             available:((String,Int)->Boolean)?=previewReady,jump:(Int)->Unit):Boolean {
        val pending=preview
        val finishing=pending?.path==path && pending.page==page
        dismissPreview()
        if(finishing && direction<0) return true
        if(!finishing && direction==1 && page+1<count) {
            val fraction=previewFraction?.invoke(path,page)
            if(fraction!=null && fraction in .2f.. .8f && available?.invoke(path,page+1)==true) {
                preview=PagePreview(path,page,fraction)
                marksChanged()
                return true
            }
        }
        val next=pageRoute?.invoke(path,page,count,direction) ?: (page+direction)
        if(next !in 0 until count) return false
        if(next!=page) jump(next)
        return true
    }

    @Volatile
    var workspace: ((PerformAction) -> Boolean)? = null

    @Volatile
    var app: ((PerformAction) -> Boolean)? = null

    /**
     * Whether a toggle-like action is currently on - the pen tool in use, fullscreen - so a button
     * can show it lit. Reads the workspace's own state, so a screen reading it redraws when it
     * changes.
     */
    @Volatile
    var isOn: ((PerformAction) -> Boolean)? = null

    fun run(action: PerformAction): Boolean {
        if (action == PerformAction.UNDO && musicTool && musicUndo?.invoke() == true) return true
        if (action.forWorkspace) return workspace?.invoke(action) ?: false
        if (!action.forDocument) return app?.invoke(action) ?: false
        if (document?.invoke(action) == true) return true
        return when (action) {
            PerformAction.NEXT_PAGE, PerformAction.HALF_PAGE_FORWARD -> app?.invoke(PerformAction.NEXT_SONG) ?: false
            PerformAction.PREVIOUS_PAGE, PerformAction.HALF_PAGE_BACK -> app?.invoke(PerformAction.PREVIOUS_SONG) ?: false
            else -> false
        }
    }

    fun on(action: PerformAction): Boolean = isOn?.invoke(action) ?: false

    /**
     * The space bar, asked first: while music is playing (or paused) it pauses and plays on -
     * true when it did - and only otherwise turns the page.
     */
    var playPause: (() -> Boolean)? = null

    // ---- opening at a page -------------------------------------------------------

    private val jumps = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Ask for [path] to be shown at [page] (0-based) - a part that starts partway into a band pack,
     * or the page another tablet is on. Taken by the editor for that file as soon as it can go
     * there: straight away if it is already open, or in place of its remembered position if it is
     * just opening.
     */
    fun requestPage(path: String, page: Int) {
        jumps[path] = page
    }

    /** The page asked for [path], once; null when none was. */
    fun takePage(path: String): Int? = jumps.remove(path)

    // ---- telling the app where the reader is ---------------------------------------

    /**
     * Move and zoom the document in front as two fingers would - a remote's touchpad: moved by
     * fractions of the view's shorter side, zoomed by a factor about a point given as fractions
     * of the view. Set by whichever editor has focus; on the UI thread.
     */
    @Volatile
    var viewBy: ((dx: Float, dy: Float, zoom: Float, fx: Float, fy: Float) -> Unit)? = null

    // ---- music tools on the page (InkSheets) ------------------------------------------

    /**
     * What the music tools lay on page [page] (0-based) of [path], whose size is [width] x
     * [height] points: the clean reading under or over the print, a selection, a bar found. In
     * the page's own coordinates; drawn by each editor over the page's picture and under the
     * handwriting, so what anybody wrote stays on top. Null or empty for nothing.
     */
    @Volatile
    var pageMarks: ((path: String, page: Int, width: Float, height: Float) -> List<PageMark>?)? = null

    private val marksListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** An editor asks to be told when [pageMarks] would give something different, to draw again. */
    fun onMarksChanged(listener: () -> Unit): () -> Unit {
        marksListeners += listener
        return { marksListeners -= listener }
    }

    /** The music tools changed what they lay on the page: every editor draws again. */
    fun marksChanged() = marksListeners.forEach { runCatching { it() } }

    /**
     * A music tool in hand (select bars, the clean-up pen): a press on the page goes to
     * [musicGesture] rather than writing or turning the page. Pinching and two-finger moves still
     * move the page.
     */
    @Volatile
    var musicTool: Boolean = false

    /**
     * A press on the page with a music tool in hand: where it has been so far, as x, y pairs in
     * [page]'s own coordinates (points), and [done] once it lifts. UI thread.
     */
    @Volatile
    var musicGesture: ((path: String, page: Int, points: FloatArray, done: Boolean) -> Unit)? = null
    /** Current annotation brush for a selective clean mask; normal ink settings remain unchanged. */
    var musicBrush: ToolConfig = ToolConfig()
    var musicUndo: (() -> Boolean)? = null

    /** Show a page (0-based) of the document in front; set by whichever editor has focus. */
    @Volatile
    var jumpTo: ((path: String, page: Int) -> Unit)? = null

    /** Told the page (0-based) whenever the document in front changes page. For companion mode. */
    @Volatile
    var onPage: ((path: String, page: Int) -> Unit)? = null

    /** Told the page (0-based) and how many there are, whenever either changes in front. */
    @Volatile
    var onPosition: ((page: Int, count: Int) -> Unit)? = null

    /** Open the page overview of the document in front; set by whichever editor has focus. */
    @Volatile
    var openPages: (() -> Unit)? = null

    /** Bring Home to the front, as the Home button in the tab row does; set by the app's root. */
    @Volatile
    var showHome: (() -> Unit)? = null

    /** Fit the page in front back to the screen, whole and centred. */
    @Volatile
    var recentre: (() -> Unit)? = null

    /** True only while the document still matches the app's fitted, unpanned viewport. */
    @Volatile
    var viewportIsDefault: (() -> Boolean)? = null

    /**
     * A finger tap on the middle third of a page whose sides turn it (InkSheets): brings the
     * buttons over the page up, or puts them away. [bottom] when the tap was near the bottom -
     * the tools as well. False when nothing took it, so the tap does what it did before.
     */
    @Volatile
    var centreTap: ((bottom: Boolean) -> Boolean)? = null

    /** How much of the height, from the bottom, counts as a tap "near the bottom". */
    const val CENTRE_TAP_BOTTOM = 0.25f

    /** Each side's share of the width, on a fitted page: the left third back, the right third on. */
    const val TAP_SIDE_SHARE = 1f / 3f

    // ---- handwriting shared with other tablets --------------------------------------

    /**
     * The handwriting on [path] as it is this moment, if it is the document in front; set by
     * whichever editor has focus. A leading tablet reads it to share its marks with players on
     * the same part. Called on the UI thread.
     */
    @Volatile
    var inkOf: ((path: String) -> InkDocument?)? = null

    /**
     * Merge handwriting from another tablet into [path], if it is the document in front. Only its
     * pages and erasures are taken; the document keeps its own identity and everything already on
     * it. False when [path] is not in front or the two are laid out differently. UI thread.
     */
    @Volatile
    var mergeInk: ((path: String, ink: InkDocument) -> Boolean)? = null

    /** Take every mark off [path], if it is the document in front. False when it is not. UI thread. */
    @Volatile
    var clearInk: ((path: String) -> Boolean)? = null

    /**
     * Marks for [path] that came from elsewhere - another app's markings, brought across - placed
     * on its pages, whose sizes [pageSize] gives (in points). Set by InkSheets; each editor asks
     * once a document is open, through [withImported].
     */
    @Volatile
    var importedInk: ((path: String, pageSize: (Int) -> Pair<Float, Float>?) -> List<Stroke>)? = null

    /**
     * [mine] with the imported marks for [path] added, or null when there are none it lacks. The
     * marks keep fixed ids and a timestamp from the beginning of time, so opening the document again
     * adds nothing twice, and one erased here stays erased.
     */
    fun withImported(mine: InkDocument, path: String, pageSize: (Int) -> Pair<Float, Float>?): InkDocument? {
        val extra = runCatching { importedInk?.invoke(path, pageSize) }.getOrNull().orEmpty()
        if (extra.isEmpty()) return null
        return mergedInk(mine, mine.copy(pages = extra.groupBy { it.pageIndex.toString() }, deleted = emptyMap()))
    }

    /**
     * The merge [mergeInk] does, shared by both editors: [incoming]'s marks and erasures onto
     * [mine]. Null when nothing would change, or when the two copies have their pages in
     * different arrangements - merging those would keep only one side's pages.
     */
    fun mergedInk(mine: InkDocument, incoming: InkDocument): InkDocument? {
        if (mine.layout != incoming.layout) return null
        val merged = mine.mergeWith(
            incoming.copy(
                docId = mine.docId, source = mine.source, bookmarks = emptyList(), bookmarksRemoved = emptyMap(),
                canvas = null, structureHistory = mine.structureHistory, pageSizes = emptyList()
            )
        )
        return if (merged.pages == mine.pages && merged.deleted == mine.deleted) null else merged
    }
}

/**
 * The three pen tools a musician switches between mid-rehearsal, applied to a pen profile.
 *
 * Switching to the highlighter keeps what the pen was, so coming back to the pen restores the
 * same colour and width rather than a default - the switch has to cost nothing to undo.
 */
object QuickTools {

    private var savedPen: Triple<BrushType, Int, Float>? = null
    private var beforeEraser: PerformAction? = null

    fun current(c: ToolConfig): PerformAction? = when {
        c.tool == Tool.ERASER -> PerformAction.ERASER
        c.tool == Tool.DRAW && c.brush.isHighlighter -> PerformAction.HIGHLIGHTER
        c.tool == Tool.DRAW -> PerformAction.PEN
        else -> null
    }

    fun apply(c: ToolConfig, action: PerformAction) {
        if (c.tool == Tool.DRAW && !c.brush.isHighlighter) savedPen = Triple(c.brush, c.color, c.strokeWidth)
        when (action) {
            PerformAction.PEN -> {
                c.tool = Tool.DRAW
                if (c.brush.isHighlighter) {
                    val (brush, color, width) = savedPen ?: Triple(BrushType.BALLPOINT, 0xFF000000.toInt(), BrushType.BALLPOINT.defaultWidth)
                    c.brush = brush
                    c.color = color
                    c.strokeWidth = width
                }
            }
            PerformAction.HIGHLIGHTER -> {
                c.tool = Tool.DRAW
                if (!c.brush.isHighlighter) {
                    c.brush = BrushType.HIGHLIGHTER
                    c.color = 0xFFFDE047.toInt()
                    c.strokeWidth = BrushType.HIGHLIGHTER.defaultWidth
                }
            }
            PerformAction.ERASER -> c.tool = Tool.ERASER
            else -> Unit
        }
    }

    /**
     * The strip's pen, highlighter and eraser as switches, for an app where a finger turns pages
     * (InkSheets). On: the pen gets the tool, and so do the finger and mouse ([hands]) - a quick fix
     * with a fingertip, no toolbar opened. Pressed again: the finger and mouse go back to turning
     * pages. The pen itself keeps the tool it was last given either way, and never turns pages.
     */
    fun toggle(pen: ToolConfig, hands: List<ToolConfig>, action: PerformAction) {
        if (hands.isNotEmpty() && hands.all { current(it) == action }) {
            hands.forEach { it.tool = Tool.PAN }
            // The eraser switched off gives the pen back what it wrote with: nothing lit on the
            // strip any more, so a pen still erasing would look like a pen that does nothing.
            if (action == PerformAction.ERASER && pen.tool == Tool.ERASER) apply(pen, beforeEraser ?: PerformAction.PEN)
            return
        }
        if (action == PerformAction.ERASER && pen.tool != Tool.ERASER) beforeEraser = current(pen)
        apply(pen, action)
        for (h in hands) {
            h.tool = pen.tool
            h.brush = pen.brush
            h.color = pen.color
            h.strokeWidth = pen.strokeWidth
            h.opacity = pen.opacity
            h.eraserRadius = pen.eraserRadius
            h.eraserMode = pen.eraserMode
        }
    }

    /** Which of the three the finger has, for lighting its switch; null when it turns pages. */
    fun onForHands(hands: List<ToolConfig>): PerformAction? = hands.firstOrNull()?.let { current(it) }
}

/**
 * A shape the music tools lay on a page, in the page's own coordinates (points from its top-left):
 * [FILL] one or more outlines filled together (even-odd, so a whole note keeps its hole), [LINE]
 * a stroke through the points [width] wide. [color] is ARGB, its alpha how see-through.
 */
class PageMark(val kind: Kind, val contours: List<FloatArray>, val color: Int, val width: Float = 0f, val mask: Mask? = null) {
    enum class Kind { FILL, LINE }
    class MaskStroke(val contours: List<FloatArray>, val erase: Boolean)
    class Mask(val strokes: List<MaskStroke>, val baseFull: Boolean = false, val width: Float = 100000f, val height: Float = 100000f, val sourceKey:Any?=null)

    companion object {
        fun rect(left: Float, top: Float, right: Float, bottom: Float, color: Int) =
            PageMark(Kind.FILL, listOf(floatArrayOf(left, top, right, top, right, bottom, left, bottom)), color)

        fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float, color: Int) =
            PageMark(Kind.LINE, listOf(floatArrayOf(x1, y1, x2, y2)), color, width)
    }
}

/** Allocation-free counters shared by the score overlay and the Android diagnostics screen. */
object PageMarkStats {
    @Volatile var builds: Long = 0
        private set
    @Volatile var lastBuildMs: Float = 0f
        private set
    @Volatile var worstBuildMs: Float = 0f
        private set
    @Volatile var lastMarkCount: Int = 0
        private set

    fun recordBuild(nanos: Long, marks: Int) {
        val ms = nanos / 1_000_000f
        builds++
        lastBuildMs = ms
        lastMarkCount = marks
        if (ms > worstBuildMs) worstBuildMs = ms
    }

    fun reset() {
        builds = 0
        lastBuildMs = 0f
        worstBuildMs = 0f
        lastMarkCount = 0
    }
}

/** A stable, expensive page layer plus the handful of marks that move during playback. */
interface LayeredPageMarks : List<PageMark> {
    val staticMarks: List<PageMark>
    val transientMarks: List<PageMark>
}
