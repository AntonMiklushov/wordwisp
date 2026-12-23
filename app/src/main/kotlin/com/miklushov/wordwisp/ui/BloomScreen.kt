package com.miklushov.wordwisp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.drop

private data class Input(
    val stamp: Stamp, val word: String? = null, val reply: ((Int, Trace) -> Unit)? = null,
    val pause: Boolean = false, val restart: Boolean = false, val pick: Pick? = null, val touch: Gesture? = null,
)
/** A hint for [cell] of [stage]; [reply] says whether it opened and whether that cleared the stage. */
private class Pick(val cell: Cell, val stage: Int, val reply: (Boolean, Boolean) -> Unit)
/** A run's points; [rareAt] is the total right after its last rare word. */
private data class Points(val seed: Long = 0, val total: Int = 0, val rareAt: Int = 0)
/** [total] sums this run's changes, so the bar misses none when a newer one replaces an unread one; [gained] and [lost] sum them apart for the labels. */
private class HpChange(val seed: Long, val from: Double, val fraction: Double, val total: Double, val gained: Double, val lost: Double)
private const val TICK_MS = 250L

/** The HP label of one sign: what it shows, and its own fade. */
private class HpLabel(val amount: Double) {
    val recovery = Animatable(if (amount > 0) 0f else 1f)
}

/** [sum] is this run's total of one sign, so only a change of that sign starts a new label. */
@Composable
private fun rememberHpLabel(sum: Double?, applied: Double): HpLabel {
    val label = remember(sum) { HpLabel(if (sum == null) 0.0 else sum - applied) }
    if (label.amount > 0) LaunchedEffect(label) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) delay(500)
        label.recovery.animateTo(1f, tween(500, easing = LinearEasing))
    }
    return label
}

