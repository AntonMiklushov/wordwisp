package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.*
import com.miklushov.wordwisp.engine.*
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

// One class per part of the matrix, so that test JVMs can share it.
class FitSmallPhoneTest : FitMatrix() {
    @Test fun fits() = matrix(listOf(320 to 533), scales = listOf(1f))
}

class FitPortraitSmallTest : FitMatrix() {
    @Test fun fits() = matrix(listOf(320 to 533), scales = listOf(1.3f))
    @Test fun fitsEveryScaleAndTheme() = matrix(listOf(360 to 640), themes = listOf("light", "dark"), scales = listOf(.85f, 1f, 1.15f, 1.3f))
}

class FitPortraitTest : FitMatrix() {
    @Test fun fits() = matrix(listOf(393 to 873, 411 to 914, 600 to 960, 800 to 1280))
}

class FitLandscapeSmallTest : FitMatrix() {
    @Test fun fits() = matrix(listOf(533 to 320))
    @Test fun fitsEveryScaleAndTheme() = matrix(listOf(640 to 360), themes = listOf("light", "dark"), scales = listOf(.85f, 1f, 1.15f, 1.3f))
}

class FitLandscapeTest : FitMatrix() {
    @Test fun fits() = matrix(listOf(873 to 393, 914 to 411, 960 to 600, 1280 to 800))
}

