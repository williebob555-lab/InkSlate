package com.inksheets.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inksheets.core.AudioTrack
import com.inksheets.core.ConnectionStatus
import com.inksheets.core.Instruments
import com.inksheets.core.Metronome
import com.inksheets.core.Part
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/*
 * The compact dock's categories, each in the row the dock already has. Opening one replaces what
 * is in the dock and never the dock's own edge, so the music neither moves nor shrinks; only a
 * full editor (a page of settings, a form) asks for more room.
 */

/** The smallest a control in the dock is, whatever has to go under More to keep it so. */
internal val DOCK_TOUCH=48.dp

/** A part's name as it is printed over a stave - "Euph.", "Tbn. 2" - where the whole one will not fit. */
internal fun shortPart(p:Part):String {
    val id=p.instrument ?: return partName(p)
    val short=when(id) {
        "piccolo"->"Picc.";"flute"->"Fl.";"oboe"->"Ob.";"english-horn"->"E.H.";"bassoon"->"Bsn.";"clarinet"->"Cl."
        "alto-clarinet"->"A. Cl.";"bass-clarinet"->"B. Cl.";"contra-clarinet"->"Cb. Cl.";"soprano-sax"->"S. Sx.";"alto-sax"->"A. Sx."
        "tenor-sax"->"T. Sx.";"bari-sax"->"B. Sx.";"trumpet"->"Tpt.";"horn"->"Hn.";"mellophone"->"Mello.";"trombone"->"Tbn."
        "bass-trombone"->"B. Tbn.";"baritone-tc","baritone-bc"->"Bar.";"euphonium-tc","euphonium"->"Euph.";"tuba"->"Tuba"
        "string-bass"->"Str. B.";"bass-guitar"->"Bass";"piano"->"Pno.";"guitar"->"Gtr.";"violin"->"Vln.";"viola"->"Vla.";"cello"->"Vc."
        "percussion"->"Perc.";"drumline","drums"->"Drums";"vocals"->"Vox";"steel-pan"->"Pan";"score"->"Score"
        else -> (Instruments.byId[id]?.name ?: id).let { if(it.length<=6) it else it.take(5).trim()+"." }
    }
    return if(p.chair!=null) "$short ${p.chair}" else short
}

/** [title] in two lines as near the same length as its words allow. */
private fun twoLineBreak(title:String):String {
    val at=title.indices.filter { title[it]==' ' }.minByOrNull { kotlin.math.abs(title.length-2*it) } ?: return title
    return title.substring(0,at)+"\n"+title.substring(at+1)
}

