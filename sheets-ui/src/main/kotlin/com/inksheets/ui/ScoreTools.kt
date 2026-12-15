package com.inksheets.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkslate.core.PageMark
import com.inkslate.core.Perform
import com.inksheets.core.omr.Engraver
import com.inksheets.core.omr.Measure
import com.inksheets.core.omr.Midi
import com.inksheets.core.omr.Note
import com.inksheets.core.omr.Rest
import com.inksheets.core.omr.MusicGlyphs
import com.inksheets.core.omr.Score
import com.inksheets.core.omr.ScorePlayer
import com.inksheets.core.omr.Synth
import java.io.File

/**
 * The music tools (with "Read the music" on in Settings), working on the part in front from the
 * notes read off it:
 *
 *  - the clean reading laid over the print, faint, where it can be checked against it;
 *  - the clean-up pen: bars drawn over are shown clean, the print under them hidden - undone
 *    by drawing over them again, or Undo;
 *  - bars selected by a press and drag, played at the metronome's tempo by an instrument like
 *    the part's (or another's), round and round if wanted, a little faster each time;
 *  - going straight to a bar by its number.
 *
 * Everything is drawn through [Perform.pageMarks], over the page and under the handwriting, and
 * nothing is laid over the music but the reading itself and a light tint for a selection.
 */
internal object ScoreTools {
    /** What a press on the page does: choose bars, clean them up, or say one is read wrong (and fix it there and then). */
    enum class Tool { NONE, SELECT, CLEAN, WRONG, CHECK }

    /** The tools' lane is out. */
    private var openState by mutableStateOf(false)
    var open: Boolean
        get() = openState
        set(v) { openState = v; syncTool() }
    var tool by mutableStateOf(Tool.NONE)
        private set

    /** The clean reading laid faintly over the print. */
    var underlay by mutableStateOf(false)
        private set

    /** For pictures that tell the layers apart: what a cleaned bar keeps as printed drawn in this colour (tests). */
    internal var keptColor: Int? = null

    /** Bars chosen, by number (first to last); null for none. */
    var selection by mutableStateOf<IntRange?>(null)
        private set

    /** Played round and round; and each time faster, from [rampFrom] percent of the tempo up to it. */
    var loop by mutableStateOf(false)
    var ramp by mutableStateOf(false)
    var rampFrom by mutableIntStateOf(70)
    var rampStep by mutableIntStateOf(4)

    /** Heard as this instrument (an id), rather than the part's own; null for the part's. */
    var soundAs by mutableStateOf<String?>(null)

    /** Playing now: which bar, how fast, which time round. */
    var playing by mutableStateOf<Triple<Int, Int, Int>?>(null)
        private set
    var playbackProgress by mutableStateOf(0f)
        private set
    var playbackUnderruns by mutableStateOf(0)
        private set
    var playbackBufferedMs by mutableStateOf(0)
        private set
    var pageFollowSuspended by mutableStateOf(false)
        private set
    var maskBrushEnabled by mutableStateOf(false)
        private set
    private var maskBrushPath: String? = null
    private data class CleanView(val visible: Boolean=false,val masksOnly: Boolean=false)
    private val cleanViews=java.util.WeakHashMap<SheetsState,MutableMap<String,CleanView>>()
    private fun cleanView(s: SheetsState,path: String): CleanView = cleanViews.getOrPut(s) { hashMapOf() }.getOrPut(path) {
        when(Transcriber.knownEdit(File(path),"sheets_clean_view")) {
            "hidden_all" -> CleanView(false,false)
            "hidden_masks" -> CleanView(false,true)
            "masks" -> CleanView(true,true)
            // Older clean data has no visibility record. Treat it as off until the player
            // explicitly asks to see it: opening a part during a performance must never make a
            // saved experiment appear over the print by itself.
            else -> CleanView()
        }
    }
    private fun showClean(s: SheetsState,path: String,view: CleanView) {
        val previous=cleanView(s,path)
        cleanViews.getOrPut(s) { hashMapOf() }[path]=view
        Transcriber.keepEdit(s,File(path),"sheets_clean_view",when {
            !view.visible && view.masksOnly -> "hidden_masks"
            !view.visible -> "hidden_all"
            view.masksOnly -> "masks"
            else -> "all"
        })
        if(previous!=view) changed()
    }
    private fun putMaskBrushDown() {
        val previous=maskBrushPath.takeIf { maskBrushEnabled }
        maskBrushEnabled=false;maskBrushPath=null
        state?.let { s -> previous?.let { CleanMasks.cancel(s,it) } }
    }

    /** A bar just gone to, lit for a moment. */
    private var found: Pair<Int, Long>? = null

    /** What was said last (a bar not found, nothing read yet). */
    var said by mutableStateOf<String?>(null)

    /** Bumped when the durable page overlay changes, so expensive notation is made afresh. */
    // State, so what is shown from it (Clean lit, the bars' colours) follows every change at once.
    private var version by androidx.compose.runtime.mutableIntStateOf(0)
    private data class CachedMarks(val version: Int, val width: Float, val height: Float,
                                   val flash: Int?, val marks: List<PageMark>)
    private val marksCache = HashMap<Pair<String, Int>, CachedMarks>()
    private data class CachedMarkScore(val version: Int, val score: Score)
    /** One corrected score per document/version, shared by all of its page overlays. */
    private val markScores = HashMap<String, CachedMarkScore>()

    /** Playback must not rebuild the page-wide notation ten times a second. */
    internal var staticMarkBuilds: Long = 0
        private set

    private fun changed() {
        version++
        // Stale page lists are cheap to rebuild and must not pin old corrected-score versions.
        marksCache.clear()
        markScores.clear()
        Perform.marksChanged()
    }

    /** The cursor moved, but notation, confidence colours and clean layers did not. */
    private fun playbackMoved() = Perform.marksChanged()

    /** One playback sample, shared by solo and band playback and exposed to regression tests. */
    internal fun playbackFrame(now: Triple<Int, Int, Int>, progress: Float) {
        playing = now
        playbackProgress = progress
        playbackMoved()
    }

    /** Something drawn on the page changed elsewhere (bars that sounded off). */
    fun marksMoved() = changed()

    // ---- which part, and its notes ----------------------------------------------------------

    private var state: SheetsState? = null
    /** Invalidates an ensemble preparation that finishes after its song has been left. */
    private var playRequest: Long = 0

    fun install(s: SheetsState) {
        if(state!==s) { putMaskBrushDown();if(tool==Tool.CLEAN) tool=Tool.NONE;version++ }
        if (preparedBandSong != null && preparedBandSong != s.current?.id) {
            // A prepared full band can hold many decoded scores. It belongs only to the song that
            // requested it and must not follow the user into the library or the next piece.
            preparedBandSong = null
            preparedBandScores = emptyMap()
        }
        state = s
        Perform.pageMarks = { path, page, w, h ->
            if (h > 0 && w > 0 && path == s.currentPath && kotlin.math.abs(s.pageAspect-w/h) > .01f) {
                s.platform.onMain { if (path == s.currentPath) s.pageAspect = w/h }
            }
            marks(path, page, w, h)
        }
        Perform.musicGesture = { path, page, pts, done -> gesture(path, page, pts, done) }
        Perform.musicUndo = {
            val path = s.currentPath
            if (maskBrushEnabled && path != null && path==maskBrushPath) {
                if (CleanMasks.undo(s, path)) changed()
                true // Exhausting mask history must not undo unrelated ink beneath the overlay.
            } else false
        }
    }

    /** Where a part's notes come from; a test gives its own. */
    internal var scoreSource: ((String) -> Score?)? = null

    /** A part's notes as read - with the bars put right by hand in place of their readings. */
    /**
     * What the player put right in a part's reading, kept with the reading in the library (see
     * Transcriber.keptEdit) - or, from before that, in this device's settings.
     */
    private fun kept(key: String, path: String): String? {
        val s = state ?: return null
        Transcriber.knownEdit(File(path), key.substringBefore(':'))?.let { return it.ifEmpty { null } }
        return s.platform.pref(key)
    }

    private fun keep(key: String, path: String, value: String?) {
        val s = state ?: return
        Transcriber.keepEdit(s, File(path), key.substringBefore(':'), value)
        // The library has it now: the device's own copy would only bring a cleared one back.
        if (s.platform.pref(key) != null) s.platform.setPref(key, null)
    }

    /** A worker published this part's synced corrections. Drop any empty values the first frame
     * may have memoized while storage was still loading; the next frame rebuilds from RAM only. */
    internal fun editsLoaded(path: String) {
        numbers.remove(path); rests.remove(path); sigs.remove(path); wrong.remove(path)
        fixes.remove(path); carried.remove(path); cleaned.remove(path); carryChecked.remove(path)
        state?.let { cleanViews[it]?.remove(path) }
        CleanMasks.invalidate(path)
        changed()
    }

    /** A part's reading with its bars numbered, rests counted and wrong bars marked - but no bar fixed, by hand or carried over. */
    private fun baseOf(path: String): Score? =
        (scoreSource?.invoke(path) ?: Transcriber.known(File(path)))?.let { original ->
            val read=com.inksheets.core.omr.MeasureStructure.apply(original,structuresOf(path))
            // Bars you said are wrong, though read as sure: in doubt, until fixed.
            val wrong = wrongOf(path)
            val marked = if (wrong.isEmpty()) read else read.copy(measures = read.measures.map { m ->
                if (m.bars == 1 && m.number in wrong && WRONG !in m.doubts) m.copy(doubts = m.doubts + WRONG) else m })
            renumbered(withRests(marked, restsOf(path)), numbersOf(path))
        }

    private fun scoreOf(path: String): Score? =
        baseOf(path)?.let { base ->
            // Bars carried over from the song's other parts under those put right here; then a clef,
            // key or time put right laid over all (bars put right too: their pitches from it).
            val carried = carriedFixes(path)
            val laid = com.inksheets.core.omr.Scores.withFixes(if (carried.isEmpty()) base else com.inksheets.core.omr.Scores.withFixes(base, carried), fixesOf(path))
            com.inksheets.core.omr.Signatures.apply(laid, sigsOf(path))
        }

    /** The part's reading before any bar was put right (clefs, keys and times as put right): what a fix is compared against. */
    private fun asRead(path: String): Score? = baseOf(path)?.let { com.inksheets.core.omr.Signatures.apply(it, sigsOf(path)) }

    /**
     * Bar numbers put right, by part: from the bar read as [key] on, the bars are numbered from
     * [value] - the number printed there (a bar the reader missed, or one it read twice, puts every
     * number after it out by one). Kept with the reading in the library.
     */
    private val numbers = HashMap<String, MutableMap<Int, Int>>()
    private fun numberKey(path: String) = "sheets_numbers:" + (state?.relative(File(path)) ?: path)
    private fun numbersOf(path: String): MutableMap<Int, Int> = numbers.getOrPut(path) {
        kept(numberKey(path), path)?.split(',')?.mapNotNull { it.split('=').takeIf { p -> p.size == 2 }?.let { (a, b) -> a.trim().toIntOrNull()?.let { n -> b.trim().toIntOrNull()?.let { c -> n to c } } } }?.toMap()?.toMutableMap() ?: HashMap()
    }

    /** [s] with its bars numbered as put right in [from]: each change holds until the next. */
    private fun renumbered(s: Score, from: Map<Int, Int>): Score {
        if (from.isEmpty()) return s
        val starts = from.keys.sorted()
        return s.copy(measures = s.measures.map { m ->
            val at = starts.lastOrNull { it <= m.number } ?: return@map m
            m.copy(number = m.number - at + from.getValue(at))
        })
    }

