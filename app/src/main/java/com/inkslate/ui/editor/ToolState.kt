package com.inkslate.ui.editor

import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.inkslate.ink.*
import com.inkslate.ink.BrushType
import com.inkslate.ink.DashStyle
import com.inkslate.ink.DrawingView
import com.inkslate.ink.FillStyle
import org.json.JSONArray
import org.json.JSONObject
import com.inkslate.core.StampShelf
import com.inkslate.core.Stamps
import com.inkslate.core.Tool
import com.inkslate.core.InputMode
import com.inkslate.core.EraserMode
import com.inkslate.core.StylusButtonAction
import com.inkslate.core.ToolConfig
import com.inkslate.core.AnnotationLayers
import com.inkslate.editor.ToolPanel


/**
 * A saved pen: everything needed to reproduce one feel in a single tap.
 *
 * The pen itself lives in `:core`, shared with the Windows build so the starting kit is the same
 * on both. Only how it is written into this device's preferences is Android's business, and that
 * is what stays here.
 */
typealias Preset = com.inkslate.core.PenPreset

/** Actions that may occupy the compact stylus wheel. The centre close button is not a slot. */
enum class QuickWheelAction(val label: String) {
    PEN("Pen"),
    HIGHLIGHTER("Highlighter"),
    ERASER("Eraser"),
    LAYER_DRAW("Draw on layer"),
    SELECT_ONCE("Select once"),
    UNDO("Undo"),
    COLOR("Colour"),
    SIZE("Size"),
    REDO("Redo"),
    CIRCUIT("Circuit");

    companion object {
        const val MAX_ACTIONS = 8
        val CONFIGURABLE = entries.filter { it != CIRCUIT }
        val DEFAULTS = CONFIGURABLE.filter { it != REDO }
    }
}

fun Preset.toJson(): JSONObject = JSONObject().apply {
    put("brush", brush.name); put("color", color)
    put("width", width.toDouble()); put("opacity", opacity.toDouble())
}

fun presetFromJson(o: JSONObject): Preset? = runCatching {
    Preset(
        brush = BrushType.valueOf(o.getString("brush")),
        color = o.getInt("color"),
        width = o.getDouble("width").toFloat(),
        opacity = o.optDouble("opacity", 1.0).toFloat()
    )
}.getOrNull()

/**
 * The editor's drawing settings, held as two independent profiles: one for the pen, one for
 * touch. Whichever device last touched the screen is the one being edited, so switching from pen
 * to finger silently switches the whole toolbar with it.
 *
 * [ToolConfig] is a plain mutable class rather than Compose state because the drawing surface has
 * to read it synchronously the instant a pointer lands. [revision] is bumped on every edit so the
 * UI still recomposes; read it once at the top of any composable that displays these values.
 */
class ToolState(private val context: Context) {

    private val sp = context.getSharedPreferences("tools", Context.MODE_PRIVATE)

    val pen = ToolConfig()
    val touch = ToolConfig(
        brush = BrushType.HIGHLIGHTER,
        strokeWidth = BrushType.HIGHLIGHTER.defaultWidth,
        color = Color.parseColor("#FDE047")
    )

    /**
     * The pen with its barrel button held, and the pen with its second button held.
     *
     * Full profiles rather than a single "what the button does" setting. A button is the fastest
     * control on the device and it was spending that on one verb; what someone actually reaches
     * for it to be is a second pen - the red one, or the eraser at this particular size - and
     * that is a tool, a colour, a brush and a width, not a menu choice.
     *
     * They default to an eraser and to a red correcting pen, which is what the two buttons on a
     * pen that has two are nearly always used for.
     */
    /** A mouse, when one is attached: its own two pens rather than borrowing the stylus's. */
    val mouse = ToolConfig()
    val mouseRight = ToolConfig(tool = Tool.ERASER, eraserRadius = 8f)

    val button1 = ToolConfig(tool = Tool.ERASER, eraserRadius = 8f)
    val button2 = ToolConfig(
        color = Color.parseColor("#DC2626"),
        strokeWidth = 2f
    )

    var activeMode by mutableStateOf(InputMode.PEN)
        private set

    /** Bumped on every settings change; observed by the toolbar to trigger recomposition. */
    var revision by mutableStateOf(0)
        private set

    var autoSwitchInput by mutableStateOf(true)
    var pressureEnabled by mutableStateOf(true)
    var snapShapes by mutableStateOf(false)

