package com.inkslate.pdf

import com.inkslate.core.Stroke.Kind as StrokeKind
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.inkslate.data.InkDocument
import com.inkslate.data.InkFormat
import com.inkslate.ink.*
import com.inkslate.ink.BrushType
import com.inkslate.ink.DashStyle
import com.inkslate.ink.FillStyle
import com.inkslate.ink.Stroke
import com.inkslate.ink.TextFont
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Writes annotated PDFs and images.
 *
 * The `.inkdoc` sidecar is what keeps strokes editable across devices; this exporter produces the
 * artifact you actually hand in. It supports two shapes of output:
 *
 *  - [InkFormat.ANNOTATIONS] - each object becomes a real PDF annotation carrying an appearance
 *    stream. Still selectable and deletable in Acrobat, and because the appearance stream is
 *    always written, it renders identically in viewers that will not synthesise one (Chrome's
 *    PDFium among them).
 *  - [InkFormat.FLATTENED] - drawn straight into the page content. Permanent, and the safest
 *    thing to submit through a portal that strips annotations.
 *
 * ## Coordinates
 *
 * Ink is stored in display space: origin top-left, y increasing downward, matching what the user
 * saw. PDF user space is origin bottom-left, y increasing upward, and a page may additionally
 * carry a `/Rotate`. Rather than converting every point, [displayToUser] builds one `cm` matrix
 * per page and every drawing operator below is emitted in display coordinates.
 */
object InkExporter {

    private var initialised = false

    /**
     * Where the drawing surface's coordinate origin sits, when it is not the page's top-left.
     *
     * A canvas that has grown leftwards or upwards has ink at negative coordinates, because ink
     * coordinates are never rewritten - see [com.inkslate.core.InkCanvas]. The page underneath
     * still starts at its own top-left, so every mark is shifted by this on the way out. Null for
     * an ordinary document, which is nearly all of them.
     */
    var displayOrigin: Pair<Float, Float>? = null

    /** PdfBox-Android needs its resource loader primed before any document is touched. */
    fun init(context: Context) {
        if (initialised) return
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
        initialised = true
    }

    // ---- public API ----------------------------------------------------------

    /**
     * Write [doc]'s ink into [source], producing [target]. Source and target may be the same
     * path; the caller is responsible for having taken a backup first.
     *
     * [embed] is the editable copy of the handwriting, to be carried inside the result. It is
     * attached here rather than by a second pass over the finished file because the two used to
     * be separate: the exporter loaded the document, wrote it out, and then the embedder loaded
     * that result, wrote it out again, and loaded it a third time to check its work. On a
     * marked-up assignment - where the exported PDF is several megabytes of annotation - that
     * was three full parses and two full writes to produce one file.
     */
    /**
     * [rebuild] names the pages whose ink actually changed; null means all of them.
     *
     * A page nobody drew on this session already carries the right annotation from the last
     * save, sitting in [source] as bytes PdfBox will copy straight through. Taking it out and
     * building an identical one costs the geometry, the float formatting and the deflate of
     * every stroke on it, to arrive back where it started. On a notebook of a few thousand
     * marks that is nearly the whole of a save, and it is work that scales with how much has
     * ever been written rather than with what just changed.
     *
     * This only holds when [source] is our own last output. The caller establishes that; when
     * it cannot, it passes null and everything is rebuilt from the pristine document.
     *
     * [appendOnly] writes just the changed objects onto the end of [source] instead of
     * serialising the whole document again. PdfBox copies the original bytes through first -
     * measured at 8ms for 2.2MB against 277ms to write the same document out properly - so this
     * is a large win when few pages changed and a loss when most of them did, because the
     * superseded objects stay in the file. The caller decides.
     */
    fun exportPdf(
        source: File,
        target: File,
        doc: InkDocument,
        format: InkFormat,
        embed: ByteArray? = null,
        rebuild: Set<Int>? = null,
        appendOnly: Boolean = false
    ): Result<Unit> =
        runCatching {
            // Read from where it lies, not into memory.
            //
            // This used to slurp the whole file first, so that writing back over the source was
            // safe. On an eighty-six-megabyte textbook that is an eighty-six-megabyte array on a
            // heap of five hundred, next to everything the renderer is already holding, and it
            // ended in `OutOfMemoryError: Failed to allocate a 24 byte allocation`. It was never
            // needed either: the replacement is built in a temporary file and only renamed over
            // the original once it is complete, so nothing reads and writes the same bytes.
            val inPlace = appendOnly && source.absolutePath == target.absolutePath
            val startedAt = System.currentTimeMillis()
            // An appended save reuses the copy parsed when the document was opened, and rewinds
            // the file to match it. Everything else parses afresh and is closed straight after.
            val session = if (inPlace) PdfEditSession.of(source) else null
            session?.rewind(target)
            val loaded = session?.document ?: PDDocument.load(source)
            val loadedAt = System.currentTimeMillis()
            var builtAt = loadedAt
            var pageCount = 0
            try {
                val pdf = loaded
                pageCount = pdf.numberOfPages
                // Walked rather than indexed: getPage descends the page tree from the top every
                // time, and every page is looked at now, not only the ones being rebuilt.
                var pageIndex = -1
                var healed = 0
                for (page in pdf.pages) {
                    pageIndex++
                    val strokes = doc.visualStrokesOn(pageIndex)
                    val signature = doc.pageSignature(pageIndex)
                    if (rebuild != null && pageIndex !in rebuild) {
                        // The file is asked, not the record of what was last written to it.
                        // That record said pages were current when they were not, and a page of
                        // homework went out blank to every other reader - its marks safe in the
                        // embedded copy, so the app showed them, and nothing else did.
                        if (format != InkFormat.ANNOTATIONS ||
                            carriesCurrentInk(page, strokes.isNotEmpty(), signature)
                        ) continue
                        healed++
                    }

                    // Clear our previous annotations from every page being rebuilt, not only the
                    // ones that end up with strokes on them. Overwriting the same file twice
                    // used to leave two copies of the ink stacked on top of each other, and
                    // erasing something never removed the copy already written into the file.
                    // Flattening too: an export flattens onto the document as it is on disk,
                    // whose annotations may hold marks that have since been erased.
                    //
                    // Annotations do their own clearing: they keep the chunks of the page that
                    // did not change, which is what makes a save of a dense page cheap.
                    if (format != InkFormat.ANNOTATIONS) {
                        (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)
                            ?.let { removeOurAnnotations(it) }
                    }
                    if (appendOnly) markForUpdate(page)

                    when (format) {
                        InkFormat.FLATTENED -> if (strokes.isNotEmpty()) flattenOntoPage(pdf, page, strokes)
                        // A few annotations per page rather than one per stroke - the cost is
                        // per stream - and not one per page either: see [annotatePageGrouped].
                        InkFormat.ANNOTATIONS -> annotatePageGrouped(pdf, page, strokes, signature)
                    }
                    if (appendOnly) {
                        (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)
                            ?.setNeedToBeUpdated(true)
                    }
                }
                // Taken out rather than merely not added: an export is built from a copy of the
                // document, and the document carries one.
                if (embed != null) com.inkslate.data.InkEmbedder.attachPayload(pdf, embed)
                else if (!appendOnly) com.inkslate.data.InkEmbedder.detachPayload(pdf)
                builtAt = System.currentTimeMillis()

                if (appendOnly) {
                    // An incremental write only emits what is marked, and the payload hangs off
                    // the catalog's name tree. Leaving the catalog unmarked writes a file whose
                    // handwriting is the previous save's.
                    pdf.documentCatalog.cosObject.setNeedToBeUpdated(true)
                    pdf.document.trailer.setNeedToBeUpdated(true)
                    if (inPlace) appendUpdate(target) { pdf.saveIncremental(it) }
                    // Appending to something other than the file it came from still has to
                    // produce a whole document, so the original is copied through as usual.
                    else writeAtomically(target) { pdf.saveIncremental(it) }
                } else {
                    writeAtomically(target) { pdf.save(it) }
                    // The file is a different document now; anything held about it is stale.
                    PdfEditSession.release(target)
                }
                session?.noteWritten(target)
                com.inkslate.data.EventLog.info(
                    "export",
                    "${target.name}: $pageCount page(s), " +
                        "load ${loadedAt - startedAt}ms, " +
                        "build ${builtAt - loadedAt}ms, " +
                        "write ${System.currentTimeMillis() - builtAt}ms" +
                        (if (inPlace) " (appended in place)" else "") +
                        (if (healed > 0) "; $healed page(s) were out of date in the file" else "")
                )
            } finally {
                // The session keeps its document open on purpose; anything else is done with it.
                if (session == null) runCatching { loaded.close() }
            }
        }

