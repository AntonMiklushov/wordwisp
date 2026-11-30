package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.abs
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
class MotionRetractTest {
    @Test fun backtrackRetractsTheRemovedBridge() = withWheel { wheel ->
        val bridge = wheel.bridge(1, 2)
        wheel.approachBacktrack()
        assertTrue("The T–O bridge is visible before backtracking", bridge() > 0)

        mainClock.autoAdvance = false
        wheel.moveTo(wheel.points[1])
        val frames = frames(18, bridge)

        assertTrue("O1a T–O bridge vanished on the first backtrack frame: $frames", frames.first() > 0)
        assertTrue("O1a T–O bridge did not shrink over frames: $frames", frames.any { it in 1 until frames.first() })
        assertEquals("O1a bridge pixels remaining at 288 ms", 0, frames.last())
    }

    @Test fun releasingANonWordRetractsItsBridges() = withWheel { wheel ->
        val st = wheel.bridge(0, 1)
        val to = wheel.bridge(1, 2)
        val bridges = { st() + to() }
        wheel.trace()
        assertTrue("Both bridges are visible before release", st() > 0 && to() > 0)

        mainClock.autoAdvance = false
        wheel.up()
        assertEquals("The non-word must reach submit", listOf("STO"), wheel.submissions)
        assertRelease("O1b non-word", frames(25, bridges))
    }

    @Test fun releasingOutsideRetractsTheFingerTail() = withWheel { wheel ->
        val s = wheel.points[0]
        val outside = Offset(s.x, -8f)
        val tail = wheel.accentBetween(s, outside, 0.65f..0.83f)
        wheel.node.performTouchInput { down(s); moveTo(outside) }
        assertTrue("The tail is visible between S and the edge before cancel", tail() > 0)

        mainClock.autoAdvance = false
        wheel.up()
        assertTrue("Releasing a single letter outside the wheel cancels", wheel.submissions.isEmpty())
        assertRelease("O1b outside cancel", frames(25, tail))
    }

    @Test fun returningToARetractingLetterKeepsTheBridgeContinuous() = withWheel { wheel ->
        val bridge = wheel.bridge(1, 2)
        wheel.approachBacktrack()
        assertTrue("The T–O bridge is visible before reversing", bridge() > 0)

        mainClock.autoAdvance = false
        wheel.moveTo(wheel.points[1])
        val retracting = frames(3, bridge)
        wheel.moveTo(wheel.points[2])
        val extending = frames(6, bridge)
        wheel.up()

        assertEquals("The finger reselected O", listOf("STO"), wheel.submissions)
        assertTrue("O1c T–O bridge blinked out during reversal: ${retracting + extending}",
            (retracting + extending).all { it > 0 })
    }

    private fun assertRelease(input: String, frames: List<Int>) {
        assertTrue("$input vanished on the first release frame: $frames", frames.first() > 0)
        assertTrue("$input needs three decreasing visible bridge sizes: $frames",
            frames.zipWithNext().count { (before, after) -> after in 1 until before } >= 2)
        assertEquals("$input accent pixels remaining at 400 ms", 0, frames.last())
    }

    private fun ComposeUiTest.frames(count: Int, sample: () -> Int) = List(count) {
        mainClock.advanceTimeByFrame()
        sample()
    }

    private class Wheel(val test: ComposeUiTest, val submissions: List<String>) {
        val node = test.onNodeWithTag("wheel")
        private val origin = node.fetchSemanticsNode().boundsInRoot.topLeft
        val points = (0..2).map {
            test.onNodeWithTag("letter:$it", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center - origin
        }

        fun trace() = node.performTouchInput {
            down(points[0])
            moveTo(points[1])
            moveTo(points[2])
        }

        fun moveTo(point: Offset) = node.performTouchInput { moveTo(point) }
        fun up() = node.performTouchInput { up() }

        fun approachBacktrack() {
            trace()
            // Curve inward toward T so the live finger tail is clear of the T–O bridge.
            val along = points[2] - points[1]
            val inward = Offset(-along.y, along.x)
            moveTo(points[1] + along * .44f + inward * .50f)
        }

        fun bridge(a: Int, b: Int) = accentBetween(points[a], points[b], 0.32f..0.68f)

        fun accentBetween(from: Offset, to: Offset, fraction: ClosedFloatingPointRange<Float>): () -> Int {
            val start = from + origin
            val delta = to - from
            val baseline = test.onRoot().captureToImage().toPixelMap()
            val pixels = buildList {
                for (y in 0 until baseline.height) for (x in 0 until baseline.width) {
                    val d = Offset(x + .5f, y + .5f) - start
                    val along = (d.x * delta.x + d.y * delta.y) / delta.getDistanceSquared()
                    val across = abs(d.x * delta.y - d.y * delta.x) / delta.getDistance()
                    if (along in fraction && across < 18f) add(x to y)
                }
            }
            return {
                val frame = test.onRoot().captureToImage().toPixelMap()
                // In the clear corridor, periwinkle accent lowers red even on antialiased edges.
                pixels.count { (x, y) -> baseline[x, y].red - frame[x, y].red > .025f }
            }
        }
    }

    private fun withWheel(test: ComposeUiTest.(Wheel) -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread { WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false) }
        val submissions = mutableListOf<String>()
        val level = Level(Tier.MEDIUM, "STONE", "STONE", listOf(Placed("STONE", 0, 0, 0)),
            emptyList(), emptyList(), 0.0, 0, 0)
        setContent { GameScreen(level, { word, _ -> submissions += word; Trace.None }, {}) }
        test(Wheel(this, submissions))
    }
}
