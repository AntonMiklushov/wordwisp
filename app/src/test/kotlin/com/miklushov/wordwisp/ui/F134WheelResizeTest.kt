package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Trace
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F134WheelResizeTest {
    @Test fun stationaryFingerCapStaysAtTheFingerDuringResize() = withWheel(300.dp) { side, _, submissions ->
        val wheel = motionTag("wheel")
        val first = motionTag("letter:0")
        val second = motionTag("letter:1")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val start = first.fetchSemanticsNode().boundsInRoot.center - origin
        val finger = start + Offset(60f, 0f)
        wheel.performTouchInput { down(start); moveTo(finger) }
        mainClock.advanceTimeBy(240)
        val initialCap = drawnCircles().single { it.kind == "tail" }.center() + origin
        check((initialCap - (origin + finger)).getDistance() < 2f)

        runOnUiThread { side.value = 220.dp }
        mainClock.advanceTimeBy(240)
        val resized = wheel.fetchSemanticsNode().boundsInRoot
        check(resized.width == 220f)
        first.assertIsSelected()
        val circles = drawnCircles()
        val disc = circles.single { it.kind == "disc" }.center() + resized.topLeft
        val glyph = first.fetchSemanticsNode().boundsInRoot.center
        check((disc - glyph).getDistance() < 2f) { "Selected disc $disc detached from glyph $glyph" }
        val resizedCap = circles.singleOrNull { it.kind == "tail" }?.center()?.plus(resized.topLeft)

        val next = second.fetchSemanticsNode().boundsInRoot.center - resized.topLeft
        wheel.performTouchInput { moveTo(next) }
        mainClock.advanceTimeByFrame()
        second.assertIsSelected()
        wheel.performTouchInput { up() }
        mainClock.advanceTimeByFrame()
        check(runOnUiThread { submissions.single() } == "ST")
        assertTrue("Held finger stayed at $initialCap, but cap moved to $resizedCap after resize",
            resizedCap != null && (resizedCap - initialCap).getDistance() < 3f)
    }

    @Test fun resizeDoesNotFinishADwellAtTheOldFingerPosition() = withWheel(319.dp) { side, shift, _ ->
        val wheel = motionTag("wheel")
        val first = motionTag("letter:0")
        val second = motionTag("letter:1")
        val bounds = wheel.fetchSemanticsNode().boundsInRoot
        val start = first.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
        val target = second.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
        val radial = target - (bounds.center - bounds.topLeft)
        val outward = radial / radial.getDistance()
        val tangent = Offset(-outward.y, outward.x)
        val closest = target + outward * 29f
        val stop = closest - tangent * 18f
        wheel.performTouchInput {
            down(start)
            moveTo(closest - tangent * 50f)
            moveTo(stop)
        }
        mainClock.advanceTimeByFrame()
        first.assertIsSelected()
        second.assertIsNotSelected()
        runOnUiThread {
            side.value = 318.dp
            shift.value = 64.dp
        }
        mainClock.advanceTimeBy(144)
        val newTarget = second.fetchSemanticsNode().boundsInRoot.center
        val distance = (newTarget - (bounds.topLeft + stop)).getDistance()
        check(distance > 55f) { "Held finger is only $distance px from the new T" }
        assertTrue("Dwell selected T even though the held finger was $distance px from its new center",
            !second.fetchSemanticsNode().config[SemanticsProperties.Selected])
        wheel.performTouchInput { cancel() }
    }

    @Test fun letterAndTrailRadiiPassThroughIntermediateSizes() = withWheel(300.dp) { side, _, _ ->
        val wheel = motionTag("wheel")
        val letter = motionTag("letter:0")
        fun radii(): Pair<Float, Float> {
            val bounds = wheel.fetchSemanticsNode().boundsInRoot
            val glyph = letter.fetchSemanticsNode().boundsInRoot.center - bounds.center
            val disc = drawnCircles().single { it.kind == "disc" }.center() + bounds.topLeft - bounds.center
            return glyph.getDistance() to disc.getDistance()
        }
        val start = letter.fetchSemanticsNode().boundsInRoot.center -
            wheel.fetchSemanticsNode().boundsInRoot.topLeft
        wheel.performTouchInput { down(start) }
        mainClock.advanceTimeBy(240)
        val before = radii()
        runOnUiThread { side.value = 180.dp }
        val frames = List(18) {
            mainClock.advanceTimeByFrame()
            radii()
        }
        val after = frames.last()
        wheel.performTouchInput { cancel() }
        check(before.first - after.first > 20f && before.second - after.second > 20f)
        assertTrue("Expected intermediate radii between $before px and $after px, got $frames",
            frames.any { it.first in (after.first + 2f)..(before.first - 2f) } &&
                frames.any { it.second in (after.second + 2f)..(before.second - 2f) })
    }

    @Test fun resizingDuringATapKeepsTheDraftAndDoesNotSubmit() = withWheel(300.dp, tap = true) { side, _, submissions ->
        val wheel = motionTag("wheel")
        val first = motionTag("letter:0")
        val second = motionTag("letter:1")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val press = first.fetchSemanticsNode().boundsInRoot.center
        val previous = second.fetchSemanticsNode().boundsInRoot.center
        wheel.performTouchInput { click(previous - origin) }
        mainClock.advanceTimeByFrame()
        second.assertIsSelected()
        wheel.performTouchInput { down(press - origin) }

        runOnUiThread { side.value = 220.dp }
        mainClock.advanceTimeBy(240)
        val current = wheel.fetchSemanticsNode().boundsInRoot
        check(current.width == 220f)
        wheel.performTouchInput {
            moveTo(press + Offset(1f, 0f) - current.topLeft)
            up()
        }
        mainClock.advanceTimeByFrame()
        val submitted = runOnUiThread { submissions.toList() }
        assertTrue("A tap with 1 px of motion submitted $submitted during resize", submitted.isEmpty())
        first.assertIsSelected()
        second.assertIsSelected()
    }

    private fun withWheel(
        initial: Dp, tap: Boolean = false,
        check: ComposeUiTest.(MutableState<Dp>, MutableState<Dp>, List<String>) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread { F56WheelPath.reset() }
        val side = mutableStateOf(initial)
        val shift = mutableStateOf(0.dp)
        val submissions = mutableListOf<String>()
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(tapMode = tap)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayArea("STONE", side.value, 390.dp, 48.dp, false, 0, rememberPalette(1),
                        { _, _ -> }, Modifier.offset(y = shift.value), null, {}) { word, _, respond ->
                        submissions += word
                        respond(Trace.None)
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        check(side, shift, submissions)
    }

    private fun ComposeUiTest.drawnCircles(): List<F56WheelPath.Circle> {
        onRoot().captureToImage()
        return runOnUiThread { F56WheelPath.latest() }
    }

    private fun F56WheelPath.Circle.center() = Offset(x, y)
}
