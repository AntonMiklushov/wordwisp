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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.layout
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.*

@Composable
internal fun PlayArea(
    incomingLetters: String, side: Dp, width: Dp, wordHeight: Dp, controlsBelow: Boolean,
    bonus: Int, p: Palette, feedback: (Beat, Int) -> Unit,
    modifier: Modifier, onHint: (() -> Unit)?, onBonus: () -> Unit, acceptsInput: () -> Boolean = { true },
    demoWord: String? = null, picking: Boolean = false, canHint: Boolean = true, refusedHints: Int = 0, onTrace: () -> Unit = {},
    hintsLeft: Int? = null, submit: (String, List<WheelDeparture>, (Trace) -> Unit) -> Unit,
) {
    var letters by rememberSaveable { mutableStateOf(incomingLetters) }
    var order by rememberSaveable { mutableStateOf(ArrayList(letters.indices.toList())) }
    var shuffling by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // With animations removed the springs finish at once, so a copy of the released trail fades in their place.
    val reducedMotion by rememberUpdatedState(reducedBoardMotion())
    val refusal = eventMotion(refusedHints.takeIf { it > 0 }, 1f, 0f, tween(if (reducedMotion) 150 else 250),
        initial = 0f, context = if (reducedMotion) FadeDuration else EmptyCoroutineContext)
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
    var finger by remember { mutableStateOf<Offset?>(null) }
    val touching by remember { derivedStateOf { finger != null } }
    val ring = minOf(wheelSize / 2 - target / 2, maxOf(96 * unit, shuffleClearance)).coerceAtLeast(0f)
    val spacing = (2 * ring * sin(PI / pitches.coerceAtLeast(2))).toFloat()
    val touchRadius = minOf(maxOf(44 * unit, target / 2), spacing / 2)
    val sampleHit by rememberUpdatedState(touchRadius)
    val dragHit by rememberUpdatedState(wheelDiscRadius(start = false) * unit)
    val startDragHit by rememberUpdatedState(wheelDiscRadius(start = true) * unit)
    val capExposure by rememberUpdatedState((wheelDiscRadius(start = true) - fingerCapRadius) * unit)
    val center = Offset(wheelSize / 2, wheelSize / 2)
    // Long-lived lambdas call position(), so it reads the geometry through state.
    val currentCenter by rememberUpdatedState(center)
    val currentRing by rememberUpdatedState(ring)
    fun position(turn: Float) = currentCenter + radial(currentRing, 2 * PI * turn - PI / 2)
    val centers = remember(wheelSize, ring, pitches) { letters.indices.map { position(it.toFloat() / pitches) } }
    val currentCenters by rememberUpdatedState(centers)
    var wheelOrigin by remember { mutableStateOf(Offset.Zero) }

    var selection by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val path = remember { Path() }
    val ghosts = remember { mutableStateListOf<GhostTrail>() }
    val cap = remember { FingerCap() }
    val fullStrand by remember { derivedStateOf { touching && selection.size > 1 } }
    val trails = remember {
        mutableStateMapOf<Trail, TrailLink>().apply {
            selection.indices.forEach { put(Trail(letters, selection.take(it + 1)), TrailLink(pitches)) }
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
                if (settled != null && abs(delta - round(delta)) < .0001f) settled[slot] else position(turn)
            }
        }
    }
    val departing = remember { mutableStateListOf<WheelGlyph>() }
    fun visibleGlyph(slot: Int) = glyphs[order[slot]].scale.value > 0f
    fun hitAt(point: Offset, slots: List<Int>, radiusFor: (Int) -> Float = { sampleHit }): Int? {
        if (departing.any { glyph ->
            val radius = sampleHit * abs(glyph.scale.value)
            radius > 0f && (position(glyph.turn.value) - point).getDistanceSquared() <= radius * radius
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
    // With reduced motion nothing animates out, so a copy of the path fades in place of the removed slots.
    fun ghostTrace(slots: List<Int>) {
        val ghost = GhostTrail(Path().apply { addPath(path) }, slots)
        ghosts.add(ghost)
        scope.launch {
            withContext(FadeDuration) { ghost.alpha.animateTo(0f, tween(150)) }
            ghosts.remove(ghost)
        }
    }
    fun clearTrace() {
        if (reducedMotion && selection.isNotEmpty()) ghostTrace(selection)
        selection = emptyList()
    }
    SideEffect {
        if (!inputEnabled) clearTrace()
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
        if (reducedMotion) ghostTrace(listOf(selection.last()))
        selection = selection.dropLast(1)
        currentFeedback(Beat.Back, selection.lastIndex.coerceAtLeast(0))
    }
    fun select(slot: Int, tap: Boolean = false) {
        if (!currentAcceptsInput()) return
        onTrace()
        val previous = if (tap) selection.lastOrNull() else selection.getOrNull(selection.lastIndex - 1)
        if (slot == previous) deselect()
        else if (slot !in selection) {
            val slots = selection + slot
            val trail = Trail(letters, slots)
            val link = TrailLink(letters.length)
            trails.put(trail, link)?.let { retaken.add(trail to it) }
            link.growing = scope.launch { link.reach.animateTo(1f, takeGrowth) }
            selection = slots
            currentFeedback(Beat.Select, selection.lastIndex)
        }
    }
    fun growCap(point: Offset) {
        val first = selection.firstOrNull() ?: return
        if (cap.entranceFinished || cap.entrance != null ||
            (drawnCenters[first] - point).getDistanceSquared() <= capExposure * capExposure) return
        val entrance = Animatable(.04f)
        cap.entrance = entrance
        scope.launch { entrance.animateTo(1f, capGrowth) }
    }
    fun withSelection(action: () -> Unit): Boolean {
        if (!currentAcceptsInput() || selection.isEmpty()) return false
        action()
        return true
    }
    fun startTrace(slot: Int) {
        cap.point = Offset.Unspecified
        cap.entrance = null
        cap.entranceFinished = false
        clearTrace()
        select(slot)
    }
    fun selectedWord() = selection.joinToString("") { letters[order[it]].toString() }
    fun finish(submitWord: Boolean) {
        val traced = if (currentAcceptsInput()) selectedWord() else ""
        val slots = selection
        releasedTail = if (finger != null && slots.isNotEmpty() && cap.point != Offset.Unspecified)
            ReleasedTail(Trail(letters, slots), cap.point - drawnCenters[slots.last()], cap.growth) else null
        for (i in 1 until slots.size) trails[Trail(letters, slots.take(i + 1))]?.let {
            it.releasedLinks = slots.size
            it.waitUntil = (i - 1f) / slots.size
        }
        clearTrace()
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
                // The word's beat may come after the release (Bloom, the win); it counts for this gesture.
                val touch = request()
                currentSubmit(traced, starts) { verdict ->
                    touch?.settle(true)
                    word.shake = verdict == Trace.None
                    if (currentTapMode && !word.shake && dismissed === word) dismissed = null
                    if (verdict == Trace.Bonus) bonusFlights.add(BonusFlight(traced, starts))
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
                    interactionSource = null, indication = null, enabled = canSubmit, role = Role.Button, onClickLabel = stringResource(R.string.submit_word)) { finish(true) }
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
                        // Start from rest: a still-growing link must not inherit its upward velocity and rewind late.
                        link.reach.animateTo(0f, retractSpec(link.releasedLinks), initialVelocity = 0f)
                        if (trails[trail] === link) trails.remove(trail)
                        else retaken.remove(trail to link)
                    }
                }
            }
            val release = releasedTail
            if (release != null) LaunchedEffect(release) {
                release.reach.animateTo(0f, retractSpec(release.trail.slots.size))
                if (releasedTail == release) releasedTail = null
            }
            val demo = if (demoWord != null) eventMotion(demoWord, 0f, 2f,
                tween(2800, delayMillis = 360, easing = LinearEasing), initial = 0f) else null
            val parkedDisc = remember { Path() }
            val discs = remember { mutableMapOf<Trail, Pair<Offset, Float>>() }
            val rooms = remember { mutableMapOf<Trail, Float>() }
            val goo = remember { Goo() }
            Canvas(Modifier.matchParentSize()) {
                val offset = wheelOrigin - controlsOrigin
                drawCircle(p.surface, 146 * unit, center + offset)
                path.rewind()
                goo.shapes = 0
                discs.clear()
                rooms.clear()
                val touch = finger?.takeIf { activeTrail.slots.isNotEmpty() }
                val retracting = releasedTail
                val reach = if (touch != null) 1f else retracting?.reach?.value?.coerceIn(0f, 1f) ?: 0f
                val capRadius = fingerCapRadius * unit
                val stretchRange = (2f * ring - spacing).coerceAtLeast(1f)
                for ((trail, link) in chain) {
                    val discReach = link.reach.value.coerceIn(0f, 1f)
                    val slots = trail.slots
                    val positions = link.places ?: if (trail.letters == letters) drawnCenters else List(link.pitches) { position(it.toFloat() / link.pitches) }
                    val target = positions[slots.last()]
                    val parent = trail.parent
                    val previous = discs[parent]
                    val radius = wheelDiscRadius(start = slots.size == 1) * unit * discReach
                    val amount = if (link.retractFrom > 0f) (discReach / link.retractFrom).coerceAtMost(1f) else 1f
                    // A released trail rewinds one link at a time: the finger tail first, then from the tip.
                    // No disc is carried sideways, and every link waits long enough to fill its neck.
                    val left = ((amount - link.waitUntil) * link.releasedLinks.coerceAtLeast(1)).coerceIn(0f, 1f)
                    // An undone link folds in before its parent slides, so it never swings off the route.
                    val stub = link.releasedLinks == 0 && link.retractFrom > 0f
                    val parentRoom = if (stub) rooms[parent] ?: 1f else 1f
                    var travel = 1f
                    val at = if (previous != null && (left < 1f || parentRoom < 1f)) {
                        // Close the subpixel gap while the last outline fades into its parent.
                        val fade = if (touch == null && retracting == null) minOf(1f, radius / 2f) else 1f
                        travel = left * fade * fade * fade * fade * parentRoom
                        previous.first + (target - positions[slots[slots.lastIndex - 1]]) * travel
                    } else target
                    // What this link leaves its children: a released one until it moves, a stub its own travel.
                    val home = if (link.releasedLinks > 0) link.waitUntil + 1f / link.releasedLinks else 0f
                    val room = when {
                        parent == null -> 1f
                        stub -> travel * travel * travel * travel
                        home > 0f && home < 1f -> ((amount - home) / (1f - home)).coerceIn(0f, 1f)
                        else -> 1f
                    }
                    if (room < 1f) rooms[trail] = minOf(room, rooms[trail] ?: 1f)
                    // A link waiting its turn to rewind has no free disc to depart with.
                    link.radiusAtSlot = if (at == target && (parent == null || amount >= 1f)) radius else 0f
                    discs[trail] = at to radius
                    // A rewound disc is its parent's disc.
                    if (left > 0f || link.releasedLinks == 0) path.circlePath(at, radius)
                    if (parent != null && previous != null) {
                        val released = link.releasedLinks > 0
                        val strandScale = when {
                            touch != null -> capRadius
                            retracting != null && !released -> capRadius * reach
                            else -> maxOf(capRadius * amount, minOf(capRadius, previous.second, radius))
                        }
                        val stretch = ((at - previous.first).getDistance() - spacing) / stretchRange
                        // The neck fills over the first frames of the retraction, starting on the release frame.
                        val held = if (released) ((amount - .815f) / .235f).coerceIn(0f, 1f) else -1f
                        path.strand(goo, previous.first, previous.second, at, radius, strandScale, stretch, left, held)
                    }
                }
                var tailTrail = if (touch != null) activeTrail else retracting?.trail
                while (tailTrail != null && tailTrail !in discs) tailTrail = tailTrail.parent
                val previousCap = cap.point
                val previousTouch = cap.touch
                cap.point = Offset.Unspecified
                cap.touch = touch
                if (tailTrail != null && reach > 0f && unit > 0f) discs[tailTrail]?.let { tip ->
                    val blob = touch ?: checkNotNull(retracting).let {
                        // The tail is the rewind's last link, so it is inside the tip before the tip moves.
                        tip.first + it.offset * (1f - (1f - reach) * it.trail.slots.size).coerceAtLeast(0f)
                    }
                    if (touch != null && (blob - tip.first).getDistanceSquared() <= 2f * unit * unit &&
                        tailTrail.slots.size == 1) return@let
                    val toFinger = blob - tip.first
                    val distance = toFinger.getDistance()
                    var growth = when {
                        touch == null -> retracting?.growth ?: 0f
                        cap.entranceFinished -> 1f
                        else -> cap.entrance?.value ?: 0f
                    }
                    // The bud can finish inside the incoming strand. The newly exposed end leaves it at full width.
                    if (fullStrand && growth < 1f) {
                        val incoming = discs[tailTrail.parent]?.let { tip.first - it.first } ?: Offset.Zero
                        if (distance <= capRadius * (1f - growth) || incoming.x * toFinger.x + incoming.y * toFinger.y > 0f) {
                            cap.entranceFinished = true
                            growth = 1f
                        }
                    }
                    val tailUnit = unit * reach * growth
                    if (tailUnit <= 0f) return@let
                    val entering = growth < .8f
                    // The entering cap grows at the rim even when the finger is already well beyond it.
                    val emerging = if (touch != null && distance > 0f) {
                        val radialDistance = when {
                            distance < tip.second -> tip.second + (distance - tip.second) * growth
                            entering && !fullStrand -> minOf(distance, tip.second + 2f * fingerCapRadius * tailUnit)
                            else -> distance
                        }
                        tip.first + toFinger * (radialDistance / distance)
                    } else blob
                    var end = emerging
                    val radius = fingerCapRadius * tailUnit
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
                        val stretch = ((end - tip.first).getDistance() - spacing) / stretchRange
                        path.tailShape(goo, tip.first, tip.second, end, radius, stretch)
                        if (touch != null) {
                            cap.point = end
                            cap.growth = growth
                        }
                    }
                }
                path.joinPath(goo, gooBall * capRadius)
                translate(offset.x, offset.y) {
                    for (i in ghosts.indices) drawPath(ghosts[i].path, p.accent, alpha = ghosts[i].alpha.value)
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
                // The running rattle goes on; the press still answers.
                if (shuffling) return currentFeedback(Beat.Tap, 0)
                if (!currentAcceptsInput() || finger != null || letters.all { it == letters.first() }) return
                val next = ArrayList(order.shuffled())
                if (next.indices.all { letters[next[it]] == letters[order[it]] })
                    java.util.Collections.swap(next, 0, next.indexOfFirst { letters[it] != letters[next[0]] })
                clearTrace()
                dismissed = null
                shuffling = true
                for (link in trails.values + retaken.map { it.second }) link.places = link.places ?: drawnCenters
                order = next
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    // The first tick is the press's answer, so it is sent within the press.
                    launch(start = CoroutineStart.UNDISPATCHED) shuffleTicks@{
                        repeat(pitches) {
                            if (!currentAcceptsInput()) return@shuffleTicks
                            currentFeedback(Beat.Shuffle, it % 8)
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
            }.onGloballyPositioned {
                val at = it.positionInWindow()
                // A held finger stays where it is in the window while the wheel moves under it.
                finger = finger?.minus(at - wheelOrigin)
                wheelOrigin = at
                if (!currentTapMode) finger?.let(::growCap)
            }.pointerInput(inputEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentAcceptsInput() || shuffling) return@awaitEachGesture
                    // Letters appearing during this drag should not intercept it.
                    val visibleSlots = order.indices.reversed().filter(::visibleGlyph)
                    val first = hitAt(down.position, visibleSlots) ?: return@awaitEachGesture
                    fun dragRadius(slot: Int) = if (slot == first) startDragHit else dragHit
                    fun dragHitAt(point: Offset, allowance: Float = 1.3f) =
                        hitAt(point, visibleSlots) { allowance * dragRadius(it) }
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
                    val downInWindow = down.position + wheelOrigin
                    fun Offset.beyondSlop() = (this + wheelOrigin - downInWindow).getDistance() > slop
                    try {
                        val up = trackPointer(down) { point ->
                            val centers = currentCenters
                            val origin = wheelOrigin
                            var lastSample = point.previousPosition
                            if (!dragging && (point.position.beyondSlop() || point.historical.any { it.position.beyondSlop() })) {
                                dragging = true
                                startTrace(first)
                            }
                            if (dragging) {
                                val resized = centers !== previousCenters || origin != previousOrigin
                                if (resized) dwell?.cancel()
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
                                if (resized && point.position != point.previousPosition)
                                    hitAt(point.position, visibleSlots)?.let {
                                        if ((drawnCenters[it] - point.position).getDistance() <= dragRadius(it)) select(it)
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
                        val parked = bonusFlights.firstNotNullOfOrNull { flight ->
                            val i = flight.starts.indexOfFirst { it.slot == slot }
                            if (i >= 0 && flight.parked[i].value) flight.starts[i].center to flight.diameters[i] / 2 else null
                        }
                        val parkedRadius = parked?.second ?: 0f
                        val fullRadius = wheelDiscRadius(start = selectedIndex == 0) * unit
                        val glyphSize = wheelGlyphSize(side)
                        val glyphPx = glyphSize.dp.px()
                        fun ghost(): GhostTrail? {
                            for (i in ghosts.indices.reversed()) if (slot in ghosts[i].slots) return ghosts[i]
                            return null
                        }
                        fun liveFill(): Float {
                            val strandRadius = if (on && selection.size > 1) fingerCapRadius * unit else 0f
                            val radius = maxOf((link?.reach?.value ?: 0f) * fullRadius, parkedRadius, strandRadius)
                            return (radius / (.45f * glyphPx)).coerceIn(0f, 1f)
                        }
                        fun fill() = maxOf(liveFill(), ghost()?.alpha?.value ?: 0f)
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
                                if (p.lightInk) p.ink else p.inkAt(fill())
                            })
                        // Dark ink on a light-ink palette shows only inside the tube.
                        // Placed without a layer, so the clip is recorded again whenever the tube's canvas is.
                        if (p.lightInk) Label(glyph.letter.toString(), glyphSize, p.onAccent,
                            Modifier.align(AbsoluteAlignment.TopLeft).layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                layout(placeable.width, placeable.height) {
                                    placeable.place((final.x - target / 2).roundToInt(), (final.y - target / 2).roundToInt())
                                }
                            }.size(48.dp).drawWithContent {
                                val fading = if (liveFill() < .5f) ghost() else null
                                if (fading != null || liveFill() >= .5f) {
                                    val x = (final.x - target / 2).roundToInt().toFloat()
                                    val y = (final.y - target / 2).roundToInt().toFloat()
                                    fun inside(shape: Path) =
                                        translate(-x, -y) { clipPath(shape) { translate(x, y) { this@drawWithContent.drawContent() } } }
                                    inside(fading?.path ?: path)
                                    if (parked != null) {
                                        parkedDisc.rewind()
                                        parkedDisc.circlePath(parked.first - wheelOrigin, parked.second)
                                        inside(parkedDisc)
                                    }
                                }
                            }.graphicsLayer {
                                alpha = if (liveFill() < .5f && (ghost()?.alpha?.value ?: 1f) < .5f) 0f else 1f
                                val shift = drawnCenters.getOrElse(slot) { final } - final
                                translationX = shift.x
                                translationY = shift.y
                                uniformScale(glyph.scale.value)
                            }.clearAndSetSemantics {}.wrapContentSize(Alignment.Center), fixed = true)
                    }
                }
            }
            Control("shuffle", stringResource(R.string.shuffle), p, Modifier.align(Alignment.TopCenter)
                .offset(y = (side - shuffleSize) / 2).size(shuffleSize), inputEnabled, ::changeOrder, beat = null)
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
            if (onHint != null) Box(Modifier.align(Alignment.BottomEnd)) {
                val label = if (hintsLeft == null) stringResource(R.string.hint)
                    else stringResource(R.string.hints_left, hintsLeft)
                val opacity by animateFloatAsState(if (hintsLeft == 0) .45f else 1f, tween(160))
                val enabled = inputEnabled && canHint && hintsLeft != 0
                Control("hint", label, p, Modifier.size(52.dp).graphicsLayer {
                    val left = refusal.value
                    alpha = if (reducedMotion) opacity * (1f - .6f * left) else opacity
                    if (!reducedMotion) translationX = (sin(left * PI * 6) * left * 8.dp.toPx()).toFloat()
                    // A Daily fades as a whole when spent; elsewhere a disabled button fades its ink.
                }, enabled, onHint, active = picking, dim = hintsLeft == null && !enabled,
                    beat = if (picking) Beat.Off else Beat.On)
                if (hintsLeft != null) {
                    val bump = eventMotion(hintsLeft, .78f, 1f, spring(.52f, 420f))
                    Box(Modifier.align(Alignment.TopEnd).offset(y = (-4).dp)
                        .graphicsLayer { scaleX = bump.value; scaleY = bump.value }
                        .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                        .background(p.accent, CircleShape), contentAlignment = Alignment.Center) {
                        Label(hintsLeft.toString(), 12, p.onAccent, Modifier.testTag("hints-left"), bold = true, fixed = true)
                    }
                }
            }
        }
    }
}

