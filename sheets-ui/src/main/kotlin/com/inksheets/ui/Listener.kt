package com.inksheets.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction
import com.inksheets.core.AudioTrack
import com.inksheets.core.Chroma
import com.inksheets.core.MusicPresence
import com.inksheets.core.TurnPlan

/**
 * Turning pages by ear (experimental, in Settings): for one run of a song, the microphone is
 * followed along the song's recording - or the whole band's music as read off the parts - (a
 * [com.inksheets.core.WindowFollower]) and the page turned as each turn in the
 * recording comes - a moment early, so the next page is up in time. It stops by itself when the
 * music does, when the song changes, or at the end of the recording.
 *
 * Where the turns fall is learned: playing the recording and turning the pages by hand writes
 * each turn's place into the recording ([AudioTrack.turnsMs]). Until then they are guessed, the
 * pages spread evenly over it.
 */
internal object Listener {
    /** Listening now: the toolbar button is lit. */
    var active by mutableStateOf(false)
        internal set

    /** What it is doing, or why it stopped - shown by the button for a moment. */
    var status by mutableStateOf<String?>(null)
        private set

    /**
     * Where it is, for showing: its place in what it follows, the page's stretch of it, when it
     * will turn (null on the last page), whether it hears music, and where the turns come from.
     */
    data class Follow(
        val atMs: Long,
        val pageFromMs: Long,
        val turnMs: Long?,
        val music: Boolean,
        val source: String,
        val page: Int,
        val pages: Int,
        /** When it last turned a page itself (System time), so the turn can be shown as its own. */
        val turnedAt: Long = 0L,
        /** The page it turns to next (0-based) when that is not simply the next - a repeat going back. */
        val nextPage: Int? = null,
        /** Where it is has been found surely (until then it is listening for where the band is). */
        val found: Boolean = true,
        /** How sure it is of where it is now, 0-1. */
        val sure: Float = 1f,
        /** Locked but in doubt (somewhere else matches better for a moment): turns wait; the gauge may dim, not flip to searching. */
        val suspect: Boolean = false,
        /** Locked, and the next turn can be trusted from here (no look-alike place has it at another time). Until then: "following", no countdown. */
        val turnSafe: Boolean = true,
        val previouslyFound: Boolean = false
    )

    var follow by mutableStateOf<Follow?>(null)
        internal set

    @Volatile private var run: Any? = null
    var testing by mutableStateOf(false)
        private set
    var trialPath by mutableStateOf<String?>(null)
        private set
    var predictions by mutableStateOf<List<Pair<Long,Int>>>(emptyList())
        private set

