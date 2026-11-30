package com.miklushov.wordwisp.ui

import android.content.*
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.*
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.*
import java.time.LocalDate
import kotlin.math.*
import kotlinx.coroutines.*

// A single injected clock supplies both readings for existing callers.
@Composable
fun App(engine: Engine, prefs: SharedPreferences, today: () -> LocalDate, now: () -> Long) =
    App(engine, prefs, today, now, monotonic = now)

@Composable
fun App(
    engine: Engine, prefs: SharedPreferences, today: () -> LocalDate,
    now: () -> Long = { System.currentTimeMillis() }, monotonic: () -> Long = { SystemClock.elapsedRealtime() },
    bootCount: () -> Int? = LocalContext.current.let { context -> { context.bootCount() } },
) {
    val store = remember(prefs) { ProgressStore(prefs) }
    var settings by remember(store) { mutableStateOf(store.settings()) }
    var screen by rememberSaveable { mutableStateOf(store.activeRoute() ?: "home") }
    var date by remember { mutableStateOf(today()) }
    val observedToday = today()
    LaunchedEffect(observedToday) { date = observedToday }
    val currentToday by rememberUpdatedState(today)
    val context = LocalContext.current
    val lifecycle = activityLifecycle()
    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { date = currentToday() }
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        observe(lifecycle, dispose = { context.unregisterReceiver(receiver) }) {
            if (it == Lifecycle.Event.ON_RESUME) date = currentToday()
        }
    }
    val assets = context.assets
    val notices by produceState<String?>(null, assets) {
        value = withContext(Dispatchers.IO) { assets.open("NOTICES.txt").bufferedReader().use { it.readText() } }
    }
    fun open(page: String, dismissBloom: Boolean = false) {
        if (page == "home" || page == "archive" || page == "stats") date = today()
        if (dismissBloom) store.clearBloom(closeBoard = true)
        else if (page == "home") store.closeBoard()
        if (page == "bloom") store.openBoard(page)
        screen = page
    }
    val home = { open("home") }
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
            when (screen) {
                "home" -> Page("home-screen", palette) {
                    val day = date.dailyIndex()
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Label("Wordwisp", 30, palette.ink, bold = true)
                        Label("Streak ${store.streak(date)}", 16, palette.ink, Modifier.testTag("streak"))
                    }
                    Menu("daily", "Daily ${dailyTitle(day)}", palette, accent = true) {
                        val launch = today()
                        open(if (launch < launchDate) "preview:0" else "daily:${launch.dailyIndex()}")
                    }
                    Label("Endless", 22, palette.ink, bold = true)
                    for (tier in Tier.entries) {
                        Menu("tier:${tier.name}", tier.levelTitle(store.endlessIndex(tier)), palette) {
                            open("endless:${tier.name}:${store.endlessIndex(tier)}")
                        }
                    }
                    Menu("mode:bloom", "Bloom", palette) { open("bloom") }
                    Menu("mode:custom", "Custom grid", palette) { open("custom") }
                    Menu("archive", "Archive", palette) { open("archive") }
                    Menu("stats", "Stats", palette) { open("stats") }
                    Menu("settings", "Settings", palette) { open("settings") }
                }
                "bloom" -> {
                    BloomScreen(engine, store, now, monotonic, bootCount) { open("home", dismissBloom = true) }
                }
                "custom" -> CustomScreen(engine, onPlay = { level, code ->
                    val route = "custom:$code"
                    store.rememberLevel(route, level)
                    open(route)
                }, Modifier.testTag("custom-screen"), previewFill = true)
                "archive" -> LazyColumn(Modifier.widthIn(max = 540.dp).fillMaxSize().testTag("archive-screen"),
                    contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Label("Archive", 27, palette.ink, bold = true) }
                    val archiveSize = date.archiveSize()
                    if (archiveSize == 0) item { Label("No past dailies", 16, palette.muted) }
                    items(archiveSize) { offset ->
                        val index = archiveSize - offset - 1
                        Menu("archive:${index + 1}", dailyTitle(index), palette) { open("archive:$index") }
                    }
                    item { Menu("home", "Home", palette, onClick = home) }
                }
                "stats" -> {
                    val history by produceState<Pair<DailyStats, List<Long>>?>(null, store, date) {
                        value = withContext(Dispatchers.Default) { store.history(date) }
                    }
                    val loaded = history
                    if (loaded == null) Loading("Loading") else Page("stats-screen", palette, "Stats", home) {
                        val (stats, times) = loaded
                        for (text in listOf("Played: ${stats.played}", "Completed: ${stats.completed}",
                            "Current streak: ${stats.current}", "Max streak: ${stats.longest}",
                            "Current clean streak: ${stats.clean}", "Max clean streak: ${stats.longestClean}")) {
                            Label(text, 17, palette.ink)
                        }
                        Label("Solve times", 17, palette.ink, bold = true)
                        Label("Under 1 min: ${times.count { it < 60 }}", 16, palette.ink)
                        Label("1–4 min: ${times.count { it in 60L..<300L }}", 16, palette.ink)
                        Label("5 min or more: ${times.count { it >= 300 }}", 16, palette.ink)
                    }
                }
                "settings" -> Page("settings-screen", palette, "Settings", home) {
                    Toggle("tapMode", "Tap mode", settings.tapMode, palette) { update(settings.copy(tapMode = it)) }
                    Toggle("sound", "Sound", settings.sound, palette) { update(settings.copy(sound = it)) }
                    Toggle("haptics", "Haptics", settings.haptics, palette) { update(settings.copy(haptics = it)) }
                    Menu("setting:theme", "Theme · ${settings.theme.replaceFirstChar { it.titlecase() }}", palette) {
                        val themes = listOf("system", "light", "dark")
                        val next = themes[(themes.indexOf(settings.theme) + 1) % themes.size]
                        update(settings.copy(theme = next))
                    }
                    Menu("about", "About", palette) { open("about") }
                    Menu("licences", "Licences", palette) { open("notices") }
                }
                "about" -> Page("about-screen", palette, "Wordwisp", home) {
                    @Suppress("DEPRECATION")
                    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                    Label("the clean one", 19, palette.ink)
                    Label("Version $version · GPL-3.0", 16, palette.ink, multiline = true)
                    Label("Works offline with no tracking.", 16, palette.ink, multiline = true)
                }
                "notices" -> Page("notices", palette, home = home) {
                    Label(notices ?: "Loading", 14, palette.ink, multiline = true)
                }
                else -> key(screen) { PuzzleScreen(engine, store, screen, today, palette, home) { open(it) } }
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
    val day = index.takeIf { kind == "daily" || kind == "archive" }
    val calendar = code == null && tier == null
    val progressKey = if (day != null) "daily:$index" else route
    val cached = remember { store.level(progressKey) }
    val loaded by load(engine, Dispatchers.Default, initial = cached, onLoaded = { level ->
        store.rememberLevel(progressKey, level, route)
        if (day != null) store.markPlayed(day)
    }) {
        if (calendar) engine.daily(index)
        else store.level(progressKey) ?: engine.endless(checkNotNull(tier), index)
    }
    val level = loaded?.getOrNull() ?: return Loading(if (loaded == null) "Loading" else "Puzzle unavailable")

    val progressState = remember { mutableStateOf(store.progress(progressKey, level)) }
    val progress by progressState
    var result by remember { mutableStateOf(store.result(progressKey)) }
    val subtitle = when {
        code != null -> "Custom grid"
        tier != null -> tier.levelTitle(index)
        else -> "Daily ${dailyTitle(index)}"
    }
    val solved = result
    if (solved == null) {
        val lifecycle = activityLifecycle()
        var elapsed by remember { mutableLongStateOf(store.elapsed(progressKey)) }
        var started by remember { mutableStateOf<Long?>(null) }
        fun currentElapsed() = elapsed + (started?.let { SystemClock.uptimeMillis() - it } ?: 0L)
        fun pause() {
            if (started == null) return
            elapsed = currentElapsed()
            started = null
            store.saveElapsed(progressKey, elapsed)
        }
        DisposableEffect(lifecycle) {
            observe(lifecycle, dispose = ::pause) { event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> started = SystemClock.uptimeMillis()
                    Lifecycle.Event.ON_PAUSE -> pause()
                    else -> Unit
                }
            }
        }
        PlayGame(level, Modifier.testTag("game"), progressState, subtitle,
            onProgress = {
                val stamped = it.copy(inputDate = today(), dailyEligible = kind == "daily")
                progressState.value = stamped
                store.saveProgress(progressKey, stamped, route, currentElapsed())
            },
            onSolved = {
                pause()
                result = store.finish(progressKey, day.takeIf { progress.dailyEligible }, progress.inputDate ?: today(), progress, elapsed)
            }) { word, found, respond -> respond(engine.classify(level, word.lowercase(), found)) }
    } else Page("result", palette, home = home) {
        Label("Solved", 30, palette.ink, bold = true)
        Label(subtitle, 17, palette.muted)
        val total = level.words.size
        Label("$total/$total words · +${progress.bonusCount} bonus", 17, palette.ink)
        Label(solved.seconds.minutesSeconds(), 17, palette.ink)
        if (code != null) ShareMenu(palette, code, code = true) else if (calendar) {
            val squares = level.words.joinToString("") { word ->
                if (word.cells().any { it in progress.hinted }) "🟨" else "🟩"
            }
            val hints = progress.hinted.size
            val share = "Wordwisp ${dailyTitle(index)}\n$squares  $total/$total\n" +
                "+${progress.bonusCount} bonus · $hints ${if (hints == 1) "hint" else "hints"} · streak ${solved.streak}"
            ShareMenu(palette, share)
        } else if (tier != null) Menu("next", "Next", palette, accent = true) {
            store.advance(tier, index, route)
            store.closeBoard()
            navigate("endless:${tier.name}:${index + 1}")
        }
    }
}

