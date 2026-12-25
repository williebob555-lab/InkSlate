package com.inksheets.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inksheets.core.ConnectedPeer
import com.inksheets.core.ConnectionStatus

/** What is connected, by what it is for: playing in a group, the two directions of a remote, and what is worn or trodden on. */
internal enum class ConnectionGroup(val label: String) { GROUP("Group"), REMOTE("Remote"), HANDS_FREE("Pedals and watch") }

/**
 * One thing to connect, and the one page that looks after it. The dock's tiles, All connections,
 * the Group category and Home all open these same pages. Opening one searches for nothing, takes no
 * role and drops nothing; closing it leaves every connection as it is.
 */
internal enum class ConnectionPage(val id: String, val label: String, val short: String, val icon: ImageVector, val group: ConnectionGroup) {
    LEAD("lead", "Lead", "Lead", Icons.Default.Campaign, ConnectionGroup.GROUP),
    FOLLOW("follow", "Follow", "Follow", Icons.Default.Groups, ConnectionGroup.GROUP),
    CONTROL("remote", "Use as remote", "Remote", Icons.Default.SettingsRemote, ConnectionGroup.REMOTE),
    RECEIVE("receive", "Receive controls", "Receive", Icons.Default.SystemUpdateAlt, ConnectionGroup.REMOTE),
    PEDALS("pedals", "Pedals", "Pedals", Icons.Default.Gamepad, ConnectionGroup.HANDS_FREE),
    WATCH("watch", "Watch", "Watch", Icons.Default.Watch, ConnectionGroup.HANDS_FREE);

    companion object {
        /** Every connection in one list. */
        const val ALL = "full"
        fun of(id: String?) = entries.firstOrNull { it.id == id }
        /** The group's own page: the one for the part this device has in it. */
        fun ofGroup(state: SheetsState) = if (state.companion.leading) LEAD else FOLLOW
    }
}

/** The remotes let in here, apart from the device this one controls. */
internal fun remotesHere(state: SheetsState): List<ConnectedPeer> = state.remote.connectedDevices.filterNot { it.id.startsWith("stand:") }

/** Whether it is really there, not merely wanted. */
internal fun connectionOn(state: SheetsState, page: ConnectionPage): Boolean = when (page) {
    ConnectionPage.LEAD -> state.companion.leading
    ConnectionPage.FOLLOW -> state.companion.following != null && state.companion.connected
    ConnectionPage.CONTROL -> state.remote.connected
    ConnectionPage.RECEIVE -> state.remote.hosting
    ConnectionPage.PEDALS -> state.controllers.devices.isNotEmpty()
    ConnectionPage.WATCH -> state.watch.watches.isNotEmpty()
}

/** How it stands, in a line. */
internal fun connectionStatus(state: SheetsState, page: ConnectionPage): String {
    val group = state.companion
    val remote = state.remote
    return when (page) {
        ConnectionPage.LEAD -> if (group.leading) "Leading, ${group.followers} connected" else "Turn everyone's pages from here"
        ConnectionPage.FOLLOW -> group.following?.let { name ->
            if (group.connected) "Following $name" else if (group.heardLeader) "Disconnected from $name" else "Connecting to $name"
        } ?: "Go where the leader goes"
        ConnectionPage.CONTROL -> remote.target?.let { t ->
            if (remote.connected) "Controlling ${t.name}" else if (remote.shown != null) "Disconnected from ${t.name}" else "Connecting to ${t.name}"
        } ?: "Turn another device's pages"
        ConnectionPage.RECEIVE -> {
            val here = if (remote.remotes > 0) remotesHere(state).filter { it.status == ConnectionStatus.CONNECTED } else emptyList()
            when {
                !remote.hosting -> "Off"
                here.size == 1 -> "${here[0].name} controls this device"
                here.size > 1 -> "${here.size} remotes control this device"
                else -> "Ready for a remote"
            }
        }
        ConnectionPage.PEDALS -> state.controllers.let { hub ->
            if (!hub.available) "Not available on this device" else if (!hub.on) "Off"
            else if (hub.devices.isEmpty()) "No pedal connected" else hub.devices.joinToString() + ", connected"
        }
        ConnectionPage.WATCH -> state.watch.let { w ->
            if (!w.available) "Needs Android with a watch paired" else if (!w.on) "Off"
            else if (w.watches.isEmpty()) (if (w.lookedAt == 0L) "Not looked for yet" else "No watch connected")
            else if (w.hello != null && System.currentTimeMillis() - w.helloAt < 30_000) "${w.watches.first()}, connected"
            else "${w.watches.first()}, not answering"
        }
    }
}

