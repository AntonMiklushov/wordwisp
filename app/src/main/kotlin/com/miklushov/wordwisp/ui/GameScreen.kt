package com.miklushov.wordwisp.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.archiveSize
import com.miklushov.wordwisp.dailyIndex
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.weekday
import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

// A single injected clock supplies both readings for existing callers.
@Composable
fun App(engine: Engine, prefs: SharedPreferences, today: () -> LocalDate, now: () -> Long) =
    App(engine, prefs, today, now, monotonic = now)

@Composable
fun App(
    engine: Engine, prefs: SharedPreferences, today: () -> LocalDate,
    now: () -> Long = { System.currentTimeMillis() }, monotonic: () -> Long = { SystemClock.elapsedRealtime() },
) {
    val store = remember(prefs) { ProgressStore(prefs) }
    var settings by remember(store) { mutableStateOf(store.settings()) }
    var screen by rememberSaveable { mutableStateOf("home") }
    var date by remember { mutableStateOf(today()) }
    val observedToday = today()
    LaunchedEffect(observedToday) { date = observedToday }
    val currentToday by rememberUpdatedState(today)
    val context = LocalContext.current
    val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle
    DisposableEffect(context, lifecycle) {
        val refresh = { date = currentToday() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    val assets = context.assets
    val notices by produceState<String?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            assets.open("NOTICES.txt").bufferedReader().use { it.readText() }
        }
    }
    val home = {
        date = today()
        screen = "home"
    }
    fun update(next: GameSettings) {
        store.saveSettings(next)
        settings = next
    }

    BackHandler(enabled = screen != "home", onBack = home)
    CompositionLocalProvider(LocalGameSettings provides settings) {
        val palette = rememberPalette(Tier.MEDIUM.ordinal)
        val activity = LocalActivity.current
        val dark = settings.dark()
        SideEffect {
            activity?.window?.let { window ->
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
        Box(Modifier.fillMaxSize().background(palette.bg).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            val currentDate = date
            val day = currentDate.dailyIndex()
            when (screen) {
                "home" -> Page("home-screen") {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Label("Wordwisp", 30, palette.ink, bold = true)
                        Label("Streak ${store.stats(currentDate).current}", 16, palette.ink, Modifier.testTag("streak"))
                    }
                    Menu("daily", "Daily #${day + 1} · ${weekday(day)}", palette, accent = true) {
                        screen = "daily:${today().dailyIndex()}"
                    }
                    Label("Endless", 22, palette.ink, bold = true)
                    for (tier in Tier.entries) {
                        Menu("tier:${tier.name}", "${tier.title()} #${store.endlessIndex(tier) + 1}", palette) {
                            screen = "endless:${tier.name}:${store.endlessIndex(tier)}"
                        }
                    }
                    Menu("mode:bloom", "Bloom", palette) { screen = "bloom" }
                    Menu("mode:custom", "Custom grid", palette) { screen = "custom" }
                    Menu("archive", "Archive", palette) {
                        date = today()
                        screen = "archive"
                    }
                    Menu("stats", "Stats", palette) {
                        date = today()
                        screen = "stats"
                    }
                    Menu("settings", "Settings", palette) { screen = "settings" }
                }
                "bloom" -> BloomScreen(engine, prefs, now, monotonic, home)
                "custom" -> CustomScreen(engine, onPlay = { level, code ->
                    val route = "custom:$code"
                    store.start(route, level, keepLevel = true, daily = null)
                    screen = route
                }, Modifier.testTag("custom-screen"))
                "archive" -> LazyColumn(Modifier.widthIn(max = 540.dp).fillMaxSize().testTag("archive-screen"),
                    contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Label("Archive", 27, palette.ink, bold = true) }
                    val archiveSize = currentDate.archiveSize()
                    if (archiveSize == 0) item { Label("No past dailies", 16, palette.muted) }
                    items(archiveSize) { offset ->
                        val index = archiveSize - offset - 1
                        Menu("archive:${index + 1}", "#${index + 1} · ${weekday(index)}", palette) {
                            screen = "archive:$index"
                        }
                    }
                    item { Menu("home", "Home", palette, onClick = home) }
                }
                "stats" -> Page("stats-screen") {
                    val stats = store.stats(currentDate)
                    Label("Stats", 27, palette.ink, bold = true)
                    for (text in listOf("Played: ${stats.played}", "Completed: ${stats.completed}",
                        "Current streak: ${stats.current}", "Max streak: ${stats.longest}",
                        "Current clean streak: ${stats.clean}", "Max clean streak: ${stats.longestClean}")) {
                        Label(text, 17, palette.ink)
                    }
                    Label("Solve times", 17, palette.ink, bold = true)
                    val times = store.solveTimes()
                    Label("Under 1 min: ${times.count { it < 60 }}", 16, palette.ink)
                    Label("1–4 min: ${times.count { it in 60L..<300L }}", 16, palette.ink)
                    Label("5 min or more: ${times.count { it >= 300 }}", 16, palette.ink)
                    Menu("home", "Home", palette, onClick = home)
                }
                "settings" -> Page("settings-screen") {
                    Label("Settings", 27, palette.ink, bold = true)
                    Toggle("tapMode", "Tap mode", settings.tapMode, palette) { update(settings.copy(tapMode = it)) }
                    Toggle("sound", "Sound", settings.sound, palette) { update(settings.copy(sound = it)) }
                    Toggle("haptics", "Haptics", settings.haptics, palette) { update(settings.copy(haptics = it)) }
                    Menu("setting:theme", "Theme · ${settings.theme.replaceFirstChar { it.titlecase() }}", palette) {
                        val themes = listOf("system", "light", "dark")
                        update(settings.copy(theme = themes[(themes.indexOf(settings.theme) + 1) % themes.size]))
                    }
                    Menu("licences", "Licences", palette) { screen = "notices" }
                    Menu("home", "Home", palette, onClick = home)
                }
                "notices" -> Page("notices") {
                    Label(notices ?: "Loading", 14, palette.ink, multiline = true)
                    Menu("home", "Home", palette, onClick = home)
                }
                else -> key(screen) {
                    PuzzleScreen(engine, store, screen, today, palette, home) { screen = it }
                }
            }
        }
    }
}

