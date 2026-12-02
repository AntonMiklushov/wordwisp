package com.miklushov.wordwisp.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.zIndex
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.Trace
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

@Composable
internal fun PlayArea(
    incomingLetters: String, side: Dp, width: Dp, wordHeight: Dp, controlsBelow: Boolean,
    bonus: Int, p: Palette, feedback: (Beat, Int) -> Unit,
    modifier: Modifier, onHint: (() -> Unit)?, onBonus: () -> Unit, acceptsInput: () -> Boolean = { true },
    demoWord: String? = null, submit: (String, List<WheelDeparture>, (Trace) -> Unit) -> Unit,
) {
    var letters by rememberSaveable { mutableStateOf(incomingLetters) }
    var order by rememberSaveable { mutableStateOf(ArrayList(letters.indices.toList())) }
    var shuffling by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val tapMode = LocalGameSettings.current.tapMode
    val currentTapMode by rememberUpdatedState(tapMode)
    val currentSubmit by rememberUpdatedState(submit)
    val currentFeedback by rememberUpdatedState(feedback)
    val inputEnabled = acceptsInput()
    val currentAcceptsInput by rememberUpdatedState(acceptsInput)
    val pitches = letters.length
    val density = LocalDensity.current
    fun Dp.px() = with(density) { toPx() }
    val wheelSize = side.px()
    val unit = wheelSize / 300f
    val shuffleSize = if (side < 230.dp) 48.dp else 52.dp
    val target = 48.dp.px()
    val shuffleClearance = ((48.dp + shuffleSize) * .707107f + 2.dp).px()
    val ring = minOf(wheelSize / 2 - target / 2, maxOf(96 * unit, shuffleClearance)).coerceAtLeast(0f)
    val spacing = (2 * ring * sin(PI / pitches.coerceAtLeast(2))).toFloat()
    val touchRadius = minOf(maxOf(44 * unit, target / 2), spacing / 2)
    val sampleHit by rememberUpdatedState(touchRadius)
    val dragHit by rememberUpdatedState(wheelDiscRadius(start = false) * unit)
    val startDragHit by rememberUpdatedState(wheelDiscRadius(start = true) * unit)
    val capExposure by rememberUpdatedState((wheelDiscRadius(start = true) - fingerCapRadius) * unit)
    val center = Offset(wheelSize / 2, wheelSize / 2)
    fun position(turn: Float) = center + radial(ring, 2 * PI * turn - PI / 2)
    val centers = remember(wheelSize, ring, pitches) { letters.indices.map { position(it.toFloat() / pitches) } }
    val currentCenters by rememberUpdatedState(centers)
    val currentPosition by rememberUpdatedState(::position)
    var wheelOrigin by remember { mutableStateOf(Offset.Zero) }

    var selection by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    val touching by remember { derivedStateOf { finger != null } }
    val cap = remember { FingerCap() }
    val fullTube by remember { derivedStateOf { touching && selection.size > 1 } }
    val trails = remember {
        mutableStateMapOf<Trail, TrailLink>().apply {
            selection.indices.forEach { put(Trail(letters, selection.take(it + 1)), TrailLink(centers)) }
        }
    }
    val retaken = remember { mutableStateListOf<Pair<Trail, TrailLink>>() }
    var releasedTail by remember { mutableStateOf<ReleasedTail?>(null) }
    var glyphs by remember { mutableStateOf(letters.mapIndexed { id, letter ->
        WheelGlyph(letter, order.indexOf(id).toFloat() / pitches, 1f)
    }) }
    val drawnCenters by remember {
        derivedStateOf {
            val settled = currentCenters.takeIf { it.size == order.size }
            order.mapIndexed { slot, id ->
                val turn = glyphs[id].turn.value
                val delta = turn - slot.toFloat() / order.size
                if (settled != null && abs(delta - round(delta)) < .0001f) settled[slot] else currentPosition(turn)
            }
        }
    }
    val departing = remember { mutableStateListOf<WheelGlyph>() }
    fun visibleGlyph(slot: Int) = glyphs[order[slot]].scale.value > 0f
    fun hitAt(point: Offset, slots: List<Int>, radiusFor: (Int) -> Float = { sampleHit }): Int? {
        if (departing.any { glyph ->
            val radius = sampleHit * abs(glyph.scale.value)
            radius > 0f && (currentPosition(glyph.turn.value) - point).getDistanceSquared() <= radius * radius
        }) return null
        val positions = drawnCenters
        val slot = slots.minByOrNull { (positions[it] - point).getDistanceSquared() } ?: return null
        val radius = radiusFor(slot)
        return slot.takeIf { (positions[it] - point).getDistanceSquared() <= radius * radius }
    }
    var dismissed by remember { mutableStateOf<DismissedTrace?>(null) }
    val bonusFlights = remember { mutableStateListOf<BonusFlight>() }
    val bonusBump = remember { Animatable(1f) }
    val activeTrail = Trail(letters, selection)
    SideEffect {
        if (!inputEnabled) selection = emptyList()
        // Keep the displayed slots until the current drag or tap draft has been submitted.
        if (letters != incomingLetters && finger == null && selection.isEmpty() && !shuffling) {
            val remaining = order.map(glyphs::get).toMutableList()
            glyphs = incomingLetters.mapIndexed { slot, letter ->
                val turn = slot.toFloat() / incomingLetters.length
                val old = remaining.indexOfFirst { it.letter == letter }
                if (old >= 0) remaining.removeAt(old).also { glyph ->
                    scope.launch { glyph.glideTo(turn, wheelSpring) }
                } else WheelGlyph(letter, turn, 0f).also { glyph ->
                    scope.launch { glyph.scale.animateTo(1f, wheelSpring) }
                }
            }
            departing.addAll(remaining)
            for (glyph in remaining) scope.launch {
                glyph.scale.animateTo(0f, wheelSpring)
                departing.remove(glyph)
            }
            letters = incomingLetters
            order = ArrayList(letters.indices.toList())
        }
    }

    fun deselect() {
        selection = selection.dropLast(1)
        currentFeedback(Beat.Back, selection.lastIndex.coerceAtLeast(0))
    }
    fun select(slot: Int, tap: Boolean = false) {
        if (!currentAcceptsInput()) return
        val previous = if (tap) selection.lastOrNull() else selection.getOrNull(selection.lastIndex - 1)
        if (slot == previous) deselect()
        else if (slot !in selection) {
            val slots = selection + slot
            val trail = Trail(letters, slots)
            val link = TrailLink(currentCenters)
            trails.put(trail, link)?.let { retaken.add(trail to it) }
            link.growing = scope.launch { link.reach.animateTo(1f, takeGrowth) }
            selection = slots
            currentFeedback(Beat.Select, selection.lastIndex)
        }
    }
    fun withSelection(action: () -> Unit): Boolean {
        if (!currentAcceptsInput() || selection.isEmpty()) return false
        action()
        return true
    }
    fun startTrace(slot: Int) {
        cap.point = Offset.Unspecified
        cap.entrance = null
        cap.glide = null
        cap.clipped = false
        selection = emptyList()
        select(slot)
    }
    fun selectedWord() = selection.joinToString("") { letters[order[it]].toString() }
    fun finish(submitWord: Boolean) {
        val traced = if (currentAcceptsInput()) selectedWord() else ""
        val slots = selection
        releasedTail = if (finger != null && slots.isNotEmpty() && cap.point != Offset.Unspecified)
            ReleasedTail(Trail(letters, slots), cap.point - cap.offset, cap.growth) else null
        selection = emptyList()
        finger = null
        if (traced.isNotEmpty()) {
            if (submitWord) {
                val word = DismissedTrace(traced)
                dismissed = word
                val starts = slots.mapIndexed { i, slot ->
                    val trail = Trail(letters, slots.take(i + 1))
                    val link = trails[trail]
                    WheelDeparture(drawnCenters[slot] + wheelOrigin, slot) {
                        if (link != null && trails[trail] === link) 2 * link.radiusAtSlot else 0f
                    }
                }
                currentSubmit(traced, starts) { verdict ->
                    word.shake = verdict == Trace.None
                    if (currentTapMode && !word.shake && dismissed === word) dismissed = null
                    if (verdict == Trace.Bonus || verdict == Trace.Hidden) bonusFlights.add(BonusFlight(traced, starts))
                }
            } else currentFeedback(Beat.Back, 0)
        }
    }
    val dismissedTrace = dismissed
    val shake = dismissedTrace?.shake == true
    val dismiss = eventMotion(dismissedTrace, 1f, 0f, tween(if (shake) 250 else 150), initial = 1f) {
        if (dismissed === dismissedTrace) dismissed = null
    }

    Column(modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(wordHeight).zIndex(1f), contentAlignment = Alignment.Center) {
            val tracing = selection.isNotEmpty()
            val word = if (tracing) selectedWord() else dismissedTrace?.word.orEmpty()
            val shown by animateFloatAsState(if (word.isEmpty()) .8f else 1f, spring(.6f, 520f))
            if (word.isNotEmpty() || tapMode) {
                val canSubmit = inputEnabled && tracing && !touching
                var wordModifier = if (tapMode) Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("submit") else Modifier
                if (tapMode || canSubmit) wordModifier = wordModifier.clickable(
                    enabled = canSubmit, role = Role.Button, onClickLabel = stringResource(R.string.submit_word)) { finish(true) }
                Label(word.ifEmpty { stringResource(R.string.submit) }, 24, p.onAccent, wordModifier.graphicsLayer {
                    uniformScale(shown)
                    alpha = if (tracing || word.isEmpty()) 1f else dismiss.value
                    if (!tracing && shake) translationX = (sin(dismiss.value * PI * 6) * dismiss.value * 8.dp.toPx()).toFloat()
                }.background(p.accent, CircleShape)
                    .padding(horizontal = 18.dp, vertical = if (wordHeight < 44.dp) 2.dp else 5.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }.wrapContentSize(), spaced = true,
                    autoSize = remember { TextAutoSize.StepBased(1.sp, 24.sp) })
            }
        }

        val controlsWidth = minOf(width, maxOf(side + 28.dp, if (controlsBelow) 104.dp else cornerControlsWidth(side)))
        val controlsHeight = if (controlsBelow) controlsRowHeight else 0.dp
        var controlsOrigin by remember { mutableStateOf(Offset.Zero) }
        var badgeCenter by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.size(controlsWidth, side + controlsHeight)
            .onGloballyPositioned { controlsOrigin = it.positionInWindow() }) {
            val chain = (retaken + trails.toList()).sortedBy { it.first.slots.size }
            for ((trail, link) in chain) key(link) {
                val active = trails[trail] === link && trail.letters == letters &&
                    selection.take(trail.slots.size) == trail.slots
                LaunchedEffect(active) {
                    if (active) {
                        if (link.growing == null) link.reach.animateTo(1f, takeGrowth)
                    } else {
                        link.growing?.cancel()
                        link.retractFrom = link.reach.value
                        link.reach.animateTo(0f, retractSpring)
                        if (trails[trail] === link) trails.remove(trail)
                        else retaken.remove(trail to link)
                    }
                }
            }
            val release = releasedTail
            if (release != null) LaunchedEffect(release) {
                release.reach.animateTo(0f, retractSpring)
                if (releasedTail == release) releasedTail = null
            }
            val demo = if (demoWord != null) eventMotion(demoWord, 0f, 2f,
                tween(2800, delayMillis = 360, easing = LinearEasing), initial = 0f) else null
            val path = remember { Path() }
            val rounded = remember { android.graphics.Path() }
            val rim = remember { android.graphics.Path() }
            val rounding = remember { android.graphics.Paint() }
            Canvas(Modifier.matchParentSize()) {
                val offset = wheelOrigin - controlsOrigin
                drawCircle(p.surface, 146 * unit, center + offset)
                path.rewind()
                val discs = mutableMapOf<Trail, Pair<Offset, Float>>()
                val segments = chain.map { (trail, link) ->
                    val reach = link.reach.value.coerceIn(0f, 1f)
                    val slots = trail.slots
                    val positions = if (trail.letters == letters) drawnCenters else link.centers
                    val target = positions[slots.last()]
                    val previous = discs[trail.parent]
                    val at = if (previous != null && link.retractFrom > 0f) {
                        // Pull back from the letter even if the disc was still growing at release.
                        val amount = (reach / link.retractFrom).coerceAtMost(1f)
                        previous.first + (target - positions[slots[slots.lastIndex - 1]]) * amount
                    } else target
                    val first = slots.size == 1
                    val radius = wheelDiscRadius(start = first) * unit * reach
                    link.radiusAtSlot = if (at == target) radius else 0f
                    val disc = at to radius
                    discs[trail] = disc
                    previous to disc
                }
                val touch = finger?.takeIf { activeTrail.slots.isNotEmpty() }
                val retracting = releasedTail
                var tailTrail = if (touch != null) activeTrail else retracting?.trail
                while (tailTrail != null && tailTrail !in discs) tailTrail = tailTrail.parent
                val previousCap = cap.point
                val previousTouch = cap.touch
                cap.point = Offset.Unspecified
                cap.touch = touch
                val blob = touch ?: retracting?.point
                val reach = if (touch != null) 1f else retracting?.reach?.value?.coerceIn(0f, 1f) ?: 0f
                var tail: Pair<Offset, Float>? = null
                if (tailTrail != null && blob != null && reach > 0f && unit > 0f) discs[tailTrail]?.let { tip ->
                    val used = generateSequence(tailTrail.parent) { it.parent }.mapNotNull(discs::get).toList()
                    if (touch != null && (blob - tip.first).getDistanceSquared() <= 2f * unit * unit &&
                        tailTrail.slots.size == 1) return@let
                    val toFinger = blob - tip.first
                    val distance = toFinger.getDistance()
                    var growth = if (touch != null) cap.entrance?.value ?: 0f else retracting?.growth ?: 0f
                    // Finish the entrance inside the incoming tube when it has swallowed the cap.
                    if (fullTube && growth < 1f && distance <= fingerCapRadius * unit * (1f - growth)) {
                        cap.entrance = Animatable(1f)
                        growth = 1f
                    }
                    val tailUnit = unit * reach * growth
                    if (tailUnit <= 0f) return@let
                    val entering = growth < .8f
                    // The entering cap grows at the rim even when the finger is already well beyond it.
                    val emerging = if (touch != null && distance > 0f) {
                        val radialDistance = when {
                            distance < tip.second -> tip.second + (distance - tip.second) * growth
                            entering -> minOf(distance, tip.second + 2f * fingerCapRadius * tailUnit)
                            else -> distance
                        }
                        tip.first + toFinger * (radialDistance / distance)
                    } else blob
                    val (projected, radius) = tailEnd(tip.first, emerging, reach, used, tailUnit)
                    if (touch != null) {
                        val clipped = projected != emerging
                        // The ray can switch sides as the finger clears an earlier disc.
                        if (clipped != cap.clipped && previousCap != Offset.Unspecified &&
                            (previousCap - projected).getDistanceSquared() > radius * radius
                        ) {
                            val glide = Animatable(previousCap - projected, Offset.VectorConverter)
                            cap.glide = glide
                            scope.launch { glide.animateTo(Offset.Zero, tween(280, easing = EaseInOutQuint)) }
                        }
                        cap.clipped = clipped
                    }
                    var end = projected + cap.offset * reach
                    val desired = end - tip.first
                    if (desired.x * toFinger.x + desired.y * toFinger.y <= 0f) return@let
                    if (touch != null && previousTouch != null && previousCap != Offset.Unspecified && !entering) {
                        val travel = end - previousCap
                        // Leave room for subpixel rounding when the cap catches up.
                        val limit = (touch - previousTouch).getDistance() + .95f * fingerCapRadius * unit
                        val step = travel.getDistance()
                        if (step > limit) end = previousCap + travel * (limit / step)
                    }
                    if ((end - tip.first).getDistance() + radius > tip.second) {
                        tail = end to radius
                        if (touch != null) {
                            cap.point = end
                            cap.growth = growth
                        }
                    }
                }
                // During a drag the tube keeps its width as the next disc grows inside it.
                val tube = tail?.second ?: fingerCapRadius * unit * (if (fullTube) cap.entrance?.value ?: 1f else 1f)
                for ((previous, disc) in segments) {
                    val (at, radius) = disc
                    path.circlePath(at, radius)
                    if (previous != null) {
                        val width = if (fullTube) tube else minOf(tube, previous.second, radius)
                        path.bridgePath(previous.first, previous.second, at, radius, width, fullTube)
                    }
                }
                tail?.let { (end, radius) ->
                    val (at, discRadius) = discs.getValue(checkNotNull(tailTrail))
                    path.tailShape(at, discRadius, end, radius, fullTube)
                }
                if (segments.size > 2 || (segments.size > 1 && tail != null)) {
                    val largestDisc = segments.maxOf { it.second.second }
                    val fillet = (largestDisc / 3f).coerceIn(2.5f * unit, 6f * unit)
                    path.joinPath(rounded, rim, rounding, fillet)
                }
                translate(offset.x, offset.y) {
                    drawPath(path, p.accent)
                    val time = demo?.value ?: 0f
                    if (time > 0f && time < 2f && selection.isEmpty() && !touching && !shuffling) {
                        val points = checkNotNull(demoWord).map { letter ->
                            drawnCenters[order.indexOf(letters.indexOf(letter))]
                        }
                        drawTutorialTrace(points, time % 1f, p.strong, tapMode)
                    }
                }
            }

            // Keep each departing disc behind its wheel glyph until it clears it.
            for (flight in bonusFlights) key(flight) {
                LaunchedEffect(flight) {
                    flight.elapsed.animateTo(flight.duration.toFloat(), tween(flight.duration, easing = LinearEasing))
                    bonusFlights.remove(flight)
                    scope.launch {
                        bonusBump.animateTo(.84f, tween(85))
                        bonusBump.animateTo(1f, spring(.46f, 435f))
                    }
                }
                flight.word.forEachIndexed { i, letter ->
                    val from = flight.starts[i].center
                    val rise = 12.dp.px()
                    val glyphPx = wheelGlyphSize(side).dp.px()
                    val clearance = maxOf((flight.diameters[i] + glyphPx) / 2, sqrt(2f) * glyphPx)
                    fun progress() = motionFraction(flight.elapsed.value, i * 24, 300)
                    fun displacement(t: Float) = (badgeCenter - from) * t - Offset(0f, sin(t * PI).toFloat() * rise)
                    val clearOfGlyph by remember(clearance, rise) {
                        derivedStateOf { displacement(progress()).getDistanceSquared() >= clearance * clearance }
                    }
                    FlyingDisc(letter.toString(), side, flight.diameters[i], p, 22.dp, 9,
                        Modifier.align(AbsoluteAlignment.TopLeft).zIndex(if (clearOfGlyph) 1f else 0f),
                        badge = true, glyphVisible = { clearOfGlyph }, fraction = ::progress) { t ->
                        from + displacement(t) - controlsOrigin
                    }
                }
            }

            fun changeOrder() {
                if (!currentAcceptsInput() || shuffling || finger != null || letters.all { it == letters.first() }) return
                val next = ArrayList(order.shuffled())
                if (next.indices.all { letters[next[it]] == letters[order[it]] })
                    java.util.Collections.swap(next, 0, next.indexOfFirst { letters[it] != letters[next[0]] })
                selection = emptyList()
                dismissed = null
                shuffling = true
                order = next
                scope.launch {
                    launch shuffleTicks@{
                        repeat(pitches) {
                            if (!currentAcceptsInput()) return@shuffleTicks
                            currentFeedback(Beat.Shuffle, 0)
                            delay(35)
                        }
                    }
                    coroutineScope {
                        next.forEachIndexed { slot, id ->
                            launch { glyphs[id].glideTo(slot.toFloat() / pitches, spring(.8f, 225f)) }
                        }
                    }
                    shuffling = false
                }
            }
            val wheelDescription = stringResource(R.string.letter_wheel)
            val submitLabel = stringResource(R.string.submit_word)
            val undoLabel = stringResource(R.string.undo_letter)
            Box(Modifier.align(Alignment.TopCenter).size(side).testTag("wheel").semantics {
                contentDescription = wheelDescription
                if (!inputEnabled) disabled() else customActions = listOf(
                    CustomAccessibilityAction(submitLabel) { withSelection { finish(true) } },
                    CustomAccessibilityAction(undoLabel) { withSelection(::deselect) },
                )
            }.onGloballyPositioned { wheelOrigin = it.positionInWindow() }.pointerInput(inputEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentAcceptsInput() || shuffling) return@awaitEachGesture
                    // Letters appearing during this drag should not intercept it.
                    val visibleSlots = order.indices.reversed().filter(::visibleGlyph)
                    val first = hitAt(down.position, visibleSlots) ?: return@awaitEachGesture
                    fun dragRadius(slot: Int) = if (slot == first) startDragHit else dragHit
                    fun dragHitAt(point: Offset, allowance: Float = 1.3f) =
                        hitAt(point, visibleSlots) { allowance * dragRadius(it) }
                    fun growCap(point: Offset) {
                        if (cap.entrance != null ||
                            (drawnCenters[first] - point).getDistanceSquared() <= capExposure * capExposure) return
                        val entrance = Animatable(.04f)
                        cap.entrance = entrance
                        scope.launch { entrance.animateTo(1f, capGrowth) }
                    }
                    dismissed = null
                    finger = down.position
                    var dragging = !currentTapMode
                    if (dragging) {
                        startTrace(first)
                        growCap(down.position)
                    }
                    var previousCenters = currentCenters
                    var previousOrigin = wheelOrigin
                    var dwell: Job? = null
                    var dwellPoint = down.position
                    var dwellSlot = first
                    val slop = viewConfiguration.touchSlop
                    fun Offset.beyondSlop() = (this - down.position).getDistance() > slop
                    try {
                        val up = trackPointer(down) { point ->
                            val centers = currentCenters
                            val origin = wheelOrigin
                            var lastSample = point.previousPosition
                            if (!dragging && (point.position.beyondSlop() || point.historical.any { it.position.beyondSlop() })) {
                                dragging = true
                                startTrace(first)
                            }
                            if (dragging && (centers !== previousCenters || origin != previousOrigin)) {
                                // Avoid sweeping from a pre-resize finger position.
                                dwell?.cancel()
                                if (point.position != point.previousPosition)
                                    hitAt(point.position, visibleSlots)?.let {
                                        if ((drawnCenters[it] - point.position).getDistance() <= dragRadius(it)) select(it)
                                    }
                            } else if (dragging) {
                                val positions = drawnCenters
                                point.segments { from, to ->
                                    val move = to - from
                                    sweep(from, to, positions, ::dragRadius) { if (it in visibleSlots) select(it) }
                                    if (move != Offset.Zero) {
                                        lastSample = from
                                        dragHitAt(to, 1f)?.let { slot ->
                                            val toward = positions[slot] - to
                                            val ahead = move.x * toward.x + move.y * toward.y
                                            val across = abs(move.x * toward.y - move.y * toward.x)
                                            if (ahead > across) select(slot)
                                        }
                                    }
                                }
                            }
                            val slot = if (dragging) dragHitAt(point.position) else null
                            val movingAway = slot?.let {
                                val at = drawnCenters[it]
                                (at - point.position).getDistance() > (at - lastSample).getDistance() + slop / 16
                            } == true
                            if (!point.pressed && slot != null && !movingAway &&
                                (point.position != lastSample || (dwell?.isActive == true && slot == dwellSlot))
                            ) select(slot)
                            if (slot == null || !point.pressed || movingAway || slot == selection.lastOrNull()) {
                                dwell?.cancel()
                                dwell = null
                            } else if (dwell?.isActive != true || slot != dwellSlot ||
                                (point.position - dwellPoint).getDistance() > slop / 3
                            ) {
                                dwell?.cancel()
                                dwellPoint = point.position
                                dwellSlot = slot
                                dwell = scope.launch {
                                    delay(72)
                                    if (finger?.let { dragHitAt(it) } == slot) select(slot)
                                }
                            }
                            previousCenters = centers
                            previousOrigin = origin
                            finger = point.position
                            if (dragging && point.pressed) growCap(point.position)
                        } ?: return@awaitEachGesture
                        if (dragging) {
                            val radius = size.width / 2f
                            finish(selection.size >= 2 || (up - Offset(radius, radius)).getDistance() <= radius)
                        } else {
                            finger = null
                            select(first, tap = true)
                        }
                    } finally {
                        dwell?.cancel()
                        if (finger != null && dragging) finish(false)
                        else finger = null
                    }
                }
            }) {
                departing.forEach { glyph -> key(glyph) {
                    Label(glyph.letter.toString(), wheelGlyphSize(side), p.ink,
                        Modifier.align(AbsoluteAlignment.TopLeft).size(48.dp).graphicsLayer {
                            val at = position(glyph.turn.value)
                            translationX = at.x - size.width / 2
                            translationY = at.y - size.height / 2
                            uniformScale(glyph.scale.value)
                        }.clearAndSetSemantics {}.wrapContentSize(Alignment.Center), fixed = true)
                } }
                order.forEachIndexed { slot, id ->
                    val glyph = glyphs[id]
                    key(glyph) {
                        val selectedIndex = selection.indexOf(slot)
                        val on = selectedIndex >= 0
                        val final = centers[slot]
                        val link = if (on) trails[Trail(letters, selection.take(selectedIndex + 1))] else null
                        val parkedRadius = bonusFlights.firstNotNullOfOrNull { flight ->
                            val i = flight.starts.indexOfFirst { it.slot == slot }
                            flight.diameters.getOrNull(i)?.takeIf { flight.parked[i].value }?.div(2f)
                        } ?: 0f
                        val fullRadius = wheelDiscRadius(start = selectedIndex == 0) * unit
                        val glyphSize = wheelGlyphSize(side)
                        val glyphPx = glyphSize.dp.px()
                        Label(glyph.letter.toString(), glyphSize, p.ink,
                            Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {
                                IntOffset((final.x - target / 2).roundToInt(), (final.y - target / 2).roundToInt())
                            }.size(48.dp).graphicsLayer {
                                val shift = drawnCenters.getOrElse(slot) { final } - final
                                translationX = shift.x
                                translationY = shift.y
                                uniformScale(glyph.scale.value)
                            }.testTag("letter:$slot").semantics {
                                selected = on
                                role = Role.Button
                                if (!inputEnabled) disabled() else onClick {
                                    if (!currentAcceptsInput() || shuffling || finger != null) false else {
                                        dismissed = null
                                        select(slot, tap = true)
                                        true
                                    }
                                }
                            }.wrapContentSize(Alignment.Center), fixed = true, ink = ColorProducer {
                                val tubeRadius = if (on && fullTube) fingerCapRadius * unit * (cap.entrance?.value ?: 0f) else 0f
                                val radius = maxOf((link?.reach?.value ?: 0f) * fullRadius, parkedRadius, tubeRadius)
                                p.inkAt((radius / (.45f * glyphPx)).coerceIn(0f, 1f))
                            })
                    }
                }
            }
            Control("shuffle", stringResource(R.string.shuffle), p, Modifier.align(Alignment.TopCenter)
                .offset(y = (side - shuffleSize) / 2).size(shuffleSize), inputEnabled, ::changeOrder)
            Box(Modifier.align(Alignment.BottomStart)) {
                Control("bonus words", stringResource(R.string.bonus_words), p, Modifier.size(52.dp), inputEnabled, onBonus)
                Box(Modifier.align(Alignment.TopStart).offset(y = (-4).dp)
                    .onGloballyPositioned {
                        badgeCenter = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f)
                    }
                    .graphicsLayer { uniformScale(bonusBump.value) }
                    .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                    .background(p.accent, CircleShape).padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center) { Label(bonus.toString(), 12, p.onAccent, bold = true, fixed = true) }
            }
            if (onHint != null) Control("hint", stringResource(R.string.hint), p, Modifier.align(Alignment.BottomEnd).size(52.dp), inputEnabled, onHint)
        }
    }
}

