package com.inksheets.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import com.inkslate.core.PerformAction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inkslate.core.Perform

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun RehearsalTools(state:SheetsState) {
    val path=state.currentPath.orEmpty()
    val part=state.partShown()
    val book=state.rehearsalForPart() ?: remember(state){ Rehearsal(state.platform,"preview") }
    val (current,count)=state.pageShown
    val range=(part?.firstPage ?: 1)..minOf(part?.lastPage ?: count,count)
    val page=current+1
    var panel by remember(book) { mutableStateOf("") }
    val close={panel=""}
    fun jump(to:Int) {
        if(to !in range || Perform.jumpTo==null) return
        book.stop()
        book.rememberPage(page)
        Perform.jumpTo?.invoke(path,to-1)
        close()
    }
    val tools=buildList {
        add(Shortcut("Jump",Icons.Default.Search,group="Go to"){panel="Jump"})
        add(Shortcut("Mark page",Icons.Default.BookmarkBorder,group="Marks and order"){panel="Mark page"})
        if(book.sequence.isEmpty()) add(Shortcut("Page order",Icons.Default.Repeat,group="Marks and order"){panel="Page order"})
        else add(Shortcut("Stop ${book.index+1}/${book.sequence.size}",Icons.Default.Stop,true,group="Marks and order"){book.stop()})
        add(Shortcut("Page list",Icons.Default.GridView,group="More"){Perform.openPages?.invoke()})
        if(page<range.last) add(Shortcut("Split turn",Icons.Default.Splitscreen,book.split(page)!=null,group="Marks and order"){panel="Split turn"})
        if(state.listenTurns) add(Shortcut("Test Listen",Icons.Default.Hearing,Listener.testing,group="More"){panel="Test Listen"})
        book.recent.firstOrNull { it!=page && it in range }?.let { p ->
            add(Shortcut("Back to $p",Icons.AutoMirrored.Filled.ArrowBack,group="Go to"){jump(p)})
        }
        if(!state.shelf.compact) {
            add(Shortcut("Previous",Icons.AutoMirrored.Filled.NavigateBefore){Perform.run(PerformAction.PREVIOUS_PAGE)})
            add(Shortcut("Next",Icons.AutoMirrored.Filled.NavigateNext){Perform.run(PerformAction.NEXT_PAGE)})
        }
        add(Shortcut("First",Icons.Default.FirstPage,group="Go to"){jump(range.first)})
        add(Shortcut("Last",Icons.Default.LastPage,group="Go to"){jump(range.last)})
    }
    if(state.shelf.compact) PagesTools(state,tools.sortedBy { listOf("Go to","Marks and order","More").indexOf(it.group) }) else FittedTools(tools)
    if(panel.isEmpty()) return
    var split by remember(book,page) { mutableStateOf(book.split(page) ?: 50) }
    var input by remember(panel) { mutableStateOf(if(panel=="Page order") book.order else "") }
    var number by remember(panel) { mutableStateOf("") }
    var error by remember(panel) { mutableStateOf<String?>(null) }
    val name=input.trim()
    val mark=book.marks.firstOrNull { it.name.equals(name,true) }
    val order=parseOrder(input,range)
    SheetDialog(panel,onDismiss=close,buttons={
        TextButton(onClick=close) {Text("Cancel")}
        when(panel) {
            "Split turn" -> {
                TextButton(onClick={book.setSplit(page,null);close()}) {Text("Off")}
                TextButton(onClick={book.setSplit(page,split);close()}) {Text("Save")}
            }
            "Test Listen" -> TextButton(enabled=!Listener.active || Listener.testing,onClick={
                if(Listener.testing) Listener.stop(state) else Listener.start(state,trial=true)
                close()
            }) {Text(if(Listener.testing)"Stop test" else "Start test")}
            "Mark page" -> TextButton(enabled=name.isNotEmpty() && name.any(Char::isLetter) && page in range &&
                (number.isEmpty() || (number.toIntOrNull() ?: 0)>0),onClick={
                book.update(name,Landmark(name,page,number.toIntOrNull()))
                close()
            }) {Text(if(mark==null) "Save" else "Replace")}
            "Page order" -> TextButton(enabled=order!=null && !Listener.active && !Recording.playing && Perform.jumpTo!=null,onClick={
                if(order!=null) {
                    book.start(order)
                    Perform.jumpTo?.invoke(path,order.first()-1)
                    close()
                }
            }) {Text("Start")}
            else -> TextButton(enabled=name.isNotEmpty(),onClick={
                val bar=barFor(name,book.marks)
                when {
                    mark!=null && mark.page !in range -> error="Page unavailable"
                    mark!=null -> jump(mark.page)
                    bar==null -> error="Use a saved name or a bar number. Offsets need a numbered mark."
                    ScoreTools.goTo(state,bar) -> { book.stop();book.rememberPage(page);close() }
                    else -> error=ScoreTools.said ?: "Bar unavailable"
                }
            }) {Text("Go")}
        }
    }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if(panel=="Split turn") {
                Text("Next reveals $split% of page ${page+1}. Next again completes the turn.",style=MaterialTheme.typography.labelSmall)
                Slider(split.toFloat(),{split=it.toInt()},valueRange=20f..80f,steps=11)
                return@Column
            }
            if(panel=="Test Listen") {
                Text("Listens as Follow my playing would and writes down when it would turn. It turns nothing. Times are the recording's.")
                Text(when { Listener.testing -> Listener.status ?: "Listening…";Listener.trialPath==path && Listener.predictions.isNotEmpty() -> "Last test: ${Listener.predictions.size} turns written down";else -> "Not started" },
                    style=MaterialTheme.typography.titleSmall)
                if(Listener.trialPath==path) Listener.predictions.forEach { (time,target) ->
                    Text("${dockClock(time)}  →  Page ${target+1}")
                }
                return@Column
            }
            val label=when(panel) {
                "Page order" -> "Pages ${range.first}–${range.last} · e.g. 1, 2, 1"
                "Mark page" -> "Name · p. $page"
                else -> "Landmark or bar · G, G − 4, 32"
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(input,{ value ->
                    input=if(panel=="Mark page") value.filter { it.isLetterOrDigit() || it==' ' }.take(32) else value.take(512)
                    error=null
                },label={Text(label,maxLines=1)},singleLine=true,modifier=Modifier.weight(1f))
                if(panel=="Mark page") OutlinedTextField(number,{number=it.filter(Char::isDigit).take(5)},
                    label={Text("Bar")},singleLine=true,modifier=Modifier.weight(.65f))
            }
            when(panel) {
                "Page order" -> if(Listener.active || Recording.playing) Text("Stop listening or playback first.")
                    else if(input.isNotBlank() && order==null) Text("Use valid pages, without adjacent duplicates.")
                "Mark page" -> Unit
                else -> {
                    error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                    if(book.recent.isNotEmpty()) androidx.compose.foundation.layout.FlowRow {
                        book.recent.filter { it in range && it!=page }.forEach { p ->
                            TextButton(onClick={jump(p)}) {Text("Page $p")}
                        }
                    }
                    book.marks.forEach { m ->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={jump(m.page)},enabled=m.page in range,modifier=Modifier.weight(1f)) {
                                Text("${m.name} · p. ${m.page}"+(m.bar?.let { " · bar $it" } ?: ""))
                            }
                            TextButton(onClick={book.update(m.name,null)}) {Text("Remove")}
                        }
                    }
                }
            }
        }
    }
}
