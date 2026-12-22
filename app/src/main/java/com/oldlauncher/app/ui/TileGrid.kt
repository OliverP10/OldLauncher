package com.oldlauncher.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oldlauncher.app.Cell
import com.oldlauncher.app.Controls
import com.oldlauncher.app.Corner
import com.oldlauncher.app.ControlsPlace
import com.oldlauncher.app.HomeItem
import com.oldlauncher.app.MediaButtons
import com.oldlauncher.app.Sized
import com.oldlauncher.app.Span
import com.oldlauncher.app.TILE_DP
import com.oldlauncher.app.Widget
import com.oldlauncher.app.dropIndex
import com.oldlauncher.app.nextMove
import com.oldlauncher.app.placeInGrid

/** While this is given to the grid, its tiles show arrows that move them, and do nothing else. */
class Arranging(
    val nameOf: (HomeItem) -> String,
    /** Puts the first item where the second one is. */
    val onMove: (HomeItem, HomeItem) -> Unit,
    val onResize: (Sized) -> Unit,
    /** Opens the item's settings, to change or remove it. */
    val onOpen: (HomeItem) -> Unit,
    /** Asks whether to take the item off the page. */
    val onRemove: (HomeItem) -> Unit,
)

/** Where each arrow on a tile moves it to, as positions in the order. Null where an arrow would do nothing. */
private class Moves(val left: Int?, val right: Int?, val up: Int?, val down: Int?, val pinned: Boolean = false)

/** Whether the carer can change its size right now. The volume and brightness buttons only have one on the page. */
val HomeItem.canResize: Boolean get() = this is Widget || this is MediaButtons || this is Controls && place == ControlsPlace.PAGE

val HomeItem.span: Span get() = if (this is Sized && canResize) Span(columns, rows) else Span(1, 1)

/**
 * Places tiles and widgets on a grid that is as many tiles wide as the screen allows. [outlined] is the id of one
 * that is being changed, which is also kept in view. [last] is an extra tile after everything else, which can't move.
 */
@Composable
fun TileGrid(
    items: List<HomeItem>,
    columns: Int,
    iconScale: Float,
    /** Items kept in a top corner, by id. */
    pins: Map<String, Corner> = emptyMap(),
    outlined: String?,
    arranging: Arranging?,
    last: (@Composable () -> Unit)? = null,
    content: @Composable (HomeItem) -> Unit,
) {
    val hasLast = last != null
    val corners = remember(items, pins) { items.map { pins[it.id] } }
    val cells: List<Cell> = remember(items, columns, hasLast, corners) {
        placeInGrid(items.map { it.span } + listOfNotNull(Span(1, 1).takeIf { hasLast }), columns, corners)
    }
    val moves = remember(cells, arranging != null) {
        if (arranging == null) return@remember null
        val itemCells = cells.take(items.size)
        val spans = itemCells.map { it.span }
        // Pinned ones stay in their corner, and nothing else can be moved onto them.
        fun free(to: Int?) = to?.takeIf { corners[it] == null }
        itemCells.mapIndexed { i, cell ->
            if (corners[i] != null) Moves(null, null, null, null, pinned = true)
            else Moves(
                left = nextMove(spans, columns, i, -1, corners),
                right = nextMove(spans, columns, i, 1, corners),
                up = free(dropIndex(itemCells, i, cell.column, cell.row - 1)),
                down = if (i == itemCells.lastIndex) null
                else free(dropIndex(itemCells, i, cell.column, cell.row + cell.span.rows)),
            )
        }
    }
    val density = LocalDensity.current
    val gap = with(density) { TileGap.roundToPx() }
    val tileHeight = with(density) { ((TILE_DP * iconScale).dp - TileGap).roundToPx() }

    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            items.forEachIndexed { i, item ->
                key(item.id) {
                    val cell = cells[i]
                    GridTile(isOutlined = item.id == outlined, cell = cell) {
                        Box(Modifier.fillMaxSize(), propagateMinConstraints = true) { content(item) }
                        if (arranging != null && moves != null) {
                            // Fades the picture under the buttons so they stand out, but not the name at the bottom.
                            val wash = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                            Box(
                                Modifier.matchParentSize().clip(TileShape).background(
                                    Brush.verticalGradient(0f to wash, 0.55f to wash, 0.66f to Color.Transparent),
                                ),
                            )
                            val name = arranging.nameOf(item)
                            fun move(to: Int?) = to?.let { { arranging.onMove(item, items[it]) } }
                            MoveArrows(name, moves[i], { arranging.onOpen(item) }, { arranging.onRemove(item) }, ::move)
                            if (item is Sized && item.canResize) {
                                Button(
                                    { arranging.onResize(item) },
                                    Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                                ) {
                                    // A single tile only has room for a short word between its arrows.
                                    Text(if (cell.span == Span(1, 1)) "Size" else "Change size", fontSize = 18.sp)
                                }
                            }
                        }
                    }
                }
            }
            if (last != null) Box(propagateMinConstraints = true) { last() }
        },
    ) { measurables, constraints ->
        val width = (constraints.maxWidth - gap * (columns - 1)) / columns
        fun length(tile: Int, count: Int) = tile * count + gap * (count - 1)
        val placeables = measurables.mapIndexed { i, tile ->
            val span = cells[i].span
            tile.measure(Constraints.fixed(length(width, span.columns), length(tileHeight, span.rows)))
        }
        val rows = cells.maxOfOrNull { it.row + it.span.rows } ?: 0
        layout(constraints.maxWidth, if (rows == 0) 0 else length(tileHeight, rows)) {
            placeables.forEachIndexed { i, p ->
                p.place(cells[i].column * (width + gap), cells[i].row * (tileHeight + gap))
            }
        }
    }
}