@Composable
private fun PuzzleScreen(
    engine: Engine, store: ProgressStore, route: String, today: () -> LocalDate,
    palette: Palette, home: () -> Unit, navigate: (String) -> Unit,
) {
    val kind = route.substringBefore(':')
    val code = route.substringAfter(':').takeIf { kind == "custom" }
    val index = if (code == null) route.substringAfterLast(':').toInt() else 0
    val tier = if (kind == "endless") Tier.valueOf(route.split(':')[1]) else null
    val daily = index.takeIf { kind == "daily" }
    val calendar = code == null && tier == null
    val progressKey = if (calendar) "daily:$index" else route
    val loaded by produceState<Result<Level>?>(null, engine) {
        val puzzle = withContext(Dispatchers.Default) {
            runCatching {
                when {
                    code != null -> checkNotNull(store.level(progressKey))
                    tier != null -> store.level(progressKey) ?: engine.endless(tier, index)
                    else -> engine.daily(index)
                }
            }
        }
        puzzle.getOrNull()?.let {
            if (calendar) store.restoreArchive(index)
            store.start(progressKey, it, tier != null, daily)
        }
        value = puzzle
    }
    val level = loaded?.getOrNull()
    if (level == null) {
        Loading(if (loaded == null) "Loading" else "Puzzle unavailable")
        return
    }

    val progressState = remember { mutableStateOf(store.progress(progressKey, level)) }
    val progress by progressState
    var result by remember { mutableStateOf(store.result(progressKey)) }
    val subtitle = when {
        code != null -> "Custom grid"
        tier != null -> "${tier.title()} #${index + 1}"
        else -> "Daily #${index + 1} · ${weekday(index)}"
    }
    val solved = result
    if (solved == null) {
        val lifecycle = (LocalActivity.current as? LifecycleOwner)?.lifecycle
        var elapsed by remember { mutableLongStateOf(store.elapsed(progressKey)) }
        var started by remember { mutableStateOf<Long?>(null) }
        fun pause() {
            val start = started ?: return
            elapsed += SystemClock.uptimeMillis() - start
            started = null
            store.saveElapsed(progressKey, elapsed)
        }
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> started = SystemClock.uptimeMillis()
                    Lifecycle.Event.ON_PAUSE -> pause()
                    else -> Unit
                }
            }
            lifecycle?.addObserver(observer)
            onDispose {
                lifecycle?.removeObserver(observer)
                pause()
            }
        }
        PlayGame(level, { word, found -> engine.classify(level, word.lowercase(), found) },
            onSolved = {
                pause()
                result = store.finish(progressKey, daily, today(), progress, elapsed)
            },
            Modifier.testTag("game"), progressState, onProgress = { store.saveProgress(progressKey, it) }, subtitle)
    } else Page("result") {
        Label("Solved", 30, palette.ink, bold = true)
        Label(subtitle, 17, palette.muted)
        val total = level.words.size
        Label("$total/$total words · +${progress.bonusCount} bonus", 17, palette.ink)
        Label("${solved.seconds / 60}:${(solved.seconds % 60).toString().padStart(2, '0')}", 17, palette.ink)
        val context = LocalContext.current
        if (code != null) Menu("share-code", code, palette, accent = true, multiline = true) {
            context.shareText(code)
        } else if (calendar) {
            val squares = level.words.joinToString("") { word ->
                if (word.cells().any { it in progress.hinted }) "🟨" else "🟩"
            }
            val hints = progress.hinted.size
            val share = "Wordwisp #${index + 1} · ${weekday(index)}\n$squares  $total/$total\n" +
                "+${progress.bonusCount} bonus · $hints ${if (hints == 1) "hint" else "hints"} · streak ${solved.streak}"
            Menu("share", "Share", palette, accent = true, description = share) {
                context.shareText(share)
            }
        } else if (tier != null) Menu("next", "Next", palette, accent = true) {
            store.advance(tier, index, route)
            navigate("endless:${tier.name}:${index + 1}")
        }
        Menu("home", "Home", palette, onClick = home)
    }
}

