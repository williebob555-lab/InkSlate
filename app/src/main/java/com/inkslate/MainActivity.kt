package com.inkslate

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkslate.data.FileRepo
import com.inkslate.pdf.PageSources
import com.inkslate.ui.AppRoot
import com.inkslate.ui.theme.InkSlateTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private var pendingOpen by mutableStateOf<File?>(null)
    private var storageGranted by mutableStateOf(false)

    private val legacyPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            storageGranted = hasStorageAccess()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15+ ignores the old opt-out and always draws edge to edge, so insets have to
        // be handled rather than avoided; screens pad themselves against the system bars.
        enableEdgeToEdge()
        com.inkslate.ui.theme.Appearance.load(applicationContext)
        storageGranted = hasStorageAccess()
        handleIncoming(intent)

        val designUpdates = com.inkslate.data.DesignUpdates(applicationContext)

        setContent {
            CompositionLocalProvider(
                com.inkslate.data.LocalDesignConfig provides designUpdates.active,
                com.inkslate.data.LocalDesignUpdates provides designUpdates
            ) {
                // The status and navigation icons follow the app's own choice, not the system's.
                val dark = com.inkslate.ui.theme.Appearance.theme.isDark(androidx.compose.foundation.isSystemInDarkTheme())
                androidx.compose.runtime.DisposableEffect(dark) {
                    val clear = android.graphics.Color.TRANSPARENT
                    enableEdgeToEdge(
                        statusBarStyle = androidx.activity.SystemBarStyle.auto(clear, clear) { dark },
                        navigationBarStyle = androidx.activity.SystemBarStyle.auto(0xE6FFFFFF.toInt(), 0x801B1B1B.toInt()) { dark }
                    )
                    onDispose { }
                }
                InkSlateTheme(darkTheme = dark) {
                    AppRoot(
                        storageGranted = storageGranted,
                        onRequestStorage = { requestStorageAccess() },
                        openRequest = pendingOpen,
                        onOpenHandled = { pendingOpen = null }
                    )
                    if (packageName == "com.inkslate") com.inkslate.ui.settings.DesignUpdatePrompt()
                }
            }
        }
    }

    /**
     * Pedals first. A page-turn pedal sends arrows or Page Down, and left to the screen those
     * would move keyboard focus between buttons instead of turning the page - so a key the pedal
     * table knows is dealt with before anything else sees it, unless a text field is taking typing.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) com.inkslate.core.RenderGate.touch(3000)
        val typing = (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.isAcceptingText == true
        if (com.inkslate.data.PedalKeys.handle(this, event, typing)) return true
        return super.dispatchKeyEvent(event)
    }

    /** Every button, page gesture and dialog gets foreground priority before its handler runs. */
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
            event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
            com.inkslate.core.RenderGate.touch(3000)
        }
        val handled = super.dispatchTouchEvent(event)
        com.inkslate.ink.RenderStats.recordWindowTouch(event.actionMasked, handled)
        return handled
    }

    override fun onResume() {
        super.onResume()
        // returning from the system all-files-access screen
        storageGranted = hasStorageAccess()
    }

    /**
     * InkSheets keeps the system bars hidden, but Android brings them back when another window -
     * a dialog, the keyboard, another app - has had the focus. Hide them again on the way back.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && com.inkslate.AppFlavor.alwaysFullscreen) {
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    // ---- storage permission --------------------------------------------------

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // All-files access is a Settings screen, not a runtime dialog. Try the app-specific
            // page first and fall back to the global list if the OEM does not honour it.
            val direct = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(direct) }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        } else {
            legacyPermissionLauncher.launch(
                arrayOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    // ---- open-with from other apps -------------------------------------------

    private fun handleIncoming(intent: Intent?) {
        // A link for the app itself - InkSheets' join code, scanned with the camera app.
        intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme == "inksheets" }?.let { link ->
            com.inkslate.AppFlavor.onLink?.invoke(link.toString())
            return
        }
        // InkSheets files shared music into its library rather than opening it as a document.
        val shared: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        if (shared.isNotEmpty() && com.inkslate.AppFlavor.onIncomingFiles?.invoke(shared) == true) return
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        } ?: return

        resolveToFile(uri)?.let { pendingOpen = it }
    }

    /**
     * Turn an incoming URI into a real file.
     *
     * The document itself wherever that can be had, so marks go where the person expects and it is
     * found again where they keep it - see [com.inkslate.data.IncomingFile]. What is only readable
     * as a stream (a Gmail attachment, Drive, another app's private storage) has no such place, and
     * is copied into a folder of its own. Either way it heads the recent documents on Home.
     */
    private fun resolveToFile(uri: Uri): File? {
        com.inkslate.data.IncomingFile.inPlace(this, uri)?.takeIf { PageSources.isSupported(it) }?.let { file ->
            FileRepo(this).noteOpened(file)
            return file
        }
        if (uri.scheme == "file") return null

        return runCatching {
            val name = displayNameOf(uri)?.replace('/', '_') ?: "imported-${System.currentTimeMillis()}.pdf"
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                "InkSlate"
            ).apply { mkdirs() }
            val arriving = File(dir, ".$name.arriving")
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    arriving.outputStream().use { output -> input.copyTo(output) }
                } ?: return null
                var target = com.inkslate.data.IncomingFile.alreadyCopied(dir, name, arriving)
                if (target == null) {
                    target = File(dir, name)
                    var n = 1
                    while (target!!.exists()) {
                        target = File(dir, "${File(name).nameWithoutExtension} ($n).${File(name).extension}")
                        n++
                    }
                    if (!PageSources.isSupported(target)) return null
                    if (!arriving.renameTo(target)) arriving.copyTo(target)
                }
                FileRepo(this).noteOpened(target)
                target
            } finally {
                arriving.delete()
            }
        }.getOrNull()
    }

    private fun displayNameOf(uri: Uri): String? = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()
}