private val takeGrowth = tween<Float>(104, delayMillis = 16, easing = EaseOutQuad)
private val capGrowth = tween<Float>(64, easing = EaseOutQuad)
private const val fingerCapRadius = 20.4f
private val retractSpring = spring(.8f, 205f, .01f)
private val wheelSpring = spring(.76f, 460f, .005f)

private data class Trail(val letters: String, val slots: List<Int>) {
    val parent get() = if (slots.size > 1) copy(slots = slots.dropLast(1)) else null
}

private class TrailLink(val centers: List<Offset>) {
    val reach = Animatable(.02f)
    var growing: Job? = null
    var retractFrom = 0f
    var radiusAtSlot = 0f
}

private class ReleasedTail(val trail: Trail, val point: Offset, val growth: Float) {
    val reach = Animatable(1f)
}

private class WheelGlyph(val letter: Char, turn: Float, scale: Float) {
    val turn = Animatable(turn)
    val scale = Animatable(scale)

    suspend fun glideTo(target: Float, spec: AnimationSpec<Float>) {
        turn.animateTo(target + round(turn.value - target), spec)
    }
}

internal class WheelDeparture(val center: Offset, val slot: Int, val diameterPx: () -> Float)

private class BonusFlight(val word: String, val starts: List<WheelDeparture>) {
    val diameters = starts.map { it.diameterPx() }
    val elapsed = Animatable(0f)
    val duration = 300 + word.lastIndex * 24
    val parked = starts.indices.map { i -> derivedStateOf { elapsed.value <= i * 24 } }
}

