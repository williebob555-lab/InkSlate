package com.inksheets.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Timer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inksheets.core.Instruments
import com.inksheets.core.PartChoice
import com.inksheets.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * InkSheets' home: the library for the instrument being played, and the setlists.
 *
 * Shown in the Home tab of the same workspace InkSlate uses, so a song opens as a tab beside the
 * others with the full editor - pens, annotations, live sync - behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetsHome(state: SheetsState, onOpenSettings: () -> Unit) {
    val panels = remember(state) { InlineMusicPages() }
    androidx.compose.runtime.CompositionLocalProvider(LocalHomePanelHost provides panels) { SheetsHomeBody(state, panels, onOpenSettings) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetsHomeBody(state: SheetsState, panels: InlineMusicPages, onOpenSettings: () -> Unit) = Box(Modifier.fillMaxSize()) {
    var tab by state::homeTab
    var showMetronome by remember { mutableStateOf(false) }
    var showTuner by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var chooseFolder by remember { mutableStateOf(false) }
    var openShared by remember { mutableStateOf(false) }
    var showDeleted by remember { mutableStateOf(false) }
    var heldBackKept by remember { mutableStateOf(false) }
    var backupToImport by remember { mutableStateOf<java.io.File?>(null) }
    var backupsLookedAt by remember { mutableStateOf(0) }
    // A MobileSheets backup put in the music folder is noticed and offered, once.
    val waitingBackup = remember(state.root, state.version, backupsLookedAt) {
        state.root?.listFiles { f -> f.isFile && f.extension.equals("msb", ignoreCase = true) }
            ?.firstOrNull { state.platform.pref(backupDoneKey(it)) == null }
    }

    // Scans nobody has read yet are read in the background, a page at a time.
    var reading by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(state.library) {
        if (state.library == null) return@LaunchedEffect
        // The folder is the library: what is in it now, before anything else.
        withContext(Dispatchers.IO) { state.scanFolder() }
        withContext(Dispatchers.IO) {
            runCatching {
                state.readUnknownParts { done, of -> reading = if (done < of) done to of else null }
            }
        }
        reading = null
    }

    // Edits from other devices arrive through the synced folder; look for them now and then.
    // Other devices' changes and the folder itself are watched by the state, all the time -
    // see SheetsState.startWatching - not only while Home is on screen.

    // Under the remote (a screen of its own over this one): out of reach - not read out, not focused.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()
        .then(if (state.remote.remoteOpen) Modifier.underCover() else Modifier)) {
    // On a phone the buttons need the whole bar; the name goes.
    val narrow = maxWidth < 520.dp
    val compactHeader = maxWidth < 760.dp
    // Large text needs that much more of the bar for the name.
    val textScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val showAppTitle = maxWidth >= 520.dp * (if (textScale > 1.2f) textScale * 1.1f else 1f)
    val sideNavigation = maxWidth >= 760.dp
    // A phone on its side: the list needs every line it can get (see SongsPane).
    val low = maxHeight < 440.dp
    androidx.compose.runtime.SideEffect { state.lowScreen = low }
    // Editing goes on beside the library where there is room for both, else over it - the library
    // still there underneath, at the same place in the same search.
    val beside = maxWidth >= 840.dp
    val paneled = panels.order.isNotEmpty()
    val homeWidth = maxWidth
    Column(Modifier.fillMaxSize().then(if (paneled && !beside) Modifier.underCover() else Modifier)) {
        TopAppBar(
            title = { if (showAppTitle) Text("InkSheets", maxLines = 1) },
            actions = {
                if (!narrow) InstrumentChooser(state, compact = compactHeader)
                // Playback mode, from a song left behind: paused or played on from here.
                if (Recording.session) {
                    IconButton(
                        onClick = { Recording.playPause(state) },
                        modifier = if (Recording.playing) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, androidx.compose.foundation.shape.CircleShape) else Modifier
                    ) {
                        if (Recording.playing) Icon(Icons.Default.Pause, "Pause the recording")
                        else Icon(Icons.Default.PlayArrow, "Play the recording")
                    }
                }
                // Each opens its window and closes it again; lit while it is open.
                val tunerShown = showTuner || state.tunerOpen
                if (!compactHeader || showMetronome)
                IconButton(
                    onClick = { showMetronome = !showMetronome },
                    modifier = if (showMetronome) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, androidx.compose.foundation.shape.CircleShape) else Modifier
                ) { Icon(Icons.Default.Timer, "Metronome") }
                IconButton(
                    onClick = { if (tunerShown) { showTuner = false; state.tunerOpen = false } else showTuner = true },
                    modifier = if (tunerShown) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, androidx.compose.foundation.shape.CircleShape) else Modifier
                ) { Icon(Icons.Default.GraphicEq, "Tuner") }
                // Named, not an icon among icons: the first thing a new library needs.
                if (state.library != null) {
                    if (compactHeader) IconButton(onClick = { showImport = true }) { Icon(Icons.Default.LibraryAdd, "Add music") }
                    else TextButton(onClick = { showImport = true }) {
                        Icon(Icons.Default.LibraryAdd, null)
                        Spacer(Modifier.size(6.dp))
                        Text("Add music")
                    }
                }
                HomeDevicesButton(state, compact = compactHeader)
                var more by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { more = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        if (compactHeader && !showMetronome) DropdownMenuItem(
                            text = { Text("Metronome") }, leadingIcon = { Icon(Icons.Default.Timer, null) },
                            onClick = { more = false; showMetronome = true }
                        )
                        @Composable fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { more = false; action() })
                        if (state.library != null) {
                            item("Open a shared setlist...", Icons.Default.LibraryAdd) { openShared = true }
                            item("Recently deleted...", Icons.Default.Delete) { showDeleted = true }
                            HorizontalDivider()
                        }
                        item("Play together (lead or follow)...", Icons.Default.Devices) { state.companionOpen = true }
                        item("Remote...", Icons.Default.Gamepad) { state.remote.remoteOpen = true }
                        HorizontalDivider()
                        item("Change library...", Icons.Default.FolderOpen) { chooseFolder = true }
                        item("Settings", Icons.Default.Settings, onOpenSettings)
                        // The window covers the whole screen, title bar and all, so it closes from here.
                        if (state.platform.canWindow) {
                            HorizontalDivider()
                            val windowed = state.platform.windowed
                            DropdownMenuItem(
                                text = { Text(if (windowed) "Cover the whole screen" else "Show in a window") },
                                leadingIcon = { Icon(if (windowed) Icons.Default.Fullscreen else Icons.Default.FullscreenExit, null) },
                                onClick = { more = false; state.platform.setWindowed(!windowed) }
                            )
                            // Another screen, where there is one: covered, or the window put there.
                            val screens = state.platform.screens()
                            if (screens.size > 1) screens.forEachIndexed { i, name ->
                                DropdownMenuItem(
                                    text = { Text("Move to $name") },
                                    leadingIcon = { Icon(Icons.Default.Monitor, null) },
                                    onClick = { more = false; state.platform.moveToScreen(i) }
                                )
                            }
                        }
                        if (state.platform.canQuit) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Minimise") },
                                leadingIcon = { Icon(Icons.Default.Minimize, null) },
                                onClick = { more = false; state.platform.minimise() }
                            )
                            DropdownMenuItem(
                                text = { Text("Quit InkSheets") },
                                leadingIcon = { Icon(Icons.Default.PowerSettingsNew, null) },
                                onClick = { more = false; state.platform.quit() }
                            )
                        }
                    }
                }
            }
        )

        if (narrow) Surface(color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.LibraryMusic, null, tint = MaterialTheme.colorScheme.primary)
                Text("Playing", modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
                InstrumentChooser(state)
            }
        }
        FollowBanner(state)
        if (state.library == null && state.opening) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Opening your library...", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (state.library == null) {
            Welcome(onChoose = { chooseFolder = true })
        } else {
            RecoveredRecordingNotice(state)
            PlaybackProblem(state)
            reading?.let { (done, of) ->
                Text(
                    "Reading the instrument off scanned parts: ${done + 1} of $of",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            waitingBackup?.let { msb ->
                androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Found a MobileSheets backup: ${msb.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            state.platform.setPref(backupDoneKey(msb), "skipped")
                            backupsLookedAt++
                        }) { Text("Not now") }
                        Button(onClick = { backupToImport = msb }) { Text("Import it") }
                    }
                }
            }
            // Many files gone at once (a folder renamed or deleted, a drive not there): nothing was
            // removed - asked here, where it shows, not five scrolls down in Settings.
            state.lastScan?.heldBack?.takeIf { it > 0 && !heldBackKept }?.let { n ->
                androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$n parts' files went from the music folder at once. Remove them from the library?",
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { heldBackKept = true }) { Text("Keep") }
                        TextButton(onClick = {
                            Thread({ state.scanFolder(allowMassRemoval = true) }, "remove-held").apply { isDaemon = true; start() }
                        }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            // Bookmarks is a tab only while there are some.
            val marked = remember(state.version) { state.library?.songs.orEmpty().filter { it.bookmarks.isNotEmpty() } }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                HomeNavigation(
                    state = state,
                    hasBookmarks = marked.isNotEmpty(),
                    onOpenSettings = onOpenSettings,
                    onOpenDeleted = { showDeleted = true },
                    compact = !sideNavigation || (paneled && homeWidth < 1200.dp)
                )
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // On the songs these are after Search and Resume (see SongsPane).
                    if (!sideNavigation && tab != 0) HomeCompactNavigation(state, marked.isNotEmpty())
                    when (tab) {
                        0 -> SongsPane(state, compactNavigation = !sideNavigation, onAddMusic = { showImport = true })
                        2 -> BookmarksPane(state, marked)
                        else -> SetlistsPane(state)
                    }
                }
                if (paneled && beside) HomePanel(state, panels, Modifier.width(minOf(620.dp, homeWidth * .5f)).fillMaxHeight())
            }
        }
    }
    if (paneled && !beside) HomePanel(state, panels, Modifier.fillMaxSize()
        .windowInsetsPadding(androidx.compose.material3.TopAppBarDefaults.windowInsets))
    }
    SongEditorHost(state)
    if (state.homeInFront) MissingFileDialog(state)
    if (state.pickingOneOff) OneOffInstrumentDialog(state)
    if (showMetronome) MetronomeDialog(state, onClose = { showMetronome = false })
    if (showTuner || state.tunerOpen) TunerDialog(state, onClose = { showTuner = false; state.tunerOpen = false })
    if (showImport) AddMusicDialog(state, onClose = { showImport = false })
    SaveTabsDialog(state)
    IncomingDialog(state)
    if (state.homeInFront) SetProblemDialog(state)
    PageViewer(state)
    // A zip shared or dropped from outside: straight to the bulk import's review.
    state.downloadWaiting?.let { zip -> BulkImportDialog(state, onClose = { state.downloadWaiting = null; state.nextOffered() }, start = zip) }
    backupToImport?.let { msb -> MobileSheetsDialog(state, onClose = { backupToImport = null; backupsLookedAt++ }, backup = msb) }
    if (openShared) OpenSharedDialog(state, onClose = { openShared = false })
    if (showDeleted) RecentlyDeletedDialog(state, onClose = { showDeleted = false })
    if (state.homeInFront) UndoBar(state)
    if (state.companionOpen) ConnectionsDialog(state, onClose = { state.companionOpen = false })
    if (state.homeInFront) state.notesFor?.let { song -> NotesDialog(state, song, onClose = { state.notesFor = null }) }
    if (state.remote.remoteOpen) RemoteScreen(state, onClose = { state.remote.remoteOpen = false })
    if (chooseFolder) {
        FolderPickerDialog(
            title = "Choose your library folder",
            start = state.root ?: state.platform.startFolder,
            onChosen = { state.open(it); chooseFolder = false },
            onDismiss = { chooseFolder = false }
        )
    }
}

