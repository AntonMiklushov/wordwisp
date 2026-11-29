package com.miklushov.wordwisp.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlinx.coroutines.flow.collect
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun GameScreen(level: Level, classify: (String, Set<String>) -> Trace, onSolved: () -> Unit,
               modifier: Modifier = Modifier) {
    val palette = rememberPalette(level.tier.ordinal)
    val feedback = rememberFeedback()
    key(level.tier.name, level.wheel, level.root, level.words, level.reveal,
        level.difficulty, level.step, level.ops) {
        val wordCells = remember { level.words.map { it.cells() } }
        val cells = remember {
            buildMap { level.words.forEachIndexed { i, placed ->
                wordCells[i].forEachIndexed { j, cell -> put(cell, placed.word[j].toString()) }
            } }
        }
        val positions = remember { cells.keys.toList() }
        val cols = if (level.tier == Tier.EXPERT) 10 else 9
        val rows = cols - 2
        val gridOffset = remember {
            Offset(
                (cols - 1 - (positions.minOfOrNull { it.c } ?: 0) - (positions.maxOfOrNull { it.c } ?: 0)) / 2f,
                (rows - 1 - (positions.minOfOrNull { it.r } ?: 0) - (positions.maxOfOrNull { it.r } ?: 0)) / 2f,
            )
        }
        val visibilitySaver = remember {
            Saver<Set<Cell>, IntArray>(
                save = { shown -> positions.indices.filter { positions[it] in shown }.toIntArray() },
                restore = { indices -> indices.mapTo(mutableSetOf()) { positions[it] } },
            )
        }
        var revealed by rememberSaveable(stateSaver = visibilitySaver) { mutableStateOf(level.reveal.toSet()) }
        var bonus by rememberSaveable { mutableStateOf(emptyList<String>()) }
        var hidden by rememberSaveable { mutableStateOf(emptyList<String>()) }
        var showBonus by rememberSaveable { mutableStateOf(false) }
        var completed by rememberSaveable { mutableStateOf(false) }
        var pulse by remember { mutableStateOf(0 to emptyList<Cell>()) }
        var flights by remember { mutableStateOf(emptyList<Flight>()) }
        val foundIndices by remember {
            derivedStateOf { wordCells.indices.filter { revealed.containsAll(wordCells[it]) } }
        }
        val found by remember { derivedStateOf { foundIndices.mapTo(mutableSetOf()) { level.words[it].word } } }
        val filled = remember(foundIndices) { foundIndices.flatMapTo(mutableSetOf()) { wordCells[it] } }
        val solved = found.size == level.words.size
        LaunchedEffect(solved) {
            if (solved && !completed) {
                completed = true
                feedback(Beat.Win, 0)
                onSolved()
            }
        }

        val activity = LocalActivity.current
        val fold by produceState<FoldingFeature?>(null, activity) {
            if (activity != null) WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect {
                value = it.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { f -> f.isSeparating }
            }
        }
        var origin by remember { mutableStateOf(Offset.Zero) }
        BoxWithConstraints(modifier.fillMaxSize().background(palette.bg)
            .onGloballyPositioned { origin = it.positionInWindow() }) {
            val density = LocalDensity.current
            val width = maxWidth
            val height = maxHeight
            val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
            val vertical = fold?.orientation == FoldingFeature.Orientation.VERTICAL
            val hinge = fold?.bounds
            fun x(px: Int) = with(density) { (px - origin.x).toDp() }.coerceIn(0.dp, width)
            fun y(px: Int) = with(density) { (px - origin.y).toDp() }.coerceIn(0.dp, height)

            val fullHeader = minOf(height, if (height < 520.dp) 56.dp else 84.dp)
            val minGridHeight = (16 + 24 * rows + 4 * (rows - 1)).dp
            val stackHeader = if (horizontal) fullHeader else
                (height - minGridHeight - minimumWheel - 32.dp).coerceIn(0.dp, fullHeader)
                    .takeIf { it >= 32.dp } ?: 0.dp
            val stackRoom = if (horizontal) height - y(hinge!!.bottom) else
                (height - stackHeader - minGridHeight).coerceAtLeast(minOf(minimumWheel + 32.dp, height - stackHeader))
            val stackCap = if (horizontal) 440.dp else
                minOf(420.dp, floor((height - stackHeader).value * .42f).dp).coerceAtLeast(minimumWheel)
            val stackPlay = measurePlay(width, stackRoom, stackCap)
            val stackBottom = if (horizontal) y(hinge!!.top) else height - stackPlay.height
            val stackGrid = measureGrid(width, stackBottom - stackHeader, cols, rows)

            val leftWidth = if (vertical) x(hinge!!.left) else width / 2
            val rightStart = if (vertical) x(hinge!!.right) else leftWidth
            val sidePlay = measurePlay(width - rightStart, height - fullHeader, 440.dp)
            val sideGrid = measureGrid(leftWidth, height - fullHeader, cols, rows)
            // Keep the 48 dp bounds padding and enough ring radius for nonoverlapping 44 dp hits.
            val touchWheel = (48 + 44 / sin(Math.PI / level.wheel.length.coerceAtLeast(2))).toFloat().dp
            val sideBySide = when {
                horizontal -> false
                vertical -> true
                minOf(sidePlay.wheel, stackPlay.wheel) < touchWheel -> sidePlay.wheel > stackPlay.wheel
                else -> sideGrid.cell > stackGrid.cell
            }
            val grid = if (sideBySide) sideGrid else stackGrid
            val header = if (sideBySide) fullHeader else stackHeader
            val gridWidth = if (sideBySide) leftWidth else width
            val gridHeight = ((if (sideBySide) height else stackBottom) - header).coerceAtLeast(0.dp)
            val play = if (sideBySide) sidePlay else stackPlay
            val playX = if (sideBySide) rightStart else 0.dp
            val playY = when {
                horizontal -> y(hinge!!.bottom) + (stackRoom - play.height) / 2
                sideBySide -> header + (height - header - play.height) / 2
                else -> stackBottom
            }

            if (header >= 32.dp) Row(Modifier.width(gridWidth.takeIf { vertical } ?: width).height(header)
                .padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column {
                    Label("Wordwisp", 17, palette.ink, bold = true)
                    if (header >= 52.dp) Label(level.tier.name.lowercase().replaceFirstChar { it.titlecase() }, 13, palette.muted)
                }
                Box(Modifier.background(palette.surface, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp)
                    .semantics { contentDescription = "${found.size} of ${level.words.size} words found" }) {
                    Label("${found.size}/${level.words.size}", 14, palette.ink)
                }
            }
            Box(Modifier.offset(y = header).size(gridWidth, gridHeight), contentAlignment = Alignment.Center) {
                Crossword(cells, rows, cols, gridOffset, grid, filled, revealed, pulse, flights, palette)
            }
            PlayArea(
                level.wheel, play.wheel, width - playX, play.word, play.controlsBelow,
                bonus.size + hidden.size, palette, feedback,
                modifier = Modifier.offset(x = playX, y = playY),
                onHint = {
                    positions.filterNot(revealed::contains).randomOrNull()?.let {
                        revealed = revealed + it
                        feedback(Beat.Hint, 0)
                    }
                },
                onBonus = { showBonus = true },
                submit = { word, starts ->
                    val result = classify(word, found)
                    when (result) {
                        is Trace.Grid -> {
                            val hit = wordCells[result.index]
                            if (!revealed.containsAll(hit)) {
                                val stride = grid.cell + grid.gap
                                val left = (gridWidth - stride * cols + grid.gap + grid.cell) / 2
                                val top = header + (gridHeight - stride * rows + grid.gap + grid.cell) / 2
                                flights = flights + with(density) {
                                    hit.mapIndexedNotNull { i, cell ->
                                        val start = starts.getOrNull(i)
                                        if (start == null || cell in revealed) null else Flight(
                                            cell, cells.getValue(cell), start - origin, Offset(
                                                (left + stride * (cell.c + gridOffset.x)).toPx(),
                                                (top + stride * (cell.r + gridOffset.y)).toPx(),
                                            ), i * 24,
                                        )
                                    }
                                }
                                revealed = revealed + hit
                                if (found.size < level.words.size) feedback(Beat.Grid, 0)
                            }
                        }
                        Trace.Bonus, Trace.Hidden -> {
                            val listed = result == Trace.Bonus
                            val known = if (listed) bonus else hidden
                            if (word in known) feedback(Beat.Found, 0) else {
                                if (listed) bonus = bonus + word else hidden = hidden + word
                                feedback(if (listed) Beat.Bonus else Beat.Hidden, 0)
                            }
                        }
                        Trace.Found -> {
                            pulse = pulse.first + 1 to (wordCells.getOrNull(level.words.indexOfFirst { it.word == word })
                                ?: emptyList())
                            feedback(Beat.Found, 0)
                        }
                        Trace.None -> feedback(Beat.Miss, 0)
                    }
                    result
                }
            )
            for (flight in flights) key(flight.cell) {
                FlyLetter(flight, play.wheel, grid.cell, palette) { flights = flights - flight }
            }
            if (showBonus) Popup(Alignment.Center, onDismissRequest = { showBonus = false },
                properties = PopupProperties(focusable = true)) {
                Column(Modifier.widthIn(min = 160.dp).heightIn(max = height * .7f)
                    .background(palette.surface, RoundedCornerShape(16.dp))
                    .clickable { showBonus = false }.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Label("Bonus words", 17, palette.ink, bold = true)
                    for (word in bonus.ifEmpty { listOf("No bonus words yet") }) Label(word, 16, palette.ink)
                }
            }
        }
    }
}

