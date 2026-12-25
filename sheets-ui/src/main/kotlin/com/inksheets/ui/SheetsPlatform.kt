package com.inksheets.ui

import com.inksheets.core.Part
import com.inksheets.core.Song
import java.io.File

/**
 * What InkSheets' screens need from the system they run on.
 *
 * The screens themselves are shared source, compiled into the Android app and the desktop app
 * alike (see sheets-ui/README.md), so everything that differs between a tablet and a laptop comes
 * through here: where things are kept, how a part is opened in the editor, sound in and out.
 */
interface SheetsPlatform {

    /** The active reader drawer consumes system Back before the score editor can leave. */
    @androidx.compose.runtime.Composable
    fun readerPanelBackHandler(enabled: Boolean, onBack: () -> Unit) {}

    /** A stable name for this device, for the library's per-device log. */
    val deviceId: String

    /** Somewhere to start looking for a library folder: the synced folder, or home. */
    val startFolder: File

    fun pref(key: String): String?
    fun setPref(key: String, value: String?)

    /** Open [file] (a part of [song]) in the editor, at the part's first page. */
    fun openPart(song: Song, part: Part, file: File)

    /**
     * The words on the top part of a page of [file], from its own text or from recognising a
     * scan; null when neither can be had. Called off the UI thread.
     */
    fun pageText(file: File, page: Int = 1): String?

    /** The first lines of several 1-based pages. Platforms override to open a PDF only once. */
    fun pageTexts(file: File, pageCount: Int): List<String?> = (1..pageCount).map { pageText(file,it) }

    /** How many pages [file] has: 0 when it will not open, null when that cannot be told here. */
    fun pageCount(file: File): Int? = null

    /**
     * The words recognised in the top part of a page of [file] (a PDF or a picture) - for scans,
     * which have no text of their own. Null where this device cannot recognise text. Slow, and
     * called off the UI thread.
     */
    fun recognise(file: File, page: Int = 1): String? = null

    /** Whether [recognise] can do anything here. */
    val canRecognise: Boolean get() = false

    /**
     * Open a MobileSheets database (`mobilesheets.db`) read-only and hand its tables over, or null
     * when it cannot be opened. The caller closes nothing: each call reads what it needs.
     */
    fun openMobileSheets(db: File): com.inksheets.core.MobileSheetsImport.Tables? = null

    /** Turn tap-the-side-to-turn-the-page on or off in the editor, where it can do that. */
    fun setEdgeTaps(on: Boolean) {}

    /** How a page turn is shown: "slide", "fade" or "none". */
    fun setTurnStyle(style: String) {}

    /** The strip down the left side (true) or the right, and the page fitted beside it. */
    fun setStripSide(left: Boolean) {}

    /** Whether the strip is open down its side, so the page keeps room clear for it (true), or folded into its corner. */
    fun setStripLane(open: Boolean) {}

    /** The app is on screen: not in the background, the screen not turned off. */
    val inForeground: Boolean get() = true

    /** Automatic reading yields to other work; explicit Read commands bypass this gate. */
    val backgroundReadingAllowed: Boolean get() = true

    /** How every music page is coloured: Normal, Night, Sepia... (the editors draw it). */
    var readingMode: com.inkslate.core.ReadingMode
        get() = com.inkslate.core.ReadingMode.NONE
        set(@Suppress("UNUSED_PARAMETER") v) {}

    /** Keep a lane clear for the music tools down the side away from the strip, or not. */
    fun setMusicLane(open: Boolean) {}

    /** Space below the fitted music page, measured from the adaptive shelf. */
    fun setMusicShelfHeight(dp: Float) {}
    /** A measured Studio rail, separate from the legacy tool-strip lanes. */
    fun setStudioRailWidth(dp: Float) {}
    fun setStudioRailSide(onRight:Boolean) {}

    /** Sound out, for the metronome; null where there is none. */
    val audioOut: AudioOut?

    /** Opens the system's page of what this app is allowed to do (Bluetooth, the microphone); null where there is no such page. */
    val permissionSettings: (() -> Unit)? get() = null

    /** The microphone, for the tuner; null where there is none. */
    val microphone: Microphone?

    /** Open a setlist's parts as tabs, in order and named by song, with [focus] in front. */
    fun openSet(parts: List<Pair<File, String>>, focus: Int) {}

    /** Put a setlist's tabs away. */
    fun closeSet() {}

    /** Bring the open set's tab for [file] to the front; false when there is none. */
    fun focusSetTab(file: File): Boolean = false