private class DismissedTrace(val word: String) {
    var shake by mutableStateOf(false)
}

private class FingerCap {
    var glide: Animatable<Offset, AnimationVector2D>? = null
    val offset get() = glide?.value ?: Offset.Zero
    var clipped = false
    var point = Offset.Unspecified
    var touch: Offset? = null
    var growth = 0f
    var entrance by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
}

internal suspend inline fun AwaitPointerEventScope.trackPointer(
    down: PointerInputChange, visit: (PointerInputChange) -> Unit,
): Offset? {
    down.consume()
    while (true) {
        val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id && !it.isConsumed } ?: return null
        visit(point)
        point.consume()
        if (!point.pressed) return point.position
    }
}

internal inline fun PointerInputChange.segments(visit: (Offset, Offset) -> Unit) {
    var from = previousPosition
    for (sample in historical) {
        visit(from, sample.position)
        from = sample.position
    }
    visit(from, position)
}

private inline fun sweep(from: Offset, to: Offset, centers: List<Offset>, radius: (Int) -> Float, select: (Int) -> Unit) {
    if (from == to) return
    val delta = to - from
    val length = delta.getDistanceSquared()
    centers.mapIndexedNotNull { slot, center ->
        val start = from - center
        val hit = radius(slot)
        val distance = start.getDistanceSquared() - hit * hit
        val projection = start.x * delta.x + start.y * delta.y
        val discriminant = projection * projection - length * distance
        if (distance <= 0 || discriminant < 0) null else {
            val t = (-projection - sqrt(discriminant)) / length
            if (t in 0f..1f) t to slot else null
        }
    }.sortedBy { it.first }.forEach { select(it.second) }
}