private data class Flight(val cell: Cell, val letter: String, val from: Offset, val to: Offset, val delay: Int)
private const val FLIGHT_MS = 240

@Composable
private fun FlyLetter(flight: Flight, wheel: Dp, cell: Dp, p: Palette, onLanded: () -> Unit) {
    val elapsed = remember { Animatable(0f) }
    val duration = FLIGHT_MS + flight.delay
    LaunchedEffect(Unit) {
        elapsed.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing))
        onLanded()
    }
    val side = maxOf(1.dp, wheel * (62f / 300))
    Box(Modifier.size(side).graphicsLayer {
        val time = elapsed.value - flight.delay
        val t = FastOutSlowInEasing.transform((time / FLIGHT_MS).coerceIn(0f, 1f))
        val center = flight.from + (flight.to - flight.from) * t
        translationX = center.x - size.width / 2
        translationY = center.y - size.height / 2
        scaleX = 1 + (cell / side - 1) * t
        scaleY = scaleX
        alpha = if (time in 0f..<FLIGHT_MS.toFloat()) 1f else 0f
    }.background(p.accent, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Label(flight.letter, wheelGlyphSize(wheel), p.onAccent, fixed = true)
    }
}

private data class GridFit(val cell: Dp, val gap: Dp)

private fun measureGrid(width: Dp, height: Dp, cols: Int, rows: Int): GridFit {
    val w = width.value - 32
    val h = height.value - 16
    val gap = maxOf(4, (minOf(w, h) / 70).roundToInt())
    val cell = floor(minOf(84f, (w - gap * (cols - 1)) / cols, (h - gap * (rows - 1)) / rows))
    return GridFit(cell.coerceAtLeast(0f).dp, gap.dp)
}

