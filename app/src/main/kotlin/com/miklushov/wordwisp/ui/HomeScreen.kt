package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.dailyIndex
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Tier
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers

internal val homeTileShape = RoundedCornerShape(22.dp)
internal fun Palette.tileSurface(dark: Boolean) = lerp(surface, accent, if (dark) .11f else .28f)
internal fun Palette.tileGlyph(dark: Boolean) = if (dark) accent else strong

private data class DailyPreview(val cells: Set<Cell>, val filled: Set<Cell>, val status: Int, val seconds: Long?)

@Composable
internal fun HomeScreen(engine: Engine, store: ProgressStore, date: LocalDate, palette: Palette,
                        solved: (Int) -> Boolean, open: (String) -> Unit) {
    val day = date.dailyIndex()
    val route = if (date < launchDate) "preview:0" else "daily:$day"
    val daily by key(engine, store, date) {
        load(Unit, Dispatchers.IO) {
            val level = engine.daily(day)
            val words = level.words.map { it.cells() }
            val cells = words.flatten().toSet()
            val progress = store.progress(route, level)
            val result = store.result(route)
            val found = progress.revealed - level.reveal.toSet()
            val status = when {
                result != null -> R.string.solved_time
                found.isNotEmpty() || progress.bonusCount > 0 || progress.inputDate != null || store.elapsed(route) > 0 -> R.string.continue_game
                else -> R.string.play
            }
            val filled = if (result != null) cells else found + words.filter { progress.revealed.containsAll(it) }.flatten()
            DailyPreview(cells, filled, status, result?.seconds)
        }
    }
    val best = remember(store) { store.bloomScores().firstOrNull()?.score }
    val dark = LocalGameSettings.current.dark()
    val tier = when (day % 7) {
        0, 1 -> Tier.EASY
        2, 3 -> Tier.MEDIUM
        4, 5 -> Tier.HARD
        else -> Tier.EXPERT
    }
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(entrance) { entrance.animateTo(1f, tween(240, easing = LinearEasing)) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("home-screen"), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 600.dp
        val hero: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier.testTag("daily-card").tileEnter(entrance, 0f)) {
                DailyCard(day, tier, daily?.getOrNull(), wide, dark, solved) { open("daily") }
            }
        }
        val tiles: @Composable (Modifier) -> Unit = { modifier ->
            HomeTiles(store, best, palette, dark, wide, entrance, modifier, open)
        }
        Column(Modifier.widthIn(max = 1080.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = if (wide) 32.dp else 22.dp, vertical = if (wide) 38.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            HomeRow(Modifier.heightIn(min = 48.dp)) {
                Row(Modifier.padding(end = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    HomeGlyph("mark", if (dark) palette.accent else palette.strong, Modifier.size(32.dp))
                    Label(stringResource(R.string.wordmark), 31, palette.ink, bold = true, autoSize = TextAutoSize.StepBased(16.sp, 31.sp))
                }
                val streak = store.streak(date)
                Label(pluralStringResource(R.plurals.streak, streak, streak), 13, palette.ink, Modifier.testTag("streak")
                    .background(palette.surface, CircleShape).padding(horizontal = 13.dp, vertical = 8.dp),
                    bold = true, multiline = true)
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                hero(Modifier.weight(1f))
                tiles(Modifier.weight(1f))
            } else {
                hero(Modifier.fillMaxWidth())
                tiles(Modifier.fillMaxWidth())
            }
        }
    }
}

private fun Modifier.tileEnter(entrance: Animatable<Float, *>, delay: Float) = graphicsLayer {
    alpha = ((entrance.value - delay) / .66f).coerceIn(0f, 1f)
    translationY = 8.dp.toPx() * (1f - alpha)
}

@Composable
private fun HomeRow(modifier: Modifier = Modifier, arrangement: Arrangement.Horizontal = Arrangement.SpaceBetween,
                    content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val children = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val gaps = gap * children.lastIndex
        val stacked = children.sumOf { it.width } + gaps > width
        val height = constraints.constrainHeight(if (stacked) children.sumOf { it.height } + gaps
            else children.maxOf { it.height })
        layout(width, height) {
            if (stacked) {
                var top = 0
                for (child in children) {
                    child.placeRelative(0, top)
                    top += child.height + gap
                }
            } else {
                val widths = IntArray(children.size) { children[it].width }
                val positions = IntArray(children.size)
                with(arrangement) { arrange(width, widths, layoutDirection, positions) }
                children.forEachIndexed { index, child ->
                    child.place(positions[index], Alignment.CenterVertically.align(child.height, height))
                }
            }
        }
    }
}