/** Every connection and how it stands, each opening its page. */
@Composable
internal fun AllConnections(state: SheetsState, onOpen: (ConnectionPage) -> Unit) {
    // What a watch or a remote last said grows old without anything else changing.
    var now by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); now++ } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("all-connections")) {
        ConnectionGroup.entries.forEach { group ->
            Text(group.label, Modifier.padding(top = 8.dp, bottom = 2.dp).semantics { heading() }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ConnectionPage.entries.filter { it.group == group }.forEach { page ->
                val on = connectionOn(state, page)
                val tint = if (on) widgetColor(ShelfWidget.DEVICES) else MaterialTheme.colorScheme.onSurfaceVariant
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onOpen(page) }.testTag("connection-${page.id}").padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(page.icon, null, Modifier.size(24.dp), tint = tint)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(page.label, style = MaterialTheme.typography.titleSmall)
                        Text(now.let { connectionStatus(state, page) }, style = MaterialTheme.typography.bodySmall, color = tint)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** The one page of [page], wherever it was opened from. [onGo]: gone to where the leader is, so out of the way. */
@Composable
internal fun ConnectionBody(state: SheetsState, page: ConnectionPage, onGo: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("connection-page-${page.id}").padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (page) {
            ConnectionPage.LEAD -> LeadPage(state)
            ConnectionPage.FOLLOW -> FollowPage(state, onGo)
            ConnectionPage.CONTROL -> ControlPage(state)
            ConnectionPage.RECEIVE -> HostSection(state)
            ConnectionPage.PEDALS -> ControllerSettings(state)
            ConnectionPage.WATCH -> WatchSettings(state)
        }
    }
}

/** Away from the dock (Home, or checking a reading): the same list and the same pages, in a panel. */
@Composable
internal fun ConnectionsDialog(state: SheetsState, start: ConnectionPage? = null, onClose: () -> Unit) {
    var page by remember { mutableStateOf(start) }
    val panel = LocalHomePanel.current != null
    val here = page
    // Home's panel has a way back of its own; a window has only its X, which closes it.
    SheetDialog(title = here?.label ?: "Connections", onDismiss = { if (panel && page != null) page = null else onClose() }, wide = true, movable = true) {
        Column(Modifier.fillMaxWidth()) {
            if (!panel && here != null) TextButton(onClick = { page = null }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("All connections")
            }
            Box(Modifier.weight(1f, fill = false)) {
                if (here == null) AllConnections(state) { page = it } else key(here) { ConnectionBody(state, here, onGo = onClose) }
            }
        }
    }
}

/** The dock's own row of them: named groups, everything else under "All connections", and who is here. */
@Composable
internal fun ConnectionTiles(state: SheetsState) {
    val focus = remember { FocusRequester() }
    val back = remember { state.connectionLeft }
    // Closed, a page gives the keyboard back to what opened it.
    LaunchedEffect(Unit) {
        if (back != null) { withFrameNanos { }; runCatching { focus.requestFocus() }; state.connectionLeft = null }
    }
    val scale = LocalDensity.current.fontScale
    fun tile(page: ConnectionPage) = Shortcut(page.label, page.icon, connectionOn(state, page), "${page.label}. ${connectionStatus(state, page)}", short = page.short,
        tint = if (connectionOn(state, page)) widgetColor(ShelfWidget.DEVICES) else null) { state.musicCategoryPage = page.id }
    fun Modifier.returning(id: String) = if (back == id) focusRequester(focus) else this
    val here = peers(state)
    val label: @Composable (ConnectionGroup) -> Unit = { group ->
        Text(group.label, Modifier.padding(start = 6.dp).semantics { heading() }, style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
    if (LocalMusicCategoryRail.current) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ConnectionGroup.entries.forEach { group ->
            Spacer(Modifier.height(6.dp)); label(group)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxWidth / 2
                Row { ConnectionPage.entries.filter { it.group == group }.forEach { DockTile(tile(it), width, Modifier.height((60 * scale.coerceIn(1f, 1.4f)).dp).returning(it.id)) } }
            }
        }
        TextButton(onClick = { state.musicCategoryPage = ConnectionPage.ALL }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).returning(ConnectionPage.ALL)) {
            Icon(Icons.Default.MoreHoriz, null); Spacer(Modifier.width(6.dp)); Text("All connections")
        }
        here.forEach { PeerCard(it, Modifier.fillMaxWidth().padding(vertical = 4.dp)) }
    } else Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            // The row while annotating is lower still: there the tiles need all of it.
            val named = maxHeight >= 64.dp
            val tall = maxHeight
            val width = dockTileWidth()
            DockScrollRow {
                ConnectionGroup.entries.forEachIndexed { i, group ->
                    if (i > 0) VerticalDivider(Modifier.height(tall * .7f).padding(horizontal = 3.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.height(tall)) {
                        if (named) label(group)
                        Row(Modifier.weight(1f)) {
                            ConnectionPage.entries.filter { it.group == group }.forEach { DockTile(tile(it), width, Modifier.fillMaxHeight().returning(it.id), twoLines = scale < 1.15f) }
                        }
                    }
                }
                // Whatever is here is named, with its part in things and whether it still answers.
                here.forEach { PeerCard(it, Modifier.widthIn(max = 200.dp)) }
            }
        }
        IconButton(onClick = { state.musicCategoryPage = ConnectionPage.ALL }, modifier = Modifier.size(48.dp).returning(ConnectionPage.ALL)) { Icon(Icons.Default.MoreHoriz, "All connections") }
    }
}

/** A player, a remote or a stand that is, or was, connected. */
@Composable
internal fun ConnectedDevice(peer: ConnectedPeer, role: String) {
    val good = peer.status == ConnectionStatus.CONNECTED
    val word = when (peer.status) { ConnectionStatus.CONNECTED -> "Connected"; ConnectionStatus.RECONNECTING -> "Reconnecting"; else -> "Disconnected" }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if ("Bluetooth" in peer.transport) Icons.Default.Bluetooth else Icons.Default.Devices, null, Modifier.size(20.dp),
            tint = if (good) widgetColor(ShelfWidget.DEVICES) else MaterialTheme.colorScheme.tertiary)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(peer.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$role · ${peer.transport} · $word · heartbeat ${((System.currentTimeMillis() - peer.lastHeard).coerceAtLeast(0) / 1000)}s ago",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
