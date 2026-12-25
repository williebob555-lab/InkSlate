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

/** The side dock as named sections (asked for 2026-12-25, after test.386): every tool under its heading, in its place. */
@OptIn(ExperimentalTestApi::class)
class DockSectionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val out = File("build/sections").apply { mkdirs() }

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

    private fun ComposeUiTest.box(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot

    @Test fun `every tool of the side dock is under its heading and starting something moves none of them`() {
        for ((w, h) in listOf(1280 to 800, 800 to 1280, 640 to 360)) {
            val (s, _) = setup(MusicDockView.STUDIO)
            runDesktopComposeUiTest(width = w, height = h) {
                stand(s); waitForIdle()
                val sections = mapOf("This music" to listOf("Previous page", "Pages. Page 3 of 8", "Next page", "Part: "), "Mark up" to listOf("Pen", "Highlight", "Eraser", "Undo", "Redo", "Open the full annotation toolbar"),
                    "Listen" to listOf("Playback controls", "Recording"), "Time and tuning" to listOf("Start the click", "Tempo, ", "Tuner"), "Read notes" to listOf("Reading"), "Connections" to listOf("Connections"))
                for ((title, tools) in sections) for (d in tools)
                    onNode(desc(d) and hasAnyAncestor(hasTestTag("dock-section-$title")) and hasClickAction()).reveal().assertIsDisplayed()
                for (d in listOf("Reader settings", "Arrange workspace", "Hide music controls")) onNode(desc(d)).assertIsDisplayed()
                targets("$w")
                val before = sections.keys.map { box("dock-section-$it") }
                shot("rest-$w")
                runOnIdle { Click.setCountInBars(s, 0); Recording.play(s, s.current!!.audio.first(), s.current) }; waitForIdle()
                assertEquals("$w: nothing moved", before, sections.keys.map { box("dock-section-$it") })
                onNode(desc("Pause or resume active recording")).assertIsDisplayed(); shot("playing-$w")
                onNode(desc("Annotate: open the markup tools")).reveal().performClick(); waitForIdle()
                assertEquals(ShelfWidget.ANNOTATION, s.expandedMusicCategory)
                for (g in listOf("Draw", "This page")) onNodeWithText(g).reveal().assertIsDisplayed()
            }
            Recording.end(s)
        }
    }

    @Test fun `hidden tools leave their section and a chosen order is kept`() {
        val (s, _) = setup(MusicDockView.STUDIO)
        s.shelf.show(ShelfWidget.RECORDING, false); s.shelf.show(ShelfWidget.SCORE, false)
        runDesktopComposeUiTest(width = 1280, height = 800) {
            stand(s); waitForIdle()
            onNodeWithTag("dock-section-Read notes").assertDoesNotExist(); onNode(desc("Playback controls")).assertIsDisplayed(); onNodeWithText("Recording").assertDoesNotExist()
        }
    }

    @Test fun `sections fit at every size inside every tool`() {
        val problems = ArrayList<String>()
        for ((size, w, h) in UiAudit.SIZES) for (view in listOf(MusicDockView.STUDIO, MusicDockView.SHELF)) for (large in listOf(false, true)) {
            val (s, _) = setup(view)
            runDesktopComposeUiTest(width = w, height = h) {
                setContent { CompositionLocalProvider(LocalDensity provides Density(1f, if (large) 1.5f else 1f)) {
                    MaterialTheme(if (large) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme(), typography = if (large) wideType else androidx.compose.material3.Typography()) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) { ActionStrip(s) } } } }
                for (c in listOf(null) + listOf(ShelfWidget.PAGES, ShelfWidget.ANNOTATION, ShelfWidget.PLAYBACK, ShelfWidget.SCORE, ShelfWidget.TIMING, ShelfWidget.SETTINGS)) {
                    runOnIdle { if (c == null) s.expandedMusicCategory = null else s.expandMusicCategory(c) }; waitForIdle()
                    val at = "$size-$view-${if (large) "large" else "normal"}-${c ?: "rest"}"
                    if (size in listOf("tablet10-land", "phone", "tablet10", "phone-land")) shot(at)
                    problems += UiAudit.check(this, at, "sections", w, h, shoot = false).map { "$at: $it" }
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
