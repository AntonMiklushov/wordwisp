package com.miklushov.wordwisp.ui

import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import android.content.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.graphics.Bitmap
import androidx.compose.ui.draw.drawBehind
import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.*
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.BuildConfig
import com.miklushov.wordwisp.R
import com.miklushov.wordwisp.engine.*
import java.time.LocalDate
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal const val SOURCE_URL = "https://github.com/AntonMiklushov/wordwisp"

// A single injected clock supplies both readings for existing callers.
@Composable
fun App(engine: Engine, prefs: SharedPreferences, today: () -> LocalDate, now: () -> Long) =
    App(engine, prefs, today, now, monotonic = now)

@Composable
fun App(
    engine: Engine, prefs: SharedPreferences, today: () -> LocalDate,
    now: () -> Long = ::wallTimeMillis, monotonic: () -> Long = { SystemClock.elapsedRealtime() },
    bootCount: () -> Int? = LocalContext.current.let { context -> { context.bootCount() } },
) = App(prefs, today, now, monotonic, bootCount) { Result.success(engine) }

@Composable
internal fun App(
    prefs: SharedPreferences, today: () -> LocalDate,
    now: () -> Long = ::wallTimeMillis, monotonic: () -> Long = { SystemClock.elapsedRealtime() },
    bootCount: () -> Int? = LocalContext.current.let { context -> { context.bootCount() } },
    session: Long? = null, engineFor: @Composable (String) -> Result<Engine>?,
) {
    val context = LocalContext.current
    val bloomPrefs = remember(context, prefs) { context.bloomPreferences(prefs) }
    var language by remember(prefs, bloomPrefs) { mutableStateOf(prefs.gameLanguage(bloomPrefs)) }
    val store = remember(prefs, bloomPrefs, language, session) {
        ProgressStore(prefs, language ?: "en", bloomPrefs, session)
    }
    var settings by remember(prefs) { mutableStateOf(store.settings()) }
    // Russian asks once, in place of whatever page comes next.
    var yo by remember(store) { mutableStateOf(store.yo()) }
    val asking = language == "ru" && yo == null
    // A restored route passes the same check as a stored one.
    var screen by rememberSaveable(stateSaver = Saver<String, String>({ it }, { store.resumable(it) ?: "home" })) {
        mutableStateOf(store.resumeRoute() ?: "home")
    }
    var navigated by remember { mutableStateOf(false) }
    // The page left behind is gone at once; a picture of its last frame fades out in its place.
    val view = LocalView.current
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    // An earlier picture still fading is left out of the next one, so pictures never stack. A plain flag, not state:
    // the software draw below reads it at once.
    val capture = remember { object { var running = false } }
    // Taken before anything about the page changes. Without a picture the next page just fades in.
    fun takePicture() {
        capture.running = true
        picture = runCatching {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                .also { view.draw(android.graphics.Canvas(it)) }.asImageBitmap()
        }.getOrNull()
        capture.running = false
    }
    var date by remember { mutableStateOf(today()) }
    val window = LocalActivity.current
    LaunchedEffect(settings.lockPortrait) { window?.lockPortrait(settings.lockPortrait) }
    // Not a BackHandler: that one learns of Home only at the next recomposition and would swallow a quick second Back.
    var onBack by remember { mutableStateOf({}) }
    val back = rememberBackCallback { onBack() }
    val observedToday = today()
    LaunchedEffect(observedToday) { date = observedToday }
    val currentToday by rememberUpdatedState(today)
    val configuration = LocalConfiguration.current
    val resources = remember(context, configuration, language) {
        context.createConfigurationContext(Configuration(configuration).apply {
            setLocale(Locale.forLanguageTag(language ?: "en"))
        }).resources
    }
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
    val notices by load(assets, Dispatchers.IO) {
        assets.open("NOTICES.txt").bufferedReader().use { it.readText() }
    }
    fun open(page: String, dismissBloom: Boolean = false) {
        if (screen != page) takePicture()
        if (page == "home" || page == "archive" || page == "stats") date = today()
        if (dismissBloom) store.clearBloom(closeBoard = true)
        else if (page == "home") store.closeBoard()
        if (page == "bloom") store.openBoard(page)
        if (screen != page) navigated = true
        screen = page
        back.isEnabled = page != "home"
    }
    val home = { open("home") }
    val closeTutorial = {
        prefs.edit().putBoolean("tutorial-done", true).apply()
        home()
    }
    fun update(next: GameSettings) {
        store.saveSettings(next)
        settings = next
    }

    fun saveYo(on: Boolean) {
        store.saveYo(on)
        yo = on
    }

    fun chooseLanguage(next: String) {
        val firstLaunch = language == null
        if (next != language) takePicture()
        prefs.edit().putString(LANGUAGE_KEY, next).apply()
        language = next
        screen = ProgressStore(prefs, next).resumeRoute() ?: when {
            !firstLaunch -> "settings"
            prefs.getBoolean("tutorial-done", false) -> "home"
            else -> "tutorial"
        }
        date = today()
        navigated = true
    }

    val feedback = rememberFeedback(settings)
    SideEffect {
        onBack = {
            if (language != null && !asking) {
                feedback(Beat.Close, 0)
                if (screen == "tutorial") closeTutorial() else home()
            }
        }
        back.isEnabled = language == null || asking || screen != "home"
    }
    var difficulty by remember(prefs) { mutableStateOf(store.difficulty()) }
    val slider = remember(prefs) { Animatable(difficulty.ordinal.toFloat()) }
    val hue = remember(slider) { derivedStateOf { hueAt(slider.value) } }
    // Leaving Home in mid-drag or mid-spring must not leave the hue between two tiers.
    LaunchedEffect(screen) { slider.snapTo(difficulty.ordinal.toFloat()) }
    CompositionLocalProvider(LocalResources provides resources,
        LocalGameSettings provides settings, LocalFeedback provides feedback, LocalHue provides hue, LocalSoundEffect provides NoTouchSound) {
        val palette = rememberPalette()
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
        val page = if (language == null) "language" else if (asking) "yo" else screen
        val entrance = remember(page, language) { Animatable(if (navigated) 0f else 1f) }
        val entering by remember(entrance) { derivedStateOf { entrance.value < 1f } }
        // With animations removed the page still fades in briefly, without the rise.
        val reducedMotion = reducedBoardMotion()
        LaunchedEffect(entrance) {
            try {
                withContext(if (reducedMotion) FadeDuration else EmptyCoroutineContext) {
                    entrance.animateTo(1f, tween(235, easing = LinearOutSlowInEasing))
                }
            } catch (_: CancellationException) {
                // A newer page change takes over, picture and all. An interruption of this fade alone settles it.
                ensureActive()
                entrance.snapTo(1f)
            }
            picture = null
        }
        Box(Modifier.fillMaxSize().background(palette.bg)) {
            // The picture is of the whole window, so it lies outside the insets, under the incoming page.
            picture?.let { last ->
                if (entering) Box(Modifier.matchParentSize().testTag("page-snapshot")
                    .graphicsLayer { alpha = 1f - entrance.value }
                    .drawBehind { if (!capture.running) drawImage(last) })
            }
            val engineResult = language?.let { engineFor(it) }
            // Every page change, a language switch included, disposes the old page.
            key(page, language) {
                Box(Modifier.fillMaxSize().safeDrawingPadding().deaf(entering).graphicsLayer {
                    alpha = entrance.value
                    translationY = if (reducedMotion) 0f else 12.dp.toPx() * (1f - alpha)
                }, contentAlignment = Alignment.TopCenter) {
                    when (page) {
                        "language" -> LanguagePicker(palette, ::chooseLanguage)
                        "yo" -> YoQuestion(palette) { on ->
                            takePicture()
                            saveYo(on)
                            navigated = true
                        }
                        "tutorial" -> WithEngine(engineResult, R.string.puzzles_unavailable) { TutorialScreen(it, palette, closeTutorial) }
                        // The day Home is drawn with: a tap compares with it, even when a date change has already set `date`.
                        "home" -> WithEngine(engineResult, R.string.puzzles_unavailable) { engine -> val drawn = date; HomeScreen(engine, store, drawn, palette, solved = store::hasDailyResult, difficulty = difficulty,
                            slider = slider, choose = { store.saveDifficulty(it); difficulty = it }) { destination ->
                            val picked = destination.removePrefix("day:").toIntOrNull()
                            val launch = today()
                            when {
                                picked == null -> open(destination)
                                // Home shows another date: nothing opens, it picks today again.
                                launch != drawn -> date = launch
                                else -> {
                                    val kind = dailyKind(picked, launch)
                                    val route = "$kind:${dailyId(picked, difficulty)}"
                                    if (kind == "replay") store.openReplay(route, launch.dailyIndex())
                                    open(route)
                                }
                            }
                        } }
                        "bloom" -> WithEngine(engineResult, R.string.bloom_unavailable) { engine ->
                            BloomScreen(engine, store, now, monotonic, bootCount, home, { open("home", dismissBloom = true) }, difficulty,
                                engines(context, engine))
                        }
                        "custom" -> WithEngine(engineResult, R.string.puzzle_unavailable) { engine -> CustomScreen(engine, onPlay = { level, code ->
                            val route = if (level.language == language) "custom:$code" else "custom:${level.language}:$code"
                            store.rememberLevel(route, level)
                            open(route)
                        }, Modifier, previewFill = true, store = store, enableChaos = { update(settings.copy(chaos = true)) }) }
                        "archive" -> ArchiveScreen(store, date, palette, difficulty, home) { open(it) }
                        "stats" -> StatsScreen(store, date, palette, difficulty, home) { Stamp(now(), monotonic(), bootCount()) }
                        "settings" -> SettingsScreen(settings, language, palette, home, ::update, ::chooseLanguage,
                            open = { open(it) }, yo = yo == true, saveYo = ::saveYo)
                        "about" -> {
                            fun openSource() {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)))
                                } catch (_: ActivityNotFoundException) {
                                    Toast.makeText(context, resources.getString(R.string.no_browser), Toast.LENGTH_SHORT).show()
                                }
                            }
                            // The URL is a control, so it is pinned within thumb reach, not left in the page text.
                            Page("about-screen", palette, stringResource(R.string.app_name), home, actions = {
                                Label(SOURCE_URL, 14, palette.muted,
                                    Modifier.menuClick("source-url", onClick = ::openSource).wrapContentSize(Alignment.CenterStart),
                                    multiline = true)
                            }, tiles = {
                                ActionTile("source-code", "source", stringResource(R.string.source_code), palette, onClick = ::openSource)
                            }) {
                                @Suppress("DEPRECATION")
                                val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                                Label(stringResource(R.string.tagline), 19, palette.ink)
                                Label(stringResource(R.string.version, version.orEmpty()), 16, palette.ink, multiline = true)
                                Label(stringResource(R.string.offline), 16, palette.ink, multiline = true)
                            }
                        }
                        "notices" -> Page("notices", palette, stringResource(R.string.licences), home, scroll = false) {
                            Arriving(notices?.getOrNull(), R.string.notices_unavailable.takeIf { notices?.isFailure == true }) {
                                NoticesBody(it, palette)
                            }
                        }
                        else -> WithEngine(engineResult, R.string.puzzle_unavailable) { engine ->
                            val route = screen
                            PuzzleScreen(engine, store, route, today, palette, home, current = { screen == route }) { open(it) }
                        }
                    }
                }
            }
            if (entering) TouchShield()
        }
    }
}