    /** Select by drawing a ring round things rather than by boxing them. */
    var lassoSelect by mutableStateOf(false)
    var snapHighlighterToText by mutableStateOf(true)
    /** The first barrel button opens the compact wheel at the pen tip. */
    var quickActionWheel by mutableStateOf(false)
    /** Kept in a fixed, learnable order; Settings chooses which actions occupy the ring. */
    var quickWheelActions by mutableStateOf(QuickWheelAction.DEFAULTS)
        private set
    /** A deliberate back-and-forth scratch removes the ink it crosses. */
    var scribbleErase by mutableStateOf(false)
    /** Wide 0..1 range: seven clear reversals at zero, two quick reversals at one. */
    var scribbleSensitivity by mutableStateOf(com.inkslate.core.ScribbleErase.DEFAULT_SENSITIVITY)
        private set
    private var calibratedScribbleSpeed by mutableStateOf<Float?>(null)
    /** Personal calibration overrides the live design default only after it has been set. */
    val scribbleMinimumSpeedDpPerSecond: Float
        get() = calibratedScribbleSpeed ?: com.inkslate.core.DesignConfig.current.scribble.minimumSpeedDpPerSecond
    var cropMargins by mutableStateOf(false)
    var rulerVisible by mutableStateOf(false)
    /** Mixer channels currently audible/visible. Zero deliberately shows the original file only. */
    var visibleLayerMask by mutableStateOf(AnnotationLayers.ONE)
        private set
    /** Exactly one layer receives new ink, independently of which layers are visible. */
    var recordLayerMask by mutableStateOf(AnnotationLayers.ONE)
        private set
    /** Independent channel faders, retained separately from mute/visibility. */
    var layerOpacities by mutableStateOf(listOf(1f, 1f, 1f))
        private set

    /**
     * The document the ruler is lying on.
     *
     * There is one ruler for the whole workspace, as there is one pen: it rests on one document
     * at a time, and reaching for it from another moves it there. Without an owner, turning it on
     * would put a ruler - snapping ink - on every open document at once.
     */
    var rulerOwner: Any? by mutableStateOf(null)

    // ---- the shapes tray -----------------------------------------------------
    //
    // Held here rather than by each document for the same reason the pens are: the bar under the
    // pages is one set of tools for the whole workspace, and it should look the same whichever
    // document was touched last.

    var trayOpen by mutableStateOf(false)
    var traySymbols by mutableStateOf(false)

    /** The kind whose settings are open for the next one placed, or null. */
    var armedSettings by mutableStateOf<com.inkslate.core.Stamps.Kind?>(null)

    /** A symbol tapped after the last string was placed starts a new string. */
    var symbolPlaced by mutableStateOf(false)
    /**
     * What the barrel button does while it is held - always [StylusButtonAction.PROFILE], which
     * is to say "draw with the barrel's own tool, colour and width".
     *
     * The other actions used to be pickable from the toolbar, which put a second, differently
     * shaped set of controls inside a tab that already looked like a pen profile. The barrel tab
     * is now simply a third profile alongside Pen and Finger, with the same options.
     */
    var stylusButton by mutableStateOf(StylusButtonAction.PROFILE)
    /** The same, for a second button on pens that have one. */
    var stylusButton2 by mutableStateOf(StylusButtonAction.PROFILE)

    /**
     * Whether a pen with buttons has ever actually been used here.
     *
     * The button profiles are not in the toolbar until one of them has announced itself, which is
     * the whole point of putting them behind the pen/finger switch: a tablet with a button-less
     * stylus never shows a control that can do nothing, and a pen with two buttons ends up with
     * two extra profiles without anyone visiting a settings screen to say so.
     */
    var button1Seen by mutableStateOf(false)
        private set
    var button2Seen by mutableStateOf(false)
        private set

    /**
     * How many buttons the pen has actually been observed to have.
     *
     * Kept apart from [button1Seen] on purpose. This is what the hardware reports while drawing;
     * the other is whether the user has asked for the profile by tapping the switch with the
     * button held. Only the deliberate gesture puts a profile in the toolbar - but knowing the
     * hardware is there lets Settings offer a way in for anyone whose pen does not report its
     * button cleanly through a tap, which would otherwise leave the feature unreachable.
     */
    var hardwareButtons by mutableStateOf(0)
        private set

    fun noteButtonHardware(index: Int) {
        if (index <= hardwareButtons) return
        hardwareButtons = index
        sp.edit().putInt(K_BTN_HARDWARE, hardwareButtons).apply()
    }
    /**
     * Whether the "width follows the zoom" explanation has been shown once. It is a sentence
     * worth reading the first time and clutter every time after, so it is said once and then
     * kept out of the toolbar.
     */
    var dynamicWidthHintSeen by mutableStateOf(false)
        private set

    fun noteDynamicWidthHintSeen() {
        if (dynamicWidthHintSeen) return
        dynamicWidthHintSeen = true
        sp.edit().putBoolean(K_DYNAMIC_HINT, true).apply()
    }

    var flingEnabled by mutableStateOf(true)
    /** Reopen each document where it was left, at the same zoom and scroll. */
    var rememberView by mutableStateOf(true)
    /** Hold the screen awake while a document is open. */
    var keepScreenOn by mutableStateOf(true)
    /** Going Home from a fullscreen document leaves the system bars hidden. */
    var fullscreenOnHome by mutableStateOf(false)
    /** Page controls sit opposite this hand, leaving the writing side clear. */
    var rightHanded by mutableStateOf(true)
    /** Multiplier on release velocity. Higher covers more of a long document per flick. */
    var flingScale by mutableStateOf(1.35f)
    var tableRows by mutableStateOf(3)
    var tableCols by mutableStateOf(3)

    var presets by mutableStateOf(loadPresets())
        private set
    /** The selected preset belongs to the input profile, just like colour and nib size do. */
    private val presetByMode = mutableMapOf<InputMode, Int>()
    private var activePresetState by mutableStateOf(-1)
    var activePreset: Int
        get() = activePresetState
        set(value) {
            activePresetState = value
            presetByMode[activeMode] = value
        }
    // The bar's own colours were once remembered here as well; they are not custom.
    var customColors by mutableStateOf(loadColors(K_COLORS) - PALETTE.toSet())
        private set

