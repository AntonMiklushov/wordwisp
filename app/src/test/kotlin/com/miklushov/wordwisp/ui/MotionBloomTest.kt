package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.ProgressStore
import com.miklushov.wordwisp.LANGUAGE_KEY
import com.miklushov.wordwisp.engine.BloomKind
import com.miklushov.wordwisp.engine.BloomRun
import com.miklushov.wordwisp.engine.BloomStage
import com.miklushov.wordwisp.engine.Cell
import com.miklushov.wordwisp.engine.Engine
import com.miklushov.wordwisp.engine.Trace
import com.miklushov.wordwisp.launchDate
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
class MotionBloomTest {
    @Test fun nextStageSavesAcceptsWordsAndDrainsWithoutWaitingForMotion() = withBloom(
        needsOldWheelAnswer = true,
    ) { run ->
        finishWithClockFrozen(run)
        assertEquals("O3a the next stage was saved with the animation clock frozen", run.after, run.saved())

        val nextWord = run.after.stage.added.first { fitsWheel(it, run.before.stage.wheel) }
        val newSlot = "letter:${run.after.stage.wheel.lastIndex}"
        repeat(4) {
            if (!motionTagExists(newSlot)) mainClock.advanceTimeByFrame()
        }
        assertTrue("O3a the next wheel is ready to play during growth", motionTagExists(newSlot))
        val savedAfterClear = run.snapshot()
        motionTrace(nextWord)
        val (expected, event) = run.after.submit(run.engine, nextWord, run.now)
        assertTrue("Fixture next-stage word must qualify", event.trace is Trace.Grid)
        awaitSave(run, savedAfterClear, "O3a Bloom saves the first trace on the growing board")
        assertEquals("O3a the immediate next-stage trace was accepted and saved", expected, run.saved())

        val savedAfterWord = run.snapshot()
        run.now += 250
        mainClock.advanceTimeBy(256)
        val drained = expected.advance(run.now)
        assertTrue("Fixture HP must have room to drain", drained.hp < expected.hp)
        assertEquals("O3a the last accepted word stays saved while HP drains", savedAfterWord, run.snapshot())
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals("The HUD shows the sustained drain", drained.hp, hp(), .0001)
    }

    @Test fun retainedCellMovesThroughIntermediatePositionsAsTheBoardRefits() = withBloom { run ->
        val cell = run.before.stage.words.first { it.r < 0 }.cells().first()
        val old = bounds(cell).center
        finishWithClockFrozen(run)
        val frames = frames(62) { bounds(cell).center }
        val final = frames.last()
        val shift = final - old
        val length = shift.getDistance()
        assertTrue("The fixture must visibly re-fit retained cell $cell", length >= 5f)
        val intermediate = frames.distinct().count { point ->
            val delta = point - old
            val along = (delta.x * shift.x + delta.y * shift.y) / length
            val across = abs(delta.x * shift.y - delta.y * shift.x) / length
            along in 1f..(length - 1f) && across <= 2f
        }
        assertTrue("O3b retained cell $cell had $intermediate intermediate positions, from $old to $final",
            intermediate >= 3)
        assertTrue("O3b retained cell $cell jumped from $old to ${frames.first()} on frame 1 (final $final)",
            (frames.first() - old).getDistance() < length / 2)
        assertEquals("O3b retained cell settled by 992 ms", final, frames(8) { bounds(cell).center }.last())
    }

    @Test fun newWordCellsGrowToTheirFinalSize() = withBloom { run ->
        val newCells = run.after.stage.cells() - run.before.stage.cells()
        assertTrue("The GROW fixture must add cells", newCells.isNotEmpty())
        finishWithClockFrozen(run)

        val sampled = frames(20) { newCells.associateWith { boundsOrNull(it)?.size } }
        mainClock.advanceTimeBy(880)
        val sizesAtDeadline = newCells.associateWith { bounds(it).size }
        val final = frames(8) { newCells.associateWith { bounds(it).size } }.last()
        assertTrue("O3c newly added cells appeared full-size, with no visible growth",
            sampled.any { frame -> frame.any { (cell, size) ->
                val full = final.getValue(cell)
                size != null && size.width > 0 && size.height > 0 &&
                    (size.width < full.width || size.height < full.height)
            } })
        assertTrue("O3c every new cell has a positive final size", final.values.all { it.width > 0 && it.height > 0 })
        assertEquals("O3c all new cells reached final size within 1.2 s", final, sizesAtDeadline)
    }

    @Test fun newWheelLetterChangesSizeOrPositionDuringGrowth() = withBloom { run ->
        val letter = run.after.stage.wheel.first { it !in run.before.stage.wheel }.uppercaseChar().toString()
        finishWithClockFrozen(run)

        val observed = frames(60) {
            onAllNodesWithText(letter, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("letter:") == true
            }?.boundsInRoot?.takeIf { it.width > 0 && it.height > 0 }
        }.filterNotNull().distinct()
        assertTrue("O3d new wheel letter $letter popped straight to its final bounds: $observed", observed.size >= 2)
    }

    @Test fun hintCompletingTheLastWordKeepsTheOldBoardThroughGrowth() = withBloom { run ->
        val cell = run.before.stage.words.first { it.r < 0 }.cells().first()
        val old = bounds(cell).center
        hintLastCells(run)
        val sampled = frames(62) { bounds(cell).center }
        val final = sampled.last()
        val distance = (final - old).getDistance()
        assertTrue("The fixture must visibly refit retained cell $cell", distance >= 5f)
        assertTrue("A hint clear must retain the old board in the first growth frame",
            (sampled.first() - old).getDistance() < distance / 2)
        assertTrue("A hint clear must animate the retained cells into the next board",
            sampled.distinct().count { (it - old).getDistance() in 1f..(distance - 1f) } >= 2)
    }

