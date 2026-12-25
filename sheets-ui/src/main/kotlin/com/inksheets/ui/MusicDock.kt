package com.inksheets.ui

import com.inkslate.editor.pastToolTabs
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One bounded workspace: the dock chooses the arrangement which leaves the fitted score larger. */
@Composable
internal fun BoxScope.MusicDock(state: SheetsState) {
    val density=LocalDensity.current
    val dockScope=rememberCoroutineScope()
    fun closeAndReset() {
        state.expandedMusicCategory=null;state.musicCategoryPage=null;state.stripCollapsed=true
        dockScope.launch {delay(32);Perform.recentre?.invoke()}
    }
    val panels=remember(state){ReaderPanels.forState(state)}
    LaunchedEffect(state.root,state.currentPath,state.version,state.readMusic,state.backgroundReading,state.homeInFront,ScoreTools.checking) {
        while(!state.homeInFront && state.readMusic && state.backgroundReading && !ScoreTools.checking) {
            if(state.platform.inForeground)Transcriber.background(state)
            delay(2000)
        }
        Transcriber.pauseBackground(state,true)
    }
    LaunchedEffect(state.metronomeOpen,state.tunerOpen,state.audioOpen,state.companionOpen,state.scorePanelOpen,state.readMusicOpen,state.groupMessageOpen) {
        if(!state.homeInFront && !ScoreTools.checking) when {
            state.metronomeOpen -> state.expandMusicCategory(ShelfWidget.TIMING)
            state.tunerOpen -> state.expandMusicCategory(ShelfWidget.TIMING,"tuner")
            state.audioOpen -> state.expandMusicCategory(ShelfWidget.RECORDING)
            state.companionOpen -> state.expandMusicCategory(ShelfWidget.DEVICES)
            state.scorePanelOpen -> state.expandMusicCategory(ShelfWidget.SCORE)
            state.readMusicOpen -> state.expandMusicCategory(ShelfWidget.SCORE,"reading")
            state.groupMessageOpen -> state.expandMusicCategory(ShelfWidget.SESSION,"message")
        }
    }
    var bottom by remember { mutableStateOf(0f) }
    val active=Recording.session || SelfRecorder.recording || SharedMetronome.running || Listener.active || ScoreTools.barNow()!=null || Click.counting>0 || Transcriber.busy!=null
    val issue=Recording.issue!=null && Recording.issue?.root==state.root?.absolutePath
    val expanded=!state.stripCollapsed && !state.homeInFront
    val visible=(state.edgeNotice!=null || expanded || active || issue || Recording.loading || panels.open || state.expandedMusicCategory!=null) && !state.homeInFront && !ScoreTools.checking
    var position by remember { mutableStateOf(0L) }
    LaunchedEffect(Recording.session) { while(Recording.session) { position=Recording.player?.positionMs ?:0;delay(100) } }
    DisposableEffect(state) { onDispose {
        Transcriber.stopBackground(state)
        panels.base=0f
        state.shelfHeight=0f;Overlays.bottomOut=0.dp;Overlays.studioOut=0.dp
        state.platform.setMusicShelfHeight(0f);state.platform.setStudioRailWidth(0f);state.platform.setStudioRailSide(false);Overlays.studioOnRight=false
    } }
    BoxWithConstraints(Modifier.matchParentSize()) {
        val viewportWidth=maxWidth
        val viewportHeight=maxHeight
        val portrait=viewportHeight>=viewportWidth
        val annotation=Perform.isOn!=null && !Perform.on(PerformAction.FULLSCREEN)
        // A squeezed annotation layout keeps the essentials row in both modes; compact shortcuts
        // would otherwise fold into a sliver too narrow for their labels.
        val essentials=annotation && maxHeight<340.dp
        val category=state.expandedMusicCategory
        // The pages open on the category in the dock. While there are none, a compact category is
        // one row the size of the dock at rest, so opening it or going to another moves nothing.
        val pages=remember(state,category,state.musicCategoryPage) {InlineMusicPages()}
        val configuredWidgets=state.shelf.order.filter { it!=ShelfWidget.SETTINGS && it !in state.shelf.hidden && (it!=ShelfWidget.SCORE ||state.readMusic) && (it!=ShelfWidget.SESSION || state.companion.leading || state.companion.following!=null) }+ShelfWidget.SETTINGS
        val workspace=expanded && !essentials && !panels.open && (state.shelf.compact || !SelfRecorder.recording) &&
            (category!=null || (!issue && configuredWidgets.isNotEmpty()))
        val widgets=if(workspace && category==null && !issue)configuredWidgets else emptyList()
        // Opening a category changes the dock's content, never the edge chosen for it. Auto
        // compares against one compact footprint rather than reconsidering for each menu.
        val compact=state.shelf.compact
        val layout=if(!workspace && category==null)MusicDockView.SHELF else chooseMusicDock(state.shelf.view,maxWidth.value,maxHeight.value,state.pageAspect,if(compact) 60f else 176f,state.shelf.landscapeWidth)
        val rail=visible && layout==MusicDockView.STUDIO
        val railRight=state.shelf.railSide==StudioRailSide.RIGHT
        val inPlace=compact && workspace && (category==null || (state.musicCategoryPage in COMPACT_PAGES && pages.order.isEmpty()))
        // In the compact dock what is going on is a control of the dock's own (activeShortcuts).
        val showLiveStatus=active && !inPlace && !(category==ShelfWidget.RECORDING && Recording.session &&
            !SelfRecorder.recording && !SharedMetronome.running && !Listener.active && ScoreTools.barNow()==null && Click.counting==0 && Transcriber.busy==null)
        val footerAllowance=if(compact) 0.dp else if(viewportWidth<600.dp)88.dp else 48.dp
        val activeHeight=if(!showLiveStatus) 0.dp else if(compact && ScoreTools.barNow()!=null && viewportWidth<608.dp) 96.dp else 52.dp
        val contentLimit=(viewportHeight-footerAllowance-128.dp-activeHeight).coerceAtLeast(96.dp)
        val workspaceHeight=minOf(when {
            // The cramped row while annotating, and any category opened from it.
            essentials && compact && state.musicCategoryPage in COMPACT_PAGES && pages.order.isEmpty() -> ESSENTIALS_HEIGHT
            inPlace -> if(viewportHeight<500.dp) 80.dp else 72.dp
            compact && portrait -> 192.dp
            compact && viewportHeight<500.dp -> 176.dp
            portrait -> (if(category!=null)maxOf(state.shelf.portraitHeight,232f) else state.shelf.portraitHeight).dp
            // A landscape phone should still be mostly music. The category strip and every
            // primary action fit this height, while the body itself remains scrollable.
            category==null && viewportHeight<500.dp -> 142.dp
            category==ShelfWidget.SCORE -> 208.dp
            category==null && active && viewportHeight<700.dp -> 142.dp
            else -> 176.dp
        },contentLimit)
        val categoryCompact=category==null
        val controllers={state.expandMusicCategory(ShelfWidget.DEVICES,ConnectionPage.PEDALS.id)}
        val goTo={state.expandMusicCategory(ShelfWidget.SCORE,"bar")}
        val railWidth=state.shelf.landscapeWidth.dp
        var appliedInsets by remember(state) {mutableStateOf<List<Any>?>(null)}
        LaunchedEffect(visible,bottom,rail,railRight,panels.height,state.shelf.landscapeWidth) {
            panels.base=bottom
            val height=if(visible)bottom+panels.height else 0f
            val nextInsets=listOf(height,if(rail)state.shelf.landscapeWidth else 0f,railRight)
            val keepDefault=appliedInsets!=nextInsets && Perform.viewportIsDefault?.invoke()==true
            state.shelfHeight=height;Overlays.bottomOut=height.dp
            state.platform.setMusicShelfHeight(height)
            Overlays.studioOut=if(rail)railWidth else 0.dp
            Overlays.studioOnRight=railRight
            state.platform.setStudioRailSide(railRight)
            state.platform.setStudioRailWidth(if(rail)state.shelf.landscapeWidth else 0f)
            appliedInsets=nextInsets
            if(keepDefault)Perform.recentre?.invoke()
        }
        if(rail) Box(modifier=Modifier.align(if(railRight)Alignment.TopEnd else Alignment.TopStart).width(railWidth)
            .testTag("music-dock-rail")
            .fillMaxHeight().then(if(bottom==0f)Modifier.pastToolTabs() else Modifier).padding(bottom=bottom.dp)) {
            Surface(tonalElevation=2.dp,modifier=Modifier.fillMaxSize().padding(
                start=if(railRight)12.dp else 0.dp,end=if(railRight)0.dp else 12.dp)) {
                Column {
                    Box(Modifier.weight(1f)) {
                        if(category!=null) CompositionLocalProvider(LocalMusicCategoryRail provides true) {
                            MusicCategoryBar(state,position,pages)
                        } else Column {
                            if(state.companion.leading || state.companion.following!=null) SessionQuickActions(state,quick=true)
                            BoxWithConstraints(Modifier.weight(1f)) {
                                if(compact) ReaderShortcuts(state,widgets,true,position) else {
                                    val cellHeight=maxOf(132.dp,maxHeight/widgets.size.coerceAtLeast(1))
                                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                        widgets.forEach { widget ->
                                            Box(Modifier.fillMaxWidth().height(cellHeight)) { MusicDockWidget(state,widget,position,controllers,goTo) }
                                            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.45f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Said and shown in the rail itself: a row under the music would lift it.
                    if(compact) state.edgeNotice?.let { Text(it,Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium,maxLines=2) }
                    if(showLiveStatus && compact) { HorizontalDivider();if(Transcriber.busy==null) ActiveTools(state,position) else MusicLiveStatus(state,position) }
                }
            }
            Box(Modifier.align(if(railRight)Alignment.CenterStart else Alignment.CenterEnd).width(12.dp).fillMaxHeight()
                .testTag("music-rail-resize")
                .pointerInput(railRight) {
                    var pull=0f
                    detectDragGestures(onDragStart={pull=0f},onDragEnd={if(pull < -72f*density.density)closeAndReset()}) {change,amount ->
                        change.consume();val by=if(railRight)-amount.x else amount.x;pull+=by
                        state.shelf.resizeLandscape(by/density.density)
                    }
                }) {
                Box(Modifier.align(Alignment.Center).fillMaxWidth().height(48.dp)
                    .semantics {contentDescription="Resize dock; pull closed to reset view"}) {
                Box(Modifier.align(Alignment.Center).width(3.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.42f),MaterialTheme.shapes.small))
                }
            }
        }
        if(visible) Surface(tonalElevation=3.dp,shadowElevation=2.dp,modifier=Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .onSizeChanged { bottom=with(density){it.height.toDp().value} }) {
            Column {
                if(portrait && expanded && !rail && !compact) {
                    Box(Modifier.fillMaxWidth().height(12.dp)
                        .testTag("music-dock-resize").semantics {contentDescription="Resize dock; pull down to close and reset view"}
                        .pointerInput(Unit) {
                            var pull=0f
                            detectDragGestures(onDragStart={pull=0f},onDragEnd={if(pull < -72f*density.density)closeAndReset()}) {change,amount ->
                                change.consume();val by=-amount.y;pull+=by;state.shelf.resizePortrait(by/density.density)
                            }
                        }) {
                        Box(Modifier.align(Alignment.Center).width(48.dp).height(3.dp)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.5f),MaterialTheme.shapes.small))
                    }
                }
                if(expanded && !(rail && compact) && !inPlace) state.edgeNotice?.let { notice ->
                    Text(notice,modifier=Modifier.padding(horizontal=12.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium,maxLines=1)
                }
                PlaybackProblem(state)
                if(category!=null && !rail) Box(Modifier.fillMaxWidth().height(workspaceHeight).testTag("music-dock-shelf")) {
                    CompositionLocalProvider(LocalMusicCategoryRail provides false) {MusicCategoryBar(state,position,pages)}
                    if(inPlace) DockNotice(state)
                }
                if(Recording.loading && !inPlace) Row(Modifier.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(15.dp),strokeWidth=2.dp)
                    Text("Opening recording…",Modifier.weight(1f).padding(start=8.dp),style=MaterialTheme.typography.labelSmall)
                    TextButton(onClick={Recording.end(state)}) {Text("Cancel playback")}
                }
                if(essentials && expanded && categoryCompact) Row(Modifier.fillMaxWidth().then(if(compact)Modifier.height(ESSENTIALS_HEIGHT) else Modifier).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
                    DockAction(Icons.Default.MusicNote,"Music","Return to music workspace") {Perform.run(PerformAction.FULLSCREEN)}
                    DockAction(Icons.Default.GridView,"${state.pageShown.first+1} / ${state.pageShown.second}","Pages. Page ${state.pageShown.first+1} of ${state.pageShown.second}") {state.expandMusicCategory(ShelfWidget.PAGES)}
                    state.partShown()?.let { part -> DockAction(Icons.Default.LibraryMusic,shortPart(part),"Part: "+partName(part)) {state.expandMusicCategory(ShelfWidget.PARTS)} }
                    DockAction(Icons.Default.Timer,"${SharedMetronome.bpm.toInt()}","Metronome settings") {state.metronomeOpen=true}
                    DockAction(Icons.Default.PlayArrow,"Click","Start or pause metronome",active=SharedMetronome.running) {Click.toggle(state)}
                    DockAction(Icons.Default.GraphicEq,"Tuner") {state.tunerOpen=!state.tunerOpen}
                    DockAction(Icons.Default.LibraryMusic,"Audio","Choose recording") {state.audioOpen=true}
                    DockAction(Icons.Default.Devices,"Devices") {state.companionOpen=true}
                }
                if(compact) {
                    if(!rail && widgets.isNotEmpty()) {
                        Box(Modifier.fillMaxWidth().height(workspaceHeight).testTag("music-dock-shelf")) {
                            ReaderShortcuts(state,widgets,false,position)
                            DockNotice(state)
                        }
                    }
                } else {
                    val shelfScroll=rememberScrollState()
                    val scope=rememberCoroutineScope()
                    var selectedWidget by remember(widgets) {mutableStateOf(widgets.firstOrNull())}
                    var selectingWidget by remember {mutableStateOf(false)}
                    val cellWidth=if(viewportWidth>=1000.dp)maxOf(236.dp,viewportWidth/widgets.size.coerceAtLeast(1))else 236.dp
                    val tabs=widgets.size>1 && viewportWidth<cellWidth*widgets.size
                    LaunchedEffect(shelfScroll.isScrollInProgress) {
                        if(!shelfScroll.isScrollInProgress && !selectingWidget && shelfScroll.maxValue>0 && widgets.isNotEmpty()) {
                            val index=(shelfScroll.value.toFloat()/shelfScroll.maxValue*(widgets.lastIndex)).toInt().coerceIn(widgets.indices)
                            selectedWidget=widgets[index]
                        }
                    }
                    // Detailed controls can overflow the available width. Tabs make
                    // horizontally offscreen categories reachable without guessing a swipe.
                    if(!rail && widgets.isNotEmpty()) Column(Modifier.fillMaxWidth().height(workspaceHeight).testTag("music-dock-shelf")) {
                    if(tabs) Row(Modifier.fillMaxWidth().height(44.dp).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
                        val stride=with(density){(cellWidth+1.dp).toPx()}
                        widgets.forEachIndexed { index,widget ->
                            val offset=stride*index
                            val selected=widget==selectedWidget
                            Text(widget.label,Modifier.widthIn(min=84.dp).fillMaxHeight()
                                .semantics {this.selected=selected;contentDescription="${widget.label} quick tab"}
                                .background(if(selected && widget!=ShelfWidget.SETTINGS)widgetColor(widget).copy(alpha=.13f)else MaterialTheme.colorScheme.surface)
                                .clickable {scope.launch{
                                    selectingWidget=true;selectedWidget=widget
                                    // A tab is a direct navigation command: move its workspace in the
                                    // same turn so the highlight can never outrun the controls.
                                    shelfScroll.scrollTo(offset.toInt().coerceAtMost(shelfScroll.maxValue))
                                    selectedWidget=widget;selectingWidget=false
                                }}.padding(top=13.dp),
                                textAlign=androidx.compose.ui.text.style.TextAlign.Center,color=widgetColor(widget),style=MaterialTheme.typography.labelSmall)
                        }
                    }
                    val widgetHeight=workspaceHeight-(if(tabs)44.dp else 0.dp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(shelfScroll)) {
                        widgets.forEach { widget ->
                            Box(Modifier.width(cellWidth).height(widgetHeight)) {
                                CompositionLocalProvider(LocalDockDense provides (widgetHeight<132.dp)) { MusicDockWidget(state,widget,position,controllers,goTo) }
                            }
                            VerticalDivider(Modifier.height(widgetHeight).padding(vertical=8.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.4f))
                        }
                    }
                    }
                }
                if(expanded && !rail && (categoryCompact || inPlace) && (state.companion.leading || state.companion.following!=null)) SessionQuickActions(state,quick=true)
                if(showLiveStatus && !(rail && compact)) {
                    // Reading shows its progress text in both modes: automation must stay visible.
                    if(compact && Transcriber.busy==null) ActiveTools(state,position) else MusicLiveStatus(state,position)
                }
                if(!expanded && showLiveStatus) state.edgeNotice?.let { Text(it,style=MaterialTheme.typography.labelSmall) }
                if(!expanded && !showLiveStatus) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={state.stripCollapsed=false}) {Icon(Icons.Default.UnfoldMore,"Show buttons")}
                    Text(state.edgeNotice ?: "Page ${state.pageShown.first+1} of ${state.pageShown.second}",Modifier.weight(1f),style=MaterialTheme.typography.labelSmall)
                }
            }
        }
        if(!visible && !ScoreTools.checking && !state.homeInFront) IconButton(onClick={state.stripCollapsed=false},modifier=Modifier.align(Alignment.BottomEnd)) {Icon(Icons.Default.UnfoldMore,"Show buttons")}
    }
    if(state.arrangingShelf) DockWorkspaceEditor(state) {state.arrangingShelf=false}
    if(state.scorePanelOpen && (state.homeInFront || ScoreTools.checking)) ScoreToolsPanel(state) {state.scorePanelOpen=false}
}