class FitLargeFontTest : FitMatrix() {
    @Test fun scrollsToEverything() = matrix(listOf(320 to 533), scales = listOf(1.5f, 1.8f, 2f))
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class FitMatrix {
    private val context get() = RuntimeEnvironment.getApplication()
    private val languages = listOf("en", "ru")
    private val engines by lazy { languages.associateWith(context.assets::readEngine) }
    private val failures = mutableListOf<String>()
    private val results = F52ResultLayoutOracleTest()
    private val fixtures = mutableMapOf<String, F52ResultLayoutOracleTest.Fixture>()
    private val wall = 1796256000000L
    private val beats = mutableListOf<Beat>()
    // For work on one surface: -Dwordwisp.fit=<regex on the case id> in the test JVM. Unset: every case.
    private val only = System.getProperty("wordwisp.fit")?.toRegex()
    private var depth = 0

    // Review #2. Maximize occupied cells over a reproducible sample, and unfound words over 40 stages.
    private val boards by lazy { languages.associateWith { language ->
        val engine = engines.getValue(language)
        Tier.entries.flatMap { tier ->
            listOf(false, true).map { endless ->
                val (index, board) = (1..12).map { i ->
                    i to if (endless) engine.endless(tier, i, 1L) else engine.daily(tier, i)
                }.maxBy { (_, level) -> level.words.flatMap { it.cells() }.distinct().size }
                Triple(if (endless) "endless:$tier:$index" else dailyKey(index, tier), index, board)
            }
        }
    } }
    private val runs by lazy { engines.mapValues { (_, engine) ->
        var run = BloomRun.start(engine, 42, wall)
        (1..40).map {
            val start = run
            for (slot in start.stage.words) {
                if (run.stage != start.stage) break
                run = run.submit(engine, slot.word, wall).first
            }
            start
        }.maxBy { it.stage.words.size - it.solved.size }
    } }
    private val longest by lazy { languages.associateWith { language ->
        val path = if (language == "ru") "ru/definitions.bin" else "definitions.bin"
        GZIPInputStream(context.assets.open(path)).bufferedReader().useLines { lines ->
            lines.maxBy { it.substringAfterLast('\t').length }.substringBefore('\t')
        }
    } }

    protected fun matrix(windows: List<Pair<Int, Int>>, themes: List<String> = listOf("light"),
                         scales: List<Float> = listOf(1f, 1.3f)) {
        for ((w, h) in windows) for (theme in themes) for (scale in scales) window(w, h, scale, theme)
        assertTrue(failures.take(8).joinToString("\n"), failures.isEmpty())
    }

    private fun ComposeUiTest.reachDays(days: Int) {
        val expected = (days downTo 1).map { "archive:$it" }
        if (motionTagExists("page-dots")) return checkPages(expected, "archive:", true, beats)
        val grid = onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex), true)
        val seen = mutableSetOf<String>()
        while (seen.size < days) {
            if (seen.isNotEmpty()) grid.performScrollToIndex(seen.size)
            val before = seen.size
            val nodes = fitNodes()
            for (day in expected.drop(before)) {
                val tile = nodes.firstOrNull { it.fitTag == day } ?: break
                if (tile.boundsInWindow.height < tile.size.height - 1) break
                for (child in nodes.filter { it == tile || generateSequence(it.parent) { n -> n.parent }.any { n -> n.id == tile.id } }) {
                    val bounds = child.boundsInWindow
                    assertTrue("$day clips " + child.fitText, bounds.width >= child.size.width - 1 && bounds.height >= child.size.height - 1)
                }
                seen += day
            }
            assertTrue("Unreachable " + expected[before], seen.size > before)
        }
    }

    private fun window(w: Int, h: Int, scale: Float, theme: String) {
        val qualifiers = RuntimeEnvironment.getQualifiers()
        val font = RuntimeEnvironment.getFontScale()
        val orientation = if (w > h) "land" else "port"
        val night = if (theme == "dark") "night" else "notnight"
        val large = scale > 1.3f
        try {
            RuntimeEnvironment.setQualifiers("en-rUS-w" + w + "dp-h" + h + "dp-$orientation-$night-mdpi")
            RuntimeEnvironment.setFontScale(scale)
            watchdog("window $w/$h/$scale/$theme", 900) { runAndroidComposeUiTest<ComponentActivity> {
                val host = requireNotNull(activity)
                runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
                var screen by mutableStateOf<@Composable () -> Unit>({})
                val record: (Beat, Int) -> Unit = { beat, _ -> beats += beat }
                setContent { CompositionLocalProvider(LocalFeedback provides record) { key(screen) { screen() } } }
                runOnIdle {
                    assertEquals(w, host.window.decorView.width)
                    assertEquals(h, host.window.decorView.height)
                    assertEquals(scale, host.resources.configuration.fontScale, .001f)
                }
                fun tag(name: String) = onNodeWithTag(name, true)
                fun await(name: String) {
                    waitUntilAtLeastOneExists(hasTestTag(name), timeoutMillis = 4000, useUnmergedTree = true)
                    waitForIdle()
                }
                for (language in languages) {
                    val engine = engines.getValue(language)
                    fun verify(name: String, body: () -> Unit) {
                        val id = "$w/$h/$scale/$theme/$language/$name"
                        if (depth == 0 && only?.containsMatchIn(id) == false) return
                        depth++
                        // Screenshots of every checked page: -Dwordwisp.fitShots=<folder> in the test JVM.
                        var page = 0
                        onFit = System.getProperty("wordwisp.fitShots")?.let { folder -> {
                            val file = File(folder, id.replace('/', '-') + (if (page++ > 0) "-$page" else "") + ".png")
                            file.outputStream().use { out ->
                                onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap()
                                    .compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                        } }
                        try {
                            watchdog(id) { body() }
                            println("GREEN $id")
                        } catch (e: Throwable) {
                            if (e !is AssertionError && e !is ComposeTimeoutException && e !is Exception) throw e
                            val error = "$id " + e.toString().lineSequence().first().take(225)
                            failures += error
                            println("RED $error")
                        } finally {
                            depth--
                        }
                    }
                    fun show(content: @Composable () -> Unit) = runOnIdle { screen = content }
                    fun open(route: String, target: String, day: Int = 400, seed: ProgressStore.() -> Unit = {}) {
                        val prefs = host.getSharedPreferences("fit-$language-$route", 0)
                        val edit = prefs.edit().clear().currentTestInstall().putLong(ENDLESS_SALT_KEY, 1L)
                        if (route != "language") edit.putString(LANGUAGE_KEY, language)
                        if (route != "yo") edit.putBoolean("yo", false)
                        check(edit.commit())
                        ProgressStore(prefs, language).apply {
                            saveSettings(GameSettings(tapMode = route == "tutorial", sound = false, haptics = false, theme = theme))
                            seed()
                            if (route != "language") openBoard(route)
                        }
                        show { App(prefs, { launchDate.plusDays(day.toLong()) }, { wall }, { 0L }, { null }) { Result.success(engine) } }
                        await(target)
                    }
                    fun fit() = checkFit(large)
                    /** Fits every page and finds [tags] on them. */
                    fun sweep(tags: List<String>): List<Pair<String, String>> {
                        if (large) return emptyList<Pair<String, String>>().also { fit() }
                        val seen = sweepPages(beats)
                        assertEquals("On no page", emptyList<String>(), tags - seen.map { it.first }.toSet())
                        return seen
                    }
                    fun sideBySide(name: String) {
                        if (w > h) verify("landscape-$name") {
                            val wheel = tag("wheel").fetchSemanticsNode().boundsInRoot
                            val grid = tag("grid").fetchSemanticsNode().boundsInRoot
                            assertTrue("Grid $grid not beside wheel $wheel",
                                (grid.right <= wheel.left + 1 || wheel.right <= grid.left + 1) &&
                                    grid.top < wheel.bottom && wheel.top < grid.bottom)
                        }
                    }
                    for (page in listOf("settings", "about", "language", "yo", "custom", "stats")) {
                        if (page == "yo" && language != "ru") continue
                        verify(page) {
                            open(page, when (page) {
                                "language" -> "language-picker"
                                "yo" -> "yo-question"
                                else -> "$page-screen"
                            }) {
                                if (page == "custom") saveEditorShape((0..6).flatMap { r -> (0..8).map { Cell(r, it) } }.toSet())
                                if (page == "stats") {
                                    for (day in 366..400) {
                                        markPlayed(day)
                                        finish(dailyKey(day, Tier.MEDIUM), day, dailyDate(day), GameProgress(emptySet()), (day - 365) * 30000L)
                                    }
                                    for (tier in Tier.entries) finish("endless:$tier:0", null, launchDate, GameProgress(emptySet()), 1000)
                                    runBlocking {
                                        repeat(10) { i ->
                                            val run = runs.getValue(language).copy(score = 1000 + i, ended = wall + i)
                                            saveBloom(BloomSave(run, Stamp(wall, 0, null)), true, null)
                                        }
                                    }
                                }
                            }
                            when (page) {
                                "settings" -> sweep(listOf("tapMode", "sound", "haptics", "theme", "language", "chaos",
                                    "lockPortrait", "howto").map { "setting:$it" } + listOf("about", "licences"))
                                "stats" -> sweep((372..400).map { "stats-cal:${dailyDate(it)}" } +
                                    listOf("stats-words") + listOf("played", "completed").map { "stats-tile:$it" } + "stats-bloom-best" +
                                    listOf("time", "endless", "bloom").map { "stats-chart:$it" } +
                                    Tier.entries.map { "stats-bar:endless:$it" })
                                else -> fit()
                            }
                        }
                    }
                    verify("custom-errors") {
                        open("custom", "shape-errors") {
                            // Both illegal run lengths, a disconnected component and an isolated cell.
                            saveEditorShape((0..8).map { Cell(0, it) }.toSet() + setOf(Cell(3, 1), Cell(3, 2), Cell(6, 8)))
                        }
                        fit()
                    }
                    if (BuildConfig.CHAOS) verify("chaos") {
                        open("settings", "settings-screen")
                        tag("setting:chaos").performSemanticsAction(SemanticsActions.OnClick)
                        await("chaos-confirm")
                        fit()
                    }
                    for (days in listOf(1, 22, 400)) {
                        verify("archive-$days") {
                            open("archive", "archive-screen", days)
                            if (large) reachDays(days)
                            else checkPages((days downTo 1).map { "archive:$it" }, "archive:", beats = beats)
                        }
                    }
                    for (state in listOf("new", "started", "solved", "preview", "replay")) verify("home-$state") {
                        open("home", "daily", if (state == "preview") -1 else 400) {
                            val key = dailyKey(400, Tier.MEDIUM)
                            if (state == "started") saveElapsed(key, 10000)
                            if (state == "solved") finish(key, 400, dailyDate(400), GameProgress(emptySet()), 9999000)
                        }
                        if (state == "replay") tag("day:399").performClick()
                        fit()
                    }
                    for ((route, day, board) in boards.getValue(language)) verify(route) {
                        open(route, "wheel", day) { rememberLevel(route, board) }
                        sideBySide(route)
                        fit()
                    }
                    verify("menu") {
                        tag("game-menu").performClick()
                        await("menu-home")
                        fit()
                    }
                    verify("custom-play") {
                        val level = boards.getValue(language).last { it.third.tier == Tier.HARD }.third
                        val shape = level.words.flatMap { it.cells() }.toSet()
                        val route = "custom:" + ShareCode.encode(shape, seed = 1, language = language)
                        open(route, "wheel") { rememberLevel(route, level) }
                        sideBySide("custom")
                        fit()
                    }
                    for (mode in listOf("daily", "overlay", "endless", "custom")) for (count in listOf(0, 2, 30, -1)) {
                        val overlay = mode == "overlay"
                        val id = "$mode-" + if (count < 0) "all" else count
                        verify(id) {
                            val f = fixtures.getOrPut("$language-$id") { results.seedResult(host, engine, language, mode, count) }
                            ProgressStore(f.prefs, language).saveSettings(GameSettings(sound = false, haptics = false, theme = theme))
                            show { App(f.prefs, today = { f.date }) { Result.success(engine) } }
                            if (overlay) {
                                await("wheel")
                                tag("bonus words").performClick()
                                if (count != 0) await("bonus-word")
                            } else await("result")
                            if (count == 0) onNodeWithTag("page-dots", true).assertDoesNotExist()
                            if (count != 0 && (!large || motionTagExists("page-dots"))) verify("paging-$id") {
                                checkPages(f.words, if (overlay) "bonus-word" else "result-bonus-word", large, beats)
                            }
                            fit()
                        }
                    }
                    for (ended in listOf(false, true)) verify("bloom-$ended") {
                        open("bloom", if (ended) "bloom-result" else "hp") {
                            val start = runs.getValue(language)
                            val run = if (ended) start.advance(wall + 300000) else start
                            runBlocking {
                                // Nine more finished runs: the chart under the result is at its largest.
                                if (ended) repeat(9) { i ->
                                    val old = run.copy(score = 1000 + i, ended = wall + i * 86400000L)
                                    saveBloom(BloomSave(old, Stamp(wall, 0, null)), true, null)
                                }
                                saveBloom(BloomSave(run, Stamp(run.at, 0, null)), ended, null)
                            }
                        }
                        if (!ended) sideBySide("bloom")
                        else if (!large) {
                            val run = runs.getValue(language)
                            val expected = run.stage.words.filterIndexed { i, _ -> i !in run.solved }
                                .sortedWith(compareBy({ it.r }, { it.c })).map { it.word.uppercase() }
                            val seen = sweep(listOf("score", "best", "stage", "stats-chart:bloom") + (0..9).map { "bloom-top:$it" })
                            assertEquals(expected, seen.filter { it.first == "unfound-word" }.map { it.second })
                            return@verify
                        }
                        fit()
                    }
                    for (step in 1..4) verify("tutorial-$step") {
                        when (step) {
                            1 -> open("tutorial", "wheel")
                            4 -> tag("cell:0:0").performTouchInput { click() }
                            else -> {
                                val words = if (language == "en") listOf("cat", "act") else listOf("кот", "ток")
                                for (letter in words[step - 2]) {
                                    val index = (0..2).first { tag("letter:$it").fetchSemanticsNode().fitText.equals(letter.toString(), true) }
                                    tag("letter:$index").performTouchInput { click() }
                                }
                                tag("submit").performTouchInput { click() }
                            }
                        }
                        await("tutorial-step:$step")
                        sideBySide("tutorial-$step")
                        fit()
                    }
                    verify("definition") {
                        val word = longest.getValue(language)
                        // D8: the smallest strip the app keeps for a card (Definitions.kt `enough`), above a simulated wheel.
                        val card = Definitions()
                        show { DefinitionLayer(card, language, rememberPalette(), engine = engine) {} }
                        val top = 8f + maxOf(147f, 140f * scale)
                        runOnIdle { card.show(listOf(word), keep = Rect(0f, top, w.toFloat(), h.toFloat())) }
                        await("definition-text")
                        fit()
                    }
                }
            } }
        } finally {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(font)
        }
    }
}
