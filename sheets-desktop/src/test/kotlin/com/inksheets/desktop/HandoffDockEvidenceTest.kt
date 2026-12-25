package com.inksheets.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import com.inkslate.core.*
import com.inkslate.desktop.*
import com.inksheets.ui.*
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * D1, in the whole app: a page zoomed and scrolled, with a pen mark on it, and every music category
 * opened over it one after another. Where the page and the mark are is read off the picture itself,
 * so this says the same thing of any version of the dock it is run against. Written to
 * build/handoff/dock.csv, with pictures beside it.
 */
@OptIn(ExperimentalTestApi::class)
class HandoffDockEvidenceTest {
    @get:Rule val tmp = TemporaryFolder()
    /** Older docks are only measured: this is how the "before" figures are taken. */
    private val measuringOnly = runCatching { Class.forName("com.inksheets.ui.DockStripsKt") }.isFailure
    private val out = File("build/handoff").apply { mkdirs() }

    @After fun reset() {
        ScoreTools.open = false
        AppFlavor.home = null; AppFlavor.paneOverlay = null; AppFlavor.settingsSection = null
        AppFlavor.onHomeShown = null; AppFlavor.onHome = null
        AppFlavor.musicView = false; AppFlavor.alwaysFullscreen = false; AppFlavor.fingerPans = false
        AppFlavor.musicShelfDp = 0f; AppFlavor.musicLaneDp = 0f; AppFlavor.studioRailDp = 0f
        Overlays.studioOut = androidx.compose.ui.unit.Dp(0f)
        Perform.isOn = null; Perform.workspace = null; Perform.document = null
    }

    private fun DesktopComposeUiTest.settle(frames: Int = 20) = repeat(frames) { mainClock.advanceTimeBy(16); Thread.sleep(4) }

    private fun score(file: File) = PDDocument().use { doc ->
        repeat(3) {
            val page = PDPage(); doc.addPage(page)
            PDPageContentStream(doc, page).use { c ->
                for (staff in 0..8) for (line in 0..4) { val y = 700f - staff * 72 - line * 6; c.moveTo(50f, y); c.lineTo(560f, y); c.stroke() }
                c.setNonStrokingColor(java.awt.Color(255, 0, 255)); c.addRect(290f, 420f, 40f, 40f); c.fill()
            }
        }
        doc.save(file)
    }

