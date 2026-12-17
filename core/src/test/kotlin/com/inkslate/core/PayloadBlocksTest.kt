package com.inkslate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.Adler32
import java.util.zip.CRC32

/**
 * The handwriting carried inside a document, built block by block.
 *
 * What it must never do is change what a document holds: every payload is decoded here by the
 * same reader every build uses and compared with the document it was made from, through a run
 * of the edits writing actually makes.
 */
class PayloadBlocksTest {
    private fun mark(id: String, x: Float, y: Float, updated: Long = 1L) = Stroke(
        id, Stroke.Kind.FREEHAND, 0xFF202020.toInt(), 1.5f,
        (0 until 80).map { k -> InkPoint(x + k * 0.9f, y + (k % 9), 0.6f) }, updatedUtc = updated
    )

    private fun doc(pages: Map<String, List<Stroke>>, deleted: Map<String, Long> = emptyMap()) = InkDocument(
        docId = "blocks", source = InkDocument.SourceRef("blocks.pdf", "pdf"),
        pageSizes = listOf(InkDocument.PageSize(2400f, 3200f), InkDocument.PageSize(612f, 792f)),
        pages = pages, deleted = deleted, clocks = mapOf("tab" to 42L)
    )

    @Test fun `checksums combine exactly as if computed over the joined bytes`() {
        val random = java.util.Random(3)
        repeat(50) {
            val a = ByteArray(random.nextInt(5000)).also(random::nextBytes)
            val b = ByteArray(random.nextInt(5000)).also(random::nextBytes)
            val crcA = CRC32().apply { update(a) }.value; val crcB = CRC32().apply { update(b) }.value
            val adA = Adler32().apply { update(a) }.value; val adB = Adler32().apply { update(b) }.value
            assertEquals(CRC32().apply { update(a); update(b) }.value, InkPayload.crc32Combine(crcA, crcB, b.size.toLong()))
            assertEquals(Adler32().apply { update(a); update(b) }.value, InkPayload.adler32Combine(adA, adB, b.size.toLong()))
        }
    }

    @Test fun `every payload decodes to exactly the document through a run of edits`() {
        val random = java.util.Random(11)
        val page = ArrayList((0 until 3000).map { mark("s-$it", random.nextInt(2300).toFloat(), random.nextInt(3100).toFloat()) })
        val other = listOf(mark("o-1", 10f, 10f), mark("o-2", 50f, 50f))
        val deleted = HashMap<String, Long>()
        var minted = 0
        repeat(200) { step ->
            when (random.nextInt(4)) {
                0, 1 -> page += mark("n-${minted++}", random.nextInt(2300).toFloat(), 40f)
                2 -> if (page.isNotEmpty()) deleted[page.removeAt(random.nextInt(page.size)).id] = System.currentTimeMillis()
                3 -> if (page.isNotEmpty()) {
                    val i = random.nextInt(page.size)
                    page[i] = page[i].copy(points = page[i].points.map { it.copy(x = it.x + 3f) }, updatedUtc = step + 2L)
                }
            }
            val d = doc(mapOf("0" to page.toList(), "1" to other), deleted.toMap())
            val decoded = InkPayload.decode(InkPayload.encodeHandwriting(d))
            assertEquals("step $step", d.compacted(), decoded)
        }
        // And the empty document, and one with an empty page.
        assertEquals(doc(emptyMap()).compacted(), InkPayload.decode(InkPayload.encodeHandwriting(doc(emptyMap()))))
        val withEmpty = doc(mapOf("0" to emptyList(), "1" to other))
        assertEquals(withEmpty.compacted(), InkPayload.decode(InkPayload.encodeHandwriting(withEmpty)))
    }

    @Test fun `one more stroke on a dense page costs a block, not the page`() {
        val page = ArrayList((0 until 8300).map { mark("d-$it", (it * 37 % 2300).toFloat(), (it * 53 % 3100).toFloat()) })
        val full = System.nanoTime()
        val first = InkPayload.encodeHandwriting(doc(mapOf("0" to page.toList())))
        val fullMs = (System.nanoTime() - full) / 1_000_000
        repeat(5) { page += mark("warm-$it", 5f, 5f); InkPayload.encodeHandwriting(doc(mapOf("0" to page.toList()))) }
        val started = System.nanoTime()
        repeat(20) { page += mark("w-$it", 5f, 5f); InkPayload.encodeHandwriting(doc(mapOf("0" to page.toList()))) }
        val perSaveMs = (System.nanoTime() - started) / 1_000_000 / 20
        println("whole page ${fullMs}ms (${first.size / 1024}KB), then ${perSaveMs}ms per save")
        assertTrue("a save after one stroke took ${perSaveMs}ms against ${fullMs}ms for the page", perSaveMs * 8 < fullMs)
    }
}
