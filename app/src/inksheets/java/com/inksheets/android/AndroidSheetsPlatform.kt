package com.inksheets.android

import androidx.compose.ui.graphics.asImageBitmap

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Environment
import com.inkslate.data.EventLog
import com.inksheets.core.Part
import com.inksheets.core.Song
import com.inksheets.ui.AudioOut
import com.inksheets.ui.Microphone
import com.inksheets.ui.SheetsPlatform
import com.inksheets.ui.StereoAudioOut
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.UUID

/** The tablet's side of [SheetsPlatform]. */
class AndroidSheetsPlatform(
    /** The activity in front; moved on to a new one if the activity is ever recreated. */
    var context: Context,
    private val openFile: (File) -> Unit
) : SheetsPlatform {

    @androidx.compose.runtime.Composable
    override fun readerPanelBackHandler(enabled: Boolean, onBack: () -> Unit) {
        androidx.activity.compose.BackHandler(enabled = enabled, onBack = onBack)
    }

    private val prefs = context.getSharedPreferences("inksheets", Context.MODE_PRIVATE)

    override val deviceId: String =
        prefs.getString(K_DEVICE, null) ?: ("tablet-" + UUID.randomUUID().toString().take(8)).also {
            prefs.edit().putString(K_DEVICE, it).apply()
        }

    override val startFolder: File =
        Environment.getExternalStorageDirectory().let { storage ->
            listOf("Sync", "Syncthing", "Music").map { File(storage, it) }.firstOrNull { it.isDirectory } ?: storage
        }

    override fun pref(key: String): String? = prefs.getString(key, null)
    override fun setPref(key: String, value: String?) = prefs.edit().putString(key, value).apply()

    override fun openPart(song: Song, part: Part, file: File) {
        if (!file.isFile) {
            EventLog.warn("sheets", "${song.title}: ${part.file} is not in the music folder on this device")
            return
        }
        openFile(file)
    }

    /** Android's own renderer is what shows the page, so it is the one asked whether it opens. */
    override fun pageCount(file: File): Int? {
        if (!file.isFile) return null
        if (!file.extension.equals("pdf", ignoreCase = true)) return 1
        return runCatching {
            android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                android.graphics.pdf.PdfRenderer(fd).use { it.pageCount }
            }
        }.getOrDefault(0)
    }

    override fun pageText(file: File, page: Int): String? = runCatching {
        PDDocument.load(file).use { pdf ->
            if (page > pdf.numberOfPages) return null
            val text = PDFTextStripper().apply {
                startPage = page
                endPage = page
                sortByPosition = true
            }.getText(pdf)
            text.lines().filter { it.isNotBlank() }.take(15).joinToString("\n").ifBlank { null }
        }
    }.getOrNull()

    override fun pageTexts(file: File, pageCount: Int): List<String?> = runCatching {
        PDDocument.load(file).use { pdf ->
            val stripper=PDFTextStripper().apply {sortByPosition=true}
            (1..minOf(pageCount,pdf.numberOfPages)).map { page ->
                stripper.startPage=page;stripper.endPage=page
                stripper.getText(pdf).lines().filter {it.isNotBlank()}.take(15).joinToString("\n").ifBlank {null}
            }
        }
    }.getOrElse { List(pageCount) {null} }

    override fun setEdgeTaps(on: Boolean) {
        com.inkslate.ink.DrawingView.edgeTapTurns = on
    }

    override fun keepAwake(on: Boolean) {
        val activity = context as? android.app.Activity ?: return
        activity.runOnUiThread {
            val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (on) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
        }
    }

    override fun setMusicLane(open: Boolean) {
        com.inkslate.ink.DrawingView.musicLaneDp = if (open) 72f else 0f
    }

    override fun setMusicShelfHeight(dp: Float) {
        if (com.inkslate.ink.DrawingView.musicShelfDp == dp) return
        com.inkslate.ink.DrawingView.musicShelfDp = dp
    }
    override fun setStudioRailWidth(dp: Float) {
        if (com.inkslate.ink.DrawingView.studioRailDp == dp) return
        com.inkslate.ink.DrawingView.studioRailDp = dp
    }
    override fun setStudioRailSide(onRight:Boolean) {
        if(com.inkslate.ink.DrawingView.studioRailOnRight==onRight)return
        com.inkslate.ink.DrawingView.studioRailOnRight=onRight
    }

    /** Set from the activities' lifecycle (FlavorSetup): false once none is started - backgrounded, or the screen off. */
    @Volatile var started = 1
    override val inForeground: Boolean get() = started > 0
    override val backgroundReadingAllowed: Boolean get() = readingPixelBudget() > 0

    override var readingMode: com.inkslate.core.ReadingMode
        get() = com.inkslate.AppFlavor.readingMode.value
        set(v) { com.inkslate.AppFlavor.readingMode.value = v }

    override fun setStripLane(open: Boolean) {
        com.inkslate.ink.DrawingView.stripLaneDp = if (open) 64f else 0f
    }

    override fun setStripSide(left: Boolean) {
        com.inkslate.ink.DrawingView.stripOnLeft = left
    }

    override fun setTurnStyle(style: String) {
        com.inkslate.ink.DrawingView.turnAnimation = when (style) {
            "fade" -> com.inkslate.ink.DrawingView.TURN_FADE
            "none" -> com.inkslate.ink.DrawingView.TURN_NONE
            else -> com.inkslate.ink.DrawingView.TURN_SLIDE
        }
    }

    override fun openMobileSheets(db: File): com.inksheets.core.MobileSheetsImport.Tables? = runCatching {
        android.database.sqlite.SQLiteDatabase.openDatabase(db.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).close()
        com.inksheets.core.MobileSheetsImport.Tables { table ->
            runCatching {
                android.database.sqlite.SQLiteDatabase.openDatabase(db.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { sql ->
                    sql.rawQuery("SELECT * FROM \"" + table.replace("\"", "") + "\"", null).use { c ->
                        val rows = ArrayList<Map<String, Any?>>()
                        while (c.moveToNext()) {
                            rows += (0 until c.columnCount).associate { i ->
                                c.getColumnName(i) to when (c.getType(i)) {
                                    android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                                    android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                                    android.database.Cursor.FIELD_TYPE_STRING -> c.getString(i)
                                    // Where MobileSheets keeps the points of its markings.
                                    android.database.Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
                                    else -> null
                                }
                            }
                        }
                        rows
                    }
                }
            }.getOrDefault(emptyList())
        }
    }.onFailure { EventLog.warn("sheets", "Could not open ${db.name}: ${it.message}") }.getOrNull()

    override val canRecognise: Boolean = true

    /**
     * Recognise the words at the top of a page. The instrument is printed in the top corner of a
     * part, and reading only the top third is both faster and keeps the notes themselves (which
     * recognition reads as a spray of letters) out of the answer.
     */
    override fun recognise(file: File, page: Int): String? = runCatching {
        val bitmap = TopOfPage.render(file, page) ?: return null
        try {
            val image = com.google.mlkit.vision.common.InputImage.fromBitmap(bitmap, 0)
            val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
                com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
            )
            try {
                val result = com.google.android.gms.tasks.Tasks.await(recognizer.process(image))
                result.textBlocks.flatMap { block -> block.lines.map { it.text } }
                    .joinToString("\n").ifBlank { null }
            } finally {
                recognizer.close()
            }
        } finally {
            bitmap.recycle()
        }
    }.onFailure { EventLog.warn("sheets", "Could not read ${file.name}: ${it.message}") }.getOrNull()

    override val audioOut: AudioOut = TrackOut()
    override val microphone: Microphone = RecordMic(context)

    override fun audioPlayer(): com.inksheets.ui.AudioPlayer = MediaAudioPlayer(context.applicationContext)

    override fun decodeAudio(file: File, onChunk: (FloatArray, Int) -> Unit): Boolean = AudioDecode.decode(file, onChunk)

    /** The share sheet: email, a messaging app, Drive, Nearby Share - whatever the tablet has. */
    override fun share(file: File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(send, file.name).apply {
                if (context !is android.app.Activity) addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { EventLog.warn("sheets", "Could not share ${file.name}: ${it.message}") }
    }

    override fun openSet(parts: List<Pair<File, String>>, focus: Int) {
        com.inkslate.AppFlavor.openSet?.invoke(parts, focus) ?: parts.getOrNull(focus)?.let { openFile(it.first) }
    }

    override fun focusSetTab(file: File): Boolean = com.inkslate.AppFlavor.focusFile?.invoke(file) ?: false

    override fun closeSet() {
        com.inkslate.AppFlavor.closeSet?.invoke()
    }

    private val mesh by lazy { BleMeshRadio { context } }
    override val remoteBluetooth: com.inksheets.core.RemoteBluetooth? by lazy {
        if (context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH)) AndroidRemoteBluetooth { context } else null
    }

    override val controllers: com.inksheets.core.ControllerInput? by lazy {
        val pm = context.packageManager
        com.inksheets.core.AllControllers(listOfNotNull(
            if (pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_MIDI)) AndroidMidiInput { context } else null,
            // A POD Go's footswitches and pedal, heard over USB as its editor hears them.
            if (pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)) AndroidPodGoInput { context } else null
        )).takeIf { pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_MIDI) || pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST) }
    }

    /** A Galaxy Watch (any Wear OS watch) paired with this phone: needs Google Play services, which carries the watch's link. */
    override val watch: com.inksheets.ui.WatchLink? by lazy {
        val ok = runCatching {
            com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) ==
                com.google.android.gms.common.ConnectionResult.SUCCESS
        }.getOrDefault(false)
        if (ok) AndroidWatch { context } else null
    }

    override fun meshRadio(): com.inksheets.ui.MeshRadio? =
        if (context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE)) mesh else null

    override fun embeddedMarks(file: File) = com.inkslate.data.InkEmbedder.read(file)
    override fun workingMarks(file: File) = com.inkslate.data.InkJournal(context).load(file)
    override fun embedMarks(file: File, marks: com.inkslate.core.InkDocument) {
        com.inkslate.data.InkEmbedder.write(file, marks).getOrThrow()
    }

    override fun peek(file: File): com.inksheets.ui.PagePeek? {
        val source = com.inkslate.pdf.PageSources.open(file) ?: return null
        return object : com.inksheets.ui.PagePeek {
            override val pageCount = source.pageCount
            override fun dimensions(index: Int) = source.pageDim(index).let { it.width to it.height }
            override val readingPixelBudget: Int get() = Companion.readingPixelBudget()
            override fun render(index: Int, widthPx: Int): androidx.compose.ui.graphics.ImageBitmap? = try {
                source.renderPage(index, widthPx)?.asImageBitmap()
            } catch (error: OutOfMemoryError) {
                // The reader owns recovery: it stops automatic work and clears every rebuildable
                // cache. Returning null here used to hide OOM and let a later allocation retry it.
                throw error
            } catch (_: Throwable) { null }
            override fun printed(index: Int) = if (file.extension.equals("pdf", true)) AndroidPrinted.read(context, file, index) else null
            override fun close() = source.close()
        }
    }

    override fun swapPart(old: File, new: File) {
        com.inkslate.AppFlavor.swapTab?.invoke(old, new) ?: openFile(new)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    override fun onMain(block: () -> Unit) { main.post(block) }

    override val deviceName: String =
        (android.provider.Settings.Global.getString(context.contentResolver, "device_name")
            ?: android.os.Build.MODEL).ifBlank { "Tablet" }

    override fun log(message: String) = EventLog.info("sheets", message)
    override fun warn(message: String) = EventLog.warn("sheets", message)

    /** Wi-Fi out of power saving, while leading or following: the lowest-latency lock there is. */
    private val wifiLock: android.net.wifi.WifiManager.WifiLock? by lazy {
        runCatching {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val mode = if (android.os.Build.VERSION.SDK_INT >= 29) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else @Suppress("DEPRECATION") android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi.createWifiLock(mode, "InkSheets:play-together").apply { setReferenceCounted(false) }
        }.getOrNull()
    }
    private var networkHolds = 0

    override fun holdNetwork(on: Boolean) {
        networkHolds = (networkHolds + if (on) 1 else -1).coerceAtLeast(0)
        runCatching {
            val lock = wifiLock ?: return
            if (networkHolds > 0 && !lock.isHeld) lock.acquire()
            if (networkHolds == 0 && lock.isHeld) lock.release()
        }.onFailure { EventLog.warn("sheets", "Wi-Fi lock: ${it.message}") }
    }

    override val downloadsFolder: File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).takeIf { it.isDirectory } ?: startFolder

    override val cacheFolder: File get() = context.cacheDir
    override val localFolder: File get() = File(context.filesDir, "library")

    /** Google's code scanner: its own camera screen, no camera permission for this app to ask. */
    override val permissionSettings: (() -> Unit) = {
        runCatching {
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", context.packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }

    override val canScanQr: Boolean = true

    override fun scanQr(onResult: (String?) -> Unit) = com.inkslate.ui.QrBits.scan(context, onResult)

    /** The clipboard's text - or a QR code in a picture copied from a chat. */
    override fun readClipboard(): String? = com.inkslate.ui.QrBits.readClipboard(context)

    override fun copyImage(png: File): Boolean = runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", png)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newUri(context.contentResolver, "InkSheets join code", uri))
        true
    }.onFailure { EventLog.warn("sheets", "Could not copy the picture: ${it.message}") }.getOrDefault(false)

    override fun shareImage(png: File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", png)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(send, "Send the join code").apply {
                if (context !is Activity) addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { EventLog.warn("sheets", "Could not share the picture: ${it.message}") }
    }

    override fun writePng(width: Int, height: Int, argb: IntArray, to: File): Boolean = runCatching {
        val bitmap = android.graphics.Bitmap.createBitmap(argb, width, height, android.graphics.Bitmap.Config.ARGB_8888)
        to.parentFile?.mkdirs()
        to.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        true
    }.getOrDefault(false)

    /** Google's document scanner: finds each page's edges, straightens it, and hands back a PDF. */
    override val canScanPages: Boolean get() = context is androidx.activity.ComponentActivity

    override fun scanPages(onResult: (File?) -> Unit) {
        val activity = context as? androidx.activity.ComponentActivity ?: return onResult(null)
        runCatching {
            val options = com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setResultFormats(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                .setScannerMode(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
            val scanner = com.google.mlkit.vision.documentscanner.GmsDocumentScanning.getClient(options)
            var launcher: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>? = null
            launcher = activity.activityResultRegistry.register(
                "inksheets-scan-" + System.nanoTime(),
                androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                launcher?.unregister()
                val scan = com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                val pdf = scan?.pdf?.uri
                if (result.resultCode != Activity.RESULT_OK || pdf == null) return@register onResult(null)
                val out = File(context.cacheDir, "scan-${System.currentTimeMillis()}.pdf")
                val copied = runCatching {
                    context.contentResolver.openInputStream(pdf)?.use { input -> out.outputStream().use { input.copyTo(it) } }
                    out.isFile && out.length() > 0
                }.getOrDefault(false)
                onResult(if (copied) out else null)
            }
            scanner.getStartScanIntent(activity)
                .addOnSuccessListener { sender -> launcher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build()) }
                .addOnFailureListener {
                    EventLog.warn("sheets", "Scanner unavailable: ${it.message}")
                    launcher.unregister()
                    onResult(null)
                }
        }.onFailure { EventLog.warn("sheets", "Scanner failed: ${it.message}"); onResult(null) }
    }

    override fun pickFiles(onResult: (List<File>) -> Unit) {
        val activity = context as? androidx.activity.ComponentActivity ?: return onResult(emptyList())
        runCatching {
            var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
            launcher = activity.activityResultRegistry.register(
                "inksheets-pick-" + System.nanoTime(),
                androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
            ) { uris ->
                launcher?.unregister()
                Thread({
                    val files = uris.mapNotNull { copyIn(context, it) }
                    onMain { onResult(files) }
                }, "pick-copy").apply { isDaemon = true; start() }
            }
            launcher.launch(arrayOf("application/pdf", "image/*", "audio/*", "application/zip"))
        }.onFailure { EventLog.warn("sheets", "Could not pick files: ${it.message}"); onResult(emptyList()) }
    }

    companion object {
        private const val K_DEVICE = "sheets_device"
        private const val MIN_READING_PIXELS = 4_000_000L
        private const val MAX_READING_PIXELS = 12_000_000L

        /**
         * The reader briefly needs the rendered bitmap, ARGB, greyscale and recognition rasters at
         * once. Leave room for the open app and the recognizer's smaller working copies instead of
         * treating Android's entire heap as page storage.
         */
        internal fun readingPixelBudget(maxHeap: Long, availableHeap: Long): Int {
            if (maxHeap <= 0L || availableHeap <= 0L) return 0
            val reserve = maxOf(64L shl 20, maxHeap / 6)
            // A background audit retains greyscale plus base and alternate binary rasters while
            // recognition has its own strips/planes. Leave more headroom than the original
            // single-pass reader: Android may also hold the visible Compose/PDF page natively.
            val byWholeHeap = maxHeap / 64
            val byCurrentHeadroom = (availableHeap - reserve).coerceAtLeast(0L) / 28
            val pixels = minOf(MAX_READING_PIXELS, byWholeHeap, byCurrentHeadroom)
            return if (pixels >= MIN_READING_PIXELS) pixels.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0
        }

        private fun readingPixelBudget(): Int {
            val rt = Runtime.getRuntime()
            val used = rt.totalMemory() - rt.freeMemory()
            return readingPixelBudget(rt.maxMemory(), rt.maxMemory() - used)
        }

        /** A copy of what [uri] points at, under its own name, in the app's cache. */
        fun copyIn(context: Context, uri: android.net.Uri): File? = runCatching {
            val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                ?: uri.lastPathSegment?.substringAfterLast('/') ?: "shared-${System.currentTimeMillis()}"
            val dir = File(context.cacheDir, "incoming-${System.nanoTime()}").apply { mkdirs() }
            val out = File(dir, name.replace('/', '_'))
            context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return null
            out
        }.onFailure { EventLog.warn("sheets", "Could not take in a shared file: ${it.message}") }.getOrNull()
    }
}

/** The metronome's output: a low-latency float AudioTrack kept full by a writer thread. */
private class TrackOut : AudioOut, StereoAudioOut {
    override val sampleRate = 48_000
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun start(fill: (FloatArray) -> Unit) {
        stop()
        running = true
        thread = Thread({
            // The sound before anything else on the device: audio's own urgency.
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            runCatching {
                val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    // A quarter second at the device boundary. Ensemble synthesis has its own
                    // render-ahead queue, but Android can still deschedule this writer during GC
                    // or a PDF render; 120 ms proved insufficient on 512 MB tablets.
                    .setBufferSizeInBytes(maxOf(min * 2, sampleRate * 24 / 100 * 4))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
                    .build()
                track.play()
                val block = FloatArray(480)
                var reportedUnderruns = track.underrunCount
                var nextHealthAt = android.os.SystemClock.elapsedRealtime() + 1_000L
                while (running) {
                    fill(block)
                    val wrote = track.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
                    if (wrote != block.size) EventLog.warn("audio", "AudioTrack wrote $wrote of ${block.size} frames")
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now >= nextHealthAt) {
                        val xruns = track.underrunCount
                        if (xruns > reportedUnderruns) {
                            EventLog.warn("audio", "Android audio output underrun +${xruns - reportedUnderruns} (total $xruns)")
                            reportedUnderruns = xruns
                        }
                        nextHealthAt = now + 1_000L
                    }
                }
                track.stop()
                track.release()
            }.onFailure { EventLog.warn("sheets", "Sound out failed: ${it.message}") }
        }, "metronome").apply { priority = Thread.MAX_PRIORITY; isDaemon = true; start() }
    }

    override fun stop() {
        running = false
        thread?.join(200)
        thread = null
    }

    override fun startStereo(fill: (FloatArray, FloatArray) -> Unit) {
        stop()
        running = true
        thread = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            runCatching {
                val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(maxOf(min * 2, sampleRate * 12 / 100 * 2 * 4))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
                    .build()
                track.play()
                val left = FloatArray(480)
                val right = FloatArray(480)
                val interleaved = FloatArray(960)
                while (running) {
                    fill(left, right)
                    for (i in left.indices) {
                        interleaved[i * 2] = left[i]
                        interleaved[i * 2 + 1] = right[i]
                    }
                    track.write(interleaved, 0, interleaved.size, AudioTrack.WRITE_BLOCKING)
                }
                track.stop()
                track.release()
            }.onFailure { EventLog.warn("sheets", "Stereo sound out failed: ${it.message}") }
        }, "stage-stereo").apply { priority = Thread.MAX_PRIORITY; isDaemon = true; start() }
    }

    override fun stopStereo() = stop()
}

/** The microphone for the tuner. Asks for permission the first time; false until it is given. */
private class RecordMic(private val context: Context) : Microphone {
    override val sampleRate = 48_000
    @Volatile private var running = false
    private var record: AudioRecord? = null

    override fun start(onChunk: (FloatArray) -> Unit): Boolean {
        stop()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            (context as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7301)
            return false
        }
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = runCatching {
            @Suppress("MissingPermission")
            AudioRecord(
                MediaRecorder.AudioSource.UNPROCESSED, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, sampleRate / 5 * 4)
            ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull() ?: return false
        record = rec
        running = true
        rec.startRecording()
        Thread({
            val chunk = FloatArray(sampleRate / 100)       // 10 ms at a time
            while (running) {
                val n = rec.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n <= 0) continue
                onChunk(chunk.copyOf(n))
            }
        }, "microphone").apply { isDaemon = true; start() }
        return true
    }

    override fun stop() {
        running = false
        record?.let { runCatching { it.stop(); it.release() } }
        record = null
    }
}
