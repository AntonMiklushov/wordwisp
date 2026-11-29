package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.BloomRules
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.items
import com.miklushov.wordwisp.packWords
import com.miklushov.wordwisp.placedWords
import com.miklushov.wordwisp.strings
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class Stamp(val wall: Long, val mono: Long)

private data class BloomSave(val run: BloomRun, val stamp: Stamp, val retired: Set<String> = emptySet()) {
    fun time(now: Stamp): Long {
        val elapsed = if (now.mono >= stamp.mono) now.mono - stamp.mono
            else (now.wall - stamp.wall).coerceAtLeast(0)
        return if (run.at > Long.MAX_VALUE - elapsed) Long.MAX_VALUE else run.at + elapsed
    }

    fun update(next: BloomRun, now: Stamp): BloomSave {
        if (next == run && (now.mono >= stamp.mono || run.ended != null)) return this
        val dropped = next.stage.used.size < run.stage.used.size
        return BloomSave(next, now, if (dropped) retired + run.stage.used else retired)
    }
}

private data class Input(val stamp: Stamp, val word: String? = null, val reply: ((Int, Trace) -> Unit)? = null)

@Composable
internal fun BloomScreen(
    engine: Engine, prefs: SharedPreferences, now: () -> Long, monotonic: () -> Long, home: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val store = remember(prefs) { BloomStore(prefs) }
    val clock by rememberUpdatedState { Stamp(now(), monotonic()) }
    val sampled = clock()
    val queue = remember(attempt) { Channel<Input>(Channel.UNLIMITED) }
    val state = remember(attempt) { mutableStateOf<BloomSave?>(null) }
    val points = remember(attempt) { mutableStateOf(0 to 0) }
    var failed by remember(attempt) { mutableStateOf(false) }
    val ready by remember(state) { derivedStateOf { state.value != null } }

    LaunchedEffect(queue, engine) {
        val start = clock()
        val loaded = withContext(Dispatchers.Default) {
            runCatching {
                val saved = store.restore()
                (saved ?: BloomSave(BloomRun.start(engine, start.wall, start.wall), start)) to (saved == null)
            }
        }
        val (initial, fresh) = loaded.getOrElse { failed = true; return@LaunchedEffect }
        val time = clock()
        var current = initial.update(initial.run.advance(initial.time(time)), time)
        if (fresh || current != initial)
            store.save(current, initial.run.ended == null && current.run.ended != null)
        state.value = current

        for (input in queue) {
            val run = current.run
            if (run.ended != null) break
            val at = current.time(input.stamp)
            val word = input.word
            val next = if (word == null) run.advance(at) else {
                val (result, event) = withContext(Dispatchers.Default) { run.submit(engine, word, at) }
                input.reply?.invoke(run.stage.stage, event.trace)
                if (event.points > 0) points.value = points.value.first + 1 to event.points
                result
            }
            val saved = current.update(next, input.stamp)
            if (saved != current) {
                store.save(saved, run.ended == null && next.ended != null)
                current = saved
                state.value = saved
            }
        }
    }
    if (!ready) {
        Loading(if (failed) "Bloom unavailable" else "Loading")
        return
    }

    val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle
    LaunchedEffect(sampled, queue) { queue.trySend(Input(clock())) }
    DisposableEffect(lifecycle, queue) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_PAUSE) queue.trySend(Input(clock()))
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(lifecycle, queue) {
        while (state.value?.run?.ended == null) {
            delay(125)
            if (lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                queue.trySend(Input(clock()))
        }
    }
    BloomContent(engine, state, points, store, home, again = { store.clearRun(); attempt++ }) { word, reply ->
        queue.trySend(Input(clock(), word, reply))
    }
}