@Composable
internal fun Loading(text: String = "Loading") {
    val p = rememberPalette(Tier.MEDIUM.ordinal)
    Box(Modifier.fillMaxSize().background(p.bg), contentAlignment = Alignment.Center) {
        Label(text, 17, p.ink, if (text == "Loading") Modifier.testTag("loading") else Modifier)
    }
}

internal fun Context.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, null))
}

@Composable
internal fun Page(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.widthIn(max = 540.dp).fillMaxSize().testTag(tag)
        .verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(8.dp), content = content)
}

@Composable
internal fun Menu(tag: String, text: String, p: Palette, accent: Boolean = false,
                 description: String? = null, multiline: Boolean = false, enabled: Boolean = true,
                 modifier: Modifier = Modifier.fillMaxWidth(), alignment: Alignment = Alignment.CenterStart,
                 onClick: () -> Unit) {
    val highlighted = accent && enabled
    Box(modifier.menuSurface(if (highlighted) p.accent else p.surface, tag)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
        .padding(horizontal = 16.dp), contentAlignment = alignment) {
        Label(text, 17, if (highlighted) p.onAccent else if (enabled) p.ink else p.muted, multiline = multiline)
    }
}

@Composable
private fun Toggle(name: String, text: String, on: Boolean, p: Palette, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().menuSurface(p.surface, "setting:$name")
        .toggleable(value = on, role = Role.Switch, onValueChange = change).padding(horizontal = 16.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Label(text, 17, p.ink)
        Label(if (on) "On" else "Off", 16, p.muted)
    }
}

private fun Modifier.menuSurface(color: androidx.compose.ui.graphics.Color, tag: String) =
    sizeIn(minWidth = 48.dp, minHeight = 48.dp).background(color, RoundedCornerShape(14.dp)).testTag(tag)

private fun Tier.title() = name.lowercase().replaceFirstChar { it.titlecase() }