private val takeGrowth = tween<Float>(104, delayMillis = 16, easing = EaseOutQuad)
private val capGrowth = tween<Float>(64, easing = EaseOutQuad)
private const val fingerCapRadius = 20.4f
// A released trace of n links rewinds one link at a time. Past 4 links it runs longer, so no link
// shrinks faster than at 4 links; the cap keeps an 8-link trace under a second.
private fun retractSpec(links: Int): SpringSpec<Float> {
    val slow = (links / 3.5f).coerceIn(1f, 2.5f)
    return spring(.8f, 205f / (slow * slow), .01f)
}
private val wheelSpring = spring(.76f, 460f, .005f)

private data class Trail(val letters: String, val slots: List<Int>) {
    val parent get() = if (slots.size > 1) copy(slots = slots.dropLast(1)) else null
}

private class TrailLink(val pitches: Int) {
    val reach = Animatable(.02f)
    var growing: Job? = null
    var retractFrom = 0f
    var radiusAtSlot = 0f
    var releasedLinks = 0
    var waitUntil = 0f
    // Where the slots were drawn when Shuffle renamed them; the released discs retract there.
    var places: List<Offset>? = null
}

// The offset is from the tip, so the released tail travels with it.
private class ReleasedTail(val trail: Trail, val offset: Offset, val growth: Float) {
    val reach = Animatable(1f)
}