@Composable
private fun BloomContent(
    engine: Engine, runState: State<BloomSave?>, points: State<Pair<Int, Int>>, store: BloomStore,
    home: () -> Unit, again: () -> Unit, submit: (String, (Int, Trace) -> Unit) -> Unit,
) {
    val save = runState.value ?: return
    val run = save.run
    val p = rememberPalette(Tier.EXPERT.ordinal)
    val end = run.ended
    if (end == null) {
        val stage = run.stage
        val level = remember(stage) {
            Level(Tier.EXPERT, stage.wheel, stage.wheel, stage.words, emptyList(), emptyList(), 0.0, stage.stage, stage.ops)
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
        PlayGame(level, { _, _ -> Trace.None }, {}, Modifier.testTag("game"), progress,
            hud = { BloomHud(run, points.value, p) }, submitTimed = { word, respond ->
                submit(word) { evaluatedStage, trace ->
                    respond(if (evaluatedStage != stage.stage && trace is Trace.Grid) Trace.Found else trace)
                }
            })
    } else {
        val leave = { store.clearRun(); home() }
        BackHandler(onBack = leave)
        Page("bloom-result") {
            val scores = remember(run) { store.top() }
            val context = LocalContext.current
            Label("Bloom", 30, p.ink, bold = true)
            Label(run.score.toString(), 30, p.ink, Modifier.testTag("score"), bold = true)
            Label("Best ${scores.firstOrNull()?.score ?: run.score}", 18, p.muted, Modifier.testTag("best"))
            Label("Stage ${run.stage.stage}", 17, p.ink, Modifier.testTag("stage"))
            Label("${run.words} words", 17, p.ink)
            Label("Longest ${run.longest.uppercase().ifEmpty { "–" }}", 17, p.ink)
            Label("Best flow ${(run.bestFlow * 100).roundToInt()}%", 17, p.ink)
            val seconds = ((end - run.startedAt) / 1000).coerceAtLeast(0)
            Label("Time ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", 17, p.ink)
            val share = "Wordwisp Bloom · ${run.score}\nStage ${run.stage.stage} · ${run.words} words"
            Menu("share", "Share", p, accent = true, description = share) { context.shareText(share) }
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
private fun BloomHud(run: BloomRun, points: Pair<Int, Int>, p: Palette) {
    val hp = run.hp.toFloat()
    val fill by animateFloatAsState(hp, tween(125, easing = LinearEasing))
    val flow by animateFloatAsState(run.flow.toFloat(), tween(125, easing = LinearEasing))
    val score by animateIntAsState(run.score, tween(300))
    val float = remember { Animatable(1f) }
    val pulse = remember { Animatable(0f) }
    val beat = if (hp > 0f && hp <= .25f) (run.at - run.startedAt) / 850 else -1
    val view = LocalView.current
    val haptics = LocalGameSettings.current.haptics
    LaunchedEffect(beat, haptics) {
        if (beat >= 0) {
            if (haptics) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34)
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
            pulse.snapTo(1f)
            pulse.animateTo(0f, tween(475))
        }
    }
    LaunchedEffect(points.first) {
        if (points.second > 0) {
            float.snapTo(0f)
            float.animateTo(1f, tween(600))
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Label("Stage ${run.stage.stage}", 16, p.ink, Modifier.testTag("stage"), bold = true)
            Box(contentAlignment = Alignment.CenterEnd) {
                Label(score.toString(), 20, p.ink, Modifier.testTag("score"), bold = true)
                if (points.second > 0) Label("+${points.second}", 14, p.strong,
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
            drawRoundRect(p.surface, cornerRadius = radius)
            drawRoundRect(p.accent, size = Size(size.width * fill, size.height), cornerRadius = radius)
            if (pulse.value > 0f) drawRoundRect(p.strong, size = Size(size.width * fill, size.height),
                cornerRadius = radius, alpha = pulse.value * .65f)
            drawLine(p.strong, Offset(0f, size.height - 1.dp.toPx()),
                Offset(size.width * flow, size.height - 1.dp.toPx()), strokeWidth = 2.dp.toPx())
        }
    }
}

private data class BloomScore(val score: Int, val date: String)

private class BloomStore(private val prefs: SharedPreferences) {
    fun restore() = runCatching {
        prefs.getString("bloom-run", null)?.let { JSONArray(it).bloomSave() }
    }.getOrNull()

    fun clearRun() = prefs.edit().remove("bloom-run").apply()

    fun top(): List<BloomScore> = runCatching {
        JSONArray(prefs.getString("bloom-top", "[]")).items { i ->
            getJSONArray(i).let { BloomScore(it.getInt(0), it.getString(1)) }
        }
    }.getOrDefault(emptyList())

    suspend fun save(state: BloomSave, record: Boolean) = withContext(Dispatchers.Default) {
        val edit = prefs.edit().putString("bloom-run", state.pack().toString())
        if (record) {
            val date = Instant.ofEpochMilli(checkNotNull(state.run.ended)).atZone(ZoneId.systemDefault()).toLocalDate()
            val top = (top() + BloomScore(state.run.score, date.toString())).sortedByDescending { it.score }.take(10)
            edit.putString("bloom-top", JSONArray(top.map { JSONArray(listOf(it.score, it.date)) }).toString())
        }
        ensureActive()
        edit.apply()
    }
}

private fun BloomSave.pack() = with(run) {
    JSONArray(listOf(seed, stage.pack(), startedAt, hp, flow, at, score, JSONArray(found), JSONArray(solved),
        words, longest, bestFlow, ended ?: JSONObject.NULL, stamp.wall, stamp.mono, JSONArray(retired)))
}

private fun JSONArray.bloomSave(): BloomSave {
    val run = BloomRun(getLong(0), getJSONArray(1).bloomStage(), getLong(2),
        getDouble(3), getDouble(4), getLong(5), getInt(6), getJSONArray(7).strings().toSet(),
        getJSONArray(8).items { getInt(it) }.toSet(), getInt(9), getString(10), getDouble(11),
        if (isNull(12)) null else getLong(12))
    val stage = run.stage
    require(stage.stage > 0 && BloomRules.drainPerSecond(stage.stage).isFinite() && stage.wheel.isWord(4))
    require(stage.words.size in 1..80 && stage.words.all {
        it.word.isWord(3) && it.dir in 0..1 && it.r in -100_000..100_000 && it.c in -100_000..100_000
    })
    val cells = stage.words.flatMap { it.cells() }
    require(cells.maxOf { it.r }.toLong() - cells.minOf { it.r } < 8 &&
        cells.maxOf { it.c }.toLong() - cells.minOf { it.c } < 10)
    require(run.solved.all { it in stage.words.indices } && run.at >= run.startedAt &&
        run.hp in 0.0..1.0 && run.flow in 0.0..1.0 && run.bestFlow in 0.0..1.0)
    require(run.score >= 0 && run.words == run.found.size && run.found.all { it.isWord(3) })
    require(run.longest in run.found || (run.longest.isEmpty() && run.found.isEmpty()))
    require(run.ended?.let { it == run.at && run.hp == 0.0 } ?: (run.hp > 0.0))
    val stamp = if (length() == 13) Stamp(run.at, Long.MAX_VALUE) else Stamp(getLong(13), getLong(14))
    require(stamp.mono >= 0)
    return BloomSave(run, stamp, if (length() > 15) getJSONArray(15).strings().toSet() else emptySet())
}

private fun String.isWord(min: Int) = length in min..8 && all { it in 'a'..'z' }

private fun BloomStage.pack() = JSONArray(listOf(stage, kind.name, wheel, words.packWords(), JSONArray(added),
    JSONArray(dissolved), JSONArray(tabu), JSONArray(used), ops, tried))

private fun JSONArray.bloomStage() = BloomStage(getInt(0), BloomKind.valueOf(getString(1)), getString(2),
    getJSONArray(3).placedWords(), getJSONArray(4).strings(), getJSONArray(5).strings(),
    getJSONArray(6).strings(), getJSONArray(7).strings(), getInt(8), getInt(9))