    /** The palette a colour was last taken from, for showing beside the recent ones. */
    var lastPalette by mutableStateOf(sp.getString(K_LAST_PALETTE, null))
        private set

    // Hiding the tab is a display preference. Never rewrite the user's mix or their ink.
    var showLayerMixer by mutableStateOf(sp.getBoolean(K_SHOW_MIXER, com.inkslate.AppFlavor.musicView))
        private set

    fun showMixerTab(show: Boolean) {
        showLayerMixer = show
        sp.edit().putBoolean(K_SHOW_MIXER, show).apply()
        if (!show && toolPanelState == ToolPanel.LAYERS) toolPanel = ToolPanel.BRUSH
    }

    /** Which carousel panel is open. Changed only by hand, never by picking a tool. */
    var toolPanel: ToolPanel
        get() = if (!showLayerMixer && toolPanelState == ToolPanel.LAYERS) ToolPanel.BRUSH else toolPanelState
        set(value) {
            if (value == toolPanelState) return
            toolPanelState = value
            sp.edit().putString(K_TOOL_PANEL, value.name).apply()
        }
    private var toolPanelState by mutableStateOf(ToolPanel.named(sp.getString(K_TOOL_PANEL, null)))

    /** Lately used from the curated palettes. Apart from [customColors], which are kept until deleted. */
    var paletteColors by mutableStateOf(loadColors(K_PALETTE_COLORS))
        private set

    fun usePaletteColor(c: Int, palette: String? = null) {
        edit { it.color = c }
        activePreset = -1
        if (palette != null && palette != lastPalette) { lastPalette = palette; sp.edit().putString(K_LAST_PALETTE, palette).apply() }
        // One already there keeps its place, so swatches do not shuffle under the pen.
        if (c in paletteColors) return
        paletteColors = (listOf(c) + paletteColors).take(8)
        sp.edit().putString(K_PALETTE_COLORS, paletteColors.joinToString(",")).apply()
    }

    fun configFor(mode: InputMode): ToolConfig = when (mode) {
        InputMode.PEN -> pen
        InputMode.TOUCH -> touch
        // A mouse on a tablet is rare but real - a keyboard case, a desk setup - and when one is
        // there it should draw with its own pens rather than borrow the stylus's.
        InputMode.MOUSE -> mouse
        InputMode.MOUSE_RIGHT -> mouseRight
        InputMode.BUTTON_1 -> button1
        InputMode.BUTTON_2 -> button2
    }

    val active: ToolConfig get() = configFor(activeMode)

    /** What the button belonging to [mode] does while held, or null for the ordinary profiles. */
    fun actionFor(mode: InputMode): StylusButtonAction? = when (mode) {
        InputMode.BUTTON_1 -> stylusButton
        InputMode.BUTTON_2 -> stylusButton2
        else -> null
    }

    fun setActionFor(mode: InputMode, action: StylusButtonAction) {
        when (mode) {
            InputMode.BUTTON_1 -> stylusButton = action
            InputMode.BUTTON_2 -> stylusButton2 = action
            else -> return
        }
        revision++
        persist()
    }

    /**
     * Every profile that exists on this device, for the screens that list them.
     *
     * Button profiles join the list the first time the hardware reports that button, and stay.
     * This is *not* what the toolbar switch steps through - see [advanceMode].
     */
    val availableModes: List<InputMode>
        get() = buildList {
            add(InputMode.PEN)
            add(InputMode.TOUCH)
            // The mouse profiles appear once a mouse has actually drawn something, the same rule
            // the barrel profiles follow: a control for hardware you do not have is clutter.
            if (mouseSeen) {
                add(InputMode.MOUSE)
                add(InputMode.MOUSE_RIGHT)
            }
            if (button1Seen) add(InputMode.BUTTON_1)
            if (button2Seen) add(InputMode.BUTTON_2)
        }

    /** Set the first time a mouse draws on this device. */
    var mouseSeen by mutableStateOf(false)
        private set

    fun noteMouseSeen() {
        if (mouseSeen) return
        mouseSeen = true
        persist()
    }



    /**
     * Told by the drawing surface that a pen button was pressed.
     *
     * This is what reveals the hidden profiles - and it is deliberately the only thing that does,
     * so the control appears exactly on the devices where it means something.
     */
    fun revealButtonProfiles() {
        if (hardwareButtons <= 0) return
        noteStylusButtonSeen(false)
        if (hardwareButtons >= 2) noteStylusButtonSeen(true)
    }

    fun noteStylusButtonSeen(secondary: Boolean) {
        val changed = if (secondary) !button2Seen else !button1Seen
        if (!changed) return
        if (secondary) button2Seen = true else button1Seen = true
        revision++
        persist()
    }

    init { restore() }

    /** Mutate the active profile and let the UI know. */
    fun edit(block: (ToolConfig) -> Unit) {
        com.inkslate.ink.RenderStats.recordToolEdit()
        block(active)
        revision++
        persist()
    }

