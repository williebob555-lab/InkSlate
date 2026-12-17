package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.InkDocument
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.SheetValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import com.inkslate.core.OutlineEntry

enum class NavigatorTab(val label: String) {
    PAGES("Pages"), CONTENTS("Contents"), BOOKMARKS("Bookmarks"), FIND("Find")
}

/** One sheet and one active destination. A pending page plan must survive a stray tab press. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentNavigator(
    active: NavigatorTab, change: (NavigatorTab?) -> Unit,
    body: @Composable (NavigatorTab, (Boolean) -> Unit) -> Unit
) {
    var pending by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf<NavigatorTab?>(null) }
    fun go(next: NavigatorTab?) {
        if (next == active) return
        if (pending) {
            destination = next
            confirm = true
        } else change(next)
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = {
        if (it == SheetValue.Hidden && pending) {
            destination = null
            confirm = true
            false
        } else true
    })
    ModalBottomSheet(onDismissRequest = { go(null) }, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    WorkspaceTabs(NavigatorTab.entries.map { it.label }, active.label) { label ->
                        go(NavigatorTab.entries.first { it.label == label })
                    }
                }
                IconButton(onClick = { go(null) }) { Icon(Icons.Default.Close, "Close navigation") }
            }
            HorizontalDivider()
            body(active) { pending = it }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Discard page changes?") },
        text = { Text("Your page arrangement has not been applied.") },
        confirmButton = {
            TextButton(onClick = { confirm = false; pending = false; change(destination) }) { Text("Discard") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep editing") } }
    )
}

@Composable
fun NavigationList(
    pageCount: Int,
    currentPage: Int,
    outline: List<OutlineEntry>?,
    bookmarks: List<InkDocument.Bookmark>,
    onGoToPage: (Int) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    showContents: Boolean
) {
    var jumpText by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = jumpText,
                onValueChange = { v -> jumpText = v.filter { it.isDigit() }.take(6) },
                label = { Text("Go to page") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                supportingText = { Text("1 to $pageCount") },
                modifier = Modifier.weight(1f)
            )
            TextButton(
                enabled = jumpText.toIntOrNull()?.let { it in 1..pageCount } == true,
                onClick = { jumpText.toIntOrNull()?.let { onGoToPage(it - 1) } }
            ) { Text("Go") }
        }

        HorizontalDivider()

        // Null means "still reading the outline", empty means "this PDF has none". Two plain
        // values rather than a smart cast, which does not hold across independent branches.
        val loadingOutline = outline == null
        val entries = outline.orEmpty()
        when {
            showContents && loadingOutline -> Centered { CircularProgressIndicator() }

            showContents && entries.isEmpty() -> Centered {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.MenuBook, null,
                        Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "This PDF has no table of contents",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        "Bookmark pages yourself instead.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            showContents -> LazyColumn(
                state = androidx.compose.foundation.lazy.rememberLazyListState(
                    com.inkslate.core.PageLists.startAt(entries.map { it.pageIndex }, currentPage)
                ),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(entries) { entry ->
                    OutlineRow(entry, currentPage) {
                        if (entry.isResolvable) onGoToPage(entry.pageIndex)
                    }
                }
            }

            bookmarks.isEmpty() -> Centered {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.BookmarkBorder, null,
                        Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "No bookmarks yet",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        "Bookmarks are stored in the file, so they follow it to your other " +
                            "devices.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            }

            else -> LazyColumn(
                state = androidx.compose.foundation.lazy.rememberLazyListState(
                    com.inkslate.core.PageLists.startAt(bookmarks.map { it.page }, currentPage)
                ),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(bookmarks) { bm ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onGoToPage(bm.page) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Bookmark, null,
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(
                                bm.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "Page ${bm.page + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onRemoveBookmark(bm.page) }) {
                            Icon(Icons.Default.Close, "Remove bookmark", Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutlineRow(entry: OutlineEntry, currentPage: Int, onClick: () -> Unit) {
    val onThisPage = entry.pageIndex == currentPage
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                if (onThisPage) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface
            )
            .clickable(enabled = entry.isResolvable, onClick = onClick)
            .padding(start = (16 + entry.depth * 14).dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            entry.title,
            style = if (entry.depth == 0) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.bodySmall,
            color = when {
                !entry.isResolvable -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                onThisPage -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (entry.isResolvable) {
            Text(
                "${entry.pageIndex + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) { content() }
}

/** Prompt for a bookmark label, pre-filled with the page number. */
@Composable
fun BookmarkDialog(page: Int, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var label by remember { mutableStateOf("Page ${page + 1}") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bookmark page ${page + 1}") },
        text = {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(enabled = label.isNotBlank(), onClick = { onConfirm(label.trim()) }) {
                Text("Add")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun <T> FindInDocument(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    hits: List<T>,
    searching: Boolean,
    progressPage: Int,
    pageCount: Int,
    onGoToHit: (T) -> Unit,
    pageOf: (T) -> Int,
    snippetOf: (T) -> String,
    submitted: Boolean
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                readOnly = searching,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (!searching && query.isNotBlank()) onSearch() }),
                label = { Text("Find in document") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                modifier = Modifier.weight(1f).focusRequester(focus)
            )
            TextButton(enabled = query.isNotBlank() && !searching, onClick = onSearch) {
                Text("Find")
            }
        }

        if (searching) {
            LinearProgressIndicator(
                progress = { if (pageCount > 0) (progressPage + 1f) / pageCount else 0f },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
            Text(
                "Searching page ${progressPage + 1} of $pageCount, ${hits.size} found",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        } else if (hits.isNotEmpty()) {
            Text(
                "${hits.size} result" + (if (hits.size == 1) "" else "s"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        when {
            hits.isEmpty() && !searching && submitted && query.isNotBlank() -> Box(
                Modifier.fillMaxWidth().height(160.dp), Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No matches", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Scanned PDFs have no text layer to search.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            hits.isEmpty() && !searching -> Box(
                Modifier.fillMaxWidth().height(160.dp), Alignment.Center
            ) {
                Text(
                    "Type a word or phrase",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            else -> LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                itemsIndexed(hits) { _, hit ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onGoToHit(hit) }
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(
                            "Page ${pageOf(hit) + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(snippetOf(hit), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                }
            }
        }
    }
}