internal fun wheelDiscRadius(start: Boolean) = if (start) 25.5f * 1.25f else 25.5f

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

internal fun tailEnd(
    tip: Offset, blob: Offset, reach: Float, used: List<Pair<Offset, Float>>, tailUnit: Float,
): Pair<Offset, Float> {
    var end = if (reach == 1f) blob else tip + (blob - tip) * reach
    val distance = (tip - end).getDistance()
    val radius = fingerCapRadius * tailUnit
    val back = if (distance > 0f) (tip - end) / distance else Offset(1f, 0f)
    // Each step exits an overlapping disc along the same ray, so it cannot reenter that disc.
    repeat(used.size) {
        val (center, discRadius) = used.firstOrNull { (center, discRadius) ->
            val clearance = discRadius + radius
            discRadius > 0f && (end - center).getDistanceSquared() < clearance * clearance
        } ?: return end to radius
        val delta = end - center
        val along = delta.x * back.x + delta.y * back.y
        val clearance = discRadius + radius + 1f
        end += back * (sqrt(clearance * clearance - delta.getDistanceSquared() + along * along) - along)
    }
    return end to radius
}

private fun Path.tailShape(last: Offset, radius: Float, blob: Offset, r: Float, fullTube: Boolean) {
    if (radius > 0f) bridgePath(last, radius, blob, r, r, fullTube)
    circlePath(blob, r)
}