/** One control of the dock. A label that cannot fit is left to the accessible name, never cut to a stump. */
@Composable
internal fun DockTile(tool:Shortcut,width:Dp,modifier:Modifier=Modifier,twoLines:Boolean=false) {
    val measurer=rememberTextMeasurer()
    val normal=MaterialTheme.typography.labelMedium
    // Some systems' letters are a good deal wider: a name a little smaller there, before no name at all.
    val close=normal.copy(fontSize=normal.fontSize*.84f,letterSpacing=0.sp)
    val density=androidx.compose.ui.platform.LocalDensity.current
    fun label(style:androidx.compose.ui.text.TextStyle):String? {
        fun fits(text:String)=with(density) { measurer.measure(text,style,maxLines=1).size.width.toDp() }<=width-4.dp
        return when {
            fits(tool.title) -> tool.title
            // "Review recognition", one word over the other, rather than half of either.
            twoLines && tool.detail==null && tool.progress==null && ' ' in tool.title && twoLineBreak(tool.title).split('\n').all { fits(it) } -> twoLineBreak(tool.title)
            tool.short!=null && fits(tool.short) -> tool.short
            // A name too long for any of these: what the button is, rather than a picture alone.
            tool.plain!=null && fits(tool.plain) -> tool.plain
            else -> null
        }
    }
    val inNormal=label(normal)
    val label=inNormal ?: label(close)
    val style=if(inNormal!=null || label==null)normal else close
    val small=MaterialTheme.typography.labelSmall
    fun detailFits(text:String)=with(density) { measurer.measure(text,small,maxLines=1).size.width.toDp() }<=width-4.dp
    val spoken=tool.description ?: tool.title
    Surface(onClick=tool.action,enabled=tool.enabled,shape=MaterialTheme.shapes.small,
        modifier=modifier.width(width).semantics { if(tool.active) selected=true },
        contentColor=(tool.tint ?: MaterialTheme.colorScheme.onSurface).copy(alpha=if(tool.enabled)1f else .38f),
        color=when {
            tool.tint!=null && tool.active -> tool.tint.copy(alpha=.16f)
            tool.active -> MaterialTheme.colorScheme.primaryContainer
            else -> Color.Transparent
        }) {
        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            if(tool.glyph!=null) Text(tool.glyph,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=1,
                modifier=Modifier.semantics { contentDescription=spoken })
            else Icon(tool.icon,spoken,Modifier.size(if(label==null)24.dp else 20.dp))
            if(label!=null) Text(label,style=if('\n' in label)style.copy(lineHeight=14.sp) else style,maxLines=if('\n' in label)2 else 1,textAlign=TextAlign.Center)
            tool.detail?.takeIf { detailFits(it) }?.let { Text(it,style=MaterialTheme.typography.labelSmall,maxLines=1,
                color=MaterialTheme.colorScheme.onSurfaceVariant) }
            tool.progress?.let { at ->
                var shown by remember { mutableFloatStateOf(at()) }
                // Only what is running has to be asked again and again.
                LaunchedEffect(tool.title,tool.active) { while(tool.active) { shown=at();delay(200) } }
                val now=if(tool.active)shown else at()
                LinearProgressIndicator(progress={now.coerceIn(0f,1f)},color=tool.tint ?: MaterialTheme.colorScheme.primary,
                    modifier=Modifier.padding(horizontal=6.dp,vertical=2.dp).fillMaxWidth().height(3.dp))
            }
        }
    }
}

/** A row that scrolls sideways under a finger, a wheel or the keyboard, saying at its end that there is more. */
@Composable
internal fun DockScrollRow(modifier:Modifier=Modifier,content:@Composable RowScope.()->Unit) {
    val scroll=rememberScrollState()
    val scope=rememberCoroutineScope()
    Row(modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
            awaitPointerEventScope {
                while(true) {
                    val event=awaitPointerEvent()
                    if(event.type!=PointerEventType.Scroll || scroll.maxValue==0) continue
                    val by=event.changes.first().scrollDelta
                    if(by.y!=0f) { event.changes.forEach { it.consume() };scope.launch { scroll.scrollTo((scroll.value+by.y*48.dp.toPx()).toInt()) } }
                }
            }
        }.horizontalScroll(scroll).testTag("dock-scroll"),verticalAlignment=Alignment.CenterVertically,content=content)
        if(scroll.maxValue>0) {
            val on=scroll.value<scroll.maxValue
            Box(Modifier.width(36.dp).fillMaxHeight().clickable(onClickLabel=if(on)"Show more tools" else "Back to the first tools") {
                scope.launch { scroll.animateScrollTo(if(on)(scroll.value+scroll.viewportSize*4/5).coerceAtMost(scroll.maxValue) else 0) }
            },contentAlignment=Alignment.Center) {
                Icon(if(on)Icons.Default.ChevronRight else Icons.Default.ChevronLeft,if(on)"More tools to the right" else "Back to the first tools")
            }
        }
    }
}

/**
 * [lead] - a category's own controls, the ones worth more than a tile - and its other [tools]:
 * side by side in the shelf, one over the other in the rail.
 */
