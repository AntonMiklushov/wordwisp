package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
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
class MotionBonusTest {
    @Test fun bonusWordIncrementsAndVisiblyAnimatesTheCounter() = withPuzzle { verdicts ->
        onNodeWithText("0", useUnmergedTree = true).assertExists()
        val counter = motionTag("bonus words").fetchSemanticsNode().boundsInRoot
        val wheel = motionTag("wheel").fetchSemanticsNode().boundsInRoot
        // TON stays to the right of this strip, which includes the badge and the approach to it.
        val region = Rect(counter.left, wheel.top, counter.right + 12f, counter.bottom)
        val changes = submitAndSample("TON", region)

        assertEquals("TON must be accepted as a bonus", listOf(Trace.Bonus), verdicts)
        onNodeWithText("1", useUnmergedTree = true).assertExists()
        assertTrue("O4a bonus increment had no three-frame visual response starting within 200 ms: $changes",
            changes.size >= 3 && changes.first() <= 200)
    }

    @Test fun repeatingAFoundWordAnimatesItsGridCells() = withPuzzle { verdicts ->
        motionTrace("STONE")
        waitForIdle()
        val stone = motionTag("cell:0:0").fetchSemanticsNode().boundsInRoot
        val changes = submitAndSample("STONE", stone)

        assertEquals("The second STONE must reach Trace.Found", listOf(Trace.Grid(0), Trace.Found), verdicts)
        assertTrue("O4b already-found STONE produced no evolving grid response: $changes", changes.size >= 2)
    }

    private fun ComposeUiTest.submitAndSample(word: String, region: Rect): List<Long> {
        fun pixels() = onRoot().captureToImage().toPixelMap(
            startX = region.left.toInt(), startY = region.top.toInt(),
            width = region.width.toInt(), height = region.height.toInt(),
        ).buffer
        motionTrace(word, release = false)
        var previous = pixels()
        mainClock.autoAdvance = false
        motionTag("wheel").performTouchInput { up() }
        val start = mainClock.currentTime
        return buildList {
            repeat(30) {
                mainClock.advanceTimeByFrame()
                val frame = pixels()
                if (!frame.contentEquals(previous)) add(mainClock.currentTime - start)
                previous = frame
            }
        }
    }

    private fun withPuzzle(test: ComposeUiTest.(List<Trace>) -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false) }
        val level = Level(Tier.MEDIUM, "STONE", "STONE",
            listOf(Placed("STONE", 0, 0, 0), Placed("NOTE", 0, 3, 1)), emptyList(), emptyList(), 0.0, 0, 0)
        val verdicts = mutableListOf<Trace>()
        setContent {
            GameScreen(level, { word, found ->
                when {
                    word in found -> Trace.Found
                    word == "STONE" -> Trace.Grid(0)
                    word == "TON" -> Trace.Bonus
                    else -> Trace.None
                }.also { verdicts += it }
            }, {})
        }
        test(verdicts)
    }
}
