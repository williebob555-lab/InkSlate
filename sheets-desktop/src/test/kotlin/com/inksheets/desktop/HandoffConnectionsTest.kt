package com.inksheets.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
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

/** Phase 4 of the 2026-12-25 handoff, C2: the approved Connections layout, one page for each thing to connect. Links over loopback. */
@OptIn(ExperimentalTestApi::class)
class HandoffConnectionsTest {
    @get:Rule val tmp = TemporaryFolder()
    @After fun reset() { Perform.jumpTo = null; Perform.app = null; Perform.isOn = null }

    private class Radio : MeshRadio {
        var started = 0
        override fun ready() = true
        override fun start(onFrame: (ByteArray) -> Unit): Boolean { started++; return true }
        override fun broadcast(frames: List<ByteArray>) {}
        override fun stop() {}
    }
    private class Platform(root: File, val radio: Radio, compact: Boolean, val name: String) : SheetsPlatform {
        val prefs = hashMapOf<String, String?>("sheets_library" to root.absolutePath, "sheets_strip_collapsed" to "false", "sheets_compact_dock" to compact.toString())
        var shelf = 0f
        override val deviceId = "c2-" + root.name
        override val deviceName = name
        override val startFolder = root
        override val localFolder = File(root, ".local").apply { mkdirs() }
        override fun pref(key: String) = prefs[key]
        override fun setPref(key: String, value: String?) { if (value == null) prefs.remove(key) else prefs[key] = value }
        override fun openPart(song: Song, part: Part, file: File) {}
        override fun pageText(file: File, page: Int): String? = null
        override val audioOut: AudioOut? = null
        override val microphone: Microphone? = null
        override fun meshRadio(): MeshRadio = radio
        override fun setMusicShelfHeight(dp: Float) { shelf = dp }
        override fun onMain(block: () -> Unit) { if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeAndWait(block) }
    }
    private val radio = Radio()
    private fun stand(name: String = "Stand", compact: Boolean = true): SheetsState {
        val s = SheetsState(Platform(tmp.newFolder(), radio, compact, name))
        s.companion.leadPort = T4.freePort(); s.homeInFront = false; s.stripCollapsed = false
        return s
    }
    private fun ui(block: () -> Unit) = javax.swing.SwingUtilities.invokeAndWait(block)
    private fun until(what: String, test: () -> Boolean) { val end = System.currentTimeMillis() + 8_000; while (!test()) { if (System.currentTimeMillis() > end) fail(what); Thread.sleep(30) } }
    private fun ComposeUiTest.shot(name: String) = ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(File("build/handoff").apply { mkdirs() }, "$name.png"))
    private fun ComposeUiTest.dock(s: SheetsState) { setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { ActionStrip(s) } } }; runOnIdle { s.expandMusicCategory(ShelfWidget.DEVICES) }; waitForIdle() }
    private fun ComposeUiTest.tile(page: ConnectionPage) = onNodeWithContentDescription(page.label + ". ", substring = true)
    private fun assertUntouched(s: SheetsState) {
        assertEquals("no radio started", 0, radio.started); assertNull(s.companion.meshStatus)
        assertFalse(s.companion.leading); assertNull(s.companion.following); assertFalse(s.remote.hosting); assertNull(s.remote.target)
    }

    @Test fun `the dock groups the six connections without growing and each opens its own page and comes back`() {
        for ((w, h) in listOf(390 to 844, 800 to 1280, 1280 to 800, 844 to 390)) {
            val s = stand(); val p = s.platform as Platform; radio.started = 0
            runDesktopComposeUiTest(width = w, height = h) {
                setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { ActionStrip(s) } } }; waitForIdle()
                val rest = p.shelf
                runOnIdle { s.expandMusicCategory(ShelfWidget.DEVICES) }; waitForIdle()
                assertEquals("$w: the row is no taller", rest, p.shelf, .01f)
                for (g in ConnectionGroup.entries) onNodeWithText(g.label).reveal().assertIsDisplayed()
                shot("c2-dock-$w")
                for (page in ConnectionPage.entries) {
                    tile(page).reveal().assertIsDisplayed().performClick(); waitForIdle()
                    onNodeWithTag("connection-page-${page.id}").assertExists()
                    assertUntouched(s)
                    // The arrow leads to all of them, Close to the dock.
                    onNodeWithContentDescription("All connections").performClick(); waitForIdle()
                    onNodeWithTag("all-connections").assertExists()
                    onNodeWithTag("connection-${page.id}").performScrollTo().performClick(); waitForIdle()
                    onNodeWithTag("connection-page-${page.id}").assertExists()
                    onNodeWithContentDescription("Close").performClick(); waitForIdle()
                    assertNull(s.musicCategoryPage); assertEquals(ShelfWidget.DEVICES, s.expandedMusicCategory)
                }
                onNodeWithText("All connections").let { if (it.isThere()) it.reveal().performClick() else onNodeWithContentDescription("All connections").performClick() }; waitForIdle()
                for (page in ConnectionPage.entries) onNodeWithTag("connection-${page.id}").performScrollTo().assertIsDisplayed()
                onNodeWithTag("connection-lead").performScrollTo(); waitForIdle(); shot("c2-all-$w")
            }
            assertUntouched(s)
        }
    }
    private fun SemanticsNodeInteraction.isThere() = runCatching { assertExists() }.isSuccess

    @Test fun `Escape closes a page and gives the keyboard back to its tile`() {
        val s = stand()
        runDesktopComposeUiTest(width = 800, height = 1280) {
            dock(s)
            tile(ConnectionPage.FOLLOW).performClick(); waitForIdle()
            onNodeWithTag("connection-page-follow").assertExists()
            onAllNodes(isRoot())[0].performKeyInput { pressKey(Key.Escape) }; waitForIdle()
            assertNull(s.musicCategoryPage); assertEquals(ShelfWidget.DEVICES, s.expandedMusicCategory)
            tile(ConnectionPage.FOLLOW).assertIsFocused()
        }
    }

    @Test fun `nothing is searched for until Find is pressed and leaving the page ends the search`() {
        val s = stand(); s.companion.chooseTransport(ConnectionTransport.BLUETOOTH)
        runDesktopComposeUiTest(width = 390, height = 844) {
            mainClock.autoAdvance = false
            setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { ActionStrip(s) } } }; mainClock.advanceTimeBy(300)
            runOnIdle { s.expandMusicCategory(ShelfWidget.DEVICES, ConnectionPage.FOLLOW.id) }; mainClock.advanceTimeBy(300)
            assertEquals(0, radio.started); shot("c2-follow-idle")
            onNodeWithText("Find leaders").performClick(); mainClock.advanceTimeBy(300)
            onNodeWithText("Looking for leaders nearby…").assertExists(); assertTrue(radio.started > 0); shot("c2-follow-looking")
            mainClock.advanceTimeBy(SEARCH_MS + 500); onNodeWithText("No leaders found").assertExists()
            runOnIdle { s.musicCategoryPage = null }; mainClock.advanceTimeBy(300)
            assertNull("the search is over", s.companion.meshStatus)
            runOnIdle { s.musicCategoryPage = ConnectionPage.CONTROL.id }; mainClock.advanceTimeBy(300)
            onNodeWithText("Find devices").assertExists()
            runOnIdle { s.remote.chooseTransport(ConnectionTransport.WIFI) }; mainClock.advanceTimeBy(100)
            onNodeWithText("Find devices").performClick(); mainClock.advanceTimeBy(300)
            onNode(hasText("Looking for devices on this Wi-Fi…") or hasText("Could not search this network")).assertExists()
            assertNull(s.remote.target); assertFalse(s.remote.hosting)
        }
    }

    @Test fun `leading and following keep going when their pages close and the group's Options opens the same page`() {
        val a = stand("Front stand"); val b = stand("Second stand")
        a.companion.chooseTransport(ConnectionTransport.WIFI); b.companion.chooseTransport(ConnectionTransport.WIFI)
        try {
            runDesktopComposeUiTest(width = 390, height = 844) {
                dock(a)
                tile(ConnectionPage.LEAD).performClick(); waitForIdle()
                onNodeWithText("Start leading").performClick(); waitForIdle()
                assertTrue(a.companion.leading); onNodeWithText("Leading").assertExists(); onNodeWithText("0 connected").assertExists()
                onNodeWithContentDescription("Close").performClick(); waitForIdle()
                assertTrue("closing keeps the group", a.companion.leading)
                onNodeWithContentDescription("Lead. Leading, 0 connected").reveal().assertIsSelected()
            }
            ui { b.companion.followLeader(CompanionLink.Leader("Front stand", listOf("127.0.0.1"), a.companion.leadPort)) {} }
            until("followed") { b.companion.connected && a.companion.followers == 1 }
            runDesktopComposeUiTest(width = 390, height = 844) {
                dock(a)
                tile(ConnectionPage.LEAD).performClick(); waitForIdle()
                onNodeWithText("1 connected").assertExists(); onNodeWithText("Second stand").performScrollTo().assertIsDisplayed()
                onNodeWithText("Player · Wi-Fi", substring = true).assertExists(); shot("c2-leading")
                onNodeWithText("Message").performScrollTo().performClick(); waitForIdle()
                onNodeWithText("Send message").performScrollTo().assertIsDisplayed()
                onNodeWithContentDescription("Back to category").performClick(); waitForIdle()
                onNodeWithTag("connection-page-lead").assertExists()
                // From the Group category: the same page, and closing it is back at the group.
                runOnIdle { a.expandMusicCategory(ShelfWidget.SESSION) }; waitForIdle()
                onNodeWithContentDescription("Group options").reveal().performClick(); waitForIdle()
                onNodeWithTag("connection-page-lead").assertExists(); onNodeWithText("1 connected").assertExists()
                onNodeWithContentDescription("Close").performClick(); waitForIdle()
                assertEquals(ShelfWidget.SESSION, a.expandedMusicCategory); assertNull(a.musicCategoryPage)
                assertTrue(a.companion.leading); assertTrue(b.companion.connected)
            }
            runDesktopComposeUiTest(width = 390, height = 844) {
                dock(b)
                tile(ConnectionPage.FOLLOW).assertIsSelected().performClick(); waitForIdle()
                onNodeWithText("Following Front stand").assertExists(); onNodeWithText("Return to leader").assertExists(); shot("c2-following")
                onNodeWithContentDescription("All connections").performClick(); waitForIdle()
                onNodeWithText("Following Front stand").assertExists(); assertTrue(b.companion.connected)
                // Leading instead says first what it leaves.
                onNodeWithTag("connection-lead").performScrollTo().performClick(); waitForIdle()
                onNodeWithText("Starting to lead leaves Front stand.", substring = true).assertExists(); assertEquals("Front stand", b.companion.following)
                // The group left from its own category: Connections is what is behind it.
                runOnIdle { b.expandMusicCategory(ShelfWidget.SESSION, ConnectionPage.FOLLOW.id) }; waitForIdle()
                onNodeWithText("Disconnect").performScrollTo().performClick(); waitForIdle(); assertNull(b.companion.following)
                onNodeWithText("Rejoin Front stand").assertExists()
                onNodeWithContentDescription("Close").performClick(); waitForIdle(); assertEquals(ShelfWidget.DEVICES, b.expandedMusicCategory)
            }
        } finally { ui { b.companion.stopFollowing(); a.companion.stopLeading() } }
    }

    @Test fun `the two directions of a remote are two pages and each keeps its link`() {
        val host = stand("Music tablet"); val phone = stand("Phone")
        RemoteControl.port = T4.freePort(); host.remote.chooseTransport(ConnectionTransport.WIFI); phone.remote.chooseTransport(ConnectionTransport.WIFI)
        try {
            runDesktopComposeUiTest(width = 800, height = 1280) {
                dock(host)
                tile(ConnectionPage.RECEIVE).performClick(); waitForIdle()
                onNodeWithText("Let a remote in").performClick(); waitForIdle(); assertTrue(host.remote.hosting)
                onNodeWithText("Ready for a remote").assertExists(); shot("c2-receive")
                onNodeWithContentDescription("Close").performClick(); waitForIdle(); assertTrue(host.remote.hosting)
                tile(ConnectionPage.RECEIVE).reveal().assertIsSelected(); tile(ConnectionPage.CONTROL).assert(isSelected().not())
            }
            ui { phone.remote.connect(RemoteLink.Target("Music tablet", listOf("127.0.0.1"), RemoteControl.port, host.remote.key)) }
            until("controls it") { phone.remote.connected && host.remote.remotes == 1 }
            runDesktopComposeUiTest(width = 390, height = 844) {
                dock(phone)
                tile(ConnectionPage.CONTROL).reveal().assertIsSelected(); tile(ConnectionPage.RECEIVE).reveal().assert(isSelected().not())
                tile(ConnectionPage.CONTROL).reveal().performClick(); waitForIdle()
                onNodeWithText("Controlling Music tablet").assertExists(); assertFalse("the buttons open when asked for", phone.remote.remoteOpen)
                onNodeWithText("Open the remote").performScrollTo().performClick(); waitForIdle(); assertTrue(phone.remote.remoteOpen)
                runOnIdle { phone.remote.remoteOpen = false }; waitForIdle(); assertTrue(phone.remote.connected)
            }
            runDesktopComposeUiTest(width = 800, height = 1280) {
                dock(host)
                runOnIdle { host.musicCategoryPage = ConnectionPage.ALL }; waitForIdle()
                onNodeWithText("Phone controls this device").assertExists()
                onNodeWithTag("connection-receive").performScrollTo().performClick(); waitForIdle()
                onNodeWithText("Phone").performScrollTo().assertIsDisplayed()
            }
            ui { host.remote.stopHosting() }
            until("lost") { !phone.remote.connected }
            runDesktopComposeUiTest(width = 390, height = 844) {
                dock(phone); runOnIdle { phone.musicCategoryPage = ConnectionPage.CONTROL.id }; waitForIdle()
                onNodeWithText("Disconnected from Music tablet").assertExists()
                onNodeWithText("Disconnect").performScrollTo().performClick(); waitForIdle(); assertNull(phone.remote.target)
                onNodeWithText("Rejoin Music tablet").assertExists()
            }
        } finally { ui { phone.remote.disconnect(); host.remote.stopHosting() } }
    }

    @Test fun `the detailed dock and Home open the same pages`() {
        val s = stand(compact = false)
        runDesktopComposeUiTest(width = 800, height = 1280) {
            dock(s); onNodeWithTag("all-connections").assertExists()
            onNodeWithTag("connection-watch").performScrollTo().performClick(); waitForIdle(); onNodeWithTag("connection-page-watch").assertExists()
            onNodeWithContentDescription("All connections").performClick(); waitForIdle(); onNodeWithTag("all-connections").assertExists()
        }
        val home = stand(); home.homeInFront = true
        for ((w, h) in listOf(390 to 844, 1280 to 800)) runDesktopComposeUiTest(width = w, height = h) {
            setContent { MaterialTheme { Surface { SheetsHome(home, {}) } } }
            runOnIdle { home.companionOpen = true }; waitForIdle()
            onNodeWithTag("all-connections").assertExists(); shot("c2-home-$w")
            for (page in ConnectionPage.entries) {
                onNodeWithTag("connection-${page.id}").performScrollTo().performClick(); waitForIdle()
                onNodeWithTag("connection-page-${page.id}").assertExists()
                onNode(hasText("All connections") or hasContentDescription("Back to library")).performClick(); waitForIdle()
                onNodeWithTag("all-connections").assertExists()
            }
            runOnIdle { home.companionOpen = false }; waitForIdle()
        }
        assertUntouched(home)
    }

    @Test fun `the layout holds at every size in both themes and with large text`() {
        val problems = ArrayList<String>()
        for ((size, w, h) in UiAudit.SIZES) for (compact in listOf(true, false)) for ((dark, scale) in listOf(false to 1f, true to 1.5f)) {
            val s = stand(compact = compact)
            val at = "$size-${if (compact) "row" else "detailed"}-${if (dark) "dark" else "light"}-${if (scale > 1) "large" else "normal"}"
            runDesktopComposeUiTest(width = w, height = h) {
                setContent { MaterialTheme(if (dark) darkColorScheme() else lightColorScheme(), typography = if (dark) wideType else Typography()) { CompositionLocalProvider(LocalDensity provides Density(1f, scale)) { Surface(Modifier.fillMaxSize()) { Box { ActionStrip(s) } } } } }
                for (page in listOf(null, ConnectionPage.ALL) + ConnectionPage.entries.map { it.id }) {
                    runOnIdle { s.expandMusicCategory(ShelfWidget.DEVICES, page) }; waitForIdle()
                    if (!dark && compact && size in listOf("phone", "phone-land", "tablet")) shot("c2-$at-${page ?: "row"}")
                    problems += UiAudit.check(this, at, "c2-${page ?: "row"}", w, h, shoot = false).map { "$at ${page ?: "row"}: $it" }
                }
            }
        }
        assertTrue(problems.size.toString() + "\n" + problems.distinctBy { it.substringAfter(": ").take(60) }.joinToString("\n"), problems.isEmpty())
    }
}