@Composable
private fun Welcome(onChoose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Your music library", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.size(12.dp))
        Text(
            "Choose the folder your sheet music is in - ideally one Syncthing shares between " +
                "your devices. The library, setlists and annotations live in that folder, so " +
                "every device that has it sees the same music.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.size(20.dp))
        Button(onClick = onChoose) { Text("Choose folder") }
    }
}

/** The instrument being played: only its parts are shown, and its part opens first. */
@Composable
private fun InstrumentChooser(state: SheetsState, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    if (editing) ProfilesDialog(state, onClose = { editing = false })
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.widthIn(max = if (compact) 152.dp else 260.dp)) {
            Text(state.profile?.name ?: "All instruments", maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.oneOff?.let { _ ->
                DropdownMenuItem(text = { Text(state.profile?.name ?: "") }, leadingIcon = { Icon(Icons.Default.Check, null) }, onClick = { open = false })
            }
            DropdownMenuItem(text = { Text("All instruments") }, onClick = { state.chooseProfile(null); open = false })
            state.profiles.forEach { p ->
                DropdownMenuItem(text = { Text(p.name) }, onClick = { state.chooseProfile(p.id); open = false })
            }
            DropdownMenuItem(text = { Text("Select instrument...") }, onClick = { open = false; state.oneOffReshows = false; state.pickingOneOff = true })
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Edit instruments...") }, onClick = { open = false; editing = true })
        }
    }
}

