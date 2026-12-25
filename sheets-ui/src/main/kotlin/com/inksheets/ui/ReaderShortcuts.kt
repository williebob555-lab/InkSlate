package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.inksheets.core.Instruments
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction

/**
 * One control. [description] is what it is called aloud; [short] stands in for a title too long
 * for its tile; [glyph] is a number shown in place of the picture (a tempo, a page); [detail] and
 * [progress] say how something going on is getting on.
 */
internal class Shortcut(val title:String, val icon:ImageVector, val active:Boolean=false, val description:String?=null,
                        val enabled:Boolean=true, val short:String?=null, val glyph:String?=null, val detail:String?=null,
                        val tint:Color?=null, val progress:(()->Float)?=null, val plain:String?=null, val action:()->Unit)

/** A control of the row, and how soon it goes under More when there is no room: lowest stays longest. */
private class Ranked(val tool:Shortcut,val rank:Int)

/**
 * The compact dock at rest. Page, part, annotation and More always have a place, and whatever is
 * playing has its Pause; the rest are there as far as they fit at full size, and under More - one
 * list, with a way back - as far as they do not.
 */
@Composable
internal fun ReaderShortcuts(state:SheetsState, widgets:List<ShelfWidget>, rail:Boolean, position:Long=0L) {
    val active=activeShortcuts(state,position)
    val sounding=Recording.session || ScoreTools.barNow()!=null
    // The button that plays is the button that pauses, in one place.
    val transport=if(sounding)active.firstOrNull { it.progress!=null && it.detail!="Reading" } else null
    val others=active.filterNot { it===transport }

    @Composable fun build(roomy:Boolean):List<Ranked> = buildList {
        for (widget in widgets) {
            fun open() = state.expandMusicCategory(widget)
            when(widget) {
                ShelfWidget.PAGES -> {
                    val (page,count)=state.pageShown
                    add(Ranked(Shortcut("Previous",Icons.AutoMirrored.Filled.NavigateBefore,description="Previous page"){Perform.run(PerformAction.PREVIOUS_PAGE)},9))
                    add(Ranked(Shortcut("Pages",Icons.Default.GridView,description="Pages. Page ${page+1} of $count",glyph="${page+1} / $count",
                        progress=if(count>1){{(state.pageShown.first+1f)/state.pageShown.second.coerceAtLeast(1)}}else null,tint=null,action={open()}),0))
                    add(Ranked(Shortcut("Next",Icons.AutoMirrored.Filled.NavigateNext,description="Next page"){Perform.run(PerformAction.NEXT_PAGE)},9))
                }
                ShelfWidget.PARTS -> {
                    val part=state.partShown()
                    add(Ranked(Shortcut(part?.let { Instruments.partName(it) } ?: "Part",Icons.Default.LibraryMusic,
                        description=part?.let { "Part: "+Instruments.partName(it) } ?: "Choose part",short=part?.let(::shortPart),plain="Part",action={open()}),1))
                }
                ShelfWidget.PLAYBACK -> {
                    if(transport!=null) add(Ranked(transport,3)) else if(roomy) add(Ranked(directPlay(state),4))
                    add(Ranked(Shortcut("Playback",Icons.Default.PlayCircleOutline,description="Playback controls",tint=widgetColor(widget),action={open()}),5))
                }
                ShelfWidget.TIMING -> {
                    if(state.listenTurns) add(Ranked(Shortcut(if(Listener.active)"Stop following" else "Follow my playing",Icons.Default.Hearing,Listener.active,if(Listener.active)"Stop following my playing" else "Follow my playing and turn the pages",short=if(Listener.active)"Stop" else "Follow me"){Listener.toggle(state)},4))
                    add(Ranked(Shortcut("BPM",Icons.Default.Timer,description="Tempo, ${SharedMetronome.bpm.toInt()} BPM",glyph="${SharedMetronome.bpm.toInt()}",tint=widgetColor(widget),action={open()}),6))
                    add(Ranked(Shortcut("Tuner",Icons.Default.GraphicEq){state.expandMusicCategory(widget,"tuner")},8))
                }
                ShelfWidget.ANNOTATION -> add(Ranked(Shortcut("Annotate",Icons.Default.Edit,description="Annotate: open the markup tools",action={open()}),2))
                ShelfWidget.SESSION -> add(Ranked(Shortcut("Group",Icons.Default.Groups,description="Group controls",tint=widgetColor(widget),action={open()}),7))
                ShelfWidget.RECORDING -> add(Ranked(Shortcut("Recording",Icons.Default.Mic,tint=widgetColor(widget),action={open()}),10))
                ShelfWidget.SCORE -> add(Ranked(Shortcut("Reading",Icons.Default.MusicNote){ScoreTools.open=true;open()},12))
                ShelfWidget.DEVICES -> {
                    val here=peers(state)
                    add(Ranked(Shortcut("Connections",Icons.Default.Devices,short="Devices",tint=if(here.isEmpty())null else if(here.all { it.good })widgetColor(widget) else androidx.compose.material3.MaterialTheme.colorScheme.tertiary,
                        description=if(here.isEmpty())"Connections" else "Connections. "+here.joinToString { "${it.name}, ${it.role}, ${it.status}" },
                        detail=if(here.isEmpty())null else if(here.all { it.good })"On" else "Lost",action={open()}),13))
                }
                ShelfWidget.SETTINGS -> add(Ranked(Shortcut("Settings",Icons.Default.Settings,description="Reader settings",action={open()}),14))
            }
        }
        if(ShelfWidget.PLAYBACK !in widgets && transport!=null) add(Ranked(transport,3))
        others.forEachIndexed { i,tool -> add(Ranked(tool,if(i==0)3 else 4)) }
        activeExtras(state).forEach { add(Ranked(it,7)) }
        add(Ranked(Shortcut("Arrange",Icons.Default.Tune,description="Arrange workspace"){state.arrangingShelf=true},15))
        add(Ranked(Shortcut("Hide",Icons.Default.UnfoldLess,description="Hide music controls"){state.stripCollapsed=true},16))
    }

    if(rail) {
        // The same priorities downwards: what is always kept in the row is at the top here.
        val all=build(true)
        FittedTools(all.sortedBy { if(it.rank<=4)it.rank else 5 }.map { it.tool },2)
        return
    }
    state.platform.readerPanelBackHandler(state.moreReaderTools){state.moreReaderTools=false}
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tile=dockTileWidth()
        val fits=(maxWidth/tile).toInt()
        // Listen, where it is switched on, has a place beside the rest: six to a phone's width.
        val slots=if(state.listenTurns && fits<6)(maxWidth/(DOCK_TOUCH+12.dp)).toInt().coerceIn(4,6) else fits.coerceIn(if(active.isNotEmpty() && maxWidth>=DOCK_TOUCH*5)5 else 4,16)
        val all=build(maxWidth>=600.dp)
        val kept=all.sortedBy { it.rank }.take(if(all.size<=slots)slots else slots-1).toSet()
        val row=all.filter { it in kept }.map { it.tool }
        val rest=all.filterNot { it in kept }.sortedBy { if(it.rank<=8)it.rank else 9 }.map { it.tool }
        val height=maxHeight
        if(state.moreReaderTools && rest.isNotEmpty()) Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {
            DockTile(Shortcut("Back",Icons.AutoMirrored.Filled.ArrowBack){state.moreReaderTools=false},tile,Modifier.height(height))
            DockScrollRow(Modifier.weight(1f)) { rest.forEach { DockTile(it,tile,Modifier.height(height),twoLines=true) } }
        } else Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            val shown=if(rest.isEmpty())row else row+Shortcut("More",Icons.Default.MoreHoriz,description="More"){state.moreReaderTools=true}
            val width=minOf(128.dp,this@BoxWithConstraints.maxWidth/shown.size)
            shown.forEach { DockTile(it,width,Modifier.height(height),twoLines=true) }
        }
    }
}

