package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.Crossfade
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import java.time.format.TextStyle as DateTextStyle
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.dailyId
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

private data class DailyPreview(val cells: Set<Cell>, val filled: Set<Cell>)

@Composable
internal fun HomeScreen(engine: Engine, store: ProgressStore, date: LocalDate, palette: Palette,
                        solved: (Int) -> Boolean, difficulty: Tier, slider: Animatable<Float, AnimationVector1D>,
                        choose: (Tier) -> Unit, open: (String) -> Unit) {
    val day = date.dailyIndex()
    val key = (if (date < launchDate) "preview:" else "daily:") + dailyId(day, difficulty)
    // What is stored shows in the first frame; only a puzzle not made yet is waited for, and only for the silhouette.
    val level by key(engine, store, key) {
        load(Unit, Dispatchers.Default, initial = remember { store.level(key) }) {
            store.daily(engine, difficulty, day, key)
        }
    }
    val daily = level?.getOrNull()?.let { board ->
        remember(board, store, key) {
            val words = board.words.map { it.cells() }
            val cells = words.flatten().toSet()
            val progress = store.progress(key, board)
            val found = progress.revealed - board.reveal.toSet()
            DailyPreview(cells, if (store.result(key) != null) cells
                else found + words.filter { progress.revealed.containsAll(it) }.flatten())
        }
    }
    val result = remember(store, key) { store.result(key) }
    // Every solve time the card of this day can show, so that its row can reserve the widest.
    val times = remember(store, date) {
        Tier.entries.mapNotNull { store.result(key.substringBefore(':') + ":" + dailyId(day, it))?.seconds?.minutesSeconds() }
    }
    val status = when {
        result != null -> stringResource(R.string.solved_time, result.seconds.minutesSeconds())
        remember(store, key) { store.started(key) } -> stringResource(R.string.continue_game)
        else -> stringResource(R.string.play)
    }
    val best = remember(store, difficulty) { store.bloomScores(difficulty).firstOrNull()?.score }
    val dark = LocalGameSettings.current.dark()
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(entrance) { entrance.animateTo(1f, tween(240, easing = LinearEasing)) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("home-screen"), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 600.dp
        val hero: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier.testTag("daily-card").tileEnter(entrance, 0f)) {
                DailyCard(day, key, daily, status, times, if (wide) minOf(236.dp, this@BoxWithConstraints.maxHeight * .35f) else 164.dp, palette, dark, solved) { open("daily") }
            }
        }
        val modes: @Composable (Modifier) -> Unit = { modifier ->
            val index = store.endlessIndex(difficulty)
            Column(modifier, Arrangement.spacedBy(16.dp)) {
                Row(Modifier.height(IntrinsicSize.Max).tileEnter(entrance, .1f), Arrangement.spacedBy(12.dp)) {
                    ModeTile("endless", R.string.endless, stringResource(R.string.home_level, index + 1), palette, dark,
                        Modifier.weight(1f)) { open("endless:${difficulty.name}:$index") }
                    ModeTile("bloom", R.string.bloom, best?.let { stringResource(R.string.home_best, it) }, palette, dark,
                        Modifier.weight(1f)) { open("bloom") }
                }
                DifficultySlider(difficulty, slider, palette, dark, Modifier.tileEnter(entrance, .22f), choose)
            }
        }
        val utilities: @Composable () -> Unit = {
            Utilities(palette, Modifier.tileEnter(entrance, .34f), open)
        }
        Column(Modifier.widthIn(max = 1080.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .heightIn(min = this@BoxWithConstraints.maxHeight).padding(horizontal = if (wide) 32.dp else 22.dp, vertical = if (wide) 38.dp else 12.dp),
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
                Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) {
                    modes(Modifier.fillMaxWidth())
                    utilities()
                }
            } else {
                hero(Modifier.fillMaxWidth())
                modes(Modifier.fillMaxWidth())
                Spacer(Modifier.weight(1f))
                utilities()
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
                    lastWidth: Int = 0, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val children = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val gaps = gap * children.lastIndex
        val reserved = maxOf(lastWidth - children.last().width, 0)
        val stacked = children.sumOf { it.width } + reserved + gaps > width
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
private fun DailyCard(day: Int, key: String, data: DailyPreview?, status: String, times: List<String>, preview: Dp, p: Palette, dark: Boolean,
                      solved: (Int) -> Boolean, play: () -> Unit) {
    val ink = if (dark) p.ink else p.onAccent
    val surface = if (dark) lerp(p.surface, p.accent, .19f) else p.accent
    Column(Modifier.fillMaxWidth().menuClick("daily", onClick = play)
        .background(surface, RoundedCornerShape(28.dp)).padding(20.dp)) {
        Label(stringResource(R.string.daily_number, day + 1), 34, ink, bold = true, multiline = true)
        Label(weekday(day, DateTextStyle.FULL_STANDALONE), 15, ink.copy(alpha = .87f), multiline = true)
        // The old silhouette fades out while the new one fades in, whether it was waited for or stored.
        val previewDescription = stringResource(R.string.daily_preview)
        Crossfade(data, Modifier.fillMaxWidth().height(preview).testTag("daily-preview")
            .semantics { contentDescription = previewDescription }, tween(145)) { shown ->
            Canvas(Modifier.fillMaxSize()) {
                drawGridPreview(shown?.cells.orEmpty(), ink, 35.dp.toPx(), .61f) { cell, _ ->
                    if (cell in shown?.filled.orEmpty()) 1f else 0f
                }
            }
        }
        // The row wraps for the widest status or not at all, so a tier change never moves the card.
        val measurer = rememberTextMeasurer()
        val pillStyle = TextStyle(fontFamily = appFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        val widest = ((times + "59:59").map { stringResource(R.string.solved_time, it) } +
            stringResource(R.string.continue_game) + stringResource(R.string.play))
            .maxOf { measurer.measure(it, pillStyle).size.width } +
            with(LocalDensity.current) { 32.dp.roundToPx() }
        HomeRow(Modifier.heightIn(min = 48.dp), lastWidth = widest) {
            Row(Modifier.testTag("week"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(7) { offset ->
                    val index = day - day % 7 + offset
                    val todaySolved = index == day && solved(index)
                    val state = when {
                        index == day -> R.string.today
                        index > day -> R.string.upcoming
                        solved(index) -> R.string.solved_state
                        else -> R.string.missed
                    }
                    val dayLabel = weekday(index)
                    val dayStatus = if (todaySolved) stringResource(state) + ", " + stringResource(R.string.solved_state)
                        else stringResource(state)
                    Canvas(Modifier.size(12.dp).semantics {
                        contentDescription = dayLabel
                        stateDescription = dayStatus
                    }) {
                        val radius = size.minDimension / 2
                        when (state) {
                            R.string.solved_state -> drawCircle(ink, radius * .73f)
                            R.string.today -> {
                                // Solved today: the solved dot's fill, inside a ring moved out to stay apart.
                                val ring = if (todaySolved) 1.dp.toPx() else 1.5.dp.toPx()
                                drawCircle(ink, radius - if (todaySolved) ring / 2 else 1.dp.toPx(), style = Stroke(ring))
                                drawCircle(ink, radius * if (todaySolved) .73f else .33f)
                            }
                            R.string.missed -> drawCircle(ink.copy(alpha = .52f), radius * .62f, style = Stroke(1.dp.toPx()))
                            else -> drawCircle(ink.copy(alpha = .25f), radius * .63f)
                        }
                    }
                }
            }
            Crossfade(status, animationSpec = tween(145)) { text ->
                Label(text, 14, surface, Modifier.background(ink, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp), bold = true, multiline = true)
            }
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
private fun ModeTile(name: String, label: Int, detail: String?, p: Palette, dark: Boolean, modifier: Modifier,
                     open: () -> Unit) {
    Column(modifier.fillMaxHeight().heightIn(min = 168.dp).menuClick("mode:$name", onClick = open)
        .background(p.tileSurface(dark), RoundedCornerShape(26.dp)).padding(horizontal = 14.dp, vertical = 16.dp),
        Arrangement.SpaceBetween) {
        HomeGlyph(name, p.tileGlyph(dark), Modifier.size(60.dp))
        Column(Modifier.padding(top = 8.dp)) {
            Label(stringResource(label), 20, p.ink, bold = true, multiline = true, autoSize = WholeWords(20))
            Crossfade(detail, animationSpec = tween(145)) {
                if (it != null) Label(it, 13, p.tileDetail, multiline = true, autoSize = WholeWords(13))
            }
        }
    }
}

@Composable
private fun Utilities(p: Palette, modifier: Modifier, open: (String) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 260.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in listOf("custom" to R.string.custom_grid, "archive" to R.string.archive,
                "stats" to R.string.stats, "settings" to R.string.settings).chunked(columns)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((name, label) in row) {
                        Column(Modifier.weight(1f).menuClick(name) { open(name) },
                            Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                            Box(Modifier.size(50.dp).background(p.surface, CircleShape), contentAlignment = Alignment.Center) {
                                HomeGlyph(name, p.ink, Modifier.size(24.dp))
                            }
                            Label(stringResource(label), 12, p.ink, bold = true, multiline = true,
                                autoSize = WholeWords(12), textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

/** The largest size, up to [max], at which no line breaks inside a word. */
internal data class WholeWords(val max: Int) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        for (size in max downTo 7) {
            val layout = performLayout(constraints, text, size.sp)
            if (!layout.hasVisualOverflow && (1 until layout.lineCount).none { line ->
                    val at = layout.getLineStart(line)
                    text[at - 1].isLetterOrDigit() && text[at].isLetterOrDigit()
                }) return size.sp
        }
        return 6.sp
    }
}

@Composable
internal fun HomeGlyph(name: String, ink: Color, modifier: Modifier) = Canvas(modifier) { drawGlyph(name, ink) }

internal fun DrawScope.drawGlyph(name: String, ink: Color) {
    val unit = size.width / 24f
    scale(unit, unit, Offset.Zero) {
        val line = Stroke(1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val center = Offset(12f, 12f)
        when (name) {
            // Five round drops joined by necks into one W.
            "mark" -> drawPath(wordmarkPath, ink)
            "endless" -> drawPath(Path().apply {
                moveTo(12f, 12f)
                cubicTo(9.5f, 8.8f, 8.2f, 7.8f, 6.3f, 7.8f); cubicTo(3.9f, 7.8f, 2f, 9.7f, 2f, 12f)
                cubicTo(2f, 14.3f, 3.9f, 16.2f, 6.3f, 16.2f); cubicTo(8.2f, 16.2f, 9.5f, 15.2f, 12f, 12f)
                cubicTo(14.5f, 8.8f, 15.8f, 7.8f, 17.7f, 7.8f); cubicTo(20.1f, 7.8f, 22f, 9.7f, 22f, 12f)
                cubicTo(22f, 14.3f, 20.1f, 16.2f, 17.7f, 16.2f); cubicTo(15.8f, 16.2f, 14.5f, 15.2f, 12f, 12f)
                close()
            }, ink, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            "home" -> drawPath(Path().apply {
                moveTo(4f, 10.5f); lineTo(12f, 4f); lineTo(20f, 10.5f); lineTo(20f, 20f); lineTo(14.5f, 20f)
                lineTo(14.5f, 14f); lineTo(9.5f, 14f); lineTo(9.5f, 20f); lineTo(4f, 20f); close()
            }, ink, style = line)
            "next" -> drawPath(Path().apply {
                moveTo(4f, 12f); lineTo(20f, 12f); moveTo(13f, 5f); lineTo(20f, 12f); lineTo(13f, 19f)
            }, ink, style = line)
            "restart" -> {
                drawArc(ink, -60f, 300f, false, Offset(5f, 5f), Size(14f, 14f), style = line)
                drawPath(Path().apply { moveTo(7.41f, 9.99f); lineTo(8.5f, 5.94f); lineTo(4.44f, 4.85f) }, ink, style = line)
            }
            "share" -> {
                val points = listOf(Offset(17f, 5.5f), Offset(7f, 12f), Offset(17f, 18.5f))
                for (point in points) drawCircle(ink, 2.6f, point, style = line)
                drawLine(ink, Offset(9.2f, 10.6f), Offset(14.8f, 6.9f), line.width)
                drawLine(ink, Offset(9.2f, 13.4f), Offset(14.8f, 17.1f), line.width)
            }
            "source" -> drawPath(Path().apply {
                moveTo(8f, 7f); lineTo(3f, 12f); lineTo(8f, 17f); moveTo(16f, 7f); lineTo(21f, 12f); lineTo(16f, 17f)
            }, ink, style = line)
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
            // A bolt for chaos, a cross to close.
            "chaos" -> drawPath(Path().apply {
                moveTo(13.5f, 3f); lineTo(6f, 13f); lineTo(11f, 13f); lineTo(10f, 21f); lineTo(18f, 10.5f)
                lineTo(13f, 10.5f); close()
            }, ink, style = line)
            "close" -> drawPath(Path().apply {
                moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f)
            }, ink, style = line)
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

// Drop centres and radius in the 24 unit glyph box.
private val wordmarkPath: Path by lazy {
    val drops = listOf(Offset(3.2f, 6f), Offset(7.4f, 18f), Offset(12f, 9f), Offset(16.6f, 18f), Offset(20.8f, 6f))
    val radius = 3f
    var shape = Path()
    for ((from, to) in drops.zipWithNext()) {
        val axis = (to - from) / (to - from).getDistance()
        val side = Offset(-axis.y, axis.x)
        val middle = (from + to) / 2f
        fun point(base: Offset, across: Float, along: Float = 0f) = base + side * across + axis * along
        val neck = Path().apply {
            fun move(p: Offset) = moveTo(p.x, p.y)
            fun curve(a: Offset, b: Offset, c: Offset) = cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
            move(point(from, radius * .95f, radius * .3f))
            curve(point(from, radius * .6f, radius * 1.2f), point(middle, radius * .6f, -radius), point(middle, radius * .6f))
            curve(point(middle, radius * .6f, radius), point(to, radius * .6f, -radius * 1.2f), point(to, radius * .95f, -radius * .3f))
            val back = point(to, -radius * .95f, -radius * .3f)
            lineTo(back.x, back.y)
            curve(point(to, -radius * .6f, -radius * 1.2f), point(middle, -radius * .6f, radius), point(middle, -radius * .6f))
            curve(point(middle, -radius * .6f, -radius), point(from, -radius * .6f, radius * 1.2f), point(from, -radius * .95f, radius * .3f))
            close()
        }
        for (piece in listOf(neck, Path().apply { addOval(Rect(from, radius)) }, Path().apply { addOval(Rect(to, radius)) })) {
            shape = Path.combine(PathOperation.Union, shape, piece)
        }
    }
    shape
}