@Composable
private fun SongsPane(state: SheetsState, compactNavigation: Boolean = false, onAddMusic: () -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    var addingToSetlist by remember { mutableStateOf<Song?>(null) }
    // Songs chosen to act on together (a hold on one starts it, as in Slate's Home).
    val picked = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var addingPicked by remember { mutableStateOf(false) }
    var recordingsFor by remember { mutableStateOf<Song?>(null) }
    var sortName by rememberSaveable { mutableStateOf(SongSort.AZ.name) }
    val sort = SongSort.valueOf(sortName)
    var withRecording by rememberSaveable { mutableStateOf(false) }
    var notInSet by rememberSaveable { mutableStateOf(false) }
    var noInstrument by rememberSaveable { mutableStateOf(false) }
    var noTempo by rememberSaveable { mutableStateOf(false) }
    var missingOnly by rememberSaveable { mutableStateOf(false) }
    var merging by remember { mutableStateOf<Song?>(null) }
    var colouring by remember { mutableStateOf<Song?>(null) }
    var compactFilters by remember { mutableStateOf(false) }

    val version = state.version
    // What each filter would pick out of the whole library - a filter that would show nothing,
    // or everything, is not offered.
    val onDisk = state.lastScan?.onDisk
    val counts = remember(version, onDisk) {
        val lib = state.library
        val all = lib?.songs.orEmpty()
        val inSets = lib?.setlists.orEmpty().flatMap { l -> l.entries.map { it.songId } }.toSet()
        FilterCounts(
            total = all.size,
            recording = all.count { it.audio.isNotEmpty() },
            notInSet = all.count { it.id !in inSets },
            noInstrument = all.count { s -> s.parts.any { it.instrument == null } },
            noTempo = all.count { it.tempo == null },
            // From what the last folder scan found, not a look at the disk for every part - that
            // was a thousand and more file checks on the screen's thread each time anything changed.
            missing = if (onDisk == null) emptySet() else all.filter { s -> s.parts.any { it.file !in onDisk } }.map { it.id }.toSet()
        )
    }
    // What a search looks through, per song, worked out once per change to the library - not on
    // every key: the title and who wrote it, tags, notes, and its parts' instruments and names.
    val searchText = remember(version) {
        state.library?.songs.orEmpty().associate { s ->
            s.id to fold((listOf(s.title, s.notes.orEmpty()) + s.composers + s.arrangers + s.artists + s.genres + s.tags +
                s.parts.map { p -> com.inksheets.core.Instruments.partName(p) + " " + (p.label ?: "") + " " + p.file.substringAfterLast('/') }).joinToString(" "))
        }
    }
    val songs = remember(version, state.profileId, query, sort, withRecording, notInSet, noInstrument, noTempo, missingOnly) {
        val lib = state.library
        val all = lib?.songs.orEmpty()
        val inSets = if (notInSet) lib?.setlists.orEmpty().flatMap { l -> l.entries.map { it.songId } }.toSet() else emptySet()
        // Every word, in any order, in any of them: "liberty sousa", "trombone 2", "dvorak".
        val words = fold(query).split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val matching = all.filter { s ->
            (words.isEmpty() || searchText[s.id].orEmpty().let { hay -> words.all { it in hay } }) &&
                (!withRecording || s.audio.isNotEmpty()) &&
                (!notInSet || s.id !in inSets) &&
                (!noInstrument || s.parts.any { it.instrument == null }) &&
                (!noTempo || s.tempo == null) &&
                (!missingOnly || s.id in counts.missing)
        }
        // Filling in details is for every song, not only the chosen instrument's.
        val listed = if (noInstrument || noTempo || missingOnly) matching.map { it to PartChoice.Fit.YES }
            else PartChoice.songsFor(matching, state.profile)
        when (sort) {
            SongSort.AZ -> listed
            SongSort.OPENED -> listed.sortedByDescending { it.first.opened }
            SongSort.ADDED -> listed.sortedByDescending { it.first.created }
            SongSort.COMPOSER -> listed.sortedWith(compareBy({ it.first.composers.firstOrNull()?.lowercase() ?: "\uFFFF" }, { com.inksheets.core.Library.sortKey(it.first.title) }))
        }
    }

    Column(Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val textScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val searchHint = when {
            maxWidth >= 480.dp * textScale.coerceAtLeast(1f) -> "Search music, composer, instrument…"
            maxWidth < 480.dp && textScale > 1.2f -> "Search…"
            else -> "Search music…"
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) },
            placeholder = { Text(searchHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                focusedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            trailingIcon = {
                if (state.lowScreen) Box {
                    IconButton(onClick = { compactFilters = true }) { Icon(Icons.Default.MoreVert, "Sort and filter songs") }
                    DropdownMenu(expanded = compactFilters, onDismissRequest = { compactFilters = false }) {
                        SongSort.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label) },
                                leadingIcon = { if (sort == option) Icon(Icons.Default.Check, null) },
                                onClick = { sortName = option.name; compactFilters = false })
                        }
                        HorizontalDivider()
                        @Composable fun filter(label: String, selected: Boolean, toggle: () -> Unit) {
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = { if (selected) Icon(Icons.Default.Check, null) }, onClick = { toggle(); compactFilters = false })
                        }
                        filter("Has a recording", withRecording) { withRecording = !withRecording }
                        filter("In no setlist", notInSet) { notInSet = !notInSet }
                        filter("No instrument (${counts.noInstrument})", noInstrument) { noInstrument = !noInstrument }
                        filter("No tempo (${counts.noTempo})", noTempo) { noTempo = !noTempo }
                        filter("File missing (${counts.missing.size})", missingOnly) { missingOnly = !missingOnly }
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).heightIn(min = 56.dp)
        )
        }
        HomeResumeStrip(state)
        if (compactNavigation) HomeCompactNavigation(state, false)
        if(!state.lowScreen) Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
            var sorting by remember {mutableStateOf(false)}
            var filtering by remember {mutableStateOf(false)}
            val n=listOf(withRecording,notInSet,noInstrument,noTempo,missingOnly).count { it }
            Box {
                TextButton(onClick={sorting=true}) {Icon(Icons.Default.Sort,null);Text(sort.label)}
                DropdownMenu(sorting,{sorting=false}) {
                    SongSort.entries.forEach { o ->
                        DropdownMenuItem(text={Text(o.label)},onClick={sortName=o.name;sorting=false})
                    }
                }
            }
            Box {
                TextButton(onClick={filtering=true}) {Icon(Icons.Default.FilterList,null);Text(if(n==0)"Filter" else "Filter ($n)")}
                DropdownMenu(filtering,{filtering=false}) {
                    @Composable fun option(title:String,checked:Boolean,change:()->Unit) {
                        DropdownMenuItem(text={Text(title)},trailingIcon={if(checked) Icon(Icons.Default.Check,"Selected")},onClick=change)
                    }
                    option("Has a recording",withRecording){withRecording=!withRecording}
                    option("In no setlist",notInSet){notInSet=!notInSet}
                    option("No instrument (${counts.noInstrument})",noInstrument){noInstrument=!noInstrument}
                    option("No tempo (${counts.noTempo})",noTempo){noTempo=!noTempo}
                    option("File missing (${counts.missing.size})",missingOnly){missingOnly=!missingOnly}
                }
            }
            if(n>0) TextButton(onClick={withRecording=false;notInSet=false;noInstrument=false;noTempo=false;missingOnly=false}) {Text("Clear")}
        }
        if (songs.isEmpty()) Column(Modifier.padding(24.dp)) {
            val none = state.library?.songs.isNullOrEmpty()
            Text(
                if (none) "No music yet." else "Nothing matches.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (none) Button(onClick = onAddMusic, modifier = Modifier.padding(top = 12.dp)) {
                Icon(Icons.Default.LibraryAdd, null); Spacer(Modifier.size(6.dp)); Text("Add music")
            }
        }
        // In groups, not one long stack: under letters, how long ago, or who wrote it.
        val groups = remember(songs, sort) {
            songs.groupBy { (song, _) ->
                when (sort) {
                    SongSort.AZ -> letterOf(song.title)
                    SongSort.OPENED -> howLongAgo(song.opened, never = "Never opened")
                    SongSort.ADDED -> howLongAgo(song.created, never = "Earlier")
                    SongSort.COMPOSER -> song.composers.firstOrNull() ?: "No composer"
                }
            }.toList()
        }
        // Music that arrived lately (synced in, imported): said, so nothing comes in unseen - a tap lists it newest first.
        val fresh = remember(version) { state.library?.songs.orEmpty().count { System.currentTimeMillis() - it.created < 86_400_000L } }
        if (fresh > 0 && sort != SongSort.ADDED && query.isBlank() && !state.lowScreen) {
            Text(
                "$fresh new in the last day  ·  show",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp)
                    .clickable { sortName = SongSort.ADDED.name }.padding(horizontal = 4.dp, vertical = 6.dp)
            )
        }
        // Several chosen: what can be done to them all, in one bar over the list.
        if (picked.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalArrangement = Arrangement.Center) {
                    Text("${picked.size} chosen", style = MaterialTheme.typography.titleSmall, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp))
                    TextButton(onClick = { addingPicked = true }) { Text("Add to a setlist...") }
                    TextButton(onClick = {
                        val songs = picked.mapNotNull { id -> state.library?.song(id) }
                        state.removeSongs(songs); picked.clear()
                    }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { picked.clear() }) { Text("Done") }
                }
            }
        }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        // Where each group's heading sits in the list, for the letter strip to jump to.
        val headingAt = remember(groups) {
            var at = 0
            groups.associate { (name, members) -> name to at.also { at += 1 + members.size } }
        }
        Row(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxSize(), state = listState) {
                groups.forEach { (name, members) ->
                    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
                    stickyHeader(key = "group-$name") {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                name + "  \u00B7  " + members.size,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }
                    }
                    items(members, key = { it.first.id }) { (song, fit) ->
                        fun toggle() { if (song.id in picked) picked.remove(song.id) else picked.add(song.id) }
                        SongRow(
                            song = song,
                            chosen = song.id in picked,
                            onHold = { toggle() },
                            unsure = fit == PartChoice.Fit.UNKNOWN,
                            standIn = if (fit == PartChoice.Fit.CLOSE) PartChoice.standIn(song, state.profile)?.let { Instruments.partName(it) } else null,
                            chosenPart = state.partFor(song),
                            onPart = { p -> state.stopPlaying(); state.pickPart(song, p); openSong(state, song) },
                            missing = song.id in counts.missing,
                            onOpen = { if (picked.isNotEmpty()) toggle() else { state.stopPlaying(); openSong(state, song) } },
                            onEdit = { state.openEditor(song) },
                            onEditParts = { state.openEditor(song, SongSection.PARTS) },
                            onShare = { state.openEditor(song, SongSection.SHARE) },
                            onAddToSetlist = { addingToSetlist = song },
                            onRecordings = { recordingsFor = song },
                            onNotes = { state.notesFor = song },
                            onColour = { colouring = song },
                            // Filling in instruments: the part that has none.
                            onLook = {
                                val part = (if (noInstrument) song.parts.firstOrNull { it.instrument == null } else null) ?: state.partFor(song)
                                part?.let { state.peeking = song to it }
                            },
                            onMerge = { merging = song },
                            onDelete = { state.removeSong(song) },
                            trailing = if (noInstrument || noTempo) {
                                { TextButton(onClick = { state.openEditor(song, if (noInstrument) SongSection.PARTS else SongSection.DETAILS) }) { Text("Fill in") } }
                            } else null
                        )
                        HorizontalDivider()
                    }
                }
            }
            // The letters down the side: tap one to go straight there.
            if (sort == SongSort.AZ && groups.size > 1) {
                Column(
                    Modifier.fillMaxHeight().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    groups.forEach { (name, _) ->
                        Text(
                            name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { scope.launch { listState.scrollToItem(headingAt[name] ?: 0) } }
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }
    }

    colouring?.let { song ->
        ColourDialog("Colour for ${song.title}", song.color, onChosen = { state.setSongColor(song.id, it); colouring = null }, onDismiss = { colouring = null })
    }
    merging?.let { song ->
        PickSongDialog(
            state, title = "Put \u201C${song.title}\u201D into which song?", exclude = song.id, near = song.title,
            onChosen = { into -> state.mergeSongs(song.id, into.id); merging = null },
            onDismiss = { merging = null }
        )
    }
    recordingsFor?.let { song -> InHomePanel { AudioDialog(state, song, onClose = { recordingsFor = null }) } }
    // A song with no music to show: its recordings if it has some, else its details (to add a part).
    state.nothingToOpen?.let { song ->
        if (song.audio.isNotEmpty()) InHomePanel { AudioDialog(state, song, onClose = { state.nothingToOpen = null }) }
        else LaunchedEffect(song.id) { state.nothingToOpen = null; state.openEditor(song, SongSection.PARTS) }
    }
    if (addingPicked) SetlistChooserDialog(
        state,
        onChosen = { setlist -> state.change { picked.forEach { id -> addToSetlist(setlist.id, id) } }; addingPicked = false; picked.clear() },
        onDismiss = { addingPicked = false }
    )
    addingToSetlist?.let { song ->
        SetlistChooserDialog(
            state,
            onChosen = { setlist -> state.change { addToSetlist(setlist.id, song.id) }; addingToSetlist = null },
            onDismiss = { addingToSetlist = null }
        )
    }
}

/** Open the part of [song] for the instrument being played. */
internal fun openSong(state: SheetsState, song: Song) {
    // No sheet music in it (a recording dropped in alone): its recordings, or its details to add a part to.
    val part = state.partFor(song) ?: run { state.nothingToOpen = song; return }
    state.current = song
    state.noteOpened(song)
    // Said by name, with the way to put it right, rather than nothing happening.
    val file = state.partFile(song, part) ?: run { state.missingFile = song.id to part.id; return }
    // A part partway into a band pack opens at its own first page.
    part.firstPage?.let { com.inkslate.core.Perform.requestPage(file.absolutePath, it - 1) }
    state.platform.openPart(song, part, file)
    // Following tablets change song with this one; the page follows as it is turned.
    state.companion.pageTurned((part.firstPage ?: 1) - 1)
}

@Composable
internal fun SongRow(
    song: Song,
    unsure: Boolean,
    onOpen: () -> Unit,
    onEdit: (() -> Unit)? = null,
    /** Open the assignments tab directly, instead of detouring through song details. */
    onEditParts: (() -> Unit)? = null,
    onAddToSetlist: (() -> Unit)? = null,
    /** A set entry can be removed without removing its song from the library. */
    onTakeOutOfSetlist: (() -> Unit)? = null,
    /** In a setlist: choose the page it opens at there. */
    onStartPage: (() -> Unit)? = null,
    onRecordings: (() -> Unit)? = null,
    /** Write the song's notes; its notes, shown beside its name, open them too. */
    onNotes: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onColour: (() -> Unit)? = null,
    onMerge: (() -> Unit)? = null,
    onLook: (() -> Unit)? = null,
    /** In a setlist: "Colour..." is the song's colour there, and this its colour everywhere. */
    colourLabel: String = "Colour...",
    onColourEverywhere: (() -> Unit)? = null,
    missing: Boolean = false,
    /** The part opened in place of the player's own, which the song has none of: "Tuba". */
    standIn: String? = null,
    /** A line of its own under the title: which page of which part, for a bookmark. */
    note: String? = null,
    /** The part this device opens, marked in the list of parts. */
    chosenPart: com.inksheets.core.Part? = null,
    /** Open the song at one of its parts, chosen from the list under its name. */
    onPart: ((com.inksheets.core.Part) -> Unit)? = null,
    /** A hold on the row: choose it, to act on several songs at once. */
    onHold: (() -> Unit)? = null,
    /** Chosen among several (shown ticked). */
    chosen: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val tint = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        else song.color?.let { androidx.compose.ui.graphics.Color(it).copy(alpha = 0.10f) } ?: androidx.compose.ui.graphics.Color.Transparent
    var menu by remember { mutableStateOf(false) }
    val hasMenu = onEdit != null || onAddToSetlist != null || onDelete != null || onColour != null || onMerge != null
    Row(
        Modifier.fillMaxWidth().background(tint)
            // A right-click, or a two-finger click on a trackpad: the song's menu, as in Slate's Home.
            .pointerInput(hasMenu) {
                if (!hasMenu) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed) {
                            e.changes.forEach { it.consume() }
                            menu = true
                        }
                    }
                }
            }
            .then(
                if (onHold != null) @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class) Modifier.combinedClickable(onClick = onOpen, onLongClick = onHold)
                else Modifier.clickable(onClick = onOpen)
            ).padding(start = 6.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ColourBar(song.color)
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val partsLine = onPart != null && song.parts.size > 1
            val detail = song.composers.joinToString(", ")
            if (detail.isNotBlank() && note == null) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) {
                Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (standIn != null && !partsLine) {
                Text("Substitute · $standIn", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (missing) {
                Text("A file is not on this device", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            val instruments = Instruments.all.filter { it.id in song.instruments }.map { it.name }
            if (onPart != null && song.parts.size > 1) {
                // Every part in plain sight: one tap shows them, one more opens one.
                var open by remember(song.id) { mutableStateOf(false) }
                val opens = chosenPart?.let { Instruments.partName(it) }
                Text(
                    (if (open) "▾ " else "▸ ") + (opens ?: "Choose part") + "  ·  ${song.parts.size} parts" +
                        (if (standIn != null) "  ·  substitute" else if (unsure) "  ·  unnamed parts" else ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (unsure) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { open = !open }.padding(vertical = 4.dp)
                )
                if (open) {
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        // In score order, flutes to tubas, each instrument's chairs in turn.
                        val order = Instruments.all.withIndex().associate { (i, inst) -> inst.id to i }
                        val sorted = song.parts.sortedWith(compareBy({ order[it.instrument] ?: Int.MAX_VALUE }, { it.chair ?: 0 }))
                        val names = sorted.map { Instruments.partName(it) }
                        sorted.forEachIndexed { i, p ->
                            // Two parts for one instrument are told apart by their file.
                            val name = if (names.count { it == names[i] } > 1) names[i] + " (" + p.file.substringAfterLast('/').substringBeforeLast('.').take(24) + ")" else names[i]
                            androidx.compose.material3.FilterChip(
                                selected = p.id == chosenPart?.id,
                                onClick = { onPart(p) },
                                label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                        (onEditParts ?: onEdit)?.let { TextButton(onClick = it) { Text("Edit parts") } }
                    }
                }
            } else if ((instruments.isNotEmpty() || unsure) && note == null) {
                // (A bookmark's row says its place instead: the song's every instrument is noise there.)
                Text(
                    (instruments + if (unsure) listOf("parts not yet named") else emptyList()).joinToString(", "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (unsure) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        song.notes?.let { notes ->
            Text(
                notes,
                style = MaterialTheme.typography.bodySmall,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier
                    .weight(0.8f)
                    .padding(start = 8.dp)
                    .then(if (onNotes != null) Modifier.clickable(onClick = onNotes) else Modifier)
            )
        }
        trailing?.invoke()
        if (hasMenu) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Song options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                        DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { menu = false; action() })
                    // Open and look; then organize and edit; then files; then, apart, what takes away.
                    item("Open", Icons.Default.MenuBook, onOpen)
                    onLook?.let { item("Look at it", Icons.Default.Visibility, it) }
                    HorizontalDivider()
                    onEdit?.let { item("Details and parts", Icons.Default.Edit, it) }
                    onEditParts?.let { item("Part assignments...", Icons.Default.LibraryMusic, it) }
                    onStartPage?.let { item("Part and start page…", Icons.Default.Bookmark, it) }
                    onAddToSetlist?.let { item("Add to setlist...", Icons.Default.PlaylistAdd, it) }
                    onNotes?.let { item(if (song.notes == null) "Add notes..." else "Notes...", Icons.Default.Notes, it) }
                    onColour?.let { item(colourLabel, Icons.Default.Palette, it) }
                    onColourEverywhere?.let { item("Colour everywhere...", Icons.Default.Palette, it) }
                    onMerge?.let { item("Put into another song...", Icons.Default.MergeType, it) }
                    if (onRecordings != null || onShare != null) HorizontalDivider()
                    onRecordings?.let { item(if (song.audio.isEmpty()) "Recordings..." else "Recordings (${song.audio.size})", Icons.Default.GraphicEq, it) }
                    onShare?.let { item("Share...", Icons.Default.Share, it) }
                    if (onTakeOutOfSetlist != null || onDelete != null) HorizontalDivider()
                    onTakeOutOfSetlist?.let { item("Remove from setlist", Icons.Default.Close, it) }
                    onDelete?.let {
                        var confirm by remember { mutableStateOf(false) }
                        DropdownMenuItem(
                            text = { Text(if (confirm) "Tap again: it goes to the Trash for 30 days" else "Delete from library", color = MaterialTheme.colorScheme.error, fontWeight = if (confirm) FontWeight.Bold else null) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { if (confirm) { menu = false; it() } else confirm = true }
                        )
                    }
                }
            }
        }
    }
}

/** A dialog's frame: a title, the body, and buttons along the bottom. */
@Composable
internal fun SheetDialog(
    title: String,
    onDismiss: () -> Unit,
    /** The buttons along the foot; by default a Close (a movable window has its X instead). */
    buttons: (@Composable () -> Unit)? = null,
    wide: Boolean = false,
    /**
     * A window over the music rather than a dialog in front of it: moved by its title bar, and
     * the page underneath still turns and takes the pen while it is open.
     */
    movable: Boolean = false,
    /** Put title and actions in the body's scroll instead of reserving permanent chrome. */
    chromeInScroll: Boolean = false,
    content: @Composable () -> Unit
) {
      if(LocalMusicCategoryContent.current!=null) {
          InlineMusicPage(title,onDismiss,buttons,content=content)
          return
      }
    LocalHomePanel.current?.let { host -> InlineMusicPage(title,onDismiss,buttons,host=host,content=content);return }
    val reader=LocalReaderPanelState.current
    if(reader!=null && !reader.homeInFront && !ScoreTools.checking && !LocalInsideReaderPanel.current && title !in setOf("Metronome","Tuner")) {
        ReaderPanel(title,onDismiss,buttons,chromeInScroll,content)
        return
    }
    if (movable) {
        FloatingPanel(title = title, onClose = onDismiss, width = if (wide) 760.dp else 360.dp, footer = buttons, scroll = false, content = content)
        return
    }
    val footer: @Composable () -> Unit = buttons ?: { TextButton(onClick = onDismiss) { Text("Close") } }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxSize().imePadding().padding(8.dp), contentAlignment = Alignment.Center
        ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
            // As wide as it wants on a tablet or laptop, and no wider than a phone's screen.
            modifier = Modifier.widthIn(max = if (wide) 880.dp else 440.dp).fillMaxWidth().heightIn(max = maxHeight)
        ) {
            if(chromeInScroll) Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start=20.dp,end=8.dp,top=8.dp,bottom=12.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(title,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                    IconButton(onClick=onDismiss){Icon(Icons.Default.Close,"Close")}
                }
                Box(Modifier.fillMaxWidth().padding(end=12.dp)){content()}
                Spacer(Modifier.size(6.dp))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){footer()}
            } else Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp)) {
                // Like every panel: an X at the top right, and the title swiped down closes it.
                var pulled by remember { mutableStateOf(0f) }
                Row(
                    Modifier.fillMaxWidth().pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { pulled = 0f },
                            onVerticalDrag = { _, dy -> pulled += dy; if (pulled > 80.dp.toPx()) { pulled = Float.NEGATIVE_INFINITY; onDismiss() } }
                        )
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(top = 12.dp))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                }
                Spacer(Modifier.size(4.dp))
                Box(Modifier.weight(1f, fill = false).padding(end = 12.dp)) { content() }
                Spacer(Modifier.size(12.dp))
                // Wrapping, so a phone puts a third button on a line of its own rather than
                // squeezing "Close" into a column one letter wide.
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { footer() }
            }
        }
        }
    }
}