    /** [file]'s pages as pictures, to read without opening it as a song; null where it cannot be read. */
    fun peek(file: File): PagePeek? = null
    fun embeddedMarks(file: File): com.inkslate.core.InkDocument? = null
    fun workingMarks(file: File): com.inkslate.core.InkDocument? = null
    fun embedMarks(file: File, marks: com.inkslate.core.InkDocument) {
        error("Cannot embed annotations on this device")
    }

    /** Bluetooth broadcasts for Play together (experimental); null where there are none. */
    fun meshRadio(): MeshRadio? = null

    /** Bluetooth connections for remotes - round a Wi-Fi that will not carry them; null where there are none. */
    val remoteBluetooth: com.inksheets.core.RemoteBluetooth? get() = null

    /** Controllers plugged in - MIDI foot controllers, a POD Go over USB; null where there are none. */
    val controllers: com.inksheets.core.ControllerInput? get() = null

    /** A watch paired with this device, to turn pages with a flick (experimental); null where there can be none. */
    val watch: WatchLink? get() = null

    /** Windows downloads the watch release bundle and opens its guided setup; phones show the setup guide. */
    val canInstallWatch: Boolean get() = false
    fun installWatch(done: (String?) -> Unit) { done("Use InkSheets on Windows to install or update the watch app.") }

    /** [old]'s tab shows [new] instead, where it was in the row: another part of the same song. */
    fun swapPart(old: File, new: File) {}

    /** Hand a file to the system to send somewhere: the share sheet, or the file manager. */
    fun share(file: File) {}

    /** Run [block] on the UI thread - for things that arrive from the network. */
    fun onMain(block: () -> Unit)

    /** What this device is called to other tablets in companion mode. */
    val deviceName: String

    /** A player for a song's recordings; null where there is none. */
    fun audioPlayer(): AudioPlayer? = null

    /**
     * [file]'s sound, mono, handed to [onChunk] a block at a time with its sample rate - for
     * following a recording by ear without holding all of it. Slow: off the UI thread. False
     * where it cannot be read.
     */
    fun decodeAudio(file: File, onChunk: (samples: FloatArray, rate: Int) -> Unit): Boolean = false

    /** This device's own folder, never synced: what it remembers of the music folder lives here. */
    val localFolder: File get() = File(System.getProperty("user.home"), ".inksheets-local")

    /** A line in the event log (Settings), for things worth keeping but not worth a pop-up. */
    fun log(message: String) {}

    /** A diagnostic that should be visible without expanding the ordinary information lines. */
    fun warn(message: String) = log(message)

    /**
     * Keep the network quick while playing together - on a tablet, Wi-Fi's power saving holds
     * back what arrives for seconds at a time. Calls pair up: true, then false.
     */
    fun holdNetwork(on: Boolean) {}

    /** Keep the screen on - a device being used as a remote must not go dark in the middle of a song. */
    fun keepAwake(on: Boolean) {}

    /** Where downloads land: where a download of band music is looked for first. */
    val downloadsFolder: File get() = startFolder

    /** Whether [scanQr] can use a camera here. */
    val canScanQr: Boolean get() = false

    /** Scan a QR code with the camera; [onResult] hears its text, or null if cancelled. */
    fun scanQr(onResult: (String?) -> Unit) { onResult(null) }

    /**
     * What is on the clipboard, as text: its text, or the text of a QR code in a picture on it
     * (a screenshot of another device's code, say). Null when neither.
     */
    fun readClipboard(): String? = null

    /** Put the picture in [png] on the clipboard, to paste into a message. False where that cannot be done. */
    fun copyImage(png: File): Boolean = false

    /** Hand a picture to the share sheet (or show it in the file manager). */
    fun shareImage(png: File) = share(png)

    /**
     * Choose files from anywhere the system can reach - another app, Google Drive, Downloads -
     * and hand back copies of them (in [cacheFolder]); empty if cancelled.
     */
    fun pickFiles(onResult: (List<File>) -> Unit) { onResult(emptyList()) }

    /** Choose a sampled instrument: a .dspreset or .sfz (beside its samples), or a zip of one; null if cancelled. */
    fun pickInstrument(onResult: (File?) -> Unit) = pickFiles { onResult(it.firstOrNull()) }

    /** Whether [scanPages] can photograph pages here. */
    val canScanPages: Boolean get() = false

    /**
     * Photograph pages with the camera - the edges of each found and the page straightened - and
     * hand back one PDF of them, or null if cancelled. On the UI thread.
     */
    fun scanPages(onResult: (File?) -> Unit) { onResult(null) }

