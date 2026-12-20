package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.Metronome

@Composable
internal fun TempoTools(state:SheetsState) {
    val bpm=SharedMetronome.bpm
    val taps=remember { mutableListOf<Long>() }
    val running=SharedMetronome.running
    FittedTools(listOf(
        Shortcut(if(running)"Stop" else "Start",if(running)Icons.Default.Stop else Icons.Default.PlayArrow,running){Click.toggle(state)},
        Shortcut("− 1",Icons.Default.Remove){Click.setBpm(state,bpm-1)},
        Shortcut("${bpm.toInt()} BPM",Icons.Default.TouchApp){
            taps+=System.currentTimeMillis()
            if(taps.size>12) taps.removeAt(0)
            Metronome.tapTempo(taps)?.let {Click.setBpm(state,it)}
        },
        Shortcut("+ 1",Icons.Default.Add){Click.setBpm(state,bpm+1)},
        Shortcut("Count in",Icons.Default.Timer){Click.countOff(state)},
        Shortcut("Tuner",Icons.Default.GraphicEq){state.musicCategoryPage="tuner"},
        Shortcut("Settings",Icons.Default.Tune){state.musicCategoryPage="tempo"}
    ))
}

@Composable
internal fun ActiveTools(state:SheetsState,position:Long) {
    if(!state.stripCollapsed && !SelfRecorder.recording && !Recording.session && !SharedMetronome.running &&
        Click.counting==0 && Transcriber.busy==null) {
        if(Listener.active && ScoreTools.barNow()==null) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={Listener.stop(state)}) { Icon(Icons.Default.Stop,"Stop following") }
                ListenGauge(state)
            }
            return
        }
        if(!Listener.active && ScoreTools.barNow()!=null) {
            val playing=ScoreTools.playing!=null
            val transport=listOf(
                Shortcut("Back a line",Icons.Default.SkipPrevious){ScoreTools.stepLines(state,-1)},
                Shortcut("Back a bar",Icons.Default.FastRewind){ScoreTools.stepBars(state,-1)},
                Shortcut(if(playing)"Pause" else "Resume",if(playing)Icons.Default.Pause else Icons.Default.PlayArrow,true){
                    if(playing) ScoreTools.pause(state) else ScoreTools.resume(state)
                },
                Shortcut("On a bar",Icons.Default.FastForward){ScoreTools.stepBars(state,1)},
                Shortcut("On a line",Icons.Default.SkipNext){ScoreTools.stepLines(state,1)},
                Shortcut("Slower",Icons.Default.Remove){ScoreTools.nudgeTempo(state,-4)},
                Shortcut("Faster",Icons.Default.Add){ScoreTools.nudgeTempo(state,4)},
                Shortcut("Stop",Icons.Default.Stop){ScoreTools.stop(state)}
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns=if(maxWidth>=608.dp) 8 else 4
                Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
                    transport.chunked(columns).forEach { group ->
                        Row {
                            group.forEach { tool ->
                                IconButton(onClick=tool.action) { Icon(tool.icon,tool.title) }
                            }
                        }
                    }
                }
            }
            return
        }
    }
    val tools=buildList {
        if(state.stripCollapsed) add(Shortcut("Show",Icons.Default.UnfoldMore,description="Show buttons"){state.stripCollapsed=false})
        if(SelfRecorder.recording) add(Shortcut("Stop · ${SelfRecorder.seconds}s",Icons.Default.Stop,true){SelfRecorder.stop(state)})
        if(Click.counting>0) add(Shortcut("Cancel ${Click.counting}",Icons.Default.Close){Recording.pause(state);Click.stop(state)})
        if(Recording.session) {
            add(Shortcut("Stop audio",Icons.Default.Stop,description="Stop recording playback"){Recording.end(state)})
            add(Shortcut(if(Recording.playing)"Pause" else "Resume",if(Recording.playing)Icons.Default.Pause else Icons.Default.PlayArrow,description="Pause or resume active recording"){Recording.playPause(state)})
            add(Shortcut(dockClock(position),Icons.Default.GraphicEq,true){state.expandMusicCategory(ShelfWidget.RECORDING)})
        }
        if(SharedMetronome.running && Click.counting==0) {
            add(Shortcut("Stop click",Icons.Default.Stop){Click.stop(state)})
            add(Shortcut("${SharedMetronome.bpm.toInt()} BPM",Icons.Default.Timer,true){state.expandMusicCategory(ShelfWidget.TIMING)})
        }
        if(ScoreTools.barNow()!=null) {
            add(Shortcut("Stop notes",Icons.Default.Stop){ScoreTools.stop(state)})
            add(Shortcut("Bar ${ScoreTools.visibleBar(state)}",if(ScoreTools.playing!=null)Icons.Default.Pause else Icons.Default.PlayArrow,true){
                if(ScoreTools.playing!=null)ScoreTools.pause(state) else ScoreTools.resume(state)
            })
        }
        if(Listener.active) {
            add(Shortcut("Stop Listen",Icons.Default.Stop){Listener.stop(state)})
            add(Shortcut(Listener.follow?.let { if(it.found && !it.suspect)"Page ${it.page+1}" else "Searching" } ?: "Listening",
                Icons.Default.Hearing,true){state.expandMusicCategory(ShelfWidget.SCORE)})
        }
        if(Transcriber.busy!=null) {
            add(Shortcut("Reading",Icons.Default.MusicNote,true){state.expandMusicCategory(ShelfWidget.SCORE,"reading")})
            add(Shortcut(if(Transcriber.stopAsked)"Stopping" else "Stop read",Icons.Default.Stop){Transcriber.stopAsked=true})
        }
    }
    Box(Modifier.fillMaxWidth().height(52.dp)) { FittedTools(tools) }
}
