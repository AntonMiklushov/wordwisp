package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.GameProgress
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.ShareCode
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.launchDate
import com.miklushov.wordwisp.readEngine
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F101ActionTilesOracleTest {
    @Test fun oneHomeActionFillsThePageContentWidthAndIs56DpHigh() = f101Window { prefs ->
        f101App(prefs)
        f101Tap("settings")
        val bounds = motionTag("home").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val page = motionTag("settings-screen").fetchSemanticsNode().boundsInRoot
        val expected = with(density) { 56.dp.toPx() }
        assertEquals("Only Home action is 56 dp high", expected, bounds.height, 1f)
        f101Target("home", scroll = false)
        val leftTile = motionTag("setting:tapMode").fetchSemanticsNode().boundsInRoot
        val rightTile = motionTag("setting:sound").fetchSemanticsNode().boundsInRoot
        assertTrue("Single Home tile spans the usable page width", bounds.left <= minOf(leftTile.left, rightTile.left) + 1 &&
            bounds.right >= maxOf(leftTile.right, rightTile.right) - 1)
        assertTrue("Home stays in the bottom half", bounds.center.y > page.center.y)
    }

    @Test fun gameMenuActionsAreOrderedReadableAndReachableAcrossWindows() {
        val failures = mutableListOf<String>()
        for (window in f101Windows) f101Window(window) { prefs ->
            val engine = requireNotNull(activity).assets.readEngine(window.language)
            val store = ProgressStore(prefs, window.language)
            val solved = GameProgress(engine.daily(Tier.MEDIUM, 5).words.flatMap { it.cells() }.toSet())
            store.saveProgress(dailyKey(5, Tier.MEDIUM), solved, dailyKey(5, Tier.MEDIUM), 10_000)
            store.finish(dailyKey(5, Tier.MEDIUM), 5, launchDate.plusDays(5), solved, 10_000)
            store.closeBoard()
            f101App(prefs)
            f101Tap("daily")
            waitUntilAtLeastOneExists(hasTestTag("result"), 5_000)
            val resultActions = listOf("home", "share").mapNotNull { tag ->
                try {
                    f101Target(tag, scroll = false)
                } catch (failure: AssertionError) {
                    failures += "$window result $tag: " + failure.message?.lineSequence()?.firstOrNull()
                    null
                }
            }
            if (resultActions.any { it.center.y < window.height / 2f }) failures += "$window result action leaves bottom half"
            if (resultActions.size == 2 && window.font == 1f && !sameRowInOrder(resultActions[0], resultActions[1])) {
                failures += "$window result Home and Share should fit one row: $resultActions"
            }
            f101Tap("home")
            f101OpenEndless(Tier.MEDIUM)
            waitUntilAtLeastOneExists(hasTestTag("game-menu"), 5_000)
            f101Tap("game-menu")
            val actions = listOf("menu-home", "menu-restart", "menu-continue")
            val bounds = actions.mapNotNull { tag ->
                try {
                    f101Target(tag, scroll = false)
                } catch (failure: AssertionError) {
                    failures += "$window $tag: " + failure.message?.lineSequence()?.firstOrNull()
                    null
                }
            }
            val min = with(density) { 48.dp.toPx() }
            if (bounds.any { it.height < min - 1 }) failures += "$window has a visible tile under 48 dp: $bounds"
            if (bounds.size == actions.size) {
                val rows = bounds.groupBy { bound -> bounds.count { it.bottom <= bound.top } }
                if (rows.size > 2) failures += "$window menu consumes more than two rows: $bounds"
                if (window.font == 1f && window.width >= 411 && rows.size != 1) {
                    failures += "$window menu should fit one row: $bounds"
                }
                if (!bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top || sameRowInOrder(a, b) }) {
                    failures += "$window expected Main menu, Start over, Continue in reading order: $bounds"
                }
                if (bounds.any { it.center.y < window.height / 2f }) failures += "$window menu leaves bottom half: $bounds"
            }
            f101Tap("menu-continue")
            motionTag("game").assertIsDisplayed()
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun resultsAndCustomEditorPutActionsInTheBottomRow() = f101Window { prefs ->
        val engine = requireNotNull(activity).assets.readEngine("en")
        val store = ProgressStore(prefs)
        val level = engine.daily(Tier.MEDIUM, 5)
        val cells = level.words.flatMap { it.cells() }.toSet()
        val solved = GameProgress(cells)
        store.saveProgress(dailyKey(5, Tier.MEDIUM), solved, dailyKey(5, Tier.MEDIUM), 10_000)
        store.finish(dailyKey(5, Tier.MEDIUM), 5, launchDate.plusDays(5), solved, 10_000)
        store.closeBoard()
        f101App(prefs)
        f101Tap("daily")
        waitUntilAtLeastOneExists(hasTestTag("result"), 5_000)
        val failures = mutableListOf<String>()
        fun row(vararg tags: String) {
            val bounds = tags.map { motionTag(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
            if (!bounds.zipWithNext().all { (a, b) -> sameRowInOrder(a, b) }) failures +=
                "Expected bottom row in order for " + tags.toList() + ": " + bounds
            val midpoint = requireNotNull(activity).window.decorView.height / 2f
            if (bounds.any { it.center.y < midpoint }) failures += "Action leaves the bottom half: $bounds"
        }
        row("home", "share")
        f101Tap("home")
        f101Tap(f101Route("mode:custom"))
        motionTag("generate").assertIsNotEnabled()
        motionTag("code-input").assertIsDisplayed()
        motionTag("import").assertIsDisplayed()
        runOnIdle {
            store.saveEditorShape(cells)
            store.saveEditorFill(level to ShareCode.encode(cells, seed = 1, language = "en"))
            requireNotNull(activity).onBackPressedDispatcher.onBackPressed()
        }
        f101Tap(f101Route("mode:custom"))
        motionTag("generate").assertIsEnabled()
        row("generate", "share-code", "play-custom")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun sameRowInOrder(a: Rect, b: Rect) = abs(a.center.y - b.center.y) <
        minOf(a.height, b.height) / 2 && a.right <= b.left
}
