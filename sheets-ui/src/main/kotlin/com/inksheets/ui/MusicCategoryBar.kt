package com.inksheets.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

private typealias CategoryContent = @Composable () -> Unit
internal class InlineMusicPages {
    internal class Page(val title:String,val close:State<()->Unit>,val body:State<CategoryContent>,
                        val buttons:State<CategoryContent?>,val scroll:Boolean)
    val pages=mutableStateMapOf<Any,Page>()
    val order=mutableStateListOf<Any>()
}
internal val LocalMusicCategoryContent=staticCompositionLocalOf<InlineMusicPages?>{null}
internal val LocalMusicCategoryRail=staticCompositionLocalOf{false}

/** Registers a category page in the same bar. Earlier pages stay composed, preserving drafts. */
@Composable internal fun InlineMusicPage(title:String,close:()->Unit,buttons:CategoryContent?,scroll:Boolean=false,
                                        host:InlineMusicPages?=LocalMusicCategoryContent.current,content:CategoryContent) {
    if(host==null) return
    val id=remember(title){Any()}
    val latestClose=rememberUpdatedState(close)
    val latestBody=rememberUpdatedState(content)
    val latestButtons=rememberUpdatedState(buttons)
    val page=remember(id){InlineMusicPages.Page(title,latestClose,latestBody,latestButtons,scroll)}
    DisposableEffect(host,id) {
        host.pages[id]=page;host.order.add(id)
        onDispose {host.pages.remove(id);host.order.remove(id)}
    }
}

/**
 * A category, in the dock. Compact, it is one row the size of the dock itself, with a way back
 * and to the others at its ends; a page opened from it ([InlineMusicPage]) - a form, a mixer, the
 * whole of a category - is a full editor and has the taller dock to itself.
 */