@Composable
internal fun AddButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(Icons.Default.Add, null)
        Spacer(Modifier.width(4.dp))
        Text(label)
    }
}

/** The letter a title files under, as a printed index has it: "The Liberty Bell" under L, numbers under #. */
internal fun letterOf(title: String): String {
    val c = com.inksheets.core.Library.sortKey(title).firstOrNull { it.isLetterOrDigit() } ?: return "#"
    return if (c.isLetter()) c.uppercaseChar().toString() else "#"
}

/** Which "how long ago" group a moment falls in; [never] for none. */
internal fun howLongAgo(at: Long, never: String): String {
    if (at <= 0L) return never
    val days = (System.currentTimeMillis() - at) / 86_400_000L
    return when {
        days < 1 -> "Today"
        days < 7 -> "This week"
        days < 31 -> "This month"
        days < 365 -> "This year"
        else -> "Longer ago"
    }
}

/** How many songs each filter would pick out, to offer only the filters that would do something. */
private data class FilterCounts(
    val total: Int, val recording: Int, val notInSet: Int, val noInstrument: Int, val noTempo: Int, val missing: Set<String>
)

/** How the song list is ordered. */
internal enum class SongSort(val label: String) {
    AZ("A to Z"), OPENED("Recently opened"), ADDED("Recently added"), COMPOSER("Composer")
}

/** Not there for accessibility or focus: under a screen laid over it. */
private fun Modifier.underCover(): Modifier = this.then(Modifier.clearAndSetSemantics { })
