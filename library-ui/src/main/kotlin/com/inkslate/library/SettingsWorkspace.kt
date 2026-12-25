package com.inkslate.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private const val MUSIC = "Music & library"

fun settingsCategories(music: Boolean) = buildList {
    if (music) add(MUSIC)
    addAll(listOf("Appearance", "Saving", "Reading & annotation", "Devices", "Storage & files", "Updates & diagnostics"))
}

/** One category selection, one scrollable body on desktop and Android. */
@Composable
fun SettingsWorkspace(
    categories: List<String>, selected: String, onSelected: (String) -> Unit,
    modifier: Modifier = Modifier, content: @Composable () -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= 720.dp) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(200.dp).verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEach { category ->
                        TextButton(onClick = { onSelected(category) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(settingsCategoryIcon(category), null,
                                tint = if (category == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 8.dp))
                            Text(category, color = if (category == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                style = if (category == selected) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                key(selected) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { content() }
                }
            }
        } else if (MUSIC in categories) {
            // InkSheets on a phone: the categories by name, then one of them with the way back.
            // Asked for one by name, it is there at once; opened plainly, the list is.
            var inside by rememberSaveable { mutableStateOf(selected != categories.first()) }
            if (!inside) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                categories.forEach { category ->
                    Row(Modifier.fillMaxWidth().clickable { onSelected(category); inside = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(settingsCategoryIcon(category), null, tint = MaterialTheme.colorScheme.primary)
                        Text(category, Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.bodyLarge)
                        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            } else Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().clickable { inside = false }.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to settings", tint = MaterialTheme.colorScheme.primary)
                    Text(selected, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                }
                HorizontalDivider()
                key(selected) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { content() }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                val navigation = rememberLazyListState()
                LaunchedEffect(selected) { navigation.scrollToItem(categories.indexOf(selected).coerceAtLeast(0)) }
                LazyRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), state = navigation,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { category ->
                        FilterChip(selected = category == selected, onClick = { onSelected(category) }, label = { Text(category) },
                            leadingIcon = { Icon(settingsCategoryIcon(category), null) })
                    }
                }
                HorizontalDivider()
                key(selected) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { content() }
                }
            }
        }
    }
}

private fun settingsCategoryIcon(category: String): ImageVector = when (category) {
    MUSIC -> Icons.Default.MusicNote
    "Appearance" -> Icons.Default.Palette
    "Saving" -> Icons.Default.Save
    "Reading & annotation" -> Icons.Default.MenuBook
    "Devices" -> Icons.Default.Devices
    "Storage & files" -> Icons.Default.Folder
    else -> Icons.Default.SystemUpdate
}
