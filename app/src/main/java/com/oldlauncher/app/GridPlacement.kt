package com.oldlauncher.app

data class Span(val columns: Int, val rows: Int)
data class Cell(val column: Int, val row: Int, val span: Span)

/**
 * Lays items out in order, putting each in the first gap it fits. Small tiles therefore fill the space beside
 * a tall widget. Items wider than the page are narrowed to fit.
 */
fun placeInGrid(spans: List<Span>, columns: Int): List<Cell> {
    val taken = mutableListOf<BooleanArray>()
    fun row(index: Int): BooleanArray {
        while (taken.size <= index) taken += BooleanArray(columns)
        return taken[index]
    }
    fun isFree(left: Int, top: Int, span: Span) =
        (top until top + span.rows).all { r -> (left until left + span.columns).none { c -> row(r)[c] } }

    return spans.map { wanted ->
        val span = Span(wanted.columns.coerceIn(1, columns), wanted.rows.coerceAtLeast(1))
        var top = 0
        var left = -1
        while (left < 0) {
            left = (0..columns - span.columns).indexOfFirst { isFree(it, top, span) }
            if (left < 0) top++
        }
        for (r in top until top + span.rows) for (c in left until left + span.columns) row(r)[c] = true
        Cell(left, top, span)
    }
}

/**
 * Where in the order the item at [dragged] should go to take a place on the grid, or null if it should stay.
 * A place past everything else puts it last.
 */
fun dropIndex(cells: List<Cell>, dragged: Int, column: Int, row: Int): Int? {
    val under = cells.indexOfFirst {
        column in it.column until it.column + it.span.columns && row in it.row until it.row + it.span.rows
    }
    val isPastTheRest = cells.filterIndexed { i, _ -> i != dragged }
        .all { it.row + it.span.rows <= row || it.row <= row && it.column < column }
    val index = if (under < 0 && isPastTheRest) cells.lastIndex else under
    return index.takeIf { it >= 0 && it != dragged }
}

/**
 * The nearest place in the order, going forwards (1) or back (-1), that makes a visible difference. Swapping with
 * the next item can leave the page looking the same, as small tiles are moved up into gaps anyway.
 */
fun nextMove(spans: List<Span>, columns: Int, index: Int, direction: Int): Int? {
    fun layout(order: List<Int>) = order.zip(placeInGrid(order.map { spans[it] }, columns)).toMap()
    val now = layout(spans.indices.toList())
    var to = index + direction
    while (index in spans.indices && to in spans.indices) {
        if (layout(spans.indices.toList().moved(index, to - index)) != now) return to
        to += direction
    }
    return null
}
