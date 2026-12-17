package com.inkslate.pdf

import android.graphics.Bitmap
import java.io.File

/**
 * Pages of a finished export as pictures: one PNG per page.
 *
 * Works from the flattened PDF the export has just built, so a picture shows exactly what that
 * PDF shows - handwriting, pictures, the layer mix - and nothing has a second way of being drawn.
 */
object PngPages {
    /** Print-sharp, as a scan would be. */
    const val DPI = 200f

    /** Longest side of a picture, so a sprawling whiteboard does not run the tablet out of memory. */
    const val MAX_SIDE_PX = 4096

    /** Width in pixels to draw a page of [widthPt] x [heightPt] points at. */
    fun widthPx(widthPt: Float, heightPt: Float): Int {
        val w = widthPt.coerceAtLeast(1f)
        val h = heightPt.coerceAtLeast(1f)
        val atDpi = w * DPI / 72f
        val fitted = MAX_SIDE_PX * w / maxOf(w, h)
        return minOf(atDpi, fitted).toInt().coerceAtLeast(1)
    }

    /**
     * Name of the picture for the [position]th page of an export with [count] pages, whose page
     * in the original document is [pageNumber] (counted from 1). One page keeps the plain name.
     */
    fun nameFor(baseName: String, count: Int, pageNumber: Int): String =
        if (count == 1) "$baseName.png" else "$baseName p$pageNumber.png"

    /**
     * Draw every page of [pdf] into [dir]. [pageNumbers] are the original page numbers, in order,
     * for naming; when shorter than the PDF, positions are used instead.
     */
    fun write(pdf: File, dir: File, baseName: String, pageNumbers: List<Int>): List<File> {
        dir.mkdirs()
        val source = PageSources.open(pdf) ?: error("Could not read the export to draw it")
        return source.use { src ->
            (0 until src.pageCount).map { i ->
                val dim = src.pageDim(i)
                val bitmap = src.renderPage(i, widthPx(dim.width, dim.height))
                    ?: error("Could not draw page ${i + 1}")
                val out = File(dir, nameFor(baseName, src.pageCount, pageNumbers.getOrElse(i) { i + 1 }))
                try {
                    out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bitmap.recycle()
                }
                out
            }
        }
    }
}