@Composable
internal fun BloomScreen(
    engine: Engine, store: ProgressStore, now: () -> Long, monotonic: () -> Long, bootCount: () -> Int?,
    home: () -> Unit, dismiss: () -> Unit, tier: Tier = Tier.MEDIUM,
    // [engine] is the folded one; a run with ё loads its own.
    engines: suspend (String) -> Engine = { error("No engine for $it") },
) {
    // Set on the main thread before the state holds a run with ё.
    val yoEngine = remember { mutableStateOf<Engine?>(null) }
    suspend fun engineFor(yo: Boolean) = if (!yo) engine else yoEngine.value ?: engines("ru-yo").also { yoEngine.value = it }
    fun engineOf(run: BloomRun) = if (run.yo) checkNotNull(yoEngine.value) else engine
    val menu = remember { GameMenuState() }
    val chaotic = LocalGameSettings.current.chaos
    var restarting by remember { mutableStateOf(false) }
    var restarted by remember { mutableStateOf(false) }
    var boot by remember { mutableStateOf<Int?>(null) }
    val clock by rememberUpdatedState { Stamp(now(), monotonic(), boot) }
    val queue = remember { Channel<Input>(Channel.UNLIMITED) }
    val state = remember { mutableStateOf<BloomSave?>(null) }
    val points = remember { mutableStateOf(Points()) }
    val hpChange = remember { mutableStateOf<HpChange?>(null) }
    // The run Start over replaces: its board stays on screen until it has faded out.
    val leaving = remember { mutableStateOf<BloomSave?>(null) }
    var failed by remember { mutableStateOf(false) }
    val ready by remember(state) { derivedStateOf { state.value != null } }
    val live by remember(state) { derivedStateOf { state.value?.run?.ended == null } }

    LaunchedEffect(queue) {
        boot = withContext(Dispatchers.IO) { bootCount() }
        val (initial, fresh) = try {
            val saved = withContext(Dispatchers.Default) { store.bloom() }
            val own = engineFor(saved?.run?.yo ?: (store.newDictionary() == "ru-yo"))
            // Stamped after the engine is there, so its load drains no new run.
            val stamp = clock()
            (saved ?: withContext(Dispatchers.Default) {
                BloomSave(BloomRun.start(own, stamp.wall, stamp.wall, tier, chaotic), stamp)
            }) to (saved == null)
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) {
            failed = true
            return@LaunchedEffect
        }
        var persisted = initial.takeUnless { fresh }
        // [before] runs on the writer, ahead of the save: no hop back to this thread comes between the two.
        suspend fun publish(save: BloomSave, acknowledge: (() -> Unit)? = null, before: suspend () -> Boolean = { true }): Boolean {
            val stored = if (save == persisted) save else coroutineScope {
                val confirmed = acknowledge?.let { CompletableDeferred<BloomSave?>() }
                // A confirmed live word can appear while its checkpoint is being copied.
                val write = async(Dispatchers.IO) {
                    // An old run whose score was not written stays saved: nothing replaces it.
                    if (!before()) return@async null
                    store.saveBloom(save, persisted?.run?.ended == null && save.run.ended != null,
                        confirmed = confirmed?.let { signal -> { signal.complete(it) } })
                        .also { confirmed?.complete(it) }
                }
                confirmed?.await()?.let {
                    acknowledge()
                    state.value = it
                }
                write.await()
            }
            persisted = stored
            state.value = stored
            if (stored == null) {
                failed = true
                // A rejected save answers no submit still queued.
                generateSequence { queue.tryReceive().getOrNull() }.forEach { it.touch?.settle(false) }
            }
            return stored != null
        }
        val time = clock()
        val restored = initial.update(initial.run.advance(initial.time(time)), time)
        if (fresh || (initial.run.ended == null && restored.run.ended != null)) {
            if (!publish(restored)) return@LaunchedEffect
        } else state.value = restored

        for (input in queue) {
            val current = checkNotNull(state.value)
            val run = current.run
            if (input.restart) {
                val (stamp, freshRun) = try {
                    val own = engineFor(store.newDictionary() == "ru-yo")
                    val stamp = clock()
                    val seed = if (stamp.wall == run.seed) stamp.wall + 1 else stamp.wall
                    stamp to withContext(Dispatchers.Default) { BloomRun.start(own, seed, stamp.wall, tier, chaotic) }
                } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) {
                    // The old board stays drawn while the page fades out; its run stays saved.
                    leaving.value = current
                    state.value = null
                    failed = true
                    break
                }
                leaving.value = current
                if (!publish(BloomSave(freshRun, stamp), before = { store.endBloom({ input.stamp }, current) })) {
                    if (run.ended == null) break
                    failed = false
                    persisted = current
                    state.value = current
                    leaving.value = null
                }
                restarting = false
                continue
            }
            if (run.ended != null) {
                input.pick?.reply(false, false)
                input.reply?.invoke(run.stage.stage, Trace.None)
                continue
            }
            // An input queued while an engine was loading is older than the run it meets: it must not turn its clock back.
            val stamp = if (input.stamp.mono < current.stamp.mono) current.stamp else input.stamp
            val at = current.time(stamp)
            val word = input.word
            val pick = input.pick
            if (word == null && pick == null) {
                val save = current.update(run.advance(at), stamp)
                if (input.pause || save.run.ended != null) {
                    if (!publish(save)) break
                } else state.value = save
                continue
            }
            val own = engineOf(run)
            val (next, event, rare) = withContext(Dispatchers.Default) {
                if (word == null) {
                    // A pick made on an earlier board is rejected, even where the new one has an empty cell.
                    val (next, event) = if (pick!!.stage == run.stage.stage) run.hint(own, pick.cell, at)
                        else run.advance(at) to BloomEvent(Trace.None, 0, false)
                    Triple(next, event, false)
                } else {
                    val text = word.lowercase()
                    val (next, event) = run.submit(own, text, at)
                    Triple(next, event, event.trace is Trace.Grid && text !in run.found && next.words > run.words && own.wordRank(text) >= 10_000)
                }
            }
            val save = current.update(next, stamp)
            val opened = pick != null && next != run.advance(at)
            fun respond() {
                input.reply?.invoke(run.stage.stage, event.trace)
                pick?.reply?.invoke(opened, event.cleared)
                if (event.points > 0) {
                    val old = points.value.takeIf { it.seed == next.seed } ?: Points(next.seed)
                    val total = old.total + event.points
                    points.value = Points(next.seed, total, if (rare) total else old.rareAt)
                }
                val before = run.advance(at).hp
                if (next.hp != before) (next.hp - before).let {
                    val sum = hpChange.value?.takeIf { old -> old.seed == next.seed }
                    hpChange.value = HpChange(next.seed, before, it, (sum?.total ?: 0.0) + it,
                        (sum?.gained ?: 0.0) + maxOf(it, 0.0), (sum?.lost ?: 0.0) + maxOf(-it, 0.0))
                }
            }
            val accepted = opened || next.found != run.found || event.trace is Trace.Grid
            if (accepted || next.ended != null) {
                if (!publish(save, if (accepted) ::respond else null)) {
                    input.touch?.settle(false)
                    break
                }
            } else state.value = save
            if (!accepted) respond()
        }
    }
    val lifecycle = activityLifecycle()
    DisposableEffect(lifecycle, queue) {
        observe(lifecycle, dispose = {
            // A Start over still waiting in the queue goes with this page, so the old run is ended here instead.
            state.value?.takeIf { it.run.ended == null }?.let { if (restarting) store.endBloomLater(clock, it) else store.leaveBloom(it) }
        }) { if (it == Lifecycle.Event.ON_PAUSE && live) queue.trySend(Input(clock(), pause = true)) }
    }
    // false: the run cannot be read or written; the page still has its Home.
    Arriving(if (ready) true else if (failed) false else null) { available ->
        if (!available) {
            val p = rememberPalette()
            Page("bloom-unavailable", p, stringResource(R.string.bloom), home) {
                Label(stringResource(R.string.bloom_unavailable), 17, p.muted, multiline = true)
            }
            return@Arriving
        }
        if (live) LaunchedEffect(lifecycle, queue) {
            suspend fun ticks() = coroutineScope {
                var last = clock()
                queue.trySend(Input(last))
                fun tick(stamp: Stamp) {
                    if (stamp.mono - last.mono >= TICK_MS) {
                        last = stamp
                        queue.trySend(Input(stamp))
                    }
                }
                val samples = launch { snapshotFlow { clock() }.drop(1).collect(::tick) }
                while (state.value?.run?.ended == null && lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false) {
                    delay(TICK_MS)
                    tick(clock())
                }
                samples.cancel()
            }
            if (lifecycle == null) ticks() else lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { ticks() }
        }
        // From the Start over tap until the fresh board is composed.
        fun exiting() = restarting || leaving.value != null
        fun restart() {
            if (exiting()) return
            restarting = true
            queue.trySend(Input(clock(), restart = true))
        }
        // The one answer for both the «?» control and a pick.
        fun canHint(): Boolean {
            val run = state.value?.run ?: return false
            return !exiting() && run.ended == null && run.hp > BloomRules.hintCost(run.stage.stage)
        }
        fun hint(pick: Pick) {
            if (canHint()) queue.trySend(Input(clock(), pick = pick)) else pick.reply(false, false)
        }
        val exited = { restarted = true; leaving.value = null }
        BloomContent(::engineOf, state, leaving, points, hpChange, store, menu, exiting(), ::exiting, restarted, exited, dismiss, ::restart, ::canHint, ::hint) { word, reply ->
            if (exiting()) reply((leaving.value ?: checkNotNull(state.value)).run.stage.stage, Trace.None)
            else queue.trySend(Input(clock(), word, reply, touch = gesture))
        }
        GameMenuSheet(rememberPalette(), menu, home, ::restart)
    }
}

