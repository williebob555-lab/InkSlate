package com.inksheets.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction
import com.inksheets.core.Instruments

/**
 * Tools that belong together, boxed under their name. [open]: the whole page of them, which the
 * heading leads to; [spoken] is what the heading is called for someone who cannot see it.
 */
@Composable
internal fun DockSection(title:String,tint:Color,spoken:String=title,open:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=6.dp).testTag("dock-section-$title")) {
        Row(Modifier.fillMaxWidth().then(if(open!=null)Modifier.heightIn(min=40.dp).clickable(onClick=open).semantics(mergeDescendants=true) {contentDescription=spoken} else Modifier.heightIn(min=24.dp).semantics {heading()})
            .padding(start=6.dp,end=2.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,color=tint,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(open!=null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,Modifier.size(18.dp),tint=tint)
        }
        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerLowest,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.fillMaxWidth(),content=content)
        }
    }
}

/** The tools of a section in even columns, filled from the left, so each keeps its place. */
@Composable
internal fun SectionTiles(tools:List<Shortcut>) {
    val large=LocalDensity.current.fontScale>1.2f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val most=(maxWidth/64.dp).toInt().coerceAtLeast(1)
        // Three to a row while their names are short enough to be read there, or what room there is on a wide dock.
        val columns=if(large)2 else if(tools.all { it.title.length<=10 && it.detail==null })most.coerceAtMost(if(tools.size==4)2 else 3) else (maxWidth/104.dp).toInt().coerceAtLeast(2)
        val width=maxWidth/columns
        Column { tools.chunked(columns).forEach { row -> Row { row.forEach { DockTile(it,width,Modifier.height(if(large)64.dp else 54.dp),twoLines=true) } } } }
    }
}

