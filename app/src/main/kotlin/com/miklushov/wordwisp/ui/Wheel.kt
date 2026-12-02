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
            val discs = remember { mutableMapOf<Trail, DrawnDisc>() }
            Canvas(Modifier.matchParentSize()) {
                val offset = wheelOrigin - controlsOrigin
                drawCircle(p.surface, 146 * unit, center + offset)
                path.rewind()
                discs.clear()
                val touch = finger?.takeIf { activeTrail.slots.isNotEmpty() }
                val retracting = releasedTail
                val reach = if (touch != null) 1f else retracting?.reach?.value?.coerceIn(0f, 1f) ?: 0f
                val tube = fingerCapRadius * unit
                for ((trail, link) in chain) {
                    val discReach = link.reach.value.coerceIn(0f, 1f)
                    val slots = trail.slots
                    val positions = if (trail.letters == letters) drawnCenters else link.centers
                    val target = positions[slots.last()]
                    val previous = discs[trail.parent]
                    val radius = wheelDiscRadius(start = slots.size == 1) * unit * discReach
                    val amount = if (link.retractFrom > 0f) (discReach / link.retractFrom).coerceAtMost(1f) else 1f
                    val at = if (previous != null && amount < 1f) {
                        // Collapse the last subpixel outline into its parent as it fades.
                        val fade = if (touch == null && retracting == null) minOf(1f, radius / 2f) else 1f
                        val travel = amount * fade * fade * fade * fade
                        previous.center + (target - positions[slots[slots.lastIndex - 1]]) * travel
                    } else target
                    link.radiusAtSlot = if (at == target) radius else 0f
                    val width = when {
                        previous == null -> 0f
                        touch != null -> tube
                        retracting != null -> tube * reach
                        else -> maxOf(tube * amount, minOf(tube, previous.radius, radius))
                    }
                    val circle = at to radius
                    path.circlePath(at, radius)
                    val fold = previous?.let { parent ->
                        path.bridgePath(parent.center, parent.radius, at, radius, width)
                        parent.from?.let { path.joinPath(parent.center, it.circle, parent.width, circle, width, parent.fold) }
                    }
                    discs[trail] = DrawnDisc(circle, previous, width, fold)
                }
                var tailTrail = if (touch != null) activeTrail else retracting?.trail
                while (tailTrail != null && tailTrail !in discs) tailTrail = tailTrail.parent
                val previousCap = cap.point
                val previousTouch = cap.touch
                cap.point = Offset.Unspecified
                cap.touch = touch
                val blob = touch ?: retracting?.point
                if (tailTrail != null && blob != null && reach > 0f && unit > 0f) discs[tailTrail]?.let { tip ->
                    val used = generateSequence(tailTrail.parent) { it.parent }.mapNotNull { discs[it]?.circle }.toList()
                    if (touch != null && (blob - tip.center).getDistanceSquared() <= 2f * unit * unit &&
                        tailTrail.slots.size == 1) return@let
                    val toFinger = blob - tip.center
                    val distance = toFinger.getDistance()
                    var growth = if (touch != null) cap.entrance?.value ?: 0f else retracting?.growth ?: 0f
                    // The bud can finish in the incoming tube. The newly exposed end leaves it at full width.
                    if (fullTube && growth < 1f) {
                        val incoming = tip.from?.let { tip.center - it.center } ?: Offset.Zero
                        if (distance <= tube * (1f - growth) || incoming.x * toFinger.x + incoming.y * toFinger.y > 0f) {
                            cap.entrance = Animatable(1f)
                            growth = 1f
                        }
                    }
                    val tailUnit = unit * reach * growth
                    if (tailUnit <= 0f) return@let
                    val entering = growth < .8f
                    // The entering cap grows at the rim even when the finger is already well beyond it.
                    val emerging = if (touch != null && distance > 0f) {
                        val radialDistance = when {
                            distance < tip.radius -> tip.radius + (distance - tip.radius) * growth
                            entering && !fullTube -> minOf(distance, tip.radius + 2f * fingerCapRadius * tailUnit)
                            else -> distance
                        }
                        tip.center + toFinger * (radialDistance / distance)
                    } else blob
                    val (projected, radius) = tailEnd(tip.center, emerging, reach, used, tailUnit)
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
                    val desired = end - tip.center
                    if (desired.x * toFinger.x + desired.y * toFinger.y <= 0f) return@let
                    if (touch != null && previousTouch != null && previousCap != Offset.Unspecified && !entering) {
                        val travel = end - previousCap
                        // Leave room for subpixel rounding when the cap catches up.
                        val limit = (touch - previousTouch).getDistance() + .95f * fingerCapRadius * unit
                        val step = travel.getDistance()
                        if (step > limit) end = previousCap + travel * (limit / step)
                    }
                    if ((end - tip.center).getDistance() + radius > tip.radius) {
                        path.tailShape(tip.center, tip.radius, end, radius)
                        tip.from?.let { previous ->
                            path.joinPath(tip.center, previous.circle, tip.width, end to radius, radius, tip.fold)
                            previous.from?.let { path.joinPath(it.center, previous.center, previous.width, end, radius) }
                        }
                        if (touch != null) {
                            cap.point = end
                            cap.growth = growth
                        }
                    }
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
                                val tubeRadius = if (on && selection.size > 1) fingerCapRadius * unit else 0f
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

private class DrawnDisc(val circle: Pair<Offset, Float>, val from: DrawnDisc?, val width: Float, val fold: FoldArc?) {
    val center get() = circle.first
    val radius get() = circle.second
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

private fun Path.tailShape(last: Offset, radius: Float, blob: Offset, r: Float) {
    bridgePath(last, radius, blob, r, r)
    circlePath(blob, r)
}

private fun Path.bridgePath(from: Offset, a: Float, to: Offset, b: Float, h: Float) {
    val delta = to - from
    val distance = delta.getDistance()
    if (h <= 0f || distance == 0f || distance + h <= maxOf(a, b)) return
    val axis = delta / distance
    val normal = Offset(-axis.y, axis.x)
    val rim = normal * h
    val angle = atan2(axis.y, axis.x) * (180f / PI.toFloat())
    moveTo(from.x + rim.x, from.y + rim.y)
    lineTo(to.x + rim.x, to.y + rim.y)
    if (b < h) arcTo(Rect(to, h), angle + 90f, -180f, false)
    else lineTo(to.x - rim.x, to.y - rim.y)
    lineTo(from.x - rim.x, from.y - rim.y)
    if (a < h) arcTo(Rect(from, h), angle - 90f, -180f, false)
    close()
    filletPath(from, axis, a, h, distance)
    filletPath(to, -axis, b, h, distance)
}

private fun Path.filletPath(center: Offset, axis: Offset, r: Float, h: Float, length: Float) {
    if (r <= h) return
    val chordSquared = (r - h) * (r + h)
    if (length * length <= chordSquared) return
    // The fillet circle touches the disc and the straight edge of the tube.
    val f = minOf(.6f * h, (length * length - chordSquared) / (2f * (r - h)))
    val end = sqrt(chordSquared + 2f * f * (r - h))
    val x = end * r / (r + f)
    val y = (h + f) * r / (r + f)
    val normal = Offset(-axis.y, axis.x)
    val surface = center + axis * x
    val seam = center + axis * end
    val control = surface + axis * ((y - h) * y / x)
    val edge = normal * h
    val contact = normal * y
    moveTo(surface.x + contact.x, surface.y + contact.y)
    quadraticTo(control.x + edge.x, control.y + edge.y, seam.x + edge.x, seam.y + edge.y)
    lineTo(center.x + edge.x, center.y + edge.y)
    close()
    moveTo(center.x - edge.x, center.y - edge.y)
    lineTo(seam.x - edge.x, seam.y - edge.y)
    quadraticTo(control.x - edge.x, control.y - edge.y, surface.x - contact.x, surface.y - contact.y)
    close()
}

private fun Offset.dot(other: Offset) = x * other.x + y * other.y
private fun Offset.cross(other: Offset) = x * other.y - y * other.x
private fun Offset.perpendicular() = Offset(-y, x)

private class FoldArc(val center: Offset, val radius: Float, val start: Offset, val end: Offset) {
    fun faces(point: Offset): Boolean {
        val ray = point - center
        return start.cross(ray) >= 0f && ray.cross(end) >= 0f
    }
}

private fun Path.joinPath(joint: Offset, from: Pair<Offset, Float>, fromWidth: Float,
                          to: Pair<Offset, Float>, toWidth: Float, previous: FoldArc?): FoldArc? {
    val incoming = from.first - joint
    val outgoing = to.first - joint
    val turn = incoming.cross(outgoing)
    val f = .6f * minOf(fromWidth, toWidth)
    if (f <= 0f || turn == 0f) return null
    val a = if (turn > 0f) incoming else outgoing
    val b = if (turn > 0f) outgoing else incoming
    val ah = (if (turn > 0f) fromWidth else toWidth) + f
    val bh = (if (turn > 0f) toWidth else fromWidth) + f
    val ar = maxOf(ah, (if (turn > 0f) from.second else to.second) + f)
    val br = maxOf(bh, (if (turn > 0f) to.second else from.second) + f)
    val al = a.getDistance()
    val bl = b.getDistance()
    val u = a / al
    val v = b / bl
    if (u.dot(v) <= -.5f) return null
    val n = u.perpendicular()
    val m = -v.perpendicular()
    val start = n * ah
    val end = m * bh
    fun onEdge(point: Offset, axis: Offset, cap: Offset, length: Float, radius: Float) =
        point.dot(axis) in 0f..length && (point - cap).getDistanceSquared() >= radius * radius

    fun onCap(point: Offset, axis: Offset, normal: Offset, length: Float, width: Float) =
        point.dot(axis) >= length || point.dot(normal) >= width

    fun edgeAndCap(line: Offset, axis: Offset, normal: Offset, length: Float, ownCap: Offset, ownRadius: Float,
                   cap: Offset, capAxis: Offset, capNormal: Offset, capLength: Float, capWidth: Float, radius: Float): Offset? {
        val separation = (cap - line).dot(normal)
        val alongSquared = radius * radius - separation * separation
        if (alongSquared <= 0f) return null
        val point = line + axis * (cap.dot(axis) + sqrt(alongSquared))
        return point.takeIf { onEdge(it, axis, ownCap, length, ownRadius) && onCap(it, capAxis, capNormal, capLength, capWidth) }
    }
    fun betweenCaps(): Offset? {
        val delta = b - a
        val distance = delta.getDistance()
        val along = (distance * distance + ar * ar - br * br) / (2f * distance)
        val heightSquared = ar * ar - along * along
        if (heightSquared <= 0f) return null
        val axis = delta / distance
        val across = axis.perpendicular()
        val height = sqrt(heightSquared) * if (across.dot(u + v) > 0f) 1f else -1f
        val point = a + axis * along + across * height
        return point.takeIf { onCap(it, u, n, al, ah) && onCap(it, v, m, bl, bh) }
    }
    // Intersect the two offset inner edges, switching to a circle where the edge curves around a disc.
    val corner = start + u * ((end - start).cross(v) / u.cross(v))
    val center = if (onEdge(corner, u, a, al, ar) && onEdge(corner, v, b, bl, br)) corner else
        edgeAndCap(start, u, n, al, a, ar, b, v, m, bl, bh, br) ?:
        edgeAndCap(end, v, m, bl, b, br, a, u, n, al, ah, ar) ?: betweenCaps() ?: return null
    fun contact(axis: Offset, cap: Offset, length: Float, radius: Float): Offset =
        if ((center - cap).getDistanceSquared() <= radius * radius + .01f) (cap - center) / radius
        else (axis * center.dot(axis).coerceIn(0f, length) - center).let { it / it.getDistance() }
    val left = contact(u, a, al, ar)
    val right = contact(v, b, bl, br)
    val arc = foldArc(joint + center, f, right, left, joint) ?: return null
    if (previous != null) joinPath(previous, arc)
    return arc
}

private fun Path.foldArc(center: Offset, radius: Float, a: Offset, b: Offset, anchor: Offset): FoldArc? {
    val cross = a.cross(b)
    val sweep = atan2(abs(cross), a.dot(b))
    if (sweep <= 0f) return null
    val start = if (cross >= 0f) a else b
    val end = if (cross >= 0f) b else a
    val point = center + start * radius
    val degrees = 180f / PI.toFloat()
    moveTo(point.x, point.y)
    arcTo(Rect(center, radius), atan2(start.y, start.x) * degrees, sweep * degrees, false)
    lineTo(anchor.x, anchor.y)
    close()
    return FoldArc(center, radius, start, end)
}

// Round the tip of a narrow lens where two adjacent concave fillets meet.
private fun Path.joinPath(a: FoldArc, b: FoldArc) {
    val delta = b.center - a.center
    val distance = delta.getDistance()
    val overlap = a.radius + b.radius - distance
    if (overlap <= 0f || overlap > .5f * minOf(a.radius, b.radius) || distance <= abs(a.radius - b.radius)) return
    val axis = delta / distance
    val normal = axis.perpendicular()
    fun intersection(ra: Float, rb: Float, side: Float): Offset {
        val along = (distance * distance + ra * ra - rb * rb) / (2f * distance)
        val across = sqrt((ra * ra - along * along).coerceAtLeast(0f))
        return a.center + axis * along + normal * (side * across)
    }
    val radius = .48f * overlap
    for (side in listOf(-1f, 1f)) {
        val corner = intersection(a.radius, b.radius, side)
        if (!a.faces(corner) || !b.faces(corner)) continue
        // The new arc is internally tangent to both larger arcs.
        val center = intersection(a.radius - radius, b.radius - radius, side)
        val first = (center - a.center) / (a.radius - radius)
        val second = (center - b.center) / (b.radius - radius)
        val u = first.perpendicular()
        val v = second.perpendicular()
        val anchor = center + first * radius + u * (((second - first) * radius).cross(v) / u.cross(v))
        foldArc(center, radius, first, second, anchor)
    }
}

// A returning cap can graze the next older tube as it rounds the fold.
private fun Path.joinPath(from: Offset, to: Offset, halfWidth: Float, cap: Offset, radius: Float) {
    val delta = to - from
    val length = delta.getDistance()
    if (length <= 0f || halfWidth <= 0f) return
    val axis = delta / length
    val across = axis.perpendicular()
    val offset = cap - from
    val height = offset.dot(across)
    val h = minOf(halfWidth, radius)
    if (abs(abs(height) - halfWidth - radius) > .25f * h) return
    val along = offset.dot(axis)
    if (along !in 0f..length) return
    val normal = if (height >= 0f) across else -across
    val anchor = from + axis * along + normal * halfWidth
    val f = .6f * h
    val separation = abs(height) - halfWidth - f
    val reach = sqrt(((radius + f) * (radius + f) - separation * separation).coerceAtLeast(0f))
    val left = along - reach
    val right = along + reach
    if (left in 0f..length) {
        val center = anchor - axis * reach + normal * f
        foldArc(center, f, -normal, (cap - center) / (radius + f), anchor)
    }
    if (right in 0f..length) {
        val center = anchor + axis * reach + normal * f
        foldArc(center, f, -normal, (cap - center) / (radius + f), anchor)
    }
}
