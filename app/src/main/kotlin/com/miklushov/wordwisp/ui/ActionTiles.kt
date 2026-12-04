package com.miklushov.wordwisp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

private val tileShape = RoundedCornerShape(22.dp)
private val LocalTileLine = compositionLocalOf { false }

private data class TileSlot(val weight: Float, val wraps: Boolean)

/** Equal-height tiles in one row, or two when their labels do not fit; [only] marks a lone action. */
@Composable
internal fun ActionRow(modifier: Modifier = Modifier, only: Boolean = false, content: @Composable () -> Unit) {
    val line = only || LocalConfiguration.current.screenHeightDp < 480
    CompositionLocalProvider(LocalTileLine provides line) {
        Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
            val width = constraints.maxWidth
            val gap = 8.dp.roundToPx()
            val slots = measurables.map { it.layoutId as TileSlot }
            // A share code may wrap anywhere, so it asks for little room.
            val needs = measurables.mapIndexed { i, tile ->
                if (slots[i].wraps) 120.dp.roundToPx() else tile.minIntrinsicWidth(Constraints.Infinity)
            }
            fun fits(row: IntRange) = row.sumOf { needs[it] } + gap * (row.count() - 1) <= width
            val all = measurables.indices
            val rows = if (all.isEmpty() || fits(all)) listOf(all) else {
                val split = (all.last downTo 1).firstOrNull { fits(0 until it) && fits(it..all.last) }
                    ?: ((all.last + 2) / 2)
                listOf(0 until split, split..all.last)
            }
            var height = 0
            val placed = rows.filterNot(IntRange::isEmpty).map { row ->
                val room = width - gap * (row.count() - 1)
                val weight = row.sumOf { slots[it].weight.toDouble() }.toFloat()
                var widths = row.map { (room * slots[it].weight / weight).toInt() }
                if (row.withIndex().any { (i, tile) -> widths[i] < needs[tile] }) {
                    val spare = room - row.sumOf { needs[it] }
                    widths = row.map { if (spare >= 0) needs[it] + (spare * slots[it].weight / weight).toInt() else room / row.count() }
                }
                val tall = row.mapIndexed { i, tile -> measurables[tile].minIntrinsicHeight(widths[i]) }.max()
                val tiles = row.mapIndexed { i, tile -> measurables[tile].measure(Constraints.fixed(widths[i], tall)) }
                val top = height + if (height > 0) gap else 0
                height = top + tall
                top to tiles
            }
            layout(width, height) {
                for ((top, tiles) in placed) {
                    var x = 0
                    for (tile in tiles) {
                        tile.placeRelative(x, top)
                        x += tile.width + gap
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActionTile(
    tag: String, icon: String, text: String, p: Palette, main: Boolean = false, enabled: Boolean = true,
    description: String? = null, wraps: Boolean = false, onClick: () -> Unit,
) {
    val line = LocalTileLine.current
    val dark = LocalGameSettings.current.dark()
    val highlighted = main && enabled
    val ink = if (highlighted) p.onAccent else if (enabled) p.ink else p.muted
    val glyph = if (highlighted) p.onAccent else if (enabled) p.tileGlyph(dark) else p.muted
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    // The tagged node is the label itself; the icon is drawn into room left beside it.
    val surface = Modifier.layoutId(TileSlot(if (main) 1.7f else 1f, wraps)).menuClick(tag, enabled, onClick)
        .background(if (highlighted) p.accent else p.tileSurface(dark), tileShape).then(semantics)
    val placed = if (line) surface.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 6.dp)
        .wrapContentSize(Alignment.Center).drawBehind { icon(name = icon, glyph, 24.dp.toPx(), (size.height - 24.dp.toPx()) / 2) }
        .padding(start = 32.dp)
    else surface.heightIn(min = 92.dp).padding(12.dp)
        .drawBehind { icon(name = icon, glyph, 28.dp.toPx(), 0f) }
        .padding(top = 36.dp).wrapContentSize(Alignment.BottomStart)
    Label(text, if (line) 16 else 15, ink, placed, bold = true, multiline = true)
}

private fun DrawScope.icon(name: String, ink: Color, side: Float, top: Float) =
    inset(0f, top, size.width - side, size.height - top - side) { drawGlyph(name, ink) }
