package com.inksheets.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inksheets.core.ImportPlan
import com.inksheets.core.Instruments
import com.inksheets.core.Library
import com.inksheets.core.Part
import java.io.File

/** What to do with one file handed in. */
internal sealed interface Fate {
    data class NewSong(val title: String) : Fate
    data class AddTo(val songId: String) : Fate
    /** The song has this part already, marks and all: the person says which copy stays. */
    data class Ask(val songId:String,val partId:String):Fate
    /** The copy already here stays; the new file is not brought in. */
    data class KeepMine(val songId:String):Fate
    data class Replace(val songId:String,val partId:String,val check:EditionCheck):Fate
    data object Skip : Fate
}

/**
 * Files handed in from outside - picked, shared, dropped - and what becomes of each: a new song,
 * another part of a song already here (a match is suggested), a new edition replacing a part, or
 * nothing. Inside a setlist, the songs can go straight into it.
 */
@Composable
internal fun IncomingDialog(state: SheetsState) {
    state.importProblem?.let { message ->
        SheetDialog("Import problem",onDismiss={state.importProblem=null}) { Text(message) }
    }
    val files = state.incoming ?: return
    val songs = remember(state.version) { state.library?.songs.orEmpty() }
    val planned = remember(files) { files.map { ImportPlan.readPart(it.name) } }
    val suggested = remember(files, state.version) {
        files.map { f ->
            val title = ImportPlan.titleOf(f.name)
            val key = Library.matchKey(title)
            // The very file, wherever it is; else the only song of that title. With two
            // arrangements of one title, neither is guessed at.
            songs.firstOrNull { Library.matchKey(it.title) == key && state.holds(it, f) }
                ?: existingFor(state, title)?.let { id -> songs.firstOrNull { it.id == id } }
        }
    }
    fun suggest(i: Int): Fate {
        val song = suggested[i] ?: return Fate.NewSong(ImportPlan.titleOf(files[i].name))
        if (state.holds(song, files[i])) return Fate.KeepMine(song.id)
        return state.twinOf(song, files[i])?.let { Fate.Ask(song.id, it.id) } ?: Fate.AddTo(song.id)
    }
    val fates = remember(files) {
        mutableStateListOf(*files.indices.map(::suggest).toTypedArray())
    }
    val setlist = (state.setlistShown ?: state.playing?.first)?.let { id -> state.library?.setlist(id) }
    var intoSetlist by remember { mutableStateOf(setlist != null) }
    var choosingFor by remember { mutableStateOf<Int?>(null) }
    var replacingFor by remember { mutableStateOf<Int?>(null) }
    var replacingWith by remember { mutableStateOf<Pair<com.inksheets.core.Song, Part>?>(null) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    var working by remember { mutableStateOf(false) }

    SheetDialog(
        title = if (files.size == 1) "Add ${files.first().name}" else "Add ${files.size} files",
        onDismiss = { if(!working) state.incoming = null },
        wide = true,
        buttons = {
            TextButton(enabled=!working,onClick = { state.incoming = null }) { Text("Cancel") }
            TextButton(enabled = !working && fates.none { it is Fate.Ask } && fates.any { it != Fate.Skip }, onClick = {
                working = true
                val chosen = fates.toList()
                val list = if (intoSetlist) setlist?.id else null
                Thread({
                    val problem=try {
                        state.takeIn(files,chosen,list).joinToString("\n").ifEmpty { null }
                    } catch(e:Exception) { e.message ?: "Import interrupted" }
                    state.platform.onMain { state.incoming=null;state.importProblem=problem }
                }, "take-in").apply { isDaemon = true; start() }
            }) { Text(if (working) "Adding..." else "Add") }
        }
    ) {
        Column {
            val asking = fates.count { it is Fate.Ask }
            if (asking > 0) Text(
                (if (asking == 1) "You already have one of these parts." else "You already have $asking of these parts.") +
                    " Choose which copy to keep. Nothing changes until you press Add.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary
            )
            // All at once.
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (files.size > 1) {
                    AssistChip(onClick = {
                        // One song: the suggested one if any file has a match, else a new one.
                        val title = ImportPlan.titleOf(files.first().name)
                        val target = suggested.firstNotNullOfOrNull { it }
                        fates.indices.forEach { i -> fates[i] = target?.let { Fate.AddTo(it.id) } ?: Fate.NewSong(title) }
                    }, label = { Text("All one song, as its parts") })
                    AssistChip(onClick = {
                        fates.indices.forEach { i -> fates[i] = Fate.NewSong(ImportPlan.readableName(files[i].name)) }
                    }, label = { Text("Each its own song") })
                    AssistChip(onClick = {
                        fates.indices.forEach { i -> fates[i] = suggest(i) }
                    }, label = { Text("Suggested") })
                }
            }
            if (setlist != null) {
                Row(Modifier.fillMaxWidth().clickable { intoSetlist = !intoSetlist }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = intoSetlist, onCheckedChange = { intoSetlist = it })
                    Text("Also add them to the setlist “${setlist.name}”")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            var query by remember { mutableStateOf("") }
            ListSearch(files.size, query, { query = it }, "Find a file")
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(files.withIndex().filter { (_, f) -> matches(query, f.name) }) { (i, f) ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        val instrument = planned[i].instrument?.let { Instruments.byId[it]?.name }?.let { n -> planned[i].chair?.let { "$n $it" } ?: n } ?: "instrument to be read"
                        Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(instrument, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val fate = fates[i]
                        val mine = suggested[i]?.let { s -> state.twinOf(s, f)?.let { s to it } }
                        if (mine != null && fate !is Fate.NewSong) {
                            val (song, part) = mine
                            Text("${song.title} · ${Instruments.partName(part)} is already here" + if (fate is Fate.KeepMine && state.holds(song, f)) ", the same file" else "",
                                style = MaterialTheme.typography.bodySmall)
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = fate is Fate.KeepMine, onClick = { fates[i] = Fate.KeepMine(song.id) }, label = { Text("Keep mine") })
                                if (!state.holds(song, f)) {
                                    FilterChip(selected = fate is Fate.AddTo, onClick = { fates[i] = Fate.AddTo(song.id) }, label = { Text("Keep both") })
                                    FilterChip(selected = fate is Fate.Replace, onClick = { replacingWith = song to part; replacingFor = i }, label = { Text("Replace") })
                                }
                            }
                        }
                        // Every choice in sight - wrapping on a phone rather than sliding Skip off the edge.
                        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val newTitle = (fate as? Fate.NewSong)?.title ?: ImportPlan.titleOf(f.name)
                            FilterChip(selected = fate is Fate.NewSong, onClick = {
                                if (fate is Fate.NewSong) renaming = i else fates[i] = Fate.NewSong(newTitle)
                            }, label = { Text(if (fate is Fate.NewSong) "New song: ${fate.title}" else "New song", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            val target = (fate as? Fate.AddTo)?.songId?.let { id -> songs.firstOrNull { it.id == id } }
                            FilterChip(selected = fate is Fate.AddTo, onClick = { choosingFor = i },
                                label = { Text(if (target != null) "Part of ${target.title}" else "Add to a song...", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            FilterChip(selected = fate is Fate.Replace, onClick = { replacingWith = null; replacingFor = i },
                                label = { Text(if (fate is Fate.Replace) "Replaces a part" else "Replace a part...") })
                            FilterChip(selected = fate == Fate.Skip, onClick = { fates[i] = Fate.Skip }, label = { Text("Skip") })
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    choosingFor?.let { i ->
        PickSongDialog(
            state, title = "Add as a part of which song?", exclude = null, near = ImportPlan.titleOf(files[i].name),
            onChosen = { s -> fates[i] = Fate.AddTo(s.id); choosingFor = null },
            onDismiss = { choosingFor = null }
        )
    }
    replacingFor?.let { i ->
        var song by remember(i) { mutableStateOf(replacingWith?.first) }
        var part by remember(i) { mutableStateOf(replacingWith?.second) }
        val chosen=song
        val selected=part
        if(chosen==null) {
            PickSongDialog(state,title="Replace a part of which song?",exclude=null,near=ImportPlan.titleOf(files[i].name),
                onChosen={ song=it;part=it.parts.singleOrNull() },onDismiss={replacingFor=null})
        } else if(selected==null) {
            SheetDialog(title="Replace which part of ${chosen.title}?",onDismiss={replacingFor=null}) {
                LazyColumn(Modifier.heightIn(max=420.dp)) {
                    items(chosen.parts) { p ->
                        TextButton(onClick={part=p}) { Text(Instruments.partName(p)+" · "+p.file.substringAfterLast('/')) }
                    }
                }
            }
        } else RevisionReview(state,selected,files[i],onClose={replacingFor=null},
            keepMine={fates[i]=Fate.KeepMine(chosen.id);replacingFor=null},
            keepBoth={fates[i]=Fate.AddTo(chosen.id);replacingFor=null},
            replace={check-> fates[i]=Fate.Replace(chosen.id,selected.id,check.copy(before=null,after=null));replacingFor=null})
    }
    renaming?.let { i ->
        val current = (fates[i] as? Fate.NewSong)?.title ?: ImportPlan.titleOf(files[i].name)
        AskName("Song title", current, "Use it", onDone = { fates[i] = Fate.NewSong(it); renaming = null }, onDismiss = { renaming = null })
    }
}
