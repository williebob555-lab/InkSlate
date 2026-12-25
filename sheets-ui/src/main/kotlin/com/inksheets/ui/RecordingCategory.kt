package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inksheets.core.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

/** Performance controls first; library and detailed settings replace this same dock page. */
@Composable internal fun RecordingCategory(state:SheetsState,close:()->Unit) {
    val song=state.current ?: return
    state.version
    val tracks=state.library?.song(song.id)?.audio ?: song.audio
    val track=tracks.firstOrNull {it.file==Recording.loadedFile} ?: tracks.firstOrNull()
    var details by remember(song.id) {mutableStateOf(false)}
    var recordFailure by remember(song.id) {mutableStateOf(false)}
    val player=remember(state){Recording.playerFor(state)}
    LaunchedEffect(track?.file) {
        track?.let {withContext(Dispatchers.IO){Recording.peek(state,it,song.id)}}
    }
    val loaded=track!=null && Recording.loadedFile==track.file
    var playhead by remember(track?.file) {mutableStateOf(0L)}
    var duration by remember(track?.file) {mutableStateOf(0L)}
    LaunchedEffect(loaded,track?.file) {
        while(loaded) {
            playhead=player?.positionMs ?: 0L
            duration=player?.durationMs ?: 0L
            delay(100)
        }
    }
    fun update(change:(AudioTrack)->AudioTrack) {
        val old=track ?: return
        val current=state.library?.song(song.id) ?: song
        val newest=current.audio.firstOrNull {it.file==old.file} ?: return
        val changed=change(newest)
        state.change {editSong(song.id){audio=current.audio.map {if(it.file==old.file)changed else it}}}
        Recording.apply(changed)
    }
    if(state.shelf.compact && state.musicCategoryPage=="full") { AudioDialog(state,song,movable=true){state.musicCategoryPage=null};return }
    fun play() {
        if(loaded && Recording.session)Recording.playPause(state)
        else track?.let {Recording.requestPlay(state,it,song)}
    }
    fun record() {
        if(SelfRecorder.recording)SelfRecorder.stop(state)
        else {recordFailure=!SelfRecorder.start(state,song);if(!recordFailure)close()}
    }
    fun setLoop(a:Long,b:Long)=update {it.copy(loopStartMs=a,loopEndMs=b)}
    fun markLoop(at:Long)=update {old->
        val start=old.loopStartMs
        if(start==null || old.loopEndMs!=null || at<=start)old.copy(loopStartMs=at,loopEndMs=null)
        else old.copy(loopEndMs=at)
    }
    if(LocalMusicCategoryContent.current!=null && state.shelf.compact) {
        RecordingStrip(state,track,if(loaded)playhead else 0,duration,loaded,recordFailure,
            play={play()},record={record()},settings={details=true},setLoop={a,b->setLoop(a,b)},markLoop={markLoop(it)},
            clearLoop={update {it.copy(loopStartMs=null,loopEndMs=null)}},setSpeed={v->update {it.copy(speed=v)}})
        if(details) AudioDialog(state,song,movable=true){details=false}
        return
    }
    SheetDialog("Recording",onDismiss=close) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={play()},enabled=track!=null && !Recording.loading,modifier=Modifier.size(40.dp)) {
                    Icon(if(loaded && Recording.playing)Icons.Default.Pause else Icons.Default.PlayArrow,"Play or pause recording")
                }
                TextButton(onClick={details=true},modifier=Modifier.weight(1f),contentPadding=PaddingValues(0.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(track?.label ?: track?.file?.substringAfterLast('/') ?: "Recordings",maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)
                        if(track!=null) Text("${dockClock(if(loaded)playhead else 0)} / ${dockClock(duration)}",style=MaterialTheme.typography.labelSmall)
                    }
                }
                IconButton(onClick={record()},enabled=state.platform.microphone!=null,modifier=Modifier.size(40.dp)) {
                    Icon(if(SelfRecorder.recording)Icons.Default.Stop else Icons.Default.Mic,"Record yourself",tint=MaterialTheme.colorScheme.error)
                }
                IconButton(onClick={details=true},modifier=Modifier.size(40.dp)) {
                    Icon(Icons.Default.Tune,"Recording settings and library")
                }
            }
            if(track!=null) RecordingWaveform(state,track,if(loaded)playhead else 0,duration,loaded,
                modifier=Modifier.weight(1f),expanded=true,
                onLoopChange={a,b->setLoop(a,b)},onLoopMark={markLoop(it)})
            else TextButton(onClick={details=true},modifier=Modifier.fillMaxWidth()) {
                Icon(Icons.Default.AudioFile,null);Spacer(Modifier.width(6.dp));Text("Pair a recording")
            }
            if(recordFailure) Text("Could not open microphone",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.error)
        }
    }
    if(details) AudioDialog(state,song,movable=true){details=false}
}

