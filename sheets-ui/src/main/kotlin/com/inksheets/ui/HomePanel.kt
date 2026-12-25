package com.inksheets.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.inksheets.core.Part
import com.inksheets.core.Song
import java.io.File

/** Home's one editing panel: what is open in it, the last on top. Null where there is none (a test, the reader). */
internal val LocalHomePanelHost = staticCompositionLocalOf<InlineMusicPages?> { null }
/** Set round what opens in that panel rather than as a window of its own. */
internal val LocalHomePanel = staticCompositionLocalOf<InlineMusicPages?> { null }

/** Whatever dialogs [content] opens are pages of Home's panel, one going back to the other. */
@Composable
internal fun InHomePanel(content: @Composable () -> Unit) {
    val host = LocalHomePanelHost.current
    if (host == null) content() else CompositionLocalProvider(LocalHomePanel provides host, content = content)
}

/**
 * The panel itself: a heading that stays, the way back, and one page - beside the library where
 * there is room, over it on a phone, the library behind it left exactly as it was.
 */
@Composable
internal fun HomePanel(state: SheetsState, host: InlineMusicPages, modifier: Modifier) {
    val top = host.order.lastOrNull()?.let { host.pages[it] } ?: return
    val nested = host.order.size > 1
    state.platform.readerPanelBackHandler(true) { top.close.value() }
    val focus = remember(host) { FocusRequester() }
    LaunchedEffect(host) { focus.requestFocus() }
    Surface(tonalElevation = 2.dp, modifier = modifier.testTag("home-panel").imePadding().onKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { top.close.value(); true } else false
    }.focusRequester(focus).focusable().pointerInput(Unit) { detectTapGestures { } }) {
        Column(Modifier.fillMaxSize()) {
            var pulled by remember { mutableStateOf(0f) }
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).pointerInput(top) {
                detectVerticalDragGestures(onDragStart = { pulled = 0f },
                    onVerticalDrag = { _, dy -> pulled += dy; if (pulled > 80.dp.toPx()) { pulled = Float.NEGATIVE_INFINITY; top.close.value() } })
            }, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ top.close.value() }, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, if (nested) "Back" else "Back to library") }
                Text(top.title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!nested) IconButton({ top.close.value() }, Modifier.size(48.dp)) { Icon(Icons.Default.Close, "Close") }
            }
            HorizontalDivider()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                host.order.toList().forEachIndexed { i, id -> host.pages[id]?.let { page ->
                    key(id) {
                        val front = id == host.order.lastOrNull()
                        // Those underneath stay as they are, with whatever is half typed in them.
                        Surface(Modifier.fillMaxSize().zIndex(i.toFloat()).alpha(if (front) 1f else 0f).then(if (front) Modifier else Modifier.clearAndSetSemantics { })) {
                            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    CompositionLocalProvider(LocalHomePanel provides host) { page.body.value() }
                                }
                                page.buttons.value?.let { buttons ->
                                    @OptIn(ExperimentalLayoutApi::class)
                                    FlowRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.End) { buttons() }
                                }
                            }
                        }
                    }
                } }
            }
        }
    }
}

/** What of a song is being looked after in its panel. */
internal enum class SongSection(val label: String) { DETAILS("Details"), PARTS("Parts"), SETLISTS("Setlists"), SHARE("Share") }
internal class SongEdit(val songId: String, val section: SongSection)

/** The song being edited in Home's panel. */
@Composable
internal fun SongEditorHost(state: SheetsState) {
    val edit = state.songEditor ?: return
    val song = remember(edit.songId, state.version) { state.library?.song(edit.songId) }
    if (song == null) { LaunchedEffect(edit) { state.closeEditor() }; return }
    // The song as it was when opened: what arrives meanwhile is kept by comparing with that.
    val opened = remember(edit.songId) { song }
    key(edit.songId) { InHomePanel { SongEditorDialog(state, opened, onClose = { state.closeEditor() }, request = edit) } }
}