@Composable internal fun MusicCategoryBar(state:SheetsState,position:Long,
                                          host:InlineMusicPages=remember(state,state.expandedMusicCategory,state.musicCategoryPage){InlineMusicPages()}) {
    val category=state.expandedMusicCategory ?: return
    val rail=LocalMusicCategoryRail.current
    val compact=state.shelf.compact && state.musicCategoryPage in COMPACT_PAGES
    val editing=host.order.isNotEmpty()
    // One row, and no header over it: the shelf only, and only while no page is open on it.
    val strip=compact && !rail && !editing
    val categories=state.shelf.order.filter{it!=ShelfWidget.SESSION || state.companion.leading || state.companion.following!=null}
    // A connection's page, or the list of all of them: where the arrow, Close and Escape lead.
    val connection=when {
        category==ShelfWidget.DEVICES || category==ShelfWidget.SESSION && state.musicCategoryPage!=null -> ConnectionPage.of(state.musicCategoryPage)
        category==ShelfWidget.SESSION && !state.shelf.compact -> ConnectionPage.ofGroup(state)
        else -> null
    }
    val connections=connection!=null || category==ShelfWidget.DEVICES && state.musicCategoryPage==ConnectionPage.ALL
    fun closeConnection() {
        state.connectionLeft=state.musicCategoryPage
        when {
            // The group is over, and its category with it: Connections is where another begins.
            category==ShelfWidget.SESSION && !state.companion.leading && state.companion.following==null -> state.expandMusicCategory(ShelfWidget.DEVICES)
            state.musicCategoryPage!=null -> state.musicCategoryPage=null
            else -> state.expandedMusicCategory=null
        }
    }
    fun back() {
        val top=host.order.lastOrNull()?.let{host.pages[it]}
        when {
            host.order.size>(if(compact)0 else 1) -> top?.close?.value?.invoke()
            connections -> closeConnection()
            state.musicCategoryPage!=null -> state.musicCategoryPage=null
            else -> state.expandedMusicCategory=null
        }
    }
    // From one connection the arrow leads to all of them; anything opened on top of it closes first.
    val toAll=connection!=null && category==ShelfWidget.DEVICES && host.order.size<=1
    fun up() { if(toAll) state.musicCategoryPage=ConnectionPage.ALL.takeIf { state.shelf.compact } else back() }
    state.platform.readerPanelBackHandler(true){back()}
    val focus=remember(host){FocusRequester()}
    var switcher by remember {mutableStateOf(false)}
    LaunchedEffect(host){focus.requestFocus()}
    Column(Modifier.fillMaxSize().onKeyEvent {
        if(it.type==KeyEventType.KeyDown && it.key==Key.Escape){back();true}else false
    }.focusRequester(focus).focusable().background(MaterialTheme.colorScheme.surface)) {
        val heading=when {
            category==ShelfWidget.TIMING && state.shelf.compact -> if(state.musicCategoryPage=="tuner") "Tuner" else "Tempo"
            category==ShelfWidget.DEVICES && (LocalMusicCategoryRail.current || strip) -> "Connect"
            connection!=null && !rail && host.order.size<=1 -> connection.label
            else -> category.label
        }
        // What the arrow goes back to: the dock at rest, or the category this page belongs to.
        val home=if(compact) !editing && state.musicCategoryPage==null else state.musicCategoryPage==null && host.order.size<=1
        val tabs:@Composable ()->Unit={
            DropdownMenu(expanded=switcher,onDismissRequest={switcher=false}) {
                if(state.shelf.compact && category in FULL_PAGES) {
                    DropdownMenuItem(text={Text("All ${heading.lowercase()} tools")},leadingIcon={Icon(Icons.Default.OpenInFull,null)},
                        onClick={switcher=false;state.musicCategoryPage="full"})
                    HorizontalDivider()
                }
                categories.forEach { item ->
                    DropdownMenuItem(text={Text(item.label)},leadingIcon={Icon(categoryIcon(item),null)},
                        trailingIcon=if(item==category){{Icon(Icons.Default.Check,"Current tab")}}else null,
                        onClick={switcher=false;state.expandMusicCategory(item)},
                        modifier=Modifier.testTag("music-category-${item.name}").semantics {selected=item==category;contentDescription="Open ${item.label} category"})
                }
            }
        }
        if(!strip) Row(Modifier.fillMaxWidth().height(48.dp).testTag("music-category-tabs"),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick={up()},modifier=Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack,if(toAll)"All connections" else if(home)"Compact categories"else"Back to category")
            }
            Text(heading,Modifier.weight(1f),
                style=if(LocalMusicCategoryRail.current)MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                // The rail has one width: its heading grows with the text only as far as the word still fits.
                fontSize=if(LocalMusicCategoryRail.current)androidx.compose.ui.platform.LocalDensity.current.fontScale.let { (11f*minOf(it,1.2f)/it).sp } else androidx.compose.ui.unit.TextUnit.Unspecified,
                color=widgetColor(category),maxLines=1)
            Box {
                // A connection's name needs the room that the words would take.
                if(LocalMusicCategoryRail.current || connection!=null) IconButton(onClick={switcher=true},modifier=Modifier.size(48.dp)) {
                    Icon(Icons.Default.ArrowDropDown,"Switch tab")
                } else TextButton(onClick={switcher=true},modifier=Modifier.height(48.dp),contentPadding=PaddingValues(horizontal=10.dp)) {
                    Text("Switch tab",style=MaterialTheme.typography.labelSmall)
                    Icon(Icons.Default.ArrowDropDown,null,Modifier.size(17.dp))
                }
                tabs()
            }
            IconButton(onClick={if(connections && state.shelf.compact)closeConnection() else state.expandedMusicCategory=null},modifier=Modifier.size(48.dp)) {
                Icon(Icons.Default.Close,if(connections)"Close" else "Close full tools")
            }
        }
        if(!strip) HorizontalDivider(color=widgetColor(category).copy(alpha=.35f))
        if(category==ShelfWidget.TIMING && !state.shelf.compact) Row(Modifier.height(44.dp)) {
            TextButton(onClick={state.musicCategoryPage=null},modifier=Modifier.height(44.dp)){Text("Metronome",style=MaterialTheme.typography.labelMedium)}
            TextButton(onClick={state.musicCategoryPage="tuner"},modifier=Modifier.height(44.dp)){Text("Tuner",style=MaterialTheme.typography.labelMedium)}
        }
        // Most categories register an inline page of their own. Annotate is intentionally a
        // lightweight direct workspace, so give the base content the same stable test/accessibility
        // boundary when there is no registered page. The tag moves to the inline page as soon as
        // one is registered, leaving exactly one content region in either case.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalMusicCategoryContent provides host) {
                val close={state.expandedMusicCategory=null}
                if(compact) {
                    // Kept as it is under a page opened from it, so coming back finds it as it was.
                    Row(Modifier.fillMaxSize().then(if(editing)Modifier.clearAndSetSemantics{} else Modifier),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        if(strip) Column(Modifier.width((60*androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f,1.6f)).dp).fillMaxHeight().clickable(onClick={back()}),
                            horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack,if(home)"Compact categories" else "Back to category",Modifier.size(20.dp))
                            Text(heading,style=MaterialTheme.typography.labelSmall,fontSize=11.sp,color=widgetColor(category),maxLines=1,
                                overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        // Pause stays one tap away whatever is open. Playback and Recording have their own.
                        if(strip) BoxWithConstraints(Modifier.fillMaxHeight()) {
                            val height=maxHeight
                            activeShortcuts(state,position).firstOrNull()?.takeUnless { ownsActive(category) }?.let { DockTile(it,56.dp,Modifier.height(height)) }
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            // The same on the rail: across the top of whatever is open.
                            if(!strip) activeShortcuts(state,position).firstOrNull()?.takeUnless { ownsActive(category) }?.let { active ->
                                BoxWithConstraints(Modifier.fillMaxWidth()) { DockTile(active,maxWidth,Modifier.height(60.dp)) }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth().then(if(!editing)Modifier.testTag("music-category-content") else Modifier)) { CompactCategory(state,category,position) }
                        }
                        if(strip) Box {
                            IconButton(onClick={switcher=true},modifier=Modifier.size(48.dp)) {Icon(Icons.Default.UnfoldMore,"Switch tab")}
                            tabs()
                        }
                    }
                } else Box(Modifier.fillMaxSize().then(if(host.order.isEmpty())Modifier.testTag("music-category-content") else Modifier)) { when(category) {
                    ShelfWidget.PAGES -> PagesCategory(state)
                    ShelfWidget.PARTS -> PartsCategory(state)
                    ShelfWidget.PLAYBACK -> PlaybackCategory(state,close)
                    ShelfWidget.TIMING -> if(state.musicCategoryPage=="tuner") TunerDialog(state,close) else MetronomeDialog(state,close)
                    ShelfWidget.RECORDING -> RecordingCategory(state,close)
                    ShelfWidget.SCORE -> when(state.musicCategoryPage) {
                        "reading" -> ReadMusicPanel(state,close)
                        "bar" -> GoToBar(state){state.musicCategoryPage=null}
                        else -> ScoreToolsPanel(state,close)
                    }
                    ShelfWidget.ANNOTATION -> AnnotationCategory(state)
                    ShelfWidget.DEVICES,ShelfWidget.SESSION -> when {
                        category==ShelfWidget.SESSION && state.musicCategoryPage=="message" -> SendNoteDialog(state){state.musicCategoryPage=null}
                        connection!=null -> SheetDialog(connection.label,onDismiss={back()}) { ConnectionBody(state,connection) {closeConnection()} }
                        else -> SheetDialog(category.label,onDismiss={back()}) { AllConnections(state) {state.musicCategoryPage=it.id} }
                    }
                    ShelfWidget.SETTINGS -> ReaderDockControls(state)
                } }
                host.order.toList().forEachIndexed { index,id -> host.pages[id]?.let { page ->
                    val top=id==host.order.lastOrNull()
                    val accessibility=if(top)Modifier else Modifier.clearAndSetSemantics{}
                    Surface(modifier=Modifier.fillMaxSize().zIndex(index.toFloat()).alpha(if(top)1f else 0f).then(accessibility)
                        .pointerInput(Unit){detectTapGestures{}}) {
                        Column(Modifier.fillMaxSize().padding(horizontal=12.dp)) {
                            if((state.shelf.compact && page.title!=heading) || (!state.shelf.compact && category in listOf(ShelfWidget.SCORE,ShelfWidget.PLAYBACK)) || host.order.size>1 || (state.musicCategoryPage !in listOf(null,"tuner") && !(connections && page.title==heading)))
                                Text(page.title,style=MaterialTheme.typography.titleSmall,color=widgetColor(category),maxLines=1,
                                    overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,modifier=Modifier.padding(vertical=5.dp))
                            Box(Modifier.weight(1f).fillMaxWidth().testTag("music-category-content")) {
                                if(page.scroll)Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())){page.body.value()}
                                else page.body.value()
                            }
                            page.buttons.value?.let { buttons ->
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){buttons()}
                            }
                        }
                    }
                } }
            }
        }
    }
}

