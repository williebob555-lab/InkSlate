package com.inkslate.ui.editor

import com.inkslate.core.Stroke.Kind as StrokeKind
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PanoramaFishEye
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Interests
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Adjust
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.view.MotionEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkslate.ink.*
import com.inkslate.ink.BrushType
import com.inkslate.ink.DashStyle
import com.inkslate.ink.FillStyle
import com.inkslate.ink.InkPoint
import com.inkslate.ink.Stroke
import com.inkslate.ink.StrokeRasteriser
import com.inkslate.core.EraserMode
import com.inkslate.core.Tool
import kotlin.math.roundToInt
import com.inkslate.core.InputMode
import com.inkslate.core.StylusButtonAction
import com.inkslate.core.AnnotationLayers
import com.inkslate.editor.*
import com.inkslate.data.LocalDesignConfig

private val PANELS = listOf(ToolPanel.BRUSH, ToolPanel.COLORS, ToolPanel.LAYERS, ToolPanel.INPUT, ToolPanel.CLIPBOARD)
private val STANDARD_PANELS = PANELS - ToolPanel.LAYERS

/** Everything the toolbar needs to drive, gathered so the signature stays readable. */
class ToolBarActions(
    val onChanged: () -> Unit,
    val onUndo: () -> Unit,
    val onRedo: () -> Unit,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val page: Int,
    val pageCount: Int,
    val pageBookmarked: Boolean,
    val onPreviousPage: () -> Unit,
    val onNextPage: () -> Unit,
    val onOpenPageNavigation: () -> Unit,
    val onTogglePageBookmark: () -> Unit,
    val selectionProperties: com.inkslate.core.SelectionProperties? = null,
    val selectionEditing: Boolean = false,
    val onTransferSelectionLayer: ((Int, Boolean) -> Unit)? = null,
    val onRestyleSelection: (Int?, Float?) -> Unit,
    val onDeleteSelection: () -> Unit,
    val onDuplicateSelection: () -> Unit,
    val onCopySelection: () -> Unit,
    val onCutSelection: () -> Unit,
    val onClearSelection: () -> Unit,
    val onPaste: () -> Unit,
    val canPaste: Boolean,
    /**
     * Step the input switch on. The argument is which pen button was held as it was tapped -
     * 0 for none - which is how the hidden button profiles are reached.
     */
    val onCycleMode: (Int) -> Unit,
    val onSetButtonAction: (StylusButtonAction) -> Unit,
    val onEditPressureCurve: () -> Unit,
    /** Opens or folds the shapes tray, where the symbols also live. */
    val onToggleShapes: () -> Unit,
    val onToggleCircuit: (() -> Unit)? = null,
    val onLeaveCircuit: () -> Unit = {},
    /** Present only while the selection is one stamp, which can then be changed in place. */
    val onEditTable: (() -> Unit)? = null,
    val onEditStamp: (() -> Unit)? = null,
    /** Set when the selection is one text object: opens it in the text editor. */
    val onEditText: (() -> Unit)? = null,
    val onInsertPicture: () -> Unit,
    val onTakePhoto: () -> Unit,
    val onSnapRuler: () -> Unit,
    val onRotateRuler: (Float) -> Unit,
    val onResetRuler: () -> Unit,
    /** Filters currently laid on this page, and the finger-only action that adds/removes one. */
    val layerFiltersMask: Int,
    val onToggleLayerFilter: (Int) -> Unit,
    val onPickCustomColour: () -> Unit,
    /** Shows a passing message on the editor's snackbar. */
    val onMessage: (String) -> Unit,
    val onBeginCrop: () -> Unit,
    val onApplyCrop: () -> Unit,
    val onResetCrop: () -> Unit,
    val onCancelCrop: () -> Unit,
    /**
     * Save the selected picture as a PNG of its own, wherever the person picks. A picture on the
     * page is never a file until someone asks for one.
     */
    val onSavePicture: (() -> Unit)? = null
)

