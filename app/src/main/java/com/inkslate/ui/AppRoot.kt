package com.inkslate.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.inkslate.data.FileRepo
import com.inkslate.data.SystemFileImport
import com.inkslate.pdf.BlankDocumentFactory
import com.inkslate.ui.browser.BrowserScreen
import com.inkslate.data.DocumentRepo
import com.inkslate.ui.browser.NewDocumentDialog
import com.inkslate.ui.editor.EditorScreen
import com.inkslate.ui.editor.LocalToolState
import com.inkslate.ui.editor.ToolState
import com.inkslate.ui.home.HomeScreen
import com.inkslate.ui.settings.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where the "Home tab" currently is - Home, a folder, or Settings. */
private sealed interface Screen {
    data object Home : Screen
    data class Browser(val dir: String?) : Screen
    data object Settings : Screen
}

private sealed interface PickedImport {
    val destination: File
    data class Files(override val destination: File, val uris: List<Uri>) : PickedImport
    data class Folder(override val destination: File, val uri: Uri) : PickedImport
}

/** How many documents may be open as tabs at once before the oldest is closed to make room. */
private const val MAX_OPEN_TABS = 8

/** How long after a turn the songs around it start being read: once the page has finished moving. */
private const val PRELOAD_AFTER_TURN_MS = 700L

/** And between one song read ahead and the next, so no two are built in the same moment. */
private const val PRELOAD_BETWEEN_MS = 400L

/** Hidden editor preloads cost more memory than they save on the 512 MB class of music tablets. */
internal fun songPreloadOffsets(maxHeap: Long): List<Int> =
    if (maxHeap <= 768L * 1024 * 1024) emptyList() else listOf(1, -1, 2)

/**
 * The application: a row of tabs across the top, each an open document, plus a pinned Home tab for
 * finding the next one.
 *
 * Below the tabs is one workspace, not one screen per document. There is a single set of bars -
 * the document's app bar above, the page bar and the tools below - and they belong to whichever
 * document was last touched. Between them sit one pane, or two on a screen wide enough, and each
 * shows a view of a document: two different documents side by side, or the same one twice, each
 * half with its own place and zoom over the one set of marks.
 *
 * Every open document stays open behind its tab - its marks, its undo history and its link to your
 * other devices - so coming back to one does not read it from storage again. Only the drawing
 * surfaces of documents off screen are let go, and they pick up where they were looking.
 */
