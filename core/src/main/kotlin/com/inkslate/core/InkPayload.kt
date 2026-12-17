package com.inkslate.core

import kotlinx.serialization.builtins.serializer
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * The bytes that get carried inside a document.
 *
 * A document's handwriting used to live in a `.inkdoc` file sitting next to it, which cluttered
 * the file explorer, had to be dragged along by hand when a document was copied, and had to be
 * kept in step whenever the parent was renamed. Putting the same bytes *inside* the parent file
 * removes all three problems at once: there is nothing to hide, nothing to follow, and nothing to
 * forget.
 *
 * The container is deliberately plain rather than encrypted. Encryption would make the payload
 * unreadable to a future version of this app, to the desktop build, and to any recovery attempt
 * made with a hex editor at two in the morning - which is the exact situation the format exists
 * to survive. What it does carry is a length and a checksum, so a truncated or mangled payload is
 * detected and rejected rather than silently parsed into a half-document.
 */
object InkPayload {

    /** Chosen to be recognisable in a hex dump, which is where this gets read from in a crisis. */
    private val MAGIC = "INKSLATE".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1

    /** Header: magic(8) version(1) reserved(3) rawLength(4) crc32(4). */
    private const val HEADER = 20

    /** Serialise, compress, and wrap - with the pictures the document shows. */
    fun encode(doc: InkDocument): ByteArray = withPicturesOf(doc, encodeHandwriting(doc))

    /** [handwriting] from [encodeHandwriting], with the pictures [doc] shows carried after it. */
    fun withPicturesOf(doc: InkDocument, handwriting: ByteArray): ByteArray =
        withPictures(handwriting, Pictures.idsIn(doc))

    /**
     * The handwriting alone, compressed, reusing every block of marks that has not changed.
     *
     * This is written after every pause - into the document and into the working copy - and
     * used to serialise and deflate every mark each time: 1.2s a save on an 8,000-mark page, the
     * largest thing left in saving, and tens of megabytes of garbage under the pen. A page's
     * marks are now cut into blocks at boundaries chosen by the marks themselves, so writing one
     * stroke changes one block. Each block is deflated on its own and kept; a save deflates only
     * the blocks it has not seen and joins the rest.
     *
     * The result is the same format every build reads: one zlib stream of the same JSON. Blocks
     * end on a full flush, which is what makes them joinable, and the checksums of the joined
     * text are combined from the blocks' own rather than computed by reading it all again.
     */
    fun encodeHandwriting(doc: InkDocument): ByteArray = Blocks.encode(doc.compacted())

    /**
     * Wrap handwriting that has already been serialised.
     *
     * Kept for callers holding text from elsewhere; the editor's own saves go through
     * [encodeHandwriting], which does not need the whole document as one string.
     */
    fun encodeText(json: String, pictures: Set<String> = emptySet()): ByteArray =
        withPictures(wrap(json), pictures)

    private object Blocks {
        private class Segment(val deflated: ByteArray, val rawLength: Long, val crc: Long, val adler: Long)
        private class Cached(val marks: List<Stroke>, val segment: Segment)

        /** A block ends after a mark whose id hashes to this residue, or at [MAX_BLOCK] marks. */
        private const val BOUNDARY_MASK = 127
        private const val MAX_BLOCK = 512
        private const val CACHE_BYTES = 24L shl 20

