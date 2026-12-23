package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.Crossfade
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextLayoutResult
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
    val today = date.dailyIndex()
    var picked by remember(date) { mutableIntStateOf(today) }
    // Read once: the loader must save under the key of the day it makes.
    val day = picked
    val kind = dailyKind(day, date)
    val replay = kind == "replay"
    val key = "$kind:" + dailyId(day, difficulty)
    // What is stored shows in the first frame; only a puzzle not made yet is waited for, and only for the silhouette.
    val level by key(engine, store, key) {
        load(Unit, Dispatchers.Default, initial = remember { store.level(key) }) {
            store.daily(engine, difficulty, day, key)
        }
    }
    // A finished replay starts over, so its card shows neither its time nor its letters.
    val result = remember(store, key) { store.result(key) }
    val daily = level?.getOrNull()?.let { board ->
        remember(board, store, key) {
            val words = board.words.map { it.cells() }
            val cells = words.flatten().toSet()
            val progress = store.progress(key, board)
            val found = progress.revealed - board.reveal.toSet()
            DailyPreview(cells, if (store.result(key) != null) { if (replay) emptySet() else cells }
                else found + words.filter { progress.revealed.containsAll(it) }.flatten())
        }
    }
    // Every solve time the card of today can show, so that its button can reserve the widest.
    val times = remember(store, date) {
        val counted = if (date < launchDate) "preview:" else "daily:"
        Tier.entries.mapNotNull { store.result(counted + dailyId(today, it))?.seconds?.minutesSeconds() }
    }
    val status = when {
        result != null && !replay -> stringResource(R.string.solved_time, result.seconds.minutesSeconds())
        result == null && remember(store, key) { store.started(key) } -> stringResource(R.string.continue_game)
        else -> stringResource(R.string.play)
    }
    val best = remember(store, difficulty) { store.bloomScores(difficulty).firstOrNull()?.score }
    val dark = LocalGameSettings.current.dark()
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(entrance) { entrance.animateTo(1f, tween(240, easing = LinearEasing)) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("home-screen"), contentAlignment = Alignment.TopCenter) {
        val viewport = maxHeight
        // Up to font scale 1.3 Home fits its window: a short one gets less air, a short wide one two columns.
        val fits = !largeFont
        val short = fits && viewport < 480.dp
        val tight = fits && viewport < 720.dp
        val cramped = crampedWindow
        val wide = maxWidth >= 600.dp || fits && maxWidth > maxHeight
        // Null: the silhouette takes the height that is left.
        val hero: @Composable (Modifier, Dp?) -> Unit = { modifier, preview ->
            Box(modifier.testTag("daily-card").tileEnter(entrance, 0f)) {
                DailyCard(day, daily, status, times, preview, tight, cramped, short && wide, palette, dark, { dailyKind(it, date) == "replay" },
                    { colors, oneRow -> WeekPicker(today, day, colors, solved, oneRow) { chosen -> picked = chosen } }) { open("day:$day") }
            }
        }
        val tiles: @Composable (Modifier, Dp) -> Unit = { modifier, floor ->
            val index = store.endlessIndex(difficulty)
            Row(modifier.tileEnter(entrance, .1f), Arrangement.spacedBy(12.dp)) {
                ModeTile("endless", R.string.endless, stringResource(R.string.home_level, index + 1), palette, dark,
                    Modifier.weight(1f).heightIn(min = floor), tight, short && wide) { open("endless:${difficulty.name}:$index") }
                ModeTile("bloom", R.string.bloom, best?.let { stringResource(R.string.home_best, it) }, palette, dark,
                    Modifier.weight(1f).heightIn(min = floor), tight, short && wide) { open("bloom") }
            }
        }
        val choice: @Composable () -> Unit = {
            DifficultySlider(difficulty, slider, palette, dark, Modifier.tileEnter(entrance, .22f), choose)
        }
        val utilities: @Composable () -> Unit = {
            Utilities(palette, Modifier.tileEnter(entrance, .34f), cramped, open)
        }
        val header: @Composable () -> Unit = {
            val size = if (cramped) 24 else 31
            Row(Modifier.heightIn(min = if (cramped) 32.dp else 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                HomeGlyph("mark", if (dark) palette.accent else palette.strong, Modifier.size((size + 1).dp))
                Label(stringResource(R.string.wordmark), size, palette.ink, bold = true, autoSize = TextAutoSize.StepBased(16.sp, size.sp))
            }
        }
        val edge = if (cramped) 6.dp else 12.dp
        val page = Modifier.widthIn(max = 1080.dp).fillMaxWidth().verticalScroll(rememberScrollState())
        if (short && wide) Row(page.height(viewport).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp)) {
            // The card takes the height of the window; the rest of Home stands beside it.
            hero(Modifier.weight(1f).fillMaxHeight(), null)
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(6.dp)) {
                header()
                tiles(Modifier.weight(1f), 56.dp)
                choice()
                utilities()
            }
        } else if (wide) Column(page.heightIn(min = viewport).padding(horizontal = 32.dp, vertical = if (tight) 12.dp else 38.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            header()
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                hero(Modifier.weight(1f), minOf(236.dp, viewport * if (tight) .25f else .35f))
                Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) {
                    tiles(Modifier.height(IntrinsicSize.Max), TILE_HEIGHT)
                    choice()
                    utilities()
                }
            }
        } else Layout({
            header()
            hero(Modifier.fillMaxWidth(), null)
            tiles(Modifier, if (tight) TILE_LOW else TILE_FLOOR)
            choice()
            utilities()
        }, page.padding(horizontal = 22.dp, vertical = edge)) { (top, card, modes, stops, bottom), constraints ->
            val free = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
            val gap = (if (cramped) 5.dp else if (tight) 8.dp else 16.dp).roundToPx()
            val least = if (tight) TILE_LOW else TILE_FLOOR
            val head = top.measure(free)
            val slider = stops.measure(free)
            val row = bottom.measure(free)
            val screen = (viewport - edge * 2).roundToPx()
            // What the card and the mode tiles share.
            val room = screen - head.height - slider.height - row.height - 4 * gap
            val floor = modes.maxIntrinsicHeight(constraints.maxWidth)
            // The card reads its share from the height limit, less what the tiles cannot give up.
            val hero = card.measure(free.copy(maxHeight =
                (ROOM + room - (floor - least.roundToPx())).coerceAtLeast(0)))
            val tile = (room - hero.height).coerceAtMost(TILE_HEIGHT.roundToPx()).coerceAtLeast(floor)
            val pair = modes.measure(Constraints.fixed(constraints.maxWidth, tile))
            val height = maxOf(screen, head.height + hero.height + tile + slider.height + row.height + 4 * gap)
            layout(constraints.maxWidth, height) {
                var y = 0
                for (part in listOf(head, hero, pair, slider)) {
                    part.placeRelative(0, y)
                    y += part.height + gap
                }
                row.placeRelative(0, height - row.height)
            }
        }
    }
}