@Composable
internal fun CategoryTools(tools:List<Shortcut>,tint:Color=MaterialTheme.colorScheme.onSurfaceVariant,lead:(@Composable ()->Unit)?=null) {
    if(LocalMusicCategoryRail.current) Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
        lead?.invoke()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { GroupedTools(tools,tint) }
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        val tile=dockTileWidth()
        val height=maxHeight
        DockScrollRow {
            lead?.invoke()
            // A long name written out over two lines needs a little more than the rest.
            @Composable fun RowScope.tiles(some:List<Shortcut>,tall:Dp) = some.forEach { DockTile(it,if(it.title.length>14)tile*1.2f else tile,Modifier.height(tall),twoLines=true) }
            val groups=tools.groupBy { it.group }
            // The row while annotating is too low for names over the groups: a line between them still tells them apart.
            if(groups.size<2) tiles(tools,height) else groups.entries.forEachIndexed { i,(group,own) ->
                if(i>0 || lead!=null) VerticalDivider(Modifier.height(height*.7f).padding(horizontal=3.dp),color=MaterialTheme.colorScheme.outlineVariant)
                if(height<64.dp || group==null) Row { tiles(own,height) } else Column(Modifier.height(height)) {
                    Text(group,Modifier.padding(start=6.dp).semantics { heading() },style=MaterialTheme.typography.labelSmall.copy(lineHeight=13.sp),color=tint,maxLines=1)
                    Row(Modifier.weight(1f)) { own.forEach { DockTile(it,if(it.title.length>14)tile*1.2f else tile,Modifier.fillMaxHeight(),twoLines=androidx.compose.ui.platform.LocalDensity.current.fontScale<1.15f) } }
                }
            }
        }
    }
}

/** A tile's width: room for its label at the size of text this device uses. */
@Composable internal fun dockTileWidth():Dp=(72*androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f,1.6f)).dp

/** The round button that starts and stops something: there is one of these in a strip, and it is always the same shape. */
@Composable
internal fun TransportButton(icon:ImageVector,name:String,enabled:Boolean=true,running:Boolean=false,tint:Color,onClick:()->Unit) {
    FilledIconButton(onClick=onClick,enabled=enabled,modifier=Modifier.padding(horizontal=4.dp).size(48.dp),
        colors=IconButtonDefaults.filledIconButtonColors(containerColor=if(running)tint else tint.copy(alpha=.18f),
            contentColor=if(running)Color.White else MaterialTheme.colorScheme.onSurface)) { Icon(icon,name) }
}

/** The compact category, in the dock's own row or the rail's own column. */
@Composable
internal fun CompactCategory(state:SheetsState,category:ShelfWidget,position:Long) {
    when(category) {
        ShelfWidget.PAGES -> RehearsalTools(state)
        ShelfWidget.PARTS -> PartsStrip(state)
        ShelfWidget.PLAYBACK -> PlaybackCategory(state) {}
        ShelfWidget.TIMING -> if(state.musicCategoryPage=="tuner") {
            if(LocalMusicCategoryRail.current) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { TunerBody(state) } else TunerBody(state,strip=true)
        } else TempoStrip(state)
        ShelfWidget.RECORDING -> RecordingCategory(state) {state.expandedMusicCategory=null}
        ShelfWidget.SCORE -> ScoreToolsPanel(state) {}
        ShelfWidget.ANNOTATION -> AnnotationCategory(state)
        ShelfWidget.DEVICES -> ConnectionTiles(state)
        ShelfWidget.SESSION -> GroupStrip(state)
        ShelfWidget.SETTINGS -> SettingsStrip(state)
    }
}

/** Pages: where this is in the part, turned from here, then everything else about pages. */
@Composable internal fun PagesTools(state:SheetsState,tools:List<Shortcut>) {
    val (page,count)=state.pageShown
    CategoryTools(tools,widgetColor(ShelfWidget.PAGES)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton({Perform.run(PerformAction.PREVIOUS_PAGE)},Modifier.size(48.dp)) {Icon(Icons.AutoMirrored.Filled.NavigateBefore,"Previous page")}
            Column(Modifier.widthIn(min=64.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Text("${page+1} / $count",style=MaterialTheme.typography.titleMedium,maxLines=1)
                LinearProgressIndicator(progress={if(count>0)(page+1f)/count else 0f},color=widgetColor(ShelfWidget.PAGES),modifier=Modifier.width(56.dp).height(3.dp))
            }
            IconButton({Perform.run(PerformAction.NEXT_PAGE)},Modifier.size(48.dp)) {Icon(Icons.AutoMirrored.Filled.NavigateNext,"Next page")}
        }
    }
}