    /** Write ARGB pixels as a PNG file; false where that cannot be done. */
    fun writePng(width: Int, height: Int, argb: IntArray, to: File): Boolean = false

    /** Somewhere for files made only to be copied or shared, like a QR code's picture. */
    val cacheFolder: File get() = File(System.getProperty("java.io.tmpdir"))

    /** Whether the app can be closed from its own menu (a window with no title bar to close it by). */
    val canQuit: Boolean get() = false

    /** On a computer: whether the window covers the screen or is an ordinary one, and which screen. */
    val canWindow: Boolean get() = false
    val windowed: Boolean get() = false
    fun setWindowed(on: Boolean) {}
    fun screens(): List<String> = emptyList()
    fun moveToScreen(index: Int) {}
    fun quit() {}
    fun minimise() {}
}

/**
 * Plays one recording at a time, slower or faster without changing pitch, shifted in pitch, and
 * round an A-B loop. [load] is slow and runs off the UI thread; the rest are quick.
 */
interface AudioPlayer {
    fun load(file: File): Boolean
    fun play()
    fun pause()
    val playing: Boolean
    /** Why playback was interrupted by the system, when available. */
    val interruptionReason: String? get() = null
    fun seek(ms: Long)
    val positionMs: Long
    val durationMs: Long
    var speed: Double
    var pitch: Int
    /** How loud, 0 (silent) to 1 (as recorded). */
    var volume: Double
        get() = 1.0
        set(_) {}
    /** Loop between two places; nulls for no loop. */
    fun setLoop(startMs: Long?, endMs: Long?)
    fun release()
}

/** A mono float output the caller keeps filled. */
interface AudioOut {
    val sampleRate: Int
    /** Start pulling samples from [fill] on an audio thread until [stop]. */
    fun start(fill: (FloatArray) -> Unit)
    fun stop()
}

/** Optional stereo output for stage/offline audition. It is deliberately separate from
 * [AudioOut], so the ordinary metronome and score-player path remains mono and allocation-free.
 */
interface StereoAudioOut {
    val sampleRate: Int
    /** Pull aligned left/right frames until [stopStereo]. Buffers have equal lengths. */
    fun startStereo(fill: (left: FloatArray, right: FloatArray) -> Unit)
    fun stopStereo()
}

/** A mono float input delivered in blocks. */
interface Microphone {
    val sampleRate: Int
    /**
     * Start delivering the sound as it arrives, in short chunks, to [onChunk] on a background
     * thread - the tuner windows them, a recording writes them out. Returns false when the
     * microphone could not be opened (or permission was refused).
     */
    fun start(onChunk: (FloatArray) -> Unit): Boolean
    fun stop()

    /** The inputs to choose from, by name; empty where the system picks (a phone, a tablet). */
    val devices: List<String> get() = emptyList()

    /** The input chosen by name, or null for the system's own - passed over if it hears nothing. */
    var device: String?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) {}

    /** The input being heard now, by name, when there is a choice; null otherwise. */
    val inUse: String? get() = null
}

/** A file's pages as pictures, for a quick look. Close it when done. */
interface PagePeek : java.io.Closeable {
    val pageCount: Int
    /** Maximum pixels the reader may keep for one rendered page; zero while there is not enough
     * heap to read safely. Display rendering has its own, separate budget.
     */
    val readingPixelBudget: Int get() = Int.MAX_VALUE
    fun render(index: Int, widthPx: Int): androidx.compose.ui.graphics.ImageBitmap?
    fun dimensions(index: Int): Pair<Float,Float>? = null
    /** What page [index]'s PDF says is printed on it, where it writes its notes as music-font characters; null otherwise. */
    fun printed(index: Int): com.inksheets.core.omr.Printed? = null
}

/**
 * Tiny Bluetooth broadcasts: every device sends what it knows and hears everyone else's - no
 * connections, nothing to join. See [com.inksheets.core.MeshFrames].
 */
interface MeshRadio {
    /** Whether it can run now; asks for what it needs (permission, Bluetooth on) if not. */
    fun ready(): Boolean
    /** A quiet retry after permission/enable dialogs; false must not repeatedly prompt. */
    fun ready(ask: Boolean): Boolean = ready()
    /** Start listening; [onFrame] off the UI thread. */
    fun start(onFrame: (ByteArray) -> Unit): Boolean
    /** What this device broadcasts from now on, taken in turn - replacing what it sent before. */
    fun broadcast(frames: List<ByteArray>)
    fun stop()
}