@Composable
private fun DailyCard(day: Int, tier: Tier, data: DailyPreview?, wide: Boolean, dark: Boolean,
                      solved: (Int) -> Boolean, play: () -> Unit) {
    val p = rememberPalette(tier.ordinal)
    val ink = if (dark) p.ink else p.onAccent
    val surface = if (dark) lerp(p.surface, p.accent, .19f) else p.accent
    Column(Modifier.fillMaxWidth().menuClick("daily", onClick = play)
        .background(surface, RoundedCornerShape(28.dp)).padding(20.dp)) {
        Label(stringResource(R.string.daily_number, day + 1), 34, ink, bold = true, multiline = true)
        Label(stringResource(R.string.daily_tier, weekday(day), tier.title()), 15, ink.copy(alpha = .87f), multiline = true)
        val opacity by animateFloatAsState(if (data == null) 0f else 1f, tween(145))
        val previewDescription = stringResource(R.string.daily_preview)
        Canvas(Modifier.fillMaxWidth().height(if (wide) 236.dp else 164.dp).testTag("daily-preview")
            .semantics { contentDescription = previewDescription }.graphicsLayer { alpha = opacity }) {
            drawGridPreview(data?.cells.orEmpty(), ink, 35.dp.toPx(), .61f) { cell, _ ->
                if (cell in data?.filled.orEmpty()) 1f else 0f
            }
        }
        HomeRow(Modifier.heightIn(min = 48.dp)) {
            Row(Modifier.testTag("week"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(7) { offset ->
                    val index = day - day % 7 + offset
                    val state = when {
                        index == day -> R.string.today
                        index > day -> R.string.upcoming
                        solved(index) -> R.string.solved_state
                        else -> R.string.missed
                    }
                    val dayLabel = weekday(index)
                    val dayStatus = stringResource(state)
                    Canvas(Modifier.size(12.dp).semantics {
                        contentDescription = dayLabel
                        stateDescription = dayStatus
                    }) {
                        val radius = size.minDimension / 2
                        when (state) {
                            R.string.solved_state -> drawCircle(ink, radius * .73f)
                            R.string.today -> {
                                drawCircle(ink, radius - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                                drawCircle(ink, radius * .33f)
                            }
                            R.string.missed -> drawCircle(ink.copy(alpha = .52f), radius * .62f, style = Stroke(1.dp.toPx()))
                            else -> drawCircle(ink.copy(alpha = .25f), radius * .63f)
                        }
                    }
                }
            }
            val status = if (data?.seconds != null) stringResource(data.status, data.seconds.minutesSeconds())
                else stringResource(data?.status ?: R.string.play)
            Label(status, 14, surface, Modifier.background(ink, CircleShape)
                .padding(horizontal = 16.dp, vertical = 10.dp), bold = true, multiline = true)
        }
    }
}

/** Draws a crossword silhouette; [fill] gets each cell and its diagonal index and returns 0 (outline) to 1 (filled). */
internal fun DrawScope.drawGridPreview(
    cells: Set<Cell>, ink: Color, maxUnit: Float, bias: Float = .5f, fill: (Cell, Int) -> Float,
) {
    if (cells.isEmpty()) return
    val firstRow = cells.minOf(Cell::r)
    val firstColumn = cells.minOf(Cell::c)
    val rows = cells.maxOf(Cell::r) - firstRow + 1
    val columns = cells.maxOf(Cell::c) - firstColumn + 1
    val unit = minOf(size.width / (columns + 1), size.height / (rows + 1), maxUnit)
    val origin = Offset((size.width - columns * unit) * bias, (size.height - rows * unit) / 2)
    val gap = unit * .16f
    val tile = Size(unit - gap, unit - gap)
    val radius = CornerRadius(unit * .2f)
    for (cell in cells) {
        val at = origin + Offset((cell.c - firstColumn) * unit, (cell.r - firstRow) * unit)
        val amount = fill(cell, cell.r - firstRow + cell.c - firstColumn)
        drawRoundRect(ink.copy(alpha = .08f + .65f * amount), at, tile, radius)
        if (amount < 1f) drawRoundRect(ink.copy(alpha = .55f * (1f - amount)), at, tile, radius, style = Stroke(1.2.dp.toPx()))
    }
}

@Composable
private fun HomeTiles(store: ProgressStore, best: Int?, p: Palette, dark: Boolean, wide: Boolean,
                      entrance: Animatable<Float, *>, modifier: Modifier, open: (String) -> Unit) {
    val gap = 12.dp
    Column(modifier, Arrangement.spacedBy(gap)) {
        Column(Modifier.fillMaxWidth().tileEnter(entrance, .1f).background(p.surface, homeTileShape)
            .padding(14.dp), Arrangement.spacedBy(10.dp)) {
            Label(stringResource(R.string.endless), 20, p.ink, Modifier.padding(start = 2.dp), bold = true, multiline = true)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val spacing = 6.dp
                val chipWidth = with(LocalDensity.current) { 12.sp.toDp() } * 4.5f + 10.dp
                val columns = if (maxWidth >= chipWidth * 4 + spacing * 3) 4 else 2
                FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(spacing), Arrangement.spacedBy(spacing),
                    maxItemsInEachRow = columns) {
                    for (tier in Tier.entries) {
                        val index = store.endlessIndex(tier)
                        val tint = rememberPalette(tier.ordinal)
                        val background = if (dark) lerp(tint.surface, tint.accent, .16f) else lerp(tint.surface, tint.accent, .5f)
                        val ink = if (dark) tint.ink else tint.onAccent
                        Column(Modifier.weight(1f).menuClick("tier:${tier.name}") { open("endless:${tier.name}:$index") }
                            .background(background, RoundedCornerShape(12.dp)).padding(5.dp),
                            Arrangement.Center, Alignment.CenterHorizontally) {
                            Label(tier.title(), 12, ink, bold = true, autoSize = TextAutoSize.StepBased(9.sp, 12.sp))
                            Label(stringResource(R.string.level_number, index + 1), 12, ink.copy(alpha = .85f), autoSize = TextAutoSize.StepBased(9.sp, 12.sp))
                        }
                    }
                }
            }
        }
        Row(Modifier.tileEnter(entrance, .22f), Arrangement.spacedBy(gap)) {
            for ((name, label) in listOf("bloom" to R.string.bloom, "custom" to R.string.custom_grid)) {
                val bloom = name == "bloom"
                val tint = rememberPalette(if (bloom) Tier.HARD.ordinal else Tier.EXPERT.ordinal)
                Column(Modifier.weight(1f).heightIn(min = if (wide) 126.dp else 96.dp)
                    .menuClick("mode:$name") { open(name) }.background(tint.tileSurface(dark), homeTileShape).padding(13.dp),
                    Arrangement.spacedBy(4.dp)) {
                    HomeGlyph(name, tint.tileGlyph(dark), Modifier.size(31.dp))
                    HomeRow {
                        Label(stringResource(label), 16, p.ink, bold = true, multiline = true)
                        if (bloom && best != null) Label(stringResource(R.string.home_best, best), 11, p.ink, multiline = true)
                    }
                }
            }
        }
        HomeRow(Modifier.tileEnter(entrance, .34f), Arrangement.SpaceEvenly) {
            for ((name, label) in listOf("archive" to R.string.archive, "stats" to R.string.stats, "settings" to R.string.settings)) {
                Column(Modifier.menuClick(name) { open(name) }.padding(horizontal = 8.dp),
                    Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.size(48.dp).background(p.surface, CircleShape), contentAlignment = Alignment.Center) {
                        HomeGlyph(name, p.ink, Modifier.size(24.dp))
                    }
                    Label(stringResource(label), 12, p.ink, bold = true, multiline = true)
                }
            }
        }
    }
}

