package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.SetlistEntry
import com.inksheets.core.Song

/**
 * A song of the set that would not open: which one, what is missing, and the two ways on - skip
 * it, or put it right. The song that was up stays up behind this until one is chosen.
 */
@Composable
internal fun SetProblemDialog(state: SheetsState) {
    val problem = state.setProblem ?: return
    val entry = state.library?.setlist(problem.setlistId)?.entries?.firstOrNull { it.id == problem.entryId }
    var repairing by remember(problem) { mutableStateOf(false) }
    if (repairing && entry != null) {
        SheetDialog("Repair ${problem.title}", onDismiss = { state.setProblem = null }, buttons = {
            TextButton(onClick = { repairing = false }) { Text("Back") }
        }) {
            SetRepair(state, problem.setlistId, entry) { state.retryProblem() }
        }
        return
    }
    SheetDialog("Cannot open ${problem.title}", onDismiss = { state.setProblem = null }, buttons = {
        TextButton(onClick = { state.setProblem = null }) { Text("Stay here") }
        TextButton(onClick = { state.skipProblem() }) { Text("Skip ${problem.title}") }
        TextButton(onClick = { repairing = true }, enabled = entry != null) { Text("Repair") }
    }) {
        Text(problem.reason, color = MaterialTheme.colorScheme.error)
    }
}

/** What can put [entry] right: its file found again, another of the song's parts, or the entry taken out. */
@Composable
internal fun SetRepair(state: SheetsState, setlistId: String, entry: SetlistEntry, done: () -> Unit) {
    val song = state.library?.song(entry.songId)
    var finding by remember(entry.id) { mutableStateOf(false) }
    var working by remember(entry.id) { mutableStateOf(false) }
    var problem by remember(entry.id) { mutableStateOf<String?>(null) }
    // Read with the library's version, so a file that comes back on its own is seen.
    val issue = remember(state.version, entry) { state.entryIssue(entry) }
    val part = song?.let { state.entryPart(entry, it) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(problem ?: issue ?: "This song opens now.", color = if (issue != null || problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if (issue == null) Button(onClick = done) { Text("Open it") }
        if (song != null && part != null && issue != null) Button(enabled = !working, onClick = { finding = true }) {
            Text(if (working) "Copying…" else "Find the file")
        }
        val others = song?.parts.orEmpty().filter { it.id != part?.id && state.fileOf(it.file)?.isFile == true }
        if (song != null && issue != null && others.isNotEmpty()) {
            Text("Or play another part in this set", style = MaterialTheme.typography.titleSmall)
            others.forEach { p ->
                OutlinedButton(onClick = { state.setEntryPage(setlistId, entry.id, p.firstPage ?: 1, p.id); done() }) {
                    Text(partName(p) + " · " + p.file.substringAfterLast('/'))
                }
            }
        }
        if (song == null) Text("Bring it back from Recently deleted, or take this entry out.", style = MaterialTheme.typography.bodyMedium)
        if (issue != null) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            TextButton(onClick = { state.setProblem = null; state.takeOut(setlistId, entry.id) }) {
                Text("Remove from setlist", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (finding && song != null && part != null) FindPartFile(state, song, part, onDismiss = { finding = false },
        onStart = { finding = false; working = true }) { failed -> working = false; problem = failed; if (failed == null) done() }
}