/** Every part of the song, one tap each; the menu beside them has the choices for all songs. */
@Composable private fun PartsStrip(state:SheetsState) {
    val song=state.current ?: return
    val shown=state.partShown()
    val names=remember(song.parts) { song.parts.map { partName(it) } }
    val menu:@Composable ()->Unit={
        Box { TextButton(onClick={state.partPicker=true},modifier=Modifier.heightIn(min=48.dp)) {Icon(Icons.Default.SwapHoriz,null,Modifier.size(18.dp));Text("Part options",Modifier.padding(start=4.dp),maxLines=1)}
            PartMenu(state,song,shown,state.partPicker){state.partPicker=false} }
    }
    val chips:@Composable ()->Unit={
        song.parts.forEachIndexed { i,p ->
            val name=names[i]+if(names.count { it==names[i] }>1)" · "+p.file.substringAfterLast('/').substringBeforeLast('.') else ""
            FilterChip(selected=p.id==shown?.id,onClick={if(p.id!=shown?.id)state.switchThisSong(p)},modifier=Modifier.heightIn(min=48.dp).widthIn(max=220.dp),
                label={Text(name,maxLines=2,overflow=TextOverflow.Ellipsis)},
                leadingIcon=if(p.id==shown?.id){{Icon(Icons.Default.Check,"Part shown now",Modifier.size(16.dp))}}else null)
        }
    }
    if(LocalMusicCategoryRail.current) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=8.dp)) { menu();chips() }
    else DockScrollRow { Row(Modifier.padding(horizontal=6.dp),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) { chips();menu() } }
}

/** The tempo as a number to read across a stand, its beats under it, and the click beside it. */
@Composable private fun TempoStrip(state:SheetsState) {
    val taps=remember { mutableListOf<Long>() }
    val running=SharedMetronome.running
    val bpm=SharedMetronome.bpm
    val tint=widgetColor(ShelfWidget.TIMING)
    CategoryTools(listOf(
        Shortcut("Tap",Icons.Default.TouchApp,description="Tap tempo") {
            taps+=System.currentTimeMillis()
            if(taps.size>12) taps.removeAt(0)
            Metronome.tapTempo(taps)?.let {Click.setBpm(state,it)}
        },
        Shortcut("Count in",Icons.Default.Timer){Click.countOff(state)},
        Shortcut("Tuner",Icons.Default.GraphicEq){state.musicCategoryPage="tuner"},
        Shortcut("Settings",Icons.Default.Tune,description="Metronome settings"){state.musicCategoryPage="tempo"}
    )) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            TransportButton(if(running)Icons.Default.Stop else Icons.Default.PlayArrow,if(running)"Stop metronome" else "Start metronome",running=running,tint=tint) {Click.toggle(state)}
            IconButton({Click.setBpm(state,bpm-1)},Modifier.size(48.dp)) {Icon(Icons.Default.Remove,"Slower by one")}
            Column(Modifier.widthIn(min=56.dp).heightIn(min=48.dp).clickable(onClickLabel="Metronome settings") {state.musicCategoryPage="tempo"}
                .semantics { contentDescription="${bpm.toInt()} BPM" },horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Text("${bpm.toInt()}",style=MaterialTheme.typography.headlineSmall,color=tint,maxLines=1)
                Beats(tint)
            }
            IconButton({Click.setBpm(state,bpm+1)},Modifier.size(48.dp)) {Icon(Icons.Default.Add,"Faster by one")}
        }
    }
}

/** The beat, as the click counts it. */
@Composable internal fun Beats(tint:Color) {
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
        repeat((SharedMetronome.engine?.settings?.beatsPerBar ?: 4).coerceIn(1,8)) { beat ->
            val lit=SharedMetronome.running && SharedMetronome.beat==beat
            Box(Modifier.size(6.dp).background(if(lit)tint else MaterialTheme.colorScheme.outlineVariant,CircleShape))
        }
    }
}

/** What this stand is connected to: each device by name, with its part in things and whether it is there. */
internal class Peer(val name:String,val role:String,val status:String,val good:Boolean,val icon:ImageVector)

