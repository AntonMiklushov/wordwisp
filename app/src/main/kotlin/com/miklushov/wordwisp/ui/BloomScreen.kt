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
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.items
import com.miklushov.wordwisp.packWords
import com.miklushov.wordwisp.placedWords
import com.miklushov.wordwisp.strings
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun BloomScreen(
    engine: Engine, prefs: SharedPreferences, today: () -> LocalDate, now: () -> Long, home: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val store = remember(prefs) { BloomStore(prefs) }
    key(attempt) {
        BloomAttempt(engine, store, today, now, home) {
            store.clearRun()
            attempt++
        }
    }
}

@Composable
private fun BloomAttempt(
    engine: Engine, store: BloomStore, today: () -> LocalDate, now: () -> Long, home: () -> Unit, again: () -> Unit,
) {
    val clock by rememberUpdatedState(now)
    val date by rememberUpdatedState(today)
    val observed = now()
    val loaded by produceState<Result<BloomRun>?>(null, engine, store) {
        val start = clock()
        val result = withContext(Dispatchers.Default) {
            runCatching { store.restore() ?: BloomRun.start(engine, start, start) }
        }
        value = result.map { before ->
            val current = before.advance(clock())
            store.save(current, if (before.ended == null && current.ended != null) date() else null)
            current
        }
    }
    val first = loaded?.getOrNull()
    if (first == null) {
        Loading(if (loaded == null) "Loading" else "Bloom unavailable")
        return
    }
    val run = remember(first) { mutableStateOf(first) }
    var busy by remember { mutableStateOf(false) }
    val points = remember { mutableStateOf(0 to 0) }
    val scope = rememberCoroutineScope()
    fun update(next: BloomRun) {
        val before = run.value
        if (next != before) {
            store.save(next, if (before.ended == null && next.ended != null) date() else null)
            run.value = next
        }
    }
    fun advance(time: Long) {
        if (!busy) update(run.value.advance(time))
    }

    val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle
    LaunchedEffect(observed) { advance(observed) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_PAUSE) advance(clock())
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(lifecycle) {
        while (run.value.ended == null) {
            if (lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) advance(clock())
            delay(125)
        }
    }

    BloomContent(run, points, store, home, again) { word, respond ->
        if (busy || run.value.ended != null) return@BloomContent
        val time = clock()
        advance(time)
        val before = run.value
        if (before.ended != null) return@BloomContent
        busy = true
        scope.launch {
            try {
                val (next, event) = withContext(Dispatchers.Default) { before.submit(engine, word, time) }
                respond(event.trace)
                if (event.points > 0) points.value = points.value.first + 1 to event.points
                update(next.advance(clock()))
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun BloomContent(
    runState: State<BloomRun>, points: State<Pair<Int, Int>>, store: BloomStore,
    home: () -> Unit, again: () -> Unit, submit: (String, (Trace) -> Unit) -> Unit,
) {
    val run by runState
    val p = rememberPalette(Tier.EXPERT.ordinal)
    val end = run.ended
    if (end == null) {
        val stage = run.stage
        val level = remember(stage) {
            Level(Tier.EXPERT, stage.wheel, stage.wheel, stage.words, emptyList(), emptyList(), 0.0, stage.stage, stage.ops)
        }
        val progress = remember(stage) {
            mutableStateOf(GameProgress(run.solved.flatMapTo(mutableSetOf()) { stage.words[it].cells() }))
        }
        PlayGame(level, { _, _ -> Trace.None }, {}, Modifier.testTag("game"), progress,
            hud = { BloomHud(run, points.value, p) }, submitTimed = submit)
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
    fun restore() = runCatching { prefs.getString("bloom-run", null)?.let { JSONArray(it).bloomRun() } }.getOrNull()
    fun clearRun() = prefs.edit().remove("bloom-run").apply()

    fun top(): List<BloomScore> = runCatching {
        JSONArray(prefs.getString("bloom-top", "[]")).items { i ->
            getJSONArray(i).let { BloomScore(it.getInt(0), it.getString(1)) }
        }
    }.getOrDefault(emptyList())

    fun save(run: BloomRun, endedOn: LocalDate? = null) {
        val edit = prefs.edit().putString("bloom-run", run.pack().toString())
        if (endedOn != null) {
            val top = (top() + BloomScore(run.score, endedOn.toString())).sortedByDescending { it.score }.take(10)
            edit.putString("bloom-top", JSONArray(top.map { JSONArray(listOf(it.score, it.date)) }).toString())
        }
        edit.apply()
    }
}

private fun BloomRun.pack() = JSONArray(listOf(seed, stage.pack(), startedAt, hp, flow, at, score,
    JSONArray(found), JSONArray(solved), words, longest, bestFlow, ended ?: JSONObject.NULL))

private fun JSONArray.bloomRun() = BloomRun(getLong(0), getJSONArray(1).bloomStage(), getLong(2),
    getDouble(3), getDouble(4), getLong(5), getInt(6), getJSONArray(7).strings().toSet(),
    getJSONArray(8).items { getInt(it) }.toSet(), getInt(9), getString(10), getDouble(11),
    if (isNull(12)) null else getLong(12))

private fun BloomStage.pack() = JSONArray(listOf(stage, kind.name, wheel, words.packWords(), JSONArray(added),
    JSONArray(dissolved), JSONArray(tabu), JSONArray(used), ops, tried))

private fun JSONArray.bloomStage() = BloomStage(getInt(0), BloomKind.valueOf(getString(1)), getString(2),
    getJSONArray(3).placedWords(), getJSONArray(4).strings(), getJSONArray(5).strings(),
    getJSONArray(6).strings(), getJSONArray(7).strings(), getInt(8), getInt(9))