internal data class GameSettings(
    val tapMode: Boolean = false, val sound: Boolean = true, val haptics: Boolean = true,
    val theme: String = "system",
) {
    @Composable fun dark() = when (theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
}

internal val LocalGameSettings = staticCompositionLocalOf { GameSettings() }

@Composable
fun GameScreen(level: Level, classify: (String, Set<String>) -> Trace, onSolved: () -> Unit,
               modifier: Modifier = Modifier) {
    val progress = rememberSaveable(level, stateSaver = progressSaver) { mutableStateOf(GameProgress(level.reveal.toSet())) }
    PlayGame(level, classify, onSolved, modifier, progress)
}

private val progressSaver = Saver<GameProgress, String>(
    save = { it.encode() }, restore = { runCatching { GameProgress.decode(it) }.getOrNull() },
)

@Composable
internal fun PlayGame(
    level: Level, classify: (String, Set<String>) -> Trace, onSolved: () -> Unit, modifier: Modifier,
    progressState: MutableState<GameProgress>, onProgress: (GameProgress) -> Unit = {},
    subtitle: String? = null, hud: (@Composable () -> Unit)? = null,
    submitTimed: ((String, (Trace) -> Unit) -> Unit)? = null,
) {
    val timed = submitTimed != null
    val tapMode = LocalGameSettings.current.tapMode
    val palette = rememberPalette(level.tier.ordinal)
    val feedback = rememberFeedback()
    key(if (timed) "bloom" else listOf(level.tier.name, level.wheel, level.root, level.words, level.reveal,
        level.difficulty, level.step, level.ops)) {
        val wordCells = remember(level.words) { level.words.map { it.cells() } }
        val cells = remember(wordCells, level.words) {
            buildMap { level.words.forEachIndexed { i, placed ->
                wordCells[i].forEachIndexed { j, cell -> put(cell, placed.word[j].uppercase()) }
            } }
        }
        val positions = remember(cells) { cells.keys.toList() }
        val (cols, rows, midpoint) = remember(positions, level.tier) { gridExtent(positions, level.tier, timed) }
        val center = if (timed) animateOffsetAsState(midpoint, tween(230)).value else midpoint
        var progress by progressState
        var showBonus by rememberSaveable { mutableStateOf(false) }
        var completed by rememberSaveable { mutableStateOf(false) }
        var pulse by remember(level.words) { mutableStateOf(0 to emptyList<Cell>()) }
        var flights by remember(level.words) { mutableStateOf(emptyList<Flight>()) }
        val found by remember(wordCells, level.words, progressState) {
            derivedStateOf {
                val indices = wordCells.indices.filter { progress.revealed.containsAll(wordCells[it]) }
                FoundWords(indices.mapTo(mutableSetOf()) { level.words[it].word },
                    indices.flatMapTo(mutableSetOf()) { wordCells[it] })
            }
        }
        val solved = found.names.size == level.words.size
        fun update(next: GameProgress) {
            progress = next
            onProgress(next)
        }
        if (!timed) LaunchedEffect(solved) {
            if (solved && !completed) {
                completed = true
                feedback(Beat.Win, 0)
                onSolved()
            }
        }

        val activity = LocalActivity.current
        val fold by produceState<FoldingFeature?>(null, activity) {
            if (activity != null) WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect {
                value = it.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { f -> f.isSeparating }
            }
        }
        var origin by remember { mutableStateOf(Offset.Zero) }
        BoxWithConstraints(modifier.fillMaxSize().background(palette.bg)
            .onGloballyPositioned { origin = it.positionInWindow() }) {
            val density = LocalDensity.current
            val width = maxWidth
            val height = maxHeight
            val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
            val vertical = fold?.orientation == FoldingFeature.Orientation.VERTICAL
            val hinge = fold?.bounds
            fun x(px: Int) = with(density) { (px - origin.x).toDp() }.coerceIn(0.dp, width)
            fun y(px: Int) = with(density) { (px - origin.y).toDp() }.coerceIn(0.dp, height)

            val fullHeader = minOf(height, if (height < 520.dp) 56.dp else 84.dp)
            val minWord = if (tapMode) 48.dp else 32.dp
            val minGridHeight = (16 + 24 * rows + 4 * (rows - 1)).dp
            val desiredStackHeader = if (horizontal) fullHeader else
                (height - minGridHeight - minimumWheel - minWord).coerceIn(0.dp, fullHeader)
                    .takeIf { it >= 32.dp } ?: 0.dp
            val stackHeader = if (timed) maxOf(desiredStackHeader, minOf(height, 48.dp)) else desiredStackHeader
            val stackRoom = if (horizontal) height - y(hinge!!.bottom) else
                (height - stackHeader - minGridHeight).coerceAtLeast(minOf(minimumWheel + minWord, height - stackHeader))
            val stackCap = if (horizontal) 440.dp else
                minOf(420.dp, floor((height - stackHeader).value * .42f).dp).coerceAtLeast(minimumWheel)
            val stackPlay = measurePlay(width, stackRoom, stackCap, minWord)
            val stackBottom = if (horizontal) y(hinge!!.top) else height - stackPlay.height
            val stackGrid = measureGrid(width, stackBottom - stackHeader, cols, rows)

            val leftWidth = if (vertical) x(hinge!!.left) else width / 2
            val rightStart = if (vertical) x(hinge!!.right) else leftWidth
            val sidePlay = measurePlay(width - rightStart, height - fullHeader, 440.dp, minWord)
            val sideGrid = measureGrid(leftWidth, height - fullHeader, cols, rows)
            // Keep the 48 dp bounds padding and enough ring radius for nonoverlapping 44 dp hits.
            val touchWheel = (48 + 44 / sin(Math.PI / level.wheel.length.coerceAtLeast(2))).toFloat().dp
            val sideBySide = when {
                horizontal -> false
                vertical -> true
                minOf(sidePlay.wheel, stackPlay.wheel) < touchWheel -> sidePlay.wheel > stackPlay.wheel
                else -> sideGrid.cell > stackGrid.cell
            }
            val fit = if (sideBySide) sideGrid else stackGrid
            val grid = if (timed) fit.copy(cell = animateDpAsState(fit.cell, tween(230)).value,
                gap = animateDpAsState(fit.gap, tween(230)).value) else fit
            val header = if (sideBySide) fullHeader else stackHeader
            val gridWidth = if (sideBySide) leftWidth else width
            val gridHeight = ((if (sideBySide) height else stackBottom) - header).coerceAtLeast(0.dp)
            val play = if (sideBySide) sidePlay else stackPlay
            val playX = if (sideBySide) rightStart else 0.dp
            val playY = when {
                horizontal -> y(hinge!!.bottom) + (stackRoom - play.height) / 2
                sideBySide -> header + (height - header - play.height) / 2
                else -> stackBottom
            }

            if (hud != null) Box(Modifier.width(gridWidth.takeIf { vertical } ?: width).height(header),
                contentAlignment = Alignment.Center) { hud() }
            else if (header >= 32.dp) Row(Modifier.width(gridWidth.takeIf { vertical } ?: width).height(header)
                .padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column {
                    Label("Wordwisp", 17, palette.ink, bold = true)
                    if (header >= 52.dp) Label(subtitle ?: level.tier.name.lowercase().replaceFirstChar { it.titlecase() },
                        13, palette.muted)
                }
                Box(Modifier.background(palette.surface, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp)
                    .semantics { contentDescription = "${found.names.size} of ${level.words.size} words found" }) {
                    Label("${found.names.size}/${level.words.size}", 14, palette.ink)
                }
            }
            Box(Modifier.offset(y = header).size(gridWidth, gridHeight), contentAlignment = Alignment.Center) {
                Crossword(cells, grid, center, found.filled, progress.revealed, pulse, flights, palette, timed)
            }
            PlayArea(
                level.wheel.uppercase(), play.wheel, width - playX, play.word, play.controlsBelow,
                progress.bonusCount, palette, feedback,
                modifier = Modifier.offset(x = playX, y = playY),
                onHint = if (timed) null else ({
                    positions.filterNot(progress.revealed::contains).randomOrNull()?.let {
                        update(progress.copy(revealed = progress.revealed + it, hinted = progress.hinted + it))
                        feedback(Beat.Hint, 0)
                    }
                }),
                onBonus = { showBonus = true },
                submit = { word, starts, respond ->
                    fun applyVerdict(verdict: Trace) {
                        val result = if (!timed && verdict is Trace.Grid && level.words[verdict.index].word in found.names)
                            Trace.Found else verdict
                        when (result) {
                            is Trace.Grid -> {
                                val hit = wordCells[result.index]
                                val left = (gridWidth - grid.width) / 2
                                val top = header + (gridHeight - grid.height) / 2
                                flights = flights + with(density) {
                                    hit.mapIndexedNotNull { i, cell ->
                                        val start = starts.getOrNull(i)
                                        if (start == null || cell in progress.revealed) null else {
                                            val target = grid.centerOf(cell, center)
                                            Flight(cell, cells.getValue(cell), start - origin,
                                                Offset((left + target.x).toPx(), (top + target.y).toPx()), i * 24)
                                        }
                                    }
                                }
                                update(progress.copy(revealed = progress.revealed + hit))
                                if (timed || found.names.size < level.words.size) feedback(Beat.Grid, 0)
                            }
                            Trace.Bonus, Trace.Hidden -> {
                                val listed = result == Trace.Bonus
                                val known = if (listed) progress.bonus else progress.hidden
                                if (word in known) feedback(Beat.Found, 0) else {
                                    update(if (listed) progress.copy(bonus = known + word) else progress.copy(hidden = known + word))
                                    feedback(if (listed) Beat.Bonus else Beat.Hidden, 0)
                                }
                            }
                            Trace.Found -> {
                                pulse = pulse.first + 1 to (wordCells.getOrNull(level.words.indexOfFirst { it.word.equals(word, ignoreCase = true) })
                                    ?: emptyList())
                                feedback(Beat.Found, 0)
                            }
                            Trace.None -> feedback(Beat.Miss, 0)
                        }
                        respond(result)
                    }
                    if (submitTimed == null) applyVerdict(classify(word, found.names)) else submitTimed(word, ::applyVerdict)
                }
            )
            for (flight in flights) key(flight.cell) {
                FlyLetter(flight, play.wheel, grid.cell, palette) { flights = flights - flight }
            }
            if (showBonus) Popup(Alignment.Center, onDismissRequest = { showBonus = false },
                properties = PopupProperties(focusable = true)) {
                Column(Modifier.widthIn(min = 160.dp).heightIn(max = height * .7f)
                    .background(palette.surface, RoundedCornerShape(16.dp))
                    .clickable { showBonus = false }.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Label("Bonus words", 17, palette.ink, bold = true)
                    for (word in progress.bonus.ifEmpty { listOf("No bonus words yet") }) Label(word, 16, palette.ink)
                }
            }
        }
    }
}

private data class Flight(val cell: Cell, val letter: String, val from: Offset, val to: Offset, val delay: Int)
private const val FLIGHT_MS = 240

@Composable
private fun FlyLetter(flight: Flight, wheel: Dp, cell: Dp, p: Palette, onLanded: () -> Unit) {
    val elapsed = remember { Animatable(0f) }
    val duration = FLIGHT_MS + flight.delay
    LaunchedEffect(Unit) {
        elapsed.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing))
        onLanded()
    }
    val side = maxOf(1.dp, wheel * (62f / 300))
    Box(Modifier.size(side).graphicsLayer {
        val time = elapsed.value - flight.delay
        val t = FastOutSlowInEasing.transform((time / FLIGHT_MS).coerceIn(0f, 1f))
        val center = flight.from + (flight.to - flight.from) * t
        translationX = center.x - size.width / 2
        translationY = center.y - size.height / 2
        scaleX = 1 + (cell / side - 1) * t
        scaleY = scaleX
        alpha = if (time in 0f..<FLIGHT_MS.toFloat()) 1f else 0f
    }.background(p.accent, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Label(flight.letter, wheelGlyphSize(wheel), p.onAccent, fixed = true)
    }
}

