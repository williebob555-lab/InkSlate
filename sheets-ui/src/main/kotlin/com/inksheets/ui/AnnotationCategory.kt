package com.inksheets.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.inkslate.core.Perform
import com.inkslate.core.PerformAction

/** Annotation controls live as a peer of Timing, Recording and Score, not as a permanent footer. */
@Composable
internal fun AnnotationCategory(state: SheetsState) {
    var adding by remember { mutableStateOf(false) }
    val toolsOut=Perform.isOn!=null && !Perform.on(PerformAction.FULLSCREEN)
    val marked=state.bookmarkHere()!=null
    FittedTools(listOf(
        Shortcut("Pen",Icons.Default.Edit,Perform.on(PerformAction.PEN)){Perform.run(PerformAction.PEN)},
        Shortcut("Highlight",Icons.Default.BorderColor,Perform.on(PerformAction.HIGHLIGHTER)){Perform.run(PerformAction.HIGHLIGHTER)},
        Shortcut("Erase",Icons.Default.CleaningServices,Perform.on(PerformAction.ERASER),"Eraser"){Perform.run(PerformAction.ERASER)},
        Shortcut("Undo",Icons.AutoMirrored.Filled.Undo){Perform.run(PerformAction.UNDO)},
        Shortcut("Redo",Icons.AutoMirrored.Filled.Redo){Perform.run(PerformAction.REDO)},
        Shortcut(if(toolsOut)"Hide tools" else "All tools",if(toolsOut)Icons.Default.Close else Icons.Default.Construction,toolsOut,
            if(toolsOut)"Hide the full annotation toolbar" else "Open the full annotation toolbar"){Perform.run(PerformAction.FULLSCREEN)},
        Shortcut(if(marked)"Unmark" else "Bookmark",if(marked)Icons.Default.Bookmark else Icons.Default.BookmarkBorder,marked,
            if(marked)"Remove bookmark from this page" else "Bookmark this page"){state.toggleBookmark()},
        Shortcut("To setlist",Icons.AutoMirrored.Filled.PlaylistAdd,description="Add this page to a setlist"){adding=true},
        Shortcut("Clear marks",Icons.Default.DeleteOutline,description="Clear markings"){state.clearingMarks=true}
    ))
    if(adding) SetlistChooserDialog(state,onChosen={ setlist ->
        adding=false
        state.current?.let { shown -> state.addPageToSetlist(setlist,shown,state.partShown()?.id,state.pageShown.first+1,state.bookmarkHere()?.excerptTitle) }
    },onDismiss={adding=false})
}