    @Test fun hintClearingAStageLeavesNoHintedCellsInTheNextStage() = withBloom { run ->
        hintLastCells(run)
        val next = checkNotNull(run.saved())
        val hinted = next.javaClass.getMethod("getHinted").invoke(next)
        assertEquals("The next stage must save an empty hinted set", emptySet<Cell>(), hinted)
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals("Stage growth must preserve the solved letters and leave new cells empty",
            next.stage.words.flatMap { it.cells() }.toSet().size -
                next.solved.flatMap { next.stage.words[it].cells() }.toSet().size,
            f101Letters().count { it.value.isEmpty() })
    }

    private fun ComposeUiTest.hintLastCells(run: Run) {
        assertTrue("Bloom needs a hint control to clear its last word", motionTagExists("hint"))
        val empty = f101Letters().filterValues(String::isEmpty)
        assertTrue("The last slot needs at least one affordable hint", empty.size in 1..4)
        for ((index, tag) in empty.keys.withIndex()) {
            motionTag("hint").performTouchInput { click() }
            // Picking needs one composed frame before the clock freezes; a player always gets it.
            waitForIdle()
            val before = run.snapshot()
            if (index == empty.size - 1) mainClock.autoAdvance = false
            motionTag(tag).performTouchInput { click() }
            waitUntil("The last slot's hinted cell is saved", 10_000) {
                runOnUiThread { mainClock.scheduler.runCurrent() }
                run.snapshot() != before
            }
            if (index != empty.size - 1) {
                waitUntil("The next hint can be picked after the previous letter reveals", 10_000) {
                    f101Letters()[tag]?.isNotEmpty() == true
                }
            }
        }
        assertEquals("The last hinted cell must clear the stage", run.after.stage.stage, run.saved()?.stage?.stage)
    }

    private class Run(val engine: Engine, val prefs: SharedPreferences, needsOldWheelAnswer: Boolean) {
        // The app seeds a run with its start time.
        val seed = checkNotNull((0L..500L).firstOrNull { seed ->
            val first = engine.bloomStart(seed)
            val next = engine.bloomNext(seed, first)
            next.kind == BloomKind.GROW && next.wheel.length > first.wheel.length && next.added.size >= 2 &&
                (!needsOldWheelAnswer || next.added.any { fitsWheel(it, first.wheel) })
        }) { "No opening growth with the required wheel and answers" }
        val before = BloomRun.start(engine, seed = seed, now = seed)
        @Volatile var now = seed
        lateinit var after: BloomRun
        fun saved() = runBlocking { ProgressStore(prefs).bloom()?.run }
        fun snapshot() = prefs.getString("bloom-run", null)
    }

    private fun withBloom(
        needsOldWheelAnswer: Boolean = false, test: ComposeUiTest.(Run) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val host = requireNotNull(activity)
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(host.window, false) }
        val prefs = host.getSharedPreferences("motion-bloom", Context.MODE_PRIVATE)
        check(prefs.edit().clear().putString(LANGUAGE_KEY, "en").commit())
        val run = Run(host.motionEngine(), prefs, needsOldWheelAnswer)
        setContent { App(run.engine, prefs, today = { launchDate }, now = { run.now },
            monotonic = { run.now }, bootCount = { 1 }) }
        motionTag("mode:bloom").performClick()
        waitUntil("Bloom's first wheel is playable", 4_000) { motionTagExists("wheel") }
        assertEquals("The run starts with the chosen seed's board", run.before, run.saved())

        run.now = run.seed + 12_000
        var expected = run.before.advance(run.now)
        waitUntil("Bloom drained before the first solve", 3_000) { abs(hp() - expected.hp) < .0001 }
        for (word in run.before.stage.words.dropLast(1)) {
            val before = run.snapshot()
            motionTrace(word.word)
            awaitSave(run, before)
            expected = expected.submit(run.engine, word.word, run.now).first
            assertEquals("The setup word was accepted", expected, run.saved())
        }
        run.after = expected.submit(run.engine, run.before.stage.words.last().word, run.now).first
        assertEquals("The fixture must first clear to a GROW stage", BloomKind.GROW, run.after.stage.kind)
        waitForIdle()
        test(run)
    }

    private fun ComposeUiTest.finishWithClockFrozen(run: Run) {
        motionTrace(run.before.stage.words.last().word, release = false)
        val before = run.snapshot()
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }
        awaitSave(run, before)
    }

    private fun ComposeUiTest.awaitSave(run: Run, previous: String?, description: String = "Bloom saved the input") {
        waitUntil(description, 2_000) {
            // Resume the result of the background save without advancing a motion frame.
            runOnUiThread { mainClock.scheduler.runCurrent() }
            run.snapshot() != previous
        }
    }

    private fun ComposeUiTest.hp() = motionTag("hp").fetchSemanticsNode()
        .config[SemanticsProperties.ProgressBarRangeInfo].current.toDouble()

    private fun BloomStage.cells() = words.flatMap { it.cells() }.toSet()

    private fun ComposeUiTest.boundsOrNull(cell: Cell): Rect? =
        onAllNodesWithTag("cell:${cell.r}:${cell.c}", useUnmergedTree = true)
            .fetchSemanticsNodes().singleOrNull()?.boundsInRoot

    private fun ComposeUiTest.bounds(cell: Cell): Rect =
        requireNotNull(boundsOrNull(cell)) { "Missing grid cell $cell" }

    private fun <T> ComposeUiTest.frames(count: Int, sample: () -> T) = List(count) {
        mainClock.advanceTimeByFrame()
        sample()
    }
}

private fun fitsWheel(word: String, wheel: String) =
    word.all { letter -> word.count { it == letter } <= wheel.count { it == letter } }