/** The route kind of the Daily that Home shows for [day]. */
internal fun dailyKind(day: Int, today: LocalDate) =
    if (today < launchDate) "preview" else if (day == today.dailyIndex()) "daily" else "replay"

/** The page's folded engine, or one loaded for a board of another dictionary. */
private fun engines(context: Context, page: Engine): suspend (String) -> Engine =
    { if (it == page.language) page else EngineAssets.load(context, it).await().getOrThrow() }

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun PuzzleScreen(
    engine: Engine, store: ProgressStore, route: String, today: () -> LocalDate,
    palette: Palette, home: () -> Unit, current: () -> Boolean, navigate: (String) -> Unit,
) {
    val kind = route.substringBefore(':')
    val code = route.substringAfterLast(':').takeIf { kind == "custom" }
    val parts = route.split(':')
    val tier = if (kind == "endless") Tier.valueOf(parts[1]) else null
    val index = if (code != null) 0 else parts[if (tier != null) 2 else 1].toInt()
    val day = index.takeIf { kind == "daily" || kind == "archive" }
    val calendar = code == null && tier == null
    // A Daily route names its tier unless it is the weekday's own.
    val dailyTier = if (calendar) parts.getOrNull(2)?.let(Tier::valueOf) ?: weekdayTier(index) else Tier.MEDIUM
    val progressKey = if (day != null) "daily:${dailyId(index, dailyTier)}" else route
    val cached = remember { store.level(progressKey).takeIf { !store.stale(progressKey) } }
    val context = LocalContext.current
    val engines = engines(context, engine)
    val loaded by load(engine, Dispatchers.Default, initial = cached, onLoaded = onLoaded@{ level ->
        // A board that arrives after the player has left, before this page is gone, saves nothing.
        if (!current()) return@onLoaded
        store.rememberLevel(progressKey, level, route)
        if (day != null) store.markPlayed(day, dailyTier)
    }) {
        when {
            calendar -> store.daily(engine, dailyTier, index, progressKey)
            tier != null -> store.endless(engines, tier, index)
            else -> checkNotNull(store.level(progressKey))
        }
    }
    val board = loaded?.getOrNull()
    var matching: Result<Engine>? = null
    val wanted = remember(board) { board?.let { store.dictionaryOf(progressKey, it) } }
    val dictionary = if (wanted != null && wanted != engine.language) {
        val loading = EngineAssets.load(context, wanted)
        // An engine already in memory puts the board in the first frame, as a folded one does.
        matching = load(wanted, Dispatchers.IO,
            initial = remember(wanted) { if (loading.isCompleted) loading.getCompleted().getOrNull() else null }) {
            loading.await().getOrThrow()
        }.value
        matching?.getOrNull()
    } else engine
    // A board that cannot be played makes no next one.
    if (tier != null && board != null && dictionary != null) LaunchedEffect(engine, tier, index) {
        try { store.endless(engines, tier, index + 1) }
        catch (failure: Exception) { if (failure is CancellationException) throw failure }
    }

    val awaited = if (board == null) loaded else matching
    Arriving(board?.let { level -> dictionary?.let { level to it } },
        (if (board == null) R.string.puzzle_unavailable else R.string.custom_dictionary_unavailable)
            .takeIf { awaited?.isFailure == true }, awaited?.exceptionOrNull()) { (level, boardEngine) ->
        val progressState = remember {
            val saved = store.progress(progressKey, level)
            // A finished board of an older version may list words that are no longer accepted.
            mutableStateOf(if (store.result(progressKey) == null) saved
                else saved.copy(bonus = saved.bonus.filter(boardEngine::accepts)))
        }
        val progress by progressState
        var result by remember { mutableStateOf(store.result(progressKey)) }
        val reducedMotion = reducedBoardMotion()
        var showResult by remember { mutableStateOf(result != null) }
        val resultMotion = remember { Animatable(if (showResult) 1f else 0f) }
        LaunchedEffect(showResult) {
            if (showResult && resultMotion.value < 1f) {
                if (reducedMotion) withContext(FadeDuration) { resultMotion.animateTo(1f, tween(150)) }
                else resultMotion.animateTo(1f, spring(1f, 440f, visibilityThreshold = .001f))
            }
        }
        val boardVisible by remember { derivedStateOf { resultMotion.value < 1f } }
        if (boardVisible) {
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
            fun finish(final: GameProgress) {
                elapsed = currentElapsed()
                started = null
                result = store.finish(progressKey, day.takeIf { final.dailyEligible }, final.inputDate ?: today(), final, elapsed)
            }
            DisposableEffect(lifecycle) {
                observe(lifecycle, dispose = ::pause) { event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> { if (result == null) started = SystemClock.uptimeMillis() }
                        Lifecycle.Event.ON_PAUSE -> pause()
                        else -> Unit
                    }
                }
            }
            var restarts by rememberSaveable { mutableIntStateOf(0) }
            val restartMotion = eventMotion(restarts.takeIf { it > 0 }, .45f, 1f, tween(185))
            PlayGame(level, Modifier.testTag("game").graphicsLayer {
                alpha = (1f - resultMotion.value.coerceIn(0f, 1f)) * restartMotion.value
            }, progressState, daily = calendar, restartKey = restarts, onHome = home, onRestart = {
                store.restartBoard(progressKey)
                progressState.value = store.progress(progressKey, level)
                elapsed = 0L
                started = SystemClock.uptimeMillis().takeUnless {
                    lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == false
                }
                restarts++
            },
                onProgress = { next, solved ->
                    val stamped = next.copy(inputDate = today(), dailyEligible = kind == "daily")
                    progressState.value = stamped
                    if (solved) finish(stamped)
                    else store.saveProgress(progressKey, stamped, route, currentElapsed())
                },
                onSolved = { if (result == null) finish(progress) },
                onCelebrated = { showResult = result != null }, engine = boardEngine,
                onWord = { if (kind != "replay") store.countWord() }) { word, found, respond ->
                val bonuses = progress.bonus.map(String::lowercase)
                respond(boardEngine.classify(level, word, found + bonuses))
            }
        }
        if (showResult) {
            val subtitle = when {
                code != null -> stringResource(R.string.custom_grid)
                tier != null -> tier.levelTitle(index)
                else -> stringResource(R.string.daily, dailyTitle(index, dailyTier))
            }
            val solved = checkNotNull(result)
            val definitions = remember { Definitions() }
            var layer by remember { mutableStateOf<LayoutCoordinates?>(null) }
            DefinitionLayer(definitions, level.language, palette, Modifier.fillMaxSize().onGloballyPositioned { layer = it }, boardEngine) {
            BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer {
                alpha = resultMotion.value
                if (!reducedMotion) translationY = 36.dp.toPx() * (1f - resultMotion.value)
            }, contentAlignment = Alignment.TopCenter) {
                val total = level.words.size
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val roomy = maxHeight >= 480.dp * scale
                // Fits the window; only a very large font, or a window split very short, scrolls.
                val fits = !largeFont && (maxHeight >= 360.dp || maxWidth > maxHeight)
                val scrollBody = !fits && (progress.bonus.isEmpty() || !roomy)
                // A taller grid keeps its letters readable where the window allows it.
                val gridHeight = if (maxHeight >= 640.dp * scale) 200.dp else 132.dp
                val hints = progress.hinted.size
                val entrance = remember { Animatable(0f) }
                LaunchedEffect(entrance) { entrance.animateTo(1f, tween(620, easing = LinearEasing)) }
                val feedback = rememberFeedback()
                Page("result", palette, stringResource(R.string.solved), home, scroll = scrollBody, tiles = {
                    if (code != null || calendar) {
                        val squares = level.words.joinToString("") { word ->
                            if (word.cells().any { it in progress.hinted }) "🟨" else "🟩"
                        }
                        val counts = listOfNotNull(
                            pluralStringResource(if (code != null) R.plurals.custom_bonus_count else R.plurals.bonus_count,
                                progress.bonus.size, progress.bonus.size),
                            pluralStringResource(R.plurals.hints, hints, hints).takeIf { code != null || hints > 0 })
                        if (code != null) {
                            val shared = level.shareCode(code)
                            ShareMenu(palette, stringResource(R.string.custom_share, squares, total,
                                counts.joinToString(" · "), shared, BuildConfig.STORE_URL))
                            ShareMenu(palette, codeMessage(shared), code = true, main = false)
                        } else {
                            ShareMenu(palette, stringResource(R.string.daily_share, subtitle, squares,
                                stringResource(R.string.count_out_of, total, total), counts.joinToString(" · ")))
                        }
                    } else if (tier != null) ActionTile("next", "next", stringResource(R.string.next), palette, main = true) {
                        store.advance(tier, index, route)
                        store.closeBoard()
                        navigate("endless:${tier.name}:${index + 1}")
                    }
                }) {
                    val header: @Composable () -> Unit = {
                        Label(subtitle, 17, palette.muted, multiline = true)
                        if (kind == "replay") Label(stringResource(R.string.replay_note), 14, palette.muted,
                            Modifier.testTag("replay-note"), multiline = true)
                    }
                    // Every result has all its words, so the tiles show what varies.
                    val summary: @Composable () -> Unit = {
                        ResultTiles(listOf(
                            ResultTile(R.string.result_hints, hints) { "$it" },
                            ResultTile(R.string.result_bonus, progress.bonus.size) { "+$it" },
                            ResultTile(R.string.result_time, solved.seconds.toInt()) { it.toLong().minutesSeconds() },
                        ), palette, entrance.asState())
                    }
                    val solvedGrid: @Composable (Dp) -> Unit = { height ->
                        SolvedGrid(level, height, palette, entrance.asState()) { words, grid, cells ->
                            layer?.let { outer ->
                                val origin = outer.localBoundingBoxOf(grid, false).topLeft
                                feedback(definitions.show(words, cells.map { it.translate(origin) }), 0)
                            }
                        }
                    }
                    val bonus: @Composable (Modifier) -> Unit = { modifier ->
                        if (progress.bonus.isNotEmpty()) BonusWords(progress.bonus, palette,
                            modifier.fillMaxWidth().testTag("result-bonus"),
                            scroll = !scrollBody, wordTag = "result-bonus-word") {
                            feedback(definitions.show(listOf(it), bonus = true), 0)
                        }
                    }
                    if (!fits) {
                        header()
                        summary()
                        if (roomy) solvedGrid(gridHeight)
                        bonus(if (scrollBody) Modifier else Modifier.weight(1f, fill = false))
                        // A short window keeps the bonus words in sight; the grid is a scroll away.
                        if (!roomy) solvedGrid(gridHeight)
                    } else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val side = maxWidth > maxHeight * 1.6f
                        // The words keep at least one row; the grid has the rest, up to its own height.
                        val words = if (progress.bonus.isEmpty()) 0.dp else 80.dp + 23.dp * scale
                        // The grid and the words keep the order they have on a page that scrolls.
                        val gridAndWords: @Composable (Modifier) -> Unit = { modifier ->
                            BoxWithConstraints(modifier) {
                                val room = maxHeight
                                val height = (room - words).coerceIn(0.dp, gridHeight)
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (roomy) solvedGrid(height)
                                    bonus(if (roomy) Modifier.weight(1f, fill = false)
                                        else Modifier.heightIn(max = maxOf(0.dp, room - height - 8.dp)))
                                    if (!roomy) solvedGrid(height)
                                }
                            }
                        }
                        // A wide, short body shows two columns, read left then right.
                        if (side) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(8.dp)) {
                                header()
                                summary()
                                if (roomy) BoxWithConstraints(Modifier.weight(1f)) {
                                    solvedGrid(minOf(maxHeight, gridHeight))
                                }
                            }
                            if (roomy) Column(Modifier.weight(1f).fillMaxHeight()) { bonus(Modifier) }
                            else gridAndWords(Modifier.weight(1f).fillMaxHeight())
                        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            header()
                            summary()
                            gridAndWords(Modifier.weight(1f, fill = false))
                        }
                    }
                }
            }
            }
        }
    }
}

