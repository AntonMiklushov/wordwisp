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

private data class TileSlot(val weight: Float)

/** Equal-height tiles in one row, wrapping when their labels do not fit; [only] marks a lone action. */
@Composable
internal fun ActionRow(modifier: Modifier = Modifier, only: Boolean = false, content: @Composable () -> Unit) {
    val line = only || LocalConfiguration.current.screenHeightDp < 480
    CompositionLocalProvider(LocalTileLine provides line) {
        Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
            val width = constraints.maxWidth
            val gap = 8.dp.roundToPx()
            val slots = measurables.map { it.layoutId as TileSlot }
            // A one-line tile needs room for its whole label, a tall one only for its longest word.
            val needs = measurables.map { tile ->
                if (line) tile.maxIntrinsicWidth(Constraints.Infinity) else tile.minIntrinsicWidth(Constraints.Infinity)
            }
            // A tile starts a new row when its whole words no longer fit beside the others.
            val rows = mutableListOf<IntRange>()
            for (i in measurables.indices) {
                val row = rows.lastOrNull()
                if (row != null && (row.first..i).sumOf { needs[it] } + gap * (i - row.first) <= width) {
                    rows[rows.lastIndex] = row.first..i
                } else rows += i..i
            }
            var height = 0
            val placed = rows.map { row ->
                val room = width - gap * (row.count() - 1)
                val weight = row.sumOf { slots[it].weight.toDouble() }.toFloat()
                var widths = row.map { (room * slots[it].weight / weight).toInt() }
                if (row.withIndex().any { (i, tile) -> widths[i] < needs[tile] }) {
                    val spare = room - row.sumOf { needs[it] }
                    widths = row.map { if (spare >= 0) needs[it] + (spare * slots[it].weight / weight).toInt() else room }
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
    description: String? = null, beat: Beat = Beat.Tap, onClick: () -> Unit,
) {
    val line = LocalTileLine.current
    val dark = LocalGameSettings.current.dark()
    val highlighted = main && enabled
    val ink = if (highlighted) p.onAccent else if (enabled) p.ink else p.muted
    val glyph = if (highlighted) p.onAccent else if (enabled) p.tileGlyph(dark) else p.muted
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    // The tagged node is the label itself; the icon is drawn into room left beside it.
    val surface = Modifier.layoutId(TileSlot(if (main) 1.7f else 1f)).menuClick(tag, enabled, beat, onClick)
        .background(if (highlighted) p.accent else p.tileSurface(dark), tileShape).then(semantics)
    // A cramped window leaves the tiles less air.
    val cramped = crampedWindow
    val edge = if (cramped) 8.dp else 12.dp
    val side = if (cramped) 22.dp else if (line) 24.dp else 28.dp
    val placed = if (line) surface.heightIn(min = 56.dp).padding(horizontal = edge, vertical = 6.dp)
        .wrapContentSize(Alignment.Center).drawBehind { icon(name = icon, glyph, side.toPx(), (size.height - side.toPx()) / 2) }
        .padding(start = side + edge * 2 / 3)
    else surface.heightIn(min = if (cramped) 72.dp else 92.dp).padding(edge)
        .drawBehind { icon(name = icon, glyph, side.toPx(), 0f) }
        .padding(top = side + edge * 2 / 3).wrapContentSize(Alignment.BottomStart)
    Label(text, if (line) 16 else 15, ink, placed, bold = true, multiline = true)
}

private fun DrawScope.icon(name: String, ink: Color, side: Float, top: Float) =
    inset(0f, top, size.width - side, size.height - top - side) { drawGlyph(name, ink) }
