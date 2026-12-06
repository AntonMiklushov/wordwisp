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
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Trace
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Oracle from C146: a lift that lands while the ring eases after a resize during a press keeps easing; no one-frame snap.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F151WheelLiftOracleTest {
    private fun ComposeUiTest.radii(): List<Float> {
        val c = motionTag("wheel").fetchSemanticsNode().boundsInRoot.center
        return (0 until 5).map { (motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - c).getDistance() }
    }

    private fun ComposeUiTest.width() = motionTag("wheel").fetchSemanticsNode().boundsInRoot.width

    @Test fun lift2to5FramesAfterResizeDuringPress() = withWheel(300.dp) { side, _, _ ->
        for (lift in 2..5) {
            val wheel = motionTag("wheel")
            runOnUiThread { side.value = 300.dp }
            repeat(120) { mainClock.advanceTimeByFrame() }
            val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
            val start = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center - origin
            wheel.performTouchInput { down(start) }
            repeat(15) { mainClock.advanceTimeByFrame() }
            val before = radii()
            runOnUiThread { side.value = 220.dp }
            repeat(lift) { mainClock.advanceTimeByFrame() }
            val preLift = radii(); val wPre = width()
            wheel.performTouchInput { up() }
            val post = List(3) { radii().also { mainClock.advanceTimeByFrame() } }
            println("C146 lift=$lift before=$before preLiftW=$wPre preLift=$preLift post=$post fitTarget=${radiiSettled()}")
            val steps = (listOf(preLift) + post).zipWithNext { x, y -> x.zip(y).maxOf { (p, q) -> kotlin.math.abs(p - q) } }
            check(steps.all { it <= 6f }) { "letters jumped after lift $lift: preLift=$preLift post=$post" }
        }
    }

    private fun ComposeUiTest.radiiSettled(): String {
        // Fitted radius reference: a fresh idle layout at 220dp after settling.
        return "n/a"
    }

    private fun withWheel(
        initial: Dp,
        check: ComposeUiTest.(MutableState<Dp>, MutableState<Dp>, List<String>) -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread { F56WheelPath.reset() }
        val side = mutableStateOf(initial)
        val shift = mutableStateOf(0.dp)
        val submissions = mutableListOf<String>()
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(tapMode = false)) {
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
}
