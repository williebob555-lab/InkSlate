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
    val marked=state.bookmarkHere()!=null
    val tools=markTools()+listOf(
        Shortcut(if(marked)"Unmark" else "Bookmark",if(marked)Icons.Default.Bookmark else Icons.Default.BookmarkBorder,marked,
            if(marked)"Remove bookmark from this page" else "Bookmark this page",group="This page"){state.toggleBookmark()},
        Shortcut("To setlist",Icons.AutoMirrored.Filled.PlaylistAdd,description="Add this page to a setlist",group="This page"){adding=true},
        Shortcut("Clear marks",Icons.Default.DeleteOutline,description="Clear markings",group="This page"){state.clearingMarks=true}
    )
    if(state.shelf.compact) CategoryTools(tools,widgetColor(ShelfWidget.ANNOTATION)) else FittedTools(tools)
    if(adding) SetlistChooserDialog(state,onChosen={ setlist ->
        adding=false
        state.current?.let { shown -> state.addPageToSetlist(setlist,shown,state.partShown()?.id,state.pageShown.first+1,state.bookmarkHere()?.excerptTitle) }
    },onDismiss={adding=false})
}
