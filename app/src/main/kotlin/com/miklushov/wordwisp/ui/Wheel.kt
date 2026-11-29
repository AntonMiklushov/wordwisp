package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Trace
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
internal fun PlayArea(
    incomingLetters: String, side: Dp, width: Dp, wordHeight: Dp, controlsBelow: Boolean,
    bonus: Int, p: Palette, feedback: (Beat, Int) -> Unit,
    modifier: Modifier, onHint: (() -> Unit)?, onBonus: () -> Unit,
    submit: (String, List<Offset>, (Trace) -> Unit) -> Unit,
) {
    var letters by rememberSaveable { mutableStateOf(incomingLetters) }
    var order by rememberSaveable { mutableStateOf(ArrayList(letters.indices.toList())) }
    var from by remember { mutableStateOf(order) }
    var shuffling by remember { mutableStateOf(false) }
    val shuffle = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val tapMode = LocalGameSettings.current.tapMode
    val currentTapMode by rememberUpdatedState(tapMode)
    val currentSubmit by rememberUpdatedState(submit)
    val currentFeedback by rememberUpdatedState(feedback)
    val pitches = letters.length
    val step = 2 * PI / pitches.coerceAtLeast(1)
    val wheelSize = with(LocalDensity.current) { side.toPx() }
    val unit = wheelSize / 300f
    val shuffleSize = if (side < 230.dp) 48.dp else 52.dp
    val target = with(LocalDensity.current) { 48.dp.toPx() }
    val shuffleClearance = with(LocalDensity.current) { ((48.dp + shuffleSize) * .707107f + 2.dp).toPx() }
    val ring = minOf(wheelSize / 2 - target / 2, maxOf(96 * unit, shuffleClearance)).coerceAtLeast(0f)
    val hit = minOf(maxOf(44 * unit, target / 2), (ring * sin(PI / pitches.coerceAtLeast(2))).toFloat())
    val center = Offset(wheelSize / 2, wheelSize / 2)
    fun position(slot: Float) = center + radial(ring, -PI / 2 + slot * step)
    val centers = remember(wheelSize, ring, pitches) { letters.indices.map { position(it.toFloat()) } }
    val currentCenters by rememberUpdatedState(centers)
    val currentHit by rememberUpdatedState(hit)
    var wheelOrigin by remember { mutableStateOf(Offset.Zero) }

    fun hitAt(point: Offset) = currentCenters.indexOfFirst { (it - point).getDistance() <= currentHit }
        .takeIf { it >= 0 }

    var selection by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var released by remember { mutableStateOf(emptyList<Int>()) }
    var result by remember { mutableStateOf<String?>(null) }
    val collapse = remember { Animatable(0f) }
    val dismiss = remember { Animatable(1f) }
    val bonusBump = remember { Animatable(1f) }
    SideEffect {
        // Keep the displayed slots until the current drag or tap draft has been submitted.
        if (letters != incomingLetters && finger == null && selection.isEmpty() && !shuffling) {
            letters = incomingLetters
            order = ArrayList(letters.indices.toList())
            released = emptyList()
        }
    }

    fun deselect() {
        selection = selection.dropLast(1)
        currentFeedback(Beat.Back, selection.lastIndex.coerceAtLeast(0))
    }
    fun select(slot: Int, tap: Boolean = false) {
        val previous = if (tap) selection.lastOrNull() else selection.getOrNull(selection.lastIndex - 1)
        if (slot == previous) deselect()
        else if (slot !in selection) {
            selection = selection + slot
            currentFeedback(Beat.Select, selection.lastIndex)
        }
    }
    val traceSlot: (Int) -> Unit = { select(it) }
    fun finish(submitWord: Boolean) {
        val traced = selection.joinToString("") { letters[order[it]].toString() }
        released = selection
        selection = emptyList()
        finger = null
        if (traced.isNotEmpty() && submitWord) {
            currentSubmit(traced, released.map { currentCenters[it] + wheelOrigin }) { verdict ->
                result = traced.takeIf { verdict == Trace.None && selection.isEmpty() }
            }
        }
    }
    LaunchedEffect(released) {
        if (released.isNotEmpty()) {
            collapse.snapTo(1f)
            collapse.animateTo(0f, tween(175))
            released = emptyList()
        }
    }
    LaunchedEffect(result) {
        if (result != null) {
            dismiss.snapTo(1f)
            dismiss.animateTo(0f, tween(250))
            result = null
        }
    }
    var previousBonus by remember { mutableIntStateOf(bonus) }
    LaunchedEffect(bonus) {
        if (bonus > previousBonus) {
            previousBonus = bonus
            bonusBump.snapTo(.77f)
            bonusBump.animateTo(1f, spring(.46f, 435f))
        }
    }

    Column(modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(wordHeight), contentAlignment = Alignment.Center) {
            val tracing = selection.isNotEmpty()
            val word = if (tracing) selection.joinToString("") { letters[order[it]].toString() } else result.orEmpty()
            val shown by animateFloatAsState(if (word.isEmpty()) .8f else 1f, spring(.6f, 520f))
            if (word.isNotEmpty() || tapMode) {
                val canSubmit = tracing && finger == null
                Box(Modifier
                    .then(if (tapMode) Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("submit")
                        .clickable(enabled = canSubmit, role = Role.Button, onClickLabel = "Submit word") { finish(true) }
                    else if (canSubmit) Modifier.clickable(role = Role.Button, onClickLabel = "Submit word") { finish(true) }
                    else Modifier)
                    .graphicsLayer {
                        scaleX = shown
                        scaleY = shown
                        alpha = if (tracing || word.isEmpty()) 1f else dismiss.value
                        if (!tracing) translationX = (sin(dismiss.value * PI * 6) * dismiss.value * 8.dp.toPx()).toFloat()
                    }.background(p.accent, CircleShape)
                    .padding(horizontal = 18.dp, vertical = if (wordHeight < 44.dp) 2.dp else 5.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }) {
                    Label(word.ifEmpty { "Submit" }, 24, p.onAccent, spaced = true)
                }
            }
        }

        val controlsWidth = minOf(width, maxOf(side + 28.dp, if (controlsBelow) 104.dp else cornerControlsWidth(side)))
        val controlsHeight = if (controlsBelow) controlsRowHeight else 0.dp
        Box(Modifier.size(controlsWidth, side + controlsHeight)) {
            val changeOrder: () -> Unit = {
                if (!shuffling && finger == null && order.map { letters[it] }.distinct().size > 1) {
                    val next = order.shuffled().toMutableList()
                    if (next.map { letters[it] } == order.map { letters[it] }) {
                        val i = next.indexOfFirst { letters[it] != letters[next[0]] }
                        java.util.Collections.swap(next, 0, i)
                    }
                    selection = emptyList()
                    released = emptyList()
                    result = null
                    shuffling = true
                    from = order
                    scope.launch {
                        shuffle.snapTo(0f)
                        order = ArrayList(next)
                        launch {
                            repeat(pitches) {
                                currentFeedback(Beat.Shuffle, 0)
                                delay(35)
                            }
                        }
                        shuffle.animateTo(1f, spring(.8f, 225f))
                        shuffling = false
                    }
                }
            }
            Box(Modifier.align(Alignment.TopCenter).size(side).testTag("wheel").semantics {
                contentDescription = "Letter wheel"
                customActions = listOf(
                    CustomAccessibilityAction("Submit word") {
                        if (selection.isEmpty()) false else { finish(true); true }
                    },
                    CustomAccessibilityAction("Undo last letter") {
                        if (selection.isEmpty()) false else {
                            deselect()
                            true
                        }
                    },
                )
            }.onGloballyPositioned { wheelOrigin = it.positionInWindow() }.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (shuffling) return@awaitEachGesture
                    val first = hitAt(down.position) ?: return@awaitEachGesture
                    result = null
                    released = emptyList()
                    finger = down.position
                    var dragging = !currentTapMode
                    if (dragging) {
                        selection = emptyList()
                        select(first)
                    }
                    down.consume()
                    var previousCenters = currentCenters
                    var previousOrigin = wheelOrigin
                    try {
                        while (true) {
                            val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (point.isConsumed) break
                            val current = point.position
                            val points = currentCenters
                            val origin = wheelOrigin
                            val slop = viewConfiguration.touchSlop
                            if (!dragging && ((current - down.position).getDistance() > slop ||
                                    point.historical.any { (it.position - down.position).getDistance() > slop })) {
                                dragging = true
                                selection = emptyList()
                                select(first)
                            }
                            if (dragging) {
                                if (points !== previousCenters || origin != previousOrigin) {
                                    // Avoid sweeping newly placed letters from a pre-resize finger position.
                                    if (current != point.previousPosition) hitAt(current)?.let(traceSlot)
                                } else {
                                    var from = point.previousPosition
                                    for (sample in point.historical) {
                                        sweep(from, sample.position, points, currentHit, traceSlot)
                                        from = sample.position
                                    }
                                    sweep(from, current, points, currentHit, traceSlot)
                                }
                            }
                            previousCenters = points
                            previousOrigin = origin
                            finger = current
                            point.consume()
                            if (!point.pressed) {
                                if (dragging) {
                                    val radius = size.width / 2f
                                    finish(selection.size >= 2 || (current - Offset(radius, radius)).getDistance() <= radius)
                                } else {
                                    finger = null
                                    select(first, tap = true)
                                }
                                break
                            }
                        }
                    } finally {
                        if (finger != null) {
                            if (dragging) selection = emptyList()
                            finger = null
                        }
                    }
                }
            }) {
                val discs = centers.indices.map { slot ->
                    animateFloatAsState(if (slot in selection) 1f else .72f, spring(.54f, 485f))
                }
                val spreads = centers.indices.map { slot ->
                    animateFloatAsState(if (selection.indexOf(slot) > 0) .5f else .08f, spring(.48f, 410f))
                }
                val blob = finger?.let { animateOffsetAsState(it, spring(.84f, 790f)) }
                val path = remember { Path() }
                Canvas(Modifier.matchParentSize().clipToBounds()) {
                    drawCircle(p.surface, 146 * unit)
                    path.rewind()
                    val active = selection.isNotEmpty()
                    val slots = if (active) selection else released
                    val disc = 31 * unit
                    val fading = collapse.value
                    var previous = Offset.Zero
                    var previousRadius = 0f
                    for (i in slots.indices) {
                        val slot = slots[i]
                        val center = centers[slot]
                        val radius = disc * if (active) discs[slot].value else fading
                        path.circlePath(center, radius)
                        if (i > 0) path.bridgePath(previous, previousRadius, center, radius,
                            if (active) spreads[slot].value else .5f * fading)
                        previous = center
                        previousRadius = radius
                    }
                    if (active && blob != null && unit > 0f) path.tailShape(previous, previousRadius, blob.value, unit)
                    drawPath(path, p.accent)
                }

                order.forEachIndexed { slot, id -> key(id) {
                    val on = slot in selection
                    val glyph = if (on) p.onAccent else p.ink
                    Label(letters[id].toString(), wheelGlyphSize(side), glyph,
                        Modifier.offset {
                            val pos = if (shuffling) {
                                val old = from.indexOf(id)
                                var distance = slot - old
                                if (distance > pitches / 2f) distance -= pitches
                                if (distance < -pitches / 2f) distance += pitches
                                position(old + distance * shuffle.value)
                            } else centers[slot]
                            IntOffset((pos.x - target / 2).roundToInt(), (pos.y - target / 2).roundToInt())
                        }.size(48.dp).testTag("letter:$slot").semantics {
                            selected = on
                            role = Role.Button
                            onClick {
                                if (shuffling || finger != null) false else {
                                    result = null
                                    select(slot, tap = true)
                                    true
                                }
                            }
                        }.wrapContentSize(Alignment.Center), fixed = true)
                } }
            }
            Control("Shuffle", p, Modifier.align(Alignment.TopCenter)
                .offset(y = (side - shuffleSize) / 2).size(shuffleSize), changeOrder)
            Box(Modifier.align(Alignment.BottomStart)) {
                Control("Bonus words", p, Modifier.size(52.dp), onBonus)
                Box(Modifier.align(Alignment.TopStart).offset(y = (-4).dp)
                    .graphicsLayer { scaleX = bonusBump.value; scaleY = bonusBump.value }
                    .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                    .background(p.accent, CircleShape).padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center) { Label(bonus.toString(), 12, p.onAccent, bold = true) }
            }
            if (onHint != null) Control("Hint", p, Modifier.align(Alignment.BottomEnd).size(52.dp), onHint)
        }
    }
}