private val TILE_HEIGHT = 168.dp
private val TILE_FLOOR = 136.dp
private val TILE_LOW = 72.dp
// Added to a height limit so that a card larger than its share is still measured in full.
private const val ROOM = 10_000

private fun Modifier.tileEnter(entrance: Animatable<Float, *>, delay: Float) = graphicsLayer {
    alpha = ((entrance.value - delay) / .66f).coerceIn(0f, 1f)
    translationY = 8.dp.toPx() * (1f - alpha)
}

@Composable
private fun DailyCard(day: Int, data: DailyPreview?, status: String, times: List<String>, preview: Dp?, tight: Boolean, cramped: Boolean, fill: Boolean,
                      p: Palette, dark: Boolean,
                      replay: (Int) -> Boolean, picker: @Composable (DayColors, Boolean) -> Unit, play: () -> Unit) {
    val ink = if (dark) p.ink else p.onAccent
    val surface = if (dark) lerp(p.surface, p.accent, .19f) else p.accent
    val start by rememberUpdatedState(play)
    val feedback by rememberUpdatedState(rememberFeedback())
    // Touch only, so TalkBack meets one Play action, the pill. The whole card gives way under the finger.
    val interaction = remember { MutableInteractionSource() }
    var taps by remember { mutableIntStateOf(0) }
    val tap = Modifier.pointerInput(Unit) {
        detectTapGestures(onPress = {
            val press = PressInteraction.Press(it)
            interaction.emit(press)
            interaction.emit(if (tryAwaitRelease()) PressInteraction.Release(press) else PressInteraction.Cancel(press))
        }) { taps++; feedback(Beat.Tap, 0); start() }
    }
    val note = stringResource(R.string.replay_note).replaceFirstChar(Char::lowercase)
    val names = (0..6).map { weekday(it, DateTextStyle.FULL_STANDALONE) }
    val longest = names.maxBy { it.length } + " · " + note
    val oneLine = LocalDensity.current.fontScale <= 1f || tight
    val line: @Composable (String, Modifier) -> Unit = { text, modifier ->
        Label(text, 15, ink.copy(alpha = .87f), modifier, multiline = !oneLine,
            autoSize = if (oneLine) TextAutoSize.StepBased(if (tight) 8.sp else 11.sp, 15.sp) else null)
    }
    Layout({
        val side = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        Crossfade(day, tap.then(side).testTag("daily-title"), tween(145)) { shown ->
            Column(Modifier.fillMaxWidth()) {
                val number = stringResource(R.string.daily_number, shown + 1)
                Box {
                    // Holds the line's height at full size, so a shrunk number moves nothing below it.
                    val size = if (cramped) 23 else if (tight) 26 else 34
                    Label(number, size, ink, Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {}, bold = true)
                    Label(number, size, ink, bold = true, autoSize = TextAutoSize.StepBased(16.sp, size.sp))
                }
                val name = weekday(shown, DateTextStyle.FULL_STANDALONE)
                Box {
                    // Holds the line's height for every day, while a long note shrinks or, with larger text, wraps.
                    Label(if (oneLine) name else longest, 15, ink,
                        Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {}, multiline = !oneLine)
                    line(if (replay(shown)) "$name · $note" else name, Modifier)
                }
            }
        }
        // The old silhouette fades out while the new one fades in, whether it was waited for or stored.
        val previewDescription = stringResource(R.string.daily_preview)
        Crossfade(data, tap.then(side).testTag("daily-preview")
            .semantics { contentDescription = previewDescription }, tween(145)) { shown ->
            Canvas(Modifier.fillMaxSize()) {
                drawGridPreview(shown?.cells.orEmpty(), ink, 35.dp.toPx(), .61f) { cell, _ ->
                    if (cell in shown?.filled.orEmpty()) 1f else 0f
                }
            }
        }
        // The button keeps its place for the widest status, so a tier change never moves the card.
        val measurer = rememberTextMeasurer()
        val pillStyle = TextStyle(fontFamily = appFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        // The widest part that cannot wrap: a solve time may go to a second line.
        val widest = ((times + "59:59") + stringResource(R.string.solved_time, "").trim() +
            stringResource(R.string.continue_game) + stringResource(R.string.play))
            .maxOf { measurer.measure(it, pillStyle).size.width } +
            with(LocalDensity.current) { 24.dp.roundToPx() }
        // Every status the pill can show; stacked invisibly, they hold its width and height for all of them.
        val statuses = (times + "59:59").map { stringResource(R.string.solved_time, it) } +
            stringResource(R.string.continue_game) + stringResource(R.string.play)
        val description = stringResource(R.string.daily,
            stringResource(R.string.daily_title, day + 1, weekday(day))) + ", " + status
        // Narrower than the text above it: seven 48 dp days fit one row from 411 dp on.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            val oneRow = maxWidth >= DAY_SIZE * 7
            val room = maxWidth - DAY_SIZE * 3 - 8.dp - 6.dp
            val beside = !oneRow && with(LocalDensity.current) { widest <= room.roundToPx() }
            val pill: @Composable (Modifier) -> Unit = { modifier ->
                val limit = if (beside) room else if (cramped) maxWidth * .6f else maxWidth
                Box(modifier.padding(end = 6.dp).widthIn(max = limit)
                    .menuClick("daily", onClick = play).background(ink, CircleShape)
                    .semantics { contentDescription = description }.padding(horizontal = 12.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center) {
                    for (text in statuses) Label(text, 14, surface, Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {},
                        bold = true, multiline = true, autoSize = WholeWords(14), textAlign = TextAlign.Center)
                    Crossfade(status, animationSpec = tween(145)) { text ->
                        Label(text, 14, surface, bold = true, multiline = true, autoSize = WholeWords(14),
                            textAlign = TextAlign.Center)
                    }
                }
            }
            val colors = DayColors(ink, surface)
            if (beside) Box(Modifier.fillMaxWidth()) {
                picker(colors, oneRow)
                pill(Modifier.align(Alignment.BottomEnd))
            } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (cramped) 4.dp else 8.dp)) {
                picker(colors, oneRow)
                pill(Modifier.align(Alignment.End))
            }
        }
    }, Modifier.fillMaxWidth().pressScale(interaction, taps).background(surface, RoundedCornerShape(28.dp))
        .padding(vertical = if (cramped) 6.dp else if (tight) 8.dp else 20.dp)) { (title, grid, bottom), constraints ->
        val free = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val top = title.measure(free)
        val low = bottom.measure(free)
        // No room for a silhouette of its own: it stands beside the button, when that has a row to itself.
        val left = constraints.maxHeight - top.height - low.height
        if (cramped && low.height > (DAY_SIZE * 2).roundToPx() && (!fill || left < 48.dp.roundToPx())) {
            val side = grid.measure(Constraints.fixed((constraints.maxWidth * .4f).toInt(), 48.dp.roundToPx()))
            return@Layout layout(constraints.maxWidth, top.height + low.height) {
                top.placeRelative(0, 0)
                low.placeRelative(0, top.height)
                side.placeRelative(0, top.height + low.height - side.height)
            }
        }
        val height = preview?.roundToPx() ?: if (fill) left.coerceAtLeast(0) else if (tight) {
            // The silhouette has what the tiles can give up.
            (constraints.maxHeight - ROOM - top.height - low.height - TILE_LOW.roundToPx())
                .coerceIn(32.dp.roundToPx(), 164.dp.roundToPx())
        } else run {
            // Full tiles first; below 110 dp the tiles give way, then the silhouette again.
            val left = constraints.maxHeight - ROOM - top.height - low.height
            (left - TILE_HEIGHT.roundToPx()).coerceAtLeast(minOf(110.dp.roundToPx(), left - TILE_FLOOR.roundToPx()))
                .coerceIn(72.dp.roundToPx(), 164.dp.roundToPx())
        }
        val middle = grid.measure(Constraints.fixed(constraints.maxWidth, height))
        layout(constraints.maxWidth, top.height + height + low.height) {
            top.placeRelative(0, 0)
            middle.placeRelative(0, top.height)
            low.placeRelative(0, top.height + height)
        }
    }
}