@Composable
internal fun <T> load(key: Any, dispatcher: CoroutineDispatcher, initial: T? = null, onLoaded: (T) -> Unit = {}, read: () -> T) =
    produceState<Result<T>?>(initial?.let { Result.success(it) }, key) {
        val result = if (initial != null) Result.success(initial) else withContext(dispatcher) { runCatching(read) }
        result.onSuccess(onLoaded)
        value = result
    }

@Composable
internal fun activityLifecycle() = (LocalActivity.current as? LifecycleOwner)?.lifecycle

internal fun DisposableEffectScope.observe(
    lifecycle: Lifecycle?, dispose: () -> Unit = {}, event: (Lifecycle.Event) -> Unit,
): DisposableEffectResult {
    val observer = LifecycleEventObserver { _, change -> event(change) }
    lifecycle?.addObserver(observer)
    return onDispose {
        lifecycle?.removeObserver(observer)
        dispose()
    }
}

@Composable
internal fun Loading(text: String) {
    val p = rememberPalette(Tier.MEDIUM.ordinal)
    Box(Modifier.fillMaxSize().background(p.bg), contentAlignment = Alignment.Center) {
        Label(text, 17, p.ink, if (text == "Loading") Modifier.testTag("loading") else Modifier)
    }
}

internal fun Long.minutesSeconds() = "${this / 60}:${(this % 60).toString().padStart(2, '0')}"

