package com.inkslate.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.CircuitComponent
import com.inkslate.core.CircuitComponentKind
import com.inkslate.core.CircuitFamily
import com.inkslate.core.CircuitRouting
import com.inkslate.core.CircuitTool
import kotlin.math.abs

@Composable
fun CircuitControls(
    tool: CircuitTool,
    routing: CircuitRouting,
    grid: Boolean,
    labels: Boolean,
    selected: Boolean,
    component: CircuitComponent?,
    onTool: (CircuitTool) -> Unit,
    onRouting: (CircuitRouting) -> Unit,
    onGrid: (Boolean) -> Unit,
    onLabels: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRotate: () -> Unit,
    onFlip: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    recentParts: List<CircuitComponentKind> = emptyList(),
    routeActive: Boolean = false,
    routeCanFinish: Boolean = false,
    onFinishWire: () -> Unit = {},
    onCancelWire: () -> Unit = {}
) {
    var libraryOpen by remember { mutableStateOf(false) }
    val palette = MaterialTheme.colorScheme
    val placement = (tool as? CircuitTool.Place)?.kind
    val cell = CircuitComponentKind.CELL
    val shortcuts = (listOfNotNull(placement) + recentParts +
        listOf(CircuitComponentKind.RESISTOR, CircuitComponentKind.BATTERY))
        .distinct().filter { it != cell }.take(4)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp),
        color = palette.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, palette.outlineVariant)
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = tool == CircuitTool.Build,
                    onClick = { onTool(CircuitTool.Build) },
                    label = { Text("Build") },
                    leadingIcon = { Icon(Icons.Default.NearMe, null, Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = tool == CircuitTool.Wire,
                    onClick = { onTool(CircuitTool.Wire) },
                    label = { Text("Wire") },
                    leadingIcon = { Icon(Icons.Default.Timeline, null, Modifier.size(16.dp)) }
                )
                VerticalDivider(Modifier.height(22.dp))
                FilterChip(
                    selected = placement == cell,
                    onClick = { onTool(CircuitTool.Place(cell)) },
                    label = { Text(cell.label) },
                    leadingIcon = { CircuitSymbolIcon(cell) }
                )
                Box {
                    AssistChip(
                        onClick = { libraryOpen = true },
                        label = { Text("Components") },
                        leadingIcon = { Icon(Icons.Default.Category, null, Modifier.size(16.dp)) }
                    )
                    DropdownMenu(libraryOpen, { libraryOpen = false }) {
                        for (family in CircuitFamily.entries) {
                            Text(family.label, Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelMedium, color = palette.primary)
                            for (kind in CircuitComponentKind.entries.filter { it.family == family }) {
                                DropdownMenuItem(
                                    text = { Text(kind.label) },
                                    leadingIcon = { CircuitSymbolIcon(kind) },
                                    onClick = {
                                        onTool(CircuitTool.Place(kind))
                                        libraryOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
                VerticalDivider(Modifier.height(22.dp))
                for (kind in shortcuts) {
                    IconToggleButton(
                        checked = kind == placement,
                        onCheckedChange = { onTool(CircuitTool.Place(kind)) },
                        colors = IconButtonDefaults.iconToggleButtonColors(
                            checkedContainerColor = palette.primaryContainer,
                            checkedContentColor = palette.onPrimaryContainer
                        ),
                        modifier = Modifier.size(42.dp).semantics {
                            contentDescription = if (kind in recentParts) "Recently used: ${kind.label}" else "Place ${kind.label.lowercase()}"
                        }
                    ) { CircuitSymbolIcon(kind, if (kind == placement) palette.onPrimaryContainer else palette.onSurfaceVariant) }
                }
                VerticalDivider(Modifier.height(22.dp))
                FilterChip(
                    selected = grid,
                    onClick = { onGrid(!grid) },
                    label = { Text("Grid") },
                    leadingIcon = { Icon(Icons.Default.GridOn, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "Snap to grid" }
                )
                FilterChip(
                    selected = labels,
                    onClick = { onLabels(!labels) },
                    label = { Text("Labels") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "New parts show their labels" }
                )
                if (tool == CircuitTool.Wire || tool == CircuitTool.Build) {
                    val orthogonal = routing == CircuitRouting.ORTHOGONAL
                    VerticalDivider(Modifier.height(22.dp))
                    AssistChip(
                        onClick = { onRouting(if (orthogonal) CircuitRouting.OCTILINEAR else CircuitRouting.ORTHOGONAL) },
                        label = { Text(if (orthogonal) "90° only" else "45° / 90°") },
                        modifier = Modifier.semantics { contentDescription = "Wire angles" }
                    )
                }
            }
            if (routeActive) {
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tap a corner or terminal", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = onFinishWire, enabled = routeCanFinish) { Text("Finish wire") }
                    TextButton(onClick = onCancelWire) { Text("Cancel") }
                }
            } else if (selected) {
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (component != null) CircuitSymbolIcon(component.kind)
                    Text(
                        component?.label?.ifBlank { component.kind.label } ?: "Wire",
                        modifier = Modifier.weight(1f).padding(start = if (component != null) 8.dp else 0.dp),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (component == null) TextButton(onClick = onEdit) { Text("Value") }
                    if (component != null) {
                        TextButton(onClick = onEdit) { Text("Edit") }
                        IconButton(onClick = onRotate) { Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate 90°") }
                        IconButton(onClick = onFlip) { Icon(Icons.Default.Flip, "Flip") }
                        IconButton(onClick = onDuplicate) { Icon(Icons.Default.ContentCopy, "Duplicate") }
                    }
                    IconButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, "Delete circuit object") }
                }
            }
        }
    }
}

@Composable
private fun CircuitSymbolIcon(kind: CircuitComponentKind, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val (halfWidth, halfHeight) = remember(kind) {
        val points = kind.paths.flatten()
        points.maxOf { abs(it.x) } + 2f to points.maxOf { abs(it.y) } + 2f
    }
    Canvas(Modifier.size(width = 36.dp, height = 26.dp)) {
        val scale = minOf(size.width / (2 * halfWidth), size.height / (2 * halfHeight))
        for (path in kind.paths) {
            for (i in 1 until path.size) {
                val a = path[i - 1]
                val b = path[i]
                drawLine(color, center + Offset(a.x * scale, a.y * scale),
                    center + Offset(b.x * scale, b.y * scale), 1.4.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
fun CircuitComponentDialog(
    component: CircuitComponent,
    onApply: (reference: String, value: String, showLabel: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var reference by remember {
        mutableStateOf(TextFieldValue(component.reference, TextRange(component.reference.length)))
    }
    var value by remember {
        mutableStateOf(TextFieldValue(component.value, TextRange(component.value.length)))
    }
    var showLabel by remember { mutableStateOf(component.showLabel) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(component.kind.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = reference,
                    onValueChange = { reference = it },
                    label = { Text("Reference label") },
                    singleLine = true
                )
                val quantity = component.kind.valueLabel ?: "Value"
                val unit = component.kind.unit
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(if (unit == null) quantity else "$quantity ($unit)") },
                    singleLine = true
                )
                FilterChip(showLabel, { showLabel = !showLabel }, { Text("Show label on page") })
            }
        },
        confirmButton = { TextButton(onClick = { onApply(reference.text.trim(), value.text.trim(), showLabel) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun CircuitWireDialog(
    value: String,
    onApply: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wire") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Value or name, e.g. I = 2 A or VCC") },
                singleLine = true
            )
        },
        confirmButton = { TextButton(onClick = { onApply(text.text.trim()) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
