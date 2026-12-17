package com.inkslate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.inkslate.editor.ToolPanel
import com.inkslate.ui.editor.ToolBar
import com.inkslate.ui.editor.ToolBarActions
import com.inkslate.ui.editor.ToolState
import com.inkslate.ui.theme.InkSlateTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Photographs the real Android toolbar, which the desktop screenshots cannot stand in for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolBarRenderTest {
    private val out = File("build/toolbar-review").also { it.mkdirs() }

    /**
     * A fresh screen for each panel: Robolectric gives every test a new main looper, which Compose's
     * process-wide change notifier does not follow, so a later test would never see a tab turn.
     * Turning them is covered by the desktop ToolCarouselTest, on the same shared code.
     */
    private fun shoot(name: String) {
        val seen = HashSet<Int>()
        for (panel in listOf(ToolPanel.BRUSH, ToolPanel.COLORS, ToolPanel.LAYERS, ToolPanel.INPUT, ToolPanel.CLIPBOARD)) {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            val activity = controller.get()
            val state = ToolState(activity).also {
                it.showMixerTab(panel == ToolPanel.LAYERS)
                it.toolPanel = panel
            }
            activity.setContent {
                InkSlateTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        ToolBar(state, 0, canCrop = false, cropping = false, actions = actions())
                    }
                }
            }
            repeat(4) { shadowOf(activity.mainLooper).idleFor(java.time.Duration.ofMillis(200)) }
            val root: View = activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("$name $panel drew the toolbar", pixels.toHashSet().size > 50)
            assertTrue("$name $panel is a page of its own", seen.add(pixels.contentHashCode()))
            FileOutputStream(File(out, "$name-${panel.name.lowercase()}.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            controller.destroy()
        }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun `tablet landscape`() = shoot("landscape")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun `tablet portrait`() = shoot("portrait")

    private fun actions() = ToolBarActions(
        onChanged = {}, onUndo = {}, onRedo = {}, canUndo = true, canRedo = false, page = 0, pageCount = 1,
        pageBookmarked = false, onPreviousPage = {}, onNextPage = {}, onOpenPageNavigation = {}, onTogglePageBookmark = {},
        onRestyleSelection = { _, _ -> }, onDeleteSelection = {}, onDuplicateSelection = {}, onCopySelection = {},
        onCutSelection = {}, onClearSelection = {}, onPaste = {}, canPaste = true, onCycleMode = {}, onSetButtonAction = {},
        onEditPressureCurve = {}, onToggleShapes = {}, onInsertPicture = {}, onTakePhoto = {}, onSnapRuler = {},
        onRotateRuler = {}, onResetRuler = {}, layerFiltersMask = 0, onToggleLayerFilter = {}, onPickCustomColour = {},
        onMessage = {}, onBeginCrop = {}, onApplyCrop = {}, onResetCrop = {}, onCancelCrop = {}
    )
}