@Composable
private fun BloomContent(
    engineOf: (BloomRun) -> Engine, runState: State<BloomSave?>, leaving: State<BloomSave?>, points: State<Points>, hpChange: State<HpChange?>,
    store: ProgressStore, menu: GameMenuState, exiting: Boolean, exitingNow: () -> Boolean, restarted: Boolean, onExited: () -> Unit,
    dismiss: () -> Unit, again: () -> Unit,
    canHint: () -> Boolean, hint: (Pick) -> Unit,
    submit: (String, (Int, Trace) -> Unit) -> Unit,
) {
    val save = leaving.value ?: runState.value ?: return
    val run = save.run
    val engine = engineOf(run)
    val p = rememberPalette()
    val end = run.ended
    // A run that ends on screen fades its board out before the result appears.
    var settled by remember(run.seed) { mutableStateOf(end != null) }
    val boardFade = remember(run.seed) { Animatable(1f) }
    val resultFade = remember(run.seed) { Animatable(1f) }
    val feedback = rememberFeedback()
    if (end != null && !settled && !menu.mounted && !exiting) LaunchedEffect(run.seed) {
        feedback(Beat.End, 0)
        withContext(FadeDuration) { boardFade.animateTo(0f, tween(260)) }
        settled = true
    }
    // Start over and Play again: once the fresh run is saved, the old board or result fades out from where it is.
    if (leaving.value.let { old -> old != null && runState.value.let { it != null && it.run.seed != old.run.seed } }) LaunchedEffect(run.seed) {
        withContext(FadeDuration) {
            if (!settled) boardFade.animateTo(0f, tween(260)) else resultFade.animateTo(0f, tween(150))
        }
        onExited()
    }
    if (end == null || !settled || menu.mounted) {
        val view = LocalView.current
        DisposableEffect(view) {
            // The run has no pause, so the screen must not sleep under it.
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        val stage = run.stage
        // A board composed after a result has faded must not show one full frame before it enters.
        val entry = eventMotion(run.seed.takeIf { restarted }, .45f, 1f, tween(185), initial = if (restarted) .45f else 1f)
        LaunchedEffect(engine, run.seed, stage) {
            withContext(Dispatchers.Default) { engine.bloomNext(run.seed, stage, run.tier, run.chaotic) }
        }
        val level = remember(stage) {
            with(stage) { Level(Tier.EXPERT, wheel, wheel, words, emptyList(), emptyList(), 0.0, this.stage, ops) }
        }
        // One state per stage, so queued traces keep reading the live progress; updated when the run changes.
        val progressState = remember(stage) { mutableStateOf(GameProgress(emptySet())) }
        remember(stage, run.solved, run.found, run.hinted) {
            // A word found before its slot appeared stays a bonus word until the slot is solved.
            val open = stage.words.filterIndexed { index, _ -> index !in run.solved }.map { it.word }
            val bonus = (run.found - (stage.used - open.toSet()).toSet() - save.retired).sorted()
            progressState.value = GameProgress(run.solved.flatMapTo(mutableSetOf()) { stage.words[it].cells() } + run.hinted,
                run.hinted, bonus = bonus.map { it.uppercase() })
        }
        key(run.seed) {
            PlayGame(level, Modifier.testTag("game").graphicsLayer { alpha = entry.value * boardFade.value }, progressState,
                hud = {
                    BloomHud(run, points.value.takeIf { it.seed == run.seed } ?: Points(run.seed),
                        hpChange.value?.takeIf { it.seed == run.seed }, p)
                },
                bloomReset = stage.kind == BloomKind.RESET, bloomMenu = menu,
                canHint = canHint(), engine = engine, onWord = { store.countWord() },
                buyHint = { cell, reply -> hint(Pick(cell, stage.stage, reply)) }) { word, _, respond ->
                submit(word) { evaluatedStage, trace ->
                    respond(if (evaluatedStage != stage.stage && trace is Trace.Grid) Trace.Found else trace)
                }
            }
        }
    } else {
        // Read live: `exiting` is a composition snapshot and lags a Back in the tap's own turn.
        BackHandler {
            if (!exitingNow()) {
                feedback(Beat.Close, 0)
                dismiss()
            }
        }
        val words = pluralStringResource(R.plurals.words, run.words, run.words)
        val stage = stringResource(R.string.bloom_stage, run.stage.stage)
        val entrance = eventMotion(end, 0f, 1f, tween(620, easing = LinearEasing), initial = 0f)
        val unfound = remember(run) {
            run.stage.words.filterIndexed { index, _ -> index !in run.solved }
                .sortedWith(compareBy({ it.r }, { it.c })).map { it.word.uppercase() }
        }
        val definitions = remember { Definitions() }
        // The result stays up, deaf, while Play again fades it out.
        DefinitionLayer(definitions, engine.language, p,
            Modifier.fillMaxSize().deaf(exiting).graphicsLayer { alpha = resultFade.value }, engine) {
        Page("bloom-result", p, stringResource(R.string.bloom) + " · " + run.tier.title(), dismiss, Modifier.align(Alignment.TopCenter).graphicsLayer {
            alpha = (entrance.value * 3f).coerceAtMost(1f)
            translationY = 24.dp.toPx() * (1f - alpha)
        }, scroll = largeFont, tiles = {
            ShareMenu(p, stringResource(R.string.bloom_share, run.score, stage, words), main = false)
            ActionTile("bloom-again", "restart", stringResource(R.string.bloom_again), p, main = true, onClick = again)
        }) {
            val scores = remember(run) { store.bloomScores(run.tier) }
            val date = remember(end) { Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).toLocalDate() }
            if (save.personalBest) LaunchedEffect(run.seed) { feedback(Beat.Best, 0) }
            val pop = eventMotion(run.seed, .7f, 1f, spring(.48f, 430f))
            val points: @Composable () -> Unit = {
                Label((run.score * entrance.value.phase(0, 0f)).roundToInt().toString(), 30, p.ink, Modifier.testTag("score"), bold = true)
                Label(stringResource(R.string.bloom_best, scores.firstOrNull()?.score ?: run.score), 18, p.muted, Modifier.testTag("best"))
                if (save.personalBest) Label(stringResource(R.string.bloom_personal_best), 20, p.strong,
                    Modifier.graphicsLayer { uniformScale(pop.value) }, bold = true)
                Label(stage, 17, p.ink, Modifier.testTag("stage"))
            }
            val details: @Composable () -> Unit = {
                Label(words, 17, p.ink)
                Label(stringResource(R.string.bloom_longest, run.longest.uppercase().ifEmpty { "–" }), 17, p.ink, multiline = true)
                Label(stringResource(R.string.bloom_best_flow, (run.bestFlow * 100).roundToInt()), 17, p.ink)
                val seconds = ((end - run.startedAt) / 1000).coerceAtLeast(0)
                Label(stringResource(R.string.bloom_time, seconds.minutesSeconds()), 17, p.ink)
            }
            PagedBlocks(p, 8.dp) { width, limit ->
                val panels = if (unfound.isEmpty()) emptyList() else wordPanels(unfound, R.string.bloom_not_found, width, limit)
                val dates = bloomDates(scores, BloomScore(run.score, date.toString()))
                val dateParts = dates.parts(width, limit)
                buildList<@Composable () -> Unit> {
                    val gap = Arrangement.spacedBy(8.dp)
                    // A wide, short page has two columns, read left then right.
                    if (width > maxOf(limit, 400.dp)) add { Row(horizontalArrangement = gap) {
                        Column(Modifier.weight(1f), gap) { points() }
                        Column(Modifier.weight(1f), gap) { details() }
                    } } else for (part in listOf(points, details)) add { Column(verticalArrangement = gap) { part() } }
                    for (panel in panels) add {
                        BonusWords(panel, p, Modifier.fillMaxWidth(), scroll = false, wordTag = "unfound-word",
                            title = R.string.bloom_not_found) { feedback(definitions.show(listOf(it)), 0) }
                    }
                    if (scores.isNotEmpty()) {
                        add { BloomHistoryChart(scores, p, entrance, dates = dates, apart = dateParts.isNotEmpty()) }
                        for (part in dateParts) add { dates.Panel(part, p) }
                    }
                }
            }
        }
        if (exiting) TouchShield()
        }
    }
}