    /**
     * Burn ink into an image and write it back out. Images have no annotation layer, so this is
     * always flattening; the sidecar remains the editable copy.
     */
    fun exportImage(source: File, target: File, doc: InkDocument, quality: Int = 92): Result<Unit> =
        runCatching {
            val src = ImagePageSource(source)
            val dim = src.pageDim(0)
            val base = src.renderPage(0, dim.width.toInt().coerceIn(120, 8192))
                ?: error("Could not decode ${source.name}")

            val out = base.copy(Bitmap.Config.ARGB_8888, true).also {
                if (it !== base) base.recycle()
            }
            val canvas = Canvas(out)
            // ink is stored against the page dimensions, so scale to the raster we decoded
            val scale = out.width / dim.width
            canvas.scale(scale, scale)
            com.inkslate.ink.StrokeRasteriser.drawAll(canvas, doc.visualStrokesOn(0))

            val png = target.extension.lowercase() in setOf("png", "webp")
            writeAtomically(target) { os ->
                if (png) out.compress(Bitmap.CompressFormat.PNG, 100, os)
                else out.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(50, 100), os)
            }
            out.recycle()
        }

    /** Turn an annotated image into a one-page PDF, sized to the image. */
    fun exportImageAsPdf(source: File, target: File, doc: InkDocument): Result<Unit> =
        runCatching {
            val src = ImagePageSource(source)
            val dim = src.pageDim(0)
            val base = src.renderPage(0, min(dim.width.toInt(), 2400).coerceAtLeast(120))
                ?: error("Could not decode ${source.name}")

            PDDocument().use { pdf ->
                // fit the image onto a page of the same aspect, capped to something sane
                val pageW = min(dim.width, 1224f)
                val pageH = pageW * (dim.height / max(1f, dim.width))
                val page = PDPage(PDRectangle(pageW, pageH))
                pdf.addPage(page)

                val img = if (base.hasAlpha()) LosslessFactory.createFromImage(pdf, base)
                else JPEGFactory.createFromImage(pdf, base, 0.92f)

                PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true)
                    .use { cs ->
                        cs.drawImage(img, 0f, 0f, pageW, pageH)
                        cs.transform(Matrix(1f, 0f, 0f, -1f, 0f, pageH))
                        // ink was captured against image pixels; rescale to page points
                        val s = pageW / dim.width
                        cs.transform(Matrix(s, 0f, 0f, s, 0f, 0f))
                        doc.visualStrokesOn(0).forEach { drawStroke(pdf, cs, it) }
                    }
                writeAtomically(target) { pdf.save(it) }
            }
            base.recycle()
        }

    /**
     * Export only pages [from]..[to] into a new document.
     *
     * Pages are removed from a loaded copy rather than copied into a fresh one, which preserves
     * the original page objects intact - fonts, embedded resources and all - instead of trying to
     * reconstruct them.
     */
    fun exportPdfRange(
        source: File,
        target: File,
        doc: InkDocument,
        format: InkFormat,
        from: Int,
        to: Int
    ): Result<Unit> = exportPdfPages(source, target, doc, format, (from..to).toList())

    /**
     * Export exactly [pages] into a new document, in document order.
     *
     * Generalises the range export, because a selection is not always contiguous: the three pages
     * of a worksheet you actually did are as likely to be 2, 5 and 6 as they are to be 2 to 4.
     * Pages are removed from a loaded copy rather than copied into a fresh one, which preserves
     * the original page objects intact - fonts, embedded resources and all - instead of trying to
     * reconstruct them.
     */
    fun exportPdfPages(
        source: File,
        target: File,
        doc: InkDocument,
        format: InkFormat,
        pages: List<Int>
    ): Result<Unit> = runCatching {
        val bytes = source.readBytes()
        PDDocument.load(bytes).use { pdf ->
            val keep = pages.filter { it in 0 until pdf.numberOfPages }.distinct().sorted()
            require(keep.isNotEmpty()) { "No pages were selected" }

            for (pageIndex in keep) {
                val strokes = doc.visualStrokesOn(pageIndex)
                val page = pdf.getPage(pageIndex)
                // What the document carries from its last save goes first, on every page kept:
                // it may show marks erased since, and flattening on top would bring them back.
                (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)
                    ?.let { removeOurAnnotations(it) }
                if (strokes.isEmpty()) continue
                when (format) {
                    InkFormat.FLATTENED -> flattenOntoPage(pdf, page, strokes)
                    InkFormat.ANNOTATIONS -> annotatePage(pdf, page, strokes)
                }
            }

            // drop the unwanted pages from the end first, so earlier indices stay valid
            val wanted = keep.toSet()
            for (i in pdf.numberOfPages - 1 downTo 0) {
                if (i !in wanted) pdf.removePage(i)
            }
            // A page range is a copy to hand in, so the editable copy the document carries does
            // not travel with it.
            com.inkslate.data.InkEmbedder.detachPayload(pdf)
            writeAtomically(target) { pdf.save(it) }
        }
    }

    // ---- page-level writing --------------------------------------------------

    /**
     * Text given a web address becomes a real link in the file, over where the text is, so the
     * saved PDF opens it in any reader. Marked with a tag of their own, not the ink's: the check
     * that a page already carries its current ink counts the ink's annotations, and links among
     * them would make every page look out of date on every save.
     */
    internal fun writeLinks(page: PDPage, strokes: List<Stroke>, toUser: Matrix) {
        val existing = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        val linked = strokes.filter { it.kind == StrokeKind.TEXT && !it.link.isNullOrBlank() && com.inkslate.core.Links.safe(it.link!!) }
        if (existing == null && linked.isEmpty()) return
        val annots = existing ?: COSArray().also { page.cosObject.setItem(COSName.ANNOTS, it) }
        for (i in annots.size() - 1 downTo 0) {
            val dict = annots.getObject(i) as? COSDictionary ?: continue
            if ((dict.getDictionaryObject(COSName.getPDFName(ANNOT_KEY)) as? COSString)?.string == LINK_TAG) annots.remove(i)
        }
        for (s in linked) {
            val b = s.rawBounds()
            val corners = listOf(b.left to b.top, b.right to b.top, b.left to b.bottom, b.right to b.bottom).map { (x, y) -> mapPoint(toUser, x, y) }
            val rect = PDRectangle(
                corners.minOf { it[0] }, corners.minOf { it[1] },
                corners.maxOf { it[0] } - corners.minOf { it[0] }, corners.maxOf { it[1] } - corners.minOf { it[1] }
            )
            annots.add(COSDictionary().apply {
                setItem(COSName.TYPE, COSName.getPDFName("Annot"))
                setItem(COSName.SUBTYPE, COSName.getPDFName("Link"))
                setItem(COSName.RECT, rect.cosObject)
                // No visible border: the text is underlined already.
                setItem(COSName.getPDFName("Border"), COSArray().apply { add(com.tom_roush.pdfbox.cos.COSInteger.ZERO); add(com.tom_roush.pdfbox.cos.COSInteger.ZERO); add(com.tom_roush.pdfbox.cos.COSInteger.ZERO) })
                setItem(COSName.A, COSDictionary().apply {
                    setItem(COSName.TYPE, COSName.getPDFName("Action"))
                    setItem(COSName.S, COSName.getPDFName("URI"))
                    setItem(COSName.getPDFName("URI"), COSString(s.link))
                })
                setItem(COSName.getPDFName(ANNOT_KEY), COSString(LINK_TAG))
            })
        }
    }

    internal fun flattenOntoPage(pdf: PDDocument, page: PDPage, strokes: List<Stroke>) {
        writeLinks(page, strokes, toUserFor(page))
        PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.saveGraphicsState()
            cs.transform(toUserFor(page))
            strokes.sortedBy { if (it.isHighlighter) 0 else 1 }.forEach { drawStroke(pdf, cs, it) }
            cs.restoreGraphicsState()
        }
    }

    internal fun annotatePage(pdf: PDDocument, page: PDPage, strokes: List<Stroke>) {
        val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
            ?: COSArray().also { page.cosObject.setItem(COSName.ANNOTS, it) }

        removeOurAnnotations(annots)

        val toUser = toUserFor(page)
        writeLinks(page, strokes, toUser)
        for (s in strokes.sortedBy { if (it.isHighlighter) 0 else 1 }) {
            val dict = buildAnnotation(pdf, page, s, toUser) ?: continue
            annots.add(dict)
        }
    }

    /**
     * A page's ink as a handful of annotations, one per region of the page, rebuilding only the
     * regions whose marks changed.
     *
     * One annotation per stroke costs a stream per stroke, which is what made saves slow first.
     * One annotation per page fixed that, but made every save rebuild every mark on the page: on
     * a single-page notebook of eight thousand marks that was ten seconds of work after each
     * pause, most of the session spent saving, and the garbage it made stalled the pen. Regions
     * are the middle: writing in one corner rebuilds that corner. Each region annotation carries
     * a fingerprint of exactly what it drew ([CHUNK_SIG_KEY]); one that still matches is left as
     * it is in the file - its picture is not even read.
     *
     * Highlighter regions come before ink regions, so ink stays on top of highlighting across
     * region edges just as it does within one. Inside a region marks keep their document order,
     * and a crowded region is split into runs of [CHUNK_MARKS] so that one dense paragraph does
     * not become the new whole page.
     *
     * Every region is stamped with the page's [signature] as well, which is what
     * [carriesCurrentInk] (and the laptop) look at to know the page is current.
     */
    internal fun annotatePageGrouped(
        pdf: PDDocument,
        page: PDPage,
        strokes: List<Stroke>,
        /** What [InkDocument.pageSignature] said of the ink drawn here; see [carriesCurrentInk]. */
        signature: Long? = null
    ) {
        val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
            ?: COSArray().also { page.cosObject.setItem(COSName.ANNOTS, it) }
        writeLinks(page, strokes, toUserFor(page))

        val box = page.mediaBox
        val toUser = toUserFor(page)
        // Anything that moves where a region's picture lands invalidates it, not only its marks.
        val placement = placementHash(box, toUser)
        val chunks = chunksOf(strokes)

        // Ours as they stand, by region; everything else on the page is left exactly where it is.
        val existing = HashMap<String, COSDictionary>()
        for (i in annots.size() - 1 downTo 0) {
            val dict = annots.getObject(i) as? COSDictionary ?: continue
            if (!isOurs(dict)) continue
            annots.remove(i)
            val key = (dict.getDictionaryObject(COSName.getPDFName(CHUNK_KEY)) as? COSString)?.string
            if (key != null && key !in existing) existing[key] = dict else releaseAppearance(dict)
        }

        for ((key, marks) in chunks) {
            val sig = (chunkSignature(marks) * 31 + placement).toString()
            val kept = existing.remove(key)?.takeIf {
                (it.getDictionaryObject(COSName.getPDFName(CHUNK_SIG_KEY)) as? COSString)?.string == sig
            }
            val dict = kept ?: buildChunk(pdf, box, toUser, marks).apply {
                setItem(COSName.getPDFName(CHUNK_KEY), COSString(key))
                setItem(COSName.getPDFName(CHUNK_SIG_KEY), COSString(sig))
            }
            if (kept != null) {
                // Only the small dictionary is touched; its picture stays as it was.
                kept.setNeedToBeUpdated(true)
            }
            signature?.let { dict.setItem(COSName.getPDFName(SIG_KEY), COSString(it.toString())) }
            annots.add(dict)
        }
        // Regions that are empty now, or whose picture was out of date and has been redrawn.
        existing.values.forEach { releaseAppearance(it) }
    }

    /** Ordered regions of [strokes]: every highlighter region first, then the ink. */
    internal fun chunksOf(strokes: List<Stroke>): List<Pair<String, List<Stroke>>> {
        val byRegion = java.util.TreeMap<String, MutableList<Stroke>>()
        for (s in strokes) {
            val b = s.boundsBox()
            val cx = (b.left + b.right) / 2f
            val cy = (b.top + b.bottom) / 2f
            val tx = if (cx.isFinite()) kotlin.math.floor(cx / CHUNK_SIZE).toInt() else 0
            val ty = if (cy.isFinite()) kotlin.math.floor(cy / CHUNK_SIZE).toInt() else 0
            val pass = if (s.isHighlighter) 0 else 1
            // Zero-padded so the sorted order is highlighter-before-ink, then by region.
            val region = "$pass:${tx + 100000}:${ty + 100000}"
            byRegion.getOrPut(region) { ArrayList() }.add(s)
        }
        val out = ArrayList<Pair<String, List<Stroke>>>()
        for ((region, marks) in byRegion) {
            marks.chunked(CHUNK_MARKS).forEachIndexed { run, part -> out += "$region:$run" to part }
        }
        return out
    }

    /** What a region drew: which marks, in what order, each as it is now. */
    internal fun chunkSignature(marks: List<Stroke>): Long {
        var h = 1469598103934665603L
        for (s in marks) {
            h = h * 31 + s.id.hashCode()
            h = h * 31 + s.updatedUtc
            h = h * 31 + s.points.size
            h = h * 31 + s.color
            h = h * 31 + s.baseWidth.toRawBits()
            s.points.firstOrNull()?.let { h = h * 31 + it.x.toRawBits(); h = h * 31 + it.y.toRawBits() }
            s.points.lastOrNull()?.let { h = h * 31 + it.x.toRawBits(); h = h * 31 + it.y.toRawBits() }
        }
        return h * 31 + marks.size
    }

    private fun placementHash(box: PDRectangle, toUser: Matrix): Long {
        var h = 17L
        for (v in floatArrayOf(box.lowerLeftX, box.lowerLeftY, box.upperRightX, box.upperRightY,
            toUser.scaleX, toUser.shearX, toUser.shearY, toUser.scaleY, toUser.translateX, toUser.translateY)
        ) h = h * 31 + v.toRawBits()
        return h
    }

    private fun buildChunk(pdf: PDDocument, box: PDRectangle, toUser: Matrix, marks: List<Stroke>): COSDictionary {
        val res = com.tom_roush.pdfbox.pdmodel.PDResources()
        val ap = PDAppearanceStream(pdf).apply {
            bBox = box
            resources = res
        }
        // Written here when every mark in the region is one this app can emit itself, which on
        // handwriting is all of them. See [InkOps] for what that buys.
        if (InkOps.canEmitAll(marks)) {
            val content = InkOps.emitPage(marks, toUser, res)
            ap.cosObject.createOutputStream(COSName.FLATE_DECODE).use { it.write(content) }
        } else {
            PDPageContentStream(pdf, ap).use { cs ->
                cs.saveGraphicsState()
                cs.transform(toUser)
                marks.sortedBy { if (it.isHighlighter) 0 else 1 }
                    .forEach { drawStroke(pdf, cs, it) }
                cs.restoreGraphicsState()
            }
        }
        return COSDictionary().apply {
            setItem(COSName.TYPE, COSName.getPDFName("Annot"))
            setItem(COSName.SUBTYPE, COSName.getPDFName("Stamp"))
            setItem(COSName.RECT, box.cosObject)
            setInt(COSName.F, 4)
            setItem(COSName.T, COSString(ANNOT_TAG))
            setItem(COSName.getPDFName(ANNOT_KEY), COSString(ANNOT_TAG))
            setItem(COSName.AP, PDAppearanceDictionary().apply { setNormalAppearance(ap) }.cosObject)
        }
    }

    private fun isOurs(dict: COSDictionary): Boolean =
        (dict.getDictionaryObject(COSName.getPDFName(ANNOT_KEY)) as? COSString)?.string == ANNOT_TAG ||
            (dict.getDictionaryObject(COSName.T) as? COSString)?.string == ANNOT_TAG

    /**
     * Whether [page] already shows exactly the ink whose signature is [signature]: annotations of
     * ours that are all stamped with it, or none of ours at all when the page has no ink.
     *
     * An annotation from before the stamp existed, or from the per-mark format, does not count as
     * current, so a document written by an older build is redrawn once and is right from then on.
     */
    internal fun carriesCurrentInk(page: PDPage, hasInk: Boolean, signature: Long): Boolean {
        val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        var ours = 0
        var stamped = true
        for (i in 0 until (annots?.size() ?: 0)) {
            val dict = annots!!.getObject(i) as? COSDictionary ?: continue
            if (!isOurs(dict)) continue
            ours++
            if ((dict.getDictionaryObject(COSName.getPDFName(SIG_KEY)) as? COSString)
                    ?.string != signature.toString()
            ) stamped = false
        }
        return if (hasInk) ours >= 1 && stamped else ours == 0
    }

    /**
     * One annotation per object. Freehand becomes a genuine `/Ink` annotation with an `/InkList`,
     * so other editors understand it as ink; everything else becomes a `/Stamp`, which is the
     * honest generic carrier for "this object has a custom appearance".
     */
    /**
     * Remove annotations this app wrote, leaving everyone else's alone.
     *
     * Matched on a private key first and the title second. Deleting an annotation a marker or a
     * classmate added would be far worse than leaving a stale one of ours behind, so the match
     * has to be something only this app writes.
     */
    internal fun removeOurAnnotations(annots: COSArray) {
        for (i in annots.size() - 1 downTo 0) {
            val dict = annots.getObject(i) as? COSDictionary ?: continue
            val mine = (dict.getDictionaryObject(COSName.getPDFName(ANNOT_KEY)) as? COSString)
                ?.string == ANNOT_TAG ||
                (dict.getDictionaryObject(COSName.T) as? COSString)?.string == ANNOT_TAG
            if (mine) {
                annots.remove(i)
                releaseAppearance(dict)
            }
        }
    }

    /**
     * Hand back the memory a removed annotation's pictures were holding.
     *
     * The editor keeps one parsed copy of the document open for as long as the document is, and
     * saves into it after every pause. A PdfBox stream keeps its bytes in that document's scratch
     * store until it is closed, not until nothing refers to it, so every appearance a save took
     * away stayed resident: a few megabytes per save on a page of notes, until the heap was full
     * enough that collecting it stalled the pen. Closing the document was the only way to get it
     * back, which is why reopening the app made drawing smooth again.
     *
     * Only ever called on an annotation this app wrote and has just taken off the page, so
     * nothing else can be reading these streams.
     */
    internal fun releaseAppearance(annotation: COSDictionary) {
        val ap = annotation.getDictionaryObject(COSName.AP) as? COSDictionary ?: return
        for (key in listOf(COSName.N, COSName.D, COSName.R)) {
            when (val entry = ap.getDictionaryObject(key)) {
                is COSStream -> closeQuietly(entry)
                // An appearance with states: one picture per state.
                is COSDictionary -> entry.values.forEach { state ->
                    ((state as? COSObject)?.`object` ?: state).let { if (it is COSStream) closeQuietly(it) }
                }
                else -> Unit
            }
        }
    }

    /**
     * Mark [page] and every page-tree node above it as changed, for an incremental write.
     *
     * PdfBox 2 finds what to write by walking down from the catalog, and only steps into a
     * dictionary that is marked. Marking the page alone left it out of the update whenever it
     * sat under a page-tree node: the file kept its old annotations while carrying the new
     * handwriting, so the app looked right and every other reader showed the previous save.
     */
    internal fun markForUpdate(page: PDPage) {
        var node: COSDictionary? = page.cosObject
        var guard = 0
        while (node != null && guard++ < 64) {
            node.setNeedToBeUpdated(true)
            node = node.getDictionaryObject(COSName.PARENT) as? COSDictionary
        }
    }

    internal fun closeQuietly(stream: COSStream) {
        runCatching { stream.close() }
    }

    private fun buildAnnotation(
        pdf: PDDocument,
        page: PDPage,
        s: Stroke,
        toUser: Matrix
    ): COSDictionary? {
        val b = s.bounds()
        if (b.isEmpty && s.kind != StrokeKind.TEXT) return null

        // pad for line width, then map the display-space box into user space
        val pad = max(2f, s.baseWidth)
        val corners = listOf(
            b.left - pad to b.top - pad, b.right + pad to b.top - pad,
            b.right + pad to b.bottom + pad, b.left - pad to b.bottom + pad
        ).map { (x, y) -> mapPoint(toUser, x, y) }

        val minX = corners.minOf { it[0] }; val maxX = corners.maxOf { it[0] }
        val minY = corners.minOf { it[1] }; val maxY = corners.maxOf { it[1] }
        val rect = PDRectangle(minX, minY, maxX - minX, maxY - minY)

        val ap = PDAppearanceStream(pdf).apply {
            bBox = rect
            resources = com.tom_roush.pdfbox.pdmodel.PDResources()
            // BBox is already in user space, so the form keeps its identity matrix
        }
        PDPageContentStream(pdf, ap).use { cs ->
            cs.saveGraphicsState()
            cs.transform(toUser)
            drawStroke(pdf, cs, s)
            cs.restoreGraphicsState()
        }

        val dict = COSDictionary().apply {
            setItem(COSName.TYPE, COSName.getPDFName("Annot"))
            setItem(COSName.SUBTYPE, COSName.getPDFName(if (s.isFreehand) "Ink" else "Stamp"))
            setItem(COSName.RECT, rect.cosObject)
            setInt(COSName.F, 4)                       // Print flag: appears in printed output
            setItem(COSName.T, COSString(ANNOT_TAG))
            // A key of our own, so recognising our annotations does not depend on the title -
            // which any PDF editor is free to rewrite.
            setItem(COSName.getPDFName(ANNOT_KEY), COSString(ANNOT_TAG))
            setFloat(COSName.CA, s.effectiveAlpha.coerceIn(0f, 1f))
            setItem(COSName.C, colorArray(s.color))
            setItem(
                COSName.getPDFName("BS"),
                COSDictionary().apply {
                    setFloat(COSName.W, s.baseWidth)
                    setItem(COSName.S, COSName.getPDFName("S"))
                }
            )
            setItem(
                COSName.AP,
                PDAppearanceDictionary().apply { setNormalAppearance(ap) }.cosObject
            )
        }

        if (s.isFreehand) {
            // /InkList: one array of alternating x y per stroke path, in user space
            val inkList = COSArray()
            val path = COSArray()
            for (p in s.points) {
                val u = mapPoint(toUser, p.x, p.y)
                path.add(COSFloat(u[0])); path.add(COSFloat(u[1]))
            }
            inkList.add(path)
            dict.setItem(COSName.getPDFName("InkList"), inkList)
        }
        return dict
    }

    // ---- stroke drawing ------------------------------------------------------

    /** Emit one object as PDF operators, in display coordinates. */
    internal fun drawStroke(pdf: PDDocument, cs: PDPageContentStream, s: Stroke) {
        cs.saveGraphicsState()

        // transparency and blend mode
        //
        // A tinted fill is a wash, and it has to be one here too. The renderer paints it at a
        // quarter opacity behind a full-strength outline; this used to export it solid, so a
        // shaded box on screen came out of the exporter as a filled-in one - which for anything
        // shaded to mean something, a fraction bar or a highlighted cell, inverts what it says.
        // Only the fill is affected: a closed shape's non-stroking colour is not used for
        // anything else, and text and tables are not closed shapes.
        val alpha = s.effectiveAlpha.coerceIn(0f, 1f)
        val tinted = s.isClosedShape && s.fill == FillStyle.TINTED
        val gs = PDExtendedGraphicsState().apply {
            strokingAlphaConstant = alpha
            nonStrokingAlphaConstant = if (tinted) alpha * TINT_ALPHA else alpha
            if (s.usesMultiply) blendMode = BlendMode.MULTIPLY
        }
        cs.setGraphicsStateParameters(gs)

        s.rotationMatrix()?.let { m ->
            val c = s.rawBounds()
            val rad = Math.toRadians(s.rotation.toDouble())
            // rotate about the object centre, in display space
            cs.transform(Matrix(1f, 0f, 0f, 1f, c.centerX(), c.centerY()))
            cs.transform(
                Matrix(
                    cos(rad).toFloat(), sin(rad).toFloat(),
                    (-sin(rad)).toFloat(), cos(rad).toFloat(), 0f, 0f
                )
            )
            cs.transform(Matrix(1f, 0f, 0f, 1f, -c.centerX(), -c.centerY()))
        }

        setColor(cs, s)
        cs.setLineCapStyle(if (s.brush == BrushType.MARKER || (s.isHighlighter && s.usesFlatTip)) 2 else 1)
        cs.setLineJoinStyle(1)
        s.dash.pattern?.let { cs.setLineDashPattern(it, 0f) }

        when (s.kind) {
            StrokeKind.FREEHAND -> drawFreehand(cs, s)
            StrokeKind.LINE, StrokeKind.ARROW -> drawLine(cs, s)
            StrokeKind.RECT -> drawRect(cs, s)
            StrokeKind.ELLIPSE -> drawEllipse(cs, s)
            StrokeKind.TABLE -> drawTable(pdf, cs, s)
            StrokeKind.TEXT -> drawText(pdf, cs, s)
            StrokeKind.IMAGE -> drawEmbeddedImage(pdf, cs, s)
        }

        cs.restoreGraphicsState()
    }

    private fun drawFreehand(cs: PDPageContentStream, s: Stroke) {
        if (s.points.isEmpty()) return
        if (s.points.size == 1) {
            val p = s.points[0]
            cs.setLineWidth(max(0.05f, p.width))
            cs.moveTo(p.x, p.y); cs.lineTo(p.x + 0.01f, p.y); cs.stroke()
            return
        }

        if (s.usesOutlineRender) {
            // The same polygons the screen fills, written straight out as path operators. PDF has
            // no variable-width stroke, so tapered ink has to be a filled shape either way - and
            // taking the geometry from the shared builder rather than re-tracing a rendered path
            // is what makes the exported letter identical to the drawn one. It is also what stops
            // closed letters like 0 and D coming back filled in solid: every contour here is
            // convex and wound the same way, so `f` can only ever union them.
            emitContours(cs, com.inkslate.core.StrokeOutline.contours(s))
            cs.fill()
            return
        }

        cs.setLineWidth(max(0.05f, s.baseWidth))
        cs.moveTo(s.points[0].x, s.points[0].y)
        if (s.roundMarker && s.isHighlighter) {
            s.forEachMarkerCurve { a, b, c, d, x, y -> cs.curveTo(a, b, c, d, x, y) }
        } else for (i in 1 until s.points.size) {
            val prev = s.points[i - 1]; val cur = s.points[i]
            cs.curveTo1(prev.x, prev.y, (prev.x + cur.x) / 2f, (prev.y + cur.y) / 2f)
        }
        cs.lineTo(s.points.last().x, s.points.last().y)
        cs.stroke()
    }

    /**
     * Round to a hundredth of a point.
     *
     * Coordinates arrive with whatever precision the arithmetic produced, and every digit past
     * this is a character written into the content stream and then compressed - tens of
     * thousands of times over on a marked-up document. A hundredth of a point is a five-hundredth
     * of a millimetre: below what a printer can put on paper, let alone what an eye can find.
     */
    private fun snap(v: Float): Float = kotlin.math.round(v * 100f) / 100f

    /** Write closed polygons out as PDF path operators, ready for a single fill. */
    private fun emitContours(cs: PDPageContentStream, contours: List<FloatArray>) {
        for (poly in contours) {
            if (poly.size < 6) continue
            cs.moveTo(snap(poly[0]), snap(poly[1]))
            var i = 2
            while (i < poly.size) {
                cs.lineTo(snap(poly[i]), snap(poly[i + 1]))
                i += 2
            }
            cs.closePath()
        }
    }

    private fun drawLine(cs: PDPageContentStream, s: Stroke) {
        val a = s.points.first(); val b = s.points.last()
        cs.setLineWidth(max(0.05f, s.baseWidth))
        cs.moveTo(a.x, a.y); cs.lineTo(b.x, b.y); cs.stroke()
        for (end in s.lineEndPaths()) {
            cs.moveTo(end[0].first, end[0].second)
            for (i in 1 until end.size) cs.lineTo(end[i].first, end[i].second)
            cs.stroke()
        }
    }

    /**
     * Draw a pasted image.
     *
     * The content stream is flipped vertically for ink, so the image needs that flip undone
     * around its own rectangle - otherwise a captured diagram exports upside down.
     */
    private fun drawEmbeddedImage(pdf: PDDocument, cs: PDPageContentStream, s: Stroke) {
        val id = s.imageId ?: return
        val source = imageResolver?.invoke(id) ?: return
        val r = s.rectOf()
        // A cropped image is trimmed before it is embedded rather than clipped afterwards, so the
        // discarded edges are not carried in the exported file at all.
        val crop = s.cropPixels(source.width, source.height)
        val bmp = if (crop == null) source else runCatching {
            android.graphics.Bitmap.createBitmap(
                source, crop[0], crop[1], crop[2] - crop[0], crop[3] - crop[1]
            )
        }.getOrDefault(source)
        runCatching {
            val img = if (bmp.hasAlpha()) LosslessFactory.createFromImage(pdf, bmp)
            else JPEGFactory.createFromImage(pdf, bmp, 0.92f)
            cs.saveGraphicsState()
            cs.transform(Matrix(1f, 0f, 0f, -1f, 0f, r.top + r.bottom))
            cs.drawImage(img, r.left, r.top, r.width(), r.height())
            cs.restoreGraphicsState()
        }
        // Only the trimmed copy is ours to free. The source belongs to the image cache and may
        // still be on screen.
        if (bmp !== source) bmp.recycle()
    }

    /** Supplies bitmaps for embedded images; set by the caller before exporting. */
    var imageResolver: ((String) -> android.graphics.Bitmap?)? = null

    private fun drawRect(cs: PDPageContentStream, s: Stroke) {
        val r = s.rectOf()
        cs.setLineWidth(max(0.05f, s.baseWidth))
        cs.addRect(r.left, r.top, r.width(), r.height())
        finishShape(cs, s)
    }

    private fun drawEllipse(cs: PDPageContentStream, s: Stroke) {
        val r = s.rectOf()
        val cx = r.centerX(); val cy = r.centerY()
        val rx = r.width() / 2f; val ry = r.height() / 2f
        val k = 0.5523f    // circle-to-bezier constant
        cs.setLineWidth(max(0.05f, s.baseWidth))
        cs.moveTo(cx - rx, cy)
        cs.curveTo(cx - rx, cy - ry * k, cx - rx * k, cy - ry, cx, cy - ry)
        cs.curveTo(cx + rx * k, cy - ry, cx + rx, cy - ry * k, cx + rx, cy)
        cs.curveTo(cx + rx, cy + ry * k, cx + rx * k, cy + ry, cx, cy + ry)
        cs.curveTo(cx - rx * k, cy + ry, cx - rx, cy + ry * k, cx - rx, cy)
        cs.closePath()
        finishShape(cs, s)
    }

    /** Matches the 64/255 the renderer uses for a tinted fill. */
    private const val TINT_ALPHA = 0.251f

    private fun finishShape(cs: PDPageContentStream, s: Stroke) {
        when (s.fill) {
            FillStyle.NONE -> cs.stroke()
            FillStyle.SOLID, FillStyle.TINTED -> cs.fillAndStroke()
        }
    }

    private fun drawTable(pdf: PDDocument, cs: PDPageContentStream, s: Stroke) {
        val r = s.rectOf()
        cs.setLineWidth(max(0.05f, s.baseWidth))
        if (s.fill != FillStyle.NONE) {
            cs.addRect(r.left, r.top, r.width(), r.height())
            cs.fill()
        }
        cs.addRect(r.left, r.top, r.width(), r.height())
        cs.stroke()
        com.inkslate.core.TableCells.lines(s) { x, y, x2, y2 ->
            cs.moveTo(x, y)
            cs.lineTo(x2, y2)
            cs.stroke()
        }
        com.inkslate.core.TableCells.labels(s) { text, cell, size ->
            showText(cs, PDType1Font.HELVETICA, size, s.color,
                cell.left + 3f, cell.centerY + size * .34f, text)
        }
    }

    /**
     * Text boxes. Line breaking uses the PDF font's own metrics rather than the on-screen
     * typeface, so an exported box wraps at the same words the editor showed.
     */
    private fun drawText(pdf: PDDocument, cs: PDPageContentStream, s: Stroke) {
        if (s.id.startsWith("circuit:label:")) {
            drawCircuitLabel(cs, s)
            return
        }
        val font = fontFor(s)
        fun measure(text: String): Float = runCatching {
            font.getStringWidth(sanitise(text)) / 1000f * s.textSize
        }.getOrDefault(text.length * s.textSize * 0.55f)
        val set = s.setText(::measure)
        val box = set.box.toRectF()

        // box background, then border, then the text on top
        if (s.boxFillColor != Color.TRANSPARENT) {
            cs.setNonStrokingColor(
                Color.red(s.boxFillColor), Color.green(s.boxFillColor), Color.blue(s.boxFillColor)
            )
            cs.addRect(box.left, box.top, box.width(), box.height())
            cs.fill()
        }
        if (s.boxBorder) {
            cs.setStrokingColor(Color.red(s.color), Color.green(s.color), Color.blue(s.color))
            cs.setLineWidth(max(0.4f, s.baseWidth))
            cs.addRect(box.left, box.top, box.width(), box.height())
            cs.stroke()
        }

        val ascent = runCatching {
            font.fontDescriptor.ascent / 1000f * set.size
        }.getOrDefault(set.size * 0.75f)

        var y = box.top + s.padding + ascent
        set.lines.forEachIndexed { i, line ->
            showText(cs, font, set.size, s.color, box.left + s.padding + set.offsets[i], y, line)
            y += set.size * s.lineSpacing
        }
    }

    /** Circuit labels may contain Ω and symbolic values beyond the standard PDF fonts. */
    private fun drawCircuitLabel(cs: PDPageContentStream, stroke: Stroke) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.SANS_SERIF
            textSize = stroke.textSize
        }
        val text = stroke.setText { paint.measureText(it) }
        paint.textSize = text.size
        val path = android.graphics.Path()
        var baseline = text.box.top + stroke.padding - paint.ascent()
        cs.setNonStrokingColor(Color.red(stroke.color), Color.green(stroke.color), Color.blue(stroke.color))
        for ((index, line) in text.lines.withIndex()) {
            if (line.isNotEmpty()) {
                path.reset()
                val left = text.box.left + stroke.padding + text.offsets[index]
                paint.getTextPath(line, 0, line.length, left, baseline, path)
                val points = path.approximate(0.05f)
                if (points.size >= 6) {
                    cs.moveTo(points[1], points[2])
                    for (i in 3 until points.size step 3) {
                        if (points[i] == points[i - 3]) {
                            if (points[i + 1] == points[i - 2] && points[i + 2] == points[i - 1]) continue
                            cs.closePath()
                            cs.moveTo(points[i + 1], points[i + 2])
                        } else cs.lineTo(points[i + 1], points[i + 2])
                    }
                    cs.closePath()
                    cs.fillEvenOdd()
                }
            }
            baseline += text.size * stroke.lineSpacing
        }
    }

    /** Map the document's font choice onto one of the standard-14 PDF fonts. */
    private fun fontFor(s: Stroke): PDFont = when (s.font) {
        TextFont.SERIF -> when {
            s.bold && s.italic -> PDType1Font.TIMES_BOLD_ITALIC
            s.bold -> PDType1Font.TIMES_BOLD
            s.italic -> PDType1Font.TIMES_ITALIC
            else -> PDType1Font.TIMES_ROMAN
        }
        TextFont.MONO -> when {
            s.bold && s.italic -> PDType1Font.COURIER_BOLD_OBLIQUE
            s.bold -> PDType1Font.COURIER_BOLD
            s.italic -> PDType1Font.COURIER_OBLIQUE
            else -> PDType1Font.COURIER
        }
        else -> when {
            s.bold && s.italic -> PDType1Font.HELVETICA_BOLD_OBLIQUE
            s.bold -> PDType1Font.HELVETICA_BOLD
            s.italic -> PDType1Font.HELVETICA_OBLIQUE
            else -> PDType1Font.HELVETICA
        }
    }

    /**
     * Draw a run of text. The content stream is flipped (y grows downward), so the text matrix
     * gets an extra vertical flip or the glyphs come out mirrored.
     */
    private fun showText(
        cs: PDPageContentStream, font: PDFont, size: Float, color: Int,
        x: Float, y: Float, raw: String
    ) {
        val text = sanitise(raw)
        if (text.isEmpty()) return
        runCatching {
            cs.beginText()
            cs.setNonStrokingColor(Color.red(color), Color.green(color), Color.blue(color))
            cs.setFont(font, size)
            cs.setTextMatrix(Matrix(1f, 0f, 0f, -1f, x, y))
            cs.showText(text)
            cs.endText()
        }.onFailure { runCatching { cs.endText() } }
    }

    /** The standard-14 fonts are WinAnsi only, so drop anything they cannot encode. */
    private fun sanitise(s: String): String =
        s.map { if (it.code in 32..255) it else '?' }.joinToString("")

    private fun setColor(cs: PDPageContentStream, s: Stroke) {
        cs.setStrokingColor(Color.red(s.color), Color.green(s.color), Color.blue(s.color))
        val fc = if (s.fill == FillStyle.NONE) s.color else s.fillColor
        cs.setNonStrokingColor(Color.red(fc), Color.green(fc), Color.blue(fc))
    }

    private fun colorArray(color: Int) = COSArray().apply {
        add(COSFloat(Color.red(color) / 255f))
        add(COSFloat(Color.green(color) / 255f))
        add(COSFloat(Color.blue(color) / 255f))
    }

    // ---- coordinate systems --------------------------------------------------

    /**
     * Matrix mapping display coordinates (top-left origin, y down, page rotation applied) into
     * PDF user space. Derived per page from the crop box and `/Rotate`.
     */
    /**
     * Display-to-user for this page, with the canvas origin folded in.
     *
     * Every path here goes through this rather than [displayToUser] directly, so there is one
     * place that knows ink might not start at zero.
     */
    internal fun toUserFor(page: PDPage): Matrix {
        val base = displayToUser(page)
        val origin = displayOrigin ?: return base
        if (origin.first == 0f && origin.second == 0f) return base
        // Points are shifted first and mapped second, which is what multiplying in this order
        // gives with PdfBox's row-vector convention.
        return Matrix.getTranslateInstance(-origin.first, -origin.second).multiply(base)
    }

    private fun displayToUser(page: PDPage): Matrix {
        val box = page.cropBox ?: page.mediaBox ?: PDRectangle.LETTER
        val llx = box.lowerLeftX; val lly = box.lowerLeftY
        val urx = box.upperRightX; val ury = box.upperRightY
        return when (((page.rotation % 360) + 360) % 360) {
            90 -> Matrix(0f, 1f, 1f, 0f, llx, lly)
            180 -> Matrix(-1f, 0f, 0f, 1f, urx, lly)
            270 -> Matrix(0f, -1f, -1f, 0f, urx, ury)
            else -> Matrix(1f, 0f, 0f, -1f, llx, ury)
        }
    }

    private fun mapPoint(m: Matrix, x: Float, y: Float): FloatArray {
        val a = m.createAffineTransform()
        val src = floatArrayOf(x, y)
        val dst = FloatArray(2)
        a.transform(src, 0, dst, 0, 1)
        return dst
    }

    /** Page size in display space, matching what [PageSource] reports. */
    fun displayDim(page: PDPage): PageDim {
        val box = page.cropBox ?: page.mediaBox ?: PDRectangle.LETTER
        val rot = ((page.rotation % 360) + 360) % 360
        return if (rot == 90 || rot == 270) PageDim(box.height, box.width)
        else PageDim(box.width, box.height)
    }

    // ---- safe writing --------------------------------------------------------

    /**
     * Write via a temp file and then rename.
     *
     * Overwriting a PDF in place is the one operation in this app that can destroy work that was
     * never in the app to begin with, so a crash mid-write must never leave a truncated file
     * where the assignment used to be.
     */
    /**
     * Put an incremental update on the end of [target], leaving the bytes already there alone.
     *
     * This is what a PDF incremental update is for, and it is the only way a fifty-megabyte
     * textbook can take one annotation without being rebuilt. The objects that changed are
     * appended, followed by a cross-reference section pointing at them and a trailer whose
     * `/Prev` chains back to the old one. Readers use the last trailer they find, so the result
     * is the document plus the change, and the work is proportional to the change.
     *
     * PdfBox will write the whole original out ahead of the update - its incremental writer
     * expects to be producing a new file - so those bytes are counted and dropped rather than
     * written, and what follows lands exactly where the offsets it computed say it should.
     *
     * A failed append leaves trailing bytes after a perfectly good trailer, which readers would
     * ignore but this app should not: the file is truncated back to the length it was, which is
     * a complete undo because nothing before that point was touched.
     */
    private inline fun appendUpdate(target: File, write: (java.io.OutputStream) -> Unit) {
        val originalLength = target.length()
        val handle = java.io.RandomAccessFile(target, "rw")
        try {
            handle.seek(originalLength)
            val out = object : java.io.OutputStream() {
                private var toDrop = originalLength

                override fun write(b: Int) {
                    if (toDrop > 0) { toDrop--; return }
                    handle.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (toDrop >= len) { toDrop -= len; return }
                    val from = off + toDrop.toInt()
                    val count = len - toDrop.toInt()
                    toDrop = 0
                    handle.write(b, from, count)
                }
            }
            write(out)
            out.flush()
            if (handle.filePointer <= originalLength) {
                error("the incremental update wrote nothing")
            }
        } catch (t: Throwable) {
            runCatching { handle.setLength(originalLength) }
            throw t
        } finally {
            runCatching { handle.fd.sync() }
            handle.close()
        }
    }

    private inline fun writeAtomically(target: File, write: (java.io.OutputStream) -> Unit) {
        target.parentFile?.mkdirs()
        // A leading dot keeps a half-written file out of the way, but some storage providers
        // simply refuse to create one - which turned an ordinary save into
        // "ENOENT: .Weekly Set 1.pdf.tmp". A plain name is tried next rather than losing the save.
        val tmp = sequenceOf(
            File(target.parentFile, ".${target.name}.tmp"),
            File(target.parentFile, "${target.name}.inkslate-tmp")
        ).firstOrNull { candidate ->
            runCatching { FileOutputStream(candidate).close(); true }.getOrDefault(false)
        } ?: File(target.parentFile, "${target.name}.inkslate-tmp")
        try {
            FileOutputStream(tmp).use { os ->
                write(os)
                os.flush()
                // Best-effort durability. On external storage, which is FUSE-backed on modern
                // Android, fsync frequently throws SyncFailedException even though every byte was
                // written correctly. Letting that propagate turned a successful save into a
                // "sync failed" error and threw the finished file away.
                runCatching { os.fd.sync() }
            }
            if (target.exists() && !target.delete()) {
                // fall back to copying bytes when the filesystem refuses a delete
                tmp.inputStream().use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out) }
                }
                tmp.delete()
                return
            }
            if (!tmp.renameTo(target)) {
                tmp.inputStream().use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out) }
                }
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun abs(f: Float) = kotlin.math.abs(f)

    /** Identifies annotations written by this app, so a rewrite replaces rather than duplicates. */
    private const val ANNOT_TAG = "InkSlate"
    private const val ANNOT_KEY = "InkSlateObject"
    /** What marks the web links this app wrote, apart from its ink. */
    private const val LINK_TAG = "InkSlateLink"
    /** The page signature the annotation was drawn from. The laptop writes the same key. */
    private const val SIG_KEY = "InkSlateSig"
    /** Which region of the page an ink annotation draws, and a fingerprint of what it drew. */
    private const val CHUNK_KEY = "InkSlateChunk"
    private const val CHUNK_SIG_KEY = "InkSlateChunkSig"
    /** Region edge in page points, and the most marks one region annotation holds. */
    internal const val CHUNK_SIZE = 512f
    internal const val CHUNK_MARKS = 160
}
