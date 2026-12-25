package com.inksheets.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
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

/** Phase 6 of the 2026-12-25 handoff: the hard cases, in both themes, at five sizes and two sizes of text. */
@OptIn(ExperimentalTestApi::class)
class HandoffPhase6Test {
    @get:Rule val tmp = TemporaryFolder()
    private val longPart = "Second Euphonium and Baritone, treble clef, divisi with solo cues"

    private class Platform(val root: File) : SheetsPlatform {
        val prefs = hashMapOf<String, String?>("sheets_library" to root.absolutePath, "sheets_strip_collapsed" to "false")
        override val deviceId = "phase-6"
        override val deviceName = "Stand"
        override val startFolder = root
        override val localFolder = File(root, ".local").apply { mkdirs() }
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) {}
        override fun pageText(file: File, page: Int): String? = null
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun onMain(block: () -> Unit) { if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeAndWait(block) }
    }
    @After fun reset() { Perform.isOn = null; Perform.jumpTo = null; Perform.app = null }

    private fun setup(): SheetsState {
        val p = Platform(tmp.newFolder()); val s = SheetsState(p)
        for (n in listOf("long.pdf", "tuba.pdf")) File(p.root, n).writeText("fixture $n")
        s.change {
            addSong("A very long title for a movement of a suite, arranged for wind ensemble", listOf(Part(file = "long.pdf", label = longPart), Part(file = "tuba.pdf", instrument = "tuba")))
            addSong("Lost piece", listOf(Part(file = "gone.pdf", instrument = "euphonium")))
            addFolder("Wind Ensemble", null)
        }
        s.current = s.library!!.songs.first { it.parts.size == 2 }
        s.currentPath = File(p.root, "long.pdf").absolutePath; s.pageShown = 0 to 3
        return s
    }
    private fun ComposeUiTest.shot(name: String) = onAllNodes(isRoot()).fetchSemanticsNodes().indices.forEach { i ->
        ImageIO.write(onAllNodes(isRoot())[i].captureToImage().toAwtImage(), "png", File(File("build/handoff").apply { mkdirs() }, name + (if (i == 0) "" else "-$i") + ".png")) }

    @Test fun `hard cases hold in both themes at every size and size of text`() {
        val problems = ArrayList<String>()
        for ((size, w, h) in listOf(Triple("phone", 390, 844), Triple("phone-small", 360, 640), Triple("phone-land", 844, 390), Triple("tablet", 800, 1280), Triple("desktop", 1280, 800)))
            for (dark in listOf(false, true)) for (scale in listOf(1f, 1.5f)) {
                val at = "$size-${if (dark) "dark" else "light"}-${if (scale > 1) "large" else "normal"}"
                fun scene(name: String, content: @androidx.compose.runtime.Composable (SheetsState) -> Unit, act: ComposeUiTest.(SheetsState) -> Unit = {}) {
                    val s = setup()
                    try { runDesktopComposeUiTest(width = w, height = h) {
                        setContent { MaterialTheme(if (dark) darkColorScheme() else lightColorScheme(), typography = if (dark) wideType else Typography()) { CompositionLocalProvider(LocalDensity provides Density(1f, scale)) { Surface(Modifier.fillMaxSize()) { content(s) } } } }
                        waitForIdle(); act(s); waitForIdle()
                        shot("hard-$at-$name")
                        problems += UiAudit.check(this, at, "hard-$name", w, h, shoot = false)
                            // Names made to be too long are meant to end in dots; everything else is to be whole.
                            .filterNot { p -> p.startsWith("TRUNCATED") && ("Second Euph" in p || "A very long" in p) }
                            // Behind the message the list is only seen: its heading slides over its rows as always.
                            .filterNot { p -> name == "missing" && "'Lost piece" in p }.map { "$at $name: $it" }
                    } } finally { javax.swing.SwingUtilities.invokeAndWait { s.companion.stopFollowing() } }
                }
                val dock: @androidx.compose.runtime.Composable (SheetsState) -> Unit = { s -> s.homeInFront = false; s.stripCollapsed = false; Box(Modifier.fillMaxSize()) { ActionStrip(s) } }
                scene("dock", dock) { onNodeWithContentDescription("Part: $longPart").assertIsDisplayed(); if (scale > 1f) onNodeWithText("Part").assertExists() }
                scene("recording", dock) { s -> runOnIdle { s.expandMusicCategory(ShelfWidget.RECORDING) }; waitForIdle()
                    val b = onNodeWithText("Pair a recording").fetchSemanticsNode().boundsInRoot
                    assertTrue("$at: Pair a recording is squeezed: $b", b.width >= 90f * scale) }
                scene("parts", dock) { s -> runOnIdle { s.expandMusicCategory(ShelfWidget.PARTS) } }
                scene("home", { s -> SheetsHome(s, {}) })
                scene("missing", { s -> SheetsHome(s, {}) }) { onAllNodesWithText("Lost piece").onFirst().performScrollTo().performClick(); waitForIdle(); onAllNodesWithText("gone.pdf", substring = true).onFirst().assertExists() }
                scene("disconnected", { s -> ConnectionsDialog(s, ConnectionPage.FOLLOW) {} }) { s ->
                    // Nobody answers there: said to be connecting, never connected.
                    runOnIdle { s.companion.chooseTransport(ConnectionTransport.WIFI); s.companion.followLeader(CompanionLink.Leader("Front stand", listOf("127.0.0.1"), 9)) {} }
                    waitForIdle(); onNodeWithText("Following Front stand").assertDoesNotExist(); onNodeWithText("Disconnect").assertExists() }
            }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
