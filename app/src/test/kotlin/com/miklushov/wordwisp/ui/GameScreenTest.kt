package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

private val demo = Level(
    tier = Tier.MEDIUM, wheel = "STONE", root = "STONE",
    words = listOf(
        Placed("STONE", 2, 6, 1), Placed("NOTES", 2, 2, 0), Placed("SENT", 5, 4, 0),
        Placed("TONE", 0, 2, 1), Placed("SET", 0, 0, 0), Placed("TON", 3, 6, 0),
    ),
    reveal = listOf(Cell(0, 0)), autoFound = emptyList(), difficulty = 0.0, step = 0, ops = 0,
)

private val expert = Level(
    tier = Tier.EXPERT, wheel = "LPSIRUPH", root = "PURPLISH",
    words = listOf(
        Placed("PURPLISH", 0, 3, 1), Placed("PLUSH", 6, 0, 0), Placed("PUPILS", 2, 1, 1),
        Placed("PULP", 4, 1, 0), Placed("PURL", 2, 1, 0), Placed("PIPS", 3, 3, 0),
        Placed("LIP", 2, 4, 1), Placed("LISP", 1, 6, 1), Placed("SLURP", 1, 5, 0),
        Placed("PUPS", 0, 1, 0), Placed("RIPS", 1, 8, 1), Placed("PUSH", 4, 6, 0),
    ),
    reveal = emptyList(), autoFound = emptyList(), difficulty = 0.0, step = 0, ops = 0,
)

private fun Level.letters() = words.flatMap { it.cells().zip(it.word.map(Char::toString)) }.toMap()
private fun Cell.tag() = "cell:$r:$c"
private fun ComposeUiTest.tagged(tag: String) = onNodeWithTag(tag, useUnmergedTree = true)
private fun SemanticsNode.text(): String =
    config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") + children.joinToString("") { it.text() }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.wheelOrder(level: Level = demo): List<String> {
    val isLetter = SemanticsMatcher("wheel letter tag") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
    }
    onAllNodes(isLetter, useUnmergedTree = true).assertCountEquals(level.wheel.length)
    return level.wheel.indices.map { tagged("letter:$it").fetchSemanticsNode().text() }
}

@OptIn(ExperimentalTestApi::class)
private fun withWindow(
    width: Int = 390,
    height: Int = 844,
    dark: Boolean = false,
    test: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
) {
    val orientation = if (width > height) "land" else "port"
    val night = if (dark) "night" else "notnight"
    RuntimeEnvironment.setQualifiers("w${width}dp-h${height}dp-$orientation-$night-mdpi")
    runAndroidComposeUiTest<ComponentActivity> {
        val window = requireNotNull(activity).window
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(window, false) }
        test()
    }
}

private fun ComposeUiTest.assertWindow(width: Int, height: Int) {
    onRoot().assertWidthIsEqualTo(width.dp).assertHeightIsEqualTo(height.dp)
}