/** The cramped row's height, kept by whatever opens in its place. */
private val ESSENTIALS_HEIGHT=52.dp

/** A word for a moment - "End of the set" - on the dock's own top edge, where nothing has to move for it. */
@Composable private fun BoxScope.DockNotice(state:SheetsState) {
    val notice=state.edgeNotice ?: return
    Surface(Modifier.align(Alignment.TopCenter),color=MaterialTheme.colorScheme.inverseSurface,shape=MaterialTheme.shapes.small) {
        Text(notice,Modifier.padding(horizontal=8.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.inverseOnSurface,maxLines=1,
            overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable private fun MusicLiveStatus(state:SheetsState,position:Long) {
    var readingProgress by remember { mutableStateOf(0f) }
    LaunchedEffect(Transcriber.busy!=null) {
        while(Transcriber.busy!=null) {readingProgress=Transcriber.smoothProgress() ?: 0f;delay(150)}
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.primary.copy(alpha=.045f)),verticalAlignment=Alignment.CenterVertically) {
        if(state.stripCollapsed) IconButton(onClick={state.stripCollapsed=false}) {Icon(Icons.Default.UnfoldMore,"Show buttons")}
        Transcriber.busy?.let { reading ->
            Column(Modifier.width(190.dp).padding(horizontal=10.dp,vertical=6.dp)) {
                Text(reading,style=MaterialTheme.typography.labelSmall,maxLines=1)
                LinearProgressIndicator(progress={readingProgress},modifier=Modifier.fillMaxWidth().padding(top=3.dp).height(3.dp))
            }
            TextButton(onClick={Transcriber.stopAsked=true},enabled=!Transcriber.stopAsked) {Text(if(Transcriber.stopAsked)"Stopping…"else"Stop reading")}
        }
        if(Click.counting>0) {
            Text("Count in",Modifier.padding(horizontal=8.dp),style=MaterialTheme.typography.labelMedium)
            repeat((SharedMetronome.engine?.settings?.beatsPerBar ?:4).coerceIn(1,12)) {beat ->
                Surface(color=if(SharedMetronome.beat==beat)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    shape=MaterialTheme.shapes.small,modifier=Modifier.padding(2.dp).size(28.dp)) {
                    Box(contentAlignment=Alignment.Center) {Text("${beat+1}",style=MaterialTheme.typography.labelMedium)}
                }
            }
            IconButton(onClick={Recording.pause(state);Click.stop(state)}) {Icon(Icons.Default.Close,"Cancel count-in")}
        }
        if(Recording.session) {
            if(!state.shelf.compact) IconButton(onClick={Recording.replay(state)}) {Icon(Icons.Default.Replay,"From the start again",Modifier.size(18.dp))}
            IconButton(onClick={Recording.playPause(state)}) {Icon(if(Recording.playing)Icons.Default.Pause else Icons.Default.PlayArrow,"Pause or resume active recording",Modifier.size(20.dp))}
            Column(Modifier.widthIn(min=110.dp,max=210.dp).clickable {state.expandMusicCategory(ShelfWidget.RECORDING)}.padding(vertical=4.dp)) {
                Text(Recording.interruption ?: if(Recording.playing)"Playing recording"else"Recording paused",style=MaterialTheme.typography.labelMedium)
                Text("${dockClock(position)} / ${dockClock(Recording.player?.durationMs ?:0)}",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(!state.shelf.compact) {
                IconButton(onClick={Recording.skip(-5.0)},modifier=Modifier.testTag("recording-live-back")) {Icon(Icons.Default.FastRewind,"Recording back five seconds",Modifier.size(18.dp))}
                IconButton(onClick={Recording.skip(5.0)}) {Icon(Icons.Default.FastForward,"Recording forward five seconds",Modifier.size(18.dp))}
            }
            IconButton(onClick={Recording.end(state)}) {Icon(Icons.Default.Stop,"Stop recording playback",Modifier.size(18.dp))}
            PlayAlong.hint?.let {TextButton(onClick={PlayAlong.toggle(state)}) {Text(it,style=MaterialTheme.typography.labelSmall)}}
        }
        if(SharedMetronome.running && Click.counting==0) {
            IconButton(onClick={Click.stop(state)}) {Icon(Icons.Default.Stop,"Stop active metronome",Modifier.size(18.dp))}
            TextButton(onClick={state.expandMusicCategory(ShelfWidget.TIMING)}) {Text("${SharedMetronome.bpm.toInt()} BPM")}
        }
        if(SelfRecorder.recording) TextButton(onClick={SelfRecorder.stop(state)}) {Text("Stop recording · ${SelfRecorder.seconds}s",color=MaterialTheme.colorScheme.error)}
        if(ScoreTools.barNow()!=null) {
            IconButton(onClick={if(ScoreTools.playing!=null)ScoreTools.pause(state)else ScoreTools.resume(state)}) {Icon(if(ScoreTools.playing!=null)Icons.Default.Pause else Icons.Default.PlayArrow,"Pause or resume notes",Modifier.size(18.dp))}
            Column(Modifier.width(110.dp).clickable { state.expandMusicCategory(ShelfWidget.PLAYBACK) }.padding(vertical=4.dp)) {
                Text("${if(ScoreTools.playing!=null)"Playing"else"Paused"} · bar ${ScoreTools.visibleBar(state)}",style=MaterialTheme.typography.labelSmall)
                LinearProgressIndicator(progress={ScoreTools.playbackProgress},modifier=Modifier.fillMaxWidth().height(3.dp))
            }
            if(!state.shelf.compact) {
            IconButton(onClick={ScoreTools.stepBars(state,-1)}) {Icon(Icons.Default.SkipPrevious,"Back a bar",Modifier.size(18.dp))}
            IconButton(onClick={ScoreTools.stepBars(state,1)}) {Icon(Icons.Default.SkipNext,"On a bar",Modifier.size(18.dp))}
            TextButton(onClick={ScoreTools.nudgeTempo(state,-4)}) {Text("− BPM",style=MaterialTheme.typography.labelSmall)}
            TextButton(onClick={ScoreTools.nudgeTempo(state,4)}) {Text("+ BPM",style=MaterialTheme.typography.labelSmall)}
            }
            IconButton(onClick={ScoreTools.stop(state)}) {Icon(Icons.Default.Stop,"Stop notes",Modifier.size(18.dp))}
        }
        if(Listener.active) {
            ListenGauge(state)
            TextButton(onClick={Listener.stop(state)}) {Text("Stop following")}
        }
    }
}

@Composable private fun DockWorkspaceEditor(state:SheetsState,close:()->Unit) {
    SheetDialog("Arrange workspace",onDismiss=close,chromeInScroll=true,buttons={TextButton(onClick={state.shelf.reset();state.shelf.chooseView(MusicDockView.AUTO)}) {Text("Reset")};TextButton(onClick=close){Text("Done")}}) {
        Column {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Compact controls",Modifier.weight(1f))
                Switch(state.shelf.compact,state.shelf::useCompact)
            }
            Text("View",style=MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                MusicDockView.entries.forEach {view ->FilterChip(selected=state.shelf.view==view,onClick={state.shelf.chooseView(view)},label={Text(view.label)})}
            }
            Text("Auto chooses the layout that leaves the music larger.",style=MaterialTheme.typography.bodySmall)
            Text("Rail side",style=MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                StudioRailSide.entries.forEach {side->FilterChip(selected=state.shelf.railSide==side,onClick={state.shelf.chooseRailSide(side)},label={Text(side.label)})}
            }
            val editable=state.shelf.order.filterNot {it==ShelfWidget.SETTINGS}
            editable.forEachIndexed {index,widget ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(widget !in state.shelf.hidden,{state.shelf.show(widget,it)})
                    Text(widget.label,Modifier.weight(1f),color=widgetColor(widget))
                    IconButton(onClick={state.shelf.move(widget,-1)},enabled=index>0){Icon(Icons.Default.ArrowUpward,"Move ${widget.label} earlier")}
                    IconButton(onClick={state.shelf.move(widget,1)},enabled=index<editable.lastIndex){Icon(Icons.Default.ArrowDownward,"Move ${widget.label} later")}
                }
            }
            Text("Settings always stays at the end.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Playback and page controls stay available independently of widget order.",style=MaterialTheme.typography.bodySmall)
        }
    }
}
