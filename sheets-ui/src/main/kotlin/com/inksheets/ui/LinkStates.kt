package com.inksheets.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How a connection - to a leader, a remote, a pedal, a watch - is getting on. Said the same way for all of them. */
internal enum class LinkPhase { SEARCHING, NONE_FOUND, CONNECTING, CONNECTED, DISCONNECTED, DENIED, FAILED, READY }

/** How long a search is given before it says nothing was found. Devices announce themselves every second or two. */
internal const val SEARCH_MS = 12_000L

/** One look round, given [SEARCH_MS]: over when nothing came of it, begun again by [again]. */
internal class LinkSearch {
    var attempt by mutableStateOf(0)
        private set
    var over by mutableStateOf(false)
        internal set
    fun again() { over = false; attempt++ }
}
@Composable
internal fun rememberLinkSearch(vararg keys: Any?): LinkSearch {
    val search = remember(*keys) { LinkSearch() }
    LaunchedEffect(search, search.attempt) { delay(SEARCH_MS); search.over = true }
    return search
}

/** What state a link is in, in words and a picture as well as a colour, and what can be done about it here. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkCard(phase: LinkPhase, title: String, detail: String? = null, modifier: Modifier = Modifier, actions: @Composable FlowRowScope.() -> Unit = {}) {
    val tint = when (phase) {
        LinkPhase.CONNECTED -> widgetColor(ShelfWidget.DEVICES)
        LinkPhase.DENIED, LinkPhase.FAILED -> MaterialTheme.colorScheme.error
        LinkPhase.DISCONNECTED -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (phase == LinkPhase.SEARCHING || phase == LinkPhase.CONNECTING) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = tint)
            else Icon(when (phase) {
                LinkPhase.CONNECTED -> Icons.Default.CheckCircle
                LinkPhase.DENIED -> Icons.Default.Lock
                LinkPhase.FAILED -> Icons.Default.ErrorOutline
                LinkPhase.READY -> Icons.Default.Sensors
                LinkPhase.NONE_FOUND -> Icons.Default.SearchOff
                else -> Icons.Default.LinkOff
            }, null, Modifier.size(20.dp), tint = tint)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

/** To the system's own page for this app's permissions, where there is one; and to try again once given. */
@Composable
internal fun DeniedActions(state: SheetsState, retry: () -> Unit) {
    state.platform.permissionSettings?.let { open -> Button(onClick = open) { Text("Open permissions") } }
    OutlinedButton(onClick = retry) { Text("Retry") }
}