@Composable
private fun GridTile(isOutlined: Boolean, cell: Cell, content: @Composable BoxScope.() -> Unit) {
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(isOutlined, cell) { if (isOutlined) inView.bringIntoView() }
    val outline = if (isOutlined) Modifier.border(5.dp, MaterialTheme.colorScheme.primary, TileShape) else Modifier
    Box(Modifier.bringIntoViewRequester(inView).then(outline), content = content)
}

/**
 * Covers the tile, so touching it opens its settings rather than the tile itself, with arrows laid out like a keyboard's at the top: up on its
 * own, then left, down and right. The bottom of the tile is left clear, so its name can still be read. An arrow with
 * nowhere to go leaves a gap, so the others stay in the same places on every tile.
 */
@Composable
private fun BoxScope.MoveArrows(
    name: String,
    moves: Moves,
    open: () -> Unit,
    remove: () -> Unit,
    move: (Int?) -> (() -> Unit)?,
) {
    Box(
        Modifier.matchParentSize()
            .clearAndSetSemantics {
                contentDescription = "Change or remove $name"
                onClick { open(); true }
            }
            .pointerInput(open) { detectTapGestures { open() } },
    )
    BoxWithConstraints(Modifier.matchParentSize()) {
        // Two rows of arrows in the top part of a tile, three across.
        val tileHeight = minOf(maxHeight, (TILE_DP - 12).dp)
        val size = minOf((tileHeight * 0.55f) / 2 - ArrowGap, (maxWidth - ArrowGap * 4) / 3, 44.dp)
        if (moves.pinned) {
            // Pinned to a corner, so there is nowhere to move it. Its settings unpin it.
            Surface(
                Modifier.align(Alignment.TopCenter).padding(top = ArrowGap).size(size),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Lock, contentDescription = "$name is pinned", Modifier.size(size * 0.6f))
                }
            }
        } else Column(
            Modifier.align(Alignment.TopCenter).padding(top = ArrowGap),
            verticalArrangement = Arrangement.spacedBy(ArrowGap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Arrow(Icons.Default.KeyboardArrowUp, "Move $name up", size, move(moves.up))
            Row(horizontalArrangement = Arrangement.spacedBy(ArrowGap)) {
                // Earlier and later in the order go along the rows, like reading.
                Arrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Move $name earlier", size, move(moves.left))
                Arrow(Icons.Default.KeyboardArrowDown, "Move $name down", size, move(moves.down))
                Arrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Move $name later", size, move(moves.right))
            }
        }
        // Opens the tile's settings, the same as tapping anywhere else on it, but easier to spot.
        FilledIconButton(
            open, Modifier.align(Alignment.TopStart).padding(ArrowGap).size(size),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface,
            ),
        ) { Icon(Icons.Default.Settings, "Settings for $name", Modifier.size(size * 0.7f)) }
        // In the corner, beside the up arrow, where it can't be mistaken for one of the arrows.
        FilledIconButton(
            remove, Modifier.align(Alignment.TopEnd).padding(ArrowGap).size(size),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) { Icon(Icons.Default.Close, "Remove $name", Modifier.size(size * 0.7f)) }
    }
}

private val ArrowGap = 4.dp

@Composable
private fun Arrow(icon: ImageVector, description: String, size: Dp, onClick: (() -> Unit)?) {
    if (onClick == null) {
        Spacer(Modifier.size(size))
        return
    }
    FilledIconButton(onClick, Modifier.size(size)) {
        Icon(icon, description, Modifier.size(size * 0.77f))
    }
}