    /** Mutate a particular input profile, used when a temporary tool must restore its owner. */
    fun editMode(mode: InputMode, block: (ToolConfig) -> Unit) {
        com.inkslate.ink.RenderStats.recordToolEdit()
        block(configFor(mode))
        revision++
        persist()
    }

    fun setQuickWheelAction(action: QuickWheelAction, enabled: Boolean) {
        val selected = quickWheelActions.toMutableSet()
        if (enabled) {
            if (selected.size >= QuickWheelAction.MAX_ACTIONS) return
            selected += action
        } else {
            if (selected.size <= 1) return
            selected -= action
        }
        quickWheelActions = QuickWheelAction.entries.filter { it in selected }
        revision++
        persist()
    }

    fun toggleLayerVisibility(layer: Int) {
        val bit = AnnotationLayers.normalise(layer).let { it and -it }
        visibleLayerMask = AnnotationLayers.mixerMask(visibleLayerMask xor bit)
        revision++
        persist()
    }

    fun toggleLayerRecord(layer: Int) {
        val bit = AnnotationLayers.recordingLayer(layer)
        if (recordLayerMask == bit) return
        recordLayerMask = bit
        revision++
        persist()
    }

    /** A layer pen arms exactly one channel and makes its ink visible without muting others. */
    fun selectDrawLayer(layer: Int) {
        require(layer == AnnotationLayers.ONE || layer == AnnotationLayers.TWO || layer == AnnotationLayers.THREE)
        if (active.brush == BrushType.HIGHLIGHTER) active.toggleHighlighter()
        active.tool = Tool.DRAW
        recordLayerMask = layer
        visibleLayerMask = visibleLayerMask or layer
        val index = when (layer) { AnnotationLayers.ONE -> 0; AnnotationLayers.TWO -> 1; else -> 2 }
        if (layerOpacities[index] == 0f) {
            layerOpacities = layerOpacities.toMutableList().also { it[index] = 1f }
        }
        revision++
        persist()
    }

    fun autoArmLayerOne() {
        if (recordLayerMask != 0) return
        recordLayerMask = AnnotationLayers.ONE
        visibleLayerMask = visibleLayerMask or AnnotationLayers.ONE
        revision++
        persist()
    }

    fun setLayerOpacity(layer: Int, value: Float, save: Boolean = true) {
        val index = when (AnnotationLayers.normalise(layer).let { it and -it }) {
            AnnotationLayers.ONE -> 0
            AnnotationLayers.TWO -> 1
            else -> 2
        }
        layerOpacities = layerOpacities.toMutableList().also {
            it[index] = value.coerceIn(0f, 1f)
        }
        revision++
        if (save) persist()
    }

    fun updateScribbleSensitivity(value: Float) {
        scribbleSensitivity = value.coerceIn(0f, 1f)
        revision++
        persist()
    }

    fun updateScribbleMinimumSpeed(value: Float) {
        if (!value.isFinite()) return
        calibratedScribbleSpeed = value.coerceIn(80f, 2000f)
        revision++
        persist()
    }

    /** Called when the drawing surface reports that the input device changed. */
    fun onModeChanged(mode: InputMode) {
        // A mouse revealing itself is the same rule the barrel buttons follow: the profile joins
        // the list the first time the hardware actually turns up.
        if (mode.isMouse) noteMouseSeen()
        if (activeMode == mode) return
        activeMode = mode
        activePresetState = presetByMode[mode] ?: matchingPreset(configFor(mode))
        revision++
    }

    fun switchMode(mode: InputMode, view: DrawingView?) {
        if (activeMode != mode) {
            activeMode = mode
            activePresetState = presetByMode[mode] ?: matchingPreset(configFor(mode))
            revision++
        }
        view?.setActiveMode(mode)
    }

    /**
     * Step the toolbar's input switch on by one.
     *
     * [heldButton] is which pen button was down at the moment it was tapped: 1 for the barrel, 2
     * for a second button, 0 for an ordinary tap. Tapping it with a button held is what reveals
     * that button's profile and jumps straight to it - so on a pen without buttons the switch is
     * exactly the two-way pen/finger toggle it has always been, and on a pen with them the extra
     * profiles are one gesture away without ever appearing as clutter.
     */
    /**
     * Step the switch on.
     *
     * [heldButton] is which stylus barrel button was down when it was tapped, or 0 for a plain
     * tap with a finger or an unmodified pen. Only a held button reaches a button profile: a
     * plain tap moves between the pen and the finger, and a plain tap while a button profile
     * happens to be active comes back to the pen rather than continuing round a loop.
     */
    fun advanceMode(view: DrawingView?, heldButton: Int = 0) {
        if (heldButton > 0) {
            noteStylusButtonSeen(heldButton == 2)
            switchMode(InputMode.forHeldButton(heldButton), view)
            return
        }
        switchMode(InputMode.nextOnTap(activeMode), view)
    }