/** The solved grid; where its letters can be read, a tap on a word asks for its definition. */
@Composable
private fun SolvedGrid(
    level: Level, height: Dp, p: Palette, entrance: State<Float>,
    ask: (List<String>, LayoutCoordinates, List<Rect>) -> Unit,
) {
    val letters = remember(level) {
        level.words.flatMap { word -> word.cells().zip(word.word.uppercase().toList()) }.toMap()
    }
    val ink = p.tileGlyph(LocalGameSettings.current.dark())
    val label = stringResource(R.string.definition)
    BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.matchParentSize()) {
            drawGridPreview(letters.keys, ink, 32.dp.toPx()) { _, diagonal -> entrance.value.phase(diagonal, .03f) }
        }
        val top = letters.keys.minOf(Cell::r)
        val left = letters.keys.minOf(Cell::c)
        val rows = letters.keys.maxOf(Cell::r) - top + 1
        val columns = letters.keys.maxOf(Cell::c) - left + 1
        // The same fit as drawGridPreview.
        val unit = minOf(maxWidth / (columns + 1), height / (rows + 1), 32.dp)
        if (unit < 12.dp) return@BoxWithConstraints
        val side = unit * .84f
        val x = (maxWidth - unit * columns) / 2
        val y = (height - unit * rows) / 2
        val density = LocalDensity.current
        var grid by remember { mutableStateOf<LayoutCoordinates?>(null) }
        fun bounds(cell: Cell) = with(density) {
            Rect(Offset((x + unit * (cell.c - left)).toPx(), (y + unit * (cell.r - top)).toPx()), Size(side.toPx(), side.toPx()))
        }
        Box(Modifier.matchParentSize().onGloballyPositioned { grid = it }) {
            for ((cell, letter) in letters) key(cell) {
                fun open() {
                    val words = level.words.filter { cell in it.cells() }
                    grid?.let { at -> ask(words.map { it.word }, at, words.flatMap { it.cells() }.map(::bounds)) }
                }
                // The letter is the tagged node itself, as on the board.
                Label(letter.toString(), (side.value * .6f).toInt(), p.bg,
                    Modifier.offset(x + unit * (cell.c - left), y + unit * (cell.r - top)).size(side)
                        .testTag("cell:${cell.r}:${cell.c}")
                        .clickable(interactionSource = null, indication = null, onClickLabel = label, role = Role.Button) { open() }
                        .wrapContentSize(Alignment.Center).graphicsLayer {
                            alpha = entrance.value.phase(cell.r - top + cell.c - left, .03f)
                        }, bold = true, fixed = true)
            }
        }
    }
}

@Composable
internal fun <T> load(key: Any, dispatcher: CoroutineDispatcher, initial: T? = null, onLoaded: (T) -> Unit = {}, read: suspend () -> T) =
    produceState<Result<T>?>(initial?.let { Result.success(it) }, key) {
        val result = if (initial != null) Result.success(initial) else withContext(dispatcher) { runCatching { read() } }
        result.onSuccess(onLoaded)
        value = result
    }

/**
 * A Back callback heard only while started, as a BackHandler is. Its owner switches it with
 * [OnBackPressedCallback.isEnabled] at once; a BackHandler learns of a change only at the next recomposition, and a
 * quick second Back would be swallowed in between. [onBack] may switch the callback off, so that the next Back goes on
 * to the next callback.
 */
