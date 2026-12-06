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

// Oracle from C145: a press right after an idle resize must see the fitted ring, not an older eased radius. Frames are advanced with advanceTimeByFrame; advanceTimeBy does not run layout.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w390dp-h844dp-port-notnight-mdpi", shadows = [F56WheelPath::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class F149WheelIdleResizeOracleTest {
    private fun ComposeUiTest.radii(): List<Float> {
        val c = motionTag("wheel").fetchSemanticsNode().boundsInRoot.center
        return (0 until 5).map { (motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - c).getDistance() }
    }

    private fun ComposeUiTest.width() = motionTag("wheel").fetchSemanticsNode().boundsInRoot.width

    // Idle resize, 6 frames (~100 ms), then press at the visible letter 0; sample the frames around touch-down.
    @Test fun idleResizeThenPress100ms() = withWheel(300.dp) { side, _, _ ->
        val wheel = motionTag("wheel")
        runOnUiThread { side.value = 220.dp }
        var frames = 0
        while (width() != 220f && frames < 60) { mainClock.advanceTimeByFrame(); frames++ }
        mainClock.advanceTimeByFrame(); frames++
        val seen = radii(); val w0 = width()
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val start = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center - origin
        wheel.performTouchInput { down(start) }
        val atDown = radii()
        mainClock.advanceTimeByFrame()
        val f1 = radii()
        mainClock.advanceTimeByFrame()
        val f2 = radii()
        val sel = motionTag("letter:0").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Selected]
        repeat(120) { mainClock.advanceTimeByFrame() }
        val settled = radii()
        wheel.performTouchInput { cancel() }
        println("C145 idle100 framesToWidth=$frames width=$w0 seen=$seen atDown=$atDown f1=$f1 f2=$f2 settled=$settled sel0=$sel")
        check(maxDiff(seen, atDown) < 1.5f) { "letters jumped on touch-down: seen=$seen atDown=$atDown" }
        check(maxDiff(seen, f1) < 1.5f && maxDiff(seen, f2) < 1.5f) { "letters jumped after touch-down: seen=$seen f1=$f1 f2=$f2" }
    }

    // Idle resize, then press after the ring has settled (control for the fitted ring).
    @Test fun idleResizeThenPressSettled() = withWheel(300.dp) { side, _, _ ->
        val wheel = motionTag("wheel")
        runOnUiThread { side.value = 220.dp }
        var n = 0
        while (width() != 220f && n < 60) { mainClock.advanceTimeByFrame(); n++ }
        repeat(120) { mainClock.advanceTimeByFrame() }
        val seen = radii()
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val start = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center - origin
        wheel.performTouchInput { down(start) }
        val atDown = radii()
        mainClock.advanceTimeByFrame()
        val f1 = radii()
        wheel.performTouchInput { cancel() }
        println("C145 idleSettled seen=$seen atDown=$atDown f1=$f1")
        check(maxDiff(seen, atDown) < 1.5f) { "settled press moved: seen=$seen atDown=$atDown" }
    }

    // Control: finger down first, resize mid-press, sample frames.
    @Test fun resizeDuringPressControl() = withWheel(300.dp) { side, _, _ ->
        val wheel = motionTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val start = motionTag("letter:0").fetchSemanticsNode().boundsInRoot.center - origin
        wheel.performTouchInput { down(start) }
        repeat(15) { mainClock.advanceTimeByFrame() }
        val before = radii()
        runOnUiThread { side.value = 220.dp }
        val frames = List(10) { mainClock.advanceTimeByFrame(); radii() }
        wheel.performTouchInput { cancel() }
        println("C145 control before=$before frames=$frames")
        check(frames.last().all { it < 80f }) { "control did not shrink" }
    }

    private fun maxDiff(a: List<Float>, b: List<Float>) = a.zip(b).maxOf { (x, y) -> kotlin.math.abs(x - y) }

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