private inline fun sweep(from: Offset, to: Offset, centers: List<Offset>, hit: Float, select: (Int) -> Unit) {
    if (from == to) return
    val delta = to - from
    val length = delta.getDistanceSquared()
    centers.mapIndexedNotNull { slot, center ->
        val start = from - center
        val distance = start.getDistanceSquared() - hit * hit
        val projection = start.x * delta.x + start.y * delta.y
        val discriminant = projection * projection - length * distance
        if (distance <= 0 || discriminant < 0) null else {
            val t = (-projection - sqrt(discriminant)) / length
            if (t in 0f..1f) t to slot else null
        }
    }.sortedBy { it.first }.forEach { select(it.second) }
}

internal fun wheelGlyphSize(side: Dp) = (side.value * (34f / 300)).roundToInt().coerceIn(1, 36)

internal val controlsRowHeight = 60.dp

internal fun cornerControlsWidth(wheel: Dp): Dp {
    // Clear the disc at the inner corner of each control, including the bonus badge overhang.
    val edge = 56f
    return (2 * (edge + sqrt(edge * (wheel.value - edge).coerceAtLeast(0f))) + 2).dp
}

private fun radial(r: Float, a: Double) = Offset(r * cos(a).toFloat(), r * sin(a).toFloat())

private fun Path.circlePath(c: Offset, r: Float) {
    if (r > 0f) asAndroidPath().addCircle(c.x, c.y, r, android.graphics.Path.Direction.CCW)
}

