package com.inkslate.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What paper a page was made on, worked out by looking at it.
 *
 * A PDF does not say: its ruling is only lines on the page. Asking the picture rather than a note
 * this app might have left behind is what lets a page added to anybody's document match it, and
 * it is the same answer on every platform because only pixels are involved.
 *
 * It errs towards plain. A ruling has to cover the page evenly to count, so a worksheet full of
 * tables is plain paper in the right colour, which is what a page added to it should be.
 */
object PaperRecognizer {

    /** Pixels across a page worth asking for: two to a point, where the thinnest ruling is one. */
    fun widthFor(pageWidth: Float): Int = (pageWidth * 2f).roundToInt().coerceIn(400, 2400)

    /**
     * The paper in [pixels], an ARGB picture [width] by [height] of a page [pageWidth] points wide.
     *
     * A ruling close to one of [known] is taken to be it, since blending at the edge of a thin
     * line never gives a colour back exactly.
     */
    fun recognize(pixels: IntArray, width: Int, height: Int, pageWidth: Float, known: List<Int> = emptyList()): PaperSpec {
        if (width < 50 || height < 50 || pixels.size < width * height) return PaperSpec()
        val scale = width / pageWidth
        val paper = commonest(pixels)
        val marked = BooleanArray(width * height) { contrast(pixels[it], paper) > MARK }

        val rows = bars(height) { y -> (0 until width).count { marked[y * width + it] } / width.toFloat() }
        val columns = bars(width) { x -> (0 until height).count { marked[it * width + x] } / height.toFloat() }
        fun spec(pattern: PaperPattern.Pattern, stepPx: Float, lineWidth: Float, at: List<Float>): PaperSpec = PaperSpec(
            pattern.name, paper, ruling(pixels, width, height, paper, at, lineWidth * scale, known), tidy(stepPx / scale)
        )

        staves(rows)?.let { return spec(PaperPattern.Pattern.MUSIC, it * 4f, .6f, rows) }
        val down = even(rows, height)
        if (down != null) {
            val across = even(columns, width)
            if (across != null && abs(across - down) < down * .06f) {
                val step = (across + down) / 2f
                // Closer than the paper controls go is fine graph, whose spacing is every other line.
                return if (step / scale < 7.9f) spec(PaperPattern.Pattern.GRAPH, step * 2f, .4f, rows)
                else spec(PaperPattern.Pattern.GRID, step, .4f, rows)
            }
            if (columns.any { abs(it / width - .28f) < .012f } && rows.last() < height - down * 2f)
                return spec(PaperPattern.Pattern.CORNELL, down, .5f, rows)
            if (diagonals(marked, width, height, down)) return spec(PaperPattern.Pattern.ISOMETRIC, down, .4f, rows)
            return spec(PaperPattern.Pattern.RULED, down, .5f, rows)
        }
        dots(marked, width, height, scale)?.let { (step, at) ->
            return PaperSpec(PaperPattern.Pattern.DOTS.name, paper, dotColour(pixels, width, paper, at, known), tidy(step / scale))
        }
        return PaperSpec(PaperPattern.Pattern.PLAIN.name, paper)
    }

    private const val MARK = 9

    private fun channel(c: Int, shift: Int) = c shr shift and 0xff

    private fun contrast(a: Int, b: Int) = max(abs(channel(a, 16) - channel(b, 16)),
        max(abs(channel(a, 8) - channel(b, 8)), abs(channel(a, 0) - channel(b, 0))))

    /** The paper itself: most of any page is paper, even one covered in writing. */
    private fun commonest(pixels: IntArray): Int {
        val near = HashMap<Int, Int>()
        val stride = max(1, pixels.size / 200_000) or 1
        fun bucket(c: Int) = (c shr 3) and 0x1f1f1f
        for (i in pixels.indices step stride) near.merge(bucket(pixels[i]), 1, Int::plus)
        val most = near.maxByOrNull { it.value }?.key ?: return InkCanvas.WHITE
        val exact = HashMap<Int, Int>()
        for (i in pixels.indices step stride) if (bucket(pixels[i]) == most) exact.merge(pixels[i] or (0xff shl 24), 1, Int::plus)
        return exact.maxByOrNull { it.value }!!.key
    }

