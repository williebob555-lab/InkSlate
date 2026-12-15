package com.inkslate.desktop

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inkslate.desktop.BlankDocumentFactory.PageSize

/**
 * What to insert, when adding blank pages to a document that already exists.
 *
 * The paper controls are the same composable the New-document screen uses, so a page added
 * halfway through a set of notes can be exactly the paper you would have started them on. What
 * differs is only what has to: the size defaults to matching the document rather than to Letter,
 * because a page that does not match the ones around it is almost never what was meant.
 */
@Composable
fun InsertPagesDialog(
    /** The size of the document's own pages, offered as the default. */
    documentWidth: Float,
    documentHeight: Float,
    /** The style last used in this sheet, so adding a second matching page is one tap. */
    initial: PaperStyle,
    /** The paper of the page it goes beside, or null until that has been worked out. */
    match: PaperStyle?,
    /** Start on matching it: so until some other paper has been chosen here. */
    matchFirst: Boolean,
    insertAfter: Int?,
    /**
     * Set when changing the paper of a blank page already in the plan, rather than adding pages.
     * The same controls; only the count goes, because there is exactly one page being changed.
     */
    editingPage: Int? = null,
    onDismiss: () -> Unit,
    onInsert: (count: Int, width: Float, height: Float, paper: PaperStyle, matched: Boolean) -> Unit
) {
    var chosen by remember { mutableStateOf(initial) }
    var matching by remember { mutableStateOf(matchFirst) }
    val paper = if (matching) match ?: PaperStyle() else chosen
    var count by remember { mutableStateOf(1) }
    // null means "match the document", which is the default and usually the whole answer
    var size by remember { mutableStateOf<PageSize?>(null) }

    val width = size?.width ?: documentWidth
    val height = size?.height ?: documentHeight

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    editingPage != null -> "Paper for page ${editingPage + 1}"
                    count == 1 -> "Insert a page"
                    else -> "Insert $count pages"
                }
            )
        },
        text = {
            com.inkslate.editor.PreviewAbove(preview = {
                com.inkslate.editor.PaperScale(paper.toSpec(), width, height, pointDp = POINT_DP)
            }) {
                Text(
                    when {
                        editingPage != null -> "Not written until you apply"
                        insertAfter == null -> "Added at the end of the document"
                        else -> "Added after page ${insertAfter + 1}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )

                BlankPaperOptions(
                    style = paper,
                    onChange = { chosen = it; matching = false },
                    match = matching to { matching = true }
                )

                OptionLabel("Size")
                OptionWrapRow {
                    OptionChip(
                        "Match document (${documentWidth.toInt()}×${documentHeight.toInt()})",
                        size == null
                    ) { size = null }
                    PageSize.entries.forEach { p ->
                        OptionChip(p.label, size == p) { size = p }
                    }
                }

                if (editingPage == null) {
                    OptionLabel("How many: $count")
                    Slider(
                        value = count.toFloat(),
                        onValueChange = { count = it.toInt().coerceAtLeast(1) },
                        valueRange = 1f..50f
                    )
                }
            }
        },
        confirmButton = {
            // Not before the match is known, or the page would come out plain.
            TextButton(enabled = !matching || match != null, onClick = { onInsert(count, width, height, paper, matching) }) {
                Text(if (editingPage != null) "Done" else "Insert")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** The desktop's: 96 dp to the inch. */
private const val POINT_DP = 96f / 72f