@Composable
internal fun rememberBackCallback(enabled: Boolean = false, onBack: OnBackPressedCallback.() -> Unit): OnBackPressedCallback {
    val current by rememberUpdatedState(onBack)
    val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
    val callback = remember(dispatcher) {
        object : OnBackPressedCallback(enabled) {
            override fun handleOnBackPressed() = current()
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(dispatcher, owner) {
        dispatcher.addCallback(owner, callback)
        onDispose { callback.remove() }
    }
    return callback
}

// Content still on its way in takes no input: no focus, keys or accessibility actions, and no touches under the shield.
@Composable
internal fun Modifier.deaf(on: Boolean): Modifier {
    // Focus taken before going deaf is dropped too.
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(on) { if (on && focused) focus.clearFocus() }
    return onFocusChanged { focused = it.hasFocus }
    // Cleared semantics keep the whole subtree out of Android's accessibility tree, not just this node.
        .then(if (on) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
        .onPreviewKeyEvent { on }
        .focusProperties { onEnter = { if (on) cancelFocusChange() } }.focusGroup()
}

@Composable
internal fun BoxScope.TouchShield() = Box(Modifier.matchParentSize().pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent().changes.forEach { it.consume() }
    }
})

private data class Waiting(val message: Int, val failure: Throwable?)

/**
 * The one handoff from loader to content. A null [value] shows the loader, or [unavailable] once loading failed;
 * what arrives later crossfades in, and takes input once it is in. The loader reads only its own state, so it leaves
 * as it looked.
 */
@Composable
internal fun <T : Any> Arriving(value: T?, unavailable: Int? = null, failure: Throwable? = null, content: @Composable (T) -> Unit) {
    val target: Any = value ?: Waiting(unavailable ?: R.string.loading, failure)
    val seek = remember { SeekableTransitionState(target) }
    val handoff = rememberTransition(seek, "handoff")
    // With animations removed this is still a short fade, as for the other fades of that mode.
    val reducedMotion = reducedBoardMotion()
    // A target that turns back equals the current state while the other side is still fading out,
    // so input also stays closed while the latest animation runs.
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        moving = true
        try {
            withContext(if (reducedMotion) FadeDuration else EmptyCoroutineContext) { seek.animateTo(target) }
        } catch (_: CancellationException) {
            // A newer target takes over. An interruption of this one alone settles it, or input would stay closed.
            ensureActive()
            seek.snapTo(target)
        }
        moving = false
    }
    val busy = moving || seek.currentState != target
    Box(Modifier.fillMaxSize().deaf(busy)) {
        handoff.Crossfade(Modifier.fillMaxSize(), tween(180)) { shown ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                @Suppress("UNCHECKED_CAST")
                if (shown is Waiting) Loading(shown.message, shown.failure, leaving = shown != target)
                else content(shown as T)
            }
        }
        if (busy) TouchShield()
    }
}

@Composable
private fun WithEngine(result: Result<Engine>?, unavailable: Int, content: @Composable (Engine) -> Unit) =
    Arriving(result?.getOrNull(), unavailable.takeIf { result?.isFailure == true }, result?.exceptionOrNull(), content)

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
private fun Loading(message: Int, failure: Throwable?, leaving: Boolean) {
    val p = rememberPalette()
    // A load that finishes quickly never shows the label: a loader on its way out stops where it is.
    val shown = remember { Animatable(0f) }
    LaunchedEffect(leaving) { if (!leaving) shown.animateTo(1f, tween(180, delayMillis = 240)) }
    Column(Modifier.fillMaxSize().background(p.bg).graphicsLayer { alpha = shown.value },
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Label(stringResource(message), 17, p.muted, if (message == R.string.loading) Modifier.testTag("loading") else Modifier)
        if (failure != null) Label(failure.javaClass.simpleName, 13, p.muted)
    }
}

internal fun Long.minutesSeconds() = "${this / 60}:${(this % 60).toString().padStart(2, '0')}"

@Composable
internal fun codeMessage(code: String) = stringResource(R.string.grid_code_share, code, BuildConfig.STORE_URL)

@Composable
internal fun ShareMenu(p: Palette, text: String, code: Boolean = false, main: Boolean = true) {
    val context = LocalContext.current
    ActionTile(if (code) "share-code" else "share", "share",
        stringResource(if (code) R.string.share_code else R.string.share), p, main = main, description = text.takeUnless { code }) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null))
    }
}

@Composable
internal fun Page(
    tag: String, p: Palette, title: String, home: (() -> Unit)? = null, modifier: Modifier = Modifier,
    scroll: Boolean = true,
    actions: @Composable ColumnScope.(compact: Boolean) -> Unit = {},
    tiles: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(compact: Boolean) -> Unit,
) = BoxWithConstraints(modifier.widthIn(max = 540.dp).fillMaxSize().testTag(tag)) {
    val compact = scroll && maxHeight < 240.dp
    val heading: @Composable () -> Unit = { Label(title, 27, p.ink, bold = true, multiline = true) }
    val edge = if (compact) 4.dp else if (!scroll && maxHeight < 420.dp) 8.dp else 16.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = edge),
        Arrangement.spacedBy(8.dp)) {
        if (!compact) heading()
        val body = Modifier.weight(1f).fillMaxWidth()
        Column(if (scroll) body.verticalScroll(rememberScrollState()) else body, Arrangement.spacedBy(8.dp)) {
            if (compact) heading()
            content(compact)
        }
        actions(compact)
        if (home != null) ActionRow(only = tiles == null) {
            ActionTile("home", "home", stringResource(R.string.home), p, beat = Beat.Close, onClick = home)
            tiles?.invoke()
        }
    }
}

@Composable
internal fun Menu(tag: String, text: String, p: Palette, accent: Boolean = false,
                 description: String? = null, multiline: Boolean = false, enabled: Boolean = true,
                 modifier: Modifier = Modifier.fillMaxWidth(), alignment: Alignment = Alignment.CenterStart,
                 horizontalPadding: Dp = 16.dp, onClick: () -> Unit) {
    val highlighted = accent && enabled
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    val surface = modifier.menuClick(tag, enabled, onClick = onClick)
        .background(if (highlighted) p.accent else p.surface, RoundedCornerShape(14.dp))
        .then(semantics).padding(horizontal = horizontalPadding).wrapContentSize(alignment)
    Label(text, 17, if (highlighted) p.onAccent else if (enabled) p.ink else p.muted, surface, multiline = multiline)
}

@Composable
internal fun Modifier.menuClick(
    tag: String, enabled: Boolean = true, beat: Beat? = Beat.Tap, onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    var clicks by remember { mutableIntStateOf(0) }
    val feedback = rememberFeedback()
    return pressScale(interaction, clicks).testTag(tag).clickable(interaction, indication = null, enabled = enabled, role = Role.Button) {
        clicks++
        // Null: the action gives its own beat.
        if (beat != null) feedback(beat, 0)
        onClick()
    }
}

@Composable
internal fun Modifier.pressScale(interaction: MutableInteractionSource, clicks: Int): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val rebound = spring<Float>(.78f, 850f)
    val hold by animateFloatAsState(if (pressed) .96f else 1f, rebound)
    val pulse = remember { Animatable(1f) }
    if (clicks != 0) LaunchedEffect(clicks) {
        pulse.animateTo(.96f, tween(60))
        pulse.animateTo(1f, rebound)
    }
    return sizeIn(minWidth = 48.dp, minHeight = 48.dp).graphicsLayer { uniformScale(minOf(hold, pulse.value)) }
}

@Composable
private fun LanguagePicker(p: Palette, choose: (String) -> Unit) {
    val pop = eventMotion(Unit, .6f, 1f, spring(.5f, 260f), initial = .6f)
    Page("language-picker", p, stringResource(R.string.wordmark), modifier = Modifier.widthIn(max = 360.dp),
        scroll = false, actions = {
            Menu("lang:en", stringResource(R.string.english), p, alignment = Alignment.Center) { choose("en") }
            Menu("lang:ru", stringResource(R.string.russian), p, alignment = Alignment.Center) { choose("ru") }
        }) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            HomeGlyph("mark", p.tileGlyph(LocalGameSettings.current.dark()),
                Modifier.size(minOf(96.dp, maxWidth, maxHeight)).graphicsLayer { uniformScale(pop.value) })
        }
    }
}

@Composable
private fun YoQuestion(p: Palette, answer: (Boolean) -> Unit) {
    // A short window gives the text its width.
    val short = !largeFont && LocalConfiguration.current.screenHeightDp < 480
    Page("yo-question", p, stringResource(R.string.yo_title), modifier = Modifier.widthIn(max = if (short) 540.dp else 360.dp), actions = {
        Menu("yo:on", stringResource(R.string.yo_on), p, alignment = Alignment.Center) { answer(true) }
        Menu("yo:off", stringResource(R.string.yo_off), p, alignment = Alignment.Center) { answer(false) }
    }) {
        Label(stringResource(R.string.yo_question), 19, p.ink, multiline = true)
    }
}