private class GhostTrail(val path: Path, val slots: List<Int>) {
    val alpha = Animatable(1f)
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
    var point = Offset.Unspecified
    var touch: Offset? = null
    var growth = 0f
    var entranceFinished = false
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

private fun Path.tailShape(goo: Goo, last: Offset, radius: Float, blob: Offset, r: Float, stretch: Float) {
    strand(goo, last, radius, blob, r, r, stretch, toLetter = false)
    circlePath(blob, r)
}

private fun Path.strand(
    goo: Goo, from: Offset, a: Float, to: Offset, b: Float, scale: Float, stretch: Float, lengthFraction: Float = 1f,
    held: Float = -1f, // how much of its neck a released link still holds; negative for every other strand
    toLetter: Boolean = true,
) {
    val delta = to - from
    val distance = delta.getDistance()
    // The strand keeps its shoulder while the new disc grows inside it.
    val ra = maxOf(a, .85f * scale)
    val rb = maxOf(b, .85f * scale)
    if (scale <= 0f) return
    if (distance <= abs(ra - rb)) return goo.circle(if (ra > rb) from else to, maxOf(ra, rb))
    val axis = delta / distance
    val normal = Offset(-axis.y, axis.x)
    val narrow = scale * (.62f - .345f * stretch.coerceIn(0f, 1f))
    // Short spans melt together along the common tangent before a visible neck forms.
    val room = (((distance - ra - rb) / scale - 1.9f) / .65f).coerceIn(0f, 1f)
    val filling = held >= 0f && held < 1f
    val recoil = if (held >= 0f) held else ((lengthFraction - .96f) / .04f).coerceIn(0f, 1f).pow(3)
    val flare = if (ra == rb && distance > ra + rb) maxOf(if (filling && distance > 5f * ra) .3f else .04f, room * recoil) else room * recoil
    // Leave slight overlap at full-length joins to avoid a shared anti-aliased edge.
    val tangentCosine = (ra - rb) / distance
    val common = tangentCosine * if (lengthFraction == 1f) .96f + .04f * abs(tangentCosine) else 1f
    val ca = common + (minOf(.30f, .85f * (1f - narrow / ra)) - common) * flare
    val cb = -common + (minOf(.30f, .85f * (1f - narrow / rb)) + common) * flare
    val sa = sqrt(1f - ca * ca)
    val sb = sqrt(1f - cb * cb)
    val left = ra * ca
    val right = distance - rb * cb
    val span = right - left
    // A strand this short would have no direction in Float.
    if (span <= .001f * maxOf(ra, rb)) return goo.circle(if (ra > rb) from else to, maxOf(ra, rb))
    // A filling neck sits between its held place and mid-link, clear of both letter joins.
    val middle = ((distance + (ra - rb) * if (filling) .5f else 1f) / 2f).coerceIn(left + .3f * span, right - .3f * span)
    val ya = ra * sa
    val yb = rb * sb
    val slope = (yb - ya) / span
    val shoulder = ya + slope * (middle - left)
    val neck = shoulder + (narrow - shoulder) * flare
    val neckSlope = slope * (1f - flare)
    fun at(x: Float, y: Float) = from + axis * x + normal * y
    val shape = goo.strand(from, axis, distance, ra, rb, ca, cb)
    shape.toLetter = toLetter
    fun half(i: Int, x: Float, y: Float, slopeAtRim: Float) {
        var handle = (middle - x) / 3f
        var rim = y + (neck - y) / 3f
        var flat = neck + (y - neck) / 3f
        var back = handle
        if (flare != 0f) {
            handle = (middle - x) * .34f
            val drop = -handle * slopeAtRim
            back = handle * 1.4f
            val ahead = if ((flare == 1f || filling && ra == rb) && drop > 0f) handle * minOf(1f, .75f * (y - neck) / drop) else handle
            rim = y + ahead * slopeAtRim
            // The width must not dip under a small end before it reaches it.
            flat = (neck - back * neckSlope).coerceIn(minOf(neck, rim), maxOf(neck, rim))
            handle = ahead
        }
        goo.cubic(shape, i, x, y, x + handle, rim, middle - back, flat, middle, neck)
    }
    half(0, left, ya, -ca / sa)
    half(8, right, yb, cb / sb)
    val c = shape.side
    fun curve(i: Int, side: Float, reverse: Boolean) {
        val p = if (reverse) at(c[i], side * c[i + 1]) else at(c[i + 6], side * c[i + 7])
        val q = at(c[i + 2], side * c[i + 3])
        val r = at(c[i + 4], side * c[i + 5])
        if (reverse) cubicTo(r.x, r.y, q.x, q.y, p.x, p.y) else cubicTo(q.x, q.y, r.x, r.y, p.x, p.y)
    }
    val start = at(left, ya)
    val angle = atan2(axis.y, axis.x)
    val degrees = 180f / PI.toFloat()
    moveTo(start.x, start.y)
    curve(0, 1f, false)
    curve(8, 1f, true)
    if (rb > b) arcTo(Rect(to, rb), (angle - acos(cb)) * degrees + 180f, 2f * acos(cb) * degrees - 360f, false)
    else at(right, -yb).let { lineTo(it.x, it.y) }
    curve(8, -1f, false)
    curve(0, -1f, true)
    if (ra > a) arcTo(Rect(from, ra), (angle - acos(ca)) * degrees, 2f * acos(ca) * degrees - 360f, false)
    else if (flare == 0f) lineTo(from.x, from.y)
    close()
}

// Fills the corners between the trail's strands. A ball rolls along every outline from outside. Where the full ball
// does not fit, its place keeps a smaller one, down to none, and the fill is what no ball reaches. A ball's radius
// follows the room at its place steadily, so the fill moves only a little when the outlines do.
// The ball passes the small sizes within a little room, so a trail at rest has no small holes.
private const val gooBall = 14.1f / fingerCapRadius    // the full ball, in finger cap radii
private const val gooClosed = 10.55f / fingerCapRadius // the room at which a place closes
private const val gooWide = 11.55f / fingerCapRadius   // the room at which the ball is past the small sizes
private const val gooSmall = 8.2f / fingerCapRadius    // the ball there
private const val gooLeast = .15f                      // the least ball that stays open, in balls
private const val gooFade = .2f                         // the soft edge of a passed letter, in balls
private const val gooPassed = .35f                      // the closing sizes beside a passed letter
private const val gooOver = .25f                       // how far the fill of a closed place passes its middle, in balls
// What an end of the fill rests on besides a ball: nothing, or the outline itself.
private const val none = -1
private const val rim = -2
private const val sideSteps = 20
private const val arcSteps = 28
private const val gooSteps = 4 * sideSteps + 2 * arcSteps

// A strand with both its end circles, in the frame of its axis: the side is two cubics that meet at the neck.
private class GooShape {
    var fx = 0f; var fy = 0f; var ax = 1f; var ay = 0f; var length = 0f
    var ra = 0f; var rb = 0f; var turnA = 0f; var turnB = 0f
    // The far end of the finger's tail is not a letter.
    var toLetter = true
    val side = FloatArray(16)
    // Outline samples: place, point, outward normal, room for the ball (negative under another shape) and its soft radius.
    val place = FloatArray(gooSteps)
    val at = FloatArray(4 * gooSteps)
    val room = FloatArray(gooSteps)
    val soft = FloatArray(gooSteps)
    val free = BooleanArray(gooSteps)
}

private class Goo {
    private val pool = ArrayList<GooShape>()
    var shapes = 0
    // The greatest ball, set for the frame.
    var ball = 0f
    private var balls = FloatArray(96)
    private var size = 0
    private val run = FloatArray(2 * (gooSteps + 2))
    private var x = 0f; private var y = 0f; private var nx = 0f; private var ny = 0f
    private var bx = 0f; private var by = 0f; private var vx = 0f; private var vy = 0f; private var wx = 0f; private var wy = 0f
    private var gx = 0f; private var gy = 0f
    private var fit = 0f; private var soft = 0f; private var free = false