@Composable
fun AppRoot(
    storageGranted: Boolean,
    onRequestStorage: () -> Unit,
    openRequest: File?,
    onOpenHandled: () -> Unit
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var refreshKey by remember { mutableStateOf(0) }
    // Where Home opens: a document's own folder by way of the new-tab button, otherwise the top.
    var homeFolder by remember { mutableStateOf<File?>(null) }
    var homeVisit by remember { mutableStateOf(0) }
    var newDocOpen by remember { mutableStateOf(false) }
    // The folder Home was showing when New was pressed, which is where the new document goes.
    var newDocIn by remember { mutableStateOf<File?>(null) }
    val fileRepo = remember { FileRepo(context) }

    fun destination(candidate: File?): File = candidate?.takeIf { it.isDirectory }
        ?: fileRepo.defaultNewFolder
        ?: File(
            android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOCUMENTS
            ),
            "InkSlate"
        )

    var importSourceTarget by remember { mutableStateOf<File?>(null) }
    var pickerTarget by remember { mutableStateOf<File?>(null) }
    var pickedImport by remember { mutableStateOf<PickedImport?>(null) }
    var importing by remember { mutableStateOf(false) }
    val importFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val target = pickerTarget
        pickerTarget = null
        if (target != null && uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
            }
            pickedImport = PickedImport.Files(target, uris)
        }
    }
    val importFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val target = pickerTarget
        pickerTarget = null
        if (target != null && uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            pickedImport = PickedImport.Folder(target, uri)
        }
    }

    fun offerImport(candidate: File?) {
        // The picker can open immediately; any directory creation belongs to the background copy.
        importSourceTarget = destination(candidate)
    }

    fun finishImport(move: Boolean) {
        val request = pickedImport ?: return
        pickedImport = null
        importing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                when (request) {
                    is PickedImport.Files -> SystemFileImport.files(
                        context, request.uris, request.destination, move
                    )
                    is PickedImport.Folder -> SystemFileImport.folder(
                        context, request.uri, request.destination, move
                    )
                }
            }
            importing = false
            refreshKey++
            val message = buildString {
                append(
                    if (result.imported.isEmpty()) "Nothing was imported"
                    else "Added ${result.imported.size} item${if (result.imported.size == 1) "" else "s"}"
                )
                if (result.failed > 0) append("; ${result.failed} failed")
                if (result.sourceRemovalFailed > 0) {
                    append("; copied, but Android could not remove the source")
                }
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    // A screen wide enough to show a side panel is wide enough to show a second document beside
    // the first - the same 840dp the editor already uses to decide whether a panel can sit beside
    // the page instead of over it. Turned to portrait, the same screen is that tall instead, and
    // the second document goes below.
    val config = LocalConfiguration.current
    val windowDensity = LocalDensity.current
    val windowWidthDp = with(windowDensity) { LocalWindowInfo.current.containerSize.width.toDp().value }
    val splitStacked = config.screenWidthDp < 840
    val splitAvailable = config.screenWidthDp >= 840 || config.screenHeightDp >= 840

    // ---- the workspace -------------------------------------------------------------

    // One set of tools for everything open, handed down to every document and to Settings.
    val tools = remember { ToolState(context) }
    // Focus mode hides the system bars, which are the whole screen's, so there is one of it.
    val immersive = rememberImmersive()

    val tabs = remember { mutableStateListOf<DocTab>() }
    val designUpdates = com.inkslate.data.LocalDesignUpdates.current
    androidx.compose.runtime.DisposableEffect(designUpdates, tabs) {
        designUpdates.prepareReload = {
            tabs.filter { it.loaded && !it.closeRequested.value }.forEach { tab ->
                checkNotNull(tab.host.prepareDesignReload) { "A document is still loading. Try again in a moment." }.invoke()
            }
        }
        onDispose { designUpdates.prepareReload = null }
    }
    // Told whenever a tab opens or closes: InkSheets stops a closed song's recording.
    androidx.compose.runtime.LaunchedEffect(tabs) {
        androidx.compose.runtime.snapshotFlow { tabs.filter { !it.closeRequested.value }.map { it.file } }
            .collect { files -> com.inkslate.AppFlavor.onOpenTabs?.invoke(files) }
    }
    var homeShown by remember { mutableStateOf(true) }
    var primary by remember { mutableStateOf<PaneRef?>(null) }
    var secondary by remember { mutableStateOf<PaneRef?>(null) }
    var focusedPane by remember { mutableStateOf(Pane.PRIMARY) }
    var splitRatio by remember { mutableStateOf(0.5f) }

    fun tabOf(id: String?): DocTab? = tabs.firstOrNull { it.id == id }

    fun closeTab(id: String) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        val closing = tabs.removeAt(idx)
        if (tools.rulerOwner === closing.host) {
            tools.rulerVisible = false
            tools.rulerOwner = null
        }
        val wasPrimary = primary?.tabId == id
        val wasSecondary = secondary?.tabId == id
        if (wasSecondary) secondary = null
        if (wasPrimary) {
            primary = secondary ?: tabs.getOrNull(idx.coerceAtMost(tabs.lastIndex))?.let { PaneRef(it.id, 0) }
            secondary = null
        }
        if (wasPrimary || wasSecondary) focusedPane = Pane.PRIMARY
        if (tabs.isEmpty()) {
            primary = null
            secondary = null
            homeShown = true
        }
    }

    /** Put [id] in front of you: move to it where it already is, or show it in the pane in use. */
    var preloading: kotlinx.coroutines.Job? = null

    fun selectTab(id: String) {
        if (com.inkslate.AppFlavor.musicView && primary?.tabId != id) TurnClock.start(tabOf(id)?.title)
        // Music: the song on screen is handed to the one coming, which shows it until its own page
        // is drawn and then turns away from it - the way a page turns, with no blank between.
        if (com.inkslate.AppFlavor.musicView && !homeShown) {
            val shownId = primary?.tabId
            val from = tabs.indexOfFirst { it.id == shownId }
            val to = tabs.indexOfFirst { it.id == id }
            if (from >= 0 && to >= 0 && from != to) {
                tabs[from].host.activeView.view?.handOff(if (to > from) 1 else -1)
            }
        }
        homeShown = false
        tabOf(id)?.loaded = true
        // A setlist's coming songs are read ahead, so turning to them shows them at once. Not in
        // the same moment as this turn, though: reading a song builds its whole editor, and doing
        // that while the page is turning is what made the turn stutter. So they wait until the
        // turn has settled, then come in one at a time - the next first, then the one before,
        // then the one after next.
        if (com.inkslate.AppFlavor.musicView) {
            val at = tabs.indexOfFirst { it.id == id }
            val ahead = songPreloadOffsets(Runtime.getRuntime().maxMemory())
                .mapNotNull { offset -> tabs.getOrNull(at + offset) }
                .filter { it.title != null && !it.closeRequested.value && !it.loaded }
            preloading?.cancel()
            if (ahead.isNotEmpty()) preloading = scope.launch {
                ahead.forEachIndexed { i, t ->
                    kotlinx.coroutines.delay(if (i == 0) PRELOAD_AFTER_TURN_MS else PRELOAD_BETWEEN_MS)
                    if (!t.closeRequested.value && tabs.any { it.id == t.id }) {
                        val started = System.currentTimeMillis()
                        t.loaded = true
                        com.inkslate.data.EventLog.info("turn", "Reading ${t.title} ahead (${System.currentTimeMillis() - started}ms to start)")
                    }
                }
            }
        }
        when {
            primary?.tabId == id -> focusedPane = Pane.PRIMARY
            secondary?.tabId == id -> focusedPane = Pane.SECONDARY
            secondary != null && focusedPane == Pane.SECONDARY -> secondary = PaneRef(id, 0)
            else -> {
                primary = PaneRef(id, 0)
                focusedPane = Pane.PRIMARY
            }
        }
    }

    fun openFile(f: File) {
        val existing = tabs.firstOrNull { it.file.absolutePath == f.absolutePath }
        val id = if (existing != null) {
            existing.id
        } else {
            // A homework annotator is not a browser: a handful of worksheets open at once is the
            // real case, and each one holds its pages and its own undo history. The oldest
            // background tab makes room rather than letting every tab ever opened pile up in
            // memory - it is closed the same safe way its own tab button would, so nothing is
            // lost, just no longer kept open.
            if (tabs.count { it.loaded } >= MAX_OPEN_TABS) {
                tabs.firstOrNull { it.loaded && it.title == null && it.id != primary?.tabId && it.id != secondary?.tabId }
                    ?.closeRequested?.value = true
            }
            val tab = DocTab(
                id = "${f.absolutePath}#${System.nanoTime()}",
                file = f,
                host = DocumentHost(immersive),
                // A document opened while the screen is already fullscreen joins it.
                fullscreen = immersive.isFullscreen || com.inkslate.AppFlavor.musicView
            )
            tabs.add(tab)
            tab.id
        }
        selectTab(id)
    }

    /**
     * A setlist as tabs: one per song in set order, named by song, read only when first shown.
     * Tabs from anything else are put away (saved and closed), so the row is the set.
     */
    fun openSet(parts: List<Pair<File, String>>, focus: Int) {
        val wanted = parts.map { it.first.absolutePath }.toSet()
        tabs.filter { it.file.absolutePath !in wanted }.forEach { it.closeRequested.value = true }
        val ordered = ArrayList<DocTab>()
        var front: String? = null
        parts.forEachIndexed { i, (f, title) ->
            val tab = ordered.firstOrNull { it.file.absolutePath == f.absolutePath }
                ?: tabs.firstOrNull { it.file.absolutePath == f.absolutePath && !it.closeRequested.value }
                ?: DocTab(
                    id = "${f.absolutePath}#${System.nanoTime()}",
                    file = f,
                    host = DocumentHost(immersive),
                    fullscreen = immersive.isFullscreen || com.inkslate.AppFlavor.musicView,
                    title = title,
                    loaded = false
                ).also { tabs.add(it) }
            tab.title = title
            if (tab !in ordered) ordered += tab
            if (i == focus) front = tab.id
        }
        // In set order, ahead of anything still on its way out.
        tabs.removeAll(ordered)
        tabs.addAll(0, ordered)
        front?.let(::selectTab)
    }

    /** [old]'s tab gives way to [new], in its place in the row - another part of the same song. */
    /** [file]'s tab to the front, if one is open for it. */
    fun focusFile(file: File): Boolean {
        val tab = tabs.firstOrNull { it.file.absolutePath == file.absolutePath && !it.closeRequested.value } ?: return false
        selectTab(tab.id)
        return true
    }

    fun swapTab(old: File, new: File) {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / 1048576
        com.inkslate.data.EventLog.info(
            "switch",
            "Instrument switch ${old.name} -> ${new.name}; heap ${used}/${rt.maxMemory() / 1048576}MB"
        )
        val was = tabs.indexOfFirst { it.file.absolutePath == old.absolutePath && !it.closeRequested.value }
        openFile(new)
        val fresh = tabs.indexOfFirst { it.file.absolutePath == new.absolutePath && !it.closeRequested.value }
        if (was >= 0 && fresh > was) tabs.add(was, tabs.removeAt(fresh))
        tabs.filter { it.file.absolutePath == old.absolutePath }.forEach { it.closeRequested.value = true }
    }

    /**
     * Show [id] in the other half. The document already in front gets a second view of itself -
     * two places in one document, both written into the same marks.
     */
    fun openInSplit(id: String) {
        homeShown = false
        val p = primary
        if (p == null) {
            primary = PaneRef(id, 0)
            focusedPane = Pane.PRIMARY
            return
        }
        if (secondary?.tabId == id) {
            focusedPane = Pane.SECONDARY
            return
        }
        val view = if (p.tabId == id) (if (p.view == 0) 1 else 0) else 0
        tabOf(id)?.host?.ensureView(view)
        secondary = PaneRef(id, view)
        focusedPane = Pane.SECONDARY
    }

    fun closeSplit() {
        secondary = null
        focusedPane = Pane.PRIMARY
    }

    fun closeOthers(id: String) {
        tabs.filter { it.id != id }.forEach { it.closeRequested.value = true }
    }

    fun closeAll() {
        tabs.forEach { it.closeRequested.value = true }
    }

    // A small window - the app in a split-screen window, a phone on its side - has no room for
    // two panes. The document being worked in keeps the screen.
    LaunchedEffect(splitAvailable) {
        if (!splitAvailable && secondary != null) {
            if (focusedPane == Pane.SECONDARY) primary = secondary
            secondary = null
            focusedPane = Pane.PRIMARY
        }
    }

    val primaryTab = if (homeShown) null else tabOf(primary?.tabId)
    val secondaryTab = if (homeShown || primaryTab == null || !splitAvailable) null else tabOf(secondary?.tabId)
    val focusedRef = when {
        homeShown -> null
        focusedPane == Pane.SECONDARY && secondaryTab != null -> secondary
        else -> primary
    }
    val focusedTab = tabOf(focusedRef?.tabId)
    com.inkslate.AppFlavor.openSet = ::openSet
    com.inkslate.AppFlavor.swapTab = ::swapTab
    com.inkslate.AppFlavor.focusFile = ::focusFile
    com.inkslate.AppFlavor.closeSet = { closeAll() }

    // With no document in front, a pedal has no page to turn; the focused editor sets it again.
    if (focusedTab == null) com.inkslate.core.Perform.document = null
    // Pen tools and fullscreen from the strip over the page or a pedal. The pen's own profile is
    // changed (and the mouse's, for a laptop without one), so the next mark is the new tool
    // whatever touched the button - there is no mode to leave to annotate.
    com.inkslate.core.Perform.workspace = { action ->
        when (action) {
            com.inkslate.core.PerformAction.PEN, com.inkslate.core.PerformAction.HIGHLIGHTER,
            com.inkslate.core.PerformAction.ERASER -> {
                if (com.inkslate.AppFlavor.fingerPans) {
                    // Music: switches. The finger (and mouse) follow the pen while one is on.
                    com.inkslate.core.QuickTools.toggle(
                        tools.configFor(com.inkslate.core.InputMode.PEN),
                        listOf(tools.configFor(com.inkslate.core.InputMode.TOUCH)),
                        action
                    )
                    // The mouse writes with the pen's tool whenever the tools are out, as before;
                    // with them away it turns pages unless the switch is on (see DocumentCanvas).
                    if (tools.configFor(com.inkslate.core.InputMode.TOUCH).tool != com.inkslate.core.Tool.PAN) {
                        com.inkslate.core.QuickTools.apply(tools.configFor(com.inkslate.core.InputMode.MOUSE), action)
                    }
                } else listOf(com.inkslate.core.InputMode.PEN, com.inkslate.core.InputMode.MOUSE).forEach {
                    com.inkslate.core.QuickTools.apply(tools.configFor(it), action)
                }
                tools.edit {}
                true
            }
            com.inkslate.core.PerformAction.FULLSCREEN -> { immersive.set(!immersive.isFullscreen); true }
            else -> false
        }
    }
    // An app where the pen annotates and the finger turns pages (InkSheets) starts the finger
    // on moving the page instead of drawing - once, so a change made in Settings stays made.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (com.inkslate.AppFlavor.fingerPans && context.getSharedPreferences("flavor", android.content.Context.MODE_PRIVATE).getString("finger_pans_applied", null) == null) {
            tools.configFor(com.inkslate.core.InputMode.TOUCH).tool = com.inkslate.core.Tool.PAN
            tools.edit {}
            context.getSharedPreferences("flavor", android.content.Context.MODE_PRIVATE).edit().putString("finger_pans_applied", "true").apply()
        }
    }
    com.inkslate.core.Perform.isOn = { action ->
        tools.revision
        when (action) {
            com.inkslate.core.PerformAction.FULLSCREEN -> immersive.isFullscreen
            // Lit while the finger has it: that is what pressing it again takes away.
            else -> if (com.inkslate.AppFlavor.fingerPans) com.inkslate.core.QuickTools.onForHands(listOf(tools.configFor(com.inkslate.core.InputMode.TOUCH))) == action
                else com.inkslate.core.QuickTools.current(tools.configFor(com.inkslate.core.InputMode.PEN)) == action
        }
    }

    // Fullscreen belongs to the workspace, so changing tabs never changes it. Home brings the bars back unless it has been asked to stay fullscreen, and never with no
    // tabs open, since the way out of fullscreen lives in the tab strip. Opening or closing one half
    // of a split leaves it as it is, since the document still on screen is where you were.
    val lastFront = remember { arrayOf(emptyList<String>()) }
    val fullscreenKeeper = remember { com.inkslate.editor.FullscreenKeeper(com.inkslate.AppFlavor.musicView) }
    val frontKey = if (homeShown) "" else listOfNotNull(primaryTab?.id, secondaryTab?.id).joinToString("|")
    androidx.compose.runtime.LaunchedEffect(homeShown || primaryTab == null) {
        com.inkslate.AppFlavor.onHomeShown?.invoke(homeShown || primaryTab == null)
    }
    // InkSheets hides the system bars from the first frame, Home and all.
    LaunchedEffect(Unit) {
        if (com.inkslate.AppFlavor.alwaysFullscreen) immersive.set(immersive.isFullscreen)
    }
    LaunchedEffect(frontKey, tools.fullscreenOnHome, tabs.isEmpty()) {
        val front = listOfNotNull(primaryTab, secondaryTab)
        val stayed = front.any { it.id in lastFront[0] }
        lastFront[0] = front.map { it.id }
        val want = if (homeShown || focusedTab == null) {
            fullscreenKeeper.onHome(tools.fullscreenOnHome, tabs.isEmpty())
        } else fullscreenKeeper.inFront(focusedTab.fullscreen, stayed)
        val overPages = !homeShown && focusedTab != null
        if (immersive.isFullscreen != want) immersive.set(want)
        snapshotFlow { immersive.isFullscreen }.collect { on ->
            // Bars that Home brought back by itself are not a choice to leave fullscreen.
            if (overPages || want) fullscreenKeeper.set(on)
            if (overPages) front.forEach { it.fullscreen = on }
        }
    }

    // Which of each document's views its bars follow: the one on screen, and for the document
    // being worked in, the one last touched.
    SideEffect {
        val p = primary
        val s = secondary
        if (secondaryTab != null && s != null) secondaryTab.host.activeViewIndex = s.view
        if (primaryTab != null && p != null) primaryTab.host.activeViewIndex = p.view
        if (focusedTab != null && focusedRef != null) focusedTab.host.activeViewIndex = focusedRef.view
    }

    // A device saying it has written something is worth a look: the file itself arrives by the
    // ordinary sync, but this is what makes the shelf show it now rather than on the next visit.
    androidx.compose.runtime.DisposableEffect(Unit) {
        com.inkslate.data.AppPeers.onRemoteWrite { _, _ -> scope.launch { refreshKey++ } }
        onDispose { com.inkslate.data.AppPeers.onRemoteWrite(null) }
    }

    // an Open-with from another app jumps straight into the editor, as its own tab
    // Back from another app: it may have opened a document here since Home was last drawn, in a
    // window of its own, and Home would go on showing the recent documents from before.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        refreshKey++
        onPauseOrDispose { }
    }

    LaunchedEffect(openRequest) {
        openRequest?.let {
            openFile(it)
            onOpenHandled()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!storageGranted) {
            StorageGate(onRequestStorage)
            return@Surface
        }

        // Back always walks toward Home rather than out of the app, which is what a landing
        // screen implies. The document being worked in handles its own back press so unsaved work
        // can be caught; from Home itself, back does whatever leaving the app normally does.
        BackHandler(enabled = homeShown && screen !is Screen.Home) {
            screen = Screen.Home
            refreshKey++
        }

        CompositionLocalProvider(LocalToolState provides tools) {
            Column(Modifier.fillMaxSize()) {
                // Fullscreen takes away the app bar and the system bars, but the tabs stay so other
                // documents are still a tap away; the way back out sits at the end of them.
                // A remote can ask for Home, as the Home button in the tab row does.
                androidx.compose.runtime.SideEffect { com.inkslate.core.Perform.showHome = { com.inkslate.AppFlavor.onHome?.invoke(); homeShown = true } }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        // Home and Settings have their own full-width app bars, so they begin
                        // below the islands. A document does not: its few actions are a second
                        // island on the same top edge and the page may use the open space.
                        .then(
                            if ((homeShown || com.inkslate.AppFlavor.musicView) && tabs.isNotEmpty())
                                Modifier.statusBarsPadding().padding(top = 48.dp)
                            else Modifier
                        )
                ) {
                if (!homeShown && focusedTab != null && com.inkslate.AppFlavor.musicView) {
                    HostBar(focusedTab.host) { it.topBar }
                }

                Surface(Modifier.weight(1f).fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        if (homeShown) {
                            when (val s = screen) {
                                Screen.Home -> {
                                    val flavorHome = com.inkslate.AppFlavor.home
                                    if (flavorHome != null) {
                                        flavorHome(::openFile) { screen = Screen.Settings }
                                    } else {
                                        HomeScreen(
                                            onOpenFile = ::openFile,
                                            onBrowse = { screen = Screen.Browser(null) },
                                            onOpenSettings = { screen = Screen.Settings },
                                            onNewDocument = { newDocIn = it; newDocOpen = true },
                                            onImport = ::offerImport,
                                            refreshKey = refreshKey,
                                            openAt = homeFolder,
                                            openAtKey = homeVisit
                                        )
                                    }
                                }

                                is Screen.Browser -> BrowserScreen(
                                    startDir = s.dir?.let(::File),
                                    onOpenFile = ::openFile,
                                    onOpenSettings = { screen = Screen.Settings },
                                    onHome = { screen = Screen.Home; refreshKey++ },
                                    onDirChanged = { screen = Screen.Browser(it.absolutePath) },
                                    onNewDocument = { newDocIn = it; newDocOpen = true },
                                    onImport = ::offerImport,
                                    externalRefreshKey = refreshKey
                                )

                                Screen.Settings -> SettingsScreen(onBack = { screen = Screen.Home })
                            }
                        } else if (primaryTab != null) {
                            val p = primary!!
                            val s = secondary
                            if (secondaryTab != null && s != null) {
                                val ratio = splitRatio.coerceIn(0.15f, 0.85f)
                                // The bar follows the finger: a drag is a share of the room the two
                                // halves have between them, not of some fixed guess at it.
                                val dividerPx = with(LocalDensity.current) { SPLIT_DIVIDER.toPx() }
                                var splitLength by remember { mutableStateOf(0) }
                                val first: @Composable (Modifier) -> Unit = { m ->
                                    PaneFrame(
                                        focused = focusedPane == Pane.PRIMARY,
                                        onFocus = { focusedPane = Pane.PRIMARY },
                                        modifier = m
                                    ) {
                                        HostPane(
                                            primaryTab.host, primaryTab.host.viewOrFirst(p.view),
                                            focusedPane == Pane.PRIMARY
                                        )
                                    }
                                }
                                val divider: @Composable () -> Unit = {
                                    SplitDivider(
                                        onDrag = { deltaPx ->
                                            val room = (splitLength - dividerPx).coerceAtLeast(1f)
                                            splitRatio = (splitRatio + deltaPx / room).coerceIn(0.15f, 0.85f)
                                        },
                                        onClose = ::closeSplit,
                                        stacked = splitStacked
                                    )
                                }
                                val second: @Composable (Modifier) -> Unit = { m ->
                                    PaneFrame(
                                        focused = focusedPane == Pane.SECONDARY,
                                        onFocus = { focusedPane = Pane.SECONDARY },
                                        modifier = m
                                    ) {
                                        HostPane(
                                            secondaryTab.host, secondaryTab.host.viewOrFirst(s.view),
                                            focusedPane == Pane.SECONDARY
                                        )
                                    }
                                }
                                if (splitStacked) {
                                    Column(Modifier.fillMaxSize().onSizeChanged { splitLength = it.height }) {
                                        first(Modifier.weight(ratio).fillMaxWidth())
                                        divider()
                                        second(Modifier.weight(1f - ratio).fillMaxWidth())
                                    }
                                } else {
                                    Row(Modifier.fillMaxSize().onSizeChanged { splitLength = it.width }) {
                                        first(Modifier.weight(ratio).fillMaxHeight())
                                        divider()
                                        second(Modifier.weight(1f - ratio).fillMaxHeight())
                                    }
                                }
                            } else {
                                Box(Modifier.fillMaxSize().clipToBounds()) {
                                    HostPane(primaryTab.host, primaryTab.host.viewOrFirst(p.view), true)
                                }
                            }
                        }
                    }
                }

                // In the music view, hidden tools means all of them - the page bar and the paint
                // tray too - so the page has the whole screen; the Tools button brings them back.
                if (!homeShown && focusedTab != null && !(com.inkslate.AppFlavor.musicView && immersive.isFullscreen)) {
                    HostBar(focusedTab.host) { it.bottomBar }
                }
                }
            }

            // A genuine island overlays the workspace instead of reserving a full-width app-bar
            // row. The document therefore reaches the top edge everywhere the few actual controls
            // do not cover it; one tab leaves almost all of that edge open, while more tabs grow
            // only the connected centre island.
            if (tabs.isNotEmpty()) {
                TabStrip(
                    modifier = Modifier.statusBarsPadding().zIndex(20f),
                    tabs = tabs,
                    homeShown = homeShown,
                    shownIds = setOfNotNull(primaryTab?.id, secondaryTab?.id),
                    focusedId = focusedTab?.id,
                    primaryId = primaryTab?.id,
                    secondaryId = secondaryTab?.id,
                    splitAvailable = splitAvailable,
                    stacked = splitStacked,
                    onMoveTab = { from, to ->
                        tabs.add(to, tabs.removeAt(from))
                        com.inkslate.AppFlavor.onTabsMoved?.invoke(tabs.filter { !it.closeRequested.value }.map { it.file })
                    },
                    // Home is Home: not the file browser or Settings, if that was left open there.
                    onHome = {
                        com.inkslate.AppFlavor.onHome?.invoke()
                        screen = Screen.Home; homeFolder = null; homeVisit++
                        homeShown = true
                    },
                    onSelect = ::selectTab,
                    onOpenInSplit = ::openInSplit,
                    onCloseSplit = ::closeSplit,
                    onCloseTab = { id -> tabOf(id)?.closeRequested?.value = true },
                    onCloseOthers = ::closeOthers,
                    onCloseAll = ::closeAll,
                    onNewTab = {
                        // Home, already in the folder of the document in front: what is wanted
                        // beside it is nearly always filed beside it.
                        homeFolder = (focusedTab ?: tabOf(primary?.tabId))?.file?.parentFile?.takeIf { it.isDirectory }
                        homeVisit++
                        screen = Screen.Home
                        homeShown = true
                    },
                    onToggleFullscreen = when {
                        !homeShown -> ({ immersive.toggle() })
                        immersive.isFullscreen -> ({ immersive.set(false) })
                        else -> null
                    },
                    fullscreen = immersive.isFullscreen,
                    endReserved = if (!com.inkslate.AppFlavor.musicView && !homeShown)
                        compactActionIslandWidthDp(windowWidthDp, immersive.isFullscreen).dp else 0.dp
                )
            }

            // InkSlate's Save / Find / document-menu controls are an island on the opposite end
            // of the same top edge. They are deliberately drawn separately from the tab island:
            // the transparent space between them belongs to the page and receives page touches.
            if (!com.inkslate.AppFlavor.musicView && !homeShown && focusedTab != null) {
                // Surface propagates its full-screen minimum constraints to direct children.
                // A height(44.dp) action bar placed there became screen-high and centered its
                // controls halfway down the document. This layout-only overlay releases those
                // minimums and anchors the actual action pill to the same top edge as the tabs.
                Box(Modifier.fillMaxSize().zIndex(21f), contentAlignment = Alignment.TopEnd) {
                    HostBar(focusedTab.host) { it.topBar }
                }
            }

            // Every open document, whether or not any of it is on screen. Each keeps its marks,
            // its undo history and its link to your other devices here for as long as its tab is
            // open; what it shows is drawn above, through its host.
            Box(Modifier.size(0.dp)) {
                for (tab in tabs) {
                    key(tab.id) {
                        if (tab.loaded) {
                            EditorScreen(
                                file = tab.file,
                                onClose = { closeTab(tab.id) },
                                host = tab.host,
                                // A document remains open behind Home/Settings, but it is not the
                                // active workspace there. Besides making Back belong to the menu,
                                // this stops focused-document work and indicators competing with
                                // a list the user is trying to scroll.
                                focused = !homeShown && tab === focusedTab,
                                closeRequested = tab.closeRequested
                            )
                        } else if (tab.closeRequested.value) {
                            // Never read, so nothing to save: it just goes.
                            LaunchedEffect(Unit) { closeTab(tab.id) }
                        }
                    }
                }
            }
        }
    }

    if (newDocOpen) {
        NewDocumentDialog(
            onDismiss = { newDocOpen = false },
            onCreate = { spec ->
                newDocOpen = false
                scope.launch {
                    // Wherever the user nominated by long-pressing a folder, falling back to
                    // the first added folder so "New" never has to ask.
                    val target = destination(newDocIn)
                    val created = withContext(Dispatchers.IO) {
                        BlankDocumentFactory.create(target, spec).onSuccess { f ->
                            if (spec.autoGrow) {
                                DocumentRepo(context).markAsCanvas(
                                    file = f,
                                    width = spec.pageSize.width,
                                    height = spec.pageSize.height,
                                    background = spec.background.name,
                                    paperColor = spec.paperColor,
                                    lineColor = spec.lineColor,
                                    spacing = spec.spacing
                                )
                            }
                        }
                    }
                    created.getOrNull()?.let { f ->
                        fileRepo.noteOpened(f)
                        refreshKey++
                        openFile(f)
                    }
                }
            }
        )
    }

    importSourceTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { importSourceTarget = null },
            title = { Text("Add from device") },
            text = {
                Text(
                    "Choose files or a ZIP, or choose a whole folder. Android's system picker " +
                        "will open. The content will go into ${target.name.ifBlank { target.path }}."
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        importSourceTarget = null
                        pickerTarget = target
                        // The native picker still shows the real file types and locations. Do not
                        // hide an otherwise valid document merely because its provider reports an
                        // unusual MIME type.
                        importFiles.launch(arrayOf("*/*"))
                    }) { Text("Files or ZIP") }
                    TextButton(onClick = {
                        importSourceTarget = null
                        pickerTarget = target
                        importFolder.launch(null)
                    }) { Text("Folder") }
                }
            },
            dismissButton = {
                TextButton(onClick = { importSourceTarget = null }) { Text("Cancel") }
            }
        )
    }

    pickedImport?.let { request ->
        val count = when (request) {
            is PickedImport.Files -> request.uris.size
            is PickedImport.Folder -> 1
        }
        AlertDialog(
            onDismissRequest = { pickedImport = null },
            title = { Text("Copy or move?") },
            text = {
                Text(
                    "Add $count selected item${if (count == 1) "" else "s"} to " +
                        "${request.destination.name.ifBlank { request.destination.path }}. " +
                        "Move removes the original after the copy succeeds."
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { finishImport(false) }) { Text("Copy") }
                    TextButton(onClick = { finishImport(true) }) { Text("Move") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pickedImport = null }) { Text("Cancel") }
            }
        )
    }

    if (importing) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Adding files") },
            text = { Text("Copying into your library...") },
            confirmButton = {}
        )
    }
}

/**
 * One half of a split. Marked when it is the half the bars belong to, and moves them here when
 * touched - without taking the touch from whatever is underneath.
 */
@Composable
private fun PaneFrame(
    focused: Boolean,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier
            .observeFocus(onFocus)
            .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent)
            .padding(2.dp)
            // Each half draws inside itself and nowhere else - a page pushed off one edge of its
            // half goes out of sight, not across the divider onto the other document.
            .clipToBounds()
    ) { content() }
}

/**
 * All-files access has to be granted from a Settings screen, so this explains why before sending
 * the user there. A permission prompt with no explanation gets denied.
 */
@Composable
private fun StorageGate(onRequest: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.FolderOpen,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text("File access needed", style = MaterialTheme.typography.headlineSmall)
        Text(
            "InkSlate browses your storage directly so it can open assignments from any folder " +
                "and save them straight back, with no copying in and out.\n\n" +
                "Android asks for this on its own Settings screen. Turn on \"Allow access to " +
                "manage all files\", then come back.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onRequest) { Text("Open Settings") }
    }
}
