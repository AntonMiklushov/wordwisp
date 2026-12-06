package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Trace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi")
class F153WheelResizeOracleTest {
    @Test fun dragSubmitsEveryCrossedLetterDuringResize() = withWheel(300.dp) { resize, submissions ->
        val wheel = motionTag("wheel")
        fun origin() = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        fun letter(slot: Int) = motionTag("letter:$slot").fetchSemanticsNode().boundsInRoot.center
        fun moveAcrossT(topLeft: Offset) {
            val t = letter(1)
            val o = letter(2)
            wheel.performTouchInput {
                updatePointerTo(0, o - topLeft)
                // Historical positions are in root coordinates.
                moveWithHistory(listOf(-8L), listOf(t), 16L)
                up()
            }
        }

        wheel.performTouchInput { down(letter(0) - origin()) }
        moveAcrossT(origin())
        assertEquals("Control with a stationary ring", listOf("STO"), submissions())
        val start = letter(0) - origin()
        wheel.performTouchInput { down(start) }
        mainClock.advanceTimeByFrame()
        resize(220.dp)
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(220f, wheel.fetchSemanticsNode().boundsInRoot.width, 0f)
        val topLeft = origin()
        // Acknowledge the new layout before the cross-letter move.
        val before = letter(0)
        wheel.performTouchInput { moveTo(before + Offset(1f, 0f) - topLeft) }
        mainClock.advanceTimeByFrame()
        moveAcrossT(topLeft)
        assertEquals("Trace through T during resize", listOf("STO", "STO"), submissions())
    }

    @Test fun letterCentersStayInsideTheWheelDuringShrink() = withWheel(320.dp) { resize, _ ->
        val wheel = motionTag("wheel")
        val first = motionTag("letter:0")
        val bounds = wheel.fetchSemanticsNode().boundsInRoot
        val start = first.fetchSemanticsNode().boundsInRoot.center - bounds.topLeft
        wheel.performTouchInput { down(start) }
        mainClock.advanceTimeByFrame()
        resize(188.dp)
        val samples = List(12) {
            mainClock.advanceTimeByFrame()
            val area = wheel.fetchSemanticsNode().boundsInRoot
            val target = first.fetchSemanticsNode()
            // positionInRoot is unclipped. The letter node is centered in a 48dp box at mdpi.
            area.width to (target.positionInRoot.y + 24f - area.top)
        }
        wheel.performTouchInput { cancel() }
        val resized = samples.filter { it.first == 188f }
        assertTrue("Expected a resized frame, got $samples", resized.isNotEmpty())
        assertTrue("Top letter centers relative to the wheel top: ${resized.map { it.second }}",
            resized.all { it.second > 0f })
    }

    private fun withWheel(
        initial: Dp,
        check: ComposeUiTest.((Dp) -> Unit, () -> List<String>) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        val side = mutableStateOf(initial)
        val submissions = mutableListOf<String>()
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(tapMode = false)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayArea("STONE", side.value, 390.dp, 48.dp, false, 0, rememberPalette(1),
                        { _, _ -> }, Modifier, null, {}) { word, _, respond ->
                        submissions += word
                        respond(Trace.None)
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        check({ runOnUiThread { side.value = it } }, { runOnUiThread { submissions.toList() } })
    }
}
