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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

private data class Input(val stamp: Stamp, val word: String? = null, val reply: ((Int, Trace) -> Unit)? = null)
private data class Points(val id: Int = 0, val value: Int = 0, val rare: Boolean = false)
private class HpGain(val fraction: Double)

@Composable
internal fun BloomScreen(
    engine: Engine, store: ProgressStore, now: () -> Long, monotonic: () -> Long, bootCount: () -> Int?, home: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var boot by remember { mutableStateOf<Int?>(null) }
    val clock by rememberUpdatedState { Stamp(now(), monotonic(), boot) }
    val sampled = clock()
    val queue = remember(attempt) { Channel<Input>(Channel.UNLIMITED) }
    val state = remember(attempt) { mutableStateOf<BloomSave?>(null) }
    val points = remember(attempt) { mutableStateOf(Points()) }
    val hpGain = remember(attempt) { mutableStateOf<HpGain?>(null) }
    var failed by remember(attempt) { mutableStateOf(false) }
    val ready by remember(state) { derivedStateOf { state.value != null } }

    LaunchedEffect(queue, engine) {
        boot = withContext(Dispatchers.IO) { bootCount() }
        val start = clock()
        val loaded = withContext(Dispatchers.Default) {
            runCatching {
                val saved = store.bloom()
                (saved ?: BloomSave(BloomRun.start(engine, start.wall, start.wall), start)) to (saved == null)
            }
        }
        val (initial, fresh) = loaded.getOrElse { failed = true; return@LaunchedEffect }
        suspend fun publish(save: BloomSave, previous: BloomSave?, acknowledge: (() -> Unit)? = null): Boolean {
            val stored = if (save == previous) save else coroutineScope {
                val confirmed = acknowledge?.let { CompletableDeferred<BloomSave?>() }
                // Publish the durable confirmation while IO finishes the save under its lock.
                val write = async(Dispatchers.IO) {
                    store.saveBloom(save, previous?.run?.ended == null && save.run.ended != null,
                        confirmed = confirmed?.let { signal -> { signal.complete(it) } })
                        .also { confirmed?.complete(it) }
                }
                confirmed?.await()?.let {
                    acknowledge?.invoke()
                    state.value = it
                }
                write.await()
            }
            state.value = stored
            if (stored == null) failed = true
            return stored != null
        }
        val time = clock()
        if (!publish(initial.update(initial.run.advance(initial.time(time)), time), initial.takeUnless { fresh }))
            return@LaunchedEffect

        for (input in queue) {
            val current = checkNotNull(state.value)
            val run = current.run
            if (run.ended != null) break
            val at = current.time(input.stamp)
            val word = input.word
            if (word == null) {
                publish(current.update(run.advance(at), input.stamp), current)
                continue
            }
            val (next, event, rare) = withContext(Dispatchers.Default) {
                val text = word.lowercase()
                val (next, event) = run.submit(engine, text, at)
                Triple(next, event, event.trace is Trace.Grid && text !in run.found && engine.wordRank(text) >= 10_000)
            }
            val save = current.update(next, input.stamp)
            fun respond() {
                input.reply?.invoke(run.stage.stage, event.trace)
                if (event.points > 0) points.value = Points(points.value.id + 1, event.points, rare)
                val restored = next.hp - run.advance(at).hp
                if (restored > 0) hpGain.value = HpGain(restored)
            }
            val accepted = next.found != run.found || event.trace is Trace.Grid
            if (!publish(save, current, if (accepted) ::respond else null)) break
            if (!accepted) respond()
        }
    }
    if (!ready) return Loading(if (failed) R.string.bloom_unavailable else R.string.loading)

    val lifecycle = activityLifecycle()
    fun tick() { queue.trySend(Input(clock())) }
    LaunchedEffect(sampled, queue) { tick() }
    DisposableEffect(lifecycle, queue) {
        observe(lifecycle) { if (it == Lifecycle.Event.ON_RESUME || it == Lifecycle.Event.ON_PAUSE) tick() }
    }
    LaunchedEffect(lifecycle, queue) {
        while (state.value?.run?.ended == null) {
            delay(125)
            if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false) tick()
        }
    }
    BloomContent(engine, state, points, hpGain, store, home, again = { store.clearBloom(); attempt++ }) { word, reply ->
        queue.trySend(Input(clock(), word, reply))
    }
}

