package com.inksheets.ui

import androidx.compose.ui.graphics.ImageBitmap
import com.inkslate.core.InkDocument
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Identity of the two editions that were actually reviewed. */
internal data class EditionCheck(
    val original:String,
    val revision:String,
    val pages:Int,
    val marks:Int,
    val issue:String?,
    val sample:Int,
    val before:ImageBitmap?,
    val after:ImageBitmap?
)

private fun digest(file:File):String {
    val sha=MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val data=ByteArray(65536)
        while(true) {
            val read=input.read(data)
            if(read<0) break
            sha.update(data,0,read)
        }
    }
    return sha.digest().joinToString("") { "%02x".format(it) }
}

/** Background paper must not give unrelated pages a high similarity. Compare the print only. */
internal fun printAgreement(a:IntArray,b:IntArray):Double {
    if(a.size!=b.size) return 0.0
    fun printed(pixel:Int):Boolean {
        val alpha=pixel ushr 24
        val light=(pixel shr 16 and 255)*3+(pixel shr 8 and 255)*6+(pixel and 255)
        return (2550-light)*alpha>650*255
    }
    var shared=0
    var total=0
    for(i in a.indices) {
        val left=printed(a[i])
        val right=printed(b[i])
        if(left || right) total++
        if(left && right) shared++
    }
    return if(total<64) 0.0 else shared.toDouble()/total
}

private fun savedMarks(platform:SheetsPlatform,file:File):InkDocument? {
    val saved=platform.embeddedMarks(file)
    val working=platform.workingMarks(file)
    check(!File(InkDocument.sidecarPathFor(file.absolutePath)).exists()) {
        "Open and save the original to consolidate its sidecar first."
    }
    check(working==null || (working.totalStrokes==0 && saved==null) ||
        (working.docId==saved?.docId && working.pages==saved.pages && working.deleted==saved.deleted)) {
        "The working copy differs. Save and close the part before replacing it."
    }
    return saved
}

internal suspend fun inspectRevision(platform:SheetsPlatform,old:File,new:File):EditionCheck {
    require(old.canonicalFile!=new.canonicalFile) { "Choose a different file." }
    require(old.extension.equals(new.extension,true)) { "The file formats differ." }
    val previous=digest(old)
    val incoming=digest(new)
    val marks=savedMarks(platform,old)
    val count=marks?.totalStrokes ?: 0
    var before:ImageBitmap?=null
    var after:ImageBitmap?=null
    var sample=0
    val incomingInk=platform.embeddedMarks(new)
    var issue=when {
        count>0 && incomingInk!=null -> "Both editions contain annotation data."
        marks?.pages?.values?.flatten()?.any { it.imageId!=null }==true -> "Image annotations need their original assets."
        else -> null
    }
    val pages=checkNotNull(platform.peek(old)) { "Cannot open the original." }.use { a ->
        checkNotNull(platform.peek(new)) { "Cannot open the revision." }.use { b ->
            require(b.pageCount>0 && a.pageCount>0) { "No readable pages." }
            if(a.pageCount!=b.pageCount) issue="Page count changed from ${a.pageCount} to ${b.pageCount}."
            for(i in 0 until minOf(a.pageCount,b.pageCount)) {
                currentCoroutineContext().ensureActive()
                val dim=a.dimensions(i)
                val other=b.dimensions(i)
                if(dim==null || other==null || abs(dim.first-other.first)>.1f || abs(dim.second-other.second)>.1f)
                    issue="Page ${i+1} changed size."
                if(i!=0 && marks?.strokesOn(i).isNullOrEmpty() && issue==null) continue
                val left=checkNotNull(a.render(i,640)) { "Cannot render the original page ${i+1}." }
                val right=checkNotNull(b.render(i,640)) { "Cannot render the revised page ${i+1}." }
                if(issue==null && !marks?.strokesOn(i).isNullOrEmpty()) {
                    fun pixels(image:ImageBitmap)=IntArray(image.width*image.height).also { image.readPixels(it) }
                    if(left.width!=right.width || left.height!=right.height || printAgreement(pixels(left),pixels(right))<.94)
                        issue="Check page ${i+1}. The print does not line up closely enough."
                }
                if(i==0 || issue!=null || marks?.strokesOn(sample).isNullOrEmpty()) {
                    sample=i; before=left; after=right
                }
                if(issue!=null) break
            }
            b.pageCount
        }
    }
    return EditionCheck(previous,incoming,pages,count,issue,sample,before,after)
}

/** Stage, verify and back up before one same-volume commit. No fall back to truncating the original. */
internal fun replaceEdition(platform:SheetsPlatform,old:File,new:File,review:EditionCheck,
                            staging:File,backup:()->File) {
    require(review.issue==null) { review.issue.orEmpty() }
    check(old.isFile && digest(old)==review.original) { "The old part changed. Review it again." }
    val marks=savedMarks(platform,old)
    check((marks?.totalStrokes ?: 0)==review.marks) { "The markings changed." }
    check(staging.isDirectory || staging.mkdirs()) { "Cannot create staging folder." }
    val staged=File.createTempFile("revision-",".${old.extension}",staging)
    try {
        new.copyTo(staged,overwrite=true)
        check(digest(staged)==review.revision) { "The incoming file changed. Review it again." }
        if(marks!=null && review.marks>0) {
            platform.embedMarks(staged,marks)
            val verified=platform.embeddedMarks(staged)
            check(verified?.docId==marks.docId && verified.pages==marks.pages && verified.deleted==marks.deleted) {
                "Could not verify all copied markings."
            }
        }
        check(platform.pageCount(staged)==review.pages) { "Cannot verify the staged pages." }
        val kept=backup()
        check(kept.isFile && digest(kept)==review.original) { "Could not verify the recovery copy." }
        check(digest(old)==review.original) { "The original changed while preparing the revision." }
        Files.move(staged.toPath(),old.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
    } finally { staged.delete() }
}
