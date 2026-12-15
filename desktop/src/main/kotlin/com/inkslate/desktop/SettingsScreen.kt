package com.inkslate.desktop

import kotlin.math.roundToInt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import com.inkslate.core.InputAction
import com.inkslate.core.InputBindings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.CopyNaming
import com.inkslate.core.InkFormat
import com.inkslate.core.SaveMode
import com.inkslate.core.SaveSettings
import com.inkslate.core.UpdateCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings.
 *
 * The Android screen, heading for heading: the save rules first, because they are what decides
 * what happens to a document on disk; then autosave, the stylus, this device, any files pinned to
 * their own rules, and updates.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, navigation: NavigationHooks) {
    navigation.back = onBack
    val categories = listOf("Music & library", "Appearance", "Saving", "Reading & annotation", "Devices", "Storage & files", "Updates & diagnostics")
    var category by remember { mutableStateOf(categories.first()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { pad ->
        if (AppFlavor.musicView) {
            com.inkslate.library.SettingsWorkspace(categories, category, { category = it }, Modifier.padding(pad)) {
                when (category) {
                    "Music & library" -> AppFlavor.settingsSection?.invoke()
                    "Appearance" -> { ThemeSection(); SizeSection() }
                    "Saving" -> SavingSection()
                    "Reading & annotation" -> { WhileOpenSection(); StylusSection() }
                    "Devices" -> { YourDevicesSection(); DeviceSection() }
                    "Storage & files" -> {
                        StorageSection()
                        com.inkslate.library.RecentlyDeletedSection(remember { DesktopLibrary(FileRepo()) })
                    }
                    "Updates & diagnostics" -> { UpdateSection(); DiagnosticsSection() }
                }
            }
        } else {
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            ThemeSection()
            SizeSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            AppFlavor.settingsSection?.let { it(); HorizontalDivider(Modifier.padding(top = 14.dp)) }
            SavingSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            // Anything deleted from Home, to put back - kept 30 days.
            com.inkslate.library.RecentlyDeletedSection(remember { DesktopLibrary(FileRepo()) })
            HorizontalDivider(Modifier.padding(top = 14.dp))
            YourDevicesSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            WhileOpenSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            StylusSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            DeviceSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            StorageSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            DiagnosticsSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            CompanionFilesSection()
            HorizontalDivider(Modifier.padding(top = 14.dp))
            UpdateSection()
        }
        }
    }
}


/**
 * The save rules, and the files that ignore them.
 *
 * These are the defaults. Any file can override them from the editor's own menu, and its rules
 * always win - which is why the overridden ones are listed here rather than being invisible.
 */
@Composable
private fun SavingSection() {
    val prefs = remember { SavePrefs() }
    var settings by remember { mutableStateOf(prefs.global()) }
    var overrides by remember { mutableStateOf(prefs.overriddenPaths()) }

    fun update(block: (SaveSettings) -> SaveSettings) {
        settings = block(settings).also { prefs.setGlobal(it) }
    }

    SectionHeader("Saving")

    ChoiceRow(
        "When I save",
        settings.mode.label,
        SaveMode.entries.map { it.label to it },
        subtitle = "Your handwriting goes into the document as you work, which is what carries it to your other devices. This is what pressing Save leaves behind."
    ) { update { s -> s.copy(mode = it) } }
    ChoiceRow(
        "Ink in exported PDFs",
        settings.inkFormat.label,
        InkFormat.entries.map { it.label to it },
        subtitle = settings.inkFormat.detail
    ) { update { s -> s.copy(inkFormat = it) } }

    if (settings.mode != SaveMode.OVERWRITE) {
        ChoiceRow(
            "Name copies by",
            settings.copyNaming.label,
            CopyNaming.entries.map { it.label to it }
        ) { update { s -> s.copy(copyNaming = it) } }

        if (settings.copyNaming == CopyNaming.SUFFIX) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                OutlinedTextField(
                    value = settings.copySuffix,
                    onValueChange = { update { s -> s.copy(copySuffix = it) } },
                    label = { Text("Suffix") },
                    singleLine = true,
                    supportingText = {
                        Text("homework.pdf becomes homework${settings.copySuffix}.pdf")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (settings.mode != SaveMode.COPY) {
        SwitchRow(
            "Ask before overwriting",
            "Overwriting is the one action here that can destroy something this app did not " +
                "create, so it asks unless you say not to.",
            settings.confirmOverwrite
        ) { update { s -> s.copy(confirmOverwrite = it) } }

        SwitchRow(
            "Keep a backup when overwriting",
            "The original is copied into ${DocumentExport.BACKUP_DIR} beside it first, keeping " +
                "the last 20. If the backup fails, the overwrite is refused.",
            settings.backupOnOverwrite
        ) { update { s -> s.copy(backupOnOverwrite = it) } }
    }

    SectionHeader("Autosave")
    SwitchRow(
        "Autosave annotations",
        "Keeps a working copy as you draw, in this machine's own storage. Your document is only " +
            "written when you save or leave it.",
        settings.autosave
    ) { update { s -> s.copy(autosave = it) } }

    if (settings.autosave) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(
                "Every ${settings.autosaveSeconds} seconds",
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = settings.autosaveSeconds.toFloat(),
                onValueChange = { update { s -> s.copy(autosaveSeconds = it.toInt()) } },
                valueRange = 5f..120f,
                steps = 22
            )
        }
    }

    if (overrides.isNotEmpty()) {
        SectionHeader("Files with their own rules")
        Text(
            "${overrides.size} file${if (overrides.size == 1) "" else "s"} ignore the defaults " +
                "above.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        overrides.forEach { path ->
            val o = prefs.overrideFor(path)
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            File(path).name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            o?.describe(settings)?.joinToString(" · ")
                                ?.ifEmpty { "Same as defaults" } ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = {
                        prefs.clearOverride(path)
                        overrides = prefs.overriddenPaths()
                    }) { Icon(Icons.Default.Close, "Reset to defaults") }
                }
            }
        }
        TextButton(
            onClick = { prefs.clearAllOverrides(); overrides = prefs.overriddenPaths() },
            modifier = Modifier.padding(horizontal = 12.dp)
        ) { Text("Reset all to defaults") }
    }
}