/** Every setlist this song is in, each place on its own, and the ones it can be put in. Done as it is pressed. */
@Composable
internal fun SongSetlists(state: SheetsState, song: Song) {
    val library = state.library ?: return
    val version = state.version
    val within = remember(version, song.id) { library.setlists.flatMap { l -> l.entries.mapIndexedNotNull { i, e -> if (e.songId == song.id) Triple(l, i, e) else null } } }
    var query by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf("") }
    Text("In setlists", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp))
    if (within.isEmpty()) Text("In no setlist yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
    within.forEach { (list, at, entry) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = MaterialTheme.colorScheme.tertiary)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(list.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Number ${at + 1}" + (state.entryPart(entry, song)?.let { " · ${partName(it)}" } ?: "") + (entry.page?.let { " · page $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton({ state.takeOut(list.id, entry.id) }, Modifier.semantics { contentDescription = "Remove from setlist ${list.name}, number ${at + 1}" }) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text("Add to a setlist", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    ListSearch(library.setlists.size, query, { query = it }, "Find a setlist")
    library.setlists.filter { matches(query, it.name, library.pathTo(it.folderId).joinToString(" ") { f -> f.name }) }.forEach { list ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(list.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                library.pathTo(list.folderId).joinToString(" › ") { it.name }.takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            val again = within.any { it.first.id == list.id }
            TextButton({ state.change { addToSetlist(list.id, song.id) } }, Modifier.semantics { contentDescription = "Add to ${list.name}" }) { Text(if (again) "Add again" else "Add") }
        }
    }
    fun make() { val name = naming.trim(); if (name.isNotEmpty()) { state.change { addToSetlist(addSetlist(name).id, song.id) }; naming = "" } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(naming, { naming = it }, Modifier.weight(1f), label = { Text("New setlist") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { make() }))
        TextButton({ make() }, enabled = naming.isNotBlank()) { Text("Make and add") }
    }
}

/** The song's files, to send one: its parts and its recordings. Whole sets are shared from the set. */
@Composable
internal fun SongSharing(state: SheetsState, song: Song) {
    Text("Share a file", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp))
    Text("Sends one file as it is on this device. To send a whole set with its parts, use Share with bandmates in the set's menu.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
    val files = song.parts.map { partName(it) to it.file } + song.audio.map { (it.label ?: "Recording") to it.file }
    if (files.isEmpty()) Text("This song has no files.")
    files.forEach { (name, path) ->
        val file = state.fileOf(path)
        val here = remember(path, state.version) { file?.isFile == true }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(path.substringAfterLast('/') + if (here) "" else " · not on this device", style = MaterialTheme.typography.bodySmall,
                    color = if (here) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            TextButton({ file?.let(state.platform::share) }, Modifier.semantics { contentDescription = "Share $name" }, enabled = here) {
                Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Text("Share", Modifier.padding(start = 5.dp)) }
        }
    }
}

/** A song that will not open because its file is not here: which file, and the ways on. */
@Composable
internal fun MissingFileDialog(state: SheetsState) {
    val (songId, partId) = state.missingFile ?: return
    val song = state.library?.song(songId)
    val part = song?.parts?.firstOrNull { it.id == partId }
    if (song == null || part == null) { LaunchedEffect(songId, partId) { state.missingFile = null }; return }
    val others = song.parts.filter { it.id != part.id && state.fileOf(it.file)?.isFile == true }
    var finding by remember(partId) { mutableStateOf(false) }
    var problem by remember(partId) { mutableStateOf<String?>(null) }
    var working by remember(partId) { mutableStateOf(false) }
    SheetDialog("Cannot open ${song.title}", onDismiss = { state.missingFile = null }, buttons = {
        TextButton({ state.missingFile = null }) { Text("Not now") }
        Button({ finding = true }, enabled = !working) { Text(if (working) "Copying…" else "Find the file") }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(problem ?: "${part.file.substringAfterLast('/')} is not on this device.", color = MaterialTheme.colorScheme.error)
            if (others.isNotEmpty()) Text("Or open another part", style = MaterialTheme.typography.titleSmall)
            others.forEach { p -> OutlinedButton({ state.missingFile = null; state.pickPart(song, p); openSong(state, song) }) { Text(partName(p) + " · " + p.file.substringAfterLast('/')) } }
        }
    }
    if (finding) FindPartFile(state, song, part, onDismiss = { finding = false }, onStart = { finding = false; working = true }) { failed ->
        working = false; problem = failed
        if (failed == null) { state.missingFile = null; state.library?.song(songId)?.let { openSong(state, it) } }
    }
}

/** Choose the file that is [part]'s, and put it back in the library's place for it. */
@Composable
internal fun FindPartFile(state: SheetsState, song: Song, part: Part, onDismiss: () -> Unit, onStart: () -> Unit, onDone: (String?) -> Unit) = FilePickerDialog(
    title = "Find ${part.file.substringAfterLast('/')}",
    start = state.fileOf(part.file)?.parentFile?.takeIf(File::isDirectory) ?: state.root ?: state.platform.startFolder,
    extensions = com.inksheets.core.LibraryScan.MUSIC,
    onChosen = { chosen ->
        onStart()
        Thread({
            val failed = state.restoreFile(song, part, chosen)
            state.platform.onMain { onDone(failed) }
        }, "restore-part").apply { isDaemon = true; start() }
    },
    onDismiss = onDismiss
)
