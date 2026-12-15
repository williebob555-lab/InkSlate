package com.inkslate.editor

/**
 * Fullscreen belongs to the workspace, not to a tab: whichever document comes to the front, it
 * stays as it was last set. Home may show the bars without that being forgotten.
 *
 * In the music view "fullscreen" is the clean page with the tools away. A clean page stays clean
 * from song to song as well, but tools out over one song do not follow to the next one: a song
 * opens ready to read ([freshIsFullscreen], and [inFront]'s own value for the tab).
 */
class FullscreenKeeper(private val freshIsFullscreen: Boolean) {
    private var kept = freshIsFullscreen

    /** A document has come to the front. [sameDocument] when one already on screen still is. */
    fun inFront(tabWas: Boolean, sameDocument: Boolean): Boolean =
        if (freshIsFullscreen && !sameDocument) kept || tabWas else kept

    /** Home is showing. With no tabs left there is nothing to come back to, so it starts over. */
    fun onHome(stay: Boolean, noTabs: Boolean): Boolean {
        if (noTabs) kept = freshIsFullscreen
        return stay && !noTabs && kept
    }

    /** It was turned on or off by hand. */
    fun set(on: Boolean) { kept = on }
}