private val minimumWheel = 188.dp

private data class PlayFit(val wheel: Dp, val word: Dp, val bottom: Dp, val controlsBelow: Boolean) {
    val height get() = wheel + word + bottom + if (controlsBelow) controlsRowHeight else 0.dp
}

private fun measurePlay(width: Dp, height: Dp, cap: Dp): PlayFit {
    val limit = minOf(width, (width - 64.dp).coerceAtLeast(minimumWheel), cap)
    val controlsBelow = width < cornerControlsWidth(limit)
    val room = (height - if (controlsBelow) controlsRowHeight else 0.dp).coerceAtLeast(0.dp)
    val word = (room - minimumWheel).coerceIn(minOf(room, 32.dp), minOf(room, 56.dp))
    val bottom = (room - minimumWheel - word).coerceIn(0.dp, 16.dp)
    return PlayFit(minOf(limit, room - word - bottom), word, bottom, controlsBelow)
}

@Composable
private fun Crossword(
    cells: Map<Cell, String>, rows: Int, cols: Int, inset: Offset, fit: GridFit,
    filled: Set<Cell>, revealed: Set<Cell>, pulse: Pair<Int, List<Cell>>, flights: List<Flight>, p: Palette,
) {
    val (side, gap) = fit
    val stride = side + gap
    Box(Modifier.size(stride * cols - gap, stride * rows - gap).testTag("grid")
        .semantics { contentDescription = "Crossword grid" }) {
        for ((cell, letter) in cells) key(cell) {
            val solved = cell in filled
            val hinted = cell in revealed && !solved
            val shown = solved || hinted
            val flight = flights.firstOrNull { it.cell == cell }
            val delay = if (flight == null) 0 else FLIGHT_MS + flight.delay
            val fillAmount by animateFloatAsState(if (solved) 1f else 0f, tween(150, delay))
            val size by animateFloatAsState(if (shown) 1f else .65f, spring(.56f, 430f))
            val bump = remember { Animatable(1f) }
            LaunchedEffect(pulse) {
                if (cell in pulse.second) {
                    bump.snapTo(.89f)
                    bump.animateTo(1f, spring(.46f, 490f))
                }
            }
            Box(Modifier.offset(x = stride * (cell.c + inset.x), y = stride * (cell.r + inset.y)).size(side)) {
                Canvas(Modifier.matchParentSize().graphicsLayer { scaleX = bump.value; scaleY = bump.value }) {
                    val radius = CornerRadius(side.toPx() * .24f)
                    val stroke = 1.4.dp.toPx()
                    val fill = lerp(p.bg, p.accent, fillAmount)
                    drawRoundRect(fill, cornerRadius = radius)
                    if (fillAmount < 1f) drawRoundRect(
                        lerp(if (hinted) p.strong else p.hairline, p.accent, fillAmount),
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size((this.size.width - stroke).coerceAtLeast(0f), (this.size.height - stroke).coerceAtLeast(0f)),
                        cornerRadius = radius, style = Stroke(stroke, pathEffect = if (hinted) dash(density) else null),
                    )
                }
                Label(if (shown) letter else "", side.value.times(.5f).toInt().coerceAtLeast(1),
                    if (solved) p.onAccent else p.ink, Modifier.matchParentSize()
                        .testTag("cell:${cell.r}:${cell.c}")
                        .semantics { stateDescription = if (solved) "Found" else if (hinted) "Revealed" else "Empty" }
                        .wrapContentSize(Alignment.Center).graphicsLayer {
                            scaleX = size * bump.value
                            scaleY = size * bump.value
                            if (hinted) translationY = (size - 1f) * 15.dp.toPx()
                            if (flight != null) alpha = fillAmount
                        })
            }
        }
    }
}

