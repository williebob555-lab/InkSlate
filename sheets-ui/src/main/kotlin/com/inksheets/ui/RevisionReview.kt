package com.inksheets.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inksheets.core.Part
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun RevisionReview(state:SheetsState,part:Part,file:File,onClose:()->Unit,
                            keepMine:()->Unit,keepBoth:()->Unit,replace:(EditionCheck)->Unit) {
    val path=state.fileOf(part.file)
    var report by remember(file,path) { mutableStateOf<EditionCheck?>(null) }
    var failure by remember(file,path) { mutableStateOf<String?>(null) }
    LaunchedEffect(path,file) {
        try {
            report=withContext(Dispatchers.IO) {
                val original=checkNotNull(path) { "Original not found" }
                check(original !in state.openFiles) { "Close the open part first." }
                inspectRevision(state.platform,original,file)
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { failure=e.message ?: "Unable to compare files" }
    }
    val check=report
    SheetDialog("Review revision",onDismiss=onClose,wide=true,buttons={
        TextButton(onClick=onClose){Text("Cancel")}
        TextButton(onClick=keepMine){Text("Keep mine")}
        TextButton(onClick=keepBoth){Text("Keep both")}
        TextButton(enabled=check!=null && check.issue==null,onClick={check?.let(replace)}) {Text("Replace")}
    }) {
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            val reason=failure ?: check?.issue
            when {
                reason!=null -> Text("$reason Keep both to preserve the original.",color=MaterialTheme.colorScheme.error)
                check==null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> Text("${check.pages} pages · ${check.marks} marks to carry over. The previous file goes to Recently deleted for 30 days.")
            }
            if(check!=null) Row(Modifier.fillMaxWidth().weight(1f,fill=false),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("Original" to check.before,"Revision" to check.after).forEach { (title,image) ->
                    Column(Modifier.weight(1f)) {
                        Text("$title · p. ${check.sample+1}",style=MaterialTheme.typography.labelMedium)
                        image?.let { Image(it,title,Modifier.fillMaxWidth().heightIn(max=360.dp)) }
                    }
                }
            }
        }
    }
}
