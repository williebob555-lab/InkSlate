package com.inkslate.pdf

import android.content.Context
import android.graphics.Bitmap
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * Pages already drawn, kept on disk to be shown again rather than drawn again.
 *
 * Drawing a scanned page is the slow part of opening a song: the renderer decodes and scales the
 * whole scan each time, and music comes back to the same pages at every rehearsal. A page drawn at
 * a width is written down once - in the background, never holding up the screen - and the next
 * time that page is wanted at that width it is read back instead, which is a fraction of the work.
 *
 * Keyed on the file as it was (path, size, last change), so marks saved into it or a newer copy
 * synced in simply make new keys. Lives in the app's cache folder, which the system may clear.
 */
object PageCache {

    private const val DISK_LIMIT = 800L * 1024 * 1024
    /** Avoid a second full-page allocation beside the bitmap on small Android heaps. */
    internal fun maxPixelCopyBytes(maxHeap:Long=Runtime.getRuntime().maxMemory()):Long =
        (maxHeap/32).coerceIn(2L*1024*1024,6L*1024*1024)

    @Volatile private var dir: File? = null
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "page-cache").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val queued = java.util.concurrent.atomic.AtomicBoolean()
    /** Still writing a page down, so one handed over now would be skipped. */
    internal val busy get() = queued.get()
    // A bitmap may be recycled as soon as the surface replaces it. Give the writer
    // its own snapshot, but reuse one scratch allocation between reads and writes.
    private val spare = java.util.concurrent.atomic.AtomicReference<java.lang.ref.SoftReference<ByteArray>>()
    private fun acquire(size: Int): ByteArray =
        spare.getAndSet(null)?.get()?.takeIf { it.size >= size } ?: ByteArray(size)

    private fun release(bytes: ByteArray) {
        spare.set(java.lang.ref.SoftReference(bytes))
    }
    @Volatile private var written = 0L

    fun init(context: Context) {
        dir = File(context.cacheDir, "pages").apply { mkdirs() }
    }

    fun key(file: File, page: Int, width: Int): String {
        val raw = "${file.absolutePath}|${file.length()}|${file.lastModified()}|$page|$width"
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    /** The page kept for [key], as a new bitmap of its own; null when there is none. */
    fun get(key: String): Bitmap? {
        val f = File(dir ?: return null, "$key.px")
        if (!f.isFile) return null
        return runCatching {
            DataInputStream(InflaterInputStream(f.inputStream().buffered(1 shl 16), java.util.zip.Inflater(), 1 shl 16)).use { input ->
                val w = input.readInt()
                val h = input.readInt()
                val count = w.toLong() * h * 4L
                if (w !in 1..PdfPageSource.MAX_RASTER_PX || h !in 1..PdfPageSource.MAX_RASTER_PX ||
                    count > maxPixelCopyBytes()) {
                    f.delete()
                    return@runCatching null
                }
                val bytes = acquire(count.toInt())
                try {
                    input.readFully(bytes, 0, count.toInt())
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                        copyPixelsFromBuffer(ByteBuffer.wrap(bytes, 0, count.toInt()))
                    }
                } finally {
                    release(bytes)
                }
            }
        }.onSuccess { runCatching { f.setLastModified(System.currentTimeMillis()) } }
            // Unreadable contents are no use to anyone. A file that only would not open, held by
            // something else for a moment, is still good the next time it is asked for.
            .onFailure { if (it !is java.io.FileNotFoundException) f.delete() }
            .getOrNull()
    }

    /** Write [bitmap] down as [key]'s page, in the background. The pixels are copied first. */
    fun put(key: String, bitmap: Bitmap) {
        val d = dir ?: return
        // A backlog means pages are arriving faster than they can be written: skip, not queue
        // tens of megabytes. The page is simply drawn again next time.
        val count=bitmap.width.toLong()*bitmap.height.toLong()*4L
        if (bitmap.config != Bitmap.Config.ARGB_8888 || count > maxPixelCopyBytes() ||
            !queued.compareAndSet(false, true)) return
        val w = bitmap.width
        val h = bitmap.height
        val bytes = runCatching {
            acquire(count.toInt()).also { bitmap.copyPixelsToBuffer(ByteBuffer.wrap(it, 0, count.toInt())) }
        }.getOrElse {
            queued.set(false)
            return
        }
        writer.execute {
            try {
                val tmp = File(d, "$key.tmp")
                DataOutputStream(DeflaterOutputStream(tmp.outputStream().buffered(1 shl 16), Deflater(1), 1 shl 16)).use { out ->
                    out.writeInt(w)
                    out.writeInt(h)
                    out.write(bytes, 0, count.toInt())
                }
                val f = File(d, "$key.px")
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                written += f.length()
                if (written > 48L * 1024 * 1024) { written = 0; trim(d) }
            } catch (_: Throwable) {
            } finally {
                queued.set(false)
                release(bytes)
            }
        }
    }

    private fun trim(d: File) {
        val files = d.listFiles { f -> f.name.endsWith(".px") }.orEmpty().sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= DISK_LIMIT) break
            total -= f.length()
            f.delete()
        }
    }
}