/**
 * The editor's control surface.
 *
 * Two principles: the things touched constantly stay on one visible row and never hide behind a
 * disclosure, and every control is labelled, because an unlabelled glyph in a drawing app is a
 * guess. Undo and redo live here rather than only in the app bar so they survive fullscreen.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ToolBar(
    state: ToolState,
    selectionCount: Int,
    /** True when the selection is a single picture, which is the only thing worth cropping. */
    canCrop: Boolean,
    cropping: Boolean,
    /** The shapes tray is showing, which lights its button. */
    shapesOpen: Boolean = false,
    circuitOpen: Boolean = false,
    /** One text selected: how it looks takes the place of the pen's own settings. */
    textOptions: (@Composable () -> Unit)? = null,
    clipboard: com.inkslate.editor.ClipboardTray = remember { com.inkslate.editor.ClipboardTray {} },
    onPasteClip: (com.inkslate.editor.InkClip) -> Unit = {},
    /** The rows that go over the tools: page bar, shapes tray. Beside the carousel, never above it. */
    above: @Composable () -> Unit = {},
    actions: ToolBarActions
) {
    // A snapshot keyed on the revision counter. Reading the counter as a bare statement was not
    // enough to register a Compose state read, which is why brush changes only appeared after
    // some other event forced a recomposition.
    val cfg = remember(state.revision, state.activeMode) { state.active.snapshot() }

    fun change(block: () -> Unit) {
        block()
        actions.onChanged()
    }

    fun useInkTool(action: () -> Unit) {
        if (circuitOpen) actions.onLeaveCircuit()
        action()
    }

    // Cap the toolbar at a share of the screen and let it scroll internally. In landscape on a
    // tablet the viewport is short, and an unbounded toolbar would push the page off-screen.
    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    val density = LocalDensity.current
    val windowWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp().value }
    // One place for everything that is not a tool: brush, colours, layers and input, beside the pen
    // controls where there is room and under them where there is not.
    val design = LocalDesignConfig.current
    val mixer = state.showLayerMixer
    val badge = layerBadge(state.visibleLayerMask, state.recordLayerMask, state.layerOpacities)
    val layout = toolCarouselLayout(windowWidthDp, screenHeight.value, density.fontScale, design.carousel, design.mixer, mixer)
    val stackPanel = layout.stacked
    val panelWidth = layout.widthDp.dp
    val panelMinimum = toolCarouselMinimumHeightDp(density.fontScale, design.carousel, design.mixer, mixer).dp
    val windowHeightDp = screenHeight.value
    // Always these, in this order: they are reached for without looking. Everything else is in Colors.
    val swatches = ToolState.PALETTE
    val carousel: @Composable (Modifier) -> Unit = { modifier ->
        ToolCarousel(
            panels = if (mixer) PANELS else STANDARD_PANELS,
            selected = state.toolPanel, onSelect = { state.toolPanel = it },
            layers = if (mixer) badge else null,
            config = design.carousel, modifier = modifier
        ) { panel ->
            when (panel) {
                ToolPanel.BRUSH -> BrushPanel(
                    cfg = cfg,
                    onEdit = { forgetPreset, block ->
                        change { state.edit(block); if (forgetPreset) state.activePreset = -1 }
                    },
                    sample = { brush, m -> BrushSample(brush, cfg.color, m) }
                )
                ToolPanel.COLORS -> ColorsPanel(
                    selected = cfg.color, recent = state.paletteColors, custom = state.customColors,
                    lastPalette = state.lastPalette,
                    onPick = { c, palette -> change { state.usePaletteColor(c, palette) } },
                    onAddCustom = state::rememberColor, onDeleteCustom = state::removeCustomColor,
                    onNewCustom = actions.onPickCustomColour,
                    config = design
                )
                ToolPanel.CLIPBOARD -> com.inkslate.editor.ClipboardPanel(clipboard, onPasteClip)
                ToolPanel.LAYERS -> LayerMixerBlock(
                    state = state, filterMask = actions.layerFiltersMask,
                    onVisibility = { layer -> change { state.toggleLayerVisibility(layer) } },
                    onRecord = { layer -> change { state.toggleLayerRecord(layer) } },
                    onOpacity = { layer, value -> change { state.setLayerOpacity(layer, value, save = false) } },
                    onOpacityFinished = state::persistNow, onFilter = actions.onToggleLayerFilter,
                    modifier = Modifier.fillMaxSize()
                )
                else -> InputPanel(
                    lasso = state.lassoSelect,
                    onLasso = { change { state.lassoSelect = it; state.persistNow() } },
                    autoSwitch = state.autoSwitchInput,
                    onAutoSwitch = { change { state.autoSwitchInput = !state.autoSwitchInput; state.persistNow() } },
                    pressure = state.pressureEnabled,
                    onPressure = { change { state.pressureEnabled = !state.pressureEnabled; state.persistNow() } },
                    onPressureCurve = actions.onEditPressureCurve,
                    snapText = state.snapHighlighterToText,
                    onSnapText = { change { state.snapHighlighterToText = !state.snapHighlighterToText; state.persistNow() } },
                    snapShapes = state.snapShapes,
                    onSnapShapes = { change { state.snapShapes = !state.snapShapes; state.persistNow() } },
                    rulerVisible = state.rulerVisible && !com.inkslate.AppFlavor.musicView,
                    onSnapRuler = actions.onSnapRuler, onRotateRuler = actions.onRotateRuler,
                    onResetRuler = actions.onResetRuler
                )
            }
        }
    }

    // ---- the pieces of the pen's own rows, arranged below to suit the width ----
    // Nothing here scrolls. See Fitted.kt.
    val leftWidth = windowWidthDp - if (stackPanel) 0f else panelWidth.value + 8f
    val shortWindow = windowHeightDp < SHORT_WINDOW_DP
    val modeToggle: @Composable () -> Unit = {
        InputModeToggle(state.activeMode) { held -> actions.onCycleMode(held) }
    }
    val picker: @Composable () -> Unit = {
        // The fixed palette covers the common cases; this exists because there is no good reason
        // to be limited to them.
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                .clickable { actions.onPickCustomColour() }
                .semantics { contentDescription = "Any color" },
            contentAlignment = Alignment.Center
        ) { Text("+", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
    }
    val colours: @Composable (Modifier, Int) -> Unit = { modifier, rows ->
        PagedStrip(
            swatches.size, 26f, "everyday colors", modifier.testTag("main-colors"), rows = rows,
            reveal = swatches.indexOf(cfg.color)
        ) { i ->
            val c = swatches[i]
            val pick = { change { state.edit { it.color = c }; state.activePreset = -1 } }
            ColorDot(Color(c), cfg.color == c, pick)
        }
    }
    val presets: @Composable (Modifier) -> Unit = { modifier ->
        Surface(
            modifier.testTag("saved-pens"), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .5f),
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .35f))
        ) {
            Row(Modifier.padding(horizontal = 4.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                PagedStrip(
                    state.presets.size, 30f, "saved pens", Modifier.weight(1f, fill = false), reveal = state.activePreset
                ) { i ->
                    val p = state.presets[i]
                    PresetDot(
                        color = Color(p.color), width = p.width, highlighter = p.brush.isHighlighter,
                        selected = state.activePreset == i, onClick = { useInkTool { change { state.selectPreset(i) } } },
                        onUpdate = { change { state.savePresetFromCurrent(i) } },
                        onDelete = if (state.presets.size > 1) ({ change { state.removePreset(i) } }) else null
                    )
                }
                IconButton(onClick = { change { state.addPreset() } }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Add, "Save this pen as a preset", Modifier.size(17.dp))
                }
            }
        }
    }
    val tools = buildList {
        add(ToolItem(Icons.Default.Gesture, "Draw", !circuitOpen && cfg.tool == Tool.DRAW && !cfg.brush.isHighlighter) {
            useInkTool { change { state.edit { it.tool = Tool.DRAW; if (it.brush.isHighlighter) it.toggleHighlighter() } } }
        })
        actions.onToggleCircuit?.let { add(ToolItem(Icons.Default.ElectricalServices, "Circuit", circuitOpen, onClick = it)) }
        // toggles, so leaving the highlighter is one tap and restores your pen
        add(ToolItem(Icons.Default.BorderColor, "Marker", !circuitOpen && cfg.brush.isHighlighter && cfg.tool == Tool.DRAW) {
            useInkTool { change { state.edit {
                if (it.tool == Tool.DRAW && it.brush.isHighlighter) it.toggleHighlighter()
                else it.selectBrush(BrushType.HIGHLIGHTER)
            } } }
        })
        fun addInkTool(icon: ImageVector, label: String, tool: Tool) {
            add(ToolItem(icon, label, !circuitOpen && cfg.tool == tool) {
                useInkTool { change { state.edit { it.tool = tool } } }
            })
        }
        addInkTool(Icons.Default.Remove, "Erase", Tool.ERASER)
        addInkTool(Icons.Default.SelectAll, "Select", Tool.SELECT)
        addInkTool(Icons.Default.OpenWith, "Pan", Tool.PAN)
        addInkTool(Icons.Default.TextFields, "Text", Tool.TEXT)
        add(ToolItem(Icons.Default.Interests, "Shapes", shapesOpen) {
            useInkTool(actions.onToggleShapes)
        })
        // Captures, rulers and pictures are for homework; music is marked in pen and text.
        if (!com.inkslate.AppFlavor.musicView) {
            addInkTool(Icons.Default.CropFree, "Capture", Tool.REGION)
            add(ToolItem(Icons.Default.Straighten, "Ruler", state.rulerVisible) {
                useInkTool { change { state.rulerVisible = !state.rulerVisible; state.persistNow() } }
            })
            add(ToolItem(Icons.Default.Image, "Picture") { useInkTool(actions.onInsertPicture) })
            add(ToolItem(Icons.Default.PhotoCamera, "Photo") { useInkTool(actions.onTakePhoto) })
        }
        // Always there and dimmed when empty, so copying something never shifts the other buttons.
        add(ToolItem(Icons.Default.ContentPaste, "Paste", enabled = actions.canPaste) { actions.onPaste() })
        add(ToolItem(Icons.AutoMirrored.Filled.Undo, "Undo", enabled = actions.canUndo) { actions.onUndo() })
        add(ToolItem(Icons.AutoMirrored.Filled.Redo, "Redo", enabled = actions.canRedo) { actions.onRedo() })
    }

    // The Clipboard page stays while text is selected, so one thing after another can be pasted from
    // it and the text itself dropped on it. A phone on its side has no room for both.
    val textChosen = textOptions != null && selectionCount > 0
    val carouselShown = !textChosen || (!shortWindow && state.toolPanel == ToolPanel.CLIPBOARD)
    val beside = carouselShown && !stackPanel
    val stackedHeight = panelMinimum + 8.dp

    // The carousel lies on the toolbar rather than in it: its tabs stand out over the document, and
    // the toolbar's own surface would cut them off. It always starts at the top edge, to meet them.
    Box(Modifier.fillMaxWidth()) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().padding(end = if (beside) panelWidth + 8.dp else 0.dp)
            .heightIn(min = if (beside) panelMinimum else 0.dp)) {
            if (carouselShown && stackPanel) Spacer(Modifier.height(stackedHeight))
            above()
            if (!mixer && badge?.writingHidden == true && carouselShown) {
                TextButton(onClick = {
                    state.showMixerTab(true)
                    state.toolPanel = ToolPanel.LAYERS
                }) {
                    Text(badge.description + " · Show Layers tab", color = MaterialTheme.colorScheme.error)
                }
            }
            // ---- selection actions, shown only while something is selected ----
            AnimatedVisibility(visible = selectionCount > 0 && !cropping) {
                val properties = actions.selectionProperties ?: com.inkslate.core.SelectionProperties(
                    "$selectionCount selected", selectionCount, null, null, false, false, null)
                com.inkslate.editor.ContextActionBar(
                    // Its color is among the text options, with everything else about it.
                    properties = if (textOptions == null) properties else properties.copy(canColor = false, canWidth = false),
                    editing = actions.selectionEditing,
                    actions = com.inkslate.editor.ContextActions(
                        restyle = actions.onRestyleSelection,
                        duplicate = actions.onDuplicateSelection,
                        delete = actions.onDeleteSelection,
                        done = actions.onClearSelection,
                        copy = actions.onCopySelection,
                        cut = actions.onCutSelection,
                        edit = actions.onEditTable ?: actions.onEditStamp ?: actions.onEditText,
                        editLabel = when {
                            actions.onEditTable != null -> "Edit table"
                            actions.onEditText != null -> "Edit text"
                            else -> "Edit settings"
                        },
                        crop = if (canCrop) actions.onBeginCrop else null,
                        savePicture = if (canCrop) actions.onSavePicture else null,
                        transferLayer = actions.onTransferSelectionLayer
                    )
                )
            }


            // ---- cropping, which takes over the toolbar while it is on ----
            AnimatedVisibility(visible = cropping) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Cropping",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "Drag the corners, or the box itself. The picture itself is kept, so " +
                                "you can widen this again later.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    TextButton(onClick = actions.onResetCrop) { Text("Whole picture") }
                    TextButton(onClick = actions.onCancelCrop) { Text("Cancel") }
                    TextButton(onClick = actions.onApplyCrop) { Text("Crop") }
                }
            }

            // On a phone held sideways a selection's own bar takes the place of the pen's rows, which
            // have nothing to say about it.
            if (textChosen) Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) { textOptions() }
            else if (!(shortWindow && selectionCount > 0)) {
            // ---- colour, saved pens and size, always visible ----
            val roomy = leftWidth >= 640f
            if (roomy) Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) { modeToggle(); picker(); colours(Modifier.weight(1f), 1) }
            else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) { modeToggle(); presets(Modifier.weight(1f, fill = false)); picker() }
                colours(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp), if (shortWindow) 1 else 2)
            }
            Row(
                // The saved pens sit in a bordered island, which needs clear space under the colours.
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = if (roomy) 6.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (roomy) { presets(Modifier.widthIn(max = (leftWidth * .42f).dp)); Spacer(Modifier.width(8.dp)) }
                val isEraser = cfg.tool == Tool.ERASER
                // A ladder of fixed stops, not a continuous range. The slider addresses an index,
                // so every position is a width you can land on again, and the fine end goes far
                // enough down to draw a genuine hairline.
                val ladder = if (isEraser) ToolState.ERASER_SIZES else ToolState.WIDTHS
                val current = if (isEraser) cfg.eraserRadius else cfg.strokeWidth
                Text(
                    if (isEraser) "Eraser" else "Size",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(40.dp)
                )
                SizeLadderControl(
                    value = current,
                    ladder = ladder,
                    eraser = isEraser,
                    modifier = Modifier.weight(1f).height(32.dp),
                    onValue = { w ->
                        change {
                            state.edit { if (isEraser) it.eraserRadius = w else it.strokeWidth = w }
                            state.activePreset = -1
                        }
                    }
                )
                RelativeSizePreview(current, ladder, isEraser)
                // Reads the slider as a thickness on the glass rather than on the page. It lives
                // here rather than in a settings screen because it changes what the control
                // beside it means, and that is not something to find out about later.
                IconButton(
                    onClick = {
                        change {
                            state.edit { it.dynamicWidth = !it.dynamicWidth }
                            // Said once, the first time it is switched on, and never again. The
                            // tinted icon is the reminder after that.
                            if (state.active.dynamicWidth && !state.dynamicWidthHintSeen) {
                                state.noteDynamicWidthHintSeen()
                                actions.onMessage(
                                    "Width follows the zoom: strokes come out the same thickness " +
                                        "on screen however far in you are."
                                )
                            }
                        }
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Default.ZoomIn,
                        if (cfg.dynamicWidth) "Width follows the zoom (on)"
                        else "Width follows the zoom (off)",
                        Modifier.size(17.dp),
                        tint =
                            if (cfg.dynamicWidth) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    )
                }
            }

            // The barrel profile deliberately shows nothing extra here. It is a third pen
            // alongside Pen and Finger, with the same controls above and no second, differently
            // shaped set of verbs of its own.

            // ---- eraser mode, only while the eraser is the tool in hand ----
            if (cfg.tool == Tool.ERASER) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Takes",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(46.dp)
                    )
                    EraserMode.entries.forEach { mode ->
                        Chip(mode.label, cfg.eraserMode == mode) {
                            change { state.edit { it.eraserMode = mode } }
                        }
                    }
                }
            }

            }

            // ---- tools ----
            ToolButtons(tools, Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
        }
    }
    if (beside) Box(Modifier.matchParentSize().padding(end = 6.dp, bottom = 4.dp)) {
        carousel(Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight())
    } else if (carouselShown) carousel(Modifier.fillMaxWidth().height(stackedHeight).padding(start = 6.dp, end = 6.dp, bottom = 4.dp))
    }
}