@Composable
internal fun ShareMenu(p: Palette, text: String, code: Boolean = false) {
    val context = LocalContext.current
    Menu(if (code) "share-code" else "share", if (code) text else "Share", p,
        accent = true, description = text.takeUnless { code }, multiline = code) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null))
    }
}

@Composable
internal fun Page(tag: String, p: Palette, title: String? = null, home: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.widthIn(max = 540.dp).fillMaxSize().testTag(tag)
        .verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(8.dp)) {
        if (title != null) Label(title, 27, p.ink, bold = true)
        content()
        if (home != null) Menu("home", "Home", p, onClick = home)
    }

@Composable
internal fun Menu(tag: String, text: String, p: Palette, accent: Boolean = false,
                 description: String? = null, multiline: Boolean = false, enabled: Boolean = true,
                 modifier: Modifier = Modifier.fillMaxWidth(), alignment: Alignment = Alignment.CenterStart,
                 onClick: () -> Unit) {
    val highlighted = accent && enabled
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    val surface = modifier.menuSurface(if (highlighted) p.accent else p.surface, tag)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .then(semantics).padding(horizontal = 16.dp).wrapContentSize(alignment)
    Label(text, 17, if (highlighted) p.onAccent else if (enabled) p.ink else p.muted, surface, multiline = multiline)
}