    /** The recordings' notes, worked out once each: the last few kept. */
    private val cache = object : LinkedHashMap<String, List<Chroma.Frame>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Chroma.Frame>>?) = size > 4
    }

    fun toggle(state: SheetsState) = if (active) stop(state, null) else start(state)

    /** Bars that sounded unlike their notes last time the music was followed by itself (practice). */
    var offBars by mutableStateOf<List<Int>>(emptyList())
        internal set

    /** Practising: followed by the music as read, never a recording - and every bar checked by ear. */
    var practising by mutableStateOf(false)
        private set

    /**
     * What it is doing in a few words - under its button, and on a remote's Listen button: never
     * quiet about a microphone that hears nothing, and honest when the turns are only guessed.
     */
    fun summary(state: SheetsState): String? {
        if (!state.listenTurns) return null
        if (!active) return status
        if (Ears.deaf) return "Hears nothing yet" + (Ears.device?.let { " - $it" } ?: "")
        val f = follow ?: return status
        val words = when {
            System.currentTimeMillis() - f.turnedAt < 2_000 -> "Turned to page ${f.page + 1}"
            !f.music -> "Waiting for the music"
            !f.found -> if (f.previouslyFound) "Lost your place - holding" else "Finding your place..."
            f.suspect -> "Unsure: holding"
            !f.turnSafe -> "Checking the turn"
            f.turnMs == null -> "Last page - following"
            f.source == "guessed" -> "Following - page turns estimated"
            else -> {
                val s = ((f.turnMs - f.atMs) / 1000).coerceAtLeast(0)
                if (s < 1) "Turning..." else "Turn in ${s}s"
            }
        }
        return words + if (f.source == "guessed") " (guessed)" else ""
    }

    fun start(state: SheetsState, practice: Boolean = false, trial:Boolean=false) {
        if (active) return
        practising = practice
        val song = state.current ?: return
        // The music read off this part (experimental), when it has been: turns without teaching.
        val path=state.currentPath
        val partFile = path?.let { java.io.File(it) }
        val score = if (state.readMusic && partFile != null) Transcriber.known(partFile) else null
        // Practising: the music as read is followed, even where there is a recording - the microphone hears the player alone.
        val track = if (practice) null else (PlayAlong.currentTrack(state)
            ?.takeIf { Recording.session && Recording.songId==song.id } ?: song.audio.firstOrNull())
        // Excerpt audio cannot be spread over a whole methodbook's timeline. Play Along learns
        // and follows its bounded page range; microphone alignment needs a scoped score first.
        if(track?.excerptStartPage!=null) {
            say(state,"Excerpt recording: use Play Along for its page turns")
            return
        }
        if (track == null && score == null) { say(state, "Listen needs a recording of this song, or its music read"); return }
        val file = track?.let { state.fileOf(it.file) }
        if (track != null && (file == null || !file.isFile) && score == null) { say(state, "Its recording is not on this device"); return }
        val microphone = state.platform.microphone ?: run { say(state, "No microphone here"); return }
        val me = Any()
        val rate = microphone.sampleRate
        if(trial) {
            predictions=emptyList()
            trialPath=path
        }
        testing=trial
        run = me
        active = true
        status = "Getting ready..."
        val instrument = state.partShown()?.instrument?.let { com.inksheets.core.PartChoice.seat(it).first }?.let { com.inksheets.core.Instruments.byId[it] }
        val bpm = song.tempo?.toDouble()?.takeIf { it > 0 } ?: SharedMetronome.bpm
        val myTranspose = instrument?.transpose ?: 0
        // The rest of the band, as read: what the room sounds like. Parts not read yet are read
        // now, in the background, for next time.
        val band = if (score != null && !practice) ScoreTools.bandVoices(state) else emptyList()
        val bandToCome = score != null && !practice && ScoreTools.readBandLater(state)
        Thread({
            val recording = file?.let { f -> synchronized(cache) { cache[f.path] } ?: run {
                val stream = ArrayList<Chroma.Frame>()
                var chroma: Chroma.Stream? = null
                val ok = state.platform.decodeAudio(f) { samples, rate ->
                    val s = chroma ?: Chroma.Stream(rate).also { chroma = it }
                    stream += s.feed(samples)
                }
                if (ok && stream.isNotEmpty()) stream.also { synchronized(cache) { cache[f.path] = it } } else null
            } }
            if (run !== me) return@Thread
            // The music as it is played: repeats twice, the right ending each time.
            val played = score?.let { com.inksheets.core.omr.PlayOrder.unrolled(it) }
            // What to follow: the recording where there is one, else the music as read - the whole
            // band's, laid on this part's bars, where the band has been read (practising: this part alone).
            val reference = recording ?: when {
                score == null -> null
                practice -> played?.let { com.inksheets.core.omr.ScoreAudio.frames(it, bpm, myTranspose) }
                else -> com.inksheets.core.omr.BandAudio.frames(score, myTranspose, band, bpm)
            }
            if (reference == null || reference.isEmpty()) { state.platform.onMain { if(run===me) stop(state, "Couldn't read the recording") }; return@Thread }
            val (page0, pages) = state.pageShown
            // Where the turns come from: learned by playing along; else from the music read (lined
            // up with the recording, or the music itself); else guessed.
            val learned = track?.let { t -> state.library?.song(song.id)?.audio?.firstOrNull { it.file == t.file } ?: t }
                ?.turnsFor(state.partShown()?.id, pages)
            // Every change of page from the music: with a repeat across a page break, some go back.
            val changes = if (learned == null && played != null && score != null) runCatching {
                when {
                    practice -> com.inksheets.core.omr.ScoreAudio.pageChanges(played, bpm)
                    recording != null -> com.inksheets.core.omr.BandAudio.changesIn(score, myTranspose, band, recording, bpm)
                    else -> com.inksheets.core.omr.BandAudio.pageChanges(score, bpm)
                }
            }.getOrNull() else null
            val goesBack = changes != null && changes.zipWithNext().any { (a, b) -> b.second < a.second }
            val fromMusic = if (changes != null && !goesBack) changes.map { it.first }.takeIf { it.size >= pages - 1 } else null
            if(run!==me) return@Thread
            // A trial follows its own page even when the player turns manually.
            var simulated=page0
            fun turn(target:Int,at:Long,forward:Boolean=false) {
                if(target !in 0 until pages) return
                if(trial) simulated=target
                state.platform.onMain {
                    if(run===me && state.currentPath==path && state.current?.id==song.id) {
                        if(trial) predictions=(predictions+(at to target)).takeLast(200)
                        else if(forward) Perform.run(PerformAction.NEXT_PAGE)
                        else if(path!=null) Perform.jumpTo?.invoke(path,target)
                    }
                }
            }
            val plan = TurnPlan(learned ?: fromMusic ?: emptyList(), pages, reference.size * Chroma.FRAME_MS)
            val source = when { learned != null -> "learned"; fromMusic != null || goesBack -> "from the music"; else -> "guessed" }
            val startMs = if (page0 <= 0) 0L else plan.turnAt(page0 - 1) ?: 0L
            // The band may be anywhere on the page in front: started part way down it, or mid-phrase.
            val pageEndMs = plan.turnAt(page0) ?: (reference.size * Chroma.FRAME_MS)
            // Which page each moment of the music is on: places that sound alike matter only where their turns differ.
            val pageAt: (Long) -> Int = if (changes != null) { ms -> changes.lastOrNull { it.first <= ms }?.second ?: 0 }
                else { ms -> (0 until pages - 1).count { i -> plan.turnAt(i)?.let { it <= ms } == true } }
            val follower = com.inksheets.core.WindowFollower(reference, startMs, startEndMs = pageEndMs, pageAt = pageAt)
            // Quiet is not the end: a fermata, a director talking, a rehearsal stopped and started
            // again - Listen stays on, waiting, for two minutes of silence.
            val presence = MusicPresence(quietForMs = 120_000)
            val stream = Chroma.Stream(rate)
            // Learned turns were made when the player turned, already a little early; following
            // the music itself (no recording) runs later, so it turns earlier.
            val lead = when { learned != null -> 300L; (fromMusic != null || goesBack) && recording != null -> 500L; fromMusic != null || goesBack -> 1_500L; else -> 1_000L }
            // Following the changes themselves (repeats): the next one to make.
            var next = changes?.indexOfFirst { it.first > startMs }?.takeIf { it >= 0 } ?: 0
            // Following the music itself, the notes heard are checked against it too.
            val check = if (recording == null && played != null && practice) com.inksheets.core.omr.NoteCheck(played, bpm, myTranspose) else null
            var turnedFrom = -1
            var turnedAt = 0L
            var wantPage = -1
            var wantSince = 0L
            var shownAt = 0L
            var previouslyFound = false
            state.platform.log("Listen: following ${song.title} (${if (recording != null) "its recording" else if (practice) "its music as read" else "the band's music as read, ${band.size} other parts${if (bandToCome) ", more being read" else ""}"}) from ${startMs / 1000}s, turns $source" +
                (fromMusic?.let { t -> " at " + t.joinToString { "%.1f".format(java.util.Locale.ROOT, it / 1000.0) } + "s" } ?: ""))
            state.platform.onMain { if (run === me) status = if (source == "guessed") "Listening - turns guessed" else "Listening - turns $source" }
            val opened = Ears.listen(state, WHO) { chunk ->
                if (run !== me) return@listen
                for (f in stream.feed(chunk)) {
                    presence.hear(f)
                    val at = follower.hear(f, presence.quiet(f))
                    check?.hear(at, f)
                    if (check != null && f.loudness > 0f && System.currentTimeMillis() - shownAt >= 190) {
                        val off = check.doubtful()
                        state.platform.onMain { if (run === me && off != offBars) { offBars = off; ScoreTools.marksMoved() } }
                    }
                    val page = if(trial) simulated else state.pageShown.first
                    if (goesBack && changes != null && path != null) {
                        // To whichever page comes next - on, or back for a repeat.
                        val c = changes.getOrNull(next)
                        if (c != null && at >= c.first - lead && follower.locked && !follower.suspect && follower.turnSafe && System.currentTimeMillis() - turnedAt > 2_500) {
                            next++
                            turnedAt = System.currentTimeMillis()
                            turn(c.second,at)
                        }
                    }
                    val turn = if (goesBack) changes?.getOrNull(next)?.first else plan.turnAt(page)
                    // Turns only when it is sure where the band is - never on a guess - one page at
                    // a time, and not twice in a breath: a false turn on stage is worse than none.
                    val trusted = follower.locked && !follower.suspect && follower.turnSafe
                    val calm = System.currentTimeMillis() - turnedAt > 2_500
                    // Sure the band is on another page altogether - started part way through, a
                    // rehearsal gone back to the top, the wrong page open - and sure of it for a
                    // couple of seconds: that page is put up at once, not reached a page at a time.
                    // The page the band is on, by what is heard.
                    val want = (0 until pages - 1).count { i -> plan.turnAt(i)?.let { it - lead <= at } == true }.coerceIn(0, pages - 1)
                    // Just the next page, its turn due now: an ordinary turn (below).
                    val explained = want == page + 1 && turn != null && at < turn + 2_500
                    if (!goesBack && trusted && calm && path != null) {
                        if (want != page && !explained) {
                            if (wantPage != want) { wantPage = want; wantSince = System.currentTimeMillis() }
                            else if (System.currentTimeMillis() - wantSince > 2_000) {
                                turnedFrom = want - 1
                                turnedAt = System.currentTimeMillis()
                                wantPage = -1
                                turn(want,at)
                            }
                        } else wantPage = -1
                    }
                    if (!goesBack && turn != null && page != turnedFrom && at >= turn - lead && trusted && calm && (want == page + 1 || explained)) {
                        turnedFrom = page
                        turnedAt = System.currentTimeMillis()
                        turn(page+1,at,forward=true)
                    }
                    val now = System.currentTimeMillis()
                    if (now - shownAt >= 200) {
                        shownAt = now
                        val from = if (goesBack) changes?.getOrNull(next - 1)?.first ?: 0L else if (page <= 0) 0L else plan.turnAt(page - 1) ?: 0L
                        previouslyFound = previouslyFound || follower.locked
                        val shown = Follow(at, from, turn?.let { it - lead }, !presence.quiet(f), source, page, pages, turnedAt,
                            nextPage = if (goesBack) changes?.getOrNull(next)?.second else null,
                            found = follower.locked, sure = follower.confidence, suspect = follower.suspect, turnSafe = follower.turnSafe, previouslyFound = previouslyFound)
                        state.platform.onMain { if (run === me) follow = shown }
                    }
                    val why = when {
                        state.current?.id != song.id || state.currentPath!=path -> "Stopped: another song or part"
                        presence.stopped -> "Two minutes without music - stopped"
                        at >= follower.lengthMs - 500 && presence.quiet(f) -> "The end of the recording"
                        else -> null
                    }
                    if (why != null) {
                        state.platform.onMain { if(run===me) stop(state, why) }
                        return@listen
                    }
                }
            }
            if (!opened) state.platform.onMain { if(run===me) stop(state, "The microphone could not be opened") }
            else if (run !== me) Ears.stop(WHO)
        }, "listen").apply { isDaemon = true; start() }
    }

    private const val WHO = "listen"

    /** Stop listening; [why] shows by the button for a moment. On the UI thread. */
    fun stop(state: SheetsState, why: String? = null) {
        run = null
        Thread({ Ears.stop(WHO) }, "listen-stop").apply { isDaemon = true; start() }
        if (active) why?.let { state.platform.log("Listen: $it") }
        if(testing) {
            state.edgeNotice="Test finished · ${predictions.size} predicted turns"
            state.edgeNoticeAt=System.currentTimeMillis()
        }
        testing=false
        active = false
        follow = null
        say(state, why)
    }

    private fun say(state: SheetsState, text: String?) {
        status = text
        if(!active && text!=null) {
            state.edgeNotice=text
            state.edgeNoticeAt=System.currentTimeMillis()
        }
        if (text != null) java.util.Timer("listen-status", true).schedule(object : java.util.TimerTask() {
            override fun run() = state.platform.onMain { if (!active && status == text) status = null }
        }, 5_000L)
    }

    /** The page in front changed: where the turns fall is learned by [PlayAlong], Listen or not. */
    fun pageChanged(state: SheetsState, path: String, page: Int) = PlayAlong.pageChanged(state, path, page)
}
