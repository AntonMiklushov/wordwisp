package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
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
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F155WheelResizeOracleTest {
    @Test fun firstMoveAfterResizeKeepsBatchedCrossedLetter() = withWheel { fixture ->
        val wheel = motionTag("wheel")
        wheel.performTouchInput { down(letter(0) - origin()) }
        crossToThird()
        assertEquals("Same path with a stationary wheel", listOf("STO"), submissions(fixture))

        wheel.performTouchInput { down(letter(0) - origin()) }
        runOnUiThread { fixture.side.value = 220 }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(220f, wheel.fetchSemanticsNode().boundsInRoot.width, 0f)
        crossToThird()
        assertEquals("First move after shrink crosses T and ends at O", listOf("STO", "STO"),
            submissions(fixture))
    }

    @Test fun stationaryHoldExposesCapWhenWheelMovesAway() = withWheel { fixture ->
        val wheel = motionTag("wheel")
        val held = letter(0)
        wheel.performTouchInput { down(held - origin()) }
        repeat(12) { mainClock.advanceTimeByFrame() }
        assertTrue("The cap starts inside the selected disc", tailCenters().isEmpty())
        val before = origin()
        runOnUiThread { fixture.shift.value = 64 }
        repeat(20) { mainClock.advanceTimeByFrame() }
        assertEquals(64f, origin().y - before.y, 0f)
        val caps = tailCenters()
        wheel.performTouchInput { cancel() }
        assertTrue("Finger stayed at $held after the wheel moved 64 px, cap centers were $caps",
            caps.any { (it - held).getDistance() < 3f })
    }

    @Test fun secondPointerDoesNotSteerTheHeldDragAfterResize() = withWheel { fixture ->
        val wheel = motionTag("wheel")
        val held = letter(0) + Offset(60f, 0f)
        wheel.performTouchInput { down(letter(0) - origin()); moveTo(held - origin()) }
        repeat(20) { mainClock.advanceTimeByFrame() }
        runOnUiThread { fixture.side.value = 220 }
        repeat(4) { mainClock.advanceTimeByFrame() }
        val before = tailCenters()
        wheel.performTouchInput { down(1, letter(1) - origin()); moveTo(1, letter(2) - origin()); up(1) }
        repeat(8) { mainClock.advanceTimeByFrame() }
        val after = tailCenters()
        val selected = (0..4).filter { motionTag("letter:$it").fetchSemanticsNode().config[SemanticsProperties.Selected] }
        wheel.performTouchInput { cancel() }
        assertTrue("Cap at $held before and after second pointer, got $before then $after",
            listOf(before, after).all { caps -> caps.any { (it - held).getDistance() < 3f } })
        assertEquals(listOf(0), selected)
        assertTrue(submissions(fixture).isEmpty())
    }

    @Test fun stationaryTapDoesNotSubmitDuringAncestorScale() = withWheel(tap = true) { fixture ->
        val wheel = motionTag("wheel")
        val before = wheel.fetchSemanticsNode().boundsInRoot
        val held = letter(0)
        // The ancestor scales around the held contact, so the wheel origin moves on screen.
        runOnUiThread { fixture.pivot.value = (held.y - (before.top - 48f)) / (before.height + 48f) }
        mainClock.advanceTimeByFrame()
        wheel.performTouchInput { click(letter(1) - origin()) }
        mainClock.advanceTimeByFrame()
        motionTag("letter:1").assertIsSelected()
        wheel.performTouchInput { down(held - origin()) }
        runOnUiThread { fixture.scale.value = .75f }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue("The scaled wheel origin must move beyond slop", origin().y - before.top > 8f)
        assertTrue("Scale pivot must keep the pressed letter under the finger",
            (letter(0) - held).getDistance() < 1f)
        wheel.performTouchInput { moveTo(held - origin() + Offset(1f, 0f)); up() }
        mainClock.advanceTimeByFrame()
        assertEquals("A 1 px tap must leave the draft unsubmitted", emptyList<String>(), submissions(fixture))
        motionTag("letter:0").assertIsSelected()
        motionTag("letter:1").assertIsSelected()
    }

    private fun ComposeUiTest.crossToThird() {
        val end = letter(2) - origin()
        val crossed = letter(1)
        motionTag("wheel").performTouchInput {
            updatePointerTo(0, end)
            // Historical samples are in root coordinates.
            moveWithHistory(listOf(-8L), listOf(crossed), 16L)
            up()
        }
        mainClock.advanceTimeByFrame()
    }

    private fun ComposeUiTest.origin() = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft

    private fun ComposeUiTest.letter(slot: Int) = motionTag("letter:$slot").fetchSemanticsNode().boundsInRoot.center

    private fun ComposeUiTest.tailCenters(): List<Offset> {
        onRoot().captureToImage()
        val origin = origin()
        return runOnUiThread {
            F56WheelPath.latest().filter { it.kind == "tail" }.map { Offset(it.x, it.y) + origin }
        }
    }

    private class Fixture {
        val side = mutableStateOf(300)
        val shift = mutableStateOf(0)
        val scale = mutableStateOf(1f)
        val pivot = mutableStateOf(0f)
        val submitted = mutableListOf<String>()
    }

    private fun withWheel(tap: Boolean = false, check: ComposeUiTest.(Fixture) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread { F56WheelPath.reset() }
            val fixture = Fixture()
            setContent {
                CompositionLocalProvider(LocalGameSettings provides GameSettings(tapMode = tap)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.offset(y = fixture.shift.value.dp).graphicsLayer {
                            scaleX = fixture.scale.value
                            scaleY = fixture.scale.value
                            transformOrigin = TransformOrigin(.5f, fixture.pivot.value)
                        }) {
                            PlayArea("STONE", fixture.side.value.dp, 390.dp, 48.dp, false, 0, rememberPalette(1),
                                { _, _ -> }, Modifier, null, {}) { word, _, respond ->
                                fixture.submitted += word
                                respond(Trace.None)
                            }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            check(fixture)
        }

    private fun ComposeUiTest.submissions(fixture: Fixture) = runOnUiThread { fixture.submitted.toList() }
}
