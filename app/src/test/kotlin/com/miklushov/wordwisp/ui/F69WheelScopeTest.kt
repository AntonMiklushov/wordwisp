package com.miklushov.wordwisp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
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
class F69WheelScopeTest {
    @Test fun recedingLiftsDoNotCaptureAGrazedNeighbour() = runAndroidComposeUiTest<ComponentActivity> {
        val letters = "KEYBOARD"
        val count = mutableIntStateOf(3)
        val width = mutableIntStateOf(319)
        var submitted = ""
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                key(count.intValue, width.intValue) {
                    PlayArea(letters.take(count.intValue), width.intValue.dp, 390.dp, 48.dp, false,
                        0, rememberPalette(1), { _, _ -> }, Modifier, null, {}) { word, _, reply ->
                        submitted = word
                        reply(Trace.None)
                    }
                }
            }
        }
        val fastAppends = mutableListOf<String>()
        var fastTrials = 0
        for (side in listOf(188, 319)) for (n in 3..8) {
            runOnIdle { count.intValue = n; width.intValue = side }
            waitForIdle()
            val wheel = motionTag("wheel")
            val points = points(n)
            val radius = 25.5f * side / 300
            var trials = 0
            var preselected = 0
            var appended = 0
            var submittedWithNeighbour = 0
            var fast = 0
            var fastAdded = 0
            var fastSubmittedWithNeighbour = 0
            mainClock.autoAdvance = false
            for (from in points.indices) for (direction in listOf(-1, 1)) {
                val slot = (from + n + direction) % n
                val start = points[from]
                val chord = points[slot] - start
                val length = chord.getDistance()
                val axis = chord / length
                val normal = Offset(axis.y, -axis.x) * direction.toFloat()
                for (ratio in listOf(1.06f, 1.10f, 1.14f, 1.18f, 1.22f, 1.26f, 1.295f)) {
                    for (degrees in listOf(8, 18, 27)) {
                        val angle = degrees * PI / 180
                        val stop = radius * ratio
                        val clearance = stop * cos(angle).toFloat()
                        if (clearance <= radius + .75f) continue
                        val sine = clearance / length
                        val path = axis * sqrt(1 - sine * sine) + normal * sine
                        val nearest = sqrt(length * length - clearance * clearance)
                        val past = stop * sin(angle).toFloat()
                        val end = start + path * (nearest + past)
                        if (end.x !in 0f..side.toFloat() || end.y !in 0f..side.toFloat()) continue
                        val previousDistance = sqrt(clearance * clearance + (past / 2) * (past / 2))
                        // Compare an unambiguous retreat despite subpixel center rounding.
                        val fastRecede = stop - previousDistance > 1.6f
                        runOnUiThread { submitted = "" }
                        wheel.performTouchInput {
                            down(start)
                            moveTo(start + path * (nearest - 12f), delayMillis = 8)
                            moveTo(start + path * nearest, delayMillis = 8)
                            moveTo(start + path * (nearest + past / 2), delayMillis = 8)
                            moveTo(end, delayMillis = 8)
                        }
                        mainClock.advanceTimeByFrame()
                        val captured = selected(slot)
                        wheel.performTouchInput { up() }
                        mainClock.advanceTimeByFrame()
                        val word = runOnUiThread { submitted }
                        check(word.startsWith(letters[from])) { "Expected a submission from ${letters[from]}, got $word" }
                        val included = letters[slot] in word
                        val added = !captured && included
                        trials++
                        if (captured) preselected++
                        if (added) appended++
                        if (included) submittedWithNeighbour++
                        if (fastRecede) {
                            fast++
                            if (included) fastSubmittedWithNeighbour++
                            if (added) {
                                fastAdded++
                                fastAppends += "${side}px, $n letters, ${letters[from]}→${letters[slot]}, " +
                                    "${ratio}r at $degrees°, last move receded ${stop - previousDistance}px, submitted $word"
                            }
                        }
                    }
                }
            }
            println("receding side=$side n=$n trials=$trials preselected=$preselected " +
                "appended=$appended submittedWithNeighbour=$submittedWithNeighbour " +
                "fast=$fast fastAppended=$fastAdded fastSubmittedWithNeighbour=$fastSubmittedWithNeighbour")
            fastTrials += fast
            mainClock.autoAdvance = true
        }
        assertTrue("Receding lifts appended ${fastAppends.size}/$fastTrials neighbours. " +
            fastAppends.take(6).joinToString("\n"), fastAppends.isEmpty())
    }

    @Test fun capDoesNotJumpWhileCrossingAnEarlierLetter() {
        val jumps = listOf(
            capJump(side = 319, count = 6, slot = 0, degrees = 0),
            capJump(side = 319, count = 6, slot = 1, degrees = 30),
            capJump(side = 319, count = 8, slot = 0, degrees = 0),
            capJump(side = 188, count = 8, slot = 0, degrees = 0),
        )
        val distances = jumps.joinToString { "%.2f".format(it) }
        assertTrue("With 1 px finger steps over earlier letters, the cap jumped [$distances] px",
            jumps.all { it <= 8f })
    }

    private fun capJump(side: Int, count: Int, slot: Int, degrees: Int): Float {
        var maxStep = Float.NaN
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlayArea("KEYBOARD".take(count), side.dp, 390.dp, 48.dp, false, 0,
                        rememberPalette(1), { _, _ -> }, Modifier, null, {}) { _, _, reply -> reply(Trace.None) }
                }
            }
            val wheel = motionTag("wheel")
            val points = points(count)
            mainClock.autoAdvance = false
            runOnUiThread { F56WheelPath.reset() }
            wheel.performTouchInput { down(points[0]) }
            mainClock.advanceTimeBy(32)
            for (i in 1..3) {
                wheel.performTouchInput { moveTo(points[i], delayMillis = 8) }
                mainClock.advanceTimeBy(32)
            }
            mainClock.advanceTimeBy(224)
            val expected = (0..3).toList()
            fun selectedSlots() = (0 until count).filter { selected(it) }
            check(selectedSlots() == expected)

            val heading = (points[slot] - points[3]).let { it / it.getDistance() }
            val angle = degrees * PI / 180
            val direction = heading * cos(angle).toFloat() + Offset(-heading.y, heading.x) * sin(angle).toFloat()
            fun move(position: Offset): Offset? {
                wheel.performTouchInput { moveTo(position, delayMillis = 0) }
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
                return runOnUiThread { F56WheelPath.latest().singleOrNull { it.kind == "tail" } }
                    ?.let { Offset(it.x, it.y) }
            }
            val reach = (side * .172f).roundToInt()
            val approach = points[slot] - direction * reach.toFloat()
            for (i in 1..12) move(points[3] + (approach - points[3]) * (i / 12f))
            for (distance in -reach..-15) move(points[slot] + direction * distance.toFloat())
            val centers = (-14..15).map { distance ->
                checkNotNull(move(points[slot] + direction * distance.toFloat())) {
                    "The cap disappeared $distance px from slot $slot on the $count-letter wheel"
                }
            }
            check(selectedSlots() == expected)
            wheel.performTouchInput { up() }
            maxStep = centers.zipWithNext().maxOf { (a, b) -> (b - a).getDistance() }
        }
        println("cap side=$side count=$count slot=$slot angle=$degrees maxStep=$maxStep")
        return maxStep
    }

    private fun ComposeUiTest.selected(slot: Int) =
        motionTag("letter:$slot").fetchSemanticsNode().config[SemanticsProperties.Selected]

    private fun ComposeUiTest.points(count: Int): List<Offset> {
        val origin = motionTag("wheel").fetchSemanticsNode().boundsInRoot.topLeft
        return List(count) { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin }
    }
}
