package com.inksheets.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import com.inksheets.core.*
import com.inksheets.core.omr.*
import com.inksheets.ui.*
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction
import com.inkslate.core.ToolConfig
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.sin

/** Phase 5 of the 2026-12-25 handoff: E1 the recording's controls together, E2 the reading and listening tools by name. */
@OptIn(ExperimentalTestApi::class)
class HandoffPhase5Test {
    @get:Rule val tmp = TemporaryFolder()

    private class Player : AudioPlayer {
        override var playing = false; override var positionMs = 0L; override val durationMs = 2000L
        override var speed = 1.0; override var pitch = 0
        var loop: Pair<Long?, Long?> = null to null; val loops = ArrayList<Pair<Long?, Long?>>()
        override fun load(file: File) = file.isFile
        override fun play() { playing = true }
        override fun pause() { playing = false }
        override fun seek(ms: Long) { positionMs = ms }
        override fun setLoop(startMs: Long?, endMs: Long?) { loop = startMs to endMs; loops += loop }
        override fun release() {}
    }
    /** Hands [clip] over many times faster than it sounds; nothing is opened. */
    private class Mic(private val clip: FloatArray) : Microphone {
        @Volatile private var thread: Thread? = null
        override val sampleRate = 24000
        override fun start(onChunk: (FloatArray) -> Unit): Boolean {
            thread = Thread {
                var at = 0
                while (!Thread.currentThread().isInterrupted && at < clip.size) {
                    onChunk(clip.copyOfRange(at, minOf(at + 1200, clip.size))); at += 1200
                    try { Thread.sleep(4) } catch (e: InterruptedException) { break }
                }
            }.apply { isDaemon = true; start() }
            return true
        }
        override fun stop() { thread?.interrupt() }
    }
    private class Platform(override val startFolder: File) : SheetsPlatform {
        val prefs = mutableMapOf("sheets_library" to startFolder.absolutePath, "sheets_strip_collapsed" to "false")
        val player = Player(); var mic: Microphone? = null
        var sound = FloatArray(48000) { i -> (sin(2 * PI * 220 * i / 24000) * .4).toFloat() }
        @Volatile var decodes = 0
        override val deviceId = "phase-5"
        override val deviceName = "Stand"
        override val localFolder = File(startFolder, ".local")
        override val microphone get() = mic
        override val audioOut: AudioOut? = null
        override fun audioPlayer(): AudioPlayer = player
        override fun decodeAudio(file: File, onChunk: (FloatArray, Int) -> Unit): Boolean { onChunk(sound, 24000); decodes++; return true }
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) {}
        override fun pageText(file: File, page: Int): String? = null
        override fun onMain(block: () -> Unit) { if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeAndWait(block) }
    }
    private val score = Score(listOf(Measure(1, 0, 0, com.inksheets.core.omr.Box(20, 40, 240, 80), 10f, Clef.TREBLE, Key(0), TimeSig(4, 4),
        listOf(Note(listOf(4), listOf(Pitch(0, 4)), Duration(4), 20f)))), 1, listOf(800))
    private val oldPlayer = Recording.player

    private fun setup(): Pair<SheetsState, Platform> {
        val p = Platform(tmp.newFolder()); val s = SheetsState(p)
        for (n in listOf("Nocturne - Euphonium.pdf", "Nocturne - Tuba.pdf")) File(p.startFolder, n).writeText("fixture")
        for (n in listOf("concert.wav", "practice.wav")) WavWriter(File(p.startFolder, n), 24000).use { it.write(p.sound) }
        s.change { addSong("Nocturne", listOf(Part(file = "Nocturne - Euphonium.pdf", instrument = "euphonium"), Part(file = "Nocturne - Tuba.pdf", instrument = "tuba"))) }
        val id = s.library!!.songs.first { it.title == "Nocturne" }.id
        s.change { editSong(id) { audio = listOf(
            AudioTrack("concert.wav", "Concert take", loopStartMs = 300, loopEndMs = 1400, excerptStartPage = 2, excerptEndPage = 3, excerptTitle = "Trio"),
            AudioTrack("practice.wav", "Practice take")) } }
        s.current = s.library!!.song(id); show(s, 0)
        s.homeInFront = false; s.stripCollapsed = false; s.readMusic = true
        Recording.end(s); Recording.player = p.player; Recording.loadedFile = null
        assertTrue(Recording.load(s, s.current!!.audio.first(), id)); Click.setCountInBars(s, 0)
        ScoreTools.install(s); ScoreTools.scoreSource = { score }; Transcriber.failure = null
        return s to p
    }
    private fun show(s: SheetsState, part: Int) {
        s.currentPath = File(s.platform.startFolder, s.current!!.parts[part].file).absolutePath; s.pageShown = 0 to 1
    }
    @After fun reset() {
        Recording.player = oldPlayer; Recording.loadedFile = null; ScoreTools.scoreSource = null; Transcriber.failure = null
        Listener.active = false; SharedMetronome.engine = null; Perform.isOn = null; Perform.document = null; Perform.jumpTo = null
    }
    private fun ComposeUiTest.strip(s: SheetsState) = setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { ActionStrip(s) } } }
    private fun ComposeUiTest.shot(name: String) = onAllNodes(isRoot()).fetchSemanticsNodes().indices.forEach { i ->
        ImageIO.write(onAllNodes(isRoot())[i].captureToImage().toAwtImage(), "png", File(File("build/handoff").apply { mkdirs() }, name + (if (i == 0) "" else "-$i") + ".png")) }
    private fun track(s: SheetsState, n: Int = 0) = s.library!!.song(s.current!!.id)!!.audio[n]
    private val wave = "Recording waveform; tap to seek, hold to mark a practice loop"

    @Test fun `E1 both loop handles take hold at once and only a finished drag is saved`() {
        for ((w, h) in listOf(360 to 640, 800 to 1280)) {
            val (s, p) = setup()
            runDesktopComposeUiTest(width = w, height = h) {
                strip(s); runOnIdle { s.expandMusicCategory(ShelfWidget.RECORDING) }; waitForIdle()
                waitUntil(timeoutMillis = 5000) { onAllNodesWithContentDescription(wave).fetchSemanticsNodes().isNotEmpty() }
                onAllNodes(hasText("Loop 0:00–0:01", substring = true) or hasContentDescription("Loop 0:00–0:01", substring = true)).onFirst().assertExists()
                onNodeWithText("0:00 / 0:02", substring = true).assertIsDisplayed()
                shot("e1-strip-$w")
                val decoded = p.decodes
                // The start: held as soon as it is pressed, heard as it moves, saved on release.
                onNodeWithContentDescription(wave).performTouchInput { down(Offset(width * .15f, 8f)); moveTo(Offset(width * .18f, 8f)) }
                Thread.sleep(60) // the player is told at most every 50 ms while a handle moves
                onNodeWithContentDescription(wave).performTouchInput { moveTo(Offset(width * .20f, 8f)) }
                runOnIdle { assertEquals("not saved while held", 300L, track(s).loopStartMs); assertTrue("heard while held", p.player.loop.first!! in 380L..420L) }
                onNodeWithContentDescription(wave).performTouchInput { up() }
                runOnIdle { assertTrue("start ${track(s).loopStartMs}", track(s).loopStartMs!! in 380L..420L); assertEquals(1400L, track(s).loopEndMs) }
                // The end.
                onNodeWithContentDescription(wave).performTouchInput { down(Offset(width * .70f, 8f)); moveTo(Offset(width * .60f, 8f)); up() }
                val end = runOnIdle { track(s).loopEndMs!! }
                assertTrue("end $end", end in 1180L..1220L)
                // Let go of by the system part way (a call, the palm): as it was.
                onNodeWithContentDescription(wave).performTouchInput { down(Offset(width * .60f, 8f)); moveTo(Offset(width * .80f, 8f)); cancel() }
                runOnIdle { assertEquals(end, track(s).loopEndMs); assertEquals(end, p.player.loop.second) }
                assertEquals("dragging must not read the recording again", decoded, p.decodes)
                // Its pages are its own whatever the loop is.
                assertEquals(listOf<Any?>(2, 3, "Trio"), track(s).let { listOf(it.excerptStartPage, it.excerptEndPage, it.excerptTitle) })
            }
        }
    }

    @Test fun `E1 source speed and loop are together and the notes are never called a recording`() {
        for ((w, h) in listOf(360 to 640, 800 to 1280)) {
            val (s, p) = setup(); val phone = w < 480
            runDesktopComposeUiTest(width = w, height = h) {
                strip(s); runOnIdle { s.expandMusicCategory(ShelfWidget.RECORDING) }; waitForIdle()
                val menu = if (phone) "Recording source, loop and speed" else "Recording source"
                if (phone) {
                    onNodeWithContentDescription(menu).performClick(); waitForIdle(); shot("e1-menu-$w")
                    onNodeWithText("Speed · 100%").performScrollTo().performClick(); onNodeWithText("75%").performScrollTo().performClick()
                } else { onNodeWithContentDescription("Recording speed 100%").performClick(); onNodeWithText("75%").performClick() }
                waitForIdle(); runOnIdle { assertEquals(.75, track(s).speed, .001); assertEquals(.75, p.player.speed, .001); assertEquals(2, track(s).excerptStartPage) }
                // Pause and carry on from the same place.
                onNodeWithContentDescription("Play or pause recording").performClick()
                waitUntil(timeoutMillis = 5000) { p.player.playing }
                p.player.positionMs = 700
                onNodeWithContentDescription("Play or pause recording").performClick(); waitForIdle(); assertFalse(p.player.playing)
                assertEquals(700L, p.player.positionMs)
                onNodeWithContentDescription("Play or pause recording").performClick()
                waitUntil(timeoutMillis = 5000) { p.player.playing }; assertEquals(700L, p.player.positionMs)
                // Another part of the same song: the same recording, still going.
                runOnIdle { show(s, 1) }; waitForIdle(); assertTrue(p.player.playing); assertEquals("concert.wav", Recording.loadedFile)
                // The other recording, chosen without playing it.
                onNodeWithContentDescription(menu).performClick(); onNodeWithText("Practice take").performScrollTo().performClick()
                waitUntil(timeoutMillis = 5000) { Recording.loadedFile == "practice.wav" }; waitForIdle()
                assertFalse(p.player.playing); onNodeWithText("Practice take").assertExists()
                // The notes played by the app are a different thing, and say so.
                onNodeWithContentDescription(menu).performClick(); onNodeWithText("The notes read, played by the app", useUnmergedTree = true).assertExists()
                onNodeWithText("Score playback").performScrollTo().performClick(); waitForIdle()
                assertEquals(ShelfWidget.PLAYBACK, s.expandedMusicCategory)
                onNodeWithText("Score playback").assertExists(); onNodeWithContentDescription("Play notes").assertExists()
                shot("e1-score-$w")
            }
            Recording.end(s)
        }
    }

    @Test fun `E2 each tool has its own name to see and to hear`() {
        val (s, p) = setup(); s.listenTurns = true; p.mic = Mic(FloatArray(0))
        runDesktopComposeUiTest(width = 800, height = 1280) {
            strip(s); runOnIdle { s.expandMusicCategory(ShelfWidget.SCORE) }; waitForIdle(); shot("e2-reading")
            for (n in listOf("Read notes", "Review recognition", "Fix notes")) {
                onNodeWithContentDescription(n).assertExists()
                assertTrue("$n is written out", onAllNodesWithText(n.replace(' ', '\n'), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                    onAllNodesWithText(n, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            }
            onAllNodesWithText("Check").assertCountEquals(0)
            runOnIdle { s.expandedMusicCategory = null }; waitForIdle(); shot("e2-shortcuts")
            onNodeWithContentDescription("Follow my playing and turn the pages").assertExists()
            runOnIdle { s.expandMusicCategory(ShelfWidget.PAGES) }; waitForIdle()
            onNodeWithContentDescription("Test Listen").performScrollTo().performClick(); waitForIdle()
            onNodeWithText("It turns nothing", substring = true).assertExists(); onNodeWithText("Not started").assertExists(); shot("e2-test-listen")
        }
    }

    @Test fun `E2 a page that could not be read says so`() {
        val (s, _) = setup(); ScoreTools.scoreSource = { null }; Transcriber.failure = s.currentPath!! to "Could not be read"
        runDesktopComposeUiTest(width = 360, height = 640) {
            strip(s); runOnIdle { s.expandMusicCategory(ShelfWidget.SCORE) }; waitForIdle(); shot("e2-failed")
            onNodeWithText("Page 1: could not be read").assertExists()
            // Another document has not failed.
            runOnIdle { show(s, 1) }; waitForIdle(); onNodeWithText("Page 1 not read").assertExists()
        }
    }

    @Test fun `E2 Clean and Mask are apart and stay with their own document`() {
        val (s, _) = setup(); val first = s.currentPath!!
        try {
            ScoreTools.open = true; ScoreTools.marks(first, 0, 800f, 800f)
            ScoreTools.toggleMaskBrush(s); assertTrue(ScoreTools.maskBrushEnabled); assertFalse("the brush in hand shows nothing clean", ScoreTools.cleanEnabled(s))
            Perform.musicBrush = ToolConfig(strokeWidth = 20f)
            Perform.musicGesture!!.invoke(first, 0, floatArrayOf(50f, 55f, 120f, 55f), true)
            assertTrue(ScoreTools.cleanEnabled(s))
            show(s, 1); ScoreTools.marks(s.currentPath!!, 0, 800f, 800f)
            assertFalse("another document shows no mask of this one", ScoreTools.cleanEnabled(s))
            assertTrue(ScoreTools.marks(s.currentPath!!, 0, 800f, 800f).orEmpty().none { it.mask != null })
            show(s, 0); assertTrue("and this one kept its own", ScoreTools.cleanEnabled(s))
        } finally { ScoreTools.close(s) }
    }

    @Test fun `E2 Test Listen writes turns down and turns nothing`() {
        val (s, p) = setup(); s.listenTurns = true
        // 24 s of notes that change every half second: something to follow.
        val notes = intArrayOf(220, 262, 330, 392, 294, 349, 440, 247, 311, 370, 415, 277)
        p.sound = FloatArray(24000 * 24) { i -> val n = notes[(i / 12000 * 7 + i / 96000) % notes.size]; (sin(2 * PI * n * i / 24000) * .4 + sin(4 * PI * n * i / 24000) * .15).toFloat() }
        p.mic = Mic(p.sound); s.readMusic = false; s.pageShown = 0 to 3
        val turned = java.util.Collections.synchronizedList(ArrayList<String>())
        Perform.document = { a -> if (a == PerformAction.NEXT_PAGE) turned += "next"; true }; Perform.jumpTo = { _, page -> turned += "jump $page" }
        // The whole piece's recording: an excerpt's is Play Along's to follow.
        s.change { editSong(s.current!!.id) { audio = listOf(AudioTrack("practice.wav", "Practice take")) } }; s.current = s.library!!.song(s.current!!.id)
        try {
            javax.swing.SwingUtilities.invokeAndWait { Listener.start(s, trial = true) }
            assertTrue(Listener.testing)
            val end = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < end && Listener.predictions.isEmpty()) Thread.sleep(50)
            assertTrue("it wrote a turn down: ${Listener.status}", Listener.predictions.isNotEmpty())
            assertEquals("and turned nothing", emptyList<String>(), turned.toList()); assertEquals(0, s.pageShown.first)
        } finally { javax.swing.SwingUtilities.invokeAndWait { Listener.stop(s) } }
        assertTrue("kept after it stops", Listener.predictions.isNotEmpty())
    }
}
