package com.miklushov.wordwisp.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Degrees clockwise from three o'clock. The ring is open at the bottom; the dial itself starts at the ring's lower
// left end and makes two full turns from silence to the full volume.
private const val FIRST = 135f
private const val RING = 270f
private const val TURN = 720f / 100
// Percent between two clicks of the dial.
private const val STEP = 2

/** The overall volume as a dial that a finger turns by circling it, click by click. [turn] runs at each click; a touch
 *  that never turns is a [tap]. */
@Composable
internal fun VolumeKnob(volume: Int, on: Boolean, side: Dp, p: Palette, dark: Boolean, modifier: Modifier,
                        tap: () -> Unit, turn: (Int) -> Unit) {
    val title = stringResource(R.string.volume)
    val current by rememberUpdatedState(volume)
    val tapped by rememberUpdatedState(tap)
    val turned by rememberUpdatedState(turn)
    var held by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (held) 1.08f else 1f, spring(.6f, 600f))
    // Stiff enough to land before the next click: the dial jerks softly from one to the next.
    val at by animateFloatAsState(volume.toFloat(), spring(.55f, 2200f))
    val body by animateColorAsState(if (on) lerp(p.surface, p.accent, if (dark) .3f else .65f) else p.bg, tween(160))
    val mark by animateColorAsState(if (on) p.tileGlyph(dark) else p.muted, tween(160))
    Canvas(modifier.testTag("setting:volume").semantics {
        contentDescription = title
        stateDescription = "$volume%"
        progressBarRangeInfo = ProgressBarRangeInfo(volume.toFloat(), 0f..100f, 100 / STEP - 1)
        setProgress { value ->
            val step = click(value)
            if (step != current) turned(step)
            true
        }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var level = current.toFloat()
            var shown = current
            // Near the middle a small move is a wild turn.
            fun angle(at: Offset) = (at - Offset(size.width / 2f, size.height / 2f))
                .takeIf { it.getDistance() >= 8.dp.toPx() }?.let { atan2(it.y, it.x) * 180 / PI.toFloat() }
            var from = angle(down.position)
            var moved = false
            held = true
            try {
                val end = trackPointer(down) { point ->
                    if ((point.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    val last = from
                    from = angle(point.position)
                    val delta = ((from ?: return@trackPointer) - (last ?: return@trackPointer) + 540) % 360 - 180
                    level = (level + delta / TURN).coerceIn(0f, 100f)
                    // Past the midpoint, so that a resting finger does not flicker between two clicks.
                    if (abs(level - shown) > STEP * .6f) {
                        shown = click(level)
                        moved = true
                        turned(shown)
                    }
                }
                if (end != null && !moved) tapped()
            } finally {
                held = false
            }
        }
    }.size(side).graphicsLayer { uniformScale(lift) }) {
        val ring = 3.dp.toPx()
        val radius = size.minDimension / 2 - 4.dp.toPx()
        val arc = Size(radius * 2, radius * 2)
        val corner = Offset(center.x - radius, center.y - radius)
        val stroke = Stroke(ring, cap = StrokeCap.Round)
        drawArc(mark.copy(alpha = .25f), FIRST, RING, false, corner, arc, style = stroke)
        if (volume > 0) drawArc(mark, FIRST, RING * (at / 100).coerceIn(.001f, 1f), false, corner, arc, style = stroke)
        val dial = radius - ring * 1.9f
        drawCircle(body, dial)
        val angle = (FIRST + at * TURN) * PI.toFloat() / 180
        val arm = Offset(cos(angle), sin(angle))
        drawLine(mark, center + arm * (dial * .4f), center + arm * (dial * .78f), ring, StrokeCap.Round)
    }
}

private fun click(level: Float) = ((level / STEP).roundToInt() * STEP).coerceIn(VOLUMES)