        private var cachedBytes = 0L
        private val cache = object : LinkedHashMap<Long, Cached>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Cached>): Boolean {
                if (cachedBytes <= CACHE_BYTES) return false
                cachedBytes -= eldest.value.segment.deflated.size
                return true
            }
        }

        @Synchronized
        fun encode(doc: InkDocument): ByteArray {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            try {
                val parts = ArrayList<Segment>()
                val glue = StringBuilder()
                fun flushGlue() {
                    if (glue.isEmpty()) return
                    parts += compress(deflater, glue.toString().toByteArray(Charsets.UTF_8))
                    glue.setLength(0)
                }

                // The pages first, then everything else the document holds, as one object.
                glue.append("{\"pages\":{")
                var firstPage = true
                for ((page, marks) in doc.pages) {
                    if (!firstPage) glue.append(',')
                    firstPage = false
                    glue.append(InkDocument.JSON.encodeToString(String.serializer(), page)).append(":[")
                    var start = 0
                    var firstBlock = true
                    while (start < marks.size) {
                        var end = start
                        while (end < marks.size) {
                            val id = marks[end].id
                            end++
                            if ((id.hashCode() and BOUNDARY_MASK) == 0 || end - start >= MAX_BLOCK) break
                        }
                        if (!firstBlock) glue.append(',')
                        firstBlock = false
                        flushGlue()
                        parts += block(deflater, marks.subList(start, end))
                        start = end
                    }
                    glue.append(']')
                }
                glue.append('}')
                val rest = doc.copy(pages = emptyMap()).serialize()
                if (rest.length > 2) glue.append(',').append(rest, 1, rest.length) else glue.append('}')
                flushGlue()

                // The last block of the stream: empty, and marked final.
                deflater.setInput(ByteArray(0))
                deflater.finish()
                val tail = java.io.ByteArrayOutputStream(16)
                val buffer = ByteArray(64)
                while (!deflater.finished()) tail.write(buffer, 0, deflater.deflate(buffer))

                var rawLength = 0L
                var crc = 0L
                var adler = 1L
                var compressed = 0
                for (p in parts) {
                    crc = crc32Combine(crc, p.crc, p.rawLength)
                    adler = adler32Combine(adler, p.adler, p.rawLength)
                    rawLength += p.rawLength
                    compressed += p.deflated.size
                }
                require(rawLength <= MAX_RAW) { "handwriting larger than a payload can carry" }

                val out = ByteArray(HEADER + 2 + compressed + tail.size() + 4)
                MAGIC.copyInto(out, 0)
                out[8] = VERSION.toByte()
                writeInt(out, 12, rawLength.toInt())
                writeInt(out, 16, crc.toInt())
                var at = HEADER
                // zlib's own two-byte header, then the raw blocks, then its Adler-32.
                out[at++] = 0x78; out[at++] = 0x9C.toByte()
                for (p in parts) { p.deflated.copyInto(out, at); at += p.deflated.size }
                tail.toByteArray().copyInto(out, at); at += tail.size()
                writeInt(out, at, adler.toInt())
                return out
            } finally {
                deflater.end()
            }
        }

        /** A block of marks, from the cache when it holds these very objects in this order. */
        private fun block(deflater: Deflater, marks: List<Stroke>): Segment {
            var key = marks.size.toLong()
            for (m in marks) key = key * 1_000_003L + System.identityHashCode(m)
            cache[key]?.let { hit ->
                if (hit.marks.size == marks.size && hit.marks.indices.all { hit.marks[it] === marks[it] }) {
                    return hit.segment
                }
            }
            val text = StringBuilder()
            marks.forEachIndexed { i, m ->
                if (i > 0) text.append(',')
                text.append(InkDocument.JSON.encodeToString(Stroke.serializer(), m))
            }
            val segment = compress(deflater, text.toString().toByteArray(Charsets.UTF_8))
            cache.remove(key)?.let { cachedBytes -= it.segment.deflated.size }
            cache[key] = Cached(marks.toList(), segment)
            cachedBytes += segment.deflated.size
            // Evicting happens on insertion; a large block may need a second look.
            if (cachedBytes > CACHE_BYTES) {
                val it = cache.entries.iterator()
                while (cachedBytes > CACHE_BYTES && it.hasNext()) {
                    val e = it.next()
                    if (e.key == key) continue
                    cachedBytes -= e.value.segment.deflated.size
                    it.remove()
                }
            }
            return segment
        }

        /** Deflate [raw] on its own: a full flush leaves nothing later blocks could refer back to. */
        private fun compress(deflater: Deflater, raw: ByteArray): Segment {
            val out = java.io.ByteArrayOutputStream(raw.size / 6 + 64)
            val buffer = ByteArray(16 * 1024)
            deflater.setInput(raw)
            while (true) {
                val n = deflater.deflate(buffer, 0, buffer.size, Deflater.FULL_FLUSH)
                out.write(buffer, 0, n)
                if (n < buffer.size && deflater.needsInput()) break
            }
            val crc = CRC32().apply { update(raw) }.value
            val adler = java.util.zip.Adler32().apply { update(raw) }.value
            return Segment(out.toByteArray(), raw.size.toLong(), crc, adler)
        }
    }

    /** zlib's crc32_combine: the CRC of A+B from the CRCs of A and B and the length of B. */
    internal fun crc32Combine(crc1: Long, crc2: Long, len2: Long): Long {
        if (len2 <= 0) return crc1
        val even = LongArray(32)
        val odd = LongArray(32)
        odd[0] = 0xEDB88320L
        var row = 1L
        for (n in 1 until 32) { odd[n] = row; row = row shl 1 }
        gf2Square(even, odd)
        gf2Square(odd, even)
        var c = crc1
        var len = len2
        do {
            gf2Square(even, odd)
            if (len and 1L != 0L) c = gf2Times(even, c)
            len = len shr 1
            if (len == 0L) break
            gf2Square(odd, even)
            if (len and 1L != 0L) c = gf2Times(odd, c)
            len = len shr 1
        } while (len != 0L)
        return (c xor crc2) and 0xFFFFFFFFL
    }

    private fun gf2Times(mat: LongArray, vec: Long): Long {
        var sum = 0L
        var v = vec
        var i = 0
        while (v != 0L) {
            if (v and 1L != 0L) sum = sum xor mat[i]
            v = v ushr 1
            i++
        }
        return sum
    }

    private fun gf2Square(square: LongArray, mat: LongArray) {
        for (n in 0 until 32) square[n] = gf2Times(mat, mat[n])
    }

    /** zlib's adler32_combine. */
    internal fun adler32Combine(adler1: Long, adler2: Long, len2: Long): Long {
        val base = 65521L
        val rem = len2 % base
        var sum1 = adler1 and 0xFFFF
        var sum2 = (rem * sum1) % base
        sum1 += (adler2 and 0xFFFF) + base - 1
        sum2 += ((adler1 shr 16) and 0xFFFF) + ((adler2 shr 16) and 0xFFFF) + base - rem
        if (sum1 >= base) sum1 -= base
        if (sum1 >= base) sum1 -= base
        if (sum2 >= (base shl 1)) sum2 -= (base shl 1)
        if (sum2 >= base) sum2 -= base
        return sum1 or (sum2 shl 16)
    }

    private fun wrap(json: String): ByteArray {
        val raw = json.toByteArray(Charsets.UTF_8)

        val crc = CRC32().apply { update(raw) }.value.toInt()
        // Default level rather than maximum. Stroke JSON is long runs of similar floats, so the
        // two settings land within a couple of percent of each other, and maximum compression
        // spends several times as long getting there - time paid every single save, on the
        // largest documents, which are exactly the ones already waiting longest.
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        val body: ByteArray = try {
            deflater.setInput(raw)
            deflater.finish()
            // Strokes are long runs of similar floats in JSON and compress hard, typically to
            // well under a tenth. The +64 covers the pathological case of incompressible input.
            val out = ByteArray(raw.size + 64)
            var n = 0
            while (!deflater.finished() && n < out.size) {
                n += deflater.deflate(out, n, out.size - n)
            }
            out.copyOf(n)
        } finally {
            deflater.end()
        }

        val result = ByteArray(HEADER + body.size)
        MAGIC.copyInto(result, 0)
        result[8] = VERSION.toByte()
        writeInt(result, 12, raw.size)
        writeInt(result, 16, crc)
        body.copyInto(result, HEADER)
        return result
    }

    /** Unwrap and verify. Returns null for anything that is not an intact payload. */
    fun decode(bytes: ByteArray?): InkDocument? {
        if (bytes == null || bytes.size <= HEADER) return null
        for (i in MAGIC.indices) if (bytes[i] != MAGIC[i]) return null
        if (bytes[8].toInt() != VERSION) return null

        val rawLength = readInt(bytes, 12)
        val expectedCrc = readInt(bytes, 16)
        // A corrupt length must not become a huge allocation, so it is sanity-checked first.
        if (rawLength <= 0 || rawLength > MAX_RAW) return null

        val inflater = Inflater()
        val raw = try {
            inflater.setInput(bytes, HEADER, bytes.size - HEADER)
            val out = ByteArray(rawLength)
            var n = 0
            while (n < rawLength && !inflater.finished()) {
                val step = inflater.inflate(out, n, rawLength - n)
                if (step == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                n += step
            }
            if (n != rawLength) return null
            out
        } catch (_: Throwable) {
            return null
        } finally {
            inflater.end()
        }

        if (CRC32().apply { update(raw) }.value.toInt() != expectedCrc) return null
        val doc = InkDocument.parse(String(raw, Charsets.UTF_8)) ?: return null
        // Whatever pictures the document brought with it are kept, so they show wherever it is
        // opened - the copy here is what the page draws from.
        readPictures(bytes)?.forEach { (id, png) -> Pictures.keep(id, png) }
        return doc
    }

    // ---- pictures --------------------------------------------------------------

    /*
     * The pictures ride after the compressed handwriting:
     *
     *     [header][deflated json] [id-length(2) id length(4) png]... [count(4) trailer-length(4) INKPICS1]
     *
     * Read from the end, so finding them never depends on where the deflate stream stopped, and
     * an older build - which inflates the handwriting and stops - simply never looks. PNGs are
     * stored as they are: they are compressed already, and deflating them again is time for
     * nothing on every save.
     */
    private val PICS_MAGIC = "INKPICS1".toByteArray(Charsets.US_ASCII)
    private const val PICS_FOOTER = 16

    private fun withPictures(payload: ByteArray, ids: Set<String>): ByteArray {
        val found = ids.sorted().mapNotNull { id -> Pictures.bytes(id)?.let { id to it } }
        if (found.isEmpty()) return payload
        val out = java.io.ByteArrayOutputStream(payload.size + found.sumOf { it.second.size + 64 })
        out.write(payload)
        val start = out.size()
        for ((id, png) in found) {
            val name = id.toByteArray(Charsets.US_ASCII)
            out.write(name.size ushr 8); out.write(name.size and 0xFF)
            out.write(name)
            out.write(intBytes(png.size))
            out.write(png)
        }
        val length = out.size() - start
        out.write(intBytes(found.size))
        out.write(intBytes(length))
        out.write(PICS_MAGIC)
        return out.toByteArray()
    }

    /** The pictures a payload carries, by id; null when it carries none. */
    fun readPictures(bytes: ByteArray?): Map<String, ByteArray>? = runCatching {
        if (bytes == null || bytes.size < HEADER + PICS_FOOTER) return null
        val end = bytes.size
        for (i in PICS_MAGIC.indices) if (bytes[end - 8 + i] != PICS_MAGIC[i]) return null
        val count = readInt(bytes, end - 16)
        val length = readInt(bytes, end - 12)
        var at = end - PICS_FOOTER - length
        if (count <= 0 || length <= 0 || at < HEADER) return null
        val out = LinkedHashMap<String, ByteArray>()
        repeat(count) {
            val n = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)
            at += 2
            val id = String(bytes, at, n, Charsets.US_ASCII); at += n
            val size = readInt(bytes, at); at += 4
            if (size < 0 || at + size > end - PICS_FOOTER) return null
            out[id] = bytes.copyOfRange(at, at + size); at += size
        }
        out
    }.getOrNull()

    /** Which pictures a payload carries, without copying them out. */
    fun pictureIds(bytes: ByteArray?): Set<String> = readPictures(bytes)?.keys.orEmpty()

    private fun intBytes(v: Int) = ByteArray(4).also { writeInt(it, 0, v) }

    /** Cheap test used when scanning a file, before committing to a full decode. */
    fun looksLikePayload(bytes: ByteArray, at: Int = 0): Boolean {
        if (at + MAGIC.size > bytes.size) return false
        for (i in MAGIC.indices) if (bytes[at + i] != MAGIC[i]) return false
        return true
    }

    /** 64 MB of JSON is far beyond any real document and well short of an OOM. */
    private const val MAX_RAW = 64 * 1024 * 1024

    private fun writeInt(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 24).toByte()
        b[at + 1] = (v ushr 16).toByte()
        b[at + 2] = (v ushr 8).toByte()
        b[at + 3] = v.toByte()
    }

    private fun readInt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or
            ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or
            (b[at + 3].toInt() and 0xFF)
}