/**
 * The stylus, and where its button is actually configured.
 *
 * Deliberately not a dropdown here. A barrel button is a whole pen profile - tool, colour, brush
 * and width - which is the toolbar's job to edit, and a setting three screens away from the pen
 * it belongs to is a setting nobody finds.
 */
@Composable
private fun StylusSection() {
    SectionHeader("Stylus")
}

// ---- shared rows -------------------------------------------------------------

@Composable
private fun <T> ChoiceRow(
    title: String,
    current: String,
    options: List<Pair<String, T>>,
    subtitle: String? = null,
    onPick: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        // The menu opens from the button, not from the far edge of the row.
        Box {
            TextButton(onClick = { open = true }) { Text(current) }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                options.forEach { (label, value) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { onPick(value); open = false })
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun ThemeSection() {
    SectionHeader("Appearance")
    ChoiceRow(
        "Theme", Appearance.theme.label, com.inkslate.core.ThemeChoice.entries.map { it.label to it },
        subtitle = "System follows this computer. This changes the app around your pages, not the pages themselves."
    ) { Appearance.choose(it) }
}

/** How big everything is drawn: the screen's own scale, or bigger or smaller. */
@Composable
private fun SizeSection() {
    val javaScale = remember { UiScale.javaScale() }
    val now = UiScale.current(javaScale)
    val auto = UiScale.automatic(javaScale)
    fun pct(f: Float) = "${(f * 100).roundToInt()}%"
    SectionHeader("Size on screen")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            pct(now) + if (UiScale.chosen == null) " (automatic)" else "",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        OutlinedButton(onClick = { UiScale.step(now, -1) }, enabled = now > UiScale.MIN + 0.001f) { Text("Smaller") }
        OutlinedButton(onClick = { UiScale.step(now, 1) }, enabled = now < UiScale.MAX - 0.001f) { Text("Bigger") }
        if (UiScale.chosen != null) TextButton(onClick = { UiScale.choose(null) }) { Text("Automatic (${pct(auto)})") }
    }
    Text(
        "Ctrl+Shift+Plus and Ctrl+Shift+Minus change it anywhere; Ctrl+Shift+0 goes back to automatic." +
            if (AppDirs.isLinux) " Automatic is your desktop's scale" + (UiScale.desktopScale?.let { ", ${pct(it.toFloat())} (from ${UiScale.source})." } ?: " - it could not be read here, so choose one.") else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp)
    )
}