@Composable
private fun BloomHud(run: BloomRun, points: Points, change: HpChange?, p: Palette) {
    val hp = run.hp.toFloat()
    val fill = remember { Animatable(0f) }
    val reducedMotion = reducedBoardMotion()
    // Sums before the change the bar last applied.
    var applied by remember {
        mutableStateOf(change?.let { HpChange(it.seed, it.from, 0.0, it.total - it.fraction, it.gained - maxOf(it.fraction, 0.0), it.lost - maxOf(-it.fraction, 0.0)) }
            ?: HpChange(run.seed, 0.0, 0.0, 0.0, 0.0, 0.0))
    }
    // Read before the effect below moves [applied].
    val loss = rememberHpLabel(change?.lost, applied.lost)
    val gain = rememberHpLabel(change?.gained, applied.gained)
    if (change != null) LaunchedEffect(change) {
        fill.snapTo(fill.value + (change.total - applied.total).toFloat())
        applied = change
        withContext(if (reducedMotion) FadeDuration else EmptyCoroutineContext) { fill.animateTo(0f, spring(.84f, 700f)) }
    }
    val showLoss by remember(loss) { derivedStateOf { loss.recovery.value < 1f } }
    val showGain by remember(gain) { derivedStateOf { gain.recovery.value < 1f } }
    val score by animateIntAsState(run.score, tween(300))
    val pulse = remember { Animatable(0f) }
    val band = when {
        hp <= .05f -> 3
        hp <= .1f -> 2
        hp <= .2f -> 1
        else -> 0
    }
    val feedback = rememberFeedback()
    var previousBand by remember { mutableIntStateOf(band) }
    // One owed per crossed band, sounded apart and only while the run lasts.
    val warnings = remember { Channel<Unit>(Channel.UNLIMITED) }
    val over by rememberUpdatedState(run.ended != null)
    LaunchedEffect(warnings) {
        for (warning in warnings) if (!over) {
            feedback(Beat.Warn, 0)
            delay(200)
        }
    }
    LaunchedEffect(band) {
        val crossed = band - previousBand
        previousBand = band
        if (crossed > 0) {
            repeat(crossed) { warnings.trySend(Unit) }
            pulse.snapTo(1f)
            pulse.animateTo(0f, tween(475))
        }
    }
    // One float per drawn batch: what the total gained since the last frame, fixed when it starts.
    val drawn = remember { intArrayOf(points.total) }
    val (gained, rare) = remember(points.total) { points.total - drawn[0] to (points.rareAt > drawn[0]) }
    SideEffect { drawn[0] = points.total }
    val float = eventMotion(points.total.takeIf { gained > 0 }, 0f, 1f, tween(600))

    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Label(stringResource(R.string.bloom_stage, run.stage.stage), 16, p.ink, Modifier.testTag("stage"), bold = true)
                Box(contentAlignment = Alignment.CenterEnd) {
                    Label(score.toString(), 20, p.ink, Modifier.testTag("score"), bold = true)
                    if (gained > 0) Label(stringResource(if (rare) R.string.bloom_rare_points else R.string.bloom_points, gained), 14, p.strong,
                        Modifier.offset(x = (-34).dp).graphicsLayer {
                            alpha = 1f - float.value
                            translationY = (10.dp.toPx()) * (1f - 2f * float.value)
                        })
                }
            }
            val hpDescription = stringResource(R.string.bloom_hp, (hp * 100).roundToInt())
            Canvas(Modifier.fillMaxWidth().height(8.dp).testTag("hp").semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(hp, 0f..1f)
                stateDescription = hpDescription
            }) {
                val radius = CornerRadius(size.height / 2)
                val filled = Size(size.width * (hp - fill.value).coerceIn(0f, 1f), size.height)
                drawRoundRect(p.surface, cornerRadius = radius)
                drawRoundRect(p.accent, size = filled, cornerRadius = radius)
                if (pulse.value > 0f) drawRoundRect(p.strong, size = filled, cornerRadius = radius, alpha = pulse.value * .65f)
                val brighten = (1f - gain.recovery.value * 2f).coerceAtLeast(0f)
                // Gains only: a charge's [from] can lie inside the bar while an earlier charge is still flowing.
                if (change != null && change.fraction > 0 && brighten > 0f) clipRect(left = size.width * change.from.toFloat()) {
                    drawRoundRect(Color.White, size = filled, cornerRadius = radius, alpha = brighten * .35f)
                }
                // The flow line is the foot of the bar's own shape, so it keeps the round corners.
                clipRect(top = size.height - 2.dp.toPx(), right = size.width * run.flow.toFloat()) {
                    drawRoundRect(p.strong, cornerRadius = radius)
                }
            }
        }
        if (showLoss || showGain) {
            val locale = LocalResources.current.configuration.locales[0]
            @Composable fun hpLabel(sign: String, label: HpLabel) = Label(sign + NumberFormat.getPercentInstance(locale).apply {
                if (label.amount < .005) maximumFractionDigits = 2
            }.format(label.amount), 14, p.ink, Modifier.graphicsLayer {
                alpha = ((1f - label.recovery.value) * 1.25f).coerceAtMost(1f)
                translationY = -8.dp.toPx() - 14.dp.toPx() * label.recovery.value
            }, bold = true)
            Row(Modifier.align(Alignment.BottomCenter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showLoss) hpLabel("−", loss)
                if (showGain) hpLabel("+", gain)
            }
        }
    }
}