private val DAY_SIZE = 48.dp

private class DayColors(val ink: Color, val surface: Color)

/** The one day picker: this week's days, up to today. Today is outlined, the picked day filled. */
@Composable
private fun WeekPicker(today: Int, picked: Int, colors: DayColors, solved: (Int) -> Boolean, oneRow: Boolean, pick: (Int) -> Unit) {
    val columns = if (oneRow) 7 else 4
    Column(Modifier.testTag("week")) {
        for (row in (today - today % 7 until today - today % 7 + 7).chunked(columns)) {
            Row { for (index in row) Day(index, today, index == picked, colors, solved) { pick(index) } }
        }
    }
}

@Composable
private fun Day(index: Int, today: Int, picked: Boolean, colors: DayColors, solved: (Int) -> Boolean, pick: () -> Unit) {
    val future = index > today
    val done = !future && solved(index)
    val state = when {
        index == today -> stringResource(R.string.today) +
            if (done) ", " + stringResource(R.string.solved_state) else ""
        future -> stringResource(R.string.upcoming)
        done -> stringResource(R.string.solved_state)
        else -> stringResource(R.string.missed)
    }
    val name = weekday(index, DateTextStyle.FULL_STANDALONE)
    val fill by animateColorAsState(if (picked) colors.ink else colors.ink.copy(alpha = 0f), tween(145))
    val text by animateColorAsState(if (picked) colors.surface else colors.ink.copy(alpha = if (future) .35f else 1f), tween(145))
    Column(Modifier.size(DAY_SIZE).menuClick("day:$index", enabled = !future, onClick = pick)
        .semantics {
            contentDescription = name
            stateDescription = state
            selected = picked
        }
        .drawBehind {
            // Today's fill stays inside its outline, so that the two show at once.
            val outer = 2.dp.toPx()
            val inner = if (index == today) 5.dp.toPx() else outer
            val radius = CornerRadius(12.dp.toPx())
            drawRoundRect(fill, Offset(inner, inner), Size(size.width - 2 * inner, size.height - 2 * inner), radius)
            if (index == today) drawRoundRect(colors.ink, Offset(outer, outer),
                Size(size.width - 2 * outer, size.height - 2 * outer), radius, style = Stroke(2.dp.toPx()))
        }.padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Label(weekday(index), 14, text, Modifier.weight(1f).wrapContentHeight(), bold = true, autoSize = WholeWords(14))
        Canvas(Modifier.size(6.dp)) {
            // Solved: a dot; not solved: a ring; a day still to come has no mark.
            if (done) drawCircle(text) else if (!future) drawCircle(text, style = Stroke(1.dp.toPx()))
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
                     low: Boolean, short: Boolean, open: () -> Unit) {
    val glyph = p.tileGlyph(dark)
    val words: @Composable (Modifier) -> Unit = { placed ->
        Column(placed) {
            // Every mode name is at most two words; a third line would count in the tile's intrinsic height.
            // In a tile of a set height the detail keeps its line and the name gives way.
            Label(stringResource(label), 20, p.ink, if (short) Modifier.weight(1f, fill = false) else Modifier,
                bold = true, multiline = true, autoSize = WholeWords(20), maxLines = 2)
            Crossfade(detail, animationSpec = tween(145)) {
                if (it != null) Label(it, 13, p.tileDetail, multiline = true, autoSize = WholeWords(13),
                    maxLines = if (low) 1 else Int.MAX_VALUE)
            }
        }
    }
    val surface = modifier.fillMaxHeight().menuClick("mode:$name", onClick = open)
        .background(p.tileSurface(dark), RoundedCornerShape(26.dp))
    if (low) Row(surface.padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically) {
        HomeGlyph(name, glyph, Modifier.size(28.dp))
        words(Modifier.weight(1f))
    } else Column(surface.padding(horizontal = 14.dp, vertical = 16.dp)) {
        // A tight tile gives up glyph size, never its words.
        Spacer(Modifier.weight(1f).width(60.dp).heightIn(min = 32.dp).drawBehind {
            val side = minOf(size.width, size.height)
            inset(0f, 0f, size.width - side, size.height - side) { drawGlyph(name, glyph) }
        })
        words(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Utilities(p: Palette, modifier: Modifier, oneRow: Boolean, open: (String) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Four labels side by side keep one size between them.
        val size = if (oneRow) (12 / LocalDensity.current.fontScale).toInt().coerceAtMost(12) else 12
        val columns = if (oneRow || maxWidth >= 260.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in listOf("custom" to R.string.custom_grid, "archive" to R.string.archive,
                "stats" to R.string.stats, "settings" to R.string.settings).chunked(columns)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((name, label) in row) {
                        Column(Modifier.weight(1f).menuClick(name) { open(name) },
                            Arrangement.spacedBy(if (oneRow) 3.dp else 6.dp), Alignment.CenterHorizontally) {
                            Box(Modifier.size(50.dp).background(p.surface, CircleShape), contentAlignment = Alignment.Center) {
                                HomeGlyph(name, p.ink, Modifier.size(24.dp))
                            }
                            Label(stringResource(label), 12, p.ink, bold = true, multiline = true,
                                autoSize = WholeWords(size), textAlign = TextAlign.Center,
                                maxLines = if (oneRow) 1 else Int.MAX_VALUE)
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
            if (!layout.hasVisualOverflow && !layout.breaksWord()) return size.sp
        }
        return 6.sp
    }
}

internal fun TextLayoutResult.breaksWord() = (1 until lineCount).any { line ->
    val at = getLineStart(line)
    val text = layoutInput.text
    text[at - 1].isLetterOrDigit() && text[at].isLetterOrDigit()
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
            // A phone standing upright with a padlock on its screen.
            "lockPortrait" -> {
                drawRoundRect(ink, Offset(5.5f, 2f), Size(13f, 20f), CornerRadius(3f), style = line)
                drawRoundRect(ink, Offset(8.5f, 11.5f), Size(7f, 5.5f), CornerRadius(1.2f))
                drawArc(ink, 180f, 180f, false, Offset(9.8f, 8.5f), Size(4.4f, 5.5f), style = line)
            }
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
