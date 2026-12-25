package com.inksheets.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import com.inksheets.core.*
import com.inksheets.ui.*
import com.inkslate.core.Perform
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Phase 2 of the 2026-12-25 handoff: what the compact dock keeps in reach, and how far away the rest is. */
@OptIn(ExperimentalTestApi::class)
class HandoffPhase2Test {
    @get:Rule val tmp = TemporaryFolder()
    private val out = File("build/handoff").apply { mkdirs() }

    private class Player : AudioPlayer {
        override fun load(file: File) = true
        override var playing = false
        override fun play() { playing = true }
        override fun pause() { playing = false }
        override var positionMs = 84_000L
        override fun seek(ms: Long) { positionMs = ms }
        override val durationMs = 278_000L
        override var speed = 1.0
        override var pitch = 0
        override fun setLoop(startMs: Long?, endMs: Long?) {}
        override fun release() {}
    }
    private class Platform(val root: File) : SheetsPlatform {
        val prefs = hashMapOf<String, String?>("sheets_library" to root.absolutePath, "sheets_strip_collapsed" to "false")
        val opened = mutableListOf<String>()
        val player = Player()
        var bottom = 0f
        override val deviceId = "dock-test"
        override val deviceName = "Test stand"
        override val startFolder = root
        override val localFolder = File(root, ".local")
        override val cacheFolder = File(root, ".cache")
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) { opened += file.name }
        override fun swapPart(old: File, new: File) { opened += new.name }
        override fun pageText(file: File, page: Int): String? = null
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun onMain(block: () -> Unit) = block()
        override fun setMusicShelfHeight(dp: Float) { bottom = dp }
        override fun audioPlayer(): AudioPlayer = player
    }

    @After fun reset() { Recording.player = null; Perform.isOn = null; Perform.workspace = null; Perform.jumpTo = null }

    private fun setup(view: MusicDockView = MusicDockView.SHELF): Pair<SheetsState, Platform> {
        Perform.isOn = null; Perform.workspace = null
        val p = Platform(tmp.newFolder())
        for (f in listOf("Nocturne - Euphonium.pdf", "Nocturne - Bass Clarinet.pdf")) File(p.root, f).writeText("fixture")
        File(p.root, "take.wav").writeBytes(byteArrayOf(0))
        val s = SheetsState(p)
        s.change { addSong("Nocturne", listOf(Part(file = "Nocturne - Euphonium.pdf", instrument = "euphonium"),
            Part(file = "Nocturne - Bass Clarinet.pdf", instrument = "bass-clarinet", chair = 2))) { audio = listOf(AudioTrack("take.wav", "Rehearsal")) } }
        show(s, 0)
        s.homeInFront = false; s.stripCollapsed = false; s.readMusic = true
        s.shelf.chooseView(view)
        Recording.player = p.player; Recording.loadedFile = null
        return s to p
    }
    private fun show(s: SheetsState, part: Int) {
        val song = s.library!!.songs.first { it.title == "Nocturne" }
        s.current = song; s.currentPath = s.fileOf(song.parts[part].file)!!.absolutePath; s.pageShown = 2 to 8
    }
    private fun ComposeUiTest.shot(name: String) = ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    private fun ComposeUiTest.stand(s: SheetsState, scale: Float = 1f) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            MaterialTheme { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) { ActionStrip(s) } }
        }
    }
    private fun desc(text: String) = hasContentDescription(text, substring = true)
    /** Everything that can be pressed, no smaller than a finger. */
    private fun ComposeUiTest.targets(where: String) {
        for (n in onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            val b = n.boundsInRoot
            if (b.width <= 0f || b.height <= 0f) continue
            val name = n.config.getOrNull(SemanticsProperties.ContentDescription) ?: n.config.getOrNull(SemanticsProperties.Text)
            // What a scrolling row cuts at its edge is measured by its own size.
            assertTrue("$where: $name is ${n.size}", n.size.height >= 40 && n.size.width >= 36)
        }
    }

    @Test fun `D3 page part annotation and More stay in reach at every width and size of text`() {
        for ((w, h) in listOf(320 to 640, 360 to 640, 390 to 844, 640 to 360, 800 to 1280, 1280 to 800)) for (scale in listOf(1f, 1.5f)) {
            for (part in 0..1) {
                val (s, p) = setup(); show(s, part)
                runDesktopComposeUiTest(width = w, height = h) {
                    stand(s, scale); waitForIdle()
                    val at = "${w}x$h x$scale part $part"
                    val rest = p.bottom
                    val name = Instruments.partName(s.partShown()!!)
                    for (d in listOf("Pages. Page 3 of 8", "Part: $name", "Annotate")) onNode(desc(d)).assertIsDisplayed()
                    targets(at)
                    val problems = UiAudit.check(this, "dock-$w-${(scale * 10).toInt()}", "handoff-dock-$part", w, h)
                    assertTrue("$at: $problems", problems.isEmpty())
                    val all = listOf("Tuner", "Tempo, ", "Recording", "Connections", "Reader settings", "Arrange workspace", "Reading")
                    val rowHas = all.filter { onAllNodes(desc(it)).fetchSemanticsNodes().isNotEmpty() }
                    val more = onAllNodesWithContentDescription("More").fetchSemanticsNodes()
                    if (more.isNotEmpty()) {
                        onNodeWithContentDescription("More").performClick(); waitForIdle()
                        assertEquals("$at: More opens where the dock was", rest, p.bottom, .01f)
                        onNodeWithContentDescription("More").assertDoesNotExist()
                        onNodeWithContentDescription("Back").assertIsDisplayed()
                        shot("more-$w-${(scale * 10).toInt()}")
                    }
                    // Everything there is, is in the dock or in that one list.
                    for (d in all - rowHas.toSet())
                        onAllNodes(desc(d)).onFirst().reveal().assertIsDisplayed()
                }
            }
        }
    }

    @Test fun `D3 measured tap paths`() {
        val paths = mutableListOf("| Task | Phone 360x640 | Tablet 800x1280 |", "|---|---|---|")
        val phone = tapPaths(360, 640); val tablet = tapPaths(800, 1280)
        for (k in phone.keys) paths += "| $k | ${phone[k]} | ${tablet[k]} |"
        File(out, "taps.md").writeText(paths.joinToString("\n"))
    }
    private fun tapPaths(w: Int, h: Int): Map<String, String> {
        val got = linkedMapOf<String, String>()
        fun path(name: String, limit: Int, steps: DesktopComposeUiTest.(SheetsState, Platform, (String) -> Unit) -> Unit) {
            val (s, p) = setup(); var taps = mutableListOf<String>()
            Perform.app = null
            runDesktopComposeUiTest(width = w, height = h) {
                stand(s); waitForIdle()
                steps(s, p) { d -> onAllNodes(desc(d) or (hasText(d, substring = true) and hasClickAction())).onFirst().performClick(); taps += d; waitForIdle() }
            }
            Recording.end(s)
            assertTrue("$name took $taps", taps.size <= limit)
            got[name] = "${taps.size}: ${taps.joinToString(" → ")}"
        }
        path("Choose another page", 1) { s, _, tap -> tap("Pages. Page"); assertEquals(ShelfWidget.PAGES, s.expandedMusicCategory) }
        path("Change part", 2) { _, p, tap -> tap("Part: "); shot("part-$w"); tap("Bass Clarinet"); waitUntil("the part opened", 3000) { p.opened.lastOrNull() == "Nocturne - Bass Clarinet.pdf" } }
        path("Open the markup tools", 1) { _, _, tap -> tap("Annotate"); onNodeWithText("Highlight").assertIsDisplayed() }
        path("Play the recording", 2) { _, p, tap ->
            if (w < 600) tap("Playback controls")
            tap("Play the recording")
            waitUntil(timeoutMillis = 3000) { p.player.playing }
        }
        path("Pause while playing", 1) { s, p, tap ->
            runOnIdle { Click.setCountInBars(s, 0); Recording.play(s, s.current!!.audio.first(), s.current) }; waitForIdle()
            assertTrue(p.player.playing); shot("playing-$w"); tap("Pause or resume active recording"); assertFalse(p.player.playing)
        }
        path("Pause from another category", 1) { s, p, tap ->
            runOnIdle { Click.setCountInBars(s, 0); Recording.play(s, s.current!!.audio.first(), s.current); s.expandMusicCategory(ShelfWidget.TIMING) }; waitForIdle()
            shot("playing-tempo-$w"); tap("Pause or resume active recording"); assertFalse(p.player.playing)
        }
        path("Tempo", if (w < 600) 2 else 1) { s, _, tap -> if (w < 600) tap("More"); tap("Tempo, "); assertEquals(ShelfWidget.TIMING, s.expandedMusicCategory) }
        path("Tuner", if (w < 600) 2 else 1) { s, _, tap -> if (w < 600) tap("More"); tap("Tuner"); assertEquals("tuner", s.musicCategoryPage) }
        return got
    }

    @Test fun `D2 fitted is what a new install gets and the way back to it is in sight`() {
        val (s, _) = setup()
        assertTrue(s.shelf.compact)
        runDesktopComposeUiTest(width = 800, height = 1280) {
            stand(s); waitForIdle()
            runOnIdle { s.expandMusicCategory(ShelfWidget.SETTINGS) }
            onNodeWithContentDescription("Show detailed controls").reveal().performClick(); waitForIdle()
            assertFalse(s.shelf.compact)
            onNodeWithContentDescription("Reader settings").reveal().performClick(); waitForIdle()
            shot("detailed-return")
            onNodeWithContentDescription("Return to compact controls").reveal().assertIsDisplayed().performClick(); waitForIdle()
            assertTrue(s.shelf.compact)
            onNode(desc("Pages. Page 3 of 8")).assertIsDisplayed()
        }
    }

    @Test fun `D3 the rail keeps the same priorities first and pauses in one tap`() {
        for ((w, h) in listOf(640 to 360, 1280 to 800)) {
            val (s, p) = setup(MusicDockView.STUDIO)
            runDesktopComposeUiTest(width = w, height = h) {
                stand(s); waitForIdle()
                runOnIdle { Click.setCountInBars(s, 0); Recording.play(s, s.current!!.audio.first(), s.current) }; waitForIdle()
                for (d in listOf("Pages. Page 3 of 8", "Part: ", "Annotate", "Pause or resume active recording")) onNode(desc(d)).assertIsDisplayed()
                onNodeWithContentDescription("More").assertDoesNotExist()
                shot("rail-playing-$w")
                // And whatever is open: Recording has its own, every other tool has this one above it.
                for (c in ShelfWidget.entries.filter { it != ShelfWidget.RECORDING }) {
                    runOnIdle { s.expandMusicCategory(c) }; waitForIdle()
                    onNode(desc("Pause or resume active recording")).assertIsDisplayed()
                }
                shot("rail-playing-open-$w")
                runOnIdle { s.expandedMusicCategory = null }; waitForIdle()
                onNode(desc("Pause or resume active recording")).performClick()
                assertFalse(p.player.playing)
            }
            Recording.end(s)
        }
    }

    @Test fun `D4 a connected device is named with its role and state`() {
        val (s, _) = setup()
        s.remote // its own tests cover the link; here, what the dock says of nothing connected
        runDesktopComposeUiTest(width = 360, height = 640) {
            stand(s); runOnIdle { s.expandMusicCategory(ShelfWidget.DEVICES) }; waitForIdle()
            for (d in listOf("Lead", "Follow", "Use as remote", "Receive controls", "Pedals", "Watch")) onNodeWithContentDescription(d + ". ", substring = true).reveal().assertIsDisplayed()
            onNodeWithContentDescription("All connections").performClick(); waitForIdle()
            onNodeWithText("Go where the leader goes").reveal().assertExists()
        }
    }
}