internal data class Palette(
    val bg: Color, val surface: Color, val hairline: Color, val ink: Color, val muted: Color,
    val accent: Color, val strong: Color, val onAccent: Color,
)

@Composable
internal fun rememberPalette(tier: Int): Palette {
    val dark = isSystemInDarkTheme()
    return remember(tier, dark) {
        val hue = listOf(165, 250, 315, 45)[tier] * Math.PI / 180
        fun color(l: Float, c: Float) = Color(l, c * cos(hue).toFloat(), c * sin(hue).toFloat(),
            colorSpace = ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
        if (dark) Palette(color(.17f, .009f), color(.215f, .011f), color(.51f, .013f), color(.94f, .006f),
            color(.68f, .01f), color(.8f, .065f), color(.76f, .075f), color(.2f, .02f))
        else Palette(color(.985f, .004f), color(.955f, .007f), color(.86f, .01f), color(.24f, .014f),
            color(.54f, .012f), color(.86f, .065f), color(.62f, .085f), color(.27f, .03f))
    }
}

private val lexend = FontFamily(
    Font(R.font.lexend, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.lexend, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)

@Composable
internal fun Label(text: String, size: Int, color: Color, modifier: Modifier = Modifier,
                   bold: Boolean = false, spaced: Boolean = false, fixed: Boolean = false) {
    val style = TextStyle(color = color, fontFamily = lexend,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
        fontSize = if (fixed) with(LocalDensity.current) { size.dp.toSp() } else size.sp,
        letterSpacing = if (spaced) (size * .1f).sp else 0.sp)
    if (fixed) BasicText(remember(text) { AnnotatedString(text) }, modifier, style, maxLines = 1, softWrap = false)
    else BasicText(text, modifier, style, maxLines = 1, softWrap = false)
}

@Composable
internal fun Control(
    name: String, p: Palette, modifier: Modifier, onClick: () -> Unit,
) {
    Box(modifier.background(if (name == "Shuffle") p.bg else p.surface, CircleShape)
        .testTag(name.lowercase()).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(26.dp).drawWithCache {
            val u = size.width / 26f
            val stroke = Stroke(2.1f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val outline = Stroke(stroke.width, pathEffect = dash(density))
            val shuffle = if (name == "Shuffle") Path().apply {
                moveTo(2*u, 7*u); lineTo(7*u, 7*u); cubicTo(12*u, 7*u, 14*u, 19*u, 19*u, 19*u); lineTo(24*u, 19*u)
                moveTo(20*u, 15*u); lineTo(24*u, 19*u); lineTo(20*u, 23*u)
                moveTo(2*u, 19*u); lineTo(7*u, 19*u); quadraticTo(10*u, 19*u, 12*u, 16*u)
                moveTo(14*u, 10*u); quadraticTo(16*u, 7*u, 19*u, 7*u); lineTo(24*u, 7*u)
                moveTo(20*u, 3*u); lineTo(24*u, 7*u); lineTo(20*u, 11*u)
            } else null
            onDrawBehind {
                when (name) {
                    "Hint" -> {
                        drawRoundRect(p.ink, Offset(5*u, 5*u), Size(16*u, 16*u), CornerRadius(4.5f*u), style = outline)
                        drawCircle(p.ink, 2.4f*u)
                    }
                    "Shuffle" -> drawPath(shuffle!!, p.ink, style = stroke)
                    else -> {
                        drawCircle(p.ink, 8.5f*u, style = stroke)
                        drawLine(p.ink, Offset(9*u, 13*u), Offset(17*u, 13*u), stroke.width, StrokeCap.Round)
                        drawLine(p.ink, Offset(13*u, 9*u), Offset(13*u, 17*u), stroke.width, StrokeCap.Round)
                    }
                }
            }
        })
    }
}

private fun dash(density: Float) = PathEffect.dashPathEffect(floatArrayOf(3.2f * density, 2.6f * density))
