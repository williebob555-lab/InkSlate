package com.inkslate.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Data only: a downloaded design can select supported values, never execute code. */
@Serializable
data class DesignConfig(
    val schemaVersion: Int = 1,
    val revision: Int = 0,
    val summary: String = "Built-in design",
    val chrome: Chrome = Chrome(),
    val mixer: Mixer = Mixer(),
    val carousel: Carousel = Carousel(),
    val colors: Colors = Colors(),
    val wheel: Wheel = Wheel(),
    val scribble: Scribble = Scribble(),
    val noteGrid: NoteGridControls = NoteGridControls(),
    val theme: Theme = Theme(),
    val circuit: Circuit = Circuit()
) {
    @Serializable data class Chrome(
        val tabMinWidthDp: Float = 96f,
        val tabMaxWidthDp: Float = 220f,
        val tabContentInsetDp: Float = 8f,
        val floatingTopGapDp: Float = 4f,
        val tabHeightDp: Float = 44f,
        val tabShoulderFraction: Float = .32f,
        val selectedTint: Float = .24f
    )
    @Serializable data class Mixer(
        val visibilityHeightDp: Float = 24f,
        val actionHeightDp: Float = 28f,
        val minimumFaderHeightDp: Float = 48f,
        val controlWidthDp: Float = 34f,
        val minimumChannelWidthDp: Float = 62f,
        val channelGapDp: Float = 6f,
        val minimumPenWidthDp: Float = 380f
    )
    /** The tabbed panels beside the pen controls: brush, colors, layers and input. */
    @Serializable data class Carousel(
        val widthFraction: Float = .37f,
        val minimumWidthDp: Float = 296f,
        val maximumWidthDp: Float = 560f,
        val tabWidthDp: Float = 24f,
        val contentHeightDp: Float = 98f,
        val swatchSizeDp: Float = 40f,
        /** How far the tabs stand over the document. [tabWidthDp] is the least width of one. */
        val tabHeightDp: Float = 32f,
        /**
         * The tabs, in order: Brush, Colors, Layers, Input, View, Clipboard. A published design
         * may leave the last out, as those from before there was a Clipboard do: see [tabColor].
         */
        val tabColors: List<String> = listOf("#F7C325", "#F4714A", "#B57BEA", "#5AA9F2", "#63C56B", "#F29AC0")
    ) {
        fun tabColor(index: Int): String = tabColors.getOrNull(index) ?: Carousel().tabColors[index]
    }
    @Serializable data class NamedPalette(val name: String, val colors: List<String>)
    /** Curated sets offered in the Colors panel. The always-visible colors are not among these. */
    @Serializable data class Colors(val palettes: List<NamedPalette> = CURATED_PALETTES)
    @Serializable data class Wheel(
        val actionSizeDp: Float = 40f,
        val mainRadiusDp: Float = 54f,
        val activationRadiusDp: Float = 44f,
        val colorRadiusDp: Float = 108f,
        val colorDotDp: Float = 27f,
        val sizeTrackStartDp: Float = 74f,
        val sizeTrackLengthDp: Float = 190f,
        val colorArcDegrees: Float = 58f,
        val submenuEntryDegrees: Float = 15f,
        val layerTrackStartDp: Float = 74f,
        val layerTrackLengthDp: Float = 120f,
        val layerEntryAngleDegrees: Float = 45f,
        val layerLaneHalfAngleDegrees: Float = 22f,
        val palette: List<String> = listOf("#111827", "#2563EB", "#7C3AED", "#DC2626", "#F59E0B", "#16A34A", "#0891B2", "#FDE047", "#FFFFFF")
    )
    @Serializable data class Scribble(
        val maxCorridorRatio: Float = .85f,
        val minTraversals: Int = 3,
        val minSpan: Float = 4f,
        val minTravelRatio: Float = 3.4f,
        val allowDrifting: Boolean = true,
        val minimumSpeedDpPerSecond: Float = 240f
    )
    @Serializable data class Theme(
        val darkAccent: String = "#3B82F6",
        val lightAccent: String = "#1D4ED8",
        val darkBackground: String = "#14171B",
        val lightBackground: String = "#F6F7F9"
    )
    @Serializable data class NoteGridControls(
        val controlSizeDp: Float = 28f,
        val touchTargetSizeDp: Float = 40f,
        val edgeOffsetDp: Float = 20f,
        /** How close to a row's edge a dragged section must be let go to become a topic of its own. */
        val newTopicEdgeDp: Float = 28f
    )

    /** Electronics mode drawing, in page points (1/72 inch), so it prints the same size everywhere. */
    @Serializable data class Circuit(
        val lineWidthPt: Float = 1.6f,
        val labelSizePt: Float = 10f,
        val junctionDotPt: Float = 5f,
        /** Snap spacing. Most symbols put their pins 24 pt from the middle, so a divisor of 24 keeps them on it. */
        val gridPitchPt: Float = 8f,
        /** Radius of the hop a wire makes over another it crosses without joining. */
        val hopRadiusPt: Float = 3f
    )

    /** Reject a whole candidate instead of silently installing a partly broken design. */
    fun validated(): DesignConfig = apply {
        require(schemaVersion == 1) { "This design requires a different app build." }
        require(revision >= 0 && summary.length <= 400)
        fun range(value: Float, low: Float, high: Float) = require(value.isFinite() && value in low..high) { "Design value outside supported range: $value" }
        with(chrome) {
            range(tabMinWidthDp, 80f, 240f); range(tabMaxWidthDp, tabMinWidthDp, 400f)
            range(tabContentInsetDp, 4f, 24f); range(floatingTopGapDp, 0f, 16f)
            range(tabHeightDp, 40f, 64f); range(tabShoulderFraction, .1f, .4f); range(selectedTint, 0f, 1f)
            require(tabMaxWidthDp >= 48f + 2f * (tabContentInsetDp + tabHeightDp * tabShoulderFraction)) { "Tabs are too narrow for their icons and shoulders." }
        }
        with(mixer) {
            range(visibilityHeightDp, 20f, 32f); range(actionHeightDp, 24f, 36f); range(minimumFaderHeightDp, 40f, 100f)
            range(controlWidthDp, 28f, 40f)
            range(minimumChannelWidthDp, controlWidthDp + 28f, 70f)
            range(channelGapDp, 2f, 8f)
            range(minimumPenWidthDp, 180f, 480f)
        }
        with(carousel) {
            range(widthFraction, .2f, .5f)
            range(minimumWidthDp, 240f, 400f); range(maximumWidthDp, minimumWidthDp, 800f)
            range(tabWidthDp, 18f, 40f); range(tabHeightDp, 24f, 48f); range(contentHeightDp, 60f, 180f); range(swatchSizeDp, 20f, 40f)
            require(tabColors.size in 5..6) { "Expected five or six tab colors." }; tabColors.forEach(::argb)
        }
        with(colors) {
            require(palettes.size in 1..24) { "Expected 1 to 24 palettes." }
            require(palettes.map { it.name }.distinct().size == palettes.size) { "Palette names must differ." }
            palettes.forEach {
                require(it.name.isNotBlank() && it.name.length <= 24) { "Palette names must be 1 to 24 characters." }
                require(it.colors.size in 2..12) { "Palettes hold 2 to 12 colors." }
                require(it.colors.map(::argb).distinct().size == it.colors.size) { "A palette repeats a color." }
            }
        }
        with(wheel) {
            range(actionSizeDp, 28f, 64f); range(mainRadiusDp, 40f, 100f); range(activationRadiusDp, 20f, mainRadiusDp)
            range(colorRadiusDp, mainRadiusDp + 20f, 200f); range(colorDotDp, 16f, 40f)
            range(sizeTrackStartDp, activationRadiusDp, 150f); range(sizeTrackLengthDp, 60f, 300f)
            range(colorArcDegrees, 20f, 90f); range(submenuEntryDegrees, 5f, 35f)
            range(layerTrackStartDp, activationRadiusDp, 150f); range(layerTrackLengthDp, 60f, 240f)
            range(layerEntryAngleDegrees, -180f, 180f); range(layerLaneHalfAngleDegrees, 5f, 35f)
            require(palette.size in 2..16); palette.forEach(::argb)
        }
        with(scribble) {
            range(maxCorridorRatio, .3f, 2f); require(minTraversals in 2..8)
            range(minSpan, 2f, 30f); range(minTravelRatio, 2f, 10f)
            range(minimumSpeedDpPerSecond, 80f, 2000f)
        }
        with(theme) { listOf(darkAccent, lightAccent, darkBackground, lightBackground).forEach(::argb) }
        with(noteGrid) {
            range(controlSizeDp, 20f, 48f)
            range(touchTargetSizeDp, controlSizeDp, 64f)
            range(edgeOffsetDp, controlSizeDp / 2f, 48f)
            range(newTopicEdgeDp, 8f, 96f)
        }
        with(circuit) {
            range(lineWidthPt, .5f, 4f); range(labelSizePt, 6f, 20f)
            range(junctionDotPt, lineWidthPt * 2f, 10f); range(gridPitchPt, 2f, 24f); range(hopRadiusPt, 1f, 8f)
        }
    }

    companion object {
        /**
         * Eight colors each, ordered so neighbors are easy to tell apart or, in the single-hue
         * sets, run dark to light. All but the last two are dark enough to read on white paper;
         * Okabe-Ito is the published set that stays distinct under common color blindness.
         */
        private val CURATED_PALETTES = listOf(
            NamedPalette("Fountain ink", listOf("#1F2937", "#1E3A8A", "#0F766E", "#166534", "#92400E", "#9F1239", "#6B21A8", "#475569")),
            NamedPalette("Vivid", listOf("#E6194B", "#F58231", "#D99A00", "#2E9E44", "#00A0A0", "#4363D8", "#911EB4", "#E0249A")),
            NamedPalette("Color-blind safe", listOf("#000000", "#E69F00", "#56B4E9", "#009E73", "#F0E442", "#0072B2", "#D55E00", "#CC79A7")),
            NamedPalette("Muted", listOf("#5B6C8F", "#5F8575", "#A8763E", "#A65D57", "#8A6FA0", "#4F8A8B", "#85854F", "#6E7075")),
            NamedPalette("Ocean", listOf("#03045E", "#023E8A", "#0077B6", "#0096C7", "#264653", "#0B7285", "#2A9D8F", "#5FA8D3")),
            NamedPalette("Forest", listOf("#081C15", "#1B4332", "#2D6A4F", "#40916C", "#606C38", "#8A9A3B", "#7F5539", "#B08968")),
            NamedPalette("Sunset", listOf("#5F0F40", "#9A031E", "#D00000", "#E85D04", "#F48C06", "#C9184A", "#B5179E", "#7B2CBF")),
            NamedPalette("Earth", listOf("#3E2723", "#6D4C41", "#9C6644", "#BC6C25", "#9B2226", "#6B705C", "#4A5240", "#A0785A")),
            NamedPalette("Highlighters", listOf("#FFF176", "#FFD54F", "#FFAB91", "#F48FB1", "#CE93D8", "#90CAF9", "#80DEEA", "#A5D6A7")),
            NamedPalette("Dark paper", listOf("#FFFFFF", "#FDE68A", "#FCA5A5", "#F9A8D4", "#C4B5FD", "#93C5FD", "#67E8F9", "#86EFAC"))
        )
        val json = Json { ignoreUnknownKeys = false; encodeDefaults = true; prettyPrint = true }
        @Volatile var current = DesignConfig()
            private set
        fun install(config: DesignConfig) { current = config.validated() }
        fun parse(text: String): DesignConfig {
            require(text.length <= 65536) { "Design file is too large." }
            return json.decodeFromString<DesignConfig>(text).validated()
        }
        fun argb(hex: String): Int {
            require(Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?").matches(hex)) { "Expected #RRGGBB or #AARRGGBB." }
            return (if (hex.length == 7) 0xff000000L or hex.drop(1).toLong(16) else hex.drop(1).toLong(16)).toInt()
        }
    }
}
