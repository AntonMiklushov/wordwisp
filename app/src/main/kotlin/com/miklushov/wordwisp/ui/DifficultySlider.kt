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
import kotlin.math.roundToInt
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
            val reach = ((x - inset) / (44.dp.toPx())).coerceIn(0f, 1f)
            val unit = 1.dp.toPx()
            val end = x - 14 * unit
            val from = maxOf(x - unit * (14 + 30 * reach), inset)
            if (from < end) drawPath(Path().apply {
                val w = end - from
                moveTo(from, y - half)
                cubicTo(from + .53f * w, y - half, end - .23f * w, y - 19 * unit, end, y - 23 * unit)
                lineTo(end, y + 23 * unit)
                cubicTo(end - .23f * w, y + 19 * unit, from + .53f * w, y + half, from, y + half)
                close()
            }, p.accent)
            drawCircle(p.accent, knob, Offset(x, y))
            val mark = if (dark) p.onAccent else p.ink
            for (stop in 0..last) {
                drawCircle(if (stop < position.value) mark.copy(alpha = .65f) else p.muted.copy(alpha = .45f),
                    4.dp.toPx(), Offset(inset + stop * step, y))
            }
            drawCircle(mark, 12.dp.toPx(), Offset(x, y))
        }
    }
}
