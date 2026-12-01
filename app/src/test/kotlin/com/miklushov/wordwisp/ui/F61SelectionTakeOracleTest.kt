package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.abs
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
class F61SelectionTakeOracleTest {
    @Test fun threeLetterTraceKeepsEachNewDiscAtItsLetter() = trace(retake = false)

    @Test fun retakeKeepsTheNewDiscAtItsLetterAfterBacktrack() = trace(retake = true)

    private fun trace(retake: Boolean) = runAndroidComposeUiTest<ComponentActivity> {
        runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false)
            F56WheelPath.reset()
        }
        val level = Level(Tier.MEDIUM, "stone", "stone",
            listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
            emptyList(), emptyList(), 0.0, 0, 0)
        setContent {
            CompositionLocalProvider(LocalGameSettings provides GameSettings(sound = false, haptics = false)) {
                GameScreen(level, { _, _ -> Trace.None }, {})
            }
        }
        val wheel = motionTag("wheel")
        val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
        val letters = (0..2).map { motionTag("letter:$it") }
        val centers = letters.map { it.fetchSemanticsNode().boundsInRoot.center }
        fun selected(slot: Int) = letters[slot].fetchSemanticsNode().config[SemanticsProperties.Selected]
        fun move(point: Offset) = wheel.performTouchInput { moveTo(point - origin, delayMillis = 0) }
        fun F56WheelPath.Circle.distanceTo(point: Offset) = (Offset(x, y) - point).getDistance()

        mainClock.autoAdvance = false
        val start = mainClock.currentTime
        var frame = 0
        fun tick(): List<F56WheelPath.Circle> {
            mainClock.advanceTimeByFrame()
            onRoot().captureToImage()
            check(mainClock.currentTime - start == ++frame * 16L)
            return runOnUiThread { F56WheelPath.latest() }.map { it.copy(x = it.x + origin.x, y = it.y + origin.y) }
        }

        val failures = mutableListOf<String>()
        fun take(slot: Int, label: String, verify: Boolean) {
            val target = centers[slot]
            val chord = target - centers[slot - 1]
            val approach = target - chord / chord.getDistance() * 32f
            move(approach)
            val before = tick()
            val capFrame = frame
            check(!selected(slot)) { "$label already selected at frame $frame" }
            val cap = before.single { it.kind == "tail" }
            check(cap.distanceTo(approach) <= 3f) { "$label approach cap at frame $frame: $cap" }

            move(target)
            var radiusFloor = cap.r
            var firstDisc: String? = null
            var firstFailure: String? = null
            var lastDisc: F56WheelPath.Circle? = null
            repeat(24) {
                val circles = tick().toMutableList()
                check(selected(slot)) { "$label missing selection at frame $frame" }
                if (verify) {
                    for (previous in centers.take(slot)) {
                        circles.filter { it.kind == "disc" && it.distanceTo(previous) <= 3f }
                            .maxByOrNull { it.r }?.let { circles.remove(it) }
                    }
                    val disc = circles.filter { it.kind == "disc" }.minByOrNull { it.distanceTo(target) }
                    val offCenter = circles.firstOrNull { it.distanceTo(target) > 3f }
                    if (disc != null && firstDisc == null) firstDisc = "f$frame $disc"
                    if (firstFailure == null && (disc == null || disc.r + .05f < radiusFloor || offCenter != null)) {
                        firstFailure = "f$frame disc=$disc, radius floor=$radiusFloor, stray blob=$offCenter"
                    }
                    if (disc != null) radiusFloor = maxOf(radiusFloor, disc.r)
                    lastDisc = disc
                }
            }
            // The F56 319 px fixture settles its ordinary selected discs at 27.12 px.
            if (verify && (firstFailure != null || abs((lastDisc?.r ?: 0f) - 27.12f) > .05f)) {
                failures += "$label at $target: cap f$capFrame $cap; first failure $firstFailure; " +
                    "first disc $firstDisc; settled f$frame $lastDisc"
            }
        }

        wheel.performTouchInput { down(centers.first() - origin) }
        repeat(24) { tick() }
        check(selected(0))
        take(1, "T after S", verify = !retake)
        take(2, "O after ST", verify = !retake)
        if (retake) {
            move(centers[1])
            repeat(24) { tick() }
            check(selected(0) && selected(1) && !selected(2)) { "Backtrack must leave ST selected" }
            take(2, "O retaken after ST", verify = true)
        }
        wheel.performTouchInput { up() }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
