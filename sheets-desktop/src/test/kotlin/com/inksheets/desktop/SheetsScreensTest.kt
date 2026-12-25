package com.inksheets.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import com.inksheets.ui.ActionStrip
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.inksheets.core.Part
import com.inksheets.core.Song
import com.inksheets.ui.AudioOut
import com.inksheets.ui.Microphone
import com.inksheets.ui.SheetsHome
import com.inksheets.ui.SheetsPlatform
import com.inksheets.ui.SheetsState
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/**
 * The InkSheets screens, driven without a window and photographed.
 *
 * Pictures go to the folder named by -Dinksheets.shots, for a look at the layout without
 * installing anything; the assertions stand on their own.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class SheetsScreensTest {

    @org.junit.Before fun clearWorkspaceCallbacks() {
        // These mount shared panels without AppRoot; a previous full-app test must not make
        // them believe an annotation palette is already mounted elsewhere.
        com.inkslate.core.Perform.isOn = null
        com.inkslate.core.Perform.workspace = null
        com.inkslate.core.Perform.musicTool = false
    }

    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<String>()

    private inner class FakePlatform(root: File) : SheetsPlatform {
        private val prefs = HashMap<String, String?>().apply { put("sheets_library", root.absolutePath); put("sheets_strip_collapsed", "false") }
        override val deviceId = "test"
        override val startFolder = root
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) { opened += part.file }
        override fun pageText(file: File, page: Int): String? = null
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun onMain(block: () -> Unit) = block()
        override val deviceName = "Test stand"
        override fun openSet(parts: List<Pair<File, String>>, focus: Int) { tabs = parts.map { it.second }; closed = false }
        override fun closeSet() { closed = true }
    }
    private var tabs: List<String> = emptyList()
    private var closed = false

    private fun shoot(name: String, image: java.awt.image.BufferedImage) {
        val dir = System.getProperty("inksheets.shots") ?: return
        File(dir).mkdirs()
        ImageIO.write(image, "png", File(dir, "$name.png"))
    }

    /** A tablet closed while following opens again and carries on - it used to crash at once. */
    @Test
    fun `opening again while following carries on rather than crashing`() {
        val root = tmp.newFolder("Music")
        val platform = FakePlatform(root)
        platform.setPref("sheets_companion_last", com.inksheets.core.CompanionLink.joinLink("Wilsons-Laptop", listOf("127.0.0.1"), 1))
        platform.setPref("sheets_companion_following_since", System.currentTimeMillis().toString())
        platform.setPref("sheets_companion_bluetooth", "true")
        val state = SheetsState(platform)
        assertEquals("Wilsons-Laptop", state.companion.following)
        state.companion.stopFollowing()
    }

    @Test
    fun `the library shows the chosen instrument's songs and opens its part`() {
        val root = tmp.newFolder("Music")
        listOf("Band/Liberty Bell - Trombone.pdf", "Band/Liberty Bell - Euphonium.pdf", "Jazz/September - Bass.pdf", "Scans/scan0042.pdf")
            .forEach { File(root, it).apply { parentFile.mkdirs(); writeText("x") } }
        val platform = FakePlatform(root)
        val state = SheetsState(platform)
        state.change {
            addSong("The Liberty Bell", listOf(
                Part(file = "Band/Liberty Bell - Trombone.pdf", instrument = "trombone"),
                Part(file = "Band/Liberty Bell - Euphonium.pdf", instrument = "euphonium")
            )) { composers = listOf("John Philip Sousa"); tempo = 120; key = "Bb" }
            addSong("September", listOf(Part(file = "Jazz/September - Bass.pdf", instrument = "bass-guitar"))) {
                artists = listOf("Earth, Wind & Fire")
            }
            addSong("Unread scan", listOf(Part(file = "Scans/scan0042.pdf")))
            val ensemble = addFolder("Wind Ensemble")
            val year = addFolder("2025-26", ensemble.id)
            addSetlist("Spring Concert", year.id)
            addFolder("Jazz Band")
        }
        state.chooseProfile("baritone")

        runDesktopComposeUiTest(width = 1000, height = 700) {
            setContent {
                MaterialTheme { Surface { SheetsHome(state, onOpenSettings = {}) } }
            }
            waitForIdle()
            onNodeWithText("The Liberty Bell").assertExists()
            onNodeWithText("Unread scan").assertExists()          // unknown parts stay visible
            assertEquals(0, onAllNodesWithText("September").fetchSemanticsNodes().size)
            shoot("library-baritone", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())

            onNodeWithText("The Liberty Bell").performClick()
            assertEquals(listOf("Band/Liberty Bell - Euphonium.pdf"), opened)

            onNodeWithText("Setlists").performClick()
            waitForIdle()
            onNodeWithText("Wind Ensemble").performClick()
            waitForIdle()
            onNodeWithText("2025-26").performClick()
            waitForIdle()
            onNodeWithText("Spring Concert").assertExists()
            shoot("setlists-folder", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
        }
    }

    @Test
    fun `the metronome and tuner open`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        runDesktopComposeUiTest(width = 1000, height = 800) {
            setContent { MaterialTheme { Surface { SheetsHome(state, onOpenSettings = {}) } } }
            onNodeWithContentDescriptionSafe("Metronome")
            waitForIdle()
            onNodeWithText("Tap").assertExists()
            onNodeWithText("Start").assertExists()
            shoot("metronome", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
        }
    }

    @Test
    fun `the action strip sits over the page and runs pedal actions`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        state.shelf.useCompact(false) // detailed layout under test
        state.homeInFront = false
        val ran = ArrayList<com.inkslate.core.PerformAction>()
        com.inkslate.core.Perform.document = { ran += it; true }
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                MaterialTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.fillMaxSize()
                            .background(androidx.compose.ui.graphics.Color(0xFFF4F1EA))
                    ) {
                        ActionStrip(state)
                    }
                }
            }
            waitForIdle()
            // The lean strip: marking up and the metronome; pages turn by tap and swipe.
            onNode(androidx.compose.ui.test.hasContentDescription("Undo")).performClick()
            assertEquals(listOf(com.inkslate.core.PerformAction.UNDO), ran)
            onNode(androidx.compose.ui.test.hasContentDescription("Next page")).assertIsDisplayed()
            shoot("action-strip", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
        }
        com.inkslate.core.Perform.document = null
    }

    /** A player that only keeps its place. */
    private class FakePlayer : com.inksheets.ui.AudioPlayer {
        override fun load(file: File) = true
        override fun play() { playing = true }
        override fun pause() { playing = false }
        override var playing = false
        override fun seek(ms: Long) { positionMs = ms }
        override var positionMs = 0L
        override val durationMs = 180_000L
        override var speed = 1.0
        override var pitch = 0
        override fun setLoop(startMs: Long?, endMs: Long?) {}
        override fun release() {}
    }

    @Test
    fun `playback mode has a persistent shelf transport playing or paused until put away`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        state.shelf.useCompact(false) // detailed layout under test
        val player = FakePlayer()
        state.homeInFront = false
        com.inksheets.ui.Recording.player = player
        try {
            runDesktopComposeUiTest(width = 900, height = 700) {
                setContent {
                    MaterialTheme {
                        androidx.compose.foundation.layout.Box(
                            androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFFF4F1EA))
                        ) { ActionStrip(state) }
                    }
                }
                waitForIdle()
                // Not in playback mode: no column.
                assertEquals(0, onAllNodes(androidx.compose.ui.test.hasContentDescription("From the start again")).fetchSemanticsNodes().size)
                runOnIdle { player.seek(60_000); com.inksheets.ui.Recording.play(state, com.inksheets.core.AudioTrack("band.mp3"), null) }
                waitForIdle()
                assertTrue(player.playing)
                shoot("playback-column", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
                onNodeWithTag("recording-live-back").performClick()
                assertEquals(55_000L, player.positionMs)
                onNode(androidx.compose.ui.test.hasContentDescription("Recording forward five seconds")).performClick()
                onNode(androidx.compose.ui.test.hasContentDescription("Recording forward five seconds")).performClick()
                assertEquals(65_000L, player.positionMs)
                // Paused: still in playback mode, the column stays.
                onNode(androidx.compose.ui.test.hasContentDescription("Pause or resume active recording")).performClick()
                waitForIdle()
                assertFalse(player.playing)
                onNode(androidx.compose.ui.test.hasContentDescription("From the start again")).assertExists()
                onNode(androidx.compose.ui.test.hasContentDescription("From the start again")).performClick()
                assertEquals(0L, player.positionMs)
                assertTrue(player.playing)
                onNode(androidx.compose.ui.test.hasContentDescription("Stop recording playback")).performClick()
                waitForIdle()
                assertFalse(player.playing)
                assertEquals(0, onAllNodes(androidx.compose.ui.test.hasContentDescription("From the start again")).fetchSemanticsNodes().size)
            }
        } finally {
            com.inksheets.ui.Recording.end(state)
            com.inksheets.ui.Recording.player = null
        }
    }

    @Test
    fun `on a short screen every strip button is on screen, none scrolled away`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        state.shelf.useCompact(false) // detailed layout under test
        state.homeInFront = false
        state.setStripActions(com.inkslate.core.PerformAction.entries.toList())
        runDesktopComposeUiTest(width = 1000, height = 420) {
            setContent {
                MaterialTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.fillMaxSize()
                            .background(androidx.compose.ui.graphics.Color(0xFFF4F1EA))
                    ) { ActionStrip(state) }
                }
            }
            waitForIdle()
            onNode(androidx.compose.ui.test.hasContentDescription("Previous page")).assertIsDisplayedFully(1000f, 420f)
            // Reader options moved out of permanent chrome and into the neutral, always-last
            // Settings tab. They must remain reachable and fully visible on the short screen.
            onNode(androidx.compose.ui.test.hasContentDescription("Reader settings")).performScrollTo().performClick()
            waitForIdle()
            for (action in listOf("More reader actions", "Arrange tabs")) {
                onNode(androidx.compose.ui.test.hasContentDescription(action)).assertIsDisplayedFully(1000f, 420f)
            }
            runOnIdle {state.expandMusicCategory(com.inksheets.ui.ShelfWidget.ANNOTATION)}
            waitForIdle()
            for (action in listOf("Undo", "Open the full annotation toolbar")) {
                onNode(androidx.compose.ui.test.hasContentDescription(action)).assertIsDisplayedFully(1000f, 420f)
            }
            shoot("action-strip-short", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
        }
    }

    @Test
    fun `the metronome and the tuner opened one after the other stand side by side`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        for ((w, h) in listOf(1400 to 900, 900 to 1200)) runDesktopComposeUiTest(width = w, height = h) {
            setContent {
                MaterialTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFFF4F1EA))
                    ) { ActionStrip(state) }
                }
            }
            runOnIdle { state.metronomeOpen = true }
            waitForIdle()
            runOnIdle { state.tunerOpen = true }
            waitForIdle()
            // Each panel by its title bar's move handle: the panel is the first thing round it that is panel-wide.
            val panels = onAllNodes(androidx.compose.ui.test.hasContentDescription("Move"), useUnmergedTree = true).fetchSemanticsNodes()
                .map { n -> generateSequence(n) { it.parent }.first { it.size.width > 250 && it.size.height > 100 }.boundsInRoot }
            assertEquals("two panels open", 2, panels.size)
            val (a, b) = panels
            shoot("metronome-and-tuner-${w}x$h", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
            assertFalse("${w}x$h: they overlap: $a and $b", a.overlaps(b))
            runOnIdle { state.metronomeOpen = false; state.tunerOpen = false }
            waitForIdle()
        }
    }

    @Test
    fun `an instrument added in Settings plays the parts it is set to`() {
        val root = tmp.newFolder("Music")
        // An export as the sampler app writes it: a preset beside its samples folder.
        val export = tmp.newFolder("My Euphonium")
        File(export, "samples").mkdirs()
        val rate = 44_100
        val pcm = java.io.ByteArrayOutputStream()
        repeat(rate / 2) { i -> val v = (Math.sin(2 * Math.PI * 233.08 * i / rate) * 12000).toInt(); pcm.write(v and 0xff); pcm.write((v shr 8) and 0xff) }
        val data = pcm.toByteArray()
        val wav = java.io.ByteArrayOutputStream()
        fun le(n: Int, b: Int) { for (k in 0 until b) wav.write((n shr (8 * k)) and 0xff) }
        wav.write("RIFF".toByteArray()); le(36 + data.size, 4); wav.write("WAVEfmt ".toByteArray()); le(16, 4); le(1, 2); le(1, 2)
        le(rate, 4); le(rate * 2, 4); le(2, 2); le(16, 2); wav.write("data".toByteArray()); le(data.size, 4); wav.write(data)
        File(export, "samples/Bb2.wav").writeBytes(wav.toByteArray())
        val preset = File(export, "My Euphonium.dspreset").apply {
            writeText("""<?xml version="1.0" encoding="UTF-8"?><DecentSampler minVersion="1.11.0"><groups volume="0dB">
                <group name="Main" attack="0.01" decay="0.1" sustain="1" release="0.1">
                <sample path="samples/Bb2.wav" rootNote="46" loNote="30" hiNote="70" loVel="1" hiVel="127" loopEnabled="true" loopStart="1000" loopEnd="20000" loopCrossfade="500" />
                </group></groups></DecentSampler>""")
        }
        val state = SheetsState(FakePlatform(root))
        state.readMusic = true
        com.inksheets.ui.SampledInstrumentsTesting.add(state, preset)
        runDesktopComposeUiTest(width = 900, height = 1400) {
            setContent { MaterialTheme { Surface { com.inksheets.ui.SheetsSettings(state) } } }
            onNodeWithText("Music tools").performClick()
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("My Euphonium").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Plays: nothing yet  ▾").performClick()
            onNodeWithText("     Euphonium").performClick()
            waitForIdle()
            shoot("instruments", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
        }
        assertTrue("copied into the library", File(root, ".inksheets/instruments/My Euphonium/samples/Bb2.wav").isFile)
        assertTrue("a euphonium part plays with it", com.inksheets.ui.SampledInstrumentsTesting.sampled(state, "euphonium-bc"))
        assertTrue("custom euphonium must not take over the trumpet",com.inksheets.core.sampler.SamplerLibrary.active!!.assignedTo("trumpet")==null)
        assertTrue("a trumpet part uses its recorded default", com.inksheets.ui.SampledInstrumentsTesting.sampled(state, "trumpet"))
    }

    @Test
    fun `leading shows a code to scan, and the count of followers`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        state.companion.leadPort = java.net.ServerSocket(0).use { it.localPort }
        try {
            runDesktopComposeUiTest(width = 1000, height = 800) {
                setContent { MaterialTheme { Surface { SheetsHome(state, onOpenSettings = {}) } } }
                state.companionOpen = true
                waitForIdle()
                shoot("play-together", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
                onNodeWithText("Lead").performClick(); waitForIdle(); onNodeWithText("Start leading").performClick()
                waitForIdle()
                onNodeWithText("Scan to follow Test stand").assertExists()
                onNodeWithText("Nobody following yet").assertExists()
                shoot("leading", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
            }
        } finally {
            state.companion.stopLeading()
        }
    }

    @Test
    fun `leading fits a phone's screen`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        state.companion.leadPort = java.net.ServerSocket(0).use { it.localPort }
        try {
            runDesktopComposeUiTest(width = 380, height = 760) {
                setContent { MaterialTheme { Surface { SheetsHome(state, onOpenSettings = {}) } } }
                state.companionOpen = true
                waitForIdle()
                onNodeWithText("Lead").performClick(); waitForIdle(); onNodeWithText("Start leading").performClick()
                waitForIdle()
                onNodeWithText("Scan to follow Test stand").assertExists()
                shoot("leading-phone", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
            }
        } finally {
            state.companion.stopLeading()
        }
    }

    @Test
    fun `adding music offers a download, or what is in the folder`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        runDesktopComposeUiTest(width = 1000, height = 800) {
            setContent { MaterialTheme { Surface { SheetsHome(state, onOpenSettings = {}) } } }
            onNodeWithContentDescriptionSafe("Add music")
            waitForIdle()
            onNodeWithText("A download").assertExists()
            onNodeWithText("Already in my music folder").assertExists()
            shoot("add-music", onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage())
        }
    }

    /** A node fully inside the window: a strip that scrolled would leave some half off it. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertIsDisplayedFully(width: Float, height: Float) {
        assertIsDisplayed()
        val bounds = fetchSemanticsNode().boundsInRoot
        assertTrue("$bounds is cut off", bounds.top >= 0f && bounds.bottom <= height && bounds.right <= width)
    }

    @Test
    fun `a part whose file was moved is found by name and the library corrected`() {
        val root = tmp.newFolder("Music")
        File(root, "MobileSheets").mkdirs()
        File(root, "Chester.pdf").writeText("moved up a folder")
        File(root, "Hurricane Season - Trombone 1.pdf").writeText("also moved")
        val state = SheetsState(FakePlatform(root))
        state.change {
            addSong("Chester", listOf(Part(file = "MobileSheets/Chester.pdf", instrument = "euphonium")))
            addSong("Hurricane Season", listOf(Part(file = "MobileSheets/Hurricane Season - Trombone 1.pdf")))
        }
        // Opening one finds it at once.
        val chester = state.library!!.songs.first { it.title == "Chester" }
        assertEquals(File(root, "Chester.pdf"), state.partFile(chester, chester.parts.single()))
        assertEquals("Chester.pdf", state.library!!.song(chester.id)!!.parts.single().file)
        // The background pass puts the rest right.
        assertEquals(1, state.relinkMoved())
        assertEquals("Hurricane Season - Trombone 1.pdf", state.library!!.songs.first { it.title == "Hurricane Season" }.parts.single().file)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.onNodeWithContentDescriptionSafe(label: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(label) or androidx.compose.ui.test.hasText(label)).onFirst().performClick()

    @Test
    fun `tab order and setlist order follow each other, and Home puts the set away`() {
        val root = tmp.newFolder("Music")
        listOf("A.pdf", "B.pdf", "C.pdf").forEach { File(root, it).writeText("x") }
        val state = SheetsState(FakePlatform(root))
        lateinit var setId: String
        state.change {
            val ids = listOf("Alpha", "Bravo", "Charlie").map { t -> addSong(t, listOf(Part(file = "${t.first()}.pdf"))).id }
            setId = addSetlist("Gig").id
            ids.forEach { addToSetlist(setId, it) }
        }
        state.playSetlist(setId, 1)
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), tabs)

        // Dragging Charlie's tab to the front reorders the setlist; Bravo is still the one playing.
        state.tabsMoved(listOf("C.pdf", "A.pdf", "B.pdf").map { File(root, it) })
        val titles = { state.library!!.setlist(setId)!!.entries.map { e -> state.library!!.song(e.songId)!!.title } }
        assertEquals(listOf("Charlie", "Alpha", "Bravo"), titles())
        assertEquals(setId to 2, state.playing)

        // Dragging in the list reorders the open tabs, keeping Bravo in front.
        val entries = state.library!!.setlist(setId)!!.entries
        state.reorderSetlist(setId, listOf(entries[2].id, entries[0].id, entries[1].id))
        state.setlistReordered(setId)
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), titles())
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), tabs)
        assertEquals(setId to 0, state.playing)

        // Home: the set is closed and Home opens on it.
        state.backToSetlist()
        assertTrue(closed)
        assertEquals(null, state.playing)
        assertEquals(1, state.homeTab)
        assertEquals(setId, state.setlistShown)
    }

    @Test
    fun `a setlist dragged onto a folder goes in, and dragged onto the path comes back out`() {
        val root = tmp.newFolder("Music")
        val state = SheetsState(FakePlatform(root))
        lateinit var folder: String
        lateinit var gig: String
        state.change {
            folder = addFolder("Jazz Band").id
            gig = addSetlist("Gig").id
        }
        state.homeTab = 1
        runDesktopComposeUiTest(width = 900, height = 600) {
            setContent { MaterialTheme { Surface { SheetsHome(state, onOpenSettings = {}) } } }
            waitForIdle()
            val target = onNodeWithText("Jazz Band").fetchSemanticsNode().boundsInRoot.center
            // The whole row is the handle: held a moment, then dragged.
            val row = onNodeWithText("Gig")
            val from = row.fetchSemanticsNode().boundsInRoot.center
            row.performTouchInput {
                down(center)
                advanceEventTime(250)
                moveBy(androidx.compose.ui.geometry.Offset(0f, 20f))
                moveBy(target - from - androidx.compose.ui.geometry.Offset(0f, 20f))
                up()
            }
            waitForIdle()
            assertEquals(folder, state.library!!.setlist(gig)!!.folderId)

            // Into the folder, and back out by dropping on "Setlists" at the top.
            onNodeWithText("Jazz Band").performClick()
            waitForIdle()
            val top = onAllNodesWithText("Setlists").fetchSemanticsNodes().maxBy { it.boundsInRoot.left }.boundsInRoot.center
            val inside = onNodeWithText("Gig")
            val start = inside.fetchSemanticsNode().boundsInRoot.center
            inside.performTouchInput {
                down(center)
                advanceEventTime(250)
                moveBy(androidx.compose.ui.geometry.Offset(0f, -20f))
                moveBy(top - start - androidx.compose.ui.geometry.Offset(0f, -20f))
                up()
            }
            waitForIdle()
            assertEquals(null, state.library!!.setlist(gig)!!.folderId)
        }
    }
}