@Composable
internal fun HomeGlyph(name: String, ink: Color, modifier: Modifier) = Canvas(modifier) {
    val unit = size.width / 24f
    scale(unit, unit, Offset.Zero) {
        val line = Stroke(1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val center = Offset(12f, 12f)
        when (name) {
            "mark" -> {
                val arc = Path().apply { moveTo(3.5f, 15.5f); cubicTo(6f, 6f, 15f, 3f, 20.5f, 10.5f) }
                drawPath(arc, ink, style = Stroke(2.6f, cap = StrokeCap.Round))
                drawCircle(ink, 3.2f, Offset(4f, 14.8f))
                drawCircle(ink, 4f, Offset(10.6f, 7.4f))
                drawCircle(ink, 3f, Offset(17.2f, 7.5f))
                drawCircle(ink, 2.45f, Offset(20.5f, 10.5f))
            }
            "bloom" -> {
                drawCircle(ink, 5.8f, Offset(7f, 15f))
                drawCircle(ink, 4.7f, Offset(16.3f, 15.8f))
                drawCircle(ink, 4.2f, Offset(14f, 6.4f))
                drawPath(Path().apply {
                    moveTo(7f, 9.3f); cubicTo(9f, 9f, 10f, 7f, 10f, 6f)
                    lineTo(17.8f, 6f); cubicTo(17.8f, 9f, 17.4f, 10.6f, 19f, 12f)
                    lineTo(15f, 20f); cubicTo(12f, 18f, 10f, 20.8f, 7f, 20f); close()
                }, ink)
            }
            "custom" -> for ((x, y) in listOf(2 to 3, 9 to 3, 9 to 10, 9 to 17, 16 to 10)) {
                drawRoundRect(ink, Offset(x.toFloat(), y.toFloat()), Size(5.5f, 5.5f), CornerRadius(1.4f))
            }
            "archive" -> {
                drawRoundRect(ink, Offset(4f, 8f), Size(16f, 12f), CornerRadius(2.4f), style = line)
                drawRoundRect(ink, Offset(3f, 4f), Size(18f, 4f), CornerRadius(1.35f), style = line)
                drawLine(ink, Offset(10f, 12f), Offset(14f, 12f), line.width, StrokeCap.Round)
            }
            "stats" -> for ((x, h) in listOf(4f to 6f, 10f to 10f, 16f to 15f)) {
                drawRoundRect(ink, Offset(x, 20f - h), Size(3.8f, h), CornerRadius(1.4f))
            }
            "tapMode" -> {
                drawCircle(ink, 7.5f, center, style = line)
                drawCircle(ink, 3f, center)
            }
            "sound" -> {
                drawPath(Path().apply {
                    moveTo(3f, 9f); lineTo(7f, 9f); lineTo(12f, 5f)
                    lineTo(12f, 19f); lineTo(7f, 15f); lineTo(3f, 15f); close()
                }, ink, style = line)
                drawArc(ink, -47f, 94f, false, Offset(10f, 7.5f), Size(9f, 9f), style = line)
                drawArc(ink, -47f, 94f, false, Offset(7f, 4.5f), Size(15f, 15f), style = line)
            }
            "haptics" -> {
                drawRoundRect(ink, Offset(8f, 4f), Size(8f, 16f), CornerRadius(2f), style = line)
                drawLine(ink, Offset(4f, 8f), Offset(4f, 16f), line.width, StrokeCap.Round)
                drawLine(ink, Offset(20f, 8f), Offset(20f, 16f), line.width, StrokeCap.Round)
            }
            "theme" -> {
                drawCircle(ink, 8f, center, style = line)
                drawArc(ink, -90f, 180f, false, Offset(4f, 4f), Size(16f, 16f))
            }
            "language" -> {
                drawCircle(ink, 8f, center, style = line)
                drawOval(ink, Offset(8.5f, 4f), Size(7f, 16f), style = line)
                drawLine(ink, Offset(4f, 12f), Offset(20f, 12f), line.width)
            }
            "howto", "about" -> {
                drawCircle(ink, 8.5f, center, style = line)
                if (name == "howto") drawPath(Path().apply {
                    moveTo(9.4f, 9.4f); cubicTo(9.4f, 6.5f, 15f, 6.5f, 15f, 9.5f)
                    cubicTo(15f, 11.3f, 12f, 11.5f, 12f, 13.5f)
                }, ink, style = line)
                else drawLine(ink, Offset(12f, 11f), Offset(12f, 16.5f), line.width, StrokeCap.Round)
                drawCircle(ink, 1f, Offset(12f, if (name == "howto") 16.3f else 7.6f))
            }
            "licences" -> {
                drawRoundRect(ink, Offset(5.5f, 3.5f), Size(13f, 17f), CornerRadius(2.5f), style = line)
                drawLine(ink, Offset(9f, 9f), Offset(15f, 9f), line.width, StrokeCap.Round)
                drawLine(ink, Offset(9f, 14f), Offset(15f, 14f), line.width, StrokeCap.Round)
            }
            "solved" -> {
                drawCircle(ink, 8.5f, center, style = line)
                drawPath(Path().apply {
                    moveTo(8f, 12f); lineTo(11f, 15f); lineTo(16f, 9f)
                }, ink, style = line)
            }
            "started" -> {
                drawCircle(ink, 8.5f, center, style = line)
                drawPath(Path().apply {
                    moveTo(12f, 7f); lineTo(12f, 12f); lineTo(15f, 14f)
                }, ink, style = line)
            }
            "unplayed" -> {
                drawRoundRect(ink, Offset(4f, 5.5f), Size(16f, 14.5f), CornerRadius(2.4f), style = line)
                drawLine(ink, Offset(4f, 10f), Offset(20f, 10f), line.width)
                for (x in listOf(8f, 16f)) drawLine(ink, Offset(x, 3.5f), Offset(x, 7f), line.width, StrokeCap.Round)
            }
            else -> {
                drawLine(ink, Offset(4f, 8f), Offset(20f, 8f), line.width, StrokeCap.Round)
                drawLine(ink, Offset(4f, 16f), Offset(20f, 16f), line.width, StrokeCap.Round)
                drawCircle(ink, 3.1f, Offset(9f, 8f))
                drawCircle(ink, 3.1f, Offset(15f, 16f))
            }
        }
    }
}
