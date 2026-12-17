package com.inkslate.ink

import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The toolbar as somewhere to drop a selection: let go over it and the selection is deleted.
 *
 * The bar says where it is ([boundsInWindow], window pixels, as the clipboard tray does) and
 * shows [armed] while something held would be deleted on release. The clipboard tray inside the
 * bar keeps its own meaning - dropping there copies - and is asked first.
 */
class ToolbarDrop {
    var boundsInWindow: RectF? = null
    var armed by mutableStateOf(false)
}