    fun applyTo(view: DrawingView?) {
        view ?: return
        view.penConfig.copyFrom(pen)
        view.touchConfig.copyFrom(touch)
        view.button1Config.copyFrom(button1)
        view.button2Config.copyFrom(button2)
        view.stylusButton2 = stylusButton2
        view.autoSwitchInput = autoSwitchInput
        view.pressureEnabled = pressureEnabled
        view.snapShapes = snapShapes
        view.lassoSelect = lassoSelect
        view.snapHighlighterToText = snapHighlighterToText
        view.scribbleErase = scribbleErase
        view.scribbleSensitivity = scribbleSensitivity
        view.scribbleMinimumSpeedDpPerSecond = scribbleMinimumSpeedDpPerSecond
        view.visibleLayerMask = visibleLayerMask
        view.recordLayerMask = recordLayerMask
        view.layerOpacities = layerOpacities.toFloatArray()
        view.cropMargins = cropMargins
        // Not the ruler: that is shown only on the document it lies on, which is the workspace's
        // to decide - see rulerOwner.
        view.stylusButton = if (quickActionWheel) StylusButtonAction.QUICK_WHEEL else stylusButton
        view.flingEnabled = flingEnabled
        view.flingScale = flingScale
        view.newTableRows = tableRows
        view.newTableCols = tableCols
        if (view.activeMode != activeMode) view.setActiveMode(activeMode)
        view.invalidate()
    }

    // ---- presets -------------------------------------------------------------

    fun selectPreset(index: Int) {
        val p = presets.getOrNull(index) ?: return
        activePreset = index
        edit { c ->
            c.tool = Tool.DRAW
            c.brush = p.brush
            c.color = p.color
            c.strokeWidth = p.width
            c.opacity = p.opacity
            if (p.brush != BrushType.HIGHLIGHTER) c.previousBrush = p.brush
        }
    }

    /** Step to the next saved pen, wrapping. Used by the stylus button. */
    fun cyclePreset() {
        if (presets.isEmpty()) return
        selectPreset((activePreset + 1).mod(presets.size))
    }

    fun savePresetFromCurrent(index: Int) {
        val c = active
        val updated = presets.toMutableList()
        val p = Preset(c.brush, c.color, c.strokeWidth, c.opacity)
        if (index in updated.indices) updated[index] = p else updated.add(p)
        presets = updated
        storePresets()
    }

    fun addPreset() {
        val c = active
        presets = presets + Preset(c.brush, c.color, c.strokeWidth, c.opacity)
        activePreset = presets.lastIndex
        storePresets()
    }

    fun removePreset(index: Int) {
        if (presets.size <= 1 || index !in presets.indices) return
        presets = presets.toMutableList().also { it.removeAt(index) }
        presetByMode.replaceAll { _, selected ->
            when {
                selected == index -> -1
                selected > index -> selected - 1
                else -> selected
            }
        }
        activePresetState = presetByMode[activeMode] ?: -1
        storePresets()
    }

    fun rememberColor(c: Int) {
        if (c in customColors) return
        customColors = listOf(c) + customColors
        sp.edit().putString(K_COLORS, customColors.joinToString(",")).apply()
    }

    fun removeCustomColor(c: Int) {
        if (c !in customColors) return
        customColors = customColors.filterNot { it == c }
        sp.edit().putString(K_COLORS, customColors.joinToString(",")).apply()
    }

    private fun matchingPreset(config: ToolConfig): Int = presets.indexOfFirst { preset ->
        config.tool == Tool.DRAW &&
            config.brush == preset.brush &&
            config.color == preset.color &&
            kotlin.math.abs(config.strokeWidth - preset.width) < 0.001f &&
            kotlin.math.abs(config.opacity - preset.opacity) < 0.001f
    }

    // ---- stamps ---------------------------------------------------------------

    /**
     * Each stamp's own settings, the recent and pinned ones, and the one in hand last.
     *
     * Remembered per stamp rather than globally: setting a fraction circle to sevenths should not
     * quietly turn the next grid into a seven-by-seven one, and a graph set up in blue should come
     * back in blue whatever colour the pen has been since. Shared with Windows as `StampShelf`.
     */
    var stampShelf by mutableStateOf(StampShelf.decode(sp.getString(K_SHELF, null)))
        private set

    var circuitRecents by mutableStateOf(com.inkslate.core.CircuitRecents.decode(sp.getString("circuit_recents", null)))
        private set

    fun noteCircuitPart(kind: com.inkslate.core.CircuitComponentKind) {
        val next = circuitRecents.used(kind)
        if (next == circuitRecents) return
        circuitRecents = next
        sp.edit().putString("circuit_recents", next.encode()).apply()
    }

    fun stampOptionsFor(kind: Stamps.Kind): Stamps.StampOptions = stampShelf.optionsFor(kind)

    fun editStampShelf(block: (StampShelf) -> StampShelf) {
        stampShelf = block(stampShelf)
        sp.edit().putString(K_SHELF, stampShelf.encode()).apply()
    }

    // ---- persistence ---------------------------------------------------------

