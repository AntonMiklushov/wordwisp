package com.miklushov.wordwisp.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.miklushov.wordwisp.engine.Level
import com.miklushov.wordwisp.engine.Placed
import com.miklushov.wordwisp.engine.Tier
import com.miklushov.wordwisp.engine.Trace
import kotlin.math.roundToInt
import kotlin.math.sqrt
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
class F70WheelClosingTest {
    @Test fun aSlowRetreatAfterAnOutsidePassDoesNotAddTheNeighbourOnLift() =
        checkSlowRetreat(dwell = false)

    @Test fun aSlowRetreatAfterAnOutsidePassDoesNotAddTheNeighbourOnDwell() =
        checkSlowRetreat(dwell = true)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aDepartingBonusLetterDoesNotDeformTheStationaryLetter() =
        runAndroidComposeUiTest<ComponentActivity> {
            runOnUiThread {
                WindowCompat.setDecorFitsSystemWindows(requireNotNull(activity).window, false)
            }
            val level = Level(Tier.MEDIUM, "stone", "stone",
                listOf(Placed("stone", 0, 0, 0), Placed("note", 0, 3, 1)),
                emptyList(), emptyList(), 0.0, 0, 0)
            val submitted = mutableListOf<String>()
            setContent {
                CompositionLocalProvider(LocalGameSettings provides
                    GameSettings(sound = false, haptics = false, theme = "light")) {
                    GameScreen(level, { word, _ ->
                        submitted += word
                        if (word.equals("ton", ignoreCase = true)) Trace.Bonus else Trace.None
                    }, {})
                }
            }
            val wheel = motionTag("wheel")
            val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
            val points = (1..3).map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center }
            val letter = points[1]
            fun area() = onRoot().captureToImage().asAndroidBitmap().largestInkOutline(letter)
            mainClock.autoAdvance = false
            wheel.performTouchInput { down(points[0] - origin) }
            repeat(9) { mainClock.advanceTimeByFrame() }
            for ((from, to) in points.zipWithNext()) for (step in 1..10) {
                wheel.performTouchInput {
                    moveTo(from + (to - from) * (step / 10f) - origin, delayMillis = 0)
                }
                mainClock.advanceTimeByFrame()
            }
            repeat(8) { mainClock.advanceTimeByFrame() }
            val single = area()
            assertTrue("Expected visible ink for the selected O, got $single px", single > 100)
            wheel.performTouchInput { up() }
            val departure = List(11) {
                mainClock.advanceTimeByFrame()
                area()
            }
            assertEquals(listOf("TON"), runOnUiThread { submitted.map(String::uppercase) })
            assertTrue("Stationary O has $single connected ink pixels before release, then $departure. " +
                "A single outline should retain its area within 10%.",
                departure.all { it.toFloat() / single in .90f..1.10f })
        }

    private fun Bitmap.largestInkOutline(center: Offset): Int {
        val x = center.x.roundToInt()
        val y = center.y.roundToInt()
        val ink = mutableSetOf<Pair<Int, Int>>()
        for (row in y - 27..y + 24) for (col in x - 43..x + 32) {
            val pixel = getPixel(col, row)
            if ((pixel shr 16 and 255) < 120 && (pixel shr 8 and 255) < 120 && (pixel and 255) < 120) {
                ink.add(col to row)
            }
        }
        var largest = 0
        while (ink.isNotEmpty()) {
            val seed = ink.first()
            ink.remove(seed)
            val pending = mutableListOf(seed)
            var area = 0
            while (pending.isNotEmpty()) {
                val (col, row) = pending.removeAt(pending.lastIndex)
                area++
                for (ny in row - 1..row + 1) for (nx in col - 1..col + 1) {
                    val neighbour = nx to ny
                    if (ink.remove(neighbour)) pending += neighbour
                }
            }
            largest = maxOf(largest, area)
        }
        return largest
    }

    private fun checkSlowRetreat(dwell: Boolean) = runAndroidComposeUiTest<ComponentActivity> {
        val letters = "KEYBOARD"
        val count = mutableIntStateOf(3)
        val width = mutableIntStateOf(188)
        var submitted = ""
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                key(count.intValue, width.intValue) {
                    PlayArea(letters.take(count.intValue), width.intValue.dp, 390.dp, 48.dp, false, 0,
                        rememberPalette(1), { _, _ -> }, Modifier, null, {}) { word, _, reply ->
                        submitted = word
                        reply(Trace.None)
                    }
                }
            }
        }
        val captures = mutableListOf<String>()
        var trials = 0
        for (side in listOf(188, 319)) for (n in 3..8) {
            mainClock.autoAdvance = true
            runOnIdle { count.intValue = n; width.intValue = side }
            val wheel = motionTag("wheel")
            val origin = wheel.fetchSemanticsNode().boundsInRoot.topLeft
            val points = (0 until n).map { motionTag("letter:$it").fetchSemanticsNode().boundsInRoot.center - origin }
            val radius = 25.5f * side / 300f // Settled visible disc of a subsequent letter.
            val clearance = 1.14f * radius
            mainClock.autoAdvance = false
            for (from in points.indices) for (direction in listOf(-1, 1)) {
                val to = (from + n + direction) % n
                val start = points[from]
                val chord = points[to] - start
                val length = chord.getDistance()
                val axis = chord / length
                val normal = Offset(axis.y, -axis.x) * direction.toFloat()
                val sine = clearance / length
                val tangent = axis * sqrt(1 - sine * sine) + normal * sine
                val closest = start + tangent * sqrt(length * length - clearance * clearance)
                val stop = closest + tangent * 2.5f
                val stopDistance = (stop - points[to]).getDistance()
                check(stopDistance > clearance && stopDistance < 1.3f * radius)

                val neighbour = motionTag("letter:$to")
                runOnUiThread { submitted = "" }
                wheel.performTouchInput {
                    down(start)
                    moveTo(closest - tangent * 12f, delayMillis = 8)
                    moveTo(closest, delayMillis = 8)
                    moveTo(stop, delayMillis = 8)
                }
                mainClock.advanceTimeByFrame()
                val onMove = neighbour.fetchSemanticsNode().config[SemanticsProperties.Selected]
                if (dwell) mainClock.advanceTimeBy(128)
                val onHold = neighbour.fetchSemanticsNode().config[SemanticsProperties.Selected]
                wheel.performTouchInput { up() }
                mainClock.advanceTimeByFrame()
                val word = runOnUiThread { submitted }
                check(word.startsWith(letters[from])) { "Expected a submission starting with ${letters[from]}, got $word" }
                trials++
                if (if (dwell) onHold else letters[to] in word) {
                    captures += "${side}px/${n} letters ${letters[from]}→${letters[to]}: " +
                        "distance ${"%.2f".format(clearance)}→${"%.2f".format(stopDistance)}px " +
                        "(disc ${"%.2f".format(radius)}px), selected while moving=$onMove, submitted $word"
                }
            }
        }
        assertTrue("${captures.size}/$trials receding paths captured a neighbour on " +
            "${if (dwell) "dwell" else "lift"}\n" + captures.take(4).joinToString("\n"), captures.isEmpty())
    }
}
