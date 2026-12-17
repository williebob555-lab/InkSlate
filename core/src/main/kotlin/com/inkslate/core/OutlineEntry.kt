package com.inkslate.core

/** One entry in a document's table of contents. */
data class OutlineEntry(
    val title: String,
    /** Zero-based page index, or -1 when the destination could not be resolved. */
    val pageIndex: Int,
    val depth: Int
) {
    val isResolvable: Boolean get() = pageIndex >= 0
}
