package com.miklushov.wordwisp.ui

import android.content.res.AssetManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.io.DataInputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

private data class Input(val stamp: Stamp, val word: String? = null, val reply: ((Int, Trace) -> Unit)? = null)
private data class Points(val id: Int = 0, val value: Int = 0, val rare: Boolean = false)

@Composable
internal fun BloomScreen(
    engine: Engine, store: ProgressStore, now: () -> Long, monotonic: () -> Long, boot: Int, home: () -> Unit,
    rareWord: (String) -> Boolean,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val clock by rememberUpdatedState { Stamp(now(), monotonic(), boot) }
    val sampled = clock()
    val queue = remember(attempt) { Channel<Input>(Channel.UNLIMITED) }
    val state = remember(attempt) { mutableStateOf<BloomSave?>(null) }
    val points = remember(attempt) { mutableStateOf(Points()) }
    var failed by remember(attempt) { mutableStateOf(false) }
    val ready by remember(state) { derivedStateOf { state.value != null } }

    LaunchedEffect(queue, engine) {
        val start = clock()
        val loaded = withContext(Dispatchers.Default) {
            runCatching {
                val saved = store.bloom()
                (saved ?: BloomSave(BloomRun.start(engine, start.wall, start.wall), start)) to (saved == null)
            }
        }
        val (initial, fresh) = loaded.getOrElse { failed = true; return@LaunchedEffect }
        suspend fun publish(save: BloomSave, previous: BloomSave?, confirm: ((BloomSave) -> Unit)? = null): Boolean {
            val stored = if (save == previous) save
                else store.saveBloom(save, previous?.run?.ended == null && save.run.ended != null, confirm)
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
                val (next, event) = run.submit(engine, word, at)
                Triple(next, event, event.trace is Trace.Grid && word.lowercase() !in run.found && rareWord(word.lowercase()))
            }
            val save = current.update(next, input.stamp)
            fun respond() {
                input.reply?.invoke(run.stage.stage, event.trace)
                if (event.points > 0) points.value = Points(points.value.id + 1, event.points, rare)
            }
            val accepted = next.found != run.found || event.trace is Trace.Grid
            val confirm: ((BloomSave) -> Unit)? = if (accepted) { saved -> respond(); state.value = saved } else null
            if (!publish(save, current, confirm)) break
            if (!accepted) respond()
        }
    }
    if (!ready) return Loading(if (failed) "Bloom unavailable" else "Loading")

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
    BloomContent(engine, state, points, store, home, again = { store.clearBloom(); attempt++ }) { word, reply ->
        queue.trySend(Input(clock(), word, reply))
    }
}

@Composable
private fun BloomContent(
    engine: Engine, runState: State<BloomSave?>, points: State<Points>, store: ProgressStore,
    home: () -> Unit, again: () -> Unit, submit: (String, (Int, Trace) -> Unit) -> Unit,
) {
    val save = runState.value ?: return
    val run = save.run
    val p = rememberPalette(Tier.EXPERT.ordinal)
    val end = run.ended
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
        PlayGame(level, Modifier.testTag("game"), progress, hud = { BloomHud(run, points.value, p) }) { word, _, respond ->
            submit(word) { evaluatedStage, trace ->
                respond(if (evaluatedStage != stage.stage && trace is Trace.Grid) Trace.Found else trace)
            }
        }
    } else {
        val leave = { store.clearBloom(); home() }
        BackHandler(onBack = leave)
        Page("bloom-result", p) {
            val scores = remember(run) { store.bloomScores() }
            Label("Bloom", 30, p.ink, bold = true)
            Label(run.score.toString(), 30, p.ink, Modifier.testTag("score"), bold = true)
            Label("Best ${scores.firstOrNull()?.score ?: run.score}", 18, p.muted, Modifier.testTag("best"))
            if (save.personalBest) {
                val feedback = rememberFeedback()
                LaunchedEffect(run.seed) { feedback(Beat.Win, 0) }
                val pop = eventMotion(run.seed, .7f, 1f, spring(.48f, 430f))
                Label("✦ New personal best", 20, p.strong, Modifier.graphicsLayer { uniformScale(pop.value) }, bold = true)
            }
            Label("Stage ${run.stage.stage}", 17, p.ink, Modifier.testTag("stage"))
            Label("${run.words} words", 17, p.ink)
            Label("Longest ${run.longest.uppercase().ifEmpty { "–" }}", 17, p.ink)
            Label("Best flow ${(run.bestFlow * 100).roundToInt()}%", 17, p.ink)
            val seconds = ((end - run.startedAt) / 1000).coerceAtLeast(0)
            Label("Time ${seconds.minutesSeconds()}", 17, p.ink)
            ShareMenu(p, "Wordwisp Bloom · ${run.score}\nStage ${run.stage.stage} · ${run.words} words")
            Menu("bloom-again", "Play again", p, onClick = again)
            Menu("home", "Home", p, onClick = leave)
            if (scores.isNotEmpty()) Label("Top scores", 21, p.ink, bold = true)
            scores.forEachIndexed { i, entry ->
                Label("${entry.score} · ${entry.date}", 16, p.ink, Modifier.testTag("bloom-top:$i"))
            }
        }
    }
}

@Composable
private fun BloomHud(run: BloomRun, points: Points, p: Palette) {
    val hp = run.hp.toFloat()
    val gauge = tween<Float>(125, easing = LinearEasing)
    val fill by animateFloatAsState(hp, gauge)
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

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Label("Stage ${run.stage.stage}", 16, p.ink, Modifier.testTag("stage"), bold = true)
            Box(contentAlignment = Alignment.CenterEnd) {
                Label(score.toString(), 20, p.ink, Modifier.testTag("score"), bold = true)
                if (points.value > 0) Label("+${points.value}${if (points.rare) " ✦ Rare" else ""}", 14, p.strong,
                    Modifier.offset(x = (-34).dp).graphicsLayer {
                        alpha = 1f - float.value
                        translationY = (10.dp.toPx()) * (1f - 2f * float.value)
                    })
            }
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp).testTag("hp").semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(hp, 0f..1f)
        }) {
            val radius = CornerRadius(size.height / 2)
            val filled = Size(size.width * fill, size.height)
            drawRoundRect(p.surface, cornerRadius = radius)
            drawRoundRect(p.accent, size = filled, cornerRadius = radius)
            if (pulse.value > 0f) drawRoundRect(p.strong, size = filled, cornerRadius = radius, alpha = pulse.value * .65f)
            val baseline = size.height - 1.dp.toPx()
            drawLine(p.strong, Offset(0f, baseline), Offset(size.width * flow, baseline), strokeWidth = 2.dp.toPx())
        }
    }
}

// WWLX stores prefix-compressed words, each followed by a 24-bit rank and two flags bytes.
internal fun AssetManager.rareWords(): Set<String> = runCatching {
    DataInputStream(open("lexicon.bin").buffered()).use { input ->
        fun u24() = (input.readUnsignedByte() shl 16) or input.readUnsignedShort()
        input.readFully(ByteArray(6))
        buildSet {
            var word = ""
            repeat(u24()) {
                val prefix = input.readUnsignedByte()
                val suffix = ByteArray(input.readUnsignedByte()).also(input::readFully)
                word = word.take(prefix) + suffix.toString(Charsets.US_ASCII)
                if (u24() >= 10_000) add(word)
                input.readUnsignedShort()
            }
        }
    }
}.getOrDefault(emptySet())
