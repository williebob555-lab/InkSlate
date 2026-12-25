package com.inksheets.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** InkSheets' part of Settings: the library's health, and things done once. */
@Composable
fun SheetsSettings(state: SheetsState) {
    var importing by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf("Library") }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        listOf("Library", "Controllers", "Music tools").forEach { label ->
            FilterChip(selected = section == label, onClick = { section = label }, label = { Text(label) })
        }
    }
    if (section == "Library") {
    Heading("Library")
    TextButton(
        onClick = { importing = true },
        enabled = state.library != null,
        modifier = Modifier.padding(horizontal = 12.dp)
    ) { Text("Import from MobileSheets...") }
    if (importing) MobileSheetsDialog(state, onClose = { importing = false })
    if (state.library != null) LibraryHealth(state, health = true, experiments = false)
    }
    if (section == "Controllers") ControllerSettings(state)
    if (section == "Music tools") LibraryHealth(state, health = false, experiments = true)
}

@Composable
private fun Heading(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)
)

/**
 * What the folder scan has been doing, and the things it will not decide alone: files that seem
 * to be missing, and the Trash.
 */
@Composable
private fun LibraryHealth(state: SheetsState, health: Boolean = true, experiments: Boolean = true) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var missing by remember { mutableStateOf<List<Pair<com.inksheets.core.Song, com.inksheets.core.Part>>>(emptyList()) }
    var trash by remember { mutableStateOf<List<com.inksheets.core.LibraryTrash.Entry>>(emptyList()) }
    var confirmMissing by remember { mutableStateOf(false) }
    var allHistory by remember { mutableStateOf(false) }
    var trashOpen by remember { mutableStateOf(false) }

    suspend fun look() {
        missing = withContext(Dispatchers.IO) { state.missingParts() }
        trash = withContext(Dispatchers.IO) { state.trash()?.entries().orEmpty() }
    }
    LaunchedEffect(state.version) { look() }

    if (health) {
    Heading("Library health")
    Column(Modifier.padding(horizontal = 16.dp)) {
        ReassignRow(state)
        val lib = state.library
        val songs = lib?.songs.orEmpty()
        Text(
            "${songs.size} songs, ${songs.sumOf { it.parts.size }} parts - kept in step with the music folder by itself.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Whose changes have arrived here. A device missing, or long out of date, means the file
        // sync is not bringing its changes to this one - worth checking before anything else.
        val heard = remember(state.version) { state.devicesHeard() }
        if (heard.isNotEmpty()) {
            Text("Changes received from", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            heard.forEach { (name, at, me) ->
                Text(
                    "  " + name + (if (me) " (this device)" else "") + " - last change " + howLongAgo(at, "never").lowercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (heard.size == 1) {
                // Normal on a device used alone; a hint, not an alarm.
                Text(
                    "Only this device so far. Using others? Check the folder syncs both ways on each.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { withContext(Dispatchers.IO) { state.scanFolder() }; look(); busy = false }
            }) { Text(if (busy) "Checking..." else "Check the folder now") }
            state.lastScan?.let { r ->
                Text(
                    if (r.changed) "Last check: ${r.added.size} added, ${r.moved.size} followed, ${r.removed.size} removed, ${r.merged.size} put together"
                    else "Last check: nothing to change",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Held back: too much gone at once to be sure it was meant.
        state.lastScan?.heldBack?.takeIf { it > 0 }?.let { n ->
            Text(
                "$n parts' files went at once, so nothing was removed. Deleted on purpose? Remove them.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = {
                scope.launch { withContext(Dispatchers.IO) { state.scanFolder(allowMassRemoval = true) }; look() }
            }) { Text("Remove those $n") }
        }

        if (missing.isNotEmpty()) {
            Text(
                "${missing.size} parts' files are not on this device (still syncing, or left by an older version).",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp)
            )
            missing.take(5).forEach { (s, p) ->
                Text("  ${s.title}: ${p.file}", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (missing.size > 5) Text("  and ${missing.size - 5} more", style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = {
                if (!confirmMissing) { confirmMissing = true; return@TextButton }
                confirmMissing = false
                scope.launch { withContext(Dispatchers.IO) { state.removeMissing() }; look() }
            }) { Text(if (confirmMissing) "Tap again to remove them from the library" else "Remove missing (${missing.size})") }
        }

        // One list of everything removed, the same one Home's menu opens.
        if (trash.isNotEmpty()) {
            TextButton(onClick = { trashOpen = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text("Recently deleted (${trash.size})...")
            }
        }
        if (trashOpen) RecentlyDeletedDialog(state, onClose = { trashOpen = false; scope.launch { look() } })

        if (state.scanHistory.isNotEmpty()) {
            Text("Recent changes", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            val shown = if (allHistory) state.scanHistory else state.scanHistory.take(8)
            shown.forEach { line ->
                Text(line, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (state.scanHistory.size > 8) {
                TextButton(onClick = { allHistory = !allHistory }) { Text(if (allHistory) "Show fewer" else "Show all ${state.scanHistory.size}") }
            }
        }
    }

    }
    if (experiments) {
    Heading("Music tools — experimental")
    Column(Modifier.padding(horizontal = 16.dp)) {
        val companion = state.companion
        Row(
            Modifier.fillMaxWidth().clickable { companion.meshOn = !companion.meshOn }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Play together over Bluetooth as well")
                Text(
                    "For Wi-Fi that keeps devices apart (school, eduroam). Android; on for every device playing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                companion.meshStatus?.takeIf { companion.meshOn }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            androidx.compose.material3.Switch(checked = companion.meshOn, onCheckedChange = { companion.meshOn = it })
        }
        if (state.platform.meshRadio() == null) {
            Text("Not available on this device.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            Modifier.fillMaxWidth().clickable { state.listenTurns = !state.listenTurns }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Follow my playing")
                Text(
                    "Adds the button: listens and turns pages with you or the band. Test Listen, under Pages, shows when it would turn without turning.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.Switch(checked = state.listenTurns, onCheckedChange = { state.listenTurns = it })
        }
        if (state.listenTurns) MicrophoneChoice(state)
        Row(
            Modifier.fillMaxWidth().clickable { state.readMusic = !state.readMusic }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Read the music")
                Text(
                    "A Music button: the notes read off the page - checked, cleaned up, played, the band with you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.Switch(checked = state.readMusic, onCheckedChange = { state.readMusic = it })
        }
        if (state.readMusic) {
            Row(
                Modifier.fillMaxWidth().clickable { state.backgroundReading = !state.backgroundReading }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Background reading")
                    Text(
                        "Read and audit the library only while the app is idle. Turn this off without disabling manual Read commands.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                androidx.compose.material3.Switch(checked = state.backgroundReading,
                    onCheckedChange = { state.backgroundReading = it })
            }
            InstrumentsSettings(state)
        }
        WatchSettings(state)
    }
    }
}

/**
 * Which input Listen (and the tuner, and following the band's tempo) hears, where there is a
 * choice - a laptop with a headset, an audio interface - and a test with a live meter, so it is
 * plain whether it hears anything before the music starts.
 */
@Composable
private fun MicrophoneChoice(state: SheetsState) {
    val mic = state.platform.microphone ?: return
    val devices = remember { mic.devices }
    if (devices.isEmpty()) return
    var chosen by remember { mutableStateOf(mic.device) }
    var testing by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(testing, chosen) {
        if (testing) Ears.listen(state, "settings") {}
        onDispose { Ears.stop("settings") }
    }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 6.dp)) {
        Text("Microphone", style = MaterialTheme.typography.titleSmall)
        (listOf<String?>(null) + devices).forEach { name ->
            Row(
                Modifier.fillMaxWidth().clickable { chosen = name; mic.device = name }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.RadioButton(selected = chosen == name, onClick = { chosen = name; mic.device = name })
                Text(name ?: "Automatic - the system's, or another that hears if it gives nothing", style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedButton(onClick = { testing = !testing }) { Text(if (testing) "Stop test" else "Test") }
            if (testing) {
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth().height(8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.fillMaxHeight().fillMaxWidth(Ears.level)
                                .background(if (Ears.deaf) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        )
                    }
                    Text(
                        (if (Ears.deaf) "Hears nothing yet - " else "Hearing: ") + (Ears.device ?: "the microphone"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (Ears.deaf) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