    /** The box round every pixel of one unmistakable colour. */
    private fun find(image: BufferedImage, test: (Int, Int, Int) -> Boolean): List<Int>? {
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val p = image.getRGB(x, y)
            if (test(p shr 16 and 255, p shr 8 and 255, p and 255)) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
        }
        return if (r < 0) null else listOf(l, t, r, b)
    }

    private fun run(name: String, w: Int, h: Int, dark: Boolean, rows: MutableList<String>) {
        val label = "$name-${if (dark) "dark" else "light"}"
        val root = tmp.newFolder(label)
        val pdf = File(root, "Nocturne - Euphonium.pdf")
        score(pdf)
        DesktopSheetsPlatform {}.embedMarks(pdf, InkDocument.create(pdf.name, "pdf", 3, pdf.length(), "").copy(pages = mapOf("0" to listOf(
            Stroke("test:1", Stroke.Kind.LINE, 0xFF00C8FF.toInt(), 6f, listOf(InkPoint(250f, 300f, 1f), InkPoint(370f, 300f, 1f)))))))
        val sheets = installInkSheets { p ->
            p.setPref("sheets_library", root.absolutePath); p.setPref("sheets_strip_collapsed", "false")
            p.setPref("sheets_read_music", "true"); p.setPref("sheets_background_reading", "false"); p.setPref("sheets_shelf_hidden", null)
            p.setPref("sheets_compact_dock", null); p.setPref("sheets_dock_view", null)
        }
        val home = AppFlavor.home!!
        var openFile: ((File) -> Unit)? = null
        AppFlavor.home = { open, settings -> openFile = open; home(open, settings) }
        runDesktopComposeUiTest(width = w, height = h) {
            mainClock.autoAdvance = false
            setContent { InkSlateTheme(darkTheme = dark) { AppRoot(Shortcuts(), NavigationHooks()) } }
            settle(35)
            runOnIdle { openFile!!(pdf) }
            val until = System.currentTimeMillis() + 20_000
            while (sheets().pageShown.second == 0 && System.currentTimeMillis() < until) settle(5)
            settle(60)
            val s = sheets()
            fun picture() = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
            fun shot(scene: String) = ImageIO.write(picture(), "png", File(out, "dock-$label-$scene.png"))
            fun row(scene: String): Pair<List<Int>?, List<Int>?> {
                val image = picture()
                val mark = find(image) { r, g, b -> r > 230 && g < 40 && b > 230 }
                val ink = find(image) { r, g, b -> r < 30 && g in 180..215 && b > 235 }
                rows += listOf(label, "${w}x$h", scene, AppFlavor.musicShelfDp, AppFlavor.studioRailDp,
                    (w - AppFlavor.studioRailDp) * (h - AppFlavor.musicShelfDp), mark?.joinToString(" "), ink?.joinToString(" ")).joinToString(",")
                return mark to ink
            }
            shot("rest"); row("rest, fitted")
            // Zoomed in, and scrolled to somewhere that is neither end.
            runOnIdle { Perform.run(PerformAction.PEN); Perform.viewBy?.invoke(0f, 0f, 1.4f, .5f, .45f); Perform.viewBy?.invoke(-.05f, -.08f, 1f, .5f, .5f) }
            settle(40)
            val pen = Perform.on(PerformAction.PEN)
            val strokes = Perform.inkOf?.invoke(pdf.absolutePath)?.totalStrokes
            val shelf = AppFlavor.musicShelfDp; val rail = AppFlavor.studioRailDp
            val (mark, ink) = row("zoomed, scrolled")
            shot("zoomed")
            assertNotNull("$label: the landmark can be seen", mark)
            assertNotNull("$label: the pen mark can be seen", ink)
            val steps = listOf(ShelfWidget.TIMING, ShelfWidget.RECORDING, ShelfWidget.SCORE, ShelfWidget.PLAYBACK, ShelfWidget.PAGES,
                ShelfWidget.PARTS, ShelfWidget.ANNOTATION, ShelfWidget.DEVICES, ShelfWidget.SETTINGS)
            fun check(scene: String) {
                settle(25)
                val (m, i) = row(scene)
                shot(scene.replace(' ', '-').lowercase())
                if (measuringOnly) return
                assertEquals("$label $scene: the dock's edge", shelf, AppFlavor.musicShelfDp, 1f)
                assertEquals("$label $scene: the rail's edge", rail, AppFlavor.studioRailDp, 1f)
                for ((was, now) in listOf(mark to m, ink to i)) was!!.zip(now ?: error("$label $scene: out of sight")).forEach { (a, b) -> assertTrue("$label $scene: moved from $was to $now", kotlin.math.abs(a - b) <= 1) }
                assertEquals("$label $scene: page", 0, s.pageShown.first)
                assertEquals("$label $scene: pen", pen, Perform.on(PerformAction.PEN))
                assertEquals("$label $scene: ink", strokes, Perform.inkOf?.invoke(pdf.absolutePath)?.totalStrokes)
            }
            for (c in steps) { runOnIdle { s.expandMusicCategory(c) }; check(c.name) }
            if (!measuringOnly) { runOnIdle { s.expandMusicCategory(ShelfWidget.TIMING, "tuner") }; check("TUNER") }
            runOnIdle { s.expandedMusicCategory = null }; check("back at rest")
            if (!measuringOnly) { runOnIdle { s.moreReaderTools = true }; check("MORE"); runOnIdle { s.moreReaderTools = false } }
        }
        reset()
    }

    @Test fun `every category replaces the dock without moving the music`() {
        val rows = mutableListOf("case,window,scene,shelf dp,rail dp,score area dp2,landmark px,pen mark px")
        try {
            for ((name, w, h) in listOf(Triple("phone", 390, 844), Triple("phone-small", 360, 640), Triple("phone-land", 844, 390), Triple("tablet", 800, 1280), Triple("desktop", 1280, 800)))
                for (dark in listOf(false, true)) run(name, w, h, dark, rows)
        } finally { File(out, "dock.csv").writeText(rows.joinToString("\n")) }
    }
}