@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GameScreenLayoutTest(
    private val width: Int,
    private val height: Int,
    private val theme: String,
    private val fixture: String,
) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1}-{2}-{3}")
        fun cases(): List<Array<Any>> = listOf(
            390 to 844, 360 to 640, 844 to 390, 344 to 882, 712 to 820, 412 to 460, 1180 to 820,
        ).flatMap { (width, height) ->
            listOf("light", "dark").flatMap { theme ->
                listOf("demo", "expert").map { fixture -> arrayOf<Any>(width, height, theme, fixture) }
            }
        }
    }

    @Test fun gameFitsWindow() = withWindow(width, height, dark = theme == "dark") {
        val level = if (fixture == "expert") expert else demo
        setContent {
            Box(Modifier.fillMaxSize()) { GameScreen(level, { _: String, _: Set<String> -> Trace.None }, {}) }
        }
        val directory = File("build/outputs/roborazzi").absoluteFile
        val screenshot = File(directory, "game-${width}x${height}-$theme-$fixture.png")
        runCatching {
            directory.mkdirs()
            onRoot().captureRoboImage(screenshot, RoborazziOptions(taskType = RoborazziTaskType.Record))
        }.onFailure { System.err.println("Roborazzi could not capture $screenshot: $it") }

        assertWindow(width, height)
        val cellTags = level.letters().keys.map { it.tag() }
        val tags = listOf("grid", "wheel", "hint", "shuffle") + cellTags +
            level.wheel.indices.map { "letter:$it" }
        val bounds = tags.associateWith { tag ->
            tagged(tag).assertIsDisplayed().getUnclippedBoundsInRoot().also { box ->
                assertTrue("$tag outside ${width}x$height dp: $box",
                    box.left >= 0.dp && box.top >= 0.dp && box.right <= width.dp && box.bottom <= height.dp)
            }
        }
        val grid = bounds.getValue("grid")
        val wheel = bounds.getValue("wheel")
        assertTrue("grid $grid and wheel $wheel intersect",
            grid.right <= wheel.left || wheel.right <= grid.left ||
                grid.bottom <= wheel.top || wheel.bottom <= grid.top)

        val minTarget = with(density) { 44.dp.toPx() }
        assertEquals(level.wheel.map(Char::toString), wheelOrder(level))
        for (index in level.wheel.indices) {
            val target = tagged("letter:$index").fetchSemanticsNode().touchBoundsInRoot
            assertTrue("letter:$index touch target below 44 dp: $target",
                target.width >= minTarget && target.height >= minTarget)
        }
        val minimumCell = mockupGrid(width, height, level.tier).minimumCellSize.dp
        for (tag in cellTags) {
            val box = bounds.getValue(tag)
            assertTrue("$tag below $minimumCell: $box",
                box.right - box.left >= minimumCell && box.bottom - box.top >= minimumCell)
        }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class GameScreenTest {
    private val calls = mutableListOf<Pair<String, Set<String>>>()
    private var solved = 0

    @Composable
    private fun Play(level: Level = demo, modifier: Modifier = Modifier) {
        Box(Modifier.fillMaxSize()) {
            GameScreen(level = level, classify = { word: String, found: Set<String> ->
                calls += word to found.toSet()
                val index = level.words.indexOfFirst { it.word == word }
                when {
                    word in found -> Trace.Found
                    index >= 0 -> Trace.Grid(index)
                    word == "SOT" -> Trace.Bonus
                    word == "TOES" -> Trace.Hidden
                    else -> Trace.None
                }
            }, onSolved = { solved++ }, modifier = modifier)
        }
    }

    @Test fun tracesRevealOnlyGridWordCells() = withWindow {
        setContent { Play() }
        val initial = demo.reveal.toSet()
        assertCells(initial)
        trace("STONE", emptySet())
        val afterStone = initial + demo.words.first().cells()
        assertCells(afterStone)
        for (word in listOf("NSO", "STONE", "SOT", "TOES")) {
            trace(word, setOf("STONE"))
            assertCells(afterStone)
        }
        trace("SENT", setOf("STONE"))
        assertCells(afterStone + demo.words.single { it.word == "SENT" }.cells())
    }

    @Test fun hintRevealsOneCellAndOnlyTheFinalWordSolves() = withWindow {
        // SET's E is visible so its last cell fills via the hint or the TONE crossing.
        val level = demo.copy(reveal = demo.reveal + Cell(0, 1))
        var padding by mutableStateOf(0.dp)
        setContent { Play(level, Modifier.padding(padding)) }
        var revealed = level.reveal.toSet()
        assertCells(revealed)
        revealed += hintOneCell()

        for (placed in level.words) {
            runOnIdle { assertEquals("before ${placed.word}", 0, solved) }
            val found = level.words.filter { revealed.containsAll(it.cells()) }.map { it.word }.toSet()
            trace(placed.word, found)
            revealed += placed.cells()
            assertCells(revealed)
        }
        runOnIdle { assertEquals(1, solved) }
        runOnIdle { padding = 1.dp }
        runOnIdle { assertEquals(1, solved) }
    }

    @Test fun lastCrossingFindsUntracedWordAndSolves() = withWindow {
        val level = demo.copy(
            words = listOf(Placed("STONE", 2, 0, 1), Placed("ONE", 0, 1, 1),
                Placed("TON", 2, 2, 1), Placed("SET", 2, 0, 0)),
            reveal = emptyList(), autoFound = listOf(3),
        )
        setContent { Play(level) }

        trace("STONE", emptySet())
        trace("ONE", setOf("STONE"))
        assertCells(level.words.take(2).flatMap { it.cells() }.toSet(), level)
        runOnIdle { assertEquals("SET still lacks its last crossing", 0, solved) }

        trace("TON", setOf("STONE", "ONE"))
        assertCells(level.letters().keys, level)
        runOnIdle { assertEquals("SET completed without being traced", 1, solved) }
        trace("SET", setOf("STONE", "ONE", "TON", "SET"))
        runOnIdle { assertEquals(1, solved) }
    }

    @Test fun shufflePreservesTheWheelMultisetIncludingDuplicates() = withWindow {
        setContent { Play(expert) }
        shuffleToNewOrder(expert)
    }

    @Test fun saveAndRestoreKeepsFoundWordsHintsAndWheelOrder() = withWindow {
        val restoration = StateRestorationTester(this)
        restoration.setContent { Play() }
        verifyStateSurvives { restoration.emulateSaveAndRestore() }
    }

    @Test fun unfoldingKeepsFoundWordsHintsAndWheelOrder() = withWindow(712, 882) {
        val window = requireNotNull(activity).window
        runOnUiThread { window.setLayout(344, 882) }
        setContent { Play() }
        assertWindow(344, 882)
        verifyStateSurvives {
            runOnUiThread { window.setLayout(712, 820) }
            assertWindow(712, 820)
        }
    }

    private fun ComposeUiTest.cells(level: Level = demo) = level.letters().mapValues { (cell, _) ->
        tagged(cell.tag()).fetchSemanticsNode().text()
    }

    private fun ComposeUiTest.assertCells(revealed: Set<Cell>, level: Level = demo) {
        assertEquals(level.letters().mapValues { (cell, letter) -> if (cell in revealed) letter else "" }, cells(level))
    }

    private fun ComposeUiTest.trace(word: String, found: Set<String>) {
        val callCount = runOnIdle { calls.size }
        val wheel = tagged("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val order = wheelOrder()
        val centres = word.map { letter ->
            val index = order.indexOf(letter.toString())
            tagged("letter:$index").fetchSemanticsNode().boundsInRoot.center - origin
        }
        wheel.performTouchInput {
            down(centres.first())
            for ((start, end) in centres.zipWithNext()) {
                for (step in 1..5) moveTo(lerp(start, end, step / 5f))
            }
        }
        runOnIdle { assertEquals("before lifting the finger", callCount, calls.size) }
        wheel.performTouchInput { up() }
        runOnIdle { assertEquals(listOf(word to found), calls.drop(callCount)) }
    }

    private fun ComposeUiTest.hintOneCell(): Cell {
        val before = cells()
        tagged("hint").performClick()
        val changed = cells().filter { (cell, text) -> before.getValue(cell) != text }
        assertEquals("hint must change exactly one cell", 1, changed.size)
        val (cell, letter) = changed.entries.single()
        assertEquals("hint must choose an unrevealed cell", "", before.getValue(cell))
        assertEquals(demo.letters().getValue(cell), letter)
        return cell
    }

    private fun ComposeUiTest.shuffleToNewOrder(level: Level = demo) {
        val before = wheelOrder(level)
        assertEquals(level.wheel.map(Char::toString), before)
        repeat(8) {
            tagged("shuffle").performClick()
            val after = wheelOrder(level)
            assertEquals(before.sorted(), after.sorted())
            if (after != before) return
        }
        fail("shuffle left the wheel in its initial order eight times")
    }

    private fun ComposeUiTest.verifyStateSurvives(change: () -> Unit) {
        trace("STONE", emptySet())
        assertCells(demo.reveal.toSet() + demo.words.first().cells())
        hintOneCell()
        shuffleToNewOrder()
        val beforeCells = cells()
        val beforeWheel = wheelOrder()

        change()

        assertEquals(beforeCells, cells())
        assertEquals(beforeWheel, wheelOrder())
        trace("STONE", setOf("STONE"))
        assertEquals(beforeCells, cells())
    }
}
