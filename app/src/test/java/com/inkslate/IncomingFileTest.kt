package com.inkslate

import com.inkslate.data.IncomingFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class IncomingFileTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `a person's own file is found whatever name its storage goes by`() {
        val want = "/storage/emulated/0/Download/Lab 4.pdf"
        for (p in listOf(want, "/mnt/user/0/emulated/0/Download/Lab 4.pdf", "/data/media/0/Download/Lab 4.pdf", "/sdcard/Download/Lab 4.pdf"))
            assertEquals(want, IncomingFile.sharedPath(p))
        assertEquals("/storage/1A2B-3C4D/School/Lab.pdf", IncomingFile.sharedPath("/mnt/media_rw/1A2B-3C4D/School/Lab.pdf"))
    }

    @Test fun `another app's own copy is not taken for the document`() {
        for (p in listOf("/data/user/0/com.google.android.gm/cache/Lab.pdf", "/storage/emulated/0/Android/data/com.canvas/files/Lab.pdf",
            "/storage/emulated/0/Android/media/com.whatsapp/Lab.pdf", "pipe:[1234]", "/storage/emulated/0/../../data/x.pdf"))
            assertNull(p, IncomingFile.sharedPath(p))
    }

    @Test fun `the same attachment opened again is the copy already made`() {
        val dir = tmp.newFolder()
        val first = File(dir, "Lab.pdf").apply { writeText("one") }
        File(dir, "Lab (1).pdf").writeText("two")
        val arriving = File(dir, ".Lab.pdf.arriving").apply { writeText("one") }
        assertEquals(first, IncomingFile.alreadyCopied(dir, "Lab.pdf", arriving))
        arriving.writeText("six")
        assertNull(IncomingFile.alreadyCopied(dir, "Lab.pdf", arriving))
    }
}