@Composable
private fun Toggle(name: String, text: String, on: Boolean, p: Palette, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().menuSurface(p.surface, "setting:$name")
        .toggleable(value = on, role = Role.Switch, onValueChange = change).padding(horizontal = 16.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Label(text, 17, p.ink)
        Label(if (on) "On" else "Off", 16, p.muted)
    }

private fun Modifier.menuSurface(color: Color, tag: String) =
    sizeIn(minWidth = 48.dp, minHeight = 48.dp).background(color, RoundedCornerShape(14.dp)).testTag(tag)

private fun dailyTitle(index: Int) = "#${index + 1} · ${weekday(index)}"
private fun Tier.title() = name.lowercase().replaceFirstChar { it.titlecase() }
private fun Tier.levelTitle(index: Int) = "${title()} #${index + 1}"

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
    PlayGame(level, modifier, progress, onSolved = onSolved) { word, found, respond ->
        respond(classify(word, found))
    }
}

private val progressSaver = Saver<GameProgress, String>(
    save = { it.encode() }, restore = { runCatching { GameProgress.decode(it) }.getOrNull() },
)

@Composable
internal fun PlayGame(
    level: Level, modifier: Modifier, progressState: MutableState<GameProgress>, subtitle: String? = null,
    hud: (@Composable () -> Unit)? = null, onProgress: (GameProgress) -> Unit = {}, onSolved: (() -> Unit)? = null,
    submit: (String, Set<String>, (Trace) -> Unit) -> Unit,
) {
    val timed = hud != null
    val tapMode = LocalGameSettings.current.tapMode
    val p = rememberPalette(level.tier.ordinal)
    val feedback = rememberFeedback()
    val gameKey = if (timed) "bloom" else listOf(level.tier.name, level.wheel, level.root, level.words, level.reveal,
        level.difficulty, level.step, level.ops)
    key(gameKey) {
        val wordCells = remember(level.words) { level.words.map(Placed::cells) }
        val cells = remember(level.words) {
            level.words.flatMapIndexed { i, word -> wordCells[i].zip(word.word.map(Char::uppercase)) }.toMap()
        }
        val (cols, rows, midpoint) = remember(cells, level.tier) { gridExtent(cells.keys, level.tier, timed) }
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
        val total = level.words.size
        val count = found.names.size
        fun finishIfSolved() {
            if (onSolved == null || completed || found.names.size != total) return
            completed = true
            feedback(Beat.Win, 0)
            onSolved()
        }
        fun update(next: GameProgress) {
            progress = next
            onProgress(next)
            finishIfSolved()
        }
        if (onSolved != null && count == total && !completed) LaunchedEffect(Unit) { finishIfSolved() }

        val activity = LocalActivity.current
        val fold by produceState<FoldingFeature?>(null, activity) {
            if (activity == null) return@produceState
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect {
                value = it.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull(FoldingFeature::isSeparating)
            }
        }
        var origin by remember { mutableStateOf(Offset.Zero) }
        BoxWithConstraints(modifier.fillMaxSize().background(p.bg)
            .onGloballyPositioned { origin = it.positionInWindow() }) {
            val density = LocalDensity.current
            val width = maxWidth
            val height = maxHeight
            val feature = fold
            val horizontal = feature?.takeIf { it.orientation == FoldingFeature.Orientation.HORIZONTAL }?.bounds
            val vertical = feature?.takeIf { it.orientation == FoldingFeature.Orientation.VERTICAL }?.bounds
            fun x(px: Int) = with(density) { (px - origin.x).toDp() }.coerceIn(0.dp, width)
            fun y(px: Int) = with(density) { (px - origin.y).toDp() }.coerceIn(0.dp, height)
            val belowHinge = horizontal?.let { y(it.bottom) }

            val fullHeader = minOf(height, if (height < 520.dp) 56.dp else 84.dp)
            val minWord = if (tapMode) 48.dp else 32.dp
            val minGridHeight = (16 + 24 * rows + 4 * (rows - 1)).dp
            val compactHeader = (height - minGridHeight - minimumWheel - minWord).coerceIn(0.dp, fullHeader)
            val desiredHeader = if (horizontal != null) fullHeader else compactHeader.takeIf { it >= 32.dp } ?: 0.dp
            val stackHeader = if (timed) maxOf(desiredHeader, minOf(height, 48.dp)) else desiredHeader
            val stackHeight = height - stackHeader
            val stackRoom = if (belowHinge != null) height - belowHinge else
                (stackHeight - minGridHeight).coerceAtLeast(minimumWheel + minWord)
                    .coerceAtMost((stackHeight - (12 + 5 * rows).dp).coerceAtLeast(0.dp))
            val stackCap = if (horizontal != null) 440.dp else
                floor(stackHeight.value * .42f).dp.coerceIn(minimumWheel, 420.dp)
            val stackPlay = measurePlay(width, stackRoom, stackCap, minWord)
            val stackBottom = horizontal?.let { y(it.top) } ?: (height - stackPlay.height)
            val leftWidth = vertical?.let { x(it.left) } ?: (width / 2)
            val rightStart = vertical?.let { x(it.right) } ?: leftWidth
            val sideRoom = height - fullHeader
            val sidePlay = measurePlay(width - rightStart, sideRoom, 440.dp, minWord)
            val sideGrid = measureGrid(leftWidth, sideRoom, cols, rows)
            val stackGrid = measureGrid(width, stackBottom - stackHeader, cols, rows)
            // Keep the 48 dp bounds padding and enough ring radius for nonoverlapping 44 dp hits.
            val touchWheel = (48 + 44 / sin(PI / level.wheel.length.coerceAtLeast(2))).toFloat().dp
            val sideBySide = when {
                horizontal != null -> false
                vertical != null -> true
                minOf(sidePlay.wheel, stackPlay.wheel) < touchWheel -> sidePlay.wheel > stackPlay.wheel
                else -> sideGrid.cell > stackGrid.cell
            }
            val fit = if (sideBySide) sideGrid else stackGrid
            val grid = if (timed) fit.copy(animateDpAsState(fit.cell, tween(230)).value,
                animateDpAsState(fit.gap, tween(230)).value) else fit
            val header = if (sideBySide) fullHeader else stackHeader
            val gridWidth = if (sideBySide) leftWidth else width
            val gridHeight = if (sideBySide) sideRoom else (stackBottom - header).coerceAtLeast(0.dp)
            val play = if (sideBySide) sidePlay else stackPlay
            val playX = if (sideBySide) rightStart else 0.dp
            val playY = when {
                belowHinge != null -> belowHinge + (stackRoom - play.height) / 2
                sideBySide -> header + (sideRoom - play.height) / 2
                else -> stackBottom
            }

            val headerSize = Modifier.size(if (vertical != null) gridWidth else width, header)
            if (hud != null) Box(headerSize, contentAlignment = Alignment.Center) { hud() }
            else if (header >= 32.dp) Row(headerSize.padding(horizontal = 20.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column {
                    Label("Wordwisp", 17, p.ink, bold = true)
                    if (header >= 52.dp) Label(subtitle ?: level.tier.title(), 13, p.muted)
                }
                Box(Modifier.background(p.surface, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp)
                    .semantics { contentDescription = "$count of $total words found" }) {
                    Label("$count/$total", 14, p.ink)
                }
            }
            Crossword(cells, grid, center, found.filled, progress.revealed, pulse, flights, p, timed,
                Modifier.offset(y = header).size(gridWidth, gridHeight))
            fun hint() {
                val cell = cells.keys.filterNot(progress.revealed::contains).randomOrNull() ?: return
                update(progress.copy(revealed = progress.revealed + cell, hinted = progress.hinted + cell))
                feedback(Beat.Hint, 0)
            }
            PlayArea(level.wheel.uppercase(), play.wheel, width - playX, play.word, play.controlsBelow,
                progress.bonusCount, p, feedback, Modifier.offset(playX, playY),
                onHint = if (timed) null else ::hint, onBonus = { showBonus = true }) { word, starts, respond ->
                submit(word, found.names) { verdict ->
                    val result = if (!timed && verdict is Trace.Grid && level.words[verdict.index].word in found.names)
                        Trace.Found else verdict
                    val beat = when (result) {
                        is Trace.Grid -> {
                            val hit = wordCells[result.index]
                            flights += with(density) {
                                hit.zip(starts).mapIndexedNotNull { i, (cell, start) ->
                                    if (cell in progress.revealed) return@mapIndexedNotNull null
                                    val target = grid.centerOf(cell, center)
                                    val x = (gridWidth - grid.width) / 2 + target.x
                                    val y = header + (gridHeight - grid.height) / 2 + target.y
                                    Flight(cell, cells.getValue(cell), start - origin, Offset(x.toPx(), y.toPx()), i * 24)
                                }
                            }
                            update(progress.copy(revealed = progress.revealed + hit))
                            Beat.Grid.takeIf { timed || found.names.size < total }
                        }
                        Trace.Bonus, Trace.Hidden -> {
                            val listed = result == Trace.Bonus
                            val known = if (listed) progress.bonus else progress.hidden
                            if (word in known) Beat.Found else {
                                update(if (listed) progress.copy(bonus = known + word) else progress.copy(hidden = known + word))
                                if (listed) Beat.Bonus else Beat.Hidden
                            }
                        }
                        Trace.Found -> {
                            val index = level.words.indexOfFirst { it.word.equals(word, ignoreCase = true) }
                            pulse = pulse.first + 1 to wordCells.getOrNull(index).orEmpty()
                            Beat.Found
                        }
                        Trace.None -> Beat.Miss
                    }
                    if (beat != null) feedback(beat, 0)
                    respond(result)
                }
            }
            for (flight in flights) key(flight.cell) {
                FlyLetter(flight, play.wheel, grid.cell, p) { flights = flights - flight }
            }
            if (showBonus) Popup(Alignment.Center, onDismissRequest = { showBonus = false },
                properties = PopupProperties(focusable = true)) {
                Column(Modifier.widthIn(min = 160.dp).heightIn(max = height * .7f).background(p.surface, RoundedCornerShape(16.dp))
                    .clickable { showBonus = false }.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Label("Bonus words", 17, p.ink, bold = true)
                    for (word in progress.bonus.ifEmpty { listOf("No bonus words yet") }) Label(word, 16, p.ink)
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
        uniformScale(1 + (cell / side - 1) * t)
        alpha = if (time in 0f..<FLIGHT_MS.toFloat()) 1f else 0f
    }.background(p.accent, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Label(flight.letter, wheelGlyphSize(wheel), p.onAccent, fixed = true)
    }
}

private data class FoundWords(val names: Set<String>, val filled: Set<Cell>)
private data class GridExtent(val cols: Int, val rows: Int, val center: Offset)

private fun gridExtent(cells: Set<Cell>, tier: Tier, timed: Boolean): GridExtent {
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
    fun fit(space: Float, count: Int) = (space - gap * (count - 1)) / count
    val cell = floor(minOf(84f, fit(w, cols), fit(h, rows)))
    return GridFit(cell.coerceAtLeast(1f).dp, gap.dp, cols, rows)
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
    timed: Boolean, modifier: Modifier,
) {
    val side = grid.cell
    val firstRow = remember(cells) { cells.keys.minOfOrNull(Cell::r) ?: 0 }
    val firstColumn = remember(cells) { cells.keys.minOfOrNull(Cell::c) ?: 0 }
    val visible = if (timed) {
        var drawn by remember { mutableStateOf(cells) }
        LaunchedEffect(cells) {
            drawn += cells
            delay(230)
            drawn = cells
        }
        drawn + cells
    } else cells
    Box(modifier.wrapContentSize().size(grid.width, grid.height).testTag("grid")
        .semantics { contentDescription = "Crossword grid" }) {
        visible.entries.forEachIndexed { i, (cell, letter) -> key(cell) {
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
            val fillAmount by animateFloatAsState(if (solved) 1f else 0f, tween(150, flight?.let { FLIGHT_MS + it.delay } ?: 0))
            val glyphScale by animateFloatAsState(if (shown) 1f else .65f, spring(.56f, 430f))
            val bump = eventMotion(pulse.takeIf { cell in it.second }, .89f, 1f, spring(.46f, 490f))
            val center = grid.centerOf(cell, midpoint)
            Box(Modifier.offset(center.x - side / 2, center.y - side / 2).size(side)
                .then(if (appearance == null) Modifier else Modifier.graphicsLayer {
                    val t = appearance.value
                    alpha = t
                    uniformScale(.55f + .45f * t)
                })) {
                Canvas(Modifier.matchParentSize().graphicsLayer { uniformScale(bump.value) }) {
                    val radius = CornerRadius(side.toPx() * .24f)
                    val stroke = 1.4.dp.toPx()
                    drawRoundRect(lerp(p.bg, p.accent, fillAmount), cornerRadius = radius)
                    if (fillAmount < 1f) drawRoundRect(
                        lerp(if (hinted) p.strong else p.hairline, p.accent, fillAmount),
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
                        cornerRadius = radius, style = Stroke(stroke, pathEffect = if (hinted) dash(density) else null),
                    )
                }
                Label(if (shown) letter else "", side.value.times(.5f).toInt().coerceAtLeast(1),
                    if (solved) p.onAccent else p.ink, Modifier.matchParentSize()
                        .then(if (live) Modifier.testTag("cell:${cell.r}:${cell.c}").semantics {
                            stateDescription = if (solved) "Found" else if (hinted) "Revealed" else "Empty"
                            val position = "Row ${cell.r - firstRow + 1}, column ${cell.c - firstColumn + 1}"
                            contentDescription = if (shown) "$letter, $position" else position
                        } else Modifier.clearAndSetSemantics {})
                        .wrapContentSize(Alignment.Center).graphicsLayer {
                            uniformScale(glyphScale * bump.value)
                            if (hinted) translationY = (glyphScale - 1f) * 15.dp.toPx()
                            if (flight != null) alpha = fillAmount
                        })
            }
        } }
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
        val hue = listOf(165, 250, 315, 45)[tier] * PI / 180
        fun color(l: Float, c: Float) =
            Color(l, c * cos(hue).toFloat(), c * sin(hue).toFloat(), colorSpace = ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
        if (dark) Palette(color(.17f, .009f), color(.215f, .011f), color(.51f, .013f), color(.94f, .006f),
            color(.68f, .01f), color(.8f, .065f), color(.76f, .075f), color(.2f, .02f))
        else Palette(color(.985f, .004f), color(.955f, .007f), color(.64f, .01f), color(.24f, .014f),
            color(.54f, .012f), color(.86f, .065f), color(.62f, .085f), color(.27f, .03f))
    }
}

private val lexend = FontFamily(listOf(FontWeight.Medium, FontWeight.SemiBold).map {
    Font(R.font.lexend, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
})

@Composable
internal fun Label(text: String, size: Int, color: Color, modifier: Modifier = Modifier,
                   bold: Boolean = false, spaced: Boolean = false, fixed: Boolean = false,
                   multiline: Boolean = false, autoSize: TextAutoSize? = null) {
    val style = TextStyle(color = color, fontFamily = lexend,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
        fontSize = if (fixed) with(LocalDensity.current) { size.dp.toSp() } else size.sp,
        letterSpacing = if (spaced) (size * .1f).sp else 0.sp)
    if (fixed || autoSize != null) BasicText(remember(text) { AnnotatedString(text) }, modifier, style,
        maxLines = 1, softWrap = false, autoSize = autoSize)
    else BasicText(text, modifier, style, maxLines = if (multiline) Int.MAX_VALUE else 1, softWrap = multiline)
}

@Composable
internal fun Control(name: String, p: Palette, modifier: Modifier, onClick: () -> Unit) =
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

@Composable
internal fun eventMotion(
    event: Any?, from: Float, to: Float, spec: AnimationSpec<Float>, initial: Float = to, finished: () -> Unit = {},
): State<Float> {
    val motion = remember { Animatable(initial) }
    if (event != null) LaunchedEffect(event) {
        motion.snapTo(from)
        motion.animateTo(to, spec)
        finished()
    }
    return motion.asState()
}

internal fun GraphicsLayerScope.uniformScale(scale: Float) {
    scaleX = scale
    scaleY = scale
}

private fun dash(density: Float) = PathEffect.dashPathEffect(floatArrayOf(3.2f * density, 2.6f * density))