/** A size is easier to judge as ink than as a decimal, especially while moving quickly. */
@Composable
private fun RelativeSizePreview(value: Float, ladder: FloatArray, eraser: Boolean) {
    val index = ToolState.stopIndex(ladder, value)
    val fraction = if (ladder.size <= 1) 0f else index / ladder.lastIndex.toFloat()
    Canvas(
        Modifier
            .size(38.dp, 28.dp)
            .semantics {
                contentDescription = (if (eraser) "Eraser size" else "Pen size") +
                    if (value < 1f) " %.2f".format(value) else " %.1f".format(value)
            }
    ) {
        drawCircle(
            color = Color.Black.copy(alpha = .14f),
            radius = size.minDimension * .42f,
            center = center
        )
        drawCircle(
            color = if (eraser) Color(0xFFEF4444) else Color(0xFF2563EB),
            radius = size.minDimension * (.08f + .32f * fraction),
            center = center
        )
    }
}

/** A finite size ladder whose marks themselves show the thickness available at each position. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SizeLadderControl(
    value: Float,
    ladder: FloatArray,
    eraser: Boolean,
    modifier: Modifier = Modifier,
    onValue: (Float) -> Unit
) {
    var trackWidth by remember { mutableFloatStateOf(1f) }
    val selected = ToolState.stopIndex(ladder, value)
    val accent = if (eraser) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary
    val trackColour = MaterialTheme.colorScheme.outlineVariant
    val markColour = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .48f)
    fun choose(x: Float) {
        if (ladder.isEmpty()) return
        val usable = (trackWidth - 16f).coerceAtLeast(1f)
        val fraction = ((x - 8f) / usable).coerceIn(0f, 1f)
        onValue(ladder[(fraction * ladder.lastIndex).roundToInt().coerceIn(0, ladder.lastIndex)])
    }
    Canvas(
        modifier
            .onSizeChanged { trackWidth = it.width.toFloat() }
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        choose(event.x); true
                    }
                    else -> false
                }
            }
            .semantics {
                contentDescription = (if (eraser) "Eraser" else "Pen") + " size ${"%.2f".format(value)}"
            }
    ) {
        val left = 8f
        val right = size.width - 8f
        val y = size.height / 2f
        drawLine(trackColour, Offset(left, y), Offset(right, y), 2f)
        ladder.forEachIndexed { index, _ ->
            val x = if (ladder.size <= 1) size.width / 2f
            else left + (right - left) * index / ladder.lastIndex
            // The slider chooses discrete stops by position, so its visual progression should be
            // equally legible by position too. Mapping the real widths here made almost the whole
            // first half look identical and then explode at the end.
            val relative = if (ladder.size <= 1) 0f else index / ladder.lastIndex.toFloat()
            val radius = 1.5f + relative * 4.5f
            drawCircle(
                color = if (index == selected) accent else markColour,
                radius = if (index == selected) radius + 1.8f else radius,
                center = Offset(x, y)
            )
            if (index == selected) {
                drawCircle(Color.White, radius = (radius - .8f).coerceAtLeast(1f), center = Offset(x, y))
                drawCircle(accent, radius = (radius - 2f).coerceAtLeast(1f), center = Offset(x, y))
            }
        }
    }
}

/** Compact page transport; it replaces the full-width navigation bar. */
@Composable
internal fun PageControlIsland(
    page: Int,
    pageCount: Int,
    pageBookmarked: Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onOpenPageNavigation: () -> Unit,
    onOpenPages: () -> Unit,
    onTogglePageBookmark: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .25f))
    ) {
        Row(
            Modifier.height(34.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onPreviousPage,
                enabled = page > 0,
                modifier = Modifier.size(32.dp)
            ) { Icon(Icons.Default.ChevronLeft, "Previous page", Modifier.size(18.dp)) }
            TextButton(
                onClick = onOpenPageNavigation,
                modifier = Modifier.height(32.dp),
                contentPadding = PaddingValues(horizontal = 5.dp)
            ) {
                Text("${page + 1}/$pageCount", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = onOpenPages, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.GridOn, "Edit pages", Modifier.size(19.dp))
            }
            IconButton(
                onClick = onTogglePageBookmark,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    if (pageBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    if (pageBookmarked) "Remove bookmark" else "Bookmark page",
                    Modifier.size(17.dp),
                    tint = if (pageBookmarked) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onNextPage,
                enabled = page < pageCount - 1,
                modifier = Modifier.size(32.dp)
            ) { Icon(Icons.Default.ChevronRight, "Next page", Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun LayerMixerBlock(
    state: ToolState,
    filterMask: Int,
    onVisibility: (Int) -> Unit,
    onRecord: (Int) -> Unit,
    onOpacity: (Int, Float) -> Unit,
    onOpacityFinished: () -> Unit,
    onFilter: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    com.inkslate.editor.LayerMixerPanel(
        visibleMask = state.visibleLayerMask, recordingMask = state.recordLayerMask,
        opacities = state.layerOpacities, filterMask = filterMask,
        config = LocalDesignConfig.current.mixer,
        onVisibility = onVisibility, onRecord = onRecord, onOpacity = onOpacity,
        onOpacityFinished = onOpacityFinished, onFilter = onFilter, modifier = modifier
    )
}
/**
 * Which device the settings on screen belong to. Tapping it switches manually; drawing with the
 * other device switches it automatically.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun InputModeToggle(mode: InputMode, onCycle: (Int) -> Unit) {
    // Which pen button was down when this was touched. Read from the raw event, because the
    // whole point of the gesture is that it is a tap *plus* a button, and Compose's own click
    // handling has no notion of a stylus barrel.
    var heldButton by remember { mutableStateOf(0) }

    val icon = when (mode) {
        InputMode.PEN -> Icons.Default.Gesture
        InputMode.TOUCH -> Icons.Default.TouchApp
        else -> Icons.Default.Adjust
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
                    MotionEvent.ACTION_BUTTON_PRESS -> {
                        val state = event.buttonState
                        val index = when {
                            (state and (MotionEvent.BUTTON_STYLUS_SECONDARY or
                                MotionEvent.BUTTON_TERTIARY)) != 0 -> 2
                            (state and (MotionEvent.BUTTON_STYLUS_PRIMARY or
                                MotionEvent.BUTTON_SECONDARY)) != 0 -> 1
                            else -> 0
                        }
                        if (index != 0) heldButton = index
                    }
                }
                // Never consumed: the ordinary click below still has to happen.
                false
            }
            .clickable {
                val held = heldButton
                heldButton = 0
                onCycle(held)
            }
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            icon, null, Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Text(
            mode.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PresetDot(
    color: Color,
    width: Float,
    highlighter: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: (() -> Unit)?
) {
    var menuOpen by remember { mutableStateOf(false) }
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .border(if (selected) 2.5.dp else 1.dp, ring, CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true }),
        contentAlignment = Alignment.Center
    ) {
        // dot size hints at thickness so presets are distinguishable at a glance
        Box(
            Modifier
                .size((8f + width.coerceAtMost(14f)).dp)
                .clip(CircleShape)
                .background(color.copy(alpha = if (highlighter) 0.55f else 1f))
                .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), CircleShape)
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("Update from current pen") },
                onClick = { menuOpen = false; onUpdate() }
            )
            onDelete?.let { remove ->
                DropdownMenuItem(
                    text = { Text("Delete preset") },
                    onClick = { menuOpen = false; remove() },
                    leadingIcon = { Icon(Icons.Default.Delete, null) }
                )
            }
        }
    }
}

@Composable
private fun ColorDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(if (selected) 30.dp else 26.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                CircleShape
            )
            .clickable(onClick = onClick)
    )
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * A brush swatch that actually draws with that brush.
 *
 * Rendered through the same [StrokeRasteriser] the page uses, with a canned pressure curve, so
 * what the swatch shows is exactly what the brush will do. A row of identical-looking names told
 * you nothing about how they differ.
 */
@Composable
private fun BrushSample(brush: BrushType, color: Int, modifier: Modifier) {
    val stroke = remember(brush, color) { sampleStroke(brush, color) }
    Canvas(modifier) {
        drawIntoCanvas { c ->
            val native = c.nativeCanvas
            val save = native.save()
            native.scale(size.width / SAMPLE_W, size.height / SAMPLE_H)
            StrokeRasteriser.draw(native, stroke)
            native.restoreToCount(save)
        }
    }
}

private const val SAMPLE_W = 72f
private const val SAMPLE_H = 26f

/** An S-curve with a pressure ramp: light, heavy, light. */
private fun sampleStroke(brush: BrushType, color: Int): Stroke {
    val n = 26
    val pts = (0 until n).map { i ->
        val t = i / (n - 1f)
        val x = 6f + t * (SAMPLE_W - 12f)
        val y = SAMPLE_H / 2f + kotlin.math.sin(t * Math.PI * 1.6).toFloat() * 6f
        // ramp pressure up and back down so taper and chisel behaviour both show
        val pressure = kotlin.math.sin(t * Math.PI).toFloat().coerceIn(0.08f, 1f)
        InkPoint(x, y, brush.widthFor(brush.defaultWidth.coerceAtMost(7f), pressure))
    }
    return Stroke(
        id = "preview", kind = StrokeKind.FREEHAND, color = color,
        baseWidth = brush.defaultWidth.coerceAtMost(7f), points = pts, brush = brush
    )
}
