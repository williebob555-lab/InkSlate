package com.inkslate.ui.editor

import com.inkslate.ink.PageLayout

internal data class PageRequest(val page: Int, val widthPx: Int, val preview: Boolean)

/** Fill the viewport before sharpening it. A fitted page turn benefits from a fully
 * prepared neighbour, while a scrolling book only needs a small image at either edge. */
internal fun pageRenderPlan(
    wanted: List<Int>,
    visible: List<Int>,
    current: Int,
    layout: PageLayout,
    widthPx: Int,
    pdf: Boolean,
    quality: (Int) -> Int
): List<PageRequest> {
    val previewWidth = minOf(576, widthPx / 2)
    val progressive = pdf && previewWidth >= 320
    val onScreen = visible.toSet()
    val ordered = wanted.distinct().sortedBy { page ->
        if (page == current && page in onScreen) -1
        else visible.minOfOrNull { kotlin.math.abs(page - it) } ?: 0
    }
    return buildList {
        if (progressive) for (page in ordered) {
            if (page in onScreen && quality(page) == 0) add(PageRequest(page, previewWidth, true))
        }
        for (page in ordered) {
            val preview = progressive && layout.isContinuous && page !in onScreen
            val target = if (preview) previewWidth else widthPx
            if (quality(page) < target) add(PageRequest(page, target, preview))
        }
    }
}
