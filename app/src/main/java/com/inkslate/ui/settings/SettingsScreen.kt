package com.inkslate.ui.settings

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import android.view.MotionEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkslate.core.StylusButtonAction
import com.inkslate.core.InkPoint
import com.inkslate.core.ScribbleErase
import com.inkslate.ui.editor.QuickWheelAction
import com.inkslate.data.CopyLocation
import com.inkslate.data.CopyNaming
import com.inkslate.data.AppPeers
import com.inkslate.data.CrashLog
import com.inkslate.data.EventLog
import com.inkslate.data.FileRepo
import com.inkslate.data.PerformanceDiagnostics
import com.inkslate.ink.*
import com.inkslate.ink.RenderStats
import com.inkslate.data.DeviceId
import com.inkslate.data.InkFormat
import com.inkslate.data.SaveMode
import com.inkslate.data.SavePrefs
import java.io.File
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import com.inkslate.data.DocumentRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val musicSettings = com.inkslate.AppFlavor.musicView
    val categories = com.inkslate.library.settingsCategories(musicSettings)
    var category by remember { mutableStateOf(categories.first()) }
    val context = LocalContext.current
    val prefs = remember { SavePrefs(context) }
    // The same store the editor's toolbar edits, so the stylus setting is one value everywhere.
    val tools = com.inkslate.ui.editor.rememberToolState(context)
    var settings by remember { mutableStateOf(prefs.global()) }
    var overrides by remember { mutableStateOf(prefs.overriddenPaths()) }
    var deviceLabel by remember { mutableStateOf(DeviceId.label(context)) }
    var crashes by remember { mutableStateOf(CrashLog.recent(context)) }
    var viewingCrash by remember { mutableStateOf<String?>(null) }
    var statsTick by remember { mutableStateOf(0) }
    var showAllEvents by remember { mutableStateOf(false) }
    var performanceCapture by remember { mutableStateOf(PerformanceDiagnostics.active) }
    var calibratingScribble by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Old-style companion files still sitting beside documents, and the tidy-up of them.
    var legacy by remember { mutableStateOf<List<java.io.File>?>(null) }
    var absorbing by remember { mutableStateOf(false) }
    var absorbed by remember { mutableStateOf(0) }
    var absorbFailed by remember { mutableStateOf(0) }
    var confirmAbsorb by remember { mutableStateOf(false) }
    val storageLines = remember(statsTick) {
        val ext = android.os.Environment.getExternalStorageDirectory()
        val freeGb = runCatching { ext.freeSpace / 1_073_741_824.0 }.getOrDefault(0.0)
        val totalGb = runCatching { ext.totalSpace / 1_073_741_824.0 }.getOrDefault(0.0)
        val libs = FileRepo(context).libraryFolders()
        listOf(
            "%.1f GB free of %.1f GB".format(freeGb, totalGb),
            libs.size.toString() + " folder(s) on Home"
        )
    }

    fun update(block: (com.inkslate.data.SaveSettings) -> com.inkslate.data.SaveSettings) {
        settings = block(settings).also { prefs.setGlobal(it) }
    }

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
        val body: @Composable () -> Unit = {
            if (category == "Music & library") {
            com.inkslate.AppFlavor.settingsSection?.let { it(); HorizontalDivider(Modifier.padding(top = 14.dp)) }
            }
            if (category == "Appearance") {
                SectionHeader("Appearance")
                ChoiceRow(
                    title = "Theme",
                    subtitle = "System follows your device. This changes the app around your pages, not the pages themselves.",
                    current = com.inkslate.ui.theme.Appearance.theme.label,
                    options = com.inkslate.core.ThemeChoice.entries.map { it.label to it }
                ) { com.inkslate.ui.theme.Appearance.choose(context, it) }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }
            if (category == "Saving") {
            SectionHeader("Saving")

            ChoiceRow(
                title = "When I save",
                subtitle = "Your handwriting goes into the document as you work, which is what carries it to your other devices. This is what pressing Save leaves behind.",
                current = settings.mode.label,
                options = SaveMode.entries.map { it.label to it }
            ) { update { s -> s.copy(mode = it) } }

            ChoiceRow(
                title = "Ink in exported PDFs",
                subtitle = settings.inkFormat.detail,
                current = settings.inkFormat.label,
                options = InkFormat.entries.map { it.label to it }
            ) { update { s -> s.copy(inkFormat = it) } }

            if (settings.mode != SaveMode.OVERWRITE) {
                ChoiceRow(
                    title = "Name copies by",
                    current = settings.copyNaming.label,
                    options = CopyNaming.entries.map { it.label to it }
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

                ChoiceRow(
                    title = "Put copies",
                    current = settings.copyLocation.label,
                    options = CopyLocation.entries.map { it.label to it }
                ) { update { s -> s.copy(copyLocation = it) } }
            }

            if (settings.mode != SaveMode.COPY) {
                SwitchRow(
                    "Confirm before overwriting",
                    "Ask once before writing over the file you opened.",
                    settings.confirmOverwrite
                ) { update { s -> s.copy(confirmOverwrite = it) } }

                SwitchRow(
                    "Keep backups when overwriting",
                    "Snapshots the original into a hidden folder first. Strongly recommended: " +
                        "it is the only way back if you overwrite a blank worksheet.",
                    settings.backupOnOverwrite
                ) { update { s -> s.copy(backupOnOverwrite = it) } }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Autosave")

            SwitchRow(
                "Autosave annotations",
                "Keeps a working copy as you draw, in the app's own storage. Your document is " +
                    "only written when you save or leave it.",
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

            }
            if (category == "Devices") {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                YourDevicesSection()
            }

            if (category == "Reading & annotation") {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("While a document is open")

            SwitchRow(
                title = "Pick up where I left off",
                subtitle = "Reopen each document at the same place and zoom. Off, and every " +
                    "document opens at the top.",
                checked = tools.rememberView
            ) { tools.rememberView = it; tools.persistNow() }

            SwitchRow(
                title = "Keep the screen on",
                subtitle = "The screen will not time out while you have a document open. It " +
                    "still turns off everywhere else.",
                checked = tools.keepScreenOn
            ) { tools.keepScreenOn = it; tools.persistNow() }

            SwitchRow(
                title = "Stay fullscreen on Home",
                subtitle = "Going Home from a fullscreen document keeps the status and navigation " +
                    "bars hidden. Off, Home always brings them back, and returning to a " +
                    "document goes fullscreen again.",
                checked = tools.fullscreenOnHome
            ) { tools.fullscreenOnHome = it; tools.persistNow() }

            ChoiceRow(
                title = "Dominant hand",
                subtitle = "Page controls sit on the opposite side so your writing hand does not cover them.",
                current = if (tools.rightHanded) "Right" else "Left",
                options = listOf("Right" to true, "Left" to false)
            ) { tools.rightHanded = it; tools.persistNow() }

            SwitchRow(
                title = "Crop blank page margins",
                subtitle = "Fit pages to their visible content instead of retaining blank PDF margins.",
                checked = tools.cropMargins
            ) { tools.cropMargins = it; tools.persistNow() }

            if (!musicSettings) {
                SwitchRow(
                    title = "Scrolling momentum",
                    subtitle = "Let a page continue moving after a finger flick.",
                    checked = tools.flingEnabled
                ) { tools.flingEnabled = it; tools.persistNow() }
                if (tools.flingEnabled) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Flick distance", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                when {
                                    tools.flingScale < .9f -> "Short"
                                    tools.flingScale < 1.6f -> "Normal"
                                    tools.flingScale < 2.5f -> "Long"
                                    else -> "Very long"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = tools.flingScale,
                            onValueChange = { tools.flingScale = it; tools.persistNow() },
                            valueRange = .5f..3.5f
                        )
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Advanced")
            SwitchRow(
                title = "Show Layers tab",
                subtitle = "Adjust layer visibility, opacity and where you write. Hiding the tab keeps your current settings.",
                checked = tools.showLayerMixer
            ) { tools.showMixerTab(it) }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Stylus")

            SwitchRow(
                title = "Pen button quick actions",
                subtitle = "Press the first barrel button to open a small wheel at the pen tip " +
                    "for your most-used tools.",
                checked = tools.quickActionWheel
            ) { tools.quickActionWheel = it; tools.persistNow() }

            Text(
                "Quick action wheel · choose up to ${QuickWheelAction.MAX_ACTIONS}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            ) {
                QuickWheelAction.CONFIGURABLE.forEach { action ->
                    val selected = action in tools.quickWheelActions
                    FilterChip(
                        selected = selected,
                        enabled = selected || tools.quickWheelActions.size < QuickWheelAction.MAX_ACTIONS,
                        onClick = { tools.setQuickWheelAction(action, !selected) },
                        label = { Text(action.label) }
                    )
                }
            }

            SwitchRow(
                title = "Scribble to erase",
                subtitle = "Scratch back and forth over existing ink to remove it. Ordinary " +
                    "writing is kept unless the gesture is clearly a scribble and crosses ink.",
                checked = tools.scribbleErase
            ) { tools.scribbleErase = it; tools.persistNow() }

            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                val sensitivityLabel = when {
                    tools.scribbleSensitivity < .2f -> "Very deliberate"
                    tools.scribbleSensitivity < .45f -> "Deliberate"
                    tools.scribbleSensitivity < .72f -> "Balanced"
                    tools.scribbleSensitivity < .94f -> "Quick"
                    else -> "Extremely sensitive"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Scribble sensitivity", modifier = Modifier.weight(1f))
                    Text(
                        sensitivityLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = { calibratingScribble = true }) { Text("Calibrate") }
                }
                Slider(
                    value = tools.scribbleSensitivity,
                    onValueChange = tools::updateScribbleSensitivity,
                    valueRange = 0f..1f,
                    enabled = tools.scribbleErase
                )
                Text(
                    "Minimum scratch speed: ${tools.scribbleMinimumSpeedDpPerSecond.roundToInt()} dp/s",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = tools.scribbleMinimumSpeedDpPerSecond,
                    onValueChange = tools::updateScribbleMinimumSpeed,
                    valueRange = ScribbleErase.MINIMUM_ALLOWED_SPEED_DP_PER_SECOND..ScribbleErase.MAXIMUM_ALLOWED_SPEED_DP_PER_SECOND,
                    enabled = tools.scribbleErase
                )
                Text(
                    "Low sensitivity requires a long seven-turn scratch. High sensitivity accepts a short " +
                        "two-turn scratch. Slow strokes stay ink regardless of shape. Calibrate at your natural " +
                        "scratch speed. Speed is measured on screen, independently of zoom. A scratch erases " +
                        "only where it crosses existing marks. Undo restores it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // The button is configured where it is used rather than here. A setting three
            // screens away from the pen it belongs to is a setting nobody finds, and a button is
            // now a whole pen profile - colour, brush and width included - which is the toolbar's
            // job to edit, not a dropdown's.
            Text(
                if (tools.button1Seen) {
                    "Your pen's button" + (if (tools.button2Seen) "s have" else " has") +
                        " a profile of its own in the toolbar - a second pen, with its own " +
                        "tool, colour and width. Reach it by tapping the Pen/Finger switch " +
                        "while holding the button.\n\nRight now, held, it " +
                        tools.stylusButton.detail.replaceFirstChar { it.lowercase() } + "."
                } else {
                    "If your stylus has a barrel button, tap the Pen/Finger switch in the " +
                        "toolbar while holding it. That reveals a profile for the button - a " +
                        "second pen with its own tool, colour and width - and it stays in the " +
                        "switch afterwards. Nothing appears here until a button reports itself, " +
                        "so a stylus without one never shows a control it cannot use."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            // There is deliberately no switch here to reveal the profile. Tapping the Pen/Finger
            // control with the barrel held is the only way in, so there is one gesture to learn
            // rather than a gesture and a settings toggle that do the same thing.

            Text(
                "The eraser end of the pen always erases.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )

            }
            if (category == "Devices") {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("This device")

            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                OutlinedTextField(
                    value = deviceLabel,
                    onValueChange = { deviceLabel = it; DeviceId.setLabel(context, it) },
                    label = { Text("Device name") },
                    singleLine = true,
                    supportingText = {
                        Text("Shown when a file was edited elsewhere and needs merging.")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                "Sync tag: ${DeviceId.get(context)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )

            }
            if (category == "Saving" && overrides.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionHeader("Files with their own rules")
                Text(
                    "${overrides.size} file${if (overrides.size == 1) "" else "s"} ignore the " +
                        "defaults above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )

                overrides.forEach { path ->
                    val o = prefs.overrideFor(path)
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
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
                            }) {
                                Icon(Icons.Default.Close, "Reset to defaults")
                            }
                        }
                    }
                }

                TextButton(
                    onClick = { prefs.clearAllOverrides(); overrides = prefs.overriddenPaths() },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Reset all to defaults") }
            }

            if (category == "Updates & diagnostics") {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Diagnostics")

            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Performance capture", style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (performanceCapture)
                            "Recording. Leave Settings, reproduce the freeze, then return here and stop."
                        else
                            "Records stage timings, delayed touch events, memory, frame gaps and the " +
                                "interface stack while it is blocked.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = {
                        if (performanceCapture) {
                            val report = PerformanceDiagnostics.stop(context)
                            performanceCapture = false
                            statsTick++
                            PerformanceDiagnostics.share(context, report)
                        } else {
                            PerformanceDiagnostics.start(context)
                            performanceCapture = true
                            showAllEvents = true
                            statsTick++
                        }
                    }) {
                        Text(if (performanceCapture) "Stop and share report" else "Start performance capture")
                    }
                }
            }

            // ---- live rendering stats ----
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Rendering", style = MaterialTheme.typography.labelLarge)
                    Text(
                        RenderStats.summary(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    TextButton(onClick = { RenderStats.reset(); statsTick++ }) {
                        Text("Reset counters")
                    }
                }
            }

            // ---- activity log ----
            val counts = remember(statsTick) { EventLog.counts() }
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

            val events = remember(statsTick, showAllEvents) {
                if (showAllEvents) EventLog.recent(80)
                else EventLog.recentOfAtLeast(EventLog.Level.WARN, 80)
            }
            if (events.isEmpty()) {
                Text(
                    if (showAllEvents) "Nothing recorded yet."
                    else "No warnings or errors recorded.",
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
                TextButton(onClick = { statsTick++ }) { Text("Refresh") }
                TextButton(onClick = { EventLog.clear(); statsTick++ }) { Text("Clear log") }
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
                    onClick = { CrashLog.clear(context); crashes = CrashLog.recent(context) },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Clear crash reports") }
            }

            }
            if (category == "Storage & files") {
            // ---- storage ----
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Storage", style = MaterialTheme.typography.labelLarge)
                    storageLines.forEach { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            // Anything deleted from Home, to put back - kept 30 days.
            com.inkslate.library.RecentlyDeletedSection(
                remember { com.inkslate.ui.home.AndroidLibrary(FileRepo(context), prefs) }
            )

            }
            if (!musicSettings && category == "Storage & files") {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader("Companion files")


            val found = legacy
            when {
                absorbing -> Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        "  Folding in $absorbed of ${found?.size ?: 0}...",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                found == null -> TextButton(
                    onClick = {
                        scope.launch {
                            legacy = withContext(Dispatchers.IO) {
                                DocumentRepo(context)
                                    .legacySidecars(FileRepo(context).libraryFolders())
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text("Check for leftover companion files") }

                found.isEmpty() -> Text(
                    if (absorbed > 0)
                        "Done. $absorbed document(s) now carry their own handwriting" +
                            (if (absorbFailed > 0) ", $absorbFailed could not be changed." else ".")
                    else "None found. Nothing to tidy up.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )

                else -> Column {
                    Text(
                        "${found.size} document(s) still have one.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 16.dp, top = 10.dp)
                    )
                    TextButton(
                        onClick = { confirmAbsorb = true },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) { Text("Fold them into the documents") }
                }
            }


            }
            if (category == "Devices") {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                PedalSection()
            }

            if (category == "Updates & diagnostics") {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            UpdateSection()
            }

            Box(Modifier.padding(24.dp))
        }
        com.inkslate.library.SettingsWorkspace(categories, category, { category = it }, Modifier.padding(pad), content = body)
    }

    if (confirmAbsorb) {
        val count = legacy?.size ?: 0
        AlertDialog(
            onDismissRequest = { confirmAbsorb = false },
            title = { Text("Fold in $count companion file(s)?") },
            text = {
                Text(
                    "Each document will be rewritten to carry its own handwriting, and its " +
                        "companion file removed.\n\n" +
                        "The handwriting is copied into the document " +
                        "and read back before anything is deleted, and a copy is kept in the " +
                        "app's history first. Any document that cannot be rewritten is left " +
                        "exactly as it is."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAbsorb = false
                    val targets = legacy.orEmpty()
                    scope.launch {
                        absorbing = true
                        absorbed = 0
                        absorbFailed = 0
                        val repo = DocumentRepo(context)
                        for (f in targets) {
                            val ok = withContext(Dispatchers.IO) { repo.absorbSidecar(f) }
                            if (ok.isSuccess) absorbed++ else absorbFailed++
                        }
                        legacy = withContext(Dispatchers.IO) {
                            repo.legacySidecars(FileRepo(context).libraryFolders())
                        }
                        absorbing = false
                    }
                }) { Text("Fold them in") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAbsorb = false }) { Text("Cancel") }
            }
        )
    }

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

    if (calibratingScribble) {
        ScribbleCalibrationDialog(
            current = tools.scribbleSensitivity,
            currentMinimumSpeed = tools.scribbleMinimumSpeedDpPerSecond,
            onApply = {
                tools.updateScribbleSensitivity(it.sensitivity)
                tools.updateScribbleMinimumSpeed(it.minimumSpeedDpPerSecond)
                tools.scribbleErase = true
                tools.persistNow()
                calibratingScribble = false
            },
            onDismiss = { calibratingScribble = false }
        )
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ScribbleCalibrationDialog(
    current: Float,
    currentMinimumSpeed: Float,
    onApply: (ScribbleErase.Calibration) -> Unit,
    onDismiss: () -> Unit
) {
    // Capture the same raw monotonic timestamps/history as the drawing view. Drag detectors start
    // after touch slop and omit pen-up duration, which would make calibration faster than runtime.
    val points = remember { mutableStateListOf<Offset>() }
    val motion = remember { ArrayList<ScribbleErase.MotionSample>() }
    var activePointerId by remember { mutableStateOf<Int?>(null) }
    var recommendation by remember { mutableStateOf<ScribbleErase.Calibration?>(null) }
    var observedSpeed by remember { mutableStateOf<Float?>(null) }
    var attempted by remember { mutableStateOf(false) }
    val density = LocalDensity.current.density
    fun capture(event: MotionEvent, index: Int) {
        for (h in 0 until event.historySize) {
            val x = event.getHistoricalX(index, h)
            val y = event.getHistoricalY(index, h)
            points.add(Offset(x, y))
            motion.add(ScribbleErase.MotionSample(x / density, y / density, event.getHistoricalEventTime(h)))
        }
        points.add(Offset(event.getX(index), event.getY(index)))
        motion.add(ScribbleErase.MotionSample(event.getX(index) / density, event.getY(index) / density, event.eventTime))
    }
    val guide = MaterialTheme.colorScheme.onSurface.copy(alpha = .42f)
    val ink = MaterialTheme.colorScheme.primary
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Calibrate scribble erase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Scratch quickly at your natural erasing speed across the line, then lift your pen. " +
                    "This measures both the shape and minimum speed; slow writing stays ink.")
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 180.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .pointerInteropFilter { event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    points.clear()
                                    motion.clear()
                                    activePointerId = event.getPointerId(0)
                                    recommendation = null
                                    observedSpeed = null
                                    attempted = false
                                    capture(event, 0)
                                }
                                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                                    val index = activePointerId?.let(event::findPointerIndex) ?: -1
                                    if (index >= 0) {
                                        capture(event, index)
                                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                                            attempted = true
                                            observedSpeed = ScribbleErase.speedDpPerSecond(motion)
                                            recommendation = ScribbleErase.calibrate(
                                                points.map { InkPoint(it.x / density, it.y / density, 1f) }, motion
                                            )
                                            activePointerId = null
                                        }
                                    }
                                }
                                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                                    points.clear()
                                    motion.clear()
                                    activePointerId = null
                                    recommendation = null
                                    observedSpeed = null
                                    attempted = false
                                }
                            }
                            true
                        }
                ) {
                    drawLine(
                        guide,
                        Offset(size.width * .18f, size.height * .5f),
                        Offset(size.width * .82f, size.height * .5f),
                        strokeWidth = 5f
                    )
                    points.zipWithNext().forEach { (a, b) ->
                        drawLine(ink, a, b, strokeWidth = 4f)
                    }
                }
                Text(
                    when {
                        recommendation != null -> "Measured: ${recommendation!!.observedSpeedDpPerSecond.roundToInt()} dp/s. " +
                            "Recommended: ${scribbleSensitivityLabel(recommendation!!.sensitivity)}, " +
                            "minimum ${recommendation!!.minimumSpeedDpPerSecond.roundToInt()} dp/s."
                        attempted && observedSpeed != null && observedSpeed!! < ScribbleErase.MINIMUM_ALLOWED_SPEED_DP_PER_SECOND ->
                            "That stroke was too slow (${observedSpeed!!.roundToInt()} dp/s). Try a quicker scratch."
                        attempted -> "That was not recognised. Try a quicker, tighter back-and-forth scratch."
                        else -> "Current: ${scribbleSensitivityLabel(current)}, minimum ${currentMinimumSpeed.roundToInt()} dp/s."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (attempted && recommendation == null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = recommendation != null,
                onClick = { recommendation?.let(onApply) }
            ) { Text("Use calibration") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private fun scribbleSensitivityLabel(value: Float): String = when {
    value < .2f -> "Very deliberate"
    value < .45f -> "Deliberate"
    value < .72f -> "Balanced"
    value < .94f -> "Quick"
    else -> "Extremely sensitive"
}

/**
 * The direct link between your own devices.
 *
 * Off until you pair something, and it only ever talks to a device that has proved it knows a code
 * read off one of these screens. What travels is handwriting and the news that a file was written -
 * never the files themselves, which carry on arriving the way they always have.
 */
@Composable
private fun YourDevicesSection() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var enabled by remember { mutableStateOf(AppPeers.enabled()) }
    var discovery by remember { mutableStateOf(AppPeers.discoveryEnabled()) }
    var pairingCode by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        AppPeers.onPeersChanged { tick++ }
        onDispose { AppPeers.onPeersChanged(null) }
    }

    val statuses = remember(tick, enabled) { AppPeers.statuses() }
    val nearby = remember(tick, discovery) { AppPeers.discovered }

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
                result = withContext(Dispatchers.IO) { AppPeers.pairWith(host, link.port, link.code) }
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
            if (com.inkslate.AppFlavor.musicView) " Playing along with other people is different - that is \u201CPlay together\u201D on the Home screen, and needs no pairing." else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
    )

    SwitchRow(
        "Talk to my other devices",
        "Only while this app is open, and only to devices you have paired with.",
        enabled
    ) {
        enabled = it
        AppPeers.setEnabled(it)
        tick++
    }

    if (enabled) {
        SwitchRow(
            "Also look on this network",
            "Finds devices on the same wifi, as well as the ones you have given an address. " +
                "Nothing is shared by being found.",
            discovery
        ) {
            discovery = it
            AppPeers.setDiscoveryEnabled(it)
            tick++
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
                                                AppPeers.check(status.peer.tag)
                                            }
                                            testing = false
                                            tick++
                                        }
                                    }
                                ) { Text(if (testing) "Testing..." else "Test link") }
                                TextButton(onClick = { AppPeers.forget(status.peer.tag); tick++ }) {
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
                AppPeers.offerPairing(fresh)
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
            onDismissRequest = { pairingCode = null; AppPeers.stopOfferingPairing() },
            title = { Text("Pair a device") },
            text = {
                Column {
                    Text(
                        "On the other device, open Settings, choose \u201CAdd a device\u201D, and " +
                            "scan this code - or type this tablet's address and the number below. " +
                            "It works for the next five minutes."
                    )
                    val link = com.inkslate.core.PairLink.of(
                        "inkslate", com.inkslate.data.DeviceId.label(context), com.inkslate.core.NetAddresses.mine(), AppPeers.port(), shown
                    )
                    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        com.inkslate.ui.QrCodeImage(link, 180.dp)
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
            confirmButton = { TextButton(onClick = { pairingCode = null }) { Text("Done") } }
        )
    }

    if (adding) {
        AlertDialog(
            onDismissRequest = { if (!working) adding = false },
            title = { Text("Add a device") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !working, onClick = { com.inkslate.ui.QrBits.scan(context) { pairFrom(it) } }) { Text("Scan a code") }
                        TextButton(enabled = !working, onClick = { pairFrom(com.inkslate.ui.QrBits.readClipboard(context)) }) { Text("Paste a code") }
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
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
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
                                AppPeers.pairWith(address.trim(), AppPeers.port(), code.trim())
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

// ---- pieces ------------------------------------------------------------------

// Shared with UpdateSection.kt so every heading on this screen is styled once.
@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)
    )
}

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
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { onPick(value); open = false }
                    )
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