internal fun peers(state:SheetsState):List<Peer> {
    val group=state.companion
    fun word(s:ConnectionStatus)=when(s) { ConnectionStatus.CONNECTED->"Connected";ConnectionStatus.RECONNECTING->"Reconnecting";else->"Disconnected" }
    return buildList {
        if(group.leading) {
            add(Peer("This stand","Leading",if(group.followers==0)"No followers yet" else "${group.followers} connected",group.followers>0,Icons.Default.Campaign))
            group.connectedDevices.forEach { add(Peer(it.name,"Follower",word(it.status),it.status==ConnectionStatus.CONNECTED,Icons.Default.TabletAndroid)) }
        }
        group.following?.let { add(Peer(it,"Leader",if(group.connected)"Connected" else "Disconnected, retrying",group.connected,Icons.Default.TabletAndroid)) }
        state.remote.connectedDevices.forEach { add(Peer(it.name,"Remote",word(it.status),it.status==ConnectionStatus.CONNECTED,Icons.Default.SettingsRemote)) }
        state.controllers.devices.forEach { add(Peer(it,"Pedal","Connected",true,Icons.Default.Gamepad)) }
        state.watch.watches.forEach { add(Peer(it,"Watch","Connected",true,Icons.Default.Watch)) }
    }
}

@Composable internal fun PeerCard(peer:Peer,modifier:Modifier=Modifier) {
    val tint=if(peer.good)widgetColor(ShelfWidget.DEVICES) else MaterialTheme.colorScheme.tertiary
    Row(modifier.padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(peer.icon,null,Modifier.size(22.dp),tint=tint)
        Column(Modifier.padding(start=6.dp)) {
            Text(peer.name,style=MaterialTheme.typography.labelLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Icon(if(peer.good)Icons.Default.CheckCircle else Icons.Default.LinkOff,null,Modifier.size(12.dp),tint=tint)
                Text("${peer.role} · ${peer.status}",Modifier.padding(start=3.dp),style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable private fun GroupStrip(state:SheetsState) {
    val group=state.companion
    val tools=buildList {
        if(group.leading) {
            add(Shortcut("Message",Icons.Default.Campaign,description="Message the group"){state.groupMessageOpen=true})
            add(Shortcut("Marks",Icons.Default.Edit,group.shareInk,if(group.shareInk)"Stop sharing marks" else "Share marks"){group.shareInk=!group.shareInk})
        } else add(Shortcut("Return",Icons.Default.MyLocation,description="Return to leader",enabled=group.offLeader){group.goToLeader()})
        // The very page the Connections tiles open: one place looks after a session.
        add(Shortcut("Options",Icons.Default.Tune,description="Group options"){state.musicCategoryPage=ConnectionPage.ofGroup(state).id})
    }
    val here=peers(state)
    CategoryTools(tools) {
        if(LocalMusicCategoryRail.current) Column(Modifier.fillMaxWidth().heightIn(max=140.dp).verticalScroll(rememberScrollState())) {
            here.forEach { PeerCard(it,Modifier.fillMaxWidth().padding(vertical=4.dp)) }
        } else here.forEach { PeerCard(it,Modifier.widthIn(max=200.dp)) }
    }
}

@Composable private fun SettingsStrip(state:SheetsState) {
    var more by remember {mutableStateOf(false)}
    CategoryTools(listOf(
        Shortcut("Options",Icons.Default.Settings,description="More reader actions"){more=true},
        Shortcut("Arrange",Icons.Default.Tune,description="Arrange workspace"){state.arrangingShelf=true},
        Shortcut("Detailed",Icons.Default.Dashboard,description="Show detailed controls"){state.expandedMusicCategory=null;state.shelf.useCompact(false)},
        Shortcut("Hide",Icons.Default.UnfoldLess,description="Fold reader controls"){state.stripCollapsed=true},
    )) { Box { ReaderActionsMenu(state,more){more=false} } }
}

/**
 * What is going on now, as controls of the dock itself: the button that pauses or stops each, how
 * far along it is, and where. The first is the one a player reaches for.
 */
@Composable
internal fun activeShortcuts(state:SheetsState,position:Long):List<Shortcut> {
    val error=MaterialTheme.colorScheme.error
    return buildList {
        if(SelfRecorder.recording) add(Shortcut("Stop",Icons.Default.Stop,true,"Stop recording",tint=error,detail="Rec ${dockClock(SelfRecorder.seconds*1000L)}"){SelfRecorder.stop(state)})
        if(Click.counting>0) add(Shortcut("Cancel",Icons.Default.Close,true,"Cancel count-in",tint=widgetColor(ShelfWidget.TIMING),detail="Count ${Click.counting}"){Recording.pause(state);Click.stop(state)})
        if(Recording.loading) add(Shortcut("Cancel",Icons.Default.Close,true,"Cancel opening recording",tint=widgetColor(ShelfWidget.RECORDING),detail="Opening…"){Recording.end(state)})
        if(Recording.session) add(Shortcut(if(Recording.playing)"Pause" else "Resume",if(Recording.playing)Icons.Default.Pause else Icons.Default.PlayArrow,true,
            "Pause or resume active recording",tint=widgetColor(ShelfWidget.RECORDING),detail=dockClock(position),
            progress={Recording.player?.let { p -> if(p.durationMs>0)p.positionMs.toFloat()/p.durationMs else 0f } ?: 0f}){Recording.playPause(state)})
        if(ScoreTools.barNow()!=null) {
            val playing=ScoreTools.playing!=null
            add(Shortcut(if(playing)"Pause" else "Resume",if(playing)Icons.Default.Pause else Icons.Default.PlayArrow,true,
                "Pause or resume notes",tint=widgetColor(ShelfWidget.PLAYBACK),detail="Bar ${ScoreTools.visibleBar(state) ?: ""}",
                progress={ScoreTools.playbackProgress}){if(playing)ScoreTools.pause(state) else ScoreTools.resume(state)})
        }
        if(SharedMetronome.running && Click.counting==0) add(Shortcut("Stop",Icons.Default.Stop,true,"Stop active metronome",
            tint=widgetColor(ShelfWidget.TIMING),detail="${SharedMetronome.bpm.toInt()} BPM"){Click.stop(state)})
        if(Listener.active) {
            val at=Listener.follow
            add(Shortcut("Stop",Icons.Default.Hearing,true,"Stop following. "+ListeningStatus.of(at,Ears.deaf).title,
                tint=if(ListeningStatus.of(at,Ears.deaf).warning)MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                detail=if(Ears.deaf)"No sound" else if(at!=null && at.found && !at.suspect)"Page ${at.page+1}" else "Searching"){Listener.stop(state)})
        }
        if(Transcriber.busy!=null) add(Shortcut(if(Transcriber.stopAsked)"Stopping" else "Stop",Icons.Default.Stop,true,"Stop reading. ${Transcriber.busy}",
            enabled=!Transcriber.stopAsked,tint=widgetColor(ShelfWidget.SCORE),detail="Reading",
            progress={Transcriber.smoothProgress() ?: 0f}){Transcriber.stopAsked=true})
    }
}

/** Beside the active controls where there is room, and first under More where there is not. */
internal fun activeExtras(state:SheetsState):List<Shortcut> = buildList {
    if(Recording.session) add(Shortcut("Stop audio",Icons.Default.StopCircle,description="Stop recording playback",tint=widgetColor(ShelfWidget.RECORDING)){Recording.end(state)})
    if(ScoreTools.barNow()!=null) {
        add(Shortcut("Stop notes",Icons.Default.StopCircle,tint=widgetColor(ShelfWidget.PLAYBACK)){ScoreTools.stop(state)})
        add(Shortcut("Back a bar",Icons.Default.FastRewind,tint=widgetColor(ShelfWidget.PLAYBACK)){ScoreTools.stepBars(state,-1)})
        add(Shortcut("On a bar",Icons.Default.FastForward,tint=widgetColor(ShelfWidget.PLAYBACK)){ScoreTools.stepBars(state,1)})
    }
}

/** Play from here without opening anything: the notes read off the page, else the song's recording. */
internal fun directPlay(state:SheetsState):Shortcut {
    val notes=ScoreTools.scoreHere(state)?.hasRead(state.pageShown.first)==true
    val track=state.current?.audio?.firstOrNull()
    return Shortcut("Play",Icons.Default.PlayArrow,description=if(notes)"Play the notes from here" else if(track!=null)"Play the recording" else "Play",
        tint=widgetColor(if(notes || track==null)ShelfWidget.PLAYBACK else ShelfWidget.RECORDING),detail=if(notes)"Notes" else if(track!=null)"Recording" else null) {
        when {
            notes -> ScoreTools.playSelected(state)
            track!=null -> Recording.toggle(state)
            else -> state.expandMusicCategory(ShelfWidget.PLAYBACK)
        }
    }
}