/**
 * The recording in the dock's own row: which take it is, where it has got to, the practice loop
 * and the speed over its waveform, and the waveform itself with the loop's handles to drag.
 */
@Composable private fun RecordingStrip(state:SheetsState,track:AudioTrack?,at:Long,duration:Long,loaded:Boolean,failed:Boolean,
                                       play:()->Unit,record:()->Unit,settings:()->Unit,setLoop:(Long,Long)->Unit,markLoop:(Long)->Unit,
                                       clearLoop:()->Unit,setSpeed:(Double)->Unit) {
    val tint=widgetColor(ShelfWidget.RECORDING)
    val rail=LocalMusicCategoryRail.current
    val name=track?.label ?: track?.file?.substringAfterLast('/') ?: "No recording"
    val playing=loaded && Recording.playing
    val loop=track?.let { t -> val a=t.loopStartMs;val b=t.loopEndMs
        when { a!=null && b!=null -> "Loop ${dockClock(a)}–${dockClock(b)}";a!=null -> "Loop from ${dockClock(a)}";else -> null } }
    val buttons:@Composable ()->Unit={
        if(loaded && Recording.session) IconButton({Recording.end(state)},Modifier.size(48.dp)) {Icon(Icons.Default.StopCircle,"Stop recording playback")}
        if(track!=null) SpeedButton(track.speed,setSpeed)
        if(loop!=null) IconButton(clearLoop,Modifier.size(48.dp)) {Icon(Icons.Default.RepeatOn,"Clear practice loop, $loop",tint=tint)}
        IconButton(record,Modifier.size(48.dp),enabled=state.platform.microphone!=null) {
            Icon(if(SelfRecorder.recording)Icons.Default.Stop else Icons.Default.FiberManualRecord,"Record yourself",tint=MaterialTheme.colorScheme.error)
        }
    }
    val more:@Composable ()->Unit={IconButton(settings,Modifier.size(48.dp)) {Icon(Icons.Default.Tune,"Recording settings and library")}}
    var sources by remember {mutableStateOf(false)}
    // What is heard: which recording, or the page's own notes played by the app - never one taken for the other.
    // Where there is no room for the buttons beside the waveform, they are here too, the loop and the speed among them.
    val source:@Composable (Boolean)->Unit={ everything -> Box {
        IconButton({sources=true},Modifier.size(48.dp)) {Icon(if(everything)Icons.Default.MoreVert else Icons.Default.QueueMusic,if(everything)"Recording source, loop and speed" else "Recording source")}
        DropdownMenu(sources,{sources=false}) {
            state.current?.let {song -> (state.library?.song(song.id) ?: song).audio.forEach { t ->
                val here=t.file==track?.file
                DropdownMenuItem(text={Column {Text(t.label ?: t.file.substringAfterLast('/'),maxLines=1,overflow=TextOverflow.Ellipsis);Text("Recording",style=MaterialTheme.typography.labelSmall)}},
                    leadingIcon={Icon(if(here)Icons.Default.Check else Icons.Default.GraphicEq,if(here)"In use" else null)},
                    onClick={sources=false;if(!here) {Recording.end(state);Thread({Recording.load(state,t,song.id)},"recording-choose").apply {isDaemon=true;start()}}})
            }}
            DropdownMenuItem(text={Column {Text("Score playback");Text("The notes read, played by the app",style=MaterialTheme.typography.labelSmall)}},
                leadingIcon={Icon(Icons.Default.MusicNote,null)},onClick={sources=false;state.expandMusicCategory(ShelfWidget.PLAYBACK)})
            if(everything) {
                HorizontalDivider()
                if(track!=null) {
                    var speeds by remember {mutableStateOf(false)}
                    DropdownMenuItem(text={Text("Speed · ${(track.speed*100).toInt()}%")},leadingIcon={Icon(Icons.Default.Speed,null)},onClick={speeds=!speeds})
                    if(speeds) SPEEDS.forEach { v -> DropdownMenuItem(text={Text("${(v*100).toInt()}%",Modifier.padding(start=36.dp))},onClick={sources=false;setSpeed(v)}) }
                }
                if(loop!=null) DropdownMenuItem(text={Text("Clear ${loop.replaceFirstChar(Char::lowercase)}")},leadingIcon={Icon(Icons.Default.RepeatOn,null)},onClick={sources=false;clearLoop()})
                if(loaded && Recording.session) DropdownMenuItem(text={Text("Stop recording playback")},leadingIcon={Icon(Icons.Default.StopCircle,null)},onClick={sources=false;Recording.end(state)})
                if(state.platform.microphone!=null) DropdownMenuItem(text={Text("Record yourself")},leadingIcon={Icon(Icons.Default.FiberManualRecord,null,tint=MaterialTheme.colorScheme.error)},onClick={sources=false;record()})
                DropdownMenuItem(text={Text("Recording settings and library")},leadingIcon={Icon(Icons.Default.Tune,null)},onClick={sources=false;settings()})
            }
        }
    } }
    val words:@Composable (Modifier,Boolean)->Unit={ m,wide ->
        Row(m,verticalAlignment=Alignment.CenterVertically) {
            // Narrow: the loop's times stand where the name does, so neither they nor the clock are cut; the source menu names it.
            if(!wide && loop!=null && !failed) Row(Modifier.weight(1f).semantics(mergeDescendants=true) {contentDescription="$name, $loop"},verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Default.Repeat,null,Modifier.size(12.dp),tint=tint)
                Text(loop.removePrefix("Loop "),Modifier.padding(start=2.dp),style=MaterialTheme.typography.labelSmall,color=tint,maxLines=1,overflow=TextOverflow.Ellipsis)
            } else Text(if(failed)"Could not open microphone" else name,Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis,
                color=if(failed)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if(track!=null) Text(listOfNotNull(loop.takeIf {wide},"${dockClock(at)} / ${dockClock(duration)}").joinToString(" · "),Modifier.padding(start=6.dp),
                style=MaterialTheme.typography.labelSmall,maxLines=1)
        }
    }
    var zoom by remember(track?.file) {mutableStateOf(1f)}
    val wave:@Composable (Modifier)->Unit={ m -> RecordingWaveform(state,track,at,duration,loaded,modifier=m,expanded=true,onLoopChange=setLoop,onLoopMark=markLoop,zoomedTo=if(rail)null else zoom) }
    val start:@Composable ()->Unit={TransportButton(if(playing)Icons.Default.Pause else Icons.Default.PlayArrow,"Play or pause recording",enabled=track!=null && !Recording.loading,running=playing,tint=tint,onClick=play)}
    if(track==null) {
        val pair:@Composable (Modifier)->Unit={ m -> TextButton(settings,m.heightIn(min=48.dp),contentPadding=PaddingValues(horizontal=6.dp)) {Icon(Icons.Default.AudioFile,null);Spacer(Modifier.width(6.dp));Text("Pair a recording")} }
        if(rail) Column(Modifier.fillMaxWidth().padding(top=6.dp)) {
            pair(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {source(false);buttons();more()}
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            // Narrow, or with large text: the words whole, and the rest in the one menu.
            val room=this.maxWidth/androidx.compose.ui.platform.LocalDensity.current.fontScale>=320.dp
            Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {pair(Modifier.weight(1f));if(room) {source(false);buttons();more()} else source(true)}
        }
        return
    }
    if(rail) Column(Modifier.fillMaxSize().padding(horizontal=6.dp)) {
        words(Modifier.fillMaxWidth(),true)
        wave(Modifier.fillMaxWidth().weight(1f,fill=false).heightIn(min=52.dp,max=120.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {start();source(false);buttons();more()}
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        val roomy=this.maxWidth>=480.dp
        val zooms=this.maxWidth>=260.dp
        Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {
            start()
            Column(Modifier.weight(1f).fillMaxHeight()) {
                words(Modifier.fillMaxWidth().padding(top=2.dp),roomy)
                wave(Modifier.weight(1f))
            }
            if(zooms) TextButton({zoom=if(zoom>=16f)1f else zoom*2},Modifier.size(48.dp).semantics {contentDescription="Waveform zoom ${zoom.toInt()} times; press for closer"},
                contentPadding=PaddingValues(0.dp)) {Text("${zoom.toInt()}×",maxLines=1)}
            // A phone keeps the waveform wide enough to drag; there these are in one menu beside it.
            if(roomy) {source(false);buttons();more()} else source(true)
        }
    }
}

private val SPEEDS=listOf(.5,.6,.7,.75,.8,.9,1.0,1.1,1.25)

/** How fast the recording plays, shown as it is and changed by choosing. */
@Composable internal fun SpeedButton(speed:Double,choose:(Double)->Unit) {
    var open by remember {mutableStateOf(false)}
    fun name(v:Double)="${(v*100).toInt()}%"
    Box {
        TextButton({open=true},Modifier.heightIn(min=48.dp).semantics {contentDescription="Recording speed ${name(speed)}"},contentPadding=PaddingValues(horizontal=6.dp)) {
            Icon(Icons.Default.Speed,null,Modifier.size(18.dp));Text(name(speed),Modifier.padding(start=3.dp),maxLines=1)
        }
        DropdownMenu(open,{open=false}) {
            SPEEDS.forEach { v -> DropdownMenuItem(text={Text(name(v))},
                trailingIcon=if(kotlin.math.abs(v-speed)<.005){{Icon(Icons.Default.Check,"Now")}}else null,onClick={open=false;choose(v)}) }
        }
    }
}
