package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.Setlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Snapshot entry choices on the UI thread. Never edit or relink the library during a check. */
@Composable
internal fun SetCheck(state:SheetsState,set:Setlist,close:()->Unit) {
    val entries=set.entries
    val report by produceState<List<Pair<String,Boolean>>?>(null,entries,state.version,state.profile) {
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
                    song==null -> "Song missing"
                    part==null || (e.part!=null && part.id!=e.part) -> "Selected part missing"
                    file==null || !file.isFile -> "File missing"
                    else -> {
                        val count=counts.getOrPut(file) { runCatching { state.platform.pageCount(file) }.getOrNull() ?: 0 }
                        when {
                            count<1 -> "Could not verify PDF"
                            start !in (part.firstPage ?: 1)..minOf(count,part.lastPage ?: count) -> "Invalid start page $start"
                            (part.lastPage ?: count)>count -> "Part extends past page $count"
                            else -> null
                        }
                    }
                }
                val previous=resolved.getOrNull(index-1)?.second
                val change=previous?.instrument!=null && part?.instrument!=null && previous.instrument!=part.instrument
                val title="${index+1}. ${e.label ?: song?.title ?: "Removed song"}"
                val detail=issue ?: (if(change)"Switch to " else "")+partName(requireNotNull(part))+" · p. $start"
                "$title\n$detail" to (issue!=null)
            }
        }
    }
    SheetDialog("Check set",onDismiss=close,buttons={TextButton(onClick=close){Text("Done")}}) {
        val rows=report
        if(rows==null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("${rows.size} entries · ${rows.count { it.second }} need attention",style=MaterialTheme.typography.titleSmall)
            rows.forEach { (text,problem) ->
                Text(text,color=if(problem)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