@Composable
private fun BloomContent(
    engine: Engine, runState: State<BloomSave?>, points: State<Points>, hpGain: State<HpGain?>, store: ProgressStore,
    home: () -> Unit, again: () -> Unit, submit: (String, (Int, Trace) -> Unit) -> Unit,
) {
    val save = runState.value ?: return
    val run = save.run
    val p = rememberPalette(Tier.EXPERT.ordinal)
    val end = run.ended
    val showRule = remember(store, engine) { store.showRuleOnBoard(engine.language) }
    if (end == null) {
        val stage = run.stage
        val level = remember(stage) {
            with(stage) { Level(Tier.EXPERT, wheel, wheel, words, emptyList(), emptyList(), 0.0, this.stage, ops) }
        }
        val progress = remember(stage, run.solved, run.found) {
            val bonus = (run.found - stage.used.toSet() - save.retired).sorted()
            val (hidden, listed) = bonus.partition {
                // A bonus may use letters from an earlier wheel.
                engine.classify(level.copy(wheel = it), it, emptySet()) == Trace.Hidden
            }
            mutableStateOf(GameProgress(run.solved.flatMapTo(mutableSetOf()) { stage.words[it].cells() },
                bonus = listed.map { it.uppercase() }, hidden = hidden.map { it.uppercase() }))
        }
        PlayGame(level, Modifier.testTag("game"), progress, hud = { BloomHud(run, points.value, hpGain.value, p) },
            bloomReset = stage.kind == BloomKind.RESET, showRule = showRule) { word, _, respond ->
            submit(word) { evaluatedStage, trace ->
                respond(if (evaluatedStage != stage.stage && trace is Trace.Grid) Trace.Found else trace)
            }
        }
    } else {
        BackHandler(onBack = home)
        Page("bloom-result", p) {
            val scores = remember(run) { store.bloomScores() }
            Label(stringResource(R.string.bloom), 30, p.ink, bold = true)
            Label(run.score.toString(), 30, p.ink, Modifier.testTag("score"), bold = true)
            Label(stringResource(R.string.bloom_best, scores.firstOrNull()?.score ?: run.score), 18, p.muted, Modifier.testTag("best"))
            if (save.personalBest) {
                val feedback = rememberFeedback()
                LaunchedEffect(run.seed) { feedback(Beat.Win, 0) }
                val pop = eventMotion(run.seed, .7f, 1f, spring(.48f, 430f))
                Label(stringResource(R.string.bloom_personal_best), 20, p.strong, Modifier.graphicsLayer { uniformScale(pop.value) }, bold = true)
            }
            Label(stringResource(R.string.bloom_stage, run.stage.stage), 17, p.ink, Modifier.testTag("stage"))
            val words = pluralStringResource(R.plurals.words, run.words, run.words)
            Label(words, 17, p.ink)
            Label(stringResource(R.string.bloom_longest, run.longest.uppercase().ifEmpty { "–" }), 17, p.ink, multiline = true)
            Label(stringResource(R.string.bloom_best_flow, (run.bestFlow * 100).roundToInt()), 17, p.ink)
            val seconds = ((end - run.startedAt) / 1000).coerceAtLeast(0)
            Label(stringResource(R.string.bloom_time, seconds.minutesSeconds()), 17, p.ink)
            ShareMenu(p, stringResource(R.string.bloom_share, run.score,
                stringResource(R.string.bloom_stage, run.stage.stage), words))
            Menu("bloom-again", stringResource(R.string.bloom_again), p, onClick = again)
            Menu("home", stringResource(R.string.home), p, onClick = home)
            if (scores.isNotEmpty()) Label(stringResource(R.string.bloom_scores), 21, p.ink, bold = true)
            val datePattern = stringResource(R.string.score_date_pattern)
            val locale = LocalResources.current.configuration.locales[0]
            val dateFormat = remember(datePattern, locale) { DateTimeFormatter.ofPattern(datePattern, locale) }
            scores.forEachIndexed { i, entry ->
                val date = runCatching { LocalDate.parse(entry.date).format(dateFormat) }.getOrDefault(entry.date)
                Label(stringResource(R.string.bloom_score_date, entry.score, date), 16, p.ink, Modifier.testTag("bloom-top:$i"))
            }
        }
    }
}

