package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Tier
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

// The first and last stops sit this far inside the track.
private val stopInset = 24.dp

/** [position] runs from 0 to 3 and gives the whole app its hue; it follows the finger and rests on [tier]. */
@Composable
internal fun DifficultySlider(
    tier: Tier, position: Animatable<Float, AnimationVector1D>, p: Palette, dark: Boolean, modifier: Modifier,
    choose: (Tier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val feedback by rememberUpdatedState(rememberFeedback())
    val chosen by rememberUpdatedState(tier)
    val save by rememberUpdatedState(choose)
    val last = Tier.entries.lastIndex
    // The stop under the finger, or the chosen one.
    val under = remember { intArrayOf(tier.ordinal) }

    fun cross(stop: Int) {
        // A fast drag passes several stops between two samples: each one ticks.
        while (under[0] != stop) {
            under[0] += if (stop > under[0]) 1 else -1
            feedback(Beat.Select, under[0])
        }
    }
    fun settle(stop: Int) {
        cross(stop)
        if (Tier.entries[stop] != chosen) save(Tier.entries[stop])
        scope.launch {
            if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) position.snapTo(stop.toFloat())
            else position.animateTo(stop.toFloat(), spring(.62f, 420f))
        }
    }

    val caption = stringResource(R.string.difficulty)
    val name = tier.title()
    fun Density.stopAt(x: Float, width: Int) =
        ((x - stopInset.toPx()) / (width - 2 * stopInset.toPx()) * last).coerceIn(0f, last.toFloat())
    Column(modifier.fillMaxWidth().testTag("difficulty").semantics(mergeDescendants = true) {
        contentDescription = caption
        stateDescription = name
        progressBarRangeInfo = ProgressBarRangeInfo(chosen.ordinal.toFloat(), 0f..last.toFloat(), last - 1)
        setProgress { value -> settle(value.roundToInt().coerceIn(0, last)); true }
    }.pointerInput(position) {
        detectTapGestures { settle(stopAt(it.x, size.width).roundToInt()) }
    }.pointerInput(position) {
        var finger = 0f
        fun follow(x: Float) {
            finger = stopAt(x, size.width)
            val target = finger
            scope.launch { position.snapTo(target) }
            cross(target.roundToInt())
        }
        detectHorizontalDragGestures(
            onDragStart = { follow(it.x) },
            onDragEnd = { settle(finger.roundToInt()) },
            onDragCancel = { settle(chosen.ordinal) },
        ) { change, _ -> follow(change.position.x) }
    }, Arrangement.spacedBy(4.dp)) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Label(caption, 14, p.muted, multiline = true, autoSize = WholeWords(14))
            Label(name, 22, p.ink, bold = true, multiline = true, autoSize = WholeWords(22))
        }
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val inset = stopInset.toPx()
            val step = (size.width - 2 * inset) / last
            val half = 15.dp.toPx()
            val knob = 27.dp.toPx()
            val y = size.height / 2
            val x = inset + position.value * step
            drawRoundRect(p.surface, Offset(0f, y - half), Size(size.width, 2 * half), CornerRadius(half))
            // The filled part flows into the thumb like a drop.
            val start = inset - half
            if (x > inset) drawRoundRect(p.accent, Offset(start, y - half), Size(x - start, 2 * half), CornerRadius(half))
            // A metaball bridge joins a virtual fill circle to the knob.
            val unit = 1.dp.toPx()
            val c1 = maxOf(inset, x - 30 * unit)
            val d = x - c1
            if (x > inset && d > knob - half) drawPath(Path().apply {
                val near = d < half + knob
                val u1 = if (near) acos(((half * half + d * d - knob * knob) / (2 * half * d)).coerceIn(-1f, 1f)) else 0f
                val u2 = if (near) acos(((knob * knob + d * d - half * half) / (2 * knob * d)).coerceIn(-1f, 1f)) else 0f
                val spread = acos(((half - knob) / d).coerceIn(-1f, 1f))
                val a1 = u1 + (spread - u1) / 2
                val a3 = PI.toFloat() - u2 - (PI.toFloat() - u2 - spread) / 2
                fun pt(cx: Float, r: Float, a: Float) = Offset(cx + r * cos(a), y + r * sin(a))
                val p1 = pt(c1, half, a1); val p3 = pt(x, knob, a3)
                val k = min(1.2f, (p1 - p3).getDistance() / (half + knob)) * min(1f, 2 * d / (half + knob))
                fun handle(p: Offset, r: Float, a: Float) = p + Offset(r * k * cos(a), r * k * sin(a))
                val q = (PI / 2).toFloat()
                moveTo(p1.x, p1.y)
                val h1 = handle(p1, half, a1 - q); val h3 = handle(p3, knob, a3 + q)
                cubicTo(h1.x, h1.y, h3.x, h3.y, p3.x, p3.y)
                val p4 = pt(x, knob, -a3); val p2 = pt(c1, half, -a1)
                lineTo(p4.x, p4.y)
                val h4 = handle(p4, knob, -a3 - q); val h2 = handle(p2, half, -a1 + q)
                cubicTo(h4.x, h4.y, h2.x, h2.y, p2.x, p2.y)
                close()
            }, p.accent)
            val mark = if (dark) p.onAccent else p.ink
            for (stop in 0..last) {
                drawCircle(if (stop < position.value) mark.copy(alpha = .65f) else p.muted.copy(alpha = .45f),
                    4.dp.toPx(), Offset(inset + stop * step, y))
            }
            drawCircle(p.accent, knob, Offset(x, y))
            drawCircle(mark, 12.dp.toPx(), Offset(x, y))
        }
    }
}
