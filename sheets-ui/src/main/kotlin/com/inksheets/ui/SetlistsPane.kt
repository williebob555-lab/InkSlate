package com.inksheets.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.Folder
import com.inksheets.core.PartChoice
import com.inksheets.core.Setlist

/**
 * Setlists, kept in folders that can hold folders: an ensemble, its years, each year's concerts.
 */
@Composable
internal fun SetlistsPane(state: SheetsState) {
    // Held by the state, so leaving a set by Home can land back inside it.
    var folderId by state::setlistFolder
    var openSetlist by state::setlistShown
    var naming by remember { mutableStateOf<Naming?>(null) }
    var sharing by remember { mutableStateOf<String?>(null) }
    // Moving a setlist or a folder to another folder, at any depth - not only by dragging onto one in sight.
    var movingSetlist by remember { mutableStateOf<com.inksheets.core.Setlist?>(null) }
    var movingFolder by remember { mutableStateOf<Folder?>(null) }
    var colouring by remember { mutableStateOf<Setlist?>(null) }
    var colouringFolder by remember { mutableStateOf<Folder?>(null) }
    var clearing by remember { mutableStateOf<Folder?>(null) }
    var joiningFolder by remember { mutableStateOf<Folder?>(null) }
    var joiningInto by remember { mutableStateOf<Setlist?>(null) }

    val version = state.version
    val library = state.library ?: return
    val shown = openSetlist?.let { id -> remember(version, id) { library.setlist(id) } }
    if (shown != null) {
        SetlistView(state, shown, onBack = { openSetlist = null })
        return
    }

    val path = remember(version, folderId) { library.pathTo(folderId) }
    var query by remember { mutableStateOf("") }
    // Searching looks in every folder: the setlists found, wherever they are.
    val folders = remember(version, folderId, query) { if (query.isBlank()) library.foldersIn(folderId) else library.folders.filter { matches(query, it.name) } }
    val sort = state.setlistSort
    val setlists = remember(version, folderId, query, sort) {
        val found = if (query.isBlank()) library.setlistsIn(folderId) else library.setlists.filter { matches(query, it.name) }
        sort.apply(found)
    }

    // Dragging a setlist or folder by its handle: dropped on a folder it goes in, dropped on the
    // path at the top ("Setlists", or a folder above this one) it goes back out to there.
    val targets = remember(folderId, version) { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    var carrying by remember { mutableStateOf<Carried?>(null) }
    var carriedBy by remember { mutableStateOf(Offset.Zero) }
    var carriedAt by remember { mutableStateOf(Offset.Zero) }
    // Worked out when asked, not when composed: the gesture outlives the composition it began in.
    fun overNow() = carrying?.let { c -> targets.entries.firstOrNull { (key, r) -> r.contains(carriedAt) && key != c.targetKey }?.key }
    val over = overNow()
    fun drop() {
        val c = carrying
        val key = overNow()
        carrying = null
        carriedBy = Offset.Zero
        if (c == null || key == null) return
        val into = key.removePrefix(TARGET).takeIf { it.isNotEmpty() }
        when (c) {
            is Carried.Set -> state.change { editSetlist(c.id) { this.folderId = into } }
            is Carried.Dir -> state.change { moveFolder(c.id, into) }
        }
    }
    fun Modifier.target(folder: String?) = onGloballyPositioned { targets[TARGET + (folder ?: "")] = it.boundsInRoot() }
    val litColour = MaterialTheme.colorScheme.primaryContainer
    val liftedColour = MaterialTheme.colorScheme.surfaceContainerHighest
    fun Modifier.lit(folder: String?) = if (carrying != null && over == TARGET + (folder ?: ""))
        background(litColour, RoundedCornerShape(8.dp)) else this
    @Composable
    fun Handle(what: Carried) {
        var origin by remember { mutableStateOf(Offset.Zero) }
        Icon(
            Icons.Default.DragHandle, "Drag into a folder",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
                .pointerInput(what, targets) {
                    detectDragGestures(
                        onDragStart = { at -> carrying = what; carriedBy = Offset.Zero; carriedAt = origin + at },
                        onDragEnd = { drop() },
                        onDragCancel = { carrying = null; carriedBy = Offset.Zero }
                    ) { change, amount ->
                        change.consume()
                        carriedBy += amount
                        carriedAt += amount
                    }
                }
                .padding(12.dp)
        )
    }
    // The whole row picks a setlist or folder up, not only its handle.
    val rowOrigins = remember { HashMap<Carried, Offset>() }
    fun Modifier.carryable(what: Carried) = onGloballyPositioned { rowOrigins[what] = it.boundsInRoot().topLeft }
        .dragAnywhere(
            what to targets,
            onStart = { at -> carrying = what; carriedBy = Offset.Zero; carriedAt = (rowOrigins[what] ?: Offset.Zero) + at },
            onDrag = { amount -> carriedBy += amount; carriedAt += amount },
            onEnd = { drop() },
            onCancel = { carrying = null; carriedBy = Offset.Zero }
        )
    fun Modifier.carried(what: Carried) = if (carrying == what)
        zIndex(1f).graphicsLayer { translationX = carriedBy.x; translationY = carriedBy.y; alpha = 0.85f }
            .background(liftedColour) else this

    Column(Modifier.fillMaxSize()) {
        // Where we are: Setlists > Wind Ensemble > 2025-26
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { folderId = null }, modifier = Modifier.target(null).lit(null)) { Text("Setlists") }
            path.forEach { f ->
                Icon(Icons.Default.ChevronRight, null)
                TextButton(onClick = { folderId = f.id }, modifier = Modifier.target(f.id).lit(f.id)) { Text(f.name) }
            }
            Spacer(Modifier.weight(1f))
            AddButton("New folder") { naming = Naming.NewFolder(folderId) }
            AddButton("New setlist") { naming = Naming.NewSetlist(folderId) }
        }
        HorizontalDivider()
        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text("Search setlists and folders…", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            leadingIcon = { Icon(androidx.compose.material.icons.Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) },
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                focusedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).heightIn(min = 56.dp))
        Box(Modifier.padding(horizontal=12.dp)) {
            var open by remember { mutableStateOf(false) }
            TextButton(onClick={open=true}) {Text(sort.label);Icon(Icons.Default.ArrowDropDown,null)}
            DropdownMenu(open,{open=false}) {
                val dated = remember(version) { library.setlists.any { !it.date.isNullOrBlank() } }
                SetlistSort.entries.filter { it != SetlistSort.DATE || dated }.forEach { o ->
                    DropdownMenuItem(text={Text(o.label)},onClick={state.setlistSort=o;open=false})
                }
            }
        }

        if (folders.isEmpty() && setlists.isEmpty()) {
            Text(
                if (folderId == null) "No setlists yet. A folder can hold an ensemble's years, each with its own setlists."
                else "This folder is empty.",
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(folders, key = { "f" + it.id }) { f ->
                val me = Carried.Dir(f.id)
                Row(Modifier.carried(me).target(f.id).lit(f.id).carryable(me), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        ListRow(
                            icon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ColourBar(f.color)
                                    Icon(Icons.Default.Folder, null, tint = f.color?.let { androidx.compose.ui.graphics.Color(it) } ?: MaterialTheme.colorScheme.primary)
                                }
                            },
                            title = f.name,
                            detail = library.setlistsUnder(f.id).size.let { n -> if (n == 1) "1 setlist" else "$n setlists" },
                            onClick = { folderId = f.id },
                            menu = listOf(
                                "Open" to { folderId = f.id },
                                DIVIDER,
                                "Rename" to { naming = Naming.RenameFolder(f) },
                                "Colour..." to { colouringFolder = f },
                                "Move to..." to { movingFolder = f },
                                "Merge its setlists into one..." to { joiningFolder = f },
                                DIVIDER,
                                "Delete (keeps its setlists)" to { state.deleteFolder(f.id, withSetlists = false) },
                                "Delete with its setlists..." to { clearing = f }
                            )
                        )
                    }
                }
                HorizontalDivider()
            }
            items(setlists, key = { "s" + it.id }) { s ->
                val me = Carried.Set(s.id)
                Row(Modifier.carried(me).carryable(me), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                ListRow(
                    icon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ColourBar(s.color)
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = s.color?.let { androidx.compose.ui.graphics.Color(it) } ?: androidx.compose.material3.LocalContentColor.current)
                        }
                    },
                    title = s.name,
                    detail = listOfNotNull(
                        s.date?.let(::prettyDate),
                        "${s.entries.size} songs",
                        // What the list is ordered by, where it is not the name or the date.
                        when (sort) {
                            SetlistSort.OPENED -> if (s.opened > 0) "opened " + howLongAgo(s.opened, "").lowercase() else "never opened"
                            SetlistSort.ADDED -> if (s.created > 0) "added " + howLongAgo(s.created, "").lowercase() else null
                            else -> null
                        }
                    ).joinToString("  ·  "),
                    onClick = { openSetlist = s.id },
                    menu = listOf(
                        "Open" to { openSetlist = s.id },
                        DIVIDER,
                        "Rename" to { naming = Naming.RenameSetlist(s) },
                        "Colour..." to { colouring = s },
                        (if (s.date.isNullOrBlank()) "Concert date..." else "Change concert date...") to { naming = Naming.SetlistDate(s) },
                        "Move to..." to { movingSetlist = s },
                        "Merge into another setlist..." to { joiningInto = s },
                        DIVIDER,
                        "Share with bandmates..." to { sharing = s.id },
                        DIVIDER,
                        "Delete" to { state.deleteSetlist(s.id) }
                    )
                )
                }
                }
                HorizontalDivider()
            }
        }
    }

    sharing?.let { id -> ShareSetlistDialog(state, id, onClose = { sharing = null }) }
    movingSetlist?.let { s ->
        FolderChoiceDialog(state, "Move “${s.name}” to", current = s.folderId, exclude = null, onChosen = { to ->
            state.change { editSetlist(s.id) { folderId = to } }; movingSetlist = null
        }, onDismiss = { movingSetlist = null })
    }
    movingFolder?.let { f ->
        FolderChoiceDialog(state, "Move “${f.name}” to", current = f.parentId, exclude = f.id, onChosen = { to ->
            state.change { moveFolder(f.id, to) }; movingFolder = null
        }, onDismiss = { movingFolder = null })
    }
    // Every setlist in a folder (and its folders) as one, named for the folder, in the folder.
    joiningFolder?.let { f ->
        val lists = library.setlistsUnder(f.id)
        AskName("One setlist, called", f.name, "Merge ${lists.size}", onDone = { name ->
            state.change {
                val into = addSetlist(name.ifBlank { f.name }, f.id)
                mergeSetlists(lists.map { it.id }, into.id)
            }
            joiningFolder = null
        }, onDismiss = { joiningFolder = null })
    }
    joiningInto?.let { s ->
        SetlistChooserDialog(
            state,
            onChosen = { target ->
                if (target.id != s.id) state.change { mergeSetlists(listOf(s.id), target.id) }
                joiningInto = null
            },
            onDismiss = { joiningInto = null }
        )
    }
    clearing?.let { f ->
        val lists = library.setlistsUnder(f.id)
        SheetDialog(
            title = "Delete ${f.name} and its setlists?",
            onDismiss = { clearing = null },
            buttons = {
                TextButton(onClick = { clearing = null }) { Text("Keep them") }
                TextButton(onClick = {
                    state.deleteFolder(f.id, withSetlists = true)
                    if (folderId == f.id) folderId = f.parentId
                    clearing = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        ) {
            Text(
                "${lists.size} setlist${if (lists.size == 1) "" else "s"} go, on all your devices. The songs in them stay in your library.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
    colouringFolder?.let { f ->
        ColourDialog("Colour for ${f.name}", f.color, onChosen = { state.setFolderColor(f.id, it); colouringFolder = null }, onDismiss = { colouringFolder = null })
    }
    colouring?.let { s ->
        ColourDialog("Colour for ${s.name}", s.color, onChosen = { state.setSetlistColor(s.id, it); colouring = null }, onDismiss = { colouring = null })
    }
    naming?.let { n ->
        NameDialog(
            title = n.title,
            initial = n.initial,
            onDone = { name ->
                when (n) {
                    is Naming.NewFolder -> state.change { addFolder(name, n.parent) }
                    is Naming.NewSetlist -> state.change { addSetlist(name, n.folder) }
                    is Naming.RenameFolder -> state.change { renameFolder(n.folder.id, name) }
                    is Naming.RenameSetlist -> state.change { editSetlist(n.setlist.id) { this.name = name } }
                    is Naming.SetlistDate -> state.change { editSetlist(n.setlist.id) { this.date = readDate(name) } }
                }
                naming = null
            },
            onDismiss = { naming = null }
        )
    }
}

/** What is being dragged: a setlist or a folder, by id. */
private sealed class Carried {
    abstract val id: String
    data class Set(override val id: String) : Carried()
    data class Dir(override val id: String) : Carried()
    /** A folder is not a place to drop itself. */
    val targetKey: String? get() = if (this is Dir) TARGET + id else null
}

private const val TARGET = "into:"

private sealed class Naming(val title: String, val initial: String = "") {
    class NewFolder(val parent: String?) : Naming("New folder")
    class NewSetlist(val folder: String?) : Naming("New setlist")
    class RenameFolder(val folder: Folder) : Naming("Rename folder", folder.name)
    class RenameSetlist(val setlist: Setlist) : Naming("Rename setlist", setlist.name)
    class SetlistDate(val setlist: Setlist) : Naming("Concert date (e.g. 2026-10-03, blank for none)", setlist.date.orEmpty())
}

/** How the setlists are listed. */
enum class SetlistSort(val label: String) {
    AZ("A to Z"), OPENED("Recently opened"), ADDED("Recently added"), DATE("Concert date");

    fun apply(list: List<Setlist>): List<Setlist> = when (this) {
        AZ -> list
        OPENED -> list.sortedByDescending { it.opened }
        ADDED -> list.sortedByDescending { it.created }
        // Soonest concert first, past ones after in the order they were, undated last.
        DATE -> {
            val today = java.time.LocalDate.now().toString()
            val (dated, undated) = list.partition { !it.date.isNullOrBlank() }
            val (coming, past) = dated.partition { it.date!! >= today }
            coming.sortedBy { it.date } + past.sortedByDescending { it.date } + undated
        }
    }
}

/** How a setlist's songs are shown. Only a view: the set's own order is changed by dragging. */
enum class EntrySort(val label: String) {
    SET("Set order"), AZ("A to Z"), COMPOSER("Composer"), OPENED("Recently opened")
}

/** A date typed any usual way - 2026-10-03, 10/3/2026, 3 Oct 2026, Oct 3 2026 - as 2026-10-03; null when blank or unreadable. */
internal fun readDate(text: String): String? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val patterns = listOf("yyyy-M-d", "M/d/yyyy", "M/d/yy", "d MMM yyyy", "MMM d yyyy", "MMM d, yyyy", "d MMMM yyyy", "MMMM d yyyy", "MMMM d, yyyy")
    for (p in patterns) {
        runCatching { return java.time.LocalDate.parse(t, java.time.format.DateTimeFormatter.ofPattern(p, java.util.Locale.ENGLISH)).toString() }
    }
    return null
}

/** 2026-10-03 as "3 Oct 2026". */
internal fun prettyDate(iso: String): String =
    runCatching { java.time.LocalDate.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault())) }.getOrDefault(iso)

@Composable
private fun SetlistView(state: SheetsState, setlist: Setlist, onBack: () -> Unit) {
    val library = state.library ?: return
    var adding by remember { mutableStateOf(false) }
    var colouringEntry by remember { mutableStateOf<com.inksheets.core.SetlistEntry?>(null) }
    // Everything the song list offers for a song, here too.
    var merging by remember { mutableStateOf<com.inksheets.core.Song?>(null) }
    var recordingsFor by remember { mutableStateOf<com.inksheets.core.Song?>(null) }
    var addingElsewhere by remember { mutableStateOf<com.inksheets.core.SetlistEntry?>(null) }
    var startingAt by remember { mutableStateOf<com.inksheets.core.SetlistEntry?>(null) }
    var colouringSong by remember { mutableStateOf<com.inksheets.core.Song?>(null) }
    val version = state.version
    val songs = remember(version) { library.songs.associateBy { it.id } }
    val preferred = setlist.defaultInstrument
    val instrumentName = preferred?.let { com.inksheets.core.Instruments.byId[it]?.name ?: it }
    val decisionKey = setlist.id + ":" + preferred.orEmpty()
    val alreadyPlaying = preferred == null || state.profile?.instruments?.firstOrNull()?.let {
        com.inksheets.core.PartChoice.seat(it).first == preferred
    } == true
    var promptDismissed by remember(setlist.id, preferred) {
        mutableStateOf(decisionKey in state.declinedSetlistInstruments)
    }
    var instrumentMenu by remember(setlist.id) { mutableStateOf(false) }
    var checking by remember(setlist.id) { mutableStateOf(false) }
    if(checking) SetCheck(state,setlist){checking=false}

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(setlist.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
            Box {
                IconButton(onClick = { instrumentMenu = true }) {
                    Icon(Icons.Default.MoreVert,"Set options")
                }
                DropdownMenu(expanded = instrumentMenu, onDismissRequest = { instrumentMenu = false }) {
                    if(state.playing?.first==setlist.id) DropdownMenuItem(text={Text("Close set")},onClick={instrumentMenu=false;state.closeSetlist()})
                    HorizontalDivider()
                    Text(instrumentName ?: "Default instrument",Modifier.padding(horizontal=12.dp))
                    DropdownMenuItem(text = { Text("No default instrument") }, onClick = {
                        instrumentMenu = false
                        state.change { editSetlist(setlist.id) { defaultInstrument = null } }
                    })
                    com.inksheets.core.Instruments.all.forEach { instrument ->
                        DropdownMenuItem(text = { Text(instrument.name) }, onClick = {
                            instrumentMenu = false
                            state.change { editSetlist(setlist.id) { defaultInstrument = instrument.id } }
                        })
                    }
                }
                DropdownMenu(
                    expanded = !alreadyPlaying && !promptDismissed && !instrumentMenu,
                    onDismissRequest = {
                        state.declinedSetlistInstruments.add(decisionKey)
                        promptDismissed = true
                    }
                ) {
                    DropdownMenuItem(text = { Text("Switch to $instrumentName") }, onClick = {
                        promptDismissed = true
                        val profile = state.profiles.firstOrNull { profile ->
                            profile.instruments.firstOrNull()?.let { com.inksheets.core.PartChoice.seat(it).first } == preferred
                        }
                        if (profile != null) state.chooseProfile(profile.id)
                        else preferred?.let { state.chooseOneOff(it) }
                    })
                    DropdownMenuItem(text = { Text("Keep current instrument") }, onClick = {
                        state.declinedSetlistInstruments.add(decisionKey)
                        promptDismissed = true
                    })
                }
            }
            if (setlist.entries.isNotEmpty()) {
                TextButton(onClick = { state.playSetlist(setlist.id, 0) }) {
                    Icon(Icons.Default.PlayArrow, null)
                    Text("Start")
                }
            }
            IconButton(onClick={adding=true}) {Icon(Icons.Default.Add,"Add songs")}
        }
        HorizontalDivider()
        val entrySort = state.entrySort
        Row(
            Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically
        ) {
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                TextButton(onClick={menu=true}) { Text(entrySort.label,maxLines=1);Icon(Icons.Default.ArrowDropDown,null) }
                DropdownMenu(menu,{menu=false}) {
                    EntrySort.entries.forEach { o ->
                        DropdownMenuItem(text={Text(o.label)},onClick={state.entrySort=o;menu=false})
                    }
                    if(entrySort!=EntrySort.SET) DropdownMenuItem(text={Text("Save this order")},onClick={
                        val sorted=sortEntries(setlist.entries,songs,entrySort)
                        state.reorderSetlist(setlist.id,sorted.map { it.id })
                        state.setlistReordered(setlist.id)
                        state.entrySort=EntrySort.SET
                        menu=false
                    })
                }
            }
            if(entrySort!=EntrySort.SET) TextButton(onClick={
                val sorted=sortEntries(setlist.entries,songs,entrySort)
                val first=sorted.firstOrNull { it.songId in songs }
                if(first!=null) state.playSetlist(setlist.id,setlist.entries.indexOf(first),once=sorted.map { it.id })
            }) {Text("Play once")}
            TextButton(onClick={checking=true}) {Text("Check set")}
        }
        // Grab a song by its handle, or hold it anywhere, and drag it to its new place; it is
        // written when let go. Only in set order: sorted any other way, a drag would mean nothing.
        val listState = rememberLazyListState()
        // A song removed from the library is not shown, but keeps its place: brought back from the
        // trash, it is back where it was.
        val order = remember(setlist.entries, version, entrySort) {
            sortEntries(setlist.entries.filter { songs[it.songId] != null }, songs, entrySort).toMutableStateList()
        }
        val draggable = entrySort == EntrySort.SET
        var dragging by remember { mutableStateOf<String?>(null) }
        // Where the lifted song should be: where its row was when picked up, plus how far the
        // finger has gone since. Its picture is drawn there, whatever the list has done around
        // it - so it stays under the finger. It used to be moved by the difference between two
        // rows' places after each swap, which is right only when the rows are the same height,
        // and with a song's parts shown under it they are not: the song jumped and sprang back.
        var anchor by remember { mutableStateOf(0f) }
        var finger by remember { mutableStateOf(0f) }
        fun rowOffset(id: String?): Float? = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.offset?.toFloat()
        fun pickUp(id: String) {
            dragging = id
            anchor = rowOffset(id) ?: 0f
            finger = 0f
        }
        fun dragTo(delta: Float) {
            val id = dragging ?: return
            finger += delta
            val items = listState.layoutInfo.visibleItemsInfo
            val me = items.firstOrNull { it.key == id } ?: return
            val centre = anchor + finger + me.size / 2f
            val over = items.firstOrNull { it.key != id && it.index in order.indices && centre > it.offset && centre < it.offset + it.size } ?: return
            val from = order.indexOfFirst { it.id == id }
            if (from < 0 || over.index == from) return
            // The list keeps its first row in place when rows move; keep the view where it is.
            val first = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            order.add(over.index, order.removeAt(from))
            listState.requestScrollToItem(first, firstOffset)
        }
        fun dropped() {
            if (dragging != null) {
                state.reorderSetlist(setlist.id, order.map { it.id })
                state.setlistReordered(setlist.id)
            }
            dragging = null
            finger = 0f
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            itemsIndexed(order, key = { _, e -> e.id }) { index, entry ->
                val song = songs[entry.songId]
                val lifted = dragging == entry.id
                Column(
                    (if (lifted) Modifier.zIndex(1f).graphicsLayer { translationY = anchor + finger - (rowOffset(entry.id) ?: (anchor + finger)) }
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    else Modifier)
                        // Anywhere on the song, not only its handle: hold it, then drag. A quick
                        // swipe still scrolls the list and a tap still opens the song.
                        .dragAnywhere(
                            entry.id,
                            enabled = draggable,
                            onStart = { pickUp(entry.id) },
                            onDrag = { dragTo(it.y) },
                            onEnd = { dropped() },
                            onCancel = { dropped() }
                        )
                ) {
                    val handle: @Composable () -> Unit = {
                        Icon(
                            Icons.Default.DragHandle, "Drag to reorder",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .pointerInput(entry.id) {
                                    detectDragGestures(
                                        onDragStart = { pickUp(entry.id) },
                                        onDragEnd = { dropped() },
                                        onDragCancel = { dropped() }
                                    ) { change, amount -> change.consume(); dragTo(amount.y) }
                                }
                                .padding(12.dp)
                        )
                    }
                    if (song == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                ListRow(icon = {}, title = "(removed from the library)", detail = null, onClick = {}, menu = listOf(
                                    "Remove from setlist" to { state.takeOut(setlist.id, entry.id) }
                                ))
                            }
                        }
                    } else {
                        SongRow(
                            // Its colour in this setlist, where it has one; else its own.
                            song = song.copy(title = entry.label ?: song.title, color = entry.color ?: song.color),
                            note = entry.page?.let { page ->
                                (if (entry.label != null) song.title + " \u00B7 " else "") + "Opens at page $page" +
                                    (state.entryPart(entry, song)?.let { " \u00B7 " + com.inksheets.core.Instruments.partName(it) } ?: "")
                            },
                            onStartPage = { startingAt = entry },
                            unsure = PartChoice.fit(song, state.profile) == PartChoice.Fit.UNKNOWN,
                            standIn = PartChoice.standIn(song, state.profile)?.let { com.inksheets.core.Instruments.partName(it) },
                            chosenPart = state.entryPart(entry, song),
                            onPart = { p ->
                                if (state.entryPart(entry,song)?.id != p.id)
                                    state.setEntryPage(setlist.id,entry.id,p.firstPage ?: 1,p.id)
                                state.playSetlist(setlist.id, setlist.entries.indexOfFirst { it.id == entry.id }.coerceAtLeast(0))
                            },
                            onColour = { colouringEntry = entry },
                            onOpen = { state.playSetlist(setlist.id, setlist.entries.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)) },
                            onLook = { state.entryPart(entry, song)?.let { state.peeking = song to it } },
                            onEdit = { state.openEditor(song) },
                            onEditParts = { state.openEditor(song, SongSection.PARTS) },
                            onShare = { state.openEditor(song, SongSection.SHARE) },
                            onAddToSetlist = { addingElsewhere = entry },
                            onTakeOutOfSetlist = { state.takeOut(setlist.id, entry.id) },
                            onRecordings = { recordingsFor = song },
                            onNotes = { state.notesFor = song },
                            onMerge = { merging = song },
                            onDelete = { state.removeSong(song) },
                            colourLabel = "Colour in this setlist...",
                            onColourEverywhere = { colouringSong = song },
                            trailing = {
                                // Its place in the set, however the list is sorted.
                                Text("${setlist.entries.indexOfFirst { it.id == entry.id } + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 4.dp))
                            }
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    colouringSong?.let { song ->
        ColourDialog("Colour for ${song.title}", song.color, onChosen = { state.setSongColor(song.id, it); colouringSong = null }, onDismiss = { colouringSong = null })
    }
    merging?.let { song ->
        PickSongDialog(
            state, title = "Put \u201C${song.title}\u201D into which song?", exclude = song.id, near = song.title,
            onChosen = { into -> state.mergeSongs(song.id, into.id); merging = null },
            onDismiss = { merging = null }
        )
    }
    recordingsFor?.let { song -> InHomePanel { AudioDialog(state, song, onClose = { recordingsFor = null }) } }
    startingAt?.let { entry -> InHomePanel { StartPageDialog(state, setlist.id, entry) { startingAt = null } } }
    addingElsewhere?.let { entry ->
        SetlistChooserDialog(
            state,
            onChosen = { other -> state.change { addToSetlist(other.id, entry.songId, part = entry.part, page = entry.page, label = entry.label) }; addingElsewhere = null },
            onDismiss = { addingElsewhere = null }
        )
    }
    colouringEntry?.let { e ->
        ColourDialog(
            "Colour in “${setlist.name}”", e.color,
            onChosen = { state.setEntryColor(setlist.id, e.id, it); colouringEntry = null },
            onDismiss = { colouringEntry = null }
        )
    }
    if (adding) {
        SongChooserDialog(
            state,
            onChosen = { chosen -> state.change { chosen.forEach { addToSetlist(setlist.id, it.id) } }; adding = false },
            onDismiss = { adding = false }
        )
    }
}

/** A line between one kind of thing a menu does and the next. */
internal val DIVIDER: Pair<String, () -> Unit> = "" to {}

@Composable
internal fun ListRow(
    icon: @Composable () -> Unit,
    title: String,
    detail: String?,
    onClick: () -> Unit,
    menu: List<Pair<String, () -> Unit>> = emptyList()
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (menu.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Options") }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    menu.forEach { (label, action) ->
                        if (label.isEmpty()) HorizontalDivider()
                        else DropdownMenuItem(text = { Text(label, color = if (label.startsWith("Delete")) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified) },
                            onClick = { open = false; action() })
                    }
                }
            }
        }
    }
}