    /** The middles of the lines right across, given how much of each row (or column) is marked. */
    private fun bars(count: Int, coverage: (Int) -> Float): List<Float> {
        val found = ArrayList<Float>()
        var i = 0
        while (i < count) {
            if (coverage(i) < .55f) { i++; continue }
            val from = i
            while (i < count && coverage(i) >= .55f) i++
            // Something solid, such as a filled heading, is not a line.
            if (i - from <= 6) found += (from + i - 1) / 2f
        }
        return found
    }

    /** The spacing of evenly placed lines covering most of [length], or null. */
    private fun even(lines: List<Float>, length: Int): Float? {
        if (lines.size < 4) return null
        val gaps = lines.zipWithNext { a, b -> b - a }
        val typical = gaps.sorted()[gaps.size / 2]
        if (typical < 4f) return null
        fun fits(gap: Float) = abs(gap - typical) <= max(1.1f, typical * .04f)
        if (gaps.count(::fits) < gaps.size * .75f) return null
        // Measured over the longest unbroken run, where half a pixel at each end is nothing.
        var best = 0 to 0
        var from = 0
        for (i in 0..gaps.size) if (i == gaps.size || !fits(gaps[i])) {
            if (i - from > best.second - best.first) best = from to i
            from = i + 1
        }
        val span = lines[best.second] - lines[best.first]
        return if (span < length * .5f) null else span / (best.second - best.first)
    }

    /** The gap between the lines of a staff, when the lines come in fives well apart. */
    private fun staves(lines: List<Float>): Float? {
        if (lines.size < 10) return null
        val groups = ArrayList<MutableList<Float>>()
        val closest = lines.zipWithNext { a, b -> b - a }.sorted().let { it[it.size / 2] }
        for (y in lines) {
            val last = groups.lastOrNull()
            if (last != null && y - last.last() < closest * 1.6f) last += y else groups += mutableListOf(y)
        }
        val whole = groups.filter { it.size == 5 }
        if (whole.size < 2 || whole.size < groups.size * .6f) return null
        val gap = whole.map { (it.last() - it.first()) / 4f }.average().toFloat()
        val apart = whole.zipWithNext { a, b -> b.first() - a.first() }.minOrNull()!!
        // As this app sets them, 2.4 steps between systems of one step each; others are not ours
        // to copy, but the nearest thing to them is still staves of that size.
        return if (apart > gap * 5f) gap else null
    }

    /** Whether lines at sixty degrees cross where isometric paper ruled [step] apart has them. */
    private fun diagonals(marked: BooleanArray, width: Int, height: Int, step: Float): Boolean {
        val slope = 1.732f
        val dx = step * slope
        var hit = 0; var asked = 0; var stray = 0
        for (k in 1..12) {
            val y = (k * 3 + .35f) * step
            if (y >= height - 2) break
            for (sign in listOf(1f, -1f)) {
                val shift = sign * y / slope
                var n = kotlin.math.ceil(-shift / dx)
                while (n * dx + shift < width - 3) {
                    val x = n * dx + shift
                    if (x > 2) {
                        fun at(px: Float) = (-1..1).any { o -> marked[y.roundToInt() * width + (px.roundToInt() + o).coerceIn(0, width - 1)] }
                        asked++
                        if (at(x)) hit++
                        if (at(x + dx * .13f)) stray++
                    }
                    n++
                }
            }
        }
        return asked > 12 && hit > asked * .7f && stray < asked * .4f
    }

