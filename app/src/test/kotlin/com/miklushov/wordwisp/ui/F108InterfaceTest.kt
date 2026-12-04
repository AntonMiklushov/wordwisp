package com.miklushov.wordwisp.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect as AndroidRect
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowInfoTrackerDecorator
import androidx.window.layout.WindowLayoutInfo
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlin.math.hypot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F108InterfaceTest {
    @Test fun bothHomeDetailsMeetNormalTextContrastInEveryThemeAndTier() {
        val failures = mutableListOf<String>()
        for (theme in listOf("light", "dark")) f101Window { prefs ->
            assertTrue(prefs.edit().putString("theme", theme).commit())
            val host = requireNotNull(activity)
            val store = ProgressStore(prefs, "en", host.bloomPreferences(prefs))
            val engine = host.assets.readEngine("en")
            seedBloom(store, BloomRun.start(engine, seed = 60L, now = 1000L), ended = true)
            f101App(prefs)
            for (tier in Tier.entries) {
                f101SelectTier(tier)
                for (label in listOf("level 1", "best 175")) {
                    val pixels = onNodeWithText(label, useUnmergedTree = true)
                        .assertIsDisplayed().captureToImage().toPixelMap()
                    var darkest = 1f
                    var lightest = 0f
                    for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                        val luma = pixels[x, y].luminance()
                        darkest = minOf(darkest, luma)
                        lightest = maxOf(lightest, luma)
                    }
                    val ratio = (lightest + .05f) / (darkest + .05f)
                    val result = "%s %s %s %.2f:1".format(java.util.Locale.ROOT, theme, tier, label, ratio)
                    println(result)
                    if (ratio < 4.5f) failures += result
                }
            }
        }
        assertTrue("Small Home details require 4.5:1\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun homeUtilityFallbackKeepsWholeWordsAndReachableTouchTargets() {
        for (language in listOf("en", "ru")) f101Window(F101Window(320, 640, 2f, language)) { prefs ->
            f101App(prefs)
            val tags = listOf("custom", "archive", "stats", "settings")
            for (tag in tags) f101Target(tag)
            val touchTargets = tags.map { motionTag(it).fetchSemanticsNode().touchBoundsInRoot }
            val minimum = with(density) { 48.dp.toPx() }
            for ((i, bounds) in touchTargets.withIndex()) {
                assertTrue("$language ${tags[i]} should be at least 48 dp: $bounds",
                    bounds.width >= minimum && bounds.height >= minimum)
                for (j in i + 1 until tags.size) {
                    assertFalse("$language ${tags[i]} overlaps ${tags[j]}", bounds.overlaps(touchTargets[j]))
                }
            }
        }
    }

    @Test fun shortMenuFallbackKeepsWholeWordsAndReachableActions() {
        for (language in listOf("en", "ru")) f101Window(F101Window(320, 300, 2f, language)) { prefs ->
            f101App(prefs)
            f101Tap("daily")
            waitUntilAtLeastOneExists(hasTestTag("game-menu"), 5_000)
            f101Tap("game-menu")
            val window = motionTag("game").fetchSemanticsNode().boundsInRoot
            val minimum = with(density) { 48.dp.toPx() }
            for (tag in listOf("menu-home", "menu-restart", "menu-continue")) {
                val action = f101Target(tag)
                assertTrue("$language $tag should be reachable inside $window and at least 48 dp high: $action",
                    action.height >= minimum && action.left >= window.left && action.right <= window.right &&
                        action.top >= window.top && action.bottom <= window.bottom)
            }
        }
    }

    @Test fun homeAndPageActionLabelsKeepWholeWordsAt320DpAnd200Percent() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) f101Window(F101Window(320, 640, 2f, language)) { prefs ->
            val host = requireNotNull(activity)
            val engine = host.assets.readEngine(language)
            val store = ProgressStore(prefs, language, host.bloomPreferences(prefs))
            seedBloom(store, BloomRun.start(engine, seed = 60L, now = 1000L), ended = true)
            val level = engine.daily(5)
            val progress = GameProgress(level.words.flatMap(Placed::cells).toSet())
            store.saveProgress("daily:5", progress, "daily:5", 1000)
            store.finish("daily:5", 5, launchDate.plusDays(5), progress, 1000)
            store.closeBoard()
            val shape = level.words.flatMap(Placed::cells).toSet()
            store.saveEditorShape(shape)
            store.saveEditorFill(level to ShareCode.encode(shape, seed = 1, language = language))
            f101App(prefs)
            fun measure(screen: String, tag: String, slider: Boolean = false, scroll: Boolean = true) {
                try {
                    f101Target(tag, slider, scroll)
                    println("$language 320x640 at 200% $screen/$tag: whole words")
                } catch (error: AssertionError) {
                    failures += "$language $screen/$tag: ${error.message}"
                }
            }
            for (tag in listOf("daily", "mode:endless", "mode:bloom", "difficulty", "custom", "archive", "stats", "settings")) {
                measure("Home", tag, slider = tag == "difficulty")
            }
            f101Tap("settings")
            measure("Settings", "home", scroll = false)
            f101Tap("about")
            measure("About", "home", scroll = false)
            measure("About", "source-code", scroll = false)
            f101Tap("home")
            f101Tap("daily")
            waitUntilAtLeastOneExists(hasTestTag("result"), 5_000)
            measure("Daily result", "home", scroll = false)
            measure("Daily result", "share", scroll = false)
            f101Tap("home")
            f101Tap("mode:bloom")
            waitUntilAtLeastOneExists(hasTestTag("bloom-result"), 5_000)
            for (tag in listOf("home", "share", "bloom-again")) measure("Bloom result", tag, scroll = false)
            f101Tap("home")
            f101Tap("custom")
            for (tag in listOf("generate", "share", "play-custom")) measure("Custom grid", tag, scroll = false)
            runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
            waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
            f101Tap("mode:endless")
            waitUntilAtLeastOneExists(hasTestTag("game-menu"), 5_000)
            f101Tap("game-menu")
            for (tag in listOf("menu-home", "menu-restart", "menu-continue")) measure("Game menu", tag, scroll = false)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun tapsWithinHalfASmallCellRevealTheCellAtEveryEdge() =
        f101Window(F101Window(320, 640, 1f, "en")) {
            val progress = mutableStateOf(GameProgress(emptySet()))
            setContent {
                PlayGame(edgeLevel, Modifier.fillMaxSize(), progress) { _, _, respond -> respond(Trace.None) }
            }
            val edges = listOf(
                Triple("left", Cell(0, 0), Offset(-1f, 0f)),
                Triple("right", Cell(2, 8), Offset(1f, 0f)),
                Triple("top", Cell(0, 4), Offset(0f, -1f)),
                Triple("bottom", Cell(6, 5), Offset(0f, 1f)),
            )
            val failures = mutableListOf<String>()
            for ((side, wanted, direction) in edges) {
                if (!hintIsPicking()) motionTag("hint").performTouchInput { click() }
                val edge = motionTag("cell:${wanted.r}:${wanted.c}").fetchSemanticsNode().boundsInRoot
                val root = onRoot().fetchSemanticsNode().boundsInRoot
                val size = if (direction.x != 0f) edge.width else edge.height
                val point = edge.center + direction * (size * .98f)
                assertTrue("$side fixture must hit inside the window and just outside a small cell: $point, $edge, $root",
                    root.contains(point) && !edge.contains(point) && size in 1f..<48f)
                val before = runOnIdle { progress.value.hinted }
                onRoot().performTouchInput { click(point - root.topLeft) }
                val revealed = runOnIdle { progress.value.hinted - before }
                if (revealed != setOf(wanted)) failures += "$side tap $point near $edge expected $wanted, revealed $revealed"
                else println("$side tap revealed $wanted")
            }
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        }

    @Test fun pickingLeavesOverlappingMenuTouchable() =
        tapOverlappingControl(F101Window(320, 460, 1f, "en"), edgeLevel, "game-menu") {
            motionTag("menu-continue").assertIsDisplayed()
        }

    @Test fun pickingLeavesOverlappingBonusTouchable() =
        tapOverlappingControl(F101Window(672, 390, 1f, "en"), edgeLevel, "bonus words") {
            onNodeWithText("Bonus words", useUnmergedTree = true).assertIsDisplayed()
        }

    @Test fun pickingLeavesOverlappingHintTouchable() =
        tapOverlappingControl(F101Window(320, 140, 1f, "en"), expertEdgeLevel, "hint") {
            assertFalse("A second tap at the same Hint position should cancel picking", hintIsPicking())
        }

    private fun tapOverlappingControl(
        window: F101Window, level: Level, tag: String, reacted: ComposeUiTest.() -> Unit,
    ) = f101Window(window) {
        val progress = mutableStateOf(GameProgress(emptySet()))
        setContent {
            PlayGame(level, Modifier.fillMaxSize(), progress, onHome = {}) { _, _, respond -> respond(Trace.None) }
        }
        val control = motionTag(tag)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val bounds = control.fetchSemanticsNode().touchBoundsInRoot
        val widened = expandedGrid()
        assertTrue("$tag touch bounds $bounds must intersect the widened grid $widened", widened.overlaps(bounds))
        val point = widened.intersect(bounds).center
        assertTrue("The intersection tap $point must be inside the window", root.contains(point))
        fun tap() = onRoot().performTouchInput { click(point - root.topLeft) }
        if (tag == "hint") tap() else motionTag("hint").performClick()
        assertTrue("Picking must be active before tapping $tag at $point", hintIsPicking())
        assertTrue("The tap must still be in the intersection during picking",
            expandedGrid().contains(point) && control.fetchSemanticsNode().touchBoundsInRoot.contains(point))
        tap()
        assertTrue("$tag at $point should not reveal a cell", runOnIdle { progress.value.hinted.isEmpty() })
        reacted()
    }

    @Test fun measureWheelLetterClearanceFromTheWidenedGrid() {
        val windows = f101Windows + listOf(F101Window(320, 520, 2f, "ru"), F101Window(390, 844, 1f, "en"),
            F101Window(344, 882, 1f, "en"), F101Window(412, 460, 1f, "en"), F101Window(712, 820, 1f, "en")) +
            listOf(130, 140, 145, 150, 155, 160, 165, 170, 175, 180, 185, 210, 240, 260, 300, 340, 460, 490, 510)
                .map { F101Window(320, it, 1f, "en") } +
            listOf(660, 672, 680, 688, 696, 704, 712).map { F101Window(it, 390, 1f, "en") }
        val folded = listOf(
            F101Window(640, 320, 1f, "en") to FoldingFeature.Orientation.VERTICAL,
            F101Window(712, 820, 1f, "en") to FoldingFeature.Orientation.VERTICAL,
            F101Window(712, 820, 1f, "en") to FoldingFeature.Orientation.HORIZONTAL,
            F101Window(320, 300, 1f, "en") to FoldingFeature.Orientation.HORIZONTAL,
        )
        var minimum = Float.POSITIVE_INFINITY
        var closest = ""
        for ((window, fold) in windows.distinct().map { it to null } + folded) f101Window(window) {
            val level = mutableStateOf(edgeLevel)
            if (fold != null) installFold(window, fold)
            try {
                val progress = mutableStateOf(GameProgress(emptySet()))
                setContent {
                    key(level.value) {
                        PlayGame(level.value, Modifier.fillMaxSize(), progress, onHome = {}) { _, _, respond ->
                            respond(Trace.None)
                        }
                    }
                }
                for (board in listOf(edgeLevel, expertEdgeLevel)) {
                    runOnIdle { level.value = board }
                    val wheel = motionTag("wheel").fetchSemanticsNode().boundsInRoot
                    val minimumWheel = with(density) { 48.dp.toPx() }
                    // At or below the letter target size, the wheel's ring radius collapses to zero.
                    if (wheel.width <= minimumWheel || wheel.height <= minimumWheel) continue
                    motionTag("hint").performClick()
                    assertTrue("Measure the wheel while picking", hintIsPicking())
                    val widened = expandedGrid()
                    val letters = onAllNodes(SemanticsMatcher("wheel letter") {
                        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
                    }, useUnmergedTree = true).fetchSemanticsNodes()
                    for (letter in letters) {
                        val bounds = letter.touchBoundsInRoot
                        val gap = with(density) {
                            hypot(maxOf(0f, widened.left - bounds.right, bounds.left - widened.right),
                                maxOf(0f, widened.top - bounds.bottom, bounds.top - widened.bottom)).toDp().value
                        }
                        if (gap < minimum) {
                            minimum = gap
                            closest = "${window.width}x${window.height} ${board.tier} ${fold ?: "flat"} " +
                                letter.config[SemanticsProperties.TestTag]
                        }
                    }
                }
            } finally {
                if (fold != null) WindowInfoTracker.reset()
            }
        }
        assertTrue("Expected a measurement from a playable wheel", minimum.isFinite())
        println("Minimum playable wheel-letter gap: $minimum dp in $closest")
    }

    private fun ComposeUiTest.expandedGrid(): Rect =
        motionTag("grid").fetchSemanticsNode().boundsInRoot.inflate(with(density) { 24.dp.toPx() })

    private fun installFold(window: F101Window, fold: FoldingFeature.Orientation) {
        val hinge = object : FoldingFeature {
            override val orientation = fold
            override val bounds = if (fold == FoldingFeature.Orientation.VERTICAL) {
                AndroidRect(window.width / 2, 0, window.width / 2, window.height)
            } else {
                AndroidRect(0, window.height / 2, window.width, window.height / 2)
            }
            override val isSeparating = true
            override val occlusionType = FoldingFeature.OcclusionType.NONE
            override val state = if (fold == FoldingFeature.Orientation.VERTICAL) {
                FoldingFeature.State.FLAT
            } else FoldingFeature.State.HALF_OPENED
        }
        val info = flowOf(WindowLayoutInfo(listOf(hinge)))
        WindowInfoTracker.overrideDecorator(object : WindowInfoTrackerDecorator {
            override fun decorate(tracker: WindowInfoTracker): WindowInfoTracker = object : WindowInfoTracker by tracker {
                override fun windowLayoutInfo(activity: Activity) = info
                override fun windowLayoutInfo(context: Context) = info
            }
        })
    }

    private fun ComposeUiTest.hintIsPicking() =
        motionTag("hint").fetchSemanticsNode().config[SemanticsProperties.Selected]

    private val edgeLevel = Level(Tier.MEDIUM, "triangle", "triangle",
        listOf(Placed("triangle", 0, 0, 0), Placed("nag", 0, 4, 1),
            Placed("glean", 2, 4, 0), Placed("learn", 2, 5, 1)),
        emptyList(), emptyList(), 0.0, 0, 0)

    private val expertEdgeLevel = edgeLevel.copy(tier = Tier.EXPERT,
        words = edgeLevel.words.dropLast(1) + listOf(Placed("linear", 2, 5, 1), Placed("niter", 4, 5, 0)))

    @Test fun acceptedBloomRestartPersistsAfterExpiryWhileSheetIsStillExiting() = f101Window { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs, "en", host.bloomPreferences(prefs))
        val today = launchDate.plusDays(1)
        val fixture = seedBloom(store, BloomRun.start(engine, seed = 60L, now = 1000L), ended = false)
        val mono = mutableLongStateOf(fixture.stamp.mono)
        setContent {
            App(engine, prefs, { today }, { fixture.stamp.wall }, { mono.longValue }, { fixture.stamp.boot })
        }
        f101Tap("mode:bloom")
        waitUntilAtLeastOneExists(hasTestTag("hp"), 5_000)
        f101Tap("game-menu")
        mainClock.autoAdvance = false
        try {
            motionTag("menu-restart").performClick()
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists()
            runOnUiThread { mono.longValue += 40_000 }
            mainClock.advanceTimeBy(48)
            waitUntil(timeoutMillis = 5_000) { store.bloomScores().isNotEmpty() }
            motionTag("menu-continue").assertExists()
            val old = runBlocking { store.bloom() }
            assertEquals("The old seed is persisted while its HP node still exists", fixture.run.seed, old?.run?.seed)
            assertNotNull("The score came from HP expiry", old?.run?.ended)
            motionTag("hp").assertExists()
        } finally {
            mainClock.autoAdvance = true
        }
        waitUntil(timeoutMillis = 10_000) {
            runBlocking { store.bloom() }?.run?.let { it.seed != fixture.run.seed && it.ended == null } == true
        }
        motionTag("hp").assertIsDisplayed()
        motionTag("bloom-result").assertDoesNotExist()
        assertEquals(1, store.bloomScores().size)
        assertEquals(175, store.bloomScores().single().score)
    }

    private fun seedBloom(store: ProgressStore, run: BloomRun, ended: Boolean): BloomSave {
        val scored = run.copy(hp = .1, score = 175)
        val at = if (ended) 41_000L else 1000L
        val save = BloomSave(if (ended) scored.advance(at) else scored, Stamp(at, at, 42))
        assertNotNull(runBlocking { store.saveBloom(save, ended, null) })
        return save
    }
}