@Composable
internal fun NameDialog(title: String, initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    SheetDialog(
        title = title,
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
            TextButton(onClick = { if (text.isNotBlank()) onDone(text.trim()) }, enabled = text.isNotBlank()) { Text("OK") }
        }
    ) {
        OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (text.isNotBlank()) onDone(text.trim()) }))
    }
}

/** Which page an entry opens at in its set, typed; empty for the song's start. */
@Composable
private fun StartPageDialog(state: SheetsState, setlistId: String, entry: com.inksheets.core.SetlistEntry, onClose: () -> Unit) {
    val song = state.library?.song(entry.songId) ?: return onClose()
    var part by remember(entry.id) {mutableStateOf(state.entryPart(entry,song))}
    var picking by remember {mutableStateOf(false)}
    val pages by androidx.compose.runtime.produceState<Int?>(null,part) {
        value=null
        val file=part?.let { state.fileOf(it.file) }
        if(file!=null) value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { state.platform.pageCount(file) }.getOrNull()
        }
    }
    val first = part?.firstPage ?: 1
    val last = minOf(part?.lastPage ?: Int.MAX_VALUE,pages ?: Int.MAX_VALUE)
    var text by remember(part) { mutableStateOf(if(part?.id==entry.part)entry.page?.toString().orEmpty() else "") }
    val page = if(text.isEmpty()) first else text.toIntOrNull()
    val good = part!=null && page!=null && page in first..last
    SheetDialog(title = "Part and start page", onDismiss = onClose, buttons = {
        if(entry.part!=null || entry.page!=null) TextButton(onClick={state.setEntryPage(setlistId,entry.id,null);onClose()}) {Text("Reset")}
        TextButton(onClick=onClose) {Text("Cancel")}
        TextButton(enabled=good,onClick={state.setEntryPage(setlistId,entry.id,page,part?.id);onClose()}) {Text("Save")}
    }) {
        Column {
            Box {
                TextButton(onClick={picking=true}) {Text(part?.let(::partName) ?: "Choose part");Icon(Icons.Default.ArrowDropDown,null)}
                DropdownMenu(picking,{picking=false}) {
                    song.parts.forEach { option ->
                        DropdownMenuItem(text={Text(partName(option)+" · "+option.file.substringAfterLast('/'))},onClick={part=option;picking=false})
                    }
                }
            }
            OutlinedTextField(text,{text=it.filter(Char::isDigit).take(5)},label={Text("Page")},singleLine=true,isError=!good,
                supportingText = { Text(if (last == Int.MAX_VALUE) "Only in this setlist" else "$first to $last. Only in this setlist") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Pick a setlist anywhere in the folders, for "Add to setlist". */
@Composable
internal fun SetlistChooserDialog(state: SheetsState, onChosen: (Setlist) -> Unit, onDismiss: () -> Unit) {
    val library = state.library ?: return
    var creating by remember { mutableStateOf(false) }
    SheetDialog(
        title = "Add to setlist",
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = { creating = true }) { Text("New setlist") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    ) {
        var query by remember { mutableStateOf("") }
        Column {
        ListSearch(library.setlists.size, query, { query = it }, "Find a setlist")
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(library.setlists.filter { matches(query, it.name, library.pathTo(it.folderId).joinToString(" ") { f -> f.name }) }, key = { it.id }) { s ->
                val where = library.pathTo(s.folderId).joinToString(" › ") { it.name }
                ListRow(
                    icon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                    title = s.name,
                    detail = where.ifEmpty { null },
                    onClick = { onChosen(s) }
                )
            }
        }
        }
    }
    if (creating) {
        NameDialog("New setlist", "", onDone = { name ->
            creating = false
            var made: Setlist? = null
            state.change { made = addSetlist(name) }
            made?.let(onChosen)
        }, onDismiss = { creating = false })
    }
}

/** A setlist's entries in [sort]'s order; the set's own order for [EntrySort.SET]. */
internal fun sortEntries(
    entries: List<com.inksheets.core.SetlistEntry>,
    songs: Map<String, com.inksheets.core.Song>,
    sort: EntrySort
): List<com.inksheets.core.SetlistEntry> = when (sort) {
    EntrySort.SET -> entries
    EntrySort.AZ -> entries.sortedBy { e -> songs[e.songId]?.title?.let { com.inksheets.core.Library.sortKey(it) } ?: "" }
    EntrySort.COMPOSER -> entries.sortedWith(compareBy(
        { e -> songs[e.songId]?.composers?.firstOrNull()?.lowercase() ?: "￿" },
        { e -> songs[e.songId]?.title?.let { com.inksheets.core.Library.sortKey(it) } ?: "" }
    ))
    EntrySort.OPENED -> entries.sortedByDescending { e -> songs[e.songId]?.opened ?: 0L }
}

/**
 * Where to put a setlist or folder: the top, or any folder at any depth, each under its parent -
 * the one it is in now marked; [exclude] (a folder being moved) and what is inside it left out.
 */
@Composable
private fun FolderChoiceDialog(state: SheetsState, title: String, current: String?, exclude: String?, onChosen: (String?) -> Unit, onDismiss: () -> Unit) {
    val library = state.library ?: return
    var query by remember { mutableStateOf("") }
    val all = remember(state.version) {
        library.folders.filter { f -> exclude == null || library.pathTo(f.id).none { it.id == exclude } }
            .map { f -> f to library.pathTo(f.id) }.sortedBy { (_, path) -> path.joinToString("/") { it.name.lowercase() } }
    }
    SheetDialog(title = title, onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            ListSearch(all.size, query, { query = it }, "Find a folder")
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                @Composable fun row(name: String, depth: Int, id: String?) = Row(
                    Modifier.fillMaxWidth().clickable { onChosen(id) }.padding(start = (8 + depth * 18).dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                    Text(name, modifier = Modifier.padding(start = 10.dp).weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if (id == current) Text("here now", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (query.isBlank()) row("Setlists (the top)", 0, null)
                for ((f, path) in all) if (matches(query, f.name, path.joinToString(" ") { it.name })) row(f.name, if (query.isBlank()) path.size else 0, f.id)
            }
        }
    }
}