    fun strand(from: Offset, axis: Offset, length: Float, ra: Float, rb: Float, ca: Float, cb: Float): GooShape {
        if (shapes == pool.size) pool.add(GooShape())
        val s = pool[shapes++]
        s.fx = from.x; s.fy = from.y; s.ax = axis.x; s.ay = axis.y; s.length = length
        s.toLetter = true; s.ra = ra; s.rb = rb; s.turnA = acos(ca); s.turnB = PI.toFloat() - acos(cb)
        return s
    }

    // A circle alone, where a strand is still inside it.
    fun circle(center: Offset, r: Float) { strand(center, Offset(1f, 0f), 0f, r, r, 1f, 1f) }

    fun cubic(s: GooShape, i: Int, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        val c = s.side
        c[i] = x0; c[i + 1] = y0; c[i + 2] = x1; c[i + 3] = y1; c[i + 4] = x2; c[i + 5] = y2; c[i + 6] = x3; c[i + 7] = y3
    }

    private fun bezier(c: FloatArray, i: Int, t: Float) {
        val u = 1f - t
        bx = u * u * u * c[i] + 3f * u * u * t * c[i + 2] + 3f * u * t * t * c[i + 4] + t * t * t * c[i + 6]
        by = u * u * u * c[i + 1] + 3f * u * u * t * c[i + 3] + 3f * u * t * t * c[i + 5] + t * t * t * c[i + 7]
        vx = 3f * (u * u * (c[i + 2] - c[i]) + 2f * u * t * (c[i + 4] - c[i + 2]) + t * t * (c[i + 6] - c[i + 4]))
        vy = 3f * (u * u * (c[i + 3] - c[i + 1]) + 2f * u * t * (c[i + 5] - c[i + 3]) + t * t * (c[i + 7] - c[i + 5]))
        wx = 6f * (u * (c[i + 4] - 2f * c[i + 2] + c[i]) + t * (c[i + 6] - 2f * c[i + 4] + c[i + 2]))
        wy = 6f * (u * (c[i + 5] - 2f * c[i + 3] + c[i + 1]) + t * (c[i + 7] - 2f * c[i + 5] + c[i + 3]))
    }

