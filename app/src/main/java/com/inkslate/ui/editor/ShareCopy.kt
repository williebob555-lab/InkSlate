package com.inkslate.ui.editor

import com.inkslate.core.InkCanvas

/**
 * Whether sharing a document has to send a fitted copy rather than the file itself.
 *
 * An infinite whiteboard keeps its original page on disk and its ink wherever it was drawn, so the
 * file as it lies opens elsewhere as one letter-sized page with everything past its edges cut off.
 * A growing canvas whose page has not caught up yet is the same, until its next save. Either goes
 * out through the export, which wraps the page around the ink; the handwriting stays editable.
 */
internal fun shareNeedsFittedCopy(canvas: InkCanvas?): Boolean =
    canvas != null && (canvas.isUnbounded || canvas.paperIsBehind)