@Composable
private fun DeviceSection() {
    SectionHeader("This device")
    Text(
        "Device tag  ${DocumentIO.deviceTag()}",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp)
    )
}

@Composable
private fun StorageSection() {
    var tick by remember { mutableStateOf(0) }
    var summary by remember { mutableStateOf("Counting...") }

    LaunchedEffect(tick) {
        summary = withContext(Dispatchers.IO) {
            val dir = AppDirs.dir("working")
            val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
            val bytes = files.sumOf { it.length() }
            "${files.size} working ${if (files.size == 1) "copy" else "copies"}  ·  " +
                "${(bytes / 1024.0).let { "%.0f".format(it) }} KB"
        }
    }

    SectionHeader("Storage")
    Text(
        summary,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp)
    )
    TextButton(onClick = { tick++ }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Text("Refresh")
    }
}

// ---- your other devices ---------------------------------------------------------

/**
 * The direct link between your own devices.
 *
 * Off until you pair something, and it only ever talks to a device that has proved it knows a code
 * you read off this screen. What travels is handwriting and the news that a file was written -
 * never the files themselves, which carry on arriving the way they always have.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YourDevicesSection() {
    var tick by remember { mutableStateOf(0) }
    var enabled by remember { mutableStateOf(DesktopPeers.enabled()) }
    var discovery by remember { mutableStateOf(DesktopPeers.discoveryEnabled()) }
    var deviceName by remember { mutableStateOf(DesktopPeers.name()) }
    var pairingCode by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Connections come and go on their own threads; this is how the list stops being a snapshot
    // of the moment the screen opened.
    DisposableEffect(Unit) {
        DesktopPeers.onPeersChanged { tick++ }
        onDispose { DesktopPeers.onPeersChanged(null) }
    }

    val statuses = remember(tick, enabled) { DesktopPeers.statuses() }
    val nearby = remember(tick, discovery) { DesktopPeers.discovered }

    /** Pair from a scanned or pasted code: every address it lists is tried in turn. */
    fun pairFrom(text: String?) {
        val link = text?.let(com.inkslate.core.PairLink::parse)
        if (link == null) {
            message = if (text == null) null else "That is not a pairing code. Show one with \u201CPair a device to this one\u201D on the other device."
            return
        }
        address = link.hosts.first()
        code = link.code
        adding = true
        working = true
        scope.launch {
            var result: Result<com.inkslate.core.peer.PeerService.Peer> = Result.failure(IllegalStateException("no address answered"))
            for (host in link.hosts) {
                result = withContext(Dispatchers.IO) { DesktopPeers.pairWith(host, link.port, link.code) }
                if (result.isSuccess) break
            }
            working = false
            message = result.fold(onSuccess = { "Paired with ${it.name}" }, onFailure = { "Could not pair: ${it.message}" })
            if (result.isSuccess) {
                adding = false
                enabled = true
            }
            tick++
        }
    }

    SectionHeader("Your devices")

    // What this is, said once where it lives: people kept finding the section and not knowing.
    Text(
        "Links your own tablet and computer so handwriting appears on the other one as you " +
            "write, while the same file is open on both. The files themselves still travel " +
            "through your synced folder; this just makes the ink live." +
            if (AppFlavor.musicView) " Playing along with other people is different - that is \u201CPlay together\u201D on the Home screen, and needs no pairing." else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
    )

    SwitchRow(
        title = "Talk to my other devices",
        subtitle = "Listens on port ${DesktopPeers.port()}." +
            if (AppDirs.isWindows) " Windows will ask once to allow it." else "",
        checked = enabled
    ) {
        enabled = it
        DesktopPeers.setEnabled(it)
        tick++
    }

    if (enabled) {
        SwitchRow(
            title = "Also look on this network",
            subtitle = "Finds devices sitting on the same wifi, as well as the ones you have " +
                "given an address. Nothing is shared by being found.",
            checked = discovery
        ) {
            discovery = it
            DesktopPeers.setDiscoveryEnabled(it)
            tick++
        }

        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it; DesktopPeers.setName(it) },
                label = { Text("This device is called") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (statuses.isEmpty()) {
            Text(
                "No devices paired yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        } else {
            statuses.forEach { status ->
                androidx.compose.runtime.key(status.peer.tag) {
                    var testing by remember { mutableStateOf(false) }
                    var result by remember { mutableStateOf<com.inkslate.core.peer.PeerService.LinkCheck?>(null) }
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(status.peer.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        (if (status.connected) "Linked" else "Not linked") +
                                            "  \u00b7  ${status.peer.host}:${status.peer.port}" +
                                            status.version.takeIf { it.isNotBlank() }
                                                ?.let { "  \u00b7  InkSlate $it" }.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (status.connected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.error
                                    )
                                }
                                TextButton(
                                    enabled = !testing,
                                    onClick = {
                                        testing = true
                                        result = null
                                        scope.launch {
                                            result = withContext(Dispatchers.IO) {
                                                DesktopPeers.check(status.peer.tag)
                                            }
                                            testing = false
                                            tick++
                                        }
                                    }
                                ) { Text(if (testing) "Testing..." else "Test link") }
                                TextButton(onClick = { DesktopPeers.forget(status.peer.tag); tick++ }) {
                                    Text("Forget")
                                }
                            }
                            val shown = result
                            if (shown != null) {
                                Text(
                                    shown.headline,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (shown.ok) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                                Text(
                                    shown.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (!status.connected && status.problem != null) {
                                // Why, whenever it is known - "not linked" alone was a dead end.
                                Text(
                                    status.problem!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (nearby.isNotEmpty()) {
            Text(
                "On this network",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp)
            )
            nearby.forEach { seen ->
                Card(
                    onClick = { address = seen.address; code = ""; adding = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(seen.name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${seen.address}  ·  tap to pair",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Row(Modifier.padding(horizontal = 12.dp)) {
            TextButton(onClick = {
                val fresh = com.inkslate.core.peer.PeerFrames.newPairingCode()
                pairingCode = fresh
                DesktopPeers.offerPairing(fresh)
            }) { Text("Pair a device to this one") }
            TextButton(onClick = { address = ""; code = ""; adding = true }) {
                Text("Add a device")
            }
        }

        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
    }

    pairingCode?.let { shown ->
        AlertDialog(
            onDismissRequest = { pairingCode = null; DesktopPeers.stopOfferingPairing() },
            title = { Text("Pair a device") },
            text = {
                Column {
                    Text(
                        "On the other device, open Settings, choose \"Add a device\", and scan " +
                            "this code - or type this machine's address and the number below. It " +
                            "works for the next five minutes."
                    )
                    val link = com.inkslate.core.PairLink.of(
                        "inkslate", DesktopPeers.name(), com.inkslate.core.NetAddresses.mine(), DesktopPeers.port(), shown
                    )
                    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        QrCodeImage(link, 180.dp)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text("Scan this from the other device's \u201CAdd a device\u201D.", style = MaterialTheme.typography.bodySmall)
                            Text("Or type:", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp))
                            Text(com.inkslate.core.NetAddresses.mine().joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        shown,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.padding(top = 14.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { pairingCode = null }) { Text("Done") }
            }
        )
    }

    if (adding) {
        AlertDialog(
            onDismissRequest = { if (!working) adding = false },
            title = { Text("Add a device") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !working, onClick = { pairFrom(ClipboardQr.read()) }) { Text("Paste a code") }
                    }
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.filter(Char::isDigit).take(6) },
                        label = { Text("Code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    if (working) {
                        Row(
                            Modifier.padding(top = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                "  Introducing this device...",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !working && address.isNotBlank() && code.length >= 4,
                    onClick = {
                        working = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                DesktopPeers.pairWith(
                                    address.trim(), DesktopPeers.port(), code.trim()
                                )
                            }
                            working = false
                            message = result.fold(
                                onSuccess = { "Paired with ${it.name}" },
                                onFailure = { "Could not pair: ${it.message}" }
                            )
                            if (result.isSuccess) {
                                adding = false
                                enabled = true
                            }
                            tick++
                        }
                    }
                ) { Text("Pair") }
            },
            dismissButton = {
                TextButton(enabled = !working, onClick = { adding = false }) { Text("Cancel") }
            }
        )
    }
}

// ---- while a document is open --------------------------------------------------

/**
 * The two things that only matter while you are actually working in a document.
 *
 * Both live in the tool state rather than the save rules: they are about how the app behaves at
 * your desk, not about what happens to the file.
 */
@Composable
private fun WhileOpenSection() {
    val tools = rememberToolState()

    SectionHeader("While a document is open")

    SwitchRow(
        title = "Pick up where I left off",
        subtitle = "Reopen each document at the same place and zoom. Off, and every document " +
            "opens at the top.",
        checked = tools.rememberView
    ) { tools.rememberView = it }

    SwitchRow(
        title = "Keep the screen awake",
        subtitle = "The display will not blank or lock while you have a document open. It still " +
            "sleeps everywhere else.",
        checked = tools.keepScreenOn
    ) { tools.keepScreenOn = it }
}

// ---- companion files -----------------------------------------------------------

/**
 * The `.inkdoc` files an earlier version left beside documents.
 *
 * Same tidy-up as the tablet's, and the same reason for offering it rather than doing it quietly:
 * it rewrites the user's documents, which is not something to do without being asked.
 */
@Composable
private fun CompanionFilesSection() {
    var found by remember { mutableStateOf<List<File>?>(null) }
    var absorbing by remember { mutableStateOf(false) }
    var absorbed by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(0) }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    SectionHeader("Companion files")

    val list = found
    when {
        absorbing -> Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                "  Folding in $absorbed of ${list?.size ?: 0}...",
                style = MaterialTheme.typography.bodyMedium
            )
        }

        list == null -> TextButton(
            onClick = {
                scope.launch {
                    found = withContext(Dispatchers.IO) {
                        LegacyCompanions.find(FileRepo().libraryFolders())
                    }
                }
            },
            modifier = Modifier.padding(horizontal = 12.dp)
        ) { Text("Check for leftover companion files") }

        list.isEmpty() -> Text(
            if (absorbed > 0) {
                "Done. $absorbed document(s) now carry their own handwriting" +
                    (if (failed > 0) ", $failed could not be changed." else ".")
            } else {
                "None found. Nothing to tidy up."
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp)
        )

        else -> Column {
            Text(
                "${list.size} document(s) still have one.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp)
            )
            TextButton(
                onClick = { confirming = true },
                modifier = Modifier.padding(horizontal = 12.dp)
            ) { Text("Fold them into the documents") }
        }
    }

    if (confirming) {
        val count = found?.size ?: 0
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Fold in $count companion file(s)?") },
            text = {
                Text(
                    "Each document will be rewritten to carry its own handwriting, and its " +
                        "companion file removed.\n\nThe handwriting is copied into the document " +
                        "and read back before anything is deleted, so a document that will not " +
                        "take it keeps its companion file.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    val targets = found.orEmpty()
                    absorbing = true
                    absorbed = 0
                    failed = 0
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            for (f in targets) {
                                if (LegacyCompanions.absorb(f).isSuccess) absorbed++ else failed++
                            }
                        }
                        absorbing = false
                        found = withContext(Dispatchers.IO) {
                            LegacyCompanions.find(FileRepo().libraryFolders())
                        }
                    }
                }) { Text("Fold them in") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Cancel") }
            }
        )
    }
}

// ---- diagnostics -------------------------------------------------------------

/**
 * What the app has actually been doing, and anything that killed it.
 *
 * There is no crash reporting service behind a sideloaded build, so without this a bad afternoon is
 * just "it went wrong" with nothing to act on. The same three cards as Android, reading from the
 * same-shaped log, so a report from the tablet and one from the laptop can be compared line for
 * line.
 *
 * Problems are shown by default and the full log is a click away: a hundred routine "opened,
 * saved" lines are exactly what buries the one line that matters.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiagnosticsSection() {
    var tick by remember { mutableStateOf(0) }
    var showAllEvents by remember { mutableStateOf(false) }
    var crashes by remember { mutableStateOf(EventLog.crashReports()) }
    var viewingCrash by remember { mutableStateOf<String?>(null) }

    SectionHeader("Diagnostics")

    // ---- live rendering stats ----
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Rendering", style = MaterialTheme.typography.labelLarge)
            Text(
                remember(tick) { RenderStats.summary() },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
            TextButton(onClick = { RenderStats.reset(); tick++ }) { Text("Reset counters") }
        }
    }

    // ---- where the pointer lands ----
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Pointer", style = MaterialTheme.typography.labelLarge)
            Text(
                remember(tick) { PointerDiagnostics.verdict },
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                remember(tick) {
                    if (PenInput.active) {
                        "Pen and touch are being read from the system directly - " +
                            PenInput.latest +
                            if (X11Pointer.active) "\n" + X11Pointer.status else ""
                    } else {
                        "Pen and touch are not being read, so every device counts as a mouse."
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                remember(tick) { PointerDiagnostics.latest },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
            TextButton(onClick = { tick++ }) { Text("Refresh") }
        }
    }

    // ---- activity log ----
    val counts = remember(tick) { EventLog.counts() }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Activity log  (" + counts.third + " errors, " + counts.second +
                " warnings, " + counts.first + " info)",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { showAllEvents = !showAllEvents }) {
            Text(if (showAllEvents) "Problems only" else "Show all")
        }
    }

    val events = remember(tick, showAllEvents) {
        if (showAllEvents) EventLog.recent(80)
        else EventLog.recentOfAtLeast(EventLog.Level.WARN, 80)
    }
    if (events.isEmpty()) {
        Text(
            if (showAllEvents) "Nothing recorded yet." else "No warnings or errors recorded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
    } else {
        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column(Modifier.padding(10.dp)) {
                events.forEach { e ->
                    Text(
                        e.format(),
                        style = MaterialTheme.typography.labelSmall,
                        color = when (e.level) {
                            EventLog.Level.ERROR -> MaterialTheme.colorScheme.error
                            EventLog.Level.WARN -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
    Row(Modifier.padding(horizontal = 12.dp)) {
        TextButton(onClick = { tick++; crashes = EventLog.crashReports() }) { Text("Refresh") }
        TextButton(onClick = { EventLog.clear(); tick++ }) { Text("Clear log") }
    }

    // ---- crash reports ----
    Text(
        "Crash reports",
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp)
    )
    if (crashes.isEmpty()) {
        Text(
            "No crashes recorded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
    } else {
        crashes.forEach { f ->
            Card(
                onClick = { viewingCrash = runCatching { f.readText() }.getOrNull() },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(f.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        runCatching {
                            f.readText().lineSequence().firstOrNull {
                                it.contains("Exception") || it.contains("Error")
                            }?.trim().orEmpty()
                        }.getOrDefault(""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        TextButton(
            onClick = { EventLog.clearCrashReports(); crashes = EventLog.crashReports() },
            modifier = Modifier.padding(horizontal = 12.dp)
        ) { Text("Clear crash reports") }
    }

    Text(
        "Logs are also written to " + EventLog.fileLocation().parent + ".",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    )

    viewingCrash?.let { text ->
        AlertDialog(
            onDismissRequest = { viewingCrash = null },
            title = { Text("Crash report") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(text, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { TextButton(onClick = { viewingCrash = null }) { Text("Close") } }
        )
    }
}

// ---- updates -----------------------------------------------------------------

/** Where the update section currently is. Only one of these is on screen at once. */
private sealed interface Phase {
    data object Idle : Phase
    data object Checking : Phase
    data class UpToDate(val version: String) : Phase
    data class Found(val result: UpdateCheck.Result) : Phase
    data class Downloading(val progress: Float) : Phase
    data class Downloaded(val installer: File, val version: String) : Phase
    data class Failed(val message: String) : Phase
    data object Installing : Phase
    data class Installed(val version: String) : Phase
}

/**
 * "Check for updates", and the few steps that follow it.
 *
 * One button at a time, exactly as on Android and for the same reason: each step can fail for a
 * reason the person needs to read - no network, no release published yet, or an installer Windows
 * declines to run. Doing all three behind one button turns any of those into a spinner that stops.
 *
 * The version comparison and the download come from `:core`, unchanged. All this build does
 * differently is ask for the `.msi` instead of the `.apk`, and hand the file to Windows rather
 * than to Android's package installer.
 */
@Composable
private fun UpdateSection() {
    val scope = rememberCoroutineScope()
    val installed = remember { DesktopUpdates.installedVersion() }
    var phase by remember { mutableStateOf<Phase>(Phase.Idle) }

    // A download running when this screen goes away has nowhere to report to, so it is asked to
    // stop rather than left writing to a folder nobody will look at.
    var alive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { alive = false } }

    SectionHeader("Updates")
    Text(
        "Installed version $installed",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, top = 10.dp)
    )

    if (AppFlavor.name == "InkSheets") TextButton(
        onClick = { DesktopUpdates.openInBrowser("https://github.com/williebob555-lab/InkSlate/blob/main/docs/inksheets/TEST-BUILDS.md") },
        modifier = Modifier.padding(horizontal = 12.dp)
    ) { Text("Recent test-build changes") }

    var testBuilds by remember { mutableStateOf(DesktopUpdates.testChannelEnabled()) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text("Test builds", style = MaterialTheme.typography.bodyLarge)
        }
        Switch(
            checked = testBuilds,
            onCheckedChange = {
                testBuilds = it
                DesktopUpdates.setTestChannel(it)
                // The last answer was for the other channel, so it is no longer an answer.
                phase = Phase.Idle
            }
        )
    }

    when (val current = phase) {
        is Phase.Idle -> TextButton(
            onClick = {
                phase = Phase.Checking
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        UpdateCheck.check(installed, DesktopUpdates.platform, DesktopUpdates.channel(), AppFlavor.name)
                    }
                    phase = when (result) {
                        is UpdateCheck.Result.UpToDate -> Phase.UpToDate(result.installed.toString())
                        is UpdateCheck.Result.Failed -> Phase.Failed(result.message)
                        else -> Phase.Found(result)
                    }
                }
            },
            modifier = Modifier.padding(horizontal = 12.dp)
        ) { Text("Check for updates") }

        is Phase.Checking -> Busy("Asking GitHub...")

        is Phase.UpToDate -> Column {
            Text(
                "This is the newest published build.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp)
            )
            TextButton(
                onClick = { phase = Phase.Idle },
                modifier = Modifier.padding(horizontal = 12.dp)
            ) { Text("Check again") }
        }

        is Phase.Found -> when (val found = current.result) {
            is UpdateCheck.Result.Available -> Column {
                Text(
                    "Version ${found.release.version} is available.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp)
                )
                Text(
                    "${found.download.name}  ·  " +
                        "${found.download.sizeBytes / (1024 * 1024)} MB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp)
                )
                TextButton(
                    onClick = {
                        phase = Phase.Downloading(-1f)
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    UpdateCheck.download(
                                        asset = found.download,
                                        destination = File(
                                            DesktopUpdates.downloadDir(), found.download.name
                                        ),
                                        shouldContinue = { alive },
                                        onProgress = { p -> phase = Phase.Downloading(p) }
                                    )
                                }
                            }.fold(
                                onSuccess = {
                                    DesktopUpdates.keepOnly(it)
                                    phase = Phase.Downloaded(
                                        it, found.release.version.toString()
                                    )
                                },
                                onFailure = {
                                    phase = Phase.Failed(it.message ?: "The download failed.")
                                }
                            )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Download the installer") }
            }

            is UpdateCheck.Result.AvailableWithoutDownload -> Column {
                Text(
                    "Version ${found.release.version} is published, but that release does not " +
                        "carry an installer for this system.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp)
                )
                TextButton(
                    onClick = { phase = Phase.Idle },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Check again") }
            }

            else -> TextButton(
                onClick = { phase = Phase.Idle },
                modifier = Modifier.padding(horizontal = 12.dp)
            ) { Text("Check again") }
        }

        is Phase.Downloading ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Downloading...", style = MaterialTheme.typography.bodyMedium)
                if (current.progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { current.progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            }

        is Phase.Downloaded -> Column {
            Text(
                "Version ${current.version} has been downloaded.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp)
            )
            Text(
                if (AppDirs.isLinux) {
                    "Installing asks for your password, then replaces ${AppFlavor.name} in place. " +
                        "The new version starts the next time ${AppFlavor.name} is opened."
                } else {
                    "Opening it hands the installer to Windows, which will ask for its own " +
                        "confirmation. Close ${AppFlavor.name} first: an installer cannot replace files the " +
                        "running application still has open."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            Row {
                TextButton(
                    onClick = {
                        if (AppDirs.isLinux) {
                            phase = Phase.Installing
                            scope.launch {
                                val done = withContext(Dispatchers.IO) {
                                    runCatching { DesktopUpdates.open(current.installer) }
                                }
                                phase = done.fold(
                                    onSuccess = { Phase.Installed(current.version) },
                                    onFailure = { Phase.Failed(it.message ?: "The package would not install.") }
                                )
                            }
                        } else {
                            runCatching { DesktopUpdates.open(current.installer) }.onFailure {
                                phase = Phase.Failed(
                                    it.message ?: "Windows would not open the installer."
                                )
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text(if (AppDirs.isLinux) "Install" else "Open the installer") }
                TextButton(
                    onClick = {
                        runCatching {
                            DesktopUpdates.reveal(current.installer)
                        }
                    }
                ) { Text(if (AppDirs.isLinux) "Show in folder" else "Show in Explorer") }
            }
        }

        is Phase.Installing -> Busy("Installing...")

        is Phase.Installed -> Text(
            "Version ${current.version} is installed. Close and reopen ${AppFlavor.name} to start using it.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp)
        )

        is Phase.Failed -> Column {
            Text(
                current.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp)
            )
            Row {
                TextButton(
                    onClick = { phase = Phase.Idle },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Try again") }
                TextButton(onClick = { DesktopUpdates.openInBrowser(UpdateCheck.RELEASES_URL) }) {
                    Text("Open releases page")
                }
            }
        }
    }

    // Always here, not only when something has gone wrong. It is where every build comes from,
    // where the older ones stay, and the one thing to reach for when the app itself cannot.
    // Both apps are published together, so the downloads page is the same for each.
    TextButton(
        onClick = { DesktopUpdates.openInBrowser(UpdateCheck.RELEASES_URL) },
        modifier = Modifier.padding(horizontal = 12.dp)
    ) { Text("${AppFlavor.name} downloads") }
}

@Composable
private fun Busy(label: String) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

// Shared by every heading on this screen, so they are styled once - and styled the same as the
// Android screen's, which is the whole point.
@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)
    )
}