private fun Path.tailShape(last: Offset, radius: Float, blob: Offset, unit: Float) {
    val d = (blob - last).getDistance()
    val r = maxOf(9f, 17f - d / unit / 28) * unit
    if (d < radius - r * .5f) return
    val spread = (.6f - (d - radius) / unit / 220).coerceIn(.1f, .55f)
    bridgePath(last, radius, blob, r, spread)
    circlePath(blob, r)
}

// Two cubic curves tangent to the disc edges, using Sato's metaball construction.
private fun Path.bridgePath(c1: Offset, r1: Float, c2: Offset, r2: Float, v: Float) {
    val delta = c2 - c1
    val d = delta.getDistance()
    if (d <= abs(r1 - r2) || r1 < .5f || r2 < .5f) return
    fun angle(x: Float) = acos(x.toDouble().coerceIn(-1.0, 1.0))
    val u1 = if (d < r1 + r2) angle((r1*r1 + d*d - r2*r2) / (2*r1*d)) else 0.0
    val u2 = if (d < r1 + r2) angle((r2*r2 + d*d - r1*r1) / (2*r2*d)) else 0.0
    val ab = atan2(delta.y.toDouble(), delta.x.toDouble())
    val spread = angle((r1 - r2) / d)
    val a1 = ab + u1 + (spread - u1) * v
    val a2 = ab - u1 - (spread - u1) * v
    val a3 = ab + PI - u2 - (PI - u2 - spread) * v
    val a4 = ab - PI + u2 + (PI - u2 - spread) * v
    val p1 = c1 + radial(r1, a1)
    val p2 = c1 + radial(r1, a2)
    val p3 = c2 + radial(r2, a3)
    val p4 = c2 + radial(r2, a4)
    val k = minOf(v * 2.4f, (p1 - p3).getDistance() / (r1 + r2)) * minOf(1f, d * 2 / (r1 + r2))
    val h1 = p1 + radial(r1 * k, a1 - PI / 2)
    val h2 = p2 + radial(r1 * k, a2 + PI / 2)
    val h3 = p3 + radial(r2 * k, a3 + PI / 2)
    val h4 = p4 + radial(r2 * k, a4 - PI / 2)
    moveTo(p1.x, p1.y)
    cubicTo(h1.x, h1.y, h3.x, h3.y, p3.x, p3.y)
    lineTo(p4.x, p4.y)
    cubicTo(h4.x, h4.y, h2.x, h2.y, p2.x, p2.y)
    close()
}
