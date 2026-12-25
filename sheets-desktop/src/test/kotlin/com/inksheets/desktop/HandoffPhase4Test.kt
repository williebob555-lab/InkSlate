package com.inksheets.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import com.inksheets.core.*
import com.inksheets.desktop.review.T4
import com.inksheets.ui.*
import com.inkslate.core.Perform
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO

/** Phase 4 of the 2026-12-25 handoff, C1: what is said of a connection, and when. Real links, over this machine's own loopback. */
@OptIn(ExperimentalTestApi::class)
class HandoffPhase4Test {
    @get:Rule val tmp = TemporaryFolder()
    @After fun reset() { Perform.jumpTo = null; Perform.app = null; Perform.isOn = null }

    private class Radio(var allowed: Boolean) : MeshRadio {
        override fun ready() = allowed
        override fun start(onFrame: (ByteArray) -> Unit) = true
        override fun broadcast(frames: List<ByteArray>) {}
        override fun stop() {}
    }
    private class Platform(val root: File, val radio: Radio? = null) : SheetsPlatform {
        val prefs = hashMapOf<String, String?>("sheets_library" to root.absolutePath, "sheets_strip_collapsed" to "false")
        var asked = 0
        override val deviceId = "link-" + root.name
        override val deviceName = "Stand"
        override val startFolder = root
        override val localFolder = File(root, ".local").apply { mkdirs() }
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) {}
        override fun pageText(file: File, page: Int): String? = null
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun meshRadio(): MeshRadio? = radio
        override val permissionSettings: (() -> Unit) = { asked++ }
        override fun onMain(block: () -> Unit) { if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeAndWait(block) }
    }
    private fun ui(block: () -> Unit) = javax.swing.SwingUtilities.invokeAndWait(block)
    private fun until(what: String, test: () -> Boolean) { val end = System.currentTimeMillis() + 8_000; while (!test()) { if (System.currentTimeMillis() > end) fail(what); Thread.sleep(30) } }
    private fun ComposeUiTest.shot(name: String) = onAllNodes(isRoot()).fetchSemanticsNodes().indices.forEach { i ->
        ImageIO.write(onAllNodes(isRoot())[i].captureToImage().toAwtImage(), "png", File(File("build/handoff").apply { mkdirs() }, name + (if (i == 0) "" else "-$i") + ".png")) }

    @Test fun `C1 a search says it is looking then that nothing was found and Retry looks again`() {
        val s = SheetsState(Platform(tmp.newFolder())); s.companion.chooseTransport(ConnectionTransport.WIFI)
        runDesktopComposeUiTest(width = 390, height = 844) {
            mainClock.autoAdvance = false
            setContent { MaterialTheme { Surface { Box(Modifier.fillMaxSize()) { ConnectionsDialog(s, ConnectionPage.FOLLOW) {} } } } }
            mainClock.advanceTimeBy(100)
            onNodeWithText("Looking for leaders nearby…").assertDoesNotExist()
            onNodeWithText("Find leaders").performClick(); mainClock.advanceTimeBy(200)
            onNodeWithText("Looking for leaders nearby…").assertExists(); shot("link-searching")
            mainClock.advanceTimeBy(SEARCH_MS + 500)
            onNodeWithText("No leaders found").assertExists(); shot("link-none")
            onNodeWithText("Retry").performScrollTo().performClick(); mainClock.advanceTimeBy(200)
            onNodeWithText("Looking for leaders nearby…").assertExists()
        }
        assertNull(s.companion.following); assertFalse(s.companion.leading)
    }

    @Test fun `C1 Bluetooth refused says so and opens the permissions and Retry goes on once given`() {
        val radio = Radio(false); val p = Platform(tmp.newFolder(), radio); val s = SheetsState(p)
        s.companion.chooseTransport(ConnectionTransport.BLUETOOTH)
        runDesktopComposeUiTest(width = 390, height = 844) {
            mainClock.autoAdvance = false
            setContent { MaterialTheme { Surface { Box(Modifier.fillMaxSize()) { ConnectionsDialog(s, ConnectionPage.FOLLOW) {} } } } }
            mainClock.advanceTimeBy(200)
            onNodeWithText("Find leaders").performClick(); mainClock.advanceTimeBy(200)
            onNodeWithText("Bluetooth is not available").assertExists(); shot("link-denied")
            onNodeWithText("Open permissions").performScrollTo().performClick(); assertEquals(1, p.asked)
            radio.allowed = true
            onNodeWithText("Retry").performScrollTo().performClick(); mainClock.advanceTimeBy(300)
            onNodeWithText("Bluetooth is not available").assertDoesNotExist(); onNodeWithText("Looking for leaders nearby…").assertExists()
        }
    }

    @Test fun `C1 following is only said once the leader answers and outlives its panel and says when it is lost`() {
        val a = SheetsState(Platform(tmp.newFolder())); val b = SheetsState(Platform(tmp.newFolder()))
        a.companion.chooseTransport(ConnectionTransport.WIFI); b.companion.chooseTransport(ConnectionTransport.WIFI)
        a.companion.leadPort = T4.freePort()
        try {
            // Nobody there yet.
            ui { b.companion.followLeader(CompanionLink.Leader("Front stand", listOf("127.0.0.1"), a.companion.leadPort)) {} }
            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent { MaterialTheme { Surface { Box(Modifier.fillMaxSize()) { ConnectionsDialog(b, ConnectionPage.FOLLOW) {} } } } }
                onNodeWithText("Connecting to Front stand").assertExists(); onNodeWithText("Following Front stand").assertDoesNotExist()
                onNodeWithText("Disconnect").assertExists(); shot("link-connecting")
            }
            ui { assertTrue(a.companion.lead()) }
            ui { b.companion.followLeader(CompanionLink.Leader("Front stand", listOf("127.0.0.1"), a.companion.leadPort)) {} }
            until("connected") { b.companion.connected }
            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent { MaterialTheme { Surface { Box(Modifier.fillMaxSize()) { ConnectionsDialog(b, ConnectionPage.FOLLOW) {} } } } }
                onNodeWithText("Following Front stand").assertExists(); onNodeWithText("Leader · Connected", substring = true).assertExists(); shot("link-connected")
            }
            // The panel is gone; the session is not.
            assertTrue(b.companion.connected); assertEquals("Front stand", b.companion.following); assertTrue(a.companion.leading)
            ui { b.stripCollapsed = false; b.homeInFront = false; b.expandMusicCategory(ShelfWidget.DEVICES) }
            runDesktopComposeUiTest(width = 800, height = 700) {
                setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { ActionStrip(b) } } }
                onNodeWithText("Front stand").reveal().assertIsDisplayed(); onNodeWithText("Leader · Connected").assertIsDisplayed(); shot("link-dock")
            }
            ui { a.companion.stopLeading() }
            until("lost") { !b.companion.connected }
            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent { MaterialTheme { Surface { Box(Modifier.fillMaxSize()) { ConnectionsDialog(b, ConnectionPage.FOLLOW) {} } } } }
                onNodeWithText("Disconnected from Front stand").assertExists(); shot("link-lost")
                onNodeWithText("Disconnect").performScrollTo().performClick(); waitForIdle(); assertNull(b.companion.following)
            }
        } finally { ui { a.companion.stopLeading(); b.companion.stopFollowing() } }
    }

    @Test fun `C1 a remote that is not answered says so with Retry and Disconnect`() {
        val s = SheetsState(Platform(tmp.newFolder())); s.remote.chooseTransport(ConnectionTransport.WIFI)
        try {
            for ((w, h) in listOf(390 to 844, 640 to 360)) {
                ui { s.remote.connect(RemoteLink.Target("Tablet", listOf("127.0.0.1"), T4.freePort(), "ABCDEF")) }
                runDesktopComposeUiTest(width = w, height = h) {
                    mainClock.autoAdvance = false
                    setContent { MaterialTheme { Surface { Box(Modifier.fillMaxSize()) { RemoteScreen(s) {} } } } }
                    mainClock.advanceTimeBy(300)
                    onNodeWithText("Connecting to Tablet").assertExists()
                    mainClock.advanceTimeBy(SEARCH_MS + 500)
                    onNodeWithText("Tablet has not answered").assertExists(); shot("remote-lost-$w")
                    onNodeWithText("Controlling", substring = true).assertDoesNotExist()
                    onAllNodesWithText("Disconnect").onFirst().performClick(); mainClock.advanceTimeBy(300)
                    assertNull(s.remote.target)
                }
            }
        } finally { ui { s.remote.disconnect() } }
    }

    @Test fun `C1 opening the dock's connections looks for nothing and changes no role`() {
        val s = SheetsState(Platform(tmp.newFolder(), Radio(true)))
        s.homeInFront = false; s.stripCollapsed = false
        runDesktopComposeUiTest(width = 390, height = 844) {
            setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { ActionStrip(s) } } }
            runOnIdle { s.expandMusicCategory(ShelfWidget.DEVICES) }; waitForIdle()
            onNodeWithText("Lead").assertIsDisplayed()
            assertNull("no radio started", s.companion.meshStatus); assertFalse(s.companion.leading); assertNull(s.companion.following); assertFalse(s.remote.hosting)
        }
    }
}
