package com.miklushov.wordwisp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.engine.Tier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F101HintPickOracleTest {
    @Test fun hintEntersPickingWithoutRevealingAndOnlyChosenCellOpens() = f101Window { prefs ->
        f101App(prefs)
        openEndless()
        val level = runOnIdle {
            val store = ProgressStore(prefs)
            store.activeRoute()?.let(store::level)
        }
        val word = checkNotNull(level).words.first()
        motionTrace(word.word)
        val before = f101Letters()
        val solvedCell = word.cells().first().let { "cell:" + it.r + ":" + it.c }
        assertTrue("The traced word filled a cell", before.getValue(solvedCell).isNotEmpty())
        val empty = before.filterValues(String::isEmpty).keys
        assertTrue("Fixture needs a real choice", empty.size > 2)
        val selected = empty.last()
        motionTag(selected).performTouchInput { click() }
        assertEquals("Idle grid tap changes no letters", before, f101Letters())
        val grid = motionTag("grid")
        val idle = grid.captureToImage().toPixelMap().buffer.contentHashCode()
        f101Tap("hint")
        assertEquals("Hint button must not reveal a random letter on entry", before, f101Letters())
        val picking = grid.captureToImage().toPixelMap().buffer.contentHashCode()
        assertNotEquals("Picking visibly highlights the board", idle, picking)
        assertEquals("Only empty cells are actionable while picking", empty, pickable())
        for (tag in empty) {
            val cell = motionTag(tag).fetchSemanticsNode()
            assertEquals(Role.Button, cell.config[SemanticsProperties.Role])
            val label = f101Labels(cell).joinToString(" ")
            assertTrue("$tag lacks its position or what will happen: $label",
                Regex("(?i)row\\s+\\d+.*column\\s+\\d+").containsMatchIn(label) &&
                    Regex("(?i)(open|reveal).*letter").containsMatchIn(label))
        }
        motionTag(solvedCell).performTouchInput { click() }
        assertEquals("Solved cell is ignored during picking", before, f101Letters())
        assertEquals(empty, pickable())
        motionTag(selected).performTouchInput { click() }
        val after = f101Letters()
        motionTag("hp").assertDoesNotExist()
        assertEquals("The chosen cell alone opens", setOf(selected), before.keys.filter { before[it] != after[it] }.toSet())
        val expected = level.words.flatMap { placed ->
            placed.cells().zip(placed.word.uppercase().map(Char::toString))
        }.first { (cell, _) -> "cell:" + cell.r + ":" + cell.c == selected }.second
        assertEquals("Opened letter belongs to the chosen cell", expected, after.getValue(selected))
        assertTrue("Choosing a cell ends picking", hintActions().isEmpty())
        f101Tap("hint")
        motionTag(selected).performTouchInput { click() }
        assertEquals("Already revealed cell is ignored during picking", after, f101Letters())
        assertEquals(empty - selected, pickable())
    }

    @Test fun hintToggleAndWheelStartCancelWithoutOpeningACell() = f101Window { prefs ->
        f101App(prefs)
        openEndless()
        val before = f101Letters()
        f101Tap("hint")
        f101Tap("hint")
        assertEquals("Toggling picking off consumes no hint", before, f101Letters())
        assertTrue(hintActions().isEmpty())
        f101Tap("hint")
        val wheel = motionTag("wheel")
        val letter = onAllNodes(SemanticsMatcher("wheel letter") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
        }, useUnmergedTree = true).fetchSemanticsNodes().first()
        val center = letter.boundsInRoot.center - wheel.fetchSemanticsNode().boundsInRoot.topLeft
        wheel.performTouchInput { down(center) }
        assertEquals("Starting a trace consumes no hint", before, f101Letters())
        assertTrue("Trace down cancels picking", hintActions().isEmpty())
        wheel.performTouchInput { moveBy(Offset(1f, 0f)); up() }
    }

    @Test fun pickingHighlightSettlesAndNearestSmallCellReceivesTheTap() =
        f101Window(F101Window(844, 390, 1f, "en")) { prefs ->
            f101App(prefs)
            f101OpenEndless(Tier.EXPERT)
            waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
            val grid = motionTag("grid")
            val before = f101Letters()
            val idle = grid.captureToImage().toPixelMap().buffer.contentHashCode()
            val button = motionTag("hint")
            val inactive = button.captureToImage().toPixelMap().buffer.contentHashCode()
            mainClock.autoAdvance = false
            try {
                button.performTouchInput { click() }
                mainClock.advanceTimeByFrame()
                val first = grid.captureToImage().toPixelMap().buffer.contentHashCode()
                mainClock.advanceTimeBy(500)
                val settled = grid.captureToImage().toPixelMap().buffer.contentHashCode()
                assertEquals("Highlight entry reveals no letters", before, f101Letters())
                assertNotEquals("Picking visibly changes the hint button", inactive,
                    button.captureToImage().toPixelMap().buffer.contentHashCode())
                assertNotEquals("Highlight appears", idle, settled)
                assertNotEquals("Highlight has an intermediate frame", first, settled)
                repeat(4) {
                    mainClock.advanceTimeBy(83)
                    assertEquals("Highlight holds still after its entrance", settled,
                        grid.captureToImage().toPixelMap().buffer.contentHashCode())
                }
                button.performTouchInput { click() }
                mainClock.advanceTimeByFrame()
                assertNotEquals("Highlight exit lasts beyond its first frame", idle,
                    grid.captureToImage().toPixelMap().buffer.contentHashCode())
                mainClock.advanceTimeBy(500)
                assertEquals("Highlight finishes fading back to idle", idle,
                    grid.captureToImage().toPixelMap().buffer.contentHashCode())
                button.performTouchInput { click() }
                mainClock.advanceTimeBy(500)
                val min = with(density) { 48.dp.toPx() }
                val frame = grid.fetchSemanticsNode().boundsInRoot
                val cells = f101Cells().associate { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }
                val target = cells.filterKeys { before.getValue(it).isEmpty() }.entries.firstNotNullOfOrNull { (tag, bounds) ->
                    if (bounds.width >= min || bounds.height >= min) return@firstNotNullOfOrNull null
                    val point = listOf(
                        Offset(bounds.left - 1, bounds.center.y), Offset(bounds.right + 1, bounds.center.y),
                        Offset(bounds.center.x, bounds.top - 1), Offset(bounds.center.x, bounds.bottom + 1)
                    ).firstOrNull { point -> frame.contains(point) && cells.values.none { it.contains(point) } &&
                        cells.minBy { (_, candidate) -> (candidate.center - point).getDistance() }.key == tag }
                    point?.let { tag to it }
                }
                assertNotNull("Compact fixture offers a tap just beside an empty cell smaller than 48 dp", target)
                val (tag, point) = checkNotNull(target)
                grid.performTouchInput { click(point - frame.topLeft) }
                mainClock.advanceTimeBy(500)
                assertEquals("Tap beside a small cell picks that nearest empty cell", setOf(tag),
                    f101Letters().filter { (cell, value) -> before[cell] != value }.keys)
            } finally {
                mainClock.autoAdvance = true
            }
        }

    @Test fun dailyAndArchiveHaveOneHintWhileTutorialHasNone() = f101Window { prefs ->
        f101App(prefs)
        val host = requireNotNull(activity)
        for (tag in listOf("daily", "archive", "settings")) {
            f101Tap(tag)
            if (tag == "archive") f101Tap("archive:1")
            if (tag == "settings") f101Tap("setting:howto")
            waitUntilAtLeastOneExists(hasTestTag("wheel"), 5_000)
            if (tag == "daily" || tag == "archive") {
                motionTag("hints-left").assertTextEquals("1")
                f101Tap("hint")
                f101Tap("hint")
                motionTag("hints-left").assertTextEquals("1")
                f101RevealHint()
                motionTag("hints-left").assertTextEquals("0")
                motionTag("hint").assertIsNotEnabled()
                assertTrue(hintActions().isEmpty())
            } else motionTag("hint").assertDoesNotExist()
            runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
            waitForIdle()
        }
    }

    private fun ComposeUiTest.openEndless() {
        f101OpenEndless(Tier.EASY)
        waitUntilAtLeastOneExists(hasTestTag("grid"), 5_000)
    }

    private fun ComposeUiTest.hintActions() = pickable().intersect(f101Letters().filterValues(String::isEmpty).keys)

    private fun ComposeUiTest.pickable() = f101Cells().filter { hasClickAction().matches(it) }
        .map { it.config[SemanticsProperties.TestTag] }.toSet()
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101Cells() = onAllNodes(SemanticsMatcher("live grid cell") {
    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cell:") == true
}, useUnmergedTree = true).fetchSemanticsNodes()

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101Letters() = f101Cells().associate { cell ->
    cell.config[SemanticsProperties.TestTag] to
        cell.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.f101RevealHint() {
    val before = f101Letters()
    f101Tap("hint")
    if (before == f101Letters()) {
        val candidate = f101Cells().first { hasClickAction().matches(it) }
        f101Tap(candidate.config[SemanticsProperties.TestTag])
    }
}
