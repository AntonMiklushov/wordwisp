package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier

@Composable
internal fun TutorialScreen(engine: Engine, p: Palette, close: () -> Unit) {
    val level = remember(engine.language) {
        val russian = engine.language == "ru"
        val across = if (russian) "кот" else "cat"
        val down = if (russian) Placed("ток", 0, 2, 1) else Placed("act", 0, 1, 1)
        Level(Tier.MEDIUM, if (russian) "кот" else "act", across,
            listOf(Placed(across, 0, 0, 0), down), emptyList(), emptyList(), 0.0, 0, 0)
    }
    val progress = rememberSaveable(level, stateSaver = progressSaver) { mutableStateOf(GameProgress(emptySet())) }
    var defined by rememberSaveable(level) { mutableStateOf(false) }
    fun solved() = level.words.count { progress.value.revealed.containsAll(it.cells()) }
    val step = 1 + solved() + if (defined) 1 else 0
    val instructions = listOf(
        if (LocalGameSettings.current.tapMode) R.string.tutorial_tap else R.string.tutorial_slide,
        R.string.tutorial_next, R.string.tutorial_define, R.string.tutorial_done)
    val textFade = eventMotion(step, .45f, 1f, tween(180))
    val playFade = eventMotion(true.takeIf { step == 4 }, 0f, 1f, tween(180), initial = 0f)
    // A card closes when the board changes size, so the header and the board keep theirs at every step.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Tall tutorials keep a Play row; short ones let Play lie over the board's bottom edge instead.
        val reserve = maxHeight >= 560.dp
        // Play with its padding; a short window's definition card ends above it.
        var playHeight by remember { mutableIntStateOf(0) }
        Column(Modifier.fillMaxSize().testTag("tutorial-screen")) {
            Row(Modifier.widthIn(max = 540.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                .padding(start = 20.dp, end = 12.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    instructions.forEachIndexed { i, text ->
                        Label(stringResource(text), 17, p.ink, if (i == step - 1)
                            Modifier.testTag("tutorial-step:$step").graphicsLayer { alpha = textFade.value }
                        else Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {}, multiline = true)
                    }
                }
                val closeLabel = stringResource(R.string.tutorial_close)
                Box(Modifier.menuClick("tutorial-close", beat = Beat.Close, onClick = close).background(p.surface, CircleShape)
                    .semantics { contentDescription = closeLabel }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(12.dp)) {
                        val stroke = 2.dp.toPx()
                        drawLine(p.ink, Offset.Zero, Offset(size.width, size.height), stroke, StrokeCap.Round)
                        drawLine(p.ink, Offset(0f, size.height), Offset(size.width, 0f), stroke, StrokeCap.Round)
                    }
                }
            }
            // The box keeps the bonus list beside the board, not below it in the column, where it would take the board's height.
            Box(Modifier.weight(1f)) {
                PlayGame(level, Modifier, progress, onSolved = {}, demoWord = level.words.first().word.uppercase(),
                    onGridCard = { if (solved() == level.words.size) defined = true },
                    cardInset = if (reserve) 0 else playHeight) { word, found, respond ->
                    respond(engine.classify(level, word, found))
                }
            }
            val playShown = step == 4
            // Short slot: zero height, and Play is drawn back over the board's bottom edge only when it is shown.
            Menu(if (playShown) "tutorial-play" else "", stringResource(R.string.play), p, accent = true, multiline = true,
                enabled = playShown && playFade.value >= 1f, alignment = Alignment.Center, onClick = close,
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 540.dp).fillMaxWidth()
                    .graphicsLayer { alpha = playFade.value }
                    .then(if (playShown) Modifier else Modifier.clearAndSetSemantics {})
                    .then(if (reserve) Modifier else Modifier.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, 0) { if (playShown) placeable.place(0, -placeable.height) }
                    }).onSizeChanged { playHeight = it.height }.padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
}

internal fun DrawScope.drawTutorialTrace(points: List<Offset>, cycle: Float, color: Color, tapMode: Boolean) {
    val opacity = minOf(cycle * 8, (1 - cycle) * 8, 1f)
    val tip = if (tapMode) {
        points[(cycle * points.size).toInt().coerceAtMost(points.lastIndex)]
    } else {
        val distance = ((cycle - .12f) / .72f).coerceIn(0f, 1f) * points.lastIndex
        val segment = distance.toInt().coerceAtMost(points.lastIndex - 1)
        val current = lerp(points[segment], points[segment + 1], distance - segment)
        for (i in 0..segment) {
            drawLine(color, points[i], if (i == segment) current else points[i + 1],
                strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round, alpha = .55f * opacity)
        }
        current
    }
    val pulse = if (tapMode) 1f - (cycle * points.size % 1f) else 1f
    val radius = (10 + pulse * 7).dp.toPx()
    drawCircle(color, radius, tip, alpha = .16f * opacity)
    drawCircle(color, radius, tip, alpha = .85f * opacity, style = Stroke(2.dp.toPx()))
}
