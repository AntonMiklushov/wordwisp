package com.miklushov.wordwisp.ui

import android.app.Activity
import android.content.Context
import android.graphics.Insets
import android.graphics.Rect as AndroidRect
import android.view.DisplayCutout
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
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
import com.miklushov.wordwisp.engine.Engine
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter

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
            // Each tier keeps its own best, so every slider stop needs its own record.
            for (tier in Tier.entries) seedBloom(store, BloomRun.start(engine, 60L, 1000L, tier), ended = true)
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

    @Test
    @Config(shadows = [F108DailyPreviewShadow::class], instrumentedPackages = ["com.miklushov.wordwisp.engine"])
    fun homeTileCanBeMeasuredAfterTheDailyPreviewArrives() =
        f101Window(F101Window(320, 640, 2f, "en"), effectContext = F111ReadGate.ReadJob) { prefs ->
            val host = requireNotNull(activity)
            val engine = host.assets.readEngine("en")
            val store = ProgressStore(prefs, "en", host.bloomPreferences(prefs))
            seedBloom(store, BloomRun.start(engine, seed = 60L, now = 1000L), ended = true)
            val result = GameProgress(engine.daily(Tier.MEDIUM, 5).words.flatMap(Placed::cells).toSet())
            store.finish(dailyKey(5, Tier.MEDIUM), 5, launchDate.plusDays(5), result, 1_000)
            val gate = F111ReadGate()
            F108DailyPreviewShadow.gate = gate
            try {
                setContent { App(engine, prefs, { launchDate.plusDays(5) }) }
                waitUntil("Daily preview load is held", 5_000) { gate.entered.count == 0L }
                waitForIdle()
                val tile = motionTag("mode:endless")
                val complete = f101Target("mode:endless")
                releaseRead(gate)
                waitUntilExactlyOneExists(hasText("Solved · 0:01"), 5_000)
                waitForIdle()
                val shifted = tile.fetchSemanticsNode()
                println("F108 Endless before Daily load $complete; after ${shifted.boundsInRoot}, measured ${shifted.size}")
                f101Target("mode:endless")
            } finally {
                gate.release.countDown()
                F108DailyPreviewShadow.gate = null
            }
        }

    @Test fun homeAndPageActionLabelsKeepWholeWordsAt320DpAnd200Percent() {
        val failures = mutableListOf<String>()
        for (language in listOf("en", "ru")) f101Window(F101Window(320, 640, 2f, language)) { prefs ->
            val host = requireNotNull(activity)
            val engine = host.assets.readEngine(language)
            val store = ProgressStore(prefs, language, host.bloomPreferences(prefs))
            seedBloom(store, BloomRun.start(engine, seed = 60L, now = 1000L), ended = true)
            val level = engine.daily(Tier.MEDIUM, 5)
            val progress = GameProgress(level.words.flatMap(Placed::cells).toSet())
            store.saveProgress(dailyKey(5, Tier.MEDIUM), progress, dailyKey(5, Tier.MEDIUM), 1000)
            store.finish(dailyKey(5, Tier.MEDIUM), 5, launchDate.plusDays(5), progress, 1000)
            store.closeBoard()
            val shape = level.words.flatMap(Placed::cells).toSet()
            store.saveEditorShape(shape)
            store.saveEditorFill(level to ShareCode.encode(shape, seed = 1, language = language))
            f101App(prefs)
            // The loaded Daily status can wrap and move every tile below the Daily card.
            val dailyStatus = if (language == "ru") "Решено · 0:01" else "Solved · 0:01"
            waitUntilExactlyOneExists(hasAnyAncestor(hasTestTag("daily")) and hasText(dailyStatus),
                5_000, useUnmergedTree = true)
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
            for (tag in listOf("generate", "share-code", "play-custom")) measure("Custom grid", tag, scroll = false)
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

    @Test fun pickingLeavesOverlappingHintTouchableAtTallestMeasuredOverlap() =
        tapInsetHint(F101Window(224, 287, 1f, "en"), Insets.of(48, 32, 48, 0))

    @Test fun pickingLeavesOverlappingHintTouchableAtLargestMeasuredArea() =
        tapInsetHint(F101Window(660, 227, 1f, "en"), Insets.of(0, 32, 0, 48))

    private fun tapInsetHint(window: F101Window, inset: Insets) = f101Window(window) { prefs ->
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs)
        val route = "endless:EXPERT:0"
        store.rememberLevel(route, expertEdgeLevel, route)
        lateinit var view: View
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        setContent {
            val currentView = LocalView.current
            SideEffect { view = currentView }
            App(engine, prefs, today = { launchDate.plusDays(5) })
        }
        waitUntilAtLeastOneExists(hasTestTag("game"), 5_000)
        runOnUiThread {
            val bars = WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            val windowInsets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, inset.top, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, inset.right, inset.bottom))
                .setVisible(bars, true)
            if (inset.left > 0) {
                windowInsets.setDisplayCutout(DisplayCutout(Insets.of(inset.left, 0, 0, 0),
                    AndroidRect(0, 110, inset.left, 170), null, null, null))
            }
            view.dispatchApplyWindowInsets(windowInsets.build())
        }
        assertEquals("Safe drawing in the ${window.width} x ${window.height} dp task",
            Rect(inset.left.toFloat(), inset.top.toFloat(), (window.width - inset.right).toFloat(),
                (window.height - inset.bottom).toFloat()),
            motionTag("game").fetchSemanticsNode().boundsInRoot)
        tapPickingIntersection("hint", { store.progress(route, expertEdgeLevel).hinted.isEmpty() }) {
            assertFalse("A second tap at the same Hint position should cancel picking", hintIsPicking())
        }
    }

    private fun tapOverlappingControl(
        window: F101Window, level: Level, tag: String, reacted: ComposeUiTest.() -> Unit,
    ) = f101Window(window) {
        val progress = mutableStateOf(GameProgress(emptySet()))
        setContent {
            PlayGame(level, Modifier.fillMaxSize(), progress, onHome = {}) { _, _, respond -> respond(Trace.None) }
        }
        tapPickingIntersection(tag, { runOnIdle { progress.value.hinted.isEmpty() } }, reacted)
    }

    private fun ComposeUiTest.tapPickingIntersection(
        tag: String, noLetterOpened: () -> Boolean, reacted: ComposeUiTest.() -> Unit,
    ) {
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
        assertTrue("$tag at $point should not reveal a cell", noLetterOpened())
        reacted()
    }

    @Test fun measurePickingOverlapInResizableTasksAndInsets() {
        val controls = listOf("game-menu", "bonus words", "hint")
        val nearest = mutableMapOf<String, Pair<Float, String>>()
        val intersections = mutableMapOf<String, String>()
        var tallestHint = 0
        val largestHintFixtures = mutableSetOf<String>()
        var largestHintArea = 0
        var largestHintAreaFixture = ""
        val folded = listOf(
            Triple(640, 320, FoldingFeature.Orientation.VERTICAL),
            Triple(712, 820, FoldingFeature.Orientation.VERTICAL),
            Triple(712, 820, FoldingFeature.Orientation.HORIZONTAL),
            Triple(320, 300, FoldingFeature.Orientation.HORIZONTAL),
        )
        val relevantNodes = SemanticsMatcher("grid, wheel and game controls") {
            val tag = it.config.getOrNull(SemanticsProperties.TestTag)
            tag in controls || tag == "grid" || tag == "sweep-window"
        }
        fun ComposeUiTest.measure(
            window: F101Window, board: Level, task: String, fold: FoldingFeature.Orientation? = null,
        ) {
            val nodes = onAllNodes(relevantNodes, useUnmergedTree = true).fetchSemanticsNodes()
                .associateBy { it.config[SemanticsProperties.TestTag] }
            nodes["sweep-window"]?.boundsInRoot?.let { bounds ->
                with(density) {
                    assertEquals(window.width.toFloat(), bounds.width.toDp().value, .01f)
                    assertEquals(window.height.toFloat(), bounds.height.toDp().value, .01f)
                }
            }
            val widened = nodes.getValue("grid").boundsInRoot.inflate(with(density) { 24.dp.toPx() })
            for (kind in controls) {
                val bounds = nodes.getValue(kind).touchBoundsInRoot
                if (bounds.isEmpty) continue
                val fixture = "${window.width}x${window.height} content in $task, ${window.font}x ${board.tier} ${fold ?: "flat"}"
                val gap = with(density) {
                    hypot(maxOf(0f, widened.left - bounds.right, bounds.left - widened.right),
                        maxOf(0f, widened.top - bounds.bottom, bounds.top - widened.bottom)).toDp().value
                }
                if (gap < (nearest[kind]?.first ?: Float.POSITIVE_INFINITY)) nearest[kind] = gap to fixture
                if (widened.overlaps(bounds)) {
                    intersections.putIfAbsent(kind, fixture)
                    if (kind == "hint") {
                        if (window.height >= tallestHint) {
                            if (window.height > tallestHint) largestHintFixtures.clear()
                            tallestHint = window.height
                            largestHintFixtures += "$fixture, overlap=${widened.intersect(bounds)}"
                        }
                        val area = window.width * window.height
                        if (area > largestHintArea) {
                            largestHintArea = area
                            largestHintAreaFixture = fixture
                        }
                    }
                }
            }
        }

        val taskWidths = 220..720 step 20
        val taskHeights = 220..900 step 20
        // Same-edge insets are taken by maximum, like safeDrawing. Opposite edges consume both.
        val insets = listOf(Insets.NONE, Insets.of(0, 24, 0, 16), Insets.of(0, 32, 0, 24),
            Insets.of(0, 32, 0, 48), Insets.of(0, 48, 0, 48), Insets.of(0, 48, 0, 16),
            Insets.of(0, 32, 0, 0), Insets.of(0, 48, 0, 0), Insets.of(0, 48, 48, 0),
            Insets.of(24, 24, 0, 24), Insets.of(48, 48, 0, 48), Insets.of(48, 32, 48, 0))
        val contentWidths = (124..219 step 20).toList() + taskWidths.toList() + 672
        val contentHeights = (124..219).toList() + taskHeights.toList()
        val sizes = linkedMapOf<Pair<Int, Int>, String>()
        val samples = contentWidths.flatMap { width -> contentHeights.map { width to it } } +
            (124..172 step 4).flatMap { width -> (220..320).map { width to it } }
        for ((width, height) in samples) {
            val inset = insets.firstOrNull {
                width + it.left + it.right in 220..720 && height + it.top + it.bottom in 220..900
            } ?: continue
            val taskWidth = width + inset.left + inset.right
            val taskHeight = height + inset.top + inset.bottom
            sizes[width to height] = "${taskWidth}x$taskHeight task, insets $inset"
        }
        val boards = listOf(edgeLevel, expertEdgeLevel)
        for (font in listOf(1f, 2f)) {
            val host = F101Window(taskWidths.last, taskHeights.last, font, "en")
            f101Window(host) {
                val window = mutableStateOf(host)
                val board = mutableStateOf(edgeLevel)
                val progress = mutableStateOf(GameProgress(emptySet()))
                setContent {
                    Box(Modifier.fillMaxSize()) {
                        val size = window.value
                        Box(Modifier.size(size.width.dp, size.height.dp).testTag("sweep-window")) {
                            key(board.value) {
                                PlayGame(board.value, Modifier.fillMaxSize(), progress, onHome = {}) { _, _, respond ->
                                    respond(Trace.None)
                                }
                            }
                        }
                    }
                }
                for (level in boards) {
                    runOnIdle { board.value = level }
                    motionTag("hint").performClick()
                    assertTrue(hintIsPicking())
                    for ((dimensions, task) in sizes) {
                        val size = host.copy(width = dimensions.first, height = dimensions.second)
                        runOnIdle { window.value = size }
                        measure(size, level, task)
                    }
                }
            }
            for ((width, height, fold) in folded) for (inset in
                listOf(Insets.NONE, Insets.of(0, 24, 0, 16), Insets.of(48, 48, 0, 48), Insets.of(0, 48, 48, 0))) {
                val window = F101Window(width, height, font, "en")
                f101Window(window) {
                    val board = mutableStateOf(edgeLevel)
                    val progress = mutableStateOf(GameProgress(emptySet()))
                    installFold(window, fold)
                    try {
                        setContent {
                            Box(Modifier.fillMaxSize().padding(start = inset.left.dp, top = inset.top.dp,
                                end = inset.right.dp, bottom = inset.bottom.dp)) {
                                key(board.value) {
                                    PlayGame(board.value, Modifier.fillMaxSize(), progress, onHome = {}) { _, _, respond ->
                                        respond(Trace.None)
                                    }
                                }
                            }
                        }
                        for (level in boards) {
                            runOnIdle { board.value = level }
                            motionTag("hint").performClick()
                            assertTrue(hintIsPicking())
                            val content = window.copy(width = width - inset.left - inset.right,
                                height = height - inset.top - inset.bottom)
                            measure(content, level, "${width}x$height task, insets $inset", fold)
                        }
                    } finally {
                        WindowInfoTracker.reset()
                    }
                }
            }
        }
        for (control in controls) {
            val (gap, fixture) = nearest.getValue(control)
            println("$control minimum gap: $gap dp at $fixture, first intersection: ${intersections[control]}")
        }
        println("Measured ${sizes.size} distinct flat content sizes")
        for (fixture in largestHintFixtures) println("Tallest Hint overlap: $fixture")
        println("Largest Hint overlap by content area: $largestHintAreaFixture")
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
            waitUntil("The fresh run is saved before the menu exit", 5_000) {
                // The run comes back from its own thread through the stopped clock: serve it without passing time.
                mainClock.advanceTimeBy(0, ignoreFrameDuration = true)
                runBlocking { store.bloom() }?.run?.seed?.let { it != fixture.run.seed } == true
            }
            assertEquals(listOf(175), store.bloomScores().map { it.score })
            runOnUiThread { mono.longValue += 40_000 }
            mainClock.advanceTimeBy(48)
            motionTag("menu-continue").assertExists()
            val fresh = runBlocking { store.bloom() }?.run
            assertNotEquals(fixture.run.seed, fresh?.seed)
            assertNull("Only the previous run's HP would have expired", fresh?.ended)
        } finally {
            mainClock.autoAdvance = true
        }
        waitUntil(timeoutMillis = 10_000) {
            runBlocking { store.bloom() }?.run?.let { it.seed != fixture.run.seed && it.ended == null } == true
        }
        waitUntil("The new run has processed the elapsed time and remains alive", 5_000) {
            val hp = onAllNodesWithTag("hp", useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current
            hp != null && hp in .30f..0.45f
        }
        motionTag("hp").assertIsDisplayed()
        motionTag("bloom-result").assertDoesNotExist()
        assertEquals(1, store.bloomScores().size)
        assertEquals(175, store.bloomScores().single().score)
    }

    private fun seedBloom(store: ProgressStore, run: BloomRun, ended: Boolean): BloomSave {
        val scored = run.copy(hp = .1, score = 175)
        // 0.1 HP lasts 30 s at Medium and longer on Easy; the Medium value stays 41 s.
        val at = if (ended) 11_000L + kotlin.math.ceil(scored.hp / com.miklushov.wordwisp.engine.BloomRules.drainPerSecond(1, run.tier) * 1000).toLong() else 1000L
        val save = BloomSave(if (ended) scored.advance(at) else scored, Stamp(at, at, 42))
        assertNotNull(runBlocking { store.saveBloom(save, ended, null) })
        return save
    }
}


@Implements(Engine::class, isInAndroidSdk = false)
class F108DailyPreviewShadow {
    @RealObject private lateinit var engine: Engine

    @Implementation
    protected fun daily(tier: Tier, day: Int): Level {
        gate?.hold()
        return Shadow.directlyOn(engine, Engine::class.java, "daily",
            ClassParameter.from(Tier::class.java, tier), ClassParameter.from(Int::class.javaPrimitiveType!!, day))
    }

    companion object {
        @Volatile internal var gate: F111ReadGate? = null
    }
}