    // The outline point and its outward normal at a place in samples: side a to b, circle b, side b to a, circle a.
    private fun at(s: GooShape, place: Float) {
        val u = if (place < 0f) place + gooSteps else if (place >= gooSteps) place - gooSteps else place
        val half = 2 * sideSteps
        var px = 0f; var py = 0f; var mx = 1f; var my = 0f
        val b = u >= half && u < half + arcSteps
        if (b || u >= gooSteps - arcSteps || s.length == 0f) {
            val t = if (b) (u - half) / arcSteps else ((u - gooSteps + arcSteps) / arcSteps).coerceAtLeast(0f)
            val angle = if (s.length == 0f) -2f * PI.toFloat() * u / gooSteps
                else if (b) s.turnB * (1f - 2f * t) else -s.turnA + (2f * s.turnA - 2f * PI.toFloat()) * t
            mx = cos(angle); my = sin(angle)
            px = (if (b) s.length else 0f) + (if (b) s.rb else s.ra) * mx
            py = (if (b) s.rb else s.ra) * my
        } else {
            val k = if (u < half) u / sideSteps else (gooSteps - arcSteps - u) / sideSteps
            val sign = if (u < half) 1f else -1f
            // Both cubics run from a rim to the neck.
            bezier(s.side, if (k <= 1f) 0 else 8, if (k <= 1f) k else 2f - k)
            val length = sqrt(vx * vx + vy * vy) * if (vx < 0f) -1f else 1f
            px = bx; py = sign * by; mx = -vy / length; my = sign * vx / length
        }
        x = s.fx + s.ax * px - s.ay * py
        y = s.fy + s.ay * px + s.ax * py
        nx = s.ax * mx - s.ay * my
        ny = s.ay * mx + s.ax * my
    }