    /** Bar [shown] (as numbered now) is numbered [printed] on the page: it and the bars after it numbered on from it. */
    fun setBarNumber(s: SheetsState, shown: Int, printed: Int) {
        val path = s.currentPath ?: return
        val read = renumberedBack(path, shown)
        val map = numbersOf(path)
        if (printed == read && map.keys.none { it < read }) map.remove(read) else map[read] = printed
        keep(numberKey(path), path, map.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }.ifEmpty { null })
        // The bars being gone through are numbered anew too.
        val delta = printed - shown
        checkBars = checkBars.map { if (it >= shown) it + delta else it }
        changed()
        showBar(s)
    }

    /** The number bar [shown] (as numbered now) was read as. */
    private fun renumberedBack(path: String, shown: Int): Int {
        val from = numbersOf(path)
        val start = from.entries.filter { (read, at) -> shown >= at }.maxByOrNull { it.value }
        return if (start == null) shown else start.key + (shown - start.value)
    }

    /** Multi-bar rests' counts put right, by part: the rest's bar number to how many bars it is. Kept with the part's settings. */
    private val rests = HashMap<String, MutableMap<Int, Int>>()
    private fun restKey(path: String) = "sheets_rests:" + (state?.relative(File(path)) ?: path)
    private fun restsOf(path: String): MutableMap<Int, Int> = rests.getOrPut(path) {
        kept(restKey(path), path)?.split(',')?.mapNotNull { it.split('=').takeIf { p -> p.size == 2 }?.let { (a, b) -> a.trim().toIntOrNull()?.let { n -> b.trim().toIntOrNull()?.let { c -> n to c } } } }?.toMap()?.toMutableMap() ?: HashMap()
    }

    /** [s] with each rest in [counts] the bars it was said to be - and the bars after it numbered on from it. */
    private fun withRests(s: Score, counts: Map<Int, Int>): Score {
        if (counts.isEmpty()) return s
        var shift = 0
        return s.copy(measures = s.measures.map { m ->
            val n = m.number + shift
            val c = counts[m.number]
            if (c != null && m.bars > 1 || c != null && m.events.all { it is Rest }) {
                shift += c!! - m.bars
                m.copy(number = n, bars = c, doubts = m.doubts.filterNot { it.startsWith("rest of how many") || it.contains("beats found") || it == "nothing read" })
            } else if (shift != 0) m.copy(number = n) else m
        })
    }

    /** The rest at bar [number] of the part in front is [count] bars: kept, written down for teaching, and on to the next. */
    fun setRestCount(s: SheetsState, number: Int, count: Int) {
        val path = s.currentPath ?: return
        val f = restsOf(path)
        val before=scoreHere(s)
        val shown=before?.measures?.firstOrNull { it.number==number }
        val source=(scoreSource?.invoke(path) ?: Transcriber.known(File(path)))?.let { com.inksheets.core.omr.MeasureStructure.apply(it,structuresOf(path)) }
        val address=source?.measures?.firstOrNull { shown!=null && it.page==shown.page && it.staff==shown.staff && it.box==shown.box }?.number ?: number
        f[address] = count.coerceIn(1,999)
        restCounting=false
        keep(restKey(path), path, f.entries.joinToString(",") { "${it.key}=${it.value}" })
        val delta=count.coerceIn(1,999)-(shown?.bars ?: 1)
        if(delta!=0 && before!=null) {
            val originalNumber=renumberedBack(path,number)
            val numbers=numbersOf(path)
            val movedNumbers=numbers.mapKeys { (n,_) -> if(n>originalNumber) n+delta else n }
            numbers.clear();numbers.putAll(movedNumbers)
            keep(numberKey(path),path,numbers.entries.joinToString(",") { "${it.key}=${it.value}" })
            baseOf(path)?.let { after -> remapAnnotations(path,before,after) }
        }
        if (wrongOf(path).remove(number)) saveWrong(path)
        scoreHere(s)?.measures?.firstOrNull { it.number == number }?.let { m ->
            scoreHere(s)?.pageWidths?.getOrNull(m.page)?.takeIf { it > 0 }?.let { w -> Transcriber.recordRest(s, File(path), m, w, count) }
        }
        changed()
        if (checking) next(s)
    }

    /** Follow unchanged source boxes when an earlier rest's count changes the displayed numbers. */
    private fun remapAnnotations(path: String,before: Score,after: Score) {
        fun number(n: Int): Int {
            val old=before.measures.firstOrNull { it.number==n } ?: return n
            return after.measures.firstOrNull { it.page==old.page && it.staff==old.staff && it.box==old.box }?.number ?: n
        }
        fun <T> move(map: MutableMap<Int,T>) { val moved=map.mapKeys { (n,_) -> number(n) };map.clear();map.putAll(moved) }
        val fixed=fixesOf(path);move(fixed);keep(fixKey(path),path,com.inksheets.core.omr.Scores.encodeFixes(fixed))
        val sig=sigsOf(path);move(sig);keep(sigKey(path),path,com.inksheets.core.omr.Signatures.encode(sig))
        val w=wrongOf(path);val movedWrong=w.map(::number);w.clear();w.addAll(movedWrong);saveWrong(path)
        val clean=cleanedIn(path);val movedClean=clean.map(::number);clean.clear();clean.addAll(movedClean);saveCleaned(path)
        val carried=carriedOf(path);val movedCarried=carried.map { it.copy(bar=number(it.bar)) };carried.clear();carried.addAll(movedCarried);saveCarried(path)
        checkBars=checkBars.map(::number)
    }

    /** Clefs, keys and times put right, by part: the bar each starts at to what it is. Kept with the part's settings. */
    private val sigs = HashMap<String, MutableMap<Int, com.inksheets.core.omr.SigFix>>()
    private fun sigKey(path: String) = "sheets_sig:" + (state?.relative(File(path)) ?: path)
    private fun sigsOf(path: String): MutableMap<Int, com.inksheets.core.omr.SigFix> = sigs.getOrPut(path) {
        com.inksheets.core.omr.Signatures.decode(kept(sigKey(path), path)).toMutableMap()
    }

    /** The clef, key or time put right from bar [number] of the part in front, if any. */
    fun signatureAt(s: SheetsState, number: Int): com.inksheets.core.omr.SigFix? = s.currentPath?.let { sigsOf(it)[number] }

    /**
     * The clef, key and time are [fix] from bar [number] of the part in front on (until the print
     * changes them), or as read again (null): kept, written down for teaching, and the bar up shown
     * again with its readings made anew.
     */
    fun setSignature(s: SheetsState, number: Int, fix: com.inksheets.core.omr.SigFix?) {
        val path = s.currentPath ?: return
        val f = sigsOf(path)
        if (fix == null || fix == com.inksheets.core.omr.SigFix()) f.remove(number) else f[number] = fix
        keep(sigKey(path), path, com.inksheets.core.omr.Signatures.encode(f))
        sigDraft = null
        val m = scoreHere(s)?.measures?.firstOrNull { it.number == number }
        if (fix != null && m != null) scoreHere(s)?.pageWidths?.getOrNull(m.page)?.takeIf { it > 0 }?.let { w -> Transcriber.recordSignature(s, File(path), m, w, fix) }
        changed()
        if (checking) showBar(s)
    }

    /** Fix laid out small (a short screen): what can go, goes. */
    var compact by mutableStateOf(false)

    /** A clef, key and time being chosen for the bar up (null when not). */
    var sigDraft by mutableStateOf<com.inksheets.core.omr.SigFix?>(null)

    /** The doubt a bar you marked wrong carries. */
    private const val WRONG = "you marked it wrong"

    private val wrong = HashMap<String, MutableSet<Int>>()
    private fun wrongKey(path: String) = "sheets_wrong:" + (state?.relative(File(path)) ?: path)
    private fun wrongOf(path: String): MutableSet<Int> = wrong.getOrPut(path) {
        kept(wrongKey(path), path)?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.toMutableSet() ?: HashSet()
    }
    private fun saveWrong(path: String) = keep(wrongKey(path), path, wrongOf(path).sorted().joinToString(",").ifEmpty { null })

    /**
     * Bars [bars] of the part in front are wrong, though read as sure (or fixed before): put in
     * doubt - any fix of them set aside - and gone through at once, the first of them first.
     */
    fun markWrong(s: SheetsState, bars: IntRange) {
        val path = s.currentPath ?: return
        val w = wrongOf(path)
        val f = fixesOf(path)
        for (n in bars) { w += n; f.remove(n) }
        // Said wrong: a fix carried here from another part goes too.
        if (carriedOf(path).removeAll { it.bar in bars }) saveCarried(path)
        saveWrong(path)
        keep(fixKey(path), path, com.inksheets.core.omr.Scores.encodeFixes(f))
        // What those fixes had carried to the other parts goes back with them.
        for (n in bars) carryOut(s, path, n)
        changed()
        // Just these bars to go through - not every bar in doubt in the part: done with them, done.
        startCheckOf(s, bars.toList())
    }

    /** Go through just bars [numbers] of the part in front (those said to be wrong), and no others. */
    private fun startCheckOf(s: SheetsState, numbers: List<Int>) {
        history.clear()
        val score = scoreHere(s) ?: return
        val here = numbers.filter { n -> score.measures.any { it.number == n } }
        if (here.isEmpty()) return
        checkBars = here
        checking = true
        checkAt = 0
        showBar(s)
    }

    /** Whether any of [bars] reads as sure: something to say is wrong. */
    fun anySure(s: SheetsState, bars: IntRange): Boolean =
        scoreHere(s)?.measures?.any { it.bars == 1 && it.number in bars && it.sure } == true

    fun scoreHere(s: SheetsState): Score? {
        // Shared controls must redraw together when a reading finishes or a correction changes.
        // Disk-cache reads alone are not observable Compose state.
        version
        Transcriber.shown
        // The part's sisters' fixes that are its own too (throttled; cheap when nothing changed).
        runCatching { carryIn(s) }
        return s.currentPath?.let { scoreOf(it) }
    }

    // ---- the tools -----------------------------------------------------------------------------

    fun choose(t: Tool) {
        val wasMask=maskBrushEnabled
        if (maskBrushEnabled) {
            putMaskBrushDown()
        }
        val was = tool
        tool = if (tool == t && !wasMask) Tool.NONE else t
        if(tool==Tool.CLEAN) state?.let { s -> s.currentPath?.let { showClean(s,it,CleanView(visible=true)) } }
        // The select tool put away: what it chose let go with it (a choice left over, out of sight,
        // would steer Play to bars far from the page in front).
        if (was == Tool.SELECT && tool != Tool.SELECT) { selection = null; pressStart = null; pressed = null; changed() }
        syncTool()
    }

    /**
     * Presses on the page are the music tools' while one is in hand - and while the music plays (or
     * waits, paused) with the tools out: a tap on a bar plays from it.
     */
    internal fun syncTool() {
        if(maskBrushEnabled && maskBrushPath!=state?.currentPath) { putMaskBrushDown();tool=Tool.NONE }
        // Only while the tools are out, and only on a part that has been read: a tool left in hand
        // must never stop the pages of another song from turning.
        val read = state?.let { s -> s.currentPath?.let { scoreOf(it)?.hasRead(s.pageShown.first) } } == true
        Perform.musicTool = (open || maskBrushEnabled) && ((tool != Tool.NONE && read) || playing != null || paused != null)
    }

    fun showUnderlay(on: Boolean) { underlay = on; changed() }

    fun clearSelection() { selection = null; changed() }

    /** Choose bars [range] (a test, or going to a passage). */
    fun select(range: IntRange?) { selection = range; changed() }

    /** Show bars [numbers] of [path] cleaned up (a test). */
    internal fun cleanUp(path: String, numbers: Collection<Int>) {
        cleanedIn(path) += numbers
        state?.let { showClean(it,path,CleanView(visible=true)) }
        changed()
    }

    /** Every bar of [path] shown as printed again (for tests: not kept). */
    internal fun undoAllClean(path: String) { cleaned.remove(path); changed() }

    // ---- Check: every bar coloured by how sure its reading is; a tap on one puts it right ----

    /** The bars coloured: green sure, yellow worth a look, red in doubt - and a tap on any fixes it. */
    val colours: Boolean get() = tool == Tool.CHECK

    /** After a bar is put right: on to the next red bar (true), or back to the page (false). Remembered. */
    var goOn by mutableStateOf(true)
        private set

    fun chooseGoOn(on: Boolean) { goOn = on; state?.platform?.setPref(K_GO_ON, on.toString()) }

    /** Turn the colours on or off. */
    fun toggleCheck(s: SheetsState) {
        goOn = s.platform.pref(K_GO_ON) != "false"
        // Checking and playing are one or the other: Check stops the music.
        if (tool != Tool.CHECK && (playing != null || paused != null)) stop(s)
        if (tool == Tool.CHECK) { if (checking) endCheck(); choose(Tool.CHECK) } else choose(Tool.CHECK)
        changed()
    }

    /** The bars to put right in the part in front: those in doubt (red), not yet fixed. */
    fun redCount(s: SheetsState): Int = scoreHere(s)?.measures?.count { !it.sure && it.bars == 1 } ?: 0

    /**
     * Put bar [bar] right - whatever colour it is - and then, if [goOn], the red bars after it
     * (round to the start), one by one.
     */
    fun fixBar(s: SheetsState, bar: Int) {
        val score = scoreHere(s) ?: return
        if (score.measures.none { it.number == bar }) return
        val reds = if (!goOn) emptyList() else score.measures.filter { !it.sure && it.bars == 1 && it.number != bar }
            .sortedWith(compareBy({ it.number < bar }, { it.number })).map { it.number }
        startCheckOf(s, listOf(bar) + reds)
    }

    private const val K_GO_ON = "sheets_fix_goes_on"

    /** Back to playing: Fix and Check put away, the tools and strips folded, the view untouched. */
    fun putAway(s: SheetsState) {
        if (checking) endCheck()
        if (tool == Tool.CHECK) choose(Tool.CHECK)
        close(s)
        s.stripCollapsed = true
    }

    fun close(s: SheetsState) {
        putMaskBrushDown()
        stop(s)
        if (checking) endCheck()
        open = false
        tool = Tool.NONE
        syncTool()
        underlay = false
        selection = null
        changed()
    }

    // ---- bars put right by hand: offered readings of the doubtful ones, one picked -----------

    /** Bars put right, by part: bar number to what it is. Kept with the part's settings (on this device). */
    private val fixes = HashMap<String, MutableMap<Int, List<com.inksheets.core.omr.Event>>>()
    private fun fixKey(path: String) = "sheets_fixed:" + (state?.relative(File(path)) ?: path)
    private fun fixesOf(path: String): MutableMap<Int, List<com.inksheets.core.omr.Event>> = fixes.getOrPut(path) {
        kept(fixKey(path), path)?.let { com.inksheets.core.omr.Scores.decodeFixes(it).toMutableMap() } ?: HashMap()
    }

    /** Bar [number] of [path] is [events]: kept, and no longer in doubt. */
    fun fix(path: String, number: Int, events: List<com.inksheets.core.omr.Event>) {
        val f = fixesOf(path)
        f[number] = events
        keep(fixKey(path), path, com.inksheets.core.omr.Scores.encodeFixes(f))
        // Put right: no longer the bar you said was wrong.
        if (wrongOf(path).remove(number)) saveWrong(path)
        // The same bar in the song's other parts, if it is the same measure: put right there too.
        lastKept = path to number
        lastCarried = state?.let { carryOut(it, path, number) }
        changed()
    }

    // ---- fixes carried to the song's other parts -------------------------------------------------

    /**
     * The parts that had this fix carried to them by the last bar kept (their names), or none; for
     * tests and logs - carrying is quiet: those bars simply count as put right.
     */
    var lastCarried: List<String>? = null
        private set
    private var lastKept: Pair<String, Int>? = null

    /** Bars carried over from other parts, by file: kept with the part's edits, apart from the part's own fixes. */
    private val carried = HashMap<String, MutableList<com.inksheets.core.omr.CarriedFix>>()
    private fun carriedKey(path: String) = "sheets_carried:" + (state?.relative(File(path)) ?: path)
    private fun carriedOf(path: String): MutableList<com.inksheets.core.omr.CarriedFix> = carried.getOrPut(path) {
        kept(carriedKey(path), path)?.let { com.inksheets.core.omr.Scores.decodeCarried(it).toMutableList() } ?: ArrayList()
    }
    private fun saveCarried(path: String) {
        val list = carriedOf(path)
        keep(carriedKey(path), path, if (list.isEmpty()) null else com.inksheets.core.omr.Scores.encodeCarried(list))
    }
    private fun carriedFixes(path: String): Map<Int, List<com.inksheets.core.omr.Event>> =
        carriedOf(path).let { l -> if (l.isEmpty()) emptyMap() else l.filter { it.events.isNotEmpty() }.associate { it.bar to it.events } }

    /** Where bar [number] of the part in front was put right from another part's fix: "put right from Flute", or null. */
    fun carriedNote(s: SheetsState, number: Int): String? {
        val path = s.currentPath ?: return null
        if (fixesOf(path).containsKey(number)) return null
        return carriedOf(path).lastOrNull { it.bar == number && it.events.isNotEmpty() }?.let { "put right from ${it.fromName}" }
    }

    /** A part of the song for carrying fixes between: its file, how far its instrument is written above where it sounds, its reading as read (its numbers from 1), and how far those are from the file's. */
    private class Peer(val part: com.inksheets.core.Part, val path: String, val semis: Int, val read: Score, val offset: Int)

    private fun peerOf(s: SheetsState, part: com.inksheets.core.Part, file: File): Peer? {
        val semis = part.instrument?.let { com.inksheets.core.PartChoice.seat(it).first }?.let { com.inksheets.core.Instruments.byId[it] }?.transpose ?: return null
        val whole = asRead(file.absolutePath) ?: return null
        val (local, offset) = Transcriber.partOf(whole, part)
        return Peer(part, file.absolutePath, semis, local, offset)
    }

    /** The part with the music at [path] that is in front (else the song's first with that file), and the song's other parts. */
    private fun peersAt(s: SheetsState, path: String): Pair<Peer, List<Peer>>? {
        val song = s.current ?: return null
        val shown = s.partShown()?.takeIf { s.fileOf(it.file)?.absolutePath == path }
            ?: song.parts.firstOrNull { s.fileOf(it.file)?.absolutePath == path } ?: return null
        val me = peerOf(s, shown, File(path)) ?: return null
        val others = song.parts.filter { it.id != shown.id && !it.dup && !(it.label ?: "").contains("score", true) && it.instrument?.contains("score", true) != true }
            .mapNotNull { p -> s.fileOf(p.file)?.takeIf { f -> f.isFile }?.let { p to it } }
            .filter { (p, f) -> f.absolutePath != path || (p.firstPage != null && p.firstPage != shown.firstPage) }
            .distinctBy { (p, f) -> f.absolutePath to p.firstPage }
            .mapNotNull { (p, f) -> peerOf(s, p, f) }
        return me to others
    }

    private fun localFixes(path: String, offset: Int): Map<Int, List<com.inksheets.core.omr.Event>> =
        fixesOf(path).entries.associate { (it.key - offset) to it.value }

    private fun hasOwnSay(path: String, fileBar: Int) = fixesOf(path).containsKey(fileBar) || fileBar in wrongOf(path)

    /**
     * Bar [number] of [path] has been put right (or set back): the same bar of the song's other
     * parts put right the same way where it is the same measure (see CarryFix), and any it was
     * carried to before taken back. Returns the names of the parts it was carried to.
     */
    private fun carryOut(s: SheetsState, path: String, number: Int): List<String> {
        val (me, others) = peersAt(s, path) ?: return emptyList()
        val bar = number - me.offset
        val mine = localFixes(path, me.offset)
        val names = ArrayList<String>()
        for (o in others) {
            val list = carriedOf(o.path)
            val fileBar = bar + o.offset
            var changed = list.removeAll { it.fromId == me.part.id && it.fromBar == number && it.bar == fileBar }
            if (!hasOwnSay(o.path, fileBar) && list.none { it.bar == fileBar }) {
                com.inksheets.core.omr.CarryFix.carry(me.read, mine, me.semis, bar, o.read, o.semis)?.let { c ->
                    list += com.inksheets.core.omr.CarriedFix(fileBar, me.part.id, com.inksheets.core.Instruments.partName(me.part), number, c.events, c.confirmed)
                    names += com.inksheets.core.Instruments.partName(o.part)
                    changed = true
                }
            }
            if (changed) saveCarried(o.path)
        }
        return names
    }

    /** The carried copies of the fix last kept taken back (Back does this too). */
    fun undoCarried() {
        val (path, number) = lastKept ?: return
        val s = state ?: return
        val (me, others) = peersAt(s, path) ?: return
        for (o in others) {
            // Left as an empty mark, so looking again for fixes to carry in does not bring it back.
            val list = carriedOf(o.path)
            var any = false
            for (i in list.indices) if (list[i].fromId == me.part.id && list[i].fromBar == number && list[i].events.isNotEmpty()) { list[i] = list[i].copy(events = emptyList()); any = true }
            if (any) saveCarried(o.path)
        }
        lastCarried = null
        changed()
    }

    private val carryChecked = HashMap<String, Pair<Long, String>>()

    /**
     * Whatever the song's other parts have had put right that is the same measure in the part in
     * front, put right here too - for a part read after its sisters' bars were fixed (or whose
     * reading arrives from another device). Looked at only now and then, and again when a reading
     * or a fix changes. Returns how many bars were put right.
     */
    fun carryIn(s: SheetsState, force: Boolean = false): Int {
        val path = s.currentPath ?: return 0
        val now = System.currentTimeMillis()
        val before = carryChecked[path]
        if (!force && before != null && now - before.first < 2_500) return 0
        // Cheap first: has any reading or fix changed since last looked?
        val files = (listOf(File(path)) + (s.current?.parts.orEmpty().mapNotNull { s.fileOf(it.file) })).distinctBy { it.absolutePath }
        val stamp = files.joinToString(",") { f ->
            val read = if (scoreSource != null) scoreSource?.invoke(f.absolutePath) else Transcriber.known(f)
            "${System.identityHashCode(read)}:${fixesOf(f.absolutePath).size}:${carriedOf(f.absolutePath).size}"
        }
        carryChecked[path] = now to stamp
        if (!force && before?.second == stamp) return 0
        val (me, others) = peersAt(s, path) ?: return 0
        var added = 0
        val list = carriedOf(path)
        for (o in others) {
            val theirs = localFixes(o.path, o.offset)
            for (n in theirs.keys.sorted()) {
                val fileBar = n + me.offset
                val from = n + o.offset
                if (hasOwnSay(path, fileBar) || list.any { it.bar == fileBar }) continue
                com.inksheets.core.omr.CarryFix.carry(o.read, theirs, o.semis, n, me.read, me.semis)?.let { c ->
                    list += com.inksheets.core.omr.CarriedFix(fileBar, o.part.id, com.inksheets.core.Instruments.partName(o.part), from, c.events, c.confirmed)
                    added++
                }
            }
        }
        if (added > 0) { saveCarried(path); s.platform.onMain { changed() } }
        return added
    }

    /**
     * Going through the bars in doubt: [checkBars] their numbers, [checkAt] which one is up,
     * [offered] the readings offered for it (best first), [rejected] those turned down.
     */
    var checking by mutableStateOf(false)
        private set
    var checkBars by mutableStateOf<List<Int>>(emptyList())
        private set
    var checkAt by mutableIntStateOf(0)
        private set
    var offered by mutableStateOf<List<com.inksheets.core.omr.BarChoices.Choice>>(emptyList())
        private set
    private var rejected = ArrayList<List<com.inksheets.core.omr.Event>>()
    /** How many times "None of these" was pressed for the bar up. */
    private var noneCount = 0
    /** Looked deeper for this bar already (the first readings turned down). */
    var askedAgain by mutableStateOf(false)
        private set
    /** The bar up is being looked at again (other looks at its staff), its readings to join those offered. */
    var looking by mutableStateOf(false)
        private set
    /** What the other looks at the bar up saw. */
    private var looked: List<com.inksheets.core.omr.Measure> = emptyList()
    /** The bar up as printed, cut from its page (null until it is ready). */
    var barPicture by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set
    /** Changed whenever another bar comes up (or the check ends): a look for an earlier one is let go. */
    private var lookToken = 0
    /** Looked further at the bar up already (once is enough: the reader sees the same each time). */
    private var lookedDeeper = false

    /** The bar up looked at again in the background; the readings offered made again with what was seen, if it is still up. */
    private fun lookAt(s: SheetsState, m: com.inksheets.core.omr.Measure, deeper: Boolean) {
        val path = s.currentPath ?: return
        val width = scoreHere(s)?.pageWidths?.getOrNull(m.page)?.takeIf { it > 0 } ?: return
        val number = m.number
        val token = lookToken
        if (deeper) lookedDeeper = true
        looking = true
        Transcriber.lookAgain(s, File(path), m, width, deeper, wanted = { token == lookToken }) { seen ->
            if (token != lookToken || !checking || barUp(s)?.number != number) return@lookAgain
            looking = false
            looked = looked + seen
            val now = barUp(s) ?: return@lookAgain
            // As far as the user has gone with this bar now - not as when this look began.
            offered = com.inksheets.core.omr.BarChoices.of(now, 3, rejected = rejected, deeper = askedAgain, looked = looked)
            // Nothing left to offer, even looked at further: left in doubt, on to the next.
            if (offered.isEmpty()) { said = "No other reading of bar $number - left in doubt"; next(s); return@lookAgain }
            changed()
        }
    }

    /** The bar up now. */
    fun barUp(s: SheetsState): com.inksheets.core.omr.Measure? {
        val n = checkBars.getOrNull(checkAt) ?: return null
        return scoreHere(s)?.measures?.firstOrNull { it.number == n }
    }

    /** The bars in doubt in the part in front, to go through; false when there are none. */
    fun startCheck(s: SheetsState): Boolean {
        history.clear()
        val score = scoreHere(s) ?: return false
        // Where you are first: on the page in front, the bars you asked to clean (framed until
        // checked), then its others; then the pages after it, and those before it last.
        val here = s.pageShown.first
        val clean = s.currentPath?.let { cleanedIn(it) }.orEmpty()
        checkBars = score.measures.filter { !it.sure }
            .sortedWith(compareBy({ it.page < here }, { it.page != here }, { it.page }, { it.number !in clean }, { it.number }))
            .map { it.number }
        if (checkBars.isEmpty()) { said = "No bars in doubt"; return false }
        checking = true
        checkAt = 0
        showBar(s)
        return true
    }

    private fun showBar(s: SheetsState) {
        rejected = ArrayList(); noneCount = 0; askedAgain = false; focus = null; looked = emptyList(); looking = false; lookedDeeper = false; lookToken++
        barPicture = null; editing = null; sigDraft = null; numbering = false;cancelSplit();restCounting=false
        val m = barUp(s) ?: run { endCheck(); return }
        // The second looks taken as its page was read: ready at once, no waiting on a look now.
        val ready = s.currentPath?.let { Transcriber.lookedFor(s, File(it), m) }.orEmpty()
        looked = ready
        offered = com.inksheets.core.omr.BarChoices.of(m, 3, looked = ready)
        // Its picture first (quick), then the looks again.
        val path = s.currentPath
        val width = scoreHere(s)?.pageWidths?.getOrNull(m.page)?.takeIf { it > 0 }
        if (path != null && width != null) {
            val token = lookToken
            Transcriber.barPicture(s, File(path), m, width, wanted = { token == lookToken }) { pic -> if (token == lookToken) barPicture = pic }
        }
        if (ready.isEmpty()) lookAt(s, m, deeper = false)
        // The next bar's page drawn ahead, if it is another.
        checkBars.getOrNull(checkAt + 1)?.let { n -> scoreHere(s)?.measures?.firstOrNull { it.number == n } }?.let { nx ->
            val w = scoreHere(s)?.pageWidths?.getOrNull(nx.page)?.takeIf { it > 0 }
            if (path != null && w != null && nx.page != m.page) Transcriber.drawAhead(s, File(path), nx.page, w)
        }
        goTo(s, m.number)
        selection = m.number..m.number
        changed()
    }

    /** The bars put right in this run of Fix, latest last, with what each was before: for Back. */
    private val history = ArrayList<Triple<Int, Int, List<com.inksheets.core.omr.Event>?>>()

    /** There is a bar to go back to: the last one put right or passed in this run. */
    val canGoBack: Boolean get() = checking && (history.isNotEmpty() || checkAt > 0)

    /** Back to the bar before - what was picked for it undone - to be done again. */
    fun back(s: SheetsState) {
        val path = s.currentPath ?: return
        val last = history.removeLastOrNull()
        if (last == null) { if (checkAt > 0) { checkAt--; showBar(s) }; return }
        val (index, number, before) = last
        val f = fixesOf(path)
        if (before == null) f.remove(number) else f[number] = before
        keep(fixKey(path), path, com.inksheets.core.omr.Scores.encodeFixes(f))
        // What that fix carried to the other parts taken back with it (or carried again, as the fix before it was).
        lastKept = null
        lastCarried = carryOut(s, path, number).takeIf { it.isNotEmpty() }
        checkAt = index.coerceIn(0, checkBars.lastIndex.coerceAtLeast(0))
        changed()
        showBar(s)
    }

    /** [choice] is what bar up is: kept, and on to the next. */
    fun pick(s: SheetsState, choice: com.inksheets.core.omr.BarChoices.Choice, how: String = "pick") {
        val path = s.currentPath ?: return
        val m = barUp(s) ?: return
        history += Triple(checkAt, m.number, fixesOf(path)[m.number])
        fix(path, m.number, choice.events)
        // What it really is, kept for teaching the reader (the bar as it was read: its place on the page).
        scoreHere(s)?.pageWidths?.getOrNull(m.page)?.takeIf { it > 0 }?.let { w ->
            val read = Transcriber.known(File(path))?.measures?.firstOrNull { it.number == m.number } ?: m
            Transcriber.recordFix(s, File(path), read, w, choice.events, how, noneCount, focus)
        }
        next(s)
    }

    /** The bar up being put right by hand (none of the readings is it): its events as they stand, or null. */
    var editing by mutableStateOf<List<com.inksheets.core.omr.Event>?>(null)
        private set
    /** Which of [editing]'s events is chosen to change. */
    var editAt by mutableStateOf(0)

    /** Put bar up right by hand, starting from [choice] - the reading nearest what is printed. */
    fun startEdit(choice: com.inksheets.core.omr.BarChoices.Choice) { editing = choice.events; editAt = 0; editBack.clear() }

    /** What the bar was before each change by hand, the last last: for taking changes back. */
    private val editBack = ArrayList<List<com.inksheets.core.omr.Event>>()
    val canUndoEdit: Boolean get() = editing != null && editBack.isNotEmpty() && editSerial >= 0
    /** Counts the changes (so what shows whether one can be taken back looks again). */
    private var editSerial by mutableIntStateOf(0)

    /** One change made by hand: [change] gives the events anew; the event chosen kept in range. */
    fun edit(change: (List<com.inksheets.core.omr.Event>) -> List<com.inksheets.core.omr.Event>) {
        val now = editing ?: return
        val next = change(now)
        if (next == now) return
        editBack += now
        editSerial++
        editing = next
        editAt = editAt.coerceIn(0, maxOf(0, next.size - 1))
    }

    /** The last change by hand taken back. */
    fun undoEdit() {
        val back = editBack.removeLastOrNull() ?: return
        editSerial++
        editing = back
        editAt = editAt.coerceIn(0, maxOf(0, back.size - 1))
    }

    fun cancelEdit() { editing = null; editBack.clear() }

    /** The bar as put right by hand is what it is: kept (and taught), and on to the next. */
    fun finishEdit(s: SheetsState) {
        val events = editing ?: return
        editing = null
        pick(s, com.inksheets.core.omr.BarChoices.Choice(events, listOf("Put right by hand"), 0f), how = "hand")
    }

    /** None of those: others, looked for further; when there are none left, on to the next bar. */
    fun noneOfThese(s: SheetsState) {
        val m = barUp(s) ?: return
        noneCount++
        rejected += offered.map { it.events }
        val more = com.inksheets.core.omr.BarChoices.of(m, 3, rejected = rejected, deeper = true, looked = looked)
        askedAgain = true
        // Looked at further still (once), whatever is offered meanwhile: what that sees joins in.
        if (!lookedDeeper) lookAt(s, m, deeper = true)
        if (more.isEmpty() && !looking) { said = "No other reading of bar ${m.number} - left in doubt"; next(s); return }
        offered = more
        changed()
    }

    /** What the player said is off with the bar up's readings (a key of [BarChoices.FOCUS]), or none. */
    var focus by mutableStateOf<String?>(null)
        private set

    /** Putting the bar up's number right (Fix's "Bar number"). */
    var numbering by mutableStateOf(false)

    /** The readings offered again, all about [what] (including directional triplet failures) - or as before (null). */
    fun narrow(s: SheetsState, what: String?) {
        val m = barUp(s) ?: return
        focus = what
        rejected += offered.map { it.events }.filter { o -> rejected.none { it == o } }
        val kinds = what?.let { com.inksheets.core.omr.BarChoices.FOCUS[it] }
        val more = com.inksheets.core.omr.BarChoices.of(m, 3, rejected = rejected, deeper = true, looked = looked, focus = kinds)
        if (more.isEmpty()) { said = "No other reading changing ${what?.lowercase() ?: "it"} - try another, or Edit"; changed(); return }
        offered = more
        changed()
    }

    private fun structureKey(path: String)="sheets_structure:"+(state?.relative(File(path)) ?: path)
    private fun structuresOf(path: String)=com.inksheets.core.omr.MeasureStructure.decode(kept(structureKey(path),path))
    var splitting by mutableStateOf(false)
    var restCounting by mutableStateOf(false)
    var splitCuts by mutableStateOf<List<Float>>(emptyList())
    fun cancelSplit() { splitting=false;splitCuts=emptyList() }
    fun toggleSplitBoundary(x: Float) {
        val close=splitCuts.firstOrNull { kotlin.math.abs(it-x)<12f }
        splitCuts=if(close!=null) splitCuts-close else (splitCuts+x).sorted()
    }
    fun previewSplit(s: SheetsState): List<Measure> = barUp(s)?.let {
        com.inksheets.core.omr.MeasureStructure.split(it,splitCuts)
    }.orEmpty()

    /** Open a source boundary editor; nothing changes until its preview is accepted. */
    fun notOneBar(s: SheetsState) {
        val m=barUp(s) ?: return
        splitting=true
        val count=kotlin.math.round(m.events.sumOf { it.duration.quarters }/m.time.quarters).toInt().coerceIn(2,8)
        splitCuts=(1 until count).map { m.box.left+m.box.width*it.toFloat()/count }
    }

    fun applySplit(s: SheetsState) {
        val path = s.currentPath ?: return
        val m = barUp(s) ?: return
        val before=scoreHere(s) ?: return
        val width=before.pageWidths.getOrNull(m.page)?.takeIf { it>0 } ?: return
        val pieces=previewSplit(s)
        if(pieces.size<2) return
        val delta=pieces.size-1
        fun <T> shift(map: MutableMap<Int,T>,after: Int=m.number) {
            val moved=map.mapKeys { (n,_) -> if(n>after) n+delta else n };map.clear();map.putAll(moved)
        }
        val raw=(scoreSource?.invoke(path) ?: Transcriber.known(File(path))) ?: return
        val structured=com.inksheets.core.omr.MeasureStructure.apply(raw,structuresOf(path))
        val rawNumber=structured.measures.firstOrNull { it.page==m.page && it.staff==m.staff && it.box==m.box }?.number ?: return
        val beforeNumbering=renumberedBack(path,m.number)
        val rests=restsOf(path);shift(rests,rawNumber);keep(restKey(path),path,rests.entries.joinToString(",") { "${it.key}=${it.value}" })
        val numbers=numbersOf(path);shift(numbers,beforeNumbering);keep(numberKey(path),path,numbers.entries.joinToString(",") { "${it.key}=${it.value}" })
        val correction=com.inksheets.core.omr.MeasureStructure.correction(m,width,splitCuts)
        keep(structureKey(path),path,com.inksheets.core.omr.MeasureStructure.encode(structuresOf(path)+correction))
        val after=baseOf(path) ?: return
        val newPieces=after.measures.filter { it.page==m.page && it.staff==m.staff && it.box.left>=m.box.left && it.box.right<=m.box.right }
        fun remap(number: Int): Int {
            val old=before.measures.firstOrNull { it.number==number } ?: return number
            return after.measures.firstOrNull { it.page==old.page && it.staff==old.staff && it.box==old.box }?.number
                ?: if(number==m.number) newPieces.firstOrNull()?.number ?: number else number
        }
        fun <T> move(map: MutableMap<Int,T>) { val moved=map.mapKeys { (n,_) -> remap(n) };map.clear();map.putAll(moved) }
        val fixes=fixesOf(path)
        val hadOwn=fixes.containsKey(m.number) || carriedOf(path).any { it.bar==m.number }
        move(fixes)
        if(hadOwn) { fixes.remove(remap(m.number));newPieces.zip(pieces).forEach { (target,source) -> fixes[target.number]=source.events } }
        keep(fixKey(path),path,com.inksheets.core.omr.Scores.encodeFixes(fixes))
        val sig=sigsOf(path);move(sig);keep(sigKey(path),path,com.inksheets.core.omr.Signatures.encode(sig))
        val wrong=wrongOf(path);val shiftedWrong=wrong.map(::remap);wrong.clear();wrong.addAll(shiftedWrong);saveWrong(path)
        val clean=cleanedIn(path);val movedClean=clean.map(::remap).toMutableSet()
        if(m.number in clean) movedClean.addAll(newPieces.map { it.number })
        cleaned[path]=movedClean;keep(keyOf(path),path,movedClean.sorted().joinToString(","))
        val carried=carriedOf(path);val movedCarried=carried.filterNot { it.bar==m.number }.map { it.copy(bar=remap(it.bar)) };carried.clear();carried.addAll(movedCarried);saveCarried(path)
        Transcriber.recordNotABar(s,File(path),m,width)
        val pending=checkBars.drop(checkAt+1).map(::remap)
        cancelSplit();history.clear();changed()
        startCheckOf(s,(newPieces.map { it.number }+pending).distinct())
        said="Split into ${pieces.size} bars; check each reading"
    }

    /**
     * Leave bar up as it is, and on to the next - written down (with what was turned down for it)
     * for finding what the readings offered miss.
     */
    fun skip(s: SheetsState) {
        val path = s.currentPath
        val m = barUp(s)
        if (path != null && m != null) history += Triple(checkAt, m.number, fixesOf(path)[m.number])
        if (path != null && m != null) scoreHere(s)?.pageWidths?.getOrNull(m.page)?.takeIf { it > 0 }?.let { w ->
            val read = Transcriber.known(File(path))?.measures?.firstOrNull { it.number == m.number } ?: m
            Transcriber.recordSkip(s, File(path), read, w, rejected + offered.map { it.events }, noneCount, focus)
        }
        next(s)
    }

    /** On to the next bar still in doubt (one a clef, key or time put right made sure is passed). */
    fun next(s: SheetsState) {
        val bars = scoreHere(s)?.measures.orEmpty()
        var i = checkAt + 1
        while (i < checkBars.size && bars.firstOrNull { it.number == checkBars[i] }?.sure == true) i++
        if (i >= checkBars.size) { val many = checkBars.size > 1; endCheck(); said = if (many) "All the bars in doubt gone through" else null; return }
        checkAt = i
        showBar(s)
    }

    fun endCheck() {
        cancelSplit();restCounting=false
        checking = false
        editing = null
        sigDraft = null
        looking = false
        barPicture = null
        lookToken++
        offered = emptyList()
        selection = null
        changed()
    }

    // ---- bars cleaned up, kept on this device by part ---------------------------------------

    private val cleaned = HashMap<String, MutableSet<Int>>()
    private val undo = ArrayList<Pair<String, Set<Int>>>()

    private fun keyOf(path: String) = "sheets_clean:" + (state?.relative(File(path)) ?: path)

    private fun cleanedIn(path: String): MutableSet<Int> = cleaned.getOrPut(path) {
        kept(keyOf(path), path)?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.toMutableSet() ?: HashSet()
    }

    private fun saveCleaned(path: String) {
        val set = cleanedIn(path)
        keep(keyOf(path), path, if (set.isEmpty()) null else set.sorted().joinToString(","))
    }

    fun canUndo(s: SheetsState) = undo.any { it.first == s.currentPath }

    fun cleanEnabled(s: SheetsState): Boolean {
        version
        val path = s.currentPath ?: return false
        val view=cleanView(s,path)
        return view.visible && ((!view.masksOnly && cleanedIn(path).isNotEmpty()) || CleanMasks.hasPaint(s,path,s.pageShown.first))
    }

    fun toggleClean(s: SheetsState) {
        val path = s.currentPath ?: return
        val view=cleanView(s,path)
        if (cleanEnabled(s)) {
            showClean(s,path,view.copy(visible=false))
            if (maskBrushEnabled) { putMaskBrushDown();tool = Tool.NONE;syncTool() }
        } else {
            // An empty mask is a brush-ready view, not content that Clean can reveal.
            // The explicit Clean command must still turn on the whole-page reading.
            if(view.masksOnly && !CleanMasks.hasPaint(s,path,s.pageShown.first)) {
                if(maskBrushEnabled) {putMaskBrushDown();tool=Tool.NONE;syncTool()}
                cleanWhole(s,true)
            } else {
                showClean(s,path,view.copy(visible=true))
                if(!view.masksOnly && cleanedIn(path).isEmpty() && !CleanMasks.hasMask(s,path,s.pageShown.first)) cleanWhole(s,true)
            }
        }
        changed()
    }

    fun toggleMaskBrush(s: SheetsState) {
        val path = s.currentPath ?: return
        if (scoreHere(s)?.hasRead(s.pageShown.first) != true) return
        if(maskBrushEnabled && maskBrushPath==path) { putMaskBrushDown();tool=Tool.NONE }
        else {
            putMaskBrushDown();maskBrushEnabled=true;maskBrushPath=path
            showClean(s,path,CleanView(visible=true,masksOnly=true));tool = Tool.CLEAN
            s.stripCollapsed=false
            if(Perform.on(com.inkslate.core.PerformAction.FULLSCREEN)) Perform.run(com.inkslate.core.PerformAction.FULLSCREEN)
        }
        syncTool(); changed()
    }

    /** Every bar of the part in front shown clean - laid over the page, nothing new made - or none. */
    fun cleanWhole(s: SheetsState, on: Boolean) {
        val path = s.currentPath ?: return
        val score = scoreHere(s) ?: return
        showClean(s,path,CleanView(visible=on,masksOnly=false))
        val set = cleanedIn(path)
        undo += path to set.toSet()
        if (on) set += score.measures.flatMap { m -> m.number until m.number + m.bars } else set.clear()
        saveCleaned(path)
        changed()
    }

    /** Whether the part in front is shown clean: most of its bars cleaned. */
    fun cleanedWhole(s: SheetsState): Boolean {
        version   // (read, so the Clean button is redrawn when it changes)
        val path = s.currentPath ?: return false
        val view=cleanView(s,path)
        if (!view.visible || view.masksOnly) return false
        val n = scoreHere(s)?.measures?.size ?: return false
        return n > 0 && cleanedIn(path).size * 2 >= n
    }

    fun undoClean(s: SheetsState) {
        val path = s.currentPath ?: return
        val i = undo.indexOfLast { it.first == path }
        if (i < 0) return
        val (_, before) = undo.removeAt(i)
        cleaned[path] = before.toMutableSet()
        saveCleaned(path)
        changed()
    }

    fun cleanCount(s: SheetsState) = s.currentPath?.let { cleanedIn(it).size } ?: 0

    // ---- presses on the page ---------------------------------------------------------------

    private var pressStart: Int? = null
    private var cleaning: Boolean? = null   // true adding, false taking away
    private var before: Set<Int>? = null
    private var pressed: IntRange? = null

    /** The bar under ([x], [y]) - page points - on [page]; null when none. */
    private fun barAt(score: Score, page: Int, x: Float, y: Float, k: Float): Measure? {
        val px = x / k; val py = y / k
        return score.measures.filter { it.page == page }.firstOrNull { m ->
            px >= m.box.left && px <= m.box.right && py >= m.box.top - m.space * 3.5f && py <= m.box.bottom + m.space * 3.5f
        }
    }

    private fun scaleOf(score: Score, page: Int, width: Float): Float? {
        val px = score.pageWidths.getOrNull(page) ?: return null
        return if (px <= 0) null else width / px
    }

    /** Page widths in points, as the editor last asked for the marks: for turning a press into bars. */
    private val pageWidth = HashMap<Pair<String, Int>, Float>()

    private fun gesture(path: String, page: Int, pts: FloatArray, done: Boolean) {
        Transcriber.activity() // Also covers mouse/touch paths which bypass native pen input.
        val score = scoreOf(path) ?: run { said = "Read the music first"; return }
        val k = scaleOf(score, page, pageWidth[path to page] ?: return) ?: return
        if (maskBrushEnabled) {
            val s = state ?: return
            if(path!=maskBrushPath || path!=s.currentPath) return
            if (!score.hasRead(page)) return
            // One accepted preview/commit invalidates the overlay once. Throttled pointer
            // samples must leave its geometry/version cache intact until there is new ink.
            if (CleanMasks.gesture(s,path,page,pts,done,Perform.musicBrush,k,notify=false)) changed()
            return
        }
        val bars = (0 until pts.size / 2).mapNotNull { i -> barAt(score, page, pts[2 * i], pts[2 * i + 1], k)?.number }
        // No tool in hand, the music playing or paused: a tap on a bar plays from it (a drag is let be).
        if (tool == Tool.NONE) {
            val s = state ?: return
            if (!done || (playing == null && paused == null) || pts.size < 2) return
            val moved = kotlin.math.hypot(pts[pts.size - 2] - pts[0], pts[pts.size - 1] - pts[1]) / k
            val bar = bars.firstOrNull() ?: return
            val m = score.measures.firstOrNull { it.number == bar } ?: return
            if (moved > m.space * 2f) return
            playFromBar(s, bar)
            return
        }
        when (tool) {
            Tool.SELECT -> {
                if (pressStart == null) pressStart = bars.firstOrNull()
                val a = pressStart ?: return
                val b = bars.lastOrNull() ?: a
                val range = minOf(a, b)..maxOf(a, b)
                if (done) {
                    // A tap on the one bar chosen lets it go.
                    selection = if (pressed == null && selection == range && range.first == range.last) null else range
                    pressStart = null; pressed = null
                } else {
                    if (bars.size > 1) pressed = range
                    selection = range
                }
                changed()
            }
            Tool.WRONG -> {
                // A tap on a bar: it is wrong - fixed now, that bar alone; the tool put down.
                if (!done) return
                val bar = bars.firstOrNull() ?: return
                tool = Tool.NONE
                syncTool()
                state?.let { markWrong(it, bar..bar) }
            }
            Tool.CLEAN -> {
                val set = cleanedIn(path)
                if (cleaning == null) {
                    val first = bars.firstOrNull() ?: return
                    before = set.toSet()
                    cleaning = first !in set
                }
                val adding = cleaning ?: return
                val touched = bars.flatMap { n -> score.measures.first { it.number == n }.let { m -> (m.number until m.number + m.bars) } }
                if (adding) set += touched else set -= touched.toSet()
                if (done) {
                    before?.let { if (it != set) undo += path to it }
                    before = null; cleaning = null
                    saveCleaned(path)
                }
                changed()
            }
            Tool.CHECK -> {
                // A tap on a bar: put it right. A sweep across: the page turns, as ever.
                if (!done || pts.size < 2) return
                val dx = pts[pts.size - 2] - pts[0]; val dy = pts[pts.size - 1] - pts[1]
                val m0 = bars.firstOrNull()?.let { n -> score.measures.firstOrNull { it.number == n } }
                val space = (m0?.space ?: 12f) * k
                if (kotlin.math.abs(dx) > space * 8f && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f) {
                    Perform.run(if (dx < 0) com.inkslate.core.PerformAction.NEXT_PAGE else com.inkslate.core.PerformAction.PREVIOUS_PAGE)
                    return
                }
                if (kotlin.math.hypot(dx, dy) > space * 2f) return
                // A tap on no bar (blank paper): done checking - back to playing, everything put
                // away, the page fitted.
                val bar = bars.firstOrNull() ?: run { state?.let { putAway(it) }; return }
                state?.let { fixBar(it, bar) }
            }
            Tool.NONE -> Unit
        }
    }

    // ---- what is drawn on the page -----------------------------------------------------------

    private const val INK = 0xFF000000.toInt()
    private const val PAPER = 0xFFFFFFFF.toInt()
    private const val UNDER = 0x8C1565C0.toInt()     // the reading over the print: blue, see-through
    private const val DOUBT = 0xD0E65100.toInt()     // a bar that may be read wrong
    private const val CHOSEN = 0x2E1E88E5            // a selection's tint
    private const val CHOSEN_EDGE = 0xCC1E88E5.toInt()
    private const val GREEN = 0x2643A047             // Original Fix confidence colors.
    private const val GREEN_EDGE = 0xB043A047.toInt()
    private const val YELLOW = 0x33FFB300            // worth a look
    private const val YELLOW_EDGE = 0xD0FFB300.toInt()
    private const val RED = 0x38E53935               // in doubt: to put right
    private const val RED_EDGE = 0xE0E53935.toInt()
    private const val FOUND = 0x55FFB300             // the bar gone to
    private const val OFF = 0xE0D32F2F.toInt()       // a bar that sounded off
    private const val CUE = 0xD0455A64.toInt()       // cue notes: small, slate
    private const val STAFF = 0xFF404040.toInt()     // a cleaned bar's staff lines: a printed line's grey

    internal fun marks(path: String, page: Int, width: Float, height: Float): List<PageMark>? {
        pageWidth[path to page] = width
        val key = path to page
        val live = playing?.first ?: paused
        val flash = found?.takeIf { System.currentTimeMillis() - it.second < 2_500 }?.first
        // This is the animation-frame path. Reconstructing the entire corrected score before
        // consulting the page cache cost 5-12 ms even on pages with no overlay marks. Every
        // durable change bumps version, so a matching entry is already the complete answer.
        marksCache[key]?.let { cached ->
            if (cached.version == version && cached.width == width && cached.height == height &&
                cached.flash == flash) {
                if (live == null) return cached.marks
                return markScore(path)?.let { withPlayback(cached.marks, it, page, width, live) }
                    ?: cached.marks
            }
        }
        val score = markScore(path) ?: return null
        val view=state?.let { cleanView(it,path) } ?: CleanView()
        val clean = if (!view.visible || view.masksOnly) emptySet() else cleanedIn(path)
        val brush = if (!view.visible) null else state?.let { CleanMasks.getMask(it,path,page) }
        val off = Listener.offBars.toSet()
        val cueHere = if (cues) cueCache[path].orEmpty() else emptyMap()
        if (!colours && !underlay && clean.isEmpty() && brush == null && selection == null && live == null && flash == null && off.isEmpty() && cueHere.isEmpty()) return null
        val fixed = if (colours) fixesOf(path).keys + carriedFixes(path).keys else emptySet()
        val buildStarted = System.nanoTime()
        val k = scaleOf(score, page, width) ?: return null
        val maskStrokes = brush?.strokes?.let {strokes -> scaledMaskStrokes(key,strokes,k)}
        val partialMask = maskStrokes?.let { PageMark.Mask(it,false,width,height,key) }
        val fullMask = maskStrokes?.let { PageMark.Mask(it,true,width,height,key) }
        val pageMeasures=score.measures.filter { it.page==page }
        val cleanLayers=if(clean.isNotEmpty() || brush!=null) cleanPageLayers(key,pageMeasures,k) else null
        val out = ArrayList<PageMark>()
        var pageIndex=-1
        for ((index, m) in score.measures.withIndex()) {
            if (m.page != page) continue
            pageIndex++
            val sp = m.space * k
            val left = m.box.left * k; val right = m.box.right * k
            val top = m.box.top * k; val bottom = m.box.bottom * k
            val numbers = m.number until m.number + m.bars
            val sel = selection
            if (sel != null && numbers.any { it in sel }) {
                out += PageMark.rect(left, top - sp * 2f, right, bottom + sp * 2f, CHOSEN)
                out += PageMark.line(left, top - sp * 2.4f, right, top - sp * 2.4f, sp * 0.3f, CHOSEN_EDGE)
            }
            if (colours) {
                // How sure the reading is, over the whole bar: the bar being put right outlined.
                val c = if (numbers.first in fixed) com.inksheets.core.omr.Certainty.SURE else m.certainty
                val (fill, edge) = when (c) {
                    com.inksheets.core.omr.Certainty.SURE -> GREEN to GREEN_EDGE
                    com.inksheets.core.omr.Certainty.LOOK -> YELLOW to YELLOW_EDGE
                    com.inksheets.core.omr.Certainty.FIX -> RED to RED_EDGE
                }
                out += PageMark.rect(left + sp * 0.15f, top - sp * 1.5f, right - sp * 0.15f, bottom + sp * 1.5f, fill)
                out += PageMark.line(left + sp * 0.15f, top - sp * 1.7f, right - sp * 0.15f, top - sp * 1.7f, sp * 0.45f, edge)
                if (checking && checkBars.getOrNull(checkAt) == m.number) {
                    val w = sp * 0.3f
                    out += PageMark.line(left, top - sp * 2f, right, top - sp * 2f, w, CHOSEN_EDGE)
                    out += PageMark.line(left, bottom + sp * 2f, right, bottom + sp * 2f, w, CHOSEN_EDGE)
                    out += PageMark.line(left, top - sp * 2f, left, bottom + sp * 2f, w, CHOSEN_EDGE)
                    out += PageMark.line(right, top - sp * 2f, right, bottom + sp * 2f, w, CHOSEN_EDGE)
                }
            }
            if (flash != null && flash in numbers && live == null) out += PlaybackIndicator.marks(left, top, right, bottom, sp, 1f, paused = true)
            // A bar that sounded off when practised: a red bar over it, above the staff - not over the notes.
            if (numbers.any { it in off }) out += PageMark.rect(left + sp * 0.3f, top - sp * 3.4f, right - sp * 0.3f, top - sp * 2.9f, OFF)
            cueHere[index]?.let { out += cueMarks(it, left, right, top, sp) }
            val cleaningStart = out.size
            when {
                numbers.first in clean || brush != null -> out += cleanLayers?.get(pageIndex).orEmpty()
                underlay -> {
                    out += engraved(m, k, UNDER)
                    if (!m.sure) {
                        // A bar that may be read wrong: a small mark above it, not over the notes.
                        val cx = (left + right) / 2
                        out += PageMark(PageMark.Kind.FILL, listOf(floatArrayOf(cx - sp * 0.5f, top - sp * 3.2f, cx + sp * 0.5f, top - sp * 3.2f, cx, top - sp * 2.4f)), DOUBT)
                    }
                }
            }
            if (brush != null) {
                val layer = out.subList(cleaningStart,out.size).toList()
                out.subList(cleaningStart,out.size).clear()
                val mask = if (numbers.first in clean) fullMask else partialMask
                out += layer.map { PageMark(it.kind,it.contours,it.color,it.width,mask) }
            }
        }
        staticMarkBuilds++
        com.inkslate.core.PageMarkStats.recordBuild(System.nanoTime() - buildStarted, out.size)
        marksCache[key] = CachedMarks(version,width,height,flash,out)
        return withPlayback(out, score, page, width, live)
    }

    private fun markScore(path: String): Score? {
        markScores[path]?.takeIf { it.version == version }?.let { return it.score }
        val score = scoreOf(path) ?: return null
        markScores[path] = CachedMarkScore(version, score)
        return score
    }

    /** Add the tiny moving cursor without copying or rebuilding the page-wide list. */
    private fun withPlayback(base: List<PageMark>, score: Score, page: Int, width: Float, live: Int?): List<PageMark> {
        if (live == null) return base
        val m = score.measures.firstOrNull {
            it.page == page && live >= it.number && live < it.number + it.bars
        } ?: return base
        val k = scaleOf(score, page, width) ?: return base
        val moving = PlaybackIndicator.marks(
            m.box.left * k, m.box.top * k, m.box.right * k, m.box.bottom * k,
            m.space * k, playbackProgress, paused = playing == null
        )
        if (moving.isEmpty()) return base
        return object : AbstractList<PageMark>(), com.inkslate.core.LayeredPageMarks {
            override val staticMarks: List<PageMark> get() = base
            override val transientMarks: List<PageMark> get() = moving
            override val size: Int get() = base.size + moving.size
            override fun get(index: Int): PageMark =
                if (index < base.size) base[index] else moving[index - base.size]
        }
    }

    private data class CleanPageLayers(val measures:List<Measure>,val scale:Float,val color:Int?,
                                       val layers:List<List<PageMark>>)
    private val cleanPageCache=object:LinkedHashMap<Pair<String,Int>,CleanPageLayers>(8,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Pair<String,Int>,CleanPageLayers>?)=size>8
    }
    /** Brush clips change every frame; the score's paper, glyphs and retained print do not. */
    private fun cleanPageLayers(key:Pair<String,Int>,measures:List<Measure>,k:Float):List<List<PageMark>> {
        cleanPageCache[key]?.let { cached ->
            if(cached.scale==k && cached.color==keptColor && cached.measures==measures)return cached.layers
        }
        val layers=measures.map { m -> cleanLayer(m,measures,k) }
        cleanPageCache[key]=CleanPageLayers(measures,k,keptColor,layers)
        return layers
    }
    private fun cleanLayer(m:Measure,neighbours:List<Measure>,k:Float):List<PageMark> {
        val out=ArrayList<PageMark>()
        val sp=m.space*k
        val left=m.box.left*k;val right=m.box.right*k
        val top=m.box.top*k;val bottom=m.box.bottom*k
        if(!m.sure) {
            val width=sp*.4f*.35f
            out += PageMark.line(left,top-sp*2f,right,top-sp*2f,width,DOUBT)
            out += PageMark.line(left,bottom+sp*2f,right,bottom+sp*2f,width,DOUBT)
            out += PageMark.line(left,top-sp*2f,left,bottom+sp*2f,width,DOUBT)
            out += PageMark.line(right,top-sp*2f,right,bottom+sp*2f,width,DOUBT)
            return out
        }
        // Cleaned up: the print hidden, the reading in its place.
        // The paper over the print reaches as far as what is redrawn in its place (a dynamic under it, a high note).
        val drawn = engraved(m, k, INK)
        val (above, below) = reachOf(m)
        out += paper(m, k, above, below, PAPER)
        out += drawn
        // What the redraw does not draw, kept as printed: whole, never cut at the paper's edge.
        // Each in its own shade: ink black, pencil and highlighter light, as printed. Its own
        // and its neighbours' on the line that reach into it (each shape is kept by one bar).
        val paperTop = (m.box.top - m.space * above) ; val paperBottom = (m.box.bottom + m.space * below)
        val shapes = neighbours.filter { o -> o.page == m.page && o.staff == m.staff && kotlin.math.abs(o.number - m.number) <= 3 }.flatMap { o ->
            o.kept.indices.filter { i -> o === m || o.kept[i].let { loop ->
                var l = Int.MAX_VALUE; var r = Int.MIN_VALUE; var t = Int.MAX_VALUE; var b = Int.MIN_VALUE
                for (j in loop.indices step 2) { l = minOf(l, loop[j]); r = maxOf(r, loop[j]); t = minOf(t, loop[j + 1]); b = maxOf(b, loop[j + 1]) }
                r >= m.box.left && l <= m.box.right && b >= paperTop && t <= paperBottom
            } }.map { i -> o.kept[i] to (o.keptShade.getOrNull(i) ?: 0) }
        }
        // Paper under every kept shape first: the print under it hidden, so a word or a mark
        // drawn back is never seen twice, a pixel or two apart.
        for ((loop, _) in shapes) {
            var l = Int.MAX_VALUE; var r = Int.MIN_VALUE; var t = Int.MAX_VALUE; var b = Int.MIN_VALUE
            for (j in loop.indices step 2) { l = minOf(l, loop[j]); r = maxOf(r, loop[j]); t = minOf(t, loop[j + 1]); b = maxOf(b, loop[j + 1]) }
            if (l <= r) out += PageMark.rect((l - 2) * k, (t - 2) * k, (r + 2) * k, (b + 2) * k, PAPER)
        }
        shapes.indices.groupBy { shapes[it].second / 32 }.forEach { (band, ids) ->
            val grey = (band * 32 + 16).coerceAtMost(220).let { if (band == 0) 0 else it }
            out += PageMark(PageMark.Kind.FILL, ids.map { i -> shapes[i].first.let { loop -> FloatArray(loop.size) { loop[it] * k } } },
                keptColor ?: if (band == 0) INK else (0xFF shl 24) or (grey shl 16) or (grey shl 8) or grey)
        }
        return out
    }

    /**
     * [m] drawn cleanly where it is, as shapes on the page at [k] (page units to the reading's
     * pixels). Across the bar each point follows the staff as printed there - its lines' height and
     * spacing at the bar's left and right ends ([Measure.lines]) - so a bar redrawn on a scan whose
     * staff runs aslant meets the print either side of it without a step.
     */
    private data class ScaledPageMask(val scale:Float,val source:List<PageMark.MaskStroke>,val scaled:List<PageMark.MaskStroke>)
    private val scaledMaskPages=object:LinkedHashMap<Pair<String,Int>,ScaledPageMask>(8,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Pair<String,Int>,ScaledPageMask>?)=size>8
    }
    private fun scaledMaskStrokes(key:Pair<String,Int>,strokes:List<PageMark.MaskStroke>,k:Float):List<PageMark.MaskStroke> {
        if(k==1f)return strokes
        val old=scaledMaskPages[key]?.takeIf {it.scale==k}
        if(old?.source===strokes)return old.scaled
        var prefix=0
        if(old!=null)while(prefix<minOf(strokes.size,old.source.size) && strokes[prefix]===old.source[prefix])prefix++
        val scaled=ArrayList<PageMark.MaskStroke>(strokes.size)
        if(prefix>0)scaled.addAll(old!!.scaled.subList(0,prefix))
        for(i in prefix until strokes.size) {
            val stroke=strokes[i]
            scaled+=PageMark.MaskStroke(stroke.contours.map {p->FloatArray(p.size){p[it]*k}},stroke.erase)
        }
        scaledMaskPages[key]=ScaledPageMask(k,strokes,scaled)
        return scaled
    }
    private val cleanDrawings=object:LinkedHashMap<Measure,Engraver.Drawing>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Measure,Engraver.Drawing>?)=size>256
    }
    private fun cleanDrawing(m:Measure)=cleanDrawings.getOrPut(m){if(m.bars>1)Engraver.multiRest(m)else Engraver.aligned(m)}
    private data class EngravingKey(val measure:Measure,val scale:Float,val color:Int)
    private val engravingCache=object:LinkedHashMap<EngravingKey,List<PageMark>>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<EngravingKey,List<PageMark>>?)=size>256
    }
    internal fun engraved(m: Measure, k: Float, color: Int): List<PageMark> {
        val cacheKey=EngravingKey(m,k,color)
        engravingCache[cacheKey]?.let{return it}
        // A multi-bar rest redrawn as one: its staff, bar and count (the underlay leaves the print's be).
        if (m.bars > 1 && color != INK) return emptyList()
        val d = cleanDrawing(m)
        val out = ArrayList<PageMark>()
        // The print's own weight: its staff lines as thick as printed, so every stroke drawn - stems,
        // barlines, hairpins, ledger lines - is that much heavier or lighter than the engraver's own,
        // and the redraw looks like the same hand as the page around it.
        val weight = if (m.lineWidth > 0f && m.space > 0f) ((m.lineWidth / m.space) / Engraver.LINE).coerceIn(0.5f, 1.4f) else 1f
        // A point of the drawing (spaces from the bar's left, spaces down from its top line) on the page.
        fun px(xs: Float) = (m.box.left + xs * m.space) * k
        fun py(xs: Float, ys: Float): Float = m.yAt(ys, m.box.left + xs * m.space) * k
        // A staff space where [xs] is: the lines' spacing there.
        fun spAt(xs: Float): Float { val x = m.box.left + xs * m.space; return (m.bottomAt(x) - m.topAt(x)) / 4f * k }
        for (mark in d.marks) when (mark) {
            is Engraver.Stroke -> {
                val staffLine = mark.y1 == mark.y2 && mark.x2 - mark.x1 >= d.width - 0.01f
                // The staff lines are the print's own: only drawn where the bar is cleaned (opaque) -
                // then each from where it is printed at the bar's left to where at its right, as
                // thick as it is printed, so the print either side runs straight on into it.
                if (staffLine && color != INK) continue
                // A scan's lines print grey and a little lighter than their dark core suggests.
                val w = if (staffLine && m.lineWidth > 0f) m.lineWidth * k * 0.85f else (mark.w * weight * spAt(mark.x1)).coerceAtLeast(0.4f)
                out += PageMark.line(px(mark.x1), py(mark.x1, mark.y1), px(mark.x2), py(mark.x2, mark.y2), w, if (staffLine) STAFF else color)
            }
            is Engraver.Symbol -> out += PageMark(PageMark.Kind.FILL, MusicGlyphs[mark.name].polygons(1f,0f,0f).map { polygon ->
                FloatArray(polygon.size) { i ->
                    val pair=i-i%2
                    val xs=mark.x+polygon[pair]*mark.scaleX
                    if(i%2==0)px(xs) else py(xs,mark.y+polygon[pair+1]*mark.scaleY)
                }
            }, color)
            is Engraver.Slab -> out += PageMark(PageMark.Kind.FILL, listOf(FloatArray(mark.points.size) { i -> if (i % 2 == 0) px(mark.points[i]) else py(mark.points[i - 1], mark.points[i]) }), color)
        }
        engravingCache[cacheKey]=out
        return out
    }

    /** How far above the top line and below the bottom one bar [m] redrawn reaches, in spaces: three at least. */
    private fun reachOf(m: Measure): Pair<Float, Float> {
        val d = cleanDrawing(m)
        var top = 0f; var bottom = 4f
        for (mark in d.marks) when (mark) {
            is Engraver.Stroke -> { top = minOf(top, mark.y1, mark.y2); bottom = maxOf(bottom, mark.y1, mark.y2) }
            is Engraver.Symbol -> { top = minOf(top, mark.y - 1.5f); bottom = maxOf(bottom, mark.y + 1.5f) }
            is Engraver.Slab -> for (i in 1 until mark.points.size step 2) { top = minOf(top, mark.points[i]); bottom = maxOf(bottom, mark.points[i]) }
        }
        return maxOf(3f, -top + 0.8f) to maxOf(3f, bottom - 4f + 0.8f)
    }

    /**
     * Paper over bar [m]'s print (page units at [k]): its width less a sliver at each end, and
     * [above] and [below] staff spaces past its lines - following the staff where it runs aslant.
     */
    internal fun paper(m: Measure, k: Float, above: Float, below: Float, color: Int): PageMark {
        val sp = m.space
        val l = m.box.left + sp * 0.15f; val r = m.box.right - sp * 0.15f
        return PageMark(PageMark.Kind.FILL, listOf(floatArrayOf(
            l * k, (m.topAt(l) - sp * above) * k, r * k, (m.topAt(r) - sp * above) * k,
            r * k, (m.bottomAt(r) + sp * below) * k, l * k, (m.bottomAt(l) + sp * below) * k)), color)
    }

    // ---- going to a bar -------------------------------------------------------------------------

    /** Show bar [n] of the part in front, lit a moment; false when there is no such bar. */
    fun goTo(s: SheetsState, n: Int): Boolean {
        val path = s.currentPath ?: return false
        val whole = scoreOf(path) ?: run { said = "Read the music first"; return false }
        val (score, offset) = Transcriber.partOf(whole, s.partShown())
        val m = score.measures.firstOrNull { n >= it.number && n < it.number + it.bars } ?: run { said = "No bar $n in this part"; return false }
        Perform.jumpTo?.invoke(path, m.page)
        found = (n + offset) to System.currentTimeMillis()
        said = null
        changed()
        // The light goes after a moment.
        java.util.Timer("bar-found", true).schedule(object : java.util.TimerTask() { override fun run() = s.platform.onMain { changed() } }, 2_600L)
        return true
    }

    // ---- playing bars ----------------------------------------------------------------------------

    private var player: ScorePlayer? = null
    private var watcher: java.util.Timer? = null
    private var pageFollow: PlaybackPageFollow? = null
    private const val WHO = "score"

    val isPlaying get() = playing != null

    /** The part's instrument: its id and how far it is written above where it sounds. */
    private fun instrumentOf(s: SheetsState): Pair<String?, Int> {
        val id = s.partShown()?.instrument?.let { com.inksheets.core.PartChoice.seat(it).first }
        return id to (id?.let { com.inksheets.core.Instruments.byId[it]?.transpose } ?: 0)
    }

    /**
     * Play the bars chosen - or, with none, from the page in front to the end - at the metronome's
     * tempo, as the part's instrument sounds (or [soundAs]).
     */
    /** Playing and checking are one or the other: playing puts Check (and Fix) away. */
    private fun leaveCheck() { if (checking) endCheck(); if (tool == Tool.CHECK) choose(Tool.CHECK) }

    fun play(s: SheetsState, from: Int? = null) {
        stop(s)
        leaveCheck()
        val path = s.currentPath ?: return
        val whole = scoreOf(path) ?: run { said = "Read the music first"; return }
        // A combined band book is many independent parts in one PDF. Playback is always scoped to
        // the part in front; it must never run off the Euphonium pages into the following Tuba part.
        val (score, offset) = Transcriber.partOf(whole, s.partShown())
        val rate = Sound.rate(s).takeIf { it > 0 } ?: run { said = "No sound output here"; return }
        val (id, transpose) = instrumentOf(s)
        // A passage chosen (and, if from a bar, one in it): from there to its end, straight through,
        // for practising it. Else from the bar asked (or the page in front) on, repeats and all.
        fun local(number: Int): Int = when {
            score.measures.any { number >= it.number && number < it.number + it.bars } -> number
            else -> number - offset
        }
        val localFrom = from?.let(::local)
        val sel = selection?.let { (it.first - offset)..(it.last - offset) }
            ?.takeIf { localFrom == null || localFrom in it }?.takeIf { r -> onPageShown(s, score, r) }
        val last = score.measures.lastOrNull()?.let { it.number + it.bars - 1 } ?: 1
        val first = localFrom ?: sel?.first ?: score.measures.firstOrNull { it.page >= s.pageShown.first }?.number ?: 1
        val layout = com.inksheets.core.omr.StaffPlayback.detect(score, id)
        val source = layout?.guide ?: score
        fun guide(n: Int) = layout?.guideNumber(n) ?: n
        val end = guide(sel?.last ?: last)
        val range = minOf(guide(first), end)..maxOf(guide(first), end)
        val order = if (sel == null) com.inksheets.core.omr.PlayOrder.from(source, range.first) else null
        bandMode = false
        s.platform.log("Play ${File(path).name}: from bar $first to ${range.last} (page ${s.pageShown.first + 1} in front; " +
            "chosen ${selection ?: "none"}${if (selection != null && sel == null) ", not on this page: let be" else ""}; asked from ${from ?: "-"})")
        val tempo = SharedMetronome.bpm
        val start = if (ramp && loop) tempo * rampFrom / 100.0 else tempo
        val percussionName = listOfNotNull(s.partShown()?.label, s.partShown()?.instrument, File(path).nameWithoutExtension).joinToString(" ")
        val sounding = soundAs ?: com.inksheets.core.omr.DrumKind.pitchedInstrument(id, percussionName) ?: id
        val staves = layout?.lanes.orEmpty().map { lane ->
            val instrument = lane.instrument
            val info = instrument?.let { com.inksheets.core.Instruments.byId[it] }
            val drum = if (soundAs == null) com.inksheets.core.omr.DrumKind.of(instrument, info?.name.orEmpty()) else null
            com.inksheets.core.omr.Performance.Staff(lane, info?.transpose ?: 0,
                SampledInstruments.patchFor(s, soundAs ?: instrument), drum)
        }
        if (staves.isNotEmpty()) {
            val names = staves.map { it.lane.instrument?.let { id -> com.inksheets.core.Instruments.byId[id]?.name } }
                .filterNotNull().distinct()
            said = "${staves.size} staves together" + if (names.isEmpty()) "" else " · " + names.joinToString()
        }
        // A drum part on the drums (unless asked to sound as something else).
        val drums = if (soundAs != null) null else com.inksheets.core.omr.DrumKind.of(id, percussionName)
        // The metronome going: its click moves into the music - on the music's own beats, its
        // ritardandos and fermatas too - instead of ticking on beside it on a clock of its own.
        val click = takeClick(s)
        val p = ScorePlayer(Synth(rate).apply { clickSound=Click.sound(s) }, source, range.first, range.last, start, transpose, SampledInstruments.patchFor(s, sounding),
            loop = loop, rampTo = if (ramp && loop) tempo else null, rampStep = rampStep.toDouble(), drums = drums, click = click,
            order = order, staves = staves)
        player = p
        playbackProgress = 0f
        playing = Triple(range.first + offset, start.toInt(), 0)
        pageFollow = PlaybackPageFollow(s.pageShown.first)
        pageFollowSuspended = false
        playbackUnderruns = 0; playbackBufferedMs = 0
        syncTool()
        fun cursor()=com.inksheets.core.omr.PlaybackCursor(p.bar,p.barProgress,p.bpm,p.round,p.finished)
        val history=com.inksheets.core.omr.PlaybackHistory(cursor())
        Sound.play(s, WHO, ahead = true) { buf ->
            val at=p.synth.position;val before=cursor()
            p.fill(buf)
            history.record(at,p.synth.position,before,cursor())
        }
        var lastBar = -1
        watcher = java.util.Timer("score-play", true).apply {
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    s.platform.onMain {
                        if (player !== p || paused!=null) return@onMain
                        // The tempo changed (the metronome, a remote, a pedal): the music goes on at it, smoothly.
                        if (!(ramp && loop) && kotlin.math.abs(SharedMetronome.bpm - p.bpm) > 0.01) p.setTempo(SharedMetronome.bpm)
                        val heard=history.at(Sound.consumedFrames(WHO) ?: 0L)
                        if (heard.finished) { stop(s); return@onMain }
                        val now=Triple(heard.bar + offset,heard.tempo.toInt(),heard.round)
                        val progress = heard.progress
                        if (playing != now || kotlin.math.abs(playbackProgress - progress) >= .01f) {
                            playbackFrame(now, progress)
                        }
                        val clock = System.currentTimeMillis()
                        pageFollow?.observe(s.pageShown.first, clock)
                        updatePlaybackHealth()
                        if (pageFollowSuspended != (pageFollow?.suspended == true)) pageFollowSuspended = pageFollow?.suspended == true
                        // The page follows until the reader flips one manually. Manual browsing is
                        // then left alone for the rest of this playback instead of snapping back.
                        if (heard.bar != lastBar) {
                            lastBar = heard.bar
                            score.measures.firstOrNull { it.number == heard.bar }?.let { m ->
                                if (pageFollow?.turnTo(m.page, s.pageShown.first, clock) == true) Perform.jumpTo?.invoke(path, m.page)
                            }
                        }
                    }
                }
            }, 100L, 100L)
        }
    }

    // ---- the band without you ------------------------------------------------------------------

    /** Play the other parts, not this one. */
    var band by mutableStateOf(false)

    enum class BandReadPhase { CHECKING, READING }
    data class BandReadProgress(val done: Int, val total: Int, val phase: BandReadPhase)
    data class BandReadPrompt(val missingParts: Int, val from: Int?)

    /** Checking or reading the band's parts, with determinate part-level progress. */
    var bandReading by mutableStateOf<BandReadProgress?>(null)
        private set
    var bandReadPrompt by mutableStateOf<BandReadPrompt?>(null)
        private set
    private var bandReadGeneration = 0L
    private var bandReadPool: java.util.concurrent.ExecutorService? = null

    /** The song's other playable parts that have files of their own here: (part, file). */
    private fun availableOtherParts(s: SheetsState): List<Pair<com.inksheets.core.Part, File>> {
        val song = s.current ?: return emptyList()
        val mine = s.partShown()
        return song.parts.filter { it.id != mine?.id && !(it.label ?: "").contains("score", true) &&
            it.instrument?.contains("score", true) != true }
            .mapNotNull { p -> s.fileOf(p.file)?.takeIf { f -> f.isFile }?.let { p to it } }
            // A part sharing this part's pages is this part.
            .filter { (p, f) -> f.absolutePath != s.currentPath || (p.firstPage != null && p.firstPage != mine?.firstPage) }
    }

    private var bandPartSong: String? = null
    var bandPartIds by mutableStateOf<Set<String>?>(null)
        private set
    /** Part-scoped readings assembled by the background preparation step.  Keeping them here
     * avoids reopening and decoding 15-25 score caches on the UI thread when Play is pressed. */
    private var preparedBandSong: String? = null
    private var preparedBandScores: Map<String, Score> = emptyMap()

    /** Parts offered by the playback picker, before its current selection is applied. */
    internal fun bandCandidates(s: SheetsState): List<com.inksheets.core.Part> =
        availableOtherParts(s).map { it.first }

    /** Defaults to every available part. An explicit choice is scoped to one song. */
    internal fun selectedBandPartIds(s: SheetsState): Set<String> {
        val candidates = bandCandidates(s).map { it.id }.toSet()
        val chosen = bandPartIds.takeIf { bandPartSong == s.current?.id } ?: return candidates
        return chosen.intersect(candidates)
    }

    fun chooseBandParts(s: SheetsState, ids: Set<String>) {
        val candidates = bandCandidates(s).map { it.id }.toSet()
        require(ids.isNotEmpty() && ids.all { it in candidates }) { "Choose at least one available band part" }
        bandPartSong = s.current?.id
        bandPartIds = ids.toSet()
        preparedBandSong = null
        preparedBandScores = emptyMap()
    }

    /** Only selected parts are read and rendered; choosing parts never starts work on its own. */
    private fun otherParts(s: SheetsState): List<Pair<com.inksheets.core.Part, File>> {
        val selected = selectedBandPartIds(s)
        return availableOtherParts(s).filter { it.first.id in selected }
    }

    /** A file cache may contain only the currently viewed part of a shared band pack. */
    internal fun bandPartReady(whole: Score?, part: com.inksheets.core.Part): Boolean {
        whole ?: return false
        val first=(part.firstPage ?: 1)-1
        val last=(part.lastPage ?: whole.pages)-1
        if(first<0 || last<first || last>=whole.pages) return false
        return (first..last).all { whole.hasRead(it) }
    }

    private fun bandScore(s: SheetsState, part: com.inksheets.core.Part, file: File): Score? {
        if (preparedBandSong == s.current?.id) preparedBandScores[part.id]?.let { return it }
        val whole=Transcriber.known(file) ?: return null
        if(!bandPartReady(whole,part)) return null
        return Transcriber.partOf(whole,part).first.takeIf { it.measures.isNotEmpty() }
    }

    /**
     * The band round this part, for following by ear: every other part of the song already read,
     * with how far each is written above where it sounds - drums and the full score left out (no
     * pitches to hear, or every part over again).
     */
    internal fun bandVoices(s: SheetsState): List<com.inksheets.core.omr.BandAudio.Voice> = otherParts(s).mapNotNull { (p, f) ->
        val id = p.instrument?.let { com.inksheets.core.PartChoice.seat(it).first }
        if (id == "drums" || id == "drumline" || (p.label ?: "").contains("drum", true) || f.name.contains("drum", true)) return@mapNotNull null
        val sc = bandScore(s,p,f) ?: return@mapNotNull null
        com.inksheets.core.omr.BandAudio.Voice(sc, id?.let { com.inksheets.core.Instruments.byId[it]?.transpose } ?: 0)
    }

    /** Whether some of the band's parts are not read yet; reads them, one after another, quietly. */
    internal fun readBandLater(s: SheetsState): Boolean {
        val ready = if (preparedBandSong == s.current?.id) preparedBandScores else emptyMap()
        val todo = otherParts(s).any { (p,_) -> p.id !in ready }
        if (todo && bandReading == null) readBand(s, allowReading = true) {}
        return todo
    }

    /**
     * Check or read whichever of the band's parts are not ready, then [then]. Recognition is
     * deliberately sequential for bounded memory; how many parts are done is said as they finish.
     */
    private fun readBand(s: SheetsState, allowReading: Boolean, then: (Map<String, Score>) -> Unit) {
        val songId = s.current?.id
        val parts = otherParts(s)
        val already = if (preparedBandSong == songId) preparedBandScores else emptyMap()
        val missing = parts.filter { (part, _) -> part.id !in already }
        if (missing.isEmpty()) { bandReading = null; then(already); return }

        // A shared band pack is opened once.  All directory walking, score JSON decoding and any
        // requested recognition happen on these low-priority workers, never in a click handler.
        val todo = missing.groupBy { it.second.absolutePath }.values.map { it.first().second }
        val total = missing.size
        val doneFiles = java.util.concurrent.atomic.AtomicInteger(0)
        val doneParts = java.util.concurrent.atomic.AtomicInteger(0)
        val wholes = java.util.concurrent.ConcurrentHashMap<String, Score>()
        // Android's main queue serializes these publications, but test/desktop platforms may run
        // onMain inline from several workers. Keep the final clear/prompt indivisible so a late
        // partial update can never resurrect the progress dialog over the confirmation prompt.
        val publishLock = Any()
        val began = System.currentTimeMillis()
        val generation = ++bandReadGeneration
        bandReadPool?.shutdownNow()
        bandReading = BandReadProgress(0, total, if (allowReading) BandReadPhase.READING else BandReadPhase.CHECKING)
        // Recognition itself already uses the reader's worker pool and large page buffers. Read
        // one file at a time so a concert-band folder cannot multiply those buffers into another
        // 512 MB heap crash. Cache-only checks are small and may overlap.
        val side = if (allowReading) 1 else minOf(3, todo.size)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(side, todo.size)) { r -> Thread(r, "read-band").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
        bandReadPool = pool
        for (f in todo) pool.execute {
            val sharing = parts.filter { it.second.absolutePath == f.absolutePath }
            val cached = Transcriber.loadCached(s, f, refresh = true)
            val whole = cached?.takeIf { score -> sharing.all { (part, _) -> bandPartReady(score, part) } }
                ?: if (allowReading && generation == bandReadGeneration)
                    Transcriber.readQuietly(s, f) { generation == bandReadGeneration && !Thread.currentThread().isInterrupted }
                else null
            if (whole != null) wholes[f.absolutePath] = whole
            val n = doneParts.addAndGet(sharing.count { (part, _) -> part.id !in already })
            val files = doneFiles.incrementAndGet()
            s.platform.onMain {
                synchronized(publishLock) {
                    if (generation != bandReadGeneration) return@onMain
                    if (files < todo.size) {
                        // Workers can finish together and their main-thread publications may arrive
                        // out of order. Never let an older partial update resurrect progress after
                        // the final update has already opened the confirmation prompt.
                        val current = bandReading
                        if (current != null && n > current.done) bandReading = BandReadProgress(n.coerceAtMost(total), total,
                            if (allowReading) BandReadPhase.READING else BandReadPhase.CHECKING)
                    } else {
                        bandReading = null
                        bandReadPool = null
                        val prepared = already.toMutableMap()
                        parts.forEach { (part, file) ->
                            wholes[file.absolutePath]?.takeIf { bandPartReady(it, part) }
                                ?.let { Transcriber.partOf(it, part).first }
                                ?.takeIf { it.measures.isNotEmpty() }
                                ?.let { prepared[part.id] = it }
                        }
                        if (s.current?.id == songId) {
                            preparedBandSong = songId
                            preparedBandScores = prepared
                        }
                        s.platform.log("PERF band preparation: ${todo.size} file(s), ${prepared.size} part(s), " +
                            "${System.currentTimeMillis() - began}ms off UI")
                        then(prepared)
                    }
                }
            }
        }
        pool.shutdown()
    }

    fun confirmBandRead(s: SheetsState) {
        val request = bandReadPrompt ?: return
        bandReadPrompt = null
        playBand(s, request.from, allowReading = true)
    }

    fun cancelBandRead() {
        bandReadPrompt = null
        bandReading = null
        bandReadGeneration++
        bandReadPool?.shutdownNow()
        bandReadPool = null
        playRequest++
    }

    private fun bandMixKey(s: SheetsState, partId: String) = "sheets_band_mix_${s.current?.id}_$partId"
    fun bandMix(s: SheetsState, partId: String): Float =
        s.platform.pref(bandMixKey(s, partId))?.toFloatOrNull()?.coerceIn(0f, 2f) ?: 1f
    fun setBandMix(s: SheetsState, partId: String, level: Float) {
        val value = level.coerceIn(0f, 2f)
        s.platform.setPref(bandMixKey(s, partId), if (kotlin.math.abs(value - 1f) < .005f) null else value.toString())
    }
    fun resetBandMix(s: SheetsState) {
        (otherParts(s).map { it.first } + listOfNotNull(s.partShown())).forEach { s.platform.setPref(bandMixKey(s, it.id), null) }
    }
    internal fun bandMixerParts(s: SheetsState): List<com.inksheets.core.Part> =
        (otherParts(s).map { it.first } + listOfNotNull(s.partShown())).distinctBy { it.id }
    internal fun bandPartName(part: com.inksheets.core.Part): String = com.inksheets.core.Instruments.partName(part)

    /** Relative section and user balance; total ensemble energy is still held to one headroom budget. */
    private fun bandBalance(s: SheetsState, instrument: String?, partId: String): Float =
        com.inksheets.core.omr.EnsembleBalance.default(instrument) * bandMix(s, partId)

    /** Apply a mixer change at the current bar. Prepared readings make this a short restart. */
    fun applyBandMix(s: SheetsState) {
        val at = barNow() ?: return
        if (bandMode && (ensemble != null || playing != null)) playBand(s, at, allowReading = true)
    }

    /** The band - every other part read - from the bars chosen or the page in front, without this part. */
    fun playBand(s: SheetsState, from: Int? = null, allowReading: Boolean = false) {
        stop(s)
        leaveCheck()
        bandReadPrompt = null
        val path = s.currentPath ?: return
        val request = ++playRequest
        val whole = scoreOf(path) ?: run { said = "Read the music first"; return }
        // This part's own bars, numbered as the band's are - and back again for showing.
        val (mine, offset) = Transcriber.partOf(whole, s.partShown())
        bandMode = true
        readBand(s, allowReading) { prepared ->
            // Reading several missing parts can outlive the song that asked for them. Never let
            // its completion resurrect playback over Home or over the next song.
            if (request != playRequest || s.currentPath != path || s.homeInFront) return@readBand
            val missingParts = otherParts(s).count { (part, _) -> part.id !in prepared }
            if (missingParts > 0 && !allowReading) {
                bandReadPrompt = BandReadPrompt(missingParts, from)
                return@readBand
            }
            val voices = otherParts(s).mapNotNull { (p, f) ->
                // A part in a band pack: its own pages of the pack's reading.
                val sc = prepared[p.id] ?: return@mapNotNull null
                val id = p.instrument?.let { com.inksheets.core.PartChoice.seat(it).first }
                val tr = id?.let { com.inksheets.core.Instruments.byId[it]?.transpose } ?: 0
                // A drum part on the drums: which drum each note is, from the part and where the note sits.
                val percussionName = listOfNotNull(p.label, p.instrument, f.nameWithoutExtension).joinToString(" ")
                val drums = com.inksheets.core.omr.DrumKind.of(id, percussionName)
                val sounding = com.inksheets.core.omr.DrumKind.pitchedInstrument(id, percussionName) ?: id
                val balance = bandBalance(s, sounding, p.id)
                com.inksheets.core.omr.EnsemblePlayer.Voice(sc, if (drums != null) 0 else tr,
                    SampledInstruments.patchFor(s, sounding), drums, balance)
            }
            if (voices.isEmpty()) {
                said = if(otherParts(s).any { (p,_) -> p.id !in prepared })
                    "Other parts are not fully read yet; read them and try again"
                else "No other read music in this song to play"
                return@readBand
            }
            val outputRate = Sound.rate(s).takeIf { it > 0 } ?: run { said = "No sound output here"; return@readBand }
            // Full pep/concert-band folders commonly contain 15-25 parts. At 48 kHz the tablet
            // measured 7-11 ms of synthesis for each 10 ms block, leaving no reserve at all.
            // Choose the cost before playback starts; lowering upper bandwidth is much less
            // destructive than repeatedly starving the speaker and emitting pops and silence.
            val rate = when {
                voices.size >= 13 -> minOf(outputRate, 16_000)
                voices.size >= 7 -> minOf(outputRate, 24_000)
                else -> outputRate
            }
            // As for this part alone (see play): a passage chosen straight through, else from a bar on, repeats and all.
            fun local(number: Int): Int = when {
                mine.measures.any { number >= it.number && number < it.number + it.bars } -> number
                else -> number - offset
            }
            val localFrom = from?.let(::local)
            val sel = selection?.takeIf { from == null || from in it }?.takeIf { r -> onPageShown(s, whole, r) }?.let { (it.first - offset)..(it.last - offset) }
            val last = mine.measures.lastOrNull()?.let { it.number + it.bars - 1 } ?: 1
            val first = localFrom ?: sel?.first ?: mine.measures.firstOrNull { it.page >= s.pageShown.first }?.number ?: 1
            val range = if (sel != null) first..sel.last else first..last
            val order = if (sel == null) com.inksheets.core.omr.PlayOrder.from(mine, first) else null
            // This part too, where asked: to hear the whole, or to hear how it fits.
            val (myId, myTranspose) = instrumentOf(s)
            val mySound = soundAs ?: myId
            val guide = if (bandWithMe) com.inksheets.core.omr.EnsemblePlayer.Voice(mine, myTranspose,
                SampledInstruments.patchFor(s, mySound), balance = bandBalance(s, mySound, s.partShown()?.id ?: "mine")) to 1f else null
            val p = com.inksheets.core.omr.EnsemblePlayer(Synth(rate).apply {
                clickSound=Click.sound(s)
                // Twelve partials retain the instrument's family and brightness while bounding
                // the per-sample cost of a whole band. Health monitoring can step lower only if
                // this device still cannot render a 10 ms block with UI headroom.
                harmonicLimit=if(voices.size >= 7) 4 else 12
                roomEnabled=voices.size < 7
            }, mine, voices, range.first, range.last, SharedMetronome.bpm, guide = guide, order = order, click = takeClick(s))
            said = "The band: ${voices.size} parts"
            playbackProgress = 0f
            playing = Triple(range.first + offset, SharedMetronome.bpm.toInt(), 0)
            ensemble = p
            syncTool()
            fun cursor()=com.inksheets.core.omr.PlaybackCursor(p.bar,p.barProgress,p.tempo,finished=p.finished)
            val history=com.inksheets.core.omr.PlaybackHistory(cursor())
            val adapted = if (rate == outputRate) null else com.inksheets.core.AudioRateAdapter(rate, outputRate) { p.fill(it) }
            var madeOutputFrames = 0L
            s.platform.warn("PERF band mode ${voices.size + if(guide != null) 1 else 0} parts, ${rate}Hz synthesis" +
                (if(rate < outputRate) " -> ${outputRate}Hz output, 4 harmonics, dry" else "") +
                ", pitched gain ${"%.3f".format(p.pitchedGain)}, percussion ${"%.3f".format(p.percussionGain)}")
            pageFollow = PlaybackPageFollow(s.pageShown.first)
            pageFollowSuspended = false
            playbackUnderruns = 0; playbackBufferedMs = 0
            limiterReported = false
            Sound.play(s, WHO, ahead = true, aheadMs = 1_200, prefillMs = 700,
                producerPriority = Thread.NORM_PRIORITY + 1) { buf ->
                val at=madeOutputFrames;val before=cursor()
                if(adapted == null) p.fill(buf) else adapted.fill(buf)
                madeOutputFrames += buf.size
                history.record(at,madeOutputFrames,before,cursor())
            }
            var lastBar = -1
            watcher = java.util.Timer("band-play", true).apply {
                schedule(object : java.util.TimerTask() {
                    override fun run() {
                        s.platform.onMain {
                            if (ensemble !== p || paused!=null) return@onMain
                            if (kotlin.math.abs(SharedMetronome.bpm - p.tempo) > 0.01) p.setTempo(SharedMetronome.bpm)
                            val heard=history.at(Sound.consumedFrames(WHO) ?: 0L)
                            if (heard.finished) { stop(s); return@onMain }
                            val now = Triple(heard.bar + offset, heard.tempo.toInt(), 0)
                            val progress = heard.progress
                            if (playing != now || kotlin.math.abs(playbackProgress - progress) >= .01f) {
                                playbackFrame(now, progress)
                            }
                            val clock = System.currentTimeMillis()
                            pageFollow?.observe(s.pageShown.first, clock)
                            updatePlaybackHealth()
                            if (pageFollowSuspended != (pageFollow?.suspended == true)) pageFollowSuspended = pageFollow?.suspended == true
                            if (now.first != lastBar) {
                                lastBar = now.first
                                whole.measures.firstOrNull { now.first >= it.number && now.first < it.number + it.bars }?.let { m ->
                                    if (pageFollow?.turnTo(m.page, s.pageShown.first, clock) == true) Perform.jumpTo?.invoke(path, m.page)
                                }
                            }
                        }
                    }
                }, 100L, 100L)
            }
        }
    }

    private var ensemble: com.inksheets.core.omr.EnsemblePlayer? = null
    private var limiterReported = false

    /** The band played with this part in it as well (the whole piece), or without it (to play along). Remembered. */
    var bandWithMe by mutableStateOf(false)
        private set

    fun chooseBandWithMe(s: SheetsState, on: Boolean) { bandWithMe = on; s.platform.setPref(K_BAND_ME, on.toString()) }

    fun loadBandWithMe(s: SheetsState) { bandWithMe = s.platform.pref(K_BAND_ME) == "true" }

    private const val K_BAND_ME = "sheets_band_with_me"

    // ---- cue notes ---------------------------------------------------------------------------

    /** Cues shown: before each entry after a long rest, what another part plays, small, over the staff. */
    var cues by mutableStateOf(false)
        private set

    /** For each part (path): the rest bar to draw a cue over (by index), and the cue's bars. */
    private val cueCache = HashMap<String, Map<Int, List<Measure>>>()

    /** Show [map]'s cues on [path] (a test). */
    internal fun showCuesFor(path: String, map: Map<Int, List<Measure>>) { cues = true; cueCache[path] = map; changed() }

    fun showCues(s: SheetsState, on: Boolean) {
        cues = on
        if (!on) { changed(); return }
        val path = s.currentPath ?: return
        readBand(s, allowReading = true) {
            cueCache[path] = cuesFor(s, path)
            said = if (cueCache[path].isNullOrEmpty()) "No long rests to cue here" else null
            changed()
        }
    }

    /** The entries after four bars' rest or more, and the busiest other part's two bars before each. */
    private fun cuesFor(s: SheetsState, path: String): Map<Int, List<Measure>> {
        val whole = scoreOf(path) ?: return emptyMap()
        val (mine, _) = Transcriber.partOf(whole, s.partShown())
        val found = cueBars(mine, otherParts(s).mapNotNull { (p, f) -> bandScore(s, p, f) })
        // Back to the bars of the file, where they are drawn.
        return found.mapKeys { (k, _) -> mine.measures[k].let { m -> whole.measures.indexOfFirst { it.page == m.page && it.box == m.box } } }.filterKeys { it >= 0 }
    }

    /** Cues for [mine] from [others]: by the index of the rest bar each is drawn over. */
    internal fun cueBars(mine: Score, others: List<Score>): Map<Int, List<Measure>> {
        if (others.isEmpty()) return emptyMap()
        val out = HashMap<Int, List<Measure>>()
        var resting = 0
        for ((i, m) in mine.measures.withIndex()) {
            val silent = m.bars > 1 || m.events.all { it is Rest }
            if (silent) { resting += m.bars; continue }
            if (resting >= 4 && i > 0) {
                val want = listOf(m.number - 2, m.number - 1).filter { it >= 1 }
                // The part with the most notes just before the entry: the one to listen for.
                val best = others.maxByOrNull { o -> want.sumOf { n -> o.measures.firstOrNull { it.number == n && it.bars == 1 }?.events?.count { it is Note } ?: 0 } }
                val bars = want.mapNotNull { n -> best?.measures?.firstOrNull { it.number == n && it.bars == 1 } }
                if (bars.any { b -> b.events.any { it is Note } }) out[i - 1] = bars
            }
            resting = 0
        }
        return out
    }

    /** A cue: [bars] engraved small, over the staff above the bar [m] stands in ([x], [top], [sp] as on the page). */
    private fun cueMarks(bars: List<Measure>, left: Float, right: Float, top: Float, sp: Float): List<PageMark> {
        val d = Engraver.line(bars.mapIndexed { k, b -> b.copy(showsClef = k == 0, showsKey = false, showsTime = false) })
        if (d.width <= 0f) return emptyList()
        val cs = minOf(sp * 0.6f, (right - left - sp) / d.width)
        val cueTop = top - sp * 1.8f - cs * 4f
        // Just before the entry, at the rest's end - where the ear needs it, clear of what begins the line.
        @Suppress("NAME_SHADOWING") val left = right - sp * 0.4f - d.width * cs
        val out = ArrayList<PageMark>()
        for (mark in d.marks) when (mark) {
            is Engraver.Stroke -> out += PageMark.line(left + mark.x1 * cs, cueTop + mark.y1 * cs, left + mark.x2 * cs, cueTop + mark.y2 * cs, (mark.w * cs).coerceAtLeast(0.3f), CUE)
            is Engraver.Symbol -> out += PageMark(PageMark.Kind.FILL, MusicGlyphs[mark.name].polygons(cs * mark.scale, left + mark.x * cs, cueTop + mark.y * cs), CUE)
            is Engraver.Slab -> out += PageMark(PageMark.Kind.FILL, listOf(FloatArray(mark.points.size) { i -> if (i % 2 == 0) left + mark.points[i] * cs else cueTop + mark.points[i] * cs }), CUE)
        }
        return out
    }

    fun stop(s: SheetsState) {
        halt()
        paused = null
        playbackProgress = 0f
        playbackUnderruns = 0; playbackBufferedMs = 0; pageFollowSuspended = false
        syncTool()
        changed()
    }

    /** The sound stopped, where it was kept or not. */
    private fun halt() {
        playRequest++
        pausedPlayback=null
        pageFollow=null
        ensemble?.let { ensemble = null; Sound.stop(WHO) }
        watcher?.cancel(); watcher = null
        if (player != null) Sound.stop(WHO)
        player = null
        if (playing != null) { playing = null; changed() }
    }

    /** Leave a song or return Home: cancel both active sound and a band still being prepared. */
    fun leaveSong(s: SheetsState) {
        cancelBandRead()
        val active = playing != null || paused != null || player != null || ensemble != null
        if (active) stop(s) else playRequest++
    }

    /** Whether any of bars [range] of [score] is on the page in front. */
    private fun onPageShown(s: SheetsState, score: Score, range: IntRange): Boolean =
        score.measures.any { it.page == s.pageShown.first && it.number + it.bars - 1 >= range.first && it.number <= range.last }

    // ---- playing, steered as it goes ------------------------------------------------------------

    /** Stopped part way, to go on from: the bar it stopped in (null when not paused). */
    var paused by mutableStateOf<Int?>(null)
        private set
    private var pausedPlayback: Triple<Int,Int,Int>? = null

    /** Whether what plays (or played last) is the band rather than this part alone. */
    var bandMode by mutableStateOf(false)
        private set

    /** The bar playing now, or paused at. */
    fun barNow(): Int? = playing?.first ?: paused

    /** The bar number as printed in the part in front, not its collision-free file-cache number. */
    fun visibleBar(s: SheetsState, fileBar: Int? = barNow()): Int? {
        val n = fileBar ?: return null
        val path = s.currentPath ?: return n
        val whole = scoreOf(path) ?: return n
        val offset = Transcriber.partOf(whole, s.partShown()).second
        return n - offset
    }

    /** Resume automatic score turns after the reader has browsed elsewhere during playback. */
    fun resumePageFollow(s: SheetsState) {
        if (playing == null) return
        pageFollow = PlaybackPageFollow(s.pageShown.first)
        pageFollowSuspended = false
        changed()
    }

    private fun updatePlaybackHealth() {
        val health = Sound.health(WHO) ?: return
        ensemble?.let { band ->
            // A block represents 10 ms at 48 kHz. Above ~7 ms the producer is using most of a
            // core and leaves too little room for touch, PDF work and GC. Degrade only downward
            // during this playback, one step per health sample, until it is safely realtime.
            if (health.lastFillMs >= 7f) band.synth.reduceRealtimeCost()?.let { detail ->
                state?.platform?.warn(
                    "PERF band synthesis ${"%.1f".format(health.lastFillMs)}ms/10ms; reduced to $detail"
                )
            }
            val blocks = band.synth.renderedBlocks
            if (!limiterReported && blocks >= 200 && band.synth.limitedBlocks * 100 >= blocks * 60) {
                limiterReported = true
                state?.platform?.warn(
                    "PERF band limiter active ${band.synth.limitedBlocks * 100 / blocks}% of blocks; " +
                        "input peak ${"%.2f".format(band.synth.lastInputPeak)}"
                )
            }
        }
        if (playbackUnderruns != health.underruns || kotlin.math.abs(playbackBufferedMs - health.bufferedMs) >= 20) {
            val newUnderrun = health.underruns > playbackUnderruns
            playbackUnderruns = health.underruns
            playbackBufferedMs = health.bufferedMs
            if (newUnderrun) state?.platform?.warn(
                "PERF audio underrun #${health.underruns}; ${health.bufferedMs}ms buffered; " +
                    "slowest synth block ${"%.1f".format(health.worstFillMs)}ms"
            )
        }
    }

    /** Stop where it is, to go on from there. */
    fun pause(s: SheetsState) {
        val now=playing ?: return
        if(Sound.pause(WHO)) {
            pausedPlayback=now
            playing=null
        } else halt()
        paused = now.first
        syncTool()
        changed()
    }

    /** Go on from where it was paused. */
    fun resume(s: SheetsState) {
        val bar=paused ?: return
        val saved=pausedPlayback
        if(saved!=null && (player!=null || ensemble!=null)) {
            if(Sound.resume(s,WHO)) {
                paused=null;pausedPlayback=null;playing=saved
                syncTool();changed()
            } else said="Playback is still pausing; try Resume again"
        } else playFromBar(s,bar)
    }

    /** Play from bar [bar] (as numbered on this part's page) - the band or this part alone, as before. */
    fun playFromBar(s: SheetsState, bar: Int) {
        val wasPaused = paused != null && playing == null
        if (wasPaused && paused != bar) {
            // Paused: the place moved, still paused - shown, ready to go on from.
            halt();paused = bar;playbackProgress=0f;goTo(s, bar);changed();return
        }
        if (bandMode) playBand(s, bar) else play(s, bar)
    }

    /** [by] bars on (back, negative) from where it is. */
    fun stepBars(s: SheetsState, by: Int) {
        val now = barNow() ?: return
        val bars = scoreHere(s)?.measures?.filter { it.bars >= 1 }.orEmpty()
        val i = bars.indexOfFirst { now >= it.number && now < it.number + it.bars }.takeIf { it >= 0 } ?: return
        val to = bars[(i + by).coerceIn(0, bars.size - 1)].number
        playFromBar(s, to)
    }

    /**
     * To the start of the next line ([by] 1), or back - to the start of this line, or of the line
     * before when already at (or just past) its start.
     */
    fun stepLines(s: SheetsState, by: Int) {
        val now = barNow() ?: return
        val bars = scoreHere(s)?.measures.orEmpty()
        val m = bars.firstOrNull { now >= it.number && now < it.number + it.bars } ?: return
        val lines = bars.map { it.page to it.staff }.distinct()
        val li = lines.indexOf(m.page to m.staff)
        val starts = lines.map { l -> bars.first { (it.page to it.staff) == l }.number }
        val target = if (by > 0) starts.getOrNull(li + 1) ?: return
            else if (now - starts[li] >= 2) starts[li] else starts.getOrNull(li - 1) ?: starts[li]
        playFromBar(s, target)
    }

    /** The tempo [by] beats a minute faster (slower, negative): the music goes on at it, not started again. */
    fun nudgeTempo(s: SheetsState, by: Int) {
        SharedMetronome.bpm = (SharedMetronome.bpm + by).coerceIn(20.0, 320.0)
        // The metronome's own tempo with it, so the two never disagree.
        SharedMetronome.engine?.let { it.settings = it.settings.copy(bpm = SharedMetronome.bpm) }
        player?.setTempo(SharedMetronome.bpm)
        ensemble?.setTempo(SharedMetronome.bpm)
        // Show the press immediately. Tempo does not change any static page mark, and rebuilding
        // that overlay here made a transport action compete with whole-band synthesis.
        playing = playing?.let { Triple(it.first, SharedMetronome.bpm.toInt(), it.third) }
    }

    /**
     * Whether the music plays with the click: the metronome going when it starts (stopped, its
     * click now the music's), or the click asked for with playback in the metronome's settings.
     */
    private fun takeClick(s: SheetsState): Boolean {
        val wanted=playbackClick(s)
        val going = SharedMetronome.running
        if (going) Click.stop(s)
        return wanted
    }
    fun playbackClick(s:SheetsState):Boolean = s.platform.pref("sheets_click_notes")?.toBooleanStrictOrNull()
        ?: (SharedMetronome.running || Click.withPlayback(s))
    fun updateClickSound(sound: com.inksheets.core.ClickSound) {
        player?.synth?.clickSound=sound
        ensemble?.synth?.clickSound=sound
    }
    /** Every Play control uses the selected playback mode. */
    fun playSelected(s: SheetsState, from: Int? = null) {
        if (band) playBand(s,from) else play(s,from)
    }
    fun toggleBand(s: SheetsState) {
        loadBandWithMe(s)
        val current=playing?.first
        band=!band
        if(current!=null) playSelected(s,current)
    }
    fun setPlaybackClick(s:SheetsState,on:Boolean) {
        s.platform.setPref("sheets_click_notes",on.toString())
        player?.synth?.clickEnabled=on
        ensemble?.synth?.clickEnabled=on
    }
}
