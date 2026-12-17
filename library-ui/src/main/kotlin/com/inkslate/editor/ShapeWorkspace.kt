package com.inkslate.editor

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.MathSymbols
import com.inkslate.core.StampShelf
import com.inkslate.core.Stamps
import com.inkslate.core.Stamps.Kind

private fun category(kind: Kind) = when (kind) {
    Kind.CUBE -> "3D"
    Kind.AXES, Kind.COORD_GRID, Kind.NUMBER_LINE -> "Graphs"
    Kind.TRIANGLE, Kind.POLYGON, Kind.ANGLE, Kind.PROTRACTOR, Kind.UNIT_CIRCLE -> "Geometry"
    else -> when (kind.group) {
        Stamps.Group.SHAPES -> "Basic"
        Stamps.Group.PLOTS, Stamps.Group.GRAPHS -> "Graphs"
        else -> kind.group.label
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShapeWorkspace(
    shelf: StampShelf, armed: Kind?, armedText: String?, symbols: Boolean,
    onArm: (Kind) -> Unit, onDisarm: () -> Unit, onSettingsFor: (Kind) -> Unit,
    onTable: () -> Unit, onOpenSettings: () -> Unit, onShowSymbols: (Boolean) -> Unit,
    onSymbol: (String) -> Unit, onBackspace: () -> Unit, onClose: () -> Unit,
    snap: Boolean, onSnap: () -> Unit, music: Boolean, onPreset: (StampShelf.Preset) -> Unit,
    preview: @Composable (Kind, Stamps.StampOptions, Modifier) -> Unit
) {
    val available = remember(music) { Kind.entries.filter { !music || it.isShape } }
    val tabs = remember(music) { listOf("Basic", "Favourites", "My Shapes") +
        available.map(::category).distinct().filterNot { it == "Basic" } }
    var active by remember { mutableStateOf(armed?.let(::category)?.takeIf { it in tabs } ?: "Basic") }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val colors = MaterialTheme.colorScheme
    val tileHeight = 50f + 32f * scale
    val tileWidth = 94f * scale
    Surface(color = colors.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    WorkspaceTabs(if (music) tabs else tabs + "Symbols", if (symbols) "Symbols" else active) {
                        if (it != "Symbols") active = it
                        onShowSymbols(it == "Symbols")
                    }
                }
                IconButton(onClick = onClose, Modifier.size(40.dp)) { Icon(Icons.Default.Close, "Close the tray") }
            }
            Row(Modifier.fillMaxWidth().height(tileHeight.dp), verticalAlignment = Alignment.CenterVertically) {
                if (symbols) {
                    val all = remember { MathSymbols.groups.flatMap { it.symbols } }
                    if (!armedText.isNullOrEmpty()) {
                        Text(armedText, Modifier.widthIn(max = 76.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = onBackspace, Modifier.size(40.dp)) {
                            Icon(Icons.AutoMirrored.Filled.Backspace, "Remove the last symbol")
                        }
                    }
                    PagedStrip(all.size, 40f, "symbols", Modifier.weight(1f), rows = 2, gapDp = 2f) { i ->
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(colors.surface)
                            .clickable { onSymbol(all[i]) }, contentAlignment = Alignment.Center) {
                            Text(all[i], style = MaterialTheme.typography.titleMedium)
                        }
                    }
                } else {
                    val entries = when (active) {
                        "My Shapes" -> shelf.presets.mapNotNull { preset ->
                            available.find { it.name == preset.kind }?.let { it to preset }
                        }
                        "Favourites" -> (shelf.pinned + shelf.recent).distinct().mapNotNull { name ->
                            available.find { it.name == name }?.let { it to null }
                        }
                        else -> available.filter { category(it) == active }.map { it to null }
                    }
                    if (entries.isEmpty()) {
                        Text(if (active == "My Shapes") "Save a design in Settings → Presets."
                            else "Pinned and recent shapes appear here.",
                            Modifier.weight(1f).padding(8.dp), style = MaterialTheme.typography.bodySmall)
                    } else key(active) {
                        PagedStrip(entries.size, tileWidth, "shapes", Modifier.weight(1f), gapDp = 5f,
                            itemHeightDp = tileHeight, reveal = entries.indexOfFirst { it.first == armed }) { i ->
                            val (kind, preset) = entries[i]
                            val options = preset?.options?.let { Stamps.sanitise(kind, it) } ?: shelf.optionsFor(kind)
                            val chosen = kind == armed && (preset == null || options == shelf.optionsFor(kind))
                            val label = preset?.name ?: kind.label
                            val outline = RoundedCornerShape(10.dp)
                            Column(Modifier.fillMaxSize().testTag("shape-" + kind.name).clip(outline)
                                .background(if (chosen) colors.primaryContainer else colors.surface)
                                .border(if (chosen) 2.dp else 1.dp,
                                    if (chosen) colors.primary else colors.outlineVariant, outline)
                                .semantics { selected = chosen }
                                .combinedClickable(onLongClickLabel = "Settings", onLongClick = {
                                    if (preset != null) onPreset(preset)
                                    onSettingsFor(kind)
                                }) {
                                    if (preset != null) onPreset(preset)
                                    else if (chosen) onDisarm() else onArm(kind)
                                }.padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                preview(kind, options, Modifier.fillMaxWidth().height(44.dp)
                                    .clip(RoundedCornerShape(7.dp)).background(Color.White))
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Column {
                        IconButton(onClick = onOpenSettings, Modifier.size(40.dp), enabled = armed != null) {
                            Icon(Icons.Default.Tune, "Settings")
                        }
                        if (!music) IconButton(onClick = onTable, Modifier.size(40.dp)) {
                            Icon(Icons.Default.GridOn, "Table")
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!music) IconButton(onClick = { onShowSymbols(true) }, Modifier.size(40.dp)) {
                            Icon(Icons.Default.Functions, "Symbols")
                        }
                        FilterChip(selected = snap, onClick = onSnap, label = { Text("Snap") })
                    }
                }
            }
        }
    }
}

@Composable
fun StampPresets(
    shelf: StampShelf, kind: Kind, options: Stamps.StampOptions,
    update: ((StampShelf) -> StampShelf) -> Unit, apply: (Stamps.StampOptions) -> Unit
) {
    var name by remember(kind) { mutableStateOf("") }
    var removing by remember { mutableStateOf<StampShelf.Preset?>(null) }
    val exists = shelf.presets.any { it.name.equals(name.trim(), true) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.weight(1f),
            label = { Text("Preset name") }, singleLine = true)
        TextButton(enabled = name.isNotBlank() && !exists, onClick = {
            update { it.savePreset(name, kind, options) }
            name = ""
        }) { Text("Save") }
    }
    if (exists) Text("Choose a name you haven't used yet.", style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { update { it.togglePin(kind) } }) {
        Text(if (shelf.isPinned(kind)) "Unpin from Favourites" else "Pin to Favourites")
    }
    shelf.presets.filter { it.kind == kind.name }.forEach { preset ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { apply(Stamps.sanitise(kind, preset.options)) }, Modifier.weight(1f)) {
                Text(preset.name)
            }
            if (removing == preset) {
                TextButton(onClick = { update { it.removePreset(preset) }; removing = null }) { Text("Delete") }
                TextButton(onClick = { removing = null }) { Text("Keep") }
            } else IconButton(onClick = { removing = preset }) { Icon(Icons.Default.Delete, "Delete " + preset.name) }
        }
    }
}

fun stampSections(kind: Kind, options: Stamps.StampOptions): List<String> = buildList {
    val knobs = kind.knobs
    val parts = Stamps.features(kind, Stamps.sanitise(kind, options))
    if (kind.group == Stamps.Group.PLOTS) add("Function")
    if (kind == Kind.CUBE || knobs.any { it in setOf(Stamps.Knob.VARIANT, Stamps.Knob.ANGLES,
            Stamps.Knob.DIVISIONS, Stamps.Knob.FILLED, Stamps.Knob.ENDS) }) add("Geometry")
    if (Stamps.Knob.X_AXIS in knobs || Stamps.Knob.Y_AXIS in knobs) add("Axes")
    add("Appearance")
    if (knobs.any { it in setOf(Stamps.Knob.LABELS, Stamps.Knob.TICK_VALUES, Stamps.Knob.AXIS_NAMES,
            Stamps.Knob.X_AXIS, Stamps.Knob.Y_AXIS) } ||
        Stamps.Feature.TEXT in parts || Stamps.Feature.VALUES in parts) add("Labels")
    add("Presets")
}