    /** Rows of specks, as far apart across as down: the spacing, and where the specks are. */
    private fun dots(marked: BooleanArray, width: Int, height: Int, scale: Float): Pair<Float, List<Int>>? {
        val largest = max(4f, 3f * scale)
        val rows = ArrayList<Pair<Float, Float>>()
        val at = ArrayList<Int>()
        var y = 0
        while (y < height) {
            var best: List<Float>? = null
            var end = y
            while (end < height) {
                val specks = ArrayList<Float>()
                var x = 0
                var clean = true
                while (x < width) {
                    if (!marked[end * width + x]) { x++; continue }
                    val from = x
                    while (x < width && marked[end * width + x]) x++
                    if (x - from > largest) clean = false else specks += (from + x - 1) / 2f
                }
                val gaps = specks.zipWithNext { a, b -> b - a }
                val typical = if (gaps.size < 6) 0f else gaps.sorted()[gaps.size / 2]
                val regular = typical > largest && gaps.count { abs(it - typical) <= 1.6f } >= gaps.size * .7f &&
                    typical * gaps.size > width * .5f && (clean || specks.size > width / typical * .5f)
                if (!regular) break
                if (best == null || specks.size >= best.size) best = specks
                end++
            }
            best?.let { specks ->
                val gaps = specks.zipWithNext { a, b -> b - a }
                val typical = gaps.sorted()[gaps.size / 2]
                val near = gaps.filter { abs(it - typical) <= 1.6f }
                val middle = (y + end - 1) / 2f
                rows += middle to near.average().toFloat()
                specks.forEach { at += middle.roundToInt() * width + it.roundToInt() }
            }
            y = max(end, y + 1)
        }
        val down = even(rows.map { it.first }, height) ?: return null
        val across = rows.map { it.second }.sorted()[rows.size / 2]
        return if (abs(across - down) < down * .08f) down to at else null
    }

    private fun ruling(pixels: IntArray, width: Int, height: Int, paper: Int, lines: List<Float>, thickness: Float, known: List<Int>): Int {
        val columns = (1..40).map { it * width / 41 }
        fun one(shift: Int): Int {
            val base = channel(paper, shift)
            val total = ArrayList<Float>(); val darkest = ArrayList<Float>()
            for (line in lines.take(60)) for (x in columns) {
                var sum = 0f; var peak = 0f
                for (y in (line - 2f).roundToInt()..(line + 2f).roundToInt()) if (y in 0 until height) {
                    val d = (channel(pixels[y * width + x], shift) - base).toFloat()
                    sum += d
                    if (abs(d) > abs(peak)) peak = d
                }
                total += sum; darkest += peak
            }
            fun middle(of: List<Float>) = of.sorted()[of.size / 2]
            // A line narrower than its pixels is spread over them, so what they add up to is the
            // colour; never fainter, though, than the plainest pixel of it.
            val spread = middle(total) / max(.35f, thickness)
            val peak = middle(darkest)
            return (base + if (abs(spread) > abs(peak)) spread else peak).roundToInt().coerceIn(0, 255)
        }
        return snapped((0xff shl 24) or (one(16) shl 16) or (one(8) shl 8) or one(0), known)
    }

    private fun dotColour(pixels: IntArray, width: Int, paper: Int, at: List<Int>, known: List<Int>): Int {
        // The plainest pixel of each speck; the middle one of those, so writing on a few is no matter.
        val seen = at.map { i ->
            listOf(i, i - 1, i + 1, i - width, i + width).filter { it in pixels.indices }.maxByOrNull { contrast(pixels[it], paper) }
                ?.let { pixels[it] } ?: paper
        }.sortedBy { contrast(it, paper) }
        return snapped(seen[seen.size / 2] or (0xff shl 24), known)
    }

    private fun snapped(colour: Int, known: List<Int>): Int =
        known.minByOrNull { contrast(it, colour) }?.takeIf { contrast(it, colour) <= 26 } ?: colour

    /** A whole number of points when it is as good as one, which chosen spacings nearly always are. */
    private fun tidy(points: Float): Float = points.roundToInt().toFloat().takeIf { abs(it - points) < .15f } ?: min(points, 200f)
}
