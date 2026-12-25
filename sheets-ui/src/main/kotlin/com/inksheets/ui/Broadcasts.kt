package com.inksheets.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.Instruments
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

private const val K_URGENT_COLOUR = "sheets_urgent_colour"

/**
 * What a leader writes to the band: a line of text, with a quick "Next up" and "Look up", to
 * everyone or only some instruments. Everyone by default.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SendNote(state: SheetsState, onSent: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val only = remember { mutableStateListOf<String>() }
    var urgent by remember { mutableStateOf(false) }
    var editingPresets by remember { mutableStateOf(false) }
    if (editingPresets) PresetsDialog(state, onClose = { editingPresets = false })
    // Remembered, so a band learns what a colour means.
    var colour by remember { mutableStateOf(state.platform.pref(K_URGENT_COLOUR)?.toIntOrNull()) }
    // The instruments with parts in the library, to pick from - not every instrument there is.
    val present = remember(state.version) {
        state.library?.songs.orEmpty().flatMap { s -> s.parts.mapNotNull { it.instrument } }.distinct()
            .let { have -> Instruments.all.filter { it.id in have } }
    }
    fun send(what: String, cover: Boolean = urgent) {
        if (what.isBlank()) return
        state.companion.sendNote(what, only.toList(), cover, colour)
        onSent(if (only.isEmpty()) "Sent to everyone." else "Sent to " + only.mapNotNull { Instruments.byId[it]?.name }.joinToString(", ") + ".")
        text = ""
    }
    Column {
        Text("Message the band", style = MaterialTheme.typography.titleSmall)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.playing?.let { (id, index) ->
                val next = state.library?.setlist(id)?.entries?.getOrNull(index + 1)?.let { e -> state.library?.song(e.songId)?.title }
                if (next != null) AssistChip(onClick = { send("Next up: $next") }, label = { Text("Next up: $next") })
            }
            // The messages kept for one tap: Stop, over everything, and whatever else was saved.
            for (preset in state.presets) {
                AssistChip(
                    onClick = {
                        state.sendPreset(preset)
                        onSent(if (preset.instruments.isEmpty()) "Sent \u201C${preset.text}\u201D to everyone." else "Sent \u201C${preset.text}\u201D to " + preset.instruments.mapNotNull { Instruments.byId[it]?.name }.joinToString(", ") + ".")
                    },
                    label = { Text(preset.text, color = if (preset.urgent) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified) }
                )
            }
            TextButton(onClick = { editingPresets = true }) { Text("Edit...") }
        }
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                text, { text = it },
                placeholder = { Text("A message for the band") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            androidx.compose.material3.Button(onClick = { send(text) }, enabled = text.isNotBlank(), modifier = Modifier.align(Alignment.End).padding(top = 6.dp)) { Text("Send message") }
        }
        // Kept for next time, with who it is for and whether it covers the music.
        if (text.isNotBlank() && state.presets.none { it.text == text.trim() }) {
            TextButton(onClick = {
                state.savePresets(state.presets + com.inksheets.core.MessagePreset(text.trim(), urgent, if (urgent) colour else null, only.toList()))
                onSent("Kept \u201C${text.trim()}\u201D - one tap from the strip and from a remote.")
            }) { Text("Keep as a one-tap message") }
        }
        Row(
            Modifier.fillMaxWidth().clickable { urgent = !urgent },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Cover the music")
                Text(
                    "Show until each player dismisses it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.Switch(checked = urgent, onCheckedChange = { urgent = it })
        }
        // The colour it covers the music in - also what Stop uses.
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Colour", style = MaterialTheme.typography.labelLarge)
            FilterChip(selected = colour == null, onClick = {
                colour = null; state.platform.setPref(K_URGENT_COLOUR, null)
            }, label = { Text("Warning") })
            for ((index, c) in MARK_COLOURS.withIndex()) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(36.dp).semantics { contentDescription = "Message colour ${index + 1}" }.background(androidx.compose.ui.graphics.Color(c), androidx.compose.foundation.shape.CircleShape)
                        .then(if (c == colour) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.CircleShape) else Modifier)
                        .clickable { colour = c; state.platform.setPref(K_URGENT_COLOUR, c.toString()) }
                )
            }
        }
        // Who it goes to: everyone, or picked instruments from a list that scrolls and searches.
        var picking by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            androidx.compose.foundation.layout.Box {
                androidx.compose.material3.OutlinedButton(onClick = { picking = true }) {
                    Text(
                        "To: " + if (only.isEmpty()) "Everyone" else only.mapNotNull { Instruments.byId[it]?.name }.joinToString(", "),
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 260.dp)
                    )
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.ArrowDropDown, null)
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = picking,
                    onDismissRequest = { picking = false; query = "" },
                    modifier = Modifier.heightIn(max = 420.dp)
                ) {
                    ListSearch(present.size, query, { query = it }, "Find an instrument", Modifier.padding(horizontal = 8.dp))
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Everyone") },
                        leadingIcon = { androidx.compose.material3.RadioButton(selected = only.isEmpty(), onClick = null) },
                        onClick = { only.clear(); picking = false; query = "" }
                    )
                    androidx.compose.material3.HorizontalDivider()
                    for (inst in present.filter { matches(query, it) }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(inst.name) },
                            leadingIcon = { androidx.compose.material3.Checkbox(checked = inst.id in only, onCheckedChange = null) },
                            // Stays open, to tick several.
                            onClick = { if (inst.id in only) only.remove(inst.id) else only.add(inst.id) }
                        )
                    }
                }
            }
        }
    }
}

/** From the strip while leading: just the sending, and done. */
@Composable
internal fun SendNoteDialog(state: SheetsState, onClose: () -> Unit) {
    var said by remember { mutableStateOf<String?>(null) }
    SheetDialog(title = "Message the band", onDismiss = onClose, buttons = { TextButton(onClick = onClose) { Text("Done") } }) {
        // Scrolls: in the dock only a part of it is in sight at once.
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            SendNote(state) { said = it }
            said?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}

/**
 * The leader's message, over the song where the music is not: beside a landscape page, opposite
 * the strip; under a portrait one. A plain one is gone after a few seconds or at a tap; an urgent one stays until tapped.
 */
@Composable
internal fun BoxWithConstraintsScope.NotePopup(state: SheetsState) {
    val companion = state.companion
    val note = companion.notice
    // Shown once: the state is the app's, not this page's, so a new song never brings it back.
    val shown = companion.noticeShowing
    LaunchedEffect(companion.noticeCount, shown) {
        val n = companion.notice
        if (n == null || !shown) return@LaunchedEffect
        // Counted from when it came. One that came while no song was up (Home) and was not seen
        // in time is dropped, not put over the next song; an urgent one seen stays until tapped.
        val window = if (n.urgent) 15_000L else 6_000L
        val age = System.currentTimeMillis() - companion.noticeAt
        if (!companion.noticeSeen && age > window) { companion.noticeShowing = false; return@LaunchedEffect }
        companion.noticeSeen = true
        if (!n.urgent) {
            delay((window - age).coerceAtLeast(0L))
            companion.noticeShowing = false
        }
    }
    if (note?.urgent == true) {
        UrgentNote(note, shown) { companion.noticeShowing = false }
        return
    }
    val landscape = maxWidth > maxHeight
    val where = when {
        !landscape -> Alignment.BottomCenter
        state.stripOnLeft -> Alignment.TopEnd
        else -> Alignment.TopStart
    }
    AnimatedVisibility(
        visible = shown && note != null,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 1.15f),
        modifier = Modifier.align(where).padding(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 6.dp,
            modifier = Modifier
                .widthIn(max = if (landscape) (maxWidth * 0.2f).coerceIn(160.dp, 280.dp) else 420.dp)
                .clickable { companion.noticeShowing = false }
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                note?.let { n ->
                    Text(n.from.ifBlank { "Leader" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(n.text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
    }
}

/** A message that covers the music on purpose: the band stops, or reads this before the next song. */
@Composable
private fun BoxWithConstraintsScope.UrgentNote(note: com.inksheets.core.CompanionLink.Note, shown: Boolean, onGone: () -> Unit) {
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 1.1f),
        modifier = Modifier.matchParentSize()
    ) {
        // Everything under it waits: a tap anywhere is taken here, not by the page.
        val fill = note.color?.let { androidx.compose.ui.graphics.Color(it) } ?: MaterialTheme.colorScheme.errorContainer
        // Words dark on a light colour and light on a dark one.
        val ink = if (note.color == null) MaterialTheme.colorScheme.onErrorContainer
            else if (fill.luminance() > 0.45f) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White
        Surface(
            color = fill.copy(alpha = 0.96f),
            modifier = Modifier.matchParentSize().clickable(onClick = onGone)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(32.dp)
            ) {
                Text(note.from.ifBlank { "Leader" }, style = MaterialTheme.typography.titleMedium, color = ink)
                Text(
                    note.text,
                    style = MaterialTheme.typography.displayMedium,
                    color = ink,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
                TextButton(onClick = onGone) { Text("Got it", style = MaterialTheme.typography.titleMedium, color = ink) }
            }
        }
    }
}

/**
 * The leader's one-tap messages: each shown on the strip while leading or not, put in order, or
 * taken away. Kept on this device; a remote is sent them.
 */
@Composable
internal fun PresetsDialog(state: SheetsState, onClose: () -> Unit) {
    val list = remember { state.presets.toMutableList().let { androidx.compose.runtime.mutableStateListOf(*it.toTypedArray()) } }
    fun save() = state.savePresets(list.toList())
    SheetDialog(title = "One-tap messages", onDismiss = onClose, buttons = {
        TextButton(onClick = { list.clear(); list.addAll(com.inksheets.core.MessagePreset.DEFAULTS); save() }) { Text("Start again") }
        TextButton(onClick = onClose) { Text("Done") }
    }) {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            Text(
                "Sent in one tap from Message the band, from the strip while leading, and from a remote. " +
                    "To add one, write it in Message the band and choose Keep.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (list.isEmpty()) Text("None kept.", modifier = Modifier.padding(vertical = 8.dp))
            list.forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(p.text, style = MaterialTheme.typography.titleSmall, color = if (p.urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        Text(
                            listOfNotNull(
                                if (p.urgent) "covers the music" else null,
                                if (p.instruments.isEmpty()) "everyone" else p.instruments.mapNotNull { Instruments.byId[it]?.name }.joinToString(", ")
                            ).joinToString("  \u00B7  "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            Modifier.clickable { list[i] = p.copy(onStrip = !p.onStrip); save() },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.Checkbox(checked = p.onStrip, onCheckedChange = { list[i] = p.copy(onStrip = it); save() })
                            Text("On the strip", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    androidx.compose.material3.IconButton(onClick = { if (i > 0) { list.add(i - 1, list.removeAt(i)); save() } }, enabled = i > 0) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.ArrowUpward, "Move up")
                    }
                    androidx.compose.material3.IconButton(onClick = { list.removeAt(i); save() }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Close, "Remove")
                    }
                }
            }
        }
    }
}