private data class FoundWords(val names: Set<String>, val filled: Set<Cell>)
private data class GridExtent(val cols: Int, val rows: Int, val center: Offset)

private fun gridExtent(cells: List<Cell>, tier: Tier, timed: Boolean): GridExtent {
    val left = cells.minOfOrNull { it.c } ?: 0
    val right = cells.maxOfOrNull { it.c } ?: 0
    val top = cells.minOfOrNull { it.r } ?: 0
    val bottom = cells.maxOfOrNull { it.r } ?: 0
    val cols = if (timed) right - left + 1 else if (tier == Tier.EXPERT) 10 else 9
    return GridExtent(cols, if (timed) bottom - top + 1 else cols - 2,
        Offset((left.toFloat() + right) / 2, (top.toFloat() + bottom) / 2))
}

private data class GridFit(val cell: Dp, val gap: Dp, val cols: Int, val rows: Int) {
    private val stride = cell + gap
    val width = stride * cols - gap
    val height = stride * rows - gap
    fun centerOf(cell: Cell, midpoint: Offset) =
        DpOffset(width / 2 + stride * (cell.c - midpoint.x), height / 2 + stride * (cell.r - midpoint.y))
}

private fun measureGrid(width: Dp, height: Dp, cols: Int, rows: Int): GridFit {
    val w = width.value - 32
    val h = height.value - 16
    val gap = maxOf(4, (minOf(w, h) / 70).roundToInt())
    val cell = floor(minOf(84f, (w - gap * (cols - 1)) / cols, (h - gap * (rows - 1)) / rows))
    return GridFit(cell.coerceAtLeast(0f).dp, gap.dp, cols, rows)
}