    private fun configJson(c: ToolConfig) = JSONObject().apply {
        put("tool", c.tool.name); put("brush", c.brush.name)
        put("color", c.color); put("width", c.strokeWidth.toDouble())
        put("opacity", c.opacity.toDouble()); put("dash", c.dash.name)
        put("fill", c.fillStyle.name); put("fillColor", c.fillColor)
        put("eraser", c.eraserRadius.toDouble()); put("textSize", c.textSize.toDouble())
        put("eraserMode", c.eraserMode.name)
        put("smoothing", c.smoothing.toDouble()); put("prevBrush", c.previousBrush.name)
        put("gamma", c.pressureGamma.toDouble()); put("pmin", c.pressureMin.toDouble())
        put("dynamics", c.dynamics.toDouble())
        put("penColor", c.previousColor); put("penWidth", c.previousWidth.toDouble())
        put("penOpacity", c.previousOpacity.toDouble())
        put("highlightColor", c.highlighterColor); put("highlightWidth", c.highlighterWidth.toDouble())
        put("highlightOpacity", c.highlighterOpacity.toDouble())
        put("dynamicWidth", c.dynamicWidth)
    }

    private fun readConfig(o: JSONObject, into: ToolConfig) {
        runCatching { into.tool = Tool.valueOf(o.getString("tool")) }
        runCatching { into.brush = BrushType.valueOf(o.getString("brush")) }
        runCatching { into.dash = DashStyle.valueOf(o.getString("dash")) }
        runCatching { into.fillStyle = FillStyle.valueOf(o.getString("fill")) }
        runCatching { into.previousBrush = BrushType.valueOf(o.getString("prevBrush")) }
        runCatching { into.eraserMode = EraserMode.valueOf(o.getString("eraserMode")) }
        into.color = o.optInt("color", into.color)
        into.strokeWidth = o.optDouble("width", into.strokeWidth.toDouble()).toFloat()
        into.opacity = o.optDouble("opacity", into.opacity.toDouble()).toFloat()
        into.fillColor = o.optInt("fillColor", into.fillColor)
        into.eraserRadius = o.optDouble("eraser", into.eraserRadius.toDouble()).toFloat()
        into.textSize = o.optDouble("textSize", into.textSize.toDouble()).toFloat()
        into.smoothing = o.optDouble("smoothing", into.smoothing.toDouble()).toFloat()
        into.pressureGamma = o.optDouble("gamma", into.pressureGamma.toDouble()).toFloat()
        into.pressureMin = o.optDouble("pmin", into.pressureMin.toDouble()).toFloat()
        into.dynamics = o.optDouble("dynamics", into.dynamics.toDouble()).toFloat()
        into.previousColor = o.optInt("penColor", into.previousColor)
        into.previousWidth = o.optDouble("penWidth", into.previousWidth.toDouble()).toFloat()
        into.previousOpacity = o.optDouble("penOpacity", into.previousOpacity.toDouble()).toFloat()
        into.highlighterColor = o.optInt("highlightColor", into.highlighterColor)
        into.highlighterWidth = o.optDouble("highlightWidth", into.highlighterWidth.toDouble()).toFloat()
        into.highlighterOpacity = o.optDouble("highlightOpacity", into.highlighterOpacity.toDouble()).toFloat()
        into.dynamicWidth = o.optBoolean("dynamicWidth", into.dynamicWidth)
        // never restore into a mode where the pointer appears to do nothing
        if (into.tool == Tool.SELECT) into.tool = Tool.DRAW
        // Line, arrow, box and oval are placed from the shapes tray now, not dragged as a pen.
        if (into.tool.isShape) into.tool = Tool.DRAW
    }

    private fun persist() {
        sp.edit()
            .putString(K_PEN, configJson(pen).toString())
            .putString(K_TOUCH, configJson(touch).toString())
            .putString(K_MOUSE, configJson(mouse).toString())
            .putString(K_MOUSE_RIGHT, configJson(mouseRight).toString())
            .putString(K_BTN1, configJson(button1).toString())
            .putString(K_BTN2, configJson(button2).toString())
            .putString(K_STYLUS_BUTTON_2, stylusButton2.name)
            .putBoolean(K_MOUSE_SEEN, mouseSeen)
            .putBoolean(K_BTN1_SEEN, button1Seen)
            .putBoolean(K_BTN2_SEEN, button2Seen)
            .putBoolean(K_AUTO, autoSwitchInput)
            .putBoolean(K_PRESSURE, pressureEnabled)
            .putBoolean(K_SNAP, snapShapes)
            .putBoolean(K_LASSO, lassoSelect)
            .putBoolean(K_SNAP_TEXT, snapHighlighterToText)
            .putBoolean(K_QUICK_WHEEL, quickActionWheel)
            .putString(K_QUICK_WHEEL_ACTIONS, quickWheelActions.joinToString(",") { it.name })
            .putBoolean(K_SCRIBBLE_ERASE, scribbleErase)
            .putFloat(K_SCRIBBLE_SENSITIVITY, scribbleSensitivity)
            .apply {
                calibratedScribbleSpeed?.let { putFloat(K_SCRIBBLE_SPEED, it) }
                    ?: remove(K_SCRIBBLE_SPEED)
            }
            .putInt(K_VISIBLE_LAYERS, visibleLayerMask)
            .putInt(K_RECORD_LAYERS, recordLayerMask)
            .putString(K_LAYER_OPACITIES, layerOpacities.joinToString(","))
            .putBoolean(K_CROP, cropMargins)
            .putBoolean(K_FLING, flingEnabled)
            .putBoolean(K_REMEMBER_VIEW, rememberView)
            .putBoolean(K_KEEP_AWAKE, keepScreenOn)
            .putBoolean(K_FULLSCREEN_HOME, fullscreenOnHome)
            .putBoolean(K_RIGHT_HANDED, rightHanded)
            .putString(K_STYLUS_BUTTON, stylusButton.name)
            .putFloat(K_FLING_SCALE, flingScale)
            .putInt(K_ROWS, tableRows)
            .putInt(K_COLS, tableCols)
            .apply()
    }

