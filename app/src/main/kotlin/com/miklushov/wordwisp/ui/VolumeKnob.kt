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

// Degrees clockwise from three o'clock: the dial is open at the bottom, quietest at the lower left.
private const val FIRST = 135f
private const val SWEEP = 270f
private val stepAngle = SWEEP / (VOLUMES.last - VOLUMES.first)

/** The overall volume as a dial that follows a finger circling it. [turn] runs at each new step; a touch that never
 *  turns is a [tap]. */
@Composable
internal fun VolumeKnob(volume: Int, on: Boolean, side: Dp, p: Palette, dark: Boolean, modifier: Modifier,
                        tap: () -> Unit, turn: (Int) -> Unit) {
    val title = stringResource(R.string.volume)
    val current by rememberUpdatedState(volume)
    val tapped by rememberUpdatedState(tap)
    val turned by rememberUpdatedState(turn)
    var held by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (held) 1.08f else 1f, spring(.6f, 600f))
    val at by animateFloatAsState((volume - VOLUMES.first) * stepAngle, spring(.7f, 900f))
    val body by animateColorAsState(if (on) lerp(p.surface, p.accent, if (dark) .3f else .65f) else p.bg, tween(160))
    val mark by animateColorAsState(if (on) p.tileGlyph(dark) else p.muted, tween(160))
    Canvas(modifier.testTag("setting:volume").semantics {
        contentDescription = title
        stateDescription = "${volume * 100 / VOLUMES.last}%"
        progressBarRangeInfo = ProgressBarRangeInfo(volume.toFloat(), VOLUMES.first.toFloat()..VOLUMES.last.toFloat(),
            VOLUMES.count() - 2)
        setProgress { value ->
            val step = value.roundToInt().coerceIn(VOLUMES)
            if (step != current) turned(step)
            true
        }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var level = current.toFloat()
            var shown = current
            var from: Float? = null
            var moved = false
            held = true
            try {
                val end = trackPointer(down) { point ->
                    if ((point.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    val arm = point.position - Offset(size.width / 2f, size.height / 2f)
                    // Near the middle a small move is a wild turn.
                    val angle = if (arm.getDistance() < 8.dp.toPx()) null else atan2(arm.y, arm.x) * 180 / PI.toFloat()
                    val last = from
                    from = angle
                    if (angle == null || last == null) return@trackPointer
                    val delta = (angle - last + 540) % 360 - 180
                    level = (level + delta / stepAngle).coerceIn(VOLUMES.first.toFloat(), VOLUMES.last.toFloat())
                    // Past the midpoint, so that a resting finger does not flicker between two steps.
                    if (abs(level - shown) > .6f) {
                        shown = level.roundToInt()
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
        drawArc(mark.copy(alpha = .25f), FIRST, SWEEP, false, corner, arc, style = stroke)
        drawArc(mark, FIRST, at.coerceIn(.1f, SWEEP), false, corner, arc, style = stroke)
        val dial = radius - ring * 1.9f
        drawCircle(body, dial)
        val angle = (FIRST + at) * PI.toFloat() / 180
        val arm = Offset(cos(angle), sin(angle))
        drawLine(mark, center + arm * (dial * .4f), center + arm * (dial * .78f), ring, StrokeCap.Round)
    }
}