private val minimumWheel = 188.dp

private data class PlayFit(val wheel: Dp, val word: Dp, val bottom: Dp, val controlsBelow: Boolean) {
    val height get() = wheel + word + bottom + if (controlsBelow) controlsRowHeight else 0.dp
}

private fun measurePlay(width: Dp, height: Dp, cap: Dp, minWord: Dp): PlayFit {
    val limit = minOf(width, (width - 64.dp).coerceAtLeast(minimumWheel), cap)
    val controlsBelow = width < cornerControlsWidth(limit)
    val room = (height - if (controlsBelow) controlsRowHeight else 0.dp).coerceAtLeast(0.dp)
    val word = (room - minimumWheel).coerceIn(minOf(room, minWord), minOf(room, 56.dp))
    val bottom = (room - minimumWheel - word).coerceIn(0.dp, 16.dp)
    return PlayFit(minOf(limit, room - word - bottom), word, bottom, controlsBelow)
}

@Composable
private fun Crossword(
    cells: Map<Cell, String>, grid: GridFit, midpoint: Offset,
    filled: Set<Cell>, revealed: Set<Cell>, pulse: Pair<Int, List<Cell>>, flights: List<Flight>, p: Palette,
    timed: Boolean,
) {
    val side = grid.cell
    var drawn by remember { mutableStateOf(cells) }
    if (timed) LaunchedEffect(cells) {
        drawn = drawn + cells
        delay(230)
        drawn = cells
    }
    val visible = if (timed) drawn + cells else cells
    Box(Modifier.size(grid.width, grid.height).testTag("grid")
        .semantics { contentDescription = "Crossword grid" }) {
        for ((i, entry) in visible.entries.withIndex()) key(entry.key) {
            val (cell, letter) = entry
            val live = cell in cells
            val appearance = if (timed) {
                val growth = remember { Animatable(if (live) 0f else 1f) }
                LaunchedEffect(live) {
                    growth.animateTo(if (live) 1f else 0f,
                        tween(if (live) 200 else 210, if (live) minOf(i, 6) * 20 else 0, FastOutSlowInEasing))
                }
                growth
            } else null
            val solved = !live || cell in filled
            val hinted = cell in revealed && !solved
            val shown = solved || hinted
            val flight = flights.firstOrNull { it.cell == cell }
            val delay = if (flight == null) 0 else FLIGHT_MS + flight.delay
            val fillAmount by animateFloatAsState(if (solved) 1f else 0f, tween(150, delay))
            val size by animateFloatAsState(if (shown) 1f else .65f, spring(.56f, 430f))
            val bump = remember { Animatable(1f) }
            LaunchedEffect(pulse) {
                if (cell in pulse.second) {
                    bump.snapTo(.89f)
                    bump.animateTo(1f, spring(.46f, 490f))
                }
            }
            val center = grid.centerOf(cell, midpoint)
            Box(Modifier.offset(center.x - side / 2, center.y - side / 2).size(side)
                .then(if (appearance == null) Modifier else Modifier.graphicsLayer {
                    val t = appearance.value
                    alpha = t
                    scaleX = .55f + .45f * t
                    scaleY = scaleX
                })) {
                Canvas(Modifier.matchParentSize().graphicsLayer { scaleX = bump.value; scaleY = bump.value }) {
                    val radius = CornerRadius(side.toPx() * .24f)
                    val stroke = 1.4.dp.toPx()
                    val fill = lerp(p.bg, p.accent, fillAmount)
                    drawRoundRect(fill, cornerRadius = radius)
                    if (fillAmount < 1f) drawRoundRect(
                        lerp(if (hinted) p.strong else p.hairline, p.accent, fillAmount),
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size((this.size.width - stroke).coerceAtLeast(0f), (this.size.height - stroke).coerceAtLeast(0f)),
                        cornerRadius = radius, style = Stroke(stroke, pathEffect = if (hinted) dash(density) else null),
                    )
                }
                Label(if (shown) letter else "", side.value.times(.5f).toInt().coerceAtLeast(1),
                    if (solved) p.onAccent else p.ink, Modifier.matchParentSize()
                        .then(if (live) Modifier.testTag("cell:${cell.r}:${cell.c}").semantics {
                            stateDescription = if (solved) "Found" else if (hinted) "Revealed" else "Empty"
                        } else Modifier.clearAndSetSemantics {})
                        .wrapContentSize(Alignment.Center).graphicsLayer {
                            scaleX = size * bump.value
                            scaleY = size * bump.value
                            if (hinted) translationY = (size - 1f) * 15.dp.toPx()
                            if (flight != null) alpha = fillAmount
                        })
            }
        }
    }
}