private fun Path.bridgePath(c1: Offset, r1: Float, c2: Offset, r2: Float, h: Float, fullTube: Boolean) {
    val startRadius = if (fullTube) maxOf(h, r1) else r1
    val endRadius = if (fullTube) maxOf(h, r2) else r2
    val delta = c2 - c1
    val distance = delta.getDistance()
    if (distance <= abs(startRadius - endRadius) || h <= 0f) return
    val axis = delta / distance
    val normal = Offset(-axis.y, axis.x)

    // A fillet circle tangent to the disc and the tube determines the contact and tangent.
    fun extent(r: Float) = if (r < h) h else sqrt((r - h) * (r + 3f * h))
    val a = extent(startRadius)
    val b = extent(endRadius)
    val scale = distance / maxOf(distance, a + b)
    fun side(x: Float, y: Float, sign: Float) = c1 + axis * x + normal * (y * sign)
    fun edge(center: Float, direction: Float, r: Float, end: Float, sign: Float, outward: Boolean) {
        val seam = side(center + direction * end, h, sign)
        if (r < h) {
            val start = side(center, r, sign)
            val first = side(center + direction * end / 2, r, sign)
            val second = side(center + direction * end / 2, h, sign)
            if (outward) {
                if (sign > 0f) moveTo(start.x, start.y) else lineTo(start.x, start.y)
                cubicTo(first.x, first.y, second.x, second.y, seam.x, seam.y)
            } else {
                lineTo(seam.x, seam.y)
                cubicTo(second.x, second.y, first.x, first.y, start.x, start.y)
            }
            return
        }
        val chord = sqrt((r - h) * (r + h))
        if (end <= chord) {
            val start = side(center, h, sign)
            if (outward && sign > 0f) moveTo(start.x, start.y) else lineTo(start.x, start.y)
            return
        }
        val fillet = (end * end - chord * chord) / (2 * (r - h))
        val contactX = end * r / (r + fillet)
        val contactY = (h + fillet) * r / (r + fillet)
        val contact = side(center + direction * contactX, contactY, sign)
        val control = side(center + direction * (contactX + (contactY - h) * contactY / contactX), h, sign)
        if (outward) {
            if (sign > 0f) moveTo(contact.x, contact.y) else lineTo(contact.x, contact.y)
            quadraticTo(control.x, control.y, seam.x, seam.y)
        } else {
            lineTo(seam.x, seam.y)
            quadraticTo(control.x, control.y, contact.x, contact.y)
        }
    }
    fun roundEnd(center: Offset, sign: Float) {
        arcToRad(Rect(center, h), atan2(sign * normal.y, sign * normal.x), -PI.toFloat(), false)
    }
    edge(0f, 1f, startRadius, a * scale, 1f, true)
    edge(distance, -1f, endRadius, b * scale, 1f, false)
    if (fullTube && r2 < h) roundEnd(c2, 1f)
    // Return along the opposite edge, reversing both fillets.
    edge(distance, -1f, endRadius, b * scale, -1f, true)
    edge(0f, 1f, startRadius, a * scale, -1f, false)
    if (fullTube && r1 < h) roundEnd(c1, -1f)
    close()
}

