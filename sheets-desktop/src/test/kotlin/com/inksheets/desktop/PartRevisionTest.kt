package com.inksheets.desktop

import com.inksheets.ui.*
import com.inkslate.core.InkDocument
import com.inkslate.core.Stroke
import com.inkslate.core.InkPoint
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PartRevisionTest {
    @get:Rule val tmp=TemporaryFolder()
    private val platform=DesktopSheetsPlatform {}
    private fun pdf(name:String,offset:Float=0f,extra:Boolean=false):File {
        val file=File(tmp.root,name)
        PDDocument().use { pdf ->
            val page=PDPage()
            pdf.addPage(page)
            PDPageContentStream(pdf,page).use { draw ->
                repeat(12) { draw.addRect(40f,90f+it*40+offset,400f,5f) }
                if(extra) draw.addRect(40f,680f,5f,5f)
                draw.fill()
            }
            pdf.save(file)
        }
        return file
    }
    private fun marked():File {
        val old=pdf("older.pdf")
        val stroke=Stroke("test:1",Stroke.Kind.LINE,-1,1f,listOf(InkPoint(1f,1f,1f),InkPoint(5f,8f,1f)))
        val doc=InkDocument.create(old.name,"pdf",1,old.length(),"").copy(pages=mapOf("0" to listOf(stroke)))
        platform.embedMarks(old,doc)
        return old
    }

    @Test fun `aligned revision carries ink and keeps byte exact backup`() = runBlocking {
        val old=marked()
        val bytes=old.readBytes()
        val marks=platform.embeddedMarks(old)!!
        val fresh=pdf("new.pdf",extra=true)
        val review=inspectRevision(platform,old,fresh)
        assertNull(review.issue)
        val backup=File(tmp.root,"backup.pdf")
        replaceEdition(platform,old,fresh,review,tmp.newFolder()){ old.copyTo(backup) }
        assertArrayEquals(bytes,backup.readBytes())
        assertEquals(marks.pages,platform.embeddedMarks(old)?.pages)
        assertNull(platform.embeddedMarks(fresh))
    }

    @Test fun `reject shifted staff positions and changed incoming files`() = runBlocking {
        val old=marked()
        val bytes=old.readBytes()
        assertNotNull(inspectRevision(platform,old,pdf("moved.pdf",10f)).issue)
        val file=pdf("new.pdf")
        val review=inspectRevision(platform,old,file)
        file.appendText("late change")
        assertTrue(runCatching {replaceEdition(platform,old,file,review,tmp.newFolder()){old}}.isFailure)
        assertArrayEquals(bytes,old.readBytes())
    }

    @Test fun `a failed backup cannot alter the original`() = runBlocking {
        val old=pdf("old.pdf")
        val bytes=old.readBytes()
        val file=pdf("new.pdf",extra=true)
        val review=inspectRevision(platform,old,file)
        val stage=tmp.newFolder()
        val error=runCatching {replaceEdition(platform,old,file,review,stage){error("full disk")}}.exceptionOrNull()
        assertEquals("full disk",error?.message)
        assertArrayEquals(bytes,old.readBytes())
        assertTrue(stage.listFiles()!!.isEmpty())
    }
}
