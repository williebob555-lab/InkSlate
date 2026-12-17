package com.inkslate.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File

/** Only storage access, thumbnail decoding and system actions need a platform implementation. */
@Composable
fun <T> FolderContents(
    directory: File, roots: List<Pair<String, File>>, recents: List<File>,
    entries: List<T>, loading: Boolean, fileOf: (T) -> File,
    openFolder: (File) -> Unit, openDocument: (File) -> Unit, modifier: Modifier = Modifier,
    tile: @Composable (T, () -> Unit) -> Unit
) {
    var query by remember(directory) { mutableStateOf("") }
    val filtered = remember(entries, query) {
        if (query.isBlank()) entries else entries.filter { fileOf(it).name.contains(query.trim(), ignoreCase = true) }
    }
    Column(modifier.fillMaxSize()) {
        RootsRow(roots, openFolder)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            label = { Text("Search this folder") }, singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear search") }
            })
        if (recents.isNotEmpty() && query.isBlank()) {
            SectionLabel("Recent")
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recents, key = { it.absolutePath }) { file -> RecentChip(file, openDocument) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        when {
            loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            filtered.isEmpty() && query.isNotBlank() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("No matching files or folders")
            }
            entries.isEmpty() -> EmptyFolder()
            else -> key(directory, query) {
                LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 132.dp), contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(filtered, key = { fileOf(it).absolutePath }) { entry ->
                        tile(entry) {
                            val file = fileOf(entry)
                            if (file.isDirectory) openFolder(file) else openDocument(file)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun RootsRow(roots: List<Pair<String, File>>, onPick: (File) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(roots) { (label, path) ->
            Card(
                onClick = { onPick(path) },
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Folder, null, Modifier.size(16.dp))
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun RecentChip(file: File, onClick: (File) -> Unit) {
    Card(onClick = { onClick(file) }, modifier = Modifier.height(40.dp)) {
        Row(
            Modifier.padding(horizontal = 10.dp).fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                if (file.extension.equals("pdf", true)) Icons.Default.PictureAsPdf
                else Icons.Default.Image,
                null, Modifier.size(15.dp)
            )
            Text(
                file.name, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 150.dp)
            )
        }
    }
}

@Composable
private fun EmptyFolder() {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.Folder, null,
                Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "Nothing to open here",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(
                "PDFs and images only",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