@Composable
private fun BloomHud(run: BloomRun, points: Points, gain: HpGain?, p: Palette) {
    val hp = run.hp.toFloat()
    val gauge = tween<Float>(125, easing = LinearEasing)
    val fill = remember { Animatable(hp) }
    LaunchedEffect(hp) {
        if (hp != fill.value) fill.animateTo(hp, if (hp > fill.value) spring(.84f, 700f) else gauge)
    }
    val recovery = remember(gain) { Animatable(if (gain == null) 1f else 0f) }
    if (gain != null) LaunchedEffect(recovery) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) delay(500)
        recovery.animateTo(1f, tween(500, easing = LinearEasing))
    }
    val showGain by remember(recovery) { derivedStateOf { recovery.value < 1f } }
    val flow by animateFloatAsState(run.flow.toFloat(), gauge)
    val score by animateIntAsState(run.score, tween(300))
    val pulse = remember { Animatable(0f) }
    val beat = if (hp > 0f && hp <= .25f) (run.at - run.startedAt) / 850 else -1
    val view = LocalView.current
    val haptics = LocalGameSettings.current.haptics
    if (beat >= 0) LaunchedEffect(beat, haptics) {
        if (haptics) view.performHapticFeedback(softTick)
        pulse.snapTo(1f)
        pulse.animateTo(0f, tween(475))
    }
    val float = eventMotion(points.id.takeIf { points.value > 0 }, 0f, 1f, tween(600))

    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Label(stringResource(R.string.bloom_stage, run.stage.stage), 16, p.ink, Modifier.testTag("stage"), bold = true)
                Box(contentAlignment = Alignment.CenterEnd) {
                    Label(score.toString(), 20, p.ink, Modifier.testTag("score"), bold = true)
                    if (points.value > 0) Label(stringResource(if (points.rare) R.string.bloom_rare_points else R.string.bloom_points, points.value), 14, p.strong,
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
                val filled = Size(size.width * fill.value.coerceIn(0f, 1f), size.height)
                drawRoundRect(p.surface, cornerRadius = radius)
                drawRoundRect(p.accent, size = filled, cornerRadius = radius)
                if (pulse.value > 0f) drawRoundRect(p.strong, size = filled, cornerRadius = radius, alpha = pulse.value * .65f)
                val brighten = (1f - recovery.value * 2f).coerceAtLeast(0f)
                if (brighten > 0f) drawRoundRect(Color.White, size = filled, cornerRadius = radius, alpha = brighten * .35f)
                val baseline = size.height - 1.dp.toPx()
                drawLine(p.strong, Offset(0f, baseline), Offset(size.width * flow, baseline), strokeWidth = 2.dp.toPx())
            }
        }
        if (showGain && gain != null) {
            val locale = LocalResources.current.configuration.locales[0]
            val percent = remember(locale, gain) {
                NumberFormat.getPercentInstance(locale).apply {
                    if (gain.fraction < .005) maximumFractionDigits = 2
                }.format(gain.fraction)
            }
            Label("+$percent", 14, p.ink, Modifier.align(Alignment.BottomCenter).graphicsLayer {
                alpha = ((1f - recovery.value) * 1.25f).coerceAtMost(1f)
                translationY = -8.dp.toPx() - 14.dp.toPx() * recovery.value
            }, bold = true)
        }
    }
}