/** One thing across the whole dock: what it is, how it stands, and into it. */
@Composable
internal fun SectionRow(label:String,icon:ImageVector,value:String?,tint:Color,spoken:String,opens:Boolean=true,action:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(onClick=action).semantics(mergeDescendants=true) {contentDescription=spoken}.padding(horizontal=10.dp,vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(20.dp),tint=tint)
        Column(Modifier.weight(1f).padding(horizontal=8.dp)) {
            Text(label,style=MaterialTheme.typography.labelLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(value!=null) Text(value,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        if(opens) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A tool page's own tools down the side: each group of them a section, those with no group first and unnamed. */
@Composable
internal fun GroupedTools(tools:List<Shortcut>,tint:Color) {
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        tools.groupBy { it.group }.forEach { (group,own) ->
            if(group==null) SectionTiles(own) else DockSection(group,tint) { SectionTiles(own) }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** Writing on the page, wherever it is offered. */
internal fun markTools():List<Shortcut> {
    val toolsOut=Perform.isOn!=null && !Perform.on(PerformAction.FULLSCREEN)
    return listOf(
        Shortcut("Pen",Icons.Default.Edit,Perform.on(PerformAction.PEN),group="Draw"){Perform.run(PerformAction.PEN)},
        Shortcut("Highlight",Icons.Default.BorderColor,Perform.on(PerformAction.HIGHLIGHTER),group="Draw"){Perform.run(PerformAction.HIGHLIGHTER)},
        Shortcut("Erase",Icons.Default.CleaningServices,Perform.on(PerformAction.ERASER),"Eraser",group="Draw"){Perform.run(PerformAction.ERASER)},
        Shortcut("Undo",Icons.AutoMirrored.Filled.Undo,group="Draw"){Perform.run(PerformAction.UNDO)},
        Shortcut("Redo",Icons.AutoMirrored.Filled.Redo,group="Draw"){Perform.run(PerformAction.REDO)},
        Shortcut(if(toolsOut)"Hide tools" else "All tools",if(toolsOut)Icons.Default.Close else Icons.Default.Construction,toolsOut,
            if(toolsOut)"Hide the full annotation toolbar" else "Open the full annotation toolbar",group="Draw"){Perform.run(PerformAction.FULLSCREEN)}
    )
}

private enum class RailSection(val title:String,vararg val widgets:ShelfWidget) {
    MUSIC("This music",ShelfWidget.PAGES,ShelfWidget.PARTS),
    MARK("Mark up",ShelfWidget.ANNOTATION),
    LISTEN("Listen",ShelfWidget.PLAYBACK,ShelfWidget.RECORDING),
    TIME("Time and tuning",ShelfWidget.TIMING),
    NOTES("Read notes",ShelfWidget.SCORE),
    TOGETHER("Connections",ShelfWidget.SESSION,ShelfWidget.DEVICES)
}

/**
 * The side dock at rest: the same named sections in the same places every time. What is playing
 * has its Pause at the foot, always in sight, so that starting something moves none of them.
 */
@Composable
internal fun RailSections(state:SheetsState,widgets:List<ShelfWidget>,position:Long) {
    val active=activeShortcuts(state,position)
    val extras=activeExtras(state)
    // An order the player chose is kept; hidden tools leave their section, and an empty section goes.
    val chosen=state.shelf.order.takeIf { it!=MusicShelfPreferences.decode(null) }
    val sections=RailSection.entries.filter { s -> s.widgets.any { it in widgets } || s==RailSection.MUSIC && state.listenTurns }
        .let { all -> if(chosen==null)all else all.sortedBy { s -> s.widgets.filter { it in widgets }.minOfOrNull { widgets.indexOf(it) } ?: 0 } }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag("rail-sections").padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            sections.forEach { section -> Section(state,section,widgets) }
        }
        HorizontalDivider()
        if(active.isNotEmpty()) Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh) {
            BoxWithConstraints(Modifier.fillMaxWidth().testTag("rail-now")) {
                val all=active+extras
                val width=maxWidth
                Column { all.chunked(4).forEach { row -> Row { row.forEach { DockTile(it,width/row.size,Modifier.height(56.dp),twoLines=true) } } } }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width=maxWidth/3
            Row {
                DockTile(Shortcut("Settings",Icons.Default.Settings,description="Reader settings"){state.expandMusicCategory(ShelfWidget.SETTINGS)},width,Modifier.height(48.dp))
                DockTile(Shortcut("Arrange",Icons.Default.Tune,description="Arrange workspace"){state.arrangingShelf=true},width,Modifier.height(48.dp))
                DockTile(Shortcut("Hide",Icons.Default.UnfoldLess,description="Hide music controls"){state.stripCollapsed=true},width,Modifier.height(48.dp))
            }
        }
    }
}

@Composable
private fun Section(state:SheetsState,section:RailSection,widgets:List<ShelfWidget>) {
    fun open(w:ShelfWidget) = state.expandMusicCategory(w)
    when(section) {
        RailSection.MUSIC -> DockSection(section.title,widgetColor(ShelfWidget.PAGES)) {
            if(ShelfWidget.PAGES in widgets) {
                val (page,count)=state.pageShown
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    IconButton({Perform.run(PerformAction.PREVIOUS_PAGE)},Modifier.size(48.dp)) {Icon(Icons.AutoMirrored.Filled.NavigateBefore,"Previous page")}
                    Column(Modifier.weight(1f).heightIn(min=48.dp).clickable { open(ShelfWidget.PAGES) }.semantics(mergeDescendants=true) {contentDescription="Pages. Page ${page+1} of $count"},
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                        Text("${page+1} / $count",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=1)
                        LinearProgressIndicator(progress={if(count>0)(page+1f)/count else 0f},color=widgetColor(ShelfWidget.PAGES),modifier=Modifier.width(72.dp).height(3.dp))
                    }
                    IconButton({Perform.run(PerformAction.NEXT_PAGE)},Modifier.size(48.dp)) {Icon(Icons.AutoMirrored.Filled.NavigateNext,"Next page")}
                }
            }
            // It turns these pages, so it is with them.
            if(state.listenTurns) {
                if(ShelfWidget.PAGES in widgets) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                SectionRow(if(Listener.active)"Following you" else "Follow my playing",Icons.Default.Hearing,if(Listener.active)"Turning your pages" else "Turns the pages",widgetColor(ShelfWidget.PAGES),
                    if(Listener.active)"Stop following my playing" else "Follow my playing and turn the pages",opens=false) { Listener.toggle(state) }
            }
            if((ShelfWidget.PAGES in widgets || state.listenTurns) && ShelfWidget.PARTS in widgets) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            if(ShelfWidget.PARTS in widgets) {
                val part=state.partShown()?.let { Instruments.partName(it) }
                SectionRow(part ?: "Choose part",Icons.Default.LibraryMusic,if(part!=null)"Part" else null,widgetColor(ShelfWidget.PARTS),if(part!=null)"Part: $part" else "Choose part") { open(ShelfWidget.PARTS) }
            }
        }
        RailSection.MARK -> DockSection(section.title,widgetColor(ShelfWidget.ANNOTATION),"Annotate: open the markup tools",{open(ShelfWidget.ANNOTATION)}) { SectionTiles(markTools()) }
        RailSection.LISTEN -> DockSection(section.title,widgetColor(ShelfWidget.PLAYBACK)) {
            if(ShelfWidget.PLAYBACK in widgets) {
                val play=directPlay(state)
                val sounding=Recording.session || ScoreTools.barNow()!=null
                // What plays is paused at the foot of the dock; this keeps its place, and says so.
                if(sounding) SectionRow("Playing",Icons.Default.GraphicEq,"Pause is below",widgetColor(if(Recording.session)ShelfWidget.RECORDING else ShelfWidget.PLAYBACK),
                    "Playing now: open its controls") { open(if(Recording.session)ShelfWidget.RECORDING else ShelfWidget.PLAYBACK) }
                else SectionRow("Play",play.icon,when(play.detail) { "Notes" -> "The notes, from this page";"Recording" -> "The recording";else -> "Nothing to play yet" },play.tint ?: widgetColor(ShelfWidget.PLAYBACK),
                    play.description ?: "Play",opens=false,action=play.action)
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            }
            SectionTiles(buildList {
                if(ShelfWidget.PLAYBACK in widgets) add(Shortcut("Playback",Icons.Default.PlayCircleOutline,description="Playback controls",tint=widgetColor(ShelfWidget.PLAYBACK)){open(ShelfWidget.PLAYBACK)})
                if(ShelfWidget.RECORDING in widgets) add(Shortcut("Recording",Icons.Default.Mic,tint=widgetColor(ShelfWidget.RECORDING)){open(ShelfWidget.RECORDING)})
            })
        }
        RailSection.TIME -> DockSection(section.title,widgetColor(ShelfWidget.TIMING)) {
            val running=SharedMetronome.running
            val tint=widgetColor(ShelfWidget.TIMING)
            SectionTiles(listOf(
                Shortcut("Click",if(running)Icons.Default.Stop else Icons.Default.PlayArrow,running,if(running)"Stop the click" else "Start the click",tint=tint){Click.toggle(state)},
                Shortcut("BPM",Icons.Default.Timer,description="Tempo, ${SharedMetronome.bpm.toInt()} BPM",glyph="${SharedMetronome.bpm.toInt()}",tint=tint){open(ShelfWidget.TIMING)},
                Shortcut("Tuner",Icons.Default.GraphicEq){state.expandMusicCategory(ShelfWidget.TIMING,"tuner")}
            ))
        }
        RailSection.NOTES -> DockSection(section.title,widgetColor(ShelfWidget.SCORE)) {
            val read=ScoreTools.scoreHere(state)?.hasRead(state.pageShown.first)==true
            SectionRow("Reading",Icons.Default.MusicNote,if(read)"This page is read" else "This page is not read",widgetColor(ShelfWidget.SCORE),"Reading") { ScoreTools.open=true;open(ShelfWidget.SCORE) }
        }
        RailSection.TOGETHER -> DockSection(section.title,widgetColor(ShelfWidget.DEVICES)) {
            val here=peers(state)
            if(ShelfWidget.SESSION in widgets) {
                SectionRow("Group",Icons.Default.Groups,if(state.companion.leading)"Leading" else state.companion.following?.let { "Following $it" },widgetColor(ShelfWidget.SESSION),"Group controls") { open(ShelfWidget.SESSION) }
                if(ShelfWidget.DEVICES in widgets) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            }
            if(ShelfWidget.DEVICES in widgets) {
                val lost=here.count { !it.good }
                SectionRow("Devices",Icons.Default.Devices,if(here.isEmpty())"Nothing connected" else if(lost>0)"$lost not answering" else "${here.size} connected",
                    if(lost>0)MaterialTheme.colorScheme.tertiary else widgetColor(ShelfWidget.DEVICES),
                    if(here.isEmpty())"Connections" else "Connections. "+here.joinToString { "${it.name}, ${it.role}, ${it.status}" }) { open(ShelfWidget.DEVICES) }
            }
        }
    }
}