/**
 * Full touch targets in the space there is: a grid where they fit; else one row that scrolls
 * sideways, or a grid that scrolls down. Nothing is behind a second More.
 */
@Composable
internal fun FittedTools(tools:List<Shortcut>, maxColumns:Int=10, top:Boolean=false) {
    if(tools.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tile=dockTileWidth()
        val cols=(maxWidth/tile).toInt().coerceIn(1,maxColumns)
        val rows=(maxHeight.value/52).toInt().coerceAtLeast(1)
        val height=maxHeight
        if(tools.size>cols && rows==1) {
            DockScrollRow { tools.forEach { DockTile(it,tile,Modifier.height(height)) } }
            return@BoxWithConstraints
        }
        val groups=tools.chunked(cols)
        val overflow=groups.size>rows
        val width=minOf(128.dp,maxWidth/minOf(cols,tools.size))
        val each=if(overflow)56.dp else minOf(68.dp,maxHeight/groups.size)
        Column(Modifier.fillMaxSize().then(if(overflow)Modifier.verticalScroll(rememberScrollState()) else Modifier),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=if(overflow || top)Arrangement.Top else Arrangement.Center) {
            for(group in groups) Row { for(tool in group) DockTile(tool,width,Modifier.height(each),twoLines=each>=60.dp) }
        }
    }
}