internal data class Palette(
    val bg: Color, val surface: Color, val hairline: Color, val ink: Color, val muted: Color,
    val accent: Color, val strong: Color, val onAccent: Color,
)

@Composable
internal fun rememberPalette(tier: Int): Palette {
    val dark = LocalGameSettings.current.dark()
    return remember(tier, dark) {
        val hue = listOf(165, 250, 315, 45)[tier] * Math.PI / 180
        fun color(l: Float, c: Float) = Color(l, c * cos(hue).toFloat(), c * sin(hue).toFloat(),
            colorSpace = ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
        if (dark) Palette(color(.17f, .009f), color(.215f, .011f), color(.51f, .013f), color(.94f, .006f),
            color(.68f, .01f), color(.8f, .065f), color(.76f, .075f), color(.2f, .02f))
        else Palette(color(.985f, .004f), color(.955f, .007f), color(.86f, .01f), color(.24f, .014f),
            color(.54f, .012f), color(.86f, .065f), color(.62f, .085f), color(.27f, .03f))
    }
}

private val lexend = FontFamily(
    Font(R.font.lexend, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.lexend, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)

@Composable
internal fun Label(text: String, size: Int, color: Color, modifier: Modifier = Modifier,
                   bold: Boolean = false, spaced: Boolean = false, fixed: Boolean = false,
                   multiline: Boolean = false) {
    val style = TextStyle(color = color, fontFamily = lexend,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
        fontSize = if (fixed) with(LocalDensity.current) { size.dp.toSp() } else size.sp,
        letterSpacing = if (spaced) (size * .1f).sp else 0.sp)
    if (fixed) BasicText(remember(text) { AnnotatedString(text) }, modifier, style, maxLines = 1, softWrap = false)
    else BasicText(text, modifier, style, maxLines = if (multiline) Int.MAX_VALUE else 1, softWrap = multiline)
}

@Composable
internal fun Control(
    name: String, p: Palette, modifier: Modifier, onClick: () -> Unit,
) {
    Box(modifier.background(if (name == "Shuffle") p.bg else p.surface, CircleShape)
        .testTag(name.lowercase()).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(26.dp).drawWithCache {
            val u = size.width / 26f
            val stroke = Stroke(2.1f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val outline = Stroke(stroke.width, pathEffect = dash(density))
            val shuffle = if (name == "Shuffle") Path().apply {
                moveTo(2*u, 7*u); lineTo(7*u, 7*u); cubicTo(12*u, 7*u, 14*u, 19*u, 19*u, 19*u); lineTo(24*u, 19*u)
                moveTo(20*u, 15*u); lineTo(24*u, 19*u); lineTo(20*u, 23*u)
                moveTo(2*u, 19*u); lineTo(7*u, 19*u); quadraticTo(10*u, 19*u, 12*u, 16*u)
                moveTo(14*u, 10*u); quadraticTo(16*u, 7*u, 19*u, 7*u); lineTo(24*u, 7*u)
                moveTo(20*u, 3*u); lineTo(24*u, 7*u); lineTo(20*u, 11*u)
            } else null
            onDrawBehind {
                when (name) {
                    "Hint" -> {
                        drawRoundRect(p.ink, Offset(5*u, 5*u), Size(16*u, 16*u), CornerRadius(4.5f*u), style = outline)
                        drawCircle(p.ink, 2.4f*u)
                    }
                    "Shuffle" -> drawPath(shuffle!!, p.ink, style = stroke)
                    else -> {
                        drawCircle(p.ink, 8.5f*u, style = stroke)
                        drawLine(p.ink, Offset(9*u, 13*u), Offset(17*u, 13*u), stroke.width, StrokeCap.Round)
                        drawLine(p.ink, Offset(13*u, 9*u), Offset(13*u, 17*u), stroke.width, StrokeCap.Round)
                    }
                }
            }
        })
    }
}

private fun dash(density: Float) = PathEffect.dashPathEffect(floatArrayOf(3.2f * density, 2.6f * density))
