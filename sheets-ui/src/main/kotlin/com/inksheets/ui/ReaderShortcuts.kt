package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inksheets.core.Instruments
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction

internal class Shortcut(val title:String, val icon:ImageVector, val active:Boolean=false, val description:String?=null,
                        val enabled:Boolean=true, val action:()->Unit)

/** Always reserve the last slot for overflow, including on a narrow phone. */
@Composable
internal fun ReaderShortcuts(state:SheetsState, widgets:List<ShelfWidget>, rail:Boolean) {
    val tools = buildList {
        if(state.listenTurns && ShelfWidget.TIMING in widgets) {
            add(Shortcut(if(Listener.active)"Stop Listen" else "Listen",Icons.Default.Hearing,Listener.active,"Listen and turn the pages"){Listener.toggle(state)})
        }
        for (widget in widgets) {
            fun open() = state.expandMusicCategory(widget)
            when(widget) {
                ShelfWidget.PAGES -> {
                    add(Shortcut("Previous",Icons.AutoMirrored.Filled.NavigateBefore){Perform.run(PerformAction.PREVIOUS_PAGE)})
                    add(Shortcut("${state.pageShown.first+1} / ${state.pageShown.second}",Icons.Default.GridView,action=::open))
                    add(Shortcut("Next",Icons.AutoMirrored.Filled.NavigateNext){Perform.run(PerformAction.NEXT_PAGE)})
                }
                ShelfWidget.PARTS -> add(Shortcut(state.partShown()?.let { Instruments.partName(it) } ?: "Part",Icons.Default.LibraryMusic,action=::open))
                ShelfWidget.PLAYBACK -> add(Shortcut("Playback",Icons.Default.PlayArrow,action=::open))
                ShelfWidget.TIMING -> {
                    add(Shortcut("${SharedMetronome.bpm.toInt()} BPM",Icons.Default.Timer,description="Timing settings",action=::open))
                    add(Shortcut("Tuner",Icons.Default.GraphicEq){state.expandMusicCategory(widget,"tuner")})
                }
                ShelfWidget.ANNOTATION -> add(Shortcut("Annotate",Icons.Default.Edit,action=::open))
                ShelfWidget.SESSION -> add(Shortcut("Group",Icons.Default.Groups,action=::open))
                ShelfWidget.RECORDING -> add(Shortcut("Recording",Icons.Default.Mic,action=::open))
                ShelfWidget.SCORE -> add(Shortcut("Reading",Icons.Default.MusicNote){ScoreTools.open=true;open()})
                ShelfWidget.DEVICES -> add(Shortcut("Connections",Icons.Default.Devices,action=::open))
                ShelfWidget.SETTINGS -> add(Shortcut("Settings",Icons.Default.Settings,description="Reader settings",action=::open))
            }
        }
    }
    val actions=tools + listOf(
        Shortcut("Arrange",Icons.Default.Tune){state.arrangingShelf=true},
        Shortcut("Hide",Icons.Default.UnfoldLess){state.stripCollapsed=true}
    )
    if(rail) FittedTools(actions,2)
    else BoxWithConstraints(Modifier.fillMaxSize()) {
        val slots=(maxWidth.value/76).toInt().coerceIn(2,10)
        val nav=setOf(Icons.AutoMirrored.Filled.NavigateBefore,Icons.AutoMirrored.Filled.NavigateNext)
        val primary=if(slots<7) tools.filterNot { it.icon in nav } else tools
        val shown=primary.take(slots-1)
        if(state.moreReaderTools) {
            val more=actions.filterNot { it in shown }
            FittedTools(listOf(Shortcut("Back",Icons.AutoMirrored.Filled.ArrowBack){state.moreReaderTools=false})+more)
        } else FittedTools(shown+Shortcut("More",Icons.Default.MoreHoriz){state.moreReaderTools=true})
    }
}

/** Fit full touch targets in the available rectangle. Overflow is another fixed grid. */
@Composable
internal fun FittedTools(tools:List<Shortcut>, maxColumns:Int=10) {
    if(tools.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols=(maxWidth.value/76).toInt().coerceIn(1,maxColumns)
        val rows=(maxHeight.value/52).toInt().coerceAtLeast(1)
        val capacity=cols*rows
        val step=(capacity-1).coerceAtLeast(1)
        var start by remember(capacity,tools.size) { mutableStateOf(0) }
        val remaining=tools.drop(start)
        val visible=when {
            start==0 && tools.size<=capacity -> tools
            remaining.size<=step -> remaining+Shortcut("Back",Icons.AutoMirrored.Filled.ArrowBack){start=0}
            else -> remaining.take(step)+Shortcut("More",Icons.Default.MoreHoriz){start+=step}
        }
        val width=minOf(128.dp,maxWidth/minOf(cols,visible.size))
        val groups=visible.chunked(cols)
        val height=minOf(68.dp,maxHeight/groups.size)
        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            for(group in groups) Row {
                for(tool in group) {
                    Surface(onClick=tool.action,enabled=tool.enabled,modifier=Modifier.width(width).height(height),shape=MaterialTheme.shapes.small,
                        contentColor=MaterialTheme.colorScheme.onSurface.copy(alpha=if(tool.enabled)1f else .38f),
                        color=if(tool.active)MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent) {
                        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                            Icon(tool.icon,tool.description ?: tool.title,Modifier.size(20.dp))
                            Text(tool.title,style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