/**
 * Page-turn pedals and keys: what each key does, and "press a pedal" to set a new one.
 *
 * Every pedal pairs as a keyboard, so there is nothing to set up for one that sends the usual
 * keys; this is for a pedal in a mode that sends something else, or for giving a second pedal a
 * job other than turning pages.
 */
@Composable
private fun PedalSection() {
    val context = LocalContext.current
    var table by remember { mutableStateOf(com.inkslate.data.PedalKeys.table(context)) }
    var waiting by remember { mutableStateOf(false) }
    var learned by remember { mutableStateOf<Int?>(null) }

    SectionHeader("Pedals and page keys")
    table.entries.sortedBy { it.value.ordinal }.forEach { (code, action) ->
        ChoiceRow(
            title = com.inkslate.data.PedalKeys.name(code),
            current = action.label,
            options = com.inkslate.core.PerformAction.entries.map { it.label to it } + ("Nothing" to null)
        ) { chosen ->
            com.inkslate.data.PedalKeys.bind(context, code, chosen)
            table = com.inkslate.data.PedalKeys.table(context)
        }
    }
    Row(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = {
            waiting = true
            com.inkslate.data.PedalKeys.learning = { code ->
                waiting = false
                learned = code
            }
        }) { Text(if (waiting) "Press the pedal now..." else "Add a pedal or key") }
        TextButton(onClick = {
            com.inkslate.data.PedalKeys.reset(context)
            table = com.inkslate.data.PedalKeys.table(context)
        }) { Text("Reset to the usual keys") }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { com.inkslate.data.PedalKeys.learning = null }
    }
    learned?.let { code ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { learned = null },
            title = { Text("What should ${com.inkslate.data.PedalKeys.name(code)} do?") },
            text = {
                Column {
                    com.inkslate.core.PerformAction.entries.forEach { action ->
                        TextButton(onClick = {
                            com.inkslate.data.PedalKeys.bind(context, code, action)
                            table = com.inkslate.data.PedalKeys.table(context)
                            learned = null
                        }) { Text(action.label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { learned = null }) { Text("Cancel") } }
        )
    }
}
