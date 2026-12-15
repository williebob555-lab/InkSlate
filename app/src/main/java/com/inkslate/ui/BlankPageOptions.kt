package com.inkslate.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.inkslate.pdf.BlankDocumentFactory
import com.inkslate.pdf.BlankDocumentFactory.Background

/**
 * Everything that describes a piece of blank paper.
 *
 * Deliberately not [BlankDocumentFactory.Spec]: that carries a filename and a page count, which a
 * page being inserted into an existing document has no use for. This is the part the two share.
 */
data class PaperStyle(
    val background: Background = Background.PLAIN,
    val paperColor: Int = android.graphics.Color.WHITE,
    val lineColor: Int = com.inkslate.core.PaperSpec.RULING,
    val spacing: Float = 24f
)

/**
 * The same paper, as the shared page plan describes it.
 *
 * The plan travels between the two builds' page-management code, so it names its pattern by
 * string rather than by either platform's enum - which also means a pattern this build has never
 * heard of survives a rearrangement instead of quietly becoming plain paper.
 */
fun PaperStyle.toSpec() = com.inkslate.core.PaperSpec(
    background = background.name,
    paperColor = paperColor,
    lineColor = lineColor,
    spacing = spacing
)

fun com.inkslate.core.PaperSpec.toStyle() = PaperStyle(
    background = runCatching { Background.valueOf(background) }.getOrDefault(Background.PLAIN),
    paperColor = paperColor,
    lineColor = lineColor,
    spacing = spacing
)

/**
 * The paper controls, shared by "New document" and "Insert pages".
 *
 * One composable rather than two sets of chips and swatches. A page added to a document you are
 * already writing in is the same kind of decision as the page you started with - and when the two
 * screens offered different options, the inserted page was the one that came out wrong.
 */
@Composable
fun BlankPaperOptions(
    style: PaperStyle,
    onChange: (PaperStyle) -> Unit,
    onPickColour: (target: PaperTarget, initial: Int) -> Unit,
    /** Offered when there are pages to match: whether it is chosen, and choosing it. */
    match: Pair<Boolean, () -> Unit>? = null
) {
    OptionLabel("Background")
    OptionWrapRow {
        match?.let { (on, choose) -> OptionChip("Match document", on, choose) }
        Background.entries.filterNot { it == Background.NOTE_GRID }.forEach { b ->
            OptionChip(b.label, match?.first != true && style.background == b) { onChange(style.copy(background = b)) }
        }
    }

    // Matching settles the rest. Picking a background starts from it and opens them up.
    if (match?.first == true) return

    OptionLabel("Paper")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { CustomSwatch { onPickColour(PaperTarget.PAPER, style.paperColor) } }
        items(BlankDocumentFactory.PAPER_COLORS) { c ->
            Swatch(Color(c), style.paperColor == c) { onChange(style.copy(paperColor = c)) }
        }
    }

    if (style.background != Background.PLAIN) {
        OptionLabel("Ruling colour")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { CustomSwatch { onPickColour(PaperTarget.RULING, style.lineColor) } }
            items(BlankDocumentFactory.LINE_COLORS) { c ->
                Swatch(Color(c), style.lineColor == c) { onChange(style.copy(lineColor = c)) }
            }
        }

        OptionLabel("Spacing: " + com.inkslate.editor.spacingInWords(style.toSpec()))
        Slider(
            value = style.spacing,
            onValueChange = { onChange(style.copy(spacing = it)) },
            valueRange = 8f..60f
        )
    }
}

/** Which colour the full picker was opened for. */
enum class PaperTarget { PAPER, RULING }

/** The whole page in proportion, ruled as it will be. */
@Composable
fun PaperPreview(style: PaperStyle, modifier: Modifier = Modifier, pageWidth: Float = 612f, pageHeight: Float = 792f) =
    com.inkslate.editor.PaperPage(style.toSpec(), pageWidth, pageHeight, modifier)

// ---- the shared bits of chrome -----------------------------------------------

@Composable
fun OptionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    )
}

/** Simple flow layout so option chips wrap instead of scrolling out of reach. */
@Composable
fun OptionWrapRow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) { content() }
}

@Composable
fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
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

@Composable
fun Swatch(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
                CircleShape
            )
            .clickable(onClick = onClick)
    )
}

/** A swatch that opens the full picker rather than selecting a fixed colour. */
@Composable
fun CustomSwatch(onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "+",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
