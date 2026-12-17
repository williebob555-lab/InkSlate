package com.inkslate.core

/** Editable cell data stays row-major in the document. Shrinking never discards populated cells. */
object TableCells {
    fun resize(table: Stroke, rows: Int, cols: Int): Stroke? {
        require(table.kind == Stroke.Kind.TABLE && table.cols > 0 && table.rows > 0)
        if (rows < 1 || cols < 1 || rows.toLong() * cols > Int.MAX_VALUE) return null
        if (table.cells.indices.any { i ->
                (i / table.cols >= rows || i % table.cols >= cols) && table.cells[i].isNotEmpty()
            }) return null
        return table.copy(rows = rows, cols = cols, cells = List(rows * cols) { i ->
            val row = i / cols
            val col = i % cols
            if (row < table.rows && col < table.cols) table.cells.getOrNull(row * table.cols + col).orEmpty()
            else ""
        })
    }

    fun set(table: Stroke, row: Int, col: Int, value: String): Stroke {
        require(row in 0 until table.rows && col in 0 until table.cols)
        val index = row * table.cols + col
        val cells = table.cells.toMutableList()
        while (cells.size <= index) cells.add("")
        cells[index] = value
        return table.copy(cells = cells)
    }

    /** Screen and PDF use the same grid intersections and text anchors. */
    inline fun lines(table: Stroke, draw: (Float, Float, Float, Float) -> Unit) {
        val b = table.rectBox()
        for (row in 1 until table.rows) {
            val y = b.top + row * b.height / table.rows
            draw(b.left, y, b.right, y)
        }
        for (col in 1 until table.cols) {
            val x = b.left + col * b.width / table.cols
            draw(x, b.top, x, b.bottom)
        }
    }

    inline fun labels(table: Stroke, draw: (String, Box, Float) -> Unit) {
        if (table.rows <= 0 || table.cols <= 0) return
        val size = minOf(table.textSize, table.rectBox().height / table.rows * .55f)
        if (size <= 0f) return
        table.cells.forEachIndexed { i, text ->
            if (text.isNotBlank() && i / table.cols < table.rows)
                draw(text, table.cellBox(i / table.cols, i % table.cols), size)
        }
    }
}