    // The signed distance from a point to a shape, with the outward normal (gx, gy) there; `limit` if it is greater.
    private fun near(s: GooShape, px: Float, py: Float, limit: Float): Float {
        val qx = (px - s.fx) * s.ax + (py - s.fy) * s.ay
        val across = (py - s.fy) * s.ax - (px - s.fx) * s.ay
        val qy = abs(across)
        val most = maxOf(s.ra, s.rb) + limit
        if (qy > most || qx < -most || qx > s.length + most) return limit
        val da = sqrt(qx * qx + qy * qy)
        val db = sqrt((qx - s.length) * (qx - s.length) + qy * qy)
        val b = db - s.rb < da - s.ra
        var best = if (b) db - s.rb else da - s.ra
        val d = maxOf(if (b) db else da, 1e-6f)
        var mx = (if (b) qx - s.length else qx) / d
        var my = qy / d
        val c = s.side
        if (s.length > 0f && qx > minOf(c[0], c[8]) - most && qy - maxOf(c[1], c[9]) < minOf(best, limit)) {
            var i = if (qx < c[6]) 0 else 8
            var t = ((qx - c[i]) / (c[i + 6] - c[i])).coerceIn(0f, 1f)
            for (step in 0..5) {
                bezier(c, i, t)
                // A step past the neck goes on along the other cubic.
                val speed = vx * vx + vy * vy
                val bend = speed - (qx - bx) * wx - (qy - by) * wy
                val move = ((qx - bx) * vx + (qy - by) * vy) / maxOf(bend, .3f * speed)
                t += move
                if (t > 1f) { i = 8 - i; t = (2f - t).coerceAtLeast(0f) } else if (abs(move) < .002f) break
                t = t.coerceAtLeast(0f)
            }
            if (t > 0f) {
                bezier(c, i, t)
                val length = sqrt(vx * vx + vy * vy) * if (vx < 0f) -1f else 1f
                val along = ((qy - by) * vx - (qx - bx) * vy) / length
                if (along < best) { best = along; mx = -vy / length; my = vx / length }
            }
        }
        if (best >= limit) return limit
        if (across < 0f) my = -my
        gx = s.ax * mx - s.ay * my
        gy = s.ay * mx + s.ax * my
        return best
    }