/** Pages of a category that are the category itself, in one row: anything else is a full editor. */
internal val COMPACT_PAGES=setOf(null,"tuner")
/** Categories with more than their row shows, all of it in one page. */
private val FULL_PAGES=setOf(ShelfWidget.PLAYBACK,ShelfWidget.RECORDING,ShelfWidget.SCORE,ShelfWidget.TIMING)
/** The category whose own row has the button that pauses what is going on. */
private fun ownsActive(category:ShelfWidget)=when {
    SelfRecorder.recording || Click.counting>0 -> false
    Recording.session || Recording.loading -> category==ShelfWidget.RECORDING
    ScoreTools.barNow()!=null -> category==ShelfWidget.PLAYBACK
    SharedMetronome.running -> category==ShelfWidget.TIMING
    else -> false
}

private fun categoryIcon(item:ShelfWidget)=when(item) {
    ShelfWidget.PAGES -> Icons.Default.MenuBook
    ShelfWidget.PARTS -> Icons.Default.SwapHoriz
    ShelfWidget.PLAYBACK -> Icons.Default.PlayCircle
    ShelfWidget.TIMING -> Icons.Default.Timer
    ShelfWidget.RECORDING -> Icons.Default.GraphicEq
    ShelfWidget.SCORE -> Icons.Default.MusicNote
    ShelfWidget.ANNOTATION -> Icons.Default.Edit
    ShelfWidget.DEVICES -> Icons.Default.Devices
    ShelfWidget.SESSION -> Icons.Default.Groups
    ShelfWidget.SETTINGS -> Icons.Default.Settings
}