    private fun restore() {
        runCatching { sp.getString(K_PEN, null)?.let { readConfig(JSONObject(it), pen) } }
        runCatching { sp.getString(K_TOUCH, null)?.let { readConfig(JSONObject(it), touch) } }
        runCatching { sp.getString(K_MOUSE, null)?.let { readConfig(JSONObject(it), mouse) } }
        runCatching {
            sp.getString(K_MOUSE_RIGHT, null)?.let { readConfig(JSONObject(it), mouseRight) }
        }
        runCatching { sp.getString(K_BTN1, null)?.let { readConfig(JSONObject(it), button1) } }
        runCatching { sp.getString(K_BTN2, null)?.let { readConfig(JSONObject(it), button2) } }
        mouseSeen = sp.getBoolean(K_MOUSE_SEEN, false)
        button1Seen = sp.getBoolean(K_BTN1_SEEN, false)
        button2Seen = sp.getBoolean(K_BTN2_SEEN, false)
        hardwareButtons = sp.getInt(K_BTN_HARDWARE, 0)
        dynamicWidthHintSeen = sp.getBoolean(K_DYNAMIC_HINT, false)
        autoSwitchInput = sp.getBoolean(K_AUTO, true)
        pressureEnabled = sp.getBoolean(K_PRESSURE, true)
        snapShapes = sp.getBoolean(K_SNAP, false)
        lassoSelect = sp.getBoolean(K_LASSO, false)
        snapHighlighterToText = sp.getBoolean(K_SNAP_TEXT, true)
        quickActionWheel = sp.getBoolean(K_QUICK_WHEEL, false)
        quickWheelActions = sp.getString(K_QUICK_WHEEL_ACTIONS, null)
            ?.split(',')
            ?.mapNotNull { name -> runCatching { QuickWheelAction.valueOf(name) }.getOrNull() }
            ?.distinct()
            ?.take(QuickWheelAction.MAX_ACTIONS)
            ?.ifEmpty { null }
            ?: QuickWheelAction.DEFAULTS
        if (!sp.getBoolean(K_LAYER_WHEEL_MIGRATED, false)) {
            val selected = quickWheelActions.toSet() + QuickWheelAction.LAYER_DRAW
            quickWheelActions = QuickWheelAction.entries.filter { it in selected }.take(QuickWheelAction.MAX_ACTIONS)
            sp.edit().putBoolean(K_LAYER_WHEEL_MIGRATED, true)
                .putString(K_QUICK_WHEEL_ACTIONS, quickWheelActions.joinToString(",") { it.name }).apply()
        }
        scribbleErase = sp.getBoolean(K_SCRIBBLE_ERASE, false)
        scribbleSensitivity = sp.getFloat(
            K_SCRIBBLE_SENSITIVITY,
            com.inkslate.core.ScribbleErase.DEFAULT_SENSITIVITY
        ).coerceIn(0f, 1f)
        calibratedScribbleSpeed = if (sp.contains(K_SCRIBBLE_SPEED)) {
            sp.getFloat(K_SCRIBBLE_SPEED, 240f).takeIf { it.isFinite() }?.coerceIn(80f, 2000f)
        } else null
        visibleLayerMask = AnnotationLayers.mixerMask(
            sp.getInt(K_VISIBLE_LAYERS, sp.getInt(K_ACTIVE_LAYERS, AnnotationLayers.ONE))
        )
        val savedRecordingLayer = sp.getInt(K_RECORD_LAYERS, visibleLayerMask)
        recordLayerMask = AnnotationLayers.recordingLayer(savedRecordingLayer)
        if (!sp.contains(K_RECORD_LAYERS) || savedRecordingLayer != recordLayerMask) {
            sp.edit().putInt(K_RECORD_LAYERS, recordLayerMask).apply()
        }
        layerOpacities = sp.getString(K_LAYER_OPACITIES, null)
            ?.split(',')?.mapNotNull { it.toFloatOrNull()?.coerceIn(0f, 1f) }
            ?.takeIf { it.size == 3 } ?: listOf(1f, 1f, 1f)
        cropMargins = sp.getBoolean(K_CROP, false)
        flingEnabled = sp.getBoolean(K_FLING, true)
        rememberView = sp.getBoolean(K_REMEMBER_VIEW, true)
        keepScreenOn = sp.getBoolean(K_KEEP_AWAKE, true)
        fullscreenOnHome = sp.getBoolean(K_FULLSCREEN_HOME, false)
        rightHanded = sp.getBoolean(K_RIGHT_HANDED, true)
        // Both barrel buttons are their own pen now, and nothing in the UI can change that, so
        // an older install's saved ERASE is deliberately not read back - it would leave the
        // barrel rubbing out with no control left to turn it off.
        stylusButton = StylusButtonAction.PROFILE
        stylusButton2 = StylusButtonAction.PROFILE
        flingScale = sp.getFloat(K_FLING_SCALE, 1.35f)
        tableRows = sp.getInt(K_ROWS, 3)
        tableCols = sp.getInt(K_COLS, 3)
    }

