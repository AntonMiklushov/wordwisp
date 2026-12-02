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

        val fullRadius = 27.115f // Settled ordinary disc on the 319 px wheel.
        val maxStartRadius = .10f * fullRadius
        val maxRadiusStep = .35f * fullRadius
        val failures = mutableListOf<String>()
        fun take(slot: Int, label: String, verify: Boolean) {
            val target = centers[slot]
            val chord = target - centers[slot - 1]
            val along = chord / chord.getDistance()
            val outward = Offset(along.y, -along.x)
            var finger = target - along * 32f
            move(finger)
            var previous = tick()
            check(!selected(slot)) { "$label already selected at frame $frame" }
            check(previous.single { it.kind == "tail" }.distanceTo(finger) <= 4f) {
                "$label approach cap at f$frame did not follow $finger"
            }

            val issues = linkedMapOf<String, String>()
            var largestDisc = 0f
            var growthFrames = 0
            repeat(24) { step ->
                // Cross the selection threshold, then move tangentially to keep the cap outside the disc.
                val nextFinger = target - along * 23f + outward * (3f * step.coerceAtMost(4))
                if (nextFinger != finger) move(nextFinger)
                val current = tick()
                check(selected(slot)) { "$label missing selection at frame $frame" }
                if (verify) {
                    val disc = current.singleOrNull { it.kind == "disc" && it.distanceTo(target) <= 3f }
                    if (disc == null) issues.putIfAbsent("center", "f$frame no disc within 3 px of $target")
                    if (disc != null) {
                        if (step == 0 && disc.r > maxStartRadius)
                            issues["start"] = "f${frame - 1}→f$frame radius 0 → ${disc.r} px (limit $maxStartRadius px)"
                        if (disc.r + .05f < largestDisc)
                            issues.putIfAbsent("shrink", "f$frame radius $largestDisc → ${disc.r} px")
                        if (disc.r > largestDisc + .05f) growthFrames++
                        largestDisc = maxOf(largestDisc, disc.r)
                    }
                    val tail = current.singleOrNull { it.kind == "tail" }
                    if (tail == null || tail.distanceTo(nextFinger) > 4f)
                        issues.putIfAbsent("tail", "f$frame tail $tail did not follow $nextFinger")
                    val maxMove = (nextFinger - finger).getDistance() + 4f
                    val unmatched = current.toMutableList()
                    for (before in previous) {
                        val center = Offset(before.x, before.y)
                        val after = unmatched.filter { it.kind == before.kind }.minByOrNull { it.distanceTo(center) }
                        if (after != null) {
                            unmatched.remove(after)
                            if (after.distanceTo(center) > maxMove)
                                issues.putIfAbsent("move", "f$frame moved over $maxMove px: $before → $after")
                        }
                        if (abs((after?.r ?: 0f) - before.r) > maxRadiusStep + .05f)
                            issues.putIfAbsent("radius", "f$frame radius jumped: $before → $after")
                    }
                    unmatched.firstOrNull { it.r > maxRadiusStep }?.let {
                        issues.putIfAbsent("birth", "f$frame appeared above $maxRadiusStep px: $it")
                    }
                    if (step == 23 && (disc == null || abs(disc.r - fullRadius) > .05f || growthFrames < 3))
                        issues["settle"] = "f$frame settled disc $disc, $growthFrames growing frames"
                }
                previous = current
                finger = nextFinger
            }
            if (issues.isNotEmpty()) failures += "$label: ${issues.values.joinToString("; ")}"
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