// Round narrow creases where two parts of the trail fold together.
private fun Path.joinPath(expanded: android.graphics.Path, rim: android.graphics.Path, paint: android.graphics.Paint, radius: Float) {
    if (isEmpty || radius <= 0f) return
    val outline = asAndroidPath()
    paint.strokeWidth = 2 * radius
    paint.strokeJoin = android.graphics.Paint.Join.ROUND
    paint.style = android.graphics.Paint.Style.FILL_AND_STROKE
    // Expand, then inset by the same radius so only tight folds acquire fill.
    if (!paint.getFillPath(outline, expanded)) return
    rim.rewind()
    if (!expanded.op(rim, android.graphics.Path.Op.UNION)) return
    paint.style = android.graphics.Paint.Style.STROKE
    if (!paint.getFillPath(expanded, rim) ||
        !expanded.op(rim, android.graphics.Path.Op.DIFFERENCE) ||
        !expanded.op(outline, android.graphics.Path.Op.DIFFERENCE)
    ) return
    val fillets = android.graphics.PathMeasure(expanded, true)
    do {
        val length = fillets.length
        rim.rewind()
        if (length > radius * .5f && fillets.getSegment(0f, length, rim, true)) {
            rim.close()
            val points = rim.approximate(.05f)
            var area = 0f
            for (i in 3 until points.size step 3) {
                area += points[i - 2] * points[i + 2] - points[i + 1] * points[i - 1]
            }
            // Keep every patch additive in the same winding as the tubes and discs.
            val indices = points.indices step 3
            val order = if (area > 0f) indices.reversed() else indices
            moveTo(points[order.first + 1], points[order.first + 2])
            for (i in order) if (i != order.first) lineTo(points[i + 1], points[i + 2])
            close()
        }
    } while (fillets.nextContour())
}