    fun persistNow() = persist()

    private fun loadPresets(): List<Preset> {
        val raw = sp.getString(K_PRESETS, null) ?: return Preset.defaults
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { presetFromJson(arr.getJSONObject(it)) }
                .ifEmpty { Preset.defaults }
        }.getOrDefault(Preset.defaults)
    }

    private fun storePresets() {
        val arr = JSONArray()
        presets.forEach { arr.put(it.toJson()) }
        sp.edit().putString(K_PRESETS, arr.toString()).apply()
    }

    private fun loadColors(key: String): List<Int> =
        (sp.getString(key, null) ?: "")
            .split(',').mapNotNull { it.trim().toIntOrNull() }

    companion object {
        private const val K_PEN = "cfg_pen"
        private const val K_TOUCH = "cfg_touch"
        private const val K_AUTO = "auto_switch"
        private const val K_PRESSURE = "pressure"
        private const val K_SNAP = "snap"
        private const val K_LASSO = "lasso"
        private const val K_SNAP_TEXT = "snap_text"
        private const val K_QUICK_WHEEL = "quick_action_wheel"
        private const val K_QUICK_WHEEL_ACTIONS = "quick_action_wheel_actions"
        private const val K_LAYER_WHEEL_MIGRATED = "layer_quick_wheel_migrated"
        private const val K_SCRIBBLE_ERASE = "scribble_erase"
        private const val K_SCRIBBLE_SENSITIVITY = "scribble_sensitivity"
        private const val K_SCRIBBLE_SPEED = "scribble_minimum_speed_dp_per_second"
        private const val K_ACTIVE_LAYERS = "annotation_layers"
        private const val K_VISIBLE_LAYERS = "visible_annotation_layers"
        private const val K_RECORD_LAYERS = "record_annotation_layers"
        private const val K_LAYER_OPACITIES = "annotation_layer_opacities"
        private const val K_CROP = "crop_margins"
        private const val K_FLING = "fling"
        private const val K_REMEMBER_VIEW = "remember_view"
        private const val K_KEEP_AWAKE = "keep_awake"
        private const val K_FULLSCREEN_HOME = "fullscreen_on_home"
        private const val K_RIGHT_HANDED = "right_handed"
        private const val K_STYLUS_BUTTON = "stylus_button"
        private const val K_STYLUS_BUTTON_2 = "stylus_button_2"
        private const val K_MOUSE_SEEN = "mouse_seen"
        private const val K_MOUSE = "cfg_mouse"
        private const val K_MOUSE_RIGHT = "cfg_mouse_right"
        private const val K_BTN1 = "cfg_button1"
        private const val K_BTN2 = "cfg_button2"
        private const val K_BTN1_SEEN = "button1_seen"
        private const val K_BTN_HARDWARE = "button_hardware"
        private const val K_DYNAMIC_HINT = "dynamic_width_hint_seen"
        private const val K_BTN2_SEEN = "button2_seen"
        private const val K_SHELF = "stamp_shelf"
        private const val K_FLING_SCALE = "fling_scale"
        private const val K_ROWS = "rows"
        private const val K_COLS = "cols"
        private const val K_PRESETS = "presets"
        private const val K_COLORS = "custom_colors"
        private const val K_PALETTE_COLORS = "palette_colors"
        private const val K_LAST_PALETTE = "last_palette"
        private const val K_SHOW_MIXER = "show_layer_mixer"
        private const val K_TOOL_PANEL = "tool_panel"

        /**
         * Selectable pen widths.
         *
         * A finite ladder rather than a continuous range, for two reasons the continuous slider
         * got wrong: a hairline and a fine liner are less than a tenth of a point apart, so a
         * linear pixel-per-point slider could not address them at all, and nothing you picked
         * could be picked again. Stops are dense where nibs actually live and coarse where the
         * difference stops mattering.
         */
        /**
         * Widths, eraser radii and the palette all come from `:core`, shared with the Windows
         * build. A ladder that differed between the two would mean a width picked on one could
         * not be picked again on the other; a palette that differed would mean a document marked
         * up in the app's own red opened somewhere with no way to match it.
         */
        val WIDTHS = com.inkslate.core.Palette.WIDTHS
        val ERASER_SIZES = com.inkslate.core.Palette.ERASER_SIZES
        val PALETTE = com.inkslate.core.Palette.COLORS

        /** Index of the ladder stop nearest [value]. */
        fun stopIndex(ladder: FloatArray, value: Float): Int =
            com.inkslate.core.Palette.stopIndex(ladder, value)
    }
}

/**
 * The workspace's one set of tools, when there is a workspace to hold it.
 *
 * Every open document draws with the same pens, and Settings edits those same pens - a second
 * instance would only catch up with a change the next time it was created.
 */
val LocalToolState = androidx.compose.runtime.staticCompositionLocalOf<ToolState?> { null }

/** The workspace's tools, or a fresh set for a screen shown outside one. */
@Composable
fun rememberToolState(context: Context = LocalContext.current): ToolState =
    LocalToolState.current ?: remember { ToolState(context) }
