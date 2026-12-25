package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.Setlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** One line of a set's check. [entry] is given where something is wrong with it. */
private class Checked(val title:String,val detail:String,val entry:com.inksheets.core.SetlistEntry?)

/** Snapshot entry choices on the UI thread. Never edit or relink the library during a check. */
@Composable
internal fun SetCheck(state:SheetsState,set:Setlist,close:()->Unit) {
    val entries=set.entries
    var repairing by remember { mutableStateOf<String?>(null) }
    val report by produceState<List<Checked>?>(null,entries,state.version,state.profile) {
        value=null
        val resolved=entries.map { e ->
            val song=state.library?.song(e.songId)
            val part=song?.let { state.entryPart(e,it) }
            Triple(song,part,part?.let { state.fileOf(it.file) })
        }
        value=withContext(Dispatchers.IO) {
            val counts=mutableMapOf<File,Int>()
            resolved.mapIndexed { index,(song,part,file) ->
                val e=entries[index]
                val start=e.page ?: part?.firstPage ?: 1
                val issue=when {
                    song==null -> "Song missing from the library"
                    part==null -> if(e.part!=null)"Selected part missing" else "No part to open"
                    file==null || !file.isFile -> "File missing: ${part.file}"
                    else -> {
                        val count=counts.getOrPut(file) { runCatching { state.platform.pageCount(file) }.getOrNull() ?: 0 }
                        when {
                            count<1 -> "Could not verify PDF: ${part.file}"
                            start !in (part.firstPage ?: 1)..minOf(count,part.lastPage ?: count) -> "Invalid start page $start"
                            (part.lastPage ?: count)>count -> "Part extends past page $count"
                            else -> null
                        }
                    }
                }
                val previous=resolved.getOrNull(index-1)?.second
                val change=previous?.instrument!=null && part?.instrument!=null && previous.instrument!=part.instrument
                Checked("${index+1}. ${e.label ?: song?.title ?: "Removed song"}",
                    issue ?: (if(change)"Switch to " else "")+partName(requireNotNull(part))+" · p. $start",e.takeIf { issue!=null })
            }
        }
    }
    val fixing=entries.firstOrNull { it.id==repairing }
    if(fixing!=null) {
        SheetDialog("Repair ${fixing.label ?: state.library?.song(fixing.songId)?.title ?: "removed song"}",onDismiss=close,buttons={
            TextButton(onClick={repairing=null}){Text("Back to check")}
        }) { SetRepair(state,set.id,fixing) {repairing=null} }
        return
    }
    SheetDialog("Check set",onDismiss=close,buttons={TextButton(onClick=close){Text("Done")}}) {
        val rows=report
        if(rows==null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("${rows.size} entries · ${rows.count { it.entry!=null }} need attention",style=MaterialTheme.typography.titleSmall)
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("${row.title}\n${row.detail}",Modifier.weight(1f),color=if(row.entry!=null)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    row.entry?.let { e -> TextButton(onClick={repairing=e.id}){Text("Repair")} }
                }
            }
        }
    }
}