    // How far a point is on the blob of a letter where the other shape does not end, from 0 to 1 with a soft edge:
    // the other shape only passes that letter.
    private fun passes(s: GooShape, px: Float, py: Float, other: GooShape): Float {
        fun foreign(cx: Float, cy: Float, r: Float): Float {
            fun ends(x: Float, y: Float) = abs(x - cx) < 1f && abs(y - cy) < 1f
            if (ends(other.fx, other.fy) ||
                other.toLetter && ends(other.fx + other.ax * other.length, other.fy + other.ay * other.length)) return 0f
            val out = sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy)) - r
            return (1f - out / (gooFade * ball)).coerceIn(0f, 1f)
        }
        val from = foreign(s.fx, s.fy, s.ra)
        return if (s.toLetter) maxOf(from, foreign(s.fx + s.ax * s.length, s.fy + s.ay * s.length, s.rb)) else from
    }

    // Shrinks the ball that rests on the outline of shape i at a place until it only touches the other shapes.
    private fun roll(i: Int, place: Float) {
        val s = pool[i]
        at(s, place)
        fit = 0f; soft = -1f; free = false
        for (j in 0 until shapes) if (j != i) fit = minOf(fit, near(pool[j], x, y, 0f))
        if (fit < -.02f) return
        var r = ball
        var passed = 0f
        for (step in 0..7) {
            var least = r - .02f
            var mx = 0f; var my = 0f
            for (j in 0 until shapes) if (j != i) {
                val d = near(pool[j], x + r * nx, y + r * ny, least)
                // An outline that goes on almost straight into another one is not a wall.
                if (d < least && (gx * nx + gy * ny < .995f || d < r - .05f * ball)) {
                    least = d; mx = gx; my = gy
                    passed = maxOf(passes(s, x, y, pool[j]), passes(pool[j], x + r * nx - d * gx, y + r * ny - d * gy, s))
                }
            }
            if (least >= r - .02f) break
            val qx = r * nx - least * mx
            val qy = r * ny - least * my
            val along = qx * nx + qy * ny
            if (along <= 1e-6f) break
            r = minOf(r, (qx * qx + qy * qy) / (2f * along))
        }
        fit = r
        free = r > ball - .02f
        // Beside a passed letter only a far narrower place closes.
        val k = 1f - (1f - gooPassed) * passed
        val small = k * gooSmall / gooBall * ball
        val closed = k * gooClosed / gooBall * ball
        val wide = k * gooWide / gooBall * ball
        soft = if (free) r
            else if (r < wide) small * (r - closed) / (wide - closed)
            else r - (wide - small) * ((ball - r) / (ball - wide)).pow(2)
        if (soft < gooLeast * ball) soft = -1f
    }

    private fun keep(r: Float) {
        if (r <= 0f) return
        if (size + 3 > balls.size) balls = balls.copyOf(2 * balls.size)
        balls[size++] = x + fit * nx
        balls[size++] = y + fit * ny
        balls[size++] = r
    }

    fun join(path: Path) {
        if (shapes < 2) return
        size = 0
        for (i in 0 until shapes) {
            val s = pool[i]
            for (k in 0 until gooSteps) {
                roll(i, k.toFloat())
                put(s, k, k.toFloat())
            }
            // A corner between two shapes can lie between two samples: the sample under the other shape moves to it.
            for (k in 0 until gooSteps) {
                val next = (k + 1) % gooSteps
                if (s.room[k] >= 0f == s.room[next] >= 0f) continue
                val under = if (s.room[k] < 0f) k else next
                if (!s.free[if (under == k) next else k]) continue
                var low = s.place[k]
                var high = if (next > 0) s.place[next] else s.place[0] + gooSteps
                repeat(9) {
                    val middle = (low + high) / 2f
                    roll(i, middle)
                    if (fit < 0f == (under == k)) low = middle else high = middle
                }
                val place = if (under == k) high else low
                roll(i, place)
                if (fit >= 0f && !free) put(s, under, if (under == 0 && place > 1f) place - gooSteps else place)
            }
            for (k in 0 until gooSteps) {
                val next = (k + 1) % gooSteps
                // Where the ball shrinks fast, the samples alone would leave a wavy edge.
                if (s.room[k] >= 0f && s.room[next] >= 0f && !s.free[k] && !s.free[next] && maxOf(s.soft[k], s.soft[next]) > 0f &&
                    abs(s.soft[k] - s.soft[next]) > .04f * ball) {
                    val to = if (next > 0) s.place[next] else s.place[0] + gooSteps
                    for (t in 1..6) { roll(i, s.place[k] + (to - s.place[k]) * t / 7f); keep(soft) }
                }
                if (s.room[k] >= 0f && s.room[next] >= 0f && s.free[k] != s.free[next]) { edge(i, k); keep(fit) }
                val before = s.room[(k + gooSteps - 1) % gooSteps]
                if (s.room[k] >= maxOf(before, s.room[next], -.2f * ball) && !s.free[k]) top(i, k)
            }
        }
        for (i in 0 until shapes) {
            val s = pool[i]
            fun blocked(k: Int) = s.room[k % gooSteps] >= 0f && !s.free[k % gooSteps]
            for (k in 0 until gooSteps) if (!blocked(k) && blocked(k + 1)) {
                var n = 1
                while (blocked(k + n + 1)) n++
                fill(path, i, k, n)
            }
        }
    }

    private fun put(s: GooShape, k: Int, place: Float) {
        s.place[k] = place
        s.at[4 * k] = x; s.at[4 * k + 1] = y; s.at[4 * k + 2] = nx; s.at[4 * k + 3] = ny
        s.room[k] = fit; s.soft[k] = soft; s.free[k] = free
        if (!free) keep(soft)
    }

    // Stops between sample k and the next one, where the blocked run starts or ends: at the last place where the full
    // ball still fits or, if the outline goes under another shape there, at the crossing.
    private fun edge(i: Int, k: Int) {
        val before = pool[i].room[k] >= 0f && !pool[i].free[k]
        var low = pool[i].place[k]
        var high = if (k + 1 < gooSteps) pool[i].place[k + 1] else pool[i].place[0] + gooSteps
        repeat(9) {
            val middle = (low + high) / 2f
            roll(i, middle)
            if ((fit >= 0f && !free) == before) low = middle else high = middle
        }
        roll(i, if (before) high else low)
        if (fit < 0f) roll(i, if (before) low else high)
    }

    // Moves a sample to the place of the greatest ball around it, also into a gap that lies between two samples.
    private fun top(i: Int, k: Int) {
        var low = k - .5f; var high = k + .5f
        repeat(12) {
            val third = (high - low) / 3f
            roll(i, low + third); val a = fit
            roll(i, high - third)
            if (a < fit) low += third else high -= third
        }
        roll(i, (low + high) / 2f)
        // Where the full ball fits, the sample stays: the fill beside the ball needs it.
        if (free) keep(fit) else if (fit >= pool[i].room[k]) put(pool[i], k, (low + high) / 2f)
    }

    // Fills between the outline and the balls over n blocked samples after sample k.
    private fun fill(path: Path, i: Int, k: Int, n: Int) {
        val s = pool[i]
        val deep = .03f * ball
        var hx = 0f; var hy = 0f; var ux = 0f; var uy = 0f
        var on = none
        for (m in 0..n + 1) {
            val e = (k + m) % gooSteps
            if (m in 1..n) {
                x = s.at[4 * e]; y = s.at[4 * e + 1]; nx = s.at[4 * e + 2]; ny = s.at[4 * e + 3]
                fit = s.room[e]; soft = s.soft[e]; free = false
            } else edge(i, if (m == 0) e else (e + gooSteps - 1) % gooSteps)
            run[2 * m] = x - deep * nx
            run[2 * m + 1] = y - deep * ny
            // The height of the fill: up to the middle of the place and a little over it, or to the first ball.
            var h = 0f
            var hit = if (free) rim else none
            if (!free) {
                h = fit + if (soft < 0f) gooOver * ball else 0f
                for (b in 0 until size step 3) {
                    val cx = balls[b] - x
                    val cy = balls[b + 1] - y
                    val along = cx * nx + cy * ny
                    val chord = balls[b + 2] * balls[b + 2] - cx * cx - cy * cy + along * along
                    if (chord <= 0f) continue
                    val half = sqrt(chord)
                    if (along + half > 0f && along - half < h) { h = maxOf(0f, along - half); hit = b }
                }
            }
            // An end on the outline would only touch it, which breaks the union of the contours: it goes a little under.
            if (hit == rim) h = -.0003f * ball
            x += h * nx
            y += h * ny
            // The direction from the ball's centre, across the outline of the fill.
            var wx = -nx
            var wy = -ny
            if (hit >= 0) { wx = (x - balls[hit]) / balls[hit + 2]; wy = (y - balls[hit + 1]) / balls[hit + 2] }
            if (m == 0) { path.moveTo(run[0], run[1]); path.lineTo(x, y) }
            else if (on != none && hit != none) curve(path, hx, hy, ux, uy, x, y, wx, wy)
            else {
                // Both sides of a closed place go over the front of the same ball, the nearest to its middle.
                if (maxOf(on, hit) >= 0) {
                    val px = if (on >= 0) x else hx
                    val py = if (on >= 0) y else hy
                    val b = nearest(px, py)
                    val d = maxOf(1e-6f, sqrt((px - balls[b]) * (px - balls[b]) + (py - balls[b + 1]) * (py - balls[b + 1])))
                    val vx = (px - balls[b]) / d
                    val vy = (py - balls[b + 1]) / d
                    val fx = balls[b] + balls[b + 2] * vx
                    val fy = balls[b + 1] + balls[b + 2] * vy
                    if (on >= 0) curve(path, hx, hy, ux, uy, fx, fy, vx, vy)
                    else { path.lineTo(fx, fy); curve(path, fx, fy, vx, vy, x, y, wx, wy) }
                }
                path.lineTo(x, y)
            }
            hx = x; hy = y; ux = wx; uy = wy; on = hit
        }
        for (m in n + 1 downTo 1) path.lineTo(run[2 * m], run[2 * m + 1])
        path.close()
    }

    // The kept ball whose edge is nearest to a point that no ball covers.
    private fun nearest(px: Float, py: Float): Int {
        var best = 0
        var most = -1e9f
        for (b in 0 until size step 3) {
            val reach = balls[b + 2] - sqrt((px - balls[b]) * (px - balls[b]) + (py - balls[b + 1]) * (py - balls[b + 1]))
            if (reach > most) { most = reach; best = b }
        }
        return best
    }

    // A smooth way between two points that crosses the given directions at both ends squarely.
    private fun curve(path: Path, px: Float, py: Float, ux: Float, uy: Float, x: Float, y: Float, wx: Float, wy: Float) {
        val dx = x - px
        val dy = y - py
        val handle = sqrt(dx * dx + dy * dy) / (1.5f + 1.5f * sqrt((1f + (ux * wx + uy * wy).coerceIn(-1f, 1f)) / 2f))
        val a = if (uy * dx - ux * dy < 0f) -handle else handle
        val b = if (wy * dx - wx * dy < 0f) -handle else handle
        path.cubicTo(px + a * uy, py - a * ux, x - b * wy, y + b * wx, x, y)
    }
}

private fun Path.joinPath(goo: Goo, ball: Float) {
    goo.ball = ball
    goo.join(this)
}
