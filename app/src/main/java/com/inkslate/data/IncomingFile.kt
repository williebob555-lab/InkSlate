package com.inkslate.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

/**
 * The file another app means when it says "open with InkSlate".
 *
 * What arrives is a `content://` address, which says nothing about where the file is. Taking that
 * at its word meant copying every one, so the marks went into a copy in a folder nobody had chosen
 * while the document they thought they were writing on stayed blank. Most of the time the file is
 * an ordinary one in shared storage, which this app may open, and there are ways to find out.
 */
object IncomingFile {

    /** The real file behind [uri], or null when there is none this app can write to in place. */
    fun inPlace(context: Context, uri: Uri): File? {
        if (uri.scheme == "file") return uri.path?.let(::File)?.takeIf { it.isFile }
        val shared = Environment.getExternalStorageDirectory()
        // The open file first: whatever the address looked like, this is what it led to.
        return sequenceOf(opened(context, uri), document(context, uri), column(context, uri))
            .mapNotNull { it?.let { path -> sharedPath(path, shared.path) } }
            .map(::File)
            .firstOrNull { it.isFile && it.canRead() && it.canWrite() && sameSize(context, uri, it) }
    }

    /**
     * [path] as this app would write it, or null when it is not a person's own file.
     *
     * The same storage goes by several names depending on who is asking. What is under an app's own
     * folder is that app's to clear away: an attachment it is showing, not a document somebody kept.
     */
    internal fun sharedPath(path: String, shared: String = "/storage/emulated/0"): String? {
        val user = shared.substringAfterLast('/').toIntOrNull() ?: 0
        val aliases = listOf("/mnt/user/$user/emulated/$user", "/mnt/runtime/full/emulated/$user",
            "/mnt/runtime/write/emulated/$user", "/mnt/pass_through/$user/emulated/$user", "/data/media/$user", "/sdcard")
        val real = aliases.firstOrNull { path == it || path.startsWith("$it/") }?.let { shared + path.removePrefix(it) } ?: path
        val card = Regex("^/mnt/(?:user/\\d+|media_rw|runtime/\\w+)/([0-9A-F]{4}-[0-9A-F]{4})/").replace(real, "/storage/$1/")
        if (!card.startsWith("$shared/") && !Regex("^/storage/[0-9A-F]{4}-[0-9A-F]{4}/.+").matches(card)) return null
        return card.takeUnless { Regex("^/storage/(emulated/\\d+|[0-9A-F-]+)/Android/(data|obb|media)/").containsMatchIn(it) || "/../" in it }
    }

    private fun opened(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { android.system.Os.readlink("/proc/self/fd/${it.fd}") }
    }.getOrNull()?.removeSuffix(" (deleted)")

    private fun document(context: Context, uri: Uri): String? = runCatching {
        if (!DocumentsContract.isDocumentUri(context, uri)) return null
        val id = DocumentsContract.getDocumentId(uri)
        when {
            id.startsWith("raw:") -> id.removePrefix("raw:")
            uri.authority == "com.android.externalstorage.documents" -> {
                val volume = id.substringBefore(':'); val rest = id.substringAfter(':', "")
                if (volume == "primary") "${Environment.getExternalStorageDirectory().path}/$rest" else "/storage/$volume/$rest"
            }
            else -> null
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun column(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** A last check that the place found holds what was sent, when the sender says how big that is. */
    private fun sameSize(context: Context, uri: Uri, file: File): Boolean {
        val said = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: -1L
        return said < 0 || said == file.length()
    }

    /** A copy already made of exactly this, so opening an attachment twice is not two documents. */
    fun alreadyCopied(folder: File, name: String, bytes: File): File? {
        val stem = name.substringBeforeLast('.', name)
        return folder.listFiles()?.filter { it.isFile && it != bytes && it.length() == bytes.length() && it.name.startsWith(stem) }
            ?.firstOrNull { it.inputStream().buffered().use { a -> bytes.inputStream().buffered().use { b -> same(a, b) } } }
    }

    private fun same(a: java.io.InputStream, b: java.io.InputStream): Boolean {
        while (true) { val x = a.read(); if (x != b.read()) return false; if (x < 0) return true }
    }
}