@Composable
internal fun weekday(index: Int, style: DateTextStyle = DateTextStyle.SHORT) = dailyDate(index).dayOfWeek.getDisplayName(style,
    LocalResources.current.configuration.locales[0])

@Composable
private fun dailyTitle(index: Int, tier: Tier) =
    stringResource(R.string.daily_title, index + 1, weekday(index)) + " · " + tier.title()

@Composable
internal fun Tier.title() = stringResource(when (this) {
    Tier.EASY -> R.string.easy
    Tier.MEDIUM -> R.string.medium
    Tier.HARD -> R.string.hard
    Tier.EXPERT -> R.string.expert
})

@Composable
private fun Tier.levelTitle(index: Int) = stringResource(R.string.tier_level, title(), index + 1)

internal data class GameSettings(
    val tapMode: Boolean = false, val sound: Boolean = true, val haptics: Boolean = true,
    val theme: String = "system", val chaos: Boolean = false, val lockPortrait: Boolean = false,
    val volume: Int = USUAL_VOLUME,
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

internal val progressSaver = Saver<GameProgress, String>(
    save = { it.encode() }, restore = { runCatching { GameProgress.decode(it) }.getOrNull() },
)

@Composable
internal fun PlayGame(
    level: Level, modifier: Modifier, progressState: MutableState<GameProgress>,
    hud: (@Composable () -> Unit)? = null, onProgress: (GameProgress, Boolean) -> Unit = { _, _ -> }, onSolved: (() -> Unit)? = null,
    onCelebrated: (() -> Unit)? = null, bloomReset: Boolean = false,
    demoWord: String? = null, onHome: (() -> Unit)? = null, onRestart: () -> Unit = {},
    bloomMenu: GameMenuState? = null, restartKey: Int = 0, daily: Boolean = false, canHint: Boolean = true,
    // Hints that cost something go to their owner, who replies whether the letter opened and the stage cleared.
    buyHint: ((Cell, (Boolean, Boolean) -> Unit) -> Unit)? = null,
    engine: Engine? = null,
    // A card opened from the grid is on screen.
    onGridCard: () -> Unit = {},
    // The player found a new word, in the grid or beyond it.
    onWord: () -> Unit = {},
    cardInset: Int = 0, // px at the bottom that a definition card keeps clear
    submit: (String, Set<String>, (Trace) -> Unit) -> Unit,
) {
    val timed = hud != null
    val tapMode = LocalGameSettings.current.tapMode
    val p = rememberPalette(level.tier.ordinal)
    val feedback = rememberFeedback()
    val reducedMotion = reducedBoardMotion()
    val gameKey = if (timed) "bloom" else listOf(level.tier.name, level.wheel, level.root, level.words, level.reveal,
        level.difficulty, level.step, level.ops)
    val localMenu = remember { GameMenuState() }
    val menu = bloomMenu ?: localMenu
    key(gameKey, restartKey) {
        val wordCells = remember(level.words) { level.words.map(Placed::cells) }
        val cells = remember(level.words) {
            level.words.flatMapIndexed { i, word -> wordCells[i].zip(word.word.map(Char::uppercase)) }.toMap()
        }
        val (cols, rows, midpoint) = remember(cells, level.tier) { gridExtent(cells.keys, level.tier, timed) }
        var progress by progressState
        fun dailySpent() = daily && progress.hinted.isNotEmpty()
        var showBonus by rememberSaveable { mutableStateOf(false) }
        var completed by rememberSaveable { mutableStateOf(false) }
        var picking by rememberSaveable { mutableStateOf(false) }
        var refusedHints by remember { mutableIntStateOf(0) }
        val definitions = remember { Definitions() }
        var playBounds by remember { mutableStateOf(Rect.Zero) }
        var touching by remember { mutableStateOf(false) }
        // Held here so that it is armed in the same turn as the list reopens.
        val listBack = rememberDismissBack(showBonus) { showBonus = false }
        fun openBonus() {
            definitions.close()
            showBonus = true
            listBack.isEnabled = true
        }
        LaunchedEffect(level.words, picking, completed, menu.mounted) { definitions.close() }
        if (timed) LaunchedEffect(level.step, canHint, menu.mounted) { picking = false }
        var pulse by remember(level.words) { mutableStateOf(0 to emptyList<Cell>()) }
        var flights by remember { mutableStateOf(emptyList<Flight>()) }
        var previous by remember { mutableStateOf<ClearedBoard?>(null) }
        val boardEntry = if (timed && !reducedMotion)
            eventMotion(Unit, 0f, 1f, tween(190), initial = 0f) else null
        val growth = remember(previous, level.step, reducedMotion) {
            previous?.takeIf { it.step < level.step }?.let {
                val kept = level.words.filter { word -> word in it.words }.flatMapTo(mutableSetOf(), Placed::cells)
                if (bloomReset || kept.isEmpty() || reducedMotion)
                    Growth(it, emptySet(), emptyMap(), fadeAt = if (reducedMotion) 0 else 220)
                else Growth(it, kept, growthDelays(wordCells, kept))
            }
        }
        val bloomTime = remember(growth) { Animatable(0f) }
        val refit by remember(bloomTime) { derivedStateOf { motionFraction(bloomTime.value, 220, 450) } }
        if (growth != null) LaunchedEffect(growth) {
            snapshotFlow { flights.none { it.step == growth.old.step } }.first { it }
            feedback(Beat.Stage, 0)
            val duration = growth.fadeAt?.plus(180) ?:
                maxOf(670, (growth.delays.values.maxOrNull() ?: 0) + 240)
            withContext(if (reducedMotion) FadeDuration else EmptyCoroutineContext) {
                bloomTime.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing))
            }
            if (previous == growth.old) previous = null
        }
        val winTime = remember { Animatable(0f) }
        var celebrating by remember { mutableStateOf(false) }
        if (completed && onCelebrated != null) LaunchedEffect(Unit) {
            if (!reducedMotion) snapshotFlow { flights.isEmpty() }.first { it }
            feedback(Beat.Win, 0)
            if (!reducedMotion) {
                celebrating = true
                winTime.animateTo(900f, tween(900, easing = LinearEasing))
                celebrating = false
            }
            onCelebrated()
        }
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
            if (onCelebrated == null) feedback(Beat.Win, 0)
            onSolved()
        }
        fun update(next: GameProgress) {
            progress = next
            onProgress(next, found.names.size == total)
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
        val bonusShown = remember { Animatable(0f) }
        LaunchedEffect(showBonus) {
            withContext(FadeDuration) { bonusShown.animateTo(if (showBonus) 1f else 0f, tween(140)) }
        }
        val bonusOpen by remember { derivedStateOf { showBonus || bonusShown.value > 0f } }
        DefinitionLayer(definitions, level.language, p, modifier.fillMaxSize().background(p.bg).deaf(menu.mounted || bonusOpen)
            .onGloballyPositioned { origin = it.positionInWindow() }, engine, onGridCard, cardInset) {
            val density = LocalDensity.current
            val width = maxWidth
            val height = maxHeight
            val feature = fold
            val horizontal = feature?.takeIf { it.orientation == FoldingFeature.Orientation.HORIZONTAL }?.bounds
            val vertical = feature?.takeIf { it.orientation == FoldingFeature.Orientation.VERTICAL }?.bounds
            fun x(px: Int) = with(density) { (px - origin.x).toDp() }.coerceIn(0.dp, width)
            fun y(px: Int) = with(density) { (px - origin.y).toDp() }.coerceIn(0.dp, height)
            val belowHinge = horizontal?.let { y(it.bottom) }

            val fullHeader = if (demoWord != null) 0.dp else minOf(height, if (height < 520.dp) 56.dp else 84.dp)
            val minWord = if (tapMode) 48.dp else 32.dp
            val minGridHeight = (16 + 24 * rows + 4 * (rows - 1)).dp
            val compactHeader = (height - minGridHeight - minimumWheel - minWord).coerceIn(0.dp, fullHeader)
            val desiredHeader = if (horizontal != null) fullHeader else compactHeader.takeIf { it >= 32.dp } ?: 0.dp
            val stackHeader = if (timed || onHome != null) maxOf(desiredHeader, minOf(height, 48.dp)) else desiredHeader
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
            val grid = if (sideBySide) sideGrid else stackGrid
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
            val gridTopLeft = Offset((gridWidth - grid.width).value / 2,
                header.value + (gridHeight - grid.height).value / 2)
            val stride = (grid.cell + grid.gap).value
            val fit = BoardCamera(grid.cell.value, stride,
                gridTopLeft + Offset(grid.width.value, grid.height.value) / 2f - midpoint * stride)
            val camera = if (growth == null || growth.fadeAt != null) fit else growth.old.camera.toward(fit, refit)
            val currentCamera by rememberUpdatedState(camera)
            val currentFit by rememberUpdatedState(fit)

            val hasMenu = onHome != null || bloomMenu != null
            val reserveMenu = hasMenu && vertical == null
            val headerSize = Modifier.size(if (vertical != null) gridWidth else width, header)
                .padding(end = if (reserveMenu) 56.dp else 0.dp)
            if (hud != null) Box(headerSize, contentAlignment = Alignment.Center) { hud() }
            else if (header >= 32.dp) Box(headerSize.padding(end = if (reserveMenu) 4.dp else 20.dp),
                contentAlignment = Alignment.CenterEnd) {
                val countDescription = pluralStringResource(R.plurals.words_found, total, count, total)
                val entryCount = remember { count }
                val countBump = eventMotion(count.takeIf { it > entryCount }, 1.2f, 1f, spring(.5f, 500f))
                Box(Modifier.graphicsLayer { uniformScale(countBump.value) }
                    .background(p.surface, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp)
                    .semantics { contentDescription = countDescription }) {
                    Label(stringResource(R.string.count_out_of, count, total), 14, p.ink)
                }
            }
            fun finishing() = completed && onCelebrated != null
            // The cleared board stays for the growth into the next one.
            fun keepBoard() {
                flights = flights.filter { it.step == level.step }
                previous = ClearedBoard(level.step, level.words, cells, currentCamera)
            }
            // While picking, a tap on an empty cell opens its letter.
            fun cellTapped(cell: Cell) {
                if (!picking || dailySpent() || finishing() || cell in progress.revealed) return
                picking = false
                fun open(cleared: Boolean) {
                    update(progress.copy(revealed = progress.revealed + cell, hinted = progress.hinted + cell))
                    if (cleared) keepBoard()
                    feedback(Beat.Hint, 0)
                }
                if (buyHint == null) open(false)
                else buyHint(cell) { opened, cleared ->
                    if (opened) open(cleared) else { picking = false; refusedHints++; feedback(Beat.Miss, 0) }
                }
            }
            // Reads states only: the cells keep the first `define` they were given.
            fun bounds(cell: Cell, view: BoardCamera) = with(density) {
                val at = view.at(cell)
                val half = view.side / 2
                Rect((at.x - half).dp.toPx(), (at.y - half).dp.toPx(), (at.x + half).dp.toPx(), (at.y + half).dp.toPx())
            }
            val playRect = with(density) {
                Rect(playX.toPx(), playY.toPx(), width.toPx(), (playY + play.height).toPx())
            }
            SideEffect { playBounds = playRect }
            // A new resting layout would leave the card over the word or the wheel.
            LaunchedEffect(fit, playRect) { definitions.close() }
            // A crossing shows every found word through it, and no other.
            fun define(cell: Cell) {
                if (picking || finishing()) return
                val words = level.words.indices.filter {
                    level.words[it].word in found.names && cell in wordCells[it]
                }
                if (words.isEmpty()) return
                val shown = words.flatMap { wordCells[it] }
                // A moving camera carries the cells from here to their resting places.
                // The wheel is no longer needed once every word is found, so the card may cover it (tutorial's last step).
                feedback(definitions.show(words.map { level.words[it].word }, shown.map { bounds(it, currentFit) },
                    playBounds.takeUnless { demoWord != null && found.names.size == total }, shown.map { bounds(it, currentCamera) }), 0)
            }
            // Lambdas, not references: two references to a local function are equal whatever they capture,
            // so a kept one would answer for the stage before.
            Crossword(cells, grid, gridTopLeft, camera, found.filled, progress.revealed, pulse,
                flights, level.step, p, growth, bloomTime.asState(), winTime.asState().takeIf { celebrating }, boardEntry,
                picking, { cellTapped(it) }, { cell: Cell -> define(cell) }.takeUnless { finishing() || touching })
            if (celebrating) WinDots(fit.at(midpoint), grid, p, winTime.asState(), Modifier.matchParentSize())
            fun hint() {
                if (!finishing() && !dailySpent()) picking = !picking && !progress.revealed.containsAll(cells.keys)
            }
            PlayArea(level.wheel.uppercase(), play.wheel, width - playX, play.word, play.controlsBelow,
                progress.bonus.size, p, feedback, Modifier.offset(playX, playY).pointerInput(Unit) {
                    // While a finger is on the play area, no cell offers its definition.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        touching = true
                        try {
                            do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed })
                        } finally { touching = false }
                    }
                },
                onHint = { hint() }.takeIf { demoWord == null }, canHint = canHint,
                hintsLeft = if (!daily) null else if (dailySpent()) 0 else 1,
                onBonus = { openBonus() }, acceptsInput = { !finishing() },
                demoWord = demoWord.takeIf { count == 0 }, picking = picking, refusedHints = refusedHints,
                onTrace = { picking = false }) { word, starts, respond ->
                submit(word, found.names) { verdict ->
                    val result = when {
                        !timed && verdict is Trace.Grid && level.words[verdict.index].word in found.names -> Trace.Found
                        verdict == Trace.Bonus && word in progress.bonus -> Trace.Found
                        else -> verdict
                    }
                    val beat = when (result) {
                        is Trace.Grid -> {
                            val hit = wordCells[result.index]
                            if (!reducedMotion) {
                                val duration = if (timed) 190 else 240
                                val stagger = if (timed) 16 else 24
                                flights += hit.zip(starts).mapIndexedNotNull { i, (cell, start) ->
                                    if (cell in progress.revealed) return@mapIndexedNotNull null
                                    Flight(level.step, cell, cells.getValue(cell), start.center - origin, play.wheel,
                                        duration, i * stagger, start.diameterPx())
                                }
                            }
                            // Bloom lists a word as bonus until its slot is solved: it was counted then.
                            if (word !in progress.bonus) onWord()
                            update(progress.copy(revealed = progress.revealed + hit))
                            if (timed && found.names.size == total) keepBoard()
                            Beat.Grid.takeIf { timed || found.names.size < total }
                        }
                        Trace.Bonus -> {
                            onWord()
                            update(progress.copy(bonus = progress.bonus + word))
                            Beat.Bonus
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
            for (flight in flights) key(flight.step, flight.cell) {
                val target = if (growth != null && flight.step == growth.old.step) growth.old.camera else camera
                FlyLetter(flight, target, p) { flights = flights - flight }
            }
            if (hasMenu && !finishing()) GameMenuButton(p, menu, Modifier.align(Alignment.TopEnd).padding(end = 8.dp))
        }
        if (bonusOpen) Overlay({ showBonus = false }, back = listBack) { choose ->
            BonusWords(progress.bonus, p, define = {
                choose { feedback(definitions.show(listOf(it), keep = playBounds, bonus = true, reopen = ::openBonus), 0) }
            }, modifier = Modifier.align(Alignment.Center).widthIn(min = 160.dp, max = 340.dp).heightIn(max = maxHeight * .7f)
                .graphicsLayer {
                    alpha = bonusShown.value
                    if (!reducedMotion) uniformScale(.92f + .08f * alpha)
                }.clickable(interactionSource = null, indication = null) { choose { feedback(Beat.Close, 0) } })
        }
    }
    if (onHome != null) GameMenuSheet(p, menu, onHome, onRestart)
}

private data class Flight(
    val step: Int, val cell: Cell, val letter: String, val from: Offset, val wheel: Dp,
    val duration: Int, val delay: Int, val diameterPx: Float,
) {
    val landing get() = duration + delay
    val elapsed = Animatable(0f)
}

@Composable
private fun FlyLetter(flight: Flight, camera: BoardCamera, p: Palette, onLanded: () -> Unit) {
    LaunchedEffect(flight) {
        flight.elapsed.animateTo(flight.landing.toFloat(), tween(flight.landing, easing = LinearEasing))
        onLanded()
    }
    FlyingDisc(flight.letter, flight.wheel, flight.diameterPx, p, camera.side.dp, gridGlyphSize(camera.side),
        fraction = { motionFraction(flight.elapsed.value, flight.delay, flight.duration) }) { t ->
        val to = camera.at(flight.cell).let { Offset(it.x.dp.toPx(), it.y.dp.toPx()) }
        flight.from + (to - flight.from) * t
    }
}

@Composable
internal fun FlyingDisc(
    letter: String, wheel: Dp, diameterPx: Float, p: Palette, landingSide: Dp, landingGlyphSize: Int,
    modifier: Modifier = Modifier, badge: Boolean = false, glyphVisible: () -> Boolean = { true },
    fraction: () -> Float, center: Density.(Float) -> Offset,
) {
    val side = maxOf(1.dp, landingSide, wheel * (2 * wheelDiscRadius(start = true) / 300))
    val glyphSize = wheelGlyphSize(wheel)
    val landingGlyphScale = landingGlyphSize.toFloat() / glyphSize
    val density = LocalDensity.current
    val layoutWidth = with(density) { side.roundToPx().coerceAtLeast(1) }
    val glyphWidth = with(density) { glyphSize.dp.toPx() } / layoutWidth
    val launchDiscScale = diameterPx.coerceAtLeast(1f) / layoutWidth
    val landingDiscScale = landingSide / side
    fun glyphScale(t: Float) = 1 + (landingGlyphScale - 1) * t
    fun discScale(t: Float): Float {
        // Tiny departures expand quickly enough to back their glyph in flight.
        val progress = if (launchDiscScale < landingDiscScale) 1f - (1f - t).pow(6) else t
        return launchDiscScale + (landingDiscScale - launchDiscScale) * progress
    }
    Box(modifier.size(side).graphicsLayer {
        val t = fraction()
        val at = center(t)
        translationX = at.x - size.width / 2
        translationY = at.y - size.height / 2
        uniformScale(discScale(t))
        if (badge) alpha = ((1f - t) * 5).coerceAtMost(1f)
    }.background(p.accent, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Label(letter, glyphSize, p.onAccent, Modifier.graphicsLayer {
            val t = fraction()
            // The disc and the glyph land at different scales.
            uniformScale(glyphScale(t) / discScale(t))
            if (!glyphVisible()) alpha = 0f
        }, fixed = true, ink = ColorProducer {
            val t = fraction()
            p.inkAt((discScale(t) / (glyphWidth * glyphScale(t))).coerceIn(0f, 1f))
        })
    }
}

private fun gridGlyphSize(side: Float) = (side * .5f).toInt().coerceAtLeast(1)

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
}

// Scale and translation share a single curve in absolute grid coordinates.
private data class BoardCamera(val side: Float, val stride: Float, val origin: Offset) {
    fun at(cell: Cell) = at(Offset(cell.c.toFloat(), cell.r.toFloat()))
    fun at(point: Offset) = origin + point * stride
    fun toward(next: BoardCamera, t: Float) = BoardCamera(
        side + (next.side - side) * t, stride + (next.stride - stride) * t, origin + (next.origin - origin) * t)
}

private data class ClearedBoard(val step: Int, val words: List<Placed>, val cells: Map<Cell, String>, val camera: BoardCamera)
private data class Growth(val old: ClearedBoard, val kept: Set<Cell>, val delays: Map<Cell, Int>, val fadeAt: Int? = null)

private fun growthDelays(words: List<List<Cell>>, kept: Set<Cell>): Map<Cell, Int> {
    val arrival = kept.associateWith { 0 }.toMutableMap()
    for (word in words) {
        val crossings = word.mapIndexedNotNull { i, cell -> arrival[cell]?.let { i to it } }
        for ((i, cell) in word.withIndex()) {
            val time = crossings.minOfOrNull { (at, delay) -> delay + abs(at - i) * 40 } ?: i * 40
            arrival[cell] = minOf(arrival[cell] ?: time, time)
        }
    }
    return (arrival - kept).mapValues { (_, time) -> (time - 40).coerceAtLeast(0) }
}

@Composable
internal fun reducedBoardMotion() = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor == 0f

// Keep a brief cross-fade when the system disables movement.
internal object FadeDuration : MotionDurationScale { override val scaleFactor = 1f }

internal fun motionFraction(time: Float, start: Int, duration: Int) =
    FastOutSlowInEasing.transform(((time - start) / duration).coerceIn(0f, 1f))

@Composable
private fun WinDots(center: Offset, grid: GridFit, p: Palette, time: State<Float>, modifier: Modifier) {
    Canvas(modifier) {
        val t = time.value / 900f
        val opacity = (t * 12f).coerceAtMost(1f) * (1f - t) * .9f
        for (i in 0 until 28) {
            val angle = i * 2.39996
            val speed = (68 + 13 * (i % 9)).dp.toPx()
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            val at = Offset(
                center.x.dp.toPx() + x * (grid.width.toPx() * .16f + speed * t),
                center.y.dp.toPx() + y * (grid.height.toPx() * .10f + speed * t) + 200.dp.toPx() * t * (t - .65f),
            )
            val tint = if (i % 3 == 0) p.strong else p.bg
            drawCircle(lerp(p.accent, tint, .23f), (2f + i % 5 * .48f).dp.toPx(), at, alpha = opacity)
        }
    }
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
    cells: Map<Cell, String>, grid: GridFit, topLeft: Offset, camera: BoardCamera,
    filled: Set<Cell>, revealed: Set<Cell>, pulse: Pair<Int, List<Cell>>, flights: List<Flight>, step: Int, p: Palette,
    growth: Growth?, bloomTime: State<Float>, winTime: State<Float>?, boardEntry: State<Float>?,
    picking: Boolean, cellTapped: (Cell) -> Unit, define: ((Cell) -> Unit)?,
) {
    val firstRow = remember(cells) { cells.keys.minOfOrNull(Cell::r) ?: 0 }
    val firstColumn = remember(cells) { cells.keys.minOfOrNull(Cell::c) ?: 0 }
    val visible = remember(cells, growth) {
        val outgoing = growth?.old?.cells.orEmpty().filterKeys { it !in growth?.kept.orEmpty() }
        outgoing.map { (cell, letter) -> Triple(cell, letter, false) } +
            cells.map { (cell, letter) -> Triple(cell, letter, true) }
    }
    val gridDescription = stringResource(R.string.crossword_grid)
    val tapped by rememberUpdatedState(cellTapped)
    val view by rememberUpdatedState(camera)
    // A small cell also takes a tap within half a cell. The area reaches no farther, so it covers no control in vain.
    val reach = if (camera.side < 48f) (camera.side / 2).dp else 0.dp
    if (picking) Box(Modifier.offset(topLeft.x.dp - reach, topLeft.y.dp - reach)
        // The parent must not clamp the size, or the far sides lose their reach.
        .wrapContentSize(Alignment.TopStart, unbounded = true)
        .size(grid.width + reach * 2, grid.height + reach * 2)
        .pointerInput(cells, topLeft, revealed, reach) {
            detectTapGestures { position ->
                val tap = position - Offset(reach.toPx(), reach.toPx())
                val side = view.side.dp.toPx()
                // How far the tap is outside each cell's square.
                fun outside(cell: Cell): Float {
                    val center = view.at(cell) - topLeft
                    return Offset((abs(tap.x - center.x.dp.toPx()) - side / 2).coerceAtLeast(0f),
                        (abs(tap.y - center.y.dp.toPx()) - side / 2).coerceAtLeast(0f)).getDistance()
                }
                // A tap that lands on a letter opens nothing.
                val cell = cells.keys.firstOrNull { outside(it) == 0f } ?: cells.keys.filterNot(revealed::contains)
                    .minByOrNull(::outside)?.takeIf { outside(it) <= reach.toPx() }
                if (cell != null) tapped(cell)
            }
        })
    Box(Modifier.offset(topLeft.x.dp, topLeft.y.dp).size(grid.width, grid.height).testTag("grid")
        .semantics { contentDescription = gridDescription }) {
        for ((cell, letter, live) in visible) key(cell, !live && cell in cells) {
            val retained = cell in growth?.kept.orEmpty()
            val fadeAt = growth?.fadeAt
            val cellCamera = if (!live && growth != null && fadeAt != null) growth.old.camera else camera
            val side = cellCamera.side.dp
            val diagonal = (cell.r - firstRow + cell.c - firstColumn).coerceIn(0, 16)
            val growing = live && growth != null && fadeAt == null && !retained
            val entering = growth?.delays?.get(cell) ?: 0
            fun appearance(): Float = when {
                fadeAt != null -> motionFraction(bloomTime.value, fadeAt, 180).let { if (live) it else 1f - it }
                growing -> motionFraction(bloomTime.value, entering, 240)
                !live -> 1f - motionFraction(bloomTime.value, 210, 250)
                else -> boardEntry?.value ?: 1f
            }
            fun pop(): Float {
                val t = when {
                    winTime != null -> motionFraction(winTime.value, diagonal * 17, 245)
                    fadeAt == 0 -> 0f
                    retained || !live -> motionFraction(bloomTime.value, (diagonal * 7).coerceAtMost(45), 175)
                    growing -> appearance()
                    else -> 0f
                }
                return if (t > 0f && t < 1f) sin(PI * t).toFloat() else 0f
            }
            val solved = !live || cell in filled
            val hinted = cell in revealed && !solved
            val shown = solved || hinted
            val flight = flights.firstOrNull {
                it.cell == cell && ((live && it.step == step) || ((!live || retained) && it.step == growth?.old?.step))
            }
            val fillAmount by animateFloatAsState(if (solved) 1f else 0f, tween(150))
            fun fill() = if (flight == null) fillAmount else
                motionFraction(flight.elapsed.value, flight.landing - 96, 96)
            val glyphScale by animateFloatAsState(if (shown) 1f else .65f, spring(.56f, 430f))
            val bump = eventMotion(pulse.takeIf { cell in it.second }, .89f, 1f, spring(.46f, 490f))
            val center = cellCamera.at(cell) - topLeft
            Box(Modifier.offset(center.x.dp - side / 2, center.y.dp - side / 2).size(side).graphicsLayer {
                alpha = appearance()
                val baseScale = if (fadeAt != null) 1f else .46f + .54f * alpha
                uniformScale(baseScale + (if (growing) .22f else .13f) * pop())
            }) {
                val pickable = picking && live && !shown
                val highlight by animateFloatAsState(if (pickable) 1f else 0f, tween(180))
                Canvas(Modifier.matchParentSize().graphicsLayer { uniformScale(bump.value) }) {
                    val radius = CornerRadius(side.toPx() * .24f)
                    val stroke = 1.4.dp.toPx()
                    val fill = fill()
                    val color = lerp(lerp(p.bg, p.accent, .45f * highlight), p.accent, fill)
                    drawRoundRect(lerp(color, p.strong, .26f * pop() * fill), cornerRadius = radius)
                    if (fill < 1f) drawRoundRect(
                        lerp(if (hinted) p.strong else lerp(p.hairline, p.strong, highlight), p.accent, fill),
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
                        cornerRadius = radius, style = Stroke(stroke, pathEffect = if (hinted) dash(density) else null),
                    )
                }
                val state = stringResource(if (solved) R.string.found else if (hinted) R.string.revealed else R.string.empty)
                val position = stringResource(R.string.across_row_column, cell.r - firstRow + 1, cell.c - firstColumn + 1)
                val description = if (shown) stringResource(R.string.cell_letter_position, letter, position)
                    else if (pickable) stringResource(R.string.open_cell, position) else position
                val definable = define != null && !picking && live && cell in filled
                val definitionLabel = stringResource(R.string.definition)
                Label(if (shown) letter else "", gridGlyphSize(side.value),
                    p.ink, Modifier.matchParentSize()
                        .then(if (live) Modifier.testTag("cell:${cell.r}:${cell.c}").semantics {
                            stateDescription = state
                            contentDescription = description
                            if (pickable) {
                                role = Role.Button
                                onClick { cellTapped(cell); true }
                            }
                        } else Modifier.clearAndSetSemantics {})
                        .then(if (definable) Modifier.clickable(interactionSource = null, indication = null,
                            onClickLabel = definitionLabel, role = Role.Button) { define?.invoke(cell) } else Modifier)
                        .wrapContentSize(Alignment.Center).graphicsLayer {
                            uniformScale(glyphScale * bump.value)
                            if (hinted) translationY = (glyphScale - 1f) * 15.dp.toPx()
                            if (flight != null) alpha = 0f
                        }, fixed = true, ink = ColorProducer { p.inkAt(fill()) })
            }
        }
    }
}

internal data class Palette(
    val bg: Color, val surface: Color, val hairline: Color, val ink: Color, val muted: Color,
    val accent: Color, val strong: Color, val onAccent: Color,
) {
    val lightInk = ink.luminance() > onAccent.luminance()

    fun inkAt(fill: Float): Color = if (lightInk) {
        // The dark palette needs a polarity switch while both inks contrast with the fill.
        if (fill >= .5f) onAccent else ink
    } else lerp(ink, onAccent, fill)
}

// Expert's 45 degrees is written as 405, so that the slider reaches it through pink.
private val tierHues = floatArrayOf(165f, 250f, 315f, 405f)

/** The hue at a slider position from 0 (Easy) to 3 (Expert). */
internal fun hueAt(position: Float): Float {
    val at = position.coerceIn(0f, 3f)
    val low = at.toInt().coerceAtMost(2)
    return tierHues[low] + (tierHues[low + 1] - tierHues[low]) * (at - low)
}

internal val LocalHue = staticCompositionLocalOf<State<Float>?> { null }

@Composable
internal fun rememberPalette(tier: Int = Tier.MEDIUM.ordinal): Palette {
    // The app's difficulty decides the hue; a board shown on its own takes its level's tier.
    val degrees = LocalHue.current?.value ?: tierHues[tier]
    // A theme switch blends the colors instead of snapping.
    val shade by animateFloatAsState(if (LocalGameSettings.current.dark()) 1f else 0f, tween(180))
    return remember(degrees, shade) {
        val hue = degrees * PI / 180
        fun color(l: Float, c: Float) =
            Color(l, c * cos(hue).toFloat(), c * sin(hue).toFloat(), colorSpace = ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
        val dark = listOf(color(.17f, .009f), color(.215f, .011f), color(.51f, .013f), color(.94f, .006f),
            color(.68f, .01f), color(.8f, .065f), color(.76f, .075f), color(.2f, .02f))
        val light = listOf(color(.985f, .004f), color(.955f, .007f), color(.64f, .01f), color(.24f, .014f),
            color(.54f, .012f), color(.86f, .065f), color(.62f, .085f), color(.27f, .03f))
        val c = when (shade) {
            0f -> light
            1f -> dark
            else -> light.zip(dark) { from, to -> lerp(from, to, shade) }
        }
        Palette(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7])
    }
}

internal val appFont = FontFamily(listOf(FontWeight.Medium, FontWeight.SemiBold).map {
    Font(R.font.golos_text, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
})

@Composable
internal fun Label(text: String, size: Int, color: Color, modifier: Modifier = Modifier,
                   bold: Boolean = false, spaced: Boolean = false, fixed: Boolean = false,
                   multiline: Boolean = false, autoSize: TextAutoSize? = null, textAlign: TextAlign = TextAlign.Unspecified,
                   ink: ColorProducer? = null, maxLines: Int = Int.MAX_VALUE) {
    val style = TextStyle(color = color, fontFamily = appFont, textAlign = textAlign,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
        fontSize = if (fixed) with(LocalDensity.current) { size.dp.toSp() } else size.sp,
        letterSpacing = if (spaced) (size * .1f).sp else 0.sp)
    // Annotated text reports the measured paragraph width for wrapped labels.
    if (fixed || autoSize != null || multiline) BasicText(remember(text) { AnnotatedString(text) }, modifier, style,
        maxLines = if (multiline) maxLines else 1, softWrap = multiline, autoSize = autoSize, color = ink)
    else BasicText(text, modifier, style, maxLines = 1, softWrap = false)
}

@Composable
internal fun Control(tag: String, label: String, p: Palette, modifier: Modifier, enabled: Boolean,
                     onClick: () -> Unit, active: Boolean = false, dim: Boolean = false, beat: Beat? = Beat.Tap) {
    val fill by animateColorAsState(if (active) p.accent else if (tag == "shuffle") p.bg else p.surface, tween(160))
    val ink by animateColorAsState(if (active) p.onAccent else if (dim) p.ink.copy(alpha = .3f) else p.ink,
        tween(160))
    Box(modifier.menuClick(tag, enabled, beat, onClick)
        .background(fill, CircleShape)
        .semantics {
            contentDescription = label
            if (tag == "hint") selected = active
        }, contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(26.dp).drawWithCache {
            val u = size.width / 26f
            val stroke = Stroke(2.1f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val question = if (tag == "hint") Path().apply {
                moveTo(9.5f*u, 10.5f*u)
                cubicTo(9.5f*u, 6.5f*u, 16.5f*u, 6.5f*u, 16.5f*u, 10.5f*u)
                cubicTo(16.5f*u, 12.6f*u, 13*u, 12.6f*u, 13*u, 14.3f*u)
            } else null
            val shuffle = if (tag == "shuffle") Path().apply {
                moveTo(2*u, 7*u); lineTo(7*u, 7*u); cubicTo(12*u, 7*u, 14*u, 19*u, 19*u, 19*u); lineTo(24*u, 19*u)
                moveTo(20*u, 15*u); lineTo(24*u, 19*u); lineTo(20*u, 23*u)
                moveTo(2*u, 19*u); lineTo(7*u, 19*u); quadraticTo(10*u, 19*u, 12*u, 16*u)
                moveTo(14*u, 10*u); quadraticTo(16*u, 7*u, 19*u, 7*u); lineTo(24*u, 7*u)
                moveTo(20*u, 3*u); lineTo(24*u, 7*u); lineTo(20*u, 11*u)
            } else null
            onDrawBehind {
                when (tag) {
                    "hint" -> {
                        drawRoundRect(ink, Offset(3*u, 3*u), Size(20*u, 20*u), CornerRadius(5*u), style = stroke)
                        drawPath(question!!, ink, style = stroke)
                        drawCircle(ink, stroke.width / 2, Offset(13*u, 18.2f*u))
                    }
                    "shuffle" -> drawPath(shuffle!!, p.ink, style = stroke)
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

@Composable
internal fun eventMotion(
    event: Any?, from: Float, to: Float, spec: AnimationSpec<Float>, initial: Float = to,
    context: CoroutineContext = EmptyCoroutineContext, finished: () -> Unit = {},
): State<Float> {
    val motion = remember { Animatable(initial) }
    if (event != null) LaunchedEffect(event) {
        withContext(context) {
            motion.snapTo(from)
            motion.animateTo(to, spec)
        }
        finished()
    }
    return motion.asState()
}

internal fun GraphicsLayerScope.uniformScale(scale: Float) {
    scaleX = scale
    scaleY = scale
}

private fun dash(density: Float) = PathEffect.dashPathEffect(floatArrayOf(3.2f * density, 2.6f * density))
