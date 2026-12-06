package com.miklushov.wordwisp.ui

import android.content.SharedPreferences
import android.view.accessibility.AccessibilityManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.miklushov.wordwisp.BloomSave
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.Stamp
import com.miklushov.wordwisp.bloomPreferences
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

private typealias OverlayUi = AndroidComposeUiTest<ComponentActivity>

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F156OverlayOracleTest {
    private enum class Overlay(val button: String, val bloom: Boolean = false) {
        GAME("game-menu"), BLOOM("game-menu", bloom = true), BONUS("bonus words")
    }

    @Test fun gameMenuDrawsInTheActivityWindow() = windowOwnership(Overlay.GAME)
    @Test fun bloomMenuDrawsInTheActivityWindow() = windowOwnership(Overlay.BLOOM)
    @Test fun bonusDrawsInTheActivityWindow() = windowOwnership(Overlay.BONUS)

    private fun windowOwnership(overlay: Overlay) = f101Window { prefs ->
        play(prefs, overlay)
        val host = requireNotNull(activity)
        open(overlay)
        val sheetView = (panel(overlay).fetchSemanticsNode().root as ViewRootForTest).view
        assertTrue("The overlay must share the activity's window",
            runOnUiThread { sheetView.rootView === host.window.decorView.rootView })
    }

    @Test fun gameMenuBackTwiceInOneMainTurn() = backTwice(Overlay.GAME)
    @Test fun bloomMenuBackTwiceInOneMainTurn() = backTwice(Overlay.BLOOM)
    @Test fun bonusBackTwiceInOneMainTurn() = backTwice(Overlay.BONUS)

    private fun backTwice(overlay: Overlay) = f101Window { prefs ->
        val store = play(prefs, overlay)
        val board = requireNotNull(store.activeRoute())
        open(overlay)
        val host = requireNotNull(activity)
        withFrozenFrames {
            runOnUiThread {
                host.onBackPressedDispatcher.onBackPressed()
                assertEquals("First Back must keep the board open", board, store.activeRoute())
                host.onBackPressedDispatcher.onBackPressed()
                assertNull("Second Back in the same turn must close the board", store.activeRoute())
                assertFalse("Two Backs must leave only the game", host.isFinishing)
            }
        }
        motionTag("home-screen").assertExists()
        panel(overlay).assertDoesNotExist()
    }

    @Test fun gameMenuPredictiveBackCancelsThenCommits() = predictive(Overlay.GAME)
    @Test fun bloomMenuPredictiveBackCancelsThenCommits() = predictive(Overlay.BLOOM)
    @Test fun bonusPredictiveBackCancelsThenCommits() = predictive(Overlay.BONUS)

    private fun predictive(overlay: Overlay) = f101Window { prefs ->
        val store = play(prefs, overlay)
        val board = requireNotNull(store.activeRoute())
        open(overlay)
        val host = requireNotNull(activity)
        val dispatcher = host.onBackPressedDispatcher
        fun start() {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(25f, 400f, .55f, BackEventCompat.EDGE_LEFT))
        }
        runOnUiThread { start() }
        waitForIdle()
        panel(overlay).assertExists("Predictive Back progress must keep the overlay")
        runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        waitForIdle()
        panel(overlay).assertExists("Cancelling predictive Back must keep the overlay")
        assertEquals(board, store.activeRoute())
        runOnUiThread {
            start()
            dispatcher.onBackPressed()
        }
        waitForIdle()
        assertEquals("Predictive commit must close only the overlay", board, store.activeRoute())
        panel(overlay).assertDoesNotExist()
        runOnUiThread { dispatcher.onBackPressed() }
        waitForIdle()
        motionTag("home-screen").assertExists("One subsequent Back must leave the board")
        assertFalse("Predictive Back must not be doubled", host.isFinishing)
    }

    @Test fun gameMenuShieldsLetterUntilExitEnds() = shieldLetter(Overlay.GAME)
    @Test fun bloomMenuShieldsLetterUntilExitEnds() = shieldLetter(Overlay.BLOOM)
    @Test fun bonusShieldsLetterUntilExitEnds() = shieldLetter(Overlay.BONUS)

    private fun shieldLetter(overlay: Overlay) = f101Window { prefs ->
        check(prefs.edit().putBoolean("tapMode", true).commit())
        play(prefs, overlay)
        val letter = motionTag("letter:0")
        val at = letter.f156ScreenCenter()
        fun selected() = letter.fetchSemanticsNode().config[SemanticsProperties.Selected]
        assertFalse("Fixture starts with no selected letter", selected())
        open(overlay)
        withFrozenFrames {
            runOnUiThread { f154ScreenTap(at) }
            mainClock.advanceTimeBy(48)
            panel(overlay).assertExists("An outside tap must start a visible exit")
            runOnUiThread { f154ScreenTap(at) }
        }
        panel(overlay).assertDoesNotExist()
        val leaked = selected()
        runOnUiThread { f154ScreenTap(at) }
        waitForIdle()
        assertFalse("The open or fading overlay passed a tap to the wheel", leaked)
        assertTrue("The wheel must accept the same tap after the exit", selected())
    }

    @Test fun gameContinueClosesBeforeBackAndResumesAfterTap() = continueImmediately(Overlay.GAME)
    @Test fun bloomContinueClosesBeforeBackAndResumesAfterTap() = continueImmediately(Overlay.BLOOM)

    private fun continueImmediately(overlay: Overlay) = f101Window { prefs ->
        val store = play(prefs, overlay)
        val board = requireNotNull(store.activeRoute())
        val opener = motionTag(overlay.button).f156ScreenCenter()
        val host = requireNotNull(activity)
        open(overlay)
        withFrozenFrames {
            val choice = motionTag("menu-continue").f156ScreenCenter()
            runOnUiThread {
                f154ScreenTap(choice)
                f154ScreenTap(opener)
                assertEquals("Continue and a following tap must keep the board", board, store.activeRoute())
                host.onBackPressedDispatcher.onBackPressed()
                assertNull("Back after Continue must immediately leave the game", store.activeRoute())
            }
        }
        motionTag("home-screen").assertExists()
        assertFalse("Continue followed by one Back cannot finish the activity", host.isFinishing)
    }

    @Test fun gameRestartResetsImmediatelyAndDoesNotRepeatOnBack() = f101Window { prefs ->
        val store = play(prefs, Overlay.GAME, seedProgress = true)
        val board = requireNotNull(store.activeRoute())
        val level = requireNotNull(store.level(board))
        val opener = motionTag("game-menu").f156ScreenCenter()
        assertEquals(listOf("FAN"), store.progress(board, level).bonus)
        open(Overlay.GAME)
        val restart = motionTag("menu-restart").f156ScreenCenter()
        val host = requireNotNull(activity)
        withFrozenFrames {
            runOnUiThread {
                f154ScreenTap(restart)
                assertEquals("Start over must reset saved progress before the next frame",
                    emptyList<String>(), store.progress(board, level).bonus)
                f154ScreenTap(opener)
                host.onBackPressedDispatcher.onBackPressed()
                assertNull("One Back after Start over must leave the game", store.activeRoute())
            }
        }
        motionTag("home-screen").assertExists()
        assertTrue(store.progress(board, level).bonus.isEmpty())
        assertFalse(host.isFinishing)
    }

    @Test fun bloomRestartRecordsOnceWithoutAdvancingTheExitClock() = f101Window { prefs ->
        val store = play(prefs, Overlay.BLOOM)
        val opener = motionTag("game-menu").f156ScreenCenter()
        open(Overlay.BLOOM)
        val restart = motionTag("menu-restart").f156ScreenCenter()
        val host = requireNotNull(activity)
        var restartedBeforeExit = false
        withFrozenFrames {
            runOnUiThread { f154ScreenTap(restart) }
            mainClock.advanceTimeBy(48)
            runOnUiThread { f154ScreenTap(opener) }
            // Bloom generation/persistence can use background dispatchers. The animation clock stays frozen.
            try {
                waitUntil("fresh Bloom checkpoint before the exit ends", 3_000) {
                    runBlocking { store.bloom()?.run?.seed }?.let { it != originalSeed } == true
                }
                restartedBeforeExit = true
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) {
                // Exercise the following Back and score assertion on the base revision too.
            }
            runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
        }
        motionTag("home-screen").assertExists()
        waitUntil("ended Bloom run recorded", 5_000) { store.bloomScores().isNotEmpty() }
        assertEquals("Only the ended run should be scored once", listOf(175), store.bloomScores().map { it.score })
        assertFalse(host.isFinishing)
        assertTrue("Start over must begin without waiting for the menu exit", restartedBeforeExit)
    }

    @Test fun gameMenuHomeStartsTheWholePictureFadeImmediately() = homeFade(Overlay.GAME)
    @Test fun bloomMenuHomeStartsTheWholePictureFadeImmediately() = homeFade(Overlay.BLOOM)

    private fun homeFade(overlay: Overlay) = f101Window { prefs ->
        val store = play(prefs, overlay)
        val opener = motionTag("game-menu").f156ScreenCenter()
        val page = (motionTag("wheel").fetchSemanticsNode().root as ViewRootForTest).view
        val root = onNode(SemanticsMatcher("game window root") { it.parent == null && (it.root as ViewRootForTest).view == page }, useUnmergedTree = true)
        val plain = root.captureToImage().toPixelMap()
        open(overlay)
        val tile = motionTag("menu-continue")
        val swatch = tile.captureToImage().toPixelMap().let { it[it.width / 4, it.height / 4] }
        val point = tile.f156ScreenCenter()
        val size = tile.fetchSemanticsNode().size
        val xy = runOnUiThread { IntArray(2).also(page::getLocationOnScreen) }
        val x = (point.x - xy[0]).toInt() - size.width / 4
        val y = (point.y - xy[1]).toInt() - size.height / 4
        val choice = motionTag("menu-home").f156ScreenCenter()
        assertTrue("Sheet reference must differ from the uncovered board at the sample point",
            distance(swatch, plain[x, y]) > .05f)
        val bodyX = plain.width / 2
        val bodyY = plain.height / 5
        val body = root.captureToImage().toPixelMap()[bodyX, bodyY]
        withFrozenFrames {
            val immediatelyHome = runOnUiThread {
                f154ScreenTap(choice)
                (store.activeRoute() == null).also { f154ScreenTap(opener) }
            }
            val samples = List(18) {
                mainClock.advanceTimeByFrame()
                if (!motionTagExists("page-snapshot")) null
                else {
                    val frame = root.captureToImage().toPixelMap()
                    distance(swatch, frame[x, y]) to distance(body, frame[bodyX, bodyY])
                }
            }.filterNotNull()
            assertTrue(
                "The game and sheet must start in the same outgoing fade. " +
                    "Closed in the click turn=$immediatelyHome, sheet/body color distances=$samples",
                samples.size >= 2 && samples.first().first < .15f && samples.first().second < .15f &&
                    samples.last().first > samples.first().first + .04f &&
                    samples.last().second > samples.first().second + .04f
            )
            assertTrue("Main menu must close the board in the click turn", immediatelyHome)
        }
        motionTag("home-screen").assertExists()
        panel(overlay).assertDoesNotExist()
    }

    @Test fun mainMenuRunsOnceWhenAnotherTileAndBackFollow() = f101Window {
        val events = mutableListOf<String>()
        val dispatcher = requireNotNull(activity).onBackPressedDispatcher
        runOnUiThread {
            dispatcher.addCallback(object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { events += "Back" }
            })
        }
        setContent {
            val state = remember { GameMenuState().apply { open = true; mounted = true } }
            Box(Modifier.fillMaxSize()) {
                GameMenuSheet(rememberPalette(), state, home = { events += "Main menu" },
                    restart = { events += "Start over" })
            }
        }
        waitForIdle()
        val home = motionTag("menu-home").f156ScreenCenter()
        val restart = motionTag("menu-restart").f156ScreenCenter()
        withFrozenFrames {
            val immediate = runOnUiThread {
                f154ScreenTap(home)
                events.toList().also {
                    f154ScreenTap(restart)
                    dispatcher.onBackPressed()
                }
            }
            assertEquals("A following tile and Back must not change or repeat the choice", listOf("Main menu", "Back"), events)
            assertEquals("Main menu must run in the choice's own input turn", listOf("Main menu"), immediate)
        }
        assertEquals(listOf("Main menu", "Back"), events)
    }

    @Test fun gameMenuHidesGameFromAccessibility() = modality(Overlay.GAME)
    @Test fun bloomMenuHidesGameFromAccessibility() = modality(Overlay.BLOOM)
    @Test fun bonusHidesGameFromAccessibility() = modality(Overlay.BONUS)

    private fun modality(overlay: Overlay) = f101Window { prefs ->
        val host = requireNotNull(activity)
        shadowOf(requireNotNull(host.getSystemService(AccessibilityManager::class.java))).apply {
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
        play(prefs, overlay)
        val controls = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { accessible(it) }
        val shuffle = motionTag("shuffle").fetchSemanticsNode()
        assertTrue("Shuffle must be reachable before opening the overlay", controls.any { it.id == shuffle.id })
        open(overlay)
        val items = if (overlay == Overlay.BONUS) listOf(panel(overlay))
            else listOf("menu-home", "menu-restart", "menu-continue").map { motionTag(it) }
        val exposed = items.map { accessible(it.fetchSemanticsNode()) }
        val behind = controls.filter { accessible(it) }
            .map { it.config.getOrNull(SemanticsProperties.TestTag) ?: "clickable #${it.id}" }
        runOnUiThread { f154ScreenTap(f156DimmedPoint) }
        waitForIdle()
        panel(overlay).assertDoesNotExist()
        assertTrue("Shuffle must be reachable again", accessible(motionTag("shuffle").fetchSemanticsNode()))
        assertTrue("Every overlay item must be exposed to Android accessibility: $exposed", exposed.all { it })
        assertTrue("Android accessibility still exposes covered controls: $behind", behind.isEmpty())
    }

    @Test fun gameMenuAnimatesInAndOut() = motion(Overlay.GAME)
    @Test fun bloomMenuAnimatesInAndOut() = motion(Overlay.BLOOM)
    @Test fun bonusAnimatesInAndOut() = motion(Overlay.BONUS)

    private fun motion(overlay: Overlay) = f101Window { prefs ->
        play(prefs, overlay)
        val at = motionTag(overlay.button).f156ScreenCenter()
        val target = if (overlay == Overlay.BONUS) hasText("No bonus words yet") else hasTestTag("menu-continue")
        fun pose(): Pair<Float, Float> {
            val node = onAllNodes(target, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            return if (node == null) 0f to Float.NaN
            else runOnUiThread { node.computeEffectiveAlpha() to node.positionInRoot.y }
        }
        withFrozenFrames {
            fun frames() = List(18) { mainClock.advanceTimeByFrame(); pose() }
            runOnUiThread { f154ScreenTap(at) }
            val entrance = frames()
            runOnUiThread { f154ScreenTap(f156DimmedPoint) }
            val exit = frames()
            assertTrue("Entry must have intermediate opacity and settle opaque: $entrance",
                entrance.any { it.first in .02f..0.98f } && entrance.last().first > .99f)
            assertTrue("Exit must have intermediate opacity and settle gone: $exit",
                exit.any { it.first in .02f..0.98f } && exit.last().first < .01f)
            if (overlay != Overlay.BONUS) {
                val settledY = entrance.last().second
                assertTrue("Menu must slide in and out: entry=$entrance exit=$exit",
                    listOf(entrance, exit).all { frames -> frames.any { it.first in .02f..0.98f && it.second > settledY + 2f } })
            }
        }
        panel(overlay).assertDoesNotExist()
    }

    private fun OverlayUi.play(prefs: SharedPreferences, overlay: Overlay, seedProgress: Boolean = false): ProgressStore {
        val host = requireNotNull(activity)
        val engine = host.assets.readEngine("en")
        val store = ProgressStore(prefs, "en", host.bloomPreferences(prefs))
        if (overlay.bloom) {
            val run = BloomRun.start(engine, originalSeed, stamp.wall).copy(score = 175)
            checkNotNull(runBlocking { store.saveBloom(BloomSave(run, stamp), false, null) })
        }
        setContent { App(engine, prefs, { launchDate.plusDays(5) }, { stamp.wall }, { stamp.mono }, { stamp.boot }) }
        waitUntilAtLeastOneExists(hasTestTag("home-screen"), 5_000)
        waitForIdle()
        f156Tap(if (overlay.bloom) "mode:bloom" else "mode:endless")
        waitUntilAtLeastOneExists(hasTestTag("shuffle"), 10_000, useUnmergedTree = true)
        waitForIdle()
        if (seedProgress) {
            val board = requireNotNull(store.activeRoute())
            val level = requireNotNull(store.level(board))
            store.saveProgress(board, store.progress(board, level).copy(bonus = listOf("FAN")), board, 1_000)
        }
        return store
    }

    private fun OverlayUi.open(overlay: Overlay) {
        f156Tap(overlay.button)
        waitForIdle()
        panel(overlay).assertExists("Routed input must open ${overlay.name}")
    }

    private fun OverlayUi.panel(overlay: Overlay) = if (overlay == Overlay.BONUS)
        onNodeWithText("No bonus words yet", useUnmergedTree = true) else motionTag("menu-continue")

    private fun OverlayUi.accessible(node: SemanticsNode) = runOnUiThread {
        val info = (node.root as ViewRootForTest).view.accessibilityNodeProvider?.createAccessibilityNodeInfo(node.id)
        info?.isVisibleToUser == true && (info.isScreenReaderFocusable || info.text?.isNotBlank() == true)
    }

    private fun OverlayUi.withFrozenFrames(check: () -> Unit) {
        mainClock.autoAdvance = false
        try {
            check()
        } finally {
            mainClock.autoAdvance = true
        }
        waitForIdle()
    }

    private fun distance(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)

    private val stamp = Stamp(1000L, 1000L, 42)
    private val originalSeed = 60L
}

@OptIn(ExperimentalTestApi::class)
internal fun AndroidComposeUiTest<ComponentActivity>.f156Tap(tag: String) {
    val at = motionTag(tag).f156ScreenCenter()
    runOnUiThread { f154ScreenTap(at) }
}

internal fun SemanticsNodeInteraction.f156ScreenCenter(): Offset {
    val node = fetchSemanticsNode()
    val view = (node.root as ViewRootForTest).view
    val (x, y) = IntArray(2).also(view::getLocationOnScreen)
    return node.boundsInRoot.center + Offset(x.toFloat(), y.toFloat())
}

internal val f156DimmedPoint = Offset(18f, 100f)
