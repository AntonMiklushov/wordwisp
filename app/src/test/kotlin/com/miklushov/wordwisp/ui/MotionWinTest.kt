package com.miklushov.wordwisp.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.DailyStats
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionWinTest {
    private val level = Level(Tier.MEDIUM, "stone", "stone",
        listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
        emptyList(), emptyList(), 0.0, 0, 0)

    @Test fun dailySolveIsPersistedBeforeTheFirstCelebrationFrame() = withDaily { store ->
        assertEquals("Daily is still open before the last word", null, store.result(dailyKey(0, Tier.MEDIUM)))
        finishWithClockFrozen()
        val result = store.result(dailyKey(0, Tier.MEDIUM))

        assertEquals("O2a persisted Daily streak before advancing a celebration frame", 1, result?.streak)
        assertEquals("O2a persisted Daily stats before advancing a celebration frame",
            DailyStats(1, 1, 1, 1), store.history(launchDate).first)
        assertEquals("O2a persisted the complete grid",
            level.words.flatMap { it.cells() }.toSet(), store.progress(dailyKey(0, Tier.MEDIUM), level).revealed)
    }

    @Test fun finalWordTriggersVisibleCelebrationOnTheBoard() = withDaily {
        val oldRow = motionTag("cell:0:0").fetchSemanticsNode().boundsInRoot
        val grid = motionTag("grid").fetchSemanticsNode().boundsInRoot
        val lastCell = motionTag("cell:3:3").fetchSemanticsNode().boundsInRoot
        val glyph = lastCell.deflate(lastCell.width / 4)
        // NOTE lands below this row. Its flights clear the settled first cell and the area above it.
        val above = Rect(grid.left + 16, oldRow.top - 36, grid.right - 16, oldRow.top - 2)
        fun ImageBitmap.celebrationPixels() = listOf(pixels(above), pixels(oldRow))
        var previous = onRoot().captureToImage().celebrationPixels()
        finishWithClockFrozen()

        val submitted = mainClock.currentTime
        var landing: Long? = null
        var firstChange: Long? = null
        var changes = 0
        while (mainClock.currentTime - submitted < 1_200) {
            mainClock.advanceTimeByFrame()
            if (!motionTagExists("grid")) break
            val image = onRoot().captureToImage()
            val elapsed = mainClock.currentTime - submitted
            if (landing == null) {
                val interior = image.toPixelMap(glyph)
                if ((0 until interior.height).any { y ->
                    (0 until interior.width).any { x -> interior[x, y].red < .45f }
                }) landing = elapsed
            }
            val current = image.celebrationPixels()
            if (landing != null && current.indices.any { !current[it].contentEquals(previous[it]) }) {
                if (firstChange == null) firstChange = elapsed - landing
                changes++
            }
            previous = current
            if (firstChange != null && changes >= 2) break
        }

        assertTrue("O2b no evolving board celebration within 500 ms of landing (landing $landing, first change $firstChange, $changes changing frames)",
            firstChange != null && firstChange <= 500 && changes >= 2)
    }

    @Test fun resultCardArrivesOverSeveralFramesAndCanBeTappedWithinTwoSeconds() = withDaily {
        finishWithClockFrozen()
        val frames = List(125) {
            mainClock.advanceTimeByFrame()
            onAllNodesWithText("Solved").fetchSemanticsNodes().singleOrNull()?.boundsInRoot
                ?.takeIf { it.width > 0 && it.height > 0 }?.let { bounds ->
                    val ink = onRoot().captureToImage().let {
                        val map = it.toPixelMap(
                            startX = bounds.left.toInt().coerceAtLeast(0), startY = bounds.top.toInt().coerceAtLeast(0),
                            width = bounds.width.toInt(), height = bounds.height.toInt(),
                        )
                        (0 until map.height).sumOf { y ->
                            (0 until map.width).sumOf { x -> (.9f - map[x, y].red).coerceAtLeast(0f).toDouble() }
                        }
                    }
                    Heading(bounds.top, ink)
                }
        }
        val final = requireNotNull(frames.last()) { "O2c no visible result headline within 2.0 s" }
        assertTrue("O2c the result is visible and settled by 2.0 s",
            final.ink > 0 && frames.takeLast(3).all { it == final })
        val positions = frames.filterNotNull().map { it.top.roundToInt() }.distinct()
        val fades = frames.filterNotNull().map { (20 * it.ink / final.ink).roundToInt() }
            .distinct().count { it in 1..19 }
        motionTag("result").assertIsDisplayed()
        motionTag("home").assertIsDisplayed().assertHasClickAction().assertIsEnabled()
        mainClock.autoAdvance = true
        waitForIdle()
        motionTag("home").performTouchInput { click() }
        assertTrue("O2c result Home did not respond to a tap", motionTagExists("home-screen"))

        assertTrue("O2c result appeared in one step (headline top edges $positions, intermediate opacity levels $fades)",
            (positions.size >= 3 && positions.first() > positions.last()) || fades >= 2)
    }

    @Test fun submittedLettersFlyThroughTheGapWithoutCompletingThePuzzle() = withWindow {
        var accepted = false
        var solved = false
        setContent { GameScreen(level, { word, _ ->
            if (word == "STONE") {
                accepted = true
                Trace.Grid(0)
            } else Trace.None
        }, { solved = true }) }
        val wheel = motionTag("wheel").fetchSemanticsNode().boundsInRoot
        val grid = motionTag("grid").fetchSemanticsNode().boundsInRoot
        val gap = Rect(0f, grid.bottom + 4, wheel.right, wheel.top - 64)
        assertTrue("The test needs a visible gap above the current-word chip", gap.height > 0)
        val before = onRoot().captureToImage().pixels(gap)

        motionTrace("STONE", release = false)
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }
        var flew = false
        repeat(16) {
            mainClock.advanceTimeByFrame()
            if (!onRoot().captureToImage().pixels(gap).contentEquals(before)) flew = true
        }

        assertTrue("The trace must accept STONE", accepted)
        assertFalse("O2d STONE must leave NOTE unsolved", solved)
        assertEquals("O2d STONE fills its own cell", "Found",
            motionTag("cell:0:0").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertEquals("O2d NOTE's unshared cell stays empty", "Empty",
            motionTag("cell:1:3").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertTrue("O2d no letter crossed the gap from the wheel to the grid in 16 frames", flew)
    }

    private data class Heading(val top: Float, val ink: Double)

    private fun ImageBitmap.toPixelMap(region: Rect) = toPixelMap(
        startX = region.left.toInt(), startY = region.top.toInt(),
        width = region.width.toInt(), height = region.height.toInt(),
    )

    private fun ImageBitmap.pixels(region: Rect) = toPixelMap(region).buffer

    private fun ComposeUiTest.finishWithClockFrozen() {
        motionTrace("NOTE", release = false)
        mainClock.autoAdvance = false
        val frozen = mainClock.currentTime
        motionTag("wheel").performTouchInput { up() }
        assertEquals("Submit must leave the animation clock frozen", frozen, mainClock.currentTime)
    }

    private fun withDaily(test: ComposeUiTest.(ProgressStore) -> Unit) = withWindow {
        val host = requireNotNull(activity)
        val prefs = host.getSharedPreferences("motion-win", Context.MODE_PRIVATE)
        check(prefs.edit().clear().commit())
        val store = ProgressStore(prefs)
        store.rememberLevel(dailyKey(0, Tier.MEDIUM), level)
        val engine = host.motionEngine()
        setContent { App(engine, prefs, today = { launchDate }, now = { 0L }) }
        motionTag("daily").performClick()
        motionTrace("STONE")
        assertEquals("The first word is accepted", "Found",
            motionTag("cell:0:0").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        test(store)
    }

    private fun withWindow(test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread { WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false) }
            test()
        }
}

internal fun Context.motionEngine(): Engine {
    fun asset(name: String) = assets.open("$name.bin").use { it.readBytes() }
    return Engine(asset("lexicon"), asset("certified"))
}

internal fun ComposeUiTest.motionTag(tag: String) = onNodeWithTag(tag, useUnmergedTree = true)

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.motionTagExists(tag: String) =
    onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.motionTracePoints(word: String): List<Offset> {
    val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
    val remaining = onAllNodes(SemanticsMatcher("wheel letter") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
    }, useUnmergedTree = true).fetchSemanticsNodes().toMutableList()
    return word.uppercase().map { letter ->
        val index = remaining.indexOfFirst { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == letter.toString() } == true
        }
        check(index >= 0) { "The visible wheel cannot spell $word, missing $letter" }
        remaining.removeAt(index).boundsInRoot.center - origin
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.motionTrace(word: String, release: Boolean = true) {
    val points = motionTracePoints(word)
    motionTag("wheel").performTouchInput {
        down(points.first())
        points.drop(1).forEach { moveTo(it) }
        if (release) up()
    }
}

/** Traces every word except the one whose input completes [level], and returns that word. Dailies have no hints. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.motionSolveAllButLast(level: Level): String {
    while (true) {
        val empty = level.words.flatMap(Placed::cells).filterTo(mutableSetOf()) { cell ->
            motionTag("cell:${cell.r}:${cell.c}").fetchSemanticsNode().config[SemanticsProperties.Text].all { it.text.isEmpty() }
        }
        val next = level.words.first { word -> word.cells().any(empty::contains) }
        if ((empty - next.cells().toSet()).isEmpty()) return next.word
        motionTrace(next.word)
    }
}

/** Solves [level] by tracing its words. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.motionSolve(level: Level) {
    for (word in level.words) {
        if (motionTagExists("result")) return
        motionTrace(word.word)
    }
    waitUntil(timeoutMillis = 5_000) { motionTagExists("result") }
}

/** Selects [word] letter by letter and returns the action that submits it within one UI-thread call. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.motionSelect(word: String): () -> Boolean {
    val remaining = onAllNodes(SemanticsMatcher("wheel letter") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
    }, useUnmergedTree = true).fetchSemanticsNodes().toMutableList()
    for (letter in word.uppercase()) {
        val index = remaining.indexOfFirst { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == letter.toString() } == true
        }
        check(index >= 0) { "The visible wheel cannot spell $word, missing $letter" }
        val select = checkNotNull(remaining.removeAt(index).config[SemanticsActions.OnClick].action)
        runOnIdle { check(select()) }
    }
    return checkNotNull(motionTag("wheel").fetchSemanticsNode().config[SemanticsActions.CustomActions].first().action)
}
