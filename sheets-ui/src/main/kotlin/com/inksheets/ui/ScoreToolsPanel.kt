package com.inksheets.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.Perform
import java.io.File

internal data class ScoreAction(
    val title: String,
    val detail: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val action: () -> Unit,
    val popup: (@Composable () -> Unit)? = null
)

/** A complete tool directory, rather than a second permanent strip stealing score space.
 * Closing this directory preserves the selected page tool and playback state.
 */
@Composable
internal fun ScoreToolsPanel(state: SheetsState, onClose: () -> Unit) {
    val inline=LocalMusicCategoryContent.current!=null
    val file = state.currentPath?.let(::File)
    val here = state.pageShown.first
    val score = remember(state.currentPath, Transcriber.shown, Transcriber.busy) { ScoreTools.scoreHere(state) }
    val busy = Transcriber.busy
    val ready = score?.hasRead(here) == true
    val available = score != null && score.measures.isNotEmpty()
    val older = remember(file, Transcriber.shown, busy) { file?.let { Transcriber.olderPages(state, it) }.orEmpty() }
    var printingFor by remember { mutableStateOf(false) }
    var ensembleMidiOpen by remember { mutableStateOf(false) }
    var stageOpen by remember { mutableStateOf(false) }

    fun usePage(action: () -> Unit) {
        ScoreTools.open = true
        action()
        onClose()
    }
    fun read(pages: Set<Int>? = null, again: Boolean = false) {
        if (file != null) Transcriber.read(state, file, again = again, pages = pages) { Perform.marksChanged() }
    }
        val recognition=listOf(
            ScoreAction("Read notes", "Recognise the notes on every page of this file", Icons.Default.MenuBook,
                enabled = file != null && busy == null, action = { read() }),
            ScoreAction("Read page ${here + 1}", "Recognise the notes on this page only", Icons.Default.Description,
                enabled = file != null && busy == null, action = { read(setOf(here)) }),
            ScoreAction("Review recognition", "Colour each bar by how sure its notes are; changes nothing", Icons.Default.Spellcheck,
                enabled = ready && busy == null, selected = ScoreTools.colours,
                action = { usePage { ScoreTools.toggleCheck(state) } }),
            ScoreAction("Fix notes", "Correct the bars in doubt, one after another", Icons.Default.Build,
                enabled = ready && busy == null, selected = ScoreTools.checking,
                action = { usePage { if (ScoreTools.checking) ScoreTools.endCheck() else ScoreTools.startCheck(state) } })
        )
        val cleaning=listOf(
            ScoreAction("Clean view", "Show or hide the cleaned notation", Icons.Default.AutoFixHigh,
                enabled = ready, selected = ScoreTools.cleanEnabled(state), action = { ScoreTools.toggleClean(state) }),
            ScoreAction("Clean whole part", "Redraw every read bar, including outside your brush mask", Icons.Default.AutoAwesome,
                enabled = ready, selected = ScoreTools.cleanedWhole(state), action = { ScoreTools.cleanWhole(state, true) }),
            ScoreAction("Mask brush", "Brush cleaned notation in; erase to restore print", Icons.Default.Brush,
                enabled = ready, selected = ScoreTools.maskBrushEnabled,
                action = { usePage { ScoreTools.toggleMaskBrush(state) } }),
            ScoreAction("Select bars", ScoreTools.selection?.let { "Selected ${it.first}–${it.last} · tap to return" } ?: "Drag across the bars to work on",
                Icons.Default.SelectAll, enabled = ready, selected = ScoreTools.tool == ScoreTools.Tool.SELECT,
                action = { usePage { ScoreTools.choose(ScoreTools.Tool.SELECT) } })
        )
        val exports=listOf(
            ScoreAction("Cue notes", "Show notes before each entry", Icons.Default.MusicNote, enabled = available,
                selected = ScoreTools.cues, action = { ScoreTools.showCues(state, !ScoreTools.cues) }),
            ScoreAction("Save MIDI", "Export the notes read from this part", Icons.Default.Piano, enabled = available,
                action = { if (file != null && score != null) ScoreTools.said = exportMidi(state, file, score) }),
            ScoreAction("Save ensemble MIDI", "One track per already-read instrument", Icons.Default.QueueMusic,
                enabled = state.current?.parts?.size?.let { it > 1 } == true,
                action = { ensembleMidiOpen = true },
                popup = { if (ensembleMidiOpen) state.current?.let { song ->
                    EnsembleMidiDialog(state, song, onClose = { ensembleMidiOpen = false }) { ScoreTools.said = it }
                } }),
            ScoreAction("Stage & microphones", "Place cached parts in a stereo scene", Icons.Default.SpatialAudio,
                enabled = state.current != null, action = { stageOpen = true },
                popup = { if (stageOpen) StageEditorForSong(state, onClose = { stageOpen = false }) {
                    ScoreTools.said = it
                } }),
            ScoreAction("Clean PDF", "Print the notation afresh", Icons.Default.PictureAsPdf, enabled = available,
                action = { if (file != null && score != null) ScoreTools.said = cleanPrint(state, file, score) }),
            ScoreAction("PDF for another instrument", "Transpose and print for a different instrument", Icons.Default.SwapHoriz, enabled = available,
                action = { printingFor = true }),
            ScoreAction("Reading details", "Notes read and bars worth checking", Icons.Default.FindInPage, enabled = available,
                action = { state.readMusicOpen = true; onClose() }),
            ScoreAction("Read page ${here + 1} again", "Refresh this page; keep manual corrections", Icons.Default.Refresh,
                enabled = file != null && busy == null, action = { read(setOf(here), again = true) }),
            ScoreAction("Read part again", "Refresh every page; keep manual corrections", Icons.Default.RestartAlt,
                enabled = file != null && busy == null, action = { read(again = true) })
        ) + if (older.isNotEmpty()) listOf(ScoreAction("Update older readings", "Refresh cached pages", Icons.Default.Update,
            enabled = file != null && busy == null, action = { read(older) })) else emptyList()
        if(inline && state.shelf.compact && state.musicCategoryPage in COMPACT_PAGES) {
            val clear=ScoreTools.selection?.let { ScoreAction("Deselect","Clear selection",Icons.Default.Deselect,action={ScoreTools.clearSelection()}) }
            val actions=recognition + cleaning + listOfNotNull(clear) + exports
            Box(Modifier.fillMaxSize().testTag("score-tools-body")) {
                CompactScoreActions(actions,widgetColor(ShelfWidget.SCORE)) { ReadingLead(state) }
            }
            LaunchedEffect(ScoreTools.said) {
                ScoreTools.said?.let { state.edgeNotice=it;state.edgeNoticeAt=System.currentTimeMillis();ScoreTools.said=null }
            }
            if(printingFor && file!=null && score!=null) PrintFor(state,file,score){printingFor=false}
            return
        }
    SheetDialog(title = "Score tools", wide = true, onDismiss = onClose,
        buttons = if(inline)null else {{ TextButton(onClick = onClose) { Text("Done") } }}) {
        Column(Modifier.verticalScroll(rememberScrollState()).testTag("score-tools-body"), verticalArrangement = Arrangement.spacedBy(if(inline)6.dp else 12.dp)) {
            val statusColor = when { busy != null -> MaterialTheme.colorScheme.primary; ready -> Color(0xFF2C8A6B); else -> MaterialTheme.colorScheme.tertiary }
            Surface(color = statusColor.copy(alpha = .09f), shape = RoundedCornerShape(10.dp)) {
                Row(Modifier.fillMaxWidth().padding(if(inline)4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(if (busy != null) Icons.Default.HourglassTop else if (ready) Icons.Default.CheckCircle else Icons.Default.MenuBook,
                        null, tint = statusColor)
                    Column(Modifier.weight(1f)) {
                        Text(when { busy != null -> busy; ready -> "Page ${here + 1} is read"; else -> "Page ${here + 1} is not read yet" },
                            style = if(inline)MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall, color = statusColor)
                        if(!inline) Text(when {
                            file == null -> "Open a part to use score tools."
                            busy != null -> "Stopping keeps pages already read."
                            !ready -> "Read this page to review, clean or practise its music."
                            else -> "${score?.readPages?.size ?: score?.pages} of ${score?.pages} pages read · your corrections are kept"
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (busy != null) TextButton(onClick = { Transcriber.stopAsked = true }, enabled = !Transcriber.stopAsked) {
                        Text(if (Transcriber.stopAsked) "Stopping" else "Stop")
                    }
                }
            }
            ScoreSection("Recognition", Icons.Default.MenuBook, MaterialTheme.colorScheme.primary) {
                ScoreActionGrid(recognition)
                if (older.isNotEmpty()) Text("${older.size} pages have an older reading" + if (here in older) ", including this page." else ".",
                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
            ScoreSection("Cleaned score & mask", Icons.Default.AutoFixHigh, Color(0xFF3B7F72)) {
                ScoreActionGrid(cleaning)
                ScoreTools.selection?.let { selection ->
                    TextButton(onClick = { ScoreTools.clearSelection() }) { Text("Clear selection ${selection.first}–${selection.last}") }
                }
            }
            ScoreSection("Arrange & export", Icons.Default.IosShare, MaterialTheme.colorScheme.tertiary) {
                ScoreActionGrid(exports,accent=MaterialTheme.colorScheme.tertiary)
            }
            ScoreTools.said?.let { message ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(8.dp)) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { ScoreTools.said = null }) { Icon(Icons.Default.Close, "Dismiss message") }
                    }
                }
            }
        }
    }
    if(printingFor && file!=null && score!=null) PrintFor(state,file,score){printingFor=false}
}

/** What steers the music while it plays: first in the row then. */
private val STEERING=setOf("Back a line","On a line","Slower","Faster")

/** Playback is a first-class reader workspace. Reading/cleanup stays in [ScoreToolsPanel]. */
@Composable
internal fun PlaybackCategory(state:SheetsState,onClose:()->Unit) {
    val inline=LocalMusicCategoryContent.current!=null
    val here=state.pageShown.first
    val score=remember(state.currentPath,Transcriber.shown,Transcriber.busy){ScoreTools.scoreHere(state)}
    val ready=score?.hasRead(here)==true
    val available=score?.measures?.isNotEmpty()==true
    var sounds by remember {mutableStateOf(false)}
    var speeding by remember {mutableStateOf(false)}
    var bandPartsOpen by remember {mutableStateOf(false)}
    var bandMixerOpen by remember {mutableStateOf(false)}
    var bar by remember {mutableStateOf("")}

    fun returnToMusic(action:()->Unit) {action();onClose()}
    fun go(play:Boolean) {
        val number=bar.toIntOrNull() ?: return
        if(ScoreTools.goTo(state,number))returnToMusic {
            if(play) {
                if(ScoreTools.bandMode || ScoreTools.band)ScoreTools.playBand(state,number)
                else ScoreTools.play(state,number)
            }
        }
    }
        val playing=ScoreTools.playing!=null
        val transport=listOf(
            ScoreAction(if(playing)"Stop playback" else "Play","Selected bars, or from this page",if(playing)Icons.Default.Stop else Icons.Default.PlayArrow,
                enabled=ready||playing,selected=playing,action={if(playing)ScoreTools.stop(state)else returnToMusic{ScoreTools.playSelected(state)}}),
            ScoreAction("Loop","Repeat the chosen passage",Icons.Default.Repeat,
                enabled=ready,selected=ScoreTools.loop,action={ScoreTools.loop=!ScoreTools.loop}),
            ScoreAction("Tempo ramp","${ScoreTools.rampFrom}% start · +${ScoreTools.rampStep} BPM each loop",Icons.Default.FastForward,
                enabled=ready,selected=ScoreTools.ramp&&ScoreTools.loop,action={speeding=true},
                popup={SpeedUpMenu(speeding){speeding=false}}),
            ScoreAction("Playback sound",ScoreTools.soundAs?.removePrefix(SampledInstruments.PICKED) ?: "The part's own instrument",Icons.Default.LibraryMusic,
                enabled=available,selected=ScoreTools.soundAs!=null,action={sounds=true},
                popup={SoundMenu(state,sounds){sounds=false}})
        )
        val band=listOf(
            ScoreAction("Band accompaniment","Play the other selected parts",Icons.Default.Groups,
                enabled=ready,selected=ScoreTools.band,action={ScoreTools.toggleBand(state)}),
            ScoreAction("Band instruments","${ScoreTools.selectedBandPartIds(state).size} selected",Icons.Default.QueueMusic,
                enabled=ready&&ScoreTools.bandCandidates(state).isNotEmpty(),action={bandPartsOpen=true},
                popup={if(bandPartsOpen)BandPartsDialog(state){bandPartsOpen=false}}),
            ScoreAction("Band mixer","Balance every instrument",Icons.Default.Tune,
                enabled=ready&&ScoreTools.bandCandidates(state).isNotEmpty(),action={bandMixerOpen=true},
                popup={if(bandMixerOpen)BandMixerDialog(state){bandMixerOpen=false}}),
            ScoreAction("Include my part",if(ScoreTools.bandWithMe)"Your part plays with the band" else "Leave your part for you to play",Icons.Default.Person,
                enabled=ready&&ScoreTools.band,selected=ScoreTools.bandWithMe,action={ScoreTools.chooseBandWithMe(state,!ScoreTools.bandWithMe)})
        )
        if(inline && state.shelf.compact && state.musicCategoryPage in COMPACT_PAGES) {
            var navigating by remember {mutableStateOf(false)}
            val waiting=ScoreTools.barNow()!=null
            val extras=listOfNotNull(
                if(waiting)ScoreAction("Back a line","To the start of the line before",Icons.Default.KeyboardDoubleArrowUp,action={ScoreTools.stepLines(state,-1)}) else null,
                if(waiting)ScoreAction("On a line","To the start of the next line",Icons.Default.KeyboardDoubleArrowDown,action={ScoreTools.stepLines(state,1)}) else null,
                if(waiting)ScoreAction("Slower","A little slower, at once",Icons.Default.Remove,action={ScoreTools.nudgeTempo(state,-4)}) else null,
                if(waiting)ScoreAction("Faster","A little faster, at once",Icons.Default.Add,action={ScoreTools.nudgeTempo(state,4)}) else null,
                ScoreAction("Go to bar","Jump to a measure",Icons.Default.Tag,enabled=available,action={navigating=true}),
                ScoreAction("Tempo","Tempo controls",Icons.Default.Timer,action={state.expandMusicCategory(ShelfWidget.TIMING)}),
                ScoreAction("Reading","Read a part",Icons.Default.MenuBook,action={state.expandMusicCategory(ShelfWidget.SCORE)})
            )
            Box(Modifier.fillMaxSize().testTag("playback-tools-body")) {
                CompactScoreActions(extras.filter { waiting && it.title in STEERING }+transport.drop(1)+extras.filterNot { waiting && it.title in STEERING }+band,widgetColor(ShelfWidget.PLAYBACK)) { PlaybackLead(state,ready) }
            }
            if(navigating) GoToBar(state){navigating=false}
            return
        }
    SheetDialog("Playback",wide=true,onDismiss=onClose,buttons=if(inline)null else {{TextButton(onClick=onClose){Text("Done")}}}) {
        Column(Modifier.verticalScroll(rememberScrollState()).testTag("playback-tools-body"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Surface(color=widgetColor(ShelfWidget.PLAYBACK).copy(alpha=.09f),shape=RoundedCornerShape(10.dp)) {
                Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Icon(if(ScoreTools.playing!=null)Icons.Default.PlayCircle else Icons.Default.QueueMusic,null,tint=widgetColor(ShelfWidget.PLAYBACK))
                    Column(Modifier.weight(1f)) {
                        Text(if(ScoreTools.playing!=null)"Playing at ${SharedMetronome.bpm.toInt()} BPM" else "Playback uses the selected Part tab",
                            style=MaterialTheme.typography.labelMedium)
                        Text(if(ready)"Page ${here+1} is ready" else "Read this page before starting playback",
                            style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${SharedMetronome.bpm.toInt()} BPM",style=MaterialTheme.typography.titleSmall,color=widgetColor(ShelfWidget.PLAYBACK))
                }
            }
            ScoreSection("Transport & tempo",Icons.Default.PlayArrow,widgetColor(ShelfWidget.PLAYBACK)) {
                ScoreActionGrid(transport,accent=widgetColor(ShelfWidget.PLAYBACK))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick={ScoreTools.nudgeTempo(state,-5)}){Text("−5")}
                    TextButton(onClick={ScoreTools.nudgeTempo(state,-1)}){Text("−1")}
                    Text("${SharedMetronome.bpm.toInt()} BPM",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    TextButton(onClick={ScoreTools.nudgeTempo(state,1)}){Text("+1")}
                    TextButton(onClick={ScoreTools.nudgeTempo(state,5)}){Text("+5")}
                }
            }
            ScoreSection("Band",Icons.Default.Groups,Color(0xFF4B769E)) {
                ScoreActionGrid(band,accent=Color(0xFF4B769E))
                ScoreTools.bandReading?.let {progress ->
                    Text("${if(progress.phase==ScoreTools.BandReadPhase.CHECKING)"Checking"else"Reading"} ${progress.done} of ${progress.total} band parts",
                        style=MaterialTheme.typography.bodySmall)
                }
            }
            ScoreSection("Navigate playback",Icons.Default.Tag,widgetColor(ShelfWidget.PLAYBACK)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(bar,{bar=it.filter(Char::isDigit).take(5)},label={Text("Go to bar")},singleLine=true,
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.weight(1f),enabled=available)
                    TextButton(enabled=available&&bar.toIntOrNull()!=null,onClick={go(false)}){Text("Go")}
                    TextButton(enabled=available&&bar.toIntOrNull()!=null,onClick={go(true)}){Text("Play")}
                }
            }
        }
    }
}

@Composable
private fun StageEditorForSong(state: SheetsState, onClose: () -> Unit, onMessage: (String) -> Unit) {
    val song = state.current ?: return
    val prepared = remember(song.id, Transcriber.shown) { cachedEnsembleDocument(state, song) }
    val (document, missing) = prepared
    if (document.parts.isEmpty()) {
        SheetDialog("Stage & microphones", onDismiss = onClose,
            buttons = { TextButton(onClick = onClose) { Text("Close") } }) {
            Text("Read at least one complete instrument part before opening its stage. The stage editor does not start recognition in the background.",
                modifier = Modifier.padding(12.dp))
        }
        return
    }
    var scene by remember(song.id, document.parts.map { it.id }) { mutableStateOf(StageSceneFiles.load(state, song.id, document)) }
    fun saveAndClose() {
        StageSceneFiles.save(state, song.id, scene).fold(
            onSuccess = {
                onMessage("Saved stage with ${scene.performers.size} part${if (scene.performers.size == 1) "" else "s"}" +
                    if (missing > 0) " ($missing unread part${if (missing == 1) "" else "s"} omitted)" else "")
            },
            onFailure = { onMessage("Couldn't save the stage: ${it.message}") }
        )
        onClose()
    }
    StageEditorPanel(scene, onSceneChange = { scene = it }, onClose = ::saveAndClose)
}

@Composable
internal fun BandPartsDialog(state: SheetsState, onClose: () -> Unit) {
    val candidates = remember(state.current?.id, state.currentPath) { ScoreTools.bandCandidates(state) }
    var selected by remember(candidates) { mutableStateOf(ScoreTools.selectedBandPartIds(state)) }
    SheetDialog("Band instruments", onDismiss = onClose, buttons = {
        TextButton(onClick = onClose) { Text("Cancel") }
        TextButton(onClick = { ScoreTools.chooseBandParts(state, selected); onClose() }, enabled = selected.isNotEmpty()) {
            Text("Use ${selected.size}")
        }
    }) {
        Column(Modifier.fillMaxWidth()) {
            Text("Only these parts will be read and played when Band accompaniment starts.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                candidates.forEach { part ->
                    val checked = part.id in selected
                    Row(Modifier.fillMaxWidth().clickable {
                        selected = if (checked) selected - part.id else selected + part.id
                    }.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = { on ->
                            selected = if (on) selected + part.id else selected - part.id
                        })
                        Text(com.inksheets.core.Instruments.partName(part), Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BandMixerDialog(state: SheetsState, onClose: () -> Unit) {
    val parts = remember(state.current?.id, state.currentPath, ScoreTools.bandPartIds) { ScoreTools.bandMixerParts(state) }
    var levels by remember(parts) { mutableStateOf(parts.associate { it.id to ScoreTools.bandMix(state, it.id) }) }
    fun commit(part: com.inksheets.core.Part) {
        ScoreTools.setBandMix(state, part.id, levels[part.id] ?: 1f)
        ScoreTools.applyBandMix(state)
    }
    SheetDialog("Band mixer", onDismiss = onClose, wide = true, buttons = {
        TextButton(onClick = {
            ScoreTools.resetBandMix(state)
            levels = parts.associate { it.id to 1f }
            ScoreTools.applyBandMix(state)
        }) { Text("Reset") }
        TextButton(onClick = onClose) { Text("Done") }
    }) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Text("The tuned section balance is 100%. Adjustments are saved for this song and take effect immediately during band playback.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
            parts.forEach { part ->
                val level = levels[part.id] ?: 1f
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(ScoreTools.bandPartName(part), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${(level * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    }
                    Slider(value = level, onValueChange = { levels = levels + (part.id to it) },
                        onValueChangeFinished = { commit(part) }, valueRange = 0f..2f, steps = 19)
                }
            }
        }
    }
}

@Composable
internal fun ScoreSection(title: String, icon: ImageVector, accent: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(19.dp), tint = accent)
            Text(title, style = MaterialTheme.typography.titleSmall, color = accent)
            HorizontalDivider(Modifier.weight(1f), color = accent.copy(alpha = .2f))
        }
        content()
    }
}

/** The order the groups of reading and playback tools stand in. */
private val SCORE_GROUPS=listOf("While it plays","Read","Check and fix","Clean copy","Practise","Band","Save and print","Go to")
private fun scoreGroup(title:String)=when(title) {
    in STEERING -> "While it plays"
    "Play","Stop playback","Loop","Tempo ramp","Playback sound","Select bars","Deselect","Cue notes" -> "Practise"
    "Review recognition","Fix notes","Reading details" -> "Check and fix"
    "Clean view","Clean whole part","Mask brush" -> "Clean copy"
    "Band accompaniment","Band instruments","Band mixer","Include my part","Stage & microphones" -> "Band"
    "Save MIDI","Save ensemble MIDI","Clean PDF","PDF for another instrument" -> "Save and print"
    "Go to bar","Tempo","Reading" -> "Go to"
    else -> "Read"
}

@Composable
private fun CompactScoreActions(actions:List<ScoreAction>,tint:Color,lead:@Composable ()->Unit) {
    CategoryTools(actions.map { item ->
        val group=scoreGroup(item.title)
        val label=when(item.title) {
            "Back a line","On a line","Slower","Faster","Play","Loop","Tempo","Reading","Deselect" -> item.title
            "Playback sound" -> "Sound"
            "Stop playback" -> "Stop"
            "Tempo ramp" -> "Ramp"
            "Band accompaniment" -> "Band"
            "Band instruments" -> "Parts"
            "Band mixer" -> "Mixer"
            "Include my part" -> "My part"
            "Read notes","Review recognition","Fix notes" -> item.title
            "Clean whole part" -> "Clean all"
            "Mask brush" -> "Mask"
            "Save ensemble MIDI" -> "Band MIDI"
            "Stage & microphones" -> "Stage"
            "PDF for another instrument" -> "Transpose"
            "Reading details" -> "Details"
            "Read part again" -> "Rescan all"
            "Update older readings" -> "Update"
            else -> if(item.title.startsWith("Read page")) {
                if(item.title.endsWith("again")) "Rescan" else "Read page"
            } else item.title
        }
        Shortcut(label,item.icon,item.selected,item.title,item.enabled,short=if(item.title=="Review recognition")"Review" else null,tint=tint.takeIf { item.selected },group=group,action=item.action)
    }.sortedBy { SCORE_GROUPS.indexOf(it.group) },tint,lead)
    actions.forEach { it.popup?.invoke() }
}

/** The notes as sound: played, paused and stepped through, with how far through them it is. */
@Composable
private fun PlaybackLead(state:SheetsState,ready:Boolean) {
    val tint=widgetColor(ShelfWidget.PLAYBACK)
    val playing=ScoreTools.playing!=null
    val going=ScoreTools.barNow()!=null
    if(!ready && !going) {
        // Nothing read to play yet; a paired recording still is.
        Row(verticalAlignment=Alignment.CenterVertically) {
            if(state.current?.audio?.isNotEmpty()==true) TransportButton(if(Recording.playing)Icons.Default.Pause else Icons.Default.PlayArrow,
                if(Recording.playing)"Pause recording" else "Play the recording",running=Recording.playing,tint=widgetColor(ShelfWidget.RECORDING)) {Recording.toggle(state)}
            ReadingLead(state,"to play its notes")
        }
        return
    }
    val buttons:@Composable ()->Unit={
        IconButton({ScoreTools.stepBars(state,-1)},Modifier.size(48.dp),enabled=going) {Icon(Icons.Default.SkipPrevious,"Back a bar")}
        TransportButton(if(playing)Icons.Default.Pause else Icons.Default.PlayArrow,if(playing)"Pause notes" else if(going)"Resume notes" else "Play notes",running=playing,tint=tint) {
            when { playing -> ScoreTools.pause(state);going -> ScoreTools.resume(state);else -> ScoreTools.playSelected(state) }
        }
        IconButton({ScoreTools.stepBars(state,1)},Modifier.size(48.dp),enabled=going) {Icon(Icons.Default.SkipNext,"On a bar")}
        if(going) IconButton({ScoreTools.stop(state)},Modifier.size(48.dp)) {Icon(Icons.Default.Stop,"Stop notes")}
    }
    val words:@Composable (Modifier)->Unit={ m ->
        Column(m.padding(horizontal=6.dp)) {
            val band=ScoreTools.bandReading
            Text(when {
                band!=null -> "${if(band.phase==ScoreTools.BandReadPhase.CHECKING)"Checking" else "Reading"} ${band.done} of ${band.total}"
                playing -> "Bar ${ScoreTools.visibleBar(state) ?: ""}"
                going -> "Paused · bar ${ScoreTools.visibleBar(state) ?: ""}"
                else -> "Score playback"
            },style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
            LinearProgressIndicator(progress={if(going)ScoreTools.playbackProgress else 0f},color=tint,modifier=Modifier.fillMaxWidth().padding(top=4.dp).height(4.dp))
            Text("${SharedMetronome.bpm.toInt()} BPM",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
        }
    }
    // The rail is too narrow for both side by side.
    if(LocalMusicCategoryRail.current) Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
        Row(verticalAlignment=Alignment.CenterVertically) {buttons()}
        words(Modifier.fillMaxWidth())
    } else Row(verticalAlignment=Alignment.CenterVertically) {buttons();words(Modifier.width(112.dp))}
}

/** Whether this page's notes are read, and the reading of them: how far, and stopping it. */
@Composable
private fun ReadingLead(state:SheetsState,purpose:String?=null) {
    val file=state.currentPath?.let(::File)
    val here=state.pageShown.first
    val read=ScoreTools.scoreHere(state)?.hasRead(here)==true
    val busy=Transcriber.busy
    val failed=Transcriber.failure?.takeIf { it.first==state.currentPath && busy==null && !read }?.second
    val tint=if(failed!=null)MaterialTheme.colorScheme.error else widgetColor(ShelfWidget.SCORE)
    var progress by remember {mutableFloatStateOf(0f)}
    LaunchedEffect(busy!=null) { while(busy!=null) {progress=Transcriber.smoothProgress() ?: 0f;kotlinx.coroutines.delay(150)} }
    val rail=LocalMusicCategoryRail.current
    val wider=androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f,1.6f)
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.padding(horizontal=6.dp),verticalArrangement=Arrangement.Center,itemVerticalAlignment=Alignment.CenterVertically,maxLines=if(rail)Int.MAX_VALUE else 1) {
        // The rail has height to spare: there the words take a second line, and the button goes under them.
        Column(Modifier.widthIn(min=96.dp,max=(170*wider*(if(wider>1.2f)1.2f else 1f)).dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Icon(if(busy!=null)Icons.Default.HourglassTop else if(read)Icons.Default.CheckCircle else if(failed!=null)Icons.Default.ErrorOutline else Icons.Default.MenuBook,null,Modifier.size(16.dp),tint=tint)
                Text(when { busy!=null -> busy;read -> "Page ${here+1} is read";failed!=null -> "Page ${here+1}: ${failed.lowercase()}";else -> "Page ${here+1} not read" },Modifier.padding(start=4.dp),
                    style=MaterialTheme.typography.labelMedium,maxLines=if(rail)2 else 1,overflow=TextOverflow.Ellipsis)
            }
            if(busy!=null) LinearProgressIndicator(progress={progress},color=tint,modifier=Modifier.fillMaxWidth().padding(top=4.dp).height(4.dp))
            else if(!read && purpose!=null) Text("Read it $purpose",style=MaterialTheme.typography.labelSmall,maxLines=if(rail)2 else 1,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(busy!=null) IconButton({Transcriber.stopAsked=true},Modifier.size(48.dp),enabled=!Transcriber.stopAsked) {Icon(Icons.Default.Stop,"Stop reading")}
        else if(!read && purpose!=null) TextButton({if(file!=null)Transcriber.read(state,file,pages=setOf(here)){Perform.marksChanged()}},Modifier.heightIn(min=48.dp),enabled=file!=null) {Text("Read page")}
    }
}

@Composable
internal fun ScoreActionGrid(actions: List<ScoreAction>, accent: Color = MaterialTheme.colorScheme.primary) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // A 640dp phone in landscape has about 584dp inside the dialog. Two columns there
        // keep useful tools visible rather than spending the whole viewport on two read rows.
        val inline=LocalMusicCategoryContent.current!=null
        val columns = when {
            inline && !LocalMusicCategoryRail.current && maxWidth>=720.dp -> 4
            inline && !LocalMusicCategoryRail.current && maxWidth>=300.dp -> 2
            inline && LocalMusicCategoryRail.current && maxWidth>=360.dp -> 2
            maxWidth>=520.dp -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            actions.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { action -> Box(Modifier.weight(1f)) {
                        ScoreActionRow(action, accent)
                        action.popup?.invoke()
                    } }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ScoreActionRow(action: ScoreAction, accent: Color) {
    val inline=LocalMusicCategoryContent.current!=null
    val ink = if (action.enabled) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    Surface(shape = RoundedCornerShape(8.dp), color = if (action.selected) accent.copy(alpha = .1f) else Color.Transparent) {
        Row(Modifier.fillMaxWidth().clickable(enabled = action.enabled, onClick = action.action)
            .testTag("score-action-${action.title}").padding(horizontal = if(inline)4.dp else 8.dp, vertical = if(inline)5.dp else 10.dp).heightIn(min=44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(action.icon, null, Modifier.size(22.dp), tint = ink)
            Column(Modifier.weight(1f)) {
                Text(action.title, style = if(inline)MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall, color = if (action.enabled) MaterialTheme.colorScheme.onSurface else ink)
                Text(action.detail, style = if(inline)MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall, color = if (action.enabled) MaterialTheme.colorScheme.onSurfaceVariant else ink,
                    maxLines = if(inline)1 else 2, overflow = TextOverflow.Ellipsis)
            }
            if (action.selected) Icon(Icons.Default.Check, "Active", Modifier.size(17.dp), tint = ink)
        }
    }
}
