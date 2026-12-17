package com.inkslate.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.inkslate.core.Stroke
import com.inkslate.core.TableCells

@Composable
fun TableEditor(table: Stroke, row: Int = 0, col: Int = 0, dismiss: () -> Unit, apply: (Stroke) -> Unit) {
    var draft by remember(table) { mutableStateOf(table) }
    val horizontal = rememberScrollState()
    val vertical = rememberLazyListState(row)
    val focus = remember { FocusRequester() }
    val cellWidth = 132.dp
    val offset = with(LocalDensity.current) { (cellWidth * col).roundToPx() }
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(14.dp)) {
                Text("Edit table", style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    Dimension("Rows", draft.rows, TableCells.resize(draft, draft.rows - 1, draft.cols),
                        { TableCells.resize(draft, draft.rows + 1, draft.cols) }) { draft = it }
                    Dimension("Columns", draft.cols, TableCells.resize(draft, draft.rows, draft.cols - 1),
                        { TableCells.resize(draft, draft.rows, draft.cols + 1) }) { draft = it }
                }
                LazyColumn(Modifier.weight(1f, fill = false).horizontalScroll(horizontal), state = vertical) {
                    items(draft.rows) { r ->
                        Row {
                            repeat(draft.cols) { c ->
                                val selected = r == row && c == col
                                OutlinedTextField(
                                    value = draft.cells.getOrNull(r * draft.cols + c).orEmpty(),
                                    onValueChange = { draft = TableCells.set(draft, r, c, it) },
                                    label = { Text("R" + (r + 1) + " · C" + (c + 1)) }, singleLine = true,
                                    modifier = Modifier.width(cellWidth).padding(2.dp)
                                        .then(if (selected) Modifier.focusRequester(focus) else Modifier)
                                )
                                if (selected) LaunchedEffect(table) {
                                    horizontal.scrollTo(offset)
                                    focus.requestFocus()
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = dismiss) { Text("Cancel") }
                    Button(enabled = draft != table, onClick = {
                        apply(draft.copy(updatedUtc = System.currentTimeMillis()))
                    }) { Text("Apply") }
                }
            }
        }
    }
}

@Composable
private fun Dimension(label: String, value: Int, smaller: Stroke?, larger: () -> Stroke?, change: (Stroke) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        IconButton(enabled = smaller != null, onClick = { smaller?.let(change) }) { Text("−") }
        Text(value.toString())
        IconButton(enabled = value < 20, onClick = { larger()?.let(change) }) { Text("+") }
    }
}
